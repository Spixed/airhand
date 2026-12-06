import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { AnimatePresence, motion, useSpring, useTransform, type MotionValue } from "motion/react";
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
  rotationIntervalMs?: number;
  onClick?: () => void;
  ariaExpanded?: boolean;
  ariaLabel?: string;
  title?: string;
  className?: string;
}

const SPRING_CONFIG = { stiffness: 175, damping: 20, mass: 1 };
const STACK_PEEK_PX = 5;
const MAX_STACK_PEEK_ITEMS = 3;
const EXPANDED_GAP_PX = 6;

const SEVERITY_CLASS: Record<TelemetrySeverity, string> = {
  normal: "border-[var(--border)] bg-[var(--surface-2)] text-[var(--text)]",
  warning: "border-[#f59e0b] bg-[#fef3c7] text-[var(--warn)] dark:border-[#b45309] dark:bg-[#2b2111]",
  danger: "border-[#ef4444] bg-[#fee2e2] text-[var(--danger)] dark:border-[#b91c1c] dark:bg-[#2c1518]",
};

function prefersReducedMotion(): boolean {
  try {
    return Boolean(globalThis.matchMedia?.("(prefers-reduced-motion: reduce)").matches);
  } catch {
    return false;
  }
}

function PillItem({
  metric,
  rank,
  total,
  pillWidth,
  collapsedPillWidth,
  expandedX,
  collapsedX,
  progress,
}: {
  metric: TelemetryMetric;
  rank: number;
  total: number;
  pillWidth: number;
  collapsedPillWidth: number;
  expandedX: number;
  collapsedX: number;
  progress: MotionValue<number>;
}) {
  const x = useTransform(progress, [0, 1], [collapsedX, expandedX]);
  const width = useTransform(progress, [0, 1], [collapsedPillWidth, pillWidth]);
  const collapsedScale = Math.max(0.86, 1 - rank * 0.04);
  const scale = useTransform(progress, [0, 1], [collapsedScale, 1]);
  // 收起态保留不透明实色胶囊叠层感，内部文字随展开进度淡入，彻底避免底层文字透出重叠
  const pillOpacity = useTransform(progress, [0, 1], [rank <= MAX_STACK_PEEK_ITEMS ? 1 : 0, 1]);
  const contentOpacity = useTransform(progress, [0, 1], [rank === 0 ? 1 : 0, 1]);

  const severityClass = SEVERITY_CLASS[metric.severity ?? "normal"];

  return (
    <motion.span
      style={{
        x,
        width,
        scale,
        opacity: pillOpacity,
        zIndex: total - rank,
        transformOrigin: "right center",
      }}
      title={metric.title}
      className={cn(
        "absolute top-0 right-0 inline-flex h-6 items-center justify-end overflow-hidden rounded-full border px-2.5 text-[11.5px] font-medium whitespace-nowrap tabular-nums select-none",
        severityClass,
      )}
    >
      <motion.span style={{ opacity: contentOpacity }} className="inline-flex items-center gap-1.5">
        {metric.icon}
        <span className="text-[var(--text-3)]">{metric.label}</span>
        <span>{metric.value}</span>
      </motion.span>
    </motion.span>
  );
}

export function TelemetryStack({
  metrics,
  rotationIntervalMs = 4000,
  onClick,
  ariaExpanded,
  ariaLabel,
  title,
  className,
}: TelemetryStackProps) {
  const [expanded, setExpanded] = useState(false);
  const [settledCollapsed, setSettledCollapsed] = useState(true);
  const [tick, setTick] = useState(0);
  const measureRefs = useRef(new Map<string, HTMLSpanElement>());
  const [widths, setWidths] = useState<Record<string, number>>({});
  const expandedRef = useRef(expanded);
  expandedRef.current = expanded;

  const anomalyCount = useMemo(
    () => metrics.filter((m) => m.severity === "warning" || m.severity === "danger").length,
    [metrics],
  );

  // Rotate every 4s unless paused by hover/focus or locked onto a single anomaly
  useEffect(() => {
    if (expanded || metrics.length <= 1 || anomalyCount === 1) return;
    const id = window.setInterval(() => setTick((t) => t + 1), rotationIntervalMs);
    return () => window.clearInterval(id);
  }, [anomalyCount, expanded, metrics.length, rotationIntervalMs]);

  const ordered = useMemo(() => orderTelemetryMetrics(metrics, tick), [metrics, tick]);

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

  const progress = useSpring(expanded ? 1 : 0, SPRING_CONFIG);
  useEffect(() => {
    if (expanded) setSettledCollapsed(false);
    progress.set(expanded ? 1 : 0);
  }, [expanded, progress]);

  useEffect(() => {
    return progress.on("change", (v) => {
      if (!expandedRef.current && v <= 0.01) {
        setSettledCollapsed(true);
      }
    });
  }, [progress]);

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

  const topWidth = ordered[0] ? (widths[ordered[0].id] ?? 72) : 72;
  const stackExtra = Math.min(MAX_STACK_PEEK_ITEMS, Math.max(0, ordered.length - 1)) * STACK_PEEK_PX;
  const collapsedWidth = topWidth + stackExtra;
  const containerWidth = useTransform(progress, [0, 1], [collapsedWidth, Math.max(collapsedWidth, expandedLayout.totalExpanded)]);

  const rankById = useMemo(() => {
    const map = new Map<string, number>();
    ordered.forEach((m, i) => map.set(m.id, i));
    return map;
  }, [ordered]);

  const handleKeyDown = (e: KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === "Escape" && expanded) {
      setExpanded(false);
    }
  };

  if (metrics.length === 0) return null;

  const topMetric = ordered[0];
  const reduced = prefersReducedMotion();

  return (
    <button
      type="button"
      onClick={onClick}
      onPointerEnter={() => setExpanded(true)}
      onPointerLeave={() => setExpanded(false)}
      onFocus={() => setExpanded(true)}
      onBlur={() => setExpanded(false)}
      onKeyDown={handleKeyDown}
      aria-expanded={ariaExpanded}
      aria-label={ariaLabel}
      title={title}
      className={cn(
        "relative inline-flex h-6 items-center cursor-pointer rounded-full p-0 text-left",
        "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-2",
        className,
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

      <motion.span style={{ width: containerWidth }} className="relative block h-6 shrink-0">
        {metrics.map((m) => {
          const rank = rankById.get(m.id) ?? 0;
          if (settledCollapsed && rank === 0) return null;
          const mWidth = widths[m.id] ?? 68;
          const collapsedScale = Math.max(0.86, 1 - rank * 0.04);
          const collapsedPillWidth = rank === 0 ? mWidth : topWidth;
          // 右锚定、向左叠放：底层胶囊右缘不超出 right: 0，左缘依次向左侧露出 5px
          const peekOffset = Math.min(MAX_STACK_PEEK_ITEMS, rank) * STACK_PEEK_PX;
          const collapsedX =
            rank === 0 ? 0 : topWidth * collapsedScale - (topWidth + peekOffset);
          const expandedX = expandedLayout.offsets[m.id] ?? 0;
          return (
            <PillItem
              key={m.id}
              metric={m}
              rank={rank}
              total={metrics.length}
              pillWidth={mWidth}
              collapsedPillWidth={collapsedPillWidth}
              collapsedX={collapsedX}
              expandedX={expandedX}
              progress={progress}
            />
          );
        })}

        {settledCollapsed && topMetric && (
          <span
            style={{
              width: topWidth,
              zIndex: metrics.length,
              transition: reduced
                ? "none"
                : "width 0.24s cubic-bezier(0.22, 1, 0.36, 1), background-color 0.24s ease-out, border-color 0.24s ease-out",
            }}
            title={topMetric.title}
            className={cn(
              "absolute top-0 right-0 inline-flex h-6 items-center overflow-hidden rounded-full border px-2.5 text-[11.5px] font-medium whitespace-nowrap tabular-nums select-none",
              SEVERITY_CLASS[topMetric.severity ?? "normal"],
            )}
          >
            <AnimatePresence mode="wait" initial={false}>
              <motion.span
                key={topMetric.id}
                initial={reduced ? false : { y: 9, opacity: 0 }}
                animate={{ y: 0, opacity: 1 }}
                exit={reduced ? undefined : { y: -9, opacity: 0 }}
                transition={{ duration: reduced ? 0 : 0.24, ease: [0.22, 1, 0.36, 1] }}
                className="inline-flex items-center gap-1.5"
              >
                {topMetric.icon}
                <span className="text-[var(--text-3)]">{topMetric.label}</span>
                <span>{topMetric.value}</span>
              </motion.span>
            </AnimatePresence>
          </span>
        )}
      </motion.span>
    </button>
  );
}
