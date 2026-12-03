import { useMemo, useState } from "react";
import { openSession, removeRecentDevice, starDevice, updateDeviceMeta } from "../lib/actions";
import type { SavedDevice } from "../lib/api";
import { deviceTitle, fmtCode, matchDevice, relativeTime } from "../lib/devices";
import { useLang, useT } from "../lib/i18n";
import { store, useStore } from "../lib/store";
import { IconClose, IconDesktop, IconEye, IconMonitor, IconPencil, IconSearch, IconStar } from "./Icons";
import { Select } from "./Select";

export function DevicesView() {
  const t = useT();
  const lang = useLang();
  const devices = useStore((s) => s.devices);
  const [query, setQuery] = useState("");
  const [filterStar, setFilterStar] = useState(false);
  const [groupFilter, setGroupFilter] = useState("__all__");
  const [editing, setEditing] = useState<SavedDevice | null>(null);

  const groups = useMemo(
    () => [...new Set(devices.map((d) => d.group?.trim()).filter((g): g is string => Boolean(g)))],
    [devices],
  );

  const groupOptions = useMemo(
    () => [
      { value: "__all__", label: t("devices.groupAll") },
      { value: "__none__", label: t("devices.ungrouped") },
      ...groups.map((g) => ({ value: g, label: g })),
    ],
    [groups, t],
  );

  const visible = useMemo(() => {
    const now = Date.now();
    return devices
      .filter((d) => {
        if (filterStar && !d.starred) return false;
        if (groupFilter === "__none__" && d.group?.trim()) return false;
        if (groupFilter !== "__all__" && groupFilter !== "__none__" && d.group?.trim() !== groupFilter) return false;
        return matchDevice(d, query);
      })
      .map((d) => ({ d, rel: relativeTime(d.lastUsed, now, lang) }));
  }, [devices, filterStar, groupFilter, lang, query]);

  return (
    <div className="console-container">
      <div className="page-head">
        <div>
          <h1>{t("nav.myDevices")}</h1>
          <p className="page-subtitle">{t("devices.hint")}</p>
        </div>
      </div>

      <div className="filter-bar">
        <div style={{ position: "relative", flex: "1 1 220px", maxWidth: 320 }}>
          <IconSearch
            size={15}
            style={{ position: "absolute", left: 11, top: "50%", transform: "translateY(-50%)", color: "var(--text-3)" }}
          />
          <input
            className="uu-input"
            style={{ paddingLeft: 34 }}
            value={query}
            placeholder={t("devices.search")}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>

        <div className="segmented" role="group">
          <button className={!filterStar ? "active" : ""} onClick={() => setFilterStar(false)}>
            {t("devices.filterAll")}
          </button>
          <button className={filterStar ? "active" : ""} onClick={() => setFilterStar(true)}>
            {t("devices.filterStarred")}
          </button>
        </div>

        <Select
          value={groupFilter}
          options={groupOptions}
          ariaLabel={t("devices.groupLabel")}
          onChange={setGroupFilter}
        />
      </div>

      {visible.length === 0 ? (
        <div className="empty-state-card">
          <div className="empty-state-icon">
            <IconMonitor size={28} />
          </div>
          <h2 className="empty-state-title">
            {t(devices.length === 0 ? "devices.emptyTitle" : "devices.noMatchTitle")}
          </h2>
          <p className="empty-state-desc">
            {t(devices.length === 0 ? "devices.empty" : "devices.noMatch")}
          </p>
          {devices.length === 0 ? (
            <button className="primary-btn small" onClick={() => store.setNav("assist")}>
              {t("empty.goAssist")}
            </button>
          ) : (
            <button
              className="ghost-btn"
              onClick={() => {
                setQuery("");
                setFilterStar(false);
                setGroupFilter("__all__");
              }}
            >
              {t("devices.clearFilter")}
            </button>
          )}
        </div>
      ) : (
        <div className="devices-grid">
          {visible.map(({ d, rel }) => (
            <div key={d.code} className="device-card">
              <div className="device-card-top">
                <div style={{ minWidth: 0 }}>
                  <div style={{ display: "flex", alignItems: "center", gap: 6 }}>
                    <strong className="ellipsis" style={{ fontSize: 14.5 }}>
                      {deviceTitle(d)}
                    </strong>
                    {d.group?.trim() && <span className="badge">{d.group.trim()}</span>}
                  </div>
                  <div className="muted small mono" style={{ marginTop: 4 }}>
                    {fmtCode(d.code)}
                    {d.name && d.alias ? ` · ${d.name}` : ""}
                  </div>
                  <div className="muted small" style={{ marginTop: 4 }}>
                    {d.os ? `${d.os} · ` : ""}
                    {rel ? t("devices.lastUsed", { time: rel }) : ""}
                  </div>
                </div>

                <div style={{ display: "flex", gap: 2 }}>
                  <button
                    className={`icon-btn ${d.starred ? "on" : ""}`}
                    style={d.starred ? { color: "#f59e0b" } : undefined}
                    title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                    onClick={() => void starDevice(d.code, !d.starred)}
                  >
                    <IconStar size={15} filled={Boolean(d.starred)} />
                  </button>
                  <button className="icon-btn" title={t("devices.editMeta")} onClick={() => setEditing(d)}>
                    <IconPencil size={14} />
                  </button>
                  <button className="icon-btn" title={t("devices.forget")} onClick={() => void removeRecentDevice(d.code)}>
                    <IconClose size={14} />
                  </button>
                </div>
              </div>

              <div className="device-card-actions">
                <button
                  className="primary-btn small"
                  style={{ flex: 1 }}
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "control" })}
                >
                  <IconDesktop size={14} />
                  <span>{t("devices.actionControl")}</span>
                </button>
                <button
                  className="ghost-btn"
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "watch" })}
                >
                  <IconEye size={14} />
                  <span>{t("devices.actionWatch")}</span>
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {editing && <EditDeviceModal device={editing} onClose={() => setEditing(null)} />}
    </div>
  );
}

function EditDeviceModal({ device, onClose }: { device: SavedDevice; onClose: () => void }) {
  const t = useT();
  const [alias, setAlias] = useState(device.alias ?? "");
  const [group, setGroup] = useState(device.group ?? "");
  const [busy, setBusy] = useState(false);

  const save = async () => {
    setBusy(true);
    try {
      await updateDeviceMeta(device.code, alias, group);
      onClose();
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="modal-backdrop" onMouseDown={onClose}>
      <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
        <h3>{t("devices.editMeta")} · {fmtCode(device.code)}</h3>
        <div style={{ display: "flex", flexDirection: "column", gap: 12, marginTop: 14 }}>
          <label className="host-col">
            <span className="host-col-label">{t("devices.aliasLabel")}</span>
            <input className="uu-input" value={alias} placeholder={device.name} onChange={(e) => setAlias(e.target.value)} />
          </label>
          <label className="host-col">
            <span className="host-col-label">{t("devices.groupLabel")}</span>
            <input className="uu-input" value={group} placeholder={t("devices.ungrouped")} onChange={(e) => setGroup(e.target.value)} />
          </label>
        </div>
        <div className="modal-actions">
          <button className="ghost-btn" disabled={busy} onClick={onClose}>
            {t("confirm.cancel")}
          </button>
          <button className="primary-btn small" disabled={busy} onClick={() => void save()}>
            {t("devices.saveMeta")}
          </button>
        </div>
      </div>
    </div>
  );
}
