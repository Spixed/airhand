import assert from "node:assert/strict";
import { test } from "node:test";
import {
  DEFAULT_PRESET,
  PRESETS,
  fmtKbps,
  fromSlider,
  loadDefaultQuality,
  matchPreset,
  presetSettings,
  saveDefaultQuality,
  toSlider,
} from "../src/lib/quality-core.ts";
import {
  formatShareInvite,
  isTempPairingCode,
  isValidControlCode,
  isValidPairingInput,
  normalizeCodeDigits,
  normalizePairingInput,
  parseInviteText,
} from "../src/lib/invite.ts";
import { getThemeMode, resolveTheme } from "../src/lib/theme.ts";

test("presets include all 6 unified presets including ultra 120fps", () => {
  assert.deepEqual(
    PRESETS.map((p) => p.id),
    ["saver", "balanced", "smooth", "hd", "native", "ultra"],
  );
  const ultra = presetSettings("ultra", "h265");
  assert.deepEqual(ultra, { fps: 120, bitrateKbps: 40000, maxShort: 0, adaptive: true, codec: "h265" });
  assert.equal(matchPreset(ultra), "ultra");
  assert.equal(matchPreset({ ...ultra, adaptive: false }), null);
  assert.equal(matchPreset({ ...ultra, bitrateKbps: 39000 }), null);
});

test("bitrate slider uses logarithmic mapping and precision rules", () => {
  assert.equal(fromSlider(0), 500);
  assert.equal(fromSlider(100), 100000);
  const mid = fromSlider(toSlider(8500));
  assert.ok(mid >= 8000 && mid <= 9000);
  assert.equal(fmtKbps(500), "500 kbps");
  assert.equal(fmtKbps(4500), "4.5 Mbps");
  assert.equal(fmtKbps(40000), "40 Mbps");
});

test("defaultQuality storage persists custom parameters and supports legacy preset ids", () => {
  const mem = new Map<string, string>();
  const storage = {
    getItem: (k: string) => mem.get(k) ?? null,
    setItem: (k: string, v: string) => void mem.set(k, v),
  };

  assert.equal(matchPreset(loadDefaultQuality(storage)), DEFAULT_PRESET);
  assert.equal(loadDefaultQuality(storage).codec, "auto");

  mem.set("airhand.defaultQuality", "ultra");
  assert.equal(loadDefaultQuality(storage).fps, 120);
  assert.equal(loadDefaultQuality(storage).codec, "auto");

  const custom = { fps: 90, bitrateKbps: 22000, maxShort: 1440, adaptive: false, codec: "av1" as const };
  saveDefaultQuality(custom, storage);
  assert.deepEqual(loadDefaultQuality(storage), custom);

  const autoCustom = { fps: 60, bitrateKbps: 16000, maxShort: 1440, adaptive: true, codec: "auto" as const };
  saveDefaultQuality(autoCustom, storage);
  assert.deepEqual(loadDefaultQuality(storage), autoCustom);
});

test("invite formatting, clipboard parsing, and pairing normalization handle v11 codes", () => {
  const share = formatShareInvite("123 456", "Ab23 Cd45");
  assert.equal(share, "Airhand 远程协助\n设备 ID：123 456\n验证码：Ab23 Cd45");

  const parsed = parseInviteText(share);
  assert.deepEqual(parsed, { code: "123456", pairing: "Ab23Cd45" });

  // 含连字符的固定密码不被剥离 `-`，轨道 A 空格分隔临时码仍去除空格
  const fixedShare = "Airhand 远程协助\n设备 ID：123 456\n验证码：Ab23-Cd45";
  assert.deepEqual(parseInviteText(fixedShare), { code: "123456", pairing: "Ab23-Cd45" });

  assert.equal(isTempPairingCode("Ab23 Cd45"), true);
  assert.equal(isTempPairingCode("Ab23-Cd45"), false);
  assert.equal(isTempPairingCode("0000 1111"), false);
  assert.equal(normalizePairingInput(" Ab23 Cd45 "), "Ab23Cd45");
  assert.equal(normalizePairingInput(" Ab23-Cd45 "), "Ab23-Cd45");
  assert.equal(normalizePairingInput("  My$FixedPass!1 "), "My$FixedPass!1");
  assert.equal(isValidPairingInput("Ab23 Cd45"), true);
  assert.equal(isValidPairingInput("Ab23-Cd45"), true);
  assert.equal(isValidPairingInput("Short1!"), false);
  assert.equal(isValidPairingInput("My$FixedPass!1"), true);
  assert.equal(normalizeCodeDigits("123 456 789"), "123456");
  assert.equal(isValidControlCode("123456"), true);
  assert.equal(isValidControlCode("012345"), false);
});

test("resolveTheme handles light, dark, and system modes and defaults to system", () => {
  assert.equal(getThemeMode(), "system");
  assert.equal(resolveTheme("light", true), "light");
  assert.equal(resolveTheme("dark", false), "dark");
  assert.equal(resolveTheme("system", false), "light");
  assert.equal(resolveTheme("system", true), "dark");
});
