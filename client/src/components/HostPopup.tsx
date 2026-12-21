import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import {
  Check as CheckData,
  ChevronUp as ChevronUpData,
  Eye as EyeData,
  Monitor as MonitorData,
  PanelBottom as PanelBottomData,
  Power as PowerData,
  X as XData,
} from "lucide";
import { animate, motion, useMotionValue, type Transition } from "motion/react";
import type {
  ControllerInfo,
  HostPopupDock,
  HostStateSnapshot,
  SessionDecision,
  SessionPermissions,
} from "../lib/api";
import { useReducedMotionSpring } from "../lib/motion-physics";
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
const PILL_LEAVE_GRACE_MS = 80;
const DRAG_THRESHOLD_PX = 4;

const IS_WINDOWS =
  typeof navigator !== "undefined" && /Win/.test(navigator.platform || navigator.userAgent || "");

const HOST_POPUP_CARD_SPRING: Transition = {
  type: "spring",
  visualDuration: 0.24,
  bounce: 0.22,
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
  const [dock, setDock] = useState<HostPopupDock>("bottomRight");
  const [openPillId, setOpenPillId] = useState<string | null>(null);
  const [errorText, setErrorText] = useState("");
  const [drawerHeight, setDrawerHeight] = useState(140);
  const [baseCapsuleWidth, setBaseCapsuleWidth] = useState(210);
  const [labelWidths, setLabelWidths] = useState<Record<string, number>>({});

  const { reduced, snappy } = useReducedMotionSpring();
  const cardScaleMv = useMotionValue(1);
  const cardSinkX = useMotionValue(0);
  const cardSinkY = useMotionValue(0);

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
    const unlistenDockPromise = listen<HostPopupDock>("host-popup-dock-changed", (e) => {
      setDock(e.payload === "bottomCenter" ? "bottomCenter" : "bottomRight");
      lastHitRectKeyRef.current = "";
    }).catch(() => () => {});
    void invoke<HostPopupDock>("host_popup_get_dock")
      .then((d) => setDock(d === "bottomCenter" ? "bottomCenter" : "bottomRight"))
      .catch(() => {});
    refreshState();
    const timer = window.setInterval(refreshState, 1200);
    return () => {
      if (window.__updateHostPopup) delete window.__updateHostPopup;
      void unlistenPromise.then((unlisten) => unlisten());
      void unlistenDockPromise.then((unlisten) => unlisten());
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
    ];
  }, [decideWithPreset, first, runCommand]);

  // 测量收起态紧凑胶囊基础宽度与各按钮标签自然宽度，确保从第 1 帧起平滑过渡到紧凑胶囊宽
  const capsuleMeasureKey = `${capsuleSummary}|${capsuleActions.map((a) => `${a.id}:${a.label}`).join("|")}`;
  useLayoutEffect(() => {
    if (baseCapsuleMeasureRef.current) {
      const measured = Math.ceil(baseCapsuleMeasureRef.current.getBoundingClientRect().width) + 4;
      if (measured > 4) {
        setBaseCapsuleWidth((prev) => (prev === measured ? prev : measured));
      }
    }
    const nextWidths: Record<string, number> = {};
    for (const act of capsuleActions) {
      const el = labelMeasureRefs.current.get(act.id);
      if (el) nextWidths[act.id] = Math.ceil(el.getBoundingClientRect().width);
    }
    const expandEl = labelMeasureRefs.current.get("expand");
    if (expandEl) nextWidths.expand = Math.ceil(expandEl.getBoundingClientRect().width);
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

  // 展开触发右下角微弹（0.96 -> 1）；收起随胶囊收缩同步向右下角平滑微沉 3.5px（0.16s easeOut）再按弹性回位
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
      cardSinkX.jump(0);
      cardSinkY.jump(0);
      return;
    }

    if (wasCollapsed && !collapsed) {
      cardSinkX.jump(0);
      cardSinkY.jump(0);
      cardScaleMv.jump(0.96);
      const controls = animate(cardScaleMv, 1, HOST_POPUP_CARD_SPRING);
      return () => controls.stop();
    }

    cardScaleMv.jump(1);
    let stopped = false;
    let retX: ReturnType<typeof animate> | null = null;
    let retY: ReturnType<typeof animate> | null = null;
    const sinkXCtrl = animate(cardSinkX, 3.5, {
      duration: 0.16,
      ease: "easeOut",
      onComplete: () => {
        if (!stopped) retX = animate(cardSinkX, 0, HOST_POPUP_CARD_SPRING);
      },
    });
    const sinkYCtrl = animate(cardSinkY, 3.5, {
      duration: 0.16,
      ease: "easeOut",
      onComplete: () => {
        if (!stopped) retY = animate(cardSinkY, 0, HOST_POPUP_CARD_SPRING);
      },
    });
    return () => {
      stopped = true;
      sinkXCtrl.stop();
      sinkYCtrl.stop();
      retX?.stop();
      retY?.stop();
    };
  }, [cardScaleMv, cardSinkX, cardSinkY, collapsed, reduced]);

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
      for (const id of [...capsuleActions.map((a) => a.id), "expand"]) {
        const btn = capsuleBtnRefs.current.get(id);
        if (!btn) continue;
        const r = btn.getBoundingClientRect();
        if (e.clientX >= r.left - 2 && e.clientX <= r.right + 2) {
          openPill(id);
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

  const cardTransition: Transition = reduced ? { duration: 0 } : HOST_POPUP_CARD_SPRING;
  const pillHoverTransition: Transition = reduced ? { duration: 0 } : snappy;
  const arrowRotateTransition: Transition = reduced
    ? { duration: 0 }
    : { ...snappy, delay: collapsed ? 0.2 : 0.28 };
  const expandLabelOpen = collapsed && openPillId === "expand";
  const expandLabelW = labelWidths.expand ?? 0;
  const activeHoverLabelW = openPillId ? (labelWidths[openPillId] ?? 0) : 0;
  const measuredCollapsedWidth = Math.min(360, baseCapsuleWidth + activeHoverLabelW);
  const widthTransition: Transition =
    collapsed && prevCollapsedRef.current === collapsed ? pillHoverTransition : cardTransition;

  const toggleDock = useCallback(() => {
    const next: HostPopupDock = dock === "bottomCenter" ? "bottomRight" : "bottomCenter";
    setDock(next);
    lastHitRectKeyRef.current = "";
    void invoke("host_popup_set_dock", { dock: next }).catch(() => {});
  }, [dock]);

  const isBottomCenter = dock === "bottomCenter";

  return (
    <div className="h-screen w-screen bg-transparent">
      {/* 离屏测量收起胶囊真实紧凑宽度与各按钮标签自然宽度 */}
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
              <span key={act.id} className="inline-flex h-7 items-center justify-center border px-1.5">
                <span className="h-[14px] w-[14px]" />
              </span>
            ))}
            <span className="inline-flex h-7 items-center justify-center border px-1.5">
              <span className="h-[14px] w-[14px]" />
            </span>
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
        <span
          ref={(el) => {
            if (el) labelMeasureRefs.current.set("expand", el);
            else labelMeasureRefs.current.delete("expand");
          }}
          className="inline-block pl-1 text-[11px] font-medium whitespace-nowrap"
        >
          展开
        </span>
      </div>

      <div
        className={
          isBottomCenter
            ? "pointer-events-none fixed inset-x-0 bottom-2 flex justify-center"
            : "contents"
        }
      >
      <motion.div
        ref={cardRef}
        id="card"
        initial={false}
        animate={{
          width: collapsed ? measuredCollapsedWidth : EXPANDED_CARD_WIDTH,
          borderRadius: collapsed ? 22 : 16,
          paddingTop: collapsed ? 5 : 10,
          paddingBottom: collapsed ? 5 : 10,
          paddingLeft: collapsed ? 11 : 12,
          paddingRight: collapsed ? 7 : 12,
        }}
        transition={{
          ...cardTransition,
          width: widthTransition,
        }}
        onUpdate={reportHitRect}
        onAnimationComplete={reportHitRect}
        onPointerDown={collapsed ? handleCapsulePointerDown : undefined}
        onClickCapture={collapsed ? handleCapsuleClickCapture : undefined}
        style={{
          transformOrigin: isBottomCenter ? "bottom center" : "bottom right",
          scale: cardScaleMv,
          x: cardSinkX,
          y: cardSinkY,
        }}
        className={cn(
          isBottomCenter ? "pointer-events-auto" : "fixed right-2 bottom-2",
          "overflow-hidden border border-[var(--border-strong)] bg-[var(--surface-1)] text-[var(--text)] select-none",
          "shadow-[0_2px_6px_rgba(0,0,0,0.14)] dark:shadow-[0_2px_6px_rgba(0,0,0,0.24)]",
          "transition-colors duration-150 hover:bg-[var(--surface-2)]",
        )}
      >
        {/* 统一顶栏：收起态为胶囊行（三按钮同一水平中轴对齐），展开态为头部栏；箭头按钮常驻不卸载重建 */}
        <div
          data-tauri-drag-region={!collapsed || undefined}
          onPointerDown={collapsed ? undefined : handleHeaderPointerDown}
          className={cn(
            "flex items-center justify-between gap-2 cursor-grab active:cursor-grabbing",
            collapsed ? "h-7" : "mb-2 border-b border-[var(--divider)] pb-2",
          )}
        >
          <div
            data-tauri-drag-region={!collapsed || undefined}
            className="pointer-events-none flex min-w-0 flex-1 items-center gap-[7px]"
          >
            <span
              data-tauri-drag-region={!collapsed || undefined}
              className={cn("h-[7px] w-[7px] shrink-0 rounded-full", dotToneClass(hasPending, anyControl))}
            />
            <span
              data-tauri-drag-region={!collapsed || undefined}
              className={cn(
                "font-semibold text-[var(--text)]",
                collapsed ? "shrink-0 max-w-[165px] truncate text-[12px]" : "truncate text-[12.5px]",
              )}
            >
              {collapsed ? capsuleSummary : "Airhand"}
            </span>
          </div>

          <div
            ref={capsuleActionsRef}
            onPointerMove={collapsed ? handleCapsuleActionsPointerMove : undefined}
            className={cn("flex shrink-0 items-center", collapsed ? "gap-[2px]" : "gap-1.5")}
          >
            {collapsed ? (
              capsuleActions.map((act) => {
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
              })
            ) : (
              <>
                <span
                  data-tauri-drag-region
                  className="pointer-events-none rounded-[6px] border border-[var(--border)] bg-[var(--surface-2)] px-[7px] py-[2px] font-mono text-[11px] tracking-[0.4px] text-[var(--text)] tabular-nums"
                >
                  {first?.safety || "---"}
                </span>
                <Button
                  variant="ghost"
                  size="sm"
                  title={isBottomCenter ? "停靠右下角" : "底部居中停靠"}
                  aria-label={isBottomCenter ? "停靠右下角" : "底部居中停靠"}
                  onPointerDown={(e) => e.stopPropagation()}
                  onClick={(e) => {
                    e.stopPropagation();
                    toggleDock();
                  }}
                  className={cn(
                    "h-6 w-6 rounded-[7px] border-transparent p-0 hover:border-[var(--border)] hover:bg-[var(--surface-2)] hover:text-[var(--text)]",
                    isBottomCenter ? "text-[var(--accent)]" : "text-[var(--text-3)]",
                  )}
                >
                  <MorphIcon icon={PanelBottomData} size={13} strokeWidth={1.6} />
                </Button>
              </>
            )}

            {/* 常驻展开/收起箭头：与前两颗按钮同一 flex 行居中对齐，停稳前滞后旋转 0° ↔ 180° */}
            <Button
              ref={(el) => {
                if (el) capsuleBtnRefs.current.set("expand", el);
                else capsuleBtnRefs.current.delete("expand");
              }}
              variant="ghost"
              size="sm"
              title={collapsed ? "展开" : "收起"}
              aria-label={collapsed ? "展开" : "收起"}
              onPointerEnter={() => {
                if (collapsed) openPill("expand");
              }}
              onPointerLeave={() => {
                if (collapsed) scheduleClosePill("expand");
              }}
              onFocus={() => {
                if (collapsed) openPill("expand");
              }}
              onBlur={() => {
                if (collapsed) scheduleClosePill("expand");
              }}
              onPointerDown={(e) => {
                if (!collapsed) e.stopPropagation();
              }}
              onClick={(e) => {
                e.stopPropagation();
                setCollapsed((v) => !v);
              }}
              className={cn(
                "gap-0 border text-[11px] font-medium",
                collapsed
                  ? cn("h-7 rounded-full px-1.5", pillToneClasses("neutral", expandLabelOpen))
                  : "h-6 w-6 rounded-[7px] border-transparent p-0 text-[var(--text-3)] hover:border-[var(--border)] hover:bg-[var(--surface-2)] hover:text-[var(--text)]",
              )}
            >
              <motion.span
                initial={false}
                animate={{ rotate: collapsed ? 0 : 180 }}
                transition={arrowRotateTransition}
                className="inline-flex shrink-0 items-center justify-center"
              >
                <MorphIcon icon={ChevronUpData} size={14} strokeWidth={1.6} />
              </motion.span>
              {collapsed && (
                <motion.span
                  initial={false}
                  animate={{
                    width: expandLabelOpen ? expandLabelW : 0,
                    opacity: expandLabelOpen ? 1 : 0,
                  }}
                  transition={pillHoverTransition}
                  className="inline-block overflow-hidden whitespace-nowrap text-left"
                >
                  <span className="inline-block pl-1">展开</span>
                </motion.span>
              )}
            </Button>
          </div>
        </div>

        {/* 展开态内容抽屉：保留在正常纵向文档流，与外框宽度从第 1 帧起同步平滑收缩 */}
        <motion.div
          initial={false}
          animate={{
            height: collapsed ? 0 : drawerHeight,
            opacity: collapsed ? 0 : 1,
          }}
          transition={cardTransition}
          style={{
            pointerEvents: collapsed ? "none" : "auto",
          }}
          className="w-full min-w-0 overflow-hidden"
        >
          <div ref={drawerInnerRef} className="w-full min-w-0">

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
    </div>
  );
}
