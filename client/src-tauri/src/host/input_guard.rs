//! 第 2 层防反控自保：OS 内核物理输入来源校验（`LLMHF_INJECTED` / `LLKHF_INJECTED`）。
//!
//! 当存在活跃远控会话时，宿主机触发敏感安全操作（设置/清除固定密码、开启 `admin_uac`、
//! 撤销或修改安全策略、在控制浮窗点击“允许控制”/升级控制权）前校验最近输入事件，
//! 若检测到注入来源则拒绝执行，确保敏感授权只能由本机物理键鼠操作触发。

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

use airhand_link::Problem;

/// 注入输入之后的冷却窗口（毫秒）：只要在该窗口内出现过未跟随物理输入的注入事件，
/// 就禁止触发敏感安全操作。
pub const INJECTED_COOLDOWN_MS: u64 = 1500;

/// 本地真实物理键鼠输入后的抢占保护窗口（毫秒）：窗口内暂停注入非释放类远端输入，
/// 避免远端操作与本机用户抢夺鼠标/键盘。
pub const LOCAL_PREEMPT_MS: u64 = 1500;

static LAST_PHYSICAL_MS: AtomicU64 = AtomicU64::new(0);
static LAST_INJECTED_MS: AtomicU64 = AtomicU64::new(0);
static HOOK_STARTED: AtomicBool = AtomicBool::new(false);

fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64)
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

/// 标记确认的物理输入时间戳（调试或底层钩子回调使用）。
#[allow(dead_code)]
pub fn note_physical_input() {
    LAST_PHYSICAL_MS.store(now_ms(), Ordering::Release);
}

/// 纯函数判定当前远端注入批次是否应因近期本机真实物理键鼠输入而抢占退让。
/// `release_only` 始终放行，确保断连/松键不会造成按键卡住。
pub fn should_preempt_for_local_input(release_only: bool, last_physical_ms: u64, now: u64) -> bool {
    if release_only || last_physical_ms == 0 {
        return false;
    }
    now.saturating_sub(last_physical_ms) < LOCAL_PREEMPT_MS
}

/// 运行时检查是否处于本地实体输入 1.5s 抢占窗口内。
#[allow(dead_code)]
pub fn local_input_preempting(release_only: bool) -> bool {
    if crate::dev_ui_test_enabled() {
        return false;
    }
    let phys = LAST_PHYSICAL_MS.load(Ordering::Acquire);
    should_preempt_for_local_input(release_only, phys, now_ms())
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
    use super::{LAST_INJECTED_MS, LAST_PHYSICAL_MS, now_ms};
    use windows::Win32::Foundation::{LPARAM, LRESULT, WPARAM};
    use windows::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows::Win32::UI::WindowsAndMessaging::{
        CallNextHookEx, DispatchMessageW, GetMessageW, HHOOK, KBDLLHOOKSTRUCT, MSG,
        MSLLHOOKSTRUCT, SetWindowsHookExW, TranslateMessage, UnhookWindowsHookEx, WH_KEYBOARD_LL,
        WH_MOUSE_LL, WM_MOUSEMOVE,
    };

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
            if is_mouse_injected(info.flags, info.dwExtraInfo) {
                // 仅注入的按键/滚轮计入注入时间戳；远端纯光标移动不应阻断本机用户物理点击安全浮窗
                if wparam.0 as u32 != WM_MOUSEMOVE {
                    LAST_INJECTED_MS.store(t, std::sync::atomic::Ordering::Release);
                }
            } else {
                LAST_PHYSICAL_MS.store(t, std::sync::atomic::Ordering::Release);
            }
        }
        unsafe { CallNextHookEx(Some(HHOOK::default()), code, wparam, lparam) }
    }

    unsafe extern "system" fn keyboard_proc(code: i32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
        if code >= 0 && lparam.0 != 0 {
            let info = unsafe { &*(lparam.0 as *const KBDLLHOOKSTRUCT) };
            let t = now_ms();
            if is_key_injected(info.flags.0, info.dwExtraInfo) {
                LAST_INJECTED_MS.store(t, std::sync::atomic::Ordering::Release);
            } else {
                LAST_PHYSICAL_MS.store(t, std::sync::atomic::Ordering::Release);
            }
        }
        unsafe { CallNextHookEx(Some(HHOOK::default()), code, wparam, lparam) }
    }

    pub fn spawn_hook_thread() {
        let _ = std::thread::Builder::new()
            .name("airhand-input-guard".into())
            .spawn(|| unsafe {
                let hmod = GetModuleHandleW(None).ok().map(|h| h.into());
                let hm = SetWindowsHookExW(WH_MOUSE_LL, Some(mouse_proc), hmod, 0);
                let hk = SetWindowsHookExW(WH_KEYBOARD_LL, Some(keyboard_proc), hmod, 0);
                let mut msg = MSG::default();
                while GetMessageW(&mut msg, None, 0, 0).as_bool() {
                    let _ = TranslateMessage(&msg);
                    DispatchMessageW(&msg);
                }
                if let Ok(h) = hm {
                    let _ = UnhookWindowsHookEx(h);
                }
                if let Ok(h) = hk {
                    let _ = UnhookWindowsHookEx(h);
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

    #[test]
    fn local_physical_input_preempts_remote_injection_for_1500ms() {
        // 未检测到物理输入时不抢占
        assert!(!should_preempt_for_local_input(false, 0, 5_000));
        // 1.5s 窗口内抢占非释放远端输入
        assert!(should_preempt_for_local_input(false, 1_000, 1_000));
        assert!(should_preempt_for_local_input(false, 1_000, 2_499));
        // 释放类事件始终放行，防止卡键
        assert!(!should_preempt_for_local_input(true, 1_000, 1_200));
        // 达到或超过 1.5s 后恢复远端控制
        assert!(!should_preempt_for_local_input(false, 1_000, 2_500));
        assert!(!should_preempt_for_local_input(false, 1_000, 5_000));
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
}
