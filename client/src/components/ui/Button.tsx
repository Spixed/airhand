import { useCallback, useEffect, useRef, type ReactNode, type Ref } from "react";
import { motion, useMotionValue, useSpring, type HTMLMotionProps } from "motion/react";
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

const BTN_SPRING = { stiffness: 600, damping: 42, mass: 0.8 } as const;
const BASE_PRESS_SCALE = 0.96;

export function Button({
  variant = "secondary",
  size = "md",
  loading = false,
  disabled,
  type = "button",
  className,
  style,
  children,
  ref,
  onPointerDown,
  onPointerLeave,
  ...rest
}: ButtonProps) {
  const isDisabled = Boolean(disabled || loading);
  const { reduced } = useReducedMotionSpring();

  const rawX = useMotionValue(0);
  const rawY = useMotionValue(0);
  const rawScaleX = useMotionValue(1);
  const rawScaleY = useMotionValue(1);

  const springX = useSpring(rawX, BTN_SPRING);
  const springY = useSpring(rawY, BTN_SPRING);
  const springScaleX = useSpring(rawScaleX, BTN_SPRING);
  const springScaleY = useSpring(rawScaleY, BTN_SPRING);

  const originRef = useRef<{ x: number; y: number } | null>(null);
  const cleanupRef = useRef<(() => void) | null>(null);

  const resetPress = useCallback(() => {
    originRef.current = null;
    cleanupRef.current?.();
    cleanupRef.current = null;
    rawX.set(0);
    rawY.set(0);
    rawScaleX.set(1);
    rawScaleY.set(1);
  }, [rawScaleX, rawScaleY, rawX, rawY]);

  useEffect(() => {
    if (reduced || isDisabled) {
      originRef.current = null;
      cleanupRef.current?.();
      cleanupRef.current = null;
      rawX.jump(0);
      rawY.jump(0);
      rawScaleX.jump(1);
      rawScaleY.jump(1);
    }
  }, [isDisabled, rawScaleX, rawScaleY, rawX, rawY, reduced]);

  useEffect(() => {
    return () => {
      cleanupRef.current?.();
      cleanupRef.current = null;
    };
  }, []);

  const handlePointerDown = (e: React.PointerEvent<HTMLButtonElement>) => {
    onPointerDown?.(e);
    if (isDisabled || reduced || e.button !== 0) return;

    cleanupRef.current?.();
    originRef.current = { x: e.clientX, y: e.clientY };
    rawX.set(0);
    rawY.set(0);
    rawScaleX.set(BASE_PRESS_SCALE);
    rawScaleY.set(BASE_PRESS_SCALE);

    const onMove = (ev: PointerEvent) => {
      const orig = originRef.current;
      if (!orig) return;
      const dx = 2 * Math.tanh((ev.clientX - orig.x) / 28);
      const dy = 2 * Math.tanh((ev.clientY - orig.y) / 28);
      const nx = dx / 2;
      const ny = dy / 2;
      const axisDelta = (Math.abs(nx) - Math.abs(ny)) * 0.015;
      const stretchX = 1 + axisDelta;
      const stretchY = 1 / stretchX;

      rawX.set(dx);
      rawY.set(dy);
      rawScaleX.set(BASE_PRESS_SCALE * stretchX);
      rawScaleY.set(BASE_PRESS_SCALE * stretchY);
    };

    const onRelease = () => {
      resetPress();
    };

    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onRelease);
    window.addEventListener("pointercancel", onRelease);
    window.addEventListener("blur", onRelease);
    cleanupRef.current = () => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onRelease);
      window.removeEventListener("pointercancel", onRelease);
      window.removeEventListener("blur", onRelease);
    };
  };

  const handlePointerLeave = (e: React.PointerEvent<HTMLButtonElement>) => {
    onPointerLeave?.(e);
    if (originRef.current) resetPress();
  };

  return (
    <motion.button
      ref={ref}
      type={type}
      disabled={isDisabled}
      style={
        reduced || isDisabled
          ? style
          : {
              ...style,
              x: springX,
              y: springY,
              scaleX: springScaleX,
              scaleY: springScaleY,
            }
      }
      onPointerDown={handlePointerDown}
      onPointerLeave={handlePointerLeave}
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
