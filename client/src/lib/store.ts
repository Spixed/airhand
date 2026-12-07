// 全局状态：导航、标签（会话 / 控制台主页 / 多屏总览）、我的设备、宿主被控状态、通用设置等。
import { useCallback, useSyncExternalStore } from "react";
import type {
  AppInfo,
  Codec,
  DefaultQualitySettings,
  GeneralSettingsSnapshot,
  HostStateSnapshot,
  MouseMode,
  Problem,
  QualitySettings,
  SavedDevice,
  ServerState,
  SessionMode,
  ToolbarDock,
  ToolbarEdge,
  UpdateStatus,
} from "./api";
import { fmtCode } from "./devices";
import { ENHANCE_LEVELS, type EnhanceLevel } from "./enhance";
import { loadDefaultQuality, normalizeQuality, saveDefaultQuality } from "./presets";
import { SCROLL_STYLES, type ScrollStyle } from "./scroll-style";
import {
  mergeAutoToolbarMemory,
  parseAutoToolbarMemory,
  parseToolbarDock,
  type AutoToolbarMemory,
} from "./toolbar-dock";
import type { RemoteSession } from "./session";

/** "new" = 控制台主页（含左侧栏），"grid" = 多屏总览，其余为会话 id */
export type View = "new" | "grid" | string;
export type NavSection = "assist" | "devices" | "paired" | "settings";
export type SettingsTab = "general" | "security" | "network" | "about";
export type { ToolbarDock };
/** Phase 3 多类型标签预留（当前仅实现 desktop） */
export type SessionTabKind = "desktop" | "terminal" | "files";

/** 远控伙伴连接表单状态 */
export interface Draft {
  code: string;
  pairing: string;
  mode: SessionMode;
  busy: boolean;
  /** 保存类型而不是文字：切换语言后错误提示也跟着变 */
  error: Problem | null;
}

/** 本次关闭的会话（Ctrl+Shift+T 重新打开最近关闭的一个） */
export interface Recent {
  code: string;
  name: string;
  settings: QualitySettings;
  kind?: SessionTabKind;
}

/** 等用户确认的操作：关闭控制台会断开所有会话 */
export type Confirm = null | { kind: "close"; sessions: number };

interface State {
  /** 顺序就是标签的顺序 */
  sessions: RemoteSession[];
  view: View;
  /** 非会话页的左侧导航选中项 */
  nav: NavSection;
  settingsTab: SettingsTab;
  /** 新建连接标签（控制台主视图）；没有会话时一定有 */
  draft: Draft | null;
  recent: Recent[];
  /** 我的设备：连接过的电脑，最近连过的在前面 */
  devices: SavedDevice[];
  /** 我的设备能不能保存（桌面版：config.toml）；网页版只在本页面的内存里 */
  devicesSaved: boolean;
  /** 本机被控状态快照（仅桌面版） */
  hostState: HostStateSnapshot | null;
  /** 通用设置快照（仅桌面版） */
  generalSettings: GeneralSettingsSnapshot | null;
  /** 新会话默认画质（持久化到 localStorage，跨端预设+自定义） */
  defaultQuality: DefaultQualitySettings;
  /** 新设备默认鼠标模式 */
  defaultMouseMode: MouseMode;
  /** 会话悬浮工具栏停靠偏好（自动 / 上 / 下 / 左 / 右） */
  toolbarDock: ToolbarDock;
  /** 自动模式下的横竖双姿态记忆（top/bottom 仅记横屏，left/right 仅记竖屏） */
  toolbarAutoMemory: AutoToolbarMemory;
  confirm: Confirm;
  server: ServerState;
  serverProblem: Problem | null;
  switchingServer: boolean;
  app: AppInfo | null;
  update: UpdateStatus | null;
  decoders: Codec[];
  immersive: boolean;
  enhance: EnhanceLevel;
  localCursor: boolean;
  scrollStyle: ScrollStyle;
}

const MAX_RECENT = 8;
const ENHANCE_KEY = "airhand.enhance";
const LOCAL_CURSOR_KEY = "airhand.localCursor";
const SCROLL_STYLE_KEY = "airhand.scrollStyle";
const DEFAULT_MOUSE_KEY = "airhand.defaultMouseMode";
const TOOLBAR_DOCK_KEY = "airhand.toolbarDock";
const TOOLBAR_AUTO_MEMORY_KEY = "airhand.toolbarAutoMemory";

function loadLocal(key: string): string | null {
  try {
    return globalThis.localStorage?.getItem(key) ?? null;
  } catch {
    return null;
  }
}

function saveLocal(key: string, value: string) {
  try {
    globalThis.localStorage?.setItem(key, value);
  } catch {
    // 浏览器禁用存储时仅当前会话生效
  }
}

export function loadEnhance(): EnhanceLevel {
  const v = loadLocal(ENHANCE_KEY);
  return ENHANCE_LEVELS.find((l) => l === v) ?? "off";
}

export function loadLocalCursor(): boolean {
  return loadLocal(LOCAL_CURSOR_KEY) !== "0";
}

export function loadScrollStyle(): ScrollStyle {
  const v = loadLocal(SCROLL_STYLE_KEY);
  return SCROLL_STYLES.find((m) => m === v) ?? "auto";
}

function loadDefaultMouseMode(): MouseMode {
  const v = loadLocal(DEFAULT_MOUSE_KEY);
  return v === "desktop" || v === "game" ? v : "auto";
}

export { parseToolbarDock };

function loadToolbarDock(): ToolbarDock {
  return parseToolbarDock(loadLocal(TOOLBAR_DOCK_KEY));
}

function loadToolbarAutoMemory(): AutoToolbarMemory {
  return parseAutoToolbarMemory(loadLocal(TOOLBAR_AUTO_MEMORY_KEY));
}

export const emptyDraft = (): Draft => ({
  code: "",
  pairing: "",
  mode: "control",
  busy: false,
  error: null,
});

let state: State = {
  sessions: [],
  view: "new",
  nav: "assist",
  settingsTab: "general",
  draft: emptyDraft(),
  recent: [],
  devices: [],
  devicesSaved: false,
  hostState: null,
  generalSettings: null,
  defaultQuality: loadDefaultQuality(),
  defaultMouseMode: loadDefaultMouseMode(),
  toolbarDock: loadToolbarDock(),
  toolbarAutoMemory: loadToolbarAutoMemory(),
  confirm: null,
  server: { state: "connecting" },
  serverProblem: null,
  switchingServer: false,
  app: null,
  update: null,
  decoders: ["h264"],
  immersive: false,
  enhance: loadEnhance(),
  localCursor: loadLocalCursor(),
  scrollStyle: loadScrollStyle(),
};

const listeners = new Set<() => void>();
const SWITCHING_MS = 15_000;
let switchingTimer: ReturnType<typeof setTimeout> | undefined;

function set(patch: Partial<State>) {
  state = { ...state, ...patch };
  syncVisibility();
  for (const l of listeners) l();
}

function syncVisibility() {
  for (const s of state.sessions) {
    s.setVisible(state.view === "grid" || state.view === s.id);
    s.setForeground(state.view === s.id);
  }
}

export const showGrid = (st: State) => st.sessions.length >= 2 || (st.view === "grid" && st.sessions.length > 0);

export type ServerStatus = "connected" | "connecting" | "offline";
export const serverStatus = (st: State): ServerStatus =>
  st.server.state === "connected" ? "connected" : st.serverProblem ? "offline" : "connecting";

export function tabOrder(st: State = state): View[] {
  return [...(showGrid(st) ? ["grid"] : []), ...st.sessions.map((s) => s.id), ...(st.draft ? ["new"] : [])];
}

export const store = {
  get: () => state,
  subscribe: (fn: () => void) => {
    listeners.add(fn);
    return () => listeners.delete(fn);
  },
  setServer: (server: ServerState) => {
    const was = state.server.state;
    const lost = server.state === "disconnected" && server.reason.kind === "consoleLost";
    const switchingServer = state.switchingServer && (server.state === "connecting" || lost);
    const serverProblem =
      server.state === "disconnected"
        ? switchingServer
          ? null
          : server.reason
        : server.state === "connected"
          ? null
          : state.serverProblem;
    set({ server, serverProblem, switchingServer });
    if (server.state === "connected" && was !== "connected") for (const s of state.sessions) s.serverConnected();
  },
  serverSwitched: () => {
    clearTimeout(switchingTimer);
    switchingTimer = setTimeout(() => {
      if (state.switchingServer) set({ switchingServer: false });
    }, SWITCHING_MS);
    set({ switchingServer: true, serverProblem: null });
  },
  hostOnline: (code: number) => {
    for (const s of state.sessions) s.hostOnline(code);
  },
  setApp: (app: AppInfo) => set({ app }),
  setUpdate: (update: UpdateStatus) => set({ update }),
  setDecoders: (decoders: Codec[]) => {
    set({ decoders });
    for (const s of state.sessions) s.onDecodersUpdated();
  },
  setHostState: (hostState: HostStateSnapshot | null) => set({ hostState }),
  setGeneralSettings: (generalSettings: GeneralSettingsSnapshot | null) => set({ generalSettings }),
  setDefaultQuality: (defaultQuality: DefaultQualitySettings) => {
    const normalized = normalizeQuality(defaultQuality, defaultQuality.codec);
    saveDefaultQuality(normalized);
    set({ defaultQuality: normalized });
  },
  setDefaultMouseMode: (defaultMouseMode: MouseMode) => {
    saveLocal(DEFAULT_MOUSE_KEY, defaultMouseMode);
    set({ defaultMouseMode });
  },
  setToolbarDock: (toolbarDock: ToolbarDock) => {
    saveLocal(TOOLBAR_DOCK_KEY, toolbarDock);
    set({ toolbarDock });
  },
  setToolbarAutoMemory: (edge: ToolbarEdge) => {
    const toolbarAutoMemory = mergeAutoToolbarMemory(state.toolbarAutoMemory, edge);
    saveLocal(TOOLBAR_AUTO_MEMORY_KEY, JSON.stringify(toolbarAutoMemory));
    set({ toolbarAutoMemory });
  },
  setNav: (nav: NavSection) => set({ nav, view: "new", draft: state.draft ?? emptyDraft(), immersive: false }),
  setSettingsTab: (settingsTab: SettingsTab) => set({ settingsTab }),
  setView: (view: View) => {
    if (view === "new" && !state.draft) return store.newTab();
    set({ view, immersive: view === "new" || view === "grid" ? false : state.immersive });
  },
  setImmersive: (immersive: boolean) => set({ immersive }),
  setEnhance: (enhance: EnhanceLevel) => {
    if (enhance === state.enhance) return;
    saveLocal(ENHANCE_KEY, enhance);
    set({ enhance });
    for (const s of state.sessions) s.refreshLayout();
  },
  setLocalCursor: (localCursor: boolean) => {
    if (localCursor === state.localCursor) return;
    saveLocal(LOCAL_CURSOR_KEY, localCursor ? "1" : "0");
    set({ localCursor });
    for (const s of state.sessions) s.refreshCursor();
  },
  setScrollStyle: (scrollStyle: ScrollStyle) => {
    if (scrollStyle === state.scrollStyle) return;
    saveLocal(SCROLL_STYLE_KEY, scrollStyle);
    set({ scrollStyle });
  },

  // ── 标签 ──

  newTab: () =>
    set({
      draft: state.draft ?? emptyDraft(),
      view: "new",
      nav: "assist",
      immersive: false,
    }),
  patchDraft: (patch: Partial<Draft>) => {
    if (state.draft) set({ draft: { ...state.draft, ...patch } });
  },
  closeDraft: () => {
    if (!state.draft || state.sessions.length === 0) return;
    const view = state.view === "new" ? state.sessions[state.sessions.length - 1].id : state.view;
    set({ draft: null, view });
  },
  add: (s: RemoteSession) =>
    set({
      sessions: [...state.sessions, s],
      view: s.id,
      draft: null,
      recent: state.recent.filter((r) => r.code !== s.code),
    }),
  remove: (id: string) => {
    const idx = state.sessions.findIndex((s) => s.id === id);
    if (idx < 0) return;
    const s = state.sessions[idx];
    s.dispose();
    const sessions = state.sessions.filter((x) => x.id !== id);
    const recent = [
      { code: s.code, name: s.hostName, settings: s.settings },
      ...state.recent.filter((r) => r.code !== s.code),
    ].slice(0, MAX_RECENT);
    let { view, draft } = state;
    if (sessions.length === 0) {
      draft = draft ?? emptyDraft();
      view = "new";
    } else if (view === id) {
      view = sessions[idx]?.id ?? (draft ? "new" : sessions[idx - 1].id);
    }
    set({ sessions, view, draft, recent, immersive: view === state.view ? state.immersive : false });
  },
  move: (id: string, to: number) => {
    const from = state.sessions.findIndex((s) => s.id === id);
    if (from < 0 || from === to || to < 0 || to >= state.sessions.length) return;
    const sessions = [...state.sessions];
    const [s] = sessions.splice(from, 1);
    sessions.splice(to, 0, s);
    set({ sessions });
  },
  cycle: (delta: number) => {
    const tabs = tabOrder();
    const i = tabs.indexOf(state.view);
    store.setView(tabs[(i + delta + tabs.length) % tabs.length]);
  },
  selectTab: (n: number) => {
    const tabs = tabOrder();
    const v = n >= 9 ? tabs[tabs.length - 1] : tabs[n - 1];
    if (v) store.setView(v);
  },
  setDevices: (devices: SavedDevice[], saved = state.devicesSaved) => set({ devices, devicesSaved: saved }),
  setConfirm: (confirm: Confirm) => set({ confirm }),
};

export function useStore<T>(select: (s: State) => T): T {
  return useSyncExternalStore(store.subscribe, () => select(state));
}

export function useSessionTitle(s: RemoteSession): string {
  const alias = useStore((st) => st.devices.find((d) => d.code === s.code)?.alias ?? null);
  return alias || s.hostName || fmtCode(s.code);
}

export function useSession(s: RemoteSession | undefined): number {
  const sub = useCallback(
    (fn: () => void) => {
      if (!s) return () => {};
      const off = s.subscribe(fn);
      return () => void off();
    },
    [s],
  );
  const get = useCallback(() => (s ? s.getVersion() : 0), [s]);
  return useSyncExternalStore(sub, get);
}
