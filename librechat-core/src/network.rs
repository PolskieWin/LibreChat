use std::collections::{HashMap, HashSet, VecDeque};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use bytes::Bytes;
use iroh::endpoint::{presets, Connection, QuicTransportConfig, SendStream, VarInt};
use iroh::{Endpoint, EndpointAddr, EndpointId, PublicKey, TransportAddr};
use parking_lot::{Mutex, RwLock};
use serde::{Deserialize, Serialize};
use tokio::sync::{Mutex as AsyncMutex, Notify};
use tokio::task::JoinSet;

use crate::crypto::{
    now_ms, verify_delete_message, verify_envelope_signature, verify_friend_action,
    verify_presence_heartbeat, verify_profile_packet, verify_read_receipt,
    verify_server_join_request, verify_server_manifest, verify_server_role_update,
    verify_server_sync_request, SovereignIdentity,
};
use crate::error::{LibreChatError, Result};
use crate::storage::{LocalProfile, PeerRecord, Storage};
use crate::transfer::{
    apply_incoming_chunk, init_or_resume_incoming_transfer, mark_outgoing_chunk_served,
    missing_chunk_indices, serve_chunk_request, DEFAULT_CHUNK_SIZE,
};
use crate::voice::VoiceEngine;
use crate::wire::{
    decode_datagram, decode_wire_frame, encode_datagram, encode_wire_frame, CallStatePacket,
    EncryptedChatEnvelope, EphemeralDatagram, FileChunkRequest, ScreenSharePacket,
    SignedProfilePacket, SignedServerManifest, WireFrame, MAX_DATAGRAM_BYTES,
    MAX_WIRE_FRAME_BYTES,
};

pub const LIBRECHAT_ALPN: &[u8] = b"polskiewin/librechat/1";
const TICKET_PREFIX: &str = "LC1:";
const PRESENCE_TIMEOUT_MS: i64 = 15_000;
const UNI_TAG_WIRE: u8 = b'W';
const UNI_TAG_DATAGRAM: u8 = b'D';
const UNI_TAG_VOICE_STREAM: u8 = b'V';
const PRIO_CALL_CTRL: i32 = 10;
const PRIO_VOICE: i32 = 8;
const PRIO_DEFAULT: i32 = 0;
const PRIO_SCREEN: i32 = -5;
const DATAGRAM_HEALTH_TTL_MS: i64 = 4_500;
const TRANSFER_PIPELINE_WINDOW: usize = 6;

pub type EventCallback = Arc<dyn Fn(String) + Send + Sync>;
pub type ScreenFrameCallback = Arc<dyn Fn(&str, u32, u32, bool, i64, &[u8]) + Send + Sync>;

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
pub struct ServerBackfillPayload {
    pub msg_id: String,
    pub channel_id: String,
    pub sender_node_id: String,
    pub reply_to_id: Option<String>,
    pub body: String,
    pub msg_kind: String,
    pub timestamp_ms: i64,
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

struct ScreenTxJob {
    conversation_id: String,
    is_keyframe: bool,
    encoded: Vec<u8>,
}

struct ScreenTxQueue {
    jobs: Mutex<VecDeque<ScreenTxJob>>,
    notify: Notify,
}

impl ScreenTxQueue {
    fn new() -> Self {
        Self {
            jobs: Mutex::new(VecDeque::with_capacity(8)),
            notify: Notify::new(),
        }
    }

    async fn pop_next(&self, running: &AtomicBool) -> Option<ScreenTxJob> {
        loop {
            if !running.load(Ordering::Acquire) {
                return None;
            }
            if let Some(job) = self.jobs.lock().pop_front() {
                return Some(job);
            }
            let _ = tokio::time::timeout(Duration::from_millis(250), self.notify.notified()).await;
        }
    }
}

pub struct P2pNode {
    endpoint: Endpoint,
    runtime: tokio::runtime::Handle,
    identity: Arc<SovereignIdentity>,
    storage: Storage,
    media_dir: PathBuf,
    voice: Arc<VoiceEngine>,
    events: EventCallback,
    screen_frames: Arc<RwLock<Option<ScreenFrameCallback>>>,
    connections: Arc<RwLock<HashMap<String, Connection>>>,
    peer_addrs: Arc<RwLock<HashMap<String, EndpointAddr>>>,
    blocked_peers: Arc<RwLock<HashSet<String>>>,
    peer_heartbeats: Arc<RwLock<HashMap<String, i64>>>,
    peer_datagram_pong_ms: Arc<RwLock<HashMap<String, i64>>>,
    remote_screen_seqs: Arc<RwLock<HashMap<(String, String), u64>>>,
    connect_lock: Arc<AsyncMutex<()>>,
    screen_queue: Arc<ScreenTxQueue>,
    hide_ip: bool,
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
        screen_frames: Option<ScreenFrameCallback>,
    ) -> Result<Arc<Self>> {
        let transport_cfg = QuicTransportConfig::builder()
            .keep_alive_interval(Duration::from_secs(4))
            .default_path_keep_alive_interval(Duration::from_secs(4))
            .max_concurrent_bidi_streams(VarInt::from_u32(128))
            .max_concurrent_uni_streams(VarInt::from_u32(256))
            .stream_receive_window(VarInt::from_u32(4 * 1024 * 1024))
            .receive_window(VarInt::from_u32(16 * 1024 * 1024))
            .send_window(16 * 1024 * 1024)
            .datagram_receive_buffer_size(Some(2 * 1024 * 1024))
            .datagram_send_buffer_size(2 * 1024 * 1024)
            .build();

        let hide_ip = storage.get_hide_ip().unwrap_or(true);
        let mut builder = Endpoint::builder(presets::N0)
            .secret_key(identity.iroh_secret_key())
            .alpns(vec![LIBRECHAT_ALPN.to_vec()])
            .transport_config(transport_cfg);
        if hide_ip {
            builder = builder
                .clear_ip_transports()
                .addr_filter(iroh::address_lookup::AddrFilter::relay_only())
                .relay_mode(iroh::RelayMode::Default);
        }
        let endpoint = builder
            .bind()
            .await
            .map_err(|e| LibreChatError::Network(format!("iroh bind failed: {e}")))?;

        // Give iroh a brief window to discover its home relay before initial tickets are read.
        let _ = tokio::time::timeout(Duration::from_millis(1200), endpoint.online()).await;

        let blocked: HashSet<String> = storage
            .list_blocked_node_ids()
            .unwrap_or_default()
            .into_iter()
            .collect();

        let screen_queue = Arc::new(ScreenTxQueue::new());

        let node = Arc::new(Self {
            endpoint,
            runtime: tokio::runtime::Handle::current(),
            identity,
            storage,
            media_dir,
            voice,
            events,
            screen_frames: Arc::new(RwLock::new(screen_frames)),
            connections: Arc::new(RwLock::new(HashMap::new())),
            peer_addrs: Arc::new(RwLock::new(HashMap::new())),
            blocked_peers: Arc::new(RwLock::new(blocked)),
            peer_heartbeats: Arc::new(RwLock::new(HashMap::new())),
            peer_datagram_pong_ms: Arc::new(RwLock::new(HashMap::new())),
            remote_screen_seqs: Arc::new(RwLock::new(HashMap::new())),
            connect_lock: Arc::new(AsyncMutex::new(())),
            screen_queue,
            hide_ip,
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

        let screen_node = Arc::clone(&node);
        tokio::spawn(async move {
            screen_node.screen_tx_loop().await;
        });

        let presence_node = Arc::clone(&node);
        tokio::spawn(async move {
            presence_node.presence_loop().await;
        });

        let online_node = Arc::clone(&node);
        tokio::spawn(async move {
            online_node.endpoint.online().await;
            online_node.emit_event(CoreEventDto {
                kind: "endpoint_ready",
                conversation_id: "",
                peer_node_id: "",
                sender_node_id: "",
                message_id: "",
                is_typing: false,
                transfer_id: "",
                bytes_transferred: 0,
                total_bytes: 0,
                status: "online",
            });
        });

        Ok(node)
    }

    pub fn set_screen_frame_callback(&self, cb: ScreenFrameCallback) {
        *self.screen_frames.write() = Some(cb);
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
        self.screen_queue.notify.notify_waiters();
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
        let raw_addr = self.endpoint.addr();
        let endpoint_addr = if self.hide_ip {
            let relays: Vec<TransportAddr> = raw_addr
                .relay_urls()
                .cloned()
                .map(TransportAddr::Relay)
                .collect();
            EndpointAddr::from_parts(raw_addr.id, relays)
        } else {
            raw_addr
        };
        let ticket = PeerTicket {
            node_id: profile.node_id.clone(),
            x25519_pub: profile.x25519_pub.clone(),
            username: profile.username.clone(),
            display_name: profile.display_name.clone(),
            endpoint_addr,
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
            accent_color: String::new(),
            platform: String::new(),
            presence_status: "offline".to_string(),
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
            joined_at_ms: 0,
            last_seen_ms: now_ms(),
            relay_url,
            is_online: false,
            is_blocked: false,
            friend_status: "none".to_string(),
        };
        self.storage.upsert_peer(&peer)?;
        self.peer_addrs
            .write()
            .insert(ticket.node_id.clone(), ticket.endpoint_addr.clone());

        if let Ok(Ok(conn)) =
            tokio::time::timeout(Duration::from_secs(6), self.ensure_connection(&ticket.node_id)).await
        {
            let _ = self.send_my_profile_over(&conn).await;
            let _ = self.send_presence_over(&conn).await;
        }
        Ok(self.storage.get_peer(&ticket.node_id)?.unwrap_or(peer))
    }

    pub fn is_peer_online(&self, node_id: &str) -> bool {
        if self.is_blocked(node_id) {
            return false;
        }
        self.connections
            .read()
            .get(node_id)
            .is_some_and(|c| c.close_reason().is_none())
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
        self.send_wire_to_peer_prio(peer_node_id, frame, PRIO_DEFAULT)
            .await
    }

    pub async fn send_wire_to_peer_and_reply(
        self: &Arc<Self>,
        peer_node_id: &str,
        frame: &WireFrame,
    ) -> Result<Option<WireFrame>> {
        if self.is_blocked(peer_node_id) {
            return Err(LibreChatError::Auth("peer is blocked".into()));
        }
        let bytes = encode_wire_frame(frame)?;
        let conn = self.ensure_connection(peer_node_id).await?;
        send_framed_bi_with_reply(&conn, &bytes, PRIO_DEFAULT).await
    }

    pub async fn send_wire_to_peer_prio(
        self: &Arc<Self>,
        peer_node_id: &str,
        frame: &WireFrame,
        priority: i32,
    ) -> Result<()> {
        if self.is_blocked(peer_node_id) {
            return Err(LibreChatError::Auth("peer is blocked".into()));
        }
        let bytes = encode_wire_frame(frame)?;
        let conn = self.ensure_connection(peer_node_id).await?;
        match send_framed_bi_prio(&conn, &bytes, priority).await {
            Ok(()) => Ok(()),
            Err(first_err) => {
                // Evict stale connection handle and retry once with a fresh QUIC connection.
                {
                    let mut map = self.connections.write();
                    if map
                        .get(peer_node_id)
                        .is_some_and(|c| c.stable_id() == conn.stable_id())
                    {
                        map.remove(peer_node_id);
                    }
                }
                if let Ok(fresh) = self.ensure_connection(peer_node_id).await {
                    send_framed_bi_prio(&fresh, &bytes, priority).await
                } else {
                    Err(first_err)
                }
            }
        }
    }

    pub async fn send_typing_to_peer(
        self: &Arc<Self>,
        peer_node_id: &str,
        dgram: &EphemeralDatagram,
    ) -> Result<()> {
        if self.is_blocked(peer_node_id) {
            return Ok(());
        }
        let encoded = encode_datagram(dgram)?;
        let now = now_ms();
        let existing_conn = self
            .connections
            .read()
            .get(peer_node_id)
            .filter(|c| c.close_reason().is_none())
            .cloned();
        let conn = match existing_conn {
            Some(c) => c,
            None => match tokio::time::timeout(Duration::from_secs(3), self.ensure_connection(peer_node_id)).await {
                Ok(Ok(c)) => c,
                _ => return Err(LibreChatError::Network("typing peer unreachable".into())),
            },
        };
        let dgram_ok = self
            .peer_datagram_pong_ms
            .read()
            .get(peer_node_id)
            .is_some_and(|ts| now - *ts <= DATAGRAM_HEALTH_TTL_MS)
            && conn.max_datagram_size().is_some_and(|max| encoded.len() <= max);
        if dgram_ok && conn.send_datagram(Bytes::from(encoded.clone())).is_ok() {
            return Ok(());
        }
        send_uni_payload(
            &conn,
            UNI_TAG_DATAGRAM,
            &encoded,
            PRIO_CALL_CTRL,
            Duration::from_millis(600),
        )
        .await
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
            map.get(peer_node_id)
                .filter(|c| c.close_reason().is_none())
                .cloned()
        };
        let Some(conn) = conn else {
            return Err(LibreChatError::Network("no live connection for datagram".into()));
        };
        let bytes = encode_datagram(dgram)?;
        conn.send_datagram(Bytes::from(bytes))
            .map_err(|e| LibreChatError::Network(format!("datagram send failed: {e}")))?;
        Ok(())
    }

    pub async fn send_datagram_or_dial(
        self: &Arc<Self>,
        peer_node_id: &str,
        dgram: &EphemeralDatagram,
    ) -> Result<()> {
        if self.send_datagram_to_peer(peer_node_id, dgram).await.is_ok() {
            return Ok(());
        }
        let conn = tokio::time::timeout(Duration::from_secs(4), self.ensure_connection(peer_node_id))
            .await
            .map_err(|_| LibreChatError::Network("call peer connect timed out".into()))??;
        let bytes = encode_datagram(dgram)?;
        conn.send_datagram(Bytes::from(bytes))
            .map_err(|e| LibreChatError::Network(format!("datagram send failed: {e}")))?;
        Ok(())
    }

    pub async fn broadcast_call_state(self: &Arc<Self>) {
        let st = self.voice.snapshot();
        if !st.active {
            return;
        }
        let Ok(members) = self.storage.list_conversation_members(&st.conversation_id) else {
            return;
        };
        let my_id = self.identity.node_id_hex();
        let ts = now_ms();
        let pkt = CallStatePacket {
            call_id: st.call_id.clone(),
            conversation_id: st.conversation_id.clone(),
            sender_node_id: self.identity.ed25519_public(),
            in_call: st.active,
            muted: st.muted,
            deafened: st.deafened,
            screen_sharing: st.screen_sharing,
            updated_at_ms: ts,
        };
        let wire_frame = WireFrame::CallStateSync(pkt);
        let dgram = EphemeralDatagram::CallStateSync {
            call_id: st.call_id,
            conversation_id: st.conversation_id,
            sender_node_id: self.identity.ed25519_public(),
            in_call: st.active,
            muted: st.muted,
            deafened: st.deafened,
            screen_sharing: st.screen_sharing,
            updated_at_ms: ts,
        };
        for m in members {
            if m != my_id && !self.is_blocked(&m) {
                let node = Arc::clone(self);
                let wf = wire_frame.clone();
                let dg = dgram.clone();
                tokio::spawn(async move {
                    let _ = node.send_datagram_to_peer(&m, &dg).await;
                    let _ = node.send_wire_to_peer_prio(&m, &wf, PRIO_CALL_CTRL).await;
                });
            }
        }
    }

    pub async fn send_call_end_sync(self: &Arc<Self>, call_id: &str, conversation_id: &str) {
        let Ok(members) = self.storage.list_conversation_members(conversation_id) else {
            return;
        };
        let my_id = self.identity.node_id_hex();
        let ts = now_ms();
        let pkt = CallStatePacket {
            call_id: call_id.to_string(),
            conversation_id: conversation_id.to_string(),
            sender_node_id: self.identity.ed25519_public(),
            in_call: false,
            muted: true,
            deafened: false,
            screen_sharing: false,
            updated_at_ms: ts,
        };
        let wire_frame = WireFrame::CallStateSync(pkt);
        let dgram = EphemeralDatagram::CallStateSync {
            call_id: call_id.to_string(),
            conversation_id: conversation_id.to_string(),
            sender_node_id: self.identity.ed25519_public(),
            in_call: false,
            muted: true,
            deafened: false,
            screen_sharing: false,
            updated_at_ms: ts,
        };
        for m in members {
            if m != my_id && !self.is_blocked(&m) {
                let _ = self.send_datagram_to_peer(&m, &dgram).await;
                let _ = self.send_wire_to_peer_prio(&m, &wire_frame, PRIO_CALL_CTRL).await;
            }
        }
    }

    pub fn enqueue_screen_frame_sync(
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
        if !st.active || !st.screen_sharing {
            return Ok(());
        }
        // Hold queue lock across seq assignment + push so keyframes and P-frame deltas remain
        // strictly ordered; skip excess trailing P-frames rather than corrupting reference chains.
        let mut jobs = self.screen_queue.jobs.lock();
        if !is_keyframe && jobs.len() >= 8 {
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
        if is_keyframe {
            jobs.clear();
        }
        jobs.push_back(ScreenTxJob {
            conversation_id: conversation_id.to_string(),
            is_keyframe,
            encoded,
        });
        drop(jobs);
        self.screen_queue.notify.notify_one();
        Ok(())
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
        self.enqueue_screen_frame_sync(
            conversation_id,
            codec,
            width,
            height,
            is_keyframe,
            timestamp_us,
            nal_bytes,
        )
    }

    async fn screen_tx_loop(self: Arc<Self>) {
        while let Some(job) = self.screen_queue.pop_next(&self.running).await {
            let Ok(members) = self.storage.list_conversation_members(&job.conversation_id) else {
                continue;
            };
            let my_id = self.identity.node_id_hex();
            let timeout = if job.is_keyframe {
                Duration::from_millis(4000)
            } else {
                Duration::from_millis(1500)
            };
            for m in members {
                if m == my_id || self.is_blocked(&m) {
                    continue;
                }
                let maybe_conn = self
                    .connections
                    .read()
                    .get(&m)
                    .filter(|c| c.close_reason().is_none())
                    .cloned();
                let conn = match maybe_conn {
                    Some(c) => c,
                    None => match tokio::time::timeout(Duration::from_secs(2), self.ensure_connection(&m)).await {
                        Ok(Ok(c)) => c,
                        _ => continue,
                    },
                };
                if send_uni_payload(&conn, UNI_TAG_WIRE, &job.encoded, PRIO_SCREEN, timeout)
                    .await
                    .is_err()
                    && conn.close_reason().is_some()
                {
                    let mut map = self.connections.write();
                    if map.get(&m).is_some_and(|c| c.stable_id() == conn.stable_id()) {
                        map.remove(&m);
                    }
                }
            }
        }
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
        let mut last_emit_ms: i64 = 0;
        loop {
            let ft = match self.storage.get_file_transfer(&transfer_id) {
                Ok(Some(ft)) => ft,
                _ => return,
            };
            if ft.status == "completed" {
                return;
            }
            let initial_missing = missing_chunk_indices(&ft, 64);
            if initial_missing.is_empty() {
                return;
            }
            let conn = match self.ensure_connection(&peer_node_id).await {
                Ok(c) => c,
                Err(_) => {
                    tokio::time::sleep(Duration::from_secs(2)).await;
                    if !self.running.load(Ordering::Acquire) {
                        return;
                    }
                    continue;
                }
            };

            let mut queue_iter = initial_missing.into_iter();
            let mut in_flight = JoinSet::new();
            let mut had_transport_err = false;

            for _ in 0..TRANSFER_PIPELINE_WINDOW {
                if let Some(chunk_idx) = queue_iter.next() {
                    let req = WireFrame::FileChunkRequest(FileChunkRequest {
                        transfer_id: transfer_id.clone(),
                        conversation_id: conversation_id.clone(),
                        message_id: message_id.clone(),
                        blake3_root: blake3_root.clone(),
                        chunk_index: chunk_idx,
                    });
                    if let Ok(req_bytes) = encode_wire_frame(&req) {
                        let c = conn.clone();
                        in_flight.spawn(async move {
                            fetch_chunk_over_conn(&c, req_bytes).await
                        });
                    }
                }
            }

            while let Some(res) = in_flight.join_next().await {
                match res {
                    Ok(Ok(resp)) => {
                        if let Ok(updated) = apply_incoming_chunk(&self.storage, &resp) {
                            let now = now_ms();
                            if updated.status == "completed" || now - last_emit_ms >= 150 {
                                last_emit_ms = now;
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
                            if updated.status == "completed" {
                                in_flight.abort_all();
                                return;
                            }
                        }
                        if let Some(next_idx) = queue_iter.next() {
                            let req = WireFrame::FileChunkRequest(FileChunkRequest {
                                transfer_id: transfer_id.clone(),
                                conversation_id: conversation_id.clone(),
                                message_id: message_id.clone(),
                                blake3_root: blake3_root.clone(),
                                chunk_index: next_idx,
                            });
                            if let Ok(req_bytes) = encode_wire_frame(&req) {
                                let c = conn.clone();
                                in_flight.spawn(async move {
                                    fetch_chunk_over_conn(&c, req_bytes).await
                                });
                            }
                        }
                    }
                    _ => {
                        had_transport_err = true;
                        break;
                    }
                }
            }

            if had_transport_err {
                in_flight.abort_all();
                {
                    let mut map = self.connections.write();
                    if map.get(&peer_node_id).is_some_and(|c| c.stable_id() == conn.stable_id()) {
                        map.remove(&peer_node_id);
                    }
                }
                tokio::time::sleep(Duration::from_millis(400)).await;
            }
        }
    }

    pub async fn ensure_connection(self: &Arc<Self>, peer_node_id: &str) -> Result<Connection> {
        if self.is_blocked(peer_node_id) {
            return Err(LibreChatError::Auth("peer is blocked".into()));
        }
        if let Some(existing) = self.connections.read().get(peer_node_id).cloned() {
            if existing.close_reason().is_none() {
                return Ok(existing);
            }
        }
        let _guard = self.connect_lock.lock().await;
        if let Some(existing) = self.connections.read().get(peer_node_id).cloned() {
            if existing.close_reason().is_none() {
                return Ok(existing);
            }
            let mut map = self.connections.write();
            if map
                .get(peer_node_id)
                .is_some_and(|c| c.stable_id() == existing.stable_id())
            {
                map.remove(peer_node_id);
            }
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

    pub async fn flush_all_pending_deliveries(self: &Arc<Self>) {
        let Ok(targets) = self.storage.list_outbound_frame_targets() else {
            return;
        };
        for target in targets {
            if self.is_blocked(&target) {
                continue;
            }
            if let Ok(Ok(conn)) =
                tokio::time::timeout(Duration::from_secs(5), self.ensure_connection(&target)).await
            {
                self.flush_pending_deliveries_for_peer(&target, &conn).await;
            }
        }
    }

    fn register_connection(self: &Arc<Self>, peer_id_hex: String, conn: Connection) {
        self.connections.write().insert(peer_id_hex.clone(), conn.clone());
        self.peer_heartbeats.write().insert(peer_id_hex.clone(), now_ms());

        let node_for_flush = Arc::clone(self);
        let peer_flush = peer_id_hex.clone();
        let conn_flush = conn.clone();
        tokio::spawn(async move {
            node_for_flush.flush_pending_deliveries_for_peer(&peer_flush, &conn_flush).await;
            node_for_flush.send_active_call_state_on_conn(&peer_flush, &conn_flush).await;
        });

        let node_for_bi = Arc::clone(self);
        let peer_bi = peer_id_hex.clone();
        let conn_bi = conn.clone();
        tokio::spawn(async move {
            node_for_bi.connection_bi_loop(peer_bi, conn_bi).await;
        });

        let node_for_uni = Arc::clone(self);
        let peer_uni = peer_id_hex.clone();
        let conn_uni = conn.clone();
        tokio::spawn(async move {
            node_for_uni.connection_uni_loop(peer_uni, conn_uni).await;
        });

        let node_for_dg = Arc::clone(self);
        let peer_dg = peer_id_hex;
        tokio::spawn(async move {
            node_for_dg.connection_datagram_loop(peer_dg, conn).await;
        });
    }

    async fn flush_pending_deliveries_for_peer(&self, peer_id_hex: &str, conn: &Connection) {
        if let Ok(rows) = self.storage.list_outbound_frames_for_peer(peer_id_hex) {
            for (row_id, message_id, conversation_id, update_status, blob) in rows {
                if send_framed_bi(conn, &blob).await.is_ok() {
                    let _ = self.storage.remove_outbound_frame(row_id);
                    if update_status {
                        let _ = self.storage.update_message_status(&message_id, "sent");
                        self.emit_event(CoreEventDto {
                            kind: "message_updated",
                            conversation_id: &conversation_id,
                            peer_node_id: peer_id_hex,
                            sender_node_id: "",
                            message_id: &message_id,
                            is_typing: false,
                            transfer_id: "",
                            bytes_transferred: 0,
                            total_bytes: 0,
                            status: "sent",
                        });
                    }
                }
            }
        }

        if let Ok(tombstones) = self.storage.list_outbound_tombstones_for_peer(peer_id_hex) {
            for (row_id, blob) in tombstones {
                if send_framed_bi(conn, &blob).await.is_ok() {
                    let _ = self.storage.remove_outbound_tombstone(row_id);
                }
            }
        }
    }

    async fn send_active_call_state_on_conn(&self, peer_id_hex: &str, conn: &Connection) {
        let st = self.voice.snapshot();
        if !st.active {
            return;
        }
        let Ok(members) = self.storage.list_conversation_members(&st.conversation_id) else {
            return;
        };
        if !members.iter().any(|m| m == peer_id_hex) {
            return;
        }
        let ts = now_ms();
        if let Ok(wire_bytes) = encode_wire_frame(&WireFrame::CallStateSync(CallStatePacket {
            call_id: st.call_id.clone(),
            conversation_id: st.conversation_id.clone(),
            sender_node_id: self.identity.ed25519_public(),
            in_call: st.active,
            muted: st.muted,
            deafened: st.deafened,
            screen_sharing: st.screen_sharing,
            updated_at_ms: ts,
        })) {
            let _ = send_uni_payload(
                conn,
                UNI_TAG_WIRE,
                &wire_bytes,
                PRIO_CALL_CTRL,
                Duration::from_millis(800),
            )
            .await;
        }
        if let Ok(ping) = encode_datagram(&EphemeralDatagram::CallDatagramPing {
            sender_node_id: self.identity.ed25519_public(),
            ts_ms: ts,
        }) {
            let _ = conn.send_datagram(Bytes::from(ping));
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
        let mut map = self.connections.write();
        if map
            .get(&peer_id_hex)
            .is_some_and(|c| c.stable_id() == conn.stable_id())
        {
            map.remove(&peer_id_hex);
        }
    }

    async fn connection_uni_loop(self: Arc<Self>, peer_id_hex: String, conn: Connection) {
        while self.running.load(Ordering::Acquire) {
            if self.is_blocked(&peer_id_hex) {
                break;
            }
            let Ok(mut recv) = conn.accept_uni().await else {
                break;
            };
            let node = Arc::clone(&self);
            let peer_id = peer_id_hex.clone();
            let c_ref = conn.clone();
            tokio::spawn(async move {
                if node.is_blocked(&peer_id) {
                    return;
                }
                // Read 1-byte stream tag separately so `read_to_end` / `read_exact` allocates a fresh
                // 16-byte-aligned buffer required by `rkyv::access`.
                let mut tag = [0u8; 1];
                if recv.read_exact(&mut tag).await.is_err() {
                    return;
                }
                match tag[0] {
                    UNI_TAG_WIRE => {
                        let Ok(bytes) = recv.read_to_end(MAX_WIRE_FRAME_BYTES).await else {
                            return;
                        };
                        if let Ok(frame) = decode_wire_frame(&bytes) {
                            let _ = node.handle_wire_frame(&peer_id, frame).await;
                        }
                    }
                    UNI_TAG_DATAGRAM => {
                        let Ok(bytes) = recv.read_to_end(MAX_DATAGRAM_BYTES).await else {
                            return;
                        };
                        if let Ok(dgram) = decode_datagram(&bytes) {
                            node.handle_datagram(&peer_id, &c_ref, dgram);
                        }
                    }
                    UNI_TAG_VOICE_STREAM => {
                        let mut len_buf = [0u8; 2];
                        while node.running.load(Ordering::Acquire) && !node.is_blocked(&peer_id) {
                            if recv.read_exact(&mut len_buf).await.is_err() {
                                break;
                            }
                            let pkt_len = u16::from_be_bytes(len_buf) as usize;
                            if pkt_len == 0 || pkt_len > MAX_DATAGRAM_BYTES {
                                break;
                            }
                            let mut pkt_buf = vec![0u8; pkt_len];
                            if recv.read_exact(&mut pkt_buf).await.is_err() {
                                break;
                            }
                            if let Ok(dgram) = decode_datagram(&pkt_buf) {
                                node.handle_datagram(&peer_id, &c_ref, dgram);
                            }
                        }
                    }
                    _ => {}
                }
            });
        }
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
            self.handle_datagram(&peer_id_hex, &conn, dgram);
        }
    }

    async fn presence_loop(self: Arc<Self>) {
        let mut interval = tokio::time::interval(Duration::from_secs(5));
        while self.running.load(Ordering::Acquire) {
            interval.tick().await;
            let conns: Vec<(String, Connection)> = self
                .connections
                .read()
                .iter()
                .filter(|(_, c)| c.close_reason().is_none())
                .map(|(k, v)| (k.clone(), v.clone()))
                .collect();

            if let Ok(Some(profile)) = self.storage.get_local_profile() {
                if profile.presence_status != "offline" {
                    for (_, conn) in &conns {
                        let _ = self.send_presence_over(conn).await;
                    }
                }
            }

            for (peer_id, conn) in conns {
                self.flush_pending_deliveries_for_peer(&peer_id, &conn).await;
            }

            if let Ok(targets) = self.storage.list_outbound_frame_targets() {
                for target in targets {
                    if self.is_blocked(&target) || self.is_peer_online(&target) {
                        continue;
                    }
                    let node = Arc::clone(&self);
                    tokio::spawn(async move {
                        if let Ok(Ok(conn)) =
                            tokio::time::timeout(Duration::from_secs(4), node.ensure_connection(&target)).await
                        {
                            node.flush_pending_deliveries_for_peer(&target, &conn).await;
                        }
                    });
                }
            }

            let now = now_ms();
            let mut expired = Vec::new();
            {
                let mut hb = self.peer_heartbeats.write();
                for (peer_id, ts) in hb.iter() {
                    if now - *ts > PRESENCE_TIMEOUT_MS && !self.is_peer_online(peer_id) {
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
                            &peer.platform,
                            "",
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
        let mut interval = tokio::time::interval(Duration::from_millis(20));
        let mut last_dial_ms: HashMap<String, i64> = HashMap::new();
        let mut voice_uni_streams: HashMap<String, (usize, SendStream)> = HashMap::new();
        let mut uni_failures: HashMap<String, u32> = HashMap::new();
        let mut last_sync_ms: i64 = 0;
        let notify = Arc::clone(self.voice.tx_notify());
        while self.running.load(Ordering::Acquire) {
            tokio::select! {
                _ = interval.tick() => {}
                _ = notify.notified() => {}
            }
            let st = self.voice.snapshot();
            if !st.active {
                if !voice_uni_streams.is_empty() {
                    for (_, (_, mut stream)) in voice_uni_streams.drain() {
                        let _ = stream.finish();
                    }
                    uni_failures.clear();
                }
                continue;
            }
            let Ok(members) = self.storage.list_conversation_members(&st.conversation_id) else {
                continue;
            };
            let my_id = self.identity.node_id_hex();
            let now = now_ms();
            for m in &members {
                if m != &my_id && !self.is_blocked(m) && !self.is_peer_online(m) {
                    let prev = last_dial_ms.get(m).copied().unwrap_or(0);
                    if now - prev >= 2_000 {
                        last_dial_ms.insert(m.clone(), now);
                        let node = Arc::clone(&self);
                        let peer_id = m.clone();
                        tokio::spawn(async move {
                            let _ = tokio::time::timeout(
                                Duration::from_secs(4),
                                node.ensure_connection(&peer_id),
                            )
                            .await;
                        });
                    }
                }
            }

            // Periodic 1.5s reliable call state sync + UDP datagram health probe ensures mute/deafen
            // and datagram availability recover automatically across reconnections and NAT changes.
            if now - last_sync_ms >= 1_500 {
                last_sync_ms = now;
                if let Ok(sync_wire) = encode_wire_frame(&WireFrame::CallStateSync(CallStatePacket {
                    call_id: st.call_id.clone(),
                    conversation_id: st.conversation_id.clone(),
                    sender_node_id: self.identity.ed25519_public(),
                    in_call: st.active,
                    muted: st.muted,
                    deafened: st.deafened,
                    screen_sharing: st.screen_sharing,
                    updated_at_ms: now,
                })) {
                    let ping_bytes = encode_datagram(&EphemeralDatagram::CallDatagramPing {
                        sender_node_id: self.identity.ed25519_public(),
                        ts_ms: now,
                    })
                    .ok();
                    for m in &members {
                        if m == &my_id || self.is_blocked(m) {
                            continue;
                        }
                        if let Some(conn) = self
                            .connections
                            .read()
                            .get(m)
                            .filter(|c| c.close_reason().is_none())
                            .cloned()
                        {
                            if let Some(ref pb) = ping_bytes {
                                let _ = conn.send_datagram(Bytes::from(pb.clone()));
                            }
                            let wire_clone = sync_wire.clone();
                            let node = Arc::clone(&self);
                            let peer_id = m.clone();
                            tokio::spawn(async move {
                                if send_uni_payload(
                                    &conn,
                                    UNI_TAG_WIRE,
                                    &wire_clone,
                                    PRIO_CALL_CTRL,
                                    Duration::from_millis(800),
                                )
                                .await
                                .is_err()
                                {
                                    let mut map = node.connections.write();
                                    if map.get(&peer_id).is_some_and(|c| c.stable_id() == conn.stable_id()) {
                                        map.remove(&peer_id);
                                    }
                                }
                            });
                        }
                    }
                }
            }

            for _ in 0..4 {
                let Some((opus_frame, speaking)) = self.voice.poll_tx_packet() else {
                    break;
                };
                let seq = self.voice_seq.fetch_add(1, Ordering::Relaxed);
                let dgram = EphemeralDatagram::VoiceOpus {
                    call_id: st.call_id.clone(),
                    conversation_id: st.conversation_id.clone(),
                    sender_node_id: self.identity.ed25519_public(),
                    seq,
                    muted: st.muted,
                    deafened: st.deafened,
                    speaking,
                    opus_frame,
                };
                let Ok(encoded_dg) = encode_datagram(&dgram) else {
                    continue;
                };
                let screen_active = st.screen_sharing || st.remote_screen_active;
                for m in &members {
                    if m == &my_id || self.is_blocked(m) {
                        continue;
                    }
                    let Some(conn) = self
                        .connections
                        .read()
                        .get(m)
                        .filter(|c| c.close_reason().is_none())
                        .cloned()
                    else {
                        continue;
                    };
                    let dgram_healthy = !screen_active
                        && self
                            .peer_datagram_pong_ms
                            .read()
                            .get(m)
                            .is_some_and(|ts| now - *ts <= DATAGRAM_HEALTH_TTL_MS)
                        && conn
                            .max_datagram_size()
                            .is_some_and(|max| encoded_dg.len() <= max);

                    if dgram_healthy && conn.send_datagram(Bytes::from(encoded_dg.clone())).is_ok() {
                        continue;
                    }

                    // Send over a single persistent high-priority QUIC uni-stream per peer with [u16 len] framing.
                    let cid = conn.stable_id();
                    if voice_uni_streams
                        .get(m)
                        .is_some_and(|(existing_cid, _)| *existing_cid != cid)
                    {
                        if let Some((_, mut old_stream)) = voice_uni_streams.remove(m) {
                            let _ = old_stream.finish();
                        }
                    }
                    if !voice_uni_streams.contains_key(m) {
                        if let Ok(Ok(mut stream)) =
                            tokio::time::timeout(Duration::from_millis(350), conn.open_uni()).await
                        {
                            let _ = stream.set_priority(PRIO_VOICE);
                            if stream.write_all(&[UNI_TAG_VOICE_STREAM]).await.is_ok() {
                                voice_uni_streams.insert(m.clone(), (cid, stream));
                            }
                        }
                    }

                    let mut write_ok = false;
                    if let Some((_, stream)) = voice_uni_streams.get_mut(m) {
                        if let Ok(len_u16) = u16::try_from(encoded_dg.len()) {
                            let header = len_u16.to_be_bytes();
                            let res = tokio::time::timeout(Duration::from_millis(350), async {
                                stream.write_all(&header).await?;
                                stream.write_all(&encoded_dg).await
                            })
                            .await;
                            if matches!(res, Ok(Ok(()))) {
                                write_ok = true;
                                uni_failures.insert(m.clone(), 0);
                            }
                        }
                    }
                    if !write_ok {
                        voice_uni_streams.remove(m);
                        let fails = uni_failures.get(m).copied().unwrap_or(0) + 1;
                        uni_failures.insert(m.clone(), fails);
                        if fails >= 6 {
                            uni_failures.insert(m.clone(), 0);
                            let mut map = self.connections.write();
                            if map.get(m).is_some_and(|c| c.stable_id() == cid) {
                                map.remove(m);
                            }
                        }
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
                    accent_color: packet.accent_color,
                    platform: packet.platform,
                    presence_status: status.clone(),
                    custom_status: packet.custom_status,
                    active_game: packet.active_game,
                    badges: packet.badges,
                    show_hours_badge: packet.show_hours_badge,
                    active_hours_tenths: packet.active_hours_tenths,
                    game_playtime_tag: packet.game_playtime_tag,
                    active_server_id: packet.active_server_id,
                    server_tag: packet.server_tag,
                    server_tag_icon: packet.server_tag_icon,
                    avatar_path,
                    banner_path,
                    joined_at_ms: packet.joined_at_ms,
                    last_seen_ms: now_ms(),
                    relay_url: String::new(),
                    is_online: status != "offline",
                    is_blocked: false,
                    friend_status: "none".to_string(),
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
                {
                    let mut seqs = self.remote_screen_seqs.write();
                    let key = (peer_id_hex.to_string(), pkt.call_id.clone());
                    if let Some(&prev_seq) = seqs.get(&key) {
                        let restarted = pkt.seq == 0
                            || (pkt.is_keyframe && prev_seq.saturating_sub(pkt.seq) > 4);
                        if !restarted && pkt.seq <= prev_seq {
                            return None;
                        }
                    }
                    seqs.insert(key, pkt.seq);
                }

                let (updated, changed) = self.voice.mark_remote_screen_active(peer_id_hex, true);
                if changed {
                    self.emit_call_state(&updated);
                }

                let cb = self.screen_frames.read().clone();
                if let Some(cb) = cb {
                    cb(
                        &pkt.codec,
                        pkt.width,
                        pkt.height,
                        pkt.is_keyframe,
                        pkt.timestamp_us,
                        &pkt.nal_bytes,
                    );
                } else {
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
                }
                None
            }
            WireFrame::CallStateSync(pkt) => {
                if hex::encode(pkt.sender_node_id) != peer_id_hex {
                    return None;
                }
                let name = self
                    .storage
                    .get_peer(peer_id_hex)
                    .ok()
                    .flatten()
                    .map(|p| p.display_name)
                    .unwrap_or_else(|| peer_id_hex[..8].to_string());
                let (st, changed) = self.voice.apply_remote_call_sync(
                    peer_id_hex,
                    &name,
                    &pkt.call_id,
                    &pkt.conversation_id,
                    pkt.in_call,
                    pkt.muted,
                    pkt.deafened,
                    pkt.screen_sharing,
                    pkt.updated_at_ms,
                );
                if !pkt.screen_sharing {
                    self.remote_screen_seqs
                        .write()
                        .remove(&(peer_id_hex.to_string(), pkt.call_id.clone()));
                }
                if changed {
                    self.emit_call_state(&st);
                }
                None
            }
            WireFrame::FriendAction(pkt) => {
                if hex::encode(pkt.sender_node_id) != peer_id_hex {
                    return None;
                }
                if hex::encode(pkt.target_node_id) != self.identity.node_id_hex() {
                    return None;
                }
                if verify_friend_action(&pkt).is_err() {
                    return None;
                }
                let peer_stub = PeerRecord {
                    node_id: peer_id_hex.to_string(),
                    x25519_pub: hex::encode(pkt.sender_x25519_pub),
                    member_number: 0,
                    username: pkt.sender_username.clone(),
                    display_name: pkt.sender_display_name.clone(),
                    pronouns: String::new(),
                    bio: String::new(),
                    accent_color: String::new(),
                    platform: String::new(),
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
                    joined_at_ms: pkt.sent_at_ms,
                    last_seen_ms: now_ms(),
                    relay_url: String::new(),
                    is_online: true,
                    is_blocked: false,
                    friend_status: "none".to_string(),
                };
                let _ = self.storage.upsert_peer(&peer_stub);

                let current_status = self
                    .storage
                    .get_peer_friend_status(peer_id_hex)
                    .unwrap_or_else(|_| "none".to_string());
                let next_status = match pkt.action.as_str() {
                    "request" => {
                        if current_status == "outgoing_pending" || current_status == "friends" {
                            // Mutual request automatically promotes both peers to friends.
                            if let Ok(Some(my_prof)) = self.storage.get_local_profile() {
                                let ack = self.identity.sign_friend_action(
                                    my_prof.username,
                                    my_prof.display_name,
                                    pkt.sender_node_id,
                                    "accept".to_string(),
                                    now_ms(),
                                );
                                let node = Arc::clone(self);
                                let target = peer_id_hex.to_string();
                                tokio::spawn(async move {
                                    let _ = node.send_wire_to_peer(&target, &WireFrame::FriendAction(ack)).await;
                                });
                            }
                            Some("friends")
                        } else {
                            Some("incoming_pending")
                        }
                    }
                    "accept" => Some("friends"),
                    "decline" | "remove" => Some("none"),
                    _ => None,
                };
                if let Some(next) = next_status {
                    let _ = self.storage.update_peer_friend_status(peer_id_hex, next);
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
                        status: next,
                    });
                }
                None
            }
            WireFrame::ServerManifest(manifest) => {
                if verify_server_manifest(&manifest).is_err() {
                    return None;
                }
                let owner_hex = hex::encode(manifest.owner_node_id);
                let is_known_member = owner_hex == peer_id_hex
                    || manifest
                        .members
                        .iter()
                        .any(|m| hex::encode(m.node_id) == peer_id_hex);
                if !is_known_member {
                    return None;
                }
                self.apply_signed_server_manifest(&manifest);
                None
            }
            WireFrame::ServerJoinRequest(req) => {
                if hex::encode(req.joiner_node_id) != peer_id_hex {
                    return None;
                }
                if verify_server_join_request(&req).is_err() {
                    return None;
                }
                let my_id = self.identity.node_id_hex();
                let Ok(Some(srv)) = self.storage.get_server(&req.server_id, &my_id) else {
                    return None;
                };
                if !srv.invite_token.is_empty() && srv.invite_token != req.invite_token {
                    return None;
                }
                let joiner_stub = PeerRecord {
                    node_id: peer_id_hex.to_string(),
                    x25519_pub: hex::encode(req.joiner_x25519_pub),
                    member_number: 0,
                    username: req.joiner_username.clone(),
                    display_name: req.joiner_display_name.clone(),
                    pronouns: String::new(),
                    bio: String::new(),
                    accent_color: String::new(),
                    platform: String::new(),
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
                    joined_at_ms: req.sent_at_ms,
                    last_seen_ms: now_ms(),
                    relay_url: String::new(),
                    is_online: true,
                    is_blocked: false,
                    friend_status: "none".to_string(),
                };
                let _ = self.storage.upsert_peer(&joiner_stub);
                let _ = self.storage.upsert_server_member(
                    &req.server_id,
                    peer_id_hex,
                    "member",
                    req.sent_at_ms,
                );
                let _ = self.storage.sync_server_channel_members(&req.server_id);

                let reply_manifest = if srv.owner_node_id == my_id {
                    self.build_and_persist_owned_manifest(&req.server_id)
                } else {
                    self.storage
                        .get_server_manifest_blob(&req.server_id)
                        .ok()
                        .flatten()
                        .and_then(|b| decode_wire_frame(&b).ok())
                        .and_then(|wf| match wf {
                            WireFrame::ServerManifest(m) => Some(m),
                            _ => None,
                        })
                };

                if let Some(ref manifest) = reply_manifest {
                    let node = Arc::clone(self);
                    let m_clone = manifest.clone();
                    let sid = req.server_id.clone();
                    let joiner_id = peer_id_hex.to_string();
                    let joiner_x25519 = req.joiner_x25519_pub;
                    tokio::spawn(async move {
                        node.broadcast_server_manifest(&sid, &m_clone, Some(&joiner_id))
                            .await;
                        node.backfill_server_history_to_peer(&sid, &joiner_id, joiner_x25519, 0)
                            .await;
                    });
                }

                self.emit_event(CoreEventDto {
                    kind: "server_updated",
                    conversation_id: &req.server_id,
                    peer_node_id: peer_id_hex,
                    sender_node_id: peer_id_hex,
                    message_id: "",
                    is_typing: false,
                    transfer_id: "",
                    bytes_transferred: 0,
                    total_bytes: 0,
                    status: "member_joined",
                });
                reply_manifest.map(WireFrame::ServerManifest)
            }
            WireFrame::ServerRoleUpdate(upd) => {
                if verify_server_role_update(&upd).is_err() {
                    return None;
                }
                let owner_hex = hex::encode(upd.owner_node_id);
                if owner_hex != peer_id_hex {
                    return None;
                }
                let my_id = self.identity.node_id_hex();
                let Ok(Some(srv)) = self.storage.get_server(&upd.server_id, &my_id) else {
                    return None;
                };
                if srv.owner_node_id != owner_hex {
                    return None;
                }
                let norm_role = match upd.role.as_str() {
                    "admin" | "moderator" | "member" => upd.role.as_str(),
                    _ => return None,
                };
                let target_hex = hex::encode(upd.target_node_id);
                if target_hex != srv.owner_node_id {
                    let _ = self.storage.upsert_server_member(
                        &upd.server_id,
                        &target_hex,
                        norm_role,
                        upd.updated_at_ms,
                    );
                    let _ = self.storage.sync_server_channel_members(&upd.server_id);
                    self.emit_event(CoreEventDto {
                        kind: "server_updated",
                        conversation_id: &upd.server_id,
                        peer_node_id: &target_hex,
                        sender_node_id: peer_id_hex,
                        message_id: "",
                        is_typing: false,
                        transfer_id: "",
                        bytes_transferred: 0,
                        total_bytes: 0,
                        status: norm_role,
                    });
                }
                None
            }
            WireFrame::ServerSyncRequest(sync_req) => {
                if hex::encode(sync_req.requester_node_id) != peer_id_hex {
                    return None;
                }
                if verify_server_sync_request(&sync_req).is_err() {
                    return None;
                }
                let Ok(Some(_)) = self
                    .storage
                    .get_server_member_role(&sync_req.server_id, peer_id_hex)
                else {
                    return None;
                };
                let node = Arc::clone(self);
                let sid = sync_req.server_id.clone();
                let req_id = peer_id_hex.to_string();
                let req_x = sync_req.requester_x25519_pub;
                let since_ms = sync_req.since_ms;
                tokio::spawn(async move {
                    node.backfill_server_history_to_peer(&sid, &req_id, req_x, since_ms)
                        .await;
                });
                self.storage
                    .get_server_manifest_blob(&sync_req.server_id)
                    .ok()
                    .flatten()
                    .and_then(|b| decode_wire_frame(&b).ok())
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
            "server_backfill" => {
                if let Ok(item) = serde_json::from_slice::<ServerBackfillPayload>(plaintext) {
                    let _ = self.storage.insert_message(
                        &item.msg_id,
                        &item.channel_id,
                        &item.sender_node_id,
                        item.reply_to_id.as_deref(),
                        &item.body,
                        &item.msg_kind,
                        None,
                        "delivered",
                        item.timestamp_ms,
                        false,
                    );
                    self.emit_event(CoreEventDto {
                        kind: "message_received",
                        conversation_id: &item.channel_id,
                        peer_node_id: peer_id_hex,
                        sender_node_id: &item.sender_node_id,
                        message_id: &item.msg_id,
                        is_typing: false,
                        transfer_id: "",
                        bytes_transferred: 0,
                        total_bytes: 0,
                        status: "delivered",
                    });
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

    fn handle_datagram(&self, peer_id_hex: &str, conn: &Connection, dgram: EphemeralDatagram) {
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
                platform,
                active_game,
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
                    &platform,
                    &active_game,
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
                    &platform,
                    &active_game,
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
                call_id,
                conversation_id,
                sender_node_id,
                muted,
                deafened,
                speaking,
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
                let (st, changed) = self.voice.apply_remote_voice_activity(
                    peer_id_hex,
                    &name,
                    &call_id,
                    &conversation_id,
                    muted,
                    deafened,
                    speaking,
                );
                if !muted && !deafened && !opus_frame.is_empty() {
                    self.voice.push_remote_opus_frame(&opus_frame);
                }
                if changed {
                    self.emit_call_state(&st);
                }
            }
            EphemeralDatagram::CallStateSync {
                call_id,
                conversation_id,
                sender_node_id,
                in_call,
                muted,
                deafened,
                screen_sharing,
                updated_at_ms,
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
                let (st, changed) = self.voice.apply_remote_call_sync(
                    peer_id_hex,
                    &name,
                    &call_id,
                    &conversation_id,
                    in_call,
                    muted,
                    deafened,
                    screen_sharing,
                    updated_at_ms,
                );
                if changed {
                    self.emit_call_state(&st);
                }
            }
            EphemeralDatagram::CallDatagramPing {
                sender_node_id,
                ts_ms,
            } => {
                if hex::encode(sender_node_id) != peer_id_hex {
                    return;
                }
                if let Ok(pong) = encode_datagram(&EphemeralDatagram::CallDatagramPong {
                    sender_node_id: self.identity.ed25519_public(),
                    ts_ms,
                }) {
                    let _ = conn.send_datagram(Bytes::from(pong));
                }
            }
            EphemeralDatagram::CallDatagramPong { sender_node_id, .. } => {
                if hex::encode(sender_node_id) != peer_id_hex {
                    return;
                }
                self.peer_datagram_pong_ms
                    .write()
                    .insert(peer_id_hex.to_string(), now_ms());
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
            accent_color: profile.accent_color,
            platform: profile.platform,
            presence_status: profile.presence_status,
            custom_status: profile.custom_status,
            active_game: profile.active_game,
            badges: profile.badges,
            show_hours_badge: profile.show_hours_badge,
            active_hours_tenths: if profile.show_hours_badge {
                profile.active_hours_tenths
            } else {
                0
            },
            game_playtime_tag: profile.game_playtime_tag,
            active_server_id: profile.active_server_id,
            server_tag: profile.server_tag,
            server_tag_icon: profile.server_tag_icon,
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
            profile.platform,
            profile.active_game,
            now_ms(),
        );
        let bytes = encode_datagram(&dgram)?;
        let peer_id = hex::encode(conn.remote_id().as_bytes());
        let now = now_ms();
        let dgram_ok = self
            .peer_datagram_pong_ms
            .read()
            .get(&peer_id)
            .is_some_and(|ts| now - *ts <= DATAGRAM_HEALTH_TTL_MS)
            && conn.max_datagram_size().is_some_and(|max| bytes.len() <= max);
        if dgram_ok && conn.send_datagram(Bytes::from(bytes.clone())).is_ok() {
            return Ok(());
        }
        send_uni_payload(
            conn,
            UNI_TAG_DATAGRAM,
            &bytes,
            PRIO_CALL_CTRL,
            Duration::from_millis(800),
        )
        .await
    }

    fn persist_peer_media(&self, peer_id: &str, kind: &str, hash: &str, bytes: &[u8]) -> String {
        self.persist_scoped_media("peers", peer_id, kind, hash, bytes)
    }

    fn persist_server_media(&self, server_id: &str, kind: &str, hash: &str, bytes: &[u8]) -> String {
        self.persist_scoped_media("servers", server_id, kind, hash, bytes)
    }

    fn persist_scoped_media(
        &self,
        scope: &str,
        owner_id: &str,
        kind: &str,
        hash: &str,
        bytes: &[u8],
    ) -> String {
        if bytes.is_empty() || hash.is_empty() {
            return String::new();
        }
        let dir = self.media_dir.join(scope);
        if std::fs::create_dir_all(&dir).is_err() {
            return String::new();
        }
        let short_id: String = owner_id
            .chars()
            .filter(|c| c.is_ascii_alphanumeric())
            .take(16)
            .collect();
        let short_hash: String = hash.chars().take(12).collect();
        let ext = if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
            "webp"
        } else {
            "img"
        };
        let path = dir.join(format!("{short_id}_{kind}_{short_hash}.{ext}"));
        if !path.exists() && std::fs::write(&path, bytes).is_err() {
            return String::new();
        }
        path.to_string_lossy().into_owned()
    }

    pub fn apply_signed_server_manifest(&self, manifest: &SignedServerManifest) {
        let owner_hex = hex::encode(manifest.owner_node_id);
        let icon_path = self.persist_server_media(
            &manifest.server_id,
            "icon",
            &manifest.icon_blake3,
            &manifest.icon_bytes,
        );
        let banner_path = self.persist_server_media(
            &manifest.server_id,
            "banner",
            &manifest.banner_blake3,
            &manifest.banner_bytes,
        );
        let manifest_blob = encode_wire_frame(&WireFrame::ServerManifest(manifest.clone())).ok();
        let _ = self.storage.upsert_server(
            &manifest.server_id,
            &manifest.name,
            &manifest.description,
            &owner_hex,
            &manifest.server_tag,
            &manifest.tag_icon,
            &icon_path,
            &banner_path,
            &manifest.invite_token,
            &manifest.vanity_slug,
            manifest_blob.as_deref(),
            manifest.created_at_ms,
            manifest.updated_at_ms,
        );

        // Ensure owner exists in peers so channel E2EE fan-out works immediately.
        if owner_hex != self.identity.node_id_hex() {
            let owner_stub = PeerRecord {
                node_id: owner_hex.clone(),
                x25519_pub: hex::encode(manifest.owner_x25519_pub),
                member_number: 0,
                username: owner_hex.chars().take(8).collect(),
                display_name: owner_hex.chars().take(8).collect(),
                pronouns: String::new(),
                bio: String::new(),
                accent_color: String::new(),
                platform: String::new(),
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
                joined_at_ms: manifest.created_at_ms,
                last_seen_ms: now_ms(),
                relay_url: String::new(),
                is_online: true,
                is_blocked: false,
                friend_status: "none".to_string(),
            };
            let _ = self.storage.upsert_peer(&owner_stub);
        }

        for ch in &manifest.channels {
            let _ = self.storage.upsert_server_channel(
                &ch.channel_id,
                &manifest.server_id,
                &ch.name,
                &ch.topic,
                &ch.kind,
                i64::from(ch.position),
                &owner_hex,
                manifest.updated_at_ms,
            );
        }
        for mb in &manifest.members {
            let _ = self.storage.upsert_server_member(
                &manifest.server_id,
                &hex::encode(mb.node_id),
                &mb.role,
                mb.joined_at_ms,
            );
        }
        let _ = self.storage.sync_server_channel_members(&manifest.server_id);
        self.emit_event(CoreEventDto {
            kind: "server_updated",
            conversation_id: &manifest.server_id,
            peer_node_id: &owner_hex,
            sender_node_id: &owner_hex,
            message_id: "",
            is_typing: false,
            transfer_id: "",
            bytes_transferred: 0,
            total_bytes: 0,
            status: "manifest_synced",
        });
    }

    pub fn build_and_persist_owned_manifest(&self, server_id: &str) -> Option<SignedServerManifest> {
        let my_id = self.identity.node_id_hex();
        let srv = self.storage.get_server(server_id, &my_id).ok().flatten()?;
        if srv.owner_node_id != my_id {
            return None;
        }
        let icon_bytes = read_optional_media(&srv.icon_path, 512 * 1024);
        let banner_bytes = read_optional_media(&srv.banner_path, 1024 * 1024);
        let icon_blake3 = if icon_bytes.is_empty() {
            String::new()
        } else {
            blake3::hash(&icon_bytes).to_hex().to_string()
        };
        let banner_blake3 = if banner_bytes.is_empty() {
            String::new()
        } else {
            blake3::hash(&banner_bytes).to_hex().to_string()
        };
        let channels = srv
            .channels
            .iter()
            .map(|c| crate::wire::ServerChannelWire {
                channel_id: c.id.clone(),
                name: c.name.clone(),
                topic: c.topic.clone(),
                kind: c.kind.clone(),
                position: c.position.max(0) as u32,
            })
            .collect();
        let members = srv
            .members
            .iter()
            .filter_map(|m| {
                hex_to_array32(&m.node_id)
                    .ok()
                    .map(|node_id| crate::wire::ServerMemberWire {
                        node_id,
                        role: m.role.clone(),
                        joined_at_ms: m.joined_at_ms,
                    })
            })
            .collect();
        let signed = self.identity.sign_server_manifest(SignedServerManifest {
            server_id: srv.id.clone(),
            name: srv.name.clone(),
            description: srv.description.clone(),
            owner_node_id: self.identity.ed25519_public(),
            owner_x25519_pub: self.identity.x25519_public(),
            server_tag: srv.server_tag.clone(),
            tag_icon: srv.tag_icon.clone(),
            vanity_slug: srv.vanity_slug.clone(),
            invite_token: srv.invite_token.clone(),
            icon_blake3,
            icon_bytes,
            banner_blake3,
            banner_bytes,
            channels,
            members,
            created_at_ms: srv.created_at_ms,
            updated_at_ms: srv.updated_at_ms,
            signature: [0u8; 64],
        });
        if let Ok(blob) = encode_wire_frame(&WireFrame::ServerManifest(signed.clone())) {
            let _ = self.storage.upsert_server(
                &srv.id,
                &srv.name,
                &srv.description,
                &srv.owner_node_id,
                &srv.server_tag,
                &srv.tag_icon,
                &srv.icon_path,
                &srv.banner_path,
                &srv.invite_token,
                &srv.vanity_slug,
                Some(&blob),
                srv.created_at_ms,
                srv.updated_at_ms,
            );
        }
        Some(signed)
    }

    pub async fn broadcast_server_manifest(
        self: &Arc<Self>,
        server_id: &str,
        manifest: &SignedServerManifest,
        skip_node_id: Option<&str>,
    ) {
        let Ok(members) = self.storage.list_server_member_ids(server_id) else {
            return;
        };
        let my_id = self.identity.node_id_hex();
        let frame = WireFrame::ServerManifest(manifest.clone());
        let encoded = match encode_wire_frame(&frame) {
            Ok(b) => b,
            Err(_) => return,
        };
        let ts = now_ms();
        for m in members {
            if m == my_id || skip_node_id == Some(m.as_str()) || self.is_blocked(&m) {
                continue;
            }
            if self.send_wire_to_peer(&m, &frame).await.is_err() {
                let key = format!("srv_manifest:{server_id}");
                let _ = self.storage.queue_outbound_frame(
                    &m,
                    &key,
                    "",
                    false,
                    &encoded,
                    ts,
                );
            }
        }
    }

    async fn backfill_server_history_to_peer(
        self: &Arc<Self>,
        server_id: &str,
        target_node_id: &str,
        target_x25519: [u8; 32],
        since_ms: i64,
    ) {
        let my_id = self.identity.node_id_hex();
        let Ok(Some(srv)) = self.storage.get_server(server_id, &my_id) else {
            return;
        };
        for ch in srv.channels {
            if ch.kind != "server_text" {
                continue;
            }
            let Ok(rows) = self.storage.list_channel_messages_since(&ch.id, since_ms, 50) else {
                continue;
            };
            for (msg_id, channel_id, sender_id, reply_to_id, body, msg_kind, ts) in rows {
                let payload = ServerBackfillPayload {
                    msg_id: msg_id.clone(),
                    channel_id: channel_id.clone(),
                    sender_node_id: sender_id,
                    reply_to_id,
                    body,
                    msg_kind,
                    timestamp_ms: ts,
                };
                let Ok(pt) = serde_json::to_vec(&payload) else {
                    continue;
                };
                let Ok(env) = self.identity.seal_pairwise_message(
                    &target_x25519,
                    format!("bf:{msg_id}"),
                    channel_id,
                    "server_text".to_string(),
                    None,
                    "server_backfill".to_string(),
                    &pt,
                    None,
                    ts,
                ) else {
                    continue;
                };
                let _ = self
                    .send_wire_to_peer(target_node_id, &WireFrame::ChatEnvelope(env))
                    .await;
            }
        }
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

async fn fetch_chunk_over_conn(
    conn: &Connection,
    req_bytes: Vec<u8>,
) -> Result<crate::wire::FileChunkResponse> {
    tokio::time::timeout(Duration::from_secs(15), async {
        let (mut send, mut recv) = conn
            .open_bi()
            .await
            .map_err(|e| LibreChatError::Transfer(format!("chunk open_bi failed: {e}")))?;
        send.write_all(&req_bytes)
            .await
            .map_err(|e| LibreChatError::Transfer(format!("chunk write failed: {e}")))?;
        send.finish()
            .map_err(|e| LibreChatError::Transfer(format!("chunk finish failed: {e}")))?;
        let resp_bytes = recv
            .read_to_end(MAX_WIRE_FRAME_BYTES)
            .await
            .map_err(|e| LibreChatError::Transfer(format!("chunk read failed: {e}")))?;
        match decode_wire_frame(&resp_bytes)? {
            WireFrame::FileChunkResponse(resp) => Ok(resp),
            _ => Err(LibreChatError::Transfer("unexpected response frame for file chunk".into())),
        }
    })
    .await
    .map_err(|_| LibreChatError::Transfer("file chunk fetch timed out".into()))?
}

async fn send_framed_bi(conn: &Connection, bytes: &[u8]) -> Result<()> {
    send_framed_bi_prio(conn, bytes, PRIO_DEFAULT).await
}

async fn send_framed_bi_prio(conn: &Connection, bytes: &[u8], priority: i32) -> Result<()> {
    tokio::time::timeout(Duration::from_secs(10), async {
        let (mut send, mut recv) = conn
            .open_bi()
            .await
            .map_err(|e| LibreChatError::Network(format!("open_bi failed: {e}")))?;
        let _ = send.set_priority(priority);
        send.write_all(bytes)
            .await
            .map_err(|e| LibreChatError::Network(format!("stream write failed: {e}")))?;
        send.finish()
            .map_err(|e| LibreChatError::Network(format!("stream finish failed: {e}")))?;
        // Await peer's stream close so persistence/handling is confirmed before marking sent.
        let _ = recv.read_to_end(MAX_WIRE_FRAME_BYTES).await;
        Ok::<(), LibreChatError>(())
    })
    .await
    .map_err(|_| LibreChatError::Network("wire delivery timed out".into()))?
}

async fn send_framed_bi_with_reply(
    conn: &Connection,
    bytes: &[u8],
    priority: i32,
) -> Result<Option<WireFrame>> {
    tokio::time::timeout(Duration::from_secs(12), async {
        let (mut send, mut recv) = conn
            .open_bi()
            .await
            .map_err(|e| LibreChatError::Network(format!("open_bi failed: {e}")))?;
        let _ = send.set_priority(priority);
        send.write_all(bytes)
            .await
            .map_err(|e| LibreChatError::Network(format!("stream write failed: {e}")))?;
        send.finish()
            .map_err(|e| LibreChatError::Network(format!("stream finish failed: {e}")))?;
        let resp_bytes = recv
            .read_to_end(MAX_WIRE_FRAME_BYTES)
            .await
            .map_err(|e| LibreChatError::Network(format!("reply read failed: {e}")))?;
        if resp_bytes.is_empty() {
            return Ok(None);
        }
        decode_wire_frame(&resp_bytes).map(Some)
    })
    .await
    .map_err(|_| LibreChatError::Network("wire request timed out".into()))?
}

async fn send_uni_payload(
    conn: &Connection,
    tag: u8,
    bytes: &[u8],
    priority: i32,
    timeout: Duration,
) -> Result<()> {
    tokio::time::timeout(timeout, async {
        let mut send = conn
            .open_uni()
            .await
            .map_err(|e| LibreChatError::Network(format!("open_uni failed: {e}")))?;
        let _ = send.set_priority(priority);
        let tag_buf = [tag];
        send.write_all(&tag_buf)
            .await
            .map_err(|e| LibreChatError::Network(format!("uni tag write failed: {e}")))?;
        send.write_all(bytes)
            .await
            .map_err(|e| LibreChatError::Network(format!("uni payload write failed: {e}")))?;
        send.finish()
            .map_err(|e| LibreChatError::Network(format!("uni finish failed: {e}")))?;
        Ok::<(), LibreChatError>(())
    })
    .await
    .map_err(|_| LibreChatError::Network("uni stream timed out".into()))?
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
