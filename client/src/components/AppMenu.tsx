// 侧边栏底部的服务器状态胶囊 & 设置/更新公共组件：
// * 服务器状态（ServerIndicator）：低调胶囊（状态圆点 + 在线状态/地址），点击打开服务器配置与详情浮层（ServerPanel / ServerForm）；
// * 自动更新（UpdateGroup）、语言切换（LangSwitch）、路径复制（CopyButton）、快捷键列表（Keys）。
import { useCallback, useEffect, useId, useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { AlertTriangle, Pencil, RefreshCw, Server } from "lucide-react";
import { Check as CheckData, Copy as CopyData } from "lucide";
import { AnimatePresence, motion } from "motion/react";
import { api, toProblem, type Problem, type ServerConfig, type UpdateChannel, type UpdateSource, type UpdateStatus } from "../lib/api";
import { focusActive } from "../lib/actions";
import { setLang, t, useLang, useT, type Lang } from "../lib/i18n";
import { problemText, updateProblemText } from "../lib/messages";
import { useReducedMotionSpring } from "../lib/motion-physics";
import { normalizeFingerprint, validServer } from "../lib/server-config";
import { serverStatus, store, useStore } from "../lib/store";
import { Popover, type PopoverPlacement } from "./Popover";
import { Badge } from "./ui/Badge";
import { Button } from "./ui/Button";
import { cn } from "./ui/cn";
import { Input, Textarea } from "./ui/Input";
import { MorphIcon } from "./ui/MorphIcon";
import { SegmentedControl } from "./ui/SegmentedControl";
import { Switch } from "./ui/Switch";

/** 弹出层的开关：关掉后键盘回到远程画面 */
function useMenu() {
  const [open, setOpen] = useState(false);
  const close = useCallback(() => {
    setOpen(false);
    focusActive();
  }, []);
  const toggle = useCallback(() => setOpen((o) => !o), []);
  return { open, close, toggle };
}

// ───────────────────────── 自动更新 ─────────────────────────

const CHANNELS: UpdateChannel[] = ["stable", "prerelease"];
const UPDATE_SOURCES: UpdateSource[] = ["auto", "github", "custom"];

function validMirrorInput(raw: string): string | null {
  const trimmed = raw.trim().replace(/\/+$/, "");
  if (!trimmed) return "";
  try {
    const u = new URL(trimmed);
    if ((u.protocol === "https:" || u.protocol === "http:") && u.hostname) {
      return trimmed;
    }
  } catch {
    return null;
  }
  return null;
}

/**
 * 自动更新（桌面版，有更新源的构建才有）：现在怎么样、一个按钮（检查 / 更新 / 重试）、更新通道、更新源、自动检查。
 * 检查、下载、安装都在 Rust 里（托盘菜单里也有同样的选项），这里只显示和转达
 */
export function UpdateGroup() {
  const t = useT();
  const u = useStore((s) => s.update);
  const updates = api.updates;
  const autoId = useId();
  const mirrorInputId = useId();
  const [mirrorDraft, setMirrorDraft] = useState(u?.mirrorUrl ?? "");
  const [mirrorError, setMirrorError] = useState<string | null>(null);
  useEffect(() => {
    setMirrorDraft(u?.mirrorUrl ?? "");
    setMirrorError(null);
  }, [u?.mirrorUrl]);
  if (!u?.enabled || !updates) return null;
  const release = "release" in u ? u.release : null;
  const pct = u.state === "downloading" && u.total > 0 ? Math.min(100, Math.floor((u.received * 100) / u.total)) : 0;
  const showRestartHint = u.canInstall && (u.state === "available" || (u.state === "failed" && release));
  const saveMirror = () => {
    const normalized = validMirrorInput(mirrorDraft);
    if (normalized === null) {
      setMirrorError(t("update.mirrorUrlInvalid"));
      return;
    }
    setMirrorError(null);
    setMirrorDraft(normalized);
    if (normalized !== u.mirrorUrl) {
      void updates.setMirrorUrl(normalized);
    }
  };
  return (
    <div className="am-group">
      <div className="am-row am-stack">
        <div className="am-row-line">
          <span className="am-label">{t("update.title")}</span>
          <UpdateButton u={u} />
        </div>
        <div className={`am-update ${u.state}`} role={u.state === "failed" ? "alert" : undefined}>
          <span>{updateStateText(u)}</span>
          {release?.prerelease && <Badge variant="warning">{t("update.prereleaseBadge")}</Badge>}
          {release && (
            <button className="am-link" onClick={() => void updates.openPage()}>
              {t("update.notes")}
            </button>
          )}
        </div>
        {u.state === "downloading" && (
          <div className="am-progress" role="progressbar" aria-valuenow={pct} aria-valuemin={0} aria-valuemax={100}>
            <div style={{ width: `${pct}%` }} />
          </div>
        )}
        {showRestartHint && <div className="am-hint">{t("update.restartHint")}</div>}
        {!u.canInstall && release && <div className="am-hint">{t("update.manualHint")}</div>}
      </div>
      <div className="am-row am-stack">
        <div className="am-row-line">
          <span className="am-label">{t("update.channel")}</span>
          <SegmentedControl
            size="sm"
            ariaLabel={t("update.channel")}
            value={u.channel}
            options={CHANNELS.map((c) => ({
              value: c,
              label: t(`update.channel.${c}` as const),
            }))}
            onChange={(c) => void updates.setChannel(c)}
          />
        </div>
        <div className="am-hint">{t(`update.channelHint.${u.channel}` as const)}</div>
      </div>
      <div className="am-row am-stack">
        <div className="am-row-line">
          <span className="am-label">{t("update.source")}</span>
          <SegmentedControl
            size="sm"
            ariaLabel={t("update.source")}
            value={u.source}
            options={UPDATE_SOURCES.map((src) => ({
              value: src,
              label: t(`update.source.${src}` as const),
            }))}
            onChange={(src) => void updates.setSource(src)}
          />
        </div>
        <div className="am-hint">{t(`update.sourceHint.${u.source}` as const)}</div>
        {u.source === "custom" && (
          <div className="mt-1.5 flex flex-col gap-1.5">
            <div className="flex items-center gap-2">
              <Input
                id={mirrorInputId}
                type="url"
                value={mirrorDraft}
                onChange={(e) => {
                  setMirrorDraft(e.target.value);
                  if (mirrorError) setMirrorError(null);
                }}
                onKeyDown={(e) => {
                  if (e.key === "Enter") saveMirror();
                }}
                placeholder="https://dl.example.com/airhand"
                aria-label={t("update.mirrorUrl")}
                className="h-8 flex-1 text-[12.5px]"
              />
              <Button variant="secondary" size="sm" className="h-8 px-3 text-[12px]" onClick={saveMirror}>
                {t("update.mirrorUrlSave")}
              </Button>
            </div>
            <div className={cn("am-hint", mirrorError && "text-[var(--rose)]")}>
              {mirrorError ?? t("update.mirrorUrlHint")}
            </div>
          </div>
        )}
      </div>
      <div className="am-row" title={t("update.autoHint")}>
        <label className="am-label cursor-pointer" htmlFor={autoId}>
          {t("update.auto")}
        </label>
        <Switch
          id={autoId}
          checked={u.autoCheck}
          onCheckedChange={(checked) => void updates.setAutoCheck(checked)}
        />
      </div>
    </div>
  );
}

/** 更新现在怎么样了 */
function updateStateText(u: UpdateStatus): string {
  switch (u.state) {
    case "idle":
      return t("update.idle");
    case "checking":
      return t("update.checking");
    case "upToDate":
      return t("update.upToDate");
    case "available":
      return t("update.available", { version: u.release.version });
    case "downloading": {
      const pct = u.total > 0 ? Math.min(100, Math.floor((u.received * 100) / u.total)) : 0;
      return t("update.downloading", { version: u.release.version, pct });
    }
    case "installing":
      return t("update.installing", { version: u.release.version });
    case "failed": {
      const reason = updateProblemText(u.problem);
      return u.release
        ? t("update.failedInstall", { version: u.release.version, reason })
        : t("update.failedCheck", { reason });
    }
  }
}

/** 更新那一行右边的按钮：找到了新版本是"更新"（不能自己装时是"去下载"），没能更新是"重试"，其它时候是"检查更新" */
function UpdateButton({ u }: { u: UpdateStatus }) {
  const t = useT();
  const updates = api.updates;
  if (!updates || u.state === "downloading" || u.state === "installing") return null;
  const release = "release" in u ? u.release : null;
  const manual = !u.canInstall || (u.state === "failed" && u.problem.kind === "noPermission");
  if (release) {
    const label = manual ? t("update.download") : t(u.state === "failed" ? "update.retry" : "update.install");
    return (
      <Button variant="primary" size="sm" className="h-7 px-2.5 text-[12px]" onClick={() => void updates.install()}>
        {label}
      </Button>
    );
  }
  return (
    <Button
      variant="secondary"
      size="sm"
      className="h-7 px-2.5 text-[12px]"
      disabled={u.state === "checking"}
      onClick={() => void updates.check()}
    >
      <RefreshCw size={12} strokeWidth={1.5} className={u.state === "checking" ? "animate-spin" : undefined} aria-hidden />
      <span>{t("update.check")}</span>
    </Button>
  );
}

/** 长路径只在分隔符后面换行，不把文件名从中间断开 */
export function breakablePath(path: string): ReactNode[] {
  return path.split(/(?<=[\\/])/).map((part, i) => (
    <span key={i}>
      {part}
      <wbr />
    </span>
  ));
}

/** 复制配置文件的路径（复制不了就什么也不做，路径本身也可以选中复制） */
export function CopyButton({ text }: { text: string }) {
  const t = useT();
  const [done, setDone] = useState(false);
  useEffect(() => {
    if (!done) return;
    const timer = window.setTimeout(() => setDone(false), 1500);
    return () => clearTimeout(timer);
  }, [done]);
  return (
    <Button
      variant="secondary"
      size="sm"
      className={cn("h-7 px-2.5 text-[12px]", done && "text-[var(--emerald)]")}
      onClick={() =>
        void navigator.clipboard?.writeText(text).then(
          () => setDone(true),
          () => {},
        )
      }
    >
      <MorphIcon icon={done ? CheckData : CopyData} size={12} />
      <span>{t(done ? "menu.copied" : "menu.copy")}</span>
    </Button>
  );
}

export function Keys({ keys, children }: { keys: string[]; children: ReactNode }) {
  return (
    <>
      <span className="keys">
        {keys.map((k) => (
          <kbd key={k}>{k}</kbd>
        ))}
      </span>
      <span>{children}</span>
    </>
  );
}

/** 每个选项都用它自己的语言书写，看不懂当前语言的人也能找到 */
const LANGS: { id: Lang; label: string }[] = [
  { id: "zh", label: "中文" },
  { id: "en", label: "EN" },
];

export function LangSwitch() {
  const lang = useLang();
  const choose = (l: Lang) => {
    setLang(l);
    // 同步给 Rust 端：托盘菜单、窗口标题、之后产生的提示与错误
    void api.setLanguage(l);
  };
  return (
    <SegmentedControl
      size="sm"
      ariaLabel="Language / 语言"
      value={lang}
      options={LANGS.map((l) => ({ value: l.id, label: l.label }))}
      onChange={choose}
    />
  );
}

// ───────────────────────── 服务器状态 ─────────────────────────

/** 侧边栏底部的服务器状态胶囊：状态圆点 + 在线状态/地址，点击打开服务器详情与配置浮层 */
export function ServerIndicator({ placement = "sidebar" }: { placement?: "sidebar" | "topbar" }) {
  const t = useT();
  const status = useStore(serverStatus);
  const server = useStore((s) => s.server);
  const app = useStore((s) => s.app);
  const { open, close, toggle } = useMenu();
  const label = t(`server.${server.state}`);
  const popoverPlacement: PopoverPlacement = placement === "sidebar" ? "top-left" : "bottom-right";

  return (
    <div className="menu-anchor">
      <button
        type="button"
        className={cn(
          "server-pill",
          status,
          server.state === "connecting" && "trying",
          open && "on",
        )}
        title={`${t("server.title")} · ${label}${app?.server ? ` · ${app.server}` : ""}`}
        aria-expanded={open}
        onClick={toggle}
      >
        <span className="dot" aria-hidden />
        <span className="server-pill-body">
          <span className="server-pill-state ellipsis">{t(`server.short.${status}`)}</span>
          {app?.server && <span className="server-pill-addr ellipsis">{app.server}</span>}
        </span>
      </button>
      <AnimatePresence>
        {open && <ServerPanel key="server-panel" placement={popoverPlacement} onClose={close} />}
      </AnimatePresence>
    </div>
  );
}

function ServerPanel({ placement, onClose }: { placement: PopoverPlacement; onClose: () => void }) {
  const t = useT();
  const status = useStore(serverStatus);
  const server = useStore((s) => s.server);
  const problem = useStore((s) => s.serverProblem);
  const switching = useStore((s) => s.switchingServer);
  const app = useStore((s) => s.app);
  const [editing, setEditing] = useState(false);
  const { reduced, morph } = useReducedMotionSpring();
  const contentRef = useRef<HTMLDivElement>(null);
  const [contentHeight, setContentHeight] = useState<number | null>(null);

  useLayoutEffect(() => {
    const el = contentRef.current;
    if (!el) return;
    const sync = () => {
      const h = Math.ceil(el.getBoundingClientRect().height);
      if (h > 0) setContentHeight((prev) => (prev === h ? prev : h));
    };
    sync();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(sync) : null;
    ro?.observe(el);
    return () => ro?.disconnect();
  }, [app, editing]);

  // 刚换了服务器设置、和控制端服务断开的那一下也写"正在连接"
  const state = switching && server.state === "disconnected" ? "connecting" : server.state;
  const quickExit = { duration: reduced ? 0 : 0.12 };

  return (
    <Popover className="server-panel" placement={placement} onClose={onClose}>
      <div className="sp-head">
        <span className={`sp-icon ${status}`}>
          <Server size={17} strokeWidth={1.5} aria-hidden />
        </span>
        <div className="sp-head-text">
          <div className="pop-title">{t("server.title")}</div>
          <div className={`sp-state ${status}`}>
            <span className="dot" aria-hidden />
            {t(`server.${state}`)}
          </div>
        </div>
      </div>

      {problem && status !== "connected" && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>
            {problemText(problem)}
            <span className="block sp-retry">{t(server.state === "connecting" ? "server.retrying" : "server.retryLater")}</span>
          </span>
        </div>
      )}

      {app && (
        <motion.div
          initial={false}
          animate={contentHeight !== null ? { height: contentHeight } : undefined}
          transition={reduced ? { duration: 0 } : morph}
          className="relative overflow-hidden"
        >
          <div ref={contentRef} className="relative">
            <AnimatePresence mode="popLayout" initial={false}>
              {editing && api.serverSettings ? (
                <motion.div
                  key="server-form"
                  initial={reduced ? { opacity: 0 } : { opacity: 0, y: 6 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, transition: quickExit }}
                  transition={reduced ? { duration: 0 } : morph}
                >
                  <ServerForm
                    autoFocus
                    onCancel={() => setEditing(false)}
                    onSaved={(cfg, changed) => {
                      setEditing(false);
                      if (changed) store.serverSwitched();
                      store.setApp({ ...app, server: cfg.server, pinned: cfg.fingerprint !== "" });
                    }}
                  />
                </motion.div>
              ) : (
                <motion.div
                  key="server-summary"
                  initial={reduced ? { opacity: 0 } : { opacity: 0, y: -6 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, transition: quickExit }}
                  transition={reduced ? { duration: 0 } : morph}
                  className="flex flex-col gap-2.5"
                >
                  <div className="sp-field">
                    <div className="am-row-line">
                      <span className="am-label">{t("server.address")}</span>
                      <span className="sp-tools">
                        {!app.pinned && (
                          <Badge variant="warning" title={t("server.unpinnedHint")}>
                            {t("server.unpinned")}
                          </Badge>
                        )}
                        {api.serverSettings && (
                          <Button
                            variant="secondary"
                            size="sm"
                            className="h-6 px-2 text-[11.5px] rounded-full"
                            title={t("server.editHint")}
                            onClick={() => setEditing(true)}
                          >
                            <Pencil size={11} strokeWidth={1.5} aria-hidden />
                            <span>{t("server.edit")}</span>
                          </Button>
                        )}
                      </span>
                    </div>
                    <div className="sp-addr mono tabular-nums">{app.server}</div>
                  </div>
                  <p className="sp-hint">{t("server.hint")}</p>
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        </motion.div>
      )}
    </Popover>
  );
}

/**
 * 改服务器地址和证书指纹（桌面版）。规则和 Rust 的一样（见 server-config.ts），填得不对时就在输入框下面说明、不让保存。
 * 保存后 Rust 写进 config.toml，本机的被控端和控制台马上换过去；`changed`：设置变了（和控制端服务的连接会断开一下）
 */
export function ServerForm({
  autoFocus = false,
  onCancel,
  onSaved,
}: {
  autoFocus?: boolean;
  onCancel?: () => void;
  onSaved: (cfg: ServerConfig, changed: boolean) => void;
}) {
  const t = useT();
  const settings = api.serverSettings!;
  const [cfg, setCfg] = useState<ServerConfig | null>(null);
  const [address, setAddress] = useState("");
  const [fingerprint, setFingerprint] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<Problem | null>(null);
  const addressId = useId();
  const fpId = useId();

  useEffect(() => {
    let live = true;
    settings.get().then(
      (c) => {
        if (!live) return;
        setCfg(c);
        setAddress(c.server);
        setFingerprint(c.fingerprint);
      },
      (e) => live && setError(toProblem(e)),
    );
    return () => {
      live = false;
    };
  }, [settings]);

  if (!cfg) {
    return error ? (
      <div className="error-box left" role="alert">
        <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
        <span>{problemText(error)}</span>
      </div>
    ) : (
      <div className="sp-loading">
        <span className="spinner tiny" />
      </div>
    );
  }

  const addressOk = validServer(address);
  const fp = normalizeFingerprint(fingerprint);
  const changed = address.trim() !== cfg.server || fp !== cfg.fingerprint;
  const isDefault = address.trim() === cfg.defaultServer && fp === cfg.defaultFingerprint;
  // 没有固定指纹、还是这个服务器时，给看第一次连接时记住的证书（可以和服务器日志对一下，一键固定）
  const remembered = !fp && address.trim() === cfg.server ? cfg.remembered : null;
  const canSave = addressOk && fp !== null && changed && !busy;

  const save = async () => {
    if (!canSave || fp === null) return;
    setBusy(true);
    setError(null);
    try {
      const next = await settings.set(address.trim(), fp);
      onSaved(next, next.server !== cfg.server || next.fingerprint !== cfg.fingerprint);
    } catch (e) {
      setError(toProblem(e));
      setBusy(false);
    }
  };

  return (
    <form
      className="sp-form"
      onSubmit={(e) => {
        e.preventDefault();
        void save();
      }}
    >
      <div className="sp-field">
        <label className="am-label" htmlFor={addressId}>
          {t("server.address")}
        </label>
        <Input
          id={addressId}
          mono
          invalid={Boolean(address.trim() && !addressOk)}
          value={address}
          placeholder={cfg.defaultServer}
          spellCheck={false}
          autoComplete="off"
          autoCapitalize="off"
          autoFocus={autoFocus}
          disabled={busy}
          onChange={(e) => setAddress(e.target.value)}
        />
        {address.trim() && !addressOk && <div className="sp-invalid">{t("server.invalidAddress")}</div>}
      </div>

      <div className="sp-field">
        <label className="am-label" htmlFor={fpId}>
          {t("server.fingerprint")} <span className="sp-optional">{t("server.optional")}</span>
        </label>
        <Textarea
          id={fpId}
          mono
          invalid={fp === null}
          rows={2}
          value={fingerprint}
          placeholder={t("server.fingerprintPlaceholder")}
          spellCheck={false}
          autoComplete="off"
          autoCapitalize="off"
          disabled={busy}
          onChange={(e) => setFingerprint(e.target.value)}
          // 指纹里没有换行：回车和地址栏一样是保存
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
              e.preventDefault();
              void save();
            }
          }}
        />
        {fp === null ? (
          <div className="sp-invalid">{t("server.invalidFingerprint")}</div>
        ) : (
          <div className="am-hint">{t(fp ? "server.pinnedHint" : "server.unpinnedEditHint")}</div>
        )}
        {remembered && (
          <div className="sp-remembered">
            <div className="am-row-line">
              <span>{t("server.remembered")}</span>
              <button type="button" className="text-btn" disabled={busy} onClick={() => setFingerprint(remembered)}>
                {t("server.pinRemembered")}
              </button>
            </div>
            <div className="mono tabular-nums">{remembered}</div>
          </div>
        )}
      </div>

      <div className="am-hint">{t("server.applyHint")}</div>

      {error && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{problemText(error)}</span>
        </div>
      )}

      <div className="sp-actions">
        {!isDefault && (
          <button
            type="button"
            className="text-btn"
            title={t("server.useDefaultHint")}
            disabled={busy}
            onClick={() => {
              setAddress(cfg.defaultServer);
              setFingerprint(cfg.defaultFingerprint);
            }}
          >
            {t("server.useDefault")}
          </button>
        )}
        <span className="sp-spacer" />
        {onCancel && (
          <Button variant="ghost" size="sm" disabled={busy} onClick={onCancel}>
            {t("confirm.cancel")}
          </Button>
        )}
        <Button type="submit" variant="primary" size="sm" loading={busy} disabled={!canSave}>
          {t("server.save")}
        </Button>
      </div>
    </form>
  );
}
