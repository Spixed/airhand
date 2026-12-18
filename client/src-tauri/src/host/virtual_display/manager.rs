//! 管理虚拟显示器的线程（Windows）：每一轮看一眼现在的样子，按 [`Plan`] 走一步（见 `super::plan`）。
//!
//! 有会话的时候第一个会话加入时启动，进程退出时（[`super::shutdown`]）恢复原样再结束。改显示设置、启用停用设备
//! 都要几百毫秒到几秒，放在自己的线程上，不挡会话的任务；改完了告诉会话（`Hub::displays`），
//! 会话马上重新列出显示器，不等定时检查。

use std::time::{Duration, Instant};

use tracing::{debug, info, warn};

use super::block::Blocker;
use super::plan::{Plan, Step, Wants};
use super::{HUB, device, fail, topology};
use crate::host::desktop;

/// 有事的时候多久看一次（启用之后等它出来、改完设置之后看结果）
const BUSY: Duration = Duration::from_millis(500);
/// 有会话的时候多久看一次（发现显示器关了电源）
const WATCH: Duration = Duration::from_secs(1);
/// 没事的时候多久看一次（有会话加入、开关防窥都会马上叫醒它）
const IDLE: Duration = Duration::from_secs(30);
/// 启用之后这么久虚拟显示器还没出来，防窥就算失败
const APPEAR: Duration = Duration::from_secs(15);
/// 查不到显示设置时，先这么多次每 [`BUSY`] 再看一次，之后每 5 秒
const LOOK_TRIES: u32 = 10;
/// 连着这么多轮都要"只留虚拟显示器"（改不成，或者改完了又被放回去），防窥就算失败
const MAX_FAILURES: u32 = 4;

/// 计算一次虚拟显示器 `apply_mode` 失败后的重试状态：最多重试 3 次，达到上限才标记放弃。
const MAX_MODE_RETRIES: u32 = 3;
/// 启用虚拟显示器后的稳定观察窗：此期间即便已切换成功也继续复核，防止 Windows 延迟套用历史显示配置弹回 1080p@60。
const MODE_SETTLE: Duration = Duration::from_secs(5);
/// 检测到虚拟显示器分辨率漂移后重新下发模式的最小冷却间隔，避免驱动重置或异常时死循环刷屏。
const MODE_DRIFT_COOLDOWN: Duration = Duration::from_secs(5);

fn next_mode_retry(retries: u32) -> (u32, bool) {
    let next = retries.saturating_add(1);
    (next, next >= MAX_MODE_RETRIES)
}

fn is_mode_drifted(current: super::Mode, target: super::Mode) -> bool {
    (current.width, current.height) != (target.width, target.height)
}

#[allow(clippy::too_many_arguments)]
fn should_recover_mode_drift(
    virtual_active: bool,
    physical_active: bool,
    isolated: bool,
    mode_set: bool,
    mode_retries: u32,
    current: Option<super::Mode>,
    target: super::Mode,
    last_apply_at: Option<Instant>,
    now: Instant,
) -> bool {
    if !virtual_active || !mode_set || (physical_active && !isolated) {
        return false;
    }
    if mode_retries >= MAX_MODE_RETRIES {
        return false;
    }
    if last_apply_at.is_some_and(|t| now.saturating_duration_since(t) < MODE_DRIFT_COOLDOWN) {
        return false;
    }
    current.is_some_and(|cur| is_mode_drifted(cur, target))
}

fn should_apply_mode(
    mode_set: bool,
    mode_retries: u32,
    enabled_at: Option<Instant>,
    now: Instant,
) -> bool {
    if mode_retries >= MAX_MODE_RETRIES {
        return false;
    }
    if !mode_set {
        return true;
    }
    enabled_at.is_some_and(|t| now.saturating_duration_since(t) < MODE_SETTLE)
}

pub(super) fn spawn() {
    if let Err(e) = std::thread::Builder::new()
        .name("airhand-virtual-display".into())
        .spawn(run)
    {
        warn!("can't start the virtual display manager: {e}");
        let mut w = HUB.wants.lock().unwrap();
        w.running = false;
    }
}

fn bump() {
    HUB.displays.send_modify(|g| *g = g.wrapping_add(1));
}

fn run() {
    // 最近看到的本机主显示器的分辨率：启动时加载上次持久化模式（合盖启动时保留原分辨率）
    let mut mode = device::load_last_mode().unwrap_or_default();
    info!(?mode, "virtual display manager started");
    let mut plan = Plan::new(device::was_isolated());
    let mut blocker: Option<Blocker> = None;
    let mut enabled_at: Option<Instant> = None;
    let mut failures = 0u32;
    // 连着几次查不到显示设置了
    let mut look_failures = 0u32;
    // 这次启用之后已经把虚拟显示器换成了 `mode`（及失败重试计数）
    let mut mode_set = false;
    let mut mode_retries = 0u32;
    let mut last_mode_apply_at: Option<Instant> = None;
    let mut was_active = false;
    let mut woken = false;
    let mut last_snapshot: Option<(Wants, super::plan::Facts, Step)> = None;
    let mut last_dxgi_count: Option<usize> = None;
    loop {
        let round_woken = std::mem::take(&mut woken);
        let now = Instant::now();
        let (wants, stopping) = {
            let w = HUB.wants.lock().unwrap();
            let wants = Wants {
                privacy: w.privacy(now),
                sessions: w.sessions(now),
            };
            (wants, w.stopping)
        };
        // 要退出了：什么都不要了，恢复原样
        let wants = if stopping { Wants::default() } else { wants };
        let active = wants.privacy || wants.sessions;
        if active && !was_active {
            look_failures = 0;
        }
        was_active = active;
        if wants.privacy && blocker.is_none() {
            blocker = Some(Blocker::start());
        } else if !wants.privacy {
            blocker = None;
        }
        desktop::follow();
        let facts_res: anyhow::Result<super::plan::Facts> = match device::enabled() {
            Ok(enabled) => match topology::facts(enabled) {
                Ok(f) => Ok(f),
                Err(e) => {
                    let dxgi_empty = (wants.sessions || wants.privacy)
                        && !enabled
                        && crate::host::capture::displays().is_empty();
                    if let Some(f) = fallback_headless_facts(wants, enabled, dxgi_empty) {
                        info!(
                            error = %e,
                            "QueryDisplayConfig failed while headless (DXGI empty); falling back to empty facts to enable virtual display"
                        );
                        Ok(f)
                    } else {
                        Err(e)
                    }
                }
            },
            Err(e) => Err(e),
        };
        let mut facts = match facts_res {
            Ok(f) => {
                look_failures = 0;
                f
            }
            Err(e) => {
                look_failures += 1;
                if look_failures == 1 || look_failures.is_multiple_of(LOOK_TRIES) {
                    warn!("can't look at the displays: {e:#}");
                }
                // 设备没了（例如刚在卸载时删掉了）：不再管了，下一个会话加入时重新看能不能用
                if stopping || !device::usable() {
                    break;
                }
                // 插拔显示器的那一下常常查不到（实测拔掉 HDMI 时 `ERROR_GEN_FAILURE`），马上就好：很快再看，
                // 不然补屏要晚好几秒。一直查不到就慢下来；被新会话/开关主动 poke 唤醒时立即清零退避计数
                let delay = error_backoff_period(look_failures);
                if wait(delay) {
                    look_failures = 0;
                    woken = true;
                } else {
                    woken = round_woken;
                }
                continue;
            }
        };
        if !facts.enabled {
            enabled_at = None;
            mode_set = false;
            mode_retries = 0;
            last_mode_apply_at = None;
        }
        let dxgi_count = if wants.sessions && !facts.enabled && facts.physical_active {
            let count = crate::host::capture::displays().len();
            if reconcile_physical_active(wants, &mut facts, count == 0) {
                info!(
                    dxgi_count = count,
                    "QueryDisplayConfig reported physical_active but DXGI has no captureable displays; forcing virtual display fill-in"
                );
            }
            Some(count)
        } else {
            None
        };
        if facts.physical_active
            && !plan.isolated
            && let Some(m) = topology::primary_mode()
            && m != mode
        {
            mode = m;
            device::save_last_mode(m);
        }
        let step = plan.step(wants, &facts, now);
        let changed = last_snapshot.as_ref() != Some(&(wants, facts.clone(), step))
            || last_dxgi_count != dxgi_count;
        if round_woken || changed {
            if let Some(dxgi_count) = dxgi_count {
                debug!(
                    dxgi_count,
                    dxgi_empty = dxgi_count == 0,
                    woken = round_woken,
                    "virtual_display dxgi display check"
                );
            }
            debug!(
                ?wants,
                ?facts,
                ?step,
                woken = round_woken,
                look_failures,
                "virtual_display tick"
            );
            last_snapshot = Some((wants, facts.clone(), step));
            last_dxgi_count = dxgi_count;
        }
        let mut busy = true;
        match step {
            Step::Idle => {
                busy = false;
                failures = 0;
                let mut recovering_drift = false;
                if facts.virtual_active
                    && mode_set
                    && (!facts.physical_active || plan.isolated)
                    && mode_retries < MAX_MODE_RETRIES
                    && last_mode_apply_at
                        .is_none_or(|t| now.saturating_duration_since(t) >= MODE_DRIFT_COOLDOWN)
                {
                    let current = topology::virtual_current_mode();
                    if should_recover_mode_drift(
                        facts.virtual_active,
                        facts.physical_active,
                        plan.isolated,
                        mode_set,
                        mode_retries,
                        current,
                        mode,
                        last_mode_apply_at,
                        now,
                    ) {
                        info!(
                            ?current,
                            target = ?mode,
                            "virtual display resolution drifted; reapplying target mode"
                        );
                        mode_set = false;
                        mode_retries = 0;
                        recovering_drift = true;
                    }
                }
                if facts.virtual_active && should_apply_mode(mode_set, mode_retries, enabled_at, now) {
                    last_mode_apply_at = Some(now);
                    match topology::apply_mode(mode) {
                        Ok(true) => {
                            mode_set = true;
                            mode_retries = 0;
                            if recovering_drift {
                                bump();
                            }
                        }
                        Ok(false) => {}
                        Err(e) => {
                            let (next, give_up) = next_mode_retry(mode_retries);
                            mode_retries = next;
                            if give_up {
                                warn!(
                                    ?mode,
                                    retries = mode_retries,
                                    "giving up applying virtual display mode: {e:#}"
                                );
                                mode_set = true;
                            } else {
                                debug!(
                                    ?mode,
                                    retry = mode_retries,
                                    max = MAX_MODE_RETRIES,
                                    "virtual display apply_mode failed, will retry: {e:#}"
                                );
                            }
                        }
                    }
                }
            }
            Step::Wait => {
                // 不是这里启用的（进程启动之前就启用着）：从现在算起
                let since = *enabled_at.get_or_insert(now);
                if wants.privacy && now.duration_since(since) > APPEAR {
                    // 看得出是没出来，还是出来了没认出来（#50）
                    info!("displays: {}", topology::describe());
                    fail("the virtual display didn't show up".into());
                }
            }
            Step::Enable => {
                info!(?mode, "enabling the virtual display");
                if let Err(e) = device::write_settings(mode) {
                    warn!("{e:#}");
                }
                match device::set_enabled(true) {
                    Ok(()) => {
                        enabled_at = Some(now);
                        mode_set = false;
                        mode_retries = 0;
                        last_mode_apply_at = None;
                        bump();
                    }
                    Err(e) => {
                        warn!("{e:#}");
                        if wants.privacy {
                            fail(crate::host::capture::wire_detail(&e));
                        }
                    }
                }
            }
            Step::Disable => {
                info!("disabling the virtual display");
                match device::set_enabled(false) {
                    Ok(()) => {
                        enabled_at = None;
                        mode_set = false;
                        mode_retries = 0;
                        last_mode_apply_at = None;
                        bump();
                    }
                    Err(e) => {
                        warn!("{e:#}, trying again in a moment");
                        plan.disable_failed(Instant::now());
                    }
                }
            }
            // 停用刚失败过：等着再试（要退出了也等：不然虚拟显示器就留在桌面上了）
            Step::Backoff => {}
            Step::Isolate => {
                info!("privacy mode: only the virtual display stays on the desktop");
                // 先记下来：改到一半进程没了，下次启动按它恢复
                device::set_isolated(true);
                // 连着好几次都没改成（报错，或者改完了 Windows 又把本机的显示器放回了桌面）：算失败
                failures += 1;
                let r = topology::isolate();
                if r.is_ok() {
                    plan.isolated = true;
                    mode_set = false;
                    bump();
                }
                if let Err(e) = &r {
                    warn!("{e:#}");
                }
                // 改成了的这一次先不算：下一轮看它留没留住
                let give_up = match &r {
                    Err(_) => failures >= MAX_FAILURES,
                    Ok(()) => failures > MAX_FAILURES,
                };
                if give_up {
                    info!("displays: {}", topology::describe());
                    fail(match r {
                        Err(e) => crate::host::capture::wire_detail(&e),
                        Ok(()) => "Windows keeps putting the local displays back".into(),
                    });
                }
            }
            Step::Prune => {
                // 不记进注册表（不是防窥）：进程意外退出之后停用虚拟显示器就够了，Windows 记着的设置没动过
                info!(
                    "the local display was unplugged but is still on the desktop, leaving only the virtual display"
                );
                match topology::isolate() {
                    Ok(()) => {
                        mode_set = false;
                        bump();
                    }
                    Err(e) => warn!("{e:#}"),
                }
            }
            Step::Restore => {
                info!("restoring the local displays");
                if let Err(e) = topology::restore() {
                    // 没关系：停用虚拟显示器的时候 Windows 已经把本机的显示器放回去了
                    info!("{e:#}");
                }
                plan.isolated = false;
                device::set_isolated(false);
                bump();
            }
        }
        // 只留着虚拟显示器、本机的显示器都撤下了，才算开着
        {
            let mut w = HUB.wants.lock().unwrap();
            let on = plan.isolated && step == Step::Idle && w.privacy(now);
            if w.on != on {
                w.on = on;
                if on {
                    info!("privacy mode is on");
                }
            }
            super::publish(&w);
            if stopping && step == Step::Idle {
                break;
            }
        }
        let period = loop_period(busy, wants, facts.enabled);
        if wait(period) {
            look_failures = 0;
            woken = true;
        }
    }
    drop(blocker);
    let mut w = HUB.wants.lock().unwrap();
    w.running = false;
    w.on = false;
    w.usable = device::usable();
    super::publish(&w);
    HUB.wake.notify_all();
    info!("virtual display manager stopped");
}

/// 当设备已停用且有会话/防窥需求，但 `topology::facts` 因系统无活动显示器报错时，
/// 只要 DXGI（`capture::displays()`）也确实为空，就回退为空 `Facts` 让状态机立刻执行 `Step::Enable`。
fn fallback_headless_facts(
    wants: Wants,
    enabled: bool,
    dxgi_empty: bool,
) -> Option<super::plan::Facts> {
    ((wants.sessions || wants.privacy) && !enabled && dxgi_empty).then(|| super::plan::Facts {
        enabled: false,
        ..Default::default()
    })
}

/// 对齐 `QueryDisplayConfig` 与 DXGI 实际可采集显示器口径：
/// 合盖/息屏场景下 `QueryDisplayConfig` 可能仍把内屏标记为 `physical_active = true`，
/// 但 DXGI（`capture::displays()`）返回为空；此时强行按无物理屏处理，触发补屏。
fn reconcile_physical_active(
    wants: Wants,
    facts: &mut super::plan::Facts,
    dxgi_empty: bool,
) -> bool {
    if wants.sessions && !facts.enabled && facts.physical_active && dxgi_empty {
        facts.physical_active = false;
        return true;
    }
    false
}

fn error_backoff_period(look_failures: u32) -> Duration {
    if look_failures < LOOK_TRIES {
        BUSY
    } else {
        Duration::from_secs(5)
    }
}

fn loop_period(busy: bool, wants: Wants, enabled: bool) -> Duration {
    if busy {
        BUSY
    } else if wants.privacy || wants.sessions || enabled {
        WATCH
    } else {
        IDLE
    }
}

/// 等 `period`，有人叫醒（会话加入、离开，开关防窥，要退出了）就提前回来；返回是否被主动叫醒（`poke`）
fn wait(period: Duration) -> bool {
    let mut w = HUB.wants.lock().unwrap();
    if w.stopping {
        // 要退出了：只差恢复原样那几步，不等太久（出了错也不空转）
        drop(w);
        std::thread::sleep(Duration::from_millis(200));
        return false;
    }
    let mut woken = w.poked;
    if !w.poked {
        w = HUB
            .wake
            .wait_timeout_while(w, period, |w| !w.poked && !w.stopping)
            .unwrap()
            .0;
        woken = w.poked;
    }
    w.poked = false;
    woken
}

/// 进程启动时、卸载时：上次没恢复的恢复掉（停用虚拟显示器；撤下过本机的显示器的话按 Windows 记着的设置恢复）
pub(super) fn recover() {
    desktop::follow();
    match device::enabled() {
        Ok(true) => {
            info!("the virtual display was left enabled, disabling it");
            if let Err(e) = device::set_enabled(false) {
                warn!("{e:#}");
            }
        }
        Ok(false) => {}
        Err(e) => warn!("{e:#}"),
    }
    if device::was_isolated() {
        info!("the local displays were left off by privacy mode, restoring them");
        if let Err(e) = topology::restore() {
            warn!("{e:#}");
        }
        device::set_isolated(false);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn poke_wakes_wait_and_error_backoff_resets() {
        assert_eq!(error_backoff_period(1), BUSY);
        assert_eq!(error_backoff_period(LOOK_TRIES - 1), BUSY);
        assert_eq!(error_backoff_period(LOOK_TRIES), Duration::from_secs(5));
        assert_eq!(
            loop_period(false, Wants { privacy: false, sessions: true }, false),
            WATCH
        );
        assert_eq!(loop_period(false, Wants::default(), false), IDLE);
        assert_eq!(loop_period(true, Wants::default(), false), BUSY);

        // 被 poke 预先置位或线程间 poke 叫醒后，wait 返回 true 且清掉 poked 标志
        {
            let mut w = HUB.wants.lock().unwrap();
            w.poked = true;
        }
        assert!(wait(Duration::from_millis(50)));
        assert!(!HUB.wants.lock().unwrap().poked);
    }

    #[test]
    fn dxgi_empty_reconciles_phantom_physical_active_to_enable_virtual_display() {
        let t0 = Instant::now();
        let session_wants = Wants {
            privacy: false,
            sessions: true,
        };
        let mut facts = super::super::plan::Facts {
            enabled: false,
            physical_active: true,
            ..Default::default()
        };

        // DXGI 非空时保持 physical_active=true，不拉起虚拟屏
        assert!(!reconcile_physical_active(session_wants, &mut facts, false));
        assert!(facts.physical_active);
        assert_eq!(Plan::default().step(session_wants, &facts, t0), Step::Idle);

        // DXGI 为空且虚拟屏关闭、有会话时：置 physical_active=false，立即触发 Step::Enable
        assert!(reconcile_physical_active(session_wants, &mut facts, true));
        assert!(!facts.physical_active);
        assert_eq!(
            Plan::default().step(session_wants, &facts, t0),
            Step::Enable
        );

        // 虚拟屏已启用或无会话时，不误改 physical_active
        let mut enabled_facts = super::super::plan::Facts {
            enabled: true,
            physical_active: true,
            ..Default::default()
        };
        assert!(!reconcile_physical_active(session_wants, &mut enabled_facts, true));
        assert!(enabled_facts.physical_active);

        let mut nobody_facts = super::super::plan::Facts {
            enabled: false,
            physical_active: true,
            ..Default::default()
        };
        assert!(!reconcile_physical_active(Wants::default(), &mut nobody_facts, true));
        assert!(nobody_facts.physical_active);
    }

    #[test]
    fn headless_facts_fallback_enables_virtual_display() {
        let t0 = Instant::now();
        let session_wants = Wants {
            privacy: false,
            sessions: true,
        };
        let privacy_wants = Wants {
            privacy: true,
            sessions: true,
        };

        let fallback = fallback_headless_facts(session_wants, false, true)
            .expect("should return empty facts when session active, disabled, and DXGI empty");
        assert!(!fallback.enabled);
        assert!(!fallback.physical_active);
        assert_eq!(
            Plan::default().step(session_wants, &fallback, t0),
            Step::Enable
        );

        let privacy_fallback = fallback_headless_facts(privacy_wants, false, true)
            .expect("should also allow privacy mode to enable virtual display");
        assert_eq!(
            Plan::default().step(privacy_wants, &privacy_fallback, t0),
            Step::Enable
        );

        assert_eq!(fallback_headless_facts(session_wants, true, true), None);
        assert_eq!(fallback_headless_facts(session_wants, false, false), None);
        assert_eq!(fallback_headless_facts(Wants::default(), false, true), None);
    }

    #[test]
    fn mode_retry_gives_up_after_three_failures() {
        assert_eq!(next_mode_retry(0), (1, false));
        assert_eq!(next_mode_retry(1), (2, false));
        assert_eq!(next_mode_retry(2), (3, true));
    }

    #[test]
    fn mode_settle_rechecks_within_window_and_stops_after_limit() {
        let t0 = Instant::now();
        // 未设置前必须尝试
        assert!(should_apply_mode(false, 0, Some(t0), t0));
        assert!(should_apply_mode(false, 0, None, t0));

        // 已设置但在 5 秒稳定观察窗内：仍复核，防止 Windows 延迟弹回 1080p@60
        assert!(should_apply_mode(
            true,
            0,
            Some(t0),
            t0 + Duration::from_secs(2)
        ));
        assert!(should_apply_mode(
            true,
            0,
            Some(t0),
            t0 + Duration::from_millis(4999)
        ));

        // 超过 5 秒观察窗且已设置：不再重复调用
        assert!(!should_apply_mode(true, 0, Some(t0), t0 + MODE_SETTLE));
        assert!(!should_apply_mode(true, 0, None, t0));

        // 达到最大失败次数后停止重试（即便在观察窗内且 !mode_set）
        assert!(!should_apply_mode(
            false,
            MAX_MODE_RETRIES,
            Some(t0),
            t0 + Duration::from_secs(1)
        ));
        assert!(!should_apply_mode(
            true,
            MAX_MODE_RETRIES,
            Some(t0),
            t0 + Duration::from_secs(1)
        ));
    }

    #[test]
    fn mode_drift_recovery_detects_resolution_reset_with_cooldown_and_retry_guard() {
        let t0 = Instant::now();
        let target = super::super::Mode {
            width: 2560,
            height: 1600,
            hz: 60,
        };
        let drifted = super::super::Mode {
            width: 1920,
            height: 1080,
            hz: 60,
        };
        let same_res_diff_hz = super::super::Mode {
            width: 2560,
            height: 1600,
            hz: 120,
        };

        // 驱动重置导致分辨率漂移且已过冷却窗：触发重新套用
        assert!(should_recover_mode_drift(
            true,
            false,
            false,
            true,
            0,
            Some(drifted),
            target,
            Some(t0),
            t0 + MODE_DRIFT_COOLDOWN,
        ));
        // 防窥隔离模式下即使有物理屏标记也允许恢复
        assert!(should_recover_mode_drift(
            true,
            true,
            true,
            true,
            0,
            Some(drifted),
            target,
            None,
            t0,
        ));

        // 宽高一致仅刷新率不同不算分辨率漂移
        assert!(!should_recover_mode_drift(
            true,
            false,
            false,
            true,
            0,
            Some(same_res_diff_hz),
            target,
            None,
            t0,
        ));

        // 冷却窗内不频繁触发
        assert!(!should_recover_mode_drift(
            true,
            false,
            false,
            true,
            0,
            Some(drifted),
            target,
            Some(t0),
            t0 + MODE_DRIFT_COOLDOWN - Duration::from_millis(1),
        ));

        // 已达最大重试次数（放弃态）不再死循环恢复
        assert!(!should_recover_mode_drift(
            true,
            false,
            false,
            true,
            MAX_MODE_RETRIES,
            Some(drifted),
            target,
            Some(t0),
            t0 + Duration::from_secs(60),
        ));

        // 非隔离且仍有物理活跃屏、或虚拟屏未激活/未曾设置过模式/读取失败：不触发
        assert!(!should_recover_mode_drift(
            true,
            true,
            false,
            true,
            0,
            Some(drifted),
            target,
            None,
            t0,
        ));
        assert!(!should_recover_mode_drift(
            false,
            false,
            false,
            true,
            0,
            Some(drifted),
            target,
            None,
            t0,
        ));
        assert!(!should_recover_mode_drift(
            true,
            false,
            false,
            false,
            0,
            Some(drifted),
            target,
            None,
            t0,
        ));
        assert!(!should_recover_mode_drift(
            true,
            false,
            false,
            true,
            0,
            None,
            target,
            None,
            t0,
        ));
    }
}
