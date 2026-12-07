import { useEffect, useRef, useState, type ReactNode } from "react";
import {
  AlertTriangle,
  Clipboard,
  Cpu,
  Keyboard,
  Lock,
  Monitor,
  Mouse,
  PanelTop,
  Power,
  Server,
  Shield,
  SlidersHorizontal,
  Sun,
} from "lucide-react";
import { ChevronDown as ChevronDownData, ChevronUp as ChevronUpData } from "lucide";
import { AnimatePresence, LayoutGroup, motion } from "motion/react";
import { updateDefaultMouseMode, updateDefaultQuality, updateGeneralSettings, updateToolbarDock } from "../lib/actions";
import {
  api,
  MOUSE_MODES,
  TOOLBAR_DOCKS,
  type AuthMode,
  type Codec,
  type DefaultQualitySettings,
  type EncoderGpuPreference,
  type GeneralSettingsPatch,
  type MouseMode,
  type RefreshPolicy,
  type ToolbarDock,
} from "../lib/api";
import { CODEC_PRIORITY } from "../lib/codec";
import { setLang, useLang, useT, type Lang } from "../lib/i18n";
import { errorText } from "../lib/messages";
import { SPRING_REDUCED, useReducedMotionSpring } from "../lib/motion-physics";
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
import { Logo } from "./Logo";
import { Select } from "./Select";
import { Badge } from "./ui/Badge";
import { Button } from "./ui/Button";
import { Card } from "./ui/Card";
import { cn } from "./ui/cn";
import { MorphIcon } from "./ui/MorphIcon";
import { SegmentedControl } from "./ui/SegmentedControl";
import { Slider } from "./ui/Slider";
import { Switch } from "./ui/Switch";

const SECTIONS: SettingsTab[] = ["general", "security", "network", "about"];

export function SettingsView() {
  const t = useT();
  const activeTab = useStore((s) => s.settingsTab);
  const { snappy } = useReducedMotionSpring();
  const rootRef = useRef<HTMLDivElement>(null);
  const stickyRef = useRef<HTMLDivElement>(null);
  const ignoreScrollUntilRef = useRef(0);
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
      if (performance.now() < ignoreScrollUntilRef.current) return;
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
    ignoreScrollUntilRef.current = performance.now() + 650;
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
    <div className="mx-auto flex w-full max-w-[960px] flex-col gap-5" ref={rootRef}>
      <div className="settings-sticky-head" ref={stickyRef}>
        <div className="page-head">
          <h1>{t("nav.settings")}</h1>
        </div>
        <LayoutGroup id="settings-tabs">
          <div className="tabs-underline" role="tablist">
            {SECTIONS.map((k) => {
              const active = activeTab === k;
              return (
                <button
                  key={k}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  className={`tab-line-btn ${active ? "active" : ""}`}
                  onClick={() => scrollToSection(k)}
                >
                  <span>{t(`settings.tab.${k}`)}</span>
                  {active && (
                    <motion.span
                      layoutId="settings-tab-underline"
                      transition={snappy}
                      aria-hidden
                      className="tab-line-indicator"
                    />
                  )}
                </button>
              );
            })}
          </div>
        </LayoutGroup>
      </div>

      <section
        className="flex flex-col gap-3"
        ref={(el) => {
          sectionRefs.current.general = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.tab.general")}</h2>
        <GeneralSection />
      </section>

      <section
        className="flex flex-col gap-3"
        ref={(el) => {
          sectionRefs.current.security = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.tab.security")}</h2>
        <SecuritySection />
      </section>

      <section
        className="flex flex-col gap-3"
        ref={(el) => {
          sectionRefs.current.network = el;
        }}
      >
        <h2 className="settings-section-title">{t("settings.tab.network")}</h2>
        <NetworkSection />
      </section>

      <section
        className="flex flex-col gap-3"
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

function BentoRow({
  icon,
  title,
  desc,
  control,
  stacked = false,
}: {
  icon: ReactNode;
  title: string;
  desc?: string;
  control: ReactNode;
  stacked?: boolean;
}) {
  return (
    <div
      className={cn(
        "flex gap-3 border-b border-[var(--divider)] px-4 py-3 last:border-b-0",
        stacked ? "flex-col items-stretch" : "items-center justify-between",
      )}
    >
      <div className={cn("flex gap-2.5 min-w-0", desc ? "items-start" : "items-center")}>
        <div className={cn("flex h-7 w-7 shrink-0 items-center justify-center rounded-[7px] border border-[var(--border)] bg-[var(--surface-0)] text-[var(--text-2)]", desc && "mt-0.5")}>
          {icon}
        </div>
        <div className="min-w-0">
          <div className="text-[13.5px] font-medium text-[var(--text)]">{title}</div>
          {desc && <div className="mt-0.5 text-[12px] leading-snug text-[var(--text-2)]">{desc}</div>}
        </div>
      </div>
      <div className={cn("shrink-0", stacked && "pl-[38px]")}>{control}</div>
    </div>
  );
}

function GeneralSection() {
  const t = useT();
  const lang = useLang();
  const themeMode = useThemeMode();
  const app = useStore((s) => s.app);
  const gs = useStore((s) => s.generalSettings);
  const autostartAvailable = Boolean(app?.autostartAvailable);
  const defaultMouseMode = useStore((s) => s.defaultMouseMode);
  const toolbarDock = useStore((s) => s.toolbarDock);
  const [err, setErr] = useState<string | null>(null);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const { reduced, snappy } = useReducedMotionSpring();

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
    <div className="flex flex-col gap-3">
      {err && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{err}</span>
        </div>
      )}

      <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-2">
        {/* Card 1: 常规与外观 */}
        <Card title={t("settings.card.general")} padding="none">
          {api.kind === "desktop" && (
            <>
              <BentoRow
                icon={<Power size={14} strokeWidth={1.5} aria-hidden />}
                title={t("settings.autostart")}
                desc={
                  autostartAvailable
                    ? t("settings.autostartDesc")
                    : `${t("settings.autostartDesc")} · ${t("settings.autostartInstalledOnly")}`
                }
                control={
                  <Switch
                    checked={autostartAvailable ? (gs?.autostart ?? false) : false}
                    disabled={!gs || !autostartAvailable}
                    onCheckedChange={(checked) => {
                      if (!autostartAvailable) return;
                      void patch({ autostart: checked });
                    }}
                  />
                }
              />
              <BentoRow
                icon={<Monitor size={14} strokeWidth={1.5} aria-hidden />}
                title={t("settings.startMinimized")}
                desc={t("settings.startMinimizedDesc")}
                control={
                  <Switch
                    checked={gs?.startMinimized ?? true}
                    disabled={!gs}
                    onCheckedChange={(checked) => void patch({ startMinimized: checked })}
                  />
                }
              />
            </>
          )}
          <BentoRow
            icon={<Sun size={14} strokeWidth={1.5} aria-hidden />}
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
          <BentoRow
            icon={<Monitor size={14} strokeWidth={1.5} aria-hidden />}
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
        </Card>

        {/* Card 2: 会话与系统行为 */}
        <Card title={t("settings.card.sessionBehavior")} padding="none">
          {api.kind === "desktop" && (
            <>
              <BentoRow
                icon={<Lock size={14} strokeWidth={1.5} aria-hidden />}
                title={t("settings.lockOnEnd")}
                desc={t("settings.lockOnEndDesc")}
                control={
                  <Switch
                    checked={gs?.lockOnEnd ?? false}
                    disabled={!gs}
                    onCheckedChange={(checked) => void patch({ lockOnEnd: checked })}
                  />
                }
              />
              {gs?.preventSleep !== null && gs?.preventSleep !== undefined && (
                <BentoRow
                  icon={<Monitor size={14} strokeWidth={1.5} aria-hidden />}
                  title={t("settings.preventSleep")}
                  desc={t("settings.preventSleepDesc")}
                  control={
                    <Switch
                      checked={gs.preventSleep}
                      onCheckedChange={(checked) => void patch({ preventSleep: checked })}
                    />
                  }
                />
              )}
              <BentoRow
                icon={<Clipboard size={14} strokeWidth={1.5} aria-hidden />}
                title={t("settings.clipboardSync")}
                desc={t("settings.clipboardSyncDesc")}
                control={
                  <Switch
                    checked={gs?.clipboardSync ?? true}
                    disabled={!gs}
                    onCheckedChange={(checked) => void patch({ clipboardSync: checked })}
                  />
                }
              />
            </>
          )}
          <BentoRow
            stacked
            icon={<Mouse size={14} strokeWidth={1.5} aria-hidden />}
            title={t("settings.defaultMouse")}
            desc={t("settings.defaultMouseDesc")}
            control={
              <SegmentedControl<MouseMode>
                size="sm"
                ariaLabel={t("settings.defaultMouse")}
                value={defaultMouseMode}
                options={MOUSE_MODES.map((m) => ({ value: m, label: t(`mouse.${m}`) }))}
                onChange={(m) => updateDefaultMouseMode(m)}
              />
            }
          />
          <BentoRow
            stacked
            icon={<PanelTop size={14} strokeWidth={1.5} aria-hidden />}
            title={t("settings.toolbarDock")}
            desc={t("settings.toolbarDockDesc")}
            control={
              <SegmentedControl<ToolbarDock>
                size="sm"
                ariaLabel={t("settings.toolbarDock")}
                value={toolbarDock}
                options={TOOLBAR_DOCKS.map((d) => ({ value: d, label: t(`toolbar.dock.${d}`) }))}
                onChange={(d) => updateToolbarDock(d)}
              />
            }
          />
          <div>
            <button
              type="button"
              className={cn(
                "flex w-full items-center justify-between gap-3 px-4 py-3 text-left transition-colors hover:bg-[var(--surface-3)]",
                shortcutsOpen && "border-b border-[var(--divider)]",
              )}
              aria-expanded={shortcutsOpen}
              onClick={() => setShortcutsOpen((v) => !v)}
            >
              <div className="flex items-start gap-2.5 min-w-0">
                <div className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-[7px] border border-[var(--border)] bg-[var(--surface-0)] text-[var(--text-2)]">
                  <Keyboard size={14} strokeWidth={1.5} aria-hidden />
                </div>
                <div className="min-w-0">
                  <div className="text-[13.5px] font-medium text-[var(--text)]">{t("settings.shortcutTitle")}</div>
                  <div className="mt-0.5 text-[12px] leading-snug text-[var(--text-2)]">{t("settings.comboNoteDesc")}</div>
                </div>
              </div>
              <span className="inline-flex shrink-0 text-[var(--text-3)]" aria-hidden>
                <MorphIcon icon={shortcutsOpen ? ChevronUpData : ChevronDownData} size={15} />
              </span>
            </button>
            <AnimatePresence initial={false}>
              {shortcutsOpen && (
                <motion.div
                  key="shortcuts-panel"
                  initial={reduced ? { opacity: 0 } : { height: 0, opacity: 0 }}
                  animate={{ height: "auto", opacity: 1 }}
                  exit={reduced ? { opacity: 0 } : { height: 0, opacity: 0 }}
                  transition={{ height: SPRING_REDUCED, opacity: snappy }}
                  className="overflow-hidden"
                >
                  <div className="p-3.5">
                    <div className="am-keys m-0">
                      <Keys keys={["Ctrl", "T"]}>{t("shortcut.newTab")}</Keys>
                      <Keys keys={["Ctrl", "W"]}>{t("shortcut.closeTab")}</Keys>
                      <Keys keys={["Ctrl", "Tab"]}>{t("shortcut.nextTab")}</Keys>
                      <Keys keys={["Ctrl", "1~9"]}>{t("shortcut.nthTab")}</Keys>
                      <Keys keys={["Ctrl", "Shift", "T"]}>{t("shortcut.reopen")}</Keys>
                    </div>
                  </div>
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        </Card>
      </div>
    </div>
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
      <Card padding="md">
        <div className="text-[13px] text-[var(--text-2)]">{t("settings.desktopOnlyNotice")}</div>
      </Card>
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
    <div className="flex flex-col gap-3">
      {err && (
        <div className="error-box left" role="alert">
          <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
          <span>{err}</span>
        </div>
      )}

      <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-2">
        <Card title={t("settings.card.hostAccess")} padding="none">
          <BentoRow
            icon={<Shield size={14} strokeWidth={1.5} aria-hidden />}
            title={t("host.allowAssist")}
            desc={t("host.statusTempConfirm")}
            control={
              <Switch
                checked={host?.allowRemoteAssist ?? true}
                disabled={!host}
                onCheckedChange={(checked) => void run(() => api.hostSetAllowRemoteAssist(checked))}
              />
            }
          />
          <BentoRow
            icon={<Shield size={14} strokeWidth={1.5} aria-hidden />}
            title={t("settings.requireLocalConfirm")}
            desc={t("settings.requireLocalConfirmDesc")}
            control={
              <Switch
                checked={host?.requireLocalConfirm ?? true}
                disabled={!host}
                onCheckedChange={(checked) => void run(() => api.hostSetRequireLocalConfirm(checked))}
              />
            }
          />
          <BentoRow
            icon={<Lock size={14} strokeWidth={1.5} aria-hidden />}
            title={t("settings.lockOnCircuitBreak")}
            desc={t("settings.lockOnCircuitBreakDesc")}
            control={
              <Switch
                checked={gs?.lockOnCircuitBreak ?? false}
                disabled={!gs}
                onCheckedChange={(checked) => void run(() => updateGeneralSettings({ lockOnCircuitBreak: checked }))}
              />
            }
          />
        </Card>

        <Card title={t("settings.card.security")} padding="none">
          <BentoRow
            stacked
            icon={<Shield size={14} strokeWidth={1.5} aria-hidden />}
            title={t("host.authAndCode")}
            control={
              <div className="flex flex-wrap items-center justify-start gap-2">
                <Select<AuthMode>
                  value={host?.authMode ?? "temporaryOnly"}
                  disabled={!host}
                  align="left"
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
                  align="left"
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
          <BentoRow
            icon={<Lock size={14} strokeWidth={1.5} aria-hidden />}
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
              <Button variant="secondary" size="sm" onClick={() => setFixedModal(true)}>
                {t("host.fixed.manage")}
              </Button>
            }
          />
          <BentoRow
            icon={<Shield size={14} strokeWidth={1.5} aria-hidden />}
            title={t("settings.privacyStatus")}
            desc={t("settings.privacyStatusDesc")}
            control={
              <Badge variant={gs?.privacyMode ? "online" : "neutral"} dot={Boolean(gs?.privacyMode)}>
                {t(gs?.privacyMode ? "settings.privacyOn" : "settings.privacyOff")}
              </Badge>
            }
          />
        </Card>
      </div>

      <AnimatePresence>
        {fixedModal && <FixedCodeModal key="fixed-code-modal" onClose={() => setFixedModal(false)} />}
      </AnimatePresence>
    </div>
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
    updateDefaultQuality({ ...q, ...patch });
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
    <div className="flex flex-col gap-4">
      {/* 默认画质与编码（全宽） */}
      <Card
        title={
          <span className="inline-flex items-center gap-2">
            <span>{t("settings.defaultQuality")}</span>
            {preset === null && <Badge>{t("quality.custom")}</Badge>}
          </span>
        }
        description={t("settings.defaultQualityDesc")}
        padding="none"
      >
        <div className="flex flex-col gap-3.5 px-5 py-4">
          <SegmentedControl
            size="sm"
            wrap
            fullWidth
            ariaLabel={t("quality.preset")}
            value={preset ?? "__custom__"}
            options={PRESETS.map((p) => ({
              value: p.id,
              label: presetName(p.id),
              title: presetDesc(p.id),
            }))}
            onChange={(id) => {
              const found = PRESETS.find((p) => p.id === id);
              if (found) updateDefaultQuality(presetSettings(found.id, q.codec));
            }}
          />

          <div className="qp-grid">
            <span className="qp-label">{t("quality.resolution")}</span>
            <SegmentedControl
              size="sm"
              fullWidth
              ariaLabel={t("quality.resolution")}
              value={String(q.maxShort)}
              options={RES_OPTIONS.map((r) => ({
                value: String(r.v),
                label: r.label ?? t("quality.native"),
              }))}
              onChange={(v) => patchQuality({ maxShort: Number(v) })}
            />

            <span className="qp-label">{t("quality.fps")}</span>
            <SegmentedControl
              size="sm"
              fullWidth
              ariaLabel={t("quality.fps")}
              value={String(q.fps)}
              options={FPS_OPTIONS.map((f) => ({ value: String(f), label: `${f}` }))}
              onChange={(v) => patchQuality({ fps: Number(v) })}
            />

            <span className="qp-label">{t("quality.bitrate")}</span>
            <div className="qp-bitrate">
              <Slider
                min={0}
                max={100}
                step={0.5}
                value={toSlider(q.bitrateKbps)}
                ariaLabel={t("quality.bitrate")}
                onChange={(val) => patchQuality({ bitrateKbps: fromSlider(val) })}
              />
              <span className="qp-value tabular-nums">{fmtKbps(q.bitrateKbps)}</span>
            </div>

            <span className="qp-label">{t("quality.adaptive")}</span>
            <div className="flex justify-end">
              <Switch
                checked={q.adaptive}
                ariaLabel={t("quality.adaptive")}
                onCheckedChange={(checked) => patchQuality({ adaptive: checked })}
              />
            </div>

            <span className="qp-label">{t("quality.codec")}</span>
            <SegmentedControl
              size="sm"
              fullWidth
              ariaLabel={t("quality.codec")}
              value={q.codec}
              options={[
                { value: "auto", label: t("codec.autoRecommended"), title: t("codec.hint.auto") },
                ...CODEC_PRIORITY.map((c: Codec) => {
                  const ok = decoders.includes(c);
                  return {
                    value: c,
                    label: CODEC_LABEL[c],
                    disabled: !ok,
                    title: ok ? codecHint(c) : t("quality.noDecoder"),
                  };
                }),
              ]}
              onChange={(c) => patchQuality({ codec: c as DefaultQualitySettings["codec"] })}
            />
          </div>

          <div className="flex items-center gap-1.5 text-[12px] text-[var(--text-2)] tabular-nums">
            <SlidersHorizontal size={13} strokeWidth={1.5} aria-hidden />
            <span>
              {preset
                ? presetDesc(preset)
                : `${q.maxShort ? `${q.maxShort}p` : t("quality.native")} · ${q.fps}fps · ${fmtKbps(q.bitrateKbps)}`}
            </span>
          </div>
        </div>
      </Card>

      {(api.kind === "desktop" || api.serverSettings) && (
        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-2">
          {/* GPU 偏好卡片 */}
          {api.kind === "desktop" && (
            <Card
              title={
                <span className="inline-flex items-center gap-2">
                  <Cpu size={15} strokeWidth={1.5} aria-hidden />
                  <span>{t("settings.card.gpu")}</span>
                </span>
              }
              padding="md"
              className="flex flex-col gap-4"
            >
              <div className="flex flex-col gap-2">
                <div>
                  <div className="text-[13.5px] font-medium text-[var(--text)]">{t("settings.encoderGpu")}</div>
                  <p className="mt-0.5 text-[12px] text-[var(--text-2)]">{t("settings.encoderGpuDesc")}</p>
                </div>
                {gpuErr && (
                  <div className="error-box left" role="alert">
                    <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
                    <span>{gpuErr}</span>
                  </div>
                )}
                <SegmentedControl<EncoderGpuPreference>
                  size="sm"
                  fullWidth
                  ariaLabel={t("settings.encoderGpu")}
                  value={gs?.encoderGpu ?? "auto"}
                  options={(["auto", "integrated", "discrete"] as const).map((pref) => ({
                    value: pref,
                    label: t(`settings.encoderGpu.${pref}`),
                    disabled: !gs,
                  }))}
                  onChange={(pref) => void setEncoderGpu(pref)}
                />
              </div>

              {OS === "win" && (
                <div className="flex flex-col gap-2 border-t border-[var(--divider)] pt-3.5">
                  <div>
                    <div className="text-[13.5px] font-medium text-[var(--text)]">{t("settings.virtualDisplayGpu")}</div>
                    <p className="mt-0.5 text-[12px] text-[var(--text-2)]">{t("settings.virtualDisplayGpuDesc")}</p>
                  </div>
                  {vddGpuErr && (
                    <div className="error-box left" role="alert">
                      <AlertTriangle size={15} strokeWidth={1.5} aria-hidden />
                      <span>{vddGpuErr}</span>
                    </div>
                  )}
                  <SegmentedControl<EncoderGpuPreference>
                    size="sm"
                    fullWidth
                    ariaLabel={t("settings.virtualDisplayGpu")}
                    value={gs?.virtualDisplayGpu ?? "auto"}
                    options={(["auto", "integrated", "discrete"] as const).map((pref) => ({
                      value: pref,
                      label: t(`settings.virtualDisplayGpu.${pref}`),
                      disabled: !gs,
                    }))}
                    onChange={(pref) => void setVirtualDisplayGpu(pref)}
                  />
                </div>
              )}
            </Card>
          )}

          {/* 中转服务器表单 */}
          {api.serverSettings && (
            <Card
              title={
                <span className="inline-flex items-center gap-2">
                  <Server size={15} strokeWidth={1.5} aria-hidden />
                  <span>{t("settings.card.server")}</span>
                </span>
              }
              padding="md"
            >
              <ServerForm
                autoFocus={false}
                onSaved={(_cfg, changed) => {
                  if (changed) store.serverSwitched();
                }}
              />
            </Card>
          )}
        </div>
      )}
    </div>
  );
}

function AboutSection() {
  const t = useT();
  const app = useStore((s) => s.app);
  const web = api.kind === "web";

  return (
    <Card padding="md" className="flex flex-col gap-4">
      <div className="flex items-center gap-3">
        <Logo size={36} />
        <div>
          <div className="text-[15px] font-bold text-[var(--text)]">Airhand</div>
          <div className="text-[12px] text-[var(--text-2)] tabular-nums">
            {t(web ? "menu.versionWeb" : "menu.version", { version: app?.version ?? "—" })}
          </div>
        </div>
      </div>

      <div className="am-group m-0">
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
              <div className="flex items-center gap-1.5">
                <CopyButton text={app.configPath} />
                {api.openConfigDir && (
                  <Button variant="secondary" size="sm" className="h-7 px-2.5 text-[12px]" onClick={() => void api.openConfigDir?.()}>
                    {t("settings.openDir")}
                  </Button>
                )}
              </div>
            </div>
            <div className="am-path">{breakablePath(app.configPath)}</div>
          </div>
        )}
      </div>

      <UpdateGroup />
    </Card>
  );
}
