import { useSyncExternalStore } from "react";
import type { Transition } from "motion/react";

/**
 * 全站 Liquid 物理弹簧预设（Apple visualDuration + bounce 黄金区间，纯 GPU 合成属性 transform / opacity，零空闲 rAF）。
 *
 * - SPRING_SNAPPY: 开关、按钮、滑块微反馈
 * - SPRING_GLIDE: 侧边栏上三项、SegmentedControl、Tab 下划线
 * - SPRING_MORPH: Popover / Select / Modal / 浮窗
 * - SPRING_SETTLE: 悬浮工具栏吸附、遥测推牌（克制耐看、久看不累眼）
 * - SPRING_TOOLBAR / SPRING_TELEMETRY: 对齐 SPRING_SETTLE
 * - SPRING_REDUCED: prefers-reduced-motion: reduce 时的无过冲降级过渡
 */
export const SPRING_SNAPPY: Transition = {
  type: "spring",
  visualDuration: 0.16,
  bounce: 0.14,
};

export const SPRING_GLIDE: Transition = {
  type: "spring",
  visualDuration: 0.22,
  bounce: 0.16,
};

export const SPRING_MORPH: Transition = {
  type: "spring",
  visualDuration: 0.26,
  bounce: 0.14,
};

export const SPRING_SETTLE: Transition = {
  type: "spring",
  visualDuration: 0.28,
  bounce: 0.06,
};

export const SPRING_TOOLBAR: Transition = {
  type: "spring",
  visualDuration: 0.28,
  bounce: 0.16,
};

export const SPRING_TELEMETRY: Transition = SPRING_SETTLE;

export const SPRING_REDUCED: Transition = {
  type: "spring",
  stiffness: 500,
  damping: 50,
  mass: 1.0,
};

/**
 * 侧边栏高亮指示器分段弹性映射：
 * - 上三项（assist / devices / paired）互切：{ visualDuration: 0.18, bounce: 0.24 }，清脆灵动；
 * - 只要起点或终点包含 "settings"（跨底部大留白区）：{ visualDuration: 0.20, bounce: 0.14 }，提速干脆且不飞出窗口。
 */
export function sidebarGlideTransition(fromNav: string, toNav: string, reduced = false): Transition {
  if (reduced) return SPRING_REDUCED;
  if (fromNav === "settings" || toNav === "settings") {
    return {
      type: "spring",
      visualDuration: 0.2,
      bounce: 0.14,
    };
  }
  return {
    type: "spring",
    visualDuration: 0.18,
    bounce: 0.24,
  };
}

export const TAP_SPRING = { scale: 0.94 } as const;

export const BACKDROP_MOTION = {
  initial: { opacity: 0 },
  animate: { opacity: 1 },
  exit: { opacity: 0 },
} as const;

export const MODAL_MOTION = {
  initial: { opacity: 0, scale: 0.88, y: 10 },
  animate: { opacity: 1, scale: 1, y: 0 },
  exit: { opacity: 0, scale: 0.9, y: 6 },
} as const;

export const POPOVER_MOTION = {
  initial: { opacity: 0, scale: 0.88 },
  animate: { opacity: 1, scale: 1 },
  exit: { opacity: 0, scale: 0.9 },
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

  const exitOffset =
    direction === "left"
      ? { x: 4, y: 0 }
      : direction === "right"
        ? { x: -4, y: 0 }
        : direction === "top"
          ? { x: 0, y: 4 }
          : { x: 0, y: -4 };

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
    initial: { opacity: 0, scale: 0.88, ...offset },
    animate: { opacity: 1, scale: 1, x: 0, y: 0 },
    exit: { opacity: 0, scale: 0.9, ...exitOffset },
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
  glide: Transition;
  morph: Transition;
  settle: Transition;
  toolbar: Transition;
  telemetry: Transition;
}

export function useReducedMotionSpring(): ReducedMotionSprings {
  const reduced = useSyncExternalStore(
    subscribeReducedMotion,
    prefersReducedMotion,
    () => false,
  );
  return reduced
    ? {
        reduced: true,
        snappy: SPRING_REDUCED,
        glide: SPRING_REDUCED,
        morph: SPRING_REDUCED,
        settle: SPRING_REDUCED,
        toolbar: SPRING_REDUCED,
        telemetry: SPRING_REDUCED,
      }
    : {
        reduced: false,
        snappy: SPRING_SNAPPY,
        glide: SPRING_GLIDE,
        morph: SPRING_MORPH,
        settle: SPRING_SETTLE,
        toolbar: SPRING_TOOLBAR,
        telemetry: SPRING_TELEMETRY,
      };
}
