import { LayoutGrid, Monitor, Settings, ShieldCheck } from "lucide-react";
import { LayoutGroup, motion } from "motion/react";
import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { useReducedMotionSpring } from "../lib/motion-physics";
import { store, useStore, type NavSection } from "../lib/store";
import { ServerIndicator } from "./AppMenu";

function SidebarNavButton({
  active,
  onClick,
  children,
}: {
  active: boolean;
  onClick: () => void;
  children: React.ReactNode;
}) {
  const { snappy } = useReducedMotionSpring();
  return (
    <button type="button" className={`sb-item ${active ? "active" : ""}`} onClick={onClick}>
      {active && (
        <>
          <motion.span
            layoutId="sidebar-active-bg"
            transition={snappy}
            aria-hidden
            className="pointer-events-none absolute inset-0 rounded-[8px] bg-[var(--surface-3)]"
          />
          <motion.span
            layoutId="sidebar-active-bar"
            transition={snappy}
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

  const pick = (n: NavSection) => store.setNav(n);

  return (
    <LayoutGroup id="sidebar-nav">
      <aside className="sidebar" aria-label="Primary navigation">
        <div className="sb-nav">
          <div className="sb-group">
            <SidebarNavButton active={nav === "assist"} onClick={() => pick("assist")}>
              <Monitor size={16} strokeWidth={1.5} aria-hidden />
              <span>{t("nav.startAssist")}</span>
            </SidebarNavButton>
            <SidebarNavButton active={nav === "devices"} onClick={() => pick("devices")}>
              <LayoutGrid size={16} strokeWidth={1.5} aria-hidden />
              <span>{t("nav.allDevices")}</span>
            </SidebarNavButton>
            {api.kind === "desktop" && (
              <SidebarNavButton active={nav === "paired"} onClick={() => pick("paired")}>
                <ShieldCheck size={16} strokeWidth={1.5} aria-hidden />
                <span>{t("nav.pairedDevices")}</span>
              </SidebarNavButton>
            )}
          </div>
        </div>

        <div className="sb-footer">
          <ServerIndicator placement="sidebar" />
          <SidebarNavButton active={nav === "settings"} onClick={() => pick("settings")}>
            <Settings size={16} strokeWidth={1.5} aria-hidden />
            <span>{t("nav.settings")}</span>
            {updateAvailable && <span className="sb-dot" aria-label={t("update.title")} />}
          </SidebarNavButton>
        </div>
      </aside>
    </LayoutGroup>
  );
}
