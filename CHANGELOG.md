# Changelog

All notable changes to `Spixed/airhand` (evolved from [sqlpxc/airhand](https://github.com/sqlpxc/airhand) under the MIT license) are documented here.

## [0.5.1] - 2026-12-05

### Security Hardening

- **Windows service named-pipe peer verification & line cap**: Verifies the connecting process image path matches `airhand.exe` (preventing same-session processes from reading pairing codes or forging tray approvals) and caps IPC line reads at 64 KiB to prevent memory exhaustion.
- **Web console default auth policy & HTTPS enforcement**: Refuses to bind non-loopback addresses without `AIRHAND_WEB_PASSWORD` unless `AIRHAND_WEB_ALLOW_ANONYMOUS=1` is explicitly set; rejects non-loopback plaintext HTTP auth (308 redirect to HTTPS) and enforces `Secure` cookies over TLS / `AIRHAND_WEB_BEHIND_PROXY=1`.

## [0.5.0] - 2026-12-05

> **Upgrade note**: This release upgrades the wire protocol to **v11**. Update the relay server, clients, and web console together; v11 is not compatible with earlier v10 builds.

### Permissions & Security

- **Watch Mode & granular per-session permissions**: Connect in full Control Mode or view-only Watch Mode, and toggle input control, clipboard, audio, privacy mode, and Windows elevated (UAC) control independently per session in real time.
- **Invisible, click-through host security popup (Windows)**: Displays a compact, collapsible, semi-transparent control card on the host desktop that is completely hidden from remote capture (`WDA_EXCLUDEFROMCAPTURE`). Remote mouse movement and clicks pass straight through to underlying apps without triggering hover cursors, while moving the physical host mouse immediately restores local interaction.
- **Cross-platform self-protection**:
  - **Windows**: Adds 5-layer self-protection blocking remote input on Airhand's own windows and tray (while keeping the main window's top-right minimize/maximize/close controls usable), dynamic desktop-integrity UAC checks, restricted service DACL / config ACLs, and a watchdog circuit breaker;
  - **macOS / Linux / Android**: Adds matching self-control guards (top-left traffic lights allowed on macOS, top-right controls on Linux X11, and system navigation escape hatch on Android).

### Video, Virtual Display & Windows Experience

- **Working remote `Ctrl+Alt+Del`**: In Windows service mode, `Ctrl+Alt+Del` is now routed to the Session 0 service, which configures `SoftwareSASGeneration` automatically and invokes `sas.dll!SendSAS(FALSE)`.
- **Closed-lid reconnect & native high-refresh virtual display**:
  - Fixes reconnects getting stuck on "No displays available" after closing a laptop lid and waiting past the 30-second linger window (handles `QueryDisplayConfig` `0x80070057` while headless);
  - Persists your primary monitor's resolution and high refresh rate across restarts and verifies them for 5 seconds after enable so Windows does not snap the virtual display back to `1920×1080 @ 60Hz`.
- **Encoder & Virtual Display GPU preferences (Windows)**: Independently choose Auto, Integrated (power saving), or Discrete GPU for both hardware encoding and the virtual display driver.

### Console & Mobile

- **Refreshed desktop console**: Streamlined multi-tab UI, 6 quality presets + custom controls, `Ctrl+Alt+Del` in the shortcut menu, and automatic remote cursor rendering in Watch Mode or on live permission downgrades across Desktop, Web, Android, and iOS.
- **Android upgrades**: Up to 120 fps, foreground keepalive, 3-tab detached shortcut keyboard, Watch Mode & host permission controls, and a more translucent touch-through status overlay.
- **iOS parity**: Adds Watch Mode, host permission controls, and a translucent touch-through composing bar.

### Installer, Diagnostics & CI

- **Seamless Windows in-place upgrades**: NSIS upgrades now preserve the existing `Airhand` service and custom registry values and skip the "uninstall before installing" wizard page.
- **Stratified diagnostic logging**: Standardizes `info` / `debug` / `warn` levels across host modules—quiet by default, with full module-level diagnostics available on demand via `AIRHAND_LOG`.
- **Release pipeline**: Consolidates Apple (iOS + macOS arm64/x64) builds with DMG packaging retries and automated bilingual Release Notes.
