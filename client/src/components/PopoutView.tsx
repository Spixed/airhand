// 弹出窗口里的界面（对方的一个显示器放在单独的窗口里，见 lib/popout.ts）：主窗口的 React 用 portal 渲染进那个窗口，
// 事件、状态都和主窗口共用。平时是窗口顶上的一条工具栏；全屏时和主窗口一样悬浮在顶端，鼠标碰到屏幕顶端时出现
// （useToolbarReveal）。这里只有这个窗口自己的操作：全屏、放回主窗口；画质、声音、键盘这些还在主窗口的工具栏里。
import { useEffect, useRef } from "react";
import { createPortal } from "react-dom";
import { AlertTriangle, ArrowDownLeft, Maximize2, Minimize2 } from "lucide-react";
import { t, useT } from "../lib/i18n";
import { sessionStateText } from "../lib/messages";
import type { Popout } from "../lib/popout";
import type { RemoteSession } from "../lib/session";
import { useSession, useSessionTitle, useStore } from "../lib/store";
import { useToolbarReveal } from "./SessionView";
import { cn } from "./ui/cn";

/** 所有会话的弹出窗口里的界面 */
export function Popouts() {
  const sessions = useStore((st) => st.sessions);
  return (
    <>
      {sessions.map((s) => (
        <SessionPopouts key={s.id} s={s} />
      ))}
    </>
  );
}

function SessionPopouts({ s }: { s: RemoteSession }) {
  useSession(s);
  return (
    <>
      {s.popoutWindows.map(({ display, popout, gamePaused }) =>
        createPortal(
          <PopoutView s={s} p={popout} display={display} gamePaused={gamePaused} />,
          popout.ui,
          popout.label,
        ),
      )}
    </>
  );
}

function PopoutView({ s, p, display, gamePaused }: { s: RemoteSession; p: Popout; display: number; gamePaused: boolean }) {
  // 订阅语言切换（文案直接用导入的 t）
  useT();
  const host = useSessionTitle(s);
  const title = `${host} · ${t("session.display", { n: display + 1 })}`;
  // 窗口标题（桌面版由 Rust 同步到系统标题栏）
  useEffect(() => p.setTitle(title), [p, title]);
  const fullscreen = p.fullscreen;
  const bar = useRef<HTMLElement>(null);
  const [revealed, setRevealed] = useToolbarReveal(fullscreen, bar, p.win, "top");
  const live = s.state === "live";
  const st = s.stats;
  const rtt = st.rttMs != null ? Math.round(st.rttMs) : null;

  return (
    <>
      {fullscreen && <div className="hot-edge" />}
      {fullscreen && !revealed && (
        <button type="button" className="fullscreen-grabber" onClick={() => setRevealed(true)}>
          <span className="dot live" />
          <span>{title}</span>
        </button>
      )}
      <header ref={bar} className={cn("popout-bar", revealed && "revealed")}>
        <span className={cn("dot", s.state)} />
        <span className="popout-title ellipsis">{title}</span>
        <span className="popout-stats tabular-nums">
          {live ? `${Math.round(st.fps)} fps · ${rtt != null ? rtt : "—"} ms` : sessionStateText(s)}
        </span>
        <button
          type="button"
          className={cn("tb-btn icon", fullscreen && "on")}
          title={fullscreen ? t("session.exitFullscreen") : t("session.fullscreen")}
          // 在这个窗口里的点击里进入全屏：浏览器只在用户操作里让网页全屏
          onClick={() => void p.setFullscreen(!fullscreen)}
        >
          {fullscreen ? <Minimize2 size={15} strokeWidth={1.5} aria-hidden /> : <Maximize2 size={15} strokeWidth={1.5} aria-hidden />}
        </button>
        <button
          type="button"
          className="tb-btn icon"
          title={t("session.popIn")}
          onClick={() => {
            s.dockDisplay(display);
            window.focus();
            s.focus();
          }}
        >
          <ArrowDownLeft size={15} strokeWidth={1.5} aria-hidden />
        </button>
      </header>
      {!live && (
        <div className="stage-overlay">
          <div className="overlay-card">
            {s.state === "closed" ? <AlertTriangle size={26} strokeWidth={1.5} aria-hidden /> : <span className="spinner large" />}
            <div className="overlay-title">{sessionStateText(s)}</div>
            {s.state === "closed" && <div className="muted small">{t("session.popoutClosedHint")}</div>}
          </div>
        </div>
      )}
      {live && gamePaused && <div className="lock-hint">{t("session.clickToLock")}</div>}
    </>
  );
}
