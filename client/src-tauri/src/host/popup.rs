//! 宿主机右下角实时安全控制浮窗（Task 3 & Layer 5）。
//!
//! * 有活跃远控会话（包含等待本机确认的会话）时，在主显示器工作区右下角展示紧凑置顶控制浮窗；
//! * Windows 上启用 `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)`，macOS 上启用
//!   `NSWindowSharingNone`，防止控制端通过远程画面采集到或点击到宿主机浮窗；
//! * 监听移动事件并配合会话期周期校验（第 5 层自保），保证浮窗始终处于 `TopMost` 且不被拖出工作区。

use std::sync::atomic::{AtomicIsize, Ordering};
use std::time::Duration;

use tauri::{AppHandle, Manager, PhysicalPosition, PhysicalSize, WebviewUrl, WebviewWindow, WebviewWindowBuilder, WindowEvent};
use tracing::warn;

use crate::status::StatusHub;

pub const HOST_POPUP_LABEL: &str = "host-popup";

const POPUP_WIDTH: i32 = 344;
const POPUP_MARGIN: i32 = 16;

static POPUP_HWND: AtomicIsize = AtomicIsize::new(0);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct WorkArea {
    pub left: i32,
    pub top: i32,
    pub right: i32,
    pub bottom: i32,
}

impl WorkArea {
    pub fn width(self) -> i32 {
        (self.right - self.left).max(1)
    }

    pub fn height(self) -> i32 {
        (self.bottom - self.top).max(1)
    }
}

/// 将浮窗左上角坐标钳制在主工作区（`SPI_GETWORKAREA`）范围内，确保不会被拖出屏幕或遮挡失控。
pub fn clamp_to_work_area(x: i32, y: i32, width: i32, height: i32, area: WorkArea) -> (i32, i32) {
    let max_x = (area.right - width).max(area.left);
    let max_y = (area.bottom - height).max(area.top);
    (x.clamp(area.left, max_x), y.clamp(area.top, max_y))
}

/// 计算右下角停靠坐标（含边距，已做工作区钳制）。
pub fn bottom_right_position(width: i32, height: i32, area: WorkArea) -> (i32, i32) {
    let x = area.right - width - POPUP_MARGIN;
    let y = area.bottom - height - POPUP_MARGIN;
    clamp_to_work_area(x, y, width, height, area)
}

pub fn popup_height_for(controller_count: usize) -> i32 {
    let rows = controller_count.clamp(1, 3) as i32;
    68 + rows * 114
}

#[cfg(windows)]
pub fn current_hwnd() -> Option<isize> {
    let v = POPUP_HWND.load(Ordering::Acquire);
    (v != 0).then_some(v)
}

fn primary_work_area(app: &AppHandle) -> WorkArea {
    #[cfg(windows)]
    if let Some(area) = win_impl::work_area() {
        return area;
    }
    if let Ok(Some(m)) = app.primary_monitor() {
        let wa = m.work_area();
        return WorkArea {
            left: wa.position.x,
            top: wa.position.y,
            right: wa.position.x + wa.size.width as i32,
            bottom: wa.position.y + wa.size.height as i32,
        };
    }
    WorkArea {
        left: 0,
        top: 0,
        right: 1920,
        bottom: 1040,
    }
}

fn apply_protection(window: &WebviewWindow, area: WorkArea) {
    let _ = window.set_always_on_top(true);
    let _ = window.set_minimizable(false);

    #[cfg(windows)]
    if let Ok(hwnd) = window.hwnd() {
        POPUP_HWND.store(hwnd.0 as isize, Ordering::Release);
        win_impl::protect(hwnd.0 as isize, area);
    }

    #[cfg(target_os = "macos")]
    mac_impl::exclude_from_capture(window);

    // 统一在各平台钳制到主工作区
    if let (Ok(pos), Ok(size)) = (window.outer_position(), window.outer_size()) {
        let (cx, cy) = clamp_to_work_area(
            pos.x,
            pos.y,
            size.width as i32,
            size.height as i32,
            area,
        );
        if cx != pos.x || cy != pos.y {
            let _ = window.set_position(PhysicalPosition::new(cx, cy));
        }
    }
}

fn ensure_popup(app: &AppHandle, count: usize) -> Option<WebviewWindow> {
    let area = primary_work_area(app);
    let h = popup_height_for(count);
    let (dx, dy) = bottom_right_position(POPUP_WIDTH, h, area);

    if let Some(w) = app.get_webview_window(HOST_POPUP_LABEL) {
        let _ = w.set_size(PhysicalSize::new(POPUP_WIDTH as u32, h as u32));
        apply_protection(&w, area);
        let _ = w.show();
        return Some(w);
    }

    let builder = WebviewWindowBuilder::new(
        app,
        HOST_POPUP_LABEL,
        WebviewUrl::App("host-popup.html".into()),
    )
    .title("Airhand Security Control")
    .inner_size(POPUP_WIDTH as f64, h as f64)
    .position(dx as f64, dy as f64)
    .decorations(false)
    .transparent(true)
    .always_on_top(true)
    .minimizable(false)
    .maximizable(false)
    .resizable(false)
    .closable(false)
    .skip_taskbar(true)
    .visible(false);

    let window = match builder.build() {
        Ok(w) => w,
        Err(e) => {
            warn!("failed to create host floating popup: {e}");
            return None;
        }
    };

    let _ = window.set_position(PhysicalPosition::new(dx, dy));
    apply_protection(&window, area);
    let _ = window.show();

    let app_for_move = app.clone();
    let win_for_move = window.clone();
    window.on_window_event(move |event| {
        if let WindowEvent::Moved(_) = event {
            let area = primary_work_area(&app_for_move);
            apply_protection(&win_for_move, area);
        }
    });

    Some(window)
}

fn close_popup(app: &AppHandle) {
    POPUP_HWND.store(0, Ordering::Release);
    if let Some(w) = app.get_webview_window(HOST_POPUP_LABEL) {
        let _ = w.destroy();
    }
}

/// 启动浮窗状态监听与第 5 层自保定时巡检任务（置顶状态 + 工作区坐标校验）。
pub fn start(app: AppHandle, hub: StatusHub) {
    tauri::async_runtime::spawn(async move {
        let mut rx = hub.subscribe();
        let mut guard_tick = tokio::time::interval(Duration::from_secs(2));
        guard_tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
        loop {
            let host = rx.borrow_and_update().host.clone();
            let active = !host.controllers.is_empty();
            let app_c = app.clone();
            if active {
                let count = host.controllers.len();
                let snapshot = crate::build_host_state_snapshot(&host);
                let _ = app.run_on_main_thread(move || {
                    if let Some(w) = ensure_popup(&app_c, count)
                        && let Ok(json) = serde_json::to_string(&snapshot)
                    {
                        let _ = w.eval(&format!(
                            "window.__updateHostPopup && window.__updateHostPopup({json});"
                        ));
                    }
                });
            } else {
                let _ = app.run_on_main_thread(move || {
                    close_popup(&app_c);
                });
            }
            tokio::select! {
                res = rx.changed() => {
                    if res.is_err() {
                        break;
                    }
                }
                _ = guard_tick.tick() => {
                    // 第 5 层：会话存在期间定期强约束 TopMost 与工作区边界
                    if !rx.borrow().host.controllers.is_empty() {
                        let app_g = app.clone();
                        let _ = app.run_on_main_thread(move || {
                            if let Some(w) = app_g.get_webview_window(HOST_POPUP_LABEL) {
                                let area = primary_work_area(&app_g);
                                apply_protection(&w, area);
                            }
                        });
                    }
                }
            }
        }
    });
}

#[cfg(windows)]
mod win_impl {
    use super::WorkArea;
    use windows::Win32::Foundation::{HWND, RECT};
    use windows::Win32::UI::WindowsAndMessaging::{
        HWND_TOPMOST, SPI_GETWORKAREA, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
        SetWindowDisplayAffinity, SetWindowPos, SystemParametersInfoW, SYSTEM_PARAMETERS_INFO_UPDATE_FLAGS,
        WDA_EXCLUDEFROMCAPTURE,
    };

    pub fn work_area() -> Option<WorkArea> {
        let mut rc = RECT::default();
        let ok = unsafe {
            SystemParametersInfoW(
                SPI_GETWORKAREA,
                0,
                Some((&mut rc as *mut RECT).cast()),
                SYSTEM_PARAMETERS_INFO_UPDATE_FLAGS(0),
            )
            .is_ok()
        };
        ok.then_some(WorkArea {
            left: rc.left,
            top: rc.top,
            right: rc.right,
            bottom: rc.bottom,
        })
    }

    pub fn protect(raw_hwnd: isize, _area: WorkArea) {
        let hwnd = HWND(raw_hwnd as *mut core::ffi::c_void);
        unsafe {
            // 禁止远程屏幕采集捕获宿主机安全浮窗
            let _ = SetWindowDisplayAffinity(hwnd, WDA_EXCLUDEFROMCAPTURE);
            // 强制 TopMost，防止被远程操控方调起遮挡窗口盖住
            let _ = SetWindowPos(
                hwnd,
                Some(HWND_TOPMOST),
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
            );
        }
    }
}

#[cfg(target_os = "macos")]
mod mac_impl {
    use objc2_app_kit::{NSWindow, NSWindowSharingType};
    use tauri::WebviewWindow;

    pub fn exclude_from_capture(window: &WebviewWindow) {
        if let Ok(ns_ptr) = window.ns_window() {
            let ns_win: &NSWindow = unsafe { &*(ns_ptr as *const NSWindow) };
            ns_win.setSharingType(NSWindowSharingType::None);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clamps_popup_inside_primary_work_area() {
        let area = WorkArea {
            left: 0,
            top: 0,
            right: 1920,
            bottom: 1040,
        };
        assert_eq!(area.width(), 1920);
        assert_eq!(area.height(), 1040);

        // 右下角停靠坐标
        let (bx, by) = bottom_right_position(344, 182, area);
        assert_eq!((bx, by), (1920 - 344 - POPUP_MARGIN, 1040 - 182 - POPUP_MARGIN));

        // 拖出左上或右下边界均会被强行钳制回工作区
        assert_eq!(clamp_to_work_area(-50, -20, 344, 182, area), (0, 0));
        assert_eq!(
            clamp_to_work_area(2000, 1200, 344, 182, area),
            (1920 - 344, 1040 - 182)
        );
    }
}
