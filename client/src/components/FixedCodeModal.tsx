import { useEffect, useId, useState } from "react";
import { AlertTriangle } from "lucide-react";
import { motion } from "motion/react";
import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { errorText } from "../lib/messages";
import { BACKDROP_MOTION, MODAL_MOTION, useReducedMotionSpring } from "../lib/motion-physics";
import { Button } from "./ui/Button";
import { Input } from "./ui/Input";
import { Switch } from "./ui/Switch";

export function FixedCodeModal({ onClose }: { onClose: () => void }) {
  const t = useT();
  const [code, setCode] = useState("");
  const [allowPermanent, setAllowPermanent] = useState(false);
  const [confirmPermanent, setConfirmPermanent] = useState(false);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const permId = useId();
  const { reduced, snappy, morph } = useReducedMotionSpring();

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !busy) onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [busy, onClose]);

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
      <motion.div
        initial={BACKDROP_MOTION.initial}
        animate={BACKDROP_MOTION.animate}
        exit={BACKDROP_MOTION.exit}
        transition={snappy}
        className="modal-backdrop"
        data-tauri-drag-region="false"
        onMouseDown={() => !busy && onClose()}
      >
        <motion.div
          key="fixed-code-confirm"
          initial={reduced ? { opacity: 0 } : MODAL_MOTION.initial}
          animate={MODAL_MOTION.animate}
          exit={reduced ? { opacity: 0 } : MODAL_MOTION.exit}
          transition={morph}
          className="modal"
          role="dialog"
          aria-modal="true"
          onMouseDown={(e) => e.stopPropagation()}
        >
          <div className="modal-icon">
            <AlertTriangle size={18} strokeWidth={1.5} aria-hidden />
          </div>
          <h3>{t("host.fixed.permanentRiskTitle")}</h3>
          <p>{t("host.fixed.permanentRiskBody")}</p>
          {err && (
            <div className="error-box left mt-3" role="alert">
              <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
              <span>{err}</span>
            </div>
          )}
          <div className="modal-actions">
            <Button variant="ghost" disabled={busy} onClick={() => setConfirmPermanent(false)}>
              {t("confirm.cancel")}
            </Button>
            <Button variant="danger" loading={busy} onClick={() => void submit(false)}>
              {t("host.fixed.save")}
            </Button>
          </div>
        </motion.div>
      </motion.div>
    );
  }

  return (
    <motion.div
      initial={BACKDROP_MOTION.initial}
      animate={BACKDROP_MOTION.animate}
      exit={BACKDROP_MOTION.exit}
      transition={snappy}
      className="modal-backdrop"
      data-tauri-drag-region="false"
      onMouseDown={() => !busy && onClose()}
    >
      <motion.div
        key="fixed-code-edit"
        initial={reduced ? { opacity: 0 } : MODAL_MOTION.initial}
        animate={MODAL_MOTION.animate}
        exit={reduced ? { opacity: 0 } : MODAL_MOTION.exit}
        transition={morph}
        className="modal"
        role="dialog"
        aria-modal="true"
        onMouseDown={(e) => e.stopPropagation()}
      >
        <h3>{t("host.fixed.title")}</h3>
        <div className="mt-3 flex flex-col gap-3">
          <label className="host-col">
            <span className="host-col-label">{t("host.fixed.label")}</span>
            <Input
              type="password"
              value={code}
              maxLength={64}
              placeholder={t("host.fixed.placeholder")}
              autoFocus
              disabled={busy}
              onChange={(e) => setCode(e.target.value)}
            />
          </label>
          <div className="flex items-center justify-between gap-3 rounded-[8px] border border-[var(--border)] bg-[var(--surface-2)] px-3 py-2">
            <label htmlFor={permId} className="text-[13px] text-[var(--text)] cursor-pointer select-none">
              {t("host.fixed.permanentCheck")}
            </label>
            <Switch
              id={permId}
              checked={allowPermanent}
              disabled={busy}
              onCheckedChange={setAllowPermanent}
            />
          </div>
          {err && (
            <div className="error-box left" role="alert">
              <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
              <span>{err}</span>
            </div>
          )}
        </div>
        <div className="modal-actions">
          <Button variant="ghost" size="sm" disabled={busy} onClick={() => void submit(true)}>
            {t("host.fixed.clear")}
          </Button>
          <span className="flex-1" />
          <Button variant="ghost" size="sm" disabled={busy} onClick={onClose}>
            {t("confirm.cancel")}
          </Button>
          <Button
            variant="primary"
            size="sm"
            loading={busy}
            disabled={code.trim().length < 8}
            onClick={() => {
              if (allowPermanent) setConfirmPermanent(true);
              else void submit(false);
            }}
          >
            {t("host.fixed.save")}
          </Button>
        </div>
      </motion.div>
    </motion.div>
  );
}
