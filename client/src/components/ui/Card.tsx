import type { HTMLAttributes, ReactNode, Ref } from "react";
import { motion } from "motion/react";
import { useReducedMotionSpring } from "../../lib/motion-physics";
import { cn } from "./cn";

export interface CardProps extends Omit<HTMLAttributes<HTMLElement>, "title"> {
  title?: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  padding?: "none" | "sm" | "md" | "lg";
  interactive?: boolean;
  ref?: Ref<HTMLElement>;
}

const PADDING_CLASSES: Record<NonNullable<CardProps["padding"]>, string> = {
  none: "",
  sm: "p-3.5",
  md: "p-5",
  lg: "p-6",
};

export function Card({
  title,
  description,
  actions,
  padding = "md",
  interactive = false,
  className,
  children,
  ref,
  ...rest
}: CardProps) {
  const { reduced, snappy } = useReducedMotionSpring();
  const hasHeader = title !== undefined || description !== undefined || actions !== undefined;

  const content = (
    <>
      {hasHeader && (
        <div
          className={cn(
            "flex items-center justify-between gap-3 border-b border-[var(--divider)]",
            padding === "none" ? "px-5 py-4" : padding === "sm" ? "px-3.5 py-3" : "px-5 py-4",
          )}
        >
          <div className="min-w-0">
            {title !== undefined && <h2 className="text-[15px] font-semibold text-[var(--text)]">{title}</h2>}
            {description !== undefined && <p className="mt-0.5 text-[12.5px] text-[var(--text-2)]">{description}</p>}
          </div>
          {actions !== undefined && <div className="flex shrink-0 items-center gap-2">{actions}</div>}
        </div>
      )}
      {hasHeader ? <div className={PADDING_CLASSES[padding]}>{children}</div> : children}
    </>
  );

  const baseClass = cn(
    "bg-[var(--surface-2)] border border-[var(--border)] rounded-[10px] text-[var(--text)] transition-colors duration-150",
    interactive && "hover:border-[var(--border-strong)]",
    !hasHeader && PADDING_CLASSES[padding],
    className,
  );

  if (interactive) {
    return (
      <motion.section
        ref={ref}
        whileHover={reduced ? undefined : { y: -1.5 }}
        transition={snappy}
        className={baseClass}
        {...(rest as Record<string, unknown>)}
      >
        {content}
      </motion.section>
    );
  }

  return (
    <section ref={ref} className={baseClass} {...rest}>
      {content}
    </section>
  );
}

export function CardHeader({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cn("flex items-center justify-between gap-3 px-5 py-4 border-b border-[var(--divider)]", className)}
      {...rest}
    />
  );
}

export function CardTitle({ className, ...rest }: HTMLAttributes<HTMLHeadingElement>) {
  return <h2 className={cn("text-[15px] font-semibold text-[var(--text)]", className)} {...rest} />;
}

export function CardDescription({ className, ...rest }: HTMLAttributes<HTMLParagraphElement>) {
  return <p className={cn("text-[12.5px] text-[var(--text-2)]", className)} {...rest} />;
}

export function CardContent({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return <div className={cn("p-5", className)} {...rest} />;
}

export function CardFooter({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cn("flex items-center justify-end gap-2 px-5 py-3.5 border-t border-[var(--divider)]", className)}
      {...rest}
    />
  );
}
