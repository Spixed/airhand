// 关闭控制台之前的确认：会断开所有会话。
import { useEffect } from "react";
import { Power } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { quit } from "../lib/actions";
import { useT } from "../lib/i18n";
import { store, useStore } from "../lib/store";
import { Button } from "./ui/Button";

export function ConfirmDialog() {
  const t = useT();
  const c = useStore((s) => s.confirm);

  useEffect(() => {
    if (!c) return;
    const esc = (e: KeyboardEvent) => {
      if (e.key === "Escape") store.setConfirm(null);
    };
    window.addEventListener("keydown", esc);
    return () => window.removeEventListener("keydown", esc);
  }, [c]);

  const cancel = () => store.setConfirm(null);

  return (
    <AnimatePresence>
      {c && (
        <motion.div
          key="confirm-backdrop"
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: 0.14, ease: "easeOut" }}
          className="modal-backdrop"
          data-tauri-drag-region="false"
          onPointerDown={(e) => e.target === e.currentTarget && cancel()}
        >
          <motion.div
            key="confirm-dialog"
            initial={{ opacity: 0, scale: 0.97 }}
            animate={{ opacity: 1, scale: 1 }}
            exit={{ opacity: 0, scale: 0.97 }}
            transition={{ duration: 0.14, ease: "easeOut" }}
            className="modal"
            role="alertdialog"
            aria-modal="true"
            aria-labelledby="confirm-title"
          >
            <div className="modal-icon">
              <Power size={18} strokeWidth={1.5} aria-hidden />
            </div>
            <h3 id="confirm-title">{t(`confirm.${c.kind}.title`)}</h3>
            <p>{t(`confirm.${c.kind}.body`, { n: c.sessions })}</p>
            <div className="modal-actions">
              <Button variant="ghost" onClick={cancel}>
                {t("confirm.cancel")}
              </Button>
              {/* 默认焦点在这里：Enter 确认，Esc 取消 */}
              <Button variant="danger" autoFocus onClick={() => void quit()}>
                {t(`confirm.${c.kind}.ok`)}
              </Button>
            </div>
          </motion.div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}
