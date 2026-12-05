# Known Limitations

[← Back to README](../README.md) · [简体中文](limitations.zh-CN.md)

## General

- **Clipboard file transfer**: Relayed pastes are capped by the server (`AIRHAND_MAX_FILE_SIZE`, default 50 MiB); direct paths have no cap. Files modified after copying must be copied again. Only Linux recreates safe relative symlinks inside folders; progress is shown by the receiving OS file manager.
- **Audio capture**: Captures post-volume host audio, so a muted host sends silence.
- **Microphone forwarding**: Requires Steam Streaming Microphone on Windows, macOS 14.2+, or PipeWire 0.3.49+ on Linux; not yet supported on Android hosts or the native Android controller.
- **Direct path & relay**: Hole punching only (no UPnP / NAT-PMP yet); dual symmetric NAT without IPv6 or blocked UDP stays on the relay. If a direct path drops suddenly, video pauses ~1 s while falling back to the relay. Control traffic runs redundantly on both paths, while bulk traffic (clipboard/cursors) stays on the relay.
- **Reference frame recovery**: Long-term reference recovery without keyframes currently works only on Windows hardware H.264 (NVIDIA / Intel) and NVIDIA AV1; other encoders recover with a keyframe. High-loss, high-RTT links may still stutter briefly.
- **Protocol & multi-display**: Protocol v11 requires the relay and all clients to be updated together (not compatible with v10). Up to 4 simultaneous displays are supported, with bandwidth and encoding scaling per display (overflow streams fall back to software encoding); Android views one display at a time.
- **Privacy boundary**: The relay cannot inspect end-to-end ciphertext, but still sees connection metadata, timing, and frame sizes. The web console acts as the E2E endpoint. Always verify identity on first connection via the pairing code or 6-digit safety code (see [Security](security.md)).

## Windows

- **Sessions & privileges**: The host runs only in the physical console session (RDP sessions are not supported). Debug builds run without `SYSTEM` rights and cannot capture or control UAC prompts or the lock screen.
- **`Ctrl+Alt+Del` (`SendSAS`)**: Requires the Windows system service install ("Install for all users") and elevated UAC permission; per-user installs cannot invoke `SendSAS`.
- **Windows To Go flag**: If `HKLM\SYSTEM\CurrentControlSet\Control\PortableOperatingSystem` is non-zero, Media Foundation hides all hardware encoders and falls back to CPU OpenH264. On non-USB installations, set it to `0` and reboot.
- **Clipboard files**: Folder paths longer than 259 characters (relative to the copied root) and symlinks are skipped. In service mode, file clipboard access relies on the tray process; exiting the tray limits sync to plain text.
- **Virtual display (MttVDD)**: Available only with "Install for all users" and the bundled driver (signed by SignPath Foundation; Windows 11 ARM64 rejects non-Microsoft-signed drivers). Airhand leaves pre-existing third-party VDD installs (e.g. Sunshine) untouched. Switching displays pauses video briefly, HDR is unsupported, and Windows may rearrange window positions when restoring monitors.
- **Privacy mode & sleep**: Privacy mode cannot block local `Ctrl+Alt+Del`, lid close, or the power button, and local speakers still play audio. Power requests do not block manual sleep, and Modern Standby devices on battery may expire requests 5 minutes after the sleep timeout.
- **Steam microphone exclusive mode**: When Steam Streaming Microphone's speaker and mic default formats differ, exclusive mode is used (mutually exclusive with Steam Remote Play and requires "Allow applications to take exclusive control"). Airhand does not change your default recording device automatically.

## macOS

- **Permissions & login window**: Screen & System Audio Recording and Accessibility must be granted locally (macOS 15+ periodically re-prompts). The post-reboot login window cannot be captured, though the lock screen after login works normally.
- **Sleep & closed lid**: Sleeping Macs cannot be woken remotely. "Prevent automatic sleeping" applies only on AC power. Closed-lid remote control requires AC power and an already-active virtual display (uses private `CGVirtualDisplay`, which future macOS releases could change).
- **Privacy mode**: Uses gamma tables to blank screens (backlight stays on) and may flash briefly on display hotplug or wake. Some newer configs (macOS 26 on M5 / AirPlay / Sidecar / DisplayLink) rely on a top-most black overlay that cannot cover the cursor or lock screen. Focused password fields ("Secure Input") and synthesized local input are not blocked, and speakers remain active.
- **Pause AirDrop (AWDL)**: Because Airhand is ad-hoc signed, it installs `/Library/LaunchDaemons/app.airhand.awdl` (requiring admin password on install/uninstall). It only pauses AWDL on the Mac itself (not on a connected iPhone/iPad), and persistent AWDL demand (Finder AirDrop window, Universal Control) may still cause occasional hitches.
- **Codecs & shortcuts**: Apple silicon currently lacks hardware AV1 encoding (falls back to HEVC). WKWebView cannot lock `Command+Tab` / `Command+Space` in fullscreen—use the toolbar shortcut menu. Older macOS WKWebView builds may lack Opus audio decoding.
- **Receiving files & Safari mic**: Receive remote files via menu bar **Airhand → Receive files to…** (Finder paste uses the Mac clipboard only). When recording from **Airhand Microphone** in Safari 27.2, disable web echo cancellation (`echoCancellation: { exact: false }`).

## Linux

- **X11 host only**: Under Wayland only XWayland apps are visible/controllable; native Wayland windows render black (full `xdg-desktop-portal` support is planned).
- **Software encoding & lock screen**: Currently uses OpenH264 software encoding (VA-API / NVENC pending); screensaver lock screens grab input and cannot be controlled.
- **Files & decoding**: Receiving clipboard files requires FUSE (`fusermount3` / `/dev/fuse`). Controller decoding depends on WebKitGTK + GStreamer plugins (`gstreamer1.0-plugins-bad` and `libav`/`openh264` for H.264).

## Web Console

- Reloading or closing the tab disconnects sessions and clears the unsaved device list.
- Firefox does not auto-sync local clipboard text; outside fullscreen, browser shortcuts like `Ctrl+W` stay local.
- Local files must be pasted or dropped onto the canvas; remote files are downloaded via the Download prompt (non-Chromium browsers assemble downloads in memory up to 1 GiB).

## Android

### Host (Screen Sharing)
- Android requires local screen-recording confirmation on every start and cannot auto-resume if killed by the OS. Paired devices can currently only be cleared all at once.
- Remote input relies on Accessibility gestures (precision may vary in custom-touch games); text entry works only in standard fields (arrow keys / Tab require Android 13+). Secured lock screens and `FLAG_SECURE` windows appear black.
- Android 10+ blocks background clipboard reads (text sync is controller → phone only). Outgoing files use the system Share menu (no folders); incoming folders save to Downloads from the notification.
- Audio sharing requires Android 10+ and app opt-in; HEVC / AV1 require hardware encoders.

### Controller
- Connects to one host at a time; no A/V sync; Android TV is view-only.
- Backgrounding the app for long periods during file transfers may interrupt transfers; HEVC / AV1 require hardware decoders (AV1 hardware codecs have not yet been verified on physical Android devices).
