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
import { prefersReducedMotion } from "../../lib/motion-physics";
import { cn } from "./cn";

export type FluidTooltipPlacement = "bottom" | "top" | "left" | "right";

interface RegisteredItem {
  id: string;
  label: string;
  el: HTMLElement;
}

interface CapsuleBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

interface FluidTooltipContextValue {
  register: (id: string, label: string, el: HTMLElement) => void;
  unregister: (id: string) => void;
  show: (id: string) => void;
  hide: (id: string) => void;
}

const FluidTooltipContext = createContext<FluidTooltipContextValue | null>(null);

const LEAVE_DELAY_MS = 75;
const SWITCH_DURATION_MS = 430; // 0.43s expo.out
const FADE_DURATION_MS = 150; // 0.15s fade in / fade out
const EDGE_MARGIN_PX = 8;
const GAP_PX = 10;
const PILL_HEIGHT_PX = 26;

function clamp(value: number, min: number, max: number): number {
  if (max < min) return min;
  return Math.max(min, Math.min(max, value));
}

function expoOut(t: number): number {
  return t >= 1 ? 1 : 1 - Math.pow(2, -10 * t);
}

function cubicOut(t: number): number {
  return t >= 1 ? 1 : 1 - Math.pow(1 - t, 3);
}

function computeCapsuleBox(
  btnRect: DOMRect,
  width: number,
  height: number,
  placement: FluidTooltipPlacement,
): CapsuleBox {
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

/**
 * 严格还原「文字在屏幕坐标系驻留 + 移动胶囊裁切窗口滑过」FluidTooltip：
 * - 单一常驻深色胶囊（`position: fixed; z-index: 9999; overflow: hidden`）+ 内部 `label-track` 同时挂载全部锚点文字行；
 * - 每帧外层 `translate3d(x, y, 0)`、内层精确反向 `translate3d(-x, -y, 0)`，新旧文字被胶囊上下沿或左右沿实时裁切显现；
 * - 相邻切换使用 0.43s expo.out 从当前帧值连续接续，快速扫过直接打断平滑追踪；隐藏后立即停掉 rAF。
 */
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
  const entriesRef = useRef(new Map<string, RegisteredItem>());
  const labelRefs = useRef(new Map<string, HTMLSpanElement>());
  const boxesRef = useRef(new Map<string, CapsuleBox>());

  const [itemList, setItemList] = useState<Array<{ id: string; label: string }>>([]);
  const [activeIdState, setActiveIdState] = useState<string | null>(null);

  const activeIdRef = useRef<string | null>(null);
  const suppressedRef = useRef(suppressed);
  suppressedRef.current = suppressed;
  const placementRef = useRef(placement);
  placementRef.current = placement;

  const leaveTimerRef = useRef<number | undefined>(undefined);
  const capsuleRef = useRef<HTMLDivElement>(null);
  const trackRef = useRef<HTMLDivElement>(null);
  const rafRef = useRef(0);

  const renderedRef = useRef({
    x: 0,
    y: 0,
    width: 64,
    height: PILL_HEIGHT_PX,
    opacity: 0,
  });

  const geomAnimRef = useRef<{
    startMs: number;
    from: CapsuleBox;
    to: CapsuleBox;
  } | null>(null);

  const opacityAnimRef = useRef<{
    startMs: number;
    from: number;
    to: number;
  } | null>(null);

  const applyDomFrame = useCallback(() => {
    const cap = capsuleRef.current;
    const track = trackRef.current;
    if (!cap || !track) return;
    const r = renderedRef.current;
    cap.style.transform = `translate3d(${r.x.toFixed(2)}px, ${r.y.toFixed(2)}px, 0)`;
    cap.style.width = `${r.width.toFixed(2)}px`;
    cap.style.height = `${r.height.toFixed(2)}px`;
    cap.style.opacity = `${r.opacity.toFixed(3)}`;
    cap.style.visibility = r.opacity <= 0.002 ? "hidden" : "visible";
    track.style.transform = `translate3d(${(-r.x).toFixed(2)}px, ${(-r.y).toFixed(2)}px, 0)`;
  }, []);

  const syncTrackBoxes = useCallback(() => {
    const curPlacement = placementRef.current;
    const nextBoxes = new Map<string, CapsuleBox>();
    const activeId = activeIdRef.current;

    for (const [id, entry] of entriesRef.current) {
      if (!entry.el.isConnected) continue;
      const btnRect = entry.el.getBoundingClientRect();
      if (btnRect.width === 0 && btnRect.height === 0) continue;
      const labelEl = labelRefs.current.get(id);
      if (labelEl) labelEl.style.width = "";
      const measuredW = labelEl ? Math.ceil(labelEl.offsetWidth) : Math.max(44, entry.label.length * 10 + 20);
      const measuredH = labelEl ? Math.ceil(labelEl.offsetHeight) || PILL_HEIGHT_PX : PILL_HEIGHT_PX;
      const box = computeCapsuleBox(btnRect, Math.max(28, measuredW), measuredH, curPlacement);
      nextBoxes.set(id, box);
      if (labelEl) {
        labelEl.style.transform = `translate3d(${box.x}px, ${box.y}px, 0)`;
        labelEl.style.width = `${box.width}px`;
        labelEl.style.height = `${box.height}px`;
      }
    }
    boxesRef.current = nextBoxes;

    // 纵栏下文本按 centerY 纵向分离，永不重叠，全部保持常显由胶囊上下沿裁切；
    // 横栏下若相邻图标太近导致水平文字区域重叠，则让与当前目标区冲突的邻项快速退隐避免字符重影
    const activeBox = activeId ? nextBoxes.get(activeId) : undefined;
    for (const [id, labelEl] of labelRefs.current) {
      if (!activeBox || id === activeId || curPlacement === "left" || curPlacement === "right") {
        labelEl.style.opacity = "1";
        continue;
      }
      const box = nextBoxes.get(id);
      if (!box) {
        labelEl.style.opacity = "0";
        continue;
      }
      const horizOverlap =
        Math.max(box.x, activeBox.x) < Math.min(box.x + box.width, activeBox.x + activeBox.width) - 2;
      labelEl.style.opacity = horizOverlap ? "0" : "1";
    }
  }, []);

  const stopRaf = useCallback(() => {
    if (rafRef.current) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = 0;
    }
  }, []);

  const stepRaf = useCallback(
    (now: number) => {
      let running = false;
      const r = renderedRef.current;

      const ga = geomAnimRef.current;
      if (ga) {
        const p = clamp((now - ga.startMs) / SWITCH_DURATION_MS, 0, 1);
        const e = expoOut(p);
        r.x = ga.from.x + (ga.to.x - ga.from.x) * e;
        r.y = ga.from.y + (ga.to.y - ga.from.y) * e;
        r.width = ga.from.width + (ga.to.width - ga.from.width) * e;
        r.height = ga.from.height + (ga.to.height - ga.from.height) * e;
        if (p < 1) {
          running = true;
        } else {
          geomAnimRef.current = null;
        }
      }

      const oa = opacityAnimRef.current;
      if (oa) {
        const p = clamp((now - oa.startMs) / FADE_DURATION_MS, 0, 1);
        const e = cubicOut(p);
        r.opacity = oa.from + (oa.to - oa.from) * e;
        if (p < 1) {
          running = true;
        } else {
          r.opacity = oa.to;
          opacityAnimRef.current = null;
        }
      }

      applyDomFrame();

      if (r.opacity <= 0.002 && !opacityAnimRef.current) {
        geomAnimRef.current = null;
        stopRaf();
        return;
      }

      if (running) {
        rafRef.current = requestAnimationFrame(stepRaf);
      } else {
        rafRef.current = 0;
      }
    },
    [applyDomFrame, stopRaf],
  );

  const ensureRaf = useCallback(() => {
    if (!rafRef.current) {
      rafRef.current = requestAnimationFrame(stepRaf);
    }
  }, [stepRaf]);

  useLayoutEffect(() => {
    syncTrackBoxes();
  }, [activeIdState, itemList, placement, syncTrackBoxes]);

  useEffect(() => {
    const onViewportChange = () => {
      syncTrackBoxes();
      const id = activeIdRef.current;
      const box = id ? boxesRef.current.get(id) : undefined;
      if (box && renderedRef.current.opacity > 0.01) {
        renderedRef.current.x = box.x;
        renderedRef.current.y = box.y;
        renderedRef.current.width = box.width;
        renderedRef.current.height = box.height;
        geomAnimRef.current = null;
        applyDomFrame();
      }
    };
    window.addEventListener("resize", onViewportChange);
    window.addEventListener("scroll", onViewportChange, true);
    return () => {
      window.removeEventListener("resize", onViewportChange);
      window.removeEventListener("scroll", onViewportChange, true);
    };
  }, [applyDomFrame, syncTrackBoxes]);

  useEffect(() => {
    return () => {
      clearTimeout(leaveTimerRef.current);
      stopRaf();
    };
  }, [stopRaf]);

  useEffect(() => {
    if (!suppressed) return;
    clearTimeout(leaveTimerRef.current);
    stopRaf();
    activeIdRef.current = null;
    setActiveIdState(null);
    geomAnimRef.current = null;
    opacityAnimRef.current = null;
    renderedRef.current.opacity = 0;
    applyDomFrame();
  }, [applyDomFrame, stopRaf, suppressed]);

  const register = useCallback((id: string, label: string, el: HTMLElement) => {
    const prev = entriesRef.current.get(id);
    if (prev && prev.label === label && prev.el === el) return;
    entriesRef.current.set(id, { id, label, el });
    setItemList(Array.from(entriesRef.current.values(), (it) => ({ id: it.id, label: it.label })));
  }, []);

  const unregister = useCallback((id: string) => {
    if (!entriesRef.current.has(id)) return;
    entriesRef.current.delete(id);
    boxesRef.current.delete(id);
    setItemList(Array.from(entriesRef.current.values(), (it) => ({ id: it.id, label: it.label })));
  }, []);

  const show = useCallback(
    (id: string) => {
      if (suppressedRef.current) return;
      const entry = entriesRef.current.get(id);
      if (!entry || !entry.label) return;
      clearTimeout(leaveTimerRef.current);

      activeIdRef.current = id;
      setActiveIdState(id);
      syncTrackBoxes();

      const targetBox = boxesRef.current.get(id);
      if (!targetBox) return;

      const r = renderedRef.current;
      const wasHidden = r.opacity <= 0.01;
      const reduced = prefersReducedMotion();

      if (reduced) {
        stopRaf();
        r.x = targetBox.x;
        r.y = targetBox.y;
        r.width = targetBox.width;
        r.height = targetBox.height;
        r.opacity = 1;
        geomAnimRef.current = null;
        opacityAnimRef.current = null;
        applyDomFrame();
        return;
      }

      const now = performance.now();
      if (wasHidden) {
        r.x = targetBox.x;
        r.y = targetBox.y;
        r.width = targetBox.width;
        r.height = targetBox.height;
        geomAnimRef.current = null;
      } else {
        geomAnimRef.current = {
          startMs: now,
          from: { x: r.x, y: r.y, width: r.width, height: r.height },
          to: { ...targetBox },
        };
      }

      opacityAnimRef.current = {
        startMs: now,
        from: r.opacity,
        to: 1,
      };
      applyDomFrame();
      ensureRaf();
    },
    [applyDomFrame, ensureRaf, stopRaf, syncTrackBoxes],
  );

  const hide = useCallback(
    (id: string) => {
      clearTimeout(leaveTimerRef.current);
      leaveTimerRef.current = window.setTimeout(() => {
        if (activeIdRef.current !== id) return;
        activeIdRef.current = null;
        setActiveIdState(null);

        const r = renderedRef.current;
        if (prefersReducedMotion()) {
          stopRaf();
          r.opacity = 0;
          geomAnimRef.current = null;
          opacityAnimRef.current = null;
          applyDomFrame();
          return;
        }

        opacityAnimRef.current = {
          startMs: performance.now(),
          from: r.opacity,
          to: 0,
        };
        ensureRaf();
      }, LEAVE_DELAY_MS);
    },
    [applyDomFrame, ensureRaf, stopRaf],
  );

  const contextValue = useMemo(
    () => ({ register, unregister, show, hide }),
    [register, unregister, show, hide],
  );

  const portalNode =
    typeof document !== "undefined"
      ? createPortal(
          <div
            ref={capsuleRef}
            role="tooltip"
            aria-hidden={!activeIdState}
            style={{ visibility: "hidden", opacity: 0 }}
            className={cn(
              "pointer-events-none fixed top-0 left-0 z-[9999] overflow-hidden rounded-[7px] shadow-[0_6px_16px_rgba(0,0,0,0.22)]",
              "bg-[#18181b] text-white border border-transparent",
              "dark:bg-[#26262a] dark:text-[#f4f4f5] dark:border-[#3f3f46]",
            )}
          >
            <div ref={trackRef} className="pointer-events-none absolute top-0 left-0 h-0 w-0">
              {itemList.map((item) => (
                <span
                  key={item.id}
                  ref={(el) => {
                    if (el) labelRefs.current.set(item.id, el);
                    else labelRefs.current.delete(item.id);
                  }}
                  className="pointer-events-none absolute top-0 left-0 inline-flex h-[26px] w-max items-center justify-center whitespace-nowrap px-2.5 text-[11.5px] font-medium leading-none transition-opacity duration-150"
                >
                  {item.label}
                </span>
              ))}
            </div>
          </div>,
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
    const el = ref.current;
    if (!ctx || !el) return;
    ctx.register(id, label, el);
  }, [ctx, id, label]);

  useEffect(() => {
    return () => {
      ctx?.unregister(id);
      ctx?.hide(id);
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
