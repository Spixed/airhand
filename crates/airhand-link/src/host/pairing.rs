//! 被控端的配对（协议见 `airhand_proto::handshake` 的"配对"）：配对码、配对过的控制端、未成功尝试的预算。
//!
//! 桌面版和 Android 共用这一份，保存在哪里由平台决定（[`PairingStore`]：桌面版写 config.toml，Android 交给 Kotlin）：
//!
//! * 没配对过的控制端都要输入配对码（只凭控制码不行：服务器知道所有控制码）。配对码显示在本机上
//!   （桌面的托盘菜单、手机的"共享本机"页），从不经过服务器；
//! * 每次配对握手开始时先占一个名额：未成功的尝试（输错、中断、超时）加上在途的，最多 [`MAX_FAILURES`] 次。
//!   用完了就暂停配对（`locked`，保存下来，重启之后也一样），本机用户换一个配对码才恢复：中间人（包括中转服务器）
//!   一共只能猜这么几次；
//! * 换配对码、忘掉配对过的控制端之后，之前开始的握手不能再记住控制端（代际）；
//! * 更换控制码时配对码也换一个、配对过的控制端全部忘掉（[`Pairing::reset`]）。

use std::sync::Mutex;

use airhand_proto::handshake::PublicKey;
use airhand_proto::session::SessionPermissions;
use airhand_proto::{PAIRING_CHARSET, PAIRING_LEN};
use serde::{Deserialize, Serialize};
use tracing::{info, warn};

use crate::secure::{PairingAttempt, hex, unhex32};

/// 未成功和在途的配对尝试合计上限
pub const MAX_FAILURES: u32 = 5;

/// 最多记住这么多个配对过的控制端（再多就忘掉最早的）
pub const MAX_PAIRED: usize = 64;

/// 配对过的控制端的名称/备注最多这么多个字符
const MAX_NAME: usize = 64;

/// 轨道 B 固定密码默认强制有效期：180 天
pub const FIXED_CODE_TTL_DAYS: i64 = 180;
pub const FIXED_CODE_TTL_MS: i64 = FIXED_CODE_TTL_DAYS * 24 * 60 * 60 * 1000;
const HOUR_MS: i64 = 60 * 60 * 1000;
const DAY_MS: i64 = 24 * HOUR_MS;

/// 双轨配对验证模式。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum AuthMode {
    /// 仅使用轨道 A（8 位随机临时控制码）
    #[default]
    TemporaryOnly,
    /// 仅使用轨道 B（自定义固定密码，默认 180 天有效期）
    FixedOnly,
    /// 双轨并行（临时控制码或有效期内固定密码均可）
    Both,
}

/// 轨道 A 随机临时控制码自动刷新策略（禁止“永不刷新”）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum RefreshPolicy {
    /// 默认：每次远控结束后自动刷新
    #[default]
    AfterSession,
    /// 每小时自动刷新
    Hourly,
    /// 每天自动刷新
    Daily,
}

/// 轨道 B 固定密码的内存运行状态（明文口令本身由调用方使用系统凭据库/DPAPI 加密保存，不落明文到 PairingState）。
#[derive(Debug, Clone, PartialEq, Eq)]
struct FixedCodeState {
    code: String,
    expires_at: Option<i64>,
}

/// 供上层 UI 展示的固定密码状态快照。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FixedCodeStatus {
    pub configured: bool,
    pub expires_at: Option<i64>,
    pub remaining_days: Option<i64>,
    pub expired: bool,
    pub permanent: bool,
}

fn default_permissions() -> SessionPermissions {
    SessionPermissions::standard_control()
}

/// 配对过的一个控制端
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Paired {
    /// 公钥（64 位小写十六进制）
    pub key: String,
    /// 它配对时报的名称
    pub name: String,
    /// 配对的时间（Unix 毫秒）
    pub since: i64,
    /// 宿主机侧对该设备设置的备注名
    #[serde(default)]
    pub note: String,
    /// 最后一次成功连接时间（Unix 毫秒）
    #[serde(default)]
    pub last_connected: i64,
    /// 是否收藏星标
    #[serde(default)]
    pub starred: bool,
    /// 该设备独立权限（含 `admin_uac`，默认 false）
    #[serde(default = "default_permissions")]
    pub permissions: SessionPermissions,
}

/// 要保存、要显示的配对状态
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PairingState {
    /// 轨道 A 临时配对码（[`PAIRING_LEN`] 位无歧义字母数字）
    pub code: String,
    /// 当前临时码生成时间（Unix 毫秒）
    #[serde(default)]
    pub code_created_at: i64,
    /// 临时码刷新策略
    #[serde(default)]
    pub refresh_policy: RefreshPolicy,
    /// 双轨验证模式
    #[serde(default)]
    pub auth_mode: AuthMode,
    /// 有人多次输错，暂停了配对：本机用户换一个配对码才恢复
    pub locked: bool,
    pub paired: Vec<Paired>,
}

/// 配对状态保存在哪里、显示在哪里（各平台实现）
pub trait PairingStore: Send + Sync + 'static {
    /// 配对状态变了：保存下来，刷新界面。在配对状态的锁里调用，保存的顺序和变化的顺序一致；
    /// 不要在这里回头调用 [`Pairing`]。保存不了只能记日志：这次运行里照样有效
    fn changed(&self, state: &PairingState);
}

pub struct Pairing {
    state: Mutex<Inner>,
    store: Box<dyn PairingStore>,
}

struct Inner {
    saved: PairingState,
    fixed: Option<FixedCodeState>,
    allow_permanent_fixed_code: bool,
    /// 未成功几次（配对成功、换配对码时清零；不保存：重启之后从零数，但暂停是保存的）
    failures: u32,
    /// 在途的尝试
    pending: u32,
    /// 换配对码、忘掉配对过的控制端、单设备撤销时加一：之前开始的尝试不能再提交
    generation: u64,
}

/// 新的轨道 A 配对码：8 位去除 `0/O/1/I/l` 易混淆字符的随机字母数字。
fn new_code() -> String {
    (0..PAIRING_LEN)
        .map(|_| PAIRING_CHARSET[rand::random_range(0..PAIRING_CHARSET.len())] as char)
        .collect()
}

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64)
}

/// 保存过的配对状态，去掉不对的：配对码不对就没有（[`Pairing::new`] 换一个新的），公钥不对的控制端去掉
fn sanitize(saved: Option<PairingState>, now: i64) -> (Option<PairingState>, Vec<Paired>) {
    let Some(mut s) = saved else {
        return (None, Vec::new());
    };
    let valid_code = airhand_proto::parse_temp_code(&s.code);
    let mut paired: Vec<Paired> = s
        .paired
        .drain(..)
        .filter_map(|mut p| {
            let key = p.key.trim().to_ascii_lowercase();
            unhex32(&key)?;
            p.key = key;
            p.name = p.name.chars().take(MAX_NAME).collect();
            p.note = p.note.chars().take(MAX_NAME).collect();
            if p.last_connected == 0 {
                p.last_connected = p.since;
            }
            Some(p)
        })
        .collect();
    let extra = paired.len().saturating_sub(MAX_PAIRED);
    paired.drain(..extra);
    let Some(code) = valid_code else {
        return (
            Some(PairingState {
                code: String::new(),
                code_created_at: now,
                refresh_policy: s.refresh_policy,
                auth_mode: s.auth_mode,
                locked: false,
                paired: Vec::new(),
            }),
            paired,
        );
    };
    s.code = code;
    if s.code_created_at <= 0 {
        s.code_created_at = now;
    }
    (Some(s), paired)
}

impl Pairing {
    /// `saved`：上次保存的。没有、或者配对码不对时生成一个新的配对码（并保存）
    pub fn new(saved: Option<PairingState>, store: impl PairingStore) -> Self {
        let now = now_ms();
        let (parsed, paired) = sanitize(saved, now);
        let fresh = parsed.as_ref().is_none_or(|s| s.code.is_empty());
        let saved_state = match parsed {
            Some(mut s) => {
                if s.code.is_empty() {
                    s.code = new_code();
                    s.code_created_at = now;
                    s.locked = false;
                }
                s.paired = paired;
                s
            }
            None => PairingState {
                code: new_code(),
                code_created_at: now,
                refresh_policy: RefreshPolicy::default(),
                auth_mode: AuthMode::default(),
                locked: false,
                paired,
            },
        };
        let pairing = Self {
            state: Mutex::new(Inner {
                saved: saved_state,
                fixed: None,
                allow_permanent_fixed_code: false,
                failures: 0,
                pending: 0,
                generation: 0,
            }),
            store: Box::new(store),
        };
        if fresh {
            let st = pairing.lock();
            pairing.store.changed(&st.saved);
        }
        pairing
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Inner> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// 现在的配对状态
    pub fn state(&self) -> PairingState {
        self.lock().saved.clone()
    }

    /// 配置轨道 B 固定密码及无头永久豁免标记（仅更新内存与运行状态，不写 PairingState）。
    pub fn set_fixed_code(
        &self,
        code: Option<String>,
        expires_at: Option<i64>,
        allow_permanent: bool,
    ) {
        let mut st = self.lock();
        st.allow_permanent_fixed_code = allow_permanent;
        st.fixed = code.map(|c| FixedCodeState {
            code: c,
            expires_at: if allow_permanent { None } else { expires_at },
        });
        st.failures = 0;
        st.pending = 0;
        st.generation += 1;
    }

    /// 返回当前固定密码状态（含是否过期、剩余天数）。
    pub fn fixed_code_status(&self) -> FixedCodeStatus {
        self.fixed_code_status_at(now_ms())
    }

    fn fixed_code_status_at(&self, now: i64) -> FixedCodeStatus {
        let st = self.lock();
        let Some(fixed) = &st.fixed else {
            return FixedCodeStatus::default();
        };
        if st.allow_permanent_fixed_code {
            return FixedCodeStatus {
                configured: true,
                expires_at: None,
                remaining_days: None,
                expired: false,
                permanent: true,
            };
        }
        let exp = fixed.expires_at.unwrap_or(0);
        let expired = exp <= now;
        let remaining_days = if expired {
            Some(0)
        } else {
            Some(((exp - now) + DAY_MS - 1) / DAY_MS)
        };
        FixedCodeStatus {
            configured: true,
            expires_at: Some(exp),
            remaining_days,
            expired,
            permanent: false,
        }
    }

    /// 更新验证模式（`TemporaryOnly` / `FixedOnly` / `Both`）。
    pub fn set_auth_mode(&self, mode: AuthMode) {
        let mut st = self.lock();
        if st.saved.auth_mode != mode {
            st.saved.auth_mode = mode;
            st.pending = 0;
            st.generation += 1;
            self.store.changed(&st.saved);
        }
    }

    /// 更新轨道 A 随机码刷新策略（仅允许 `AfterSession` / `Hourly` / `Daily`）。
    pub fn set_refresh_policy(&self, policy: RefreshPolicy) {
        let mut st = self.lock();
        if st.saved.refresh_policy != policy {
            st.saved.refresh_policy = policy;
            self.store.changed(&st.saved);
        }
    }

    /// 若配置为 `AfterSession`（默认），在每次远控会话结束后自动刷新轨道 A 随机码，旧码立即失效。
    pub fn on_session_ended(&self) -> bool {
        let mut st = self.lock();
        if st.saved.refresh_policy == RefreshPolicy::AfterSession {
            st.saved.code = new_code();
            st.saved.code_created_at = now_ms();
            st.saved.locked = false;
            st.failures = 0;
            st.pending = 0;
            st.generation += 1;
            self.store.changed(&st.saved);
            info!("rotated temporary pairing code after session");
            true
        } else {
            false
        }
    }

    /// 按定时策略（`Hourly` / `Daily`）检查并自动刷新临时配对码。
    pub fn refresh_if_due(&self) -> bool {
        self.refresh_if_due_at(now_ms())
    }

    fn refresh_if_due_at(&self, now: i64) -> bool {
        let mut st = self.lock();
        let interval = match st.saved.refresh_policy {
            RefreshPolicy::AfterSession => return false,
            RefreshPolicy::Hourly => HOUR_MS,
            RefreshPolicy::Daily => DAY_MS,
        };
        if now.saturating_sub(st.saved.code_created_at) < interval {
            return false;
        }
        st.saved.code = new_code();
        st.saved.code_created_at = now;
        st.saved.locked = false;
        st.failures = 0;
        st.pending = 0;
        st.generation += 1;
        self.store.changed(&st.saved);
        info!(policy = ?st.saved.refresh_policy, "rotated temporary pairing code on schedule");
        true
    }

    /// 本机用户换一个配对码：暂停的配对也随之恢复，之前开始的配对作废。配对过的控制端不受影响
    pub fn new_code(&self) {
        let mut st = self.lock();
        st.saved.code = new_code();
        st.saved.code_created_at = now_ms();
        st.saved.locked = false;
        st.failures = 0;
        st.pending = 0;
        st.generation += 1;
        self.store.changed(&st.saved);
        info!("new pairing code");
    }

    /// 忘掉所有配对过的控制端：它们下次要重新输入配对码
    pub fn forget(&self) {
        let mut st = self.lock();
        st.saved.paired.clear();
        // 已经拿到旧授权、尚未提交的配对不能在清空之后重新加入
        st.pending = 0;
        st.generation += 1;
        self.store.changed(&st.saved);
        info!("forgot all paired controllers");
    }

    /// 单设备撤销：从已配对列表移除该公钥，同时递增代际。若找到并移除返回 `true`。
    pub fn revoke(&self, key: &str) -> bool {
        let target = key.trim().to_ascii_lowercase();
        let mut st = self.lock();
        let before = st.saved.paired.len();
        st.saved.paired.retain(|p| p.key != target);
        if st.saved.paired.len() == before {
            return false;
        }
        st.pending = 0;
        st.generation += 1;
        self.store.changed(&st.saved);
        info!(key = %target, "revoked paired controller");
        true
    }

    /// 更新已配对设备的备注名、收藏星标或独立权限。
    pub fn update_paired(
        &self,
        key: &str,
        note: Option<String>,
        starred: Option<bool>,
        permissions: Option<SessionPermissions>,
    ) -> bool {
        let target = key.trim().to_ascii_lowercase();
        let mut st = self.lock();
        let Some(entry) = st.saved.paired.iter_mut().find(|p| p.key == target) else {
            return false;
        };
        if let Some(n) = note {
            entry.note = n.trim().chars().take(MAX_NAME).collect();
        }
        if let Some(s) = starred {
            entry.starred = s;
        }
        if let Some(p) = permissions {
            entry.permissions = p;
        }
        self.store.changed(&st.saved);
        true
    }

    /// 查询某个公钥对应的会话权限（未在列表里则返回默认最小控制权限，不含 `admin_uac`）。
    pub fn permissions_for(&self, key: &PublicKey) -> SessionPermissions {
        let k = hex(key);
        self.lock()
            .saved
            .paired
            .iter()
            .find(|p| p.key == k)
            .map_or_else(SessionPermissions::standard_control, |p| p.permissions)
    }

    /// 记录一次成功连接，更新 `last_connected`。
    pub fn record_connected(&self, key: &PublicKey) {
        let k = hex(key);
        let mut st = self.lock();
        if let Some(entry) = st.saved.paired.iter_mut().find(|p| p.key == k) {
            entry.last_connected = now_ms();
            self.store.changed(&st.saved);
        }
    }

    /// 更换控制码：配对码也换一个，配对过的控制端全部忘掉
    pub fn reset(&self) {
        let mut st = self.lock();
        let refresh_policy = st.saved.refresh_policy;
        let auth_mode = st.saved.auth_mode;
        st.saved = PairingState {
            code: new_code(),
            code_created_at: now_ms(),
            refresh_policy,
            auth_mode,
            locked: false,
            paired: Vec::new(),
        };
        st.failures = 0;
        st.pending = 0;
        st.generation += 1;
        self.store.changed(&st.saved);
        info!("new pairing code, forgot all paired controllers");
    }

    /// 原子地占一个配对名额；暂停了、预算用完了或当前模式无有效凭据时为 `None`。
    pub fn begin(&self) -> Option<Box<dyn PairingAttempt + '_>> {
        self.begin_at(now_ms())
    }

    fn begin_at(&self, now: i64) -> Option<Box<dyn PairingAttempt + '_>> {
        let mut st = self.lock();
        if st.saved.locked || st.failures + st.pending >= MAX_FAILURES {
            return None;
        }
        let temp = airhand_proto::parse_temp_code(&st.saved.code);
        let fixed = st.fixed.as_ref().and_then(|f| {
            if st.allow_permanent_fixed_code || f.expires_at.is_some_and(|exp| exp > now) {
                Some(f.code.clone())
            } else {
                None
            }
        });
        let (code, alt_code) = match st.saved.auth_mode {
            AuthMode::TemporaryOnly => (temp?, None),
            AuthMode::FixedOnly => (fixed?, None),
            AuthMode::Both => match (temp, fixed) {
                (Some(t), f) => (t, f),
                (None, Some(f)) => (f, None),
                (None, None) => return None,
            },
        };
        st.pending += 1;
        Some(Box::new(Attempt {
            pairing: self,
            code,
            alt_code,
            generation: st.generation,
            completed: false,
        }))
    }

    /// 这个控制端配对过
    pub fn is_known(&self, key: &PublicKey) -> bool {
        let k = hex(key);
        self.lock().saved.paired.iter().any(|p| p.key == k)
    }

    #[cfg(test)]
    fn pending(&self) -> u32 {
        self.lock().pending
    }
}

struct Attempt<'a> {
    pairing: &'a Pairing,
    code: String,
    alt_code: Option<String>,
    generation: u64,
    completed: bool,
}

impl PairingAttempt for Attempt<'_> {
    fn code(&self) -> &str {
        &self.code
    }

    fn alt_code(&self) -> Option<&str> {
        self.alt_code.as_deref()
    }

    fn complete(mut self: Box<Self>, key: PublicKey, name: &str) -> bool {
        let mut st = self.pairing.lock();
        if st.generation != self.generation || st.saved.locked {
            return false;
        }
        st.pending = st.pending.saturating_sub(1);
        self.completed = true;
        let k = hex(&key);
        let existing = st
            .saved
            .paired
            .iter()
            .find(|p| p.key == k)
            .cloned();
        let now = now_ms();
        st.saved.paired.retain(|p| p.key != k);
        st.saved.paired.push(Paired {
            key: k,
            name: name.chars().take(MAX_NAME).collect(),
            since: existing.as_ref().map_or(now, |e| e.since),
            note: existing.as_ref().map_or_else(String::new, |e| e.note.clone()),
            last_connected: now,
            starred: existing.as_ref().is_some_and(|e| e.starred),
            permissions: existing.map_or_else(SessionPermissions::standard_control, |e| e.permissions),
        });
        let extra = st.saved.paired.len().saturating_sub(MAX_PAIRED);
        st.saved.paired.drain(..extra);
        st.failures = 0;
        self.pairing.store.changed(&st.saved);
        true
    }
}

impl Drop for Attempt<'_> {
    fn drop(&mut self) {
        if self.completed {
            return;
        }
        let mut st = self.pairing.lock();
        if st.generation != self.generation {
            return;
        }
        st.pending = st.pending.saturating_sub(1);
        st.failures += 1;
        warn!(failures = st.failures, "a pairing attempt did not complete");
        if st.failures >= MAX_FAILURES && !st.saved.locked {
            st.saved.locked = true;
            self.pairing.store.changed(&st.saved);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::secure::Identity;
    use std::sync::Arc;

    /// 记下每次保存的状态
    #[derive(Clone, Default)]
    struct Saved(Arc<Mutex<Vec<PairingState>>>);

    impl PairingStore for Saved {
        fn changed(&self, state: &PairingState) {
            self.0.lock().unwrap().push(state.clone());
        }
    }

    impl Saved {
        fn last(&self) -> PairingState {
            self.0.lock().unwrap().last().cloned().unwrap()
        }
        fn count(&self) -> usize {
            self.0.lock().unwrap().len()
        }
    }

    fn key() -> PublicKey {
        *Identity::generate().public()
    }

    /// 第一次没有配对码：生成一个并保存；保存过的照样用，不对的去掉
    #[test]
    fn loads_or_creates_the_state() {
        let store = Saved::default();
        let p = Pairing::new(None, store.clone());
        assert_eq!(store.count(), 1);
        assert_eq!(store.last(), p.state());
        assert_eq!(p.state().code.len(), airhand_proto::PAIRING_LEN);
        assert!(airhand_proto::is_valid_temp_code(&p.state().code));

        let good = hex(&key());
        let saved = PairingState {
            code: "Ab23 4CdE".into(),
            code_created_at: 1000,
            refresh_policy: RefreshPolicy::AfterSession,
            auth_mode: AuthMode::TemporaryOnly,
            locked: true,
            paired: vec![
                Paired {
                    key: good.to_ascii_uppercase(),
                    name: "x".repeat(100),
                    since: 1,
                    note: String::new(),
                    last_connected: 0,
                    starred: false,
                    permissions: SessionPermissions::standard_control(),
                },
                Paired {
                    key: "not a key".into(),
                    name: "bad".into(),
                    since: 2,
                    note: String::new(),
                    last_connected: 2,
                    starred: false,
                    permissions: SessionPermissions::standard_control(),
                },
            ],
        };
        let store = Saved::default();
        let p = Pairing::new(Some(saved.clone()), store.clone());
        assert_eq!(store.count(), 0, "nothing changed, nothing to save");
        let s = p.state();
        assert_eq!((s.code.as_str(), s.locked), ("Ab234CdE", true));
        assert_eq!(s.paired.len(), 1);
        assert_eq!(s.paired[0].key, good);
        assert_eq!(s.paired[0].name.chars().count(), MAX_NAME);
        assert!(!s.paired[0].permissions.admin_uac);
        assert!(p.begin().is_none(), "paused pairing stays paused");

        // 配对码坏了：换一个新的（不暂停），配对过的照样记得
        let p = Pairing::new(
            Some(PairingState {
                code: "12".into(),
                ..saved
            }),
            store.clone(),
        );
        assert!(!p.state().locked);
        assert_eq!(store.last(), p.state());
        assert_eq!(p.state().paired.len(), 1);
    }

    #[test]
    fn dual_track_fixed_expiry_rotation_and_revoke() {
        let store = Saved::default();
        let p = Pairing::new(None, store.clone());
        let k1 = key();
        let k2 = key();

        // 默认每次会话结束自动刷新轨道 A
        let old = p.state().code;
        assert!(p.on_session_ended());
        assert_ne!(p.state().code, old);

        // 定时刷新策略
        p.set_refresh_policy(RefreshPolicy::Hourly);
        let code_h = p.state().code;
        let created = p.state().code_created_at;
        assert!(!p.refresh_if_due_at(created + 10_000));
        assert!(p.refresh_if_due_at(created + HOUR_MS + 1));
        assert_ne!(p.state().code, code_h);

        // 轨道 B + Both 模式 + 180 天有效期
        let exp = now_ms() + FIXED_CODE_TTL_MS;
        p.set_fixed_code(Some("Pass1234".into()), Some(exp), false);
        p.set_auth_mode(AuthMode::Both);
        let attempt = p.begin().unwrap();
        assert_eq!(attempt.code(), p.state().code);
        assert_eq!(attempt.alt_code(), Some("Pass1234"));
        assert!(attempt.complete(k1, "dev1"));

        // 过期后 FixedOnly 返回 None；开启 allow_permanent 时依然有效
        p.set_auth_mode(AuthMode::FixedOnly);
        assert!(p.begin_at(exp + 1).is_none());
        assert!(p.fixed_code_status_at(exp + 1).expired);
        p.set_fixed_code(Some("Pass1234".into()), None, true);
        assert!(p.begin().is_some());
        assert!(p.fixed_code_status().permanent);

        // 权限更新 & 单设备撤销
        let k1_hex = hex(&k1);
        let mut custom = SessionPermissions::standard_control();
        custom.admin_uac = true;
        assert!(p.update_paired(&k1_hex, Some("Work".into()), Some(true), Some(custom)));
        assert!(p.permissions_for(&k1).admin_uac);
        assert!(p.begin().unwrap().complete(k2, "dev2"));
        assert!(p.revoke(&k1_hex));
        assert!(!p.is_known(&k1));
        assert!(p.is_known(&k2));
    }

    #[test]
    fn wrong_codes_pause_pairing_until_a_new_code() {
        let store = Saved::default();
        let p = Pairing::new(None, store.clone());
        let attempts: Vec<_> = (0..MAX_FAILURES).map(|_| p.begin().unwrap()).collect();
        assert_eq!(attempts[0].code(), p.state().code);
        assert!(
            p.begin().is_none(),
            "in-flight attempts already reserve the budget"
        );
        drop(attempts);
        assert!(p.begin().is_none());
        assert!(p.state().locked);
        assert!(store.last().locked, "the pause is saved");
        p.new_code();
        assert!(!p.state().locked);
        assert!(!store.last().locked);

        // 换配对码、忘掉配对过的、更换控制码之后，之前开始的尝试不能再记住控制端
        let stale = p.begin().unwrap();
        p.new_code();
        let k = key();
        assert!(!stale.complete(k, "stale"));
        assert!(!p.is_known(&k));
        assert!(p.begin().unwrap().complete(k, "PC"));
        assert!(p.is_known(&k));
        assert_eq!(store.last().paired[0].name, "PC");
        let stale = p.begin().unwrap();
        p.forget();
        assert!(!stale.complete(k, "stale"));
        assert!(!p.is_known(&k));
        assert!(p.begin().unwrap().complete(k, "PC"));
        let code = p.state().code;
        let stale = p.begin().unwrap();
        p.reset();
        assert!(!stale.complete(k, "stale"));
        assert!(!p.is_known(&k));
        assert_ne!(p.state().code, code);
        assert_eq!(p.pending(), 0);
        assert!(store.last().paired.is_empty());
    }

    /// 再配对一次不会重复记；记太多了忘掉最早的
    #[test]
    fn paired_controllers_are_deduplicated_and_bounded() {
        let p = Pairing::new(None, Saved::default());
        let first = key();
        assert!(p.begin().unwrap().complete(first, "a"));
        assert!(p.begin().unwrap().complete(first, "b"));
        assert_eq!(p.state().paired.len(), 1);
        assert_eq!(p.state().paired[0].name, "b");
        for _ in 0..MAX_PAIRED {
            assert!(p.begin().unwrap().complete(key(), "x"));
        }
        assert_eq!(p.state().paired.len(), MAX_PAIRED);
        assert!(!p.is_known(&first));
    }

    /// 旧代际在途尝试在 revoke / set_fixed_code / new_code / reset / set_auth_mode 之后析构时，
    /// 不会误减新代际的 pending 计数，也不会累加 failures。
    #[test]
    fn stale_attempts_do_not_drift_pending_across_generations() {
        let p = Pairing::new(None, Saved::default());
        let k1 = key();
        assert!(p.begin().unwrap().complete(k1, "dev1"));

        // 1. revoke() 清零 pending 并递增代际后，旧 attempt 析构不影响新代际 attempt
        let old1 = p.begin().unwrap();
        assert_eq!(p.pending(), 1);
        assert!(p.revoke(&hex(&k1)));
        assert_eq!(p.pending(), 0);
        let cur1 = p.begin().unwrap();
        assert_eq!(p.pending(), 1);
        drop(old1);
        assert_eq!(p.pending(), 1);
        assert!(!p.state().locked);
        assert!(cur1.complete(k1, "dev1"));
        assert_eq!(p.pending(), 0);

        // 2. set_fixed_code() / set_auth_mode() / new_code() / reset() 均保持 pending 准确
        let old2 = p.begin().unwrap();
        p.set_fixed_code(Some("Ab23-Cd45".into()), Some(now_ms() + DAY_MS), false);
        assert_eq!(p.pending(), 0);
        let cur2 = p.begin().unwrap();
        assert_eq!(p.pending(), 1);
        drop(old2);
        assert_eq!(p.pending(), 1);

        p.set_auth_mode(AuthMode::Both);
        assert_eq!(p.pending(), 0);
        let cur3 = p.begin().unwrap();
        assert_eq!(p.pending(), 1);
        drop(cur2);
        assert_eq!(p.pending(), 1);

        p.new_code();
        assert_eq!(p.pending(), 0);
        let cur4 = p.begin().unwrap();
        assert_eq!(p.pending(), 1);
        drop(cur3);
        assert_eq!(p.pending(), 1);

        p.reset();
        assert_eq!(p.pending(), 0);
        let cur5 = p.begin().unwrap();
        assert_eq!(p.pending(), 1);
        drop(cur4);
        assert_eq!(p.pending(), 1);
        drop(cur5);
        assert_eq!(p.pending(), 0);
    }
}
