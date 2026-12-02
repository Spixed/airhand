import { useState, type ReactNode } from "react";
import { updateGeneralSettings } from "../lib/actions";
import {
  api,
  MOUSE_MODES,
  type AuthMode,
  type Codec,
  type GeneralSettingsPatch,
  type MouseMode,
  type QualitySettings,
  type RefreshPolicy,
} from "../lib/api";
import { CODEC_PRIORITY } from "../lib/codec";
import { type MsgKey, setLang, useLang, useT, type Lang } from "../lib/i18n";
import { errorText } from "../lib/messages";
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
import { ServerForm } from "./AppMenu";
import { FixedCodeModal } from "./FixedCodeModal";
import {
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

export function SettingsView() {
  const t = useT();
  const tab = useStore((s) => s.settingsTab);
  const tabs: SettingsTab[] = ["general", "security", "keyboard", "network"];

  return (
    <div className="console-container">
      <div className="page-head">
        <h1>{t("nav.settings")}</h1>
      </div>

      <div className="tabs-underline" role="tablist">
        {tabs.map((k) => (
          <button
            key={k}
            role="tab"
            aria-selected={tab === k}
            className={`tab-line-btn ${tab === k ? "active" : ""}`}
            onClick={() => store.setSettingsTab(k)}
          >
            {t(`settings.tab.${k}`)}
          </button>
        ))}
      </div>

      {tab === "general" && <GeneralTab />}
      {tab === "security" && <SecurityTab />}
      {tab === "keyboard" && <KeyboardTab />}
      {tab === "network" && <NetworkTab />}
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

function GeneralTab() {
  const t = useT();
  const lang = useLang();
  const themeMode = useThemeMode();
  const gs = useStore((s) => s.generalSettings);
  const [err, setErr] = useState<string | null>(null);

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
        )}

        <SettingRow
          icon={<IconSun size={16} />}
          title={t("settings.theme")}
          desc={t("settings.themeDesc")}
          control={
            <select
              className="host-select"
              value={themeMode}
              onChange={(e) => setThemeMode(e.target.value as ThemeMode)}
            >
              <option value="light">{t("theme.light")}</option>
              <option value="dark">{t("theme.dark")}</option>
              <option value="system">{t("theme.system")}</option>
            </select>
          }
        />

        <SettingRow
          icon={<IconMonitor size={16} />}
          title={t("settings.language")}
          desc={t("settings.languageDesc")}
          control={
            <select className="host-select" value={lang} onChange={(e) => void changeLang(e.target.value as Lang)}>
              <option value="zh">简体中文</option>
              <option value="en">English</option>
            </select>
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
      </div>
    </>
  );
}

function SecurityTab() {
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
            <div style={{ display: "flex", gap: 8 }}>
              <select
                className="host-select"
                value={host?.authMode ?? "temporaryOnly"}
                disabled={!host}
                onChange={(e) => void run(() => api.hostSetAuthMode(e.target.value as AuthMode))}
              >
                <option value="temporaryOnly">{t("host.auth.temporaryOnly")}</option>
                <option value="fixedOnly">{t("host.auth.fixedOnly")}</option>
                <option value="both">{t("host.auth.both")}</option>
              </select>
              <select
                className="host-select"
                value={host?.refreshPolicy ?? "afterSession"}
                disabled={!host}
                onChange={(e) => void run(() => api.hostSetRefreshPolicy(e.target.value as RefreshPolicy))}
              >
                <option value="afterSession">{t("host.refresh.afterSession")}</option>
                <option value="hourly">{t("host.refresh.hourly")}</option>
                <option value="daily">{t("host.refresh.daily")}</option>
              </select>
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

function KeyboardTab() {
  const t = useT();
  const defaultMouseMode = useStore((s) => s.defaultMouseMode);

  return (
    <div className="settings-list">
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
      <SettingRow
        icon={<IconKeyboard size={16} />}
        title={t("settings.comboNoteTitle")}
        desc={t("settings.comboNoteDesc")}
        control={null}
      />
      <SettingRow
        icon={<IconKeyboard size={16} />}
        title={t("settings.shortcutTitle")}
        desc={`${t("settings.shortcutDesc")} · ${t("settings.shortcutList")}`}
        control={null}
      />
    </div>
  );
}

function NetworkTab() {
  const t = useT();
  const decoders = useStore((s) => s.decoders);
  const q = useStore((s) => s.defaultQuality);
  const preset = matchPreset(q);

  const patchQuality = (patch: Partial<QualitySettings>) => {
    store.setDefaultQuality({ ...q, ...patch });
  };

  return (
    <>
      {api.serverSettings && (
        <section className="uu-card">
          <div className="uu-card-head">
            <div className="uu-card-title">
              <IconServer size={17} />
              <h2>{t("server.address")}</h2>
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
            <h2>{t("settings.defaultQuality")}</h2>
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
          <button className={preset === null ? "active" : ""} disabled>
            {t("quality.custom")}
          </button>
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
          <span>{preset ? presetDesc(preset) : `${q.maxShort ? `${q.maxShort}p` : t("quality.native")} · ${q.fps}fps · ${fmtKbps(q.bitrateKbps)}`}</span>
        </div>
      </section>
    </>
  );
}
