import { useEffect, useState } from "react";
import { Switch as BaseSwitch } from "@base-ui/react/switch";
import { motion } from "motion/react";
import { useReducedMotionSpring } from "../../lib/motion-physics";
import { cn } from "./cn";

export interface SwitchProps {
  checked?: boolean;
  defaultChecked?: boolean;
  onCheckedChange?: (checked: boolean) => void;
  disabled?: boolean;
  readOnly?: boolean;
  id?: string;
  name?: string;
  ariaLabel?: string;
  ariaLabelledBy?: string;
  className?: string;
}

export function Switch({
  checked,
  defaultChecked,
  onCheckedChange,
  disabled = false,
  readOnly = false,
  id,
  name,
  ariaLabel,
  ariaLabelledBy,
  className,
}: SwitchProps) {
  const { reduced, snappy } = useReducedMotionSpring();
  const [uncontrolledChecked, setUncontrolledChecked] = useState(Boolean(defaultChecked));
  const [pressed, setPressed] = useState(false);

  const isControlled = checked !== undefined;
  const isChecked = isControlled ? Boolean(checked) : uncontrolledChecked;

  useEffect(() => {
    if (!pressed) return;
    const release = () => setPressed(false);
    window.addEventListener("pointerup", release);
    window.addEventListener("pointercancel", release);
    return () => {
      window.removeEventListener("pointerup", release);
      window.removeEventListener("pointercancel", release);
    };
  }, [pressed]);

  // 保持 38×22px 底座内 top:3px 严格居中；按住时圆点横向拉长至 21px 并贴紧对应侧 3px 边距
  const stretched = pressed && !reduced && !disabled && !readOnly;
  const thumbWidth = stretched ? 21 : 16;
  const thumbX = isChecked ? (stretched ? 11 : 16) : 0;

  return (
    <BaseSwitch.Root
      id={id}
      name={name}
      checked={checked}
      defaultChecked={defaultChecked}
      disabled={disabled}
      readOnly={readOnly}
      aria-label={ariaLabel}
      aria-labelledby={ariaLabelledBy}
      onPointerDown={() => {
        if (!disabled && !readOnly) setPressed(true);
      }}
      onCheckedChange={(next) => {
        if (!isControlled) setUncontrolledChecked(next);
        onCheckedChange?.(next);
      }}
      style={{
        position: "relative",
        width: 38,
        height: 22,
        padding: 0,
        border: 0,
        lineHeight: 0,
        boxSizing: "border-box",
      }}
      className={cn(
        "relative inline-block h-[22px] w-[38px] shrink-0 cursor-pointer rounded-full p-0 border-0 leading-none align-middle",
        "bg-[var(--border-strong)] transition-colors duration-150",
        "data-[checked]:bg-[var(--emerald)]",
        "data-[disabled]:cursor-not-allowed data-[disabled]:opacity-45",
        "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-1",
        className,
      )}
    >
      <BaseSwitch.Thumb
        style={{
          position: "absolute",
          inset: 0,
          pointerEvents: "none",
        }}
      >
        <motion.span
          initial={false}
          animate={{ x: thumbX, width: thumbWidth }}
          transition={snappy}
          style={{
            position: "absolute",
            top: 3,
            left: 3,
            height: 16,
            margin: 0,
            padding: 0,
          }}
          className="pointer-events-none block rounded-full bg-white shadow-[0_1px_2px_rgba(0,0,0,0.25)]"
        />
      </BaseSwitch.Thumb>
    </BaseSwitch.Root>
  );
}
