import { useSyncExternalStore } from "react";
import type { Transition } from "motion/react";

/**
 * 全站 Liquid Glass 物理弹簧预设（纯 GPU 合成属性 transform / opacity，无空闲 rAF）。
 *
 * - SPRING_SNAPPY: 按钮按压回弹、Switch 滑块、SegmentedControl / Sidebar 指示条、图标形变
 * - SPRING_MORPH: Popover / Select / Modal 从触发源生长弹出与收回、主视图切换、卡片形变
 * - SPRING_SETTLE: 拖拽松手吸附落位、牌堆洗牌归位
 * - SPRING_REDUCED: prefers-reduced-motion: reduce 时的无过冲高阻尼降级过渡
 */
export const SPRING_SNAPPY: Transition = {
  type: "spring",
  stiffness: 420,
  damping: 30,
  mass: 0.8,
};

export const SPRING_MORPH: Transition = {
  type: "spring",
  stiffness: 320,
  damping: 26,
  mass: 0.95,
};

export const SPRING_SETTLE: Transition = {
  type: "spring",
  stiffness: 240,
  damping: 22,
  mass: 1.0,
};

export const SPRING_REDUCED: Transition = {
  type: "spring",
  stiffness: 480,
  damping: 48,
  mass: 1.0,
};

export const TAP_SPRING = { scale: 0.96 } as const;

export const BACKDROP_MOTION = {
  initial: { opacity: 0 },
  animate: { opacity: 1 },
  exit: { opacity: 0 },
} as const;

export const MODAL_MOTION = {
  initial: { opacity: 0, scale: 0.94, y: 8 },
  animate: { opacity: 1, scale: 1, y: 0 },
  exit: { opacity: 0, scale: 0.94, y: 8 },
} as const;

export const VIEW_SWITCH_MOTION = {
  initial: { opacity: 0, y: 6 },
  animate: { opacity: 1, y: 0 },
} as const;

export const ICON_MORPH_MOTION = {
  initial: { opacity: 0, scale: 0.6, rotate: -15 },
  animate: { opacity: 1, scale: 1, rotate: 0 },
  exit: { opacity: 0, scale: 0.6, rotate: 15 },
} as const;

export type PopoverDirection = "top" | "bottom" | "left" | "right";

export function popoverMotionForDirection(
  direction: PopoverDirection,
  alignLeft = false,
): {
  initial: { opacity: number; scale: number; x: number; y: number };
  animate: { opacity: number; scale: number; x: number; y: number };
  exit: { opacity: number; scale: number; x: number; y: number };
  transformOrigin: string;
} {
  const offset =
    direction === "left"
      ? { x: 6, y: 0 }
      : direction === "right"
        ? { x: -6, y: 0 }
        : direction === "top"
          ? { x: 0, y: 6 }
          : { x: 0, y: -6 };

  const transformOrigin =
    direction === "right"
      ? "left top"
      : direction === "left"
        ? "right top"
        : direction === "top"
          ? alignLeft
            ? "left bottom"
            : "right bottom"
          : alignLeft
            ? "left top"
            : "right top";

  return {
    initial: { opacity: 0, scale: 0.94, ...offset },
    animate: { opacity: 1, scale: 1, x: 0, y: 0 },
    exit: { opacity: 0, scale: 0.94, ...offset },
    transformOrigin,
  };
}

export function prefersReducedMotion(): boolean {
  try {
    return Boolean(globalThis.matchMedia?.("(prefers-reduced-motion: reduce)").matches);
  } catch {
    return false;
  }
}

const REDUCED_QUERY = "(prefers-reduced-motion: reduce)";

function subscribeReducedMotion(cb: () => void): () => void {
  const mq = globalThis.matchMedia?.(REDUCED_QUERY);
  if (!mq) return () => {};
  mq.addEventListener("change", cb);
  return () => mq.removeEventListener("change", cb);
}

export interface ReducedMotionSprings {
  reduced: boolean;
  snappy: Transition;
  morph: Transition;
  settle: Transition;
}

export function useReducedMotionSpring(): ReducedMotionSprings {
  const reduced = useSyncExternalStore(
    subscribeReducedMotion,
    prefersReducedMotion,
    () => false,
  );
  return reduced
    ? { reduced: true, snappy: SPRING_REDUCED, morph: SPRING_REDUCED, settle: SPRING_REDUCED }
    : { reduced: false, snappy: SPRING_SNAPPY, morph: SPRING_MORPH, settle: SPRING_SETTLE };
}
