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
import { cn } from "./cn";

export type FluidTooltipPlacement = "bottom" | "top" | "left" | "right";

interface TooltipEntry {
  id: string;
  label: string;
  el: HTMLElement;
}

interface TooltipBox {
  x: number;
  y: number;
  width: number;
  height: number;
  left: number;
  top: number;
}

interface TooltipState {
  activeId: string | null;
  visible: boolean;
  instantMove: boolean;
  x: number;
  y: number;
  width: number;
}

interface FluidTooltipContextValue {
  register: (id: string, label: string, el: HTMLElement | null) => void;
  show: (id: string) => void;
  hide: (id: string) => void;
}

const FluidTooltipContext = createContext<FluidTooltipContextValue | null>(null);

const LEAVE_DELAY_MS = 75;
const HIDE_ANIM_MS = 150;

function prefersReducedMotion(): boolean {
  try {
    return Boolean(globalThis.matchMedia?.("(prefers-reduced-motion: reduce)").matches);
  } catch {
    return false;
  }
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
  const groupRef = useRef<HTMLDivElement>(null);
  const entriesRef = useRef(new Map<string, TooltipEntry>());
  const measureRefs = useRef(new Map<string, HTMLSpanElement>());
  const leaveTimerRef = useRef<number | undefined>(undefined);
  const clearActiveTimerRef = useRef<number | undefined>(undefined);

  const [entriesVersion, setEntriesVersion] = useState(0);
  const [boxes, setBoxes] = useState<Record<string, TooltipBox>>({});
  const [state, setState] = useState<TooltipState>({
    activeId: null,
    visible: false,
    instantMove: true,
    x: 0,
    y: 0,
    width: 0,
  });

  const visibleRef = useRef(false);
  visibleRef.current = state.visible;

  const computeBox = useCallback(
    (id: string): TooltipBox | null => {
      const groupEl = groupRef.current;
      const entry = entriesRef.current.get(id);
      const measureEl = measureRefs.current.get(id);
      if (!groupEl || !entry || !measureEl) return null;

      const groupRect = groupEl.getBoundingClientRect();
      const btnRect = entry.el.getBoundingClientRect();
      const measureRect = measureEl.getBoundingClientRect();
      const width = Math.ceil(measureRect.width);
      const height = Math.ceil(measureRect.height) || 26;
      if (width <= 0) return null;

      if (isVertical) {
        const centerY = btnRect.top - groupRect.top + btnRect.height / 2;
        const rawY = Math.round(centerY - height / 2);
        const minViewportY = 8 - groupRect.top;
        const maxViewportY = window.innerHeight - 8 - groupRect.top - height;
        const y = Math.max(minViewportY, Math.min(maxViewportY, rawY));
        return { x: 0, y, width, height, left: 0, top: y };
      }

      const centerX = btnRect.left - groupRect.left + btnRect.width / 2;
      const rawX = Math.round(centerX - width / 2);

      // Clamp inside viewport with a small safety margin so rightmost buttons don't clip off-screen
      const minViewportX = 8 - groupRect.left;
      const maxViewportX = window.innerWidth - 8 - groupRect.left - width;
      const x = Math.max(minViewportX, Math.min(maxViewportX, rawX));
      return { x, y: 0, width, height, left: x, top: 0 };
    },
    [isVertical],
  );

  const recomputeAllBoxes = useCallback(() => {
    const next: Record<string, TooltipBox> = {};
    for (const id of entriesRef.current.keys()) {
      const box = computeBox(id);
      if (box) next[id] = box;
    }
    setBoxes(next);
    return next;
  }, [computeBox]);

  useLayoutEffect(() => {
    const next = recomputeAllBoxes();
    setState((prev) => {
      if (!prev.activeId || !next[prev.activeId]) return prev;
      const b = next[prev.activeId];
      if (prev.x === b.x && prev.y === b.y && prev.width === b.width) return prev;
      return { ...prev, x: b.x, y: b.y, width: b.width };
    });
  }, [entriesVersion, placement, recomputeAllBoxes]);

  useEffect(() => {
    const onResize = () => {
      const next = recomputeAllBoxes();
      setState((prev) => {
        if (!prev.activeId || !next[prev.activeId]) return prev;
        const b = next[prev.activeId];
        return { ...prev, x: b.x, y: b.y, width: b.width };
      });
    };
    window.addEventListener("resize", onResize);
    return () => {
      window.removeEventListener("resize", onResize);
      clearTimeout(leaveTimerRef.current);
      clearTimeout(clearActiveTimerRef.current);
    };
  }, [recomputeAllBoxes]);

  const register = useCallback((id: string, label: string, el: HTMLElement | null) => {
    if (!el) {
      if (entriesRef.current.delete(id)) {
        setEntriesVersion((v) => v + 1);
      }
      return;
    }
    const prev = entriesRef.current.get(id);
    if (!prev || prev.label !== label || prev.el !== el) {
      entriesRef.current.set(id, { id, label, el });
      setEntriesVersion((v) => v + 1);
    }
  }, []);

  const suppressedRef = useRef(suppressed);
  suppressedRef.current = suppressed;

  useEffect(() => {
    if (suppressed) {
      clearTimeout(leaveTimerRef.current);
      setState((prev) => (prev.visible ? { ...prev, visible: false, activeId: null } : prev));
    }
  }, [suppressed]);

  const show = useCallback(
    (id: string) => {
      if (suppressedRef.current) return;
      clearTimeout(leaveTimerRef.current);
      clearTimeout(clearActiveTimerRef.current);

      const nextBoxes = recomputeAllBoxes();
      const box = nextBoxes[id] ?? computeBox(id);
      if (!box) return;

      const wasVisible = visibleRef.current;
      const reduced = prefersReducedMotion();

      setState({
        activeId: id,
        visible: true,
        instantMove: !wasVisible || reduced,
        x: box.x,
        y: box.y,
        width: box.width,
      });
    },
    [computeBox, recomputeAllBoxes],
  );

  const hide = useCallback((id: string) => {
    clearTimeout(leaveTimerRef.current);
    leaveTimerRef.current = window.setTimeout(() => {
      setState((prev) => {
        if (prev.activeId !== id) return prev;
        return { ...prev, visible: false };
      });
      clearTimeout(clearActiveTimerRef.current);
      clearActiveTimerRef.current = window.setTimeout(() => {
        setState((prev) => (prev.visible ? prev : { ...prev, activeId: null }));
      }, HIDE_ANIM_MS);
    }, LEAVE_DELAY_MS);
  }, []);

  const entries = [...entriesRef.current.values()];
  const reduced = prefersReducedMotion();

  const capsuleTransition = reduced
    ? "none"
    : state.instantMove
      ? "opacity 0.15s ease-out"
      : "transform 0.36s cubic-bezier(0.16, 1, 0.3, 1), width 0.36s cubic-bezier(0.16, 1, 0.3, 1), opacity 0.15s ease-out";

  const trackTransition = reduced
    ? "none"
    : state.instantMove
      ? "none"
      : "transform 0.36s cubic-bezier(0.16, 1, 0.3, 1)";

  const contextValue = useMemo(() => ({ register, show, hide }), [register, show, hide]);

  const capsuleAnchorClass =
    placement === "top"
      ? "bottom-[calc(100%+10px)] left-0"
      : placement === "right"
        ? "left-[calc(100%+10px)] top-0"
        : placement === "left"
          ? "right-[calc(100%+10px)] top-0"
          : "top-[calc(100%+10px)] left-0";

  return (
    <FluidTooltipContext.Provider value={contextValue}>
      <div
        ref={groupRef}
        className={cn("relative flex", isVertical ? "flex-col items-center" : "items-center", className)}
      >
        {children}

        {/* Hidden measurement nodes to measure each label's exact rendered width */}
        <div className="pointer-events-none fixed -top-[9999px] left-0 opacity-0" aria-hidden>
          {entries.map((entry) => (
            <span
              key={entry.id}
              ref={(el) => {
                if (el) measureRefs.current.set(entry.id, el);
                else measureRefs.current.delete(entry.id);
              }}
              className="inline-block whitespace-nowrap px-2.5 py-1 text-[11.5px] font-medium leading-[1.35]"
            >
              {entry.label}
            </span>
          ))}
        </div>

        {/* Single permanent solid tooltip capsule */}
        <div
          role="tooltip"
          aria-hidden={!state.visible}
          style={{
            width: state.width,
            opacity: state.visible ? 1 : 0,
            transform: isVertical
              ? `translate3d(0, ${state.y}px, 0)`
              : `translate3d(${state.x}px, 0, 0)`,
            transition: capsuleTransition,
          }}
          className={cn(
            "pointer-events-none absolute z-40 h-[26px] overflow-hidden rounded-[7px] shadow-[0_6px_16px_rgba(0,0,0,0.22)]",
            "bg-[#18181b] text-white border border-transparent",
            "dark:bg-[#26262a] dark:text-[#f4f4f5] dark:border-[#3f3f46]",
            capsuleAnchorClass,
          )}
        >
          {isVertical ? (
            <div className="relative h-full w-full whitespace-nowrap">
              {entries.map((entry) => {
                const isActive = state.activeId === entry.id;
                return (
                  <span
                    key={entry.id}
                    style={{
                      opacity: isActive ? 1 : 0,
                      transition: reduced ? "none" : "opacity 0.14s ease-out",
                    }}
                    className="absolute inset-0 flex items-center justify-center whitespace-nowrap px-2.5 text-[11.5px] font-medium leading-[1.35]"
                  >
                    {entry.label}
                  </span>
                );
              })}
            </div>
          ) : (
            <div
              style={{
                transform: `translate3d(${-state.x}px, 0, 0)`,
                transition: trackTransition,
              }}
              className="relative h-full w-0 whitespace-nowrap"
            >
              {entries.map((entry) => {
                const box = boxes[entry.id];
                const isActive = state.activeId === entry.id;
                return (
                  <span
                    key={entry.id}
                    style={{
                      left: box ? box.left : 0,
                      opacity: isActive ? 1 : 0,
                      transition: reduced ? "none" : "opacity 0.12s ease-out",
                    }}
                    className="absolute top-0 flex h-full items-center whitespace-nowrap px-2.5 text-[11.5px] font-medium leading-[1.35]"
                  >
                    {entry.label}
                  </span>
                );
              })}
            </div>
          )}
        </div>
      </div>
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
    ctx?.register(id, label, ref.current);
  }, [ctx, id, label]);

  useEffect(() => {
    return () => {
      ctx?.register(id, "", null);
    };
  }, [ctx, id]);

  return (
    <div
      ref={ref}
      className={cn("inline-flex items-center", className)}
      onPointerEnter={() => ctx?.show(id)}
      onPointerLeave={() => ctx?.hide(id)}
      onFocus={() => ctx?.show(id)}
      onBlur={() => ctx?.hide(id)}
    >
      {children}
    </div>
  );
}
