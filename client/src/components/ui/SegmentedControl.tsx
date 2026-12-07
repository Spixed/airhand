import { useCallback, useId, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { LayoutGroup, motion } from "motion/react";
import { useReducedMotionSpring } from "../../lib/motion-physics";
import { cn } from "./cn";

export interface SegmentedOption<T extends string> {
  value: T;
  label: ReactNode;
  title?: string;
  disabled?: boolean;
}

export interface SegmentedControlProps<T extends string> {
  value: T;
  options: readonly SegmentedOption<T>[];
  onChange: (value: T) => void;
  ariaLabel?: string;
  size?: "sm" | "md";
  wrap?: boolean;
  fullWidth?: boolean;
  className?: string;
}

const DRAG_THRESHOLD_PX = 3;

export function SegmentedControl<T extends string>({
  value,
  options,
  onChange,
  ariaLabel,
  size = "md",
  wrap = false,
  fullWidth = false,
  className,
}: SegmentedControlProps<T>) {
  const sliderId = useId();
  const btnRefs = useRef<Array<HTMLButtonElement | null>>([]);
  const dragRef = useRef<{ startX: number; pointerId: number; dragging: boolean } | null>(null);
  const suppressNextClickRef = useRef(false);

  const [pressedValue, setPressedValue] = useState<T | null>(null);
  const [dragFollowX, setDragFollowX] = useState(0);
  const { reduced, snappy, glide } = useReducedMotionSpring();

  const findOptionAtPoint = useCallback(
    (clientX: number, clientY: number): { option: SegmentedOption<T>; centerOffset: number } | null => {
      let bestIdx = -1;
      let bestDist = Infinity;
      let bestOffset = 0;

      for (let i = 0; i < options.length; i++) {
        const opt = options[i];
        const el = btnRefs.current[i];
        if (!opt || opt.disabled || !el) continue;
        const rect = el.getBoundingClientRect();
        const cx = rect.left + rect.width / 2;
        const cy = rect.top + rect.height / 2;
        const dist = wrap
          ? Math.hypot(clientX - cx, clientY - cy)
          : Math.abs(clientX - cx);
        if (dist < bestDist) {
          bestDist = dist;
          bestIdx = i;
          bestOffset = Math.max(-4, Math.min(4, (clientX - cx) * 0.14));
        }
      }

      if (bestIdx < 0) return null;
      return { option: options[bestIdx], centerOffset: bestOffset };
    },
    [options, wrap],
  );

  const handleGroupPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    const hit = findOptionAtPoint(e.clientX, e.clientY);
    if (!hit) return;
    // 仅在确认进入拖拽后再捕获指针，防止劫持子按钮的单击事件
    dragRef.current = { startX: e.clientX, pointerId: e.pointerId, dragging: false };
    setPressedValue(hit.option.value);
    setDragFollowX(0);
  };

  const handleGroupPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = dragRef.current;
    if (!d) return;
    if (!d.dragging && Math.abs(e.clientX - d.startX) >= DRAG_THRESHOLD_PX) {
      d.dragging = true;
      suppressNextClickRef.current = true;
      if (!e.currentTarget.hasPointerCapture?.(d.pointerId)) {
        try {
          e.currentTarget.setPointerCapture(d.pointerId);
        } catch {
          // 忽略已释放的 pointerId
        }
      }
    }
    if (!d.dragging) return;

    const hit = findOptionAtPoint(e.clientX, e.clientY);
    if (!hit) return;
    setPressedValue(hit.option.value);
    setDragFollowX(hit.centerOffset);
    if (hit.option.value !== value) {
      onChange(hit.option.value);
    }
  };

  const endGroupPointer = (e: React.PointerEvent<HTMLDivElement>, cancelled = false) => {
    const d = dragRef.current;
    if (!d) return;
    dragRef.current = null;
    if (e.currentTarget.hasPointerCapture?.(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    if (d.dragging) {
      window.setTimeout(() => {
        suppressNextClickRef.current = false;
      }, 0);
    } else {
      suppressNextClickRef.current = false;
      if (!cancelled) {
        const hit = findOptionAtPoint(e.clientX, e.clientY);
        if (hit && hit.option.value !== value) {
          onChange(hit.option.value);
        }
      }
    }
    setPressedValue(null);
    setDragFollowX(0);
  };

  const handleKeyDown = (e: KeyboardEvent<HTMLButtonElement>, idx: number) => {
    const enabledIndices = options
      .map((opt, i) => (opt.disabled ? -1 : i))
      .filter((i) => i !== -1);
    if (enabledIndices.length === 0) return;

    const currentPos = enabledIndices.indexOf(idx);
    let targetIdx: number | null = null;

    if (e.key === "ArrowRight" || e.key === "ArrowDown") {
      targetIdx = enabledIndices[(currentPos + 1) % enabledIndices.length];
    } else if (e.key === "ArrowLeft" || e.key === "ArrowUp") {
      targetIdx = enabledIndices[(currentPos - 1 + enabledIndices.length) % enabledIndices.length];
    } else if (e.key === "Home") {
      targetIdx = enabledIndices[0];
    } else if (e.key === "End") {
      targetIdx = enabledIndices[enabledIndices.length - 1];
    }

    if (targetIdx !== null) {
      e.preventDefault();
      const target = options[targetIdx];
      btnRefs.current[targetIdx]?.focus();
      if (target && target.value !== value) {
        onChange(target.value);
      }
    }
  };

  return (
    <LayoutGroup id={sliderId}>
      <div
        role="radiogroup"
        aria-label={ariaLabel}
        onPointerDown={handleGroupPointerDown}
        onPointerMove={handleGroupPointerMove}
        onPointerUp={(e) => endGroupPointer(e, false)}
        onPointerCancel={(e) => endGroupPointer(e, true)}
        onClickCapture={(e) => {
          if (suppressNextClickRef.current) {
            suppressNextClickRef.current = false;
            e.preventDefault();
            e.stopPropagation();
          }
        }}
        className={cn(
          "isolate inline-flex items-center gap-1 rounded-[9px] border border-[var(--border)] bg-[var(--seg-bg)] p-[3px] touch-none",
          wrap && "flex-wrap",
          fullWidth && "flex w-full",
          className,
        )}
      >
        {options.map((opt, i) => {
          const active = opt.value === value;
          const squishing = active && pressedValue !== null && !reduced;
          return (
            <button
              key={opt.value}
              ref={(el) => {
                btnRefs.current[i] = el;
              }}
              type="button"
              role="radio"
              aria-checked={active}
              tabIndex={active ? 0 : -1}
              disabled={opt.disabled}
              title={opt.title}
              onClick={() => {
                if (!opt.disabled && opt.value !== value) onChange(opt.value);
              }}
              onKeyDown={(e) => handleKeyDown(e, i)}
              className={cn(
                "relative inline-flex items-center justify-center rounded-[6px] font-medium whitespace-nowrap select-none cursor-pointer transition-colors duration-150",
                "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-1",
                "disabled:opacity-35 disabled:cursor-not-allowed",
                fullWidth && "flex-1",
                size === "sm" ? "min-h-[26px] px-2.5 py-1 text-[12px]" : "min-h-[30px] px-3.5 py-1 text-[12.5px]",
                active ? "text-[var(--text)] font-semibold" : "text-[var(--text-2)] hover:text-[var(--text)]",
              )}
            >
              {active && (
                <motion.span
                  layoutId={sliderId}
                  animate={
                    squishing
                      ? { x: dragFollowX, scaleX: 1.04, scaleY: 0.96 }
                      : { x: 0, scaleX: 1, scaleY: 1 }
                  }
                  transition={{ layout: glide, default: snappy }}
                  className="absolute inset-0 rounded-[6px] border border-[var(--border)] bg-[var(--seg-active)] shadow-[0_1px_2px_rgba(0,0,0,0.06)]"
                  aria-hidden
                />
              )}
              <span className="relative z-[1]">{opt.label}</span>
            </button>
          );
        })}
      </div>
    </LayoutGroup>
  );
}
