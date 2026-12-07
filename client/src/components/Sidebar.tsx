import { LayoutGrid, Monitor, Settings, ShieldCheck } from "lucide-react";
import { useEffect, useRef } from "react";
import { LayoutGroup, motion, type Transition } from "motion/react";
import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { sidebarGlideTransition, useReducedMotionSpring } from "../lib/motion-physics";
import { store, useStore, type NavSection } from "../lib/store";
import { ServerIndicator } from "./AppMenu";

function SidebarNavButton({
  active,
  transition,
  onClick,
  children,
}: {
  active: boolean;
  transition: Transition;
  onClick: () => void;
  children: React.ReactNode;
}) {
  return (
    <button type="button" className={`sb-item ${active ? "active" : ""}`} onClick={onClick}>
      {active && (
        <>
          <motion.span
            layoutId="sidebar-active-bg"
            transition={transition}
            aria-hidden
            className="pointer-events-none absolute inset-0 rounded-[8px] bg-[var(--surface-3)]"
          />
          <motion.span
            layoutId="sidebar-active-bar"
            transition={transition}
            aria-hidden
            className="pointer-events-none absolute left-0 top-[7px] bottom-[7px] z-[1] w-[3px] rounded-r-[3px] bg-[var(--emerald)]"
          />
        </>
      )}
      <span className="relative z-[1] flex w-full items-center gap-[9px]">{children}</span>
    </button>
  );
}

export function Sidebar() {
  const t = useT();
  const nav = useStore((s) => s.nav);
  const updateAvailable = useStore((s) => Boolean(s.update?.enabled && s.update.state === "available"));
  const { reduced } = useReducedMotionSpring();

  const navOrder: readonly NavSection[] =
    api.kind === "desktop"
      ? ["assist", "devices", "paired", "settings"]
      : ["assist", "devices", "settings"];

  const prevNavRef = useRef<NavSection>(nav);
  const prevIdx = navOrder.indexOf(prevNavRef.current);
  const nextIdx = navOrder.indexOf(nav);
  const steps = prevIdx >= 0 && nextIdx >= 0 ? Math.abs(nextIdx - prevIdx) : 1;
  const transition = sidebarGlideTransition(steps, reduced);

  useEffect(() => {
    prevNavRef.current = nav;
  }, [nav]);

  const pick = (n: NavSection) => store.setNav(n);

  return (
    <LayoutGroup id="sidebar-nav">
      <aside className="sidebar" aria-label="Primary navigation">
        <div className="sb-nav">
          <div className="sb-group">
            <SidebarNavButton active={nav === "assist"} transition={transition} onClick={() => pick("assist")}>
              <Monitor size={16} strokeWidth={1.5} aria-hidden />
              <span>{t("nav.startAssist")}</span>
            </SidebarNavButton>
            <SidebarNavButton active={nav === "devices"} transition={transition} onClick={() => pick("devices")}>
              <LayoutGrid size={16} strokeWidth={1.5} aria-hidden />
              <span>{t("nav.allDevices")}</span>
            </SidebarNavButton>
            {api.kind === "desktop" && (
              <SidebarNavButton active={nav === "paired"} transition={transition} onClick={() => pick("paired")}>
                <ShieldCheck size={16} strokeWidth={1.5} aria-hidden />
                <span>{t("nav.pairedDevices")}</span>
              </SidebarNavButton>
            )}
          </div>
        </div>

        <div className="sb-footer">
          <ServerIndicator placement="sidebar" />
          <SidebarNavButton active={nav === "settings"} transition={transition} onClick={() => pick("settings")}>
            <Settings size={16} strokeWidth={1.5} aria-hidden />
            <span>{t("nav.settings")}</span>
            {updateAvailable && <span className="sb-dot" aria-label={t("update.title")} />}
          </SidebarNavButton>
        </div>
      </aside>
    </LayoutGroup>
  );
}
