import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  AlertTriangle,
  Check,
  Copy,
  Eye,
  EyeOff,
  FolderOpen,
  Laptop,
  Monitor,
  Play,
  RefreshCw,
  Smartphone,
  Star,
  Terminal,
  Trash2,
  X,
} from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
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
  type SessionMode,
  type SessionPermissions,
} from "../lib/api";
import { deviceTitle, fmtCode } from "../lib/devices";
import { type MsgKey, useT } from "../lib/i18n";
import {
  formatShareInvite,
  isValidControlCode,
  normalizeCodeDigits,
  parseInviteText,
} from "../lib/invite";
import { errorText, problemText } from "../lib/messages";
import { OS } from "../lib/platform";
import { store, useStore } from "../lib/store";
import { FixedCodeModal } from "./FixedCodeModal";
import { Select } from "./Select";
import { Badge } from "./ui/Badge";
import { Button } from "./ui/Button";
import { Card } from "./ui/Card";
import { cn } from "./ui/cn";
import { SegmentedControl } from "./ui/SegmentedControl";
import { Switch } from "./ui/Switch";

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

function PlatformIcon({ os }: { os: string }) {
  const lower = os.toLowerCase();
  if (lower.includes("android") || lower.includes("ios") || lower.includes("iphone") || lower.includes("ipad")) {
    return <Smartphone size={15} strokeWidth={1.5} aria-hidden />;
  }
  if (lower.includes("mac")) {
    return <Laptop size={15} strokeWidth={1.5} aria-hidden />;
  }
  return <Monitor size={15} strokeWidth={1.5} aria-hidden />;
}

export function ConnectView() {
  const hostState = useStore((s) => s.hostState);
  return (
    <div className="mx-auto flex w-full max-w-[960px] flex-col gap-4">
      {api.kind === "desktop" && <ThisDeviceCard host={hostState} />}
      <PartnerConnectCard />
      <SavedDevicesGrid />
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
  const idTimer = useRef<number | undefined>(undefined);
  const shareTimer = useRef<number | undefined>(undefined);

  useEffect(() => {
    return () => {
      clearTimeout(idTimer.current);
      clearTimeout(shareTimer.current);
    };
  }, []);

  if (!host) {
    return (
      <Card padding="md">
        <div className="flex items-center gap-2.5">
          <h2 className="text-[15px] font-semibold">{t("host.title")}</h2>
          <span className="spinner tiny" />
        </div>
      </Card>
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
  const idDigits = host.formattedControlCode?.replace(/\s+/g, "") ?? "";
  const tempDisplay = host.formattedTempPairingCode
    ? revealCode
      ? host.formattedTempPairingCode
      : "•••• ••••"
    : "—";

  const copyId = async () => {
    if (!host.formattedControlCode) return;
    await navigator.clipboard?.writeText(host.formattedControlCode).catch(() => {});
    setCopiedId(true);
    clearTimeout(idTimer.current);
    idTimer.current = window.setTimeout(() => setCopiedId(false), 1500);
  };

  const copyShare = async () => {
    if (!host.formattedControlCode) return;
    const text = formatShareInvite(host.formattedControlCode, host.formattedTempPairingCode);
    await navigator.clipboard?.writeText(text).catch(() => {});
    setCopiedShare(true);
    clearTimeout(shareTimer.current);
    shareTimer.current = window.setTimeout(() => setCopiedShare(false), 1500);
  };

  const fixedStatusText = !host.fixedCode.configured
    ? t("host.fixed.unset")
    : host.fixedCode.expired
      ? t("host.fixed.expired")
      : host.fixedCode.permanent
        ? t("host.fixed.permanent")
        : t("host.fixed.days", { days: Math.max(0, host.fixedCode.remainingDays ?? 0) });

  const fixedBadgeVariant = !host.fixedCode.configured
    ? "neutral"
    : host.fixedCode.expired
      ? "danger"
      : host.fixedCode.permanent
        ? "warning"
        : "online";

  return (
    <Card padding="md" className="flex flex-col gap-3.5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-baseline gap-2.5">
          <h2 className="text-[15px] font-semibold text-[var(--text)]">{t("host.title")}</h2>
          <span className="text-[12.5px] text-[var(--text-2)]">{hostSubtitle(host, t)}</span>
        </div>

        <div className="flex items-center gap-2.5">
          <span className="text-[12.5px] text-[var(--text-2)]">{t("host.allowAssist")}</span>
          <Switch
            checked={host.allowRemoteAssist}
            ariaLabel={t("host.allowAssist")}
            onCheckedChange={(checked) => void run(() => api.hostSetAllowRemoteAssist(checked))}
          />
        </div>
      </div>

      {host.pairingLocked && (
        <div className="uu-banner-warn" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{t("host.pairingLocked")}</span>
        </div>
      )}

      {err && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{err}</span>
        </div>
      )}

      {/* 紧凑横向本机名片条 */}
      <div className="flex flex-wrap items-center justify-between gap-4 border-t border-[var(--divider)] pt-3.5">
        <div className="flex flex-wrap items-center gap-5 min-w-0">
          {/* 大号等宽设备 ID（点击即复制并原位 morph） */}
          <div className="flex flex-col gap-1">
            <span className="text-[11.5px] font-medium text-[var(--text-3)]">{t("host.deviceId")}</span>
            <button
              type="button"
              disabled={!host.formattedControlCode}
              onClick={() => void copyId()}
              title={copiedId ? t("host.copied") : t("host.deviceId")}
              className="group inline-flex items-center gap-2 rounded-[8px] py-0.5 text-left transition-colors"
            >
              <span className="inline-flex items-baseline gap-[0.35em] font-mono text-[26px] font-bold tracking-[0.04em] leading-none text-[var(--text)] tabular-nums select-text">
                {idDigits.length === 6 ? (
                  <>
                    <span>{idDigits.slice(0, 3)}</span>
                    <span>{idDigits.slice(3)}</span>
                  </>
                ) : (
                  <span>{formattedId}</span>
                )}
              </span>
              {host.formattedControlCode && (
                <span
                  className={cn(
                    "inline-flex h-7 w-7 items-center justify-center rounded-[7px] border border-transparent transition-colors",
                    copiedId
                      ? "text-[var(--emerald)] bg-[var(--emerald-soft)] border-[var(--emerald-border)]"
                      : "text-[var(--text-3)] group-hover:bg-[var(--surface-3)] group-hover:text-[var(--text)]",
                  )}
                >
                  <AnimatePresence mode="wait" initial={false}>
                    {copiedId ? (
                      <motion.span
                        key="check"
                        initial={{ scale: 0.6, opacity: 0, rotate: -15 }}
                        animate={{ scale: 1, opacity: 1, rotate: 0 }}
                        exit={{ scale: 0.6, opacity: 0, rotate: 15 }}
                        transition={{ duration: 0.14 }}
                        className="inline-flex items-center justify-center"
                      >
                        <Check size={14} strokeWidth={1.75} aria-hidden />
                      </motion.span>
                    ) : (
                      <motion.span
                        key="copy"
                        initial={{ scale: 0.6, opacity: 0, rotate: -15 }}
                        animate={{ scale: 1, opacity: 1, rotate: 0 }}
                        exit={{ scale: 0.6, opacity: 0, rotate: 15 }}
                        transition={{ duration: 0.14 }}
                        className="inline-flex items-center justify-center"
                      >
                        <Copy size={14} strokeWidth={1.5} aria-hidden />
                      </motion.span>
                    )}
                  </AnimatePresence>
                </span>
              )}
            </button>
          </div>

          <div className="hidden sm:block h-10 w-px bg-[var(--divider)]" aria-hidden />

          {/* 验证方式、刷新周期与验证码 */}
          <div className="flex flex-col gap-1.5 min-w-0">
            <div className="flex flex-wrap items-center gap-2">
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

            <div className="flex flex-wrap items-center gap-3">
              {host.authMode !== "fixedOnly" && (
                <div className="inline-flex items-center gap-1">
                  <span className="font-mono text-[15px] font-semibold tracking-[0.04em] text-[var(--text)] tabular-nums select-text">
                    {tempDisplay}
                  </span>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-6 w-6"
                    title={revealCode ? t("host.codeMask") : t("host.codeReveal")}
                    disabled={!host.formattedTempPairingCode}
                    onClick={() => setRevealCode((v) => !v)}
                  >
                    {revealCode ? (
                      <EyeOff size={13} strokeWidth={1.5} aria-hidden />
                    ) : (
                      <Eye size={13} strokeWidth={1.5} aria-hidden />
                    )}
                  </Button>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-6 w-6"
                    title={t("host.codeRefresh")}
                    disabled={!host.allowRemoteAssist}
                    onClick={() => void run(() => api.hostRefreshPairingCode())}
                  >
                    <RefreshCw size={13} strokeWidth={1.5} aria-hidden />
                  </Button>
                </div>
              )}

              {host.authMode !== "temporaryOnly" && (
                <div className="inline-flex items-center gap-2">
                  <Badge variant={fixedBadgeVariant}>{fixedStatusText}</Badge>
                  <button
                    type="button"
                    className="text-[12px] font-medium text-[var(--text-2)] hover:text-[var(--text)] hover:underline"
                    onClick={() => setFixedModal(true)}
                  >
                    {t("host.fixed.manage")}
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>

        {/* 右侧一键复制并分享（原位 morph 为翡翠绿 已复制 ✓） */}
        <div className="flex shrink-0 items-center">
          <Button
            variant={copiedShare ? "secondary" : "primary"}
            size="md"
            disabled={!host.allowRemoteAssist || !host.formattedControlCode}
            onClick={() => void copyShare()}
            className={cn(
              "min-w-[120px] transition-all duration-150",
              copiedShare &&
                "border-[var(--emerald-border)] bg-[var(--emerald-soft)] text-[var(--emerald)] hover:bg-[var(--emerald-soft)]",
            )}
          >
            <AnimatePresence mode="wait" initial={false}>
              {copiedShare ? (
                <motion.span
                  key="check"
                  initial={{ scale: 0.6, opacity: 0, rotate: -15 }}
                  animate={{ scale: 1, opacity: 1, rotate: 0 }}
                  exit={{ scale: 0.6, opacity: 0, rotate: 15 }}
                  transition={{ duration: 0.14 }}
                  className="inline-flex items-center justify-center"
                >
                  <Check size={14} strokeWidth={1.75} aria-hidden />
                </motion.span>
              ) : (
                <motion.span
                  key="copy"
                  initial={{ scale: 0.6, opacity: 0, rotate: -15 }}
                  animate={{ scale: 1, opacity: 1, rotate: 0 }}
                  exit={{ scale: 0.6, opacity: 0, rotate: 15 }}
                  transition={{ duration: 0.14 }}
                  className="inline-flex items-center justify-center"
                >
                  <Copy size={14} strokeWidth={1.5} aria-hidden />
                </motion.span>
              )}
            </AnimatePresence>
            <span>{copiedShare ? t("host.copied") : t("host.copyShare")}</span>
          </Button>
        </div>
      </div>

      {host.controllers.length > 0 && (
        <div className="controllers-list">
          <span className="host-col-label">{t("host.controllers")}</span>
          {host.controllers.map((c) => (
            <div key={c.sessionId} className="controller-row">
              <div className="controller-info">
                <strong>{c.peer.name || "Controller"}</strong>
                <Badge className="font-mono tabular-nums">{c.safety}</Badge>
                <Badge variant={c.mode === "control" ? "online" : "neutral"}>
                  {t(c.mode === "control" ? "host.mode.control" : "host.mode.watch")}
                </Badge>
                {c.pendingApproval && (
                  <Badge variant="warning">{t("host.approvalPending", { safety: c.safety })}</Badge>
                )}
                {c.upgradeRequested && <Badge variant="warning">{t("host.upgradePending")}</Badge>}
              </div>
              <div className="controller-actions">
                {(c.pendingApproval || c.upgradeRequested) && (
                  <>
                    <Button
                      variant="primary"
                      size="sm"
                      onClick={() => void run(() => api.hostSessionDecision(c.sessionId, "allowControl"))}
                    >
                      {t("host.action.allow")}
                    </Button>
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => void run(() => api.hostSessionDecision(c.sessionId, "allowWatch"))}
                    >
                      {t("host.action.watch")}
                    </Button>
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() => void run(() => api.hostSessionDecision(c.sessionId, "reject"))}
                    >
                      {t("host.action.reject")}
                    </Button>
                  </>
                )}
                {!c.pendingApproval && c.mode === "control" && (
                  <Button
                    variant="secondary"
                    size="sm"
                    onClick={() => void run(() => api.hostSessionDowngradeWatch(c.sessionId))}
                  >
                    {t("host.action.downgrade")}
                  </Button>
                )}
                <Button variant="secondary" size="sm" onClick={() => setPermTarget(c)}>
                  {t("host.action.permissions")}
                </Button>
                <Button
                  variant="ghost"
                  size="sm"
                  className="text-[var(--danger)] hover:text-[var(--danger)]"
                  onClick={() => void run(() => api.hostSessionDisconnect(c.sessionId))}
                >
                  {t("host.action.disconnect")}
                </Button>
              </div>
            </div>
          ))}
        </div>
      )}

      {fixedModal && <FixedCodeModal onClose={() => setFixedModal(false)} />}
      {permTarget && (
        <ControllerPermissionsModal
          controller={permTarget}
          uacAvailable={Boolean(host.uacAvailable)}
          onClose={() => setPermTarget(null)}
          onSave={(perms) => run(() => api.hostSessionGrantPermissions(permTarget.sessionId, perms))}
        />
      )}
    </Card>
  );
}

function ControllerPermissionsModal({
  controller,
  uacAvailable,
  onClose,
  onSave,
}: {
  controller: ControllerInfo;
  uacAvailable: boolean;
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
    <motion.div
      initial={{ opacity: 0 }}
      animate={{ opacity: 1 }}
      transition={{ duration: 0.14, ease: "easeOut" }}
      className="modal-backdrop"
      data-tauri-drag-region="false"
      onMouseDown={() => !busy && onClose()}
    >
      <motion.div
        initial={{ opacity: 0, scale: 0.97 }}
        animate={{ opacity: 1, scale: 1 }}
        transition={{ duration: 0.14, ease: "easeOut" }}
        className="modal"
        role="dialog"
        aria-modal="true"
        onMouseDown={(e) => e.stopPropagation()}
      >
        <h3>
          {controller.peer.name} · {t("host.action.permissions")}
        </h3>
        <div className="perm-grid mt-3.5">
          {keys.map((k) => {
            const uacDisabled = k === "adminUac" && !uacAvailable;
            return (
              <div key={k} className="perm-item">
                <div className="flex flex-col min-w-0">
                  <span>{t(`paired.perm.${k}` as MsgKey)}</span>
                  {uacDisabled && (
                    <span className="text-[11px] leading-tight text-[var(--text-3)]">
                      {t("paired.uacServiceOnly")}
                    </span>
                  )}
                </div>
                <Switch
                  checked={uacDisabled ? false : perms[k]}
                  disabled={busy || uacDisabled}
                  onCheckedChange={(checked) => {
                    if (uacDisabled) return;
                    setPerms((p) => ({ ...p, [k]: checked }));
                  }}
                />
              </div>
            );
          })}
        </div>
        {OS === "win" && uacAvailable && perms.adminUac && (
          <div className="uu-banner-warn mt-3">
            <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
            <span>{t("paired.uacWarning")}</span>
          </div>
        )}
        <div className="modal-actions">
          <Button variant="ghost" size="sm" disabled={busy} onClick={onClose}>
            {t("confirm.cancel")}
          </Button>
          <Button
            variant="primary"
            size="sm"
            loading={busy}
            onClick={() => {
              setBusy(true);
              void onSave(perms).finally(() => onClose());
            }}
          >
            {t("devices.saveMeta")}
          </Button>
        </div>
      </motion.div>
    </motion.div>
  );
}

function PartnerConnectCard() {
  const t = useT();
  const draft = useStore((s) => s.draft);
  const server = useStore((s) => s.server);
  const [shakeCount, setShakeCount] = useState(0);
  const [invalidFlash, setInvalidFlash] = useState(false);
  const [connectSuccess, setConnectSuccess] = useState(false);
  const flashTimer = useRef<number | undefined>(undefined);
  const successTimer = useRef<number | undefined>(undefined);
  const mountedRef = useRef(true);
  const prevErrorRef = useRef<unknown>(null);

  const triggerShake = useCallback(() => {
    setShakeCount((c) => c + 1);
    setInvalidFlash(true);
    clearTimeout(flashTimer.current);
    flashTimer.current = window.setTimeout(() => setInvalidFlash(false), 650);
  }, []);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      clearTimeout(flashTimer.current);
      clearTimeout(successTimer.current);
    };
  }, []);

  // 连接报错时触发轻量横向抖动与红框提示
  useEffect(() => {
    if (draft?.error && draft.error !== prevErrorRef.current) {
      triggerShake();
    }
    prevErrorRef.current = draft?.error ?? null;
  }, [draft?.error, triggerShake]);

  if (!draft) return null;
  const codeDigits = normalizeCodeDigits(draft.code);
  const validCode = isValidControlCode(codeDigits);
  const needsPairing =
    draft.error?.kind === "pairingRequired" ||
    draft.error?.kind === "pairingFailed" ||
    draft.error?.kind === "pairingUnavailable" ||
    draft.error?.kind === "hostKeyChanged";

  const submit = async (e?: React.FormEvent) => {
    e?.preventDefault();
    if (draft.busy || connectSuccess) return;
    if (!validCode) {
      triggerShake();
      return;
    }
    clearTimeout(successTimer.current);
    setConnectSuccess(true);
    await new Promise<void>((resolve) => {
      successTimer.current = window.setTimeout(resolve, 220);
    });
    if (!mountedRef.current) return;
    setConnectSuccess(false);
    await openSession(codeDigits, undefined, {
      pairing: draft.pairing.trim() || null,
      mode: draft.mode,
    });
  };

  return (
    <Card padding="md" className="flex flex-col gap-3.5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-[15px] font-semibold text-[var(--text)]">{t("partner.title")}</h2>
        <SegmentedControl<SessionMode>
          size="sm"
          ariaLabel={t("partner.title")}
          value={draft.mode}
          options={[
            { value: "control", label: t("partner.modeControl") },
            { value: "watch", label: t("partner.modeWatch") },
          ]}
          onChange={(mode) => store.patchDraft({ mode })}
        />
      </div>

      <motion.form
        key={shakeCount}
        initial={shakeCount > 0 ? { x: 0 } : false}
        animate={shakeCount > 0 ? { x: [0, -5, 5, -4, 4, -2, 0] } : undefined}
        transition={{ duration: 0.32, ease: "easeOut" }}
        className={cn(
          "flex h-12 w-full items-center rounded-[12px] border border-[var(--border)] bg-[var(--surface-0)] pl-3.5 pr-1.5 transition-colors duration-150",
          "focus-within:border-[var(--text-2)] focus-within:bg-[var(--surface-1)]",
          (invalidFlash || needsPairing) && "border-[var(--danger)] focus-within:border-[var(--danger)]",
        )}
        onSubmit={(e) => void submit(e)}
      >
        <Monitor size={16} strokeWidth={1.5} className="shrink-0 text-[var(--text-3)]" aria-hidden />
        <input
          type="text"
          aria-label={t("partner.idLabel")}
          value={draft.code}
          placeholder={t("partner.idPlaceholder")}
          disabled={draft.busy}
          autoComplete="off"
          className={cn(
            "h-full min-w-0 flex-1 bg-transparent px-2.5 font-mono text-[14px] font-medium tracking-[0.04em] text-[var(--text)] tabular-nums select-text outline-none",
            "placeholder:font-sans placeholder:text-[13px] placeholder:font-normal placeholder:tracking-normal placeholder:text-[var(--text-3)]",
            "disabled:cursor-not-allowed disabled:opacity-55",
          )}
          onPaste={(e) => {
            const txt = e.clipboardData?.getData("text");
            if (!txt) return;
            const parsed = parseInviteText(txt);
            if (parsed) {
              e.preventDefault();
              store.patchDraft({
                code: parsed.code,
                ...(parsed.pairing ? { pairing: parsed.pairing } : {}),
                error: null,
              });
            }
          }}
          onChange={(e) => {
            setInvalidFlash(false);
            store.patchDraft({ code: normalizeCodeDigits(e.target.value), error: null });
          }}
        />

        <div className="h-5 w-px shrink-0 bg-[var(--divider)]" aria-hidden />

        <input
          type="text"
          aria-label={t("partner.codeLabel")}
          value={draft.pairing}
          placeholder={t("partner.codePlaceholder")}
          maxLength={64}
          disabled={draft.busy}
          autoComplete="off"
          className={cn(
            "h-full w-[150px] sm:w-[210px] min-w-0 shrink-0 bg-transparent px-3 text-[13px] text-[var(--text)] select-text outline-none",
            "placeholder:text-[var(--text-3)] disabled:cursor-not-allowed disabled:opacity-55",
          )}
          onChange={(e) => {
            setInvalidFlash(false);
            store.patchDraft({ pairing: e.target.value, error: null });
          }}
        />

        <Button
          type="submit"
          variant={connectSuccess ? "secondary" : "primary"}
          size="sm"
          disabled={draft.busy || connectSuccess}
          loading={draft.busy && !connectSuccess}
          className={cn(
            "h-9 shrink-0 rounded-[8px] px-4 text-[13px]",
            connectSuccess &&
              "border-[var(--emerald-border)] bg-[var(--emerald-soft)] text-[var(--emerald)] hover:bg-[var(--emerald-soft)] disabled:opacity-100",
          )}
        >
          <AnimatePresence mode="wait" initial={false}>
            {connectSuccess && (
              <motion.span
                key="connect-check"
                initial={{ scale: 0.6, opacity: 0, rotate: -15 }}
                animate={{ scale: 1, opacity: 1, rotate: 0 }}
                exit={{ scale: 0.6, opacity: 0, rotate: 15 }}
                transition={{ duration: 0.14 }}
                className="inline-flex items-center justify-center"
              >
                <Check size={14} strokeWidth={1.75} aria-hidden />
              </motion.span>
            )}
          </AnimatePresence>
          <span>
            {draft.busy
              ? t(server.state === "connected" ? "connect.busy" : "connect.waitServer")
              : t("connect.go")}
          </span>
        </Button>
      </motion.form>

      {draft.error && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{problemText(draft.error)}</span>
        </div>
      )}
    </Card>
  );
}

function SavedDevicesGrid() {
  const t = useT();
  const devices = useStore((s) => s.devices);
  const sessions = useStore((s) => s.sessions);
  const draft = useStore((s) => s.draft);
  const [confirmClear, setConfirmClear] = useState(false);

  // 按设备控制码去重，保留最近一条记录
  const deduped = useMemo(() => {
    const seen = new Set<string>();
    return devices.filter((d) => {
      if (seen.has(d.code)) return false;
      seen.add(d.code);
      return true;
    });
  }, [devices]);

  if (deduped.length === 0) return null;

  return (
    <section className="flex flex-col gap-3">
      <div className="flex items-center justify-between gap-2 px-0.5">
        <div className="flex items-center gap-2">
          <h2 className="text-[13.5px] font-semibold text-[var(--text)]">{t("devices.title")}</h2>
          <Badge className="px-2 py-0 text-[11px]">{deduped.length}</Badge>
        </div>
        <Button
          variant="ghost"
          size="sm"
          className="h-7 px-2 text-[12px] text-[var(--text-3)] hover:text-[var(--danger)]"
          onClick={() => setConfirmClear(true)}
        >
          <Trash2 size={13} strokeWidth={1.5} aria-hidden />
          <span>{t("partner.clearRecent")}</span>
        </Button>
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {deduped.map((d) => {
          const live = sessions.some((s) => s.code === d.code && s.state === "live");
          return (
            <Card
              key={d.code}
              padding="sm"
              className="min-w-0 w-full flex flex-col justify-between gap-3 transition-colors duration-150 hover:border-[var(--border-strong)]"
            >
              <div className="flex items-start justify-between gap-2 min-w-0">
                <div className="flex items-start gap-2.5 min-w-0 flex-1">
                  <span className="mt-0.5 inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[8px] border border-[var(--border)] bg-[var(--surface-0)] text-[var(--text-2)]">
                    <PlatformIcon os={d.os} />
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-1.5 min-w-0">
                      {live && (
                        <span
                          className="h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--emerald)]"
                          title={t("devices.statusConnected")}
                        />
                      )}
                      <span className="truncate text-[13.5px] font-semibold text-[var(--text)]">
                        {deviceTitle(d)}
                      </span>
                    </div>
                    <div className="mt-0.5 font-mono text-[11.5px] text-[var(--text-3)] tabular-nums truncate">
                      {fmtCode(d.code)}
                      {d.os ? ` · ${d.os}` : ""}
                    </div>
                  </div>
                </div>

                <div className="flex shrink-0 items-center gap-0.5">
                  <Button
                    variant="ghost"
                    size="icon"
                    className={cn("h-7 w-7", d.starred && "text-amber-500 hover:text-amber-500")}
                    title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                    onClick={() => void starDevice(d.code, !d.starred)}
                  >
                    <Star
                      size={13.5}
                      strokeWidth={1.5}
                      fill={d.starred ? "currentColor" : "none"}
                      aria-hidden
                    />
                  </Button>
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-7 w-7 text-[var(--text-3)] hover:text-[var(--danger)]"
                    title={t("devices.forget")}
                    onClick={() => void removeRecentDevice(d.code)}
                  >
                    <X size={13.5} strokeWidth={1.5} aria-hidden />
                  </Button>
                </div>
              </div>

              <div className="flex items-center gap-1.5 border-t border-[var(--divider)] pt-2.5">
                <Button
                  variant="primary"
                  size="sm"
                  className="h-7 flex-1 px-2.5 text-[12px]"
                  disabled={Boolean(draft?.busy)}
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "control" })}
                >
                  <Play size={12} strokeWidth={1.5} aria-hidden />
                  <span>{t("devices.actionControl")}</span>
                </Button>
                <Button
                  variant="secondary"
                  size="sm"
                  className="h-7 px-2.5 text-[12px]"
                  disabled={Boolean(draft?.busy)}
                  onClick={() => void openSession(d.code, d.quality ?? undefined, { mode: "watch" })}
                >
                  <Eye size={12} strokeWidth={1.5} aria-hidden />
                  <span>{t("devices.actionWatch")}</span>
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  disabled
                  className="h-7 w-7 text-[var(--text-3)]"
                  title={`${t("devices.filesAction")} · ${t("devices.comingSoon")}`}
                  aria-label={`${t("devices.filesAction")} (${t("devices.comingSoon")})`}
                >
                  <FolderOpen size={13} strokeWidth={1.5} aria-hidden />
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  disabled
                  className="h-7 w-7 text-[var(--text-3)]"
                  title={`${t("devices.terminalAction")} · ${t("devices.comingSoon")}`}
                  aria-label={`${t("devices.terminalAction")} (${t("devices.comingSoon")})`}
                >
                  <Terminal size={13} strokeWidth={1.5} aria-hidden />
                </Button>
              </div>
            </Card>
          );
        })}
      </div>

      <AnimatePresence>
        {confirmClear && (
          <motion.div
            key="clear-recent-backdrop"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            transition={{ duration: 0.14, ease: "easeOut" }}
            className="modal-backdrop"
            data-tauri-drag-region="false"
            onMouseDown={() => setConfirmClear(false)}
          >
            <motion.div
              key="clear-recent-modal"
              initial={{ opacity: 0, scale: 0.97 }}
              animate={{ opacity: 1, scale: 1 }}
              exit={{ opacity: 0, scale: 0.97 }}
              transition={{ duration: 0.14, ease: "easeOut" }}
              className="modal"
              role="dialog"
              aria-modal="true"
              onMouseDown={(e) => e.stopPropagation()}
            >
              <h3>{t("partner.clearRecent")}</h3>
              <p>{t("partner.clearRecentConfirm")}</p>
              <div className="modal-actions">
                <Button variant="ghost" size="sm" onClick={() => setConfirmClear(false)}>
                  {t("confirm.cancel")}
                </Button>
                <Button
                  variant="danger"
                  size="sm"
                  onClick={() => {
                    setConfirmClear(false);
                    void clearRecentDevices();
                  }}
                >
                  {t("partner.clearRecent")}
                </Button>
              </div>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>
    </section>
  );
}
