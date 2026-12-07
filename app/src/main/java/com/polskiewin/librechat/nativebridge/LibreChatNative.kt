package com.polskiewin.librechat.nativebridge

import android.content.Context
import java.nio.ByteBuffer

object LibreChatNative {
    init {
        System.loadLibrary("librechat_jni")
    }

    external fun initCore(context: Context, dataDir: String, listener: NativeEventListener): String
    external fun getBootState(): String

    // Phase 1: Sovereign identity, onboarding, encrypted backup & rich profiles
    external fun signUp(
        username: String,
        displayName: String,
        passphrase: String,
        pronouns: String,
        bio: String
    ): String

    external fun loginUnlock(passphrase: String): String

    external fun importRecoveryPhrase(
        phrase: String,
        username: String,
        displayName: String,
        newPassphrase: String
    ): String

    external fun importArmoredBackup(
        armoredBackup: String,
        backupPassphrase: String,
        localPassphrase: String,
        username: String,
        displayName: String
    ): String

    external fun exportBackup(passphrase: String): String

    external fun updateProfile(
        displayName: String,
        pronouns: String,
        bio: String,
        avatarPath: String,
        bannerPath: String
    ): String

    external fun getMyEndpointTicket(): String

    // Phase 2: Peers, 1-on-1 DMs, Groups, E2EE Messaging, Typing, Replies, Read Receipts, Reactions
    external fun connectPeerTicket(ticketJson: String): String
    external fun listPeers(): String
    external fun listConversations(): String
    external fun openOrCreateDm(peerNodeId: String): String
    external fun createGroup(title: String, topic: String, memberNodeIdsJson: String): String
    external fun joinGroupByInvite(inviteCode: String): String
    external fun listMessages(conversationId: String, limit: Int): String
    external fun sendMessage(
        conversationId: String,
        body: String,
        replyToId: String?
    ): String
    external fun sendTyping(conversationId: String, isTyping: Boolean): String
    external fun markConversationRead(conversationId: String): String
    external fun toggleReaction(conversationId: String, messageId: String, emoji: String): String

    // Phase 3: Chunked BLAKE3-verified resumable file/media transfers
    external fun sendFile(
        conversationId: String,
        sourcePath: String,
        fileName: String,
        mimeType: String,
        caption: String
    ): String
    external fun resumeIncompleteTransfers(): String

    // Phase 4: Opus/Oboe Voice Calls, Mute/Deafen State Sync, and H.264/VP8 Screen Share
    external fun startVoiceCall(conversationId: String): String
    external fun endVoiceCall(): String
    external fun setCallMuteDeafen(muted: Boolean, deafened: Boolean): String
    external fun setScreenSharingState(active: Boolean): String
    external fun sendScreenShareFrame(
        conversationId: String,
        codec: String,
        width: Int,
        height: Int,
        isKeyframe: Boolean,
        timestampUs: Long,
        nalBuffer: ByteBuffer,
        length: Int
    ): String
    external fun getCallState(): String
    external fun declineIncomingCall(): String
    external fun pushVoicePcmFrame(pcm: ShortArray, length: Int): Float
    external fun popVoicePcmFrame(outPcm: ShortArray, length: Int): Int

    // librecord2: Presence & custom status, sender-only delete, peer blocking
    external fun setPresenceStatus(status: String, customStatus: String): String
    external fun deleteOwnMessage(
        conversationId: String,
        messageId: String,
        deleteAttachment: Boolean
    ): String
    external fun blockPeer(peerNodeId: String, reason: String): String
    external fun unblockPeer(peerNodeId: String): String
    external fun listBlockedPeers(): String
    external fun sendFriendRequest(peerNodeId: String): String
    external fun respondFriendRequest(peerNodeId: String, accept: Boolean): String
    external fun removeFriend(peerNodeId: String): String
    external fun getHideIp(): String
    external fun setHideIp(enabled: Boolean): String
    external fun forwardMessage(sourceMessageId: String, targetConversationId: String): String

    external fun shutdownCore()
}

interface NativeEventListener {
    fun onCoreEvent(eventJson: String)
    fun onScreenShareFrame(
        codec: String,
        width: Int,
        height: Int,
        isKeyframe: Boolean,
        timestampUs: Long,
        nalBytes: ByteArray
    )
}
