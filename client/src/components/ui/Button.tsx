import type { ReactNode, Ref } from "react";
import { motion, type HTMLMotionProps } from "motion/react";
import { TAP_SPRING, useReducedMotionSpring } from "../../lib/motion-physics";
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

export function Button({
  variant = "secondary",
  size = "md",
  loading = false,
  disabled,
  type = "button",
  className,
  children,
  ref,
  ...rest
}: ButtonProps) {
  const isDisabled = Boolean(disabled || loading);
  const { reduced, snappy } = useReducedMotionSpring();

  return (
    <motion.button
      ref={ref}
      type={type}
      disabled={isDisabled}
      whileTap={isDisabled || reduced ? undefined : TAP_SPRING}
      transition={snappy}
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
