# Airhand (`Spixed/airhand`) 完整阶段开发规划（Phase 0 – Phase 5）

> **更新日期**：2026-12-25  
> **仓库定位**：`sqlpxc/airhand` MIT 硬分叉（`Spixed/airhand`，Rust Workspace + Tauri/React + Android 原生 View + iOS SwiftUI + Web）  
> **上游同步基线**：已全面盘点至上游 `sqlpxc/airhand` **`v0.5.8`（`#391`）及截至 2026-12-24 的最新 PR / Issue（至 `#396`）**  
> **当前活跃分支**：`dev/phase1c-mobile`（`0.6.0-rc.1`，Android 端已 100% 去除 Jetpack Compose）

---

## 一、核心定位、测试矩阵与明确排除项

### 1.1 核心使用场景
1. **个人 UU 远程替代**：在外部移动网络（5G/蜂窝）或异地环境下，用手机随时监控、继续处理 PC 上的开发与办公工作。
2. **零配置单次远程协助**：单文件免折腾、原生支持 UAC 提权界面与系统服务（因此排除 Apollo + Moonlight + VPN/EasyTier 等多组件方案）。
3. **体验优先级**：`YUV 4:4:4` / `RIV` 文字锐利度（无文字边缘彩边）> 低延迟与零漂移操作手感 > 克制极简的视觉与弹簧动效。

### 1.2 自建中继 VPS 规格与并发基线（2026-12-19 实测）
- **部署架构**：Ubuntu VPS 上 Podman Quadlet 运行 `ghcr.io/spixed/airhand-server:latest`（或 `:0.5`），`AutoUpdate=registry`，域名 `airhand.spixed.icu:4433`。
- **硬件规格**：2 vCPU Intel Xeon Platinum @ 2.50 GHz（空载 ~0）、2 GB 内存（可用 `1.6 GB`，空闲 `434 MB`，余量 `~1.16 GB`）、`200 Mbps` 峰值带宽（扣除 QUIC/UDP 开销后约 `175 Mbps` 可用出口）。
- **4K@120fps 连续运动实测**（100 Mbps 上限）：平均 `26–30 Mbps`，峰值 `45 Mbps`。

| 预设档位 | 目标码率 | 纯中继安全并发估算 |
| :--- | :--- | :--- |
| 4K @ 120fps | 100 Mbps 上限 | 峰值 `3–4` 路 / 均载 `5–6` 路（办公静态 `14–20` 路） |
| 原画 (`native`) | 30 Mbps | 峰值 `5` 路 / 均载 `7–9` 路 |
| 高清 (`hd`) | 16 Mbps | 连续 `10–15` 路 / 办公 `28–40` 路 |
| 流畅 (`smooth`) | 8 Mbps | 连续 `21–30` 路 / 办公 `50–65` 路 |
| 均衡 (`balanced`) | 4 Mbps | 连续 `43–55` 路 |
| 省流 (`saver`) | 1.2 Mbps | 受弱网 16 MiB 缓冲与内存上限约束，稳妥上限 `45–60` 路（整机内存安全红线约 `50–60` 并发） |

### 1.3 全平台真机 / 虚拟机测试矩阵（2026-12-25 更新）
- **Windows**：主力 Windows 11 Pro 26H2 物理机。
- **macOS**：Windows 上通过 **Reims-Go** 搭建的 macOS 测试环境。
- **Android**：HONOR AAP-AN00（荣耀 WIN）真机。
- **iOS**：Android 手机上的 **iDroid** 测试环境 + 持续探索 **vphone-windows** / **vphone-linux** 高性能 iOS 虚拟机。
- **暂不测试**：Linux Wayland 桌面环境。

### 1.4 明确保留与明确排除边界
- **明确保留**：Android / 移动端**屏幕快捷宏按键**（原游戏按键覆盖层，保留作为手机端快捷命令宏，如一键批准/拒绝 AI Agent 指令）；退出远控二次确认弹窗；纯实色弹簧动效（零模糊/毛玻璃）。
- **明确排除**：游戏手柄串流（`#329`）、虚拟 USB HID（`usbip-win2` / `#205` / `#239` / `#286` / `#288` / `#308`）、CLI + AI Agent Skill/MCP（`#297`）、iOS/桌面 Liquid Glass 模糊效果（`#293` / `#302`）、Android TV（`#228`，已在 Step D2 移除，未来若需可随时从 Git 历史或上游恢复）、企业级 RMM（MeshCentral）。

---

## 二、已完成阶段全记录（Phase 0 – Phase 1C-3 Step D2）

### Phase 0 & Phase 0.5 — 底层传输、流控与零拷贝编码基石（已完成）
- **UDP 流控与拥塞控制**：实现 `flow.rs` 流控与 `merge.rs` 合并；QUIC BBR 调优（`512 KiB` 初始窗口、`initial_rtt(50ms)`、`2ms` ACK 延迟）。
- **Windows 高精度调度与零拷贝编码**：启用 `timeBeginPeriod(1)`；实现 AMD / Intel / NVIDIA Media Foundation 零拷贝直通与异步双缓冲 `CrossGpuInput`。

### Phase 1A & Phase 1B — 协议升级、安全自保与无人值守（已完成）
- **协议与配对体系**：Protocol v11；双轨配对机制（8 位可刷新临时码 + 180 天固定安全码）；`allowRemoteAssist` 与 `requireLocalConfirm`；7 项细粒度 `SessionPermissions`（含 `admin_uac`）。
- **Windows 5 层安全自保**：Session 0 服务态 `sas.dll!SendSAS` 支持安全桌面与 UAC；`HostPopup` 保护与 `WS_EX_NOACTIVATE` 防抢焦点；`v0.5.1` 命名管道 PID 校验与 Web HTTPS 加固。
- **MttVDD 无头虚拟屏**：无头主机虚拟屏持久化与 `virtual_display_gpu` 选卡支持。

### Phase 1C-1 & Phase 1C-2 — 桌面端极简重设计（已完成，合入 `0.6.0-rc.1`）
- **视觉体系**：极简黑白炭灰（`#111113` / `#f5f5f4`）+ 克制翡翠绿强调色 `#10b981`；Tailwind v4 + `@base-ui/react` + `motion` + `morphicons`。
- **核心视图**：重构 `ConnectView`（含 `invite.ts`）、`SettingsView`、`DevicesView`、`PairedDevicesView`、`config.toml` 持久化。
- **远控交互**：四边吸附工具栏、`FluidTooltip`、`TelemetryStack`、零闪烁防误触点击穿透 `HostPopup`。

### Phase 1C-3 — 桌面补全、底层渲染/滚动攻坚与 Android 纯原生重写（Step A–D2 已完成）

#### Step A — 桌面端修复与同步（已完成）
- 安全与编码修复：`#175` 剪贴板路径穿越、`#332` 混合显卡 AV1 探测修复（`enum_hardware_for_probe` + `8s` 超时 + `maybe_high_perf`，实测 `NVIDIA AV1 Encoder MFT` 正常）、`#316` AV1 缩放光圈、`#307` 下采样锐度。
- 窗口与输入修复：`#328` 托盘重开白屏、`#318` 记住窗口大小、`#319` 自启动/托盘退出、`#330` Caps Lock、`#187` NumLock、`#273` `scroll_style` 持久化、`HostPopup` `WS_EX_NOACTIVATE` + 底部居中停靠 + 防窥快切 DPI 重算防左侧截断修复、MttVDD 自愈。
- 上游同步：合并上游 `v0.5.6`（`2f6d074`）增强本地优先抢占逻辑。

#### Android 主界面纯原生化（已完成）
- 全量切换为纯原生 Android View + 自研纯 Java 实色物理动效库 `dev.spixed.motion`（`minSdk 31`，零运行时依赖，`CollapsiblePane`、`ChoiceRail.capsule`、`CodeField.setError`、`LensButton`、`Pane`）。
- 视觉落地：「晴湾」浅色 + 深炭黑（`#0E0F11` / `#1A1C1F` + `#3B82F6`）深色主题；保留 350ms 长按左键拖拽与双指轻点右键；修复 `SessionKeepAliveService` 前台服务启动竞态。

#### Step B — 移动端基础与协议兼容修复（已完成，`55b75af`）
- `#172` 物理像素分辨率上限、`#224` 移动端播放启动与开销优化、`#323` 已保存设备默认远控、`#266` 自动旋转匹配虚拟屏、`#366` Android 识别 RIV 编码 ID 但不虚报解码能力、`#353` Android 外接键盘方向键修复。

#### Step C + 渲染与滚动深度攻坚（已完成，`aff2486` → `9f0dbd2`）
- 色彩与解码修复：`autoRotateVirtualDisplay = false` 默认开关、BT.709 Limited Range（`VideoDecoder.kt` + `mf.rs`）、`#198` AV1 `<1080p` 裁切（实测 `1152×720` 零绿边）、`#162`/`#337` `setOutputSurface` 热切换与恢复、`#354` `video.ts` 裁切。
- **全屏固定 `SurfaceView` + OpenGL ES 2.0 `GlSurfaceRenderer.kt`**：EGL14 + `SurfaceTexture` OES `uTexMatrix` 保留裁切 + 浮点 NDC 缩放/平移 + `CountDownLatch` 同步销毁 + `surfaceGen` 竞态修复 + `holder.surface` LTPO `setFrameRate` 透传，彻底消除缩放抖动与旋转错位。
- **`TextureView` 静止降帧缩放修复**：补 `tv.invalidate()` 消除 10fps 缩放卡顿。
- **双指滚动零漂移修复**：`Gestures.WHEEL_STEP = 30` + `moveTwo()` 初始 `slop` 位移补偿（真机 Zed 自动化 25+ 次往返实测：直连 UDP **0 行漂移**，5G 中转仅偶发 ~1 行网络抖动波动）。

#### Step D1 — Android 远控核心 UI 原生重写与新 UX（已完成，`f78108c` → `113e6ed`）
- **贴边细线把手 + 可自定义 3 扇区扇形盘**（`EdgeRadialMenuView`）：`6×54dp` 细线 + `24×72dp` 热区 + `setSystemGestureExclusionRects`；单击开侧滑抽屉、内滑弹出 145° 三扇区选择盘（默认：斜上退出远控带二次确认 / 正内键盘 / 斜下防窥模式，3 扇区全支持自定义）、长按轻震调高度/跨中线换边；首次进远控弹窗 + 一次性指向气泡引导。
- **双栏镜像侧滑控制抽屉**（`SessionDrawerView`）：外侧 64dp 分类 Rail（顶部收起按钮 + 向外滑跟手收起手势 + 自定义 `DrawerScrollView` 解决竖屏按钮抢滚动），完整覆盖画质/多屏/音频/操作/快捷按键/帮助（含 `#291` 小屏兼容）。
- **指针与点击反馈**（`RemoteView.Overlay`）：双层反差描边 22dp 十字准星环（白底/黑底通杀，拖拽高亮）+ 上下滚动三角箭头（`340ms` 停留 + `35f/70f` 淡入淡出）+ 左键亮白外廓主题色波纹 + 右键琥珀双圈 + 中键翠绿单圈；**双指原地长按 350ms 鼠标中键点击/拖拽**。
- **缩放复位与轻透 OSD**（`SessionOverlays`）：`1.8x` 3 秒自动隐藏缩放复位胶囊；左上角 3 档轻透 OSD（关 / 简 1 行 / 详 3 行纵排，~35% 透明底 + 细等宽字）；纯黑底 `SessionStatusView` 固定深色高亮前景。
- **原生键盘与统一快捷键**（`NativeKeyboardView`）：全应用以 `Settings.shortcuts` 为**唯一数据源**打通抽屉与 IME 横条；IME 横条右侧固定 `PC 键盘` / `收起` 双图标钮；PC 键盘支持真正左右并排跟手滑动切页（`ABC / 123` ↔ `Fn / 符号`）、组合键模式与 Shift 符号联动、彻底阻断缝隙透传底层鼠标。
- **可选底部虚拟鼠标胶囊**（`VirtualMouseBarView`，默认关闭）：支持左键/拖拽锁/右键/滚轮轻点中键，整合上游 `#351`（`virtualButtonHeld` / `moveOnly` 防误触）与 `#331`（双指滚动零光标位移）。
- **全应用图标统一**：彻底清除手绘 Canvas 图标，全部切换为 Google 官方 24dp Material Symbols Rounded VectorDrawable XML。

#### Step D2 — Android 彻底去除 Jetpack Compose 收官（已完成）
- 将 `GameUi.kt` / `GameEditor.kt`（屏幕快捷宏按键管理页与布局编辑器）迁移为纯原生 Android View + `dev.spixed.motion`。
- 移除 Android TV 端（`TvActivity.kt` / `TvSession.kt` 及 Manifest Leanback 声明）。
- 清理全部废弃 Compose 源文件，从 `build.gradle.kts` 与 `libs.versions.toml` 彻底卸载 Jetpack Compose 插件与依赖，实现 Android 端 **0 处 Compose 残留**。

---

## 三、待推进阶段规划（Step D3 → Phase 5）

### Phase 1C-3 收尾：Step D3 — iOS 端同步与 `v0.6.0` 发布准备（当前下一步）
> 依托新增的 **Reims-Go（macOS）+ iDroid / vphone（iOS）** 环境实测验证。**铁律：严禁破坏或手工乱改 `ios/Airhand.xcodeproj/project.pbxproj`，不新增/删除 `.swift` 文件（所有新增组件归入现有文件）。**

#### Step D3-a — iOS 底层修复与远控会话页对齐（当前第一步）
- **上游核心同步**：`#153`（远控屏幕方向选择：自动 / 锁竖屏 / 锁横屏）、`#179` / `#180` / `#272`（iOS 会话连接与键盘/触控输入修复）、`#323`（已保存设备默认远控）、`#351`（可选底部虚拟鼠标胶囊，默认关闭，含 `virtualButtonHeld`/`moveOnly` 状态机防误触）、`#331`（双指触控板滚动零光标位移）。
- **手势与滚轮零漂移对齐**（`Gestures.swift`）：对齐 Android `WHEEL_STEP = 30` 与 `moveTwo()` 初始 `slop` 位移补偿；对齐 350ms 长按左键拖拽与**双指原地长按 350ms 鼠标中键点击/拖拽**。
- **远控会话页核心 UX 对齐**（`SessionController.swift` / `SessionMenu.swift` / `SessionViews.swift`，纯原生 SwiftUI / UIKit，零 Liquid Glass 模糊）：
  - **贴边细线把手 + 可自定义 3 扇区扇形盘**（替代旧悬浮球，单击开侧滑抽屉、内滑 145° 三扇区选择、长按轻震调高度/跨中线换边、退出远控保留二次确认弹窗）；
  - **双栏镜像侧滑控制抽屉**（外侧分类 Rail + 向外滑收起，覆盖画质/多屏/音频/操作/快捷按键/帮助）；
  - **统一 `AppSettings.shortcuts` 单一数据源**（抽屉、键盘快捷条互通）；PC 键盘左右并排跟手切页 + 阻断缝隙透传底层鼠标；
  - **指针与叠加层**：双层反差描边 22pt 十字准星环 + 左/右/中键高反差点击波纹 + 上下滚动方向三角箭头（`340ms` 停留 + 淡入淡出）+ `1.8x` 3 秒自动隐藏缩放复位胶囊 + 左上角 3 档轻透 OSD（关 / 简 1 行 / 详 3 行纵排）；
  - **保留屏幕快捷宏按键**（`GameLayer` / `GameEditor`）与中英文双语 `L10n.swift` 对称补全。

#### Step D3-b — iOS 主界面 3 Tab 与「晴湾」主题 / 弹簧动效对齐
- **主题与弹簧物理参数统一**（`Theme.swift`）：全面对齐 Android「晴湾」浅色（`#F4F7FA` 底 / 纯白卡片 / `#2563EB` 强调）+ 深炭黑（`#0E0F11` 底 / `#1A1C1F` 卡片 / `#3B82F6` 强调）实色体系（零毛玻璃/Liquid Glass）；将 Android `MotionPresets` 的 `stiffness` / `dampingRatio` 1:1 映射为 SwiftUI 原生 `.spring(response:dampingFraction:)` / `.interpolatingSpring(stiffness:damping:)` 预设。
- **主界面 3 Tab 视觉与结构对齐**（`ConnectView.swift` / `ShareView.swift` / `SettingsView.swift`）：对齐 Android 端顶部标题区、分段胶囊切换（`ChoiceRail.capsule` 风格）、8 位配对码/邀请链接输入与校验抖动反馈、我的设备/最近连接分组卡片层级、以及设置项的折叠抽屉动效与信息密度。
- **发版里程碑**：Step D3-a 与 Step D3-b 在全平台（Windows / macOS / Android / iOS）通过实测后，从 `dev/phase1c-mobile` 合入 `main` 发布 **`v0.6.0`**。

---

### Phase 2 — 视觉舒适度、移动端人体工学与远控协助加固

#### 2.1 显示、防窥与会话核心体验
- **主机端固定节拍滚轮平摊（Host-side Fixed-Cadence Wheel Pacer）**：在 `windows.rs` / `thread.rs` 引入滚轮累加器，按 `8–16 ms` 固定节拍均匀派发，彻底消除 5G/弱网 UDP 突发抖动在 Zed / Electron / Chromium / Tauri 中的非对称滚轮偏移（与 Android `slop` 修复形成端到端零漂移闭环）。
- **主机端文本焦点推送 + 自动唤起输入法（Osmium 风格）**：Windows 主机端通过 `GetGUIThreadInfo` / UIA 监听输入框焦点并携带递增 `serial` 推送至移动端，对接 Android 端已预留的 `onHostTextFocusChanged(active, serial)` + `400ms` 离焦防抖，实现点击输入框自动弹 IME、切框不闪烁。
- **动态分辨率匹配与断连还原**：按控制端窗口尺寸自动适配远程虚拟屏分辨率，断开后自动还原（`PPDesk` + `#271`）。
- **Windows 单窗口 Remote App**（`#208` / `#262` / `#298` + `#317`）。
- **隐私屏与多屏加固**：可自定义且保留布局的防窥屏（`#236` / `#238` / `#295`）、修复 Windows 隐私屏保遮不住右下角通知与光标（**`#382`**）、修复 Android 开防窥后鼠标拖影（**`#396`**）、修复 Windows 笔记本合盖双鼠标指针（**`#393`**）、MttVDD 残留虚拟屏自动清理（`#283`）、多显示器单屏冻结恢复（`#294` / `#217`）、会话标签切屏（`#169`）。
- **音频、带宽与画质细节**：宿主机扬声器自动静音（`#237` / `#310`）、后台降带宽与最小化暂停（`#229` / `#250`）、空闲码率修复（`#81` / `#83`）、不降流分辨率的自适应缩放（`#253`）、带状缩放裁切修复（`#144`）、单设备虚拟屏/视图记忆（`#287`）、图片剪贴板同步（`#174`）。
- **光标与桌面 UI 细化**：可选软件光标（`#269`）+ 全屏工具栏软件光标修复（**`#381`**）+ 协议级宿主机物理鼠标位置同步；桌面端窗口模式信息栏收成悬浮条（**`#392`**）；远程终端颜色与滚动修复（`#352`）。

#### 2.2 移动端视觉与信息架构打磨
- **设备卡片升级**：本地末帧桌面缩略图封面卡片 + **已保存设备在线状态绿点（`#372` / `#361`）**；可选将「我的设备」提升至首页顶部。
- **多中继服务器管理**：移动端保存与一键切换多个自建中继服务器（`#347` / `#358`）。
- **更新与外设增强**：桌面与 Android 经代理/镜像签名更新（`#350` / `#280`）；Android 外接物理键盘系统快捷键透传远端（**`#389`** / `#121`）+ 蓝牙键盘识别前方向键转发补强（**`#387`**）；手机作为远端电脑麦克风（**`#388`**，可选）；修复电脑控 Android 无法输入中文（**`#378`**）。

#### 2.3 远程协助安全与输入控制
- **安全防暴破与白名单**：分层暴力破解限速（`PPDesk`）、限时/限次临时安全码、仅信任设备白名单锁（`CrossDesk`）。
- **观看模式与标注**：仅观看 ↔ 控制中实时热切换（`#267` / `#210`）+ 防截屏矢量标注画笔（`#290`）。
- **系统快捷键与输入兼容**：Windows 非全屏捕获系统快捷键（**`#386`**）+ 跨连接持久化记住开关（**`#384`**）、`Ctrl+Alt+Del` 快捷菜单（`#349`）、VMware 控制台扫描码修复（`#343` / `#340`）、系统快捷键转发（`#233` / `#170` / `#149`）、Win/macOS 自定义修饰键映射（`#118`）。

---

### Phase 3 — `YUV 4:4:4` / `RIV` 极致文字清晰度与高 ROI 生产力

- **`RIV` 混合桌面流协议**：集成上游 `RIV v0.1.2`（`#362` / `#364` / `#368` / `#370` / `#371`），支持无损桌面区域编码与 NVENC AV1/HEVC 协商。
- **按客户端协商的 `YUV 4:4:4` 管线**：参考 `nnDesk` / `Osmium` / `RustDesk` 及上游 `#334` / `#336`，桌面端走硬件 NVENC `4:4:4` 消除红蓝字彩边，移动端自动优雅降级为 `4:2:0 + BT.709`。
- **可选高 ROI 生产力模块**：
  - 双栏 GUI 文件管理器 + Windows OLE 拖拽复制文件（**`#394` / `#377`**）；
  - 本地端口转发（`nnDesk` + `#143`）；
  - `xterm.js` 多标签 PTY 终端 + 解耦 PTY 守护进程（`#219` / `#245`）；
  - 单会话多窗口复用。

---

### Phase 4 — 网络韧性、干净切网状态机与中继护栏

- **双栈直连与打洞增强**：IPv4/IPv6 双栈打洞 + 路由偏好与诊断（`#265`）、对称 NAT 打洞增强（`#376`）、NAT 端口漂移自恢复（`#212`）、跳过 Docker/OrbStack 虚拟网卡（`#223`）。
- **局域网直连与应急模式**：局域网自动直连 + 高码率上限（`#195`）、局域网 IP 直连应急模式（`CrossDesk` / **`#379`** / **`#395`**）、可选 UDP 端口映射（`#263`）。
- **弱网兜底与干净切网**：严格网络切换状态重置（Wi-Fi ↔ 5G 零僵死）、UDP → TCP/TLS 自动回退（`#164`）、多中继自动故障转移（`#270`）。
- **可观测性与中继护栏**：明确链路类型 HUD（`LAN 直连 / 公网直连 / VPS 中继`）+ `airhand doctor` 诊断；中继单会话带宽/配额护栏（`#135`）；可选零信任账号体系；设备历史修复（`#119`）。

---

### Phase 5 — 长期平台扩展与架构演进

- **多虚拟屏与无线扩展屏**：Windows 多虚拟显示器（**`#385`** / `#115`）、无线扩展屏及扩展方向/自定义分辨率/实时旋转（`#88` / `#206` / `#220` / `#254` / `#255` / `#335`）。
- **macOS 深度优化**（依托 Reims-Go 环境实测）：Metal / VideoToolbox 解耦与硬件编码兼容加固（`#313` / `#314` / `#339` / `#344` / `#363` / `#365` / **`#374`**）。
- **Linux Wayland 核心**（低优，待有测试环境时推进）：Wayland 捕获/输入与分数缩放指针边缘修复（`#204` / `#249` / `#89` / `#355` / **`#373`**）。
- **远期可选架构**：纯 Rust `GPUI` 桌面端 UI 重构（参考 `nnDesk`）。
