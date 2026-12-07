// 网页版用不了时的说明页。
//
// 浏览器只在安全的页面（HTTPS 或 localhost）上提供 WebCodecs、AudioWorklet、剪贴板这些功能；
// 画面在 Worker 里解码、绘制，还要 OffscreenCanvas。
// airhand-web 在同一个端口上同时支持 HTTP 和 HTTPS，所以只要把地址换成 https:// 就行。
import { AlertTriangle } from "lucide-react";
import { api } from "../lib/api";
import { useT } from "../lib/i18n";
import { LangSwitch } from "./AppMenu";
import { Card } from "./ui/Card";

export type Unsupported = "insecure" | "noWebCodecs";

export function webUnsupported(): Unsupported | null {
  if (api.kind !== "web") return null;
  if (!window.isSecureContext) return "insecure";
  if (typeof VideoDecoder === "undefined" || typeof OffscreenCanvas === "undefined") return "noWebCodecs";
  return null;
}

export function WebUnsupported({ reason }: { reason: Unsupported }) {
  const t = useT();
  const https = new URL(location.href);
  https.protocol = "https:";
  return (
    <div className="app">
      <main className="main">
        <div className="flex flex-1 min-h-0 items-center justify-center p-6 overflow-y-auto">
          <Card padding="lg" className="w-full max-w-[500px] flex flex-col items-center gap-4 text-center">
            <div className="hero-icon">
              <AlertTriangle size={24} strokeWidth={1.5} aria-hidden />
            </div>
            {reason === "insecure" ? (
              <>
                <h1 className="text-[19px] font-semibold text-[var(--text)]">{t("web.insecure.title")}</h1>
                <p className="text-[13px] leading-relaxed text-[var(--text-2)]">{t("web.insecure.body")}</p>
              </>
            ) : (
              <>
                <h1 className="text-[19px] font-semibold text-[var(--text)]">{t("web.unsupported.title")}</h1>
                <p className="text-[13px] leading-relaxed text-[var(--text-2)]">{t("web.unsupported.body")}</p>
              </>
            )}
            {reason === "insecure" && (
              <>
                <a
                  className="inline-flex items-center justify-center w-full rounded-[8px] px-4 py-2.5 text-[13.5px] font-semibold bg-[var(--cta-bg)] text-[var(--cta-fg)] hover:bg-[var(--cta-hover)] break-all select-text"
                  href={https.href}
                >
                  {https.href}
                </a>
                <p className="text-[12px] text-[var(--text-2)]">{t("web.insecure.cert")}</p>
              </>
            )}
            <div className="pt-1">
              <LangSwitch />
            </div>
          </Card>
        </div>
      </main>
    </div>
  );
}
