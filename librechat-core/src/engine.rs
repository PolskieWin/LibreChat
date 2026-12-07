use std::path::{Path, PathBuf};
use std::sync::Arc;

use base64::{
    engine::general_purpose::{STANDARD as B64, URL_SAFE_NO_PAD as B64_URL},
    Engine as _,
};
use parking_lot::RwLock;
use serde::{Deserialize, Serialize};
use tokio::runtime::{Builder as RuntimeBuilder, Runtime};
use uuid::Uuid;

use crate::crypto::{current_platform_tag, now_ms, SovereignIdentity};
use crate::error::{LibreChatError, Result};
use crate::network::{
    hex_to_array32, normalize_presence_status, EventCallback, FileOfferPayload, P2pNode,
    PeerTicket, ReactionPayload, ScreenFrameCallback,
};
use crate::storage::{
    canonical_dm_id, BlockedPeerRecord, ConversationSummary, LocalProfile, MessageRecord,
    PeerRecord, ServerRecord, Storage, WrappedStats,
};
use crate::transfer::prepare_outgoing_file;
use crate::voice::{CallStateSnapshot, VoiceEngine};
use crate::wire::{encode_wire_frame, EphemeralDatagram, WireFrame};

const GROUP_INVITE_PREFIX: &str = "LCGRP1:";
const SERVER_INVITE_PREFIX: &str = "LCSRV1:";
const INVITE_WEB_BASE: &str = "https://polskiewin.github.io/librecord/invite";
const INVITE_SCHEME_PREFIX: &str = "librecord://invite";

fn default_hide_ip() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AuthBootState {
    pub has_identity: bool,
    pub profile: Option<LocalProfile>,
    pub endpoint_ticket: String,
    #[serde(default = "default_hide_ip")]
    pub hide_ip: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SignupResult {
    pub profile: LocalProfile,
    pub recovery_phrase: String,
    pub armored_backup: String,
    pub endpoint_ticket: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct GroupInviteCode {
    conversation_id: String,
    title: String,
    topic: String,
    creator_ticket: PeerTicket,
    member_node_ids: Vec<String>,
    created_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeepLinkInvitePayload {
    pub v: u8,
    pub kind: String,
    pub node_id: String,
    #[serde(default)]
    pub x25519_pub: String,
    #[serde(default)]
    pub relay_url: String,
    #[serde(default)]
    pub server_id: String,
    #[serde(default)]
    pub server_name: String,
    #[serde(default)]
    pub server_tag: String,
    #[serde(default)]
    pub tag_icon: String,
    #[serde(default)]
    pub invite_token: String,
    #[serde(default)]
    pub vanity_slug: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub display_name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DeepLinkInvitePreview {
    pub kind: String,
    pub node_id: String,
    pub server_id: String,
    pub title: String,
    pub subtitle: String,
    pub server_tag: String,
    pub tag_icon: String,
    pub vanity_slug: String,
    pub raw_input: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct InviteAcceptResult {
    pub kind: String,
    pub peer: Option<PeerRecord>,
    pub server: Option<ServerRecord>,
    pub conversation: Option<ConversationSummary>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChannelCreateSpec {
    pub name: String,
    #[serde(default)]
    pub topic: String,
    #[serde(default = "default_server_text_kind")]
    pub kind: String,
}

fn default_server_text_kind() -> String {
    "server_text".to_string()
}

pub struct LibreChatEngine {
    data_dir: PathBuf,
    storage: Storage,
    runtime: Runtime,
    voice: Arc<VoiceEngine>,
    events: EventCallback,
    screen_frame_cb: RwLock<Option<ScreenFrameCallback>>,
    identity: RwLock<Option<Arc<SovereignIdentity>>>,
    p2p: RwLock<Option<Arc<P2pNode>>>,
}

impl LibreChatEngine {
    pub fn initialize<P: AsRef<Path>>(data_dir: P, events: EventCallback) -> Result<Self> {
        let dir = data_dir.as_ref().to_path_buf();
        std::fs::create_dir_all(&dir)?;
        std::fs::create_dir_all(dir.join("media"))?;
        crate::diag_log::init_from_data_dir(&dir);

        let storage = Storage::open(dir.join("librechat.db")).map_err(|e| {
            crate::diag_log::error("storage", &format!("SQLite open failed: {e}"));
            e
        })?;
        let runtime = RuntimeBuilder::new_multi_thread()
            .worker_threads(3)
            .enable_all()
            .build()
            .map_err(|e| LibreChatError::Network(format!("tokio runtime failed: {e}")))?;

        Ok(Self {
            data_dir: dir,
            storage,
            runtime,
            voice: Arc::new(VoiceEngine::new()),
            events,
            screen_frame_cb: RwLock::new(None),
            identity: RwLock::new(None),
            p2p: RwLock::new(None),
        })
    }

    pub fn set_screen_frame_callback(&self, cb: ScreenFrameCallback) {
        *self.screen_frame_cb.write() = Some(Arc::clone(&cb));
        if let Some(p2p) = self.p2p.read().clone() {
            p2p.set_screen_frame_callback(cb);
        }
    }

    pub fn get_boot_state(&self) -> Result<AuthBootState> {
        let has_identity = self.storage.has_identity()?;
        let profile = self.storage.get_local_profile()?;
        let endpoint_ticket = self.get_my_endpoint_ticket().unwrap_or_default();
        let hide_ip = self.storage.get_hide_ip()?;
        Ok(AuthBootState {
            has_identity,
            profile,
            endpoint_ticket,
            hide_ip,
        })
    }

    pub fn get_hide_ip(&self) -> Result<bool> {
        self.storage.get_hide_ip()
    }

    pub fn set_hide_ip(&self, enabled: bool) -> Result<AuthBootState> {
        self.storage.set_hide_ip(enabled)?;
        let maybe_identity = self.identity.read().clone();
        if let Some(identity) = maybe_identity {
            self.start_p2p(identity)?;
        }
        self.get_boot_state()
    }

    pub fn sign_up(
        &self,
        username: &str,
        display_name: &str,
        passphrase: &str,
        pronouns: &str,
        bio: &str,
    ) -> Result<SignupResult> {
        let uname = normalize_username(username)?;
        let dname = if display_name.trim().is_empty() {
            uname.clone()
        } else {
            display_name.trim().to_string()
        };

        let identity = Arc::new(SovereignIdentity::generate()?);
        let encrypted_blob = identity.encrypt_seed_with_passphrase(passphrase)?;
        let recovery_phrase = identity.to_recovery_phrase()?.to_string();
        let armored_backup = identity.export_armored_backup(passphrase)?;

        let ts = now_ms();
        let member_number = self.storage.allocate_next_member_number()?;
        let profile = LocalProfile {
            node_id: identity.node_id_hex(),
            x25519_pub: hex::encode(identity.x25519_public()),
            member_number,
            username: uname,
            display_name: dname,
            pronouns: pronouns.trim().to_string(),
            bio: bio.trim().to_string(),
            accent_color: String::new(),
            platform: current_platform_tag().to_string(),
            presence_status: "online".to_string(),
            custom_status: String::new(),
            active_game: String::new(),
            badges: Vec::new(),
            show_hours_badge: true,
            active_hours_tenths: 0,
            game_playtime_tag: String::new(),
            active_server_id: String::new(),
            server_tag: String::new(),
            server_tag_icon: String::new(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: ts,
            updated_at_ms: ts,
        };
        self.storage.save_identity(&profile, &encrypted_blob)?;
        self.start_p2p(Arc::clone(&identity))?;

        let endpoint_ticket = self.get_my_endpoint_ticket().unwrap_or_default();
        Ok(SignupResult {
            profile,
            recovery_phrase,
            armored_backup,
            endpoint_ticket,
        })
    }

    pub fn login_unlock(&self, passphrase: &str) -> Result<AuthBootState> {
        let (profile, blob) = self.storage.load_encrypted_secret_blob()?;
        let identity = Arc::new(SovereignIdentity::decrypt_seed_with_passphrase(
            &blob,
            passphrase,
        )?);
        self.start_p2p(Arc::clone(&identity))?;
        let endpoint_ticket = self.get_my_endpoint_ticket().unwrap_or_default();
        let hide_ip = self.storage.get_hide_ip()?;
        Ok(AuthBootState {
            has_identity: true,
            profile: Some(profile),
            endpoint_ticket,
            hide_ip,
        })
    }

    pub fn import_recovery_phrase(
        &self,
        phrase: &str,
        username: &str,
        display_name: &str,
        new_passphrase: &str,
    ) -> Result<AuthBootState> {
        let identity = Arc::new(SovereignIdentity::from_recovery_phrase(phrase)?);
        self.finish_identity_import(identity, username, display_name, new_passphrase)
    }

    pub fn import_armored_backup(
        &self,
        armored: &str,
        backup_passphrase: &str,
        local_passphrase: &str,
        username: &str,
        display_name: &str,
    ) -> Result<AuthBootState> {
        let identity = Arc::new(SovereignIdentity::import_armored_backup(
            armored,
            backup_passphrase,
        )?);
        self.finish_identity_import(identity, username, display_name, local_passphrase)
    }

    fn finish_identity_import(
        &self,
        identity: Arc<SovereignIdentity>,
        username: &str,
        display_name: &str,
        local_passphrase: &str,
    ) -> Result<AuthBootState> {
        let uname = normalize_username(username)?;
        let dname = if display_name.trim().is_empty() {
            uname.clone()
        } else {
            display_name.trim().to_string()
        };
        let encrypted_blob = identity.encrypt_seed_with_passphrase(local_passphrase)?;
        let ts = now_ms();
        let member_number = self.storage.allocate_next_member_number()?;
        let profile = LocalProfile {
            node_id: identity.node_id_hex(),
            x25519_pub: hex::encode(identity.x25519_public()),
            member_number,
            username: uname,
            display_name: dname,
            pronouns: String::new(),
            bio: String::new(),
            accent_color: String::new(),
            platform: current_platform_tag().to_string(),
            presence_status: "online".to_string(),
            custom_status: String::new(),
            active_game: String::new(),
            badges: Vec::new(),
            show_hours_badge: true,
            active_hours_tenths: 0,
            game_playtime_tag: String::new(),
            active_server_id: String::new(),
            server_tag: String::new(),
            server_tag_icon: String::new(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: ts,
            updated_at_ms: ts,
        };
        self.storage.save_identity(&profile, &encrypted_blob)?;
        self.start_p2p(Arc::clone(&identity))?;
        let endpoint_ticket = self.get_my_endpoint_ticket().unwrap_or_default();
        let hide_ip = self.storage.get_hide_ip()?;
        Ok(AuthBootState {
            has_identity: true,
            profile: Some(profile),
            endpoint_ticket,
            hide_ip,
        })
    }

    pub fn export_backup(&self, passphrase: &str) -> Result<SignupResult> {
        let id = self.require_identity()?;
        let profile = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;
        let recovery_phrase = id.to_recovery_phrase()?.to_string();
        let armored_backup = id.export_armored_backup(passphrase)?;
        let endpoint_ticket = self.get_my_endpoint_ticket().unwrap_or_default();
        Ok(SignupResult {
            profile,
            recovery_phrase,
            armored_backup,
            endpoint_ticket,
        })
    }

    #[allow(clippy::too_many_arguments)]
    pub fn update_profile(
        &self,
        display_name: &str,
        pronouns: &str,
        bio: &str,
        accent_color: &str,
        badges: Vec<String>,
        show_hours_badge: bool,
        game_playtime_tag: &str,
        active_server_id: &str,
        avatar_path: &str,
        banner_path: &str,
    ) -> Result<LocalProfile> {
        let id = self.require_identity()?;
        let dname = display_name.trim();
        if dname.is_empty() {
            return Err(LibreChatError::InvalidInput(
                "display name cannot be empty".into(),
            ));
        }
        let clean_accent = normalize_accent_color(accent_color);
        let clean_badges: Vec<String> = badges
            .into_iter()
            .map(|b| b.trim().to_lowercase())
            .filter(|b| !b.is_empty() && b.len() <= 24)
            .take(8)
            .collect();
        let clean_playtime: String = game_playtime_tag.trim().chars().take(40).collect();

        let my_id = id.node_id_hex();
        let clean_srv_id = active_server_id.trim();
        let (resolved_srv_id, resolved_tag, resolved_icon) = if clean_srv_id.is_empty() {
            (String::new(), String::new(), String::new())
        } else if let Some(srv) = self.storage.get_server(clean_srv_id, &my_id)? {
            (srv.id, srv.server_tag, srv.tag_icon)
        } else {
            (String::new(), String::new(), String::new())
        };

        let ts = now_ms();
        self.storage.update_local_profile(
            dname,
            pronouns.trim(),
            bio.trim(),
            &clean_accent,
            &clean_badges,
            show_hours_badge,
            &clean_playtime,
            &resolved_srv_id,
            &resolved_tag,
            &resolved_icon,
            avatar_path.trim(),
            banner_path.trim(),
            ts,
        )?;
        let updated = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;
        if let Some(p2p) = self.p2p.read().clone() {
            self.runtime.spawn(async move {
                p2p.broadcast_profile().await;
            });
        }
        Ok(updated)
    }

    pub fn set_presence_status(
        &self,
        status: &str,
        custom_status: &str,
        active_game: &str,
    ) -> Result<LocalProfile> {
        let _ = self.require_identity()?;
        let normalized = normalize_presence_status(status);
        let clean_custom: String = custom_status.trim().chars().take(64).collect();
        let clean_game: String = active_game.trim().chars().take(64).collect();
        self.storage.update_local_presence(
            normalized,
            &clean_custom,
            &clean_game,
            current_platform_tag(),
            now_ms(),
        )?;
        let updated = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;
        if let Some(p2p) = self.p2p.read().clone() {
            self.runtime.spawn(async move {
                p2p.broadcast_presence_now().await;
            });
        }
        Ok(updated)
    }

    pub fn record_activity_pulse(&self, delta_seconds: u64) -> Result<u64> {
        self.storage
            .record_app_active_seconds(delta_seconds.min(300), now_ms())
    }

    pub fn get_wrapped_stats(&self) -> Result<WrappedStats> {
        let my_id = if let Some(id) = self.identity.read().as_ref() {
            id.node_id_hex()
        } else if let Some(prof) = self.storage.get_local_profile()? {
            prof.node_id
        } else {
            return Err(LibreChatError::NotFound("local profile missing".into()));
        };
        self.storage.get_wrapped_stats(&my_id)
    }

    pub fn delete_own_message(
        &self,
        conversation_id: &str,
        message_id: &str,
        delete_attachment: bool,
    ) -> Result<bool> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let my_id = id.node_id_hex();

        let (owner_id, db_conv_id, kind, _) = self
            .storage
            .get_message_owner_info(message_id)?
            .ok_or_else(|| LibreChatError::NotFound("message not found".into()))?;

        if owner_id != my_id {
            return Err(LibreChatError::Auth(
                "cannot delete another user's message".into(),
            ));
        }
        if kind == "call_log" {
            return Err(LibreChatError::InvalidInput(
                "voice call logs cannot be deleted".into(),
            ));
        }

        let ts = now_ms();
        if let Some(local_path) =
            self.storage
                .wipe_deleted_message(message_id, delete_attachment, ts)?
        {
            let _ = std::fs::remove_file(&local_path);
            let _ = std::fs::remove_file(format!("{local_path}.part"));
        }

        let signed = id.sign_delete_message(
            message_id.to_string(),
            db_conv_id.clone(),
            delete_attachment,
            ts,
        );
        let frame = WireFrame::DeleteMessage(signed);
        let encoded = encode_wire_frame(&frame)?;

        let members = self.storage.list_conversation_members(conversation_id)?;
        for member in members {
            if member == my_id || p2p.is_blocked(&member) {
                continue;
            }
            let p2p_clone = Arc::clone(&p2p);
            let storage_clone = self.storage.clone();
            let frame_clone = frame.clone();
            let encoded_clone = encoded.clone();
            let msg_id_owned = message_id.to_string();
            self.runtime.spawn(async move {
                if p2p_clone.send_wire_to_peer(&member, &frame_clone).await.is_err() {
                    let _ = storage_clone.queue_outbound_tombstone(
                        &member,
                        &msg_id_owned,
                        &encoded_clone,
                        ts,
                    );
                }
            });
        }

        Ok(true)
    }

    pub fn block_peer(&self, peer_node_id: &str, reason: &str) -> Result<bool> {
        let id = self.require_identity()?;
        if peer_node_id == id.node_id_hex() {
            return Err(LibreChatError::InvalidInput("cannot block yourself".into()));
        }
        self.storage.block_peer(peer_node_id, reason.trim(), now_ms())?;
        if let Some(p2p) = self.p2p.read().clone() {
            p2p.refresh_blocked_cache();
        }
        Ok(true)
    }

    pub fn unblock_peer(&self, peer_node_id: &str) -> Result<bool> {
        let _ = self.require_identity()?;
        self.storage.unblock_peer(peer_node_id)?;
        if let Some(p2p) = self.p2p.read().clone() {
            p2p.refresh_blocked_cache();
        }
        Ok(true)
    }

    pub fn list_blocked_peers(&self) -> Result<Vec<BlockedPeerRecord>> {
        self.storage.list_blocked_peers()
    }

    pub fn send_friend_request(&self, peer_node_id: &str) -> Result<PeerRecord> {
        self.dispatch_friend_action(peer_node_id, "request")
    }

    pub fn respond_friend_request(&self, peer_node_id: &str, accept: bool) -> Result<PeerRecord> {
        self.dispatch_friend_action(peer_node_id, if accept { "accept" } else { "decline" })
    }

    pub fn remove_friend(&self, peer_node_id: &str) -> Result<PeerRecord> {
        self.dispatch_friend_action(peer_node_id, "remove")
    }

    fn dispatch_friend_action(&self, peer_node_id: &str, action: &str) -> Result<PeerRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let target_id = peer_node_id.trim();
        if target_id == id.node_id_hex() {
            return Err(LibreChatError::InvalidInput("cannot friend yourself".into()));
        }
        let peer = self
            .storage
            .get_peer(target_id)?
            .ok_or_else(|| LibreChatError::NotFound("peer not found — pair ticket first".into()))?;
        let target_arr = hex_to_array32(target_id)?;
        let my_profile = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;

        let next_local_status = match action {
            "request" => {
                if peer.friend_status == "incoming_pending" || peer.friend_status == "friends" {
                    "friends"
                } else {
                    "outgoing_pending"
                }
            }
            "accept" => "friends",
            "decline" | "remove" => "none",
            other => {
                return Err(LibreChatError::InvalidInput(format!(
                    "unsupported friend action: {other}"
                )));
            }
        };
        let wire_action = if action == "request" && next_local_status == "friends" {
            "accept"
        } else {
            action
        };

        let ts = now_ms();
        self.storage
            .update_peer_friend_status(target_id, next_local_status)?;

        let signed = id.sign_friend_action(
            my_profile.username,
            my_profile.display_name,
            target_arr,
            wire_action.to_string(),
            ts,
        );
        let frame = WireFrame::FriendAction(signed);
        let encoded = encode_wire_frame(&frame)?;
        let msg_key = format!("friend:{target_id}");
        let p2p_clone = Arc::clone(&p2p);
        let storage_clone = self.storage.clone();
        let target_owned = target_id.to_string();
        self.runtime.spawn(async move {
            if p2p_clone.send_wire_to_peer(&target_owned, &frame).await.is_err() {
                let _ = storage_clone.queue_outbound_frame(
                    &target_owned,
                    &msg_key,
                    "",
                    false,
                    &encoded,
                    ts,
                );
            }
        });

        self.storage
            .get_peer(target_id)?
            .ok_or_else(|| LibreChatError::NotFound("peer missing after update".into()))
    }

    pub fn get_my_endpoint_ticket(&self) -> Result<String> {
        let Some(p2p) = self.p2p.read().clone() else {
            return Ok(String::new());
        };
        let Some(profile) = self.storage.get_local_profile()? else {
            return Ok(String::new());
        };
        p2p.build_my_ticket(&profile)
    }

    pub fn connect_peer_ticket(&self, ticket: &str) -> Result<PeerRecord> {
        let p2p = self.require_p2p()?;
        self.runtime.block_on(p2p.connect_ticket(ticket))
    }

    pub fn list_peers(&self) -> Result<Vec<PeerRecord>> {
        let mut peers = self.storage.list_peers()?;
        if let Some(p2p) = self.p2p.read().clone() {
            for p in &mut peers {
                p.is_online = p2p.is_peer_online(&p.node_id);
            }
        }
        Ok(peers)
    }

    pub fn list_conversations(&self) -> Result<Vec<ConversationSummary>> {
        self.storage.list_conversations()
    }

    pub fn open_or_create_dm(&self, peer_node_id: &str) -> Result<ConversationSummary> {
        let id = self.require_identity()?;
        let peer = self
            .storage
            .get_peer(peer_node_id)?
            .ok_or_else(|| LibreChatError::NotFound("peer not found".into()))?;
        let conv_id = self.storage.ensure_dm_conversation(
            &id.node_id_hex(),
            peer_node_id,
            &peer.display_name,
            now_ms(),
        )?;
        self.storage
            .list_conversations()?
            .into_iter()
            .find(|c| c.id == conv_id)
            .ok_or_else(|| LibreChatError::NotFound("dm conversation missing".into()))
    }

    pub fn create_group(
        &self,
        title: &str,
        topic: &str,
        member_node_ids: Vec<String>,
    ) -> Result<ConversationSummary> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let clean_title = title.trim();
        if clean_title.is_empty() {
            return Err(LibreChatError::InvalidInput(
                "group title cannot be empty".into(),
            ));
        }

        let my_id = id.node_id_hex();
        let mut members = vec![my_id.clone()];
        for m in member_node_ids {
            if !m.is_empty() && !members.contains(&m) {
                members.push(m);
            }
        }
        let conv_id = format!("grp:{}", Uuid::new_v4());
        let ts = now_ms();

        let my_ticket_str = self.get_my_endpoint_ticket()?;
        let creator_ticket = P2pNode::parse_ticket(&my_ticket_str)?;
        let invite_obj = GroupInviteCode {
            conversation_id: conv_id.clone(),
            title: clean_title.to_string(),
            topic: topic.trim().to_string(),
            creator_ticket,
            member_node_ids: members.clone(),
            created_at_ms: ts,
        };
        let invite_code = format!(
            "{GROUP_INVITE_PREFIX}{}",
            B64.encode(serde_json::to_vec(&invite_obj)?)
        );

        self.storage.create_group_conversation(
            &conv_id,
            clean_title,
            topic.trim(),
            &my_id,
            &invite_code,
            &members,
            ts,
        )?;

        let mut member_bytes = Vec::with_capacity(members.len());
        for m in &members {
            if let Ok(arr) = hex_to_array32(m) {
                member_bytes.push(arr);
            }
        }

        let mut sender_key = [0u8; 32];
        getrandom::fill(&mut sender_key)
            .map_err(|e| LibreChatError::Crypto(format!("sender key rng failed: {e}")))?;

        for m in &members {
            if m == &my_id {
                continue;
            }
            if let Ok(Some(peer)) = self.storage.get_peer(m) {
                if let Ok(x_pub) = hex_to_array32(&peer.x25519_pub) {
                    if let Ok(inv) = id.seal_group_invite(
                        &x_pub,
                        conv_id.clone(),
                        clean_title.to_string(),
                        topic.trim().to_string(),
                        member_bytes.clone(),
                        &sender_key,
                        ts,
                    ) {
                        let p2p_clone = Arc::clone(&p2p);
                        let target = m.clone();
                        self.runtime.spawn(async move {
                            let _ = p2p_clone
                                .send_wire_to_peer(&target, &WireFrame::GroupInvite(inv))
                                .await;
                        });
                    }
                }
            }
        }

        self.storage
            .list_conversations()?
            .into_iter()
            .find(|c| c.id == conv_id)
            .ok_or_else(|| LibreChatError::NotFound("created group missing".into()))
    }

    pub fn join_group_by_invite(&self, invite_code: &str) -> Result<ConversationSummary> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let trimmed = invite_code.trim();
        let encoded = trimmed
            .strip_prefix(GROUP_INVITE_PREFIX)
            .ok_or_else(|| LibreChatError::InvalidInput("expected LCGRP1: invite code".into()))?;
        let raw = B64
            .decode(encoded)
            .map_err(|e| LibreChatError::InvalidInput(format!("invalid invite base64: {e}")))?;
        let invite: GroupInviteCode = serde_json::from_slice(&raw)
            .map_err(|e| LibreChatError::InvalidInput(format!("invalid group invite JSON: {e}")))?;

        let creator_ticket_json = serde_json::to_string(&invite.creator_ticket)?;
        let _ = self.runtime.block_on(p2p.connect_ticket(&creator_ticket_json));

        let mut members = invite.member_node_ids.clone();
        let my_id = id.node_id_hex();
        if !members.contains(&my_id) {
            members.push(my_id);
        }
        self.storage.create_group_conversation(
            &invite.conversation_id,
            &invite.title,
            &invite.topic,
            &invite.creator_ticket.node_id,
            trimmed,
            &members,
            invite.created_at_ms,
        )?;

        self.storage
            .list_conversations()?
            .into_iter()
            .find(|c| c.id == invite.conversation_id)
            .ok_or_else(|| LibreChatError::NotFound("joined group missing".into()))
    }

    pub fn list_messages(&self, conversation_id: &str, limit: usize) -> Result<Vec<MessageRecord>> {
        let my_id = self
            .identity
            .read()
            .as_ref()
            .map(|id| id.node_id_hex())
            .unwrap_or_default();
        self.storage
            .list_messages(conversation_id, &my_id, limit as i64)
    }

    pub fn send_message(
        &self,
        conversation_id: &str,
        body: &str,
        reply_to_id: Option<&str>,
    ) -> Result<MessageRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let clean = body.trim();
        if clean.is_empty() {
            return Err(LibreChatError::InvalidInput("empty message".into()));
        }

        let msg_id = Uuid::new_v4().to_string();
        let ts = now_ms();
        let my_id = id.node_id_hex();
        let conv_kind = conversation_kind_for(conversation_id);

        self.storage.insert_message(
            &msg_id,
            conversation_id,
            &my_id,
            reply_to_id,
            clean,
            "text",
            None,
            "sending",
            ts,
            false,
        )?;

        self.fan_out_encrypted_payload(
            &id,
            &p2p,
            conversation_id,
            conv_kind,
            &msg_id,
            reply_to_id.map(str::to_string),
            "text",
            clean.as_bytes().to_vec(),
            ts,
            true,
        )?;

        self.storage
            .list_messages(conversation_id, &my_id, 10)?
            .into_iter()
            .find(|m| m.id == msg_id)
            .ok_or_else(|| LibreChatError::NotFound("sent message missing".into()))
    }

    pub fn send_typing(&self, conversation_id: &str, is_typing: bool) -> Result<()> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let members = self.storage.list_conversation_members(conversation_id)?;
        let my_id = id.node_id_hex();
        let dgram = EphemeralDatagram::Typing {
            conversation_id: conversation_id.to_string(),
            sender_node_id: id.ed25519_public(),
            is_typing,
            sent_at_ms: now_ms(),
        };
        for m in members {
            if m != my_id {
                let p2p_clone = Arc::clone(&p2p);
                let dg = dgram.clone();
                self.runtime.spawn(async move {
                    let _ = p2p_clone.send_typing_to_peer(&m, &dg).await;
                });
            }
        }
        Ok(())
    }

    pub fn mark_conversation_read(&self, conversation_id: &str) -> Result<()> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let Some(last_msg_id) = self.storage.mark_conversation_read(conversation_id)? else {
            return Ok(());
        };
        let members = self.storage.list_conversation_members(conversation_id)?;
        let my_id = id.node_id_hex();
        let receipt = id.sign_read_receipt(conversation_id.to_string(), last_msg_id, now_ms());
        for m in members {
            if m != my_id {
                let p2p_clone = Arc::clone(&p2p);
                let frame = WireFrame::ReadReceipt(receipt.clone());
                self.runtime.spawn(async move {
                    let _ = p2p_clone.send_wire_to_peer(&m, &frame).await;
                });
            }
        }
        Ok(())
    }

    pub fn toggle_reaction(
        &self,
        conversation_id: &str,
        message_id: &str,
        emoji: &str,
    ) -> Result<()> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let ts = now_ms();
        let added = self
            .storage
            .toggle_reaction(message_id, &id.node_id_hex(), emoji, ts)?;
        let conv_kind = conversation_kind_for(conversation_id);
        let payload = serde_json::to_vec(&ReactionPayload {
            message_id: message_id.to_string(),
            emoji: emoji.to_string(),
            added,
        })?;
        let env_id = Uuid::new_v4().to_string();
        self.fan_out_encrypted_payload(
            &id,
            &p2p,
            conversation_id,
            conv_kind,
            &env_id,
            None,
            "reaction",
            payload,
            ts,
            false,
        )?;
        Ok(())
    }

    pub fn send_file(
        &self,
        conversation_id: &str,
        source_path: &str,
        file_name: &str,
        mime_type: &str,
        caption: &str,
    ) -> Result<MessageRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let msg_id = Uuid::new_v4().to_string();
        let transfer_id = Uuid::new_v4().to_string();
        let ts = now_ms();
        let my_id = id.node_id_hex();

        let ft = prepare_outgoing_file(
            &self.storage,
            &transfer_id,
            conversation_id,
            &msg_id,
            source_path,
            file_name,
            mime_type,
        )?;

        let display_body = if caption.trim().is_empty() {
            format!("Sent file: {}", ft.file_name)
        } else {
            caption.trim().to_string()
        };

        self.storage.insert_message(
            &msg_id,
            conversation_id,
            &my_id,
            None,
            &display_body,
            "file",
            Some(&transfer_id),
            "sending",
            ts,
            false,
        )?;

        let offer = FileOfferPayload {
            transfer_id: ft.id,
            file_name: ft.file_name,
            mime_type: ft.mime_type,
            total_bytes: ft.total_bytes,
            chunk_size: ft.chunk_size,
            blake3_root: ft.blake3_hash,
            caption: caption.trim().to_string(),
        };
        let conv_kind = conversation_kind_for(conversation_id);
        self.fan_out_encrypted_payload(
            &id,
            &p2p,
            conversation_id,
            conv_kind,
            &msg_id,
            None,
            "file_offer",
            serde_json::to_vec(&offer)?,
            ts,
            true,
        )?;

        self.storage
            .list_messages(conversation_id, &my_id, 10)?
            .into_iter()
            .find(|m| m.id == msg_id)
            .ok_or_else(|| LibreChatError::NotFound("file message missing".into()))
    }

    pub fn forward_message(
        &self,
        source_message_id: &str,
        target_conversation_id: &str,
    ) -> Result<MessageRecord> {
        let Some((kind, body, media)) = self.storage.get_message_for_forward(source_message_id)?
        else {
            return Err(LibreChatError::NotFound("source message not found".into()));
        };
        if kind == "deleted" || kind == "system" {
            return Err(LibreChatError::InvalidInput(
                "cannot forward deleted or system message".into(),
            ));
        }
        if kind == "file" {
            if let Some((local_path, file_name, mime_type)) = media {
                if Path::new(&local_path).exists() {
                    let default_body = format!("Sent file: {file_name}");
                    let caption = if body == default_body { "" } else { body.as_str() };
                    return self.send_file(
                        target_conversation_id,
                        &local_path,
                        &file_name,
                        &mime_type,
                        caption,
                    );
                }
            }
        }
        self.send_message(target_conversation_id, &body, None)
    }

    pub fn resume_incomplete_transfers(&self) -> Result<()> {
        let p2p = self.require_p2p()?;
        let pending = self.storage.list_incomplete_recv_transfers()?;
        for ft in pending {
            let members = self.storage.list_conversation_members(&ft.conversation_id)?;
            let my_id = self.require_identity()?.node_id_hex();
            if let Some(peer_id) = members.into_iter().find(|m| m != &my_id) {
                let p2p_clone = Arc::clone(&p2p);
                self.runtime.spawn(async move {
                    p2p_clone
                        .pull_transfer_from_peer(
                            peer_id,
                            ft.id,
                            ft.conversation_id,
                            ft.message_id,
                            ft.blake3_hash,
                        )
                        .await;
                });
            }
        }
        Ok(())
    }

    pub fn start_voice_call(&self, conversation_id: &str) -> Result<CallStateSnapshot> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let profile = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;

        let title = self
            .storage
            .list_conversations()?
            .into_iter()
            .find(|c| c.id == conversation_id)
            .map(|c| c.title)
            .unwrap_or_else(|| "Voice Call".to_string());

        let prev = self.voice.snapshot();
        let call_id = if prev.incoming_active
            && prev.conversation_id == conversation_id
            && !prev.call_id.is_empty()
        {
            prev.call_id
        } else {
            Uuid::new_v4().to_string()
        };
        let st = self.voice.start_call(
            call_id.clone(),
            conversation_id.to_string(),
            title,
            id.node_id_hex(),
            profile.display_name,
        )?;
        let _ = self
            .storage
            .record_call_log(&call_id, conversation_id, st.started_at_ms, None, false, 1);

        let p2p_clone = Arc::clone(&p2p);
        self.runtime.spawn(async move {
            p2p_clone.broadcast_call_state().await;
        });
        Ok(st)
    }

    pub fn end_voice_call(&self) -> Result<CallStateSnapshot> {
        let prev = self.voice.snapshot();
        let next = self.voice.stop_call();
        if prev.active {
            let _ = self.storage.record_call_log(
                &prev.call_id,
                &prev.conversation_id,
                prev.started_at_ms,
                Some(now_ms()),
                prev.screen_sharing || prev.remote_screen_active,
                prev.participants.len() as i64,
            );
            if let Some(p2p) = self.p2p.read().clone() {
                let cid = prev.call_id;
                let conv = prev.conversation_id;
                self.runtime.spawn(async move {
                    p2p.send_call_end_sync(&cid, &conv).await;
                });
            }
        }
        Ok(next)
    }

    pub fn set_call_mute_deafen(&self, muted: bool, deafened: bool) -> Result<CallStateSnapshot> {
        let id = self.require_identity()?;
        let st = self.voice.set_mute_deafen(&id.node_id_hex(), muted, deafened);
        if let Some(p2p) = self.p2p.read().clone() {
            self.runtime.spawn(async move {
                p2p.broadcast_call_state().await;
            });
        }
        Ok(st)
    }

    pub fn set_screen_sharing_state(&self, active: bool) -> Result<CallStateSnapshot> {
        let id = self.require_identity()?;
        let st = self
            .voice
            .set_local_screen_sharing(&id.node_id_hex(), active);
        if let Some(p2p) = self.p2p.read().clone() {
            self.runtime.spawn(async move {
                p2p.broadcast_call_state().await;
            });
        }
        Ok(st)
    }

    pub fn send_screen_share_frame(
        &self,
        conversation_id: &str,
        codec: &str,
        width: u32,
        height: u32,
        is_keyframe: bool,
        timestamp_us: i64,
        nal_bytes: Vec<u8>,
    ) -> Result<()> {
        let p2p = self.require_p2p()?;
        p2p.enqueue_screen_frame_sync(
            conversation_id,
            codec.to_string(),
            width,
            height,
            is_keyframe,
            timestamp_us,
            nal_bytes,
        )
    }

    pub fn decline_incoming_call(&self) -> CallStateSnapshot {
        self.voice.decline_incoming_call()
    }

    pub fn get_call_state(&self) -> CallStateSnapshot {
        self.voice.snapshot()
    }

    pub fn push_voice_pcm_frame(&self, pcm: &[i16]) -> f32 {
        self.voice.push_local_pcm_and_encode(pcm)
    }

    pub fn pop_voice_pcm_frame(&self, out_pcm: &mut [i16]) -> usize {
        self.voice.pop_playout_pcm(out_pcm)
    }

    pub fn shutdown(&self) {
        let _ = self.end_voice_call();
        if let Some(p2p) = self.p2p.write().take() {
            p2p.shutdown();
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn fan_out_encrypted_payload(
        &self,
        id: &Arc<SovereignIdentity>,
        p2p: &Arc<P2pNode>,
        conversation_id: &str,
        conv_kind: &str,
        msg_id: &str,
        reply_to_id: Option<String>,
        msg_kind: &str,
        plaintext: Vec<u8>,
        timestamp_ms: i64,
        update_db_status: bool,
    ) -> Result<()> {
        let members = self.storage.list_conversation_members(conversation_id)?;
        let my_id = id.node_id_hex();
        for member in members {
            if member == my_id || p2p.is_blocked(&member) {
                continue;
            }
            let Some(peer) = self.storage.get_peer(&member)? else {
                continue;
            };
            let Ok(x_pub) = hex_to_array32(&peer.x25519_pub) else {
                continue;
            };
            let env = id.seal_pairwise_message(
                &x_pub,
                msg_id.to_string(),
                conversation_id.to_string(),
                conv_kind.to_string(),
                reply_to_id.clone(),
                msg_kind.to_string(),
                &plaintext,
                None,
                timestamp_ms,
            )?;

            let frame = WireFrame::ChatEnvelope(env);
            let encoded = encode_wire_frame(&frame)?;

            let p2p_clone = Arc::clone(p2p);
            let storage_clone = self.storage.clone();
            let events_clone = Arc::clone(&self.events);
            let msg_id_owned = msg_id.to_string();
            let conv_id_owned = conversation_id.to_string();

            self.runtime.spawn(async move {
                let delivered = p2p_clone.send_wire_to_peer(&member, &frame).await.is_ok();
                if !delivered {
                    let _ = storage_clone.queue_outbound_frame(
                        &member,
                        &msg_id_owned,
                        &conv_id_owned,
                        update_db_status,
                        &encoded,
                        timestamp_ms,
                    );
                }
                if update_db_status {
                    let status = if delivered {
                        let _ = storage_clone.update_message_status(&msg_id_owned, "sent");
                        "sent"
                    } else {
                        let _ = storage_clone.mark_message_pending_if_sending(&msg_id_owned);
                        "pending"
                    };
                    let ev = serde_json::json!({
                        "type": "message_updated",
                        "conversation_id": conv_id_owned,
                        "message_id": msg_id_owned,
                        "status": status,
                    });
                    events_clone(ev.to_string());
                }
            });
        }
        Ok(())
    }

    fn start_p2p(&self, identity: Arc<SovereignIdentity>) -> Result<()> {
        *self.identity.write() = Some(Arc::clone(&identity));
        let prev = self.p2p.write().take();
        if let Some(prev) = prev {
            prev.shutdown();
        }
        let media_dir = self.data_dir.join("media");
        let storage = self.storage.clone();
        let voice = Arc::clone(&self.voice);
        let events = Arc::clone(&self.events);
        let screen_cb = self.screen_frame_cb.read().clone();
        let node = self.runtime.block_on(P2pNode::bind(
            identity,
            storage,
            media_dir,
            voice,
            events,
            screen_cb,
        ))?;
        let flush_node = Arc::clone(&node);
        self.runtime.spawn(async move {
            flush_node.flush_all_pending_deliveries().await;
        });
        *self.p2p.write() = Some(node);
        Ok(())
    }

    fn require_identity(&self) -> Result<Arc<SovereignIdentity>> {
        self.identity
            .read()
            .clone()
            .ok_or_else(|| LibreChatError::Auth("identity locked — please sign in first".into()))
    }

    fn require_p2p(&self) -> Result<Arc<P2pNode>> {
        self.p2p
            .read()
            .clone()
            .ok_or_else(|| LibreChatError::Network("p2p endpoint not started".into()))
    }

    #[allow(clippy::too_many_arguments)]
    pub fn create_server(
        &self,
        name: &str,
        description: &str,
        server_tag: &str,
        tag_icon: &str,
        vanity_slug: &str,
        icon_path: &str,
        banner_path: &str,
        extra_channels: Vec<ChannelCreateSpec>,
        member_node_ids: Vec<String>,
    ) -> Result<ServerRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let clean_name = name.trim();
        if clean_name.is_empty() {
            return Err(LibreChatError::InvalidInput(
                "server name cannot be empty".into(),
            ));
        }
        let clean_tag = normalize_server_tag(server_tag)?;
        let clean_icon: String = tag_icon.trim().chars().take(4).collect();
        let clean_slug = normalize_vanity_slug(vanity_slug, clean_name);
        let server_id = format!("srv:{}", Uuid::new_v4());
        let invite_token = Uuid::new_v4().simple().to_string();
        let ts = now_ms();
        let my_id = id.node_id_hex();

        self.storage.upsert_server(
            &server_id,
            clean_name,
            description.trim(),
            &my_id,
            &clean_tag,
            &clean_icon,
            icon_path.trim(),
            banner_path.trim(),
            &invite_token,
            &clean_slug,
            None,
            ts,
            ts,
        )?;

        self.storage
            .upsert_server_member(&server_id, &my_id, "owner", ts)?;
        for m in member_node_ids {
            let trimmed = m.trim();
            if !trimmed.is_empty() && trimmed != my_id {
                self.storage
                    .upsert_server_member(&server_id, trimmed, "member", ts)?;
            }
        }

        let mut channel_specs = vec![
            ChannelCreateSpec {
                name: "general".to_string(),
                topic: "General P2P encrypted chat".to_string(),
                kind: "server_text".to_string(),
            },
            ChannelCreateSpec {
                name: "clips".to_string(),
                topic: "Uncapped media & file drops".to_string(),
                kind: "server_text".to_string(),
            },
            ChannelCreateSpec {
                name: "voice".to_string(),
                topic: "Opus 48kHz voice & screen share".to_string(),
                kind: "server_voice".to_string(),
            },
        ];
        for extra in extra_channels {
            let cname = normalize_channel_name(&extra.name);
            if !cname.is_empty() && !channel_specs.iter().any(|c| c.name == cname) {
                channel_specs.push(ChannelCreateSpec {
                    name: cname,
                    topic: extra.topic.trim().to_string(),
                    kind: if extra.kind == "server_voice" {
                        "server_voice".to_string()
                    } else {
                        "server_text".to_string()
                    },
                });
            }
        }
        for (idx, ch) in channel_specs.iter().enumerate() {
            let ch_id = format!("srvch:{}", Uuid::new_v4());
            self.storage.upsert_server_channel(
                &ch_id,
                &server_id,
                &ch.name,
                &ch.topic,
                &ch.kind,
                idx as i64,
                &my_id,
                ts,
            )?;
        }
        self.storage.sync_server_channel_members(&server_id)?;

        if let Some(manifest) = p2p.build_and_persist_owned_manifest(&server_id) {
            let p2p_clone = Arc::clone(&p2p);
            let sid = server_id.clone();
            self.runtime.spawn(async move {
                p2p_clone
                    .broadcast_server_manifest(&sid, &manifest, None)
                    .await;
            });
        }

        // Automatically equip the tag if the creator doesn't currently have one selected.
        if !clean_tag.is_empty() {
            if let Ok(Some(prof)) = self.storage.get_local_profile() {
                if prof.active_server_id.is_empty() {
                    let _ = self.storage.update_local_profile(
                        &prof.display_name,
                        &prof.pronouns,
                        &prof.bio,
                        &prof.accent_color,
                        &prof.badges,
                        prof.show_hours_badge,
                        &prof.game_playtime_tag,
                        &server_id,
                        &clean_tag,
                        &clean_icon,
                        &prof.avatar_path,
                        &prof.banner_path,
                        ts,
                    );
                }
            }
        }

        let mut srv = self
            .storage
            .get_server(&server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("created server missing".into()))?;
        srv.invite_url = self.build_server_invite_url(&srv.id).unwrap_or_default();
        Ok(srv)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn update_server_metadata(
        &self,
        server_id: &str,
        name: &str,
        description: &str,
        server_tag: &str,
        tag_icon: &str,
        vanity_slug: &str,
        icon_path: &str,
        banner_path: &str,
    ) -> Result<ServerRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let my_id = id.node_id_hex();
        let existing = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server not found".into()))?;
        if existing.owner_node_id != my_id {
            return Err(LibreChatError::Auth(
                "only the server owner can edit signed server metadata".into(),
            ));
        }
        let clean_name = name.trim();
        if clean_name.is_empty() {
            return Err(LibreChatError::InvalidInput(
                "server name cannot be empty".into(),
            ));
        }
        let clean_tag = normalize_server_tag(server_tag)?;
        let clean_icon: String = tag_icon.trim().chars().take(4).collect();
        let clean_slug = normalize_vanity_slug(vanity_slug, clean_name);
        let ts = now_ms();

        self.storage.upsert_server(
            server_id,
            clean_name,
            description.trim(),
            &my_id,
            &clean_tag,
            &clean_icon,
            if icon_path.trim().is_empty() {
                &existing.icon_path
            } else {
                icon_path.trim()
            },
            if banner_path.trim().is_empty() {
                &existing.banner_path
            } else {
                banner_path.trim()
            },
            &existing.invite_token,
            &clean_slug,
            None,
            existing.created_at_ms,
            ts,
        )?;

        if let Ok(Some(prof)) = self.storage.get_local_profile() {
            if prof.active_server_id == server_id {
                let _ = self.storage.update_local_profile(
                    &prof.display_name,
                    &prof.pronouns,
                    &prof.bio,
                    &prof.accent_color,
                    &prof.badges,
                    prof.show_hours_badge,
                    &prof.game_playtime_tag,
                    server_id,
                    &clean_tag,
                    &clean_icon,
                    &prof.avatar_path,
                    &prof.banner_path,
                    ts,
                );
                let p2p_prof = Arc::clone(&p2p);
                self.runtime.spawn(async move {
                    p2p_prof.broadcast_profile().await;
                });
            }
        }

        if let Some(manifest) = p2p.build_and_persist_owned_manifest(server_id) {
            let p2p_clone = Arc::clone(&p2p);
            let sid = server_id.to_string();
            self.runtime.spawn(async move {
                p2p_clone
                    .broadcast_server_manifest(&sid, &manifest, None)
                    .await;
            });
        }

        let mut srv = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server missing".into()))?;
        srv.invite_url = self.build_server_invite_url(&srv.id).unwrap_or_default();
        Ok(srv)
    }

    pub fn create_server_channel(
        &self,
        server_id: &str,
        name: &str,
        topic: &str,
        kind: &str,
    ) -> Result<ServerRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let my_id = id.node_id_hex();
        let existing = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server not found".into()))?;
        let role = existing.my_role.as_str();
        if role != "owner" && role != "admin" {
            return Err(LibreChatError::Auth(
                "only owner or admin can create channels".into(),
            ));
        }
        let clean_ch = normalize_channel_name(name);
        if clean_ch.is_empty() {
            return Err(LibreChatError::InvalidInput(
                "channel name cannot be empty".into(),
            ));
        }
        let norm_kind = if kind == "server_voice" {
            "server_voice"
        } else {
            "server_text"
        };
        let ch_id = format!("srvch:{}", Uuid::new_v4());
        let pos = existing.channels.len() as i64;
        let ts = now_ms();
        self.storage.upsert_server_channel(
            &ch_id,
            server_id,
            &clean_ch,
            topic.trim(),
            norm_kind,
            pos,
            &my_id,
            ts,
        )?;
        self.storage.sync_server_channel_members(server_id)?;

        if existing.owner_node_id == my_id {
            if let Some(manifest) = p2p.build_and_persist_owned_manifest(server_id) {
                let p2p_clone = Arc::clone(&p2p);
                let sid = server_id.to_string();
                self.runtime.spawn(async move {
                    p2p_clone
                        .broadcast_server_manifest(&sid, &manifest, None)
                        .await;
                });
            }
        }

        let mut srv = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server missing".into()))?;
        srv.invite_url = self.build_server_invite_url(&srv.id).unwrap_or_default();
        Ok(srv)
    }

    pub fn set_server_member_role(
        &self,
        server_id: &str,
        target_node_id: &str,
        role: &str,
    ) -> Result<ServerRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let my_id = id.node_id_hex();
        let srv = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server not found".into()))?;
        if srv.owner_node_id != my_id {
            return Err(LibreChatError::Auth(
                "only server owner can assign member roles".into(),
            ));
        }
        if target_node_id == my_id {
            return Err(LibreChatError::InvalidInput(
                "cannot change owner role".into(),
            ));
        }
        let clean_role = match role.trim().to_lowercase().as_str() {
            "admin" => "admin",
            "moderator" | "mod" => "moderator",
            "member" => "member",
            other => {
                return Err(LibreChatError::InvalidInput(format!(
                    "unsupported role: {other}"
                )));
            }
        };
        let target_arr = hex_to_array32(target_node_id)?;
        let ts = now_ms();
        self.storage
            .upsert_server_member(server_id, target_node_id, clean_role, ts)?;
        self.storage.sync_server_channel_members(server_id)?;

        let upd = id.sign_server_role_update(
            server_id.to_string(),
            target_arr,
            clean_role.to_string(),
            ts,
        );
        let members = self.storage.list_server_member_ids(server_id)?;
        for m in members {
            if m != my_id && !p2p.is_blocked(&m) {
                let p2p_clone = Arc::clone(&p2p);
                let frame = WireFrame::ServerRoleUpdate(upd.clone());
                self.runtime.spawn(async move {
                    let _ = p2p_clone.send_wire_to_peer(&m, &frame).await;
                });
            }
        }
        if let Some(manifest) = p2p.build_and_persist_owned_manifest(server_id) {
            let p2p_clone = Arc::clone(&p2p);
            let sid = server_id.to_string();
            self.runtime.spawn(async move {
                p2p_clone
                    .broadcast_server_manifest(&sid, &manifest, None)
                    .await;
            });
        }

        let mut out = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server missing".into()))?;
        out.invite_url = self.build_server_invite_url(&out.id).unwrap_or_default();
        Ok(out)
    }

    pub fn list_servers(&self) -> Result<Vec<ServerRecord>> {
        let my_id = self
            .identity
            .read()
            .as_ref()
            .map(|id| id.node_id_hex())
            .unwrap_or_default();
        let mut servers = self.storage.list_servers(&my_id)?;
        for srv in &mut servers {
            srv.invite_url = self.build_server_invite_url(&srv.id).unwrap_or_default();
        }
        Ok(servers)
    }

    pub fn sync_server(&self, server_id: &str) -> Result<ServerRecord> {
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let my_id = id.node_id_hex();
        let srv = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server not found".into()))?;
        let since_ms = srv
            .channels
            .iter()
            .map(|c| c.last_message_at_ms)
            .max()
            .unwrap_or(0)
            .saturating_sub(60_000);
        let req = WireFrame::ServerSyncRequest(id.sign_server_sync_request(server_id.to_string(), since_ms));
        let peers = self.storage.list_server_member_ids(server_id)?;
        for peer_id in peers {
            if peer_id == my_id || p2p.is_blocked(&peer_id) {
                continue;
            }
            if let Ok(Some(WireFrame::ServerManifest(manifest))) =
                self.runtime.block_on(p2p.send_wire_to_peer_and_reply(&peer_id, &req))
            {
                if crate::crypto::verify_server_manifest(&manifest).is_ok() {
                    p2p.apply_signed_server_manifest(&manifest);
                    break;
                }
            }
        }
        let mut out = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server missing".into()))?;
        out.invite_url = self.build_server_invite_url(&out.id).unwrap_or_default();
        Ok(out)
    }

    pub fn build_my_invite_url(&self, vanity_slug: &str) -> Result<String> {
        let prof = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;
        let ticket_str = self.get_my_endpoint_ticket()?;
        let relay_url = if ticket_str.is_empty() {
            String::new()
        } else {
            P2pNode::parse_ticket(&ticket_str)
                .ok()
                .and_then(|t| t.endpoint_addr.relay_urls().next().map(|u| u.to_string()))
                .unwrap_or_default()
        };
        let slug = normalize_vanity_slug(vanity_slug, &prof.username);
        let payload = DeepLinkInvitePayload {
            v: 1,
            kind: "peer".to_string(),
            node_id: prof.node_id,
            x25519_pub: prof.x25519_pub,
            relay_url,
            server_id: String::new(),
            server_name: String::new(),
            server_tag: prof.server_tag,
            tag_icon: prof.server_tag_icon,
            invite_token: String::new(),
            vanity_slug: slug.clone(),
            username: prof.username,
            display_name: prof.display_name,
        };
        let encoded = B64_URL.encode(serde_json::to_vec(&payload)?);
        Ok(format!("{INVITE_WEB_BASE}/{slug}#{encoded}"))
    }

    pub fn build_server_invite_url(&self, server_id: &str) -> Result<String> {
        let my_id = self
            .identity
            .read()
            .as_ref()
            .map(|id| id.node_id_hex())
            .or_else(|| self.storage.get_local_profile().ok().flatten().map(|p| p.node_id))
            .unwrap_or_default();
        let srv = self
            .storage
            .get_server(server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("server not found".into()))?;

        // Prefer owner or self as invite host NodeId + relay URL so zero private keys leave device.
        let host_node_id = if srv.owner_node_id.is_empty() {
            my_id.clone()
        } else {
            srv.owner_node_id.clone()
        };
        let (x25519_pub, relay_url) = if host_node_id == my_id {
            let ticket_str = self.get_my_endpoint_ticket().unwrap_or_default();
            let relay = if ticket_str.is_empty() {
                String::new()
            } else {
                P2pNode::parse_ticket(&ticket_str)
                    .ok()
                    .and_then(|t| t.endpoint_addr.relay_urls().next().map(|u| u.to_string()))
                    .unwrap_or_default()
            };
            let xp = self
                .storage
                .get_local_profile()?
                .map(|p| p.x25519_pub)
                .unwrap_or_default();
            (xp, relay)
        } else if let Some(peer) = self.storage.get_peer(&host_node_id)? {
            (peer.x25519_pub, peer.relay_url)
        } else {
            (String::new(), String::new())
        };

        let slug = normalize_vanity_slug(&srv.vanity_slug, &srv.name);
        let payload = DeepLinkInvitePayload {
            v: 1,
            kind: "server".to_string(),
            node_id: host_node_id,
            x25519_pub,
            relay_url,
            server_id: srv.id,
            server_name: srv.name,
            server_tag: srv.server_tag,
            tag_icon: srv.tag_icon,
            invite_token: srv.invite_token,
            vanity_slug: slug.clone(),
            username: String::new(),
            display_name: String::new(),
        };
        let encoded = B64_URL.encode(serde_json::to_vec(&payload)?);
        Ok(format!("{INVITE_WEB_BASE}/{slug}#{encoded}"))
    }

    pub fn parse_deep_link_invite(&self, raw_input: &str) -> Result<DeepLinkInvitePreview> {
        let trimmed = raw_input.trim();
        if trimmed.starts_with("LC1:") {
            let ticket = P2pNode::parse_ticket(trimmed)?;
            return Ok(DeepLinkInvitePreview {
                kind: "peer".to_string(),
                node_id: ticket.node_id,
                server_id: String::new(),
                title: ticket.display_name,
                subtitle: format!("@{} · Peer Ticket", ticket.username),
                server_tag: String::new(),
                tag_icon: String::new(),
                vanity_slug: String::new(),
                raw_input: trimmed.to_string(),
            });
        }
        if let Some(encoded) = trimmed.strip_prefix(GROUP_INVITE_PREFIX) {
            let raw = B64
                .decode(encoded)
                .map_err(|e| LibreChatError::InvalidInput(format!("invalid group invite: {e}")))?;
            let grp: GroupInviteCode = serde_json::from_slice(&raw)?;
            return Ok(DeepLinkInvitePreview {
                kind: "group".to_string(),
                node_id: grp.creator_ticket.node_id,
                server_id: grp.conversation_id,
                title: grp.title,
                subtitle: if grp.topic.is_empty() {
                    "Encrypted Group Invite".to_string()
                } else {
                    grp.topic
                },
                server_tag: String::new(),
                tag_icon: String::new(),
                vanity_slug: String::new(),
                raw_input: trimmed.to_string(),
            });
        }

        let payload = decode_deep_link_payload(trimmed)?;
        if payload.kind == "server" {
            Ok(DeepLinkInvitePreview {
                kind: "server".to_string(),
                node_id: payload.node_id,
                server_id: payload.server_id,
                title: payload.server_name.clone(),
                subtitle: "Zero-Paywall P2P Server Invite".to_string(),
                server_tag: payload.server_tag,
                tag_icon: payload.tag_icon,
                vanity_slug: payload.vanity_slug,
                raw_input: trimmed.to_string(),
            })
        } else {
            Ok(DeepLinkInvitePreview {
                kind: "peer".to_string(),
                node_id: payload.node_id,
                server_id: String::new(),
                title: if payload.display_name.is_empty() {
                    payload.username.clone()
                } else {
                    payload.display_name
                },
                subtitle: format!("@{} · Direct P2P Invite", payload.username),
                server_tag: payload.server_tag,
                tag_icon: payload.tag_icon,
                vanity_slug: payload.vanity_slug,
                raw_input: trimmed.to_string(),
            })
        }
    }

    pub fn accept_deep_link_invite(&self, raw_input: &str) -> Result<InviteAcceptResult> {
        let trimmed = raw_input.trim();
        if trimmed.starts_with("LC1:") {
            let peer = self.connect_peer_ticket(trimmed)?;
            let conv = self.open_or_create_dm(&peer.node_id)?;
            return Ok(InviteAcceptResult {
                kind: "peer".to_string(),
                peer: Some(peer),
                server: None,
                conversation: Some(conv),
            });
        }
        if trimmed.starts_with(GROUP_INVITE_PREFIX) {
            let conv = self.join_group_by_invite(trimmed)?;
            return Ok(InviteAcceptResult {
                kind: "group".to_string(),
                peer: None,
                server: None,
                conversation: Some(conv),
            });
        }

        let payload = decode_deep_link_payload(trimmed)?;
        let id = self.require_identity()?;
        let p2p = self.require_p2p()?;
        let my_id = id.node_id_hex();
        if payload.node_id == my_id {
            if payload.kind == "server" {
                let srv = self.storage.get_server(&payload.server_id, &my_id)?;
                return Ok(InviteAcceptResult {
                    kind: "server".to_string(),
                    peer: None,
                    server: srv,
                    conversation: None,
                });
            }
            return Err(LibreChatError::InvalidInput(
                "cannot accept your own peer invite link".into(),
            ));
        }

        let key_bytes = hex_to_array32(&payload.node_id)?;
        let ep_id = iroh::PublicKey::from_bytes(&key_bytes)
            .map_err(|e| LibreChatError::InvalidInput(format!("invalid invite NodeId: {e}")))?;
        let mut endpoint_addr = iroh::EndpointAddr::new(ep_id);
        if let Ok(url) = payload.relay_url.parse() {
            if !payload.relay_url.is_empty() {
                endpoint_addr = endpoint_addr.with_relay_url(url);
            }
        }
        let synth_ticket = PeerTicket {
            node_id: payload.node_id.clone(),
            x25519_pub: payload.x25519_pub.clone(),
            username: if payload.username.is_empty() {
                payload.node_id.chars().take(8).collect()
            } else {
                payload.username.clone()
            },
            display_name: if payload.display_name.is_empty() {
                payload.server_name.clone()
            } else {
                payload.display_name.clone()
            },
            endpoint_addr,
        };
        let ticket_json = serde_json::to_string(&synth_ticket)?;
        let peer = self.runtime.block_on(p2p.connect_ticket(&ticket_json))?;

        if payload.kind == "peer" {
            let conv = self.open_or_create_dm(&peer.node_id)?;
            return Ok(InviteAcceptResult {
                kind: "peer".to_string(),
                peer: Some(peer),
                server: None,
                conversation: Some(conv),
            });
        }

        let prof = self
            .storage
            .get_local_profile()?
            .ok_or_else(|| LibreChatError::NotFound("local profile missing".into()))?;
        let join_req = id.sign_server_join_request(
            payload.server_id.clone(),
            payload.invite_token.clone(),
            prof.username,
            prof.display_name,
            now_ms(),
        );
        let reply = self.runtime.block_on(
            p2p.send_wire_to_peer_and_reply(&payload.node_id, &WireFrame::ServerJoinRequest(join_req)),
        )?;

        if let Some(WireFrame::ServerManifest(manifest)) = reply {
            crate::crypto::verify_server_manifest(&manifest)?;
            p2p.apply_signed_server_manifest(&manifest);
        } else {
            // Create local shell server entry while waiting for owner sync if relay ack was empty.
            let ts = now_ms();
            self.storage.upsert_server(
                &payload.server_id,
                if payload.server_name.is_empty() {
                    "P2P Server"
                } else {
                    &payload.server_name
                },
                "",
                &payload.node_id,
                &payload.server_tag,
                &payload.tag_icon,
                "",
                "",
                &payload.invite_token,
                &payload.vanity_slug,
                None,
                ts,
                ts,
            )?;
            self.storage
                .upsert_server_member(&payload.server_id, &payload.node_id, "owner", ts)?;
            self.storage
                .upsert_server_member(&payload.server_id, &my_id, "member", ts)?;
        }

        let mut srv = self
            .storage
            .get_server(&payload.server_id, &my_id)?
            .ok_or_else(|| LibreChatError::NotFound("joined server missing".into()))?;
        srv.invite_url = self.build_server_invite_url(&srv.id).unwrap_or_default();
        Ok(InviteAcceptResult {
            kind: "server".to_string(),
            peer: Some(peer),
            server: Some(srv),
            conversation: None,
        })
    }
}

fn conversation_kind_for(conversation_id: &str) -> &'static str {
    if conversation_id.starts_with("grp:") {
        "group"
    } else if conversation_id.starts_with("srvch:") {
        "server_text"
    } else {
        "dm"
    }
}

fn normalize_server_tag(raw: &str) -> Result<String> {
    let trimmed = raw.trim();
    if trimmed.chars().count() > 4 {
        return Err(LibreChatError::InvalidInput(
            "server tag must be at most 4 characters".into(),
        ));
    }
    Ok(trimmed.to_uppercase())
}

fn normalize_vanity_slug(raw_slug: &str, fallback_title: &str) -> String {
    let source = if raw_slug.trim().is_empty() {
        fallback_title
    } else {
        raw_slug
    };
    let slug: String = source
        .trim()
        .to_lowercase()
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { '-' })
        .collect::<String>()
        .split('-')
        .filter(|s| !s.is_empty())
        .collect::<Vec<_>>()
        .join("-");
    let clipped: String = slug.chars().take(32).collect();
    if clipped.is_empty() {
        "connect".to_string()
    } else {
        clipped
    }
}

fn normalize_channel_name(raw: &str) -> String {
    raw.trim()
        .trim_start_matches('#')
        .to_lowercase()
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '-' || c == '_' {
                c
            } else {
                '-'
            }
        })
        .collect::<String>()
        .trim_matches('-')
        .chars()
        .take(32)
        .collect()
}

fn normalize_accent_color(raw: &str) -> String {
    let cleaned = raw.trim().trim_start_matches('#');
    if (cleaned.len() == 6 || cleaned.len() == 8) && cleaned.chars().all(|c| c.is_ascii_hexdigit())
    {
        format!("#{}", cleaned.to_ascii_uppercase())
    } else {
        String::new()
    }
}

fn decode_deep_link_payload(raw: &str) -> Result<DeepLinkInvitePayload> {
    let token = if let Some(rest) = raw.strip_prefix(SERVER_INVITE_PREFIX) {
        rest
    } else if let Some((_, frag)) = raw.split_once('#') {
        frag
    } else if let Some((_, q)) = raw.split_once("p=") {
        q.split('&').next().unwrap_or("")
    } else if let Some(rest) = raw.strip_prefix(&format!("{INVITE_SCHEME_PREFIX}/")) {
        rest.split('/').next_back().unwrap_or(rest)
    } else if let Some(rest) = raw.strip_prefix(&format!("{INVITE_WEB_BASE}/")) {
        rest.split('/').next_back().unwrap_or(rest)
    } else {
        raw
    };
    let clean_token = token.trim().trim_end_matches('/');
    let decoded = B64_URL
        .decode(clean_token)
        .or_else(|_| B64.decode(clean_token))
        .map_err(|e| LibreChatError::InvalidInput(format!("invalid invite link payload: {e}")))?;
    serde_json::from_slice::<DeepLinkInvitePayload>(&decoded)
        .map_err(|e| LibreChatError::InvalidInput(format!("malformed invite link JSON: {e}")))
}

fn normalize_username(raw: &str) -> Result<String> {
    let stripped = raw.trim().trim_start_matches('@').to_lowercase();
    if stripped.len() < 2 || stripped.len() > 32 {
        return Err(LibreChatError::InvalidInput(
            "username must be 2-32 characters".into(),
        ));
    }
    if !stripped
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '.' || c == '-')
    {
        return Err(LibreChatError::InvalidInput(
            "username may only contain a-z, 0-9, _, ., -".into(),
        ));
    }
    Ok(stripped)
}

#[allow(dead_code)]
fn _canonical_check(a: &str, b: &str) -> String {
    canonical_dm_id(a, b)
}
