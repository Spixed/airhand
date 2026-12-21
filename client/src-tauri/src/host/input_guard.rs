//! 第 2 层防反控自保：OS 内核物理输入来源校验（`LLMHF_INJECTED` / `LLKHF_INJECTED`）。
//!
//! 当存在活跃远控会话时，宿主机触发敏感安全操作（设置/清除固定密码、开启 `admin_uac`、
//! 撤销或修改安全策略、在控制浮窗点击“允许控制”/升级控制权）前校验最近输入事件，
//! 若检测到注入来源则拒绝执行，确保敏感授权只能由本机物理键鼠操作触发。

use std::sync::LazyLock;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::Instant;

use airhand_link::Problem;

/// 注入输入之后的冷却窗口（毫秒）：只要在该窗口内出现过未跟随物理输入的注入事件，
/// 就禁止触发敏感安全操作。
pub const INJECTED_COOLDOWN_MS: u64 = 1500;
/// 本机物理键鼠操作之后的本地优先冷却窗口（毫秒）：期间屏蔽远端注入，持续操作持续顺延。
pub const LOCAL_PRIORITY_COOLDOWN_MS: u64 = 1500;
/// 本机物理鼠标移动触发本地优先的最小位移阈值（像素），防止桌面轻微震动误触发。
pub const LOCAL_PRIORITY_MOVE_THRESHOLD_PX: i32 = 6;
/// 远端注入鼠标事件后的安全静音窗口（毫秒）：仅超过此窗口且近期有物理鼠标事件才允许本机接管浮窗。
pub const MOUSE_OWNERSHIP_QUIET_MS: u64 = 400;

static EPOCH: LazyLock<Instant> = LazyLock::new(Instant::now);
static LAST_PHYSICAL_MS: AtomicU64 = AtomicU64::new(0);
static LAST_INJECTED_MS: AtomicU64 = AtomicU64::new(0);
static LAST_PHYSICAL_MOUSE_MS: AtomicU64 = AtomicU64::new(0);
static LAST_INJECTED_MOUSE_MS: AtomicU64 = AtomicU64::new(0);
static LAST_LOCAL_PRIORITY_MS: AtomicU64 = AtomicU64::new(0);
static HOOK_STARTED: AtomicBool = AtomicBool::new(false);

fn now_ms() -> u64 {
    (EPOCH.elapsed().as_millis() as u64).saturating_add(1)
}

pub fn monotonic_ms() -> u64 {
    now_ms()
}

pub fn last_physical_mouse_ms() -> u64 {
    LAST_PHYSICAL_MOUSE_MS.load(Ordering::Acquire)
}

pub fn last_injected_mouse_ms() -> u64 {
    LAST_INJECTED_MOUSE_MS.load(Ordering::Acquire)
}

/// 纯函数判定当前鼠标控制权是否属于本机物理鼠标（用于安全浮窗点击穿透控制）。
pub fn is_physical_mouse_owner(
    last_physical_mouse_ms: u64,
    last_injected_mouse_ms: u64,
    now_ms: u64,
) -> bool {
    if last_physical_mouse_ms == 0 {
        return false;
    }
    if last_physical_mouse_ms > last_injected_mouse_ms {
        return true;
    }
    last_injected_mouse_ms > 0
        && now_ms.saturating_sub(last_injected_mouse_ms) > MOUSE_OWNERSHIP_QUIET_MS
        && now_ms.saturating_sub(last_physical_mouse_ms) <= LOCAL_PRIORITY_COOLDOWN_MS
}

pub fn is_local_mouse_active() -> bool {
    if crate::dev_ui_test_enabled() {
        return true;
    }
    is_physical_mouse_owner(
        last_physical_mouse_ms(),
        last_injected_mouse_ms(),
        now_ms(),
    )
}

/// 纯函数判定本地优先抢占窗口是否处于激活状态。
pub fn is_local_priority_active(
    last_local_priority_ms: u64,
    now_ms: u64,
    privacy_blocking: bool,
) -> bool {
    !privacy_blocking
        && last_local_priority_ms > 0
        && now_ms.saturating_sub(last_local_priority_ms) <= LOCAL_PRIORITY_COOLDOWN_MS
}

pub fn local_priority_active() -> bool {
    is_local_priority_active(
        LAST_LOCAL_PRIORITY_MS.load(Ordering::Acquire),
        now_ms(),
        crate::host::virtual_display::is_privacy_blocking(),
    )
}

#[derive(Debug, Default, Clone, Copy)]
pub struct LocalPriorityState {
    pub last_priority_ms: u64,
    move_anchor: Option<(i32, i32)>,
    last_move_ms: u64,
}

impl LocalPriorityState {
    pub fn on_physical_key_down(&mut self, now_ms: u64, privacy_blocking: bool) -> bool {
        if privacy_blocking {
            return false;
        }
        self.last_priority_ms = now_ms;
        true
    }

    pub fn on_physical_mouse_action(&mut self, now_ms: u64, privacy_blocking: bool) -> bool {
        if privacy_blocking {
            return false;
        }
        self.last_priority_ms = now_ms;
        true
    }

    pub fn on_physical_mouse_move(
        &mut self,
        x: i32,
        y: i32,
        now_ms: u64,
        privacy_blocking: bool,
    ) -> bool {
        if privacy_blocking {
            self.move_anchor = None;
            return false;
        }
        let Some((ax, ay)) = self.move_anchor else {
            self.move_anchor = Some((x, y));
            self.last_move_ms = now_ms;
            return false;
        };
        if now_ms.saturating_sub(self.last_move_ms) > LOCAL_PRIORITY_COOLDOWN_MS {
            self.move_anchor = Some((x, y));
            self.last_move_ms = now_ms;
            return false;
        }
        self.last_move_ms = now_ms;
        let dx = i64::from(x) - i64::from(ax);
        let dy = i64::from(y) - i64::from(ay);
        let thresh = i64::from(LOCAL_PRIORITY_MOVE_THRESHOLD_PX);
        if dx * dx + dy * dy >= thresh * thresh {
            self.move_anchor = Some((x, y));
            self.last_priority_ms = now_ms;
            return true;
        }
        false
    }

    pub fn on_injected_mouse(&mut self, x: i32, y: i32, now_ms: u64) {
        self.move_anchor = Some((x, y));
        self.last_move_ms = now_ms;
    }

    pub fn is_active(&self, now_ms: u64, privacy_blocking: bool) -> bool {
        is_local_priority_active(self.last_priority_ms, now_ms, privacy_blocking)
    }
}

/// 纯函数判定输入来源是否允许执行敏感动作，方便单元测试覆盖所有边界条件。
pub fn verify_provenance(
    last_physical_ms: u64,
    last_injected_ms: u64,
    now: u64,
    active_remote_sessions: usize,
) -> Result<(), &'static str> {
    if last_injected_ms > last_physical_ms
        && now.saturating_sub(last_injected_ms) <= INJECTED_COOLDOWN_MS
    {
        return Err("recent input was injected (LLMHF_INJECTED / LLKHF_INJECTED)");
    }
    if active_remote_sessions > 0 && last_injected_ms > 0 && last_physical_ms < last_injected_ms {
        return Err("no subsequent physical input observed after remote injection");
    }
    Ok(())
}

/// 标记收到过来自远端或程序的注入输入（供注入层双保险同步记录）。
#[allow(dead_code)]
pub fn note_injected_input() {
    LAST_INJECTED_MS.store(now_ms(), Ordering::Release);
}

/// 标记收到过注入的鼠标事件（供注入层在跨线程发送前同步记录）。
#[allow(dead_code)]
pub fn note_injected_mouse() {
    LAST_INJECTED_MOUSE_MS.store(now_ms(), Ordering::Release);
}

/// 标记确认的物理输入时间戳（调试或底层钩子回调使用）。
#[allow(dead_code)]
pub fn note_physical_input() {
    LAST_PHYSICAL_MS.store(now_ms(), Ordering::Release);
}

/// 在桌面 UI 进程启动底层输入来源钩子（Windows 使用 `WH_MOUSE_LL` + `WH_KEYBOARD_LL`）。
pub fn start() {
    if HOOK_STARTED.swap(true, Ordering::AcqRel) {
        return;
    }
    #[cfg(windows)]
    imp::spawn_hook_thread();
}

/// 敏感安全操作准入检查。
pub fn require_physical_input(
    action: &str,
    active_remote_sessions: usize,
) -> Result<(), Problem> {
    if crate::dev_ui_test_enabled() {
        return Ok(());
    }
    let phys = LAST_PHYSICAL_MS.load(Ordering::Acquire);
    let inj = LAST_INJECTED_MS.load(Ordering::Acquire);
    verify_provenance(phys, inj, now_ms(), active_remote_sessions).map_err(|reason| {
        tracing::warn!(action, phys, inj, active_remote_sessions, reason, "blocked sensitive host action");
        Problem::failed(format!(
            "blocked {action}: sensitive host security action requires local physical input ({reason})"
        ))
    })
}

#[cfg(windows)]
mod imp {
    use super::{
        LAST_INJECTED_MOUSE_MS, LAST_INJECTED_MS, LAST_LOCAL_PRIORITY_MS, LAST_PHYSICAL_MOUSE_MS,
        LAST_PHYSICAL_MS, LocalPriorityState, now_ms,
    };
    use std::cell::RefCell;
    use std::time::Duration;
    use windows::Win32::Foundation::{HINSTANCE, LPARAM, LRESULT, WAIT_TIMEOUT, WPARAM};
    use windows::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows::Win32::UI::WindowsAndMessaging::{
        CallNextHookEx, DispatchMessageW, HHOOK, KBDLLHOOKSTRUCT, MSG, MSLLHOOKSTRUCT,
        MsgWaitForMultipleObjects, PM_REMOVE, PeekMessageW, QS_ALLINPUT, SetWindowsHookExW,
        TranslateMessage, UnhookWindowsHookEx, WH_KEYBOARD_LL, WH_MOUSE_LL, WM_KEYDOWN,
        WM_LBUTTONDOWN, WM_MBUTTONDOWN, WM_MOUSEHWHEEL, WM_MOUSEMOVE, WM_MOUSEWHEEL,
        WM_RBUTTONDOWN, WM_SYSKEYDOWN, WM_XBUTTONDOWN,
    };

    thread_local! {
        static MOUSE_PRIORITY: RefCell<LocalPriorityState> = RefCell::new(LocalPriorityState::default());
    }

    const LLMHF_INJECTED: u32 = 0x0000_0001;
    const LLMHF_LOWER_IL_INJECTED: u32 = 0x0000_0002;
    const LLKHF_INJECTED: u32 = 0x0000_0010;
    const LLKHF_LOWER_IL_INJECTED: u32 = 0x0000_0002;

    pub(crate) fn is_mouse_injected(flags: u32, extra: usize) -> bool {
        (flags & (LLMHF_INJECTED | LLMHF_LOWER_IL_INJECTED)) != 0
            || extra == crate::host::input::INJECTED
    }

    pub(crate) fn is_key_injected(flags: u32, extra: usize) -> bool {
        (flags & (LLKHF_INJECTED | LLKHF_LOWER_IL_INJECTED)) != 0
            || extra == crate::host::input::INJECTED
    }

    unsafe extern "system" fn mouse_proc(code: i32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
        if code >= 0 && lparam.0 != 0 {
            let info = unsafe { &*(lparam.0 as *const MSLLHOOKSTRUCT) };
            let t = now_ms();
            let msg = wparam.0 as u32;
            if is_mouse_injected(info.flags, info.dwExtraInfo) {
                LAST_INJECTED_MOUSE_MS.store(t, std::sync::atomic::Ordering::Release);
                // 仅注入的按键/滚轮计入敏感操作注入时间戳；远端纯光标移动不应阻断本机用户物理点击安全浮窗
                if msg != WM_MOUSEMOVE {
                    LAST_INJECTED_MS.store(t, std::sync::atomic::Ordering::Release);
                }
                MOUSE_PRIORITY.with(|s| {
                    s.borrow_mut().on_injected_mouse(info.pt.x, info.pt.y, t);
                });
            } else {
                LAST_PHYSICAL_MOUSE_MS.store(t, std::sync::atomic::Ordering::Release);
                LAST_PHYSICAL_MS.store(t, std::sync::atomic::Ordering::Release);
                let privacy_blocking = crate::host::virtual_display::is_privacy_blocking();
                if matches!(
                    msg,
                    WM_LBUTTONDOWN
                        | WM_RBUTTONDOWN
                        | WM_MBUTTONDOWN
                        | WM_XBUTTONDOWN
                        | WM_MOUSEWHEEL
                        | WM_MOUSEHWHEEL
                ) {
                    if !privacy_blocking {
                        LAST_LOCAL_PRIORITY_MS.store(t, std::sync::atomic::Ordering::Release);
                    }
                } else if msg == WM_MOUSEMOVE {
                    let triggered = MOUSE_PRIORITY.with(|s| {
                        s.borrow_mut()
                            .on_physical_mouse_move(info.pt.x, info.pt.y, t, privacy_blocking)
                    });
                    if triggered {
                        LAST_LOCAL_PRIORITY_MS.store(t, std::sync::atomic::Ordering::Release);
                    }
                }
            }
        }
        unsafe { CallNextHookEx(Some(HHOOK::default()), code, wparam, lparam) }
    }

    unsafe extern "system" fn keyboard_proc(code: i32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
        if code >= 0 && lparam.0 != 0 {
            let info = unsafe { &*(lparam.0 as *const KBDLLHOOKSTRUCT) };
            let t = now_ms();
            let msg = wparam.0 as u32;
            if is_key_injected(info.flags.0, info.dwExtraInfo) {
                LAST_INJECTED_MS.store(t, std::sync::atomic::Ordering::Release);
            } else {
                LAST_PHYSICAL_MS.store(t, std::sync::atomic::Ordering::Release);
                if matches!(msg, WM_KEYDOWN | WM_SYSKEYDOWN)
                    && !crate::host::virtual_display::is_privacy_blocking()
                {
                    LAST_LOCAL_PRIORITY_MS.store(t, std::sync::atomic::Ordering::Release);
                }
            }
        }
        unsafe { CallNextHookEx(Some(HHOOK::default()), code, wparam, lparam) }
    }

    struct Hooks(Vec<HHOOK>);

    impl Hooks {
        fn install() -> Self {
            let hmod = unsafe { GetModuleHandleW(None) }
                .ok()
                .map(|m| HINSTANCE(m.0));
            let mut hooks = Vec::new();
            for (kind, proc) in [
                (
                    WH_MOUSE_LL,
                    mouse_proc as unsafe extern "system" fn(i32, WPARAM, LPARAM) -> LRESULT,
                ),
                (WH_KEYBOARD_LL, keyboard_proc),
            ] {
                if let Ok(h) = unsafe { SetWindowsHookExW(kind, Some(proc), hmod, 0) } {
                    hooks.push(h);
                }
            }
            Self(hooks)
        }
    }

    impl Drop for Hooks {
        fn drop(&mut self) {
            for h in self.0.drain(..) {
                let _ = unsafe { UnhookWindowsHookEx(h) };
            }
        }
    }

    pub fn spawn_hook_thread() {
        let _ = std::thread::Builder::new()
            .name("airhand-input-guard".into())
            .spawn(|| {
                let mut hooks: Option<Hooks> = None;
                loop {
                    if !crate::host::desktop::on_input_desktop() {
                        hooks = None;
                        crate::host::desktop::follow();
                    }
                    if hooks.is_none() {
                        hooks = Some(Hooks::install());
                    }
                    let r = unsafe {
                        MsgWaitForMultipleObjects(
                            None,
                            false,
                            Duration::from_millis(250).as_millis() as u32,
                            QS_ALLINPUT,
                        )
                    };
                    if r != WAIT_TIMEOUT {
                        let mut msg = MSG::default();
                        while unsafe { PeekMessageW(&mut msg, None, 0, 0, PM_REMOVE) }.as_bool() {
                            unsafe {
                                let _ = TranslateMessage(&msg);
                                DispatchMessageW(&msg);
                            }
                        }
                    }
                }
            });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn provenance_blocks_injected_input_and_allows_newer_physical_input() {
        // 无注入记录时放行
        assert!(verify_provenance(1_000, 0, 2_000, 1).is_ok());

        // 冷却窗口内且无更新的物理输入 -> 拒绝
        assert!(verify_provenance(1_000, 1_500, 2_000, 1).is_err());

        // 冷却窗口内但紧接着出现了更新的物理点击 -> 放行
        assert!(verify_provenance(2_100, 1_500, 2_200, 1).is_ok());

        // 即使超过冷却时间，只要活跃会话期间自最后一次注入后从未有过物理输入 -> 拒绝
        assert!(verify_provenance(1_000, 2_000, 10_000, 1).is_err());

        // 会话全部断开且冷却期已过 -> 放行本地配置
        assert!(verify_provenance(1_000, 2_000, 10_000, 0).is_ok());
    }

    #[cfg(windows)]
    #[test]
    fn win32_injected_flags_detection() {
        assert!(imp::is_mouse_injected(0x01, 0));
        assert!(imp::is_mouse_injected(0x02, 0));
        assert!(imp::is_mouse_injected(0, crate::host::input::INJECTED));
        assert!(!imp::is_mouse_injected(0, 0));

        assert!(imp::is_key_injected(0x10, 0));
        assert!(imp::is_key_injected(0x02, 0));
        assert!(imp::is_key_injected(0, crate::host::input::INJECTED));
        assert!(!imp::is_key_injected(0, 0));
    }

    #[test]
    fn mouse_ownership_requires_physical_input_or_quiet_window() {
        // 初始无物理鼠标记录：默认归属远端（浮窗保持穿透）
        assert!(!is_physical_mouse_owner(0, 0, 100));
        assert!(!is_physical_mouse_owner(0, 50, 100));

        // 本机物理鼠标最新：归属本机
        assert!(is_physical_mouse_owner(120, 100, 150));

        // 远端注入更新：立即失去本机控制权
        assert!(!is_physical_mouse_owner(120, 130, 150));
        assert!(!is_physical_mouse_owner(120, 130, 130 + MOUSE_OWNERSHIP_QUIET_MS));

        // 超过安全静音窗口且近期有物理鼠标操作：恢复本机控制权
        assert!(is_physical_mouse_owner(
            120,
            130,
            130 + MOUSE_OWNERSHIP_QUIET_MS + 1
        ));

        // 但若物理鼠标也很久没动（超过 LOCAL_PRIORITY_COOLDOWN_MS）：不恢复
        assert!(!is_physical_mouse_owner(
            120,
            130,
            120 + LOCAL_PRIORITY_COOLDOWN_MS + 1
        ));
    }

    #[test]
    fn local_priority_triggers_on_physical_actions_and_respects_threshold_privacy_and_timeout() {
        let mut st = LocalPriorityState::default();
        assert!(!st.is_active(100, false));

        // 微小抖动 (< 6px) 不触发
        assert!(!st.on_physical_mouse_move(100, 100, 100, false));
        assert!(!st.on_physical_mouse_move(103, 104, 120, false)); // 3^2 + 4^2 = 25 < 36
        assert!(!st.on_physical_mouse_move(100, 100, 140, false));
        assert!(!st.is_active(140, false));

        // 注入鼠标事件更新锚点后，1-2px 抖动仍不触发，达到 >= 6px 触发
        st.on_injected_mouse(500, 500, 200);
        assert!(!st.on_physical_mouse_move(502, 502, 210, false));
        assert!(!st.is_active(210, false));
        assert!(st.on_physical_mouse_move(506, 500, 220, false));
        assert!(st.is_active(220, false));
        assert!(st.is_active(220 + LOCAL_PRIORITY_COOLDOWN_MS, false));

        // 超时自动恢复远端控制
        assert!(!st.is_active(220 + LOCAL_PRIORITY_COOLDOWN_MS + 1, false));

        // 物理键盘按下触发，超时前持续按键顺延
        assert!(st.on_physical_key_down(3_000, false));
        assert!(st.is_active(4_000, false));
        assert!(st.on_physical_key_down(4_000, false));
        assert!(st.is_active(5_500, false));
        assert!(!st.is_active(5_501, false));

        // 物理鼠标点击/滚轮触发
        assert!(st.on_physical_mouse_action(6_000, false));
        assert!(st.is_active(6_500, false));

        // 防窥模式激活时：本机输入不触发、且当前已激活态也视为不抢占
        assert!(!st.on_physical_key_down(7_000, true));
        assert!(!st.on_physical_mouse_action(7_100, true));
        assert!(!st.on_physical_mouse_move(800, 800, 7_200, true));
        assert!(!st.is_active(7_200, true));
    }
}
