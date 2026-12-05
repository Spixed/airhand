import { useEffect, useRef, useState, type ReactNode } from "react";
import { updateGeneralSettings } from "../lib/actions";
import {
  api,
  MOUSE_MODES,
  type AuthMode,
  type Codec,
  type DefaultQualitySettings,
  type EncoderGpuPreference,
  type GeneralSettingsPatch,
  type MouseMode,
  type RefreshPolicy,
} from "../lib/api";
import { CODEC_PRIORITY } from "../lib/codec";
import { type MsgKey, setLang, useLang, useT, type Lang } from "../lib/i18n";
import { errorText } from "../lib/messages";
import { OS } from "../lib/platform";
import {
  CODEC_LABEL,
  FPS_OPTIONS,
  PRESETS,
  RES_OPTIONS,
  codecHint,
  fmtKbps,
  fromSlider,
  matchPreset,
  presetDesc,
  presetName,
  presetSettings,
  toSlider,
} from "../lib/presets";
import { store, useStore, type SettingsTab } from "../lib/store";
import { setThemeMode, useThemeMode, type ThemeMode } from "../lib/theme";
import { CopyButton, Keys, ServerForm, UpdateGroup, breakablePath } from "./AppMenu";
import { FixedCodeModal } from "./FixedCodeModal";
import {
  IconChevron,
  IconClipboard,
  IconKeyboard,
  IconLock,
  IconMonitor,
  IconMouse,
  IconPower,
  IconServer,
  IconShield,
  IconSliders,
  IconSun,
  IconWarn,
} from "./Icons";
import { Logo } from "./Logo";
import { Select } from "./Select";

const SECTIONS: SettingsTab[] = ["general", "security", "network", "about"];

export function SettingsView() {
  const t = useT();
  const activeTab = useStore((s) => s.settingsTab);
  const rootRef = useRef<HTMLDivElement>(null);
  const stickyRef = useRef<HTMLDivElement>(null);
  const sectionRefs = useRef<Record<SettingsTab, HTMLElement | null>>({
    general: null,
    security: null,
    network: null,
    about: null,
  });

  useEffect(() => {
    const scroller = rootRef.current?.closest(".console-content");
    if (!scroller) return;

    const onScroll = () => {
      const stickyBottom = stickyRef.current?.getBoundingClientRect().bottom ?? 0;
      const atBottom = scroller.scrollTop + scroller.clientHeight >= scroller.scrollHeight - 4;
      if (atBottom) {
        if (store.get().settingsTab !== "about") store.setSettingsTab("about");
        return;
      }
      let current: SettingsTab = "general";
      for (const id of SECTIONS) {
        const el = sectionRefs.current[id];
        if (!el) continue;
        if (el.getBoundingClientRect().top <= stickyBottom + 28) {
          current = id;
        }
      }
      if (store.get().settingsTab !== current) store.setSettingsTab(current);
    };

    scroller.addEventListener("scroll", onScroll, { passive: true });
    return () => scroller.removeEventListener("scroll", onScroll);
  }, []);

  const scrollToSection = (id: SettingsTab) => {
    store.setSettingsTab(id);
    const scroller = rootRef.current?.closest(".console-content");
    const target = sectionRefs.current[id];
    if (!scroller || !target) return;
    const stickyH = stickyRef.current?.getBoundingClientRect().height ?? 0;
    const scrollerRect = scroller.getBoundingClientRect();
    const targetRect = target.getBoundingClientRect();
    const top = Math.max(0, scroller.scrollTop + (targetRect.top - scrollerRect.top) - stickyH - 16);
    scroller.scrollTo({ top, behavior: "smooth" });
  };

  return (
    <div className="console-container" ref={rootRef}>
      <div className="settings-sticky-head" ref={stickyRef}>
        <div className="page-head">
          <h1>{t("nav.settings")}</h1>
        </div>
        <div className="tabs-underline" role="tablist">
          {SECTIONS.map((k) => (
            <button
              key={k}
              role="tab"
              aria-selected={activeTab === k}
              className={`tab-line-btn ${activeTab === k ? "active" : ""}`}
              onClick={() => scrollToSection(k)}
            >
              {t(`settings.tab.${k}`)}
            </button>
          ))}
        </div>
      </div>

      <section
        className="settings-section"
        ref={(el) => {
          sectionRefs.current.general = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.tab.general")}</h2>
        <GeneralSection />
      </section>

      <section
        className="settings-section"
        ref={(el) => {
          sectionRefs.current.security = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.tab.security")}</h2>
        <SecuritySection />
      </section>

      <section
        className="settings-section"
        ref={(el) => {
          sectionRefs.current.network = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.tab.network")}</h2>
        <NetworkSection />
      </section>

      <section
        className="settings-section"
        ref={(el) => {
          sectionRefs.current.about = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.aboutTitle")}</h2>
        <AboutSection />
      </section>
    </div>
  );
}

function SettingRow({
  icon,
  title,
  desc,
  control,
}: {
  icon: ReactNode;
  title: string;
  desc: string;
  control: ReactNode;
}) {
  return (
    <div className="setting-row">
      <div className="setting-row-left">
        <div className="setting-icon">{icon}</div>
        <div>
          <div className="setting-title">{title}</div>
          <div className="setting-desc">{desc}</div>
        </div>
      </div>
      <div style={{ flexShrink: 0 }}>{control}</div>
    </div>
  );
}

function GeneralSection() {
  const t = useT();
  const lang = useLang();
  const themeMode = useThemeMode();
  const gs = useStore((s) => s.generalSettings);
  const defaultMouseMode = useStore((s) => s.defaultMouseMode);
  const [err, setErr] = useState<string | null>(null);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);

  const patch = async (p: GeneralSettingsPatch) => {
    setErr(null);
    try {
      await updateGeneralSettings(p);
    } catch (e) {
      setErr(errorText(e));
    }
  };

  const changeLang = async (next: Lang) => {
    setLang(next);
    await api.setLanguage(next).catch(() => {});
    if (api.kind === "desktop") await patch({ language: next });
  };

  return (
    <>
      {err && (
        <div className="error-box left" role="alert">
          <IconWarn size={15} />
          <span>{err}</span>
        </div>
      )}
      <div className="settings-list">
        {api.kind === "desktop" && (
          <>
            <SettingRow
              icon={<IconPower size={16} />}
              title={t("settings.autostart")}
              desc={t("settings.autostartDesc")}
              control={
                <input
                  type="checkbox"
                  className="switch"
                  checked={gs?.autostart ?? false}
                  disabled={!gs}
                  onChange={(e) => void patch({ autostart: e.target.checked })}
                />
              }
            />
            <SettingRow
              icon={<IconMonitor size={16} />}
              title={t("settings.startMinimized")}
              desc={t("settings.startMinimizedDesc")}
              control={
                <input
                  type="checkbox"
                  className="switch"
                  checked={gs?.startMinimized ?? true}
                  disabled={!gs}
                  onChange={(e) => void patch({ startMinimized: e.target.checked })}
                />
              }
            />
          </>
        )}

        <SettingRow
          icon={<IconSun size={16} />}
          title={t("settings.theme")}
          desc={t("settings.themeDesc")}
          control={
            <Select<ThemeMode>
              value={themeMode}
              ariaLabel={t("settings.theme")}
              options={[
                { value: "system", label: t("theme.system") },
                { value: "light", label: t("theme.light") },
                { value: "dark", label: t("theme.dark") },
              ]}
              onChange={setThemeMode}
            />
          }
        />

        <SettingRow
          icon={<IconMonitor size={16} />}
          title={t("settings.language")}
          desc={t("settings.languageDesc")}
          control={
            <Select<Lang>
              value={lang}
              ariaLabel={t("settings.language")}
              options={[
                { value: "zh", label: "简体中文" },
                { value: "en", label: "English" },
              ]}
              onChange={(v) => void changeLang(v)}
            />
          }
        />

        {api.kind === "desktop" && (
          <>
            <SettingRow
              icon={<IconLock size={16} />}
              title={t("settings.lockOnEnd")}
              desc={t("settings.lockOnEndDesc")}
              control={
                <input
                  type="checkbox"
                  className="switch"
                  checked={gs?.lockOnEnd ?? false}
                  disabled={!gs}
                  onChange={(e) => void patch({ lockOnEnd: e.target.checked })}
                />
              }
            />
            {gs?.preventSleep !== null && gs?.preventSleep !== undefined && (
              <SettingRow
                icon={<IconMonitor size={16} />}
                title={t("settings.preventSleep")}
                desc={t("settings.preventSleepDesc")}
                control={
                  <input
                    type="checkbox"
                    className="switch"
                    checked={gs.preventSleep}
                    onChange={(e) => void patch({ preventSleep: e.target.checked })}
                  />
                }
              />
            )}
            <SettingRow
              icon={<IconClipboard size={16} />}
              title={t("settings.clipboardSync")}
              desc={t("settings.clipboardSyncDesc")}
              control={
                <input
                  type="checkbox"
                  className="switch"
                  checked={gs?.clipboardSync ?? true}
                  disabled={!gs}
                  onChange={(e) => void patch({ clipboardSync: e.target.checked })}
                />
              }
            />
          </>
        )}

        <SettingRow
          icon={<IconMouse size={16} />}
          title={t("settings.defaultMouse")}
          desc={t("settings.defaultMouseDesc")}
          control={
            <div className="segmented" role="group">
              {MOUSE_MODES.map((m: MouseMode) => (
                <button
                  key={m}
                  className={defaultMouseMode === m ? "active" : ""}
                  onClick={() => store.setDefaultMouseMode(m)}
                >
                  {t(`mouse.${m}`)}
                </button>
              ))}
            </div>
          }
        />

        <div className="setting-row-collapse">
          <button
            type="button"
            className={`setting-collapse-trigger ${shortcutsOpen ? "open" : ""}`}
            aria-expanded={shortcutsOpen}
            onClick={() => setShortcutsOpen((v) => !v)}
          >
            <div className="setting-row-left">
              <div className="setting-icon">
                <IconKeyboard size={16} />
              </div>
              <div>
                <div className="setting-title">{t("settings.shortcutTitle")}</div>
                <div className="setting-desc">{t("settings.comboNoteDesc")}</div>
              </div>
            </div>
            <IconChevron size={15} className="am-chevron" />
          </button>
          {shortcutsOpen && (
            <div className="setting-collapse-body">
              <div className="am-keys">
                <Keys keys={["Ctrl", "T"]}>{t("shortcut.newTab")}</Keys>
                <Keys keys={["Ctrl", "W"]}>{t("shortcut.closeTab")}</Keys>
                <Keys keys={["Ctrl", "Tab"]}>{t("shortcut.nextTab")}</Keys>
                <Keys keys={["Ctrl", "1~9"]}>{t("shortcut.nthTab")}</Keys>
                <Keys keys={["Ctrl", "Shift", "T"]}>{t("shortcut.reopen")}</Keys>
              </div>
            </div>
          )}
        </div>
      </div>
    </>
  );
}

function SecuritySection() {
  const t = useT();
  const host = useStore((s) => s.hostState);
  const gs = useStore((s) => s.generalSettings);
  const [fixedModal, setFixedModal] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  if (api.kind !== "desktop") {
    return (
      <div className="uu-card">
        <div className="muted">{t("settings.desktopOnlyNotice")}</div>
      </div>
    );
  }

  const run = async (fn: () => Promise<unknown>) => {
    setErr(null);
    try {
      await fn();
    } catch (e) {
      setErr(errorText(e));
    }
  };

  return (
    <>
      {err && (
        <div className="error-box left" role="alert">
          <IconWarn size={15} />
          <span>{err}</span>
        </div>
      )}
      <div className="settings-list">
        <SettingRow
          icon={<IconShield size={16} />}
          title={t("host.allowAssist")}
          desc={t("host.statusTempConfirm")}
          control={
            <input
              type="checkbox"
              className="switch"
              checked={host?.allowRemoteAssist ?? true}
              disabled={!host}
              onChange={(e) => void run(() => api.hostSetAllowRemoteAssist(e.target.checked))}
            />
          }
        />
        <SettingRow
          icon={<IconShield size={16} />}
          title={t("settings.requireLocalConfirm")}
          desc={t("settings.requireLocalConfirmDesc")}
          control={
            <input
              type="checkbox"
              className="switch"
              checked={host?.requireLocalConfirm ?? true}
              disabled={!host}
              onChange={(e) => void run(() => api.hostSetRequireLocalConfirm(e.target.checked))}
            />
          }
        />
        <SettingRow
          icon={<IconLock size={16} />}
          title={t("settings.lockOnCircuitBreak")}
          desc={t("settings.lockOnCircuitBreakDesc")}
          control={
            <input
              type="checkbox"
              className="switch"
              checked={gs?.lockOnCircuitBreak ?? false}
              disabled={!gs}
              onChange={(e) => void run(() => updateGeneralSettings({ lockOnCircuitBreak: e.target.checked }))}
            />
          }
        />
        <SettingRow
          icon={<IconShield size={16} />}
          title={t("host.authAndCode")}
          desc={t(`host.refresh.${host?.refreshPolicy ?? "afterSession"}` as MsgKey)}
          control={
            <div style={{ display: "flex", gap: 8, flexWrap: "wrap", justifyContent: "flex-end" }}>
              <Select<AuthMode>
                value={host?.authMode ?? "temporaryOnly"}
                disabled={!host}
                ariaLabel={t("host.authAndCode")}
                options={[
                  { value: "temporaryOnly", label: t("host.auth.temporaryOnly") },
                  { value: "fixedOnly", label: t("host.auth.fixedOnly") },
                  { value: "both", label: t("host.auth.both") },
                ]}
                onChange={(v) => void run(() => api.hostSetAuthMode(v))}
              />
              <Select<RefreshPolicy>
                value={host?.refreshPolicy ?? "afterSession"}
                disabled={!host}
                ariaLabel={t("host.authAndCode")}
                options={[
                  { value: "afterSession", label: t("host.refresh.afterSession") },
                  { value: "hourly", label: t("host.refresh.hourly") },
                  { value: "daily", label: t("host.refresh.daily") },
                ]}
                onChange={(v) => void run(() => api.hostSetRefreshPolicy(v))}
              />
            </div>
          }
        />
        <SettingRow
          icon={<IconLock size={16} />}
          title={t("host.fixed.title")}
          desc={
            !host?.fixedCode.configured
              ? t("host.fixed.unset")
              : host.fixedCode.expired
                ? t("host.fixed.expired")
                : host.fixedCode.permanent
                  ? t("host.fixed.permanent")
                  : t("host.fixed.days", { days: Math.max(0, host.fixedCode.remainingDays ?? 0) })
          }
          control={
            <button className="ghost-btn" onClick={() => setFixedModal(true)}>
              {t("host.fixed.manage")}
            </button>
          }
        />
        <SettingRow
          icon={<IconShield size={16} />}
          title={t("settings.privacyStatus")}
          desc={t("settings.privacyStatusDesc")}
          control={
            <span className={`badge ${gs?.privacyMode ? "good" : ""}`}>
              {t(gs?.privacyMode ? "settings.privacyOn" : "settings.privacyOff")}
            </span>
          }
        />
      </div>
      {fixedModal && <FixedCodeModal onClose={() => setFixedModal(false)} />}
    </>
  );
}

function NetworkSection() {
  const t = useT();
  const decoders = useStore((s) => s.decoders);
  const q = useStore((s) => s.defaultQuality);
  const gs = useStore((s) => s.generalSettings);
  const preset = matchPreset(q);
  const [gpuErr, setGpuErr] = useState<string | null>(null);
  const [vddGpuErr, setVddGpuErr] = useState<string | null>(null);

  const patchQuality = (patch: Partial<DefaultQualitySettings>) => {
    store.setDefaultQuality({ ...q, ...patch });
  };

  const setEncoderGpu = async (encoderGpu: EncoderGpuPreference) => {
    setGpuErr(null);
    try {
      await updateGeneralSettings({ encoderGpu });
    } catch (e) {
      setGpuErr(errorText(e));
    }
  };

  const setVirtualDisplayGpu = async (virtualDisplayGpu: EncoderGpuPreference) => {
    setVddGpuErr(null);
    try {
      await updateGeneralSettings({ virtualDisplayGpu });
    } catch (e) {
      setVddGpuErr(errorText(e));
    }
  };

  return (
    <>
      {api.serverSettings && (
        <section className="uu-card">
          <div className="uu-card-head">
            <div className="uu-card-title">
              <IconServer size={17} />
              <h3>{t("server.address")}</h3>
            </div>
          </div>
          <ServerForm
            onSaved={(_cfg, changed) => {
              if (changed) store.serverSwitched();
            }}
          />
        </section>
      )}

      <section className="uu-card">
        <div className="uu-card-head">
          <div>
            <div className="uu-card-title">
              <h3>{t("settings.defaultQuality")}</h3>
              {preset === null && <span className="badge info">{t("quality.custom")}</span>}
            </div>
            <p className="page-subtitle">{t("settings.defaultQualityDesc")}</p>
          </div>
        </div>

        <div className="segmented wrap" role="group" aria-label={t("quality.preset")}>
          {PRESETS.map((p) => (
            <button
              key={p.id}
              className={preset === p.id ? "active" : ""}
              title={presetDesc(p.id)}
              onClick={() => store.setDefaultQuality(presetSettings(p.id, q.codec))}
            >
              {presetName(p.id)}
            </button>
          ))}
        </div>

        <div className="qp-grid">
          <span className="qp-label">{t("quality.resolution")}</span>
          <div className="segmented">
            {RES_OPTIONS.map((r) => (
              <button
                key={r.v}
                className={q.maxShort === r.v ? "active" : ""}
                onClick={() => patchQuality({ maxShort: r.v })}
              >
                {r.label ?? t("quality.native")}
              </button>
            ))}
          </div>

          <span className="qp-label">{t("quality.fps")}</span>
          <div className="segmented">
            {FPS_OPTIONS.map((fps) => (
              <button
                key={fps}
                className={q.fps === fps ? "active" : ""}
                onClick={() => patchQuality({ fps })}
              >
                {fps}
              </button>
            ))}
          </div>

          <span className="qp-label">{t("quality.bitrate")}</span>
          <div className="qp-bitrate">
            <input
              type="range"
              min={0}
              max={100}
              step={0.5}
              value={toSlider(q.bitrateKbps)}
              aria-label={t("quality.bitrate")}
              onChange={(e) => patchQuality({ bitrateKbps: fromSlider(Number(e.target.value)) })}
            />
            <span className="qp-value">{fmtKbps(q.bitrateKbps)}</span>
          </div>

          <span className="qp-label">{t("quality.adaptive")}</span>
          <input
            type="checkbox"
            className="switch"
            checked={q.adaptive}
            onChange={(e) => patchQuality({ adaptive: e.target.checked })}
          />

          <span className="qp-label">{t("quality.codec")}</span>
          <div className="segmented">
            <button
              className={q.codec === "auto" ? "active" : ""}
              title={t("codec.hint.auto")}
              onClick={() => patchQuality({ codec: "auto" })}
            >
              {t("codec.autoRecommended")}
            </button>
            {CODEC_PRIORITY.map((c: Codec) => {
              const ok = decoders.includes(c);
              return (
                <button
                  key={c}
                  className={q.codec === c ? "active" : ""}
                  disabled={!ok}
                  title={ok ? codecHint(c) : t("quality.noDecoder")}
                  onClick={() => patchQuality({ codec: c })}
                >
                  {CODEC_LABEL[c]}
                </button>
              );
            })}
          </div>
        </div>

        <div className="muted small" style={{ display: "flex", alignItems: "center", gap: 6 }}>
          <IconSliders size={14} />
          <span>
            {preset
              ? presetDesc(preset)
              : `${q.maxShort ? `${q.maxShort}p` : t("quality.native")} · ${q.fps}fps · ${fmtKbps(q.bitrateKbps)}`}
          </span>
        </div>
      </section>

      {api.kind === "desktop" && (
        <section className="uu-card">
          <div className="uu-card-head">
            <div>
              <div className="uu-card-title">
                <h3>{t("settings.encoderGpu")}</h3>
              </div>
              <p className="page-subtitle">{t("settings.encoderGpuDesc")}</p>
            </div>
          </div>
          {gpuErr && (
            <div className="error-box left" role="alert">
              <IconWarn size={15} />
              <span>{gpuErr}</span>
            </div>
          )}
          <div className="segmented" role="group" aria-label={t("settings.encoderGpu")}>
            {(["auto", "integrated", "discrete"] as const).map((pref) => (
              <button
                key={pref}
                className={(gs?.encoderGpu ?? "auto") === pref ? "active" : ""}
                disabled={!gs}
                onClick={() => void setEncoderGpu(pref)}
              >
                {t(`settings.encoderGpu.${pref}`)}
              </button>
            ))}
          </div>
        </section>
      )}
      {api.kind === "desktop" && OS === "win" && (
        <section className="uu-card">
          <div className="uu-card-head">
            <div>
              <div className="uu-card-title">
                <h3>{t("settings.virtualDisplayGpu")}</h3>
              </div>
              <p className="page-subtitle">{t("settings.virtualDisplayGpuDesc")}</p>
            </div>
          </div>
          {vddGpuErr && (
            <div className="error-box left" role="alert">
              <IconWarn size={15} />
              <span>{vddGpuErr}</span>
            </div>
          )}
          <div className="segmented" role="group" aria-label={t("settings.virtualDisplayGpu")}>
            {(["auto", "integrated", "discrete"] as const).map((pref) => (
              <button
                key={pref}
                className={(gs?.virtualDisplayGpu ?? "auto") === pref ? "active" : ""}
                disabled={!gs}
                onClick={() => void setVirtualDisplayGpu(pref)}
              >
                {t(`settings.virtualDisplayGpu.${pref}`)}
              </button>
            ))}
          </div>
        </section>
      )}
    </>
  );
}

function AboutSection() {
  const t = useT();
  const app = useStore((s) => s.app);
  const web = api.kind === "web";

  return (
    <div className="uu-card">
      <div className="am-head" style={{ padding: 0 }}>
        <Logo size={38} />
        <div className="am-head-text">
          <div className="am-name">Airhand</div>
          <div className="muted small">
            {t(web ? "menu.versionWeb" : "menu.version", { version: app?.version ?? "—" })}
          </div>
        </div>
      </div>

      <div className="am-group" style={{ margin: 0 }}>
        <div className="am-row">
          <span className="am-label">{t("menu.name")}</span>
          <span className="am-value" title={web ? t("menu.nameHintWeb") : (app?.hostname ?? undefined)}>
            {app?.hostname || t("common.thisComputer")}
          </span>
        </div>
        {app?.configPath && (
          <div className="am-row am-stack" title={t("menu.configHint")}>
            <div className="am-row-line">
              <span className="am-label">{t("menu.config")}</span>
              <div style={{ display: "flex", alignItems: "center", gap: 6 }}>
                <CopyButton text={app.configPath} />
                {api.openConfigDir && (
                  <button className="chip-btn" onClick={() => void api.openConfigDir?.()}>
                    {t("settings.openDir")}
                  </button>
                )}
              </div>
            </div>
            <div className="am-path">{breakablePath(app.configPath)}</div>
          </div>
        )}
      </div>

      <UpdateGroup />
    </div>
  );
}
