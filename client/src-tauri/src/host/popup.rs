//! 宿主机右下角实时安全控制浮窗（Task 3 & Layer 5）。
//!
//! * 有活跃远控会话（包含等待本机确认的会话）时，在主显示器工作区右下角展示紧凑置顶控制浮窗；
//! * Windows 上启用 `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)`，macOS 上启用
//!   `NSWindowSharingNone`，防止控制端通过远程画面采集到或点击到宿主机浮窗；
//! * 监听移动事件并配合会话期周期校验（第 5 层自保），保证浮窗始终处于 `TopMost` 且不被拖出工作区。

use std::sync::atomic::{AtomicIsize, Ordering};
use std::time::Duration;

use tauri::{
    AppHandle, LogicalSize, Manager, PhysicalPosition, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder, WindowEvent,
};
use tracing::warn;

use crate::status::StatusHub;

pub const HOST_POPUP_LABEL: &str = "host-popup";
pub const POPUP_TITLE: &str = "Airhand Security Control";

const POPUP_WIDTH: i32 = 344;
const POPUP_MARGIN: i32 = 16;

static POPUP_HWND: AtomicIsize = AtomicIsize::new(0);
#[cfg(target_os = "macos")]
static POPUP_WINDOW_NUMBER: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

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

/// 计算右下角停靠坐标（逻辑尺寸按显示器 `scale_factor` 换算为物理坐标，含边距并钳制在工作区内）。
pub fn bottom_right_position_scaled(
    logical_width: i32,
    logical_height: i32,
    scale_factor: f64,
    area: WorkArea,
) -> (i32, i32) {
    let scale = if scale_factor.is_finite() && scale_factor > 0.0 {
        scale_factor
    } else {
        1.0
    };
    let phys_w = (logical_width as f64 * scale).round() as i32;
    let phys_h = (logical_height as f64 * scale).round() as i32;
    let phys_margin = (POPUP_MARGIN as f64 * scale).round() as i32;
    let x = area.right - phys_w - phys_margin;
    let y = area.bottom - phys_h - phys_margin;
    clamp_to_work_area(x, y, phys_w, phys_h, area)
}

pub fn popup_height_for(controller_count: usize) -> i32 {
    let rows = controller_count.clamp(1, 3) as i32;
    112 + rows * 124
}

/// 缩放浮窗时严格保持窗口右下角屏幕坐标不变，并做工作区边界 clamp。
pub fn anchor_bottom_right_on_resize(
    old_x: i32,
    old_y: i32,
    old_w: i32,
    old_h: i32,
    new_w: i32,
    new_h: i32,
    area: WorkArea,
) -> (i32, i32) {
    let target_x = old_x + old_w - new_w;
    let target_y = old_y + old_h - new_h;
    clamp_to_work_area(target_x, target_y, new_w, new_h, area)
}

pub fn resize_popup(app: &AppHandle, width: f64, height: f64) {
    if !width.is_finite() || !height.is_finite() {
        return;
    }
    let w_logical = width.ceil().clamp(140.0, 560.0);
    let h_logical = height.ceil().clamp(32.0, 760.0);
    let app_h = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(window) = app_h.get_webview_window(HOST_POPUP_LABEL) {
            let area = primary_work_area(&app_h);
            let scale = window
                .scale_factor()
                .ok()
                .filter(|s| s.is_finite() && *s > 0.0)
                .unwrap_or(1.0);
            let new_phys_w = (w_logical * scale).round() as i32;
            let new_phys_h = (h_logical * scale).round() as i32;

            if let (Ok(pos), Ok(old_size)) = (window.outer_position(), window.outer_size()) {
                let (cx, cy) = anchor_bottom_right_on_resize(
                    pos.x,
                    pos.y,
                    old_size.width as i32,
                    old_size.height as i32,
                    new_phys_w,
                    new_phys_h,
                    area,
                );
                let _ = window.set_size(LogicalSize::new(w_logical, h_logical));
                let _ = window.set_position(PhysicalPosition::new(cx, cy));
            } else {
                let _ = window.set_size(LogicalSize::new(w_logical, h_logical));
                clamp_popup_to_work_area(&window, area);
            }
        }
    });
}

#[cfg(target_os = "macos")]
pub fn current_window_number() -> Option<u32> {
    let v = POPUP_WINDOW_NUMBER.load(Ordering::Acquire);
    (v != 0).then_some(v)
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

fn primary_scale_factor(app: &AppHandle) -> f64 {
    app.primary_monitor()
        .ok()
        .flatten()
        .map(|m| m.scale_factor())
        .filter(|s| s.is_finite() && *s > 0.0)
        .unwrap_or(1.0)
}

fn clamp_popup_to_work_area(window: &WebviewWindow, area: WorkArea) {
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

fn apply_protection(window: &WebviewWindow, area: WorkArea, clamp_position: bool) {
    let _ = window.set_always_on_top(true);
    let _ = window.set_minimizable(false);

    #[cfg(windows)]
    if let Ok(hwnd) = window.hwnd() {
        POPUP_HWND.store(hwnd.0 as isize, Ordering::Release);
        win_impl::protect(hwnd.0 as isize, area);
    }

    #[cfg(target_os = "macos")]
    mac_impl::exclude_from_capture(window);

    // 仅在巡检或新建/缩放时钳制到主工作区，避免拖动过程中打断或弹回
    if clamp_position {
        clamp_popup_to_work_area(window, area);
    }
}

fn ensure_popup(app: &AppHandle, count: usize) -> Option<WebviewWindow> {
    let area = primary_work_area(app);
    let h = popup_height_for(count);

    if let Some(w) = app.get_webview_window(HOST_POPUP_LABEL) {
        apply_protection(&w, area, false);
        let _ = w.show();
        return Some(w);
    }

    let scale = primary_scale_factor(app);
    let (dx, dy) = bottom_right_position_scaled(POPUP_WIDTH, h, scale, area);
    let lx = dx as f64 / scale;
    let ly = dy as f64 / scale;

    let builder = WebviewWindowBuilder::new(
        app,
        HOST_POPUP_LABEL,
        WebviewUrl::App("host-popup.html".into()),
    )
    .title(POPUP_TITLE)
    .inner_size(POPUP_WIDTH as f64, h as f64)
    .position(lx, ly)
    .decorations(false)
    .transparent(true)
    .shadow(false)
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

    let actual_scale = window
        .scale_factor()
        .ok()
        .filter(|s| s.is_finite() && *s > 0.0)
        .unwrap_or(scale);
    let (px, py) = bottom_right_position_scaled(POPUP_WIDTH, h, actual_scale, area);
    let _ = window.set_size(LogicalSize::new(POPUP_WIDTH as f64, h as f64));
    let _ = window.set_position(PhysicalPosition::new(px, py));
    apply_protection(&window, area, true);
    let _ = window.show();

    // 不在 WindowEvent::Moved 中调用 SetWindowPos / set_position，允许用户在主工作区内自由拖动；
    // 若拖出主工作区边界，由定时巡检（guard_tick）将其轻轻拉回工作区内。
    window.on_window_event(move |event| {
        if let WindowEvent::ScaleFactorChanged { .. } = event {
            // 跨 DPI 显示器变化时保持逻辑尺寸
        }
    });

    Some(window)
}

fn close_popup(app: &AppHandle) {
    POPUP_HWND.store(0, Ordering::Release);
    #[cfg(target_os = "macos")]
    POPUP_WINDOW_NUMBER.store(0, Ordering::Release);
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
                                apply_protection(&w, area, true);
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
            if !crate::dev_ui_test_enabled() {
                let _ = SetWindowDisplayAffinity(hwnd, WDA_EXCLUDEFROMCAPTURE);
            }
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
            if !crate::dev_ui_test_enabled() {
                ns_win.setSharingType(NSWindowSharingType::None);
            }
            let num = ns_win.windowNumber();
            if num > 0 {
                super::POPUP_WINDOW_NUMBER.store(num as u32, super::Ordering::Release);
            }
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

        let area_4k = WorkArea {
            left: 0,
            top: 0,
            right: 3840,
            bottom: 2080,
        };
        let (sx, sy) = bottom_right_position_scaled(356, 236, 1.5, area_4k);
        assert_eq!(
            (sx, sy),
            (
                3840 - (356.0_f64 * 1.5).round() as i32 - (POPUP_MARGIN as f64 * 1.5).round() as i32,
                2080 - (236.0_f64 * 1.5).round() as i32 - (POPUP_MARGIN as f64 * 1.5).round() as i32
            )
        );

        // 缩放时保持右下角不动并钳制在工作区内
        let (rx, ry) = anchor_bottom_right_on_resize(1560, 842, 344, 182, 306, 42, area);
        assert_eq!((rx + 306, ry + 42), (1560 + 344, 842 + 182));
    }
}
