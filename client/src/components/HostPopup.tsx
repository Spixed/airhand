import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import {
  Check as CheckData,
  ChevronDown as ChevronDownData,
  ChevronUp as ChevronUpData,
  Eye as EyeData,
  Monitor as MonitorData,
  Power as PowerData,
  X as XData,
} from "lucide";
import { animate, motion, useMotionValue, type Transition } from "motion/react";
import type { ControllerInfo, HostStateSnapshot, SessionDecision, SessionPermissions } from "../lib/api";
import { SPRING_MORPH, SPRING_SNAPPY, useReducedMotionSpring } from "../lib/motion-physics";
import "../lib/theme";
import { Button } from "./ui/Button";
import { MorphIcon, type MorphIconProps } from "./ui/MorphIcon";
import { cn } from "./ui/cn";

declare global {
  interface Window {
    __updateHostPopup?: (state: HostStateSnapshot) => void;
  }
}

const OUTER_WIDTH = 376;
const BASE_OUTER_HEIGHT = 440;
const EXPANDED_CARD_WIDTH = 344;
const CAPSULE_MIN_WIDTH = 210;
const CAPSULE_MAX_WIDTH = 360;
const CAPSULE_ROW_HEIGHT = 28;
const PILL_LEAVE_GRACE_MS = 80;
const DRAG_THRESHOLD_PX = 4;

const IS_WINDOWS =
  typeof navigator !== "undefined" && /Win/.test(navigator.platform || navigator.userAgent || "");

const COLLAPSE_SPRING: Transition = {
  type: "spring",
  stiffness: 420,
  damping: 30,
  mass: 0.85,
};

type PillTone = "neutral" | "emerald" | "danger";

interface CapsuleActionDef {
  id: string;
  label: string;
  icon: MorphIconProps["icon"];
  tone: PillTone;
  onClick: () => void;
}

function formatError(err: unknown): string {
  if (!err) return "";
  if (typeof err === "string") return err;
  if (typeof err === "object") {
    const obj = err as { detail?: unknown; message?: unknown; kind?: unknown };
    if (typeof obj.detail === "string" && obj.detail) return obj.detail;
    if (typeof obj.message === "string" && obj.message) return obj.message;
    if (typeof obj.kind === "string" && obj.kind) return obj.kind;
  }
  try {
    return JSON.stringify(err);
  } catch {
    return String(err);
  }
}

function defaultPreset(base?: Partial<SessionPermissions>): SessionPermissions {
  return {
    watch: true,
    control: true,
    files: false,
    clipboard: true,
    terminal: false,
    privacy: false,
    adminUac: false,
    ...base,
  };
}

function dotToneClass(hasPending: boolean, anyControl: boolean): string {
  if (hasPending) return "bg-[var(--warn)]";
  if (anyControl) return "bg-[var(--emerald)]";
  return "bg-[var(--text-3)]";
}

function peerDisplayName(c: ControllerInfo): string {
  return c.peer?.name || c.peer?.ip || "Controller";
}

function pillToneClasses(tone: PillTone, isOpen: boolean): string {
  if (tone === "emerald") {
    return cn(
      "text-[var(--text-3)] border-transparent bg-transparent",
      "hover:bg-[var(--emerald-soft)] hover:border-[var(--emerald-border)] hover:text-[var(--emerald)]",
      isOpen && "bg-[var(--emerald-soft)] border-[var(--emerald-border)] text-[var(--emerald)]",
    );
  }
  if (tone === "danger") {
    return cn(
      "text-[var(--text-3)] border-transparent bg-transparent",
      "hover:bg-[rgba(239,68,68,0.12)] hover:border-[rgba(239,68,68,0.35)] hover:text-[var(--danger)]",
      isOpen && "bg-[rgba(239,68,68,0.12)] border-[rgba(239,68,68,0.35)] text-[var(--danger)]",
    );
  }
  return cn(
    "text-[var(--text-3)] border-transparent bg-transparent",
    "hover:bg-[var(--surface-2)] hover:border-[var(--border)] hover:text-[var(--text)]",
    isOpen && "bg-[var(--surface-2)] border-[var(--border)] text-[var(--text)]",
  );
}

export function HostPopup() {
  const [hostState, setHostState] = useState<HostStateSnapshot | null>(null);
  const [pendingPresets, setPendingPresets] = useState<Record<string, SessionPermissions>>({});
  const [collapsed, setCollapsed] = useState(false);
  const [openPillId, setOpenPillId] = useState<string | null>(null);
  const [errorText, setErrorText] = useState("");
  const [drawerHeight, setDrawerHeight] = useState(140);
  const [baseCapsuleWidth, setBaseCapsuleWidth] = useState(230);
  const [labelWidths, setLabelWidths] = useState<Record<string, number>>({});

  const { reduced, morph, snappy } = useReducedMotionSpring();
  const cardScaleMv = useMotionValue(1);

  const cardRef = useRef<HTMLDivElement>(null);
  const drawerInnerRef = useRef<HTMLDivElement>(null);
  const baseCapsuleMeasureRef = useRef<HTMLDivElement>(null);
  const labelMeasureRefs = useRef(new Map<string, HTMLSpanElement>());
  const capsuleActionsRef = useRef<HTMLDivElement>(null);
  const capsuleBtnRefs = useRef(new Map<string, HTMLButtonElement>());

  const leaveTimerRef = useRef<number | undefined>(undefined);
  const lastSizeKeyRef = useRef("");
  const lastHitRectKeyRef = useRef("");
  const lastStateKeyRef = useRef("");
  const prevCollapsedRef = useRef(collapsed);
  const suppressCapsuleClickRef = useRef(false);

  const applyHostState = useCallback((next: HostStateSnapshot | null) => {
    if (!next) return;
    const key = JSON.stringify({
      controllers: next.controllers,
      uacAvailable: Boolean(next.uacAvailable),
    });
    if (key === lastStateKeyRef.current) return;
    lastStateKeyRef.current = key;
    setHostState(next);
  }, []);

  const reportHitRect = useCallback(() => {
    const el = cardRef.current;
    if (!el) return;
    const r = el.getBoundingClientRect();
    const x = Math.floor(r.left);
    const y = Math.floor(r.top);
    const width = Math.ceil(r.width);
    const height = Math.ceil(r.height);
    if (width <= 0 || height <= 0) return;
    const key = `${x},${y},${width},${height}`;
    if (key === lastHitRectKeyRef.current) return;
    lastHitRectKeyRef.current = key;
    void invoke("host_popup_set_hit_rect", { x, y, width, height }).catch(() => {});
  }, []);

  const sendResize = useCallback((width: number, height: number) => {
    const w = Math.ceil(width);
    const h = Math.ceil(height);
    if (w <= 0 || h <= 0) return;
    const key = `${w}x${h}`;
    if (key === lastSizeKeyRef.current) return;
    lastSizeKeyRef.current = key;
    void invoke("host_popup_resize", { width: w, height: h }).catch(() => {});
  }, []);

  const refreshState = useCallback(() => {
    void invoke<HostStateSnapshot>("host_state")
      .then((snap) => applyHostState(snap))
      .catch(() => {});
  }, [applyHostState]);

  useEffect(() => {
    window.__updateHostPopup = (state: HostStateSnapshot) => {
      applyHostState(state);
    };
    const unlistenPromise = listen<HostStateSnapshot>("host-state-changed", (e) => {
      applyHostState(e.payload);
    }).catch(() => () => {});
    refreshState();
    const timer = window.setInterval(refreshState, 1200);
    return () => {
      if (window.__updateHostPopup) delete window.__updateHostPopup;
      void unlistenPromise.then((unlisten) => unlisten());
      window.clearInterval(timer);
      window.clearTimeout(leaveTimerRef.current);
    };
  }, [applyHostState, refreshState]);

  const runCommand = useCallback(
    async (cmd: string, args: Record<string, unknown>) => {
      setErrorText("");
      try {
        await invoke(cmd, args);
        const next = await invoke<HostStateSnapshot>("host_state");
        applyHostState(next);
      } catch (err) {
        setErrorText(formatError(err));
      }
    },
    [applyHostState],
  );

  const list = hostState?.controllers ?? [];
  const uacAvailable = Boolean(hostState?.uacAvailable);
  const first = list[0] ?? null;
  const hasPending = list.some((c) => Boolean(c.pendingApproval || c.upgradeRequested));
  const anyControl = list.some((c) => Boolean(c.permissions?.control));

  const capsuleSummary = useMemo(() => {
    if (!first) return "Airhand";
    const firstName = peerDisplayName(first);
    if (hasPending) {
      return list.length > 1
        ? `${firstName} 等 ${list.length} 项请求`
        : `${firstName}${first.pendingApproval ? " 请求接入" : " 请求控制"}`;
    }
    const modeLabel = anyControl ? "控制中" : "仅观摩";
    return list.length > 1 ? `${firstName} 等 ${list.length} 个 · ${modeLabel}` : `${firstName} · ${modeLabel}`;
  }, [anyControl, first, hasPending, list.length]);

  const decideWithPreset = useCallback(
    async (c: ControllerInfo, decision: SessionDecision) => {
      const sid = String(c.sessionId);
      const preset = pendingPresets[sid];
      setErrorText("");
      try {
        await invoke("host_session_decision", { sessionId: sid, decision });
        if (decision !== "reject" && preset) {
          const merged: SessionPermissions = {
            ...preset,
            watch: true,
            control: decision === "allowControl",
            adminUac: uacAvailable ? Boolean(preset.adminUac) : false,
          };
          setPendingPresets((prev) => {
            const next = { ...prev };
            delete next[sid];
            return next;
          });
          await invoke("host_session_grant_permissions", { sessionId: sid, permissions: merged }).catch(() => {});
        } else {
          setPendingPresets((prev) => {
            const next = { ...prev };
            delete next[sid];
            return next;
          });
        }
        const snap = await invoke<HostStateSnapshot>("host_state");
        applyHostState(snap);
      } catch (err) {
        setErrorText(formatError(err));
      }
    },
    [applyHostState, pendingPresets, uacAvailable],
  );

  const capsuleActions = useMemo<CapsuleActionDef[]>(() => {
    if (!first) return [];
    const sid = String(first.sessionId);
    const p = first.permissions;
    const isPending = Boolean(first.pendingApproval || first.upgradeRequested);

    if (isPending) {
      return [
        {
          id: "allow",
          label: "允许控制",
          icon: CheckData,
          tone: "emerald",
          onClick: () => void decideWithPreset(first, "allowControl"),
        },
        {
          id: "deny",
          label: "拒绝",
          icon: XData,
          tone: "danger",
          onClick: () => {
            if (first.pendingApproval) {
              void runCommand("host_session_decision", { sessionId: sid, decision: "reject" });
            } else {
              void runCommand("host_session_downgrade_watch", { sessionId: sid });
            }
          },
        },
        {
          id: "expand",
          label: "展开",
          icon: ChevronUpData,
          tone: "neutral",
          onClick: () => setCollapsed(false),
        },
      ];
    }

    const isControl = Boolean(p?.control);
    return [
      {
        id: "mode",
        label: isControl ? "切仅观摩" : "恢复控制",
        icon: isControl ? EyeData : MonitorData,
        tone: "neutral",
        onClick: () => {
          if (isControl) {
            void runCommand("host_session_downgrade_watch", { sessionId: sid });
          } else {
            const next: SessionPermissions = { ...defaultPreset(p), ...p, control: true };
            void runCommand("host_session_grant_permissions", { sessionId: sid, permissions: next });
          }
        },
      },
      {
        id: "disconnect",
        label: "断开",
        icon: PowerData,
        tone: "danger",
        onClick: () => void runCommand("host_session_disconnect", { sessionId: sid }),
      },
      {
        id: "expand",
        label: "展开",
        icon: ChevronUpData,
        tone: "neutral",
        onClick: () => setCollapsed(false),
      },
    ];
  }, [decideWithPreset, first, runCommand]);

  // 测量收起态胶囊基础宽度与每个按钮标签的自然宽度（不强制等宽）
  const capsuleMeasureKey = `${capsuleSummary}|${capsuleActions.map((a) => `${a.id}:${a.label}`).join("|")}`;
  useLayoutEffect(() => {
    if (baseCapsuleMeasureRef.current) {
      const measured = Math.ceil(baseCapsuleMeasureRef.current.getBoundingClientRect().width);
      if (measured > 0) {
        const clamped = Math.min(CAPSULE_MAX_WIDTH, Math.max(CAPSULE_MIN_WIDTH, measured));
        setBaseCapsuleWidth((prev) => (prev === clamped ? prev : clamped));
      }
    }
    const nextWidths: Record<string, number> = {};
    for (const act of capsuleActions) {
      const el = labelMeasureRefs.current.get(act.id);
      if (el) nextWidths[act.id] = Math.ceil(el.getBoundingClientRect().width);
    }
    setLabelWidths((prev) => {
      const keys = Object.keys(nextWidths);
      if (keys.length === Object.keys(prev).length && keys.every((k) => prev[k] === nextWidths[k])) {
        return prev;
      }
      return nextWidths;
    });
  }, [capsuleMeasureKey, capsuleActions]);

  // 监测展开态抽屉真实内容高度（供 motion 裁剪高度与外部窗口按需扩容）
  useLayoutEffect(() => {
    const inner = drawerInnerRef.current;
    if (!inner) return;
    const syncDrawer = () => {
      const h = Math.ceil(inner.scrollHeight);
      if (h > 0) {
        setDrawerHeight((prev) => (prev === h ? prev : h));
      }
    };
    syncDrawer();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(syncDrawer) : null;
    ro?.observe(inner);
    return () => ro?.disconnect();
  }, [hostState, errorText, pendingPresets]);

  useEffect(() => {
    if (collapsed) return;
    const neededH = Math.ceil(drawerHeight + 40);
    if (neededH > BASE_OUTER_HEIGHT) {
      sendResize(OUTER_WIDTH, neededH);
    } else if (lastSizeKeyRef.current && lastSizeKeyRef.current !== `${OUTER_WIDTH}x${BASE_OUTER_HEIGHT}`) {
      sendResize(OUTER_WIDTH, BASE_OUTER_HEIGHT);
    }
  }, [collapsed, drawerHeight, sendResize]);

  useLayoutEffect(() => {
    reportHitRect();
    const el = cardRef.current;
    if (!el || typeof ResizeObserver === "undefined") return;
    const ro = new ResizeObserver(reportHitRect);
    ro.observe(el);
    return () => ro.disconnect();
  }, [reportHitRect]);

  // 展开/收起时触发 glisse/menu 风格的右下角锚定 scale 微弹（0.92 -> 1）
  useEffect(() => {
    const wasCollapsed = prevCollapsedRef.current;
    prevCollapsedRef.current = collapsed;
    if (wasCollapsed === collapsed) return;

    if (!collapsed) {
      window.clearTimeout(leaveTimerRef.current);
      setOpenPillId(null);
    }

    if (reduced) {
      cardScaleMv.jump(1);
      return;
    }

    if (wasCollapsed && !collapsed) {
      cardScaleMv.jump(0.92);
      const controls = animate(cardScaleMv, 1, SPRING_MORPH);
      return () => controls.stop();
    }
    cardScaleMv.jump(1.02);
    const controls = animate(cardScaleMv, 1, SPRING_SNAPPY);
    return () => controls.stop();
  }, [cardScaleMv, collapsed, reduced]);

  const openPill = useCallback((id: string) => {
    window.clearTimeout(leaveTimerRef.current);
    setOpenPillId((prev) => (prev === id ? prev : id));
  }, []);

  const scheduleClosePill = useCallback((id: string) => {
    window.clearTimeout(leaveTimerRef.current);
    leaveTimerRef.current = window.setTimeout(() => {
      setOpenPillId((cur) => (cur === id ? null : cur));
    }, PILL_LEAVE_GRACE_MS);
  }, []);

  // 收起态胶囊全区拖动（含按钮外空白区、按钮边缘与按钮本体）：拖动 >=4px 触发窗口拖拽，单击按钮正常触发操作
  const handleCapsulePointerDown = useCallback((e: React.PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    const startX = e.clientX;
    const startY = e.clientY;
    const startedOnBtn = Boolean((e.target as HTMLElement | null)?.closest("button"));
    let dragging = false;

    const cleanup = () => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onUp);
      window.removeEventListener("pointercancel", onCancel);
    };

    const onMove = (ev: PointerEvent) => {
      if (dragging || (ev.buttons & 1) === 0) return;
      if (
        Math.abs(ev.clientX - startX) >= DRAG_THRESHOLD_PX ||
        Math.abs(ev.clientY - startY) >= DRAG_THRESHOLD_PX
      ) {
        dragging = true;
        suppressCapsuleClickRef.current = true;
        window.dispatchEvent(new PointerEvent("pointercancel"));
        void invoke("plugin:window|start_dragging").catch(() => {});
      }
    };

    const onUp = () => {
      cleanup();
      if (!dragging && !startedOnBtn) {
        setCollapsed(false);
      }
      if (dragging) {
        window.setTimeout(() => {
          suppressCapsuleClickRef.current = false;
        }, 0);
      }
    };

    const onCancel = () => {
      cleanup();
      window.setTimeout(() => {
        suppressCapsuleClickRef.current = false;
      }, 0);
    };

    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onCancel);
  }, []);

  const handleCapsuleClickCapture = useCallback((e: React.MouseEvent<HTMLDivElement>) => {
    if (!suppressCapsuleClickRef.current) return;
    suppressCapsuleClickRef.current = false;
    e.stopPropagation();
    e.preventDefault();
  }, []);

  // 鼠标放在胶囊按钮下缘横向划过或跨越 2px 间隙时，保持共享组内切换连续稳定
  const handleCapsuleActionsPointerMove = useCallback(
    (e: React.PointerEvent<HTMLDivElement>) => {
      if (e.target !== capsuleActionsRef.current) return;
      for (const act of capsuleActions) {
        const btn = capsuleBtnRefs.current.get(act.id);
        if (!btn) continue;
        const r = btn.getBoundingClientRect();
        if (e.clientX >= r.left - 2 && e.clientX <= r.right + 2) {
          openPill(act.id);
          return;
        }
      }
    },
    [capsuleActions, openPill],
  );

  const handleHeaderPointerDown = useCallback((e: React.PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    if ((e.target as HTMLElement | null)?.closest("button")) return;
    void invoke("plugin:window|start_dragging").catch(() => {});
  }, []);

  const activeExtraLabelW = openPillId ? (labelWidths[openPillId] ?? 0) : 0;
  const collapsedWidth = Math.min(CAPSULE_MAX_WIDTH, Math.max(CAPSULE_MIN_WIDTH, baseCapsuleWidth + activeExtraLabelW));

  const cardTransition: Transition = reduced
    ? { duration: 0 }
    : collapsed
      ? COLLAPSE_SPRING
      : morph;

  const pillHoverTransition: Transition = reduced ? { duration: 0 } : snappy;
  const containerTransition: Transition =
    collapsed && prevCollapsedRef.current === collapsed ? pillHoverTransition : cardTransition;

  return (
    <div className="h-screen w-screen bg-transparent">
      {/* 离屏测量收起胶囊自然宽度与各按钮标签自然宽度（避免把所有按钮拉成同宽） */}
      <div className="pointer-events-none fixed -top-[9999px] left-0 opacity-0" aria-hidden>
        <div
          ref={baseCapsuleMeasureRef}
          className="inline-flex items-center justify-between gap-2 border py-[5px] pr-[7px] pl-[11px]"
        >
          <div className="flex min-w-0 items-center gap-[7px]">
            <span className="h-[7px] w-[7px] shrink-0 rounded-full" />
            <span className="max-w-[165px] truncate text-[12px] font-semibold">{capsuleSummary}</span>
          </div>
          <div className="flex shrink-0 items-center gap-[2px]">
            {capsuleActions.map((act) => (
              <span key={act.id} className="inline-flex h-7 items-center justify-center px-1.5">
                <span className="h-[14px] w-[14px]" />
              </span>
            ))}
          </div>
        </div>
        {capsuleActions.map((act) => (
          <span
            key={act.id}
            ref={(el) => {
              if (el) labelMeasureRefs.current.set(act.id, el);
              else labelMeasureRefs.current.delete(act.id);
            }}
            className="inline-block pl-1 text-[11px] font-medium whitespace-nowrap"
          >
            {act.label}
          </span>
        ))}
      </div>

      <motion.div
        ref={cardRef}
        id="card"
        initial={false}
        animate={{
          width: collapsed ? collapsedWidth : EXPANDED_CARD_WIDTH,
          borderRadius: collapsed ? 22 : 16,
          paddingTop: collapsed ? 5 : 10,
          paddingBottom: collapsed ? 5 : 10,
          paddingLeft: collapsed ? 11 : 12,
          paddingRight: collapsed ? 7 : 12,
        }}
        transition={containerTransition}
        onUpdate={reportHitRect}
        onAnimationComplete={reportHitRect}
        style={{
          transformOrigin: "bottom right",
          scale: cardScaleMv,
        }}
        className={cn(
          "fixed right-2 bottom-2 border border-[var(--border-strong)] bg-[var(--surface-1)] text-[var(--text)] shadow-[var(--shadow)] select-none",
          "transition-colors duration-150 hover:bg-[var(--surface-2)]",
        )}
      >
        {/* 收起态紧凑胶囊（全区拖动 + 共享 80ms hover 宽限期三图标按钮） */}
        <motion.div
          initial={false}
          animate={{
            height: collapsed ? CAPSULE_ROW_HEIGHT : 0,
            opacity: collapsed ? 1 : 0,
            y: collapsed ? 0 : -4,
          }}
          transition={cardTransition}
          style={{ pointerEvents: collapsed ? "auto" : "none" }}
          onPointerDown={handleCapsulePointerDown}
          onClickCapture={handleCapsuleClickCapture}
          className="flex items-center justify-between gap-2 overflow-hidden cursor-grab active:cursor-grabbing"
        >
          <div className="flex min-w-0 flex-1 items-center gap-[7px]">
            <span className={cn("h-[7px] w-[7px] shrink-0 rounded-full", dotToneClass(hasPending, anyControl))} />
            <span className="max-w-[165px] truncate text-[12px] font-semibold text-[var(--text)]">
              {capsuleSummary}
            </span>
          </div>

          <div
            ref={capsuleActionsRef}
            onPointerMove={handleCapsuleActionsPointerMove}
            className="flex shrink-0 items-center gap-[2px]"
          >
            {capsuleActions.map((act) => {
              const isOpen = openPillId === act.id;
              const labelW = labelWidths[act.id] ?? 0;
              return (
                <Button
                  key={act.id}
                  ref={(el) => {
                    if (el) capsuleBtnRefs.current.set(act.id, el);
                    else capsuleBtnRefs.current.delete(act.id);
                  }}
                  variant="ghost"
                  size="sm"
                  aria-label={act.label}
                  title={act.label}
                  onPointerEnter={() => openPill(act.id)}
                  onPointerLeave={() => scheduleClosePill(act.id)}
                  onFocus={() => openPill(act.id)}
                  onBlur={() => scheduleClosePill(act.id)}
                  onClick={(e) => {
                    e.stopPropagation();
                    act.onClick();
                  }}
                  className={cn(
                    "h-7 gap-0 rounded-full border px-1.5 text-[11px] font-medium",
                    pillToneClasses(act.tone, isOpen),
                  )}
                >
                  <MorphIcon icon={act.icon} size={14} strokeWidth={1.6} className="shrink-0" />
                  <motion.span
                    initial={false}
                    animate={{
                      width: isOpen ? labelW : 0,
                      opacity: isOpen ? 1 : 0,
                    }}
                    transition={pillHoverTransition}
                    className="inline-block overflow-hidden whitespace-nowrap text-left"
                  >
                    <span className="inline-block pl-1">{act.label}</span>
                  </motion.span>
                </Button>
              );
            })}
          </div>
        </motion.div>

        {/* 展开态抽屉（glisse/menu 裁剪显现） */}
        <motion.div
          initial={false}
          animate={{
            height: collapsed ? 0 : drawerHeight,
            opacity: collapsed ? 0 : 1,
          }}
          transition={cardTransition}
          style={{ pointerEvents: collapsed ? "none" : "auto" }}
          className="overflow-hidden"
        >
          <div ref={drawerInnerRef} className="min-h-0">
            <div
              data-tauri-drag-region
              onPointerDown={handleHeaderPointerDown}
              className="mb-2 flex cursor-grab items-center justify-between gap-2 border-b border-[var(--divider)] pb-2 active:cursor-grabbing"
            >
              <div data-tauri-drag-region className="pointer-events-none flex items-center gap-[7px] text-[12.5px] font-semibold">
                <span
                  data-tauri-drag-region
                  className={cn("h-[7px] w-[7px] shrink-0 rounded-full", dotToneClass(hasPending, anyControl))}
                />
                <span data-tauri-drag-region>Airhand</span>
              </div>
              <div className="flex shrink-0 items-center gap-1.5">
                <span
                  data-tauri-drag-region
                  className="pointer-events-none rounded-[6px] border border-[var(--border)] bg-[var(--surface-2)] px-[7px] py-[2px] font-mono text-[11px] tracking-[0.4px] text-[var(--text)] tabular-nums"
                >
                  {first?.safety || "---"}
                </span>
                <Button
                  variant="ghost"
                  size="icon"
                  title="收起"
                  aria-label="收起"
                  onPointerDown={(e) => e.stopPropagation()}
                  onClick={(e) => {
                    e.stopPropagation();
                    setCollapsed(true);
                  }}
                  className="h-6 w-6 rounded-[7px] text-[var(--text-3)] hover:border-[var(--border)] hover:bg-[var(--surface-2)] hover:text-[var(--text)]"
                >
                  <MorphIcon icon={ChevronDownData} size={14} strokeWidth={1.6} />
                </Button>
              </div>
            </div>

            <div className="flex flex-col">
              {list.map((c, idx) => {
                const sid = String(c.sessionId);
                const p = c.permissions ?? defaultPreset();
                const isControl = Boolean(p.control);
                const isPending = Boolean(c.pendingApproval || c.upgradeRequested);
                const preset = pendingPresets[sid] ?? defaultPreset(p);

                const permPairs: Array<{ key: "files" | "clipboard" | "adminUac"; label: string }> = [
                  { key: "files", label: "文件" },
                  { key: "clipboard", label: "剪贴板" },
                ];
                if (IS_WINDOWS) permPairs.push({ key: "adminUac", label: "UAC" });

                return (
                  <div
                    key={sid}
                    className={cn(
                      idx > 0 && "mt-2 border-t border-[var(--divider)] pt-2",
                    )}
                  >
                    <div className="mb-[7px] flex items-center justify-between gap-2">
                      <div className="max-w-[220px] truncate text-[13px] font-semibold tabular-nums">
                        {peerDisplayName(c)} · {c.safety || ""}
                      </div>
                      <span
                        className={cn(
                          "shrink-0 rounded-full border px-2 py-[2px] text-[11px] font-medium",
                          isPending
                            ? "border-[rgba(245,158,11,0.35)] bg-[rgba(245,158,11,0.12)] text-[var(--warn)]"
                            : isControl
                              ? "border-[var(--emerald-border)] bg-[var(--emerald-soft)] text-[var(--emerald)]"
                              : "border-[var(--border)] bg-[var(--surface-2)] text-[var(--text-3)]",
                        )}
                      >
                        {c.pendingApproval
                          ? "待确认"
                          : c.upgradeRequested
                            ? "请求控制"
                            : isControl
                              ? "控制中"
                              : "仅观摩"}
                      </span>
                    </div>

                    {isPending ? (
                      <>
                        <div className="mb-1.5 text-[11.5px] leading-[1.35] text-[var(--warn)]">
                          {c.pendingApproval
                            ? "新会话等待本机确认接入"
                            : "对方请求从“仅观摩”升级为“允许控制”"}
                        </div>

                        <div
                          className={cn(
                            "my-1.5 grid gap-1.5",
                            IS_WINDOWS ? "grid-cols-3" : "grid-cols-2",
                          )}
                        >
                          {permPairs.map(({ key, label }) => {
                            const uacDisabled = key === "adminUac" && !uacAvailable;
                            const active = !uacDisabled && Boolean(preset[key]);
                            return (
                              <Button
                                key={key}
                                variant="secondary"
                                size="sm"
                                disabled={uacDisabled}
                                title={uacDisabled ? "仅系统服务模式可用" : undefined}
                                onClick={() => {
                                  const nextPreset = { ...preset, [key]: !preset[key] };
                                  if (key === "adminUac" && nextPreset.adminUac) {
                                    nextPreset.control = true;
                                  }
                                  setPendingPresets((prev) => ({ ...prev, [sid]: nextPreset }));
                                }}
                                className={cn(
                                  "h-auto rounded-[8px] px-2 py-1.5 text-[11.5px] font-medium",
                                  active &&
                                    "border-[var(--emerald-border)] bg-[var(--emerald-soft)] font-semibold text-[var(--emerald)] hover:border-[var(--emerald-border)] hover:bg-[var(--emerald-soft)]",
                                )}
                              >
                                {label}
                              </Button>
                            );
                          })}
                        </div>

                        <div className="mt-[7px] flex gap-1.5">
                          <Button
                            variant="primary"
                            size="sm"
                            onClick={() => void decideWithPreset(c, "allowControl")}
                            className="h-auto flex-1 rounded-[8px] px-2 py-1.5 text-[11.5px] font-semibold"
                          >
                            允许控制
                          </Button>
                          {c.pendingApproval && (
                            <Button
                              variant="secondary"
                              size="sm"
                              onClick={() => void decideWithPreset(c, "allowWatch")}
                              className="h-auto flex-1 rounded-[8px] px-2 py-1.5 text-[11.5px] font-medium"
                            >
                              允许仅观摩
                            </Button>
                          )}
                          <Button
                            variant="danger"
                            size="sm"
                            onClick={() => {
                              setPendingPresets((prev) => {
                                const next = { ...prev };
                                delete next[sid];
                                return next;
                              });
                              if (c.pendingApproval) {
                                void runCommand("host_session_decision", { sessionId: sid, decision: "reject" });
                              } else {
                                void runCommand("host_session_downgrade_watch", { sessionId: sid });
                              }
                            }}
                            className="h-auto flex-1 rounded-[8px] px-2 py-1.5 text-[11.5px] font-medium"
                          >
                            拒绝
                          </Button>
                        </div>
                      </>
                    ) : (
                      <>
                        <div
                          className={cn(
                            "my-1.5 grid gap-1.5",
                            IS_WINDOWS ? "grid-cols-3" : "grid-cols-2",
                          )}
                        >
                          {permPairs.map(({ key, label }) => {
                            const uacDisabled = key === "adminUac" && !uacAvailable;
                            const active = !uacDisabled && Boolean(p[key]);
                            return (
                              <Button
                                key={key}
                                variant="secondary"
                                size="sm"
                                disabled={uacDisabled}
                                title={uacDisabled ? "仅系统服务模式可用" : undefined}
                                onClick={() => {
                                  const next: SessionPermissions = { ...p, [key]: !p[key] };
                                  if (!uacAvailable) next.adminUac = false;
                                  if (key === "adminUac" && next.adminUac) next.control = true;
                                  void runCommand("host_session_grant_permissions", {
                                    sessionId: sid,
                                    permissions: next,
                                  });
                                }}
                                className={cn(
                                  "h-auto rounded-[8px] px-2 py-1.5 text-[11.5px] font-medium",
                                  active &&
                                    "border-[var(--emerald-border)] bg-[var(--emerald-soft)] font-semibold text-[var(--emerald)] hover:border-[var(--emerald-border)] hover:bg-[var(--emerald-soft)]",
                                )}
                              >
                                {label}
                              </Button>
                            );
                          })}
                        </div>

                        <div className="mt-[7px] flex gap-1.5">
                          <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                              if (isControl) {
                                void runCommand("host_session_downgrade_watch", { sessionId: sid });
                              } else {
                                const next: SessionPermissions = { ...p, control: true };
                                void runCommand("host_session_grant_permissions", {
                                  sessionId: sid,
                                  permissions: next,
                                });
                              }
                            }}
                            className="h-auto flex-1 rounded-[8px] px-2 py-1.5 text-[11.5px] font-medium"
                          >
                            {isControl ? "切仅观摩" : "恢复控制"}
                          </Button>
                          <Button
                            variant="danger"
                            size="sm"
                            onClick={() => void runCommand("host_session_disconnect", { sessionId: sid })}
                            className="h-auto flex-1 rounded-[8px] px-2 py-1.5 text-[11.5px] font-medium"
                          >
                            断开连接
                          </Button>
                        </div>
                      </>
                    )}
                  </div>
                );
              })}
            </div>

            {errorText && (
              <div className="mt-1.5 text-[11px] leading-[1.35] text-[var(--danger)] [overflow-wrap:anywhere]">
                {errorText}
              </div>
            )}
          </div>
        </motion.div>
      </motion.div>
    </div>
  );
}
