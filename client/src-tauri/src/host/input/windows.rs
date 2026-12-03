//! Windows `SendInput` 注入。
//!
//! 注入在一个专用线程上进行：`SendInput` 只对调用线程所在的桌面有效，这个线程每次注入前都切到当前的输入桌面
//!（UAC 确认框、锁屏所在的安全桌面也一样，见 [`crate::host::desktop`]）。所有会话共用这个线程，事件按顺序注入。

use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::mpsc;
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};

use airhand_proto::session::{DisplayInfo, InputEvent, MouseButton};
use windows::Win32::Foundation::{CloseHandle, HANDLE, HWND, LPARAM, POINT};
use windows::Win32::Security::{
    GetSidSubAuthority, GetSidSubAuthorityCount, GetTokenInformation, TOKEN_MANDATORY_LABEL,
    TOKEN_QUERY, TokenIntegrityLevel,
};
use windows::Win32::System::Threading::{
    OpenProcess, OpenProcessToken, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
    QueryFullProcessImageNameW,
};
use windows::Win32::UI::Input::KeyboardAndMouse::{
    GetKeyState, INPUT, INPUT_0, INPUT_KEYBOARD, INPUT_MOUSE, KEYBD_EVENT_FLAGS, KEYBDINPUT,
    KEYEVENTF_EXTENDEDKEY, KEYEVENTF_KEYUP, KEYEVENTF_SCANCODE, KEYEVENTF_UNICODE,
    MOUSE_EVENT_FLAGS, MOUSEEVENTF_ABSOLUTE, MOUSEEVENTF_HWHEEL, MOUSEEVENTF_LEFTDOWN,
    MOUSEEVENTF_LEFTUP, MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP, MOUSEEVENTF_MOVE,
    MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP, MOUSEEVENTF_VIRTUALDESK, MOUSEEVENTF_WHEEL,
    MOUSEEVENTF_XDOWN, MOUSEEVENTF_XUP, MOUSEINPUT, SendInput, VIRTUAL_KEY, VK_CAPITAL,
};
use windows::Win32::UI::Shell::{NOTIFYICONIDENTIFIER, Shell_NotifyIconGetRect};
use windows::Win32::UI::WindowsAndMessaging::{
    EnumWindows, FindWindowExW, GA_ROOT, GetAncestor, GetCursorPos, GetForegroundWindow,
    GetSystemMetrics, GetWindowThreadProcessId, HWND_MESSAGE, SM_CXVIRTUALSCREEN,
    SM_CYVIRTUALSCREEN, SM_XVIRTUALSCREEN, SM_YVIRTUALSCREEN, WindowFromPoint,
};
use windows::core::{BOOL, PCWSTR, PWSTR};

use super::keymap::{self, Key};

/// 注入的每个事件都带着的记号（`dwExtraInfo`）：防窥模式挡住本机键盘鼠标时，只放过带着它的注入输入
/// （见 `host::virtual_display` 的 `block`）。别的程序也能注入输入（屏幕键盘、按键精灵），只看"是不是注入的"不够
pub(crate) const INJECTED: usize = 0x4169_7248; // "AirH"

const SECURITY_MANDATORY_HIGH_RID: u32 = 0x3000;

static SELF_EXE: LazyLock<Option<PathBuf>> = LazyLock::new(|| std::env::current_exe().ok());

#[derive(Default)]
pub struct WinInjector {
    keys: HashSet<Key>,
    buttons: HashSet<MouseButton>,
    batch: Vec<INPUT>,
    admin_uac: bool,
    expected_caps: Option<bool>,
}

impl WinInjector {
    pub fn set_admin_uac(&mut self, allow: bool) {
        self.admin_uac = allow;
    }

    fn sync_caps_if_needed(&mut self, want: bool) {
        let host_on = unsafe { (GetKeyState(VK_CAPITAL.0 as i32) & 1) != 0 };
        if caps_mismatch_needs_toggle(host_on, want) {
            self.batch.push(keybd(VK_CAPITAL.0, 0, KEYBD_EVENT_FLAGS(0)));
            self.batch.push(keybd(VK_CAPITAL.0, 0, KEYEVENTF_KEYUP));
        }
    }
}

/// 纯函数判定宿主机 `GetKeyState(VK_CAPITAL)` 与控制端 Caps Lock 状态是否反转，需补发一次切换脉冲。
pub(crate) fn caps_mismatch_needs_toggle(host_caps_on: bool, controller_caps_on: bool) -> bool {
    host_caps_on != controller_caps_on
}

/// 高完整性级别 / SYSTEM（`SECURITY_MANDATORY_HIGH_RID = 0x3000` 及以上）判定。
pub(crate) fn is_elevated_integrity(rid: u32) -> bool {
    rid >= SECURITY_MANDATORY_HIGH_RID
}

pub(crate) fn point_in_rects(x: i32, y: i32, rects: &[(i32, i32, i32, i32)]) -> bool {
    rects
        .iter()
        .any(|&(left, top, right, bottom)| x >= left && x < right && y >= top && y < bottom)
}

fn mouse(flags: MOUSE_EVENT_FLAGS, dx: i32, dy: i32, data: u32) -> INPUT {
    INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT {
                dx,
                dy,
                mouseData: data,
                dwFlags: flags,
                time: 0,
                dwExtraInfo: INJECTED,
            },
        },
    }
}

fn keybd(vk: u16, scan: u16, flags: KEYBD_EVENT_FLAGS) -> INPUT {
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: VIRTUAL_KEY(vk),
                wScan: scan,
                dwFlags: flags,
                time: 0,
                dwExtraInfo: INJECTED,
            },
        },
    }
}

fn key_input(k: Key, down: bool) -> INPUT {
    let up = if down {
        KEYBD_EVENT_FLAGS(0)
    } else {
        KEYEVENTF_KEYUP
    };
    match k {
        Key::Scan(sc, ext) => {
            let ext = if ext {
                KEYEVENTF_EXTENDEDKEY
            } else {
                KEYBD_EVENT_FLAGS(0)
            };
            keybd(0, sc, KEYEVENTF_SCANCODE | ext | up)
        }
        Key::Vk(vk) => keybd(vk, 0, up),
    }
}

fn button_flags(b: MouseButton, down: bool) -> (MOUSE_EVENT_FLAGS, u32) {
    match (b, down) {
        (MouseButton::Left, true) => (MOUSEEVENTF_LEFTDOWN, 0),
        (MouseButton::Left, false) => (MOUSEEVENTF_LEFTUP, 0),
        (MouseButton::Right, true) => (MOUSEEVENTF_RIGHTDOWN, 0),
        (MouseButton::Right, false) => (MOUSEEVENTF_RIGHTUP, 0),
        (MouseButton::Middle, true) => (MOUSEEVENTF_MIDDLEDOWN, 0),
        (MouseButton::Middle, false) => (MOUSEEVENTF_MIDDLEUP, 0),
        (MouseButton::Back, true) => (MOUSEEVENTF_XDOWN, 1),
        (MouseButton::Back, false) => (MOUSEEVENTF_XUP, 1),
        (MouseButton::Forward, true) => (MOUSEEVENTF_XDOWN, 2),
        (MouseButton::Forward, false) => (MOUSEEVENTF_XUP, 2),
        // 不会用到：不认识的按钮不注入（见 handle）
        (MouseButton::Unknown(_), _) => (MOUSE_EVENT_FLAGS(0), 0),
    }
}

/// 把显示器内的归一化坐标换算为 SendInput 使用的虚拟桌面绝对坐标（0..=65535）。
fn to_absolute(d: &DisplayInfo, x: f32, y: f32) -> (i32, i32) {
    let (vx, vy, vw, vh) = crate::host::dpi_aware(|| unsafe {
        (
            GetSystemMetrics(SM_XVIRTUALSCREEN),
            GetSystemMetrics(SM_YVIRTUALSCREEN),
            GetSystemMetrics(SM_CXVIRTUALSCREEN).max(2),
            GetSystemMetrics(SM_CYVIRTUALSCREEN).max(2),
        )
    });
    let px = d.x as f64 + x.clamp(0.0, 1.0) as f64 * (d.width.max(1) - 1) as f64;
    let py = d.y as f64 + y.clamp(0.0, 1.0) as f64 * (d.height.max(1) - 1) as f64;
    let nx = ((px - vx as f64) * 65535.0 / (vw - 1) as f64).round() as i32;
    let ny = ((py - vy as f64) * 65535.0 / (vh - 1) as f64).round() as i32;
    (nx.clamp(0, 65535), ny.clamp(0, 65535))
}

impl WinInjector {
    pub fn handle(&mut self, events: &[InputEvent], display: &DisplayInfo) {
        self.batch.clear();
        for ev in events {
            match ev {
                InputEvent::MouseMove { x, y, .. } => {
                    let (nx, ny) = to_absolute(display, *x, *y);
                    self.batch.push(mouse(
                        MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK,
                        nx,
                        ny,
                        0,
                    ));
                }
                // 相对移动：和真鼠标一样注入（游戏读原始输入或者光标的位移都对得上），
                // 光标的移动按系统的指针速度 / 加速设置走
                InputEvent::MouseDelta { dx, dy } => {
                    self.batch.push(mouse(MOUSEEVENTF_MOVE, *dx, *dy, 0));
                }
                InputEvent::MouseButton { button, down } => {
                    // 不认识的按钮（对方版本新增的）HostStreams 已经滤掉了，这里再防一手
                    if !button.is_known() {
                        continue;
                    }
                    if *down {
                        self.buttons.insert(*button);
                    } else {
                        self.buttons.remove(button);
                    }
                    let (f, data) = button_flags(*button, *down);
                    self.batch.push(mouse(f, 0, 0, data));
                }
                InputEvent::Wheel { dx, dy } => {
                    if *dy != 0 {
                        self.batch
                            .push(mouse(MOUSEEVENTF_WHEEL, 0, 0, *dy as i32 as u32));
                    }
                    if *dx != 0 {
                        self.batch
                            .push(mouse(MOUSEEVENTF_HWHEEL, 0, 0, *dx as i32 as u32));
                    }
                }
                InputEvent::Key { code, down } => {
                    if *down
                        && code != "CapsLock"
                        && let Some(want_caps) = self.expected_caps
                    {
                        self.sync_caps_if_needed(want_caps);
                    }
                    let Some(k) = keymap::lookup(code) else {
                        continue;
                    };
                    if *down {
                        if code == "CapsLock" {
                            let host_on = unsafe { (GetKeyState(VK_CAPITAL.0 as i32) & 1) != 0 };
                            self.expected_caps = Some(!host_on);
                        }
                        self.keys.insert(k);
                    } else if !self.keys.remove(&k) {
                        // 没按下过的键不发送抬起，避免干扰本地用户
                        continue;
                    }
                    self.batch.push(key_input(k, *down));
                }
                InputEvent::SyncLocks { caps_lock } => {
                    self.expected_caps = Some(*caps_lock);
                    self.sync_caps_if_needed(*caps_lock);
                }
                InputEvent::Text { text } => {
                    for unit in text.encode_utf16() {
                        self.batch.push(keybd(0, unit, KEYEVENTF_UNICODE));
                        self.batch
                            .push(keybd(0, unit, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP));
                    }
                }
                InputEvent::ReleaseAll => {
                    self.expected_caps = None;
                    self.push_release_all();
                }
                // 桌面被控端不声明触摸和系统操作（HostHello），控制端不会发
                InputEvent::Touch { .. } | InputEvent::System { .. } => {}
            }
        }
        self.flush(false);
    }

    fn push_release_all(&mut self) {
        for k in std::mem::take(&mut self.keys) {
            self.batch.push(key_input(k, false));
        }
        for b in std::mem::take(&mut self.buttons) {
            let (f, data) = button_flags(b, false);
            self.batch.push(mouse(f, 0, 0, data));
        }
    }

    pub fn release_all(&mut self) {
        self.batch.clear();
        self.push_release_all();
        self.flush(true);
    }

    fn flush(&mut self, release_only: bool) {
        if self.batch.is_empty() {
            return;
        }
        let _ = INJECTOR.send(InputBatch {
            events: std::mem::take(&mut self.batch),
            admin_uac: self.admin_uac,
            release_only,
        });
    }
}

struct InputBatch {
    events: Vec<INPUT>,
    admin_uac: bool,
    release_only: bool,
}

fn process_image(pid: u32) -> Option<PathBuf> {
    if pid == 0 {
        return None;
    }
    unsafe {
        let proc = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let mut buf = [0u16; 1024];
        let mut len = buf.len() as u32;
        let ok = QueryFullProcessImageNameW(proc, PROCESS_NAME_WIN32, PWSTR(buf.as_mut_ptr()), &mut len)
            .is_ok();
        let _ = CloseHandle(proc);
        ok.then(|| PathBuf::from(String::from_utf16_lossy(&buf[..len as usize])))
    }
}

fn is_self_process(pid: u32) -> bool {
    if pid == std::process::id() {
        return true;
    }
    let Some(self_exe) = SELF_EXE.as_ref() else {
        return false;
    };
    process_image(pid).is_some_and(|p| p == *self_exe)
}

fn is_self_window(hwnd: HWND) -> bool {
    if hwnd.0.is_null() {
        return false;
    }
    if crate::host::popup::current_hwnd() == Some(hwnd.0 as isize) {
        return true;
    }
    let root = unsafe { GetAncestor(hwnd, GA_ROOT) };
    let target = if !root.0.is_null() { root } else { hwnd };
    if crate::host::popup::current_hwnd() == Some(target.0 as isize) {
        return true;
    }
    let mut pid = 0u32;
    unsafe { GetWindowThreadProcessId(target, Some(&mut pid)) };
    is_self_process(pid)
}

fn window_integrity_rid(hwnd: HWND) -> Option<u32> {
    if hwnd.0.is_null() {
        return None;
    }
    let mut pid = 0u32;
    unsafe { GetWindowThreadProcessId(hwnd, Some(&mut pid)) };
    if pid == 0 {
        return None;
    }
    unsafe {
        let proc = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid).ok()?;
        let mut token = HANDLE::default();
        if OpenProcessToken(proc, TOKEN_QUERY, &mut token).is_err() {
            let _ = CloseHandle(proc);
            return None;
        }
        let mut needed = 0u32;
        let _ = GetTokenInformation(token, TokenIntegrityLevel, None, 0, &mut needed);
        let mut buf = vec![0u8; needed as usize];
        let ok = if needed > 0 {
            GetTokenInformation(
                token,
                TokenIntegrityLevel,
                Some(buf.as_mut_ptr().cast()),
                needed,
                &mut needed,
            )
            .is_ok()
        } else {
            false
        };
        let _ = CloseHandle(token);
        let _ = CloseHandle(proc);
        if !ok || buf.len() < std::mem::size_of::<TOKEN_MANDATORY_LABEL>() {
            return None;
        }
        let label = &*(buf.as_ptr() as *const TOKEN_MANDATORY_LABEL);
        let count = *GetSidSubAuthorityCount(label.Label.Sid) as u32;
        if count == 0 {
            return None;
        }
        Some(*GetSidSubAuthority(label.Label.Sid, count - 1))
    }
}

/// 枚举 Airhand 进程相关窗口，通过 `Shell_NotifyIconGetRect` 获取托盘图标矩形坐标。
fn airhand_tray_rects() -> Vec<(i32, i32, i32, i32)> {
    let mut hwnds: Vec<HWND> = Vec::new();
    unsafe extern "system" fn collect_cb(hwnd: HWND, lparam: LPARAM) -> BOOL {
        let list = unsafe { &mut *(lparam.0 as *mut Vec<HWND>) };
        let mut pid = 0u32;
        unsafe { GetWindowThreadProcessId(hwnd, Some(&mut pid)) };
        if is_self_process(pid) {
            list.push(hwnd);
        }
        BOOL(1)
    }
    unsafe {
        let _ = EnumWindows(Some(collect_cb), LPARAM(&mut hwnds as *mut Vec<HWND> as isize));
        let mut msg_win = HWND::default();
        loop {
            msg_win = match FindWindowExW(Some(HWND_MESSAGE), Some(msg_win), PCWSTR::null(), PCWSTR::null()) {
                Ok(h) if !h.0.is_null() => {
                    let mut pid = 0u32;
                    GetWindowThreadProcessId(h, Some(&mut pid));
                    if is_self_process(pid) {
                        hwnds.push(h);
                    }
                    h
                }
                _ => break,
            };
        }
    }
    let mut rects = Vec::new();
    for hwnd in hwnds {
        for uid in 0..=8u32 {
            let id = NOTIFYICONIDENTIFIER {
                cbSize: std::mem::size_of::<NOTIFYICONIDENTIFIER>() as u32,
                hWnd: hwnd,
                uID: uid,
                guidItem: windows::core::GUID::zeroed(),
            };
            if let Ok(rc) = unsafe { Shell_NotifyIconGetRect(&id) }
                && rc.right > rc.left
                && rc.bottom > rc.top
            {
                rects.push((rc.left, rc.top, rc.right, rc.bottom));
            }
        }
    }
    rects
}

const TRAY_RECTS_TTL: Duration = Duration::from_secs(3);
static TRAY_RECTS_CACHE: LazyLock<Mutex<(Instant, Vec<(i32, i32, i32, i32)>)>> =
    LazyLock::new(|| Mutex::new((Instant::now() - TRAY_RECTS_TTL, Vec::new())));

fn cached_tray_rects_with(
    cache: &Mutex<(Instant, Vec<(i32, i32, i32, i32)>)>,
    now: Instant,
    ttl: Duration,
    fetch: impl FnOnce() -> Vec<(i32, i32, i32, i32)>,
) -> Vec<(i32, i32, i32, i32)> {
    {
        let guard = cache.lock().unwrap_or_else(|e| e.into_inner());
        if now.saturating_duration_since(guard.0) < ttl {
            return guard.1.clone();
        }
    }
    let rects = fetch();
    let mut guard = cache.lock().unwrap_or_else(|e| e.into_inner());
    *guard = (now, rects.clone());
    rects
}

fn cached_tray_rects() -> Vec<(i32, i32, i32, i32)> {
    cached_tray_rects_with(
        &TRAY_RECTS_CACHE,
        Instant::now(),
        TRAY_RECTS_TTL,
        airhand_tray_rects,
    )
}

#[derive(Debug, Clone, Copy, Default)]
struct TargetProbe {
    is_self: bool,
    integrity_rid: Option<u32>,
}

fn probe_window(hwnd: HWND) -> TargetProbe {
    TargetProbe {
        is_self: is_self_window(hwnd),
        integrity_rid: window_integrity_rid(hwnd),
    }
}

/// 拆分鼠标事件：按钮按下类（会触发托盘图标扫描）与滚轮类（仅做轻量窗口/权限检查）。
fn classify_mouse_events(events: &[INPUT]) -> (bool, bool) {
    let mut has_button_down = false;
    let mut has_wheel = false;
    for e in events {
        if e.r#type != INPUT_MOUSE {
            continue;
        }
        let flags = unsafe { e.Anonymous.mi.dwFlags.0 };
        if (flags
            & (MOUSEEVENTF_LEFTDOWN.0
                | MOUSEEVENTF_RIGHTDOWN.0
                | MOUSEEVENTF_MIDDLEDOWN.0
                | MOUSEEVENTF_XDOWN.0))
            != 0
        {
            has_button_down = true;
        }
        if (flags & (MOUSEEVENTF_WHEEL.0 | MOUSEEVENTF_HWHEEL.0)) != 0 {
            has_wheel = true;
        }
    }
    (has_button_down, has_wheel)
}

fn should_block_batch_with(
    batch: &InputBatch,
    cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    tray_rects: impl FnOnce() -> Vec<(i32, i32, i32, i32)>,
    probe_point: impl FnOnce(i32, i32) -> TargetProbe,
    probe_foreground: impl FnOnce() -> TargetProbe,
) -> bool {
    if batch.release_only {
        return false;
    }
    let (has_button_down, has_wheel) = classify_mouse_events(&batch.events);
    let has_keyboard = batch.events.iter().any(|e| e.r#type == INPUT_KEYBOARD);

    if (has_button_down || has_wheel)
        && let Some((x, y)) = cursor_pos()
    {
        if has_button_down {
            let rects = tray_rects();
            if point_in_rects(x, y, &rects) {
                tracing::debug!(x, y, "blocked remote click inside Airhand tray icon");
                return true;
            }
        }
        let target = probe_point(x, y);
        if target.is_self {
            tracing::debug!("blocked remote mouse input targeting Airhand window");
            return true;
        }
        if !batch.admin_uac && target.integrity_rid.is_some_and(is_elevated_integrity) {
            tracing::debug!(
                "blocked remote mouse input targeting elevated High/SYSTEM window (admin_uac=false)"
            );
            return true;
        }
    }
    if has_keyboard {
        let fg = probe_foreground();
        if fg.is_self {
            tracing::debug!("blocked remote keyboard input targeting Airhand window");
            return true;
        }
        if !batch.admin_uac && fg.integrity_rid.is_some_and(is_elevated_integrity) {
            tracing::debug!(
                "blocked remote keyboard input targeting elevated High/SYSTEM window (admin_uac=false)"
            );
            return true;
        }
    }
    false
}

fn should_block_batch(batch: &InputBatch) -> bool {
    should_block_batch_with(
        batch,
        || {
            let mut pt = POINT::default();
            unsafe { GetCursorPos(&mut pt) }.is_ok().then_some((pt.x, pt.y))
        },
        cached_tray_rects,
        |x, y| probe_window(unsafe { WindowFromPoint(POINT { x, y }) }),
        || probe_window(unsafe { GetForegroundWindow() }),
    )
}

/// 注入线程（第一次使用时启动，随进程退出）
static INJECTOR: LazyLock<mpsc::Sender<InputBatch>> = LazyLock::new(|| {
    let (tx, rx) = mpsc::channel::<InputBatch>();
    std::thread::Builder::new()
        .name("airhand-input".into())
        .spawn(move || {
            while let Ok(batch) = rx.recv() {
                if !batch.release_only && !crate::host::desktop::follow_for_uac(batch.admin_uac) {
                    continue;
                }
                if should_block_batch(&batch) {
                    continue;
                }
                let (has_button_down, has_wheel) = classify_mouse_events(&batch.events);
                let has_keyboard = batch.events.iter().any(|e| e.r#type == INPUT_KEYBOARD);
                if has_button_down || has_wheel || has_keyboard {
                    crate::host::input_guard::note_injected_input();
                }
                crate::host::dpi_aware(|| unsafe {
                    SendInput(&batch.events, std::mem::size_of::<INPUT>() as i32);
                });
            }
        })
        .expect("spawn input thread");
    tx
});

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn layer1_target_and_integrity_checks() {
        assert!(!is_elevated_integrity(0x2000)); // Medium
        assert!(is_elevated_integrity(0x3000)); // High
        assert!(is_elevated_integrity(0x4000)); // SYSTEM

        let rects = [(1700, 1000, 1740, 1040)];
        assert!(point_in_rects(1720, 1020, &rects));
        assert!(!point_in_rects(1699, 1020, &rects));
        assert!(!point_in_rects(1740, 1020, &rects));
    }

    #[test]
    fn issue_122_caps_lock_mismatch_detection() {
        assert!(caps_mismatch_needs_toggle(true, false));
        assert!(caps_mismatch_needs_toggle(false, true));
        assert!(!caps_mismatch_needs_toggle(true, true));
        assert!(!caps_mismatch_needs_toggle(false, false));
    }

    #[test]
    fn wheel_skips_tray_scan_but_keeps_self_and_uac_guards() {
        use std::cell::Cell;

        let wheel_batch = InputBatch {
            events: vec![
                mouse(MOUSEEVENTF_WHEEL, 0, 0, 120),
                mouse(MOUSEEVENTF_HWHEEL, 0, 0, (-120i32) as u32),
            ],
            admin_uac: false,
            release_only: false,
        };

        // 普通窗口上的滚轮：禁止扫描托盘且放行
        let tray_scans = Cell::new(0usize);
        let blocked = should_block_batch_with(
            &wheel_batch,
            || Some((100, 100)),
            || {
                tray_scans.set(tray_scans.get() + 1);
                vec![(0, 0, 500, 500)]
            },
            |_, _| TargetProbe {
                is_self: false,
                integrity_rid: Some(0x2000),
            },
            || TargetProbe::default(),
        );
        assert!(!blocked);
        assert_eq!(tray_scans.get(), 0);

        // 自身窗口上的滚轮：仍拦截，且不扫托盘
        let blocked_self = should_block_batch_with(
            &wheel_batch,
            || Some((100, 100)),
            || {
                tray_scans.set(tray_scans.get() + 1);
                vec![]
            },
            |_, _| TargetProbe {
                is_self: true,
                integrity_rid: Some(0x2000),
            },
            || TargetProbe::default(),
        );
        assert!(blocked_self);
        assert_eq!(tray_scans.get(), 0);

        // 高权限窗口上的滚轮（admin_uac=false）：仍拦截，且不扫托盘
        let blocked_uac = should_block_batch_with(
            &wheel_batch,
            || Some((100, 100)),
            || {
                tray_scans.set(tray_scans.get() + 1);
                vec![]
            },
            |_, _| TargetProbe {
                is_self: false,
                integrity_rid: Some(0x3000),
            },
            || TargetProbe::default(),
        );
        assert!(blocked_uac);
        assert_eq!(tray_scans.get(), 0);

        // 鼠标按键按下：会触发托盘扫描并在命中托盘矩形时拦截
        for flag in [
            MOUSEEVENTF_LEFTDOWN,
            MOUSEEVENTF_RIGHTDOWN,
            MOUSEEVENTF_MIDDLEDOWN,
            MOUSEEVENTF_XDOWN,
        ] {
            let scans = Cell::new(0usize);
            let click_batch = InputBatch {
                events: vec![mouse(flag, 0, 0, 0)],
                admin_uac: false,
                release_only: false,
            };
            let blocked_tray = should_block_batch_with(
                &click_batch,
                || Some((1720, 1020)),
                || {
                    scans.set(scans.get() + 1);
                    vec![(1700, 1000, 1740, 1040)]
                },
                |_, _| TargetProbe::default(),
                || TargetProbe::default(),
            );
            assert!(blocked_tray);
            assert_eq!(scans.get(), 1);
        }
    }

    #[test]
    fn tray_rects_cache_respects_ttl() {
        let ttl = Duration::from_secs(3);
        let t0 = Instant::now();
        let cache = Mutex::new((t0 - ttl, Vec::new()));
        let mut fetches = 0usize;

        let r1 = cached_tray_rects_with(&cache, t0, ttl, || {
            fetches += 1;
            vec![(1, 2, 3, 4)]
        });
        assert_eq!(r1, vec![(1, 2, 3, 4)]);
        assert_eq!(fetches, 1);

        let r2 = cached_tray_rects_with(&cache, t0 + Duration::from_secs(1), ttl, || {
            fetches += 1;
            vec![(9, 9, 9, 9)]
        });
        assert_eq!(r2, vec![(1, 2, 3, 4)]);
        assert_eq!(fetches, 1);

        let r3 = cached_tray_rects_with(&cache, t0 + Duration::from_secs(4), ttl, || {
            fetches += 1;
            vec![(5, 6, 7, 8)]
        });
        assert_eq!(r3, vec![(5, 6, 7, 8)]);
        assert_eq!(fetches, 2);
    }
}
