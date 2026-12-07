import { useCallback, useEffect, useRef, useState, type KeyboardEvent } from "react";
import { motion } from "motion/react";
import { useReducedMotionSpring } from "../../lib/motion-physics";
import { cn } from "./cn";

export interface SliderProps {
  value: number;
  min?: number;
  max?: number;
  step?: number;
  disabled?: boolean;
  ariaLabel?: string;
  onChange: (value: number) => void;
  className?: string;
}

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

function snapToStep(v: number, min: number, max: number, step: number): number {
  const safeStep = step > 0 ? step : 1;
  const steps = Math.round((v - min) / safeStep);
  const snapped = min + steps * safeStep;
  // 消除浮点误差（如 step=0.5）
  const precision = safeStep < 1 ? Math.ceil(-Math.log10(safeStep)) + 1 : 0;
  const rounded = Number(snapped.toFixed(precision));
  return clamp(rounded, min, max);
}

/**
 * 极简黑白 60fps 连续液态滑块：
 * - 拖动期间使用原始连续比例 `dragRatio` 实时渲染，松手弹簧吸附到最近刻度；
 * - 轨道静息 4px / 拖动增粗 6px；圆点保持等比正圆仅做 1 → 1.24 抬起；超界对整条轨道施加 ±3px 橡皮筋微位移。
 */
export function Slider({
  value,
  min = 0,
  max = 100,
  step = 1,
  disabled = false,
  ariaLabel,
  onChange,
  className,
}: SliderProps) {
  const trackRef = useRef<HTMLDivElement>(null);
  const dragSessionRef = useRef<{
    startX: number;
    lastX: number;
    lastMs: number;
    moved: boolean;
  } | null>(null);
  const settleTimerRef = useRef<number | undefined>(undefined);

  const [dragging, setDragging] = useState(false);
  const [dragMoved, setDragMoved] = useState(false);
  const [dragRatio, setDragRatio] = useState<number | null>(null);
  const [overshootPx, setOvershootPx] = useState(0);
  const [dragBiasX, setDragBiasX] = useState(0);
  const [dragStretch, setDragStretch] = useState(0);
  const { reduced, snappy } = useReducedMotionSpring();

  useEffect(() => {
    return () => {
      window.clearTimeout(settleTimerRef.current);
    };
  }, []);

  const span = Math.max(1e-6, max - min);
  const clampedValue = clamp(value, min, max);
  const committedRatio = (clampedValue - min) / span;
  const displayRatio = dragRatio !== null ? dragRatio : committedRatio;
  const displayPct = clamp(displayRatio, 0, 1) * 100;

  const samplePointer = useCallback(
    (clientX: number) => {
      const rect = trackRef.current?.getBoundingClientRect();
      if (!rect || rect.width <= 0) {
        return { ratio: committedRatio, overshoot: 0, snapped: clampedValue };
      }
      const relX = clientX - rect.left;
      const ratio = clamp(relX / rect.width, 0, 1);
      // 拖过 0% 或 100% 两端时对整条轨道施加极克制的 ±3px 水平橡皮筋微位移
      const overshoot =
        relX < 0
          ? Math.max(-3, relX * 0.15)
          : relX > rect.width
            ? Math.min(3, (relX - rect.width) * 0.15)
            : 0;
      const snapped = snapToStep(min + ratio * span, min, max, step);
      return { ratio, overshoot, snapped };
    },
    [clampedValue, committedRatio, max, min, span, step],
  );

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (disabled || e.button !== 0) return;
    e.preventDefault();
    e.currentTarget.focus();
    e.currentTarget.setPointerCapture(e.pointerId);

    dragSessionRef.current = {
      startX: e.clientX,
      lastX: e.clientX,
      lastMs: performance.now(),
      moved: false,
    };
    window.clearTimeout(settleTimerRef.current);
    setDragging(true);
    setDragMoved(false);
    setDragBiasX(0);
    setDragStretch(0);

    const { ratio, overshoot, snapped } = samplePointer(e.clientX);
    setDragRatio(ratio);
    setOvershootPx(overshoot);
    if (snapped !== clampedValue) onChange(snapped);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const sess = dragSessionRef.current;
    if (!sess || disabled) return;

    if (!sess.moved && Math.abs(e.clientX - sess.startX) >= 2) {
      sess.moved = true;
      setDragMoved(true);
    }

    const now = performance.now();
    const dt = Math.max(4, now - sess.lastMs);
    const dx = e.clientX - sess.lastX;
    sess.lastX = e.clientX;
    sess.lastMs = now;

    if (!reduced) {
      const vxPxPerSec = (dx / dt) * 1000;
      const bias = 2 * Math.tanh(vxPxPerSec / 900);
      const stretch = Math.min(0.04, (Math.abs(bias) / 2) * 0.04);
      setDragBiasX(bias);
      setDragStretch(stretch);
      window.clearTimeout(settleTimerRef.current);
      settleTimerRef.current = window.setTimeout(() => {
        setDragBiasX(0);
        setDragStretch(0);
      }, 80);
    }

    const { ratio, overshoot, snapped } = samplePointer(e.clientX);
    setDragRatio(ratio);
    setOvershootPx(overshoot);
    if (snapped !== clampedValue) onChange(snapped);
  };

  const endDrag = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragSessionRef.current && !dragging) return;
    dragSessionRef.current = null;
    window.clearTimeout(settleTimerRef.current);
    if (e.currentTarget.hasPointerCapture?.(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    setDragging(false);
    setDragMoved(false);
    setDragRatio(null);
    setOvershootPx(0);
    setDragBiasX(0);
    setDragStretch(0);
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    if (disabled) return;
    let next: number | null = null;
    if (e.key === "ArrowRight" || e.key === "ArrowUp") {
      next = snapToStep(clampedValue + step, min, max, step);
    } else if (e.key === "ArrowLeft" || e.key === "ArrowDown") {
      next = snapToStep(clampedValue - step, min, max, step);
    } else if (e.key === "PageUp") {
      next = snapToStep(clampedValue + step * 10, min, max, step);
    } else if (e.key === "PageDown") {
      next = snapToStep(clampedValue - step * 10, min, max, step);
    } else if (e.key === "Home") {
      next = min;
    } else if (e.key === "End") {
      next = max;
    }
    if (next !== null) {
      e.preventDefault();
      if (next !== clampedValue) onChange(next);
    }
  };

  const thumbScale = dragging && !reduced ? 1.24 : 1;
  const activeStretch = dragging && !reduced ? dragStretch : 0;
  const thumbScaleX = thumbScale * (1 + activeStretch);
  const thumbScaleY = thumbScale / (1 + activeStretch);
  const liveFollowTransition = dragMoved && !reduced ? { duration: 0 } : snappy;

  return (
    <div
      ref={trackRef}
      role="slider"
      tabIndex={disabled ? -1 : 0}
      aria-label={ariaLabel}
      aria-valuemin={min}
      aria-valuemax={max}
      aria-valuenow={clampedValue}
      aria-disabled={disabled}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={endDrag}
      onPointerCancel={endDrag}
      onKeyDown={handleKeyDown}
      className={cn(
        "relative flex h-6 flex-1 min-w-0 items-center select-none touch-none",
        disabled ? "opacity-45 cursor-not-allowed" : "cursor-pointer",
        "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-2 rounded-full",
        className,
      )}
    >
      {/* 整条轨道 + 正圆滑块一起承载极克制的 ±3px 超界橡皮筋位移，禁止圆点非等比变形 */}
      <motion.div
        initial={false}
        animate={{ x: reduced ? 0 : overshootPx }}
        transition={dragMoved && !reduced ? { duration: 0 } : snappy}
        className="relative flex w-full items-center"
      >
        <motion.div
          initial={false}
          animate={{ height: dragging && !reduced ? 6 : 4 }}
          transition={snappy}
          className="relative w-full overflow-hidden rounded-full bg-[var(--border)]"
        >
          <motion.div
            initial={false}
            animate={{ width: `${displayPct}%` }}
            transition={liveFollowTransition}
            className="h-full rounded-full bg-[var(--text)]"
          />
        </motion.div>

        <motion.div
          initial={false}
          animate={{ left: `${displayPct}%`, x: dragging && !reduced ? dragBiasX : 0 }}
          transition={{ left: liveFollowTransition, x: reduced ? { duration: 0 } : snappy }}
          style={{ top: "50%", marginTop: -7, marginLeft: -7 }}
          className="pointer-events-none absolute"
        >
          <motion.span
            initial={false}
            animate={{ scaleX: thumbScaleX, scaleY: thumbScaleY }}
            transition={snappy}
            className={cn(
              "block h-3.5 w-3.5 rounded-full border bg-white",
              dragging
                ? "border-[var(--text)] shadow-[0_3px_10px_rgba(0,0,0,0.28)]"
                : "border-[var(--border-strong)] shadow-[0_1px_3px_rgba(0,0,0,0.2)]",
            )}
          />
        </motion.div>
      </motion.div>
    </div>
  );
}
