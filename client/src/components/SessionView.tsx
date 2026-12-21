import { type ReactNode, type RefObject, useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import { AnimatePresence, LayoutGroup, motion } from "motion/react";
import {
  Activity,
  AlertTriangle,
  ArrowDownLeft,
  ArrowUpDown,
  ArrowUpRight,
  ChevronDown,
  Clipboard,
  Clock,
  Cpu,
  Gauge,
  GripHorizontal,
  GripVertical,
  Hand,
  Keyboard,
  Monitor,
  Power,
  RefreshCw,
  Scan,
  SlidersHorizontal,
  TriangleAlert,
  X,
} from "lucide-react";
import {
  ChevronDown as ChevronDownData,
  ChevronLeft as ChevronLeftData,
  ChevronRight as ChevronRightData,
  ChevronUp as ChevronUpData,
  Gamepad2 as Gamepad2Data,
  Maximize2 as Maximize2Data,
  Mic as MicData,
  MicOff as MicOffData,
  Minimize2 as Minimize2Data,
  Mouse as MouseData,
  MousePointer as MousePointerData,
  Shield as ShieldData,
  ShieldOff as ShieldOffData,
  Volume2 as Volume2Data,
  VolumeX as VolumeXData,
} from "lucide";
import { closeTab, fmtCode, toggleFullscreen, updateScrollStyle, updateToolbarDock } from "../lib/actions";
import { api, MOUSE_MODES, type Codec, type MouseMode, type Platform, type ToolbarEdge } from "../lib/api";
import { type MsgKey, t, useT } from "../lib/i18n";
import { isValidPairingInput } from "../lib/invite";
import { LocalFiles } from "../lib/files";
import { errorText, noticeText, problemText, sessionStateText } from "../lib/messages";
import { CODEC_LABEL } from "../lib/presets";
import { SCROLL_STYLES } from "../lib/scroll-style";
import { SCALE_MODES, ZOOM_LEVELS, type RemoteSession } from "../lib/session";
import { store, useSession, useSessionTitle, useStore } from "../lib/store";
import { SPRING_TELEMETRY, SPRING_TOOLBAR, useReducedMotionSpring } from "../lib/motion-physics";
import { inwardPlacement, isVerticalDock, nearestToolbarDock, resolveToolbarDock } from "../lib/toolbar-dock";
import { Popover, PopoverDockProvider } from "./Popover";
import { QualityPanel, fmtKbps } from "./QualityPanel";
import { Badge } from "./ui/Badge";
import { Button } from "./ui/Button";
import { FluidTooltipAnchor, FluidTooltipGroup } from "./ui/FluidTooltip";
import { MorphIcon } from "./ui/MorphIcon";
import { Switch } from "./ui/Switch";
import { TelemetryStack, type TelemetryDetailRow, type TelemetryMetric } from "./ui/TelemetryStack";

const COMPACT_CODEC_LABEL: Record<Codec, string> = {
  h264: "H.264",
  h265: "HEVC",
  av1: "AV1",
};

function fmtCompactKbps(kbps: number): string {
  if (kbps >= 1000) return `${(kbps / 1000).toFixed(1)}M`;
  return `${Math.round(kbps)}k`;
}

/** 把会话的 canvas 挂到当前位置（同一时刻只会挂在一个地方） */
export function CanvasHost({ s, interactive }: { s: RemoteSession; interactive: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  const scrollStyle = useStore((st) => st.scrollStyle);
  useLayoutEffect(() => {
    const el = ref.current!;
    s.attach(el);
    s.setInteractive(interactive);
    if (interactive) s.focus();
    return () => {
      s.setInteractive(false);
      s.detach();
    };
  }, [s, interactive]);
  const native = interactive && s.scaleMode === "native";
  // 自动滚动、边缘滚动时不显示滚动条（见 scroll-style.ts）
  return <div ref={ref} className={`canvas-host ${native ? "native" : ""} ${native && s.zoom === 1 && scrollStyle !== "bar" ? "auto-scroll" : ""}`} />;
}

type Combo = { label: MsgKey; keys: string[] };

const WINDOWS_COMBOS: Combo[] = [
  { label: "combo.winStart", keys: ["MetaLeft"] },
  { label: "combo.altTab", keys: ["AltLeft", "Tab"] },
  { label: "combo.winD", keys: ["MetaLeft", "KeyD"] },
  { label: "combo.winE", keys: ["MetaLeft", "KeyE"] },
  { label: "combo.winR", keys: ["MetaLeft", "KeyR"] },
  { label: "combo.taskManager", keys: ["ControlLeft", "ShiftLeft", "Escape"] },
  { label: "combo.ctrlAltDel", keys: ["ControlLeft", "AltLeft", "Delete"] },
  { label: "combo.altF4", keys: ["AltLeft", "F4"] },
  { label: "combo.printScreen", keys: ["PrintScreen"] },
];

// Linux 桌面（GNOME / KDE 等）的常用快捷键
const LINUX_COMBOS: Combo[] = [
  { label: "combo.super", keys: ["MetaLeft"] },
  { label: "combo.altTab", keys: ["AltLeft", "Tab"] },
  { label: "combo.superD", keys: ["MetaLeft", "KeyD"] },
  { label: "combo.terminal", keys: ["ControlLeft", "AltLeft", "KeyT"] },
  { label: "combo.altF2", keys: ["AltLeft", "F2"] },
  { label: "combo.superL", keys: ["MetaLeft", "KeyL"] },
  { label: "combo.altF4", keys: ["AltLeft", "F4"] },
  { label: "combo.printScreen", keys: ["PrintScreen"] },
];

// macOS 的常用快捷键（Command 键在对方那边就是 MetaLeft）
const MAC_COMBOS: Combo[] = [
  { label: "combo.cmdTab", keys: ["MetaLeft", "Tab"] },
  { label: "combo.spotlight", keys: ["MetaLeft", "Space"] },
  { label: "combo.missionControl", keys: ["ControlLeft", "ArrowUp"] },
  { label: "combo.forceQuit", keys: ["MetaLeft", "AltLeft", "Escape"] },
  { label: "combo.cmdQ", keys: ["MetaLeft", "KeyQ"] },
  { label: "combo.lockMac", keys: ["ControlLeft", "MetaLeft", "KeyQ"] },
  { label: "combo.screenshotMac", keys: ["MetaLeft", "ShiftLeft", "Digit5"] },
];

/** 被控端平台对应的快捷键。hello 之前不知道平台，按系统名称猜（Windows 报告 "Windows 11 ..."，macOS 报告 "macOS 15.3"） */
const combosFor = (platform: Platform | null, os: string) => {
  if (platform === "mac") return MAC_COMBOS;
  if (platform === "linux") return LINUX_COMBOS;
  if (platform === "windows") return WINDOWS_COMBOS;
  return os === "" || /windows/i.test(os) ? WINDOWS_COMBOS : /^macos/i.test(os) ? MAC_COMBOS : LINUX_COMBOS;
};

type Menu = null | "quality" | "mouse" | "scale" | "keys" | "display" | "clipboard" | "audio" | "mic" | "privacy" | "sessions";

/** 鼠标模式的图标（工具栏的鼠标按钮显示现在的） */
const MOUSE_ICON_DATA: Record<MouseMode, typeof MouseData> = {
  auto: MouseData,
  desktop: MousePointerData,
  game: Gamepad2Data,
};

/** 顶端热区的高度（和 .hot-edge 一致） */
const HOT_EDGE = 6;
/** 鼠标从这个高度以内移出网页，也算移到了顶端（例如 macOS 的菜单栏常驻、带刘海的屏幕，网页顶端上面还有一条） */
const LEAVE_TOP = 48;
/**
 * 工具栏周围这一圈内不收起：跨过热区和工具栏之间的空隙；macOS 上的网页版全屏时鼠标碰到顶端，
 * 系统菜单栏和浏览器的工具栏会滑下来盖住工具栏，鼠标往下移出它们时还在这一圈里
 * （桌面版全屏时菜单栏不出现，见 src-tauri/src/fullscreen.rs）
 */
const KEEP_NEAR = 32;

/**
 * 全屏时悬浮工具栏的显示 / 收起。不用 CSS :hover：macOS 的系统菜单栏盖住顶端时网页就不算悬停了，
 * 工具栏会马上收起。这里只在鼠标明确离开（在网页里移到了工具栏附近以外）时才收起。
 * `win`：工具栏在哪个窗口里（弹出窗口的工具栏也用它，见 PopoutView）
 */
export function useToolbarReveal(
  active: boolean,
  toolbar: RefObject<HTMLElement | null>,
  win: Window = window,
  dock: ToolbarEdge = "top",
) {
  // 全屏中切换到别的连接时会重新挂载，这时鼠标还在工具栏上：先显示
  const [revealed, setRevealed] = useState(active);
  const shown = useRef(active);
  useEffect(() => {
    const set = (v: boolean) => {
      shown.current = v;
      setRevealed(v);
    };
    if (!active) {
      set(false);
      return;
    }
    const near = (x: number, y: number) => {
      const r = toolbar.current?.getBoundingClientRect();
      if (!r) return false;
      if (dock === "left") return x <= r.right + KEEP_NEAR && y >= r.top - KEEP_NEAR && y <= r.bottom + KEEP_NEAR;
      if (dock === "right") return x >= r.left - KEEP_NEAR && y >= r.top - KEEP_NEAR && y <= r.bottom + KEEP_NEAR;
      if (x < r.left - KEEP_NEAR || x > r.right + KEEP_NEAR) return false;
      return dock === "bottom" ? y >= r.top - KEEP_NEAR : y <= r.bottom + KEEP_NEAR;
    };
    const onPointer = (e: PointerEvent) => {
      const atEdge =
        dock === "bottom"
          ? e.clientY >= win.innerHeight - HOT_EDGE
          : dock === "left"
            ? e.clientX <= HOT_EDGE
            : dock === "right"
              ? e.clientX >= win.innerWidth - HOT_EDGE
              : e.clientY <= HOT_EDGE;
      if (atEdge && (e.buttons === 0 || e.type === "pointerdown")) set(true);
      else if (shown.current && !near(e.clientX, e.clientY)) set(false);
    };
    const onLeave = (e: MouseEvent) => {
      if (e.relatedTarget) return; // 还在网页里
      const edgeLeave =
        dock === "bottom"
          ? e.clientY >= win.innerHeight - LEAVE_TOP
          : dock === "left"
            ? e.clientX <= LEAVE_TOP
            : dock === "right"
              ? e.clientX >= win.innerWidth - LEAVE_TOP
              : e.clientY <= LEAVE_TOP;
      set(edgeLeave && e.buttons === 0);
    };
    const doc = win.document;
    win.addEventListener("pointermove", onPointer);
    win.addEventListener("pointerdown", onPointer);
    doc.addEventListener("mouseout", onLeave);
    return () => {
      win.removeEventListener("pointermove", onPointer);
      win.removeEventListener("pointerdown", onPointer);
      doc.removeEventListener("mouseout", onLeave);
    };
  }, [active, toolbar, win, dock]);
  return [revealed, setRevealed] as const;
}

export function SessionView({ s }: { s: RemoteSession }) {
  // 订阅语言切换（文案直接用导入的 t）
  useT();
  useSession(s);
  const immersive = useStore((st) => st.immersive);
  const toolbarDockPref = useStore((st) => st.toolbarDock);
  const toolbarAutoMemory = useStore((st) => st.toolbarAutoMemory);
  const multi = useStore((st) => st.sessions.length > 1);
  const title = useSessionTitle(s);
  const [menu, setMenu] = useState<Menu>(null);
  const [telemetryPinned, setTelemetryPinned] = useState(false);
  const [telemetryHoverExpanded, setTelemetryHoverExpanded] = useState(false);
  const [toast, setToast] = useState<string | null>(null);
  /** 正在往画面上拖文件 */
  const [dropping, setDropping] = useState(false);
  // 对方要求配对码、或者对方的身份变了（要重新配对）时输入的配对码
  const [pairing, setPairing] = useState("");
  const needsPairing =
    s.state === "closed" &&
    (s.closedReason?.kind === "pairingRequired" ||
      s.closedReason?.kind === "pairingFailed" ||
      s.closedReason?.kind === "pairingUnavailable" ||
      s.closedReason?.kind === "hostKeyChanged");
  const sessionViewRef = useRef<HTMLDivElement>(null);
  const toolbarRef = useRef<HTMLElement>(null);
  const toolbarInnerRef = useRef<HTMLDivElement>(null);
  const toolbarLayoutId = useId();
  const suppressClickRef = useRef(false);
  const releaseVelocityRef = useRef<{ x: number; y: number }>({ x: 0, y: 0 });
  const [sessionManualDock, setSessionManualDock] = useState<ToolbarEdge | null>(null);
  const [containerSize, setContainerSize] = useState({ width: 1280, height: 720 });
  const [toolbarContentSize, setToolbarContentSize] = useState<{ width: number; height: number } | null>(null);
  const [collapsed, setCollapsed] = useState(false);
  const [dragState, setDragState] = useState<{
    dx: number;
    dy: number;
    previewDock: ToolbarEdge;
    source: "toolbar" | "ear";
  } | null>(null);

  useLayoutEffect(() => {
    const el = sessionViewRef.current;
    if (!el) return;
    const syncSize = () => {
      const r = el.getBoundingClientRect();
      if (r.width > 0 && r.height > 0) {
        setContainerSize((prev) =>
          prev.width === Math.round(r.width) && prev.height === Math.round(r.height)
            ? prev
            : { width: Math.round(r.width), height: Math.round(r.height) },
        );
      }
    };
    syncSize();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(syncSize) : null;
    ro?.observe(el);
    window.addEventListener("resize", syncSize);
    return () => {
      ro?.disconnect();
      window.removeEventListener("resize", syncSize);
    };
  }, []);

  const isPortrait = containerSize.width > 0 && containerSize.height > containerSize.width;
  const prevOrientationRef = useRef(isPortrait);
  useEffect(() => {
    if (prevOrientationRef.current !== isPortrait) {
      prevOrientationRef.current = isPortrait;
      if (toolbarDockPref === "auto") setSessionManualDock(null);
    }
  }, [isPortrait, toolbarDockPref]);

  useEffect(() => {
    setSessionManualDock(null);
  }, [toolbarDockPref]);

  const toolbarDock = resolveToolbarDock(
    toolbarDockPref,
    sessionManualDock,
    containerSize.width,
    containerSize.height,
    toolbarAutoMemory,
  );
  const [revealed, setRevealed] = useToolbarReveal(immersive, toolbarRef, window, toolbarDock);
  const verticalDock = isVerticalDock(toolbarDock);
  const compactHorizontal = !verticalDock && containerSize.width < 780;
  const effectiveCollapsed = !immersive && collapsed && dragState?.source !== "toolbar";
  const tooltipPlacement = inwardPlacement(toolbarDock);

  useLayoutEffect(() => {
    const inner = toolbarInnerRef.current;
    if (!inner) return;
    const syncToolbarSize = () => {
      const bw = effectiveCollapsed && (toolbarDock === "left" || toolbarDock === "right") ? 1 : 2;
      const bh = effectiveCollapsed && (toolbarDock === "top" || toolbarDock === "bottom") ? 1 : 2;
      const w = Math.ceil(inner.offsetWidth) + bw;
      const h = Math.ceil(inner.offsetHeight) + bh;
      if (w > 0 && h > 0) {
        setToolbarContentSize((prev) => (prev && prev.width === w && prev.height === h ? prev : { width: w, height: h }));
      }
    };
    syncToolbarSize();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(syncToolbarSize) : null;
    ro?.observe(inner);
    return () => ro?.disconnect();
  }, [
    compactHorizontal,
    containerSize.height,
    containerSize.width,
    effectiveCollapsed,
    immersive,
    multi,
    s.canControl,
    s.displays.length,
    s.hostPlatform,
    s.micState,
    s.privacyState,
    s.state,
    toolbarDock,
  ]);

  // 菜单关掉后键盘回到远程画面（例如按 Esc 关掉画质面板后接着打字）
  const closeMenu = useCallback(() => {
    setMenu(null);
    s.focus();
  }, [s]);
  const toggleMenu = (m: Menu) => {
    setMenu((cur) => (cur === m ? null : m));
  };

  const beginEdgeDrag = (e: React.PointerEvent<HTMLElement>, source: "toolbar" | "ear") => {
    if (e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (source === "toolbar" && target?.closest(".popover, input, textarea, select, button:disabled")) {
      return;
    }
    if (source === "ear") e.preventDefault();
    const startX = e.clientX;
    const startY = e.clientY;
    let active = false;
    let vx = 0;
    let vy = 0;
    let lastX = startX;
    let lastY = startY;
    let lastT = performance.now();

    const onMove = (ev: PointerEvent) => {
      const dx = ev.clientX - startX;
      const dy = ev.clientY - startY;
      const now = performance.now();
      const dt = Math.max(4, now - lastT) / 1000;
      const ivx = (ev.clientX - lastX) / dt;
      const ivy = (ev.clientY - lastY) / dt;
      vx = vx * 0.45 + ivx * 0.55;
      vy = vy * 0.45 + ivy * 0.55;
      lastX = ev.clientX;
      lastY = ev.clientY;
      lastT = now;

      if (!active) {
        if (Math.hypot(dx, dy) < 4) return;
        active = true;
        suppressClickRef.current = true;
        setMenu(null);
        setTelemetryPinned(false);
      }
      const rect = sessionViewRef.current?.getBoundingClientRect();
      const previewDock = rect
        ? nearestToolbarDock(ev.clientX - rect.left, ev.clientY - rect.top, rect.width, rect.height)
        : toolbarDock;
      setDragState({ dx, dy, previewDock, source });
    };

    const onUp = (ev: PointerEvent) => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onUp);
      window.removeEventListener("pointercancel", onUp);
      if (active) {
        const stale = performance.now() - lastT > 80;
        releaseVelocityRef.current = stale
          ? { x: 0, y: 0 }
          : {
              x: Math.max(-1600, Math.min(1600, vx)),
              y: Math.max(-1600, Math.min(1600, vy)),
            };
        const rect = sessionViewRef.current?.getBoundingClientRect();
        const nextDock = rect
          ? nearestToolbarDock(ev.clientX - rect.left, ev.clientY - rect.top, rect.width, rect.height)
          : toolbarDock;
        setDragState(null);
        if (toolbarDockPref === "auto") {
          // 自动模式下按横竖屏分别记忆（top/bottom 仅记横屏，left/right 仅记竖屏），不覆盖全局 auto
          store.setToolbarAutoMemory(nextDock);
          const curPortrait = rect ? rect.height > rect.width : isPortrait;
          const matchesOrientation = curPortrait ? isVerticalDock(nextDock) : !isVerticalDock(nextDock);
          setSessionManualDock(matchesOrientation ? null : nextDock);
        } else {
          setSessionManualDock(nextDock);
          updateToolbarDock(nextDock);
        }
        s.focus();
        window.setTimeout(() => {
          suppressClickRef.current = false;
        }, 0);
      }
    };

    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onUp);
  };

  const blockDragClick = (e: React.MouseEvent) => {
    if (suppressClickRef.current) {
      suppressClickRef.current = false;
      e.preventDefault();
      e.stopPropagation();
    }
  };

  useEffect(() => {
    if (!toast) return;
    const t = window.setTimeout(() => setToast(null), 2400);
    return () => clearTimeout(t);
  }, [toast]);

  // 第一次锁定鼠标时（自动模式里被控端隐藏光标、进入游戏模式）提示怎么放开：
  // 全屏时 Esc 发给了对方，指针也碰不到顶端叫出工具栏
  const pointerLocked = s.pointerLocked;
  const lockHinted = useRef(false);
  useEffect(() => {
    if (!pointerLocked || lockHinted.current) return;
    lockHinted.current = true;
    setToast(t("session.mouseLocked"));
  }, [pointerLocked]);

  const fullscreen = async () => {
    setMenu(null);
    await toggleFullscreen();
    s.focus();
  };

  const typeClipboard = async () => {
    try {
      const text = await api.localClipboardText();
      if (!text) return setToast(t("session.noClipboard"));
      s.sendText(text);
      setToast(t("session.typed", { n: text.length }));
    } catch (e) {
      setToast(errorText(e));
    }
    s.focus();
  };

  const st = s.stats;
  const live = s.state === "live";
  const mouseIconData = MOUSE_ICON_DATA[s.mouseMode];
  // 同时看着好几个显示器（多屏）
  const showingAll = s.allDisplays && s.shown.length > 1;
  const rtt = st.rttMs != null ? Math.round(st.rttMs) : null;

  // 桌面端单屏远控时，按远端画面分辨率与 TitleBar 高度（40px）自适应主窗口宽高（悬浮工具栏不再占用固定高度）
  useEffect(() => {
    if (api.kind !== "desktop" || immersive || showingAll) return;
    if (st.width <= 0 || st.height <= 0) return;
    const titlebar = document.querySelector(".titlebar");
    const chromeH = Math.round(titlebar?.getBoundingClientRect().height || 40);
    void api.fitWindowForRemote(st.width, st.height, chromeH);
  }, [immersive, showingAll, st.width, st.height]);

  const telemetryMetrics = useMemo<TelemetryMetric[]>(() => {
    if (!live) return [];
    const list: TelemetryMetric[] = [
      {
        id: "rtt",
        label: "RTT",
        value: rtt != null ? `${rtt}ms` : "—",
        compactValue: rtt != null ? `${rtt}ms` : "—",
        severity: rtt != null && rtt > 200 ? "danger" : rtt != null && rtt > 100 ? "warning" : "normal",
        title: t("stats.rtt"),
        icon: <Activity size={11} strokeWidth={1.7} aria-hidden />,
      },
      {
        id: "fps",
        label: "FPS",
        value: `${Math.round(st.fps)}`,
        compactValue: `${Math.round(st.fps)}`,
        severity: "normal",
        title: t("stats.fps"),
        icon: <Gauge size={11} strokeWidth={1.7} aria-hidden />,
      },
      {
        id: "bitrate",
        label: st.direct ? t("session.direct") : t("session.relayed"),
        value: fmtCompactKbps(st.kbps),
        severity: "normal",
        title: `${t("stats.bitrate")} (${fmtKbps(st.kbps)})`,
        icon: <ArrowUpDown size={11} strokeWidth={1.7} aria-hidden />,
      },
      {
        id: "stall",
        label: t("stats.stallShort"),
        value: `${st.stallPct.toFixed(1)}%`,
        severity: st.stallPct > 5 ? "danger" : st.stallPct > 2 ? "warning" : "normal",
        title: t("stats.stall"),
        icon: <TriangleAlert size={11} strokeWidth={1.7} aria-hidden />,
      },
    ];
    if (s.encoder) {
      list.push({
        id: "encoder",
        label: COMPACT_CODEC_LABEL[s.encoder.codec],
        value: s.encoder.hardware ? t("session.hwShort") : t("session.swShort"),
        severity: "normal",
        title: s.encoder.name,
        icon: <Cpu size={11} strokeWidth={1.7} aria-hidden />,
      });
    }
    if (st.width > 0) {
      const shortEdgeLabel = st.height > 0 ? `${Math.min(st.width, st.height)}p` : `${st.width}p`;
      list.push({
        id: "res",
        label: "RES",
        value: shortEdgeLabel,
        compactValue: shortEdgeLabel,
        severity: "normal",
        title: `${t("stats.resolution")} (${st.width}×${st.height})`,
        icon: <Monitor size={11} strokeWidth={1.7} aria-hidden />,
      });
    }
    if (s.syncActive && s.syncStats.videoDelayMs >= 5) {
      list.push({
        id: "sync",
        label: "SYNC",
        value: `+${Math.round(s.syncStats.videoDelayMs)}ms`,
        severity: "normal",
        title: t("session.syncTitle"),
        icon: <Clock size={11} strokeWidth={1.7} aria-hidden />,
      });
    }
    return list;
  }, [
    live,
    rtt,
    s.encoder,
    s.syncActive,
    s.syncStats.videoDelayMs,
    st.direct,
    st.fps,
    st.height,
    st.kbps,
    st.stallPct,
    st.width,
  ]);

  const telemetryDetails = useMemo<TelemetryDetailRow[]>(() => {
    if (!live) return [];
    const enc = s.encoder;
    const jitter = st.jitterMs != null ? `${st.jitterMs.toFixed(1)} ms` : "—";
    const decode = st.decodeMs > 0 ? `${st.decodeMs.toFixed(1)} ms` : "—";
    const res = st.width > 0 ? `${st.width}×${st.height}` : enc ? `${enc.width}×${enc.height}` : "—";
    const codecLine = enc
      ? `${CODEC_LABEL[enc.codec]} · ${enc.name} (${enc.hardware ? t("quality.hardware") : t("quality.software")})`
      : CODEC_LABEL[s.settings.codec];
    const rows: TelemetryDetailRow[] = [
      {
        id: "path",
        label: t("stats.path"),
        value: st.direct ? t("stats.directUdp") : t("session.relayed"),
        icon: <ArrowUpDown size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "encoder",
        label: t("stats.encoder"),
        value: codecLine,
        icon: <Cpu size={11.5} strokeWidth={1.6} aria-hidden />,
        wrap: true,
      },
      {
        id: "resolution",
        label: t("stats.resolution"),
        value: res,
        icon: <Monitor size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "fps",
        label: t("stats.fps"),
        value: `${Math.round(st.fps)} fps`,
        icon: <Gauge size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "bitrate",
        label: t("stats.bitrate"),
        value: fmtKbps(st.kbps),
        icon: <ArrowUpDown size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "rtt",
        label: t("stats.rtt"),
        value: rtt != null ? `${rtt} ms` : "—",
        severity: rtt != null && rtt > 200 ? "danger" : rtt != null && rtt > 100 ? "warning" : "normal",
        icon: <Activity size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "decode",
        label: t("stats.decode"),
        value: decode,
        icon: <Cpu size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "jitter",
        label: t("stats.jitter"),
        value: jitter,
        icon: <Activity size={11.5} strokeWidth={1.6} aria-hidden />,
      },
      {
        id: "stall",
        label: t("stats.stall"),
        value: `${st.stallPct.toFixed(1)}%`,
        severity: st.stallPct > 5 ? "danger" : st.stallPct > 2 ? "warning" : "normal",
        icon: <TriangleAlert size={11.5} strokeWidth={1.6} aria-hidden />,
      },
    ];
    if (s.syncActive && s.syncStats.videoDelayMs >= 5) {
      rows.push({
        id: "sync",
        label: "SYNC",
        value: `+${Math.round(s.syncStats.videoDelayMs)} ms`,
        icon: <Clock size={11.5} strokeWidth={1.6} aria-hidden />,
      });
    }
    return rows;
  }, [
    live,
    rtt,
    s.encoder,
    s.settings.codec,
    s.syncActive,
    s.syncStats.videoDelayMs,
    st.decodeMs,
    st.direct,
    st.fps,
    st.height,
    st.jitterMs,
    st.kbps,
    st.stallPct,
    st.width,
  ]);

  const EarArrowIconData =
    toolbarDock === "bottom"
      ? ChevronUpData
      : toolbarDock === "left"
        ? ChevronRightData
        : toolbarDock === "right"
          ? ChevronLeftData
          : ChevronDownData;

  const CollapseArrowIconData =
    toolbarDock === "bottom"
      ? ChevronDownData
      : toolbarDock === "left"
        ? ChevronLeftData
        : toolbarDock === "right"
          ? ChevronRightData
          : ChevronUpData;

  const { reduced: reducedMotion, toolbar: toolbarSpring } = useReducedMotionSpring();
  const immersiveHidden = immersive && !revealed && menu === null && !telemetryPinned && dragState === null;

  const boxWidth = toolbarContentSize?.width ?? (effectiveCollapsed ? (verticalDock ? 27 : 56) : verticalDock ? 56 : 560);
  const boxHeight = toolbarContentSize?.height ?? (effectiveCollapsed ? (verticalDock ? 56 : 27) : verticalDock ? 420 : 46);
  const edgePad = effectiveCollapsed ? 0 : 10;

  let baseX = Math.round((containerSize.width - boxWidth) / 2);
  let baseY = edgePad;
  if (toolbarDock === "bottom") {
    baseX = Math.round((containerSize.width - boxWidth) / 2);
    baseY = Math.round(containerSize.height - edgePad - boxHeight);
  } else if (toolbarDock === "left") {
    baseX = edgePad;
    baseY = Math.round((containerSize.height - boxHeight) / 2);
  } else if (toolbarDock === "right") {
    baseX = Math.round(containerSize.width - edgePad - boxWidth);
    baseY = Math.round((containerSize.height - boxHeight) / 2);
  }

  let targetX = baseX;
  let targetY = baseY;
  if (dragState) {
    targetX = baseX + dragState.dx;
    targetY = baseY + dragState.dy;
  } else if (immersiveHidden) {
    if (toolbarDock === "bottom") targetY = containerSize.height + 16;
    else if (toolbarDock === "left") targetX = -boxWidth - 16;
    else if (toolbarDock === "right") targetX = containerSize.width + 16;
    else targetY = -boxHeight - 16;
  }

  const targetRadius = !effectiveCollapsed
    ? "14px 14px 14px 14px"
    : toolbarDock === "bottom"
      ? "10px 10px 0px 0px"
      : toolbarDock === "left"
        ? "0px 10px 10px 0px"
        : toolbarDock === "right"
          ? "10px 0px 0px 10px"
          : "0px 0px 10px 10px";

  const toolbarAnimate = {
    x: targetX,
    y: targetY,
    width: boxWidth,
    height: boxHeight,
    borderRadius: targetRadius,
    opacity: !toolbarContentSize || immersiveHidden ? 0 : 1,
  };

  const relVel = releaseVelocityRef.current;
  const toolbarTransition = reducedMotion
    ? toolbarSpring
    : dragState
      ? {
          x: { duration: 0 },
          y: { duration: 0 },
          width: toolbarSpring,
          height: toolbarSpring,
          borderRadius: toolbarSpring,
          opacity: { duration: 0.08 },
        }
      : {
          x: { ...toolbarSpring, velocity: relVel.x },
          y: { ...toolbarSpring, velocity: relVel.y },
          width: toolbarSpring,
          height: toolbarSpring,
          borderRadius: toolbarSpring,
          opacity: toolbarSpring,
        };

  const itemLayoutProp = reducedMotion ? false : ("position" as const);

  return (
    <div ref={sessionViewRef} className={`session-view ${immersive ? "immersive" : ""}`}>
      {immersive && <div className={`hot-edge ${toolbarDock}`} />}
      {immersive && !revealed && !menu && !telemetryPinned && (
        <button
          className={`fullscreen-grabber ${toolbarDock}`}
          onClick={() => setRevealed(true)}
          aria-label={t("session.quality")}
        >
          <span className="dot live" />
          {!verticalDock && <span>{title}</span>}
        </button>
      )}
      {dragState && <div className={`toolbar-snap-preview edge-${dragState.previewDock}`} aria-hidden />}
      <PopoverDockProvider dock={toolbarDock}>
        <LayoutGroup id={toolbarLayoutId}>
          <motion.header
            ref={toolbarRef}
            initial={false}
            animate={toolbarAnimate}
            transition={toolbarTransition}
            onPointerDown={(e) => beginEdgeDrag(e, effectiveCollapsed ? "ear" : "toolbar")}
            onClickCapture={blockDragClick}
            className={`toolbar dock-${toolbarDock} ${verticalDock ? "vertical" : "horizontal"} ${compactHorizontal ? "compact" : ""} ${revealed || telemetryPinned ? "revealed" : ""} ${effectiveCollapsed ? "collapsed-ear" : ""} ${dragState ? "dragging" : ""}`}
            style={{
              pointerEvents: immersiveHidden ? "none" : "auto",
              overflow: menu === null && !telemetryHoverExpanded ? "hidden" : "visible",
            }}
          >
            <div
              ref={toolbarInnerRef}
              className={`toolbar-inner ${verticalDock ? "vertical" : "horizontal"} ${compactHorizontal ? "compact" : ""} ${effectiveCollapsed ? "collapsed-ear" : ""}`}
            >
              {effectiveCollapsed ? (
                <button
                  type="button"
                  className="toolbar-ear-btn"
                  onClick={() => {
                    setCollapsed(false);
                    s.focus();
                  }}
                  aria-label={t("toolbar.expand")}
                  title={t("toolbar.expand")}
                >
                  <span className={`dot ${s.state}`} />
                  <MorphIcon icon={EarArrowIconData} size={13} strokeWidth={1.75} />
                </button>
              ) : (
              <>
                {verticalDock ? (
                  <>
                    <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="tb-vertical-head">
                      <button
                        type="button"
                        className="tb-drag-handle"
                        aria-label={t("toolbar.dragHandle")}
                        title={t("toolbar.dragHandle")}
                        data-tauri-drag-region="false"
                      >
                        <GripHorizontal size={14} strokeWidth={1.6} aria-hidden />
                      </button>
                      {immersive && multi ? (
                        <div className="menu-anchor">
                          <button
                            type="button"
                            className={`tb-vertical-dot-btn ${menu === "sessions" ? "on" : ""}`}
                            title={t("session.switchSession")}
                            onClick={() => toggleMenu("sessions")}
                          >
                            <span className={`dot ${s.state}`} />
                          </button>
                          <AnimatePresence>
                            {menu === "sessions" && <SessionSwitcher key="sessions" current={s} onClose={closeMenu} />}
                          </AnimatePresence>
                        </div>
                      ) : (
                        <span className="tb-vertical-dot" title={`${title} · ${fmtCode(s.code)}`}>
                          <span className={`dot ${s.state}`} />
                        </span>
                      )}
                    </motion.div>
                    <motion.span layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="tb-sep" />
                  </>
                ) : (
                  <motion.button
                    layout={itemLayoutProp}
                    transition={{ layout: SPRING_TOOLBAR }}
                    type="button"
                    className="tb-drag-handle"
                    aria-label={t("toolbar.dragHandle")}
                    title={t("toolbar.dragHandle")}
                    data-tauri-drag-region="false"
                  >
                    <GripVertical size={14} strokeWidth={1.6} aria-hidden />
                  </motion.button>
                )}

                {/* 像浏览器的地址栏：连的是哪台、现在怎么样（纵栏时绿点已并入顶部把手旁） */}
                <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="addr relative">
                  {!verticalDock && (
                    <motion.div
                      initial={false}
                      animate={{ opacity: telemetryHoverExpanded ? 0 : 1 }}
                      transition={reducedMotion ? { duration: 0 } : SPRING_TELEMETRY}
                      style={{ pointerEvents: telemetryHoverExpanded ? "none" : "auto" }}
                      className="flex min-w-0 items-center gap-[8px]"
                    >
                      {immersive && multi ? (
                        // 全屏时看不到标签栏：在这里切换到其它连接
                        <div className="menu-anchor addr-switch">
                          <button
                            type="button"
                            className={`addr-title switcher ${menu === "sessions" ? "on" : ""}`}
                            title={t("session.switchSession")}
                            onClick={() => toggleMenu("sessions")}
                          >
                            <span className={`dot ${s.state}`} />
                            <span className="host">{title}</span>
                            <ChevronDown size={14} strokeWidth={1.5} aria-hidden />
                          </button>
                          <AnimatePresence>
                            {menu === "sessions" && <SessionSwitcher key="sessions" current={s} onClose={closeMenu} />}
                          </AnimatePresence>
                        </div>
                      ) : (
                        <div className="addr-title">
                          <span className={`dot ${s.state}`} />
                          <span className="host">{title}</span>
                        </div>
                      )}
                      {!compactHorizontal && (
                        <span
                          className="addr-code"
                          title={s.safety ? `${t("session.safety", { code: s.safety })} · ${t("session.safetyHint")}` : undefined}
                        >
                          {fmtCode(s.code)}
                        </span>
                      )}
                    </motion.div>
                  )}

                <div className="addr-stats-anchor">
                  {live ? (
                    <TelemetryStack
                      metrics={telemetryMetrics}
                      details={telemetryDetails}
                      detailTitle={t("stats.title")}
                      dock={toolbarDock}
                      pinned={telemetryPinned}
                      onPinnedChange={(next) => {
                        if (next) setMenu(null);
                        setTelemetryPinned(next);
                        if (!next) s.focus();
                      }}
                      onExpandedChange={setTelemetryHoverExpanded}
                      onDragEnd={() => s.focus()}
                      suppressed={dragState !== null || effectiveCollapsed}
                      ariaLabel={t("session.statsHint")}
                      closeLabel={t("session.close")}
                    />
                  ) : (
                    <div className="addr-stats" title={sessionStateText(s)}>
                      <span className="muted">{verticalDock || compactHorizontal ? "…" : sessionStateText(s)}</span>
                    </div>
                  )}
                </div>
              </motion.div>

              <motion.span layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="tb-sep" />

              <FluidTooltipGroup
                placement={tooltipPlacement}
                suppressed={menu !== null || dragState !== null || effectiveCollapsed}
                className="tb-right"
              >
                {s.displays.length > 1 && (
                  <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
                    <FluidTooltipAnchor id="display" label={t("session.switchDisplay")}>
                      <button
                        type="button"
                        className={`tb-btn ${verticalDock || compactHorizontal ? "icon" : ""}`}
                        onClick={() => toggleMenu("display")}
                        aria-label={t("session.switchDisplay")}
                      >
                        <Monitor size={16} strokeWidth={1.5} aria-hidden />
                        {!verticalDock && !compactHorizontal && (
                          <>
                            <span className="tb-btn-label">
                              {showingAll ? t("session.allDisplays") : t("session.display", { n: s.currentDisplay + 1 })}
                            </span>
                            <ChevronDown size={13} strokeWidth={1.5} className="tb-btn-label" aria-hidden />
                          </>
                        )}
                      </button>
                    </FluidTooltipAnchor>
              <AnimatePresence>
                {menu === "display" && (
                  <Dropdown key="display" onClose={closeMenu} className="display-menu">
                    {s.displays.map((d) => {
                      const popped = s.isPopped(d.index);
                      const canPop = s.canPopOut(d.index);
                      return (
                        <div key={d.index} className="dd-row">
                          <button
                            className={`dd-item ${(showingAll ? s.shown.includes(d.index) : d.index === s.currentDisplay) ? "active" : ""}`}
                            onClick={() => {
                              // 点一个显示器：只看它；它在单独的窗口里时切到那个窗口
                              if (popped) {
                                setMenu(null);
                                s.focusPopout(d.index);
                                return;
                              }
                              s.selectDisplay(d.index);
                              closeMenu();
                            }}
                          >
                            <span>
                              {t("session.display", { n: d.index + 1 })}
                              {d.primary ? t("session.primary") : ""}
                              {popped && <span className="muted small block">{t("session.inWindow")}</span>}
                            </span>
                            <span className="muted small tabular-nums">
                              {d.width}×{d.height}
                            </span>
                          </button>
                          {(popped || canPop) && (
                            // 放到单独的窗口里 / 放回来（要在点击里开窗口：浏览器只在用户操作里让开）
                            <button
                              className="dd-icon"
                              title={popped ? t("session.popIn") : t("session.popOut")}
                              onClick={() => {
                                if (popped) {
                                  s.dockDisplay(d.index);
                                  closeMenu();
                                } else {
                                  setMenu(null);
                                  if (!s.popOut(d.index)) setToast(t("session.popOutFailed"));
                                }
                              }}
                            >
                              {popped ? <ArrowDownLeft size={15} strokeWidth={1.5} aria-hidden /> : <ArrowUpRight size={15} strokeWidth={1.5} aria-hidden />}
                            </button>
                          )}
                        </div>
                      );
                    })}
                    {s.canShowAll && (
                      <>
                        <div className="dd-sep" />
                        <label className="dd-item toggle">
                          <span>
                            {t("session.showAll")}
                            <span className="muted small block">{t("session.showAllHint")}</span>
                            {s.displays.length > s.maxStreams && (
                              <span className="muted small block">{t("session.showAllLimit", { n: s.maxStreams })}</span>
                            )}
                          </span>
                          <Switch
                            checked={s.allDisplays}
                            onCheckedChange={(checked) => {
                              s.setAllDisplays(checked);
                              s.focus();
                            }}
                          />
                        </label>
                        <div className="dd-foot muted small">{t("session.popOutHint")}</div>
                      </>
                    )}
                  </Dropdown>
                )}
              </AnimatePresence>
            </motion.div>
          )}

          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
            <FluidTooltipAnchor id="quality" label={t("session.quality")}>
              <button
                type="button"
                className={`tb-btn ${verticalDock || compactHorizontal ? "icon" : ""} ${menu === "quality" ? "on" : ""}`}
                aria-label={t("session.quality")}
                onClick={() => toggleMenu("quality")}
              >
                <SlidersHorizontal size={16} strokeWidth={1.5} aria-hidden />
                {!verticalDock && !compactHorizontal && <span className="tb-btn-label">{t("session.quality")}</span>}
              </button>
            </FluidTooltipAnchor>
            <AnimatePresence>
              {menu === "quality" && <QualityPanel key="quality" s={s} onClose={closeMenu} />}
            </AnimatePresence>
          </motion.div>

          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
            <FluidTooltipAnchor id="keys" label={t("session.shortcuts")}>
              <button
                type="button"
                className={`tb-btn icon ${menu === "keys" ? "on" : ""}`}
                aria-label={t("session.shortcuts")}
                onClick={() => toggleMenu("keys")}
              >
                <Keyboard size={16} strokeWidth={1.5} aria-hidden />
              </button>
            </FluidTooltipAnchor>
            <AnimatePresence>
              {menu === "keys" && (
                <Dropdown key="keys" onClose={closeMenu}>
                  {s.hostActions.length > 0
                    ? // 手机：系统操作（返回、主页……），对方列出了哪些就显示哪些
                      s.hostActions.map((a) => (
                        <button
                          key={a}
                          className="dd-item"
                          onClick={() => {
                            s.sendSystem(a);
                            closeMenu();
                            s.focus();
                          }}
                        >
                          {t(`action.${a}` as const)}
                        </button>
                      ))
                    : combosFor(s.hostPlatform, s.hostOs).map((c) => (
                        <button
                          key={c.label}
                          className="dd-item"
                          onClick={() => {
                            s.sendCombo(c.keys);
                            closeMenu();
                            s.focus();
                          }}
                        >
                          {t(c.label)}
                        </button>
                      ))}
                  {s.hostPlatform === "mac" && (
                    <>
                      <div className="dd-sep" />
                      <label className="dd-item toggle">
                        <span>{t("session.swapCtrlCommand")}</span>
                        <Switch
                          checked={s.swapCtrlCommand}
                          onCheckedChange={(checked) => {
                            s.setSwapCtrlCommand(checked);
                            closeMenu();
                            s.focus();
                          }}
                        />
                      </label>
                    </>
                  )}
                </Dropdown>
              )}
            </AnimatePresence>
          </motion.div>

          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
            <FluidTooltipAnchor id="clipboard" label={t("session.clipboard")}>
              <button
                type="button"
                className={`tb-btn icon ${menu === "clipboard" ? "on" : ""}`}
                aria-label={t("session.clipboard")}
                onClick={() => toggleMenu("clipboard")}
              >
                <Clipboard size={16} strokeWidth={1.5} aria-hidden />
                {s.clipboardSync && <span className="tb-dot" />}
              </button>
            </FluidTooltipAnchor>
            <AnimatePresence>
              {menu === "clipboard" && (
                <Dropdown key="clipboard" onClose={closeMenu}>
                  <label className="dd-item toggle">
                    <span>
                      {t("session.clipSync")}
                      <span className="muted small block">
                        {t(api.kind === "web" ? "session.clipSyncHintWeb" : "session.clipSyncHint")}
                      </span>
                      <span className="muted small block">
                        {t(api.kind === "web" ? "session.clipFilesHintWeb" : "session.clipFilesHint")}
                      </span>
                    </span>
                    <Switch
                      checked={s.clipboardSync}
                      onCheckedChange={(checked) => s.setClipboardSync(checked)}
                    />
                  </label>
                  <button
                    className="dd-item"
                    onClick={() => {
                      closeMenu();
                      void typeClipboard();
                    }}
                  >
                    <span>
                      {t("session.clipType")}
                      <span className="muted small block">{t("session.clipTypeHint")}</span>
                    </span>
                  </button>
                </Dropdown>
              )}
            </AnimatePresence>
          </motion.div>
          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
            <FluidTooltipAnchor id="audio" label={s.audioEnabled ? t("session.sound") : t("session.soundMuted")}>
              <button
                type="button"
                className={`tb-btn icon ${menu === "audio" ? "on" : ""}`}
                aria-label={s.audioEnabled ? t("session.sound") : t("session.soundMuted")}
                onClick={() => toggleMenu("audio")}
              >
                <MorphIcon icon={s.audioEnabled ? Volume2Data : VolumeXData} size={16} strokeWidth={1.5} />
                {s.audioEnabled && s.audioError !== null ? (
                  <span className="tb-dot warn" />
                ) : (
                  s.audioEnabled && s.avSync && <span className="tb-dot" />
                )}
              </button>
            </FluidTooltipAnchor>
            <AnimatePresence>
              {menu === "audio" && (
                <Dropdown key="audio" onClose={closeMenu} className="audio-menu">
                  <label className="dd-item toggle">
                    <span>
                      {t("session.playSound")}
                      <span className="muted small block">{audioHint(s)}</span>
                    </span>
                    <Switch
                      checked={s.audioEnabled}
                      onCheckedChange={(checked) => s.setAudioEnabled(checked)}
                    />
                  </label>
                  <label className={`dd-item toggle ${s.audioEnabled ? "" : "disabled"}`}>
                    <span>
                      {t("session.avSync")}
                      <span className="muted small block">{t("session.avSyncHint")}</span>
                      <span className="muted small block">{syncHint(s)}</span>
                    </span>
                    <Switch
                      checked={s.avSync}
                      disabled={!s.audioEnabled}
                      onCheckedChange={(checked) => s.setAvSync(checked)}
                    />
                  </label>
                </Dropdown>
              )}
            </AnimatePresence>
          </motion.div>
          {s.micState !== null && s.micState !== "unsupported" && (
            // 支持麦克风转发时才显示，Windows 缺驱动时也能打开开关触发安装
            <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
              <FluidTooltipAnchor id="mic" label={s.micLive ? t("session.micOn") : t("session.mic")}>
                <button
                  type="button"
                  className={`tb-btn icon ${menu === "mic" ? "on" : ""}`}
                  aria-label={s.micLive ? t("session.micOn") : t("session.mic")}
                  onClick={() => toggleMenu("mic")}
                >
                  <MorphIcon icon={s.micEnabled ? MicData : MicOffData} size={16} strokeWidth={1.5} />
                  {micProblem(s) ? <span className="tb-dot warn" /> : s.micLive && <span className="tb-dot" />}
                </button>
              </FluidTooltipAnchor>
              <AnimatePresence>
                {menu === "mic" && (
                  <Dropdown key="mic" onClose={closeMenu} className="audio-menu">
                    <label className="dd-item toggle">
                      <span>
                        {t("mic.send")}
                        <span className="muted small block">{micHint(s)}</span>
                      </span>
                      <Switch
                        checked={s.micEnabled}
                        onCheckedChange={(checked) => s.setMicEnabled(checked)}
                      />
                    </label>
                  </Dropdown>
                )}
              </AnimatePresence>
            </motion.div>
          )}
          {s.privacyState !== null && (
            // 防窥模式：对方说了它的状态才显示（Windows、macOS 被控端）；开不了的也显示，在菜单里说明为什么
            <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
              <FluidTooltipAnchor id="privacy" label={s.privacyState === "on" ? t("session.privacyOn") : t("session.privacy")}>
                <button
                  type="button"
                  className={`tb-btn icon ${menu === "privacy" || privacyActive(s) ? "on" : ""}`}
                  aria-label={s.privacyState === "on" ? t("session.privacyOn") : t("session.privacy")}
                  onClick={() => toggleMenu("privacy")}
                >
                  <MorphIcon icon={privacyActive(s) ? ShieldData : ShieldOffData} size={16} strokeWidth={1.5} />
                  {s.privacyState === "failed" ? (
                    <span className="tb-dot warn" />
                  ) : (
                    s.privacyState === "on" && <span className="tb-dot" />
                  )}
                </button>
              </FluidTooltipAnchor>
              <AnimatePresence>
                {menu === "privacy" && (
                  <Dropdown key="privacy" onClose={closeMenu} className="audio-menu">
                    <label className={`dd-item toggle ${privacyUsable(s) ? "" : "disabled"}`}>
                      <span>
                        {t("privacy.toggle")}
                        <span className="muted small block">{privacyHint(s)}</span>
                      </span>
                      <Switch
                        checked={privacyActive(s)}
                        disabled={!privacyUsable(s)}
                        onCheckedChange={(checked) => s.setPrivacy(checked)}
                      />
                    </label>
                    {privacyUsable(s) && (
                      <>
                        <div className="dd-sep" />
                        <div className="dd-foot muted small">{t("privacy.note")}</div>
                      </>
                    )}
                  </Dropdown>
                )}
              </AnimatePresence>
            </motion.div>
          )}
          {s.hostPlatform !== "android" && s.hostPlatform !== "ios" && (
            // 鼠标：自动 / 桌面 / 游戏（见 input.ts），还有画面里有光标时显不显示本机光标。手机是点触屏的，没有这些
            <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
              <FluidTooltipAnchor id="mouse" label={t("session.mouse", { mode: t(`mouse.${s.mouseMode}`) })}>
                <button
                  type="button"
                  className={`tb-btn icon ${menu === "mouse" || s.mouseMode === "game" ? "on" : ""}`}
                  aria-label={t("session.mouse", { mode: t(`mouse.${s.mouseMode}`) })}
                  onClick={() => toggleMenu("mouse")}
                >
                  <MorphIcon icon={mouseIconData} size={16} strokeWidth={1.5} />
                </button>
              </FluidTooltipAnchor>
              <AnimatePresence>
                {menu === "mouse" && <MouseMenu key="mouse" s={s} onClose={closeMenu} />}
              </AnimatePresence>
            </motion.div>
          )}
          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="menu-anchor">
            <FluidTooltipAnchor id="scale" label={t("scale.title")}>
              <button
                type="button"
                className={`tb-btn icon ${menu === "scale" || s.scaleMode === "native" ? "on" : ""}`}
                aria-label={t("scale.title")}
                onClick={() => toggleMenu("scale")}
              >
                <Scan size={16} strokeWidth={1.5} aria-hidden />
              </button>
            </FluidTooltipAnchor>
            <AnimatePresence>
              {menu === "scale" && <ScaleMenu key="scale" s={s} onClose={closeMenu} />}
            </AnimatePresence>
          </motion.div>
          {!s.canControl && (
            <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="inline-flex items-center gap-1.5">
              {verticalDock || compactHorizontal ? (
                <FluidTooltipAnchor id="upgrade" label={`${t("session.watchOnlyBadge")} · ${t("session.requestUpgrade")}`}>
                  <button
                    type="button"
                    className="tb-btn icon"
                    aria-label={t("session.requestUpgrade")}
                    onClick={() => s.requestControlUpgrade()}
                  >
                    <Hand size={16} strokeWidth={1.5} aria-hidden />
                  </button>
                </FluidTooltipAnchor>
              ) : (
                <>
                  <Badge>{t("session.watchOnlyBadge")}</Badge>
                  <Button variant="secondary" size="sm" className="h-7 px-2.5 text-[12px]" onClick={() => s.requestControlUpgrade()}>
                    {t("session.requestUpgrade")}
                  </Button>
                </>
              )}
            </motion.div>
          )}
          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="inline-flex items-center">
            <FluidTooltipAnchor id="fullscreen" label={immersive ? t("session.exitFullscreen") : t("session.fullscreen")}>
              <button
                type="button"
                className={`tb-btn icon ${immersive ? "on" : ""}`}
                aria-label={immersive ? t("session.exitFullscreen") : t("session.fullscreen")}
                onClick={fullscreen}
              >
                <MorphIcon icon={immersive ? Minimize2Data : Maximize2Data} size={16} strokeWidth={1.5} />
              </button>
            </FluidTooltipAnchor>
          </motion.div>
          <span className="tb-sep" />
          <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="inline-flex items-center">
            <FluidTooltipAnchor id="disconnect" label={t("session.disconnect")}>
              <button
                type="button"
                className="tb-btn icon danger"
                aria-label={t("session.disconnect")}
                onClick={() => closeTab(s.id)}
              >
                <Power size={16} strokeWidth={1.5} aria-hidden />
              </button>
            </FluidTooltipAnchor>
          </motion.div>
          {!immersive && (
            <motion.div layout={itemLayoutProp} transition={{ layout: SPRING_TOOLBAR }} className="inline-flex items-center">
              <FluidTooltipAnchor id="collapse" label={t("toolbar.collapse")}>
                <button
                  type="button"
                  className="tb-btn icon tb-collapse-btn"
                  aria-label={t("toolbar.collapse")}
                  onClick={() => {
                    setMenu(null);
                    setTelemetryPinned(false);
                    setCollapsed(true);
                    s.focus();
                  }}
                >
                  <MorphIcon icon={CollapseArrowIconData} size={15} strokeWidth={1.6} />
                </button>
              </FluidTooltipAnchor>
            </motion.div>
          )}
        </FluidTooltipGroup>
            </>
          )}
            </div>
          </motion.header>
        </LayoutGroup>
      </PopoverDockProvider>

      <div
        className={`stage ${dropping ? "dropping" : ""}`}
        // 拖到画面上的文件（文件夹也行）：放进对方的剪贴板，在对方那里粘贴（见 files.ts）。桌面版的窗口里拖放由 Tauri 接管
        onDragOver={(e) => {
          if (api.kind !== "web" || !live || !e.dataTransfer.types.includes("Files")) return;
          e.preventDefault();
          e.dataTransfer.dropEffect = "copy";
          if (!dropping) setDropping(true);
        }}
        onDragLeave={(e) => {
          if (e.currentTarget === e.target) setDropping(false);
        }}
        onDrop={(e) => {
          if (api.kind !== "web" || !live) return;
          e.preventDefault();
          setDropping(false);
          const files = LocalFiles.fromDataTransfer(e.dataTransfer);
          if (files && s.offerFiles(files)) setToast(t("session.filesOffered"));
        }}
      >
        <CanvasHost s={s} interactive={s.state === "live"} />
        {dropping && <div className="drop-hint">{t("session.dropFiles")}</div>}

        {s.state !== "live" && (
          <div className="stage-overlay">
            {s.state === "closed" ? (
              <div className="overlay-card">
                <AlertTriangle size={26} strokeWidth={1.5} aria-hidden />
                <div className="overlay-title">{s.retries > 0 ? t("session.reconnectFailed") : t("session.lost")}</div>
                <div className="muted">{s.closedReason ? problemText(s.closedReason) : t("session.ended")}</div>
                {needsPairing && (
                  <input
                    className="pairing-input"
                    value={pairing}
                    maxLength={64}
                    autoComplete="off"
                    placeholder={t("partner.codePlaceholder")}
                    aria-label={t("connect.pairing")}
                    autoFocus
                    onChange={(e) => setPairing(e.target.value)}
                    onKeyDown={(e) => {
                      if (e.key === "Enter" && isValidPairingInput(pairing)) s.pairWith(pairing);
                    }}
                  />
                )}
                <div className="overlay-actions">
                  {needsPairing ? (
                    <Button
                      variant="primary"
                      size="sm"
                      disabled={!isValidPairingInput(pairing)}
                      onClick={() => s.pairWith(pairing)}
                    >
                      <RefreshCw size={14} strokeWidth={1.5} aria-hidden />
                      <span>{t("session.pairAndReconnect")}</span>
                    </Button>
                  ) : (
                    <Button variant="primary" size="sm" onClick={() => s.reconnect()}>
                      <RefreshCw size={14} strokeWidth={1.5} aria-hidden />
                      <span>{t("session.reconnect")}</span>
                    </Button>
                  )}
                  <Button variant="ghost" size="sm" onClick={() => closeTab(s.id)}>
                    {t("session.close")}
                  </Button>
                </div>
              </div>
            ) : s.state === "waiting" ? (
              <div className="overlay-card">
                <span className="spinner large" />
                <div className="overlay-title">{t("session.waiting")}</div>
                <div className="muted small">{t("session.waitingHint")}</div>
                <div className="overlay-actions">
                  <Button variant="ghost" size="sm" onClick={() => closeTab(s.id)}>
                    {t("session.close")}
                  </Button>
                </div>
              </div>
            ) : (
              <div className="overlay-card">
                <span className="spinner large" />
                <div className="overlay-title">
                  {s.state === "reconnecting" ? t("session.reconnecting") : t("session.connecting")}
                </div>
                {s.closedReason && <div className="muted small">{problemText(s.closedReason)}</div>}
                {s.retries > 0 && <div className="muted small">{t("session.attempt", { n: s.retries })}</div>}
              </div>
            )}
          </div>
        )}

        {s.notice && (
          <div className="notice" onClick={() => s.dismissNotice()}>
            <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
            <span>{noticeText(s.notice)}</span>
          </div>
        )}
        {live && s.gamePaused && <div className="lock-hint">{t("session.clickToLock")}</div>}
        {s.remoteFiles && (
          <div className="files-bar">
            <span className="files-bar-text">
              {s.download
                ? t("session.downloading", {
                    pct: s.download.total > 0 ? Math.floor((s.download.done * 100) / s.download.total) : 0,
                  })
                : t("session.remoteFiles", {
                    n: s.remoteFiles.items.length,
                    names: s.remoteFiles.items
                      .slice(0, 3)
                      .map((i) => i.path[0])
                      .join("、")
                      .concat(s.remoteFiles.items.length > 3 ? "…" : ""),
                  })}
            </span>
            <Button variant="primary" size="sm" disabled={s.download !== null} onClick={() => void s.downloadRemoteFiles()}>
              {t("session.download")}
            </Button>
            <Button variant="ghost" size="icon" className="h-7 w-7" disabled={s.download !== null} onClick={() => s.dismissRemoteFiles()}>
              <X size={13} strokeWidth={1.5} aria-hidden />
            </Button>
          </div>
        )}
        {toast && <div className="toast">{toast}</div>}
      </div>
    </div>
  );
}

/** 鼠标菜单：三种模式（点了马上生效，游戏模式马上锁定指针），画面里有光标时显不显示本机光标，怎么放开鼠标 */
function MouseMenu({ s, onClose }: { s: RemoteSession; onClose: () => void }) {
  const localCursor = useStore((st) => st.localCursor);
  const game = s.mouseMode === "game";
  return (
    <Dropdown onClose={onClose} className="mouse-menu">
      <div className="dd-title pop-title">{t("mouse.title")}</div>
      {MOUSE_MODES.map((m) => {
        const iconData = MOUSE_ICON_DATA[m];
        return (
          <button
            key={m}
            className={`dd-item mode ${s.mouseMode === m ? "active" : ""}`}
            onClick={() => {
              // 在点击里换：游戏模式要马上锁定指针，浏览器只在用户操作里让锁定
              s.setMouseMode(m);
              onClose();
            }}
          >
            <MorphIcon icon={iconData} size={18} strokeWidth={1.5} />
            <span>
              {t(`mouse.${m}`)}
              <span className="muted small block">{t(`mouse.${m}.hint`)}</span>
            </span>
          </button>
        );
      })}
      <div className="dd-sep" />
      <label className={`dd-item toggle ${game ? "disabled" : ""}`}>
        <span>
          {t("mouse.localCursor")}
          <span className="muted small block">{t(game ? "mouse.localCursor.game" : "mouse.localCursor.hint")}</span>
        </span>
        <Switch
          checked={localCursor}
          disabled={game}
          onCheckedChange={(checked) => store.setLocalCursor(checked)}
        />
      </label>
      <div className="dd-sep" />
      <div className="dd-foot muted small">{t("mouse.footer")}</div>
    </Dropdown>
  );
}

/** 显示方式：适应窗口 / 原始大小 / 本地放大，以及原始大小时的滚屏方式（见 scroll-style.ts） */
function ScaleMenu({ s, onClose }: { s: RemoteSession; onClose: () => void }) {
  const scrollStyle = useStore((st) => st.scrollStyle);
  // 放大时只用滚动条（自动滚动、边缘滚动只用在 1:1）：滚屏方式先不能选，原因写在 title 里
  const zoomed = s.scaleMode === "native" && s.zoom !== 1;
  return (
    <Dropdown onClose={onClose} className="scale-menu">
      {SCALE_MODES.map((m) => (
        <button
          key={m}
          className={`dd-item ${s.scaleMode === m && (m === "fit" || s.zoom === 1) ? "active" : ""}`}
          aria-pressed={s.scaleMode === m && (m === "fit" || s.zoom === 1)}
          onClick={() => {
            s.setScaleMode(m);
            onClose();
          }}
        >
          {t(`scale.${m}`)}
        </button>
      ))}
      <div className="dd-sep" />
      {ZOOM_LEVELS.map((zoom) => (
        <button
          key={zoom}
          className={`dd-item ${s.scaleMode === "native" && s.zoom === zoom ? "active" : ""}`}
          aria-pressed={s.scaleMode === "native" && s.zoom === zoom}
          onClick={() => {
            s.setScaleMode("native", zoom);
            onClose();
          }}
        >
          {t("scale.zoomPercent", { percent: zoom * 100 })}
        </button>
      ))}
      <div className="dd-sep" />
      <div className="dd-title pop-title">{t("scale.scrollStyle")}</div>
      {SCROLL_STYLES.map((m) => (
        <button
          key={m}
          className={`dd-item ${scrollStyle === m ? "active" : ""}`}
          disabled={zoomed}
          title={zoomed ? t("scale.zoomScrollbar") : undefined}
          onClick={() => {
            updateScrollStyle(m);
            onClose();
          }}
        >
          {t(`scroll.${m}`)}
        </button>
      ))}
    </Dropdown>
  );
}

function audioHint(s: RemoteSession): string {
  if (!s.audioEnabled) return t("audio.muted");
  if (s.audioError !== null) return t("notice.audioFailed", { detail: s.audioError });
  const st = s.audio.stats;
  return st ? t("audio.jitter", { ms: Math.round(st.targetMs) }) : t("audio.remote");
}

/** 麦克风打开了、但声音没发过去（本机采集不了，或者对方现在接不了） */
function micProblem(s: RemoteSession): boolean {
  return s.micError !== null || (s.micEnabled && s.micState !== "ready");
}

function micHint(s: RemoteSession): string {
  if (s.micError !== null) return t(`mic.local.${s.micError}` as const);
  const device = s.hostPlatform === "windows" ? "Steam Streaming Microphone" : "Airhand Microphone";
  switch (s.micState) {
    case "noDevice":
      return t("mic.noDevice");
    case "steamMissing":
      return t("mic.steamMissing");
    case "preparing":
      return s.hostPlatform === "windows" ? t("mic.preparingSteam") : t("mic.preparing");
    case "setupFailed":
      return t("mic.setupFailed", { detail: s.micDetail ?? "—" });
    case "busy":
      return t("mic.busy");
    case "failed":
      return t("mic.failed", { device, detail: s.micDetail ?? "—" });
    default: {
      const hint = t(s.micLive ? "mic.live" : "mic.ready", { device });
      return s.hostPlatform === "mac" ? `${hint} ${t("mic.macPermission")}` : hint;
    }
  }
}

/** 防窥模式开着或者正在打开 */
function privacyActive(s: RemoteSession): boolean {
  return s.privacyState === "on" || s.privacyState === "starting";
}

/** 对方能开防窥模式（Windows 装了虚拟显示器驱动、Mac 允许了辅助功能，设置也允许） */
function privacyUsable(s: RemoteSession): boolean {
  return s.privacyState !== "unavailable" && s.privacyState !== "notAllowed";
}

/** 防窥模式现在怎么样。对方是 Mac 时不换虚拟显示器，开不了的原因也不一样 */
function privacyHint(s: RemoteSession): string {
  const mac = s.hostPlatform === "mac";
  switch (s.privacyState) {
    case "unavailable":
      return t(mac ? "privacy.unavailableMac" : "privacy.unavailable");
    case "notAllowed":
      return t("privacy.notAllowed");
    case "starting":
      return t(mac ? "privacy.startingMac" : "privacy.starting");
    case "on":
      return t("privacy.on");
    case "failed":
      return t("privacy.failed", { detail: s.privacyDetail ?? "—" });
    default:
      return t(mac ? "privacy.offMac" : "privacy.off");
  }
}

function syncHint(s: RemoteSession): string {
  if (!s.audioEnabled) return t("sync.needSound");
  const { skewMs, videoDelayMs, extraMs } = s.syncStats;
  if (skewMs === null) return t("sync.waiting");
  const skew = Math.round(skewMs);
  if (!s.avSync) return skew >= 0 ? t("sync.audioLate", { ms: skew }) : t("sync.videoLate", { ms: -skew });
  const before = skew >= 0 ? t("sync.wasAudioLate", { ms: skew }) : t("sync.wasVideoLate", { ms: -skew });
  if (extraMs > 0) return t("sync.audioDelayed", { ms: Math.round(extraMs), before });
  return t("sync.videoDelayed", { ms: Math.round(videoDelayMs), before });
}

/** 全屏时切换到其它连接（标签栏藏起来了），仍然保持全屏 */
function SessionSwitcher({ current, onClose }: { current: RemoteSession; onClose: () => void }) {
  const sessions = useStore((st) => st.sessions);
  return (
    <Dropdown onClose={onClose} className="left session-menu">
      {sessions.map((x) => (
        <SwitcherItem
          key={x.id}
          s={x}
          active={x === current}
          onPick={() => {
            onClose();
            store.setView(x.id);
          }}
        />
      ))}
    </Dropdown>
  );
}

function SwitcherItem({ s, active, onPick }: { s: RemoteSession; active: boolean; onPick: () => void }) {
  useSession(s);
  const title = useSessionTitle(s);
  return (
    <button className={`dd-item ${active ? "active" : ""}`} onClick={onPick}>
      <span className="dd-main">
        <span className={`dot ${s.state}`} />
        <span className="ellipsis">{title}</span>
      </span>
      <span className="muted small">{s.state === "live" ? fmtCode(s.code) : sessionStateText(s)}</span>
    </button>
  );
}

function Dropdown({ children, onClose, className = "" }: { children: ReactNode; onClose: () => void; className?: string }) {
  return (
    <Popover className={`dropdown ${className}`} onClose={onClose}>
      {children}
    </Popover>
  );
}
