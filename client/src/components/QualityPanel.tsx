import { useEffect, useId, useRef, useState } from "react";
import { Info } from "lucide-react";
import type { Codec, QualitySettings } from "../lib/api";
import { useT } from "../lib/i18n";
import { CODEC_PRIORITY, codecUsable } from "../lib/codec";
import { ENHANCE_LEVELS } from "../lib/enhance";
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
import type { RemoteSession } from "../lib/session";
import { store, useSession, useStore } from "../lib/store";
import { Popover } from "./Popover";
import { Badge } from "./ui/Badge";
import { SegmentedControl } from "./ui/SegmentedControl";
import { Switch } from "./ui/Switch";

export { fmtKbps } from "../lib/presets";

/**
 * 左边一列的名称。有说明的带一个 ⓘ，鼠标停在名称上显示说明：说明文字不再平铺在面板里，窗口矮时也放得下。
 * `htmlFor`：点名称就切换右边的开关
 */
function Label({ text, hint, htmlFor }: { text: string; hint?: string; htmlFor?: string }) {
  return (
    <label className="qp-label" title={hint} htmlFor={htmlFor}>
      {text}
      {hint && <Info size={12} strokeWidth={1.5} aria-hidden />}
    </label>
  );
}

/**
 * 画质面板：预设一行，下面是发给对方的各项设置（左名称 / 右控件，一项一行），最后是只影响本机显示的画面增强
 * （光标怎么显示在工具栏的鼠标菜单里，见 SessionView）。
 * 标题与底部的编码器信息固定，中间放不下时滚动（高度上限见 Popover 的 --pop-max-h）
 */
export function QualityPanel({ s, onClose }: { s: RemoteSession; onClose: () => void }) {
  const t = useT();
  useSession(s);
  const decoders = useStore((st) => st.decoders);
  const enhance = useStore((st) => st.enhance);
  const [draftKbps, setDraftKbps] = useState(s.settings.bitrateKbps);
  const timer = useRef<number | undefined>(undefined);
  const adaptiveId = useId();
  const cur = s.settings;
  const preset = matchPreset(cur);

  useEffect(() => setDraftKbps(cur.bitrateKbps), [cur.bitrateKbps]);

  const apply = (patch: Partial<QualitySettings>) => s.updateSettings({ ...s.settings, ...patch });
  const codecOk = (c: Codec) => codecUsable(c, decoders, s.hostCodecs);
  // 高亮对方实际在用的格式（与工具栏一致）：请求的格式对方建不起来时会回退到 H.264
  const activeCodec = s.encoder?.codec ?? cur.codec;
  const encoderLine =
    s.encoder &&
    t("quality.encoder", {
      name: s.encoder.name,
      kind: s.encoder.hardware ? t("quality.hardware") : t("quality.software"),
      size: `${s.encoder.width}×${s.encoder.height}`,
    });

  return (
    <Popover className="quality-panel" onClose={onClose}>
      <div className="qp-head pop-title flex items-center gap-2">
        <span>{t("quality.title")}</span>
        {preset === null && <Badge>{t("quality.custom")}</Badge>}
      </div>

      <div className="qp-body">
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
            if (found) s.updateSettings(presetSettings(found.id, cur.codec));
          }}
        />

        <div className="qp-grid">
          <Label text={t("quality.resolution")} />
          <SegmentedControl
            size="sm"
            fullWidth
            ariaLabel={t("quality.resolution")}
            value={String(cur.maxShort)}
            options={RES_OPTIONS.map((r) => ({
              value: String(r.v),
              label: r.label ?? t("quality.native"),
            }))}
            onChange={(v) => apply({ maxShort: Number(v) })}
          />

          <Label text={t("quality.fps")} />
          <SegmentedControl
            size="sm"
            fullWidth
            ariaLabel={t("quality.fps")}
            value={String(cur.fps)}
            options={FPS_OPTIONS.map((f) => ({ value: String(f), label: `${f}` }))}
            onChange={(v) => apply({ fps: Number(v) })}
          />

          <Label text={t("quality.bitrate")} hint={`0.5 ~ 100 Mbps · ${t("quality.idleHint")}`} />
          <div className="qp-bitrate">
            <input
              type="range"
              min={0}
              max={100}
              step={0.5}
              value={toSlider(draftKbps)}
              aria-label={t("quality.bitrate")}
              onChange={(e) => {
                const k = fromSlider(Number(e.target.value));
                setDraftKbps(k);
                clearTimeout(timer.current);
                timer.current = window.setTimeout(() => apply({ bitrateKbps: k }), 250);
              }}
            />
            <span className="qp-value tabular-nums">{fmtKbps(draftKbps)}</span>
          </div>

          <Label text={t("quality.adaptive")} hint={t("quality.adaptiveHint")} htmlFor={adaptiveId} />
          <div className="flex justify-end">
            <Switch
              id={adaptiveId}
              checked={cur.adaptive}
              onCheckedChange={(checked) => apply({ adaptive: checked })}
            />
          </div>

          <Label text={t("quality.codec")} />
          <SegmentedControl
            size="sm"
            fullWidth
            ariaLabel={t("quality.codec")}
            value={s.autoCodec ? "auto" : activeCodec}
            options={[
              { value: "auto", label: t("codec.auto"), title: t("codec.hint.auto") },
              ...CODEC_PRIORITY.map((c) => {
                const ok = codecOk(c);
                const why = !decoders.includes(c) ? t("quality.noDecoder") : t("quality.noEncoder");
                return {
                  value: c,
                  label: CODEC_LABEL[c],
                  disabled: !ok,
                  title: ok ? codecHint(c) : why,
                };
              }),
            ]}
            onChange={(c) => s.setCodecPref(c === "auto" ? "auto" : (c as Codec))}
          />

          {/* 本机显示的偏好，不发给对方；所有连接通用（见 store.ts） */}
          <div className="qp-section">{t("quality.local")}</div>
          <Label text={t("quality.enhance")} hint={t("quality.enhance.hint")} />
          <SegmentedControl
            size="sm"
            fullWidth
            ariaLabel={t("quality.enhance")}
            value={enhance}
            options={ENHANCE_LEVELS.map((l) => ({
              value: l,
              label: t(`quality.enhance.${l}`),
            }))}
            onChange={(l) => store.setEnhance(l)}
          />
        </div>
      </div>

      {encoderLine && (
        <div className="qp-foot" title={encoderLine}>
          {encoderLine}
        </div>
      )}
    </Popover>
  );
}
