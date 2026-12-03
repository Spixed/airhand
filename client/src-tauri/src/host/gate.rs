//! 被控端的端到端身份和授权（协议见 `airhand_proto::handshake`）：本机的身份密钥、配对码、配对过的控制端。
//!
//! * 都保存在 config.toml 里（`[host]`、`[[paired]]`，见 [`crate::config`]），身份密钥和配对码加密保存；
//! * 配对的规则（没配对过的都要配对码、连错几次暂停、换码之后旧握手作废）和 Android 共用，在
//!   [`airhand_link::host::pairing`]；这里只管保存到哪里、托盘里显示什么；
//! * 更换控制码时配对码也换一个、配对过的控制端全部忘掉（见 [`DesktopGate::reset`]）。

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use airhand_link::host::{
    Admitted, AuthMode, FIXED_CODE_TTL_MS, Gate, Paired, Pairing, PairingState, PairingStore,
    RefreshPolicy,
};
use airhand_link::secure::{Identity, PairingAttempt, hex};
use airhand_proto::handshake::PublicKey;
use airhand_proto::session::{ByeReason, SessionMode, SessionPermissions};
use serde::{Deserialize, Serialize};
use tokio::sync::mpsc;
use tracing::{info, warn};

use crate::config;
use crate::status::StatusHub;

/// 宿主机弹窗或控制台下发的本地审批决策。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum SessionDecision {
    AllowWatch,
    AllowControl,
    Reject,
}

/// 发送给正在运行的被控端桌面会话的实时控制指令。
#[derive(Debug, Clone)]
pub enum HostSessionAction {
    GrantPermissions(SessionPermissions),
    RespondApproval(SessionDecision),
    Disconnect(ByeReason),
}

struct SessionEntry {
    key_hex: String,
    tx: mpsc::UnboundedSender<HostSessionAction>,
}

pub struct DesktopGate {
    identity: Identity,
    pairing: Pairing,
    hub: StatusHub,
    allow_remote_assist: AtomicBool,
    require_local_confirm: AtomicBool,
    allow_permanent_fixed_code: AtomicBool,
    /// GUI 模式（Tauri 桌面宿主）开启本地确认卡支持；无头模式/纯单测不卡死等待 UI。
    interactive_confirm: AtomicBool,
    sessions: Mutex<HashMap<u64, SessionEntry>>,
}

/// 配对状态写进 config.toml，同步更新托盘与前端状态快照。
struct ConfigStore(StatusHub);

impl PairingStore for ConfigStore {
    fn changed(&self, state: &PairingState) {
        if let Err(e) = config::save_pairing_state(state) {
            warn!("can't save the pairing state: {e:#}");
        }
        publish_pairing(&self.0, state);
    }
}

fn publish_pairing(hub: &StatusHub, state: &PairingState) {
    let pairing = Some(state.code.clone());
    let (locked, paired) = (state.locked, state.paired.len());
    hub.send_if_modified(|s| {
        let changed = s.host.pairing != pairing
            || s.host.pairing_locked != locked
            || s.host.paired != paired
            || s.host.auth_mode != state.auth_mode
            || s.host.refresh_policy != state.refresh_policy
            || s.host.paired_devices != state.paired;
        s.host.pairing = pairing;
        s.host.pairing_locked = locked;
        s.host.paired = paired;
        s.host.auth_mode = state.auth_mode;
        s.host.refresh_policy = state.refresh_policy;
        s.host.paired_devices = state.paired.clone();
        changed
    });
}

fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64)
}

impl DesktopGate {
    /// 读出 config.toml 里的身份、配对码、配对过的控制端与双轨安全策略；没有的生成并保存
    pub fn load(hub: StatusHub) -> Arc<Self> {
        let saved = config::host_security();
        let identity = match saved.key {
            Some(k) => Identity::from_private(k),
            None => {
                let id = Identity::generate();
                if let Err(e) = config::save_host_key(id.private()) {
                    warn!(
                        "can't save this computer's identity ({e:#}); controllers will see a new one after a restart"
                    );
                }
                info!(key = %hex(id.public()), "created this computer's end-to-end identity");
                id
            }
        };
        let pairing = Pairing::new(Some(saved.pairing), ConfigStore(hub.clone()));
        pairing.set_fixed_code(
            saved.fixed_code,
            saved.fixed_code_expires_at,
            saved.allow_permanent_fixed_code,
        );
        let state = pairing.state();
        let fixed_status = pairing.fixed_code_status();
        info!(key = %hex(identity.public()), paired = state.paired.len(), "host identity loaded");
        publish_pairing(&hub, &state);
        hub.send_modify(|s| {
            s.host.allow_remote_assist = saved.allow_remote_assist;
            s.host.require_local_confirm = saved.require_local_confirm;
            s.host.fixed_code_status = fixed_status;
            s.host.clipboard_sync = config::settings().clipboard_sync;
        });
        Arc::new(Self {
            identity,
            pairing,
            hub,
            allow_remote_assist: AtomicBool::new(saved.allow_remote_assist),
            require_local_confirm: AtomicBool::new(saved.require_local_confirm),
            allow_permanent_fixed_code: AtomicBool::new(saved.allow_permanent_fixed_code),
            interactive_confirm: AtomicBool::new(false),
            sessions: Mutex::default(),
        })
    }

    pub fn enable_interactive_confirm(&self, enabled: bool) {
        self.interactive_confirm.store(enabled, Ordering::Release);
    }

    pub fn interactive_confirm_enabled(&self) -> bool {
        self.interactive_confirm.load(Ordering::Acquire)
    }

    pub fn require_local_confirm(&self) -> bool {
        self.require_local_confirm.load(Ordering::Acquire)
    }

    pub fn allow_remote_assist(&self) -> bool {
        self.allow_remote_assist.load(Ordering::Acquire)
    }

    pub fn set_allow_remote_assist(&self, on: bool) {
        if let Err(e) = config::save_allow_remote_assist(on) {
            warn!("can't save allow_remote_assist: {e:#}");
        }
        self.allow_remote_assist.store(on, Ordering::Release);
        self.hub
            .send_modify(|s| s.host.allow_remote_assist = on);
        if !on {
            // 关闭总开关时保留还是断开？按照提示“关闭时立即拒绝新入站连接，不暴露可用控制码”，并刷新固定密码/状态
            info!("remote assistance disabled by host switch");
        }
    }

    pub fn set_require_local_confirm(&self, on: bool) {
        if let Err(e) = config::save_require_local_confirm(on) {
            warn!("can't save require_local_confirm: {e:#}");
        }
        self.require_local_confirm.store(on, Ordering::Release);
        self.hub
            .send_modify(|s| s.host.require_local_confirm = on);
    }

    pub fn set_auth_mode(&self, mode: AuthMode) {
        self.pairing.set_auth_mode(mode);
        self.sync_status();
    }

    pub fn set_refresh_policy(&self, policy: RefreshPolicy) {
        self.pairing.set_refresh_policy(policy);
        self.sync_status();
    }

    pub fn set_fixed_code(&self, code: Option<String>, allow_permanent: Option<bool>) -> Result<(), String> {
        let perm = allow_permanent.unwrap_or_else(|| self.allow_permanent_fixed_code.load(Ordering::Acquire));
        if allow_permanent.is_some() {
            if let Err(e) = config::save_allow_permanent_fixed_code(perm) {
                warn!("can't save allow_permanent_fixed_code: {e:#}");
            }
            self.allow_permanent_fixed_code.store(perm, Ordering::Release);
        }
        let cleaned = match code.as_deref().map(str::trim) {
            None | Some("") => None,
            Some(raw) => {
                airhand_proto::validate_fixed_code(raw).map_err(|e| e.to_string())?;
                Some(raw.to_string())
            }
        };
        let expires_at = cleaned.as_ref().and_then(|_| {
            if perm {
                None
            } else {
                Some(now_ms() + FIXED_CODE_TTL_MS)
            }
        });
        config::save_fixed_code(cleaned.as_deref(), expires_at)
            .map_err(|e| format!("failed to persist fixed code: {e:#}"))?;
        self.pairing.set_fixed_code(cleaned, expires_at, perm);
        self.sync_status();
        Ok(())
    }

    /// 刷新状态（供定时检查固定码过期 / 定时轮换临时码使用）。
    pub fn sync_status(&self) {
        self.pairing.refresh_if_due();
        let st = self.pairing.state();
        let fixed = self.pairing.fixed_code_status();
        publish_pairing(&self.hub, &st);
        self.hub.send_if_modified(|s| {
            let changed = s.host.fixed_code_status != fixed;
            s.host.fixed_code_status = fixed;
            changed
        });
    }

    /// 本机用户换一个配对码（托盘菜单/控制台）：暂停的配对也随之恢复，旧码立即作废。
    pub fn new_pairing_code(&self) {
        self.pairing.new_code();
        self.sync_status();
    }

    /// 忘掉所有配对过的控制端（托盘菜单）：它们下次要重新输入配对码
    pub fn forget_paired(&self) {
        self.pairing.forget();
        let sessions: Vec<_> = self.sessions.lock().unwrap().values().map(|e| e.tx.clone()).collect();
        for tx in sessions {
            let _ = tx.send(HostSessionAction::Disconnect(ByeReason::Revoked));
        }
        self.sync_status();
    }

    /// 单设备撤销：立即踢出所有使用该公钥的活跃会话并从 `[[paired]]` 移除。
    pub fn revoke_paired(&self, key: &str) -> bool {
        let target = key.trim().to_ascii_lowercase();
        let removed = self.pairing.revoke(&target);
        let txs: Vec<_> = self
            .sessions
            .lock()
            .unwrap()
            .values()
            .filter(|e| e.key_hex == target)
            .map(|e| e.tx.clone())
            .collect();
        for tx in txs {
            let _ = tx.send(HostSessionAction::Disconnect(ByeReason::Revoked));
        }
        if removed {
            self.sync_status();
        }
        removed
    }

    /// 查询/更新已配对设备备注、收藏、权限；若该设备有活跃会话则立即同步下发权限。
    pub fn update_paired(
        &self,
        key: &str,
        note: Option<String>,
        starred: Option<bool>,
        permissions: Option<SessionPermissions>,
    ) -> bool {
        let target = key.trim().to_ascii_lowercase();
        let ok = self
            .pairing
            .update_paired(&target, note, starred, permissions);
        if ok && let Some(perms) = permissions {
            let txs: Vec<_> = self
                .sessions
                .lock()
                .unwrap()
                .values()
                .filter(|e| e.key_hex == target)
                .map(|e| e.tx.clone())
                .collect();
            for tx in txs {
                let _ = tx.send(HostSessionAction::GrantPermissions(perms));
            }
        }
        if ok {
            self.sync_status();
        }
        ok
    }

    pub fn paired_devices(&self) -> Vec<Paired> {
        self.pairing.state().paired
    }

    /// 更换控制码：配对码也换一个，配对过的控制端全部忘掉
    pub fn reset(&self) {
        self.pairing.reset();
        self.sync_status();
    }

    /// 注册活跃会话控制通道。
    pub fn register_session(
        &self,
        session_id: u64,
        key_hex: String,
        tx: mpsc::UnboundedSender<HostSessionAction>,
    ) {
        self.sessions
            .lock()
            .unwrap()
            .insert(session_id, SessionEntry { key_hex, tx });
    }

    /// 注销会话控制通道，并在需要时按 `RefreshPolicy::AfterSession` 自动轮换轨道 A 控制码。
    pub fn unregister_session(&self, session_id: u64) {
        self.sessions.lock().unwrap().remove(&session_id);
        self.pairing.on_session_ended();
        self.sync_status();
    }

    pub fn grant_session_permissions(&self, session_id: u64, permissions: SessionPermissions) -> bool {
        if let Some(entry) = self.sessions.lock().unwrap().get(&session_id) {
            return entry
                .tx
                .send(HostSessionAction::GrantPermissions(permissions))
                .is_ok();
        }
        false
    }

    pub fn respond_approval(&self, session_id: u64, decision: SessionDecision) -> bool {
        if let Some(entry) = self.sessions.lock().unwrap().get(&session_id) {
            return entry
                .tx
                .send(HostSessionAction::RespondApproval(decision))
                .is_ok();
        }
        false
    }

    pub fn disconnect_session(&self, session_id: u64, reason: ByeReason) -> bool {
        if let Some(entry) = self.sessions.lock().unwrap().get(&session_id) {
            return entry.tx.send(HostSessionAction::Disconnect(reason)).is_ok();
        }
        false
    }

    /// 会话已经通过认证并开始：只显示加密握手中确认过的名称。服务器的 Incoming 不发布到列表。
    pub fn admitted(
        &self,
        session_id: u64,
        ip: std::net::IpAddr,
        a: &Admitted,
        pending_approval: bool,
        permissions: SessionPermissions,
    ) {
        let key_hex = hex(&a.key);
        self.hub.send_modify(|s| {
            s.host.controllers.retain(|c| c.session_id != session_id);
            s.host.controllers.push(crate::status::Controller {
                session_id,
                peer: airhand_proto::signal::Peer {
                    name: a.name.clone(),
                    ip,
                },
                safety: Some(a.safety.clone()),
                key: key_hex,
                mode: a.mode,
                permissions,
                pending_approval,
                upgrade_requested: false,
            });
        });
        self.sync_status();
    }

    pub fn update_session_state(
        &self,
        session_id: u64,
        permissions: Option<SessionPermissions>,
        pending_approval: Option<bool>,
        upgrade_requested: Option<bool>,
    ) {
        self.hub.send_modify(|s| {
            if let Some(c) = s.host.controllers.iter_mut().find(|c| c.session_id == session_id) {
                if let Some(p) = permissions {
                    c.permissions = p;
                    if !p.control {
                        c.mode = SessionMode::Watch;
                    } else {
                        c.mode = SessionMode::Control;
                    }
                }
                if let Some(pa) = pending_approval {
                    c.pending_approval = pa;
                }
                if let Some(ur) = upgrade_requested {
                    c.upgrade_requested = ur;
                }
            }
        });
    }
}

impl Gate for DesktopGate {
    fn identity(&self) -> Identity {
        self.identity.clone()
    }

    fn remote_assist_allowed(&self) -> bool {
        self.allow_remote_assist.load(Ordering::Acquire)
    }

    fn begin_pairing(&self) -> Option<Box<dyn PairingAttempt + '_>> {
        self.pairing.begin()
    }

    fn is_known(&self, key: &PublicKey) -> bool {
        self.pairing.is_known(key)
    }

    fn permissions_for(&self, key: &PublicKey) -> SessionPermissions {
        self.pairing.permissions_for(key)
    }

    fn record_connected(&self, key: &PublicKey) {
        self.pairing.record_connected(key);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use airhand_link::host::pairing::MAX_FAILURES;

    /// 名额被占满时，真的握手也被拒绝，控制端不会出现在托盘的列表里；名额放掉之后暂停配对，托盘里看得到
    #[tokio::test]
    async fn reserved_pairing_budget_rejects_a_real_handshake_without_publishing_a_controller() {
        use airhand_link::secure::{
            InitiatorParams, ResponderParams, controller_intro, initiate, respond,
        };
        let hub = crate::status::new_hub();
        let gate = DesktopGate::load(hub.clone());
        let reserved: Vec<_> = (0..MAX_FAILURES)
            .map(|_| gate.begin_pairing().unwrap())
            .collect();
        let code = reserved[0].code().to_string();
        assert_eq!(hub.borrow().host.pairing.as_deref(), Some(code.as_str()));
        let me = Identity::generate();
        let intro = controller_intro(
            "unverified",
            "test",
            Default::default(),
            false,
            Vec::new(),
            false,
            SessionMode::Control,
        );
        let (a, b) = tokio::io::duplex(65536);
        let (mut ar, mut aw) = tokio::io::split(a);
        let (br, mut bw) = tokio::io::split(b);
        let (initiator, init) = initiate(InitiatorParams {
            code: 123456,
            me: &me,
            host_key: None,
            pairing: Some(&code),
            intro: &intro,
        })
        .unwrap();
        let (controller, host) = tokio::join!(
            initiator.finish(&mut ar, &mut aw),
            respond(
                &init,
                &mut bw,
                async { Ok(br) },
                ResponderParams {
                    code: 123456,
                    gate: &*gate
                }
            ),
        );
        let error = controller
            .err()
            .expect("a sixth concurrent attempt must be refused");
        assert_eq!(
            error.downcast_ref::<airhand_link::Problem>(),
            Some(&airhand_link::Problem::PairingUnavailable)
        );
        assert!(host.is_err());
        assert!(hub.borrow().host.controllers.is_empty());
        drop(reserved);
        assert!(hub.borrow().host.pairing_locked);
        gate.new_pairing_code();
        assert!(!hub.borrow().host.pairing_locked);
        assert_ne!(hub.borrow().host.pairing.as_deref(), Some(code.as_str()));
    }

    /// 托盘里的配对过几个跟着变；更换控制码时全部忘掉
    #[test]
    fn the_tray_follows_the_pairing_state() {
        let hub = crate::status::new_hub();
        let gate = DesktopGate::load(hub.clone());
        let key = *Identity::generate().public();
        assert!(gate.begin_pairing().unwrap().complete(key, "PC"));
        assert!(gate.is_known(&key));
        assert_eq!(hub.borrow().host.paired, 1);
        gate.reset();
        assert!(!gate.is_known(&key));
        assert_eq!(hub.borrow().host.paired, 0);
    }

    #[test]
    fn master_switch_permissions_and_single_revoke() {
        let hub = crate::status::new_hub();
        let gate = DesktopGate::load(hub.clone());
        let key = *Identity::generate().public();
        let key_hex = hex(&key);
        assert!(gate.begin_pairing().unwrap().complete(key, "Controller"));

        let (tx, mut rx) = mpsc::unbounded_channel();
        gate.register_session(99, key_hex.clone(), tx);

        // 更新单设备权限（含 admin_uac）应同步触发在途会话 GrantPermissions
        let mut perms = SessionPermissions::standard_control();
        perms.admin_uac = true;
        assert!(gate.update_paired(&key_hex, Some("Ops".into()), Some(true), Some(perms)));
        assert!(matches!(
            rx.try_recv().unwrap(),
            HostSessionAction::GrantPermissions(p) if p.admin_uac
        ));

        // 单设备撤销应立即下发 Disconnect(Revoked) 并移除已配对条目
        assert!(gate.revoke_paired(&key_hex));
        assert!(!gate.is_known(&key));
        assert!(matches!(
            rx.try_recv().unwrap(),
            HostSessionAction::Disconnect(ByeReason::Revoked)
        ));

        // 关闭总开关后立即拒绝入站许可
        gate.set_allow_remote_assist(false);
        assert!(!gate.remote_assist_allowed());
        assert!(!hub.borrow().host.allow_remote_assist);
    }
}
