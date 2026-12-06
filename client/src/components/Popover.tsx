import { createContext, useContext, useEffect, useLayoutEffect, useRef, type ReactNode } from "react";
import { motion } from "motion/react";
import type { ToolbarDock } from "../lib/api";
import { cn } from "../components/ui/cn";

/** 弹出层与窗口边缘至少留这么多间距 */
const EDGE_MARGIN = 12;

export type PopoverPlacement = "bottom-right" | "bottom-left" | "top-left" | "top-right";

const PopoverDockContext = createContext<ToolbarDock | null>(null);

export function PopoverDockProvider({ dock, children }: { dock: ToolbarDock; children: ReactNode }) {
  return <PopoverDockContext.Provider value={dock}>{children}</PopoverDockContext.Provider>;
}

/**
 * 弹出层（工具栏菜单、画质面板、主菜单）：点击外面或按 Esc 时关闭。
 *
 * 放在 `.menu-anchor` 里，和打开它的按钮在一起：点那个按钮不算"点击外面"，
 * 由按钮自己切换开 / 关（否则这里先关掉，按钮的 click 又把它打开）。
 *
 * 根据工具栏当前停靠方向（top / bottom / left / right）自动朝画面内侧弹出并做窗口边界夹紧，
 * 剩余可用高度写入 CSS 变量 `--pop-max-h`。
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
  dock?: ToolbarDock;
  onClose: () => void;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const ctxDock = useContext(PopoverDockContext);
  const dock: ToolbarDock = dockProp ?? ctxDock ?? "top";
  const opensUp = dock === "bottom" || placement === "top-left" || placement === "top-right";
  const opensRight = dock === "left";
  const opensLeft = dock === "right";
  const alignLeft = placement === "bottom-left" || placement === "top-left";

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
      el.style.marginTop = "";
      el.style.marginLeft = "";

      const domDockBottom = Boolean(el.closest(".dock-bottom"));
      const domDockLeft = Boolean(el.closest(".dock-left"));
      const domDockRight = Boolean(el.closest(".dock-right"));
      const sideMode = opensRight || opensLeft || domDockLeft || domDockRight;

      if (sideMode) {
        el.style.setProperty("--pop-max-h", `${Math.max(160, window.innerHeight - EDGE_MARGIN * 2)}px`);
        const rect = el.getBoundingClientRect();
        if (rect.bottom > window.innerHeight - EDGE_MARGIN) {
          const shiftY = Math.max(EDGE_MARGIN - rect.top, window.innerHeight - EDGE_MARGIN - rect.bottom);
          el.style.marginTop = `${Math.round(shiftY)}px`;
        } else if (rect.top < EDGE_MARGIN) {
          el.style.marginTop = `${Math.round(EDGE_MARGIN - rect.top)}px`;
        }
        const rectAfterY = el.getBoundingClientRect();
        if (rectAfterY.right > window.innerWidth - 8) {
          el.style.marginLeft = `${Math.round(window.innerWidth - 8 - rectAfterY.right)}px`;
        } else if (rectAfterY.left < 8) {
          el.style.marginLeft = `${Math.round(8 - rectAfterY.left)}px`;
        }
        return;
      }

      if (domDockBottom || opensUp) {
        const anchorTop = anchor.getBoundingClientRect().top;
        el.style.setProperty("--pop-max-h", `${Math.max(160, anchorTop - EDGE_MARGIN)}px`);
      } else {
        const top = anchor.getBoundingClientRect().top + el.offsetTop;
        el.style.setProperty("--pop-max-h", `${Math.max(160, window.innerHeight - top - EDGE_MARGIN)}px`);
      }

      const rect = el.getBoundingClientRect();
      if (rect.left < 8) {
        el.style.marginLeft = `${Math.round(8 - rect.left)}px`;
      } else if (rect.right > window.innerWidth - 8) {
        el.style.marginLeft = `${Math.round(window.innerWidth - 8 - rect.right)}px`;
      }
    };

    fit();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(fit) : null;
    ro?.observe(el);
    window.addEventListener("resize", fit);
    return () => {
      ro?.disconnect();
      window.removeEventListener("resize", fit);
    };
  }, [opensUp, opensRight, opensLeft]);

  const initialOffset = opensRight
    ? { x: -4, y: 0 }
    : opensLeft
      ? { x: 4, y: 0 }
      : { x: 0, y: opensUp ? 4 : -4 };

  return (
    // 标签栏整个是窗口的拖动区域：弹出层里的空白处不能拖动窗口
    <motion.div
      ref={ref}
      initial={{ opacity: 0, scale: 0.97, ...initialOffset }}
      animate={{ opacity: 1, scale: 1, x: 0, y: 0 }}
      transition={{ duration: 0.14, ease: "easeOut" }}
      className={cn(
        "popover bg-[var(--surface-3)] border border-[var(--border)] text-[var(--text)]",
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
