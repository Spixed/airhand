import { createContext, useContext, useEffect, useLayoutEffect, useRef, type ReactNode } from "react";
import { motion } from "motion/react";
import type { ToolbarEdge } from "../lib/api";
import {
  popoverMotionForDirection,
  useReducedMotionSpring,
  type PopoverDirection,
} from "../lib/motion-physics";
import { cn } from "../components/ui/cn";

/** 弹出层与视口四边至少留这么多间距 */
const EDGE_MARGIN = 8;
const POPOVER_GAP = 10;

export type PopoverPlacement = "bottom-right" | "bottom-left" | "top-left" | "top-right";

const PopoverDockContext = createContext<ToolbarEdge | null>(null);

export function PopoverDockProvider({ dock, children }: { dock: ToolbarEdge; children: ReactNode }) {
  return <PopoverDockContext.Provider value={dock}>{children}</PopoverDockContext.Provider>;
}

/**
 * 弹出层（工具栏菜单、画质面板、主菜单）：点击外面或按 Esc 时关闭。
 *
 * 放在 `.menu-anchor` 里，和打开它的按钮在一起：点那个按钮不算"点击外面"，
 * 由按钮自己切换开 / 关（否则这里先关掉，按钮的 click 又把它打开）。
 *
 * 使用 `SPRING_MORPH` 弹簧按指向触发源的 `transformOrigin` 生长弹出，
 * 并在 `useLayoutEffect` 中将坐标严格夹紧在 `[8px, innerWidth - 8px]` × `[8px, innerHeight - 8px]`。
 */
export function Popover({
  className,
  placement = "bottom-right",
  dock: dockProp,
  onClose,
  children,
}: {
  className: string;
  placement?: PopoverPlacement;
  dock?: ToolbarEdge;
  onClose: () => void;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const ctxDock = useContext(PopoverDockContext);
  const { reduced, morph } = useReducedMotionSpring();
  const dock: ToolbarEdge = dockProp ?? ctxDock ?? "top";
  const opensUp = dock === "bottom" || placement === "top-left" || placement === "top-right";
  const opensRight = dock === "left";
  const opensLeft = dock === "right";
  const alignLeft = placement === "bottom-left" || placement === "top-left";

  const direction: PopoverDirection = opensRight
    ? "right"
    : opensLeft
      ? "left"
      : opensUp
        ? "top"
        : "bottom";
  const pm = popoverMotionForDirection(direction, alignLeft);

  useEffect(() => {
    const close = (e: PointerEvent) => {
      const anchor = ref.current?.parentElement;
      if (anchor && !anchor.contains(e.target as Node)) onClose();
    };
    const esc = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    // 推迟到下一轮再开始监听：打开弹出层的那次点击不算"点击外面"
    const timer = window.setTimeout(() => window.addEventListener("pointerdown", close), 0);
    window.addEventListener("keydown", esc);
    return () => {
      clearTimeout(timer);
      window.removeEventListener("pointerdown", close);
      window.removeEventListener("keydown", esc);
    };
  }, [onClose]);

  useLayoutEffect(() => {
    const el = ref.current;
    const anchor = el?.parentElement;
    if (!el || !anchor) return;

    const fit = () => {
      const anchorRect = anchor.getBoundingClientRect();
      const domDockBottom = Boolean(el.closest(".dock-bottom"));
      const domDockLeft = Boolean(el.closest(".dock-left"));
      const domDockRight = Boolean(el.closest(".dock-right"));
      const sideRight = opensRight || domDockLeft;
      const sideLeft = opensLeft || domDockRight;
      const up = !sideRight && !sideLeft && (opensUp || domDockBottom);

      if (sideRight || sideLeft) {
        el.style.setProperty("--pop-max-h", `${Math.max(160, window.innerHeight - EDGE_MARGIN * 2)}px`);
      } else if (up) {
        el.style.setProperty("--pop-max-h", `${Math.max(160, anchorRect.top - POPOVER_GAP - EDGE_MARGIN)}px`);
      } else {
        el.style.setProperty(
          "--pop-max-h",
          `${Math.max(160, window.innerHeight - anchorRect.bottom - POPOVER_GAP - EDGE_MARGIN)}px`,
        );
      }

      const w = el.offsetWidth;
      const h = el.offsetHeight;
      if (w <= 0 || h <= 0) return;

      const effectiveAlignLeft = alignLeft || el.classList.contains("left");
      let targetLeft: number;
      let targetTop: number;

      if (sideRight) {
        targetLeft = anchorRect.right + POPOVER_GAP;
        targetTop = anchorRect.top;
      } else if (sideLeft) {
        targetLeft = anchorRect.left - POPOVER_GAP - w;
        targetTop = anchorRect.top;
      } else if (up) {
        targetLeft = effectiveAlignLeft ? anchorRect.left : anchorRect.right - w;
        targetTop = anchorRect.top - POPOVER_GAP - h;
      } else {
        targetLeft = effectiveAlignLeft ? anchorRect.left : anchorRect.right - w;
        targetTop = anchorRect.bottom + POPOVER_GAP;
      }

      const maxLeft = Math.max(EDGE_MARGIN, window.innerWidth - EDGE_MARGIN - w);
      const maxTop = Math.max(EDGE_MARGIN, window.innerHeight - EDGE_MARGIN - h);
      const clampedLeft = Math.max(EDGE_MARGIN, Math.min(maxLeft, targetLeft));
      const clampedTop = Math.max(EDGE_MARGIN, Math.min(maxTop, targetTop));

      el.style.left = `${Math.round(clampedLeft - anchorRect.left)}px`;
      el.style.right = "auto";
      el.style.top = `${Math.round(clampedTop - anchorRect.top)}px`;
      el.style.bottom = "auto";
    };

    fit();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(fit) : null;
    ro?.observe(el);
    ro?.observe(anchor);
    window.addEventListener("resize", fit);
    return () => {
      ro?.disconnect();
      window.removeEventListener("resize", fit);
    };
  }, [alignLeft, opensLeft, opensRight, opensUp]);

  return (
    // 标签栏整个是窗口的拖动区域：弹出层里的空白处不能拖动窗口
    <motion.div
      ref={ref}
      initial={reduced ? { opacity: 0 } : pm.initial}
      animate={pm.animate}
      exit={reduced ? { opacity: 0 } : pm.exit}
      transition={morph}
      style={{ transformOrigin: pm.transformOrigin }}
      className={cn(
        "popover max-w-[calc(100vw-16px)] max-h-[calc(100vh-16px)] bg-[var(--surface-3)] border border-[var(--border)] text-[var(--text)]",
        opensUp && "top",
        alignLeft && "left",
        opensRight && "side-right",
        opensLeft && "side-left",
        className,
      )}
      data-tauri-drag-region="false"
    >
      {children}
    </motion.div>
  );
}
