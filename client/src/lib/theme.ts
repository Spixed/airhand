import { useSyncExternalStore } from "react";

export type ThemeMode = "light" | "dark" | "system";
export type ResolvedTheme = "light" | "dark";

const THEME_KEY = "airhand.theme";

function loadThemeMode(): ThemeMode {
  try {
    const raw = globalThis.localStorage?.getItem(THEME_KEY);
    if (raw === "light" || raw === "dark" || raw === "system") return raw;
  } catch {
    // ignore
  }
  return "system";
}

function systemPrefersDark(): boolean {
  try {
    return Boolean(globalThis.matchMedia?.("(prefers-color-scheme: dark)").matches);
  } catch {
    return false;
  }
}

export function resolveTheme(mode: ThemeMode, systemDark = systemPrefersDark()): ResolvedTheme {
  if (mode === "system") return systemDark ? "dark" : "light";
  return mode;
}

let themeMode: ThemeMode = loadThemeMode();
let resolved: ResolvedTheme = resolveTheme(themeMode);
const listeners = new Set<() => void>();
let persistHook: ((mode: ThemeMode) => void) | null = null;

function applyDocumentTheme(next: ResolvedTheme) {
  if (typeof document === "undefined") return;
  document.documentElement.dataset.theme = next;
  document.documentElement.style.colorScheme = next;
  const meta = document.querySelector('meta[name="color-scheme"]');
  if (meta) meta.setAttribute("content", next);
}

applyDocumentTheme(resolved);

if (typeof globalThis.matchMedia === "function") {
  const mql = globalThis.matchMedia("(prefers-color-scheme: dark)");
  const onSystemChange = () => {
    if (themeMode !== "system") return;
    const next = resolveTheme("system", mql.matches);
    if (next !== resolved) {
      resolved = next;
      applyDocumentTheme(resolved);
      for (const l of listeners) l();
    }
  };
  mql.addEventListener?.("change", onSystemChange);
}

export function getThemeMode(): ThemeMode {
  return themeMode;
}

export function getResolvedTheme(): ResolvedTheme {
  return resolved;
}

export function setThemePersist(fn: ((mode: ThemeMode) => void) | null) {
  persistHook = fn;
}

export function applyStoredThemeMode(mode: ThemeMode) {
  themeMode = mode;
  try {
    globalThis.localStorage?.setItem(THEME_KEY, mode);
  } catch {
    // ignore
  }
  const next = resolveTheme(mode);
  resolved = next;
  applyDocumentTheme(resolved);
  for (const l of listeners) l();
}

export function setThemeMode(mode: ThemeMode) {
  applyStoredThemeMode(mode);
  persistHook?.(mode);
}

const THEME_CYCLE: readonly ThemeMode[] = ["system", "light", "dark"];

export function toggleQuickTheme() {
  const idx = THEME_CYCLE.indexOf(themeMode);
  const next = THEME_CYCLE[(idx + 1) % THEME_CYCLE.length];
  setThemeMode(next);
}

function subscribe(fn: () => void) {
  listeners.add(fn);
  return () => {
    listeners.delete(fn);
  };
}

export function useThemeMode(): ThemeMode {
  return useSyncExternalStore(subscribe, getThemeMode);
}

export function useResolvedTheme(): ResolvedTheme {
  return useSyncExternalStore(subscribe, getResolvedTheme);
}
