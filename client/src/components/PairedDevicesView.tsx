import { useEffect, useState } from "react";
import { AlertTriangle, ShieldCheck, Star } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { api, type PairedDevice, type SessionPermissions } from "../lib/api";
import { type MsgKey, useLang, useT } from "../lib/i18n";
import { errorText } from "../lib/messages";
import { BACKDROP_MOTION, MODAL_MOTION, useReducedMotionSpring } from "../lib/motion-physics";
import { OS } from "../lib/platform";
import { store, useStore } from "../lib/store";
import { Badge } from "./ui/Badge";
import { Button } from "./ui/Button";
import { Card } from "./ui/Card";
import { cn } from "./ui/cn";
import { Input } from "./ui/Input";
import { Switch } from "./ui/Switch";

const PERM_KEYS: (keyof SessionPermissions)[] = OS === "win"
  ? ["watch", "control", "clipboard", "files", "terminal", "privacy", "adminUac"]
  : ["watch", "control", "clipboard", "files", "terminal", "privacy"];

export function PairedDevicesView() {
  const t = useT();
  const lang = useLang();
  const hostState = useStore((s) => s.hostState);
  const app = useStore((s) => s.app);
  const uacAvailable = Boolean(hostState?.uacAvailable ?? app?.uacAvailable);
  const [list, setList] = useState<PairedDevice[]>(hostState?.pairedDevices ?? []);
  const [notes, setNotes] = useState<Record<string, string>>({});
  const [err, setErr] = useState<string | null>(null);
  const [confirmForgetAll, setConfirmForgetAll] = useState(false);
  const [confirmRevoke, setConfirmRevoke] = useState<PairedDevice | null>(null);
  const { reduced, snappy, morph } = useReducedMotionSpring();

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
    <div className="mx-auto flex w-full max-w-[960px] flex-col gap-5">
      <div className="page-head">
        <div>
          <h1>{t("paired.title")}</h1>
          <p className="page-subtitle">{t("paired.subtitle")}</p>
        </div>
        {list.length > 0 && (
          <Button
            variant="secondary"
            size="sm"
            className="text-[var(--danger)] hover:text-[var(--danger)]"
            onClick={() => setConfirmForgetAll(true)}
          >
            {t("paired.forgetAll")}
          </Button>
        )}
      </div>

      {err && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{err}</span>
        </div>
      )}

      {list.length === 0 ? (
        <Card className="empty-state-card">
          <div className="empty-state-icon">
            <ShieldCheck size={26} strokeWidth={1.5} aria-hidden />
          </div>
          <h2 className="empty-state-title">{t("paired.empty")}</h2>
          <p className="empty-state-desc">{t("paired.emptyDesc")}</p>
          <Button variant="primary" size="sm" onClick={() => store.setNav("assist")}>
            {t("empty.goAssist")}
          </Button>
        </Card>
      ) : (
        <div className="flex flex-col gap-3.5">
          {list.map((d) => {
            const noteVal = notes[d.key] ?? d.note;
            const enabledCount = PERM_KEYS.filter((k) =>
              k === "adminUac" ? uacAvailable && d.permissions[k] : d.permissions[k],
            ).length;
            return (
              <Card key={d.key} padding="md" className="flex flex-col gap-3.5">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2">
                      <h2 className="text-[15px] font-semibold text-[var(--text)]">
                        {d.name || d.key.slice(0, 10)}
                      </h2>
                      <Badge variant="online" dot>
                        {t("paired.trustedBadge")}
                      </Badge>
                      <Badge>{t("paired.permSummary", { count: enabledCount })}</Badge>
                      {OS === "win" && uacAvailable && d.permissions.adminUac && (
                        <Badge variant="warning">{t("paired.uacBadge")}</Badge>
                      )}
                      <span className="font-mono text-[11.5px] text-[var(--text-3)] tabular-nums">
                        {d.key.slice(0, 12)}…
                      </span>
                    </div>
                    <div className="mt-1 flex flex-wrap gap-3.5 text-[12px] text-[var(--text-3)] tabular-nums">
                      <span>{t("paired.firstPaired", { time: formatTime(d.since) })}</span>
                      <span>{t("paired.lastConnected", { time: formatTime(d.lastConnected) })}</span>
                    </div>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <Button
                      variant="ghost"
                      size="icon"
                      className={cn("h-8 w-8", d.starred && "text-amber-500 hover:text-amber-500")}
                      title={t(d.starred ? "partner.starRemove" : "partner.starAdd")}
                      onClick={() => void run(() => api.hostPairedUpdate(d.key, { starred: !d.starred }))}
                    >
                      <Star size={15} strokeWidth={1.5} fill={d.starred ? "currentColor" : "none"} aria-hidden />
                    </Button>
                    <Button
                      variant="ghost"
                      size="sm"
                      className="text-[var(--danger)] hover:text-[var(--danger)]"
                      onClick={() => setConfirmRevoke(d)}
                    >
                      {t("paired.revoke")}
                    </Button>
                  </div>
                </div>

                <div className="flex items-center gap-2 max-w-[420px]">
                  <Input
                    value={noteVal}
                    placeholder={t("paired.notePlaceholder")}
                    onChange={(e) => setNotes((prev) => ({ ...prev, [d.key]: e.target.value }))}
                  />
                  {noteVal !== d.note && (
                    <Button
                      variant="primary"
                      size="sm"
                      onClick={() => void run(() => api.hostPairedUpdate(d.key, { note: noteVal }))}
                    >
                      {t("devices.saveMeta")}
                    </Button>
                  )}
                </div>

                <div className="perm-grid">
                  {PERM_KEYS.map((k) => {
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
                          checked={uacDisabled ? false : d.permissions[k]}
                          disabled={uacDisabled}
                          onCheckedChange={(checked) => {
                            if (uacDisabled) return;
                            void run(() =>
                              api.hostPairedUpdate(d.key, {
                                permissions: { ...d.permissions, [k]: checked },
                              }),
                            );
                          }}
                        />
                      </div>
                    );
                  })}
                </div>

                {OS === "win" && uacAvailable && d.permissions.adminUac && (
                  <div className="uu-banner-warn">
                    <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
                    <span>{t("paired.uacWarning")}</span>
                  </div>
                )}
              </Card>
            );
          })}
        </div>
      )}

      <AnimatePresence>
        {confirmRevoke && (
          <motion.div
            key="revoke-backdrop"
            initial={BACKDROP_MOTION.initial}
            animate={BACKDROP_MOTION.animate}
            exit={BACKDROP_MOTION.exit}
            transition={snappy}
            className="modal-backdrop"
            data-tauri-drag-region="false"
            onMouseDown={() => setConfirmRevoke(null)}
          >
            <motion.div
              key="revoke-modal"
              initial={reduced ? { opacity: 0 } : MODAL_MOTION.initial}
              animate={MODAL_MOTION.animate}
              exit={reduced ? { opacity: 0 } : MODAL_MOTION.exit}
              transition={morph}
              className="modal"
              role="dialog"
              aria-modal="true"
              onMouseDown={(e) => e.stopPropagation()}
            >
              <h3>{t("paired.revoke")}</h3>
              <p>{t("paired.revokeConfirm", { name: confirmRevoke.note || confirmRevoke.name })}</p>
              <div className="modal-actions">
                <Button variant="ghost" size="sm" onClick={() => setConfirmRevoke(null)}>
                  {t("confirm.cancel")}
                </Button>
                <Button
                  variant="danger"
                  size="sm"
                  onClick={() => {
                    const k = confirmRevoke.key;
                    setConfirmRevoke(null);
                    void run(() => api.hostPairedRevoke(k));
                  }}
                >
                  {t("paired.revoke")}
                </Button>
              </div>
            </motion.div>
          </motion.div>
        )}

        {confirmForgetAll && (
          <motion.div
            key="forget-all-backdrop"
            initial={BACKDROP_MOTION.initial}
            animate={BACKDROP_MOTION.animate}
            exit={BACKDROP_MOTION.exit}
            transition={snappy}
            className="modal-backdrop"
            data-tauri-drag-region="false"
            onMouseDown={() => setConfirmForgetAll(false)}
          >
            <motion.div
              key="forget-all-modal"
              initial={reduced ? { opacity: 0 } : MODAL_MOTION.initial}
              animate={MODAL_MOTION.animate}
              exit={reduced ? { opacity: 0 } : MODAL_MOTION.exit}
              transition={morph}
              className="modal"
              role="dialog"
              aria-modal="true"
              onMouseDown={(e) => e.stopPropagation()}
            >
              <h3>{t("paired.forgetAll")}</h3>
              <p>{t("paired.forgetAllConfirm")}</p>
              <div className="modal-actions">
                <Button variant="ghost" size="sm" onClick={() => setConfirmForgetAll(false)}>
                  {t("confirm.cancel")}
                </Button>
                <Button
                  variant="danger"
                  size="sm"
                  onClick={() => {
                    setConfirmForgetAll(false);
                    void run(() => api.hostForgetPaired());
                  }}
                >
                  {t("paired.forgetAll")}
                </Button>
              </div>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
