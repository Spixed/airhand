import { useCallback, useEffect, useState } from "react";
import {
  clearRecentDevices,
  openSession,
  removeRecentDevice,
  starDevice,
} from "../lib/actions";
import {
  api,
  type AuthMode,
  type ControllerInfo,
  type HostStateSnapshot,
  type RefreshPolicy,
  type SessionPermissions,
} from "../lib/api";
import { deviceTitle, fmtCode } from "../lib/devices";
import { type MsgKey, useT } from "../lib/i18n";
import {
  formatShareInvite,
  isValidControlCode,
  normalizeCodeDigits,
  parseInviteText,
  type ParsedInvite,
} from "../lib/invite";
import { errorText, problemText } from "../lib/messages";
import { OS } from "../lib/platform";
import { store, useStore } from "../lib/store";
import { FixedCodeModal } from "./FixedCodeModal";
import {
  IconCheck,
  IconClose,
  IconCopy,
  IconEye,
  IconEyeOff,
  IconRefresh,
  IconStar,
  IconWarn,
} from "./Icons";
import { Select } from "./Select";

function hostSubtitle(host: HostStateSnapshot, t: ReturnType<typeof useT>): string {
  if (!host.allowRemoteAssist) return t("host.statusOff");
  const c = host.requireLocalConfirm;
  switch (host.authMode) {
    case "temporaryOnly":
      return t(c ? "host.statusTempConfirm" : "host.statusTemp");
    case "fixedOnly":
      return t(c ? "host.statusFixedConfirm" : "host.statusFixed");
    case "both":
      return t(c ? "host.statusBothConfirm" : "host.statusBoth");
  }
}

export function ConnectView() {
  const hostState = useStore((s) => s.hostState);
  return (
    <div className="console-container">
      {api.kind === "desktop" && <ThisDeviceCard host={hostState} />}
      <PartnerConnectCard />
    </div>
  );
}

function ThisDeviceCard({ host }: { host: HostStateSnapshot | null }) {
  const t = useT();
  const [revealCode, setRevealCode] = useState(false);
  const [copiedId, setCopiedId] = useState(false);
  const [copiedShare, setCopiedShare] = useState(false);
  const [fixedModal, setFixedModal] = useState(false);
  const [permTarget, setPermTarget] = useState<ControllerInfo | null>(null);
  const [err, setErr] = useState<string | null>(null);

  if (!host) {
    return (
      <section className="uu-card">
        <div className="uu-card-head">
          <div className="uu-card-title">
            <h2>{t("host.title")}</h2>
            <span className="spinner tiny" />
          </div>
        </div>
      </section>
    );
  }

  const run = async (fn: () => Promise<void>) => {
    setErr(null);
    try {
      await fn();
    } catch (e) {
      setErr(errorText(e));
    }
  };

  const formattedId = host.formattedControlCode ?? "— —";
  const tempDisplay = host.formattedTempPairingCode
    ? revealCode
      ? host.formattedTempPairingCode
      : "•••• ••••"
    : "—";

  const copyId = async () => {
    if (!host.formattedControlCode) return;
    await navigator.clipboard?.writeText(host.formattedControlCode).catch(() => {});
    setCopiedId(true);
    setTimeout(() => setCopiedId(false), 1800);
  };

  const copyShare = async () => {
    if (!host.formattedControlCode) return;
    const text = formatShareInvite(host.formattedControlCode, host.formattedTempPairingCode);
    await navigator.clipboard?.writeText(text).catch(() => {});
    setCopiedShare(true);
    setTimeout(() => setCopiedShare(false), 1800);
  };

  const fixedStatusText = !host.fixedCode.configured
    ? t("host.fixed.unset")
    : host.fixedCode.expired
      ? t("host.fixed.expired")
      : host.fixedCode.permanent
        ? t("host.fixed.permanent")
        : t("host.fixed.days", { days: Math.max(0, host.fixedCode.remainingDays ?? 0) });

  const fixedBadgeClass = !host.fixedCode.configured
    ? ""
    : host.fixedCode.expired
      ? "bad"
      : host.fixedCode.permanent
        ? "warn"
        : "good";

  return (
    <section className="uu-card">
      <div className="uu-card-head">
        <div className="uu-card-title">
          <h2>{t("host.title")}</h2>
          <span className="uu-status-sub">{hostSubtitle(host, t)}</span>
        </div>
        <label style={{ display: "flex", alignItems: "center", gap: 10, cursor: "pointer", fontSize: 13 }}>
          <span>{t("host.allowAssist")}</span>
          <input
            type="checkbox"
            className="switch"
            checked={host.allowRemoteAssist}
            onChange={(e) => void run(() => api.hostSetAllowRemoteAssist(e.target.checked))}
          />
        </label>
      </div>

      {host.pairingLocked && (
        <div className="uu-banner-warn" role="alert">
          <IconWarn size={16} />
          <span>{t("host.pairingLocked")}</span>
        </div>
      )}

      {err && (
        <div className="error-box left" role="alert">
          <IconWarn size={15} />
          <span>{err}</span>
        </div>
      )}

      <div className="host-grid">
        <div className="host-col">
          <span className="host-col-label">{t("host.deviceId")}</span>
          <div className="host-id-row">
            <span className="host-big-id">{formattedId}</span>
            {host.formattedControlCode && (
              <button
                className="icon-btn"
                title={copiedId ? t("host.copied") : t("host.deviceId")}
                onClick={() => void copyId()}
              >
                {copiedId ? <IconCheck size={15} /> : <IconCopy size={15} />}
              </button>
            )}
          </div>
        </div>

        <div className="host-col">
          <span className="host-col-label">{t("host.authAndCode")}</span>
          <div style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center" }}>
            <Select<AuthMode>
              value={host.authMode}
              align="left"
              ariaLabel={t("host.authAndCode")}
              options={[
                { value: "temporaryOnly", label: t("host.auth.temporaryOnly") },
                { value: "fixedOnly", label: t("host.auth.fixedOnly") },
                { value: "both", label: t("host.auth.both") },
              ]}
              onChange={(v) => void run(() => api.hostSetAuthMode(v))}
            />
            {host.authMode !== "fixedOnly" && (
              <Select<RefreshPolicy>
                value={host.refreshPolicy}
                align="left"
                ariaLabel={t("host.authAndCode")}
                options={[
                  { value: "afterSession", label: t("host.refresh.afterSession") },
                  { value: "hourly", label: t("host.refresh.hourly") },
                  { value: "daily", label: t("host.refresh.daily") },
                ]}
                onChange={(v) => void run(() => api.hostSetRefreshPolicy(v))}
              />
            )}
          </div>

          {host.authMode !== "fixedOnly" && (
            <div className="host-pair-row">
              <span className="host-pair-code">{tempDisplay}</span>
              <button
                className="icon-btn"
                title={revealCode ? t("host.codeMask") : t("host.codeReveal")}
                disabled={!host.formattedTempPairingCode}
                onClick={() => setRevealCode((v) => !v)}
              >
                {revealCode ? <IconEyeOff size={15} /> : <IconEye size={15} />}
              </button>
              <button
                className="icon-btn"
                title={t("host.codeRefresh")}
                disabled={!host.allowRemoteAssist}
                onClick={() => void run(() => api.hostRefreshPairingCode())}
              >
                <IconRefresh size={15} />
              </button>
            </div>
          )}

          {host.authMode !== "temporaryOnly" && (
            <div className="host-fixed-row">
              <span className={`badge ${fixedBadgeClass}`}>{fixedStatusText}</span>
              <button className="text-btn" onClick={() => setFixedModal(true)}>
                {t("host.fixed.manage")}
              </button>
            </div>
          )}
        </div>

        <div className="host-col" style={{ alignItems: "flex-end" }}>
          <button
            className="primary-btn small"
            disabled={!host.allowRemoteAssist || !host.formattedControlCode}
            onClick={() => void copyShare()}
          >
            {copiedShare ? <IconCheck size={15} /> : <IconCopy size={15} />}
            <span>{copiedShare ? t("host.copied") : t("host.copyShare")}</span>
          </button>
        </div>
      </div>

      {host.controllers.length > 0 && (
        <div className="controllers-list">
          <span className="host-col-label">{t("host.controllers")}</span>
          {host.controllers.map((c) => (
            <div key={c.sessionId} className="controller-row">
              <div className="controller-info">
                <strong>{c.peer.name || "Controller"}</strong>
                <span className="badge mono">{c.safety}</span>
                <span className={`badge ${c.mode === "control" ? "good" : ""}`}>
                  {t(c.mode === "control" ? "host.mode.control" : "host.mode.watch")}
                </span>
                {c.pendingApproval && (
                  <span className="badge warn">{t("host.approvalPending", { safety: c.safety })}</span>
                )}
                {c.upgradeRequested && <span className="badge warn">{t("host.upgradePending")}</span>}
              </div>
              <div className="controller-actions">
                {(c.pendingApproval || c.upgradeRequested) && (
                  <>
                    <button
                      className="primary-btn small"
                      onClick={() => void run(() => api.hostSessionDecision(c.sessionId, "allowControl"))}
                    >
                      {t("host.action.allow")}
                    </button>
                    <button
                      className="ghost-btn"
                      onClick={() => void run(() => api.hostSessionDecision(c.sessionId, "allowWatch"))}
                    >
                      {t("host.action.watch")}
                    </button>
                    <button
                      className="ghost-btn"
                      onClick={() => void run(() => api.hostSessionDecision(c.sessionId, "reject"))}
                    >
                      {t("host.action.reject")}
                    </button>
                  </>
                )}
                {!c.pendingApproval && c.mode === "control" && (
                  <button
                    className="ghost-btn"
                    onClick={() => void run(() => api.hostSessionDowngradeWatch(c.sessionId))}
                  >
                    {t("host.action.downgrade")}
                  </button>
                )}
                <button className="ghost-btn" onClick={() => setPermTarget(c)}>
                  {t("host.action.permissions")}
                </button>
                <button
                  className="ghost-btn"
                  style={{ color: "var(--bad)" }}
                  onClick={() => void run(() => api.hostSessionDisconnect(c.sessionId))}
                >
                  {t("host.action.disconnect")}
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {fixedModal && <FixedCodeModal onClose={() => setFixedModal(false)} />}
      {permTarget && (
        <ControllerPermissionsModal
          controller={permTarget}
          onClose={() => setPermTarget(null)}
          onSave={(perms) => run(() => api.hostSessionGrantPermissions(permTarget.sessionId, perms))}
        />
      )}
    </section>
  );
}

function ControllerPermissionsModal({
  controller,
  onClose,
  onSave,
}: {
  controller: ControllerInfo;
  onClose: () => void;
  onSave: (p: SessionPermissions) => Promise<void>;
}) {
  const t = useT();
  const [perms, setPerms] = useState<SessionPermissions>(controller.permissions);
  const [busy, setBusy] = useState(false);

  const keys: (keyof SessionPermissions)[] = OS === "win"
    ? ["watch", "control", "clipboard", "files", "terminal", "privacy", "adminUac"]
    : ["watch", "control", "clipboard", "files", "terminal", "privacy"];
  return (
    <div className="modal-backdrop" onMouseDown={onClose}>
      <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
        <h3>{controller.peer.name} · {t("host.action.permissions")}</h3>
        <div className="perm-grid" style={{ marginTop: 14 }}>
          {keys.map((k) => (
            <label key={k} className="perm-item">
              <span>{t(`paired.perm.${k}` as MsgKey)}</span>
              <input
                type="checkbox"
                className="switch"
                checked={perms[k]}
                onChange={(e) => setPerms((p) => ({ ...p, [k]: e.target.checked }))}
              />
            </label>
          ))}
        </div>
        {OS === "win" && perms.adminUac && (
          <div className="uu-banner-warn" style={{ marginTop: 12 }}>
            <IconWarn size={15} />
            <span>{t("paired.uacWarning")}</span>
          </div>
        )}
        <div className="modal-actions">
          <button className="ghost-btn" disabled={busy} onClick={onClose}>
            {t("confirm.cancel")}
          </button>
          <button
            className="primary-btn small"
            disabled={busy}
            onClick={() => {
              setBusy(true);
              void onSave(perms).finally(() => onClose());
            }}
          >
            {t("devices.saveMeta")}
          </button>
        </div>
      </div>
    </div>
  );
}

function PartnerConnectCard() {
  const t = useT();
  const draft = useStore((s) => s.draft);
  const devices = useStore((s) => s.devices);
  const server = useStore((s) => s.server);
  const [invite, setInvite] = useState<ParsedInvite | null>(null);
  const [confirmClear, setConfirmClear] = useState(false);

  const checkClipboard = useCallback(async () => {
    try {
      const txt = api.kind === "desktop" ? await api.localClipboardText() : await navigator.clipboard?.readText?.();
      if (!txt) {
        setInvite(null);
        return;
      }
      const parsed = parseInviteText(txt);
      if (parsed && parsed.code !== draft?.code) setInvite(parsed);
      else setInvite(null);
    } catch {
      // 浏览器或无权读取剪贴板时静默忽略
    }
  }, [draft?.code]);

  useEffect(() => {
    void checkClipboard();
    const onFocus = () => void checkClipboard();
    window.addEventListener("focus", onFocus);
    return () => window.removeEventListener("focus", onFocus);
  }, [checkClipboard]);

  if (!draft) return null;
  const codeDigits = normalizeCodeDigits(draft.code);
  const validCode = isValidControlCode(codeDigits);
  const needsPairing =
    draft.error?.kind === "pairingRequired" ||
    draft.error?.kind === "pairingFailed" ||
    draft.error?.kind === "pairingUnavailable" ||
    draft.error?.kind === "hostKeyChanged";

  const submit = (e?: React.FormEvent) => {
    e?.preventDefault();
    if (!validCode || draft.busy) return;
    void openSession(codeDigits, undefined, {
      pairing: draft.pairing.trim() || null,
      mode: draft.mode,
    });
  };

  return (
    <section className="uu-card">
      <div className="uu-card-head">
        <h2>{t("partner.title")}</h2>
        <div className="segmented" role="group">
          <button
            type="button"
            className={draft.mode === "control" ? "active" : ""}
            onClick={() => store.patchDraft({ mode: "control" })}
          >
            {t("partner.modeControl")}
          </button>
          <button
            type="button"
            className={draft.mode === "watch" ? "active" : ""}
            onClick={() => store.patchDraft({ mode: "watch" })}
          >
            {t("partner.modeWatch")}
          </button>
        </div>
      </div>

      <form className="partner-form" onSubmit={submit}>
        <label className="host-col">
          <span className="host-col-label">{t("partner.idLabel")}</span>
          <input
            className="uu-input mono"
            value={draft.code}
            placeholder={t("partner.idPlaceholder")}
            disabled={draft.busy}
            autoComplete="off"
            onChange={(e) => store.patchDraft({ code: normalizeCodeDigits(e.target.value), error: null })}
          />
        </label>

        <label className="host-col">
          <span className="host-col-label">{t("partner.codeLabel")}</span>
          <input
            className={`uu-input ${needsPairing ? "invalid" : ""}`}
            value={draft.pairing}
            placeholder={t("partner.codePlaceholder")}
            maxLength={64}
            disabled={draft.busy}
            autoComplete="off"
            onChange={(e) => store.patchDraft({ pairing: e.target.value, error: null })}
          />
        </label>

        <button className="primary-btn" type="submit" disabled={!validCode || draft.busy}>
          {draft.busy && <span className="spinner" />}
          <span>
            {draft.busy
              ? t(server.state === "connected" ? "connect.busy" : "connect.waitServer")
              : t("connect.go")}
          </span>
        </button>
      </form>

      {invite && (
        <div className="uu-banner-info">
          <span>{t("partner.clipboardDetected", { code: fmtCode(invite.code) })}</span>
          <button
            type="button"
            className="primary-btn small"
            onClick={() => {
              store.patchDraft({
                code: invite.code,
                ...(invite.pairing ? { pairing: invite.pairing } : {}),
                error: null,
              });
              setInvite(null);
            }}
          >
            {t("partner.fill")}
          </button>
        </div>
      )}

      {draft.error && (
        <div className="error-box left" role="alert">
          <IconWarn size={15} />
          <span>{problemText(draft.error)}</span>
        </div>
      )}

      {devices.length > 0 && (
        <div className="recent-section">
          <div className="recent-head">
            <span className="host-col-label">{t("partner.recent")}</span>
            <button type="button" className="text-btn" onClick={() => setConfirmClear(true)}>
              {t("partner.clearRecent")}
            </button>
          </div>
          <div className="recent-pills">
            {devices.map((d) => (
              <div key={d.code} className="recent-pill">
                <button
                  type="button"
                  className={`pill-star ${d.starred ? "on" : ""}`}
                  title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                  onClick={() => void starDevice(d.code, !d.starred)}
                >
                  <IconStar size={13} filled={Boolean(d.starred)} />
                </button>
                <button
                  type="button"
                  className="pill-main"
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: draft.mode })}
                >
                  {deviceTitle(d)}
                </button>
                <button
                  type="button"
                  className="pill-remove"
                  title={t("devices.forget")}
                  onClick={() => void removeRecentDevice(d.code)}
                >
                  <IconClose size={12} />
                </button>
              </div>
            ))}
          </div>
        </div>
      )}

      {confirmClear && (
        <div className="modal-backdrop" onMouseDown={() => setConfirmClear(false)}>
          <div className="modal" role="dialog" aria-modal="true" onMouseDown={(e) => e.stopPropagation()}>
            <h3>{t("partner.clearRecent")}</h3>
            <p>{t("partner.clearRecentConfirm")}</p>
            <div className="modal-actions">
              <button className="ghost-btn" onClick={() => setConfirmClear(false)}>
                {t("confirm.cancel")}
              </button>
              <button
                className="danger-btn"
                onClick={() => {
                  setConfirmClear(false);
                  void clearRecentDevices();
                }}
              >
                {t("partner.clearRecent")}
              </button>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
