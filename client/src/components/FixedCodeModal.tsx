import { useState } from "react";
import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { errorText } from "../lib/messages";
import { IconWarn } from "./Icons";

export function FixedCodeModal({ onClose }: { onClose: () => void }) {
  const t = useT();
  const [code, setCode] = useState("");
  const [allowPermanent, setAllowPermanent] = useState(false);
  const [confirmPermanent, setConfirmPermanent] = useState(false);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const submit = async (clear: boolean) => {
    setBusy(true);
    setErr(null);
    try {
      await api.hostSetFixedCode(clear ? null : code.trim(), clear ? null : allowPermanent);
      onClose();
    } catch (e) {
      setErr(errorText(e));
      setBusy(false);
    }
  };

  if (confirmPermanent) {
    return (
      <div className="modal-backdrop" onMouseDown={onClose}>
        <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
          <div className="modal-icon">
            <IconWarn size={20} />
          </div>
          <h3>{t("host.fixed.permanentRiskTitle")}</h3>
          <p>{t("host.fixed.permanentRiskBody")}</p>
          {err && (
            <div className="error-box left" style={{ marginTop: 12 }}>
              <IconWarn size={15} />
              <span>{err}</span>
            </div>
          )}
          <div className="modal-actions">
            <button className="ghost-btn" disabled={busy} onClick={() => setConfirmPermanent(false)}>
              {t("confirm.cancel")}
            </button>
            <button className="danger-btn" disabled={busy} onClick={() => void submit(false)}>
              {t("host.fixed.save")}
            </button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="modal-backdrop" onMouseDown={onClose}>
      <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
        <h3>{t("host.fixed.title")}</h3>
        <div style={{ display: "flex", flexDirection: "column", gap: 12, marginTop: 12 }}>
          <label className="host-col">
            <span className="host-col-label">{t("host.fixed.label")}</span>
            <input
              type="password"
              className="uu-input"
              value={code}
              maxLength={64}
              placeholder={t("host.fixed.placeholder")}
              autoFocus
              disabled={busy}
              onChange={(e) => setCode(e.target.value)}
            />
          </label>
          <label style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, cursor: "pointer" }}>
            <input
              type="checkbox"
              checked={allowPermanent}
              disabled={busy}
              onChange={(e) => setAllowPermanent(e.target.checked)}
            />
            <span>{t("host.fixed.permanentCheck")}</span>
          </label>
          {err && (
            <div className="error-box left">
              <IconWarn size={15} />
              <span>{err}</span>
            </div>
          )}
        </div>
        <div className="modal-actions">
          <button className="ghost-btn" disabled={busy} onClick={() => void submit(true)}>
            {t("host.fixed.clear")}
          </button>
          <span style={{ flex: 1 }} />
          <button className="ghost-btn" disabled={busy} onClick={onClose}>
            {t("confirm.cancel")}
          </button>
          <button
            className="primary-btn small"
            disabled={busy || code.trim().length < 8}
            onClick={() => {
              if (allowPermanent) setConfirmPermanent(true);
              else void submit(false);
            }}
          >
            {t("host.fixed.save")}
          </button>
        </div>
      </div>
    </div>
  );
}
