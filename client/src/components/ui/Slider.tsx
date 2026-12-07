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
 * 极简黑白 60fps 连续液态滑块：
 * - 拖动期间使用原始连续比例 `dragRatio` 实时渲染，松手弹簧吸附到最近刻度；
 * - 轨道静息 4px / 拖动增粗 6px；圆点始终保持正圆仅做 1 → 1.2 等比抬起；拖过 0% / 100% 两端向指针方向产生 ±3px 渐近微位移。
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
  } | null>(null);

  const [dragging, setDragging] = useState(false);
  const [dragMoved, setDragMoved] = useState(false);
  const [dragRatio, setDragRatio] = useState<number | null>(null);
  const [endPullX, setEndPullX] = useState(0);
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
        return { ratio: committedRatio, endPull: 0, snapped: clampedValue };
      }
      const relX = clientX - rect.left;
      const ratio = clamp(relX / rect.width, 0, 1);
      // 仅当拖过 0% 或 100% 两端时，圆点向指针方向产生 ±3px 渐近微位移
      const endPull =
        relX < 0
          ? 3 * Math.tanh(relX / 24)
          : relX > rect.width
            ? 3 * Math.tanh((relX - rect.width) / 24)
            : 0;
      const snapped = snapToStep(min + ratio * span, min, max, step);
      return { ratio, endPull, snapped };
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
    };
    setDragging(true);
    setDragMoved(false);

    const { ratio, endPull, snapped } = samplePointer(e.clientX);
    setDragRatio(ratio);
    setEndPullX(endPull);
    if (snapped !== clampedValue) onChange(snapped);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const sess = dragSessionRef.current;
    if (!sess || disabled) return;

    if (!sess.moved && Math.abs(e.clientX - sess.startX) >= 2) {
      sess.moved = true;
      setDragMoved(true);
    }

    const { ratio, endPull, snapped } = samplePointer(e.clientX);
    setDragRatio(ratio);
    setEndPullX(endPull);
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
    setEndPullX(0);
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

  const thumbScale = dragging && !reduced ? 1.2 : 1;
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
      <div className="relative grid h-[16px] w-full items-center">
        <motion.div
          initial={false}
          animate={{ height: dragging && !reduced ? 6 : 4 }}
          transition={snappy}
          className="col-start-1 row-start-1 w-full overflow-hidden rounded-full bg-[var(--border)]"
        >
          <motion.div
            initial={false}
            animate={{ width: `${displayPct}%` }}
            transition={liveFollowTransition}
            className="h-full rounded-full bg-[var(--text)]"
          />
        </motion.div>

        <div className="pointer-events-none relative col-start-1 row-start-1 h-[16px] w-full">
          <motion.div
            initial={false}
            animate={{ left: `${displayPct}%`, x: dragging && !reduced ? endPullX : 0 }}
            transition={{ left: liveFollowTransition, x: reduced ? { duration: 0 } : snappy }}
            style={{ marginLeft: -8 }}
            className="pointer-events-none absolute top-0 bottom-0 my-auto flex h-[16px] w-[16px] items-center justify-center leading-none"
          >
            <motion.span
              initial={false}
              animate={{ scale: thumbScale }}
              transition={snappy}
              className={cn(
                "block h-[16px] w-[16px] shrink-0 rounded-full border bg-white shadow-[0_0_4px_rgba(0,0,0,0.32)]",
                dragging ? "border-[var(--text)]" : "border-[var(--border-strong)]",
              )}
            />
          </motion.div>
        </div>
      </div>
    </div>
  );
}
