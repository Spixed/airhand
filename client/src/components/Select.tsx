import { useCallback, useState } from "react";
import { IconCheck, IconChevron } from "./Icons";
import { Popover } from "./Popover";

export interface SelectOption<T extends string> {
  value: T;
  label: string;
}

/**
 * 自定义下拉选择框：复用 `.popover` 样式，浅色/深灰自适应，支持选中高亮、对勾、外部点击与 Esc 关闭。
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
  const close = useCallback(() => setOpen(false), []);
  const current = options.find((o) => o.value === value) ?? options[0];

  return (
    <div className={`menu-anchor select-wrap ${className}`}>
      <button
        type="button"
        className={`select-trigger ${open ? "open" : ""}`}
        disabled={disabled}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label={ariaLabel}
        onClick={() => setOpen((v) => !v)}
      >
        <span className="ellipsis">{current?.label ?? value}</span>
        <IconChevron size={14} className="select-chevron" />
      </button>
      {open && (
        <Popover
          className={`dropdown select-popover ${align === "left" ? "left" : ""}`}
          onClose={close}
        >
          <div role="listbox" aria-label={ariaLabel}>
            {options.map((opt) => {
              const selected = opt.value === value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  role="option"
                  aria-selected={selected}
                  className={`dd-item select-option ${selected ? "active" : ""}`}
                  onClick={() => {
                    close();
                    if (opt.value !== value) onChange(opt.value);
                  }}
                >
                  <span className="ellipsis">{opt.label}</span>
                  {selected && <IconCheck size={14} className="select-check" />}
                </button>
              );
            })}
          </div>
        </Popover>
      )}
    </div>
  );
}
