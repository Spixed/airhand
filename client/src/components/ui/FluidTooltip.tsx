import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { createPortal } from "react-dom";
import { AnimatePresence, motion } from "motion/react";
import { useReducedMotionSpring } from "../../lib/motion-physics";
import { cn } from "./cn";

export type FluidTooltipPlacement = "bottom" | "top" | "left" | "right";

interface ActiveTarget {
  id: string;
  label: string;
  el: HTMLElement;
}

interface CapsuleCoords {
  x: number;
  y: number;
  width: number;
  height: number;
}

interface FluidTooltipContextValue {
  show: (id: string, label: string, el: HTMLElement) => void;
  hide: (id: string) => void;
  updateLabel: (id: string, label: string) => void;
}

const FluidTooltipContext = createContext<FluidTooltipContextValue | null>(null);

const LEAVE_DELAY_MS = 75;
const EDGE_MARGIN_PX = 8;
const GAP_PX = 10;

function clamp(value: number, min: number, max: number): number {
  if (max < min) return min;
  return Math.max(min, Math.min(max, value));
}

function computeCapsuleCoords(
  btnRect: DOMRect,
  width: number,
  height: number,
  placement: FluidTooltipPlacement,
): CapsuleCoords {
  const maxWidth = Math.max(40, window.innerWidth - EDGE_MARGIN_PX * 2);
  const clampedW = Math.min(width, maxWidth);
  const clampedH = Math.max(24, height);
  const maxX = window.innerWidth - EDGE_MARGIN_PX - clampedW;
  const maxY = window.innerHeight - EDGE_MARGIN_PX - clampedH;

  if (placement === "right") {
    return {
      x: clamp(Math.round(btnRect.right + GAP_PX), EDGE_MARGIN_PX, maxX),
      y: clamp(Math.round(btnRect.top + btnRect.height / 2 - clampedH / 2), EDGE_MARGIN_PX, maxY),
      width: clampedW,
      height: clampedH,
    };
  }
  if (placement === "left") {
    return {
      x: clamp(Math.round(btnRect.left - GAP_PX - clampedW), EDGE_MARGIN_PX, maxX),
      y: clamp(Math.round(btnRect.top + btnRect.height / 2 - clampedH / 2), EDGE_MARGIN_PX, maxY),
      width: clampedW,
      height: clampedH,
    };
  }
  if (placement === "top") {
    return {
      x: clamp(Math.round(btnRect.left + btnRect.width / 2 - clampedW / 2), EDGE_MARGIN_PX, maxX),
      y: clamp(Math.round(btnRect.top - GAP_PX - clampedH), EDGE_MARGIN_PX, maxY),
      width: clampedW,
      height: clampedH,
    };
  }
  return {
    x: clamp(Math.round(btnRect.left + btnRect.width / 2 - clampedW / 2), EDGE_MARGIN_PX, maxX),
    y: clamp(Math.round(btnRect.bottom + GAP_PX), EDGE_MARGIN_PX, maxY),
    width: clampedW,
    height: clampedH,
  };
}

export function FluidTooltipGroup({
  children,
  placement = "bottom",
  suppressed = false,
  className,
}: {
  children: ReactNode;
  placement?: FluidTooltipPlacement;
  suppressed?: boolean;
  className?: string;
}) {
  const isVertical = placement === "left" || placement === "right";
  const leaveTimerRef = useRef<number | undefined>(undefined);
  const labelMeasureRef = useRef<HTMLSpanElement | null>(null);

  const [target, setTarget] = useState<ActiveTarget | null>(null);
  const [visible, setVisible] = useState(false);
  const [instantMove, setInstantMove] = useState(true);
  const [coords, setCoords] = useState<CapsuleCoords>({ x: 0, y: 0, width: 64, height: 26 });

  const visibleRef = useRef(false);
  visibleRef.current = visible;
  const suppressedRef = useRef(suppressed);
  suppressedRef.current = suppressed;
  const { reduced, snappy } = useReducedMotionSpring();

  const measureAndSync = useCallback(() => {
    if (!target || !target.el.isConnected) return;
    const btnRect = target.el.getBoundingClientRect();
    if (btnRect.width === 0 && btnRect.height === 0) return;

    const labelEl = labelMeasureRef.current;
    const measuredW = labelEl ? Math.ceil(labelEl.offsetWidth) : Math.max(48, target.label.length * 10 + 20);
    const measuredH = labelEl ? Math.ceil(labelEl.offsetHeight) || 26 : 26;
    const next = computeCapsuleCoords(btnRect, Math.max(28, measuredW), measuredH, placement);

    setCoords((prev) =>
      prev.x === next.x && prev.y === next.y && prev.width === next.width && prev.height === next.height
        ? prev
        : next,
    );
  }, [placement, target]);

  useLayoutEffect(() => {
    if (!visible || !target) return;
    measureAndSync();
  }, [measureAndSync, target, visible]);

  useEffect(() => {
    if (!visible) return;
    const onViewportChange = () => measureAndSync();
    window.addEventListener("resize", onViewportChange);
    window.addEventListener("scroll", onViewportChange, true);
    return () => {
      window.removeEventListener("resize", onViewportChange);
      window.removeEventListener("scroll", onViewportChange, true);
    };
  }, [measureAndSync, visible]);

  useEffect(() => {
    return () => clearTimeout(leaveTimerRef.current);
  }, []);

  useEffect(() => {
    if (suppressed) {
      clearTimeout(leaveTimerRef.current);
      setVisible(false);
      setTarget(null);
    }
  }, [suppressed]);

  const show = useCallback((id: string, label: string, el: HTMLElement) => {
    if (suppressedRef.current || !label) return;
    clearTimeout(leaveTimerRef.current);

    const wasVisible = visibleRef.current;
    const initialW = Math.max(36, label.length * 9 + 22);
    const btnRect = el.getBoundingClientRect();
    if (btnRect.width > 0 || btnRect.height > 0) {
      const approx = computeCapsuleCoords(btnRect, initialW, 26, placement);
      setCoords(approx);
    }

    setInstantMove(!wasVisible || reduced);
    setTarget({ id, label, el });
    setVisible(true);
  }, [placement]);

  const hide = useCallback((id: string) => {
    clearTimeout(leaveTimerRef.current);
    leaveTimerRef.current = window.setTimeout(() => {
      setTarget((cur) => {
        if (cur && cur.id !== id) return cur;
        setVisible(false);
        return cur;
      });
    }, LEAVE_DELAY_MS);
  }, []);

  const updateLabel = useCallback((id: string, label: string) => {
    setTarget((cur) => (cur && cur.id === id && cur.label !== label ? { ...cur, label } : cur));
  }, []);

  const contextValue = useMemo(() => ({ show, hide, updateLabel }), [show, hide, updateLabel]);

  const portalNode =
    typeof document !== "undefined"
      ? createPortal(
          <motion.div
            role="tooltip"
            aria-hidden={!visible}
            initial={false}
            animate={{
              x: coords.x,
              y: coords.y,
              width: coords.width,
              opacity: visible ? 1 : 0,
              scale: visible ? 1 : 0.92,
            }}
            transition={
              reduced
                ? snappy
                : instantMove
                  ? {
                      x: { duration: 0 },
                      y: { duration: 0 },
                      width: { duration: 0 },
                      opacity: snappy,
                      scale: snappy,
                    }
                  : {
                      x: snappy,
                      y: snappy,
                      width: snappy,
                      opacity: snappy,
                      scale: snappy,
                    }
            }
            className={cn(
              "pointer-events-none fixed top-0 left-0 z-[9999] flex h-[26px] items-center justify-center overflow-hidden rounded-[7px] shadow-[0_6px_16px_rgba(0,0,0,0.22)]",
              "bg-[#18181b] text-white border border-transparent",
              "dark:bg-[#26262a] dark:text-[#f4f4f5] dark:border-[#3f3f46]",
            )}
          >
            {/* 实时精确测量当前文本宽度，不依赖离屏缓存 DOM */}
            {target && (
              <span
                ref={labelMeasureRef}
                aria-hidden
                className="pointer-events-none invisible absolute left-0 top-0 w-max whitespace-nowrap px-2.5 py-1 text-[11.5px] font-medium leading-[1.35]"
              >
                {target.label}
              </span>
            )}
            <AnimatePresence initial={false} mode="popLayout">
              {target && (
                <motion.span
                  key={target.id}
                  initial={reduced ? false : { opacity: 0, filter: "blur(0px)", y: isVertical ? 3 : 0, x: isVertical ? 0 : 4 }}
                  animate={{ opacity: 1, x: 0, y: 0 }}
                  exit={reduced ? undefined : { opacity: 0, x: isVertical ? 0 : -4, y: isVertical ? -3 : 0 }}
                  transition={snappy}
                  className="inline-flex h-full items-center justify-center whitespace-nowrap px-2.5 text-[11.5px] font-medium leading-[1.35]"
                >
                  {target.label}
                </motion.span>
              )}
            </AnimatePresence>
          </motion.div>,
          document.body,
        )
      : null;

  return (
    <FluidTooltipContext.Provider value={contextValue}>
      <div className={cn("relative flex", isVertical ? "flex-col items-center" : "items-center", className)}>
        {children}
      </div>
      {portalNode}
    </FluidTooltipContext.Provider>
  );
}

export function FluidTooltipAnchor({
  id,
  label,
  children,
  className,
}: {
  id: string;
  label: string;
  children: ReactNode;
  className?: string;
}) {
  const ctx = useContext(FluidTooltipContext);
  const ref = useRef<HTMLDivElement>(null);

  useLayoutEffect(() => {
    ctx?.updateLabel(id, label);
  }, [ctx, id, label]);

  useEffect(() => {
    return () => {
      ctx?.hide(id);
    };
  }, [ctx, id]);

  return (
    <div
      ref={ref}
      className={cn("inline-flex items-center", className)}
      onPointerEnter={(e) => ctx?.show(id, label, e.currentTarget)}
      onPointerLeave={() => ctx?.hide(id)}
      onFocus={(e) => ctx?.show(id, label, e.currentTarget)}
      onBlur={() => ctx?.hide(id)}
    >
      {children}
    </div>
  );
}
