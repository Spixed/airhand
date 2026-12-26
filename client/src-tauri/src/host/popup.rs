//! 宿主机右下角实时安全控制浮窗（Task 3 & Layer 5）。
//!
//! * 有活跃远控会话（包含等待本机确认的会话）时，在主显示器工作区右下角展示紧凑置顶控制浮窗；
//! * Windows 上启用 `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)`，macOS 上启用
//!   `NSWindowSharingNone`，防止控制端通过远程画面采集到或点击到宿主机浮窗；
//! * 监听移动事件并配合会话期周期校验（第 5 层自保），保证浮窗始终处于 `TopMost` 且不被拖出工作区。

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, AtomicIsize, AtomicU32, Ordering};
use std::time::Duration;

use tauri::{
    AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder, WindowEvent,
};
use tracing::warn;

use crate::config::HostPopupDock;
use crate::status::StatusHub;

pub const HOST_POPUP_LABEL: &str = "host-popup";
pub const POPUP_TITLE: &str = "Airhand Security Control";

const POPUP_OUTER_WIDTH: i32 = 376;
const POPUP_OUTER_HEIGHT: i32 = 440;
const POPUP_MARGIN: i32 = 8;

static POPUP_HWND: AtomicIsize = AtomicIsize::new(0);
static POPUP_SCALE_MILLI: AtomicU32 = AtomicU32::new(1000);
static POPUP_LOGICAL_W: AtomicU32 = AtomicU32::new(POPUP_OUTER_WIDTH as u32);
static POPUP_LOGICAL_H: AtomicU32 = AtomicU32::new(POPUP_OUTER_HEIGHT as u32);
static LAST_PRIMARY_SCALE_MILLI: AtomicU32 = AtomicU32::new(1000);
static LAST_PRIMARY_AREA: Mutex<Option<WorkArea>> = Mutex::new(None);
pub static REMOTE_PASSTHROUGH_ACTIVE: AtomicBool = AtomicBool::new(false);
static HIT_RECT: Mutex<Option<HitRect>> = Mutex::new(None);
#[cfg(target_os = "macos")]
static POPUP_WINDOW_NUMBER: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct HitRect {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

pub fn set_hit_rect(x: f64, y: f64, width: f64, height: f64) {
    if !x.is_finite()
        || !y.is_finite()
        || !width.is_finite()
        || !height.is_finite()
        || width <= 0.0
        || height <= 0.0
    {
        return;
    }
    *HIT_RECT.lock().unwrap() = Some(HitRect {
        x,
        y,
        width,
        height,
    });
}

pub fn point_in_hit_rect(
    win_left: i32,
    win_top: i32,
    scale: f64,
    rect: HitRect,
    px: i32,
    py: i32,
) -> bool {
    let s = if scale.is_finite() && scale > 0.0 {
        scale
    } else {
        1.0
    };
    let l = win_left + (rect.x * s).floor() as i32;
    let t = win_top + (rect.y * s).floor() as i32;
    let r = win_left + ((rect.x + rect.width) * s).ceil() as i32;
    let b = win_top + ((rect.y + rect.height) * s).ceil() as i32;
    px >= l && px < r && py >= t && py < b
}

pub fn should_popup_be_transparent(
    remote_passthrough_active: bool,
    local_mouse_active: bool,
    inside_hit_rect: bool,
    lbutton_down: bool,
    currently_transparent: bool,
) -> bool {
    if remote_passthrough_active || !local_mouse_active {
        return true;
    }
    !(inside_hit_rect || (lbutton_down && !currently_transparent))
}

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

/// 计算底部居中停靠坐标（含边距，已做工作区钳制）。
pub fn bottom_center_position(width: i32, height: i32, area: WorkArea) -> (i32, i32) {
    let x = area.left + (area.width() - width) / 2;
    let y = area.bottom - height - POPUP_MARGIN;
    clamp_to_work_area(x, y, width, height, area)
}

/// 按停靠模式与 DPI 缩放计算物理像素坐标。
pub fn dock_position_scaled(
    dock: HostPopupDock,
    logical_width: i32,
    logical_height: i32,
    scale_factor: f64,
    area: WorkArea,
) -> (i32, i32) {
    match dock {
        HostPopupDock::BottomRight => {
            bottom_right_position_scaled(logical_width, logical_height, scale_factor, area)
        }
        HostPopupDock::BottomCenter => {
            let scale = if scale_factor.is_finite() && scale_factor > 0.0 {
                scale_factor
            } else {
                1.0
            };
            let phys_w = (logical_width as f64 * scale).round() as i32;
            let phys_h = (logical_height as f64 * scale).round() as i32;
            let phys_margin = (POPUP_MARGIN as f64 * scale).round() as i32;
            let x = area.left + (area.width() - phys_w) / 2;
            let y = area.bottom - phys_h - phys_margin;
            clamp_to_work_area(x, y, phys_w, phys_h, area)
        }
    }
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

fn scale_to_milli(scale: f64) -> u32 {
    let s = if scale.is_finite() && scale > 0.0 {
        scale
    } else {
        1.0
    };
    (s * 1000.0).round() as u32
}

fn record_popup_logical_size(width: i32, height: i32) {
    POPUP_LOGICAL_W.store(width.clamp(140, 560) as u32, Ordering::Release);
    POPUP_LOGICAL_H.store(height.clamp(32, 760) as u32, Ordering::Release);
}

fn current_popup_logical_size() -> (i32, i32) {
    (
        POPUP_LOGICAL_W.load(Ordering::Acquire).clamp(140, 560) as i32,
        POPUP_LOGICAL_H.load(Ordering::Acquire).clamp(32, 760) as i32,
    )
}

/// 判定主显示器缩放比或工作区是否相对上次记录发生变化（用于防窥模式快开快关兜底重排）。
pub fn should_resync_popup_geometry(
    prev_scale_milli: u32,
    cur_scale_milli: u32,
    prev_area: Option<WorkArea>,
    cur_area: WorkArea,
) -> bool {
    prev_scale_milli != cur_scale_milli || prev_area != Some(cur_area)
}

/// 根据停靠模式、最新逻辑尺寸、新缩放比与主工作区计算浮窗应重设的逻辑宽高与物理位置。
pub fn resync_target(
    dock: HostPopupDock,
    logical_w: i32,
    logical_h: i32,
    scale_factor: f64,
    area: WorkArea,
) -> (f64, f64, i32, i32) {
    let lw = logical_w.clamp(140, 560);
    let lh = logical_h.clamp(32, 760);
    let (px, py) = dock_position_scaled(dock, lw, lh, scale_factor, area);
    (lw as f64, lh as f64, px, py)
}

fn resync_popup_geometry(window: &WebviewWindow, scale: f64, area: WorkArea) {
    let safe_scale = if scale.is_finite() && scale > 0.0 {
        scale
    } else {
        1.0
    };
    let milli = scale_to_milli(safe_scale);
    POPUP_SCALE_MILLI.store(milli, Ordering::Release);
    LAST_PRIMARY_SCALE_MILLI.store(milli, Ordering::Release);
    *LAST_PRIMARY_AREA.lock().unwrap() = Some(area);
    let (lw, lh) = current_popup_logical_size();
    let dock = crate::config::host_popup_dock();
    let (target_w, target_h, px, py) = resync_target(dock, lw, lh, safe_scale, area);
    let _ = window.set_size(LogicalSize::new(target_w, target_h));
    let _ = window.set_position(PhysicalPosition::new(px, py));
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

/// 缩放浮窗时按停靠模式锚定基准边（右下角模式保持右下角不动；底部居中模式保持水平中心与底边不动）。
pub fn anchor_for_dock_on_resize(
    dock: HostPopupDock,
    old_x: i32,
    old_y: i32,
    old_w: i32,
    old_h: i32,
    new_w: i32,
    new_h: i32,
    area: WorkArea,
) -> (i32, i32) {
    match dock {
        HostPopupDock::BottomRight => {
            anchor_bottom_right_on_resize(old_x, old_y, old_w, old_h, new_w, new_h, area)
        }
        HostPopupDock::BottomCenter => {
            let target_x = old_x + (old_w - new_w) / 2;
            let target_y = old_y + old_h - new_h;
            clamp_to_work_area(target_x, target_y, new_w, new_h, area)
        }
    }
}

/// 切换停靠位置并立即把已显示的浮窗移动到新锚点。
pub fn set_dock(app: &AppHandle, dock: HostPopupDock) {
    let _ = crate::config::save_host_popup_dock(dock);
    let app_h = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(window) = app_h.get_webview_window(HOST_POPUP_LABEL) {
            let area = primary_work_area(&app_h);
            let scale = window
                .scale_factor()
                .ok()
                .filter(|s| s.is_finite() && *s > 0.0)
                .unwrap_or(1.0);
            POPUP_SCALE_MILLI.store((scale * 1000.0).round() as u32, Ordering::Release);
            let (lw, lh) = if let Ok(sz) = window.inner_size() {
                (
                    (sz.width as f64 / scale).round() as i32,
                    (sz.height as f64 / scale).round() as i32,
                )
            } else {
                (POPUP_OUTER_WIDTH, POPUP_OUTER_HEIGHT)
            };
            let (px, py) = dock_position_scaled(dock, lw, lh, scale, area);
            let _ = window.set_position(PhysicalPosition::new(px, py));
            let _ = window.emit("host-popup-dock-changed", dock);
        }
    });
}

pub fn resize_popup(app: &AppHandle, width: f64, height: f64) {
    if !width.is_finite() || !height.is_finite() {
        return;
    }
    let w_logical = width.ceil().clamp(140.0, 560.0);
    let h_logical = height.ceil().clamp(32.0, 760.0);
    record_popup_logical_size(w_logical as i32, h_logical as i32);
    let app_h = app.clone();
    let _ = app.run_on_main_thread(move || {
        if let Some(window) = app_h.get_webview_window(HOST_POPUP_LABEL) {
            let area = primary_work_area(&app_h);
            let scale = window
                .scale_factor()
                .ok()
                .filter(|s| s.is_finite() && *s > 0.0)
                .unwrap_or(1.0);
            POPUP_SCALE_MILLI.store((scale * 1000.0).round() as u32, Ordering::Release);
            let new_phys_w = (w_logical * scale).round() as i32;
            let new_phys_h = (h_logical * scale).round() as i32;
            let dock = crate::config::host_popup_dock();

            if let (Ok(pos), Ok(old_size)) = (window.outer_position(), window.outer_size()) {
                let (cx, cy) = anchor_for_dock_on_resize(
                    dock,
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
        let raw = hwnd.0 as isize;
        POPUP_HWND.store(raw, Ordering::Release);
        win_impl::protect(raw, area);
        let scale = (POPUP_SCALE_MILLI.load(Ordering::Acquire) as f64 / 1000.0).max(0.5);
        win_impl::sync_hit_passthrough(raw, scale);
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
    let h = popup_height_for(count).max(POPUP_OUTER_HEIGHT);
    let w = POPUP_OUTER_WIDTH;

    if let Some(w_existing) = app.get_webview_window(HOST_POPUP_LABEL) {
        let cur_scale = w_existing
            .scale_factor()
            .ok()
            .filter(|s| s.is_finite() && *s > 0.0)
            .unwrap_or_else(|| primary_scale_factor(app));
        let cur_milli = scale_to_milli(cur_scale);
        let prev_milli = LAST_PRIMARY_SCALE_MILLI.load(Ordering::Acquire);
        let prev_area = *LAST_PRIMARY_AREA.lock().unwrap();
        if should_resync_popup_geometry(prev_milli, cur_milli, prev_area, area) {
            resync_popup_geometry(&w_existing, cur_scale, area);
        }
        apply_protection(&w_existing, area, false);
        let _ = w_existing.show();
        return Some(w_existing);
    }

    let scale = primary_scale_factor(app);
    record_popup_logical_size(w, h);
    let dock = crate::config::host_popup_dock();
    let (dx, dy) = dock_position_scaled(dock, w, h, scale, area);
    let lx = dx as f64 / scale;
    let ly = dy as f64 / scale;

    let builder = WebviewWindowBuilder::new(
        app,
        HOST_POPUP_LABEL,
        WebviewUrl::App("index.html?window=host-popup".into()),
    )
    .title(POPUP_TITLE)
    .inner_size(w as f64, h as f64)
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
    .focused(false)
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
    let actual_milli = scale_to_milli(actual_scale);
    POPUP_SCALE_MILLI.store(actual_milli, Ordering::Release);
    LAST_PRIMARY_SCALE_MILLI.store(actual_milli, Ordering::Release);
    *LAST_PRIMARY_AREA.lock().unwrap() = Some(area);
    let (px, py) = dock_position_scaled(dock, w, h, actual_scale, area);
    let _ = window.set_size(LogicalSize::new(w as f64, h as f64));
    let _ = window.set_position(PhysicalPosition::new(px, py));
    apply_protection(&window, area, true);
    #[cfg(windows)]
    if let Ok(hwnd) = window.hwnd() {
        win_impl::init_passthrough_and_no_activate(hwnd.0 as isize);
        win_impl::show_no_activate(hwnd.0 as isize);
    }
    #[cfg(not(windows))]
    let _ = window.show();

    // 不在 WindowEvent::Moved 中调用 SetWindowPos / set_position，允许用户在主工作区内自由拖动；
    // 若拖出主工作区边界，由定时巡检（guard_tick）将其轻轻拉回工作区内。
    let app_evt = app.clone();
    let win_evt = window.clone();
    window.on_window_event(move |event| {
        if let WindowEvent::ScaleFactorChanged { scale_factor, .. } = event
            && scale_factor.is_finite()
            && *scale_factor > 0.0
        {
            let area = primary_work_area(&app_evt);
            resync_popup_geometry(&win_evt, *scale_factor, area);
        }
    });

    Some(window)
}

fn close_popup(app: &AppHandle) {
    POPUP_HWND.store(0, Ordering::Release);
    POPUP_LOGICAL_W.store(POPUP_OUTER_WIDTH as u32, Ordering::Release);
    POPUP_LOGICAL_H.store(POPUP_OUTER_HEIGHT as u32, Ordering::Release);
    *LAST_PRIMARY_AREA.lock().unwrap() = None;
    REMOTE_PASSTHROUGH_ACTIVE.store(false, Ordering::Release);
    *HIT_RECT.lock().unwrap() = None;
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
        let mut hit_tick = tokio::time::interval(Duration::from_millis(25));
        hit_tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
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
                        let _ = w.emit("host-state-changed", &snapshot);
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
            loop {
                let has_popup = current_hwnd_or_macos() && active;
                tokio::select! {
                    res = rx.changed() => {
                        if res.is_err() {
                            return;
                        }
                        break;
                    }
                    _ = guard_tick.tick() => {
                        // 第 5 层：会话存在期间定期强约束 TopMost 与工作区边界
                        if !rx.borrow().host.controllers.is_empty() {
                            let app_g = app.clone();
                            let _ = app.run_on_main_thread(move || {
                                if let Some(w) = app_g.get_webview_window(HOST_POPUP_LABEL) {
                                    let area = primary_work_area(&app_g);
                                    let cur_scale = primary_scale_factor(&app_g);
                                    let cur_milli = scale_to_milli(cur_scale);
                                    let prev_milli = LAST_PRIMARY_SCALE_MILLI.load(Ordering::Acquire);
                                    let prev_area = *LAST_PRIMARY_AREA.lock().unwrap();
                                    if should_resync_popup_geometry(prev_milli, cur_milli, prev_area, area) {
                                        resync_popup_geometry(&w, cur_scale, area);
                                    }
                                    apply_protection(&w, area, true);
                                }
                            });
                        }
                    }
                    _ = maybe_hit_tick(has_popup, &mut hit_tick) => {
                        #[cfg(windows)]
                        if let Some(hwnd) = current_hwnd() {
                            let scale = (POPUP_SCALE_MILLI.load(Ordering::Acquire) as f64 / 1000.0).max(0.5);
                            win_impl::sync_hit_passthrough(hwnd, scale);
                        }
                    }
                }
            }
        }
    });
}

fn current_hwnd_or_macos() -> bool {
    #[cfg(windows)]
    {
        current_hwnd().is_some()
    }
    #[cfg(not(windows))]
    {
        false
    }
}

async fn maybe_hit_tick(enabled: bool, tick: &mut tokio::time::Interval) {
    if enabled {
        tick.tick().await;
    } else {
        std::future::pending::<()>().await;
    }
}

#[cfg(windows)]
mod win_impl {
    use super::{
        HIT_RECT, REMOTE_PASSTHROUGH_ACTIVE, WorkArea, point_in_hit_rect,
        should_popup_be_transparent,
    };
    use std::sync::atomic::Ordering;
    use windows::Win32::Foundation::{HWND, POINT, RECT};
    use windows::Win32::UI::Input::KeyboardAndMouse::{GetAsyncKeyState, VK_LBUTTON};
    use windows::Win32::UI::WindowsAndMessaging::{
        GWL_EXSTYLE, GetCursorPos, GetWindowLongW, GetWindowRect, HWND_TOPMOST, IsWindow,
        SPI_GETWORKAREA, SW_SHOWNOACTIVATE, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE,
        SWP_NOSIZE, SWP_NOZORDER, SYSTEM_PARAMETERS_INFO_UPDATE_FLAGS, SetWindowDisplayAffinity,
        SetWindowLongW, SetWindowPos, ShowWindow, SystemParametersInfoW, WDA_EXCLUDEFROMCAPTURE,
        WS_EX_LAYERED, WS_EX_NOACTIVATE, WS_EX_TOPMOST, WS_EX_TRANSPARENT,
    };

    /// 创建浮窗首帧即开启 WS_EX_NOACTIVATE + WS_EX_LAYERED | WS_EX_TRANSPARENT，
    /// 确保透明外框在 JS 上报 hit rect 前就完全点击穿透且永不抢夺焦点。
    pub fn init_passthrough_and_no_activate(raw_hwnd: isize) {
        let hwnd = HWND(raw_hwnd as *mut core::ffi::c_void);
        unsafe {
            let cur_style = GetWindowLongW(hwnd, GWL_EXSTYLE);
            let next_style = cur_style
                | (WS_EX_NOACTIVATE.0 as i32)
                | (WS_EX_LAYERED.0 as i32)
                | (WS_EX_TRANSPARENT.0 as i32);
            if next_style != cur_style {
                let _ = SetWindowLongW(hwnd, GWL_EXSTYLE, next_style);
            }
        }
    }

    pub fn show_no_activate(raw_hwnd: isize) {
        let hwnd = HWND(raw_hwnd as *mut core::ffi::c_void);
        unsafe {
            let _ = ShowWindow(hwnd, SW_SHOWNOACTIVATE);
        }
    }

    pub fn sync_hit_passthrough(raw_hwnd: isize, scale: f64) {
        let hwnd = HWND(raw_hwnd as *mut core::ffi::c_void);
        if !unsafe { IsWindow(Some(hwnd)).as_bool() } {
            return;
        }
        let remote_active = REMOTE_PASSTHROUGH_ACTIVE.load(Ordering::Acquire);
        let local_active = crate::host::input_guard::is_local_mouse_active();
        let cur_style = unsafe { GetWindowLongW(hwnd, GWL_EXSTYLE) };
        let cur_layered = (cur_style & (WS_EX_LAYERED.0 as i32)) != 0;
        let cur_transparent = (cur_style & (WS_EX_TRANSPARENT.0 as i32)) != 0;

        let (inside, lbutton_down) = if !remote_active && local_active {
            let hit_opt = *HIT_RECT.lock().unwrap();
            let mut wr = RECT::default();
            let mut pt = POINT::default();
            let inside = hit_opt.is_some_and(|hit| {
                (unsafe { GetWindowRect(hwnd, &mut wr).is_ok() && GetCursorPos(&mut pt).is_ok() })
                    && point_in_hit_rect(wr.left, wr.top, scale, hit, pt.x, pt.y)
            });
            let lbutton_down =
                (unsafe { GetAsyncKeyState(i32::from(VK_LBUTTON.0)) } as u16 & 0x8000) != 0;
            (inside, lbutton_down)
        } else {
            (false, false)
        };

        let want_transparent = should_popup_be_transparent(
            remote_active,
            local_active,
            inside,
            lbutton_down,
            cur_transparent,
        );
        let next_style = if want_transparent {
            cur_style | (WS_EX_LAYERED.0 as i32) | (WS_EX_TRANSPARENT.0 as i32)
        } else {
            (cur_style | (WS_EX_LAYERED.0 as i32)) & !(WS_EX_TRANSPARENT.0 as i32)
        };
        if next_style != cur_style || (want_transparent && (!cur_layered || !cur_transparent)) {
            unsafe {
                let _ = SetWindowLongW(hwnd, GWL_EXSTYLE, next_style);
                let _ = SetWindowPos(
                    hwnd,
                    None,
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED,
                );
            }
        }
    }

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
            let cur_style = GetWindowLongW(hwnd, GWL_EXSTYLE);
            if (cur_style & (WS_EX_NOACTIVATE.0 as i32)) == 0 {
                let _ = SetWindowLongW(hwnd, GWL_EXSTYLE, cur_style | (WS_EX_NOACTIVATE.0 as i32));
            }
            // 禁止远程屏幕采集捕获宿主机安全浮窗
            if !crate::dev_ui_test_enabled() {
                let _ = SetWindowDisplayAffinity(hwnd, WDA_EXCLUDEFROMCAPTURE);
            }
            // 仅在尚未置顶时补设 TopMost，避免 2 秒巡检无条件重排 Z 序导致多置顶浮窗交替置顶
            if (cur_style & (WS_EX_TOPMOST.0 as i32)) == 0 {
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

        // 透明外框内实心区域命中判定（含 DPI 缩放）
        let card = HitRect {
            x: 24.0,
            y: 380.0,
            width: 344.0,
            height: 52.0,
        };
        assert!(!point_in_hit_rect(1000, 500, 1.5, card, 1010, 510));
        assert!(point_in_hit_rect(1000, 500, 1.5, card, 1040, 1080));
        assert!(!point_in_hit_rect(1000, 500, 1.5, card, 1040, 1060));

        // 底部居中停靠与缩放锚定
        let (cx, cy) = bottom_center_position(344, 182, area);
        assert_eq!((cx, cy), ((1920 - 344) / 2, 1040 - 182 - POPUP_MARGIN));
        let (acx, acy) = anchor_for_dock_on_resize(
            HostPopupDock::BottomCenter,
            788,
            850,
            344,
            182,
            260,
            42,
            area,
        );
        assert_eq!((acx + 130, acy + 42), (788 + 172, 850 + 182));
        let (dcx, dcy) = dock_position_scaled(HostPopupDock::BottomCenter, 360, 180, 1.0, area);
        assert_eq!((dcx, dcy), ((1920 - 360) / 2, 1040 - 180 - POPUP_MARGIN));
    }

    #[test]
    fn popup_defaults_to_transparent_and_only_activates_for_local_mouse() {
        assert!(should_popup_be_transparent(false, false, true, false, true));
        assert!(should_popup_be_transparent(true, true, true, true, false));
        assert!(should_popup_be_transparent(false, true, false, false, true));
        assert!(!should_popup_be_transparent(false, true, true, false, true));
        assert!(!should_popup_be_transparent(false, true, false, true, false));
        assert!(should_popup_be_transparent(false, true, false, true, true));
        assert!(should_popup_be_transparent(false, false, false, true, false));
        assert!(should_popup_be_transparent(true, true, false, true, false));
    }

    #[test]
    fn popup_resyncs_geometry_on_scale_or_work_area_change() {
        let area_1080 = WorkArea {
            left: 0,
            top: 0,
            right: 1920,
            bottom: 1040,
        };
        let area_4k = WorkArea {
            left: 0,
            top: 0,
            right: 3840,
            bottom: 2080,
        };
        assert!(!should_resync_popup_geometry(
            1000,
            1000,
            Some(area_1080),
            area_1080
        ));
        assert!(should_resync_popup_geometry(
            1000,
            1500,
            Some(area_1080),
            area_1080
        ));
        assert!(should_resync_popup_geometry(
            1000,
            1000,
            Some(area_1080),
            area_4k
        ));
        assert!(should_resync_popup_geometry(1000, 1000, None, area_1080));

        // 模拟防窥切换 DPI 从 1.0 -> 1.5 -> 1.0：按最新逻辑尺寸重算物理位置并始终贴边完整可见
        let (lw, lh, px_15, py_15) =
            resync_target(HostPopupDock::BottomRight, 376, 440, 1.5, area_4k);
        assert_eq!((lw, lh), (376.0, 440.0));
        assert_eq!(
            (px_15, py_15),
            (
                3840 - (376.0_f64 * 1.5).round() as i32 - (POPUP_MARGIN as f64 * 1.5).round() as i32,
                2080 - (440.0_f64 * 1.5).round() as i32 - (POPUP_MARGIN as f64 * 1.5).round() as i32
            )
        );
        let (lw2, lh2, px_10, py_10) =
            resync_target(HostPopupDock::BottomRight, 376, 200, 1.0, area_1080);
        assert_eq!((lw2, lh2), (376.0, 200.0));
        assert_eq!(
            (px_10, py_10),
            (1920 - 376 - POPUP_MARGIN, 1040 - 200 - POPUP_MARGIN)
        );

        // 底部居中模式也保持在主工作区内
        let (_, _, cx, cy) =
            resync_target(HostPopupDock::BottomCenter, 376, 200, 1.25, area_1080);
        let phys_w = (376.0_f64 * 1.25).round() as i32;
        let phys_h = (200.0_f64 * 1.25).round() as i32;
        assert!(cx >= area_1080.left && cx + phys_w <= area_1080.right);
        assert!(cy >= area_1080.top && cy + phys_h <= area_1080.bottom);
    }
}
