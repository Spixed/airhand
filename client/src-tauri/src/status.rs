//! 全局运行状态（被控端、控制台开没开），托盘菜单据此刷新。
//!
//! 被控端和控制端不互斥：被控端一直运行（本进程里，或者 Windows 安装版的系统服务里），打开控制台时本机照样能被控制。

use std::sync::Arc;

use airhand_link::ServerState;
use airhand_link::host::{AuthMode, FixedCodeStatus, Paired, RefreshPolicy};
use airhand_proto::session::{SessionMode, SessionPermissions};
use airhand_proto::signal::Peer;
use serde::{Deserialize, Serialize};
use tokio::sync::watch;

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct AppStatus {
    /// 控制台开着：控制端服务（控制台的身份）在运行。和被控端无关，被控端一直运行
    pub console: bool,
    /// 被控端
    pub host: HostStatus,
    /// Windows 安装版：被控端运行在系统服务里（见 [`crate::winsvc`]）；被控端在本进程里运行时为 `None`
    pub service: Option<ServiceStatus>,
    /// Windows 仅为当前用户安装（见 `winsvc::user`）：登录时自动启动打开了没有。
    /// 为所有用户安装、调试构建直接运行时为 `None`
    #[cfg(windows)]
    pub user_autostart: Option<bool>,
    /// macOS：登录时自动启动（见 [`crate::login_item`]）。不是从 App 运行（开发时直接运行可执行文件）、
    /// 或者还没查到时为 `None`
    #[cfg(target_os = "macos")]
    pub(crate) login_item: Option<crate::login_item::State>,
    /// 自动更新（见 [`crate::update`]）：托盘菜单和控制台的设置里显示
    pub update: crate::update::UpdateStatus,
}

/// 被控端的状态。Windows 安装版由系统服务里的被控端经命名管道发给托盘（见 `winsvc::ipc`）
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HostStatus {
    pub server: ServerState,
    /// 控制码（已连接时有效）
    pub code: Option<u32>,
    /// 正在控制本机的控制端
    pub controllers: Vec<Controller>,
    /// 配对码（6 位数字，见 `airhand_proto::handshake` 的"配对"）。`None`：还不知道（被控端还没启动、托盘还没连上服务里的被控端）
    #[serde(default)]
    pub pairing: Option<String>,
    /// 有人多次输错配对码，配对暂停了：本机用户换一个配对码才恢复
    #[serde(default)]
    pub pairing_locked: bool,
    /// 配对过的控制端有几个
    #[serde(default)]
    pub paired: usize,
    /// 远程控制结束后锁屏（托盘菜单里切换，见 `host::ending`）。`None`：还不知道（被控端还没启动、
    /// 托盘还没连上服务里的被控端、服务里的被控端是旧版本），托盘里不显示这一项
    #[serde(default)]
    pub lock_on_end: Option<bool>,
    /// 不自动睡眠（macOS，菜单栏图标的菜单里切换，见 `host::power`）。`None`：这个平台没有这一项（Windows、Linux）、
    /// 被控端还没启动，菜单里不显示这一项
    #[serde(default)]
    pub prevent_sleep: Option<bool>,
    /// 被控总开关：允许他人远程协助（关闭后拒绝新入站连接，不暴露可用控制码）
    #[serde(default = "default_true")]
    pub allow_remote_assist: bool,
    /// 验证码 + 本机弹窗二次确认开关
    #[serde(default)]
    pub require_local_confirm: bool,
    /// 双轨验证模式（仅临时码 / 仅固定密码 / 双轨并行）
    #[serde(default)]
    pub auth_mode: AuthMode,
    /// 轨道 A 随机码自动刷新策略
    #[serde(default)]
    pub refresh_policy: RefreshPolicy,
    /// 轨道 B 固定密码状态（含 180 天到期情况与剩余天数）
    #[serde(default)]
    pub fixed_code_status: FixedCodeStatus,
    /// 已配对设备及各自权限列表
    #[serde(default)]
    pub paired_devices: Vec<Paired>,
    /// 本机剪贴板识别/同步开关
    #[serde(default = "default_true")]
    pub clipboard_sync: bool,
}

fn default_true() -> bool {
    true
}

impl Default for HostStatus {
    fn default() -> Self {
        Self {
            server: ServerState::Connecting,
            code: None,
            controllers: Vec::new(),
            pairing: None,
            pairing_locked: false,
            paired: 0,
            lock_on_end: None,
            prevent_sleep: None,
            allow_remote_assist: true,
            require_local_confirm: false,
            auth_mode: AuthMode::default(),
            refresh_policy: RefreshPolicy::default(),
            fixed_code_status: FixedCodeStatus::default(),
            paired_devices: Vec::new(),
            clipboard_sync: true,
        }
    }
}

/// Windows 安装版：系统服务里的被控端
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ServiceStatus {
    /// 托盘连上了服务里的被控端（没连上时 [`AppStatus::host`] 没有意义）
    pub connected: bool,
    /// 服务在运行（没连上的话：被控端正在启动，或者在另一个用户的会话里）
    pub running: bool,
    /// 本会话不是控制台会话：被控端在屏幕前的另一个用户那里运行（快速切换用户、远程桌面）
    pub elsewhere: bool,
    /// 开机自动启动
    pub autostart: bool,
}

fn ser_u64_str<S: serde::Serializer>(v: &u64, s: S) -> Result<S::Ok, S::Error> {
    s.collect_str(v)
}

fn de_u64_or_str<'de, D: serde::Deserializer<'de>>(d: D) -> Result<u64, D::Error> {
    struct Visitor;
    impl serde::de::Visitor<'_> for Visitor {
        type Value = u64;
        fn expecting(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
            f.write_str("a u64 integer or decimal string")
        }
        fn visit_u64<E: serde::de::Error>(self, v: u64) -> Result<u64, E> {
            Ok(v)
        }
        fn visit_i64<E: serde::de::Error>(self, v: i64) -> Result<u64, E> {
            u64::try_from(v).map_err(|_| E::custom("negative session id"))
        }
        fn visit_str<E: serde::de::Error>(self, v: &str) -> Result<u64, E> {
            v.trim().parse::<u64>().map_err(E::custom)
        }
    }
    d.deserialize_any(Visitor)
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Controller {
    /// 会话 ID 是服务器随机分配的 64 位无符号整数；序列化为字符串避免 JS `Number`（53 位精度）截断。
    #[serde(serialize_with = "ser_u64_str", deserialize_with = "de_u64_or_str")]
    pub session_id: u64,
    pub peer: Peer,
    /// 端到端握手之后才有：安全码（控制端显示的是同一个，见 `airhand_proto::handshake`）
    #[serde(default)]
    pub safety: Option<String>,
    /// 控制端公钥十六进制标识
    #[serde(default)]
    pub key: String,
    /// 会话接入模式（控制 / 仅观摩）
    #[serde(default)]
    pub mode: SessionMode,
    /// 当前生效的细粒度权限
    #[serde(default)]
    pub permissions: SessionPermissions,
    /// 是否正等待本机确认（二次确认 / 新设备首连）
    #[serde(default)]
    pub pending_approval: bool,
    /// 观摩端是否正在请求升级为控制权
    #[serde(default)]
    pub upgrade_requested: bool,
}

pub type StatusHub = Arc<watch::Sender<AppStatus>>;

pub fn new_hub() -> StatusHub {
    Arc::new(watch::Sender::new(AppStatus::default()))
}
