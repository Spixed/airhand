import type { InputHTMLAttributes, Ref, TextareaHTMLAttributes } from "react";
import { cn } from "./cn";

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  invalid?: boolean;
  mono?: boolean;
  ref?: Ref<HTMLInputElement>;
}

export interface TextareaProps extends TextareaHTMLAttributes<HTMLTextAreaElement> {
  invalid?: boolean;
  mono?: boolean;
  ref?: Ref<HTMLTextAreaElement>;
}

const BASE_INPUT_CLASSES =
  "w-full rounded-[8px] border border-[var(--border)] bg-[var(--input-bg)] text-[var(--text)] placeholder:text-[var(--text-3)] outline-none transition-colors duration-150 select-text focus:border-[var(--text-2)] disabled:opacity-55 disabled:cursor-not-allowed";

export function Input({ invalid = false, mono = false, className, ref, ...rest }: InputProps) {
  return (
    <input
      ref={ref}
      className={cn(
        BASE_INPUT_CLASSES,
        "h-9 px-3 text-[13.5px]",
        mono && "font-mono text-[12.5px] tabular-nums",
        invalid && "border-[var(--danger)] focus:border-[var(--danger)]",
        className,
      )}
      {...rest}
    />
  );
}

export function Textarea({ invalid = false, mono = false, className, ref, ...rest }: TextareaProps) {
  return (
    <textarea
      ref={ref}
      className={cn(
        BASE_INPUT_CLASSES,
        "px-3 py-2 text-[13px] leading-relaxed resize-none",
        mono && "font-mono text-[12px] tabular-nums",
        invalid && "border-[var(--danger)] focus:border-[var(--danger)]",
        className,
      )}
      {...rest}
    />
  );
}
