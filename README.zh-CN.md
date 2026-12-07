<p align="center"><img src="assets/icon.svg" width="96" alt="Airhand"></p>

<h1 align="center">Airhand</h1>

<p align="center"><b>高性能、低延迟的自托管远程桌面</b><br>QUIC 传输 · GPU 硬件编解码 · 最高 120 fps · 细粒度权限与防自控保护<br>Windows · macOS · Linux · Android · iOS · 浏览器</p>

<p align="center"><a href="README.md">English</a> · <b>简体中文</b></p>

---

Airhand 是一个**快、轻、可控**的开源远程桌面工具：画面全程 GPU 硬件编解码（AV1 / HEVC / H.264），最高 120 fps，基于 QUIC 传输；网络波动时直接跳到最新一帧，不攒延迟；鼠标指针本地绘制，操作跟手。

同一个程序既是**被控端**，也是**控制端**。只需在你自己的服务器上跑一个轻量的**中转服务**（Docker / Podman 一条命令部署），输入对方的 6 位**控制码**即可直连或中转远控。

> [!NOTE]
> **当前版本：v0.5.1（协议 v11）。** 请确保中转服务器、桌面/手机客户端与网页控制台均使用 v11 构建，不能与早期 v10 版本混用。详见[更新日志](CHANGELOG.zh-CN.md)与[协议版本](docs/development.zh-CN.md#协议版本)。
> 本项目基于 [sqlpxc/airhand](https://github.com/sqlpxc/airhand)（MIT 许可）持续演进，重点增强了权限隔离、跨平台防自控、高刷虚拟屏与移动端体验。

## 为什么快

从采屏到显示，每一环都瞄准低延迟：

- **全程 GPU 硬件编解码**：支持 NVENC / Quick Sync / AMF、VideoToolbox、MediaCodec 与 WebCodecs，无 B 帧低延迟编码；自动按 `AV1 > HEVC > H.264` 协商双方支持的最高效格式。
- **拥塞不积压，丢包不卡屏**：基于 QUIC + BBR，每帧独立一条流；遇到丢包或弱网时果断丢弃过时旧帧，直接展示最新画面，并用动态码率与参考帧机制避免画面频繁卡顿。
- **自动打洞直连**：同局域网或非对称 NAT 下自动建立 P2P 直连，音视频不再绕道中转；直连断开时毫秒级无缝回退中转，会话不断线。
- **跟手且省流量**：鼠标光标本地绘制、零拖影；桌面静止时不发帧，切到后台的会话自动降帧省带宽。

技术实现细节见[工作原理 → 画面](docs/architecture.zh-CN.md#画面)。

## 核心功能

### 远控与画质体验
- **关屏 / 合盖也能连**：Windows 端在显示器断电、无显示器或笔记本合盖息屏时自动拉起虚拟显示器，并保持原主屏分辨率与高刷新率；macOS 同样支持合盖（接电源）与无屏 Mac mini。
- **双显卡自由切换（Windows）**：支持独立设置**编码器 GPU 偏好**与**虚拟显示器显卡偏好**（自动 / 核显省电 / 独显优先），插电可跑满独显 NVENC 高刷低延迟，用电池可切核显续航。
- **多屏与高刷画质**：支持多显示器同屏显示或拆成独立窗口全屏，内置 6 档画质预设与自定义码率/帧率，支持全屏锁键盘与 `Ctrl+Alt+Del` 等系统快捷键。
- **声音与实用工具**：低延迟双向音频（被控端系统声音回传 + 控制端麦克风转发给 Windows / macOS 14.2+ / Linux PipeWire）、双向剪贴板（文字及按需传输的文件/文件夹）、剪贴板模拟键入。
- **macOS Wi-Fi 防卡顿**：自动识别隔空投送（AWDL）抢占网卡导致的周期性掉帧，支持在远控期间自动暂停 AWDL、结束后恢复。

### 权限与安全保护
- **观看模式与细粒度授权**：支持「控制模式」与「观看模式（仅看画面）」，并可按会话随时开关键鼠、剪贴板、音频、防窥模式与 Windows UAC 提权操控权限。
- **跨平台防自控与隐身安全浮窗**：Windows 端内置 5 层自保机制，防止远端误关/篡改被控端自身；右下角半透明安全浮窗对远端画面完全隐身且鼠标穿透（本机移鼠标即可操作）。macOS、Linux X11 与 Android 同样具备防自控保护。
- **防窥模式（Windows / macOS）**：一键黑屏并锁定本机键鼠，仅控制端可见可操作；断开后先锁屏再恢复画面。
- **默认端到端加密**：Noise 握手 + AES-256-GCM 端到端加密，中转服务器看不到任何画面与输入；首次连接须经本地配对码（SPAKE2，不经过服务器），TLS 1.3 + 证书指纹固定，控制码防暴力猜测。

### 多平台与运维
- **全平台一套生态**：桌面端提供现代多标签控制台与多屏总览；网页控制台通过 Docker 一键部署，浏览器打开即用；Android 支持 120 fps、前台保活、分离式三页签快捷键键盘与 TV 遥控器观看；iOS / iPadOS 支持手势、外接鼠标指针锁定与屏幕广播共享。
- **Windows 系统服务与无痛升级**：以系统服务运行时可操作锁屏、登录界面与 UAC 弹窗；升级自动保留服务和配置并跳过卸载向导；所有配置集中在一个 `config.toml`，[卸载](docs/usage.zh-CN.md#卸载)干净不留残留。
- **自动更新与按需排障**：支持从 GitHub Releases 检查正式版/预发布版更新；全模块日志按 `info`/`debug`/`warn` 分级，平时零噪音，排障时通过 `AIRHAND_LOG` 一键开启详细日志。
- **中英双语**：自动跟随系统语言，远端与服务器提示同样按本机语言展示。

## 支持的平台

| 平台 | 被控端 | 控制端 | 说明 |
|---|:-:|:-:|---|
| Windows 10 / 11 | ✅ | ✅ | 为所有用户安装时以系统服务运行，支持锁屏、UAC 与 `Ctrl+Alt+Del` |
| macOS 13+ | ✅ | ✅ | 被控端需授予「屏幕与系统录音」与「辅助功能」权限 |
| Linux | ✅ | ✅ | 被控端当前支持 X11 桌面（软件编码） |
| Android 7+ 手机 / 平板 | ✅ | ✅ | 开启无障碍服务后可被操控，否则仅观看；控制端支持最高 120 fps |
| Android TV / Google TV | — | 仅观看 | 支持遥控器操作 |
| iOS / iPadOS 17+ | 仅观看 | ✅ | 共享本机使用系统屏幕广播（受 iOS 系统限制不可被操控） |
| 浏览器（网页控制台） | — | ✅ | Chrome / Edge、Safari 16.4+、Firefox 130+ |

各平台细节与限制见[已知限制](docs/limitations.zh-CN.md)。

## 工作方式

```mermaid
flowchart LR
    host["被控端<br>Windows / macOS / Linux / Android / iOS"]
    relay["中转服务器<br>airhand-server（Docker / Podman）"]
    ctrl["控制端<br>桌面控制台 / 网页控制台 / Android / iOS"]
    host <-->|"QUIC · UDP 4433"| relay
    relay <-->|"QUIC · UDP 4433"| ctrl
    host -. "P2P 直连（打洞成功时）" .- ctrl
```

被控端与控制端均主动向外连接中转服务器，**不需要公网 IP，也不需要在本地路由器开放端口**。中转服务器只负责登记 6 位控制码、牵线握手和转发密文；会话建立后两端会自动尝试打洞直连，打通后流量直接点对点传输。详见[工作原理](docs/architecture.zh-CN.md)。

## 快速开始

准备条件：
- 一台双方都能访问的服务器（安装 Docker 或 Podman，防火墙放行 **UDP 4433**）
- 若自行源码构建客户端：需安装 Rust、Node.js 20+ 与 CMake（完整依赖见[构建指南](docs/building.zh-CN.md#依赖)）

### 1. 部署中转服务器

```bash
git clone https://github.com/Spixed/airhand.git
cd airhand
docker compose up -d
docker compose logs airhand | grep fingerprint   # 记下证书的 SHA-256 指纹
```

> **重要**：请妥善备份 `data/` 目录（内含服务器证书与固定控制码数据库 `airhand.db`）。一旦证书丢失重新生成，已编译绑定旧指纹的客户端将拒绝连接。详见[部署指南](docs/deploy.zh-CN.md#中转服务器)。

### 2. 构建或下载客户端

你可以直接从本仓库 **Releases** 下载预构建安装包并在控制台内填写服务器地址和指纹，也可以在构建时直接写死默认服务器：

Windows（PowerShell）：

```powershell
cd client
npm install
$env:AIRHAND_SERVER    = "relay.example.com:4433"
$env:AIRHAND_SERVER_FP = "<第 1 步的指纹>"
npm run tauri build
```

macOS / Linux：

```bash
cd client
npm install
export AIRHAND_SERVER=relay.example.com:4433
export AIRHAND_SERVER_FP=<第 1 步的指纹>
npm run tauri build
```

打包产物位于 `client/src-tauri/target/release/bundle/`：

| 系统 | 安装包 |
|---|---|
| Windows | `nsis/Airhand_<版本>_x64-setup.exe` |
| macOS | `macos/Airhand.app`、`dmg/Airhand_<版本>_<架构>.dmg` |
| Linux | `deb/Airhand_<版本>_amd64.deb` |

安装后也可随时在控制台右上角服务器状态处修改地址与指纹（立即生效），或直接编辑 [`config.toml`](docs/usage.zh-CN.md#配置文件)。Android / iOS 构建见[构建指南](docs/building.zh-CN.md)。

### 3. 发起连接

1. 在两台设备上安装 Airhand（Windows 推荐「为所有用户安装」以支持锁屏与 UAC；macOS 首次打开按提示授权）。
2. 在**被控端**右键托盘图标（macOS 单击菜单栏图标），查看 6 位**控制码**与**配对码**。
3. 在**控制端**打开控制台，输入控制码（首次连接需输入配对码，配对成功后自动记住身份）。

完整说明见[使用指南](docs/usage.zh-CN.md)。

### 免安装客户端：网页控制台

在任意装有 Docker 的机器上运行网页控制台，直接通过浏览器远控：

```bash
cd web
AIRHAND_SERVER=relay.example.com:4433 AIRHAND_SERVER_FP=<指纹> docker compose up -d
```

本机访问 `http://localhost:8080`，其他设备请通过 `https://<主机地址>:8080` 访问。访问密码与反向代理配置见[部署 → 网页控制台](docs/deploy.zh-CN.md#网页控制台docker)。

## 文档导航

| 文档 | 内容 |
|---|---|
| [更新日志](CHANGELOG.zh-CN.md) | 各版本新特性与问题修复 |
| [使用指南](docs/usage.zh-CN.md) | 被控端、Windows 安装版、配置文件、卸载、控制台、画质与语言 |
| [部署指南](docs/deploy.zh-CN.md) | 中转服务器参数、网页控制台与反向代理 |
| [Android 指南](docs/android.zh-CN.md) | 手机远控、共享本机、触控手势与电视端 |
| [iOS 指南](docs/ios.zh-CN.md) | iPhone / iPad 远控、屏幕广播与 IPA 构建 |
| [构建指南](docs/building.zh-CN.md) | 各平台编译依赖、签名与打包 |
| [工作原理](docs/architecture.zh-CN.md) | 架构、代码目录、Windows 服务、音视频管线与直连机制 |
| [安全说明](docs/security.zh-CN.md) | 端到端加密、证书固定、细粒度权限、防自控与防暴力猜码 |
| [已知限制](docs/limitations.zh-CN.md) | 各平台已知限制与注意事项 |
| [开发指南](docs/development.zh-CN.md) | 测试命令、调试工具与项目约定 |

## 安全概要

- **链路与内容双加密**：客户端与中转间走 TLS 1.3 + 证书指纹固定，会话内容在此之上再做 Noise + AES-256-GCM 端到端加密，中转服务器无法查看或篡改画面与输入。
- **控制码 + 配对码 + 权限可控**：首次连接须通过不经中转服务器的 SPAKE2 配对码验证（连错 5 次暂停）；连接后宿主机可随时通过托盘或隐身安全浮窗实时调整控制/剪贴板/音频/UAC 权限或一键断开。

详见[安全说明](docs/security.zh-CN.md)。

## 代码结构

| 目录 | 说明 |
|---|---|
| `crates/` | 通信协议（`airhand-proto`）、链路与直连库（`airhand-link`）、移动端共用核心（`airhand-mobile`） |
| `server/` | 中转服务器 |
| `web/` | 网页控制台后端服务 |
| `client/` | 桌面客户端（Tauri / Rust + React 前端，前端同时复用于网页控制台） |
| `android/` | Android 应用（Kotlin + Jetpack Compose）与 JNI 封装 |
| `ios/` | iOS / iPadOS 应用（SwiftUI + UIKit）、屏幕广播扩展与 C ABI 封装 |

## 致谢与许可证

本项目基于 [sqlpxc/airhand](https://github.com/sqlpxc/airhand) 演进，继续沿用 [MIT](LICENSE) 开源许可证。
