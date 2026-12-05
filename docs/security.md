# Security

[← Back to README](../README.md) · [简体中文](security.zh-CN.md)

## Security boundaries at a glance

| Actor | Can see / do | Cannot see / do |
|---|---|---|
| **Relay server** | Who connected to whom and when (control codes, public IPs, device names, OS), traffic volume & timing | Video, audio, keyboard/mouse input, clipboard contents, LAN IPs, pairing codes |
| **Unpaired stranger** | Cannot enter a session with the control code alone | Cannot learn host IPs; pairing pauses after 5 failed attempts |
| **Authorized controller** | Limited strictly to permissions granted by the host (watch / input / clipboard / audio / privacy / UAC) | Cannot tamper with Airhand's own windows or service; without UAC permission cannot touch elevated windows or `Ctrl+Alt+Del` |
| **Web console host** | Acts as the end-to-end encryption endpoint and sees decrypted video | Blocks unauthorized browsers via access password, `SameSite=Strict` cookies, and `Origin` checks |

---

## Granular permissions and self-protection

### Per-session permissions & Watch Mode (protocol v11)
- Hosts independently control **6 permissions** per session: watch, input control, clipboard, audio, privacy mode, and Windows elevated UAC control, with live upgrades, downgrades to view-only Watch Mode, or instant disconnect.
- **Dynamic UAC integrity checks (Windows)**: Without `admin_uac`, remote input never switches to the secure desktop, cannot invoke `SendSAS` (`Ctrl+Alt+Del`), and is blocked on any window elevated above the host desktop's integrity level (automatically adapting to UAC-on, UAC-off, and built-in Administrator desktops).

### Windows 5-layer self-protection
1. **Window & tray guard**: Blocks remote mouse/keyboard input targeting Airhand's own windows, system tray icon, and overflow tray area (allowing only the main console's top-right `138×40` minimize/maximize/close controls).
2. **Physical input provenance**: Sensitive tray menu actions verify genuine physical host input via `input_guard`.
3. **Service DACL & config ACL hardening**: Restricts the `Airhand` Windows service DACL (removing ordinary-user stop/modify rights) and protects host configuration files with read-only user ACLs; the service binary must reside under `Program Files`.
4. **Dual-process watchdog circuit breaker**: If the host agent crashes repeatedly during active remote sessions, the service trips the breaker and locks the workstation.
5. **Invisible, click-through security popup**: Stays `TopMost` with `WDA_EXCLUDEFROMCAPTURE` (hidden from remote capture), switches to click-through automatically while remote mouse input is over it (never triggering hover cursors when stationary), and restores local clickability as soon as the physical host mouse moves.

### Cross-platform self-protection
- **macOS**: CoreGraphics window/PID checks block remote control of Airhand's own windows (allowing only the top-left traffic-light buttons).
- **Linux (X11)**: `_NET_WM_PID` checks block self-control while keeping the top-right control hotzone usable.
- **Android**: The accessibility service blocks input when Airhand's own UI is targeted, while preserving system navigation escape hatches.

---

## Relay server and control codes

### Transport encryption & certificate pinning
- Client-to-relay traffic runs over **TLS 1.3 (QUIC)** with SHA-256 certificate fingerprint pinning.
- If no fingerprint is baked in at build time, clients use TOFU (Trust On First Use, stored in `config.toml` `[server_trust]`, Android Settings, or `server-trust.txt`) and reject any changed certificate afterwards. Always pin the fingerprint for production builds.

### Brute-force protection & rate limits
- **Guessing limit**: At most 20 failed attempts per IP (IPv6 grouped by `/64`) per 10 minutes, with a 400 ms delay per failure. Non-existent codes and busy/unready hosts return identical errors and timing so codes cannot be probed.
- **Per-host connect limit**: Even with the right code, each IP can initiate at most 6 connections per minute to the same host (`AIRHAND_CONNECTS_PER_MINUTE`).
- **Resource caps**: At most 30 fresh control codes per 10 minutes per IPv4 / IPv6 `/48` (`AIRHAND_NEW_CODES_PER_IP`), and at most 128 concurrent connections per IP (`AIRHAND_MAX_CONNS_PER_IP`).

### Fixed control codes & resume tokens
- **Fixed codes**: The relay only stores a hash of each host's secret in `airhand.db`, so database access cannot hijack codes. Changing a control code retires the old one immediately and holds it out of rotation for 7 days.
- **Resume tokens**: Successful sessions receive a signed resume token so offline auto-reconnects never burn brute-force quota. Changing the control code or clicking "Disconnect all controllers" rotates the host secret and invalidates all old tokens immediately.
- **Local secret storage**: On Windows, host secrets are encrypted with DPAPI for `SYSTEM` and controller/saved-device secrets for the signed-in user, so copying `config.toml` to another PC won't expose them. On macOS / Linux, `config.toml` is protected by `600` file permissions.

### Clipboard file boundary
- Controllers may only fetch paths explicitly offered by the host's last two clipboard copies. Every path segment is validated against `..` traversal, symlinks are not followed, and there is no general-purpose file-reading API.
- In Windows service mode, local clipboard files are read by the signed-in user's tray process so controllers cannot borrow `SYSTEM` privileges. Relayed transfers cap at `50 MiB` per paste by default (`AIRHAND_MAX_FILE_SIZE`); direct paths have no cap.

---

## End-to-end encryption and pairing

Because relay TLS terminates at the relay, every session adds a full end-to-end encrypted layer (see `crates/airhand-proto/src/handshake.rs`):

- **Confidentiality & integrity**: Sessions start with a Noise handshake (`X25519` + `ChaCha20-Poly1305` + `BLAKE2s`), followed by per-lane, per-direction `AES-256-GCM` encryption with strict frame counters. Any tampering, replay, or protocol version mismatch terminates the session with no downgrade path.
- **Host identity pinning (`host_key`)**: Controllers remember each host's long-term public key (like SSH `known_hosts`). If it changes, auto-reconnect stops and re-pairing with the host's current pairing code is required. Both sides also display a matching 6-digit **safety code** on first connection for manual verification.
- **SPAKE2 pairing code**: Because the relay knows all control codes, first-time connections require the host's local 6-digit pairing code. Both ends derive keys via **SPAKE2**—the code never traverses the relay and cannot be offline brute-forced from captured handshakes. After 5 unsuccessful attempts (wrong code, disconnect, or timeout), pairing pauses until the local user rotates the code.
- **Replay resistance**: Reconnects use a 1-RTT Noise IK handshake. Until the host decrypts the controller's first authenticated confirmation frame (within 10 s), the controller is not shown in tray/notifications and replayed handshakes reveal nothing.
- **Direct P2P security**: Direct paths carry the exact same end-to-end ciphertext and authenticate peers with mutual TLS using ephemeral certificate fingerprints exchanged inside the encrypted control lane. Host address candidates (including LAN IPs) are sent only after session admission.
- **Desktop & web console boundaries**: The desktop console connects over a `127.0.0.1`-only WebSocket guarded by a random token and `Origin` validation. The web console is the E2E endpoint—enable its access password (HTTP Basic + `HttpOnly`/`SameSite=Strict` cookie) and serve it over HTTPS when accessed remotely.

---

## Privacy mode and macOS AWDL helper

### Privacy mode (Windows / macOS)
- Activates only after handshake confirmation and with privacy permission granted (disable permanently via `privacy_mode = false` in `config.toml`).
- On normal disconnect, 30-second drop timeout, or local input after a drop, the host **locks the workstation before restoring displays**. On Windows, display topology edits are never saved to Windows' display database and are undone automatically after a crash or reboot.
- Remote sessions lock the screen on end by default (`lock_on_end`). On macOS, local input blocking is an anti-interference guard rather than a hard security boundary (see [Known limitations](limitations.md#macos)).

### macOS AirDrop (AWDL) helper
- When enabled, `/Library/PrivilegedHelperTools/app.airhand.awdl` runs on demand as `root` via `launchd` and exits when idle. It hardcodes `awdl0`, accepts no arguments, touches no files, and only keeps `awdl0` down while an active remote session holds a connection (see `client/src-tauri/src/awdl/helper.c`).
- Disable it anytime from the menu or System Settings → General → Login Items & Extensions; uninstalling Airhand removes it cleanly.