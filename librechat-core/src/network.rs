use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use bytes::Bytes;
use iroh::endpoint::{presets, Connection};
use iroh::{Endpoint, EndpointAddr, EndpointId, PublicKey};
use parking_lot::RwLock;
use serde::{Deserialize, Serialize};
use tokio::sync::Mutex as AsyncMutex;

use crate::crypto::{
    now_ms, verify_delete_message, verify_envelope_signature, verify_presence_heartbeat,
    verify_profile_packet, verify_read_receipt, SovereignIdentity,
};
use crate::error::{LibreChatError, Result};
use crate::storage::{LocalProfile, PeerRecord, Storage};
use crate::transfer::{
    apply_incoming_chunk, init_or_resume_incoming_transfer, mark_outgoing_chunk_served,
    missing_chunk_indices, serve_chunk_request, DEFAULT_CHUNK_SIZE,
};
use crate::voice::VoiceEngine;
use crate::wire::{
    decode_datagram, decode_wire_frame, encode_datagram, encode_wire_frame, EncryptedChatEnvelope,
    EphemeralDatagram, FileChunkRequest, ScreenSharePacket, SignedProfilePacket, WireFrame,
    MAX_WIRE_FRAME_BYTES,
};

pub const LIBRECHAT_ALPN: &[u8] = b"polskiewin/librechat/1";
const TICKET_PREFIX: &str = "LC1:";
const PRESENCE_TIMEOUT_MS: i64 = 15_000;

pub type EventCallback = Arc<dyn Fn(String) + Send + Sync>;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PeerTicket {
    pub node_id: String,
    pub x25519_pub: String,
    pub username: String,
    pub display_name: String,
    pub endpoint_addr: EndpointAddr,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FileOfferPayload {
    pub transfer_id: String,
    pub file_name: String,
    pub mime_type: String,
    pub total_bytes: u64,
    pub chunk_size: u32,
    pub blake3_root: String,
    pub caption: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ReactionPayload {
    pub message_id: String,
    pub emoji: String,
    pub added: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct CoreEventDto<'a> {
    #[serde(rename = "type")]
    kind: &'a str,
    #[serde(skip_serializing_if = "str::is_empty")]
    conversation_id: &'a str,
    #[serde(skip_serializing_if = "str::is_empty")]
    peer_node_id: &'a str,
    #[serde(skip_serializing_if = "str::is_empty")]
    sender_node_id: &'a str,
    #[serde(skip_serializing_if = "str::is_empty")]
    message_id: &'a str,
    is_typing: bool,
    #[serde(skip_serializing_if = "str::is_empty")]
    transfer_id: &'a str,
    bytes_transferred: u64,
    total_bytes: u64,
    #[serde(skip_serializing_if = "str::is_empty")]
    status: &'a str,
}

pub struct P2pNode {
    endpoint: Endpoint,
    runtime: tokio::runtime::Handle,
    identity: Arc<SovereignIdentity>,
    storage: Storage,
    media_dir: PathBuf,
    voice: Arc<VoiceEngine>,
    events: EventCallback,
    connections: Arc<RwLock<HashMap<String, Connection>>>,
    peer_addrs: Arc<RwLock<HashMap<String, EndpointAddr>>>,
    blocked_peers: Arc<RwLock<HashSet<String>>>,
    peer_heartbeats: Arc<RwLock<HashMap<String, i64>>>,
    connect_lock: Arc<AsyncMutex<()>>,
    running: Arc<AtomicBool>,
    voice_seq: AtomicU32,
    screen_seq: AtomicU64,
}

impl P2pNode {
    pub async fn bind(
        identity: Arc<SovereignIdentity>,
        storage: Storage,
        media_dir: PathBuf,
        voice: Arc<VoiceEngine>,
        events: EventCallback,
    ) -> Result<Arc<Self>> {
        let endpoint = Endpoint::builder(presets::N0)
            .secret_key(identity.iroh_secret_key())
            .alpns(vec![LIBRECHAT_ALPN.to_vec()])
            .bind()
            .await
            .map_err(|e| LibreChatError::Network(format!("iroh bind failed: {e}")))?;

        let blocked: HashSet<String> = storage
            .list_blocked_node_ids()
            .unwrap_or_default()
            .into_iter()
            .collect();

        let node = Arc::new(Self {
            endpoint,
            runtime: tokio::runtime::Handle::current(),
            identity,
            storage,
            media_dir,
            voice,
            events,
            connections: Arc::new(RwLock::new(HashMap::new())),
            peer_addrs: Arc::new(RwLock::new(HashMap::new())),
            blocked_peers: Arc::new(RwLock::new(blocked)),
            peer_heartbeats: Arc::new(RwLock::new(HashMap::new())),
            connect_lock: Arc::new(AsyncMutex::new(())),
            running: Arc::new(AtomicBool::new(true)),
            voice_seq: AtomicU32::new(0),
            screen_seq: AtomicU64::new(0),
        });

        let accept_node = Arc::clone(&node);
        tokio::spawn(async move {
            accept_node.accept_loop().await;
        });

        let voice_node = Arc::clone(&node);
        tokio::spawn(async move {
            voice_node.voice_tx_loop().await;
        });

        let presence_node = Arc::clone(&node);
        tokio::spawn(async move {
            presence_node.presence_loop().await;
        });

        Ok(node)
    }

    pub fn refresh_blocked_cache(&self) {
        if let Ok(ids) = self.storage.list_blocked_node_ids() {
            let blocked_set: HashSet<String> = ids.into_iter().collect();
            let mut to_close = Vec::new();
            {
                let mut conns = self.connections.write();
                for id in &blocked_set {
                    if let Some(c) = conns.remove(id) {
                        to_close.push(c);
                    }
                }
            }
            for c in to_close {
                c.close(403u32.into(), b"blocked");
            }
            *self.blocked_peers.write() = blocked_set;
        }
    }

    pub fn is_blocked(&self, node_id: &str) -> bool {
        self.blocked_peers.read().contains(node_id)
    }

    pub fn shutdown(&self) {
        self.running.store(false, Ordering::Release);
        let conns: Vec<Connection> = self.connections.write().drain().map(|(_, c)| c).collect();
        for conn in conns {
            conn.close(0u32.into(), b"shutdown");
        }
        let ep = self.endpoint.clone();
        // Shutdown may run from a synchronous JNI/JVM thread outside Tokio's context.
        self.runtime.spawn(async move {
            ep.close().await;
        });
    }

    pub fn build_my_ticket(&self, profile: &LocalProfile) -> Result<String> {
        let addr = self.endpoint.addr();
        let ticket = PeerTicket {
            node_id: profile.node_id.clone(),
            x25519_pub: profile.x25519_pub.clone(),
            username: profile.username.clone(),
            display_name: profile.display_name.clone(),
            endpoint_addr: addr,
        };
        let raw = serde_json::to_vec(&ticket)?;
        Ok(format!("{TICKET_PREFIX}{}", B64.encode(raw)))
    }

    pub fn parse_ticket(raw_ticket: &str) -> Result<PeerTicket> {
        let trimmed = raw_ticket.trim();
        let json_bytes = if let Some(b64) = trimmed.strip_prefix(TICKET_PREFIX) {
            B64.decode(b64)
                .map_err(|e| LibreChatError::InvalidInput(format!("invalid ticket base64: {e}")))?
        } else {
            trimmed.as_bytes().to_vec()
        };
        let ticket: PeerTicket = serde_json::from_slice(&json_bytes)
            .map_err(|e| LibreChatError::InvalidInput(format!("invalid peer ticket: {e}")))?;
        Ok(ticket)
    }

    pub async fn connect_ticket(self: &Arc<Self>, raw_ticket: &str) -> Result<PeerRecord> {
        let ticket = Self::parse_ticket(raw_ticket)?;
        if ticket.node_id == self.identity.node_id_hex() {
            return Err(LibreChatError::InvalidInput(
                "cannot add your own identity as a peer".into(),
            ));
        }
        if self.is_blocked(&ticket.node_id) {
            return Err(LibreChatError::Auth("peer is currently blocked".into()));
        }

        let relay_url = ticket
            .endpoint_addr
            .relay_urls()
            .next()
            .map(|u| u.to_string())
            .unwrap_or_default();

        let peer = PeerRecord {
            node_id: ticket.node_id.clone(),
            x25519_pub: ticket.x25519_pub.clone(),
            member_number: 0,
            username: ticket.username.clone(),
            display_name: ticket.display_name.clone(),
            pronouns: String::new(),
            bio: String::new(),
            presence_status: "offline".to_string(),
            custom_status: String::new(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: 0,
            last_seen_ms: now_ms(),
            relay_url,
            is_online: false,
            is_blocked: false,
        };
        self.storage.upsert_peer(&peer)?;
        self.peer_addrs
            .write()
            .insert(ticket.node_id.clone(), ticket.endpoint_addr.clone());

        if let Ok(conn) = self.ensure_connection(&ticket.node_id).await {
            let _ = self.send_my_profile_over(&conn).await;
            let _ = self.send_presence_over(&conn).await;
        }
        Ok(self.storage.get_peer(&ticket.node_id)?.unwrap_or(peer))
    }

    pub fn is_peer_online(&self, node_id: &str) -> bool {
        if self.is_blocked(node_id) {
            return false;
        }
        self.connections.read().contains_key(node_id)
    }

    pub async fn broadcast_profile(&self) {
        let Ok(Some(_)) = self.storage.get_local_profile() else {
            return;
        };
        let conns: Vec<Connection> = self.connections.read().values().cloned().collect();
        for conn in conns {
            let _ = self.send_my_profile_over(&conn).await;
        }
    }

    pub async fn broadcast_presence_now(&self) {
        let conns: Vec<Connection> = self.connections.read().values().cloned().collect();
        for conn in conns {
            let _ = self.send_presence_over(&conn).await;
        }
    }

    pub async fn send_wire_to_peer(
        self: &Arc<Self>,
        peer_node_id: &str,
        frame: &WireFrame,
    ) -> Result<()> {
        if self.is_blocked(peer_node_id) {
            return Err(LibreChatError::Auth("peer is blocked".into()));
        }
        let conn = self.ensure_connection(peer_node_id).await?;
        let bytes = encode_wire_frame(frame)?;
        send_framed_bi(&conn, &bytes).await
    }

    pub async fn send_datagram_to_peer(
        &self,
        peer_node_id: &str,
        dgram: &EphemeralDatagram,
    ) -> Result<()> {
        if self.is_blocked(peer_node_id) {
            return Ok(());
        }
        let conn = {
            let map = self.connections.read();
            map.get(peer_node_id).cloned()
        };
        let Some(conn) = conn else {
            return Ok(());
        };
        let bytes = encode_datagram(dgram)?;
        conn.send_datagram(Bytes::from(bytes))
            .map_err(|e| LibreChatError::Network(format!("datagram send failed: {e}")))?;
        Ok(())
    }

    pub async fn broadcast_call_state(&self) {
        let st = self.voice.snapshot();
        if !st.active {
            return;
        }
        let Ok(members) = self.storage.list_conversation_members(&st.conversation_id) else {
            return;
        };
        let my_id = self.identity.node_id_hex();
        let dgram = EphemeralDatagram::CallStateSync {
            call_id: st.call_id,
            conversation_id: st.conversation_id,
            sender_node_id: self.identity.ed25519_public(),
            in_call: st.active,
            muted: st.muted,
            deafened: st.deafened,
            screen_sharing: st.screen_sharing,
            updated_at_ms: now_ms(),
        };
        for m in members {
            if m != my_id && !self.is_blocked(&m) {
                let _ = self.send_datagram_to_peer(&m, &dgram).await;
            }
        }
    }

    pub async fn send_call_end_sync(&self, call_id: &str, conversation_id: &str) {
        let Ok(members) = self.storage.list_conversation_members(conversation_id) else {
            return;
        };
        let my_id = self.identity.node_id_hex();
        let dgram = EphemeralDatagram::CallStateSync {
            call_id: call_id.to_string(),
            conversation_id: conversation_id.to_string(),
            sender_node_id: self.identity.ed25519_public(),
            in_call: false,
            muted: true,
            deafened: false,
            screen_sharing: false,
            updated_at_ms: now_ms(),
        };
        for m in members {
            if m != my_id && !self.is_blocked(&m) {
                let _ = self.send_datagram_to_peer(&m, &dgram).await;
            }
        }
    }

    pub async fn send_screen_frame(
        &self,
        conversation_id: &str,
        codec: String,
        width: u32,
        height: u32,
        is_keyframe: bool,
        timestamp_us: i64,
        nal_bytes: Vec<u8>,
    ) -> Result<()> {
        let st = self.voice.snapshot();
        if !st.active {
            return Ok(());
        }
        let seq = self.screen_seq.fetch_add(1, Ordering::Relaxed);
        let frame = WireFrame::ScreenFrame(ScreenSharePacket {
            call_id: st.call_id,
            conversation_id: conversation_id.to_string(),
            sender_node_id: self.identity.ed25519_public(),
            seq,
            width,
            height,
            codec,
            is_keyframe,
            timestamp_us,
            nal_bytes,
        });
        let encoded = encode_wire_frame(&frame)?;
        let members = self.storage.list_conversation_members(conversation_id)?;
        let my_id = self.identity.node_id_hex();
        for m in members {
            if m == my_id || self.is_blocked(&m) {
                continue;
            }
            if let Some(conn) = self.connections.read().get(&m).cloned() {
                let payload = encoded.clone();
                tokio::spawn(async move {
                    let _ = send_framed_bi(&conn, &payload).await;
                });
            }
        }
        Ok(())
    }

    pub async fn pull_transfer_from_peer(
        self: &Arc<Self>,
        peer_node_id: String,
        transfer_id: String,
        conversation_id: String,
        message_id: String,
        blake3_root: String,
    ) {
        if self.is_blocked(&peer_node_id) {
            return;
        }
        loop {
            let ft = match self.storage.get_file_transfer(&transfer_id) {
                Ok(Some(ft)) => ft,
                _ => return,
            };
            if ft.status == "completed" {
                return;
            }
            let missing = missing_chunk_indices(&ft, 4);
            if missing.is_empty() {
                return;
            }
            let conn = match self.ensure_connection(&peer_node_id).await {
                Ok(c) => c,
                Err(_) => {
                    tokio::time::sleep(std::time::Duration::from_secs(2)).await;
                    if !self.running.load(Ordering::Acquire) {
                        return;
                    }
                    continue;
                }
            };

            for chunk_idx in missing {
                let req = WireFrame::FileChunkRequest(FileChunkRequest {
                    transfer_id: transfer_id.clone(),
                    conversation_id: conversation_id.clone(),
                    message_id: message_id.clone(),
                    blake3_root: blake3_root.clone(),
                    chunk_index: chunk_idx,
                });
                let Ok(req_bytes) = encode_wire_frame(&req) else {
                    return;
                };
                let Ok((mut send, mut recv)) = conn.open_bi().await else {
                    break;
                };
                if send.write_all(&req_bytes).await.is_err() {
                    break;
                }
                let _ = send.finish();
                let Ok(resp_bytes) = recv.read_to_end(MAX_WIRE_FRAME_BYTES).await else {
                    break;
                };
                let Ok(WireFrame::FileChunkResponse(resp)) = decode_wire_frame(&resp_bytes) else {
                    break;
                };
                if let Ok(updated) = apply_incoming_chunk(&self.storage, &resp) {
                    self.emit_event(CoreEventDto {
                        kind: "transfer_progress",
                        conversation_id: &updated.conversation_id,
                        peer_node_id: &peer_node_id,
                        sender_node_id: "",
                        message_id: &updated.message_id,
                        is_typing: false,
                        transfer_id: &updated.id,
                        bytes_transferred: updated.bytes_transferred,
                        total_bytes: updated.total_bytes,
                        status: &updated.status,
                    });
                }
            }
        }
    }

    async fn ensure_connection(self: &Arc<Self>, peer_node_id: &str) -> Result<Connection> {
        if self.is_blocked(peer_node_id) {
            return Err(LibreChatError::Auth("peer is blocked".into()));
        }
        if let Some(existing) = self.connections.read().get(peer_node_id).cloned() {
            return Ok(existing);
        }
        let _guard = self.connect_lock.lock().await;
        if let Some(existing) = self.connections.read().get(peer_node_id).cloned() {
            return Ok(existing);
        }

        let addr = if let Some(cached) = self.peer_addrs.read().get(peer_node_id).cloned() {
            cached
        } else {
            let key_bytes = hex_to_array32(peer_node_id)?;
            let ep_id: EndpointId = PublicKey::from_bytes(&key_bytes)
                .map_err(|e| LibreChatError::Network(format!("invalid peer node_id: {e}")))?;
            let mut addr = EndpointAddr::new(ep_id);
            if let Ok(Some(peer)) = self.storage.get_peer(peer_node_id) {
                if let Ok(url) = peer.relay_url.parse() {
                    addr = addr.with_relay_url(url);
                }
            }
            addr
        };

        let conn = self
            .endpoint
            .connect(addr, LIBRECHAT_ALPN)
            .await
            .map_err(|e| LibreChatError::Network(format!("iroh connect failed: {e}")))?;

        let peer_id_str = hex::encode(conn.remote_id().as_bytes());
        if self.is_blocked(&peer_id_str) {
            conn.close(403u32.into(), b"blocked");
            return Err(LibreChatError::Auth("peer is blocked".into()));
        }
        self.register_connection(peer_id_str, conn.clone());
        Ok(conn)
    }

    fn register_connection(self: &Arc<Self>, peer_id_hex: String, conn: Connection) {
        self.connections.write().insert(peer_id_hex.clone(), conn.clone());
        self.peer_heartbeats.write().insert(peer_id_hex.clone(), now_ms());

        let node_for_tombstones = Arc::clone(self);
        let peer_tomb = peer_id_hex.clone();
        let conn_tomb = conn.clone();
        tokio::spawn(async move {
            node_for_tombstones.flush_pending_tombstones(&peer_tomb, &conn_tomb).await;
        });

        let node_for_bi = Arc::clone(self);
        let peer_bi = peer_id_hex.clone();
        let conn_bi = conn.clone();
        tokio::spawn(async move {
            node_for_bi.connection_bi_loop(peer_bi, conn_bi).await;
        });

        let node_for_dg = Arc::clone(self);
        let peer_dg = peer_id_hex;
        tokio::spawn(async move {
            node_for_dg.connection_datagram_loop(peer_dg, conn).await;
        });
    }

    async fn flush_pending_tombstones(&self, peer_id_hex: &str, conn: &Connection) {
        let Ok(rows) = self.storage.list_outbound_tombstones_for_peer(peer_id_hex) else {
            return;
        };
        for (row_id, blob) in rows {
            if send_framed_bi(conn, &blob).await.is_ok() {
                let _ = self.storage.remove_outbound_tombstone(row_id);
            }
        }
    }

    async fn accept_loop(self: Arc<Self>) {
        while self.running.load(Ordering::Acquire) {
            let Some(incoming) = self.endpoint.accept().await else {
                break;
            };
            let node = Arc::clone(&self);
            tokio::spawn(async move {
                if let Ok(conn) = incoming.await {
                    let peer_id_hex = hex::encode(conn.remote_id().as_bytes());
                    if node.is_blocked(&peer_id_hex) {
                        conn.close(403u32.into(), b"blocked");
                        return;
                    }
                    node.register_connection(peer_id_hex, conn.clone());
                    let _ = node.send_my_profile_over(&conn).await;
                    let _ = node.send_presence_over(&conn).await;
                }
            });
        }
    }

    async fn connection_bi_loop(self: Arc<Self>, peer_id_hex: String, conn: Connection) {
        while self.running.load(Ordering::Acquire) {
            if self.is_blocked(&peer_id_hex) {
                conn.close(403u32.into(), b"blocked");
                break;
            }
            let Ok((mut send, mut recv)) = conn.accept_bi().await else {
                break;
            };
            let node = Arc::clone(&self);
            let peer_id = peer_id_hex.clone();
            tokio::spawn(async move {
                if node.is_blocked(&peer_id) {
                    return;
                }
                let Ok(bytes) = recv.read_to_end(MAX_WIRE_FRAME_BYTES).await else {
                    return;
                };
                let Ok(frame) = decode_wire_frame(&bytes) else {
                    return;
                };
                if let Some(reply_frame) = node.handle_wire_frame(&peer_id, frame).await {
                    if let Ok(encoded) = encode_wire_frame(&reply_frame) {
                        let _ = send.write_all(&encoded).await;
                        let _ = send.finish();
                    }
                } else {
                    let _ = send.finish();
                }
            });
        }
        self.connections.write().remove(&peer_id_hex);
    }

    async fn connection_datagram_loop(self: Arc<Self>, peer_id_hex: String, conn: Connection) {
        while self.running.load(Ordering::Acquire) {
            if self.is_blocked(&peer_id_hex) {
                break;
            }
            let Ok(bytes) = conn.read_datagram().await else {
                break;
            };
            if self.is_blocked(&peer_id_hex) {
                continue;
            }
            let Ok(dgram) = decode_datagram(&bytes) else {
                continue;
            };
            self.handle_datagram(&peer_id_hex, dgram);
        }
    }

    async fn presence_loop(self: Arc<Self>) {
        let mut interval = tokio::time::interval(std::time::Duration::from_secs(5));
        while self.running.load(Ordering::Acquire) {
            interval.tick().await;
            let conns: Vec<Connection> = self.connections.read().values().cloned().collect();
            if let Ok(Some(profile)) = self.storage.get_local_profile() {
                if profile.presence_status != "offline" {
                    for conn in conns {
                        let _ = self.send_presence_over(&conn).await;
                    }
                }
            }

            let now = now_ms();
            let mut expired = Vec::new();
            {
                let mut hb = self.peer_heartbeats.write();
                for (peer_id, ts) in hb.iter() {
                    if now - *ts > PRESENCE_TIMEOUT_MS {
                        expired.push(peer_id.clone());
                    }
                }
                for peer_id in &expired {
                    hb.remove(peer_id);
                }
            }
            for peer_id in expired {
                if let Ok(Some(peer)) = self.storage.get_peer(&peer_id) {
                    if peer.presence_status != "offline" {
                        let _ = self.storage.update_peer_presence(
                            &peer_id,
                            "offline",
                            &peer.custom_status,
                            peer.last_seen_ms,
                        );
                        self.emit_event(CoreEventDto {
                            kind: "peer_updated",
                            conversation_id: "",
                            peer_node_id: &peer_id,
                            sender_node_id: &peer_id,
                            message_id: "",
                            is_typing: false,
                            transfer_id: "",
                            bytes_transferred: 0,
                            total_bytes: 0,
                            status: "offline",
                        });
                    }
                }
            }
        }
    }

    async fn voice_tx_loop(self: Arc<Self>) {
        let mut interval = tokio::time::interval(std::time::Duration::from_millis(20));
        while self.running.load(Ordering::Acquire) {
            interval.tick().await;
            let st = self.voice.snapshot();
            if !st.active {
                continue;
            }
            let Some(opus_frame) = self.voice.poll_encoded_tx_frame() else {
                continue;
            };
            let seq = self.voice_seq.fetch_add(1, Ordering::Relaxed);
            let dgram = EphemeralDatagram::VoiceOpus {
                call_id: st.call_id,
                conversation_id: st.conversation_id.clone(),
                sender_node_id: self.identity.ed25519_public(),
                seq,
                muted: st.muted,
                deafened: st.deafened,
                opus_frame,
            };
            if let Ok(members) = self.storage.list_conversation_members(&st.conversation_id) {
                let my_id = self.identity.node_id_hex();
                for m in members {
                    if m != my_id && !self.is_blocked(&m) {
                        let _ = self.send_datagram_to_peer(&m, &dgram).await;
                    }
                }
            }
        }
    }

    async fn handle_wire_frame(
        self: &Arc<Self>,
        peer_id_hex: &str,
        frame: WireFrame,
    ) -> Option<WireFrame> {
        if self.is_blocked(peer_id_hex) {
            return None;
        }
        match frame {
            WireFrame::ProfilePacket(packet) => {
                if hex::encode(packet.node_id) != peer_id_hex {
                    return None;
                }
                if verify_profile_packet(&packet).is_err() {
                    return None;
                }
                let avatar_path = self.persist_peer_media(
                    peer_id_hex,
                    "avatar",
                    &packet.avatar_blake3,
                    &packet.avatar_bytes,
                );
                let banner_path = self.persist_peer_media(
                    peer_id_hex,
                    "banner",
                    &packet.banner_blake3,
                    &packet.banner_bytes,
                );
                let status = if packet.presence_status.is_empty() {
                    "online".to_string()
                } else {
                    packet.presence_status.clone()
                };
                let peer = PeerRecord {
                    node_id: peer_id_hex.to_string(),
                    x25519_pub: hex::encode(packet.x25519_pub),
                    member_number: packet.member_number,
                    username: packet.username,
                    display_name: packet.display_name,
                    pronouns: packet.pronouns,
                    bio: packet.bio,
                    presence_status: status.clone(),
                    custom_status: packet.custom_status,
                    avatar_path,
                    banner_path,
                    joined_at_ms: packet.joined_at_ms,
                    last_seen_ms: now_ms(),
                    relay_url: String::new(),
                    is_online: status != "offline",
                    is_blocked: false,
                };
                self.peer_heartbeats.write().insert(peer_id_hex.to_string(), now_ms());
                if self.storage.upsert_peer(&peer).is_ok() {
                    let _ = self.storage.ensure_dm_conversation(
                        &self.identity.node_id_hex(),
                        peer_id_hex,
                        &peer.display_name,
                        now_ms(),
                    );
                    self.emit_event(CoreEventDto {
                        kind: "peer_updated",
                        conversation_id: "",
                        peer_node_id: peer_id_hex,
                        sender_node_id: peer_id_hex,
                        message_id: "",
                        is_typing: false,
                        transfer_id: "",
                        bytes_transferred: 0,
                        total_bytes: 0,
                        status: &status,
                    });
                }
                None
            }
            WireFrame::ChatEnvelope(env) => {
                if hex::encode(env.sender_node_id) != peer_id_hex {
                    return None;
                }
                if verify_envelope_signature(&env).is_err() {
                    return None;
                }
                let Ok(plaintext) = self.identity.open_pairwise_message(&env) else {
                    return None;
                };
                self.handle_decrypted_message(peer_id_hex, &env, &plaintext);
                None
            }
            WireFrame::DeleteMessage(del) => {
                if hex::encode(del.sender_node_id) != peer_id_hex {
                    return None;
                }
                if verify_delete_message(&del).is_err() {
                    return None;
                }
                let Ok(Some((owner_id, conv_id, kind, _))) =
                    self.storage.get_message_owner_info(&del.message_id)
                else {
                    return None;
                };
                // Enforce strict sender ownership & disallow deleting call logs.
                if owner_id != peer_id_hex || kind == "call_log" {
                    return None;
                }
                if let Ok(maybe_path) = self.storage.wipe_deleted_message(
                    &del.message_id,
                    del.delete_attachment,
                    del.deleted_at_ms,
                ) {
                    if let Some(path) = maybe_path {
                        let _ = std::fs::remove_file(&path);
                        let _ = std::fs::remove_file(format!("{path}.part"));
                    }
                    self.emit_event(CoreEventDto {
                        kind: "message_updated",
                        conversation_id: &conv_id,
                        peer_node_id: peer_id_hex,
                        sender_node_id: peer_id_hex,
                        message_id: &del.message_id,
                        is_typing: false,
                        transfer_id: "",
                        bytes_transferred: 0,
                        total_bytes: 0,
                        status: "deleted",
                    });
                }
                None
            }
            WireFrame::GroupInvite(invite) => {
                let creator_hex = hex::encode(invite.creator_node_id);
                if creator_hex != peer_id_hex {
                    return None;
                }
                if self.identity.open_group_invite(&invite).is_err() {
                    return None;
                }
                let members: Vec<String> = invite.member_node_ids.iter().map(hex::encode).collect();
                let _ = self.storage.create_group_conversation(
                    &invite.conversation_id,
                    &invite.title,
                    &invite.topic,
                    &creator_hex,
                    "",
                    &members,
                    invite.created_at_ms,
                );
                self.emit_event(CoreEventDto {
                    kind: "message_received",
                    conversation_id: &invite.conversation_id,
                    peer_node_id: peer_id_hex,
                    sender_node_id: &creator_hex,
                    message_id: "",
                    is_typing: false,
                    transfer_id: "",
                    bytes_transferred: 0,
                    total_bytes: 0,
                    status: "group_invited",
                });
                None
            }
            WireFrame::FileChunkRequest(req) => {
                let resp = serve_chunk_request(&self.storage, &req).ok()?;
                if let Ok(Some(updated)) =
                    mark_outgoing_chunk_served(&self.storage, &resp.transfer_id, resp.data.len())
                {
                    self.emit_event(CoreEventDto {
                        kind: "transfer_progress",
                        conversation_id: &updated.conversation_id,
                        peer_node_id: peer_id_hex,
                        sender_node_id: "",
                        message_id: &updated.message_id,
                        is_typing: false,
                        transfer_id: &updated.id,
                        bytes_transferred: updated.bytes_transferred,
                        total_bytes: updated.total_bytes,
                        status: &updated.status,
                    });
                }
                Some(WireFrame::FileChunkResponse(resp))
            }
            WireFrame::FileChunkResponse(_) => None,
            WireFrame::ReadReceipt(receipt) => {
                if hex::encode(receipt.reader_node_id) != peer_id_hex {
                    return None;
                }
                if verify_read_receipt(&receipt).is_ok() {
                    let _ = self
                        .storage
                        .update_message_status(&receipt.message_id, "read");
                    self.emit_event(CoreEventDto {
                        kind: "read_receipt",
                        conversation_id: &receipt.conversation_id,
                        peer_node_id: peer_id_hex,
                        sender_node_id: peer_id_hex,
                        message_id: &receipt.message_id,
                        is_typing: false,
                        transfer_id: "",
                        bytes_transferred: 0,
                        total_bytes: 0,
                        status: "read",
                    });
                }
                None
            }
            WireFrame::ScreenFrame(pkt) => {
                if hex::encode(pkt.sender_node_id) != peer_id_hex {
                    return None;
                }
                let updated = self.voice.mark_remote_screen_active(true);
                let json_ev = serde_json::json!({
                    "type": "screen_frame",
                    "conversation_id": pkt.conversation_id,
                    "sender_node_id": peer_id_hex,
                    "codec": pkt.codec,
                    "width": pkt.width,
                    "height": pkt.height,
                    "is_keyframe": pkt.is_keyframe,
                    "timestamp_us": pkt.timestamp_us,
                    "nal_b64": B64.encode(&pkt.nal_bytes),
                });
                (self.events)(json_ev.to_string());
                self.emit_call_state(&updated);
                None
            }
        }
    }

    fn handle_decrypted_message(
        self: &Arc<Self>,
        peer_id_hex: &str,
        env: &EncryptedChatEnvelope,
        plaintext: &[u8],
    ) {
        let conv_id = if env.conversation_kind == "dm" {
            let peer_title = self
                .storage
                .get_peer(peer_id_hex)
                .ok()
                .flatten()
                .map(|p| p.display_name)
                .unwrap_or_else(|| peer_id_hex[..8].to_string());
            self.storage
                .ensure_dm_conversation(&self.identity.node_id_hex(), peer_id_hex, &peer_title, env.timestamp_ms)
                .unwrap_or_else(|_| env.conversation_id.clone())
        } else {
            env.conversation_id.clone()
        };

        match env.msg_kind.as_str() {
            "reaction" => {
                if let Ok(rp) = serde_json::from_slice::<ReactionPayload>(plaintext) {
                    let _ = self.storage.set_reaction_from_peer(
                        &rp.message_id,
                        peer_id_hex,
                        &rp.emoji,
                        rp.added,
                        env.timestamp_ms,
                    );
                    self.emit_event(CoreEventDto {
                        kind: "reaction_updated",
                        conversation_id: &conv_id,
                        peer_node_id: peer_id_hex,
                        sender_node_id: peer_id_hex,
                        message_id: &rp.message_id,
                        is_typing: false,
                        transfer_id: "",
                        bytes_transferred: 0,
                        total_bytes: 0,
                        status: "",
                    });
                }
            }
            "file_offer" => {
                if let Ok(offer) = serde_json::from_slice::<FileOfferPayload>(plaintext) {
                    if init_or_resume_incoming_transfer(
                        &self.storage,
                        &offer.transfer_id,
                        &conv_id,
                        &env.msg_id,
                        &offer.file_name,
                        &offer.mime_type,
                        offer.total_bytes,
                        offer.chunk_size.max(DEFAULT_CHUNK_SIZE.min(offer.chunk_size)),
                        &offer.blake3_root,
                        &self.media_dir,
                    )
                    .is_ok()
                    {
                        let body = if offer.caption.is_empty() {
                            format!("Shared file: {}", offer.file_name)
                        } else {
                            offer.caption.clone()
                        };
                        let _ = self.storage.insert_message(
                            &env.msg_id,
                            &conv_id,
                            peer_id_hex,
                            env.reply_to_id.as_deref(),
                            &body,
                            "file",
                            Some(&offer.transfer_id),
                            "delivered",
                            env.timestamp_ms,
                            true,
                        );
                        self.emit_event(CoreEventDto {
                            kind: "message_received",
                            conversation_id: &conv_id,
                            peer_node_id: peer_id_hex,
                            sender_node_id: peer_id_hex,
                            message_id: &env.msg_id,
                            is_typing: false,
                            transfer_id: &offer.transfer_id,
                            bytes_transferred: 0,
                            total_bytes: offer.total_bytes,
                            status: "downloading",
                        });

                        let node = Arc::clone(self);
                        let p_id = peer_id_hex.to_string();
                        let t_id = offer.transfer_id;
                        let c_id = conv_id;
                        let m_id = env.msg_id.clone();
                        let root = offer.blake3_root;
                        tokio::spawn(async move {
                            node.pull_transfer_from_peer(p_id, t_id, c_id, m_id, root)
                                .await;
                        });
                    }
                }
            }
            _ => {
                let body = String::from_utf8_lossy(plaintext).into_owned();
                let _ = self.storage.insert_message(
                    &env.msg_id,
                    &conv_id,
                    peer_id_hex,
                    env.reply_to_id.as_deref(),
                    &body,
                    &env.msg_kind,
                    None,
                    "delivered",
                    env.timestamp_ms,
                    true,
                );
                self.emit_event(CoreEventDto {
                    kind: "message_received",
                    conversation_id: &conv_id,
                    peer_node_id: peer_id_hex,
                    sender_node_id: peer_id_hex,
                    message_id: &env.msg_id,
                    is_typing: false,
                    transfer_id: "",
                    bytes_transferred: 0,
                    total_bytes: 0,
                    status: "delivered",
                });
            }
        }
    }

    fn handle_datagram(&self, peer_id_hex: &str, dgram: EphemeralDatagram) {
        if self.is_blocked(peer_id_hex) {
            return;
        }
        match dgram {
            EphemeralDatagram::Typing {
                conversation_id,
                sender_node_id,
                is_typing,
                ..
            } => {
                if hex::encode(sender_node_id) != peer_id_hex {
                    return;
                }
                self.emit_event(CoreEventDto {
                    kind: "typing",
                    conversation_id: &conversation_id,
                    peer_node_id: peer_id_hex,
                    sender_node_id: peer_id_hex,
                    message_id: "",
                    is_typing,
                    transfer_id: "",
                    bytes_transferred: 0,
                    total_bytes: 0,
                    status: "",
                });
            }
            EphemeralDatagram::PresenceHeartbeat {
                sender_node_id,
                status,
                custom_status,
                sent_at_ms,
                signature,
            } => {
                if hex::encode(sender_node_id) != peer_id_hex {
                    return;
                }
                if verify_presence_heartbeat(
                    &sender_node_id,
                    &status,
                    &custom_status,
                    sent_at_ms,
                    &signature,
                )
                .is_err()
                {
                    return;
                }
                let normalized = normalize_presence_status(&status);
                if normalized == "offline" {
                    self.peer_heartbeats.write().remove(peer_id_hex);
                } else {
                    self.peer_heartbeats
                        .write()
                        .insert(peer_id_hex.to_string(), now_ms());
                }
                let _ = self.storage.update_peer_presence(
                    peer_id_hex,
                    normalized,
                    &custom_status,
                    now_ms(),
                );
                self.emit_event(CoreEventDto {
                    kind: "peer_updated",
                    conversation_id: "",
                    peer_node_id: peer_id_hex,
                    sender_node_id: peer_id_hex,
                    message_id: "",
                    is_typing: false,
                    transfer_id: "",
                    bytes_transferred: 0,
                    total_bytes: 0,
                    status: normalized,
                });
            }
            EphemeralDatagram::VoiceOpus {
                sender_node_id,
                muted,
                deafened,
                opus_frame,
                ..
            } => {
                if hex::encode(sender_node_id) != peer_id_hex {
                    return;
                }
                let name = self
                    .storage
                    .get_peer(peer_id_hex)
                    .ok()
                    .flatten()
                    .map(|p| p.display_name)
                    .unwrap_or_else(|| peer_id_hex[..8].to_string());
                let st = self.voice.update_remote_participant(
                    peer_id_hex,
                    &name,
                    true,
                    muted,
                    deafened,
                    false,
                    !muted && !opus_frame.is_empty(),
                );
                if !muted && !opus_frame.is_empty() {
                    self.voice.push_remote_opus_frame(&opus_frame);
                }
                self.emit_call_state(&st);
            }
            EphemeralDatagram::CallStateSync {
                sender_node_id,
                in_call,
                muted,
                deafened,
                screen_sharing,
                ..
            } => {
                if hex::encode(sender_node_id) != peer_id_hex {
                    return;
                }
                let name = self
                    .storage
                    .get_peer(peer_id_hex)
                    .ok()
                    .flatten()
                    .map(|p| p.display_name)
                    .unwrap_or_else(|| peer_id_hex[..8].to_string());
                let st = self.voice.update_remote_participant(
                    peer_id_hex,
                    &name,
                    in_call,
                    muted,
                    deafened,
                    screen_sharing,
                    false,
                );
                self.emit_call_state(&st);
            }
        }
    }

    async fn send_my_profile_over(&self, conn: &Connection) -> Result<()> {
        let Some(profile) = self.storage.get_local_profile()? else {
            return Ok(());
        };
        let avatar_bytes = read_optional_media(&profile.avatar_path, 512 * 1024);
        let banner_bytes = read_optional_media(&profile.banner_path, 1024 * 1024);
        let avatar_blake3 = if avatar_bytes.is_empty() {
            String::new()
        } else {
            blake3::hash(&avatar_bytes).to_hex().to_string()
        };
        let banner_blake3 = if banner_bytes.is_empty() {
            String::new()
        } else {
            blake3::hash(&banner_bytes).to_hex().to_string()
        };

        let packet = self.identity.sign_profile(SignedProfilePacket {
            node_id: self.identity.ed25519_public(),
            x25519_pub: self.identity.x25519_public(),
            member_number: profile.member_number,
            username: profile.username,
            display_name: profile.display_name,
            pronouns: profile.pronouns,
            bio: profile.bio,
            presence_status: profile.presence_status,
            custom_status: profile.custom_status,
            joined_at_ms: profile.joined_at_ms,
            updated_at_ms: profile.updated_at_ms,
            avatar_blake3,
            avatar_bytes,
            banner_blake3,
            banner_bytes,
            signature: [0u8; 64],
        });

        let frame = encode_wire_frame(&WireFrame::ProfilePacket(packet))?;
        send_framed_bi(conn, &frame).await
    }

    async fn send_presence_over(&self, conn: &Connection) -> Result<()> {
        let Some(profile) = self.storage.get_local_profile()? else {
            return Ok(());
        };
        let dgram = self.identity.sign_presence_heartbeat(
            profile.presence_status,
            profile.custom_status,
            now_ms(),
        );
        let bytes = encode_datagram(&dgram)?;
        conn.send_datagram(Bytes::from(bytes))
            .map_err(|e| LibreChatError::Network(format!("presence datagram failed: {e}")))?;
        Ok(())
    }

    fn persist_peer_media(&self, peer_id: &str, kind: &str, hash: &str, bytes: &[u8]) -> String {
        if bytes.is_empty() || hash.is_empty() {
            return String::new();
        }
        let dir = self.media_dir.join("peers");
        if std::fs::create_dir_all(&dir).is_err() {
            return String::new();
        }
        let short_id: String = peer_id.chars().take(12).collect();
        let short_hash: String = hash.chars().take(12).collect();
        let path = dir.join(format!("{short_id}_{kind}_{short_hash}.img"));
        if !path.exists() && std::fs::write(&path, bytes).is_err() {
            return String::new();
        }
        path.to_string_lossy().into_owned()
    }

    fn emit_event(&self, ev: CoreEventDto<'_>) {
        if let Ok(text) = serde_json::to_string(&ev) {
            (self.events)(text);
        }
    }

    fn emit_call_state(&self, st: &crate::voice::CallStateSnapshot) {
        let ev = serde_json::json!({
            "type": "call_state",
            "conversation_id": st.conversation_id,
            "call_state": st,
        });
        (self.events)(ev.to_string());
    }
}

pub fn normalize_presence_status(raw: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "online" => "online",
        "idle" => "idle",
        "dnd" | "do_not_disturb" => "dnd",
        _ => "offline",
    }
}

async fn send_framed_bi(conn: &Connection, bytes: &[u8]) -> Result<()> {
    let (mut send, _recv) = conn
        .open_bi()
        .await
        .map_err(|e| LibreChatError::Network(format!("open_bi failed: {e}")))?;
    send.write_all(bytes)
        .await
        .map_err(|e| LibreChatError::Network(format!("stream write failed: {e}")))?;
    send.finish()
        .map_err(|e| LibreChatError::Network(format!("stream finish failed: {e}")))?;
    Ok(())
}

fn read_optional_media(path: &str, max_bytes: usize) -> Vec<u8> {
    if path.is_empty() {
        return Vec::new();
    }
    let Ok(meta) = std::fs::metadata(path) else {
        return Vec::new();
    };
    if meta.len() as usize > max_bytes {
        return Vec::new();
    }
    std::fs::read(path).unwrap_or_default()
}

pub fn hex_to_array32(hex_str: &str) -> Result<[u8; 32]> {
    let bytes = hex::decode(hex_str.trim())
        .map_err(|e| LibreChatError::InvalidInput(format!("invalid hex key: {e}")))?;
    if bytes.len() != 32 {
        return Err(LibreChatError::InvalidInput(format!(
            "expected 32-byte key, got {}",
            bytes.len()
        )));
    }
    let mut out = [0u8; 32];
    out.copy_from_slice(&bytes);
    Ok(out)
}
