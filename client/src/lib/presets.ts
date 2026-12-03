import type { Codec } from "./api";
import { t } from "./i18n";
import type { PresetId } from "./quality-core";

export * from "./quality-core";

export const presetName = (id: PresetId) => t(`preset.${id}`);
export const presetDesc = (id: PresetId) => t(`preset.${id}.desc`);
export const codecHint = (c: Codec) => t(`codec.hint.${c}`);
