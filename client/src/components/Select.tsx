import { useCallback, useRef, useState, type KeyboardEvent } from "react";
import { Check, ChevronDown } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { useReducedMotionSpring } from "../lib/motion-physics";
import { cn } from "./ui/cn";
import { Popover } from "./Popover";

export interface SelectOption<T extends string> {
  value: T;
  label: string;
}

/**
 * 自定义下拉选择框：L3 纯实色浮层、1px 细边框，支持 SPRING_MORPH 弹出、弹簧箭头旋转、键盘导航与外部点击关闭。
 */
export function Select<T extends string>({
  value,
  options,
  onChange,
  disabled = false,
  ariaLabel,
  className = "",
  align = "right",
}: {
  value: T;
  options: readonly SelectOption<T>[];
  onChange: (value: T) => void;
  disabled?: boolean;
  ariaLabel?: string;
  className?: string;
  align?: "left" | "right";
}) {
  const [open, setOpen] = useState(false);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const optionRefs = useRef<Array<HTMLButtonElement | null>>([]);
  const { snappy } = useReducedMotionSpring();
  const close = useCallback(() => setOpen(false), []);
  const current = options.find((o) => o.value === value) ?? options[0];

  const handleTriggerKeyDown = (e: KeyboardEvent<HTMLButtonElement>) => {
    if (disabled) return;
    if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      if (!open) {
        setOpen(true);
        requestAnimationFrame(() => {
          const idx = Math.max(0, options.findIndex((o) => o.value === value));
          optionRefs.current[idx]?.focus();
        });
      }
    }
  };

  const handleOptionKeyDown = (e: KeyboardEvent<HTMLButtonElement>, idx: number) => {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      const next = (idx + 1) % options.length;
      optionRefs.current[next]?.focus();
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      const prev = (idx - 1 + options.length) % options.length;
      optionRefs.current[prev]?.focus();
    } else if (e.key === "Home") {
      e.preventDefault();
      optionRefs.current[0]?.focus();
    } else if (e.key === "End") {
      e.preventDefault();
      optionRefs.current[options.length - 1]?.focus();
    } else if (e.key === "Escape") {
      e.preventDefault();
      close();
      triggerRef.current?.focus();
    }
  };

  return (
    <div className={cn("menu-anchor select-wrap", className)}>
      <button
        ref={triggerRef}
        type="button"
        className={cn("select-trigger", open && "open")}
        disabled={disabled}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label={ariaLabel}
        onKeyDown={handleTriggerKeyDown}
        onClick={() => setOpen((v) => !v)}
      >
        <span className="ellipsis">{current?.label ?? value}</span>
        <motion.span
          animate={{ rotate: open ? 180 : 0 }}
          transition={snappy}
          className="select-chevron inline-flex items-center justify-center"
          aria-hidden
        >
          <ChevronDown size={14} strokeWidth={1.5} />
        </motion.span>
      </button>
      <AnimatePresence>
        {open && (
          <Popover
            key="select-popover"
            placement={align === "left" ? "bottom-left" : "bottom-right"}
            className="dropdown select-popover"
            onClose={close}
          >
            <div role="listbox" aria-label={ariaLabel}>
              {options.map((opt, idx) => {
                const selected = opt.value === value;
                return (
                  <button
                    key={opt.value}
                    ref={(el) => {
                      optionRefs.current[idx] = el;
                    }}
                    type="button"
                    role="option"
                    aria-selected={selected}
                    className={cn("dd-item select-option", selected && "active")}
                    onKeyDown={(e) => handleOptionKeyDown(e, idx)}
                    onClick={() => {
                      close();
                      if (opt.value !== value) onChange(opt.value);
                    }}
                  >
                    <span className="ellipsis">{opt.label}</span>
                    {selected && <Check size={14} strokeWidth={1.5} className="select-check" aria-hidden />}
                  </button>
                );
              })}
            </div>
          </Popover>
        )}
      </AnimatePresence>
    </div>
  );
}
