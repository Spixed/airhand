import { Switch as BaseSwitch } from "@base-ui/react/switch";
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
      onCheckedChange={(next) => onCheckedChange?.(next)}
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
        "bg-[var(--border-strong)] transition-colors duration-150 ease-out",
        "data-[checked]:bg-[var(--emerald)]",
        "data-[disabled]:cursor-not-allowed data-[disabled]:opacity-45",
        "focus-visible:outline-2 focus-visible:outline-[var(--border-strong)] focus-visible:outline-offset-1",
        className,
      )}
    >
      <BaseSwitch.Thumb
        style={{
          position: "absolute",
          top: 3,
          left: 3,
          width: 16,
          height: 16,
          margin: 0,
          padding: 0,
        }}
        className={cn(
          "pointer-events-none block rounded-full bg-white shadow-[0_1px_2px_rgba(0,0,0,0.25)]",
          "transition-transform duration-150 ease-out",
          "data-[checked]:translate-x-[16px] data-[unchecked]:translate-x-0",
        )}
      />
    </BaseSwitch.Root>
  );
}
