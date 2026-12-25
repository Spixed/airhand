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
use windows::Win32::Foundation::{
    CloseHandle, GetLastError, HANDLE, HWND, LPARAM, POINT, RECT, SetLastError, WIN32_ERROR,
};
use windows::Win32::Security::{
    GetSidSubAuthority, GetSidSubAuthorityCount, GetTokenInformation, TOKEN_MANDATORY_LABEL,
    TOKEN_QUERY, TokenIntegrityLevel,
};
use windows::Win32::System::Threading::{
    OpenProcess, OpenProcessToken, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION,
    QueryFullProcessImageNameW,
};
use windows::Win32::UI::HiDpi::GetDpiForWindow;
use windows::Win32::UI::Input::KeyboardAndMouse::{
    GetKeyState, INPUT, INPUT_0, INPUT_KEYBOARD, INPUT_MOUSE, KEYBD_EVENT_FLAGS, KEYBDINPUT,
    KEYEVENTF_EXTENDEDKEY, KEYEVENTF_KEYUP, KEYEVENTF_SCANCODE, KEYEVENTF_UNICODE,
    MOUSE_EVENT_FLAGS, MOUSEEVENTF_ABSOLUTE, MOUSEEVENTF_HWHEEL, MOUSEEVENTF_LEFTDOWN,
    MOUSEEVENTF_LEFTUP, MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP, MOUSEEVENTF_MOVE,
    MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP, MOUSEEVENTF_VIRTUALDESK, MOUSEEVENTF_WHEEL,
    MOUSEEVENTF_XDOWN, MOUSEEVENTF_XUP, MOUSEINPUT, SendInput, VIRTUAL_KEY, VK_CAPITAL,
    VK_NUMLOCK,
};
use windows::Win32::UI::Shell::{NOTIFYICONIDENTIFIER, Shell_NotifyIconGetRect};
use windows::Win32::UI::WindowsAndMessaging::{
    EnumWindows, FindWindowExW, FindWindowW, GA_ROOT, GW_HWNDNEXT, GWL_EXSTYLE, GetAncestor,
    GetClassNameW, GetCursorPos, GetForegroundWindow, GetShellWindow, GetSystemMetrics, GetWindow,
    GetWindowLongW, GetWindowRect, GetWindowTextW, GetWindowThreadProcessId, HWND_MESSAGE,
    IsIconic, IsWindow, IsWindowVisible, SM_CXVIRTUALSCREEN, SM_CYVIRTUALSCREEN,
    SM_XVIRTUALSCREEN, SM_YVIRTUALSCREEN, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE,
    SWP_NOSIZE, SWP_NOZORDER, SetWindowLongW, SetWindowPos, WS_EX_LAYERED, WS_EX_TRANSPARENT,
    WindowFromPoint,
};
use windows::core::{BOOL, PCWSTR, PWSTR};

use super::keymap::{self, Key};

/// 注入的每个事件都带着的记号（`dwExtraInfo`）：防窥模式挡住本机键盘鼠标时，只放过带着它的注入输入
/// （见 `host::virtual_display` 的 `block`）。别的程序也能注入输入（屏幕键盘、按键精灵），只看"是不是注入的"不够
pub(crate) const INJECTED: usize = 0x4169_7248; // "AirH"

const SECURITY_MANDATORY_MEDIUM_RID: u32 = 0x2000;
const MAIN_CONTROLS_LOGICAL_W: f64 = 138.0;
const MAIN_CONTROLS_LOGICAL_H: f64 = 40.0;

static SELF_EXE: LazyLock<Option<PathBuf>> = LazyLock::new(|| std::env::current_exe().ok());

#[derive(Default)]
pub struct WinInjector {
    keys: HashSet<Key>,
    buttons: HashSet<MouseButton>,
    batch: Vec<INPUT>,
    admin_uac: bool,
    expected_caps: Option<bool>,
    expected_num_lock: Option<bool>,
    saved_num_lock: Option<bool>,
    sas_requested: bool,
}

impl WinInjector {
    pub fn set_admin_uac(&mut self, allow: bool) {
        self.admin_uac = allow;
    }

    fn has_ctrl_and_alt(&self) -> bool {
        let ctrl = self.keys.contains(&Key::Scan(0x1D, false))
            || self.keys.contains(&Key::Scan(0x1D, true));
        let alt = self.keys.contains(&Key::Scan(0x38, false))
            || self.keys.contains(&Key::Scan(0x38, true));
        ctrl && alt
    }

    fn sync_caps_if_needed(&mut self, want: bool) {
        let host_on = unsafe { (GetKeyState(VK_CAPITAL.0 as i32) & 1) != 0 };
        if caps_mismatch_needs_toggle(host_on, want) {
            self.batch.push(keybd(VK_CAPITAL.0, 0, KEYBD_EVENT_FLAGS(0)));
            self.batch.push(keybd(VK_CAPITAL.0, 0, KEYEVENTF_KEYUP));
        }
    }

    fn sync_num_lock_if_needed(&mut self, want: bool) {
        let host_on = unsafe { (GetKeyState(VK_NUMLOCK.0 as i32) & 1) != 0 };
        if num_lock_mismatch_needs_toggle(host_on, want) {
            if self.saved_num_lock.is_none() {
                self.saved_num_lock = Some(host_on);
            }
            self.batch.push(keybd(VK_NUMLOCK.0, 0, KEYEVENTF_EXTENDEDKEY));
            self.batch
                .push(keybd(VK_NUMLOCK.0, 0, KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP));
        }
    }
}

/// 纯函数判定宿主机 `GetKeyState(VK_CAPITAL)` 与控制端 Caps Lock 状态是否反转，需补发一次切换脉冲。
pub(crate) fn caps_mismatch_needs_toggle(host_caps_on: bool, controller_caps_on: bool) -> bool {
    host_caps_on != controller_caps_on
}

/// 纯函数判定宿主机 `GetKeyState(VK_NUMLOCK)` 与期望 NumLock 状态是否不一致，需补发一次切换脉冲。
pub(crate) fn num_lock_mismatch_needs_toggle(host_num_on: bool, want_num_on: bool) -> bool {
    host_num_on != want_num_on
}

/// 是否为小键盘数字键（用于首次连接时确保 NumLock 处于正确可用状态，避免数字变方向键）。
fn is_numpad_digit_key(code: &str) -> bool {
    matches!(
        code,
        "Numpad0"
            | "Numpad1"
            | "Numpad2"
            | "Numpad3"
            | "Numpad4"
            | "Numpad5"
            | "Numpad6"
            | "Numpad7"
            | "Numpad8"
            | "Numpad9"
            | "NumpadDecimal"
    )
}

/// 动态完整性级别判定：目标窗口 RID 是否严格高于当前宿主机桌面（`explorer.exe`）。
pub(crate) fn is_elevated_above_desktop(target_rid: u32, desktop_rid: u32) -> bool {
    target_rid > desktop_rid
}

/// 判断屏幕坐标 `(x, y)` 是否命中主窗口右上角控制按钮热区（最小化/最大化/关闭）。
pub(crate) fn point_in_top_right_controls(
    x: i32,
    y: i32,
    rect: (i32, i32, i32, i32),
    dpi: u32,
    logical_w: f64,
    logical_h: f64,
) -> bool {
    let (left, top, right, bottom) = rect;
    if right <= left || bottom <= top {
        return false;
    }
    let scale = if dpi > 0 { dpi as f64 / 96.0 } else { 1.0 };
    let w = (logical_w * scale).round() as i32;
    let h = (logical_h * scale).round() as i32;
    let hot_left = (right - w).max(left);
    let hot_bottom = (top + h).min(bottom);
    x >= hot_left && x < right && y >= top && y < hot_bottom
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
                        if code == "Delete" && self.has_ctrl_and_alt() {
                            if !self.keys.contains(&k) {
                                self.sas_requested = true;
                            }
                            continue;
                        }
                        if code == "CapsLock" {
                            let host_on = unsafe { (GetKeyState(VK_CAPITAL.0 as i32) & 1) != 0 };
                            self.expected_caps = Some(!host_on);
                        }
                        if code == "NumLock" {
                            let host_on = unsafe { (GetKeyState(VK_NUMLOCK.0 as i32) & 1) != 0 };
                            self.expected_num_lock = Some(!host_on);
                            self.keys.insert(k);
                            self.batch.push(keybd(VK_NUMLOCK.0, 0, KEYEVENTF_EXTENDEDKEY));
                            continue;
                        }
                        if is_numpad_digit_key(code) && self.expected_num_lock.is_none() {
                            // 首次使用小键盘数字键时确保 NumLock 为开启状态（断连释放时还原原始状态）
                            self.expected_num_lock = Some(true);
                            self.sync_num_lock_if_needed(true);
                        }
                        self.keys.insert(k);
                    } else if !self.keys.remove(&k) {
                        // 没按下过的键不发送抬起，避免干扰本地用户
                        continue;
                    } else if code == "NumLock" {
                        self.batch
                            .push(keybd(VK_NUMLOCK.0, 0, KEYEVENTF_EXTENDEDKEY | KEYEVENTF_KEYUP));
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
                    if let Some(orig) = self.saved_num_lock.take() {
                        self.sync_num_lock_if_needed(orig);
                    }
                    self.expected_num_lock = None;
                    self.push_release_all();
                }
                // 桌面被控端不声明触摸和系统操作（HostHello），控制端不会发
                InputEvent::Touch { .. } | InputEvent::System { .. } => {}
            }
        }
        self.flush(
            !events.is_empty() && events.iter().all(|e| matches!(e, InputEvent::ReleaseAll)),
        );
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
        self.sas_requested = false;
        self.push_release_all();
        self.flush(true);
    }

    fn flush(&mut self, release_only: bool) {
        let sas_requested = std::mem::take(&mut self.sas_requested);
        if self.batch.is_empty() && !sas_requested {
            return;
        }
        let _ = INJECTOR.send(InputBatch {
            events: std::mem::take(&mut self.batch),
            admin_uac: self.admin_uac,
            release_only,
            sas_requested,
        });
    }
}

struct InputBatch {
    events: Vec<INPUT>,
    admin_uac: bool,
    release_only: bool,
    sas_requested: bool,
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

fn is_airhand_exe_path(path: &std::path::Path, self_exe: Option<&std::path::Path>) -> bool {
    let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
        return false;
    };
    if name.eq_ignore_ascii_case("airhand.exe") {
        return true;
    }
    self_exe
        .and_then(|p| p.file_name())
        .and_then(|n| n.to_str())
        .is_some_and(|self_name| name.eq_ignore_ascii_case(self_name))
}

fn is_self_process(pid: u32) -> bool {
    if pid == std::process::id() {
        return true;
    }
    process_image(pid).is_some_and(|p| is_airhand_exe_path(&p, SELF_EXE.as_deref()))
}

fn window_title(hwnd: HWND) -> String {
    let mut buf = [0u16; 256];
    let len = unsafe { GetWindowTextW(hwnd, &mut buf) };
    if len <= 0 {
        return String::new();
    }
    String::from_utf16_lossy(&buf[..len as usize])
}

fn window_rect(hwnd: HWND) -> Option<(i32, i32, i32, i32)> {
    let mut rc = RECT::default();
    unsafe { GetWindowRect(hwnd, &mut rc) }
        .is_ok()
        .then_some((rc.left, rc.top, rc.right, rc.bottom))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
enum SelfWindowKind {
    #[default]
    None,
    MainControlsHotzone,
    MainBody,
    Popup,
    OtherSelf,
}

fn classify_self_window(hwnd: HWND, point: Option<(i32, i32)>) -> SelfWindowKind {
    if crate::dev_ui_test_enabled() {
        return SelfWindowKind::None;
    }
    if hwnd.0.is_null() {
        return SelfWindowKind::None;
    }
    let popup_hwnd = crate::host::popup::current_hwnd();
    if popup_hwnd == Some(hwnd.0 as isize) {
        return SelfWindowKind::Popup;
    }
    let root = unsafe { GetAncestor(hwnd, GA_ROOT) };
    let target = if !root.0.is_null() { root } else { hwnd };
    if popup_hwnd == Some(target.0 as isize) {
        return SelfWindowKind::Popup;
    }
    let mut pid = 0u32;
    unsafe { GetWindowThreadProcessId(target, Some(&mut pid)) };
    if !is_self_process(pid) {
        return SelfWindowKind::None;
    }
    let title = window_title(target);
    if title == crate::host::popup::POPUP_TITLE {
        return SelfWindowKind::Popup;
    }
    let is_main = crate::main_window_hwnd() == Some(target.0 as isize)
        || title == "Airhand 控制台"
        || title == "Airhand Console";
    if is_main {
        if let Some((x, y)) = point
            && let Some(rect) = window_rect(target)
        {
            let dpi = unsafe { GetDpiForWindow(target) };
            let dpi = if dpi == 0 { 96 } else { dpi };
            if point_in_top_right_controls(
                x,
                y,
                rect,
                dpi,
                MAIN_CONTROLS_LOGICAL_W,
                MAIN_CONTROLS_LOGICAL_H,
            ) {
                return SelfWindowKind::MainControlsHotzone;
            }
        }
        return SelfWindowKind::MainBody;
    }
    SelfWindowKind::OtherSelf
}

fn desktop_integrity_rid() -> u32 {
    let shell = unsafe { GetShellWindow() };
    window_integrity_rid(shell).unwrap_or(SECURITY_MANDATORY_MEDIUM_RID)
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

pub(crate) fn is_overflow_tray_class(class_name: &str) -> bool {
    class_name.contains("NotifyIconOverflowWindow")
        || class_name.contains("TopLevelWindowForOverflowXamlIsland")
}

fn window_class_name(hwnd: HWND) -> String {
    if hwnd.0.is_null() {
        return String::new();
    }
    let mut buf = [0u16; 256];
    let len = unsafe { GetClassNameW(hwnd, &mut buf) };
    if len <= 0 {
        return String::new();
    }
    String::from_utf16_lossy(&buf[..len as usize])
}

fn rect_in_expanded_overflow(rc: &RECT) -> bool {
    let pt = windows::Win32::Foundation::POINT {
        x: rc.left + (rc.right - rc.left) / 2,
        y: rc.top + (rc.bottom - rc.top) / 2,
    };
    let hwnd = unsafe { WindowFromPoint(pt) };
    if hwnd.0.is_null() {
        return false;
    }
    if is_overflow_tray_class(&window_class_name(hwnd)) {
        return true;
    }
    let root = unsafe { GetAncestor(hwnd, GA_ROOT) };
    !root.0.is_null() && is_overflow_tray_class(&window_class_name(root))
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
                && rect_in_expanded_overflow(&rc)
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
    if crate::dev_ui_test_enabled() {
        return Vec::new();
    }
    cached_tray_rects_with(
        &TRAY_RECTS_CACHE,
        Instant::now(),
        TRAY_RECTS_TTL,
        airhand_tray_rects,
    )
}

#[derive(Debug, Clone, Copy, Default)]
struct TargetProbe {
    self_kind: SelfWindowKind,
    integrity_rid: Option<u32>,
}

fn probe_window(hwnd: HWND, point: Option<(i32, i32)>) -> TargetProbe {
    TargetProbe {
        self_kind: classify_self_window(hwnd, point),
        integrity_rid: window_integrity_rid(hwnd),
    }
}

/// 请求发送安全注意序列（服务模式下通知 Session 0 系统服务调用 `sas.dll!SendSAS(FALSE)`）。
fn send_sas() {
    crate::winsvc::request_send_sas();
}

const POPUP_PASSTHROUGH_POLL: Duration = Duration::from_millis(100);
const POPUP_PASSTHROUGH_FLAGS: i32 = (WS_EX_LAYERED.0 | WS_EX_TRANSPARENT.0) as i32;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct PopupPassthroughState {
    hwnd: isize,
    original_ex_style: i32,
    last_remote_pos: (i32, i32),
    next_check_at: Instant,
}

trait PopupPassthroughOps {
    fn popup_at(&self, x: i32, y: i32) -> Option<isize>;
    fn contains_point(&self, hwnd: isize, x: i32, y: i32) -> bool;
    fn enable(&self, hwnd: isize) -> Option<i32>;
    fn restore(&self, hwnd: isize, original_ex_style: i32, reason: &'static str);
}

unsafe fn refresh_window_frame(hwnd: HWND) {
    let _ = unsafe {
        SetWindowPos(
            hwnd,
            None,
            0,
            0,
            0,
            0,
            SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED,
        )
    };
}

struct WinPopupOps;

impl PopupPassthroughOps for WinPopupOps {
    fn popup_at(&self, x: i32, y: i32) -> Option<isize> {
        if crate::dev_ui_test_enabled() {
            return None;
        }
        if let Some(popup) = find_host_popup_hwnd()
            && unsafe { IsWindowVisible(popup).as_bool() && !IsIconic(popup).as_bool() }
            && window_rect(popup).is_some_and(|(l, t, r, b)| x >= l && x < r && y >= t && y < b)
        {
            return Some(popup.0 as isize);
        }
        let hwnd = unsafe { WindowFromPoint(POINT { x, y }) };
        host_popup_root(hwnd).map(|h| h.0 as isize)
    }

    fn contains_point(&self, hwnd: isize, x: i32, y: i32) -> bool {
        let h = HWND(hwnd as *mut core::ffi::c_void);
        if !unsafe { IsWindow(Some(h)).as_bool() } {
            return false;
        }
        window_rect(h).is_some_and(|(l, t, r, b)| x >= l && x < r && y >= t && y < b)
    }

    fn enable(&self, hwnd: isize) -> Option<i32> {
        let h = HWND(hwnd as *mut core::ffi::c_void);
        let original_ex_style = unsafe { GetWindowLongW(h, GWL_EXSTYLE) };
        let desired = original_ex_style | POPUP_PASSTHROUGH_FLAGS;
        if desired != original_ex_style {
            unsafe {
                SetLastError(WIN32_ERROR(0));
                let prev = SetWindowLongW(h, GWL_EXSTYLE, desired);
                let err = GetLastError();
                if prev == 0 && err != WIN32_ERROR(0) {
                    let verified = GetWindowLongW(h, GWL_EXSTYLE);
                    tracing::warn!(
                        hwnd = format_args!("{:#x}", hwnd),
                        original_ex_style = format_args!("{:#010x}", original_ex_style),
                        desired = format_args!("{:#010x}", desired),
                        verified = format_args!("{:#010x}", verified),
                        ok = false,
                        ?err,
                        "host-popup passthrough enable"
                    );
                    return None;
                }
                refresh_window_frame(h);
            }
        }
        let verified = unsafe { GetWindowLongW(h, GWL_EXSTYLE) };
        let ok = (verified & POPUP_PASSTHROUGH_FLAGS) == POPUP_PASSTHROUGH_FLAGS;
        if !ok {
            tracing::warn!(
                hwnd = format_args!("{:#x}", hwnd),
                original_ex_style = format_args!("{:#010x}", original_ex_style),
                desired = format_args!("{:#010x}", desired),
                verified = format_args!("{:#010x}", verified),
                ok,
                "host-popup passthrough enable"
            );
            if desired != original_ex_style {
                unsafe {
                    let _ = SetWindowLongW(h, GWL_EXSTYLE, original_ex_style);
                    refresh_window_frame(h);
                }
            }
            return None;
        }
        if desired != original_ex_style {
            tracing::debug!(
                hwnd = format_args!("{:#x}", hwnd),
                original_ex_style = format_args!("{:#010x}", original_ex_style),
                desired = format_args!("{:#010x}", desired),
                verified = format_args!("{:#010x}", verified),
                ok,
                "host-popup passthrough enable"
            );
        }
        crate::host::popup::REMOTE_PASSTHROUGH_ACTIVE
            .store(true, std::sync::atomic::Ordering::Release);
        Some(original_ex_style)
    }

    fn restore(&self, hwnd: isize, original_ex_style: i32, reason: &'static str) {
        crate::host::popup::REMOTE_PASSTHROUGH_ACTIVE
            .store(false, std::sync::atomic::Ordering::Release);
        let h = HWND(hwnd as *mut core::ffi::c_void);
        let valid = unsafe { IsWindow(Some(h)).as_bool() };
        let target_style = if !crate::host::input_guard::is_local_mouse_active() {
            original_ex_style | POPUP_PASSTHROUGH_FLAGS
        } else {
            original_ex_style
        };
        if valid {
            unsafe {
                let _ = SetWindowLongW(h, GWL_EXSTYLE, target_style);
                refresh_window_frame(h);
            }
        }
        tracing::debug!(
            hwnd = format_args!("{:#x}", hwnd),
            original_ex_style = format_args!("{:#010x}", original_ex_style),
            target_style = format_args!("{:#010x}", target_style),
            reason,
            window_valid = valid,
            "host-popup passthrough restore"
        );
    }
}

const POPUP_CURSOR_JITTER_TOLERANCE_PX: i32 = 2;

fn cursor_moved_beyond_tolerance(a: (i32, i32), b: (i32, i32)) -> bool {
    (a.0 - b.0).abs() > POPUP_CURSOR_JITTER_TOLERANCE_PX
        || (a.1 - b.1).abs() > POPUP_CURSOR_JITTER_TOLERANCE_PX
}

fn poll_popup_passthrough_with(
    passthrough: &mut Option<PopupPassthroughState>,
    ops: &impl PopupPassthroughOps,
    now: Instant,
    cursor_pos: Option<(i32, i32)>,
    local_mouse_active: bool,
) {
    let Some(mut s) = *passthrough else {
        return;
    };
    if now < s.next_check_at {
        return;
    }
    match cursor_pos {
        Some((cx, cy)) if ops.contains_point(s.hwnd, cx, cy) => {
            if cursor_moved_beyond_tolerance((cx, cy), s.last_remote_pos)
                || (local_mouse_active && (cx, cy) != s.last_remote_pos)
            {
                ops.restore(s.hwnd, s.original_ex_style, "local_cursor_moved");
                *passthrough = None;
            } else {
                s.next_check_at = now + POPUP_PASSTHROUGH_POLL;
                *passthrough = Some(s);
            }
        }
        _ => {
            ops.restore(s.hwnd, s.original_ex_style, "moved_outside");
            *passthrough = None;
        }
    }
}

#[cfg_attr(not(test), allow(dead_code))]
fn poll_popup_passthrough(
    passthrough: &mut Option<PopupPassthroughState>,
    ops: &impl PopupPassthroughOps,
    now: Instant,
    cursor_pos: Option<(i32, i32)>,
) {
    poll_popup_passthrough_with(passthrough, ops, now, cursor_pos, false);
}

fn force_restore_popup_passthrough(
    passthrough: &mut Option<PopupPassthroughState>,
    ops: &impl PopupPassthroughOps,
    reason: &'static str,
) {
    if let Some(s) = passthrough.take() {
        ops.restore(s.hwnd, s.original_ex_style, reason);
    }
}

#[derive(Debug, Clone, Copy, Default)]
struct MouseBatchFlags {
    has_any_mouse: bool,
    has_button_down: bool,
    has_wheel: bool,
}

/// 拆分鼠标事件：任意鼠标事件（触发浮窗防抖穿透）、按钮按下类（触发托盘扫描）与滚轮类。
fn classify_mouse_events(events: &[INPUT]) -> MouseBatchFlags {
    let mut out = MouseBatchFlags::default();
    for e in events {
        if e.r#type != INPUT_MOUSE {
            continue;
        }
        out.has_any_mouse = true;
        let flags = unsafe { e.Anonymous.mi.dwFlags.0 };
        if (flags
            & (MOUSEEVENTF_LEFTDOWN.0
                | MOUSEEVENTF_RIGHTDOWN.0
                | MOUSEEVENTF_MIDDLEDOWN.0
                | MOUSEEVENTF_XDOWN.0))
            != 0
        {
            out.has_button_down = true;
        }
        if (flags & (MOUSEEVENTF_WHEEL.0 | MOUSEEVENTF_HWHEEL.0)) != 0 {
            out.has_wheel = true;
        }
    }
    out
}

fn find_host_popup_hwnd() -> Option<HWND> {
    if let Some(raw) = crate::host::popup::current_hwnd() {
        let h = HWND(raw as *mut core::ffi::c_void);
        if unsafe { IsWindow(Some(h)).as_bool() } {
            return Some(h);
        }
    }
    let title = windows::core::HSTRING::from(crate::host::popup::POPUP_TITLE);
    let hwnd = unsafe { FindWindowW(PCWSTR::null(), &title) }.ok()?;
    if hwnd.0.is_null() || !unsafe { IsWindow(Some(hwnd)).as_bool() } {
        return None;
    }
    let mut pid = 0u32;
    unsafe { GetWindowThreadProcessId(hwnd, Some(&mut pid)) };
    is_self_process(pid).then_some(hwnd)
}

fn host_popup_root(hwnd: HWND) -> Option<HWND> {
    if hwnd.0.is_null() {
        return None;
    }
    let popup_hwnd = crate::host::popup::current_hwnd();
    if popup_hwnd == Some(hwnd.0 as isize) {
        return Some(hwnd);
    }
    let root = unsafe { GetAncestor(hwnd, GA_ROOT) };
    let target = if !root.0.is_null() { root } else { hwnd };
    if popup_hwnd == Some(target.0 as isize) {
        return Some(target);
    }
    let mut pid = 0u32;
    unsafe { GetWindowThreadProcessId(target, Some(&mut pid)) };
    if is_self_process(pid) && window_title(target) == crate::host::popup::POPUP_TITLE {
        return Some(target);
    }
    None
}

fn top_level_under_popup(popup_root: HWND, x: i32, y: i32) -> HWND {
    let mut cur = unsafe { GetWindow(popup_root, GW_HWNDNEXT) };
    while let Ok(hwnd) = cur {
        if hwnd.0.is_null() {
            break;
        }
        if unsafe { IsWindowVisible(hwnd).as_bool() && !IsIconic(hwnd).as_bool() }
            && host_popup_root(hwnd).is_none()
            && let Some((l, t, r, b)) = window_rect(hwnd)
            && x >= l
            && x < r
            && y >= t
            && y < b
        {
            return hwnd;
        }
        cur = unsafe { GetWindow(hwnd, GW_HWNDNEXT) };
    }
    HWND::default()
}

fn target_hwnd_on_screen(x: i32, y: i32, passthrough_active: bool) -> HWND {
    let hwnd = unsafe { WindowFromPoint(POINT { x, y }) };
    if passthrough_active {
        match host_popup_root(hwnd) {
            Some(popup_root) => top_level_under_popup(popup_root, x, y),
            None => hwnd,
        }
    } else {
        hwnd
    }
}

fn probe_point_on_screen(x: i32, y: i32, passthrough_active: bool) -> TargetProbe {
    probe_window(target_hwnd_on_screen(x, y, passthrough_active), Some((x, y)))
}

fn describe_point_on_screen(x: i32, y: i32, passthrough_active: bool) -> (String, String) {
    let target = target_hwnd_on_screen(x, y, passthrough_active);
    if target.0.is_null() {
        return (String::new(), String::new());
    }
    let root = unsafe { GetAncestor(target, GA_ROOT) };
    let info_hwnd = if !root.0.is_null() { root } else { target };
    (window_class_name(info_hwnd), window_title(info_hwnd))
}

fn absolute_move_point(events: &[INPUT]) -> Option<(i32, i32)> {
    let mut target = None;
    for e in events {
        if e.r#type != INPUT_MOUSE {
            continue;
        }
        let mi = unsafe { &e.Anonymous.mi };
        let req = (MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK).0;
        if (mi.dwFlags.0 & req) == req {
            target = Some((mi.dx, mi.dy));
        }
    }
    let (nx, ny) = target?;
    let (vx, vy, vw, vh) = crate::host::dpi_aware(|| unsafe {
        (
            GetSystemMetrics(SM_XVIRTUALSCREEN),
            GetSystemMetrics(SM_YVIRTUALSCREEN),
            GetSystemMetrics(SM_CXVIRTUALSCREEN).max(2),
            GetSystemMetrics(SM_CYVIRTUALSCREEN).max(2),
        )
    });
    let px = vx + (nx as f64 * (vw - 1) as f64 / 65535.0).round() as i32;
    let py = vy + (ny as f64 * (vh - 1) as f64 / 65535.0).round() as i32;
    Some((px, py))
}

fn current_cursor_point() -> Option<(i32, i32)> {
    let mut pt = POINT::default();
    unsafe { GetCursorPos(&mut pt) }.is_ok().then_some((pt.x, pt.y))
}

fn should_block_batch_with(
    batch: &InputBatch,
    cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    tray_rects: impl FnOnce() -> Vec<(i32, i32, i32, i32)>,
    desktop_rid: impl FnOnce() -> u32,
    probe_point: impl FnOnce(i32, i32) -> TargetProbe,
    probe_foreground: impl FnOnce() -> TargetProbe,
) -> bool {
    if batch.release_only {
        return false;
    }
    let MouseBatchFlags {
        has_button_down,
        has_wheel,
        ..
    } = classify_mouse_events(&batch.events);
    let has_keyboard = batch.events.iter().any(|e| e.r#type == INPUT_KEYBOARD);
    let mut desktop_rid_fn = Some(desktop_rid);
    let mut cached_desktop_rid = None;
    let mut resolve_desktop_rid = || {
        *cached_desktop_rid.get_or_insert_with(|| {
            desktop_rid_fn.take().expect("desktop_rid resolved once")()
        })
    };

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
        match target.self_kind {
            SelfWindowKind::None => {}
            SelfWindowKind::MainControlsHotzone if has_button_down && !has_wheel => {
                tracing::debug!(x, y, "allowed click on main window top-right controls");
            }
            _ => {
                tracing::debug!("blocked remote mouse input targeting Airhand window");
                return true;
            }
        }
        if !batch.admin_uac
            && let Some(rid) = target.integrity_rid
            && is_elevated_above_desktop(rid, resolve_desktop_rid())
        {
            tracing::debug!(
                "blocked remote mouse input targeting window elevated above host desktop (admin_uac=false)"
            );
            return true;
        }
    }
    if has_keyboard {
        let fg = probe_foreground();
        if fg.self_kind != SelfWindowKind::None {
            tracing::debug!("blocked remote keyboard input targeting Airhand window");
            return true;
        }
        if !batch.admin_uac
            && let Some(rid) = fg.integrity_rid
            && is_elevated_above_desktop(rid, resolve_desktop_rid())
        {
            tracing::debug!(
                "blocked remote keyboard input targeting window elevated above host desktop (admin_uac=false)"
            );
            return true;
        }
    }
    false
}

#[allow(clippy::too_many_arguments)]
fn process_batch_guarded(
    batch: &InputBatch,
    now: Instant,
    local_priority_active: bool,
    local_priority_blocked: &mut bool,
    on_enter_local_priority: impl FnOnce(),
    passthrough: &mut Option<PopupPassthroughState>,
    popup_ops: &impl PopupPassthroughOps,
    cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    post_send_cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    poll_cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    tray_rects: impl FnOnce() -> Vec<(i32, i32, i32, i32)>,
    desktop_rid: impl FnOnce() -> u32,
    probe_point: impl FnOnce(i32, i32, bool) -> TargetProbe,
    describe_point: impl FnOnce(i32, i32, bool) -> (String, String),
    probe_foreground: impl FnOnce() -> TargetProbe,
    on_allow_before_send: impl FnOnce(MouseBatchFlags, bool),
    send_input: impl FnOnce(&[INPUT]),
) -> bool {
    if !batch.release_only && local_priority_active {
        force_restore_popup_passthrough(passthrough, popup_ops, "local_priority");
        if !*local_priority_blocked {
            *local_priority_blocked = true;
            on_enter_local_priority();
        }
        return false;
    }
    if !local_priority_active {
        *local_priority_blocked = false;
    }
    process_batch_with(
        batch,
        now,
        passthrough,
        popup_ops,
        cursor_pos,
        post_send_cursor_pos,
        poll_cursor_pos,
        tray_rects,
        desktop_rid,
        probe_point,
        describe_point,
        probe_foreground,
        on_allow_before_send,
        send_input,
    )
}

#[allow(clippy::too_many_arguments)]
fn process_batch_with(
    batch: &InputBatch,
    now: Instant,
    passthrough: &mut Option<PopupPassthroughState>,
    popup_ops: &impl PopupPassthroughOps,
    cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    post_send_cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    poll_cursor_pos: impl FnOnce() -> Option<(i32, i32)>,
    tray_rects: impl FnOnce() -> Vec<(i32, i32, i32, i32)>,
    desktop_rid: impl FnOnce() -> u32,
    probe_point: impl FnOnce(i32, i32, bool) -> TargetProbe,
    describe_point: impl FnOnce(i32, i32, bool) -> (String, String),
    probe_foreground: impl FnOnce() -> TargetProbe,
    on_allow_before_send: impl FnOnce(MouseBatchFlags, bool),
    send_input: impl FnOnce(&[INPUT]),
) -> bool {
    let mouse_flags = classify_mouse_events(&batch.events);
    let point = if mouse_flags.has_any_mouse {
        cursor_pos()
    } else {
        None
    };

    let mut passthrough_active = false;
    let mut passthrough_failed = false;
    if let Some((x, y)) = point {
        let mut moved_outside = false;
        if let Some(mut s) = *passthrough {
            if popup_ops.contains_point(s.hwnd, x, y) {
                if popup_ops.enable(s.hwnd).is_some() {
                    s.last_remote_pos = (x, y);
                    s.next_check_at = now + POPUP_PASSTHROUGH_POLL;
                    *passthrough = Some(s);
                    passthrough_active = true;
                } else {
                    force_restore_popup_passthrough(passthrough, popup_ops, "enable_failed");
                    passthrough_failed = true;
                }
            } else {
                force_restore_popup_passthrough(passthrough, popup_ops, "moved_outside");
                moved_outside = true;
            }
        } else if let Some(hwnd) = popup_ops.popup_at(x, y) {
            if let Some(original_ex_style) = popup_ops.enable(hwnd) {
                *passthrough = Some(PopupPassthroughState {
                    hwnd,
                    original_ex_style,
                    last_remote_pos: (x, y),
                    next_check_at: now + POPUP_PASSTHROUGH_POLL,
                });
                passthrough_active = true;
            } else {
                passthrough_failed = true;
            }
        }
        if moved_outside
            && let Some(hwnd) = popup_ops.popup_at(x, y)
        {
            if let Some(original_ex_style) = popup_ops.enable(hwnd) {
                *passthrough = Some(PopupPassthroughState {
                    hwnd,
                    original_ex_style,
                    last_remote_pos: (x, y),
                    next_check_at: now + POPUP_PASSTHROUGH_POLL,
                });
                passthrough_active = true;
            } else {
                passthrough_failed = true;
            }
        }
    } else if passthrough.is_some() {
        poll_popup_passthrough(passthrough, popup_ops, now, poll_cursor_pos());
    }

    let mut probed_target: Option<TargetProbe> = None;
    let blocked = should_block_batch_with(
        batch,
        || point,
        tray_rects,
        desktop_rid,
        |x, y| {
            let t = if passthrough_failed {
                TargetProbe {
                    self_kind: SelfWindowKind::Popup,
                    integrity_rid: None,
                }
            } else {
                probe_point(x, y, passthrough_active)
            };
            probed_target = Some(t);
            t
        },
        probe_foreground,
    );
    let allowed = !blocked;
    if (mouse_flags.has_button_down || mouse_flags.has_wheel)
        && (passthrough_active || passthrough_failed)
        && let Some((x, y)) = point
    {
        let (target_class, target_title) = if passthrough_failed {
            (
                String::from("<popup-enable-failed>"),
                String::from(crate::host::popup::POPUP_TITLE),
            )
        } else {
            describe_point(x, y, passthrough_active)
        };
        tracing::debug!(
            x,
            y,
            passthrough_active,
            passthrough_failed,
            target_self_kind = ?probed_target.map(|t| t.self_kind),
            target_integrity_rid = ?probed_target.and_then(|t| t.integrity_rid),
            target_class = %target_class,
            target_title = %target_title,
            allowed,
            "host-popup mouse interaction"
        );
    }
    if blocked {
        return false;
    }

    let has_keyboard = batch.events.iter().any(|e| e.r#type == INPUT_KEYBOARD);
    on_allow_before_send(mouse_flags, has_keyboard);
    send_input(&batch.events);
    if mouse_flags.has_any_mouse
        && let Some(mut s) = *passthrough
        && let Some(actual) = post_send_cursor_pos()
    {
        if popup_ops.contains_point(s.hwnd, actual.0, actual.1) {
            s.last_remote_pos = actual;
            *passthrough = Some(s);
        } else {
            force_restore_popup_passthrough(passthrough, popup_ops, "moved_outside");
        }
    }
    true
}

/// 注入线程（第一次使用时启动，随进程退出）
static INJECTOR: LazyLock<mpsc::Sender<InputBatch>> = LazyLock::new(|| {
    let (tx, rx) = mpsc::channel::<InputBatch>();
    std::thread::Builder::new()
        .name("airhand-input".into())
        .spawn(move || {
            let popup_ops = WinPopupOps;
            let mut passthrough: Option<PopupPassthroughState> = None;
            let mut local_priority_blocked = false;
            loop {
                let batch = match passthrough {
                    Some(s) => {
                        let now = Instant::now();
                        let wait = s.next_check_at.saturating_duration_since(now);
                        if wait.is_zero() {
                            poll_popup_passthrough_with(
                                &mut passthrough,
                                &popup_ops,
                                now,
                                current_cursor_point(),
                                crate::host::input_guard::is_local_mouse_active(),
                            );
                            continue;
                        }
                        match rx.recv_timeout(wait) {
                            Ok(b) => b,
                            Err(mpsc::RecvTimeoutError::Timeout) => {
                                poll_popup_passthrough_with(
                                    &mut passthrough,
                                    &popup_ops,
                                    Instant::now(),
                                    current_cursor_point(),
                                    crate::host::input_guard::is_local_mouse_active(),
                                );
                                continue;
                            }
                            Err(mpsc::RecvTimeoutError::Disconnected) => break,
                        }
                    }
                    None => match rx.recv() {
                        Ok(b) => b,
                        Err(_) => break,
                    },
                };
                let now = Instant::now();
                let local_priority = crate::host::input_guard::local_priority_active();
                if batch.sas_requested {
                    if batch.admin_uac && !local_priority {
                        send_sas();
                    } else {
                        tracing::debug!(
                            admin_uac = batch.admin_uac,
                            local_priority,
                            "blocked remote Ctrl+Alt+Del (SendSAS)"
                        );
                    }
                    if batch.events.is_empty() {
                        poll_popup_passthrough_with(
                            &mut passthrough,
                            &popup_ops,
                            now,
                            current_cursor_point(),
                            crate::host::input_guard::is_local_mouse_active(),
                        );
                        continue;
                    }
                }
                if !batch.release_only && !crate::host::desktop::follow_for_uac(batch.admin_uac) {
                    poll_popup_passthrough_with(
                        &mut passthrough,
                        &popup_ops,
                        now,
                        current_cursor_point(),
                        crate::host::input_guard::is_local_mouse_active(),
                    );
                    continue;
                }
                process_batch_guarded(
                    &batch,
                    now,
                    local_priority,
                    &mut local_priority_blocked,
                    || {},
                    &mut passthrough,
                    &popup_ops,
                    || absolute_move_point(&batch.events).or_else(current_cursor_point),
                    current_cursor_point,
                    current_cursor_point,
                    cached_tray_rects,
                    desktop_integrity_rid,
                    probe_point_on_screen,
                    describe_point_on_screen,
                    || probe_window(unsafe { GetForegroundWindow() }, None),
                    |mouse_flags, has_keyboard| {
                        if !batch.release_only {
                            if mouse_flags.has_any_mouse {
                                crate::host::input_guard::note_injected_mouse();
                            }
                            if mouse_flags.has_button_down || mouse_flags.has_wheel || has_keyboard
                            {
                                crate::host::input_guard::note_injected_input();
                            }
                        }
                    },
                    |events| {
                        crate::host::dpi_aware(|| unsafe {
                            SendInput(events, std::mem::size_of::<INPUT>() as i32);
                        });
                    },
                );
            }
            force_restore_popup_passthrough(&mut passthrough, &popup_ops, "channel_closed");
        })
        .expect("spawn input thread");
    tx
});

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn layer1_target_and_integrity_checks() {
        // 标准 Medium (0x2000) 桌面：仅拦截严格高于 Medium 的 High / SYSTEM 窗口
        assert!(!is_elevated_above_desktop(0x2000, 0x2000));
        assert!(is_elevated_above_desktop(0x3000, 0x2000));
        assert!(is_elevated_above_desktop(0x4000, 0x2000));

        // UAC 关闭 / 内置 Administrator (0x3000) 桌面：放行同级 High 窗口，仅拦截 SYSTEM
        assert!(!is_elevated_above_desktop(0x2000, 0x3000));
        assert!(!is_elevated_above_desktop(0x3000, 0x3000));
        assert!(is_elevated_above_desktop(0x4000, 0x3000));

        // main 窗口右上角 138x40 控制按钮热区（100% 与 150% DPI）
        let rect = (100, 100, 1140, 780);
        assert!(point_in_top_right_controls(1010, 115, rect, 96, 138.0, 40.0));
        assert!(point_in_top_right_controls(1100, 139, rect, 96, 138.0, 40.0));
        assert!(!point_in_top_right_controls(1000, 115, rect, 96, 138.0, 40.0));
        assert!(!point_in_top_right_controls(1100, 140, rect, 96, 138.0, 40.0));
        assert!(point_in_top_right_controls(940, 158, rect, 144, 138.0, 40.0));
        assert!(!point_in_top_right_controls(940, 160, rect, 144, 138.0, 40.0));
        assert!(!point_in_top_right_controls(930, 145, rect, 144, 138.0, 40.0));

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
    fn issue_187_num_lock_mismatch_and_numpad_detection() {
        assert!(num_lock_mismatch_needs_toggle(false, true));
        assert!(num_lock_mismatch_needs_toggle(true, false));
        assert!(!num_lock_mismatch_needs_toggle(true, true));
        assert!(!num_lock_mismatch_needs_toggle(false, false));
        assert!(is_numpad_digit_key("Numpad0"));
        assert!(is_numpad_digit_key("NumpadDecimal"));
        assert!(!is_numpad_digit_key("KeyA"));
        assert!(!is_numpad_digit_key("NumLock"));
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
            sas_requested: false,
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
            || 0x2000,
            |_, _| TargetProbe {
                self_kind: SelfWindowKind::None,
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
            || 0x2000,
            |_, _| TargetProbe {
                self_kind: SelfWindowKind::OtherSelf,
                integrity_rid: Some(0x2000),
            },
            || TargetProbe::default(),
        );
        assert!(blocked_self);
        assert_eq!(tray_scans.get(), 0);

        // 高权限窗口上的滚轮（admin_uac=false）：Medium 桌面拦截 High，High 桌面放行 High
        let blocked_uac = should_block_batch_with(
            &wheel_batch,
            || Some((100, 100)),
            || {
                tray_scans.set(tray_scans.get() + 1);
                vec![]
            },
            || 0x2000,
            |_, _| TargetProbe {
                self_kind: SelfWindowKind::None,
                integrity_rid: Some(0x3000),
            },
            || TargetProbe::default(),
        );
        assert!(blocked_uac);
        assert_eq!(tray_scans.get(), 0);

        let allowed_admin_desktop = should_block_batch_with(
            &wheel_batch,
            || Some((100, 100)),
            || vec![],
            || 0x3000,
            |_, _| TargetProbe {
                self_kind: SelfWindowKind::None,
                integrity_rid: Some(0x3000),
            },
            || TargetProbe::default(),
        );
        assert!(!allowed_admin_desktop);

        // 鼠标点击 main 右上角控制热区放行，主窗口其余区域拦截，键盘输入在 main 上仍拦截
        let click_hotzone = InputBatch {
            events: vec![mouse(MOUSEEVENTF_LEFTDOWN, 0, 0, 0)],
            admin_uac: false,
            release_only: false,
            sas_requested: false,
        };
        assert!(!should_block_batch_with(
            &click_hotzone,
            || Some((1100, 115)),
            || vec![],
            || 0x2000,
            |_, _| TargetProbe {
                self_kind: SelfWindowKind::MainControlsHotzone,
                integrity_rid: Some(0x2000),
            },
            || TargetProbe::default(),
        ));
        assert!(should_block_batch_with(
            &click_hotzone,
            || Some((500, 400)),
            || vec![],
            || 0x2000,
            |_, _| TargetProbe {
                self_kind: SelfWindowKind::MainBody,
                integrity_rid: Some(0x2000),
            },
            || TargetProbe::default(),
        ));
        let key_batch = InputBatch {
            events: vec![keybd(0x41, 0, KEYBD_EVENT_FLAGS(0))],
            admin_uac: false,
            release_only: false,
            sas_requested: false,
        };
        assert!(should_block_batch_with(
            &key_batch,
            || None,
            || vec![],
            || 0x2000,
            |_, _| TargetProbe::default(),
            || TargetProbe {
                self_kind: SelfWindowKind::MainControlsHotzone,
                integrity_rid: Some(0x2000),
            },
        ));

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
                sas_requested: false,
            };
            let blocked_tray = should_block_batch_with(
                &click_batch,
                || Some((1720, 1020)),
                || {
                    scans.set(scans.get() + 1);
                    vec![(1700, 1000, 1740, 1040)]
                },
                || 0x2000,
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

    #[test]
    fn overflow_tray_class_filter_matches_only_expanded_overflow_popups() {
        assert!(is_overflow_tray_class("NotifyIconOverflowWindow"));
        assert!(is_overflow_tray_class("TopLevelWindowForOverflowXamlIsland"));
        assert!(!is_overflow_tray_class("Shell_TrayWnd"));
        assert!(!is_overflow_tray_class("TrayNotifyWnd"));
        assert!(!is_overflow_tray_class(""));
    }

    #[test]
    fn host_popup_passes_through_to_normal_window_and_keeps_self_and_uac_guards() {
        use std::cell::{Cell, RefCell};

        struct MockPopupOps {
            popup_hwnd: isize,
            popup_rect: (i32, i32, i32, i32),
            original_style: i32,
            current_style: Cell<i32>,
            allow_enable: Cell<bool>,
            refresh_calls: Cell<usize>,
            last_restore_reason: RefCell<Option<&'static str>>,
        }

        impl MockPopupOps {
            fn in_rect(&self, x: i32, y: i32) -> bool {
                let (l, t, r, b) = self.popup_rect;
                x >= l && x < r && y >= t && y < b
            }

            fn is_passthrough_active(&self) -> bool {
                (self.current_style.get() & POPUP_PASSTHROUGH_FLAGS) == POPUP_PASSTHROUGH_FLAGS
            }
        }

        impl PopupPassthroughOps for MockPopupOps {
            fn popup_at(&self, x: i32, y: i32) -> Option<isize> {
                (!self.is_passthrough_active() && self.in_rect(x, y)).then_some(self.popup_hwnd)
            }

            fn contains_point(&self, hwnd: isize, x: i32, y: i32) -> bool {
                hwnd == self.popup_hwnd && self.in_rect(x, y)
            }

            fn enable(&self, hwnd: isize) -> Option<i32> {
                if hwnd != self.popup_hwnd || !self.allow_enable.get() {
                    return None;
                }
                let prev = self.current_style.get();
                let desired = prev | POPUP_PASSTHROUGH_FLAGS;
                if desired != prev {
                    self.current_style.set(desired);
                    self.refresh_calls.set(self.refresh_calls.get() + 1);
                }
                Some(prev)
            }

            fn restore(&self, hwnd: isize, original_ex_style: i32, reason: &'static str) {
                if hwnd == self.popup_hwnd {
                    self.current_style.set(original_ex_style);
                    self.refresh_calls.set(self.refresh_calls.get() + 1);
                    *self.last_restore_reason.borrow_mut() = Some(reason);
                }
            }
        }

        let ops = MockPopupOps {
            popup_hwnd: 0x1234,
            popup_rect: (1500, 800, 1850, 1020),
            original_style: 0x0008_0008,
            current_style: Cell::new(0x0008_0008),
            allow_enable: Cell::new(true),
            refresh_calls: Cell::new(0),
            last_restore_reason: RefCell::new(None),
        };
        let t0 = Instant::now();
        let mut passthrough = None;

        // 1) 穿透设置成功：放行普通窗口鼠标操作，并保持 WS_EX_LAYERED | WS_EX_TRANSPARENT
        let cases = [
            mouse(
                MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK,
                32768,
                32768,
                0,
            ),
            mouse(MOUSEEVENTF_LEFTDOWN, 0, 0, 0),
            mouse(MOUSEEVENTF_LEFTUP, 0, 0, 0),
            mouse(MOUSEEVENTF_WHEEL, 0, 0, 120),
        ];
        for (i, ev) in cases.into_iter().enumerate() {
            let batch = InputBatch {
                events: vec![ev],
                admin_uac: false,
                release_only: false,
                sas_requested: false,
            };
            let now = t0 + Duration::from_millis(i as u64 * 20);
            let sent = Cell::new(false);
            let allowed = process_batch_with(
                &batch,
                now,
                &mut passthrough,
                &ops,
                || Some((1600, 900)),
                || Some((1600, 900)),
                || Some((1600, 900)),
                || vec![],
                || 0x2000,
                |_, _, active| {
                    assert!(active);
                    assert!(ops.is_passthrough_active());
                    TargetProbe {
                        self_kind: SelfWindowKind::None,
                        integrity_rid: Some(0x2000),
                    }
                },
                |_, _, _| (String::from("Notepad"), String::from("Untitled")),
                || TargetProbe::default(),
                |_, _| {},
                |_| {
                    assert!(ops.is_passthrough_active());
                    sent.set(true);
                },
            );
            assert!(allowed);
            assert!(sent.get());
            assert!(ops.is_passthrough_active());
            assert!(passthrough.is_some());
        }

        // 2) 远端光标停在浮窗内且未移动（cursor_pos == last_remote_pos）：超时轮询时保持穿透不恢复
        poll_popup_passthrough(
            &mut passthrough,
            &ops,
            t0 + Duration::from_millis(500),
            Some((1600, 900)),
        );
        assert!(passthrough.is_some());
        assert!(ops.is_passthrough_active());
        assert_eq!(*ops.last_restore_reason.borrow(), None);
        assert_eq!(
            passthrough.unwrap().next_check_at,
            t0 + Duration::from_millis(500) + POPUP_PASSTHROUGH_POLL
        );

        // 3) 宿主机本机物理鼠标在浮窗内移动（cursor_pos != last_remote_pos）：立刻恢复原样式
        poll_popup_passthrough(
            &mut passthrough,
            &ops,
            t0 + Duration::from_millis(620),
            Some((1615, 905)),
        );
        assert!(passthrough.is_none());
        assert_eq!(ops.current_style.get(), ops.original_style);
        assert_eq!(
            *ops.last_restore_reason.borrow(),
            Some("local_cursor_moved")
        );

        // 4) 下方为 Airhand 主窗口正文或高权限窗口时仍拦截；移出浮窗区域后立刻恢复原始样式
        let click_batch = InputBatch {
            events: vec![mouse(MOUSEEVENTF_LEFTDOWN, 0, 0, 0)],
            admin_uac: false,
            release_only: false,
            sas_requested: false,
        };
        let sent = Cell::new(false);
        let allowed_main = process_batch_with(
            &click_batch,
            t0 + Duration::from_millis(700),
            &mut passthrough,
            &ops,
            || Some((1600, 900)),
            || Some((1600, 900)),
            || Some((1600, 900)),
            || vec![],
            || 0x2000,
            |_, _, active| {
                assert!(active);
                TargetProbe {
                    self_kind: SelfWindowKind::MainBody,
                    integrity_rid: Some(0x2000),
                }
            },
            |_, _, _| (String::from("WebView2"), String::from("Airhand Console")),
            || TargetProbe::default(),
            |_, _| {},
            |_| sent.set(true),
        );
        assert!(!allowed_main);
        assert!(!sent.get());

        let allowed_uac = process_batch_with(
            &click_batch,
            t0 + Duration::from_millis(720),
            &mut passthrough,
            &ops,
            || Some((1600, 900)),
            || Some((1600, 900)),
            || Some((1600, 900)),
            || vec![],
            || 0x2000,
            |_, _, active| {
                assert!(active);
                TargetProbe {
                    self_kind: SelfWindowKind::None,
                    integrity_rid: Some(0x3000),
                }
            },
            |_, _, _| (String::from("TaskManagerWindow"), String::from("Task Manager")),
            || TargetProbe::default(),
            |_, _| {},
            |_| sent.set(true),
        );
        assert!(!allowed_uac);
        assert!(!sent.get());
        assert!(ops.is_passthrough_active());

        // 轮询检测到光标移出浮窗区域时，立刻恢复原样式
        poll_popup_passthrough(
            &mut passthrough,
            &ops,
            t0 + Duration::from_millis(850),
            Some((500, 500)),
        );
        assert!(passthrough.is_none());
        assert_eq!(ops.current_style.get(), ops.original_style);
        assert_eq!(*ops.last_restore_reason.borrow(), Some("moved_outside"));

        // 5) 穿透设置失败时：绝不绕过浮窗，直接按 SelfWindowKind::Popup 拦截点击且不调用 SendInput
        ops.allow_enable.set(false);
        let sent_fail = Cell::new(false);
        let allowed_fail = process_batch_with(
            &click_batch,
            t0 + Duration::from_millis(900),
            &mut passthrough,
            &ops,
            || Some((1600, 900)),
            || Some((1600, 900)),
            || Some((1600, 900)),
            || vec![],
            || 0x2000,
            |_, _, active| {
                assert!(!active);
                TargetProbe {
                    self_kind: SelfWindowKind::None,
                    integrity_rid: Some(0x2000),
                }
            },
            |_, _, _| (String::new(), String::new()),
            || TargetProbe::default(),
            |_, _| {},
            |_| sent_fail.set(true),
        );
        assert!(!allowed_fail);
        assert!(!sent_fail.get());
        assert!(passthrough.is_none());
        assert_eq!(ops.current_style.get(), ops.original_style);
        assert!(ops.refresh_calls.get() >= 2);
    }

    #[test]
    fn popup_passthrough_tolerates_small_rounding_jitter_and_cross_process_exe_match() {
        use std::cell::Cell;
        use std::path::Path;

        assert!(is_airhand_exe_path(
            Path::new(r"C:\Program Files\Airhand\airhand.exe"),
            Some(Path::new(r"D:\Other\airhand.exe"))
        ));
        assert!(is_airhand_exe_path(
            Path::new(r"C:\Program Files\Airhand\Airhand.exe"),
            None
        ));
        assert!(is_airhand_exe_path(
            Path::new(r"C:\temp\airhand_test.exe"),
            Some(Path::new(r"D:\build\Airhand_Test.exe"))
        ));
        assert!(!is_airhand_exe_path(
            Path::new(r"C:\Windows\System32\notepad.exe"),
            Some(Path::new(r"C:\Program Files\Airhand\airhand.exe"))
        ));

        struct SimplePopupOps {
            popup_hwnd: isize,
            restored: Cell<bool>,
        }
        impl PopupPassthroughOps for SimplePopupOps {
            fn popup_at(&self, _: i32, _: i32) -> Option<isize> {
                Some(self.popup_hwnd)
            }
            fn contains_point(&self, hwnd: isize, x: i32, y: i32) -> bool {
                hwnd == self.popup_hwnd && (1500..1850).contains(&x) && (800..1020).contains(&y)
            }
            fn enable(&self, _: isize) -> Option<i32> {
                Some(0x0008_0008)
            }
            fn restore(&self, _: isize, _: i32, _: &'static str) {
                self.restored.set(true);
            }
        }

        let ops = SimplePopupOps {
            popup_hwnd: 0x5678,
            restored: Cell::new(false),
        };
        let t0 = Instant::now();
        let mut passthrough = Some(PopupPassthroughState {
            hwnd: 0x5678,
            original_ex_style: 0x0008_0008,
            last_remote_pos: (1600, 900),
            next_check_at: t0 + POPUP_PASSTHROUGH_POLL,
        });

        // 未确认本地物理鼠标激活时，2px 以内四舍五入抖动不解除远端穿透
        poll_popup_passthrough_with(
            &mut passthrough,
            &ops,
            t0 + Duration::from_millis(120),
            Some((1602, 901)),
            false,
        );
        assert!(passthrough.is_some());
        assert!(!ops.restored.get());

        // 若已确认本机物理鼠标激活，哪怕仅 1px 位移也立刻解除远端穿透
        poll_popup_passthrough_with(
            &mut passthrough,
            &ops,
            t0 + Duration::from_millis(240),
            Some((1601, 900)),
            true,
        );
        assert!(passthrough.is_none());
        assert!(ops.restored.get());
    }

    #[test]
    fn local_priority_blocks_remote_batches_releases_once_and_allows_release_only() {
        use std::cell::Cell;

        struct NoopPopupOps;
        impl PopupPassthroughOps for NoopPopupOps {
            fn popup_at(&self, _: i32, _: i32) -> Option<isize> {
                None
            }
            fn contains_point(&self, _: isize, _: i32, _: i32) -> bool {
                false
            }
            fn enable(&self, _: isize) -> Option<i32> {
                None
            }
            fn restore(&self, _: isize, _: i32, _: &'static str) {}
        }

        let ops = NoopPopupOps;
        let t0 = Instant::now();
        let mut passthrough = None;
        let mut local_priority_blocked = false;
        let release_calls = Cell::new(0usize);
        let send_calls = Cell::new(0usize);

        let click_batch = InputBatch {
            events: vec![mouse(MOUSEEVENTF_LEFTDOWN, 0, 0, 0)],
            admin_uac: false,
            release_only: false,
            sas_requested: false,
        };
        let release_batch = InputBatch {
            events: vec![keybd(0x11, 0, KEYEVENTF_KEYUP)],
            admin_uac: false,
            release_only: true,
            sas_requested: false,
        };

        let allowed_1 = process_batch_guarded(
            &click_batch,
            t0,
            true,
            &mut local_priority_blocked,
            || release_calls.set(release_calls.get() + 1),
            &mut passthrough,
            &ops,
            || Some((100, 100)),
            || Some((100, 100)),
            || Some((100, 100)),
            || vec![],
            || 0x2000,
            |_, _, _| TargetProbe::default(),
            |_, _, _| (String::new(), String::new()),
            || TargetProbe::default(),
            |_, _| {},
            |_| send_calls.set(send_calls.get() + 1),
        );
        assert!(!allowed_1);
        assert!(local_priority_blocked);
        assert_eq!(release_calls.get(), 1);
        assert_eq!(send_calls.get(), 0);

        let allowed_2 = process_batch_guarded(
            &click_batch,
            t0 + Duration::from_millis(50),
            true,
            &mut local_priority_blocked,
            || release_calls.set(release_calls.get() + 1),
            &mut passthrough,
            &ops,
            || Some((100, 100)),
            || Some((100, 100)),
            || Some((100, 100)),
            || vec![],
            || 0x2000,
            |_, _, _| TargetProbe::default(),
            |_, _, _| (String::new(), String::new()),
            || TargetProbe::default(),
            |_, _| {},
            |_| send_calls.set(send_calls.get() + 1),
        );
        assert!(!allowed_2);
        assert_eq!(release_calls.get(), 1);
        assert_eq!(send_calls.get(), 0);

        let allowed_release = process_batch_guarded(
            &release_batch,
            t0 + Duration::from_millis(80),
            true,
            &mut local_priority_blocked,
            || release_calls.set(release_calls.get() + 1),
            &mut passthrough,
            &ops,
            || None,
            || None,
            || None,
            || vec![],
            || 0x2000,
            |_, _, _| TargetProbe::default(),
            |_, _, _| (String::new(), String::new()),
            || TargetProbe::default(),
            |_, _| {},
            |_| send_calls.set(send_calls.get() + 1),
        );
        assert!(allowed_release);
        assert_eq!(send_calls.get(), 1);

        let allowed_resumed = process_batch_guarded(
            &click_batch,
            t0 + Duration::from_millis(1600),
            false,
            &mut local_priority_blocked,
            || release_calls.set(release_calls.get() + 1),
            &mut passthrough,
            &ops,
            || Some((100, 100)),
            || Some((100, 100)),
            || Some((100, 100)),
            || vec![],
            || 0x2000,
            |_, _, _| TargetProbe::default(),
            |_, _, _| (String::new(), String::new()),
            || TargetProbe::default(),
            |_, _| {},
            |_| send_calls.set(send_calls.get() + 1),
        );
        assert!(allowed_resumed);
        assert!(!local_priority_blocked);
        assert_eq!(send_calls.get(), 2);
    }
}
