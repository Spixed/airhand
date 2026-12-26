// 桌面版：控制台是 Tauri 窗口，控制端服务在同一个进程里（client/src-tauri）。
//
// 会话和网页版一样走 WebSocket（console.ts）：连的是本程序只监听 127.0.0.1 的服务，地址由 `console_url` 命令给出，
// 带着随机令牌（见 src-tauri/src/console.rs）。窗口、语言、我的设备这些还是 Tauri 的命令和事件。
// 剪贴板由 Rust 同步这台电脑的。
import { invoke } from "@tauri-apps/api/core";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { getCurrentWindow } from "@tauri-apps/api/window";
import type {
  AuthMode,
  Backend,
  GeneralSettingsPatch,
  GeneralSettingsSnapshot,
  HostStateSnapshot,
  PairedDevice,
  PopoutFrames,
  RefreshPolicy,
  SavedDevice,
  ServerConfig,
  ServerSettings,
  SessionDecision,
  SessionPermissions,
  UpdateStatus,
  Updates,
  WindowFrame,
} from "../api";
import { ConsoleLink } from "../console";
import type { Lang } from "../i18n";

/** 把异步注册的监听变成同步返回的取消函数 */
function unlistenLater(p: Promise<UnlistenFn>): () => void {
  return () => void p.then((f) => f());
}

function windowFrame(): WindowFrame {
  const w = getCurrentWindow();
  return {
    minimize: () => w.minimize(),
    toggleMaximize: () => w.toggleMaximize(),
    isMaximized: () => w.isMaximized(),
    onResized: (cb) => unlistenLater(w.onResized(() => cb())),
    close: () => w.close(),
    destroy: () => w.destroy(),
    onCloseRequested: (cb) =>
      unlistenLater(
        w.onCloseRequested((e) => {
          if (cb()) return;
          e.preventDefault();
          // 例如在任务栏上关闭最小化的窗口：先把窗口拿出来，用户才看得到询问
          void w.unminimize().then(() => w.setFocus());
        }),
      ),
  };
}

/** 弹出窗口（见 lib/popout.ts、src-tauri/src/popout.rs） */
const popoutFrames: PopoutFrames = {
  setFullscreen: (label, on) => invoke<void>("popout_set_fullscreen", { label, on }),
  isFullscreen: (label) => invoke<boolean>("popout_fullscreen", { label }),
  focus: (label) => invoke<void>("popout_focus", { label }),
  close: (label) => invoke<void>("popout_close", { label }),
};

/** 自动更新（见 src-tauri/src/update/）：状态由 Rust 维护，托盘菜单里的操作也会发 update-changed */
const updates: Updates = {
  status: () => invoke<UpdateStatus>("update_status"),
  onChanged: (cb) => unlistenLater(listen<UpdateStatus>("update-changed", (e) => cb(e.payload))),
  check: () => invoke<void>("update_check"),
  install: () => invoke<void>("update_install"),
  openPage: () => invoke<void>("update_open_page"),
  setChannel: (channel) => invoke<void>("update_set_channel", { channel }),
  setSource: (source) => invoke<void>("update_set_source", { source }),
  setMirrorUrl: (url) => invoke<void>("update_set_mirror_url", { url }),
  setAutoCheck: (on) => invoke<void>("update_set_auto_check", { on }),
};

/** 中转服务器的设置（见 src-tauri/src/config.rs 的 set_server）：保存后本机的被控端和控制台用新的设置重新连接 */
const serverSettings: ServerSettings = {
  get: () => invoke<ServerConfig>("server_config"),
  set: (server, fingerprint) => invoke<ServerConfig>("set_server_config", { server, fingerprint }),
};

class DesktopConsole extends ConsoleLink implements Backend {
  readonly kind = "desktop" as const;
  readonly frame = windowFrame();
  readonly popouts = popoutFrames;
  readonly updates = updates;
  readonly serverSettings = serverSettings;

  constructor() {
    super(() => invoke<string>("console_url"));
  }

  localClipboardText() {
    return invoke<string>("clipboard_text");
  }

  loadDevices() {
    return invoke<SavedDevice[]>("devices_load");
  }

  saveDevices(devices: SavedDevice[]) {
    return invoke<void>("devices_save", { devices });
  }

  setLanguage(lang: Lang) {
    return invoke<void>("set_language", { lang });
  }

  onLangChanged(cb: (lang: Lang) => void) {
    return unlistenLater(listen<Lang>("lang-changed", (e) => cb(e.payload)));
  }

  // 换成物理像素交给 Rust：各系统怎么移、移不了时报错，见 src-tauri/src/pointer.rs
  readonly warpPointer = (x: number, y: number) => {
    const dpr = devicePixelRatio || 1;
    return invoke<void>("warp_pointer", { x: Math.round(x * dpr), y: Math.round(y * dpr) });
  };

  // 不直接用 setFullscreen：无边框窗口全屏时还要停用拖动边缘改大小（见 src-tauri/src/fullscreen.rs）
  setWindowFullscreen(on: boolean) {
    return invoke<void>("set_fullscreen", { on });
  }

  // 不用 isFullscreen：macOS 上的全屏是自己把窗口铺满屏幕（见 src-tauri/src/fullscreen.rs），它不知道，进全屏时窗口一变大就会被当成退出了
  onWindowFullscreenExit(cb: () => void) {
    return unlistenLater(
      getCurrentWindow().onResized(async () => {
        if (!(await invoke<boolean>("window_fullscreen"))) cb();
      }),
    );
  }

  fitWindowForRemote(remoteW: number, remoteH: number, chromeH: number) {
    return invoke<void>("console_fit_window_for_remote", {
      remoteW,
      remoteH,
      chromeH,
    });
  }

  restoreWindowBounds() {
    return invoke<void>("console_restore_window_bounds");
  }

  hostState() {
    return invoke<HostStateSnapshot>("host_state");
  }

  onHostStateChanged(cb: (state: HostStateSnapshot) => void) {
    return unlistenLater(listen<HostStateSnapshot>("host-state-changed", (e) => cb(e.payload)));
  }

  hostSetAllowRemoteAssist(on: boolean) {
    return invoke<void>("host_set_allow_remote_assist", { on });
  }

  hostSetRequireLocalConfirm(on: boolean) {
    return invoke<void>("host_set_require_local_confirm", { on });
  }

  hostSetAuthMode(mode: AuthMode) {
    return invoke<void>("host_set_auth_mode", { mode });
  }

  hostSetRefreshPolicy(policy: RefreshPolicy) {
    return invoke<void>("host_set_refresh_policy", { policy });
  }

  hostRefreshPairingCode() {
    return invoke<void>("host_refresh_pairing_code");
  }

  hostSetFixedCode(code: string | null, allowPermanent: boolean | null) {
    return invoke<void>("host_set_fixed_code", { code, allowPermanent });
  }

  hostPairedList() {
    return invoke<PairedDevice[]>("host_paired_list");
  }

  hostPairedUpdate(
    key: string,
    patch: { note?: string | null; starred?: boolean | null; permissions?: SessionPermissions | null },
  ) {
    return invoke<void>("host_paired_update", {
      key,
      note: patch.note ?? null,
      starred: patch.starred ?? null,
      permissions: patch.permissions ?? null,
    });
  }

  hostPairedRevoke(key: string) {
    return invoke<void>("host_paired_revoke", { key });
  }

  hostForgetPaired() {
    return invoke<void>("host_forget_paired");
  }

  hostSessionGrantPermissions(sessionId: string, permissions: SessionPermissions) {
    return invoke<void>("host_session_grant_permissions", { sessionId, permissions });
  }

  hostSessionDowngradeWatch(sessionId: string) {
    return invoke<void>("host_session_downgrade_watch", { sessionId });
  }

  hostSessionDecision(sessionId: string, decision: SessionDecision) {
    return invoke<void>("host_session_decision", { sessionId, decision });
  }

  hostSessionDisconnect(sessionId: string) {
    return invoke<void>("host_session_disconnect", { sessionId });
  }

  recentDevicesList() {
    return invoke<SavedDevice[]>("recent_devices_list");
  }

  recentDeviceStar(code: string, starred: boolean) {
    return invoke<SavedDevice[]>("recent_device_star", { code, starred });
  }

  recentDeviceUpdate(code: string, alias: string | null, group: string | null) {
    return invoke<SavedDevice[]>("recent_device_update", { code, alias, group });
  }

  recentDeviceRemove(code: string) {
    return invoke<SavedDevice[]>("recent_device_remove", { code });
  }

  recentDevicesClear() {
    return invoke<void>("recent_devices_clear");
  }

  generalSettingsGet() {
    return invoke<GeneralSettingsSnapshot>("general_settings_get");
  }

  generalSettingsUpdate(patch: GeneralSettingsPatch) {
    return invoke<GeneralSettingsSnapshot>("general_settings_update", { patch });
  }

  readonly openConfigDir = () => invoke<void>("open_config_dir");
}

export function tauriBackend(): Backend {
  return new DesktopConsole();
}
