<p align="center"><img src="assets/icon.svg" width="96" alt="Airhand"></p>

<h1 align="center">Airhand</h1>

<p align="center"><b>Fast, low-latency self-hosted remote desktop</b><br>QUIC transport · GPU hardware encoding &amp; decoding · up to 120 fps · granular permissions &amp; self-protection<br>Windows · macOS · Linux · Android · iOS · browser</p>

<p align="center"><b>English</b> · <a href="README.zh-CN.md">简体中文</a></p>

---

Airhand is a **fast, lightweight, self-hosted** remote desktop: video is hardware-encoded on the GPU (AV1 / HEVC / H.264) at up to 120 fps over QUIC; when the network slows down it skips straight to the latest frame instead of letting latency pile up; and the mouse cursor is rendered locally for instant response.

One app acts as both the **host** and the **controller**. Run a tiny **relay server** on your own machine (one Docker / Podman command), enter the host's 6-digit **control code**, and connect.

> [!NOTE]
> **Current release: v0.5.0 (protocol v11).** Build or update the relay server, clients, and web console together on protocol v11; earlier v10 builds cannot be mixed. See [Changelog](CHANGELOG.md) and [Protocol versions](docs/development.md#protocol-versions).
> Evolved from [sqlpxc/airhand](https://github.com/sqlpxc/airhand) under the MIT license, with expanded permission controls, cross-platform self-protection, high-refresh virtual displays, and mobile enhancements.

## Why it feels fast

Every stage from capture to display is engineered for low latency:

- **End-to-end GPU acceleration**: Hardware encoding (NVENC / Quick Sync / AMF, VideoToolbox, MediaCodec) with zero B-frames and hardware decoding (WebCodecs / MediaCodec), automatically negotiating `AV1 > HEVC > H.264`.
- **No lag build-up on lossy links**: Built on QUIC + BBR with one stream per video frame. Late frames are abandoned rather than stalling newer ones, paired with adaptive bitrate control and reference invalidation.
- **Automatic P2P direct path**: Punches through NATs automatically (same LAN or non-symmetric NAT) so media flows peer-to-peer; falls back seamlessly to the relay if the direct path drops.
- **Responsive & bandwidth-friendly**: Local cursor rendering for zero pointer lag; static screens send no frames, and background sessions throttle automatically.

See [How it works → Video](docs/architecture.md#video) for technical details.

## Key Features

### Remote Control & Video
- **Works with the monitor off or lid closed**: Windows hosts automatically spin up a virtual display when monitors are powered off, unplugged, or a laptop lid is closed—restoring your native resolution and high refresh rate. macOS supports closed-lid (on AC power) and headless Mac mini setups too.
- **Dual-GPU preferences (Windows)**: Independently pick Auto, Integrated (power saving), or Discrete GPU for both hardware encoding and the virtual display driver.
- **Multi-monitor & high-refresh presets**: View multiple monitors together or pop each out into its own fullscreen window, choose from 6 quality presets or custom settings, lock keyboard shortcuts in fullscreen, and send system combos including `Ctrl+Alt+Del`.
- **Audio & productivity**: Two-way audio (host system audio + controller microphone forwarding to Windows, macOS 14.2+, and Linux PipeWire), two-way clipboard sync (text plus on-demand files/folders), and typing clipboard as keystrokes.
- **Smooth macOS Wi-Fi**: Detects AirDrop (AWDL) Wi-Fi stutter and optionally pauses AWDL during remote sessions.

### Permissions & Security
- **Watch Mode & granular permissions**: Connect in Control Mode or view-only Watch Mode, and toggle input, clipboard, audio, privacy mode, and Windows UAC elevated control per session in real time.
- **Cross-platform self-protection & invisible host popup**: Windows hosts include 5-layer self-protection to prevent remote tampering with Airhand itself, plus a translucent floating security popup that is invisible in remote video and click-through to remote mice (while immediately clickable by the local host mouse). macOS, Linux X11, and Android include matching self-control guards.
- **Privacy mode (Windows / macOS)**: Blank all local monitors and block local input with one click; locks the remote workstation before restoring displays on disconnect.
- **End-to-end encrypted by default**: Noise handshake + AES-256-GCM encryption ensures the relay never sees screen contents or input. First-time connections require an out-of-band SPAKE2 pairing code, backed by TLS 1.3 certificate pinning and brute-force rate limiting.

### Platforms & Operations
- **Consistent multi-platform apps**: Multi-tab desktop console with multi-screen overview; Dockerized web console for browser access; Android with 120 fps, foreground keepalive, 3-tab detached shortcut keyboard, and TV remote viewing; iOS / iPadOS with gestures, external mouse pointer lock, and screen broadcast sharing.
- **Windows system service & smooth upgrades**: Controls the lock screen, sign-in screen, and UAC prompts; NSIS upgrades preserve the existing service and settings and skip the uninstall wizard; everything lives in one `config.toml` with a clean [uninstall](docs/usage.md#uninstalling).
- **Auto-updates & on-demand diagnostics**: GitHub Releases updater (stable or pre-release) and stratified `info`/`debug`/`warn` logging—silent by default and toggleable via `AIRHAND_LOG`.
- **English & Chinese**: Follows your system language, including notices sent by remote hosts and the relay.

## Platforms

| Platform | Host | Controller | Notes |
|---|:-:|:-:|---|
| Windows 10 / 11 | ✅ | ✅ | Runs as a system service when installed for all users (lock screen, UAC, `Ctrl+Alt+Del`) |
| macOS 13+ | ✅ | ✅ | Host requires Screen & System Audio Recording and Accessibility permissions |
| Linux | ✅ | ✅ | Host currently supports X11 desktops (software encoding) |
| Android 7+ phones / tablets | ✅ | ✅ | View-only until Accessibility service is enabled; controller supports up to 120 fps |
| Android TV / Google TV | — | View only | Operated with the TV remote |
| iOS / iPadOS 17+ | View only | ✅ | Sharing uses system screen broadcast (iOS does not allow remote input) |
| Browser (web console) | — | ✅ | Chrome / Edge, Safari 16.4+, Firefox 130+ |

See [Known limitations](docs/limitations.md) for platform caveats.

## How it works

```mermaid
flowchart LR
    host["Host<br>Windows / macOS / Linux / Android / iOS"]
    relay["Relay server<br>airhand-server (Docker / Podman)"]
    ctrl["Controller<br>desktop console / web console / Android / iOS"]
    host <-->|"QUIC · UDP 4433"| relay
    relay <-->|"QUIC · UDP 4433"| ctrl
    host -. "P2P direct (when possible)" .- ctrl
```

Both the host and controller connect outbound to the relay server—**no public IP or home router port forwarding required**. The relay only handles 6-digit control codes, session matching, and encrypted byte forwarding; once connected, both peers attempt a direct P2P path automatically. See [How it works](docs/architecture.md).

## Quick start

Requirements:
- A server reachable by both peers with Docker (or Podman) and **UDP 4433** open
- If building clients from source: Rust, Node.js 20+, and CMake (details in [Building](docs/building.md#requirements))

### 1. Deploy the relay server

```bash
git clone https://github.com/Spixed/airhand.git
cd airhand
docker compose up -d
docker compose logs airhand | grep fingerprint   # note the certificate's SHA-256 fingerprint
```

> **Important**: Keep the `data/` directory safe (it stores the server certificate and `airhand.db` control-code database). Regenerating the certificate breaks existing pinned clients. See [Deployment](docs/deploy.md#relay-server).

### 2. Download or build the client

Grab prebuilt packages from **Releases** and set the server address/fingerprint in the console, or bake defaults into your own build:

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

Built packages appear under `client/src-tauri/target/release/bundle/`:

| System | Package |
|---|---|
| Windows | `nsis/Airhand_<version>_x64-setup.exe` |
| macOS | `macos/Airhand.app`, `dmg/Airhand_<version>_<arch>.dmg` |
| Linux | `deb/Airhand_<version>_amd64.deb` |

Server settings can also be changed anytime from the console's server status indicator or [`config.toml`](docs/usage.md#configuration-file). For mobile builds, see [Building](docs/building.md).

### 3. Connect

1. Install Airhand on both devices (on Windows, choose "Install for all users" for lock screen & UAC support; on macOS, grant permissions on first launch).
2. On the **host**, right-click the tray icon (click the menu bar icon on macOS) to view its 6-digit **control code** and **pairing code**.
3. On the **controller**, open the console and enter the control code (plus the pairing code on first connection; paired devices are remembered afterwards).

Full instructions live in [Usage](docs/usage.md).

### Zero-install client: Web console

Run the web console on any Docker host and control devices from a browser:

```bash
cd web
AIRHAND_SERVER=relay.example.com:4433 AIRHAND_SERVER_FP=<fingerprint> docker compose up -d
```

Open `http://localhost:8080` locally or `https://<host>:8080` from other machines. See [Deployment → Web console](docs/deploy.md#web-console-docker) for password protection and reverse proxies.

## Documentation

| Document | Contents |
|---|---|
| [Changelog](CHANGELOG.md) | Release highlights and bug fixes |
| [Usage](docs/usage.md) | Host, Windows installer, config file, uninstalling, console, quality & language |
| [Deployment](docs/deploy.md) | Relay server options, web console & reverse proxies |
| [Android](docs/android.md) | Mobile control, screen sharing, gestures & Android TV |
| [iOS](docs/ios.md) | iPhone / iPad control, screen broadcast & IPA builds |
| [Building](docs/building.md) | Build dependencies, signing & packaging |
| [How it works](docs/architecture.md) | Architecture, source layout, Windows service, media pipelines & direct path |
| [Security](docs/security.md) | E2E encryption, certificate pinning, granular permissions, self-protection & rate limits |
| [Known limitations](docs/limitations.md) | Platform caveats |
| [Development](docs/development.md) | Tests, debugging tools & project conventions |

## Security at a glance

- **Layered encryption**: TLS 1.3 + certificate fingerprint pinning between client and relay, plus Noise + AES-256-GCM end-to-end encryption between peers so the relay cannot inspect or tamper with sessions.
- **Control code + pairing code + live permissions**: First connections require an out-of-band SPAKE2 pairing code (pauses after 5 failures). Hosts can adjust input, clipboard, audio, and UAC permissions live from the tray or invisible security popup and disconnect with one click.

See [Security](docs/security.md) for the full threat model.

## Repository layout

| Directory | Contents |
|---|---|
| `crates/` | Protocol (`airhand-proto`), client/relay link (`airhand-link`), shared mobile core (`airhand-mobile`) |
| `server/` | Relay server |
| `web/` | Web console service |
| `client/` | Desktop client (Tauri / Rust + React UI, shared with the web console) |
| `android/` | Android app (Kotlin + Jetpack Compose) & JNI bindings |
| `ios/` | iOS / iPadOS app (SwiftUI + UIKit), screen broadcast extension & C ABI bindings |

## Credits & License

Evolved from [sqlpxc/airhand](https://github.com/sqlpxc/airhand) under the [MIT](LICENSE) license.
