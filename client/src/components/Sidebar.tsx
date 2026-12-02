import { useState } from "react";
import { openSession } from "../lib/actions";
import { api } from "../lib/api";
import { deviceTitle } from "../lib/devices";
import { useT } from "../lib/i18n";
import { store, useStore, type NavSection } from "../lib/store";
import {
  IconChevron,
  IconDesktop,
  IconGrid,
  IconMonitor,
  IconSettings,
  IconShield,
  IconStar,
} from "./Icons";

export function Sidebar() {
  const t = useT();
  const nav = useStore((s) => s.nav);
  const devices = useStore((s) => s.devices);
  const [myOpen, setMyOpen] = useState(true);
  const [assistOpen, setAssistOpen] = useState(true);
  const quickDevices = [...devices.filter((d) => d.starred), ...devices.filter((d) => !d.starred)].slice(0, 5);

  const pick = (n: NavSection) => store.setNav(n);

  return (
    <aside className="sidebar" aria-label="Primary navigation">
      <div className="sb-group">
        <button className="sb-group-head" onClick={() => setMyOpen((v) => !v)} aria-expanded={myOpen}>
          <span>{t("nav.myDevices")}</span>
          <IconChevron size={13} style={{ transform: myOpen ? "rotate(0deg)" : "rotate(-90deg)" }} />
        </button>
        {myOpen && (
          <>
            <button className={`sb-item ${nav === "devices" ? "active" : ""}`} onClick={() => pick("devices")}>
              <IconGrid size={16} />
              <span>{t("nav.allDevices")}</span>
            </button>
            {quickDevices.map((d) => (
              <button
                key={d.code}
                className="sb-item sb-subitem"
                title={deviceTitle(d)}
                onClick={() => void openSession(d.code, d.quality ?? undefined)}
              >
                <IconMonitor size={14} />
                <span className="ellipsis">{deviceTitle(d)}</span>
              </button>
            ))}
          </>
        )}
      </div>

      <div className="sb-group">
        <button className="sb-group-head" onClick={() => setAssistOpen((v) => !v)} aria-expanded={assistOpen}>
          <span>{t("nav.remoteAssist")}</span>
          <IconChevron size={13} style={{ transform: assistOpen ? "rotate(0deg)" : "rotate(-90deg)" }} />
        </button>
        {assistOpen && (
          <>
            <button className={`sb-item ${nav === "assist" ? "active" : ""}`} onClick={() => pick("assist")}>
              <IconDesktop size={16} />
              <span>{t("nav.startAssist")}</span>
            </button>
            <button className={`sb-item ${nav === "starred" ? "active" : ""}`} onClick={() => pick("starred")}>
              <IconStar size={16} />
              <span>{t("nav.starredDevices")}</span>
            </button>
            {api.kind === "desktop" && (
              <button className={`sb-item ${nav === "paired" ? "active" : ""}`} onClick={() => pick("paired")}>
                <IconShield size={16} />
                <span>{t("nav.pairedDevices")}</span>
              </button>
            )}
          </>
        )}
      </div>

      <div className="sb-spacer" />

      <div className="sb-footer">
        <button className={`sb-item ${nav === "settings" ? "active" : ""}`} onClick={() => pick("settings")}>
          <IconSettings size={16} />
          <span>{t("nav.settings")}</span>
        </button>
      </div>
    </aside>
  );
}
