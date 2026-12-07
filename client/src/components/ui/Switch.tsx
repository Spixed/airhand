import { useRef, useState } from "react";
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

const TRACK_TRAVEL_PX = 16;
const DRAG_THRESHOLD_PX = 3;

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
  const [dragOffsetX, setDragOffsetX] = useState<number | null>(null);

  const dragRef = useRef<{
    startX: number;
    startChecked: boolean;
    moved: boolean;
    rawX: number;
  } | null>(null);
  const suppressNextClickRef = useRef(false);

  const isControlled = checked !== undefined;
  const isChecked = isControlled ? Boolean(checked) : uncontrolledChecked;

  const commitChecked = (next: boolean) => {
    if (!isControlled) setUncontrolledChecked(next);
    onCheckedChange?.(next);
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLSpanElement>) => {
    if (disabled || readOnly || e.button !== 0) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    const startX = isChecked ? TRACK_TRAVEL_PX : 0;
    dragRef.current = {
      startX: e.clientX,
      startChecked: isChecked,
      moved: false,
      rawX: startX,
    };
    setPressed(true);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLSpanElement>) => {
    const d = dragRef.current;
    if (!d) return;
    const dx = e.clientX - d.startX;
    if (!d.moved && Math.abs(dx) >= DRAG_THRESHOLD_PX) {
      d.moved = true;
      suppressNextClickRef.current = true;
    }
    if (!d.moved) return;

    const base = d.startChecked ? TRACK_TRAVEL_PX : 0;
    const raw = base + dx;
    d.rawX = raw;

    // 超出两端施加 25% 橡皮筋阻力
    const rubber =
      raw < 0
        ? Math.max(-4, raw * 0.25)
        : raw > TRACK_TRAVEL_PX
          ? TRACK_TRAVEL_PX + Math.min(4, (raw - TRACK_TRAVEL_PX) * 0.25)
          : raw;
    setDragOffsetX(rubber);
  };

  const finishPointer = (e: React.PointerEvent<HTMLSpanElement>, cancelled = false) => {
    const d = dragRef.current;
    if (!d) return;
    dragRef.current = null;
    if (e.currentTarget.hasPointerCapture?.(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }

    if (d.moved && !cancelled) {
      const next = d.rawX >= TRACK_TRAVEL_PX / 2;
      if (next !== d.startChecked) {
        commitChecked(next);
      }
      window.setTimeout(() => {
        suppressNextClickRef.current = false;
      }, 0);
    } else {
      suppressNextClickRef.current = false;
    }

    setDragOffsetX(null);
    setPressed(false);
  };

  // 保持 38×22px 底座内 top:3px 严格居中；按住/拖拽时圆点拉长至 21px
  const stretched = pressed && !reduced && !disabled && !readOnly;
  const thumbWidth = stretched ? 21 : 16;

  let thumbX: number;
  if (dragOffsetX !== null) {
    // 0..16px 跟手映射至 0..11px（21px 胶囊在两端均保持 3px 边距），超出部分保留橡皮筋偏移
    if (dragOffsetX < 0) {
      thumbX = dragOffsetX;
    } else if (dragOffsetX > TRACK_TRAVEL_PX) {
      thumbX = 11 + (dragOffsetX - TRACK_TRAVEL_PX);
    } else {
      thumbX = (dragOffsetX / TRACK_TRAVEL_PX) * (stretched ? 11 : TRACK_TRAVEL_PX);
    }
  } else {
    thumbX = isChecked ? (stretched ? 11 : TRACK_TRAVEL_PX) : 0;
  }

  const previewChecked = dragOffsetX !== null ? dragOffsetX >= TRACK_TRAVEL_PX / 2 : isChecked;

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
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={(e) => finishPointer(e, false)}
      onPointerCancel={(e) => finishPointer(e, true)}
      onClickCapture={(e) => {
        if (suppressNextClickRef.current) {
          suppressNextClickRef.current = false;
          e.preventDefault();
          e.stopPropagation();
        }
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
        "relative inline-block h-[22px] w-[38px] shrink-0 cursor-pointer rounded-full p-0 border-0 leading-none align-middle touch-none",
        "transition-colors duration-150",
        previewChecked ? "bg-[var(--emerald)]" : "bg-[var(--border-strong)]",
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
          transition={
            dragOffsetX !== null && !reduced
              ? { x: { duration: 0 }, width: snappy }
              : snappy
          }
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
