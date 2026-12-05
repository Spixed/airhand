<p align="center"><img src="assets/icon.svg" width="96" alt="Airhand"></p>

<h1 align="center">Airhand</h1>

<p align="center"><b>High-performance, low-latency remote desktop</b><br>QUIC transport · hardware encoding and decoding · up to 120 fps · granular permissions &amp; self-protection<br>Windows · macOS · Linux · Android · iOS · browser</p>

<p align="center"><b>English</b> · <a href="README.zh-CN.md">简体中文</a></p>

---

Airhand is a **high-performance, low-latency** remote desktop: the screen is encoded on the GPU (AV1 / HEVC / H.264) at up to 120 fps and sent over QUIC; when the network slows down it skips to the latest frame instead of letting lag pile up; and the mouse pointer is drawn locally, so it moves without delay.

The same program is both the **host** (the device being controlled) and the **controller** (the device you control it from). The two sides meet through a **relay server** that you deploy yourself. It's small, and Docker Compose / Podman deploys it with one command. Enter the other side's 6-digit **control code** to connect.

> [!NOTE]
> **Current release: v0.5.0 (protocol v11).** Build the relay, clients and web console from the same v11 protocol revision; earlier v10 builds cannot be mixed. Video uses one QUIC stream per frame. See [Changelog](CHANGELOG.md) and [Protocol versions](docs/development.md#protocol-versions).
> This repository is evolved from [sqlpxc/airhand](https://github.com/sqlpxc/airhand) under the MIT license, with expanded security controls, high-refresh-rate encoding, virtual display management, and multi-platform polish.

## Performance

Every stage from capture to display is built for low latency:

- **Hardware encoding and GPU preferences**: the host encodes on the GPU (NVENC / Quick Sync / AMF, VideoToolbox, MediaCodec) in low-latency mode without B-frames; Windows hosts offer independent **encoder GPU** and **virtual display GPU** preferences (Auto / Integrated power saving / Discrete GPU); the controller decodes on the GPU (WebCodecs / MediaCodec)
- **The best format**: AV1 > HEVC > H.264, automatically picking the most efficient format both sides support; scaling and color conversion use SIMD, and all buffers are reused
- **No lag build-up**: the host limits the bytes in flight (≈ bitrate × (RTT + 50 ms)) and skips to the latest frame on a slow network; the bitrate follows the measured queueing delay and bandwidth on every acknowledgement, backing off within a few hundred milliseconds and recovering gradually
- **Direct path**: besides the relay, the two ends punch a direct path through their NATs (on the same LAN, or whenever the NAT isn't symmetric), so video and audio stop detouring through the server; the lower-latency path is picked automatically, and if the direct path breaks the session falls back to the relay without dropping
- **QUIC + BBR**: BBR congestion control is steadier than Cubic on lossy networks such as Wi-Fi or long-distance links; control messages, audio and video are queued separately, so mouse input and pings never wait behind a large frame; the relay only forwards bytes and never parses the video
- **Loss doesn't stall the picture**: each frame travels on its own QUIC stream, so a lost packet only holds up that frame. A frame that keeps not arriving is abandoned (no more retransmitting stale data) and the encoder continues from a long-term reference frame the controller already has (reference invalidation) instead of sending a large keyframe (Windows H.264, NVIDIA AV1; other encoders send a keyframe)
- **Decode and show**: the decoder runs in low-latency mode, and each frame is drawn to a desynchronized canvas as soon as it's decoded, without waiting for vsync
- **Local pointer**: the remote cursor's shape is mirrored locally, and moving it happens locally; Watch Mode and live control downgrades automatically draw the remote cursor
- **Low bandwidth**: no frames are sent while the screen is still, so an idle desktop uses almost nothing; sessions that aren't on screen drop to 5 fps

See [How it works → Video](docs/architecture.md#video) for details.

## Features

- **Granular permissions & Watch Mode**: choose between Control Mode and Watch Mode (view only), and toggle input control, clipboard, audio, privacy mode, and Windows UAC elevated control per session in real time
- **Cross-platform self-protection & host security popup**: Windows hosts include 5-layer self-protection (window/tray input guard, dynamic desktop-integrity UAC checks, service DACL & config ACL hardening, watchdog circuit breaker, and a translucent `WDA_EXCLUDEFROMCAPTURE` host popup with remote mouse pass-through); macOS, Linux X11, and Android include matching self-control guards
- **Windows system service & `Ctrl+Alt+Del`**: the lock screen, sign-in screen and UAC prompts can be seen and controlled before anyone signs in, with Session 0 service-backed `Ctrl+Alt+Del` (`SendSAS`) support
- **Works with the monitor off or lid closed** (Windows): when the host's monitor is off, lid is closed, or no monitor is attached, a virtual display fills in automatically and restores your native resolution & high refresh rate; while a controller is connected the screen stays awake. On a Mac, closed-lid (on AC power) and headless Mac mini setups work the same way
- **Smooth on a Mac's Wi-Fi** (macOS): detects AWDL Wi-Fi interference and offers a menu option to pause AWDL during remote sessions and resume it afterwards
- **Privacy mode** (Windows, macOS): blank all local monitors and block local input with one click; locks the remote screen before restoring on disconnect
- **Fixed control codes**: survive restarts, upgrades and server restarts until you change them yourself
- **Modern console**: multi-tab console to control several computers at once, multi-screen overview, 6 quality presets + custom settings, saved devices, and auto-connect when an offline host comes back
- **Web console**: deploy the controller in Docker and use it from a browser with nothing installed locally
- **Android**: up to 120 fps, foreground keepalive, 3-tab detached shortcut keyboard, trackpad/touch gestures, translucent touch-through `StatsHud`, Watch Mode and host permission controls; TV remote viewing on Android TV
- **iPhone / iPad**: trackpad / touch gestures, keyboard, external mouse (with pointer lock and game controls on iPad), Watch Mode, and view-only screen sharing via system screen broadcast
- **Audio**: host system audio to controller (Opus + adaptive jitter buffer, optional A/V sync) and controller microphone forwarding to Windows, macOS 14.2+ and Linux (PipeWire) hosts
- **Handy tools**: two-way clipboard sync (text, files and folders on paste), typing clipboard as keystrokes, system shortcuts (Win, Alt+Tab, Ctrl+Shift+Esc, Ctrl+Alt+Del…), multi-monitor views (combined or separate fullscreen windows), fullscreen keyboard lock
- **Secure by default**: end-to-end encrypted sessions (Noise + AES-256-GCM), SPAKE2 pairing code that never crosses the relay, TLS 1.3 with certificate pinning, and brute-force protection
- **Smooth upgrades & clean uninstall**: Windows NSIS upgrades preserve the existing service and settings and skip the uninstall wizard page; everything lives in a single `config.toml` with a clean [uninstall](docs/usage.md#uninstalling)
- **Automatic updates & diagnostic logging**: GitHub Releases auto-updater (stable or pre-release) and stratified `info`/`debug`/`warn` logging toggleable via `AIRHAND_LOG` with zero overhead by default
- **English and Chinese**: follows the system language, including notices sent by the remote host and relay

## Platforms

| Platform | Host | Controller | Notes |
|---|:-:|:-:|---|
| Windows 10 / 11 | ✅ | ✅ | Installed; for all users the host runs as a system service |
| macOS 13+ | ✅ | ✅ | The host needs the Screen & System Audio Recording and Accessibility permissions |
| Linux | ✅ | ✅ | The host supports X11 desktops only, with software encoding for now |
| Android 7+ phones / tablets | ✅ | ✅ | Can only be watched until the accessibility service is turned on; the controller connects to one device at a time |
| Android TV / Google TV | — | View only | Operated entirely with the remote |
| iOS / iPadOS 17+ | View only | ✅ | Sharing uses the system screen broadcast; iOS doesn't allow controlling the device |
| Browser (web console) | — | ✅ | Chrome / Edge, Safari 16.4+, Firefox 130+ |

See [Known limitations](docs/limitations.md) for platform-specific caveats.

## How it works

```mermaid
flowchart LR
    host["Host<br>Windows / macOS / Linux / Android / iOS"]
    relay["Relay server<br>airhand-server (Docker)"]
    ctrl["Controller<br>desktop console / web console / Android / iOS"]
    host <-->|"QUIC · UDP 4433"| relay
    relay <-->|"QUIC · UDP 4433"| ctrl
    host -. "direct (when possible)" .- ctrl
```

The host connects to the relay server and gets a 6-digit control code; the controller uses that code to find it. The server only registers codes, pairs sessions and forwards bytes; sessions are end-to-end encrypted, so it can't see their content. Both the host and the controller connect out to the server, so neither needs an open port or a public IP. Once a session starts, the two ends also try to punch a direct path; when that works, the video no longer goes through the server (otherwise it stays on the relay). See [How it works](docs/architecture.md) for details.

## Quick start

You need:

- A machine both sides can reach, with Docker (or Podman) and **UDP 4433** open
- Rust, Node.js 20+ and CMake to build the client (per-platform requirements in [Building](docs/building.md#requirements))

### 1. Deploy the relay server

```bash
git clone https://github.com/Spixed/airhand.git
cd airhand
docker compose up -d
docker compose logs airhand | grep fingerprint   # note the certificate's SHA-256 fingerprint
```

The certificate and the control-code database live in `data/`. **Keep that directory**: with a new certificate, clients you've already built can no longer connect. Server settings are in [Deployment](docs/deploy.md#relay-server).

### 2. Build the client

Compile in the server address and the fingerprint from step 1.

Windows (PowerShell):

```powershell
cd client
npm install
$env:AIRHAND_SERVER    = "relay.example.com:4433"
$env:AIRHAND_SERVER_FP = "<fingerprint from step 1>"
npm run tauri build
```

macOS / Linux:

```bash
cd client
npm install
export AIRHAND_SERVER=relay.example.com:4433
export AIRHAND_SERVER_FP=<fingerprint from step 1>
npm run tauri build
```

The packages are under `client/src-tauri/target/release/bundle/`:

| System | Package |
|---|---|
| Windows | `nsis/Airhand_<version>_x64-setup.exe` |
| macOS | `macos/Airhand.app`, `dmg/Airhand_<version>_<arch>.dmg` |
| Linux | `deb/Airhand_<version>_amd64.deb` |

The server address and fingerprint can also be changed later in the console (click the server status on the right of the tab bar; it takes effect right away) or in [`config.toml`](docs/usage.md#configuration-file). For the Android APK, see [Building → Android](docs/building.md#android-apk).

### 3. Connect

1. Install Airhand on both computers (on Windows run the installer: installing for all users needs administrator rights, installing just for yourself doesn't but can't control the lock screen and UAC prompts; on macOS grant the permissions it asks for the first time)
2. On the computer **to be controlled**, right-click the tray icon (on macOS, click the menu bar icon) to see its 6-digit **control code**
3. On **your** computer, choose **Open console** from the tray menu and enter the code (this computer can still be controlled while the console is open). The first time you connect to that computer, also enter the 6-digit **pairing code** from its tray menu; after that it isn't needed

The full guide is in [Usage](docs/usage.md).

### Without installing a client: the web console

Start the web console on any machine with Docker and use it from a browser:

```bash
cd web
AIRHAND_SERVER=relay.example.com:4433 AIRHAND_SERVER_FP=<fingerprint> docker compose up -d
```

Open `http://localhost:8080` on that machine, or `https://<its address>:8080` from other computers. For the access password, the HTTPS certificate and reverse proxies, see [Deployment → Web console](docs/deploy.md#web-console-docker).

## Documentation

| Document | Contents |
|---|---|
| [Changelog](CHANGELOG.md) | Release highlights and bug fixes |
| [Usage](docs/usage.md) | Host, Windows installation, configuration file, uninstalling, console, quality, language |
| [Deployment](docs/deploy.md) | Relay server settings, web console, reverse proxies |
| [Android](docs/android.md) | Controlling from a phone, sharing the phone, gestures, TVs |
| [iOS](docs/ios.md) | iPhone / iPad: controlling, sharing the screen, building the IPA |
| [Building](docs/building.md) | Per-platform requirements and packages, signing, APK |
| [How it works](docs/architecture.md) | Architecture, source layout, Windows service, video and audio pipelines, A/V sync, files on disk |
| [Security](docs/security.md) | Encryption and pinning, granular permissions & self-protection, brute-force protection, control codes and resume tokens |
| [Known limitations](docs/limitations.md) | Known issues by platform |
| [Development](docs/development.md) | Tests, debugging tools, project conventions |

## Security notes

- Everything runs over TLS 1.3 (QUIC), and clients verify the server by its certificate fingerprint. A client built without a fingerprint remembers the server's certificate on its first connection and refuses a different one later, so only that first connection is unprotected; pin the fingerprint for releases
- **End-to-end encryption**: the picture, sound, keyboard and mouse input and the clipboard are encrypted between the host and the controller, so the relay server can neither read nor alter them; it only knows who connected to whom, when, and how much traffic flowed. The web console is where end-to-end encryption ends, so the machine running it can see the picture
- **Control code + pairing code + granular permissions**: the first connection requires the host's pairing code (never sent through the server; pauses after 5 wrong attempts). While connected, the host can inspect active controllers in the tray or floating security popup, toggle control/clipboard/audio/UAC permissions in real time, or disconnect with one click, while built-in self-protection guards host windows and services from remote tampering

See [Security](docs/security.md) for details.

## Contributing

| Directory | Contents |
|---|---|
| `crates/` | The protocol (`airhand-proto`), the client-to-relay link (`airhand-link`) and the phone core shared by Android and iOS (`airhand-mobile`) |
| `server/` | Relay server |
| `web/` | Web console service |
| `client/` | Desktop client: Tauri (Rust) + React UI, which the web console uses too |
| `android/` | Android app (Kotlin + Jetpack Compose) and its JNI wrapper of the phone core |
| `ios/` | iOS / iPadOS app (SwiftUI + UIKit), screen broadcast extension and the C ABI wrapper of the phone core |

How to run the tests, the debugging tools and the project conventions (PR titles, protocol versions, UI strings…) are in [Development](docs/development.md).

## Credits & License

Evolved from [sqlpxc/airhand](https://github.com/sqlpxc/airhand) under the [MIT](LICENSE) license.
