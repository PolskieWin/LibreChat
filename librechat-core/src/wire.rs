use rkyv::{Archive, Deserialize, Serialize};

use crate::error::{LibreChatError, Result};

/// Maximum single reliable QUIC control/message frame size (8 MiB, covers profile/server banners & avatars).
pub const MAX_WIRE_FRAME_BYTES: usize = 8 * 1024 * 1024;

/// Maximum unpersisted QUIC datagram payload (keep below conservative QUIC MTU).
pub const MAX_DATAGRAM_BYTES: usize = 1150;

/// Zero-copy top-level wire packet serialized with `rkyv` and validated with `bytecheck`.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub enum WireFrame {
    ProfilePacket(SignedProfilePacket),
    ChatEnvelope(EncryptedChatEnvelope),
    GroupInvite(SignedGroupInvite),
    FileChunkRequest(FileChunkRequest),
    FileChunkResponse(FileChunkResponse),
    ReadReceipt(SignedReadReceipt),
    ScreenFrame(ScreenSharePacket),
    DeleteMessage(SignedDeleteMessage),
    CallStateSync(CallStatePacket),
    FriendAction(SignedFriendAction),
    ServerManifest(SignedServerManifest),
    ServerJoinRequest(SignedServerJoinRequest),
    ServerRoleUpdate(SignedServerRoleUpdate),
    ServerSyncRequest(SignedServerSyncRequest),
}

/// Signed sovereign profile metadata exchanged directly between peers.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedProfilePacket {
    pub node_id: [u8; 32],
    pub x25519_pub: [u8; 32],
    pub member_number: u64,
    pub username: String,
    pub display_name: String,
    pub pronouns: String,
    pub bio: String,
    pub accent_color: String,
    pub platform: String,
    pub presence_status: String,
    pub custom_status: String,
    pub active_game: String,
    pub badges: Vec<String>,
    pub show_hours_badge: bool,
    pub active_hours_tenths: u64,
    pub game_playtime_tag: String,
    pub active_server_id: String,
    pub server_tag: String,
    pub server_tag_icon: String,
    pub joined_at_ms: i64,
    pub updated_at_ms: i64,
    pub avatar_blake3: String,
    pub avatar_bytes: Vec<u8>,
    pub banner_blake3: String,
    pub banner_bytes: Vec<u8>,
    pub signature: [u8; 64],
}

/// End-to-end encrypted chat envelope (1-on-1 DM, group, or P2P server channel message).
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct EncryptedChatEnvelope {
    pub msg_id: String,
    pub conversation_id: String,
    pub conversation_kind: String,
    pub sender_node_id: [u8; 32],
    pub reply_to_id: Option<String>,
    pub msg_kind: String,
    pub ephemeral_x25519_pub: [u8; 32],
    pub nonce: [u8; 12],
    pub ciphertext: Vec<u8>,
    pub sender_key_id: Option<String>,
    pub timestamp_ms: i64,
    pub signature: [u8; 64],
}

/// Signed sender-only message & attachment deletion tombstone.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedDeleteMessage {
    pub message_id: String,
    pub conversation_id: String,
    pub sender_node_id: [u8; 32],
    pub delete_attachment: bool,
    pub deleted_at_ms: i64,
    pub signature: [u8; 64],
}

/// Signed group invitation packet distributing group metadata + encrypted pairwise sender key.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedGroupInvite {
    pub conversation_id: String,
    pub title: String,
    pub topic: String,
    pub creator_node_id: [u8; 32],
    pub member_node_ids: Vec<[u8; 32]>,
    pub ephemeral_x25519_pub: [u8; 32],
    pub nonce: [u8; 12],
    pub encrypted_sender_key: Vec<u8>,
    pub created_at_ms: i64,
    pub signature: [u8; 64],
}

/// Signed read receipt confirming peer read up to `message_id`.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedReadReceipt {
    pub conversation_id: String,
    pub message_id: String,
    pub reader_node_id: [u8; 32],
    pub read_at_ms: i64,
    pub signature: [u8; 64],
}

/// Resumable BLAKE3-verified chunk transfer request.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct FileChunkRequest {
    pub transfer_id: String,
    pub conversation_id: String,
    pub message_id: String,
    pub blake3_root: String,
    pub chunk_index: u32,
}

/// Resumable BLAKE3-verified chunk payload response.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct FileChunkResponse {
    pub transfer_id: String,
    pub chunk_index: u32,
    pub total_chunks: u32,
    pub total_bytes: u64,
    pub chunk_blake3: [u8; 32],
    pub data: Vec<u8>,
}

/// Encoded H.264 / VP8 screen-share frame delivered over dedicated P2P media stream.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ScreenSharePacket {
    pub call_id: String,
    pub conversation_id: String,
    pub sender_node_id: [u8; 32],
    pub seq: u64,
    pub width: u32,
    pub height: u32,
    pub codec: String,
    pub is_keyframe: bool,
    pub timestamp_us: i64,
    pub nal_bytes: Vec<u8>,
}

/// Authoritative voice call membership, mute/deafen, and screen-share state delivered reliably.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct CallStatePacket {
    pub call_id: String,
    pub conversation_id: String,
    pub sender_node_id: [u8; 32],
    pub in_call: bool,
    pub muted: bool,
    pub deafened: bool,
    pub screen_sharing: bool,
    pub updated_at_ms: i64,
}

/// Signed sovereign friend request / accept / decline / remove control packet.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedFriendAction {
    pub sender_node_id: [u8; 32],
    pub sender_x25519_pub: [u8; 32],
    pub sender_username: String,
    pub sender_display_name: String,
    pub target_node_id: [u8; 32],
    pub action: String,
    pub sent_at_ms: i64,
    pub signature: [u8; 64],
}

/// Channel descriptor inside a signed P2P server manifest.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ServerChannelWire {
    pub channel_id: String,
    pub name: String,
    pub topic: String,
    pub kind: String,
    pub position: u32,
}

/// Member descriptor inside a signed P2P server manifest.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct ServerMemberWire {
    pub node_id: [u8; 32],
    pub role: String,
    pub joined_at_ms: i64,
}

/// Ed25519-signed multi-channel P2P Server manifest (with 4-character server tag, icon & banner).
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedServerManifest {
    pub server_id: String,
    pub name: String,
    pub description: String,
    pub owner_node_id: [u8; 32],
    pub owner_x25519_pub: [u8; 32],
    pub server_tag: String,
    pub tag_icon: String,
    pub vanity_slug: String,
    pub invite_token: String,
    pub icon_blake3: String,
    pub icon_bytes: Vec<u8>,
    pub banner_blake3: String,
    pub banner_bytes: Vec<u8>,
    pub channels: Vec<ServerChannelWire>,
    pub members: Vec<ServerMemberWire>,
    pub created_at_ms: i64,
    pub updated_at_ms: i64,
    pub signature: [u8; 64],
}

/// Ed25519-signed P2P server join request carrying the invite token.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedServerJoinRequest {
    pub server_id: String,
    pub invite_token: String,
    pub joiner_node_id: [u8; 32],
    pub joiner_x25519_pub: [u8; 32],
    pub joiner_username: String,
    pub joiner_display_name: String,
    pub sent_at_ms: i64,
    pub signature: [u8; 64],
}

/// Ed25519-signed member role change issued by server owner.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedServerRoleUpdate {
    pub server_id: String,
    pub owner_node_id: [u8; 32],
    pub target_node_id: [u8; 32],
    pub role: String,
    pub updated_at_ms: i64,
    pub signature: [u8; 64],
}

/// Ed25519-signed request for server manifest & channel history catch-up sync.
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub struct SignedServerSyncRequest {
    pub server_id: String,
    pub requester_node_id: [u8; 32],
    pub requester_x25519_pub: [u8; 32],
    pub since_ms: i64,
    pub signature: [u8; 64],
}

/// Unpersisted real-time QUIC datagram (typing pulse, presence heartbeat, Opus voice, call state sync).
#[derive(Archive, Serialize, Deserialize, Debug, Clone, PartialEq, Eq)]
pub enum EphemeralDatagram {
    Typing {
        conversation_id: String,
        sender_node_id: [u8; 32],
        is_typing: bool,
        sent_at_ms: i64,
    },
    PresenceHeartbeat {
        sender_node_id: [u8; 32],
        status: String,
        custom_status: String,
        platform: String,
        active_game: String,
        sent_at_ms: i64,
        signature: [u8; 64],
    },
    VoiceOpus {
        call_id: String,
        conversation_id: String,
        sender_node_id: [u8; 32],
        seq: u32,
        muted: bool,
        deafened: bool,
        speaking: bool,
        opus_frame: Vec<u8>,
    },
    CallStateSync {
        call_id: String,
        conversation_id: String,
        sender_node_id: [u8; 32],
        in_call: bool,
        muted: bool,
        deafened: bool,
        screen_sharing: bool,
        updated_at_ms: i64,
    },
    CallDatagramPing {
        sender_node_id: [u8; 32],
        ts_ms: i64,
    },
    CallDatagramPong {
        sender_node_id: [u8; 32],
        ts_ms: i64,
    },
}

/// Serialize any `WireFrame` into aligned bytes via `rkyv`.
pub fn encode_wire_frame(frame: &WireFrame) -> Result<Vec<u8>> {
    let bytes = rkyv::to_bytes::<rkyv::rancor::Error>(frame)
        .map_err(|e| LibreChatError::Wire(format!("rkyv encode WireFrame failed: {e}")))?;
    if bytes.len() > MAX_WIRE_FRAME_BYTES {
        return Err(LibreChatError::Wire(format!(
            "wire frame exceeds max size ({} > {})",
            bytes.len(),
            MAX_WIRE_FRAME_BYTES
        )));
    }
    Ok(bytes.into_vec())
}

/// Zero-copy validate and access an archived `WireFrame` buffer, then deserialize if needed.
pub fn decode_wire_frame(bytes: &[u8]) -> Result<WireFrame> {
    if bytes.is_empty() || bytes.len() > MAX_WIRE_FRAME_BYTES {
        return Err(LibreChatError::Wire(format!(
            "invalid wire frame length: {}",
            bytes.len()
        )));
    }
    let archived = rkyv::access::<ArchivedWireFrame, rkyv::rancor::Error>(bytes)
        .map_err(|e| LibreChatError::Wire(format!("rkyv bytecheck failed: {e}")))?;
    rkyv::deserialize::<WireFrame, rkyv::rancor::Error>(archived)
        .map_err(|e| LibreChatError::Wire(format!("rkyv deserialize failed: {e}")))
}

/// Serialize an ephemeral datagram with `rkyv` and enforce QUIC datagram MTU bounds.
pub fn encode_datagram(dgram: &EphemeralDatagram) -> Result<Vec<u8>> {
    let bytes = rkyv::to_bytes::<rkyv::rancor::Error>(dgram)
        .map_err(|e| LibreChatError::Wire(format!("rkyv encode datagram failed: {e}")))?;
    if bytes.len() > MAX_DATAGRAM_BYTES {
        return Err(LibreChatError::Wire(format!(
            "datagram exceeds MTU budget ({} > {})",
            bytes.len(),
            MAX_DATAGRAM_BYTES
        )));
    }
    Ok(bytes.into_vec())
}

/// Validate and decode an ephemeral QUIC datagram with zero-copy `bytecheck`.
pub fn decode_datagram(bytes: &[u8]) -> Result<EphemeralDatagram> {
    if bytes.is_empty() || bytes.len() > MAX_DATAGRAM_BYTES {
        return Err(LibreChatError::Wire(format!(
            "invalid datagram size: {}",
            bytes.len()
        )));
    }
    let archived = rkyv::access::<ArchivedEphemeralDatagram, rkyv::rancor::Error>(bytes)
        .map_err(|e| LibreChatError::Wire(format!("datagram bytecheck failed: {e}")))?;
    rkyv::deserialize::<EphemeralDatagram, rkyv::rancor::Error>(archived)
        .map_err(|e| LibreChatError::Wire(format!("datagram deserialize failed: {e}")))
}
