import { useEffect, useState } from "react";
import { api, type PairedDevice, type SessionPermissions } from "../lib/api";
import { type MsgKey, useLang, useT } from "../lib/i18n";
import { errorText } from "../lib/messages";
import { OS } from "../lib/platform";
import { store, useStore } from "../lib/store";
import { IconShield, IconStar, IconWarn } from "./Icons";

const PERM_KEYS: (keyof SessionPermissions)[] = OS === "win"
  ? ["watch", "control", "clipboard", "files", "terminal", "privacy", "adminUac"]
  : ["watch", "control", "clipboard", "files", "terminal", "privacy"];

export function PairedDevicesView() {
  const t = useT();
  const lang = useLang();
  const hostState = useStore((s) => s.hostState);
  const [list, setList] = useState<PairedDevice[]>(hostState?.pairedDevices ?? []);
  const [notes, setNotes] = useState<Record<string, string>>({});
  const [err, setErr] = useState<string | null>(null);
  const [confirmForgetAll, setConfirmForgetAll] = useState(false);
  const [confirmRevoke, setConfirmRevoke] = useState<PairedDevice | null>(null);

  useEffect(() => {
    if (hostState?.pairedDevices) setList(hostState.pairedDevices);
  }, [hostState?.pairedDevices]);

  useEffect(() => {
    void api.hostPairedList().then(setList).catch(() => {});
  }, []);

  const formatTime = (ms: number) => (ms ? new Date(ms).toLocaleString(lang) : "—");

  const run = async (fn: () => Promise<void>) => {
    setErr(null);
    try {
      await fn();
      const updated = await api.hostPairedList().catch(() => null);
      if (updated) setList(updated);
    } catch (e) {
      setErr(errorText(e));
    }
  };

  return (
    <div className="console-container">
      <div className="page-head">
        <div>
          <h1>{t("paired.title")}</h1>
          <p className="page-subtitle">{t("paired.subtitle")}</p>
        </div>
        {list.length > 0 && (
          <button className="ghost-btn" style={{ color: "var(--bad)" }} onClick={() => setConfirmForgetAll(true)}>
            {t("paired.forgetAll")}
          </button>
        )}
      </div>

      {err && (
        <div className="error-box left" role="alert">
          <IconWarn size={15} />
          <span>{err}</span>
        </div>
      )}

      {list.length === 0 ? (
        <div className="empty-state-card">
          <div className="empty-state-icon">
            <IconShield size={28} />
          </div>
          <h2 className="empty-state-title">{t("paired.empty")}</h2>
          <p className="empty-state-desc">{t("paired.emptyDesc")}</p>
          <button className="primary-btn small" onClick={() => store.setNav("assist")}>
            {t("empty.goAssist")}
          </button>
        </div>
      ) : (
        list.map((d) => {
          const noteVal = notes[d.key] ?? d.note;
          return (
            <section key={d.key} className="uu-card">
              <div className="uu-card-head">
                <div style={{ minWidth: 0 }}>
                  <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                    <h2>{d.name || d.key.slice(0, 10)}</h2>
                    <span className="muted small mono">{d.key.slice(0, 12)}…</span>
                  </div>
                  <div className="muted small" style={{ marginTop: 4, display: "flex", gap: 14, flexWrap: "wrap" }}>
                    <span>{t("paired.firstPaired", { time: formatTime(d.since) })}</span>
                    <span>{t("paired.lastConnected", { time: formatTime(d.lastConnected) })}</span>
                  </div>
                </div>
                <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
                  <button
                    className={`icon-btn ${d.starred ? "on" : ""}`}
                    style={d.starred ? { color: "#f59e0b" } : undefined}
                    title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                    onClick={() => void run(() => api.hostPairedUpdate(d.key, { starred: !d.starred }))}
                  >
                    <IconStar size={16} filled={d.starred} />
                  </button>
                  <button className="ghost-btn" style={{ color: "var(--bad)" }} onClick={() => setConfirmRevoke(d)}>
                    {t("paired.revoke")}
                  </button>
                </div>
              </div>

              <div style={{ display: "flex", gap: 8, alignItems: "center", maxWidth: 420 }}>
                <input
                  className="uu-input"
                  value={noteVal}
                  placeholder={t("paired.notePlaceholder")}
                  onChange={(e) => setNotes((prev) => ({ ...prev, [d.key]: e.target.value }))}
                />
                {noteVal !== d.note && (
                  <button
                    className="primary-btn small"
                    onClick={() => void run(() => api.hostPairedUpdate(d.key, { note: noteVal }))}
                  >
                    {t("devices.saveMeta")}
                  </button>
                )}
              </div>

              <div className="perm-grid">
                {PERM_KEYS.map((k) => (
                  <label key={k} className="perm-item">
                    <span>{t(`paired.perm.${k}` as MsgKey)}</span>
                    <input
                      type="checkbox"
                      className="switch"
                      checked={d.permissions[k]}
                      onChange={(e) =>
                        void run(() =>
                          api.hostPairedUpdate(d.key, {
                            permissions: { ...d.permissions, [k]: e.target.checked },
                          }),
                        )
                      }
                    />
                  </label>
                ))}
              </div>

              {OS === "win" && d.permissions.adminUac && (
                <div className="uu-banner-warn">
                  <IconWarn size={15} />
                  <span>{t("paired.uacWarning")}</span>
                </div>
              )}
            </section>
          );
        })
      )}

      {confirmRevoke && (
        <div className="modal-backdrop" onMouseDown={() => setConfirmRevoke(null)}>
          <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
            <h3>{t("paired.revoke")}</h3>
            <p>{t("paired.revokeConfirm", { name: confirmRevoke.note || confirmRevoke.name })}</p>
            <div className="modal-actions">
              <button className="ghost-btn" onClick={() => setConfirmRevoke(null)}>
                {t("confirm.cancel")}
              </button>
              <button
                className="danger-btn"
                onClick={() => {
                  const k = confirmRevoke.key;
                  setConfirmRevoke(null);
                  void run(() => api.hostPairedRevoke(k));
                }}
              >
                {t("paired.revoke")}
              </button>
            </div>
          </div>
        </div>
      )}

      {confirmForgetAll && (
        <div className="modal-backdrop" onMouseDown={() => setConfirmForgetAll(false)}>
          <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
            <h3>{t("paired.forgetAll")}</h3>
            <p>{t("paired.forgetAllConfirm")}</p>
            <div className="modal-actions">
              <button className="ghost-btn" onClick={() => setConfirmForgetAll(false)}>
                {t("confirm.cancel")}
              </button>
              <button
                className="danger-btn"
                onClick={() => {
                  setConfirmForgetAll(false);
                  void run(() => api.hostForgetPaired());
                }}
              >
                {t("paired.forgetAll")}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
