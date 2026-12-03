import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { store, useStore, type NavSection } from "../lib/store";
import { IconDesktop, IconGrid, IconSettings, IconShield } from "./Icons";

export function Sidebar() {
  const t = useT();
  const nav = useStore((s) => s.nav);
  const updateAvailable = useStore((s) => Boolean(s.update?.enabled && s.update.state === "available"));

  const pick = (n: NavSection) => store.setNav(n);

  return (
    <aside className="sidebar" aria-label="Primary navigation">
      <div className="sb-group">
        <button className={`sb-item ${nav === "assist" ? "active" : ""}`} onClick={() => pick("assist")}>
          <IconDesktop size={16} />
          <span>{t("nav.startAssist")}</span>
        </button>
        <button className={`sb-item ${nav === "devices" ? "active" : ""}`} onClick={() => pick("devices")}>
          <IconGrid size={16} />
          <span>{t("nav.myDevices")}</span>
        </button>
        {api.kind === "desktop" && (
          <button className={`sb-item ${nav === "paired" ? "active" : ""}`} onClick={() => pick("paired")}>
            <IconShield size={16} />
            <span>{t("nav.pairedDevices")}</span>
          </button>
        )}
      </div>

      <div className="sb-spacer" />

      <div className="sb-footer">
        <button className={`sb-item ${nav === "settings" ? "active" : ""}`} onClick={() => pick("settings")}>
          <IconSettings size={16} />
          <span>{t("nav.settings")}</span>
          {updateAvailable && <span className="sb-dot" aria-label={t("update.title")} />}
        </button>
      </div>
    </aside>
  );
}
