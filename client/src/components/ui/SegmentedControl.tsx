import { useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { motion } from "motion/react";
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
  const [pressedValue, setPressedValue] = useState<T | null>(null);
  const { reduced, snappy } = useReducedMotionSpring();

  useEffect(() => {
    if (pressedValue === null) return;
    const release = () => setPressedValue(null);
    window.addEventListener("pointerup", release);
    window.addEventListener("pointercancel", release);
    return () => {
      window.removeEventListener("pointerup", release);
      window.removeEventListener("pointercancel", release);
    };
  }, [pressedValue]);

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
    <div
      role="radiogroup"
      aria-label={ariaLabel}
      className={cn(
        "isolate inline-flex items-center gap-1 rounded-[9px] border border-[var(--border)] bg-[var(--seg-bg)] p-[3px]",
        wrap && "flex-wrap",
        fullWidth && "flex w-full",
        className,
      )}
    >
      {options.map((opt, i) => {
        const active = opt.value === value;
        const squishing = active && pressedValue === opt.value && !reduced;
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
            onPointerDown={() => {
              if (!opt.disabled) setPressedValue(opt.value);
            }}
            onKeyDown={(e) => handleKeyDown(e, i)}
            onClick={() => {
              if (!opt.disabled && opt.value !== value) onChange(opt.value);
            }}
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
                animate={squishing ? { scaleX: 1.04, scaleY: 0.96 } : { scaleX: 1, scaleY: 1 }}
                transition={snappy}
                className="absolute inset-0 rounded-[6px] border border-[var(--border)] bg-[var(--seg-active)] shadow-[0_1px_2px_rgba(0,0,0,0.06)]"
                aria-hidden
              />
            )}
            <span className="relative z-[1]">{opt.label}</span>
          </button>
        );
      })}
    </div>
  );
}
