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
    @SerialName("accent_color") val accentColor: String = "",
    @SerialName("platform") val platform: String = "Mobile",
    @SerialName("presence_status") val presenceStatus: String = "online",
    @SerialName("custom_status") val customStatus: String = "",
    @SerialName("active_game") val activeGame: String = "",
    @SerialName("badges") val badges: List<String> = emptyList(),
    @SerialName("show_hours_badge") val showHoursBadge: Boolean = true,
    @SerialName("active_hours_tenths") val activeHoursTenths: Long = 0L,
    @SerialName("game_playtime_tag") val gamePlaytimeTag: String = "",
    @SerialName("active_server_id") val activeServerId: String = "",
    @SerialName("server_tag") val serverTag: String = "",
    @SerialName("server_tag_icon") val serverTagIcon: String = "",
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
    @SerialName("accent_color") val accentColor: String = "",
    @SerialName("platform") val platform: String = "",
    @SerialName("presence_status") val presenceStatus: String = "offline",
    @SerialName("custom_status") val customStatus: String = "",
    @SerialName("active_game") val activeGame: String = "",
    @SerialName("badges") val badges: List<String> = emptyList(),
    @SerialName("show_hours_badge") val showHoursBadge: Boolean = true,
    @SerialName("active_hours_tenths") val activeHoursTenths: Long = 0L,
    @SerialName("game_playtime_tag") val gamePlaytimeTag: String = "",
    @SerialName("active_server_id") val activeServerId: String = "",
    @SerialName("server_tag") val serverTag: String = "",
    @SerialName("server_tag_icon") val serverTagIcon: String = "",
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
    @SerialName("server_id") val serverId: String = "",
    @SerialName("channel_order") val channelOrder: Long = 0L,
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
    @SerialName("sender_platform") val senderPlatform: String = "",
    @SerialName("sender_server_tag") val senderServerTag: String = "",
    @SerialName("sender_server_tag_icon") val senderServerTagIcon: String = "",
    @SerialName("sender_badges") val senderBadges: List<String> = emptyList(),
    @SerialName("sender_accent_color") val senderAccentColor: String = "",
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

@Serializable
data class ServerChannelRecord(
    @SerialName("id") val id: String,
    @SerialName("server_id") val serverId: String,
    @SerialName("name") val name: String,
    @SerialName("topic") val topic: String = "",
    @SerialName("kind") val kind: String = "server_text",
    @SerialName("position") val position: Long = 0L,
    @SerialName("unread_count") val unreadCount: Long = 0L,
    @SerialName("last_message_preview") val lastMessagePreview: String = "",
    @SerialName("last_message_at_ms") val lastMessageAtMs: Long = 0L,
)

@Serializable
data class ServerMemberRecord(
    @SerialName("server_id") val serverId: String,
    @SerialName("node_id") val nodeId: String,
    @SerialName("username") val username: String = "",
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_path") val avatarPath: String = "",
    @SerialName("presence_status") val presenceStatus: String = "offline",
    @SerialName("platform") val platform: String = "",
    @SerialName("active_game") val activeGame: String = "",
    @SerialName("role") val role: String = "member",
    @SerialName("joined_at_ms") val joinedAtMs: Long = 0L,
)

@Serializable
data class ServerRecord(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("description") val description: String = "",
    @SerialName("owner_node_id") val ownerNodeId: String = "",
    @SerialName("server_tag") val serverTag: String = "",
    @SerialName("tag_icon") val tagIcon: String = "",
    @SerialName("icon_path") val iconPath: String = "",
    @SerialName("banner_path") val bannerPath: String = "",
    @SerialName("invite_token") val inviteToken: String = "",
    @SerialName("vanity_slug") val vanitySlug: String = "",
    @SerialName("invite_url") val inviteUrl: String = "",
    @SerialName("member_count") val memberCount: Long = 1L,
    @SerialName("channels") val channels: List<ServerChannelRecord> = emptyList(),
    @SerialName("members") val members: List<ServerMemberRecord> = emptyList(),
    @SerialName("my_role") val myRole: String = "member",
    @SerialName("created_at_ms") val createdAtMs: Long = 0L,
    @SerialName("updated_at_ms") val updatedAtMs: Long = 0L,
)

@Serializable
data class ChannelCreateSpec(
    @SerialName("name") val name: String,
    @SerialName("topic") val topic: String = "",
    @SerialName("kind") val kind: String = "server_text",
)

@Serializable
data class WrappedStats(
    @SerialName("total_messages_sent") val totalMessagesSent: Long = 0L,
    @SerialName("total_messages_received") val totalMessagesReceived: Long = 0L,
    @SerialName("top_friend_node_id") val topFriendNodeId: String = "",
    @SerialName("top_friend_name") val topFriendName: String = "",
    @SerialName("top_friend_username") val topFriendUsername: String = "",
    @SerialName("top_friend_avatar_path") val topFriendAvatarPath: String = "",
    @SerialName("top_friend_message_count") val topFriendMessageCount: Long = 0L,
    @SerialName("longest_call_seconds") val longestCallSeconds: Long = 0L,
    @SerialName("longest_call_title") val longestCallTitle: String = "",
    @SerialName("total_call_seconds") val totalCallSeconds: Long = 0L,
    @SerialName("total_calls_count") val totalCallsCount: Long = 0L,
    @SerialName("app_active_seconds") val appActiveSeconds: Long = 0L,
    @SerialName("most_used_emoji") val mostUsedEmoji: String = "",
    @SerialName("most_used_emoji_count") val mostUsedEmojiCount: Long = 0L,
    @SerialName("total_bytes_shared") val totalBytesShared: Long = 0L,
    @SerialName("total_bytes_received") val totalBytesReceived: Long = 0L,
    @SerialName("total_files_shared") val totalFilesShared: Long = 0L,
    @SerialName("servers_joined") val serversJoined: Long = 0L,
    @SerialName("earned_badges") val earnedBadges: List<String> = emptyList(),
)

@Serializable
data class DeepLinkInvitePreview(
    @SerialName("kind") val kind: String,
    @SerialName("node_id") val nodeId: String = "",
    @SerialName("server_id") val serverId: String = "",
    @SerialName("title") val title: String = "",
    @SerialName("subtitle") val subtitle: String = "",
    @SerialName("server_tag") val serverTag: String = "",
    @SerialName("tag_icon") val tagIcon: String = "",
    @SerialName("vanity_slug") val vanitySlug: String = "",
    @SerialName("raw_input") val rawInput: String = "",
)

@Serializable
data class InviteAcceptResult(
    @SerialName("kind") val kind: String,
    @SerialName("peer") val peer: PeerRecord? = null,
    @SerialName("server") val server: ServerRecord? = null,
    @SerialName("conversation") val conversation: ConversationSummary? = null,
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
