import { useEffect, useId, useRef, useState } from "react";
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
import { IconInfo } from "./Icons";
import { Popover } from "./Popover";

export { fmtKbps } from "../lib/presets";

/**
 * 左边一列的名称。有说明的带一个 ⓘ，鼠标停在名称上显示说明：说明文字不再平铺在面板里，窗口矮时也放得下。
 * `htmlFor`：点名称就切换右边的开关
 */
function Label({ text, hint, htmlFor }: { text: string; hint?: string; htmlFor?: string }) {
  return (
    <label className="qp-label" title={hint} htmlFor={htmlFor}>
      {text}
      {hint && <IconInfo size={12} />}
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
      <div className="qp-head pop-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
        <span>{t("quality.title")}</span>
        {preset === null && <span className="badge info">{t("quality.custom")}</span>}
      </div>

      <div className="qp-body">
        <div className="segmented wrap" role="group" aria-label={t("quality.preset")}>
          {PRESETS.map((p) => (
            <button
              key={p.id}
              className={preset === p.id ? "active" : ""}
              title={presetDesc(p.id)}
              onClick={() => s.updateSettings(presetSettings(p.id, cur.codec))}
            >
              {presetName(p.id)}
            </button>
          ))}
        </div>

        <div className="qp-grid">
          <Label text={t("quality.resolution")} />
          <div className="segmented">
            {RES_OPTIONS.map((r) => (
              <button key={r.v} className={cur.maxShort === r.v ? "active" : ""} onClick={() => apply({ maxShort: r.v })}>
                {r.label ?? t("quality.native")}
              </button>
            ))}
          </div>

          <Label text={t("quality.fps")} />
          <div className="segmented">
            {FPS_OPTIONS.map((f) => (
              <button key={f} className={cur.fps === f ? "active" : ""} onClick={() => apply({ fps: f })}>
                {f}
              </button>
            ))}
          </div>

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
            <span className="qp-value">{fmtKbps(draftKbps)}</span>
          </div>

          <Label text={t("quality.adaptive")} hint={t("quality.adaptiveHint")} htmlFor={adaptiveId} />
          <input
            id={adaptiveId}
            type="checkbox"
            className="switch"
            checked={cur.adaptive}
            onChange={(e) => apply({ adaptive: e.target.checked })}
          />

          <Label text={t("quality.codec")} />
          <div className="segmented">
            <button
              className={s.autoCodec ? "active" : ""}
              onClick={() => s.setCodecPref("auto")}
              title={t("codec.hint.auto")}
            >
              {t("codec.auto")}
            </button>
            {CODEC_PRIORITY.map((c) => {
              const ok = codecOk(c);
              const why = !decoders.includes(c) ? t("quality.noDecoder") : t("quality.noEncoder");
              return (
                <button
                  key={c}
                  className={!s.autoCodec && activeCodec === c ? "active" : ""}
                  disabled={!ok}
                  onClick={() => s.setCodecPref(c)}
                  title={ok ? codecHint(c) : why}
                >
                  {CODEC_LABEL[c]}
                </button>
              );
            })}
          </div>

          {/* 本机显示的偏好，不发给对方；所有连接通用（见 store.ts） */}
          <div className="qp-section">{t("quality.local")}</div>
          <Label text={t("quality.enhance")} hint={t("quality.enhance.hint")} />
          <div className="segmented">
            {ENHANCE_LEVELS.map((l) => (
              <button key={l} className={enhance === l ? "active" : ""} onClick={() => store.setEnhance(l)}>
                {t(`quality.enhance.${l}`)}
              </button>
            ))}
          </div>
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
