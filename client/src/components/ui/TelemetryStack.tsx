import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { motion, useSpring, useTransform, type MotionValue } from "motion/react";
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

function PillItem({
  metric,
  rank,
  total,
  expandedX,
  collapsedX,
  progress,
}: {
  metric: TelemetryMetric;
  rank: number;
  total: number;
  expandedX: number;
  collapsedX: number;
  progress: MotionValue<number>;
}) {
  const x = useTransform(progress, [0, 1], [collapsedX, expandedX]);
  const collapsedScale = Math.max(0.86, 1 - rank * 0.04);
  const scale = useTransform(progress, [0, 1], [collapsedScale, 1]);
  const collapsedOpacity = rank === 0 ? 1 : rank <= MAX_STACK_PEEK_ITEMS ? Math.max(0.38, 0.78 - rank * 0.16) : 0;
  const opacity = useTransform(progress, [0, 1], [collapsedOpacity, 1]);

  const severityClass =
    metric.severity === "danger"
      ? "border-red-500/45 bg-red-500/12 text-[var(--danger)]"
      : metric.severity === "warning"
        ? "border-amber-500/45 bg-amber-500/12 text-[var(--warn)]"
        : "border-[var(--border)] bg-[var(--surface-2)] text-[var(--text)]";

  return (
    <motion.span
      style={{
        x,
        scale,
        opacity,
        zIndex: total - rank,
        transformOrigin: "left center",
      }}
      title={metric.title}
      className={cn(
        "absolute top-0 left-0 inline-flex h-6 items-center gap-1.5 rounded-full border px-2.5 text-[11.5px] font-medium whitespace-nowrap tabular-nums select-none",
        severityClass,
      )}
    >
      {metric.icon}
      <span className="text-[var(--text-3)]">{metric.label}</span>
      <span>{metric.value}</span>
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
  const [tick, setTick] = useState(0);
  const measureRefs = useRef(new Map<string, HTMLSpanElement>());
  const [widths, setWidths] = useState<Record<string, number>>({});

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
    setWidths(next);
  }, [metricsSignature]);

  const progress = useSpring(expanded ? 1 : 0, SPRING_CONFIG);
  useEffect(() => {
    progress.set(expanded ? 1 : 0);
  }, [expanded, progress]);

  // Expanded layout uses canonical order (metrics order) so items never jump slots on hover
  const expandedLayout = useMemo(() => {
    const offsets: Record<string, number> = {};
    let cursor = 0;
    for (const m of metrics) {
      offsets[m.id] = cursor;
      cursor += (widths[m.id] ?? 68) + EXPANDED_GAP_PX;
    }
    const totalExpanded = Math.max(0, cursor - (metrics.length > 0 ? EXPANDED_GAP_PX : 0));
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
          const mWidth = widths[m.id] ?? 68;
          // In collapsed deck, align stacked items slightly right of the top pill
          const peekRightEdge = topWidth + Math.min(MAX_STACK_PEEK_ITEMS, rank) * STACK_PEEK_PX;
          const collapsedX = rank === 0 ? 0 : Math.max(0, peekRightEdge - mWidth);
          const expandedX = expandedLayout.offsets[m.id] ?? 0;
          return (
            <PillItem
              key={m.id}
              metric={m}
              rank={rank}
              total={metrics.length}
              collapsedX={collapsedX}
              expandedX={expandedX}
              progress={progress}
            />
          );
        })}
      </motion.span>
    </button>
  );
}
