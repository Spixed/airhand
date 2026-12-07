import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type FocusEvent,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { createPortal } from "react-dom";
import { X } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import type { ToolbarEdge } from "../../lib/api";
import { SPRING_TELEMETRY, useReducedMotionSpring } from "../../lib/motion-physics";
import {
  TELEMETRY_HORIZONTAL_SLOT_WIDTH,
  orderTelemetryMetrics,
  type TelemetrySeverity,
} from "../../lib/telemetry";
import { cn } from "./cn";

export type { TelemetrySeverity };
export { TELEMETRY_HORIZONTAL_SLOT_WIDTH, orderTelemetryMetrics };

export interface TelemetryMetric {
  id: string;
  label: string;
  value: string;
  compactValue?: string;
  severity?: TelemetrySeverity;
  title?: string;
  icon?: ReactNode;
}

export interface TelemetryDetailRow {
  id: string;
  label: string;
  value: string;
  severity?: TelemetrySeverity;
  icon?: ReactNode;
  wrap?: boolean;
}

export interface TelemetryStackProps {
  metrics: readonly TelemetryMetric[];
  details?: readonly TelemetryDetailRow[];
  detailTitle?: string;
  dock?: ToolbarEdge;
  rotationIntervalMs?: number;
  pinned?: boolean;
  onPinnedChange?: (pinned: boolean) => void;
  onExpandedChange?: (expanded: boolean) => void;
  suppressed?: boolean;
  ariaLabel?: string;
  title?: string;
  closeLabel?: string;
  className?: string;
}

const PUSH_OUT_PX = 16;
const VERTICAL_DROP_OUT_PX = 12;
const PUSH_OUT_MS = 170;
const CYCLE_TOTAL_MS = 480;
const STACK_PEEK_PX = 5;
const VERTICAL_STACK_PEEK_PX = 3;
const MAX_STACK_PEEK_ITEMS = 3;
const MAX_VERTICAL_PEEK_ITEMS = 2;
const EXPANDED_GAP_PX = 6;
const NARROW_VIEWPORT_PX = 780;
const EDGE_MARGIN_PX = 8;
const CARD_GAP_PX = 10;

const SEVERITY_CLASS: Record<TelemetrySeverity, string> = {
  normal: "border-[var(--border)] bg-[var(--surface-2)] text-[var(--text)]",
  warning: "border-[#f59e0b] bg-[#fef3c7] text-[var(--warn)] dark:border-[#b45309] dark:bg-[#2b2111]",
  danger: "border-[#ef4444] bg-[#fee2e2] text-[var(--danger)] dark:border-[#b91c1c] dark:bg-[#2c1518]",
};

const VALUE_SEVERITY_CLASS: Record<TelemetrySeverity, string> = {
  normal: "text-[var(--text)]",
  warning: "text-[var(--warn)]",
  danger: "text-[var(--danger)]",
};

type CyclePhase = { id: string; step: "pushOut" | "returnBack" } | null;

function clamp(value: number, min: number, max: number): number {
  if (max < min) return min;
  return Math.max(min, Math.min(max, value));
}

export function compactMetricValue(metric: TelemetryMetric): string {
  if (metric.compactValue) return metric.compactValue;
  const v = metric.value.trim();
  if (metric.id === "res") {
    const parts = v.split("×");
    if (parts.length === 2 && parts[0] && parts[1]) {
      const w = Number(parts[0]);
      const h = Number(parts[1]);
      if (Number.isFinite(w) && Number.isFinite(h)) return `${Math.min(w, h)}p`;
    }
    if (parts.length === 2 && parts[1]) return `${parts[1]}p`;
  }
  if (metric.id === "bitrate") {
    return v.replace(/\s*Mbps$/i, "M").replace(/\s*kbps$/i, "k");
  }
  if (metric.id === "fps") {
    return v;
  }
  if (metric.id === "stall") {
    return v.replace(/\.0%$/, "%");
  }
  if (metric.id === "rtt" || metric.id === "sync") {
    return v.replace(/\s+ms$/i, "ms");
  }
  return v;
}

function collapsedScaleForRank(rank: number): number {
  if (rank <= 0) return 1;
  return Math.max(0.88, 0.94 - (rank - 1) * 0.03);
}

function HorizontalDeckPill({
  metric,
  rank,
  total,
  topWidth,
  reduced,
  cycleStep,
}: {
  metric: TelemetryMetric;
  rank: number;
  total: number;
  topWidth: number;
  reduced: boolean;
  cycleStep: "pushOut" | "returnBack" | null;
}) {
  const collapsedScale = collapsedScaleForRank(rank);
  const peekOffset = Math.min(MAX_STACK_PEEK_ITEMS, rank) * STACK_PEEK_PX;
  const collapsedX = rank === 0 ? 0 : topWidth * collapsedScale - (topWidth + peekOffset);

  let targetX = collapsedX;
  const targetWidth = topWidth;
  let targetScale = collapsedScale;
  let targetOpacity = rank <= MAX_STACK_PEEK_ITEMS ? 1 : 0;
  let targetContentOpacity = rank === 0 ? 1 : 0;
  let zIndex = total - rank + (rank === 0 ? 1 : 0);

  if (cycleStep === "pushOut") {
    targetX = PUSH_OUT_PX;
    targetScale = 0.94;
    targetOpacity = 0;
    targetContentOpacity = 0;
    zIndex = total + 2;
  } else if (cycleStep === "returnBack") {
    targetX = collapsedX;
    targetScale = Math.min(collapsedScale, 0.88);
    targetOpacity = rank <= MAX_STACK_PEEK_ITEMS ? 1 : 0;
    targetContentOpacity = 0;
    zIndex = 0;
  }

  const severityClass = SEVERITY_CLASS[metric.severity ?? "normal"];
  const pillTransition = reduced
    ? { duration: 0 }
    : cycleStep === "pushOut"
      ? { duration: PUSH_OUT_MS / 1000, ease: [0.22, 1, 0.36, 1] as const }
      : SPRING_TELEMETRY;

  return (
    <motion.span
      initial={false}
      animate={{
        x: targetX,
        y: 0,
        width: targetWidth,
        scale: targetScale,
        opacity: targetOpacity,
      }}
      transition={pillTransition}
      style={{
        zIndex,
        transformOrigin: "right center",
      }}
      title={metric.title}
      className={cn(
        "pointer-events-none absolute top-[2px] right-0 inline-flex h-6 items-center justify-center overflow-hidden rounded-full border px-2 text-[11.5px] font-medium whitespace-nowrap tabular-nums select-none",
        severityClass,
      )}
    >
      <motion.span
        initial={false}
        animate={{ opacity: targetContentOpacity }}
        transition={reduced ? { duration: 0 } : SPRING_TELEMETRY}
        className="inline-flex min-w-0 max-w-full items-center gap-1"
      >
        <span className="shrink-0">{metric.icon}</span>
        <span className="shrink-0 text-[var(--text-3)]">{metric.label}</span>
        <span className="min-w-0 truncate">{metric.value}</span>
      </motion.span>
    </motion.span>
  );
}

function verticalScaleForRank(rank: number): number {
  if (rank <= 0) return 1;
  if (rank === 1) return 0.96;
  return 0.92;
}

function VerticalDeckCard({
  metric,
  rank,
  total,
  pinned,
  reduced,
  cycleStep,
}: {
  metric: TelemetryMetric;
  rank: number;
  total: number;
  pinned: boolean;
  reduced: boolean;
  cycleStep: "pushOut" | "returnBack" | null;
}) {
  const collapsedScale = verticalScaleForRank(rank);
  const peekY = Math.min(MAX_VERTICAL_PEEK_ITEMS, rank) * VERTICAL_STACK_PEEK_PX;

  let targetY = peekY;
  let targetScale = collapsedScale;
  let targetOpacity = rank <= MAX_VERTICAL_PEEK_ITEMS ? 1 : 0;
  let targetContentOpacity = rank === 0 ? 1 : 0;
  let zIndex = total - rank + (rank === 0 ? 1 : 0);

  // 同时间线交叉让位：旧主卡保持顶层 zIndex 向下方微缩滑出渐隐，新主卡同步从下方平滑顶起接管主位
  if (cycleStep === "pushOut") {
    targetY = VERTICAL_DROP_OUT_PX;
    targetScale = 0.86;
    targetOpacity = 0;
    targetContentOpacity = 0;
    zIndex = total + 2;
  } else if (cycleStep === "returnBack") {
    targetY = peekY;
    targetScale = collapsedScale;
    targetOpacity = rank <= MAX_VERTICAL_PEEK_ITEMS ? 1 : 0;
    targetContentOpacity = 0;
    zIndex = 0;
  }

  const severityClass = SEVERITY_CLASS[metric.severity ?? "normal"];
  const cardTransition = reduced
    ? { duration: 0 }
    : cycleStep === "pushOut"
      ? { duration: PUSH_OUT_MS / 1000, ease: [0.22, 1, 0.36, 1] as const }
      : SPRING_TELEMETRY;

  return (
    <motion.span
      initial={false}
      animate={{
        x: 0,
        y: targetY,
        scale: targetScale,
        opacity: targetOpacity,
      }}
      transition={cardTransition}
      style={{
        zIndex,
        transformOrigin: "center top",
      }}
      className={cn(
        "pointer-events-none absolute top-0 left-0 flex h-[34px] w-[44px] flex-col items-center justify-center gap-0.5 overflow-hidden rounded-[10px] border px-1 select-none",
        severityClass,
        rank === 0 && pinned && "ring-1 ring-[var(--emerald)]",
      )}
    >
      <motion.span
        initial={false}
        animate={{ opacity: targetContentOpacity }}
        transition={reduced ? { duration: 0 } : SPRING_TELEMETRY}
        className="flex w-full flex-col items-center justify-center gap-0.5 leading-none"
      >
        <span className="flex h-[11px] items-center justify-center opacity-85">{metric.icon}</span>
        <span className="max-w-full truncate text-[10.5px] font-semibold leading-none tabular-nums">
          {compactMetricValue(metric)}
        </span>
      </motion.span>
    </motion.span>
  );
}

export function TelemetryStack({
  metrics,
  details,
  detailTitle,
  dock = "top",
  rotationIntervalMs = 4000,
  pinned: controlledPinned,
  onPinnedChange,
  onExpandedChange,
  suppressed = false,
  ariaLabel,
  title,
  closeLabel = "Close",
  className,
}: TelemetryStackProps) {
  const [hovered, setHovered] = useState(false);
  const [uncontrolledPinned, setUncontrolledPinned] = useState(false);
  const [tick, setTick] = useState(0);
  const [cyclePhase, setCyclePhase] = useState<CyclePhase>(null);
  const [viewportWidth, setViewportWidth] = useState(() =>
    typeof window !== "undefined" ? window.innerWidth : 1280,
  );
  const [cardPos, setCardPos] = useState<{ x: number; y: number } | null>(null);

  const triggerRef = useRef<HTMLButtonElement>(null);
  const cardRef = useRef<HTMLDivElement>(null);
  const measureRefs = useRef(new Map<string, HTMLSpanElement>());
  const [widths, setWidths] = useState<Record<string, number>>({});

  const pinned = controlledPinned !== undefined ? controlledPinned : uncontrolledPinned;
  const setPinned = useCallback(
    (next: boolean) => {
      if (controlledPinned === undefined) setUncontrolledPinned(next);
      onPinnedChange?.(next);
    },
    [controlledPinned, onPinnedChange],
  );

  const isVertical = dock === "left" || dock === "right";

  useEffect(() => {
    const onResize = () => setViewportWidth(window.innerWidth);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);

  useEffect(() => {
    if (suppressed) {
      setHovered(false);
      if (pinned) setPinned(false);
    }
  }, [pinned, setPinned, suppressed]);

  const anomalyCount = useMemo(
    () => metrics.filter((m) => m.severity === "warning" || m.severity === "danger").length,
    [metrics],
  );

  // Rotate every 4s unless paused by hover/focus, pinned card, or single anomaly lock
  useEffect(() => {
    if (hovered || pinned || metrics.length <= 1 || anomalyCount === 1) return;
    const id = window.setInterval(() => setTick((t) => t + 1), rotationIntervalMs);
    return () => window.clearInterval(id);
  }, [anomalyCount, hovered, metrics.length, pinned, rotationIntervalMs]);

  const ordered = useMemo(() => orderTelemetryMetrics(metrics, tick), [metrics, tick]);
  const topId = ordered[0]?.id ?? null;
  const prevTopIdRef = useRef<string | null>(topId);

  const metricsSignature = metrics.map((m) => `${m.id}:${m.label}:${m.value}`).join("|");

  useLayoutEffect(() => {
    const next: Record<string, number> = {};
    for (const m of metrics) {
      const el = measureRefs.current.get(m.id);
      if (el) next[m.id] = Math.ceil(el.getBoundingClientRect().width);
    }
    setWidths((prev) => {
      const prevKeys = Object.keys(prev);
      const nextKeys = Object.keys(next);
      if (prevKeys.length === nextKeys.length && nextKeys.every((k) => prev[k] === next[k])) {
        return prev;
      }
      return next;
    });
  }, [metricsSignature]);

  // 右锚定、向左展开：规范顺序从左到右排列，最末项贴紧 right: 0
  const expandedLayout = useMemo(() => {
    const offsets: Record<string, number> = {};
    let rightCursor = 0;
    for (let i = metrics.length - 1; i >= 0; i--) {
      const m = metrics[i];
      offsets[m.id] = -rightCursor;
      rightCursor += (widths[m.id] ?? 68) + EXPANDED_GAP_PX;
    }
    const totalExpanded = Math.max(0, rightCursor - (metrics.length > 0 ? EXPANDED_GAP_PX : 0));
    return { offsets, totalExpanded };
  }, [metrics, widths]);

  const isNarrowHorizontal =
    !isVertical &&
    (viewportWidth < NARROW_VIEWPORT_PX ||
      expandedLayout.totalExpanded > Math.max(220, viewportWidth - 460));
  const isCompact = isVertical || isNarrowHorizontal;

  // 仅横向宽窗非固定态悬停在遥测槽位朝画面内侧展开脱离文档流的紧凑横向指标条；纵栏与窄窗使用统一详情浮卡
  const showHoverBar = hovered && !isCompact && !pinned && !suppressed;
  const showFloatingCard = !suppressed && (pinned || (hovered && isCompact));
  const { reduced, snappy } = useReducedMotionSpring();

  useEffect(() => {
    onExpandedChange?.(showHoverBar);
  }, [onExpandedChange, showHoverBar]);

  // Trigger continuous push-out -> return-back cycle (both horizontal deck and vertical deck!)
  useEffect(() => {
    const prevTopId = prevTopIdRef.current;
    prevTopIdRef.current = topId;

    if (!prevTopId || !topId || prevTopId === topId || showHoverBar || pinned || reduced || metrics.length <= 1) {
      setCyclePhase(null);
      return;
    }

    setCyclePhase({ id: prevTopId, step: "pushOut" });
    const t1 = window.setTimeout(() => {
      setCyclePhase({ id: prevTopId, step: "returnBack" });
    }, PUSH_OUT_MS);
    const t2 = window.setTimeout(() => {
      setCyclePhase(null);
    }, CYCLE_TOTAL_MS);

    return () => {
      window.clearTimeout(t1);
      window.clearTimeout(t2);
    };
  }, [metrics.length, pinned, reduced, showHoverBar, topId]);

  useEffect(() => {
    if (showHoverBar || pinned) setCyclePhase(null);
  }, [pinned, showHoverBar]);

  // Dismiss pinned floating card on outside click or Escape
  useEffect(() => {
    if (!pinned) return;
    const onPointerDown = (e: PointerEvent) => {
      const target = e.target as Node | null;
      if (!target) return;
      if (triggerRef.current?.contains(target) || cardRef.current?.contains(target)) return;
      setPinned(false);
    };
    const onKeyDown = (e: globalThis.KeyboardEvent) => {
      if (e.key === "Escape") setPinned(false);
    };
    const timer = window.setTimeout(() => window.addEventListener("pointerdown", onPointerDown), 0);
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener("pointerdown", onPointerDown);
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [pinned, setPinned]);

  // Compute Portal fixed viewport position & clamp strictly within 8px margins
  const updateCardPosition = useCallback(() => {
    const triggerEl = triggerRef.current;
    const cardEl = cardRef.current;
    if (!triggerEl || !cardEl) return;

    const tr = triggerEl.getBoundingClientRect();
    const cw = cardEl.offsetWidth;
    const ch = cardEl.offsetHeight;
    if (cw <= 0 || ch <= 0) return;

    let targetX: number;
    let targetY: number;

    if (dock === "left") {
      targetX = tr.right + CARD_GAP_PX;
      targetY = tr.top + tr.height / 2 - ch / 2;
    } else if (dock === "right") {
      targetX = tr.left - CARD_GAP_PX - cw;
      targetY = tr.top + tr.height / 2 - ch / 2;
    } else if (dock === "bottom") {
      targetX = tr.right - cw;
      targetY = tr.top - CARD_GAP_PX - ch;
    } else {
      targetX = tr.right - cw;
      targetY = tr.bottom + CARD_GAP_PX;
    }

    const maxX = Math.max(EDGE_MARGIN_PX, window.innerWidth - EDGE_MARGIN_PX - cw);
    const maxY = Math.max(EDGE_MARGIN_PX, window.innerHeight - EDGE_MARGIN_PX - ch);
    const x = Math.round(clamp(targetX, EDGE_MARGIN_PX, maxX));
    const y = Math.round(clamp(targetY, EDGE_MARGIN_PX, maxY));

    setCardPos((prev) => (prev && prev.x === x && prev.y === y ? prev : { x, y }));
  }, [dock]);

  useLayoutEffect(() => {
    if (!showFloatingCard) {
      setCardPos(null);
      return;
    }
    updateCardPosition();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(updateCardPosition) : null;
    if (cardRef.current) ro?.observe(cardRef.current);
    if (triggerRef.current) ro?.observe(triggerRef.current);
    window.addEventListener("resize", updateCardPosition);
    window.addEventListener("scroll", updateCardPosition, true);
    return () => {
      ro?.disconnect();
      window.removeEventListener("resize", updateCardPosition);
      window.removeEventListener("scroll", updateCardPosition, true);
    };
  }, [dock, metricsSignature, pinned, showFloatingCard, updateCardPosition]);

  const stackExtra = Math.min(MAX_STACK_PEEK_ITEMS, Math.max(0, ordered.length - 1)) * STACK_PEEK_PX;
  const topWidth = Math.max(64, TELEMETRY_HORIZONTAL_SLOT_WIDTH - stackExtra);

  const verticalPeekExtra =
    Math.min(MAX_VERTICAL_PEEK_ITEMS, Math.max(0, ordered.length - 1)) * VERTICAL_STACK_PEEK_PX;
  const verticalContainerHeight = 34 + verticalPeekExtra;

  const rankById = useMemo(() => {
    const map = new Map<string, number>();
    ordered.forEach((m, i) => map.set(m.id, i));
    return map;
  }, [ordered]);

  const handleFocus = (e: FocusEvent<HTMLButtonElement>) => {
    if (e.currentTarget.matches(":focus-visible")) {
      setHovered(true);
    }
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === "Escape") {
      if (pinned) setPinned(false);
      if (hovered) setHovered(false);
    }
  };

  if (metrics.length === 0) return null;

  const cardRows: readonly TelemetryDetailRow[] =
    details && details.length > 0
      ? details
      : metrics.map((m) => ({
          id: m.id,
          label: m.label,
          value: m.value,
          severity: m.severity,
          icon: m.icon,
        }));

  const cardMotionOffset =
    dock === "bottom"
      ? { y: 4, x: 0 }
      : dock === "left"
        ? { x: -4, y: 0 }
        : dock === "right"
          ? { x: 4, y: 0 }
          : { y: -4, x: 0 };

  const floatingCardPortal = (
    <AnimatePresence>
      {showFloatingCard && (
        <div
          ref={cardRef}
          style={{
            transform: cardPos ? `translate3d(${cardPos.x}px, ${cardPos.y}px, 0)` : undefined,
            visibility: cardPos ? "visible" : "hidden",
          }}
          className={cn("fixed top-0 left-0 z-60", pinned ? "pointer-events-auto" : "pointer-events-none")}
          data-tauri-drag-region="false"
        >
          <motion.div
            role={pinned ? "dialog" : "tooltip"}
            aria-label={detailTitle ?? ariaLabel}
            initial={reduced ? false : { opacity: 0, scale: 0.94, ...cardMotionOffset }}
            animate={{ opacity: 1, scale: 1, x: 0, y: 0 }}
            exit={reduced ? undefined : { opacity: 0, scale: 0.94, ...cardMotionOffset }}
            transition={snappy}
            className="min-w-[248px] max-w-[min(340px,calc(100vw-16px))] max-h-[calc(100vh-16px)] overflow-y-auto rounded-[10px] border border-[var(--border-strong)] bg-[var(--surface-3)] px-3.5 py-2.5 text-[12px] text-[var(--text)] shadow-[var(--shadow)]"
          >
            {(detailTitle || pinned) && (
              <div className="mb-2 flex items-center justify-between gap-3 border-b border-[var(--divider)] pb-1.5">
                <span className="text-[12.5px] font-semibold text-[var(--text)]">{detailTitle ?? ariaLabel}</span>
                {pinned && (
                  <button
                    type="button"
                    onClick={() => setPinned(false)}
                    aria-label={closeLabel}
                    title={closeLabel}
                    className="inline-flex h-5 w-5 items-center justify-center rounded-[6px] text-[var(--text-3)] transition-colors hover:bg-[var(--hover-2)] hover:text-[var(--text)] cursor-pointer"
                  >
                    <X size={13} strokeWidth={1.75} aria-hidden />
                  </button>
                )}
              </div>
            )}
            <div className="flex flex-col gap-1.5">
              {cardRows.map((row) => {
                const sev = row.severity ?? "normal";
                return (
                  <div key={row.id} className="flex items-baseline justify-between gap-4 leading-[1.35]">
                    <span className="inline-flex shrink-0 items-center gap-1.5 text-[var(--text-2)] whitespace-nowrap">
                      {row.icon}
                      <span>{row.label}</span>
                    </span>
                    <span
                      className={cn(
                        "font-medium tabular-nums text-right",
                        row.wrap ? "break-words max-w-[190px]" : "whitespace-nowrap",
                        VALUE_SEVERITY_CLASS[sev],
                      )}
                    >
                      {row.value}
                    </span>
                  </div>
                );
              })}
            </div>
          </motion.div>
        </div>
      )}
    </AnimatePresence>
  );

  return (
    <div
      className={cn("relative inline-flex items-center", isVertical && "w-full justify-center", className)}
      onPointerEnter={() => setHovered(true)}
      onPointerLeave={() => setHovered(false)}
    >
      <button
        ref={triggerRef}
        type="button"
        onClick={() => setPinned(!pinned)}
        onFocus={handleFocus}
        onBlur={() => setHovered(false)}
        onKeyDown={handleKeyDown}
        aria-expanded={pinned}
        aria-pressed={pinned}
        aria-label={ariaLabel}
        title={title}
        style={isVertical ? { height: verticalContainerHeight } : undefined}
        className={cn(
          "relative inline-flex items-center cursor-pointer rounded-full p-0 text-left",
          "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-2",
          isVertical ? "w-[44px] justify-center rounded-[10px]" : "h-7 justify-end",
        )}
      >
        {/* Hidden measurements for exact pill widths */}
        <span className="pointer-events-none fixed -top-[9999px] left-0 opacity-0" aria-hidden>
          {metrics.map((m) => (
            <span
              key={m.id}
              ref={(el) => {
                if (el) measureRefs.current.set(m.id, el);
                else measureRefs.current.delete(m.id);
              }}
              className="inline-flex h-6 items-center gap-1.5 border px-2.5 text-[11.5px] font-medium whitespace-nowrap tabular-nums"
            >
              {m.icon}
              <span>{m.label}</span>
              <span>{m.value}</span>
            </span>
          ))}
        </span>

        {isVertical ? (
          /* 纵栏双行小卡（44×34px）+ 纵向牌堆后推前循环，绝不贴边裁切 */
          <span
            style={{ height: verticalContainerHeight }}
            className="pointer-events-none relative block w-[44px] shrink-0"
          >
            {metrics.map((m) => {
              const rank = rankById.get(m.id) ?? 0;
              const cycleStep = cyclePhase?.id === m.id ? cyclePhase.step : null;
              return (
                <VerticalDeckCard
                  key={m.id}
                  metric={m}
                  rank={rank}
                  total={metrics.length}
                  pinned={pinned}
                  reduced={reduced}
                  cycleStep={cycleStep}
                />
              );
            })}
          </span>
        ) : (
          /* 横向固定槽位（108px），4s 推牌轮换与悬停展开均 0px 改变工具栏宽度 */
          <span
            style={{ width: TELEMETRY_HORIZONTAL_SLOT_WIDTH }}
            className="pointer-events-none relative block h-7 shrink-0"
          >
            {metrics.map((m) => {
              const rank = rankById.get(m.id) ?? 0;
              const cycleStep = cyclePhase?.id === m.id ? cyclePhase.step : null;
              return (
                <HorizontalDeckPill
                  key={m.id}
                  metric={m}
                  rank={rank}
                  total={metrics.length}
                  topWidth={topWidth}
                  reduced={reduced}
                  cycleStep={cycleStep}
                />
              );
            })}
          </span>
        )}
      </button>

      {/* 宽窗悬停：脱离工具栏文档流朝画面内侧悬浮展开紧凑横向指标条 */}
      <AnimatePresence>
        {showHoverBar && (
          <div
            className={cn(
              "pointer-events-none absolute left-1/2 z-50 -translate-x-1/2",
              dock === "bottom" ? "bottom-[calc(100%+10px)]" : "top-[calc(100%+10px)]",
            )}
          >
            <motion.div
              role="tooltip"
              aria-label={ariaLabel}
              initial={reduced ? false : { opacity: 0, scale: 0.94, y: dock === "bottom" ? 4 : -4 }}
              animate={{ opacity: 1, scale: 1, y: 0 }}
              exit={reduced ? undefined : { opacity: 0, scale: 0.94, y: dock === "bottom" ? 4 : -4 }}
              transition={snappy}
              style={{ transformOrigin: dock === "bottom" ? "center bottom" : "center top" }}
              className="flex max-w-[calc(100vw-16px)] items-center gap-1.5 overflow-x-auto rounded-full border border-[var(--border-strong)] bg-[var(--surface-3)] px-2 py-1 shadow-[var(--shadow)]"
            >
              {metrics.map((m) => (
                <span
                  key={m.id}
                  title={m.title}
                  className={cn(
                    "inline-flex h-6 shrink-0 items-center gap-1.5 rounded-full border px-2.5 text-[11.5px] font-medium whitespace-nowrap tabular-nums select-none",
                    SEVERITY_CLASS[m.severity ?? "normal"],
                  )}
                >
                  <span className="shrink-0">{m.icon}</span>
                  <span className="shrink-0 text-[var(--text-3)]">{m.label}</span>
                  <span>{m.value}</span>
                </span>
              ))}
            </motion.div>
          </div>
        )}
      </AnimatePresence>

      {typeof document !== "undefined" ? createPortal(floatingCardPortal, document.body) : null}
    </div>
  );
}
