# Changelog

All notable changes to `Spixed/airhand` (evolved from [sqlpxc/airhand](https://github.com/sqlpxc/airhand) under the MIT license) are documented in this file.

## [0.5.0] - 2026-12-05

### Highlights

- **Protocol v11**: Adds dual-track pairing, granular per-session permissions (watch, input control, clipboard, audio, privacy mode, elevated UAC control), Watch Mode, and live permission updates/downgrades.
- **Cross-Platform Self-Control Protection & Host Security Popup**:
  - Windows 5-layer self-protection (window/tray input guard, dynamic desktop-integrity UAC checks, service DACL & config ACL hardening, watchdog circuit breaker, and a `TopMost` + `WDA_EXCLUDEFROMCAPTURE` host control popup);
  - Collapsible capsule host popup with semi-transparent styling, borderless no-shadow rendering, and seamless remote mouse pass-through (stationary remote cursor never triggers button-hover cursors; local physical mouse movement restores local clicks immediately);
  - Self-protection parity across macOS (CoreGraphics window/PID guard allowing top-left window controls), Linux X11 (`_NET_WM_PID` with top-right 138×40 control hotzone), and Android (accessibility self-control guard with system navigation escape hatch).
- **Windows `Ctrl+Alt+Del` & Virtual Display Upgrades**:
  - Routes `Ctrl+Alt+Del` via a cross-process `Global\Airhand.SendSAS` event to the Session 0 Windows service (`--service`) calling `sas.dll!SendSAS(FALSE)` with automatic `SoftwareSASGeneration` policy setup;
  - Fixes lid-closed 30-second reconnect `NoDisplays` caused by `QueryDisplayConfig` returning `0x80070057` when headless;
  - Persists the host's last primary monitor resolution & high refresh rate across restarts and adds a 5-second settle verification window so Windows does not snap the virtual display back to `1920×1080 @ 60Hz`;
  - Adds Windows-only **Host encoder GPU preference** and **Virtual display GPU preference** (Auto / Integrated power saving / Discrete GPU).
- **Desktop Console & Mobile Experience**:
  - Refreshed multi-tab desktop console UI with 6 quality presets + custom settings and `Ctrl+Alt+Del` shortcut support;
  - Automatically enables remote cursor drawing in Watch Mode and on live control downgrades across Desktop, Web, Android, and iOS;
  - Android adds up to 120 fps support, foreground keepalive, a 3-tab detached shortcut keyboard, Watch Mode / host permission controls, and a lower-opacity touch-through `StatsHud`;
  - iOS adds Watch Mode / host permission parity and a translucent touch-through composing bar.
- **Installer, Logging & Release Pipeline**:
  - Windows NSIS upgrades preserve the existing `Airhand` service and custom registry values, with a custom NSIS template that skips the "uninstall before installing" wizard page on upgrades;
  - Unified `info` / `debug` / `warn` logging stratification across host modules (silent by default, toggleable via `AIRHAND_LOG` registry/env filter);
  - Consolidated Apple (iOS + macOS arm64/x64) CI runner with DMG packaging retries and automated bilingual Release Notes.
