package com.polskiewin.librechat.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LocalProfile(
    @SerialName("node_id") val nodeId: String = "",
    @SerialName("x25519_pub") val x25519Pub: String = "",
    @SerialName("member_number") val memberNumber: Long = 1L,
    @SerialName("username") val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("pronouns") val pronouns: String = "",
    @SerialName("bio") val bio: String = "",
    @SerialName("presence_status") val presenceStatus: String = "online",
    @SerialName("custom_status") val customStatus: String = "",
    @SerialName("avatar_path") val avatarPath: String = "",
    @SerialName("banner_path") val bannerPath: String = "",
    @SerialName("joined_at_ms") val joinedAtMs: Long = 0L,
    @SerialName("updated_at_ms") val updatedAtMs: Long = 0L,
)

@Serializable
data class PeerRecord(
    @SerialName("node_id") val nodeId: String,
    @SerialName("x25519_pub") val x25519Pub: String,
    @SerialName("member_number") val memberNumber: Long = 0L,
    @SerialName("username") val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("pronouns") val pronouns: String = "",
    @SerialName("bio") val bio: String = "",
    @SerialName("presence_status") val presenceStatus: String = "offline",
    @SerialName("custom_status") val customStatus: String = "",
    @SerialName("avatar_path") val avatarPath: String = "",
    @SerialName("banner_path") val bannerPath: String = "",
    @SerialName("joined_at_ms") val joinedAtMs: Long = 0L,
    @SerialName("last_seen_ms") val lastSeenMs: Long = 0L,
    @SerialName("relay_url") val relayUrl: String = "",
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("is_blocked") val isBlocked: Boolean = false,
    @SerialName("friend_status") val friendStatus: String = "none",
)

@Serializable
data class BlockedPeerRecord(
    @SerialName("node_id") val nodeId: String,
    @SerialName("username") val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("reason") val reason: String = "",
    @SerialName("blocked_at_ms") val blockedAtMs: Long = 0L,
)

@Serializable
data class ConversationSummary(
    @SerialName("id") val id: String,
    @SerialName("kind") val kind: String,
    @SerialName("title") val title: String,
    @SerialName("topic") val topic: String = "",
    @SerialName("peer_node_id") val peerNodeId: String = "",
    @SerialName("invite_code") val inviteCode: String = "",
    @SerialName("member_count") val memberCount: Long = 1L,
    @SerialName("last_message_preview") val lastMessagePreview: String = "",
    @SerialName("last_message_at_ms") val lastMessageAtMs: Long = 0L,
    @SerialName("unread_count") val unreadCount: Long = 0L,
)

@Serializable
data class ReactionSummary(
    @SerialName("emoji") val emoji: String,
    @SerialName("count") val count: Long,
    @SerialName("reacted_by_me") val reactedByMe: Boolean,
)

@Serializable
data class MessageRecord(
    @SerialName("id") val id: String,
    @SerialName("conversation_id") val conversationId: String,
    @SerialName("sender_node_id") val senderNodeId: String,
    @SerialName("sender_name") val senderName: String,
    @SerialName("reply_to_id") val replyToId: String? = null,
    @SerialName("reply_preview") val replyPreview: String? = null,
    @SerialName("body") val body: String,
    @SerialName("kind") val kind: String = "text",
    @SerialName("status") val status: String = "sent",
    @SerialName("media_transfer_id") val mediaTransferId: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("total_bytes") val totalBytes: Long? = null,
    @SerialName("bytes_transferred") val bytesTransferred: Long? = null,
    @SerialName("transfer_status") val transferStatus: String? = null,
    @SerialName("local_path") val localPath: String? = null,
    @SerialName("created_at_ms") val createdAtMs: Long = 0L,
    @SerialName("reactions") val reactions: List<ReactionSummary> = emptyList(),
    @SerialName("is_sender_blocked") val isSenderBlocked: Boolean = false,
)

data class TransferSpeedState(
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Double = 0.0,
)

@Serializable
data class AuthBootState(
    @SerialName("has_identity") val hasIdentity: Boolean,
    @SerialName("profile") val profile: LocalProfile? = null,
    @SerialName("endpoint_ticket") val endpointTicket: String = "",
    @SerialName("hide_ip") val hideIp: Boolean = true,
)

@Serializable
data class SignupResult(
    @SerialName("profile") val profile: LocalProfile,
    @SerialName("recovery_phrase") val recoveryPhrase: String,
    @SerialName("armored_backup") val armoredBackup: String,
    @SerialName("endpoint_ticket") val endpointTicket: String,
)

@Serializable
data class CallStateSnapshot(
    @SerialName("active") val active: Boolean = false,
    @SerialName("incoming_active") val incomingActive: Boolean = false,
    @SerialName("local_node_id") val localNodeId: String = "",
    @SerialName("call_id") val callId: String = "",
    @SerialName("conversation_id") val conversationId: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("muted") val muted: Boolean = false,
    @SerialName("deafened") val deafened: Boolean = false,
    @SerialName("screen_sharing") val screenSharing: Boolean = false,
    @SerialName("remote_screen_active") val remoteScreenActive: Boolean = false,
    @SerialName("participants") val participants: List<CallParticipantState> = emptyList(),
    @SerialName("started_at_ms") val startedAtMs: Long = 0L,
    @SerialName("mic_level") val micLevel: Float = 0f,
    @SerialName("state_seq") val stateSeq: Long = 0L,
)

@Serializable
data class CallParticipantState(
    @SerialName("node_id") val nodeId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("muted") val muted: Boolean = false,
    @SerialName("deafened") val deafened: Boolean = false,
    @SerialName("screen_sharing") val screenSharing: Boolean = false,
    @SerialName("speaking") val speaking: Boolean = false,
)

@Serializable
data class CoreEvent(
    @SerialName("type") val type: String,
    @SerialName("conversation_id") val conversationId: String = "",
    @SerialName("peer_node_id") val peerNodeId: String = "",
    @SerialName("sender_node_id") val senderNodeId: String = "",
    @SerialName("message_id") val messageId: String = "",
    @SerialName("is_typing") val isTyping: Boolean = false,
    @SerialName("transfer_id") val transferId: String = "",
    @SerialName("bytes_transferred") val bytesTransferred: Long = 0L,
    @SerialName("total_bytes") val totalBytes: Long = 0L,
    @SerialName("status") val status: String = "",
    @SerialName("call_state") val callState: CallStateSnapshot? = null,
    @SerialName("codec") val codec: String = "",
    @SerialName("width") val width: Int = 0,
    @SerialName("height") val height: Int = 0,
    @SerialName("is_keyframe") val isKeyframe: Boolean = false,
    @SerialName("timestamp_us") val timestampUs: Long = 0L,
    @SerialName("nal_b64") val nalB64: String = "",
)
