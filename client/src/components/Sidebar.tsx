import { LayoutGrid, Monitor, Settings, ShieldCheck } from "lucide-react";
import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { store, useStore, type NavSection } from "../lib/store";
import { ServerIndicator } from "./AppMenu";

export function Sidebar() {
  const t = useT();
  const nav = useStore((s) => s.nav);
  const updateAvailable = useStore((s) => Boolean(s.update?.enabled && s.update.state === "available"));

  const pick = (n: NavSection) => store.setNav(n);

  return (
    <aside className="sidebar" aria-label="Primary navigation">
      <div className="sb-nav">
        <div className="sb-group">
          <button
            type="button"
            className={`sb-item ${nav === "assist" ? "active" : ""}`}
            onClick={() => pick("assist")}
          >
            <Monitor size={16} strokeWidth={1.5} aria-hidden />
            <span>{t("nav.startAssist")}</span>
          </button>
          <button
            type="button"
            className={`sb-item ${nav === "devices" ? "active" : ""}`}
            onClick={() => pick("devices")}
          >
            <LayoutGrid size={16} strokeWidth={1.5} aria-hidden />
            <span>{t("nav.allDevices")}</span>
          </button>
          {api.kind === "desktop" && (
            <button
              type="button"
              className={`sb-item ${nav === "paired" ? "active" : ""}`}
              onClick={() => pick("paired")}
            >
              <ShieldCheck size={16} strokeWidth={1.5} aria-hidden />
              <span>{t("nav.pairedDevices")}</span>
            </button>
          )}
        </div>
      </div>

      <div className="sb-footer">
        <ServerIndicator placement="sidebar" />
        <button
          type="button"
          className={`sb-item ${nav === "settings" ? "active" : ""}`}
          onClick={() => pick("settings")}
        >
          <Settings size={16} strokeWidth={1.5} aria-hidden />
          <span>{t("nav.settings")}</span>
          {updateAvailable && <span className="sb-dot" aria-label={t("update.title")} />}
        </button>
      </div>
    </aside>
  );
}
