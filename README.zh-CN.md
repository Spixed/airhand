<p align="center"><img src="assets/icon.svg" width="96" alt="Airhand"></p>

<h1 align="center">Airhand</h1>

<p align="center"><b>高性能、低延迟的远程桌面</b><br>QUIC 传输 · 硬件编解码 · 最高 120 fps · 细粒度权限与防自控保护<br>Windows · macOS · Linux · Android · iOS · 浏览器</p>

<p align="center"><a href="README.md">English</a> · <b>简体中文</b></p>

---

Airhand 是一个**高性能、低延迟**的远程桌面：画面用 GPU 硬件编码（AV1 / HEVC / H.264），最高 120 fps，经 QUIC 传输；网络变慢时直接跳到最新一帧，延迟不会越积越多；鼠标指针在本地绘制，移动感觉不到延迟。

同一个程序既是**被控端**（被远程控制的设备），也是**控制端**（你用来操作的设备）。两端通过你自己部署的**中转服务器**相连，服务器很小，用 Docker Compose / Podman 一条命令就能部署。输入对方的 6 位**控制码**就能连上。

> [!NOTE]
> **当前版本：v0.5.0（协议 v11）。** 中转服务器、客户端和网页控制台须从同一协议版本构建，不能与早期 v10 构建混用。视频每帧独占一条 QUIC 流。详见[更新日志](CHANGELOG.zh-CN.md)与[协议版本](docs/development.zh-CN.md#协议版本)。
> 本仓库基于 [sqlpxc/airhand](https://github.com/sqlpxc/airhand)（MIT 许可）深度演进，持续强化权限安全、高刷画质、虚拟屏与多端体验。

## 性能

从采集到显示，每一环都为低延迟设计：

- **硬件编解码与显卡偏好**：被控端用 GPU 硬件编码（NVENC / Quick Sync / AMF、VideoToolbox、MediaCodec），低延迟模式、无 B 帧；Windows 端支持独立选择**编码器 GPU 偏好**与**虚拟显示器显卡偏好**（自动 / 核显省电 / 独显优先）；控制端用 GPU 解码（WebCodecs / MediaCodec）
- **最好的格式**：按 AV1 > HEVC > H.264 自动选用双方都支持的、压缩率最高的格式；缩放和颜色转换用 SIMD，缓冲区全部复用
- **延迟不堆积**：被控端限制在途字节（≈ 码率 ×（RTT + 50 ms）），网络慢时跳到最新一帧；码率每次确认都按量到的排队时延和带宽调整，几百毫秒内降下来，恢复后逐步回升
- **直连**：两端在中转之外打洞直连（同一个局域网、或者 NAT 不是对称型时），画面、声音不再绕道服务器；自动选延迟低的那条路，直连断了马上回到中转，会话不断
- **QUIC + BBR**：BBR 拥塞控制在 Wi-Fi、跨境等丢包网络上比 Cubic 更稳；控制消息、声音、画面分开排队，鼠标和 Ping 不会排在大帧后面；中转服务器只转发字节，不解析画面
- **丢包不卡整条画面**：每帧一条 QUIC 流，一帧丢了包只卡它自己；一直等不到的帧整条放弃（不再重传过时的数据），编码器从控制端已经收到的长期参考帧接着编（参考帧失效），不用发大的关键帧（Windows 的 H.264、NVIDIA 的 AV1；别的编码器发关键帧）
- **解码即显示**：解码器开启低延迟模式，解完立即画到 desynchronized Canvas，不排队等 vsync
- **本地指针**：远端光标的形状同步到本地，移动在本地完成；观看模式及实时降级时自动叠加远端指针
- **省带宽**：画面不变就不发帧，静止的桌面几乎不占带宽；不在屏幕上的会话自动降到 5 fps

详见[工作原理 → 画面](docs/architecture.zh-CN.md#画面)。

## 功能

- **分级授权与观看模式**：支持「控制模式」与「观看模式（仅看画面）」，并可按会话细粒度控制键鼠操控、剪贴板、音频、防窥模式与 Windows UAC 提权操控权限，随时实时升降级或一键踢出
- **跨平台防自控与安全浮窗**：Windows 端内置 5 层自保（防远程操控自身窗口/托盘、动态桌面完整性级别 UAC 校验、服务 DACL/ACL 加固、看门狗熔断、以及对远端隐身且鼠标穿透的半透明安全浮窗）；macOS、Linux X11 与 Android 同样提供防自控保护
- **Windows 系统服务与 `Ctrl+Alt+Del`**：锁屏、登录界面和 UAC 确认框也能看到、能操作，开机后登录之前就能被控制；支持由 Session 0 系统服务直接发送 `Ctrl+Alt+Del`（`SendSAS`）
- **显示器关了 / 合盖也能控制**（Windows）：被控端的显示器关了电源、笔记本合盖息屏或根本没接显示器时自动补上一块虚拟显示器，并自动记忆与恢复原主屏分辨率和高刷新率；有控制端连着时不熄屏、不睡眠。Mac 上合着笔记本盖子（接电源）或 Mac mini 无显示器时同样支持
- **Mac 走 Wi-Fi 也流畅**（macOS）：遇到 AWDL 周期性抢占无线网卡时控制端会提示；菜单选项可在走 Wi-Fi 的远程控制期间暂停 AWDL，结束后恢复
- **防窥模式**（Windows、macOS）：一键让对方电脑的显示器全部黑屏、键盘鼠标不起作用，只有你看得到、操作得了；断开后先锁屏、再自动恢复
- **固定的控制码**：重启、升级，甚至服务器重启之后都不变，直到你主动更换
- **现代化控制台**：多标签页同时控制多台电脑，支持多屏总览、6 档画质预设与自定义参数；连接过的设备自动保存，离线时等上线自动连接
- **网页控制台**：控制端也能用 Docker 部署，浏览器打开就能用，操作的电脑上什么都不用装
- **Android**：支持最高 120 fps、前台保活、三页签分离式快捷键键盘、触控板/触屏手势、低遮挡穿透状态浮层、观看模式与被控权限配置；在电视上用遥控器看画面
- **iPhone / iPad**：触控板 / 触屏手势、键盘、外接鼠标（iPad 支持锁定指针与游戏按键）、观看模式，以及基于系统屏幕广播的共享本机（仅观看）
- **声音**：被控端系统声音同步到控制端（Opus + 自适应抖动缓冲，可选音画同步）；控制端麦克风可转发给 Windows、macOS 14.2+ 和 Linux（PipeWire）被控端
- **实用工具**：剪贴板双向同步（文字、文件与文件夹，粘贴时传输）、以键盘输入方式发送剪贴板、系统快捷键（Win、Alt+Tab、Ctrl+Shift+Esc、Ctrl+Alt+Del……）、多显示器（同屏或独立窗口全屏）、全屏锁键盘
- **默认安全**：会话端到端加密，中转服务器看不到画面和键盘输入；首次连接须经配对码（SPAKE2，不经过服务器），TLS 1.3 + 证书指纹固定，控制码防暴力猜测
- **平滑升级与不留痕迹**：Windows 升级自动保留系统服务与配置并支持跳过卸载向导；要保存的配置集中在一个 `config.toml` 里，[卸载](docs/usage.zh-CN.md#卸载)干净彻底
- **自动更新与排障日志**：从 GitHub Releases 自动检查正式版或预发布版更新；全模块支持按 `AIRHAND_LOG` 环境变量/注册表按需开启排障级 `debug` 日志，平时零噪音
- **中英双语**：跟随系统语言，对方电脑和服务器发来的提示也按**你**的语言显示

## 支持的平台

| 平台 | 被控端 | 控制端 | 说明 |
|---|:-:|:-:|---|
| Windows 10 / 11 | ✅ | ✅ | 需要安装，为所有用户安装时被控端作为系统服务运行 |
| macOS 13+ | ✅ | ✅ | 被控端需要“屏幕与系统录音”和“辅助功能”权限 |
| Linux | ✅ | ✅ | 被控端只支持 X11 桌面，目前只有软件编码 |
| Android 7+ 手机 / 平板 | ✅ | ✅ | 开启无障碍服务后才能被操作，否则只能被看；控制端同一时间连一台 |
| Android TV / Google TV | — | 只看画面 | 全部用遥控器操作 |
| iOS / iPadOS 17+ | 只能被看 | ✅ | 共享本机用系统的屏幕广播；iOS 不允许别的应用操作本机 |
| 浏览器（网页控制台） | — | ✅ | Chrome / Edge、Safari 16.4+、Firefox 130+ |

各平台的已知问题见[已知限制](docs/limitations.zh-CN.md)。

## 工作方式

```mermaid
flowchart LR
    host["被控端<br>Windows / macOS / Linux / Android / iOS"]
    relay["中转服务器<br>airhand-server（Docker）"]
    ctrl["控制端<br>桌面控制台 / 网页控制台 / Android / iOS"]
    host <-->|"QUIC · UDP 4433"| relay
    relay <-->|"QUIC · UDP 4433"| ctrl
    host -. "直连（打得通时）" .- ctrl
```

被控端启动后连上中转服务器，领到一个 6 位控制码，控制端用控制码找到它。服务器只负责登记控制码、配对会话和转发字节；会话是端到端加密的，服务器看不到内容。被控端和控制端都是主动连接服务器，不需要开放端口，也不需要公网 IP。会话开始后两端还会试着打洞直连，打通了画面就不再经过服务器（打不通就一直走中转）。详见[工作原理](docs/architecture.zh-CN.md)。

## 快速开始

需要准备：

- 一台两端都能访问到的机器，装好 Docker（或 Podman），开放 **UDP 4433**
- 构建客户端用的 Rust、Node.js 20+ 和 CMake（各平台的依赖见[构建](docs/building.zh-CN.md#依赖)）

### 1. 部署中转服务器

```bash
git clone https://github.com/Spixed/airhand.git
cd airhand
docker compose up -d
docker compose logs airhand | grep fingerprint   # 记下证书的 SHA-256 指纹
```

证书和控制码数据库都在 `data/` 目录里，**请保留这个目录**：证书换了，已经构建好的客户端就连不上了。服务器的配置项见[部署](docs/deploy.zh-CN.md#中转服务器)。

### 2. 构建客户端

把服务器地址和第 1 步记下的指纹编译进程序。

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

生成的文件在 `client/src-tauri/target/release/bundle/` 下：

| 系统 | 安装包 |
|---|---|
| Windows | `nsis/Airhand_<版本>_x64-setup.exe` |
| macOS | `macos/Airhand.app`、`dmg/Airhand_<版本>_<架构>.dmg` |
| Linux | `deb/Airhand_<版本>_amd64.deb` |

装好之后也可以在控制台里修改服务器地址和指纹（点标签栏右边的服务器状态，马上生效），或者改 [`config.toml`](docs/usage.zh-CN.md#配置文件)。Android APK 的构建见[构建 → Android](docs/building.zh-CN.md#androidapk)。

### 3. 连接

1. 两台电脑都装上 Airhand（Windows 运行安装程序，为所有用户安装需要管理员权限，也可以仅为自己安装，只是不能控制锁屏和 UAC；macOS 第一次打开时按提示授予权限）
2. 在**被控**的电脑上右键托盘图标（macOS 是单击菜单栏图标），看到 6 位**控制码**
3. 在**你自己**的电脑上，从托盘菜单选择**打开控制台**，输入控制码（控制台开着时本机照样能被控制）。第一次连接这台电脑时还要输入它托盘菜单里的 6 位**配对码**，之后就不用了

完整的使用说明见[使用指南](docs/usage.zh-CN.md)。

### 不装客户端：网页控制台

在任意一台装了 Docker 的机器上启动网页控制台，用浏览器操作：

```bash
cd web
AIRHAND_SERVER=relay.example.com:4433 AIRHAND_SERVER_FP=<指纹> docker compose up -d
```

在这台机器上打开 `http://localhost:8080`，从其它电脑打开 `https://<这台机器的地址>:8080`。访问密码、HTTPS 证书、反向代理等见[部署 → 网页控制台](docs/deploy.zh-CN.md#网页控制台docker)。

## 文档

| 文档 | 内容 |
|---|---|
| [更新日志](CHANGELOG.zh-CN.md) | 各版本功能升级与缺陷修复记录 |
| [使用指南](docs/usage.zh-CN.md) | 被控端、Windows 安装版、配置文件、卸载、控制台、画质、界面语言 |
| [部署](docs/deploy.zh-CN.md) | 中转服务器的配置、网页控制台、反向代理 |
| [Android](docs/android.zh-CN.md) | 用手机控制别人、共享本机、手势、电视 |
| [iOS](docs/ios.zh-CN.md) | iPhone / iPad：控制别人、共享本机、构建 IPA |
| [构建](docs/building.zh-CN.md) | 各平台的依赖和安装包、签名、APK |
| [工作原理](docs/architecture.zh-CN.md) | 架构、代码目录、Windows 服务、画面和声音、音画同步、磁盘上的文件 |
| [安全](docs/security.zh-CN.md) | 加密和证书固定、细粒度权限与防自控保护、防暴力猜码、控制码和重连凭证 |
| [已知限制](docs/limitations.zh-CN.md) | 按平台列出的已知问题 |
| [开发](docs/development.zh-CN.md) | 测试、调试工具、项目约定 |

## 安全须知

- 全程 TLS 1.3（QUIC），客户端用证书指纹校验服务器。构建时不设置指纹，客户端就在第一次连上服务器时记住它的证书，之后证书变了就拒绝连接，只有第一次连接防不了中间人；正式发布时请固定指纹
- **端到端加密**：画面、声音、键盘鼠标、剪贴板在被控端和控制端之间加密，中转服务器看不到、也改不了；它只知道谁在什么时候连了谁、流量多大。网页控制台是端到端加密的终点，它所在的机器看得到画面
- **控制码 + 配对码 + 分级授权**：首次连接需要被控端配对码（不经过服务器，输错 5 次暂停）；连接后宿主机可通过托盘或安全浮窗实时查看已连接设备，随时调整控制/剪贴板/音频/UAC 权限或一键断开，并默认保护被控端自身窗口与服务免受远程误操作

详见[安全](docs/security.zh-CN.md)。

## 参与开发

| 目录 | 内容 |
|---|---|
| `crates/` | 协议（`airhand-proto`）、客户端到服务器的链路（`airhand-link`），Android 和 iOS 共用的手机核心（`airhand-mobile`） |
| `server/` | 中转服务器 |
| `web/` | 网页控制台服务 |
| `client/` | 桌面客户端：Tauri（Rust）+ React 界面，界面也给网页控制台用 |
| `android/` | Android 应用（Kotlin + Jetpack Compose），手机核心的 JNI 包装 |
| `ios/` | iOS / iPadOS 应用（SwiftUI + UIKit）、屏幕广播扩展，手机核心的 C 接口包装 |

怎么跑测试、调试工具和项目约定（PR 标题、协议版本、界面文案等）见[开发](docs/development.zh-CN.md)。

## 致谢与许可证

本项目源自 [sqlpxc/airhand](https://github.com/sqlpxc/airhand)，沿用 [MIT](LICENSE) 开源许可证。
