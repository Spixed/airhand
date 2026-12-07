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
 * Liquid 物理滑块（按住放大抬起至 1.35 + 跟手拖拽 + 松手弹性回弹，支持完整键盘操作）。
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
  const [dragging, setDragging] = useState(false);
  const { reduced, snappy } = useReducedMotionSpring();

  const span = Math.max(1e-6, max - min);
  const clampedValue = clamp(value, min, max);
  const pct = ((clampedValue - min) / span) * 100;

  const valueFromClientX = useCallback(
    (clientX: number) => {
      const rect = trackRef.current?.getBoundingClientRect();
      if (!rect || rect.width <= 0) return clampedValue;
      const ratio = clamp((clientX - rect.left) / rect.width, 0, 1);
      return snapToStep(min + ratio * span, min, max, step);
    },
    [clampedValue, max, min, span, step],
  );

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (disabled || e.button !== 0) return;
    e.preventDefault();
    e.currentTarget.focus();
    e.currentTarget.setPointerCapture(e.pointerId);
    setDragging(true);
    const next = valueFromClientX(e.clientX);
    if (next !== clampedValue) onChange(next);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragging || disabled) return;
    const next = valueFromClientX(e.clientX);
    if (next !== clampedValue) onChange(next);
  };

  const endDrag = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragging) return;
    if (e.currentTarget.hasPointerCapture?.(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    setDragging(false);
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
      {/* 实色轨道 */}
      <div className="relative h-[5px] w-full overflow-hidden rounded-full bg-[var(--border-strong)]">
        <div
          className="h-full rounded-full bg-[var(--emerald)]"
          style={{ width: `${pct}%` }}
        />
      </div>

      {/* 滑块定位外框与弹性抬起圆点分离，避免 scale 覆盖居中位移 */}
      <div
        className="pointer-events-none absolute top-1/2 -translate-x-1/2 -translate-y-1/2"
        style={{ left: `${pct}%` }}
      >
        <motion.span
          initial={false}
          animate={{ scale: dragging && !reduced ? 1.35 : 1 }}
          transition={snappy}
          className={cn(
            "block h-3.5 w-3.5 rounded-full border border-[var(--border-strong)] bg-white",
            dragging
              ? "shadow-[0_3px_10px_rgba(0,0,0,0.28)] border-[var(--emerald)]"
              : "shadow-[0_1px_3px_rgba(0,0,0,0.22)]",
          )}
        />
      </div>
    </div>
  );
}
