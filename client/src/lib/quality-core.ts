import type { Codec, CodecPref, DefaultQualitySettings, QualitySettings } from "./api";

export type PresetId = "saver" | "balanced" | "smooth" | "hd" | "native" | "ultra";
export type { CodecPref, DefaultQualitySettings };

export interface Preset {
  id: PresetId;
  settings: Omit<QualitySettings, "codec">;
}

/** 预设：从省流到极速高刷。码率是上限，画面静止时几乎不占带宽。 */
export const PRESETS: Preset[] = [
  { id: "saver", settings: { fps: 24, bitrateKbps: 1200, maxShort: 720, adaptive: true } },
  { id: "balanced", settings: { fps: 30, bitrateKbps: 4000, maxShort: 1080, adaptive: true } },
  { id: "smooth", settings: { fps: 60, bitrateKbps: 8000, maxShort: 1080, adaptive: true } },
  { id: "hd", settings: { fps: 60, bitrateKbps: 16000, maxShort: 1440, adaptive: true } },
  { id: "native", settings: { fps: 60, bitrateKbps: 30000, maxShort: 0, adaptive: true } },
  { id: "ultra", settings: { fps: 120, bitrateKbps: 40000, maxShort: 0, adaptive: true } },
];

export const DEFAULT_PRESET: PresetId = "balanced";

export const FPS_OPTIONS = [15, 24, 30, 60, 90, 120] as const;

export const RES_OPTIONS: { v: number; label?: string }[] = [
  { v: 720, label: "720p" },
  { v: 1080, label: "1080p" },
  { v: 1440, label: "1440p" },
  { v: 2160, label: "4K" },
  { v: 0 },
];

export const MIN_KBPS = 500;
export const MAX_KBPS = 100_000;

export function toSlider(kbps: number): number {
  const clamped = Math.max(MIN_KBPS, Math.min(MAX_KBPS, kbps));
  return (Math.log(clamped / MIN_KBPS) / Math.log(MAX_KBPS / MIN_KBPS)) * 100;
}

export function fromSlider(v: number): number {
  const clamped = Math.max(0, Math.min(100, v));
  const k = MIN_KBPS * Math.pow(MAX_KBPS / MIN_KBPS, clamped / 100);
  const rounded = k >= 10000 ? Math.round(k / 1000) * 1000 : Math.round(k / 100) * 100;
  return Math.max(MIN_KBPS, Math.min(MAX_KBPS, rounded));
}

export const fmtKbps = (k: number) =>
  k >= 1000 ? `${(k / 1000).toFixed(k >= 10000 ? 0 : 1)} Mbps` : `${Math.round(k)} kbps`;

export const DEFAULT_CODEC_PREF: CodecPref = "auto";

export function presetSettings(id: PresetId): DefaultQualitySettings;
export function presetSettings(id: PresetId, codec: Codec): QualitySettings;
export function presetSettings(id: PresetId, codec: CodecPref): DefaultQualitySettings;
export function presetSettings(id: PresetId, codec: CodecPref = DEFAULT_CODEC_PREF): DefaultQualitySettings {
  const p = PRESETS.find((x) => x.id === id) ?? PRESETS[1];
  return { ...p.settings, codec };
}

/** 判断当前设置是否与某个预设一致 */
export function matchPreset(s: Pick<QualitySettings, "fps" | "bitrateKbps" | "maxShort" | "adaptive">): PresetId | null {
  const p = PRESETS.find(
    (x) =>
      x.settings.fps === s.fps &&
      x.settings.bitrateKbps === s.bitrateKbps &&
      x.settings.maxShort === s.maxShort &&
      x.settings.adaptive === s.adaptive,
  );
  return p?.id ?? null;
}

const DEFAULT_QUALITY_KEY = "airhand.defaultQuality";
const LEGACY_PRESET_KEY = "airhand.defaultPreset";

export function normalizeQuality(raw: Partial<QualitySettings> | null | undefined, fallbackCodec?: Codec): QualitySettings;
export function normalizeQuality(
  raw: Partial<DefaultQualitySettings> | null | undefined,
  fallbackCodec: CodecPref,
): DefaultQualitySettings;
export function normalizeQuality(
  raw: Partial<DefaultQualitySettings> | null | undefined,
  fallbackCodec: CodecPref = "h264",
): DefaultQualitySettings {
  const base = presetSettings(DEFAULT_PRESET, fallbackCodec);
  if (!raw || typeof raw !== "object") return base;
  const fps = typeof raw.fps === "number" && Number.isFinite(raw.fps) ? Math.max(1, Math.min(120, Math.round(raw.fps))) : base.fps;
  const bitrateKbps =
    typeof raw.bitrateKbps === "number" && Number.isFinite(raw.bitrateKbps)
      ? Math.max(MIN_KBPS, Math.min(MAX_KBPS, Math.round(raw.bitrateKbps)))
      : base.bitrateKbps;
  const maxShort =
    typeof raw.maxShort === "number" && Number.isFinite(raw.maxShort) ? Math.max(0, Math.round(raw.maxShort)) : base.maxShort;
  const adaptive = typeof raw.adaptive === "boolean" ? raw.adaptive : base.adaptive;
  const codec: CodecPref =
    raw.codec === "auto" || raw.codec === "h264" || raw.codec === "h265" || raw.codec === "av1" ? raw.codec : fallbackCodec;
  return { fps, bitrateKbps, maxShort, adaptive, codec };
}

/** 读取默认画质设置（向后兼容旧版仅存 preset id 字符串的情况，默认编码偏好为 "auto"） */
export function loadDefaultQuality(storage: Pick<Storage, "getItem"> | undefined = globalThis.localStorage): DefaultQualitySettings {
  try {
    const raw = storage?.getItem(DEFAULT_QUALITY_KEY);
    if (raw) {
      if (PRESETS.some((p) => p.id === raw)) return presetSettings(raw as PresetId, DEFAULT_CODEC_PREF);
      return normalizeQuality(JSON.parse(raw) as Partial<DefaultQualitySettings>, DEFAULT_CODEC_PREF);
    }
    const legacy = storage?.getItem(LEGACY_PRESET_KEY);
    if (legacy && PRESETS.some((p) => p.id === legacy)) return presetSettings(legacy as PresetId, DEFAULT_CODEC_PREF);
  } catch {
    // 忽略损坏的本地存储
  }
  return presetSettings(DEFAULT_PRESET, DEFAULT_CODEC_PREF);
}

export function saveDefaultQuality(
  q: DefaultQualitySettings,
  storage: Pick<Storage, "setItem"> | undefined = globalThis.localStorage,
): void {
  try {
    storage?.setItem(DEFAULT_QUALITY_KEY, JSON.stringify(normalizeQuality(q, q.codec)));
  } catch {
    // ignore storage errors
  }
}

export const CODEC_LABEL: Record<Codec, string> = {
  h264: "H.264",
  h265: "H.265 / HEVC",
  av1: "AV1",
};
