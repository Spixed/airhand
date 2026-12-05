# 更新日志

本文件记录 `Spixed/airhand` 各版本的重要变更（基于 [sqlpxc/airhand](https://github.com/sqlpxc/airhand) MIT 许可演进）。

## [0.5.0] - 2026-12-05

### 核心亮点

- **协议升级至 v11**：新增双轨配对、会话细粒度权限（观看 / 键鼠操控 / 剪贴板 / 音频 / 隐私防窥 / UAC 提权操控）、观看模式（Watch Mode）以及实时权限调整与降级能力。
- **跨平台防自控与宿主机安全浮窗**：
  - Windows 端实现 5 层防自控加固（窗口与托盘保护、动态桌面完整性级别 UAC 校验、服务 DACL 与配置 ACL、看门狗熔断、TopMost 且 `WDA_EXCLUDEFROMCAPTURE` 隐身的安全控制浮窗）；
  - 安全浮窗支持折叠胶囊模式、半透明观感、防黑边无阴影样式，以及对远端鼠标事件的无感穿透（静止不触发悬停光标，本机移动物理鼠标立即恢复可点击）；
  - macOS（CoreGraphics 窗口/PID 校验，放行左上角窗口控制按钮）、Linux X11（`_NET_WM_PID` 与右上角 138×40 按钮热区）与 Android（无障碍服务防自控 + 系统导航手势逃生通道）同步补齐自保能力。
- **Windows `Ctrl+Alt+Del` 与虚拟显示器体验跃升**：
  - 由 Session 0 系统服务（`--service`）通过 `Global\Airhand.SendSAS` 跨进程事件调用 `sas.dll!SendSAS(FALSE)` 并自动写入 `SoftwareSASGeneration` 策略，解决远控发送 `Ctrl+Alt+Del` 无效问题；
  - 修复笔记本合盖息屏断开 30 秒后 `QueryDisplayConfig` 返回 `0x80070057` 导致重连无法拉起虚拟屏的缺陷；
  - 虚拟显示器支持持久化上次主屏分辨率与高刷新率（含 5 秒稳定复核窗口，防止被 Windows 延迟弹回 `1920×1080 @ 60Hz`）；
  - 新增 Windows 专属「编码器 GPU 偏好」与「虚拟显示器显卡偏好」（自动 / 核显省电 / 独显优先），兼顾高帧率低延迟与电池续航。
- **桌面控制台与移动端体验升级**：
  - 桌面端重构为现代多标签控制台布局，内置 6 档画质预设与自定义参数，快捷键菜单补齐 `Ctrl+Alt+Del`；
  - 观看模式及会话降级时自动开启远端光标渲染，跨桌面 / 网页 / Android / iOS 保持一致；
  - Android 端支持最高 120 fps、前台服务保活、三页签分离式快捷键键盘、观看模式连接选项、宿主机权限策略配置以及更高透明度的穿透式状态浮层（`StatsHud`）；
  - iOS 端同步补齐观看模式、宿主机权限配置及透明穿透式组字浮条。
- **安装、日志与发布工程化**：
  - Windows NSIS 安装包支持升级时保留系统服务及自定义注册表配置，并引入自定义模板跳过旧版升级时的「安装前卸载」向导页；
  - 全模块日志按 `info` / `debug` / `warn` 体系化分级，默认零噪音，可通过注册表 `AIRHAND_LOG` 按需开启排障日志；
  - GitHub Actions 合并 Apple（iOS + macOS arm64/x64）构建并增加 DMG 瞬态重试，支持双语 Release Notes 自动生成。
