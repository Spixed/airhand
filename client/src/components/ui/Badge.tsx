import type { HTMLAttributes } from "react";
import { cn } from "./cn";

export type BadgeVariant = "neutral" | "online" | "warning" | "danger";

export interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  variant?: BadgeVariant;
  dot?: boolean;
}

const VARIANT_CLASSES: Record<BadgeVariant, string> = {
  neutral: "bg-[var(--surface-3)] text-[var(--text-2)] border-[var(--border)]",
  online: "bg-[var(--emerald-soft)] text-[var(--emerald)] border-[var(--emerald-border)]",
  warning: "bg-amber-500/10 text-[var(--warn)] border-amber-500/30",
  danger: "bg-red-500/10 text-[var(--danger)] border-red-500/30",
};

const DOT_CLASSES: Record<BadgeVariant, string> = {
  neutral: "bg-[var(--text-3)]",
  online: "bg-[var(--emerald)]",
  warning: "bg-[var(--warn)]",
  danger: "bg-[var(--danger)]",
};

export function Badge({ variant = "neutral", dot = false, className, children, ...rest }: BadgeProps) {
  return (
    <span
      className={cn(
        "inline-flex shrink-0 items-center gap-1.5 rounded-full border px-2 py-0.5 text-[11.5px] font-medium whitespace-nowrap select-none tabular-nums",
        VARIANT_CLASSES[variant],
        className,
      )}
      {...rest}
    >
      {dot && <span className={cn("h-1.5 w-1.5 rounded-full shrink-0", DOT_CLASSES[variant])} aria-hidden />}
      {children}
    </span>
  );
}
