// 跨组件的操作：连接、我的设备、本机被控状态与通用设置、重新打开关闭的会话、关闭控制台（先确认）、全屏。
import {
  api,
  toProblem,
  type DefaultQualitySettings,
  type GeneralSettingsPatch,
  type MouseMode,
  type QualitySettings,
  type SavedDevice,
  type SessionMode,
  type ToolbarDock,
} from "./api";
import { bestCodec } from "./codec";
import * as devices from "./devices";
import { normalizePairingInput } from "./invite";
import { OS } from "./platform";
import { RemoteSession } from "./session";
import { emptyDraft, store } from "./store";
import { applyStoredThemeMode, setThemePersist } from "./theme";

export { fmtCode } from "./devices";

/** 新建连接标签里正在连的会话（关掉这个标签就放弃） */
let pending: RemoteSession | null = null;

export interface OpenOptions {
  pairing?: string | null;
  mode?: SessionMode;
}

/**
 * 连接控制码为 `code` 的电脑，在新建连接标签里显示进度和错误，连上后这个标签变成会话标签。
 * 已经有这台电脑的标签：切过去（断开了就重新连接）。
 */
export async function openSession(code: string, settings?: QualitySettings, opts: OpenOptions = {}): Promise<void> {
  const st = store.get();
  const dup = st.sessions.find((s) => s.code === code);
  if (dup) {
    if (st.view === "new") store.closeDraft();
    store.setView(dup.id);
    if (dup.state === "closed") {
      if (opts.pairing) dup.pairWith(opts.pairing);
      else dup.reconnect();
    }
    return;
  }
  if (!st.draft) store.newTab();
  if (store.get().draft?.busy) return;
  const saved = st.devices.find((d) => d.code === code);
  const autoCodec = !settings && !saved?.quality && st.defaultQuality.codec === "auto";
  const baseQuality: QualitySettings = settings ?? saved?.quality ?? {
    ...st.defaultQuality,
    codec: st.defaultQuality.codec === "auto" ? bestCodec(st.decoders) : st.defaultQuality.codec,
  };
  const pairing = opts.pairing ? normalizePairingInput(opts.pairing) : null;
  const mode = opts.mode ?? "control";
  store.patchDraft({ code, ...(pairing !== null ? { pairing } : {}), mode, busy: true, error: null });
  store.setNav("assist");
  const s = new RemoteSession(code, baseQuality, saved, pairing, mode, autoCodec);
  pending = s;
  try {
    await s.open();
    if (pending !== s) {
      s.dispose();
      return;
    }
    store.add(s);
    if (s.sid !== null) rememberSession(s);
    s.onConnected = rememberSession;
    s.onSettingsChange = rememberQuality;
    s.onInputSettingsChange = rememberInputSettings;
  } catch (e) {
    s.dispose();
    if (pending === s) store.patchDraft({ busy: false, error: toProblem(e) });
  } finally {
    if (pending === s) pending = null;
  }
}

export function closeDraft() {
  const st = store.get();
  if (!st.draft || st.sessions.length === 0) return;
  pending = null;
  store.closeDraft();
}

export function closeTab(view: string) {
  if (view === "new") closeDraft();
  else if (view !== "grid") store.remove(view);
}

export function reopenLast() {
  const r = store.get().recent[0];
  if (!r) return;
  store.newTab();
  void openSession(r.code, r.settings);
}

// ── 我的设备 ──

export async function loadDevices() {
  const list = await api.loadDevices().catch((e) => {
    console.warn("can't load the saved devices", e);
    return null;
  });
  const now = store.get().devices;
  const merged = list ? devices.sortDevices([...now, ...list.filter((d) => !now.some((x) => x.code === d.code))]) : now;
  store.setDevices(merged.slice(0, devices.MAX_DEVICES), list !== null);
  if (list && now.length > 0) saveDevices();
}

let saving: Promise<void> = Promise.resolve();
let dirty = false;
let unsaved = 0;

function saveDevices() {
  if (!store.get().devicesSaved) return;
  dirty = true;
  unsaved++;
  saving = saving.then(async () => {
    try {
      if (!dirty) return;
      dirty = false;
      await api.saveDevices(store.get().devices).catch((e) => console.warn("can't save the devices", e));
    } finally {
      unsaved--;
    }
  });
}

function setDevices(list: SavedDevice[]) {
  if (list === store.get().devices) return;
  store.setDevices(list);
  saveDevices();
}

export function rememberSession(s: RemoteSession) {
  const seen = {
    code: s.code,
    name: s.hostName,
    os: s.hostOs,
    resume: s.resumeToken,
    quality: s.settings,
    hostKey: s.hostKey,
    mouse: s.mouseMode,
    swapCtrlCommand: s.swapCtrlCommand,
  };
  setDevices(devices.remember(store.get().devices, seen, Date.now()));
}

function rememberQuality(s: RemoteSession) {
  setDevices(devices.patchDevice(store.get().devices, s.code, { quality: s.settings }));
}

function rememberInputSettings(s: RemoteSession) {
  setDevices(devices.patchDevice(store.get().devices, s.code, { mouse: s.mouseMode, swapCtrlCommand: s.swapCtrlCommand }));
}

export async function starDevice(code: string, starred: boolean) {
  if (api.kind === "desktop") {
    const next = await api.recentDeviceStar(code, starred);
    store.setDevices(next, true);
    return;
  }
  setDevices(devices.patchDevice(store.get().devices, code, { starred }));
}

export async function updateDeviceMeta(code: string, alias: string | null, group: string | null) {
  if (api.kind === "desktop") {
    const next = await api.recentDeviceUpdate(code, alias ?? "", group ?? "");
    store.setDevices(next, true);
    return;
  }
  setDevices(
    devices.patchDevice(store.get().devices, code, {
      alias: alias?.trim() || null,
      group: group?.trim() || null,
    }),
  );
}

export async function removeRecentDevice(code: string) {
  if (api.kind === "desktop") {
    const next = await api.recentDeviceRemove(code);
    store.setDevices(next, true);
    return;
  }
  setDevices(devices.forgetDevice(store.get().devices, code));
}

export async function clearRecentDevices() {
  if (api.kind === "desktop") {
    await api.recentDevicesClear();
    store.setDevices([], true);
    return;
  }
  setDevices([]);
}

export const renameDevice = (code: string, name: string) =>
  setDevices(devices.renameDevice(store.get().devices, code, name));
export const forgetDevice = (code: string) => setDevices(devices.forgetDevice(store.get().devices, code));
export const restoreDevice = (d: SavedDevice) => setDevices(devices.restoreDevice(store.get().devices, d));

// ── 本机被控与通用设置（桌面端） ──

export async function loadHostState() {
  if (api.kind !== "desktop") return;
  const st = await api.hostState().catch(() => null);
  if (st) store.setHostState(st);
}

export async function loadGeneralSettings() {
  if (api.kind !== "desktop") return;
  const gs = await api.generalSettingsGet().catch(() => null);
  if (gs) {
    store.setGeneralSettings(gs);
    if (gs.defaultQuality) store.setDefaultQuality(gs.defaultQuality);
    if (gs.defaultMouseMode) store.setDefaultMouseMode(gs.defaultMouseMode);
    if (gs.toolbarDock) store.setToolbarDock(gs.toolbarDock);
    if (gs.scrollStyle) store.setScrollStyle(gs.scrollStyle);
    if (gs.theme) applyStoredThemeMode(gs.theme);
  }
}

setThemePersist((mode) => {
  if (api.kind !== "desktop") return;
  void updateGeneralSettings({ theme: mode }).catch(() => {});
});

export async function updateGeneralSettings(patch: GeneralSettingsPatch) {
  if (api.kind !== "desktop") return null;
  const gs = await api.generalSettingsUpdate(patch);
  if (gs) store.setGeneralSettings(gs);
  return gs;
}

let qualitySaveTimer: ReturnType<typeof setTimeout> | undefined;

export function updateDefaultQuality(q: DefaultQualitySettings) {
  store.setDefaultQuality(q);
  if (api.kind !== "desktop") return;
  clearTimeout(qualitySaveTimer);
  qualitySaveTimer = setTimeout(() => {
    void updateGeneralSettings({ defaultQuality: store.get().defaultQuality }).catch(() => {});
  }, 150);
}

export function updateDefaultMouseMode(mode: MouseMode) {
  store.setDefaultMouseMode(mode);
  if (api.kind !== "desktop") return;
  void updateGeneralSettings({ defaultMouseMode: mode }).catch(() => {});
}

export function updateToolbarDock(dock: ToolbarDock) {
  store.setToolbarDock(dock);
  if (api.kind !== "desktop") return;
  void updateGeneralSettings({ toolbarDock: dock }).catch(() => {});
}

export function updateScrollStyle(style: "auto" | "bar" | "edge") {
  store.setScrollStyle(style);
  if (api.kind !== "desktop") return;
  void updateGeneralSettings({ scrollStyle: style }).catch(() => {});
}

const devicesSaved = () => Promise.race([saving, new Promise((r) => setTimeout(r, 1500))]);

export function focusActive() {
  const st = store.get();
  st.sessions.find((s) => s.id === st.view)?.focus();
}

export function resetDraft() {
  store.patchDraft(emptyDraft());
}

// ── 关闭控制台 ──

const activeSessions = () => store.get().sessions.filter((s) => s.state !== "closed").length;

export function allowClose(): boolean {
  const n = activeSessions();
  if (n > 0) {
    store.setConfirm({ kind: "close", sessions: n });
    return false;
  }
  if (unsaved > 0) {
    void devicesSaved().then(() => api.frame?.destroy());
    return false;
  }
  return true;
}

export async function quit() {
  store.setConfirm(null);
  await devicesSaved();
  await api.frame?.destroy();
}

// ── 全屏 ──

type KeyboardLock = { lock?: (codes?: string[]) => Promise<void>; unlock?: () => void };
const keyboardApi = () => (navigator as Navigator & { keyboard?: KeyboardLock }).keyboard;
const WEB_FULLSCREEN = !(api.frame && OS === "mac");

export async function applyFullscreen(on: boolean) {
  if (WEB_FULLSCREEN && on) {
    if (!document.fullscreenElement) await document.documentElement.requestFullscreen?.().catch(() => {});
    await keyboardApi()?.lock?.().catch(() => {});
  } else if (WEB_FULLSCREEN) {
    keyboardApi()?.unlock?.();
    if (document.fullscreenElement) await document.exitFullscreen().catch(() => {});
  }
  await api.setWindowFullscreen(on).catch(() => {});
}

export async function toggleFullscreen() {
  const next = !store.get().immersive;
  store.setImmersive(next);
  await applyFullscreen(next);
}
