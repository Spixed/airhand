import { useCallback, useRef, useState, type KeyboardEvent } from "react";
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
 * 60fps 连续液态滑块：
 * - 拖动期间使用原始连续比例 `dragRatio` 实时渲染，消除 `step` 顿挫感，松手后弹簧吸附到最终刻度；
 * - 按住/拖动时轨道 6px → 9px，圆点抬起放大至 1.28 并随拖动速度微压扁，超界施加 20% 橡皮筋阻力。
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
    moved: boolean;
    lastX: number;
    lastT: number;
  } | null>(null);

  const [dragging, setDragging] = useState(false);
  const [dragMoved, setDragMoved] = useState(false);
  const [dragRatio, setDragRatio] = useState<number | null>(null);
  const [overshootPx, setOvershootPx] = useState(0);
  const [dragSpeed, setDragSpeed] = useState(0);
  const { reduced, snappy } = useReducedMotionSpring();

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
      const rawRatio = relX / rect.width;
      const ratio = clamp(rawRatio, 0, 1);
      // 拖过 0% 或 100% 两端时施加 20% 橡皮筋微位移
      const overshoot =
        relX < 0
          ? Math.max(-8, relX * 0.2)
          : relX > rect.width
            ? Math.min(8, (relX - rect.width) * 0.2)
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
      moved: false,
      lastX: e.clientX,
      lastT: performance.now(),
    };
    setDragging(true);
    setDragMoved(false);
    setDragSpeed(0);

    const { ratio, overshoot, snapped } = samplePointer(e.clientX);
    setDragRatio(ratio);
    setOvershootPx(overshoot);
    if (snapped !== clampedValue) onChange(snapped);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const sess = dragSessionRef.current;
    if (!sess || disabled) return;

    const now = performance.now();
    const dt = Math.max(4, now - sess.lastT);
    const vx = Math.abs(e.clientX - sess.lastX) / dt;
    sess.lastX = e.clientX;
    sess.lastT = now;

    if (!sess.moved && Math.abs(e.clientX - sess.startX) >= 2) {
      sess.moved = true;
      setDragMoved(true);
    }

    const { ratio, overshoot, snapped } = samplePointer(e.clientX);
    setDragRatio(ratio);
    setOvershootPx(overshoot);
    setDragSpeed(Math.min(1, vx / 1.6));
    if (snapped !== clampedValue) onChange(snapped);
  };

  const endDrag = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragSessionRef.current && !dragging) return;
    dragSessionRef.current = null;
    if (e.currentTarget.hasPointerCapture?.(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    setDragging(false);
    setDragMoved(false);
    setDragRatio(null);
    setOvershootPx(0);
    setDragSpeed(0);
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

  const thumbBaseScale = dragging && !reduced ? 1.28 : 1;
  const thumbScaleX = dragging && !reduced ? thumbBaseScale * (1 + dragSpeed * 0.08) : thumbBaseScale;
  const thumbScaleY = dragging && !reduced ? thumbBaseScale * (1 - dragSpeed * 0.06) : thumbBaseScale;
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
      {/* 实色轨道：默认 6px，按住/拖动微增粗至 9px */}
      <motion.div
        initial={false}
        animate={{ height: dragging && !reduced ? 9 : 6 }}
        transition={snappy}
        className="relative w-full overflow-hidden rounded-full bg-[var(--border-strong)]"
      >
        <motion.div
          initial={false}
          animate={{ width: `${displayPct}%` }}
          transition={liveFollowTransition}
          className="h-full rounded-full bg-[var(--emerald)]"
        />
      </motion.div>

      {/* 滑块定位与弹性形变分离，橡皮筋位移 + 速度水平微压扁均走 GPU 合成 */}
      <motion.div
        initial={false}
        animate={{
          left: `${displayPct}%`,
          x: reduced ? 0 : overshootPx,
        }}
        transition={{
          left: liveFollowTransition,
          x: dragMoved && !reduced ? { duration: 0 } : snappy,
        }}
        className="pointer-events-none absolute top-1/2 -translate-x-1/2 -translate-y-1/2"
      >
        <motion.span
          initial={false}
          animate={{ scaleX: thumbScaleX, scaleY: thumbScaleY }}
          transition={snappy}
          className={cn(
            "block h-3.5 w-3.5 rounded-full border border-[var(--border-strong)] bg-white",
            dragging
              ? "shadow-[0_3px_10px_rgba(0,0,0,0.28)] border-[var(--emerald)]"
              : "shadow-[0_1px_3px_rgba(0,0,0,0.22)]",
          )}
        />
      </motion.div>
    </div>
  );
}
