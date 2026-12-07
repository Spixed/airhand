import { useEffect, useRef, useState, type ReactNode, type Ref } from "react";
import { motion, type HTMLMotionProps } from "motion/react";
import { useReducedMotionSpring } from "../../lib/motion-physics";
import { cn } from "./cn";

export type ButtonVariant = "primary" | "secondary" | "ghost" | "danger";
export type ButtonSize = "sm" | "md" | "lg" | "icon";

export interface ButtonProps extends Omit<HTMLMotionProps<"button">, "ref" | "children"> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  loading?: boolean;
  children?: ReactNode;
  ref?: Ref<HTMLButtonElement>;
}

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  primary: "bg-[var(--cta-bg)] text-[var(--cta-fg)] border border-transparent hover:bg-[var(--cta-hover)]",
  secondary:
    "bg-[var(--surface-2)] text-[var(--text)] border border-[var(--border)] hover:bg-[var(--surface-3)] hover:border-[var(--border-strong)]",
  ghost: "bg-transparent text-[var(--text-2)] border border-transparent hover:bg-[var(--surface-3)] hover:text-[var(--text)]",
  danger: "bg-[var(--danger)] text-white border border-transparent hover:brightness-110",
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  sm: "h-8 px-3 text-[13px] rounded-[8px] gap-1.5",
  md: "h-9 px-4 text-[13.5px] rounded-[8px] gap-2",
  lg: "h-10 px-5 text-[14px] rounded-[8px] gap-2",
  icon: "h-8 w-8 p-0 rounded-[8px]",
};

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

export function Button({
  variant = "secondary",
  size = "md",
  loading = false,
  disabled,
  type = "button",
  className,
  children,
  ref,
  onPointerDown,
  ...rest
}: ButtonProps) {
  const isDisabled = Boolean(disabled || loading);
  const { reduced, snappy } = useReducedMotionSpring();
  const [pressTransform, setPressTransform] = useState<{
    pressed: boolean;
    x: number;
    y: number;
    scaleX: number;
    scaleY: number;
  }>({ pressed: false, x: 0, y: 0, scaleX: 1, scaleY: 1 });
  const originRef = useRef<{ x: number; y: number } | null>(null);

  useEffect(() => {
    if (!pressTransform.pressed) return;
    const onMove = (ev: PointerEvent) => {
      const orig = originRef.current;
      if (!orig) return;
      const dx = clamp((ev.clientX - orig.x) * 0.16, -4, 4);
      const dy = clamp((ev.clientY - orig.y) * 0.16, -4, 4);
      const stretchX = 1 + Math.min(0.03, Math.abs(dx) * 0.0075) - Math.min(0.015, Math.abs(dy) * 0.003);
      const stretchY = 1 + Math.min(0.03, Math.abs(dy) * 0.0075) - Math.min(0.015, Math.abs(dx) * 0.003);
      setPressTransform({
        pressed: true,
        x: dx,
        y: dy,
        scaleX: 0.94 * stretchX,
        scaleY: 0.94 * stretchY,
      });
    };
    const release = () => {
      originRef.current = null;
      setPressTransform({ pressed: false, x: 0, y: 0, scaleX: 1, scaleY: 1 });
    };
    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", release);
    window.addEventListener("pointercancel", release);
    return () => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", release);
      window.removeEventListener("pointercancel", release);
    };
  }, [pressTransform.pressed]);

  const handlePointerDown = (e: React.PointerEvent<HTMLButtonElement>) => {
    onPointerDown?.(e);
    if (isDisabled || reduced || e.button !== 0) return;
    originRef.current = { x: e.clientX, y: e.clientY };
    setPressTransform({ pressed: true, x: 0, y: 0, scaleX: 0.94, scaleY: 0.94 });
  };

  return (
    <motion.button
      ref={ref}
      type={type}
      disabled={isDisabled}
      animate={
        reduced || isDisabled
          ? { x: 0, y: 0, scaleX: 1, scaleY: 1 }
          : {
              x: pressTransform.x,
              y: pressTransform.y,
              scaleX: pressTransform.scaleX,
              scaleY: pressTransform.scaleY,
            }
      }
      transition={snappy}
      onPointerDown={handlePointerDown}
      className={cn(
        "inline-flex items-center justify-center font-medium whitespace-nowrap transition-colors duration-150 select-none cursor-pointer",
        "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-1",
        "disabled:opacity-45 disabled:cursor-not-allowed disabled:pointer-events-none",
        VARIANT_CLASSES[variant],
        SIZE_CLASSES[size],
        className,
      )}
      {...rest}
    >
      {loading && <span className="spinner tiny" aria-hidden />}
      {children}
    </motion.button>
  );
}
