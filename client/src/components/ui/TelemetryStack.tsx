import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { AnimatePresence, motion } from "motion/react";
import type { ToolbarDock } from "../../lib/api";
import { orderTelemetryMetrics, type TelemetrySeverity } from "../../lib/telemetry";
import { cn } from "./cn";

export type { TelemetrySeverity };
export { orderTelemetryMetrics };

export interface TelemetryMetric {
  id: string;
  label: string;
  value: string;
  severity?: TelemetrySeverity;
  title?: string;
  icon?: ReactNode;
}

export interface TelemetryStackProps {
  metrics: readonly TelemetryMetric[];
  dock?: ToolbarDock;
  rotationIntervalMs?: number;
  onClick?: () => void;
  ariaExpanded?: boolean;
  ariaLabel?: string;
  title?: string;
  className?: string;
}

const SPRING_CONFIG = { stiffness: 185, damping: 22, mass: 0.95 };
const PUSH_OUT_PX = 16;
const PUSH_OUT_MS = 170;
const CYCLE_TOTAL_MS = 480;
const STACK_PEEK_PX = 5;
const MAX_STACK_PEEK_ITEMS = 3;
const EXPANDED_GAP_PX = 6;
const NARROW_VIEWPORT_PX = 760;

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

function prefersReducedMotion(): boolean {
  try {
    return Boolean(globalThis.matchMedia?.("(prefers-reduced-motion: reduce)").matches);
  } catch {
    return false;
  }
}

export function compactMetricValue(metric: TelemetryMetric): string {
  const v = metric.value.trim();
  if (metric.id === "res") {
    const parts = v.split("×");
    if (parts.length === 2 && parts[1]) return `${parts[1]}p`;
  }
  if (metric.id === "bitrate") {
    return v.replace(/\s*Mbps$/i, "M").replace(/\s*kbps$/i, "k");
  }
  if (metric.id === "fps") {
    return `${v}f`;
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

function DeckPill({
  metric,
  rank,
  total,
  mWidth,
  topWidth,
  expandedX,
  expanded,
  reduced,
  cycleStep,
}: {
  metric: TelemetryMetric;
  rank: number;
  total: number;
  mWidth: number;
  topWidth: number;
  expandedX: number;
  expanded: boolean;
  reduced: boolean;
  cycleStep: "pushOut" | "returnBack" | null;
}) {
  const collapsedScale = collapsedScaleForRank(rank);
  const peekOffset = Math.min(MAX_STACK_PEEK_ITEMS, rank) * STACK_PEEK_PX;
  const collapsedX = rank === 0 ? 0 : topWidth * collapsedScale - (topWidth + peekOffset);
  const collapsedWidth = rank === 0 ? mWidth : topWidth;

  let targetX = expanded ? expandedX : collapsedX;
  let targetWidth = expanded ? mWidth : collapsedWidth;
  let targetScale = expanded ? 1 : collapsedScale;
  let targetOpacity = expanded ? 1 : rank <= MAX_STACK_PEEK_ITEMS ? 1 : 0;
  let targetContentOpacity = expanded || rank === 0 ? 1 : 0;
  let zIndex = expanded ? rank + 1 : total - rank + (rank === 0 ? 1 : 0);

  if (!expanded && cycleStep === "pushOut") {
    targetX = PUSH_OUT_PX;
    targetWidth = topWidth;
    targetScale = 0.96;
    targetOpacity = 1;
    targetContentOpacity = 0;
    zIndex = total + 2;
  } else if (!expanded && cycleStep === "returnBack") {
    targetX = collapsedX;
    targetWidth = topWidth;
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
      : cycleStep === "returnBack"
        ? { duration: (CYCLE_TOTAL_MS - PUSH_OUT_MS) / 1000, ease: [0.32, 0.72, 0, 1] as const }
        : { type: "spring" as const, ...SPRING_CONFIG };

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
        "pointer-events-none absolute top-[2px] right-0 inline-flex h-6 items-center justify-center overflow-hidden rounded-full border px-2.5 text-[11.5px] font-medium whitespace-nowrap tabular-nums select-none",
        severityClass,
      )}
    >
      <motion.span
        initial={false}
        animate={{ opacity: targetContentOpacity }}
        transition={{ duration: reduced ? 0 : 0.14, ease: "easeOut" }}
        className="inline-flex items-center gap-1.5"
      >
        {metric.icon}
        <span className="text-[var(--text-3)]">{metric.label}</span>
        <span>{metric.value}</span>
      </motion.span>
    </motion.span>
  );
}

export function TelemetryStack({
  metrics,
  dock = "top",
  rotationIntervalMs = 4000,
  onClick,
  ariaExpanded,
  ariaLabel,
  title,
  className,
}: TelemetryStackProps) {
  const [hovered, setHovered] = useState(false);
  const [tick, setTick] = useState(0);
  const [cyclePhase, setCyclePhase] = useState<CyclePhase>(null);
  const [viewportWidth, setViewportWidth] = useState(() =>
    typeof window !== "undefined" ? window.innerWidth : 1280,
  );
  const measureRefs = useRef(new Map<string, HTMLSpanElement>());
  const cardRef = useRef<HTMLDivElement>(null);
  const [widths, setWidths] = useState<Record<string, number>>({});

  const isVertical = dock === "left" || dock === "right";

  useEffect(() => {
    const onResize = () => setViewportWidth(window.innerWidth);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);

  const anomalyCount = useMemo(
    () => metrics.filter((m) => m.severity === "warning" || m.severity === "danger").length,
    [metrics],
  );

  // Rotate every 4s unless paused by hover/focus, open popover, or single anomaly lock
  useEffect(() => {
    if (hovered || ariaExpanded || metrics.length <= 1 || anomalyCount === 1) return;
    const id = window.setInterval(() => setTick((t) => t + 1), rotationIntervalMs);
    return () => window.clearInterval(id);
  }, [anomalyCount, ariaExpanded, hovered, metrics.length, rotationIntervalMs]);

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

  const isCompact =
    isVertical ||
    viewportWidth < NARROW_VIEWPORT_PX ||
    expandedLayout.totalExpanded > Math.max(220, viewportWidth - 460);

  const expanded = hovered && !isCompact && !ariaExpanded;
  const showFloatingCard = hovered && isCompact && !ariaExpanded;
  const reduced = prefersReducedMotion();

  // Trigger continuous push-out -> return-back cycle when top metric rotates in collapsed deck
  useEffect(() => {
    const prevTopId = prevTopIdRef.current;
    prevTopIdRef.current = topId;

    if (
      !prevTopId ||
      !topId ||
      prevTopId === topId ||
      expanded ||
      reduced ||
      isVertical ||
      metrics.length <= 1
    ) {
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
  }, [expanded, isVertical, metrics.length, reduced, topId]);

  useEffect(() => {
    if (expanded) setCyclePhase(null);
  }, [expanded]);

  // Clamp compact L3 hover card inside viewport edges
  useLayoutEffect(() => {
    const cardEl = cardRef.current;
    if (!showFloatingCard || !cardEl) return;
    cardEl.style.marginLeft = "";
    cardEl.style.marginTop = "";
    const rect = cardEl.getBoundingClientRect();
    if (isVertical) {
      if (rect.bottom > window.innerHeight - 8) {
        cardEl.style.marginTop = `${Math.round(window.innerHeight - 8 - rect.bottom)}px`;
      } else if (rect.top < 8) {
        cardEl.style.marginTop = `${Math.round(8 - rect.top)}px`;
      }
    } else {
      if (rect.left < 8) {
        cardEl.style.marginLeft = `${Math.round(8 - rect.left)}px`;
      } else if (rect.right > window.innerWidth - 8) {
        cardEl.style.marginLeft = `${Math.round(window.innerWidth - 8 - rect.right)}px`;
      }
    }
  }, [dock, isVertical, metricsSignature, showFloatingCard]);

  const topWidth = ordered[0] ? (widths[ordered[0].id] ?? 72) : 72;
  const stackExtra = Math.min(MAX_STACK_PEEK_ITEMS, Math.max(0, ordered.length - 1)) * STACK_PEEK_PX;
  const collapsedWidth = topWidth + stackExtra;
  const targetContainerWidth = expanded
    ? Math.max(collapsedWidth, expandedLayout.totalExpanded)
    : collapsedWidth;

  const rankById = useMemo(() => {
    const map = new Map<string, number>();
    ordered.forEach((m, i) => map.set(m.id, i));
    return map;
  }, [ordered]);

  const handleKeyDown = (e: KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === "Escape" && hovered) {
      setHovered(false);
    }
  };

  if (metrics.length === 0) return null;

  const topMetric = ordered[0];

  const floatingCardPlacementClass =
    dock === "bottom"
      ? "bottom-[calc(100%+10px)] right-0"
      : dock === "left"
        ? "left-[calc(100%+10px)] top-1/2 -translate-y-1/2"
        : dock === "right"
          ? "right-[calc(100%+10px)] top-1/2 -translate-y-1/2"
          : "top-[calc(100%+10px)] right-0";

  const cardMotionOffset =
    dock === "bottom"
      ? { y: 4, x: 0 }
      : dock === "left"
        ? { x: -4, y: 0 }
        : dock === "right"
          ? { x: 4, y: 0 }
          : { y: -4, x: 0 };

  return (
    <div
      className={cn("relative inline-flex items-center", isVertical && "w-full justify-center", className)}
      onPointerEnter={() => setHovered(true)}
      onPointerLeave={() => setHovered(false)}
    >
      <button
        type="button"
        onClick={onClick}
        onFocus={() => setHovered(true)}
        onBlur={() => setHovered(false)}
        onKeyDown={handleKeyDown}
        aria-expanded={ariaExpanded}
        aria-label={ariaLabel}
        title={title}
        className={cn(
          "relative inline-flex items-center cursor-pointer rounded-full p-0 text-left",
          "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-2",
          isVertical ? "h-7 w-9 justify-center" : "h-7 justify-end",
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
          /* 竖直工具栏下的紧凑指示器：固定 36px 宽，绝不横向撑破竖直图标条 */
          <span className="pointer-events-none relative inline-flex h-6 w-9 items-center justify-center">
            {ordered
              .slice(1, 3)
              .reverse()
              .map((m, idx, arr) => {
                const rank = arr.length - idx;
                const scale = collapsedScaleForRank(rank);
                return (
                  <span
                    key={m.id}
                    aria-hidden
                    style={{
                      transform: `translate3d(${-rank * 2}px, 0, 0) scale(${scale})`,
                      zIndex: idx + 1,
                    }}
                    className={cn(
                      "absolute inset-0 rounded-full border",
                      SEVERITY_CLASS[m.severity ?? "normal"],
                    )}
                  />
                );
              })}
            {topMetric && (
              <span
                style={{ zIndex: 5 }}
                className={cn(
                  "relative inline-flex h-6 w-9 items-center justify-center rounded-full border px-1 text-[10px] font-semibold leading-none tabular-nums truncate",
                  SEVERITY_CLASS[topMetric.severity ?? "normal"],
                )}
              >
                <span className="truncate">{compactMetricValue(topMetric)}</span>
              </span>
            )}
          </span>
        ) : (
          <motion.span
            initial={false}
            animate={{ width: targetContainerWidth }}
            transition={reduced ? { duration: 0 } : { type: "spring", ...SPRING_CONFIG }}
            className="pointer-events-none relative block h-7 shrink-0"
          >
            {metrics.map((m) => {
              const rank = rankById.get(m.id) ?? 0;
              const mWidth = widths[m.id] ?? 68;
              const expandedX = expandedLayout.offsets[m.id] ?? 0;
              const cycleStep = cyclePhase?.id === m.id ? cyclePhase.step : null;
              return (
                <DeckPill
                  key={m.id}
                  metric={m}
                  rank={rank}
                  total={metrics.length}
                  mWidth={mWidth}
                  topWidth={topWidth}
                  expandedX={expandedX}
                  expanded={expanded}
                  reduced={reduced}
                  cycleStep={cycleStep}
                />
              );
            })}
          </motion.span>
        )}
      </button>

      {/* 窄宽 / 竖栏紧凑模式：悬停时朝画面内侧弹出 L3 实色浮卡 */}
      <AnimatePresence>
        {showFloatingCard && (
          <div ref={cardRef} className={cn("pointer-events-none absolute z-40", floatingCardPlacementClass)}>
            <motion.div
              role="tooltip"
              initial={reduced ? false : { opacity: 0, scale: 0.97, ...cardMotionOffset }}
              animate={{ opacity: 1, scale: 1, x: 0, y: 0 }}
              exit={reduced ? undefined : { opacity: 0, scale: 0.97, ...cardMotionOffset }}
              transition={{ duration: reduced ? 0 : 0.14, ease: "easeOut" }}
              className="min-w-[204px] max-w-[260px] rounded-[10px] border border-[var(--border-strong)] bg-[var(--surface-3)] px-3 py-2 text-[12px] text-[var(--text)] shadow-[var(--shadow)]"
            >
              <div className="flex flex-col gap-1">
                {metrics.map((m) => {
                  const sev = m.severity ?? "normal";
                  return (
                    <div key={m.id} className="flex items-center justify-between gap-4 leading-[1.35]">
                      <span className="inline-flex items-center gap-1.5 text-[var(--text-2)] whitespace-nowrap">
                        {m.icon}
                        <span>{m.label}</span>
                      </span>
                      <span className={cn("font-medium tabular-nums whitespace-nowrap", VALUE_SEVERITY_CLASS[sev])}>
                        {m.value}
                      </span>
                    </div>
                  );
                })}
              </div>
            </motion.div>
          </div>
        )}
      </AnimatePresence>
    </div>
  );
}
