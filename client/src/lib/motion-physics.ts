import { useSyncExternalStore } from "react";
import type { Transition } from "motion/react";

/**
 * 全站 Liquid 物理弹簧预设（适度欠阻尼，纯 GPU 合成属性 transform / opacity，零空闲 rAF）。
 *
 * - SPRING_SNAPPY: Switch 拉长拖拽、Slider 抬起、图标形变
 * - SPRING_GLIDE: 侧边栏高亮条、SegmentedControl 滑块、SettingsView 吸顶 Tab 下划线（轻盈弹性且不弹飞出界）
 * - SPRING_MORPH: Popover / Select / Modal 从触发源弹性生长与收回、主视图切换、卡片形变
 * - SPRING_SETTLE: 通用拖拽松手落位
 * - SPRING_TOOLBAR: 悬浮工具栏形变/吸附（收紧阻尼，干脆落位防晃眼）
 * - SPRING_TELEMETRY: 遥测牌堆推牌/归位（收紧阻尼，久看不累眼）
 * - SPRING_REDUCED: prefers-reduced-motion: reduce 时的无过冲高阻尼降级过渡
 */
export const SPRING_SNAPPY: Transition = {
  type: "spring",
  stiffness: 480,
  damping: 28,
  mass: 0.78,
};

export const SPRING_GLIDE: Transition = {
  type: "spring",
  stiffness: 420,
  damping: 29,
  mass: 0.85,
};

export const SPRING_MORPH: Transition = {
  type: "spring",
  stiffness: 360,
  damping: 22,
  mass: 0.9,
};

export const SPRING_SETTLE: Transition = {
  type: "spring",
  stiffness: 280,
  damping: 20,
  mass: 1.0,
};

export const SPRING_TOOLBAR: Transition = {
  type: "spring",
  stiffness: 380,
  damping: 31,
  mass: 0.88,
};

export const SPRING_TELEMETRY: Transition = {
  type: "spring",
  stiffness: 360,
  damping: 30,
  mass: 0.85,
};

export const SPRING_REDUCED: Transition = {
  type: "spring",
  stiffness: 500,
  damping: 50,
  mass: 1.0,
};

/**
 * 侧边栏高亮指示器非线性上凸阻尼映射：
 * - 近距离切换（steps = 1）使用轻快阻尼（stiffness: 380, damping: 23）呈现微过冲；
 * - 跨多格跳转（如直达底部「设置」）按 sqrt(steps) 上凸递增至 31，防止高亮框弹飞出窗口边缘。
 */
export function sidebarGlideTransition(steps: number, reduced = false): Transition {
  if (reduced) return SPRING_REDUCED;
  const clamped = Math.max(1, Math.min(3, Math.abs(steps)));
  const norm = Math.min(1, Math.max(0, (Math.sqrt(clamped) - 1) / (Math.sqrt(3) - 1)));
  const damping = Math.round((23 + norm * 8) * 10) / 10;
  return {
    type: "spring",
    stiffness: 380,
    damping,
    mass: 0.85,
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
