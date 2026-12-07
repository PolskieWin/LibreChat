package com.polskiewin.librechat.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.polskiewin.librechat.call.CallMediaService
import com.polskiewin.librechat.call.ScreenShareDecoder
import com.polskiewin.librechat.model.AuthBootState
import com.polskiewin.librechat.model.BlockedPeerRecord
import com.polskiewin.librechat.model.CallStateSnapshot
import com.polskiewin.librechat.model.ChannelCreateSpec
import com.polskiewin.librechat.model.ConversationSummary
import com.polskiewin.librechat.model.CoreEvent
import com.polskiewin.librechat.model.DeepLinkInvitePreview
import com.polskiewin.librechat.model.InviteAcceptResult
import com.polskiewin.librechat.model.LocalProfile
import com.polskiewin.librechat.model.MessageRecord
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.model.ServerChannelRecord
import com.polskiewin.librechat.model.ServerRecord
import com.polskiewin.librechat.model.SignupResult
import com.polskiewin.librechat.model.TransferSpeedState
import com.polskiewin.librechat.model.WrappedStats
import com.polskiewin.librechat.nativebridge.LibreChatNative
import com.polskiewin.librechat.nativebridge.NativeEventListener
import com.polskiewin.librechat.util.AppFileLogger
import com.polskiewin.librechat.util.GamePresenceDetector
import com.polskiewin.librechat.util.MediaIntentHelper
import com.polskiewin.librechat.util.StagedLocalFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer

@Serializable
private data class NativeResponseEnvelope<T>(
    val ok: Boolean,
    val data: T? = null,
    val error: String? = null,
)

data class LibreChatUiState(
    val bootLoaded: Boolean = false,
    val hasIdentity: Boolean = false,
    val isUnlocked: Boolean = false,
    val localProfile: LocalProfile? = null,
    val endpointTicket: String = "",
    val myInviteUrl: String = "",
    val hideIp: Boolean = true,
    val peers: List<PeerRecord> = emptyList(),
    val blockedPeers: List<BlockedPeerRecord> = emptyList(),
    val servers: List<ServerRecord> = emptyList(),
    val activeServerId: String? = null,
    val conversations: List<ConversationSummary> = emptyList(),
    val activeConversationId: String? = null,
    val messages: List<MessageRecord> = emptyList(),
    val replyingTo: MessageRecord? = null,
    val stagedUpload: StagedLocalFile? = null,
    val transferSpeeds: Map<String, TransferSpeedState> = emptyMap(),
    val typingPeers: Map<String, Set<String>> = emptyMap(),
    val callState: CallStateSnapshot = CallStateSnapshot(),
    val isSpeakerOn: Boolean = true,
    val wrappedStats: WrappedStats? = null,
    val pendingInvitePreview: DeepLinkInvitePreview? = null,
    val autoGamePresenceEnabled: Boolean = false,
    val hasUsageStatsAccess: Boolean = false,
    val detectedGameName: String? = null,
    val signupResult: SignupResult? = null,
    val exportedBackup: String? = null,
    val busyMessage: String? = null,
    val errorBanner: String? = null,
    val statusBanner: String? = null,
)

class LibreChatViewModel(application: Application) : AndroidViewModel(application), NativeEventListener {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val _ui = MutableStateFlow(LibreChatUiState())
    val ui: StateFlow<LibreChatUiState> = _ui.asStateFlow()

    val screenShareDecoder = ScreenShareDecoder()

    private val typingExpiryJobs = mutableMapOf<String, Job>()
    private val transferSamples = mutableMapOf<String, Pair<Long, Long>>() // transferId -> (bytes, timestampMs)
    private var lastTypingSentMs = 0L
    private var typingAutoStopJob: Job? = null
    private var activityHeartbeatJob: Job? = null
    private var pendingDeepLinkUri: String? = null

    init {
        val ctx = getApplication<Application>()
        _ui.update {
            it.copy(
                autoGamePresenceEnabled = GamePresenceDetector.isOptInEnabled(ctx),
                hasUsageStatsAccess = GamePresenceDetector.hasUsageStatsPermission(ctx)
            )
        }
        initializeEngine()
    }

    private fun initializeEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val dataDir = File(app.filesDir, "librechat_core").apply { mkdirs() }
            val initRaw = runCatching {
                LibreChatNative.initCore(app.applicationContext, dataDir.absolutePath, this@LibreChatViewModel)
            }.getOrElse { err ->
                AppFileLogger.e("Core", "Native core load failed", err)
                _ui.update { it.copy(bootLoaded = true, errorBanner = "Native core load failed: ${err.message}") }
                return@launch
            }
            AppFileLogger.i("Core", "initCore completed (hasInitErr=${decodeError(initRaw) != null})")
            val bootRaw = LibreChatNative.getBootState()
            val bootRes = decodeResponse<AuthBootState>(bootRaw)
            if (bootRes.ok && bootRes.data != null) {
                val boot = bootRes.data
                _ui.update {
                    it.copy(
                        bootLoaded = true,
                        hasIdentity = boot.hasIdentity,
                        localProfile = boot.profile,
                        endpointTicket = boot.endpointTicket,
                        hideIp = boot.hideIp,
                    )
                }
            } else {
                _ui.update {
                    it.copy(
                        bootLoaded = true,
                        errorBanner = bootRes.error ?: decodeError(initRaw) ?: "Failed to read boot state"
                    )
                }
            }
        }
    }

    fun signUp(
        username: String,
        displayName: String,
        passphrase: String,
        pronouns: String,
        bio: String,
    ) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "Generating Ed25519 / X25519 keys...", errorBanner = null) }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<SignupResult>(
                    LibreChatNative.signUp(
                        username.trim(),
                        displayName.trim(),
                        passphrase,
                        pronouns.trim(),
                        bio.trim()
                    )
                )
            }
            if (res.ok && res.data != null) {
                val data = res.data
                _ui.update {
                    it.copy(
                        busyMessage = null,
                        hasIdentity = true,
                        isUnlocked = true,
                        localProfile = data.profile,
                        endpointTicket = data.endpointTicket,
                        signupResult = data,
                        statusBanner = "Sovereign identity created. Back up your 24-word phrase."
                    )
                }
                refreshLists()
                onUnlockedSessionReady()
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Sign up failed") }
            }
        }
    }

    fun dismissSignupResult() {
        _ui.update { it.copy(signupResult = null) }
    }

    fun loginWithPassphrase(passphrase: String) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "Unlocking sovereign keystore...", errorBanner = null) }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<AuthBootState>(LibreChatNative.loginUnlock(passphrase))
            }
            if (res.ok && res.data != null) {
                val data = res.data
                _ui.update {
                    it.copy(
                        busyMessage = null,
                        hasIdentity = true,
                        isUnlocked = true,
                        localProfile = data.profile,
                        endpointTicket = data.endpointTicket,
                        hideIp = data.hideIp,
                    )
                }
                refreshLists()
                onUnlockedSessionReady()
                withContext(Dispatchers.IO) { LibreChatNative.resumeIncompleteTransfers() }
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Unlock failed") }
            }
        }
    }

    fun unlockAfterBiometric(fallbackPassphrase: String) {
        if (fallbackPassphrase.isNotBlank()) {
            loginWithPassphrase(fallbackPassphrase)
        }
    }

    fun importRecoveryPhrase(
        phrase: String,
        username: String,
        displayName: String,
        newPassphrase: String,
    ) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "Deriving keys from 24-word phrase...", errorBanner = null) }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<AuthBootState>(
                    LibreChatNative.importRecoveryPhrase(
                        phrase.trim(),
                        username.trim(),
                        displayName.trim(),
                        newPassphrase
                    )
                )
            }
            if (res.ok && res.data != null) {
                val data = res.data
                _ui.update {
                    it.copy(
                        busyMessage = null,
                        hasIdentity = true,
                        isUnlocked = true,
                        localProfile = data.profile,
                        endpointTicket = data.endpointTicket,
                        hideIp = data.hideIp,
                        statusBanner = "Identity restored from recovery phrase."
                    )
                }
                refreshLists()
                onUnlockedSessionReady()
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Import failed") }
            }
        }
    }

    fun importArmoredBackup(
        armored: String,
        backupPassphrase: String,
        localPassphrase: String,
        username: String,
        displayName: String,
    ) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "Decrypting LCKEY1 backup...", errorBanner = null) }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<AuthBootState>(
                    LibreChatNative.importArmoredBackup(
                        armored.trim(),
                        backupPassphrase,
                        localPassphrase,
                        username.trim(),
                        displayName.trim()
                    )
                )
            }
            if (res.ok && res.data != null) {
                val data = res.data
                _ui.update {
                    it.copy(
                        busyMessage = null,
                        hasIdentity = true,
                        isUnlocked = true,
                        localProfile = data.profile,
                        endpointTicket = data.endpointTicket,
                        hideIp = data.hideIp,
                        statusBanner = "Backup imported and QUIC node online."
                    )
                }
                refreshLists()
                onUnlockedSessionReady()
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Backup import failed") }
            }
        }
    }

    fun exportBackup(passphrase: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<SignupResult>(LibreChatNative.exportBackup(passphrase))
            }
            if (res.ok && res.data != null) {
                _ui.update {
                    it.copy(
                        exportedBackup = "Recovery Phrase:\n${res.data.recoveryPhrase}\n\nEncrypted Seed Backup:\n${res.data.armoredBackup}",
                        statusBanner = "Backup generated. Store it offline."
                    )
                }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Backup export failed") }
            }
        }
    }

    fun clearExportedBackup() {
        _ui.update { it.copy(exportedBackup = null) }
    }

    fun updateProfile(
        displayName: String,
        pronouns: String,
        bio: String,
        accentColor: String,
        badges: List<String>,
        showHoursBadge: Boolean,
        gamePlaytimeTag: String,
        activeServerId: String,
        avatarUri: Uri?,
        bannerUri: Uri?,
    ) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val current = _ui.value.localProfile
            val avatarPath = if (avatarUri != null) {
                withContext(Dispatchers.IO) {
                    MediaIntentHelper.compressImageToWebp(
                        ctx,
                        avatarUri,
                        subdir = "avatars",
                        maxWidth = 512,
                        maxHeight = 512,
                        maxBytes = 160 * 1024
                    )?.path
                } ?: current?.avatarPath.orEmpty()
            } else {
                current?.avatarPath.orEmpty()
            }
            val bannerPath = if (bannerUri != null) {
                withContext(Dispatchers.IO) {
                    MediaIntentHelper.compressImageToWebp(
                        ctx,
                        bannerUri,
                        subdir = "banners",
                        maxWidth = 1280,
                        maxHeight = 480,
                        maxBytes = 260 * 1024
                    )?.path
                } ?: current?.bannerPath.orEmpty()
            } else {
                current?.bannerPath.orEmpty()
            }

            val badgesJson = json.encodeToString(badges)
            val res = withContext(Dispatchers.IO) {
                decodeResponse<LocalProfile>(
                    LibreChatNative.updateProfile(
                        displayName.trim(),
                        pronouns.trim(),
                        bio.trim(),
                        accentColor.trim(),
                        badgesJson,
                        showHoursBadge,
                        gamePlaytimeTag.trim(),
                        activeServerId.trim(),
                        avatarPath,
                        bannerPath
                    )
                )
            }
            if (res.ok && res.data != null) {
                _ui.update {
                    it.copy(
                        localProfile = res.data,
                        statusBanner = "Profile updated & broadcast to peers."
                    )
                }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Profile update failed") }
            }
        }
    }

    fun equipServerTag(serverId: String) {
        val prof = _ui.value.localProfile ?: return
        val nextServerId = if (prof.activeServerId == serverId) "" else serverId
        updateProfile(
            displayName = prof.displayName,
            pronouns = prof.pronouns,
            bio = prof.bio,
            accentColor = prof.accentColor,
            badges = prof.badges,
            showHoursBadge = prof.showHoursBadge,
            gamePlaytimeTag = prof.gamePlaytimeTag,
            activeServerId = nextServerId,
            avatarUri = null,
            bannerUri = null
        )
    }

    fun connectPeerTicket(ticket: String, sendFriendRequest: Boolean = false) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "Hole-punching QUIC peer...", errorBanner = null) }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<PeerRecord>(LibreChatNative.connectPeerTicket(ticket.trim()))
            }
            if (res.ok && res.data != null) {
                val peer = res.data
                if (sendFriendRequest) {
                    withContext(Dispatchers.IO) {
                        LibreChatNative.sendFriendRequest(peer.nodeId)
                    }
                }
                val dmRes = withContext(Dispatchers.IO) {
                    decodeResponse<ConversationSummary>(LibreChatNative.openOrCreateDm(peer.nodeId))
                }
                refreshLists()
                if (dmRes.ok && dmRes.data != null) {
                    openConversation(dmRes.data.id)
                }
                val msg = if (sendFriendRequest) {
                    "Connected & friend request sent to ${peer.displayName}"
                } else {
                    "Connected E2EE session with ${peer.displayName}"
                }
                _ui.update { it.copy(busyMessage = null, statusBanner = msg) }
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Peer connection failed") }
            }
        }
    }

    fun sendFriendRequest(peerNodeId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<PeerRecord>(LibreChatNative.sendFriendRequest(peerNodeId))
            }
            if (res.ok && res.data != null) {
                refreshLists()
                val msg = if (res.data.friendStatus == "friends") {
                    "You are now friends with ${res.data.displayName}"
                } else {
                    "Friend request sent to ${res.data.displayName}"
                }
                _ui.update { it.copy(statusBanner = msg) }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to send friend request") }
            }
        }
    }

    fun respondFriendRequest(peerNodeId: String, accept: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<PeerRecord>(LibreChatNative.respondFriendRequest(peerNodeId, accept))
            }
            if (res.ok && res.data != null) {
                refreshLists()
                val msg = if (accept) {
                    "Accepted ${res.data.displayName}'s friend request"
                } else {
                    "Declined ${res.data.displayName}'s friend request"
                }
                _ui.update { it.copy(statusBanner = msg) }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Friend action failed") }
            }
        }
    }

    fun removeFriend(peerNodeId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<PeerRecord>(LibreChatNative.removeFriend(peerNodeId))
            }
            if (res.ok && res.data != null) {
                refreshLists()
                _ui.update { it.copy(statusBanner = "Removed ${res.data.displayName} from friends") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to remove friend") }
            }
        }
    }

    fun openDmWithPeer(peerNodeId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ConversationSummary>(LibreChatNative.openOrCreateDm(peerNodeId))
            }
            if (res.ok && res.data != null) {
                refreshLists()
                openConversation(res.data.id)
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to open DM") }
            }
        }
    }

    fun createGroup(title: String, topic: String, memberNodeIds: List<String>) {
        viewModelScope.launch {
            val idsJson = json.encodeToString(memberNodeIds)
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ConversationSummary>(
                    LibreChatNative.createGroup(title.trim(), topic.trim(), idsJson)
                )
            }
            if (res.ok && res.data != null) {
                refreshLists()
                openConversation(res.data.id)
                _ui.update { it.copy(statusBanner = "Encrypted group \"${res.data.title}\" created") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Group creation failed") }
            }
        }
    }

    fun joinGroupByInvite(inviteCode: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ConversationSummary>(LibreChatNative.joinGroupByInvite(inviteCode.trim()))
            }
            if (res.ok && res.data != null) {
                refreshLists()
                openConversation(res.data.id)
                _ui.update { it.copy(statusBanner = "Joined group ${res.data.title}") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Invalid group invite code") }
            }
        }
    }

    fun openConversation(conversationId: String?) {
        val switched = _ui.value.activeConversationId != conversationId
        _ui.update {
            it.copy(
                activeConversationId = conversationId,
                messages = if (switched) emptyList() else it.messages,
                stagedUpload = if (switched) null else it.stagedUpload,
                replyingTo = null
            )
        }
        if (conversationId != null) {
            refreshMessages(conversationId)
            viewModelScope.launch(Dispatchers.IO) {
                LibreChatNative.markConversationRead(conversationId)
                refreshLists()
            }
        }
    }

    fun setReplyingTo(msg: MessageRecord?) {
        _ui.update { it.copy(replyingTo = msg) }
    }

    fun sendMessage(conversationId: String, text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        val replyId = _ui.value.replyingTo?.id
        _ui.update { it.copy(replyingTo = null) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<MessageRecord>(LibreChatNative.sendMessage(conversationId, body, replyId))
            }
            if (res.ok) {
                refreshMessages(conversationId)
                refreshLists()
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Message delivery failed") }
            }
        }
    }

    fun onComposerTyping(conversationId: String, isTyping: Boolean) {
        typingAutoStopJob?.cancel()
        if (!isTyping) {
            lastTypingSentMs = 0L
            viewModelScope.launch(Dispatchers.IO) {
                LibreChatNative.sendTyping(conversationId, false)
            }
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastTypingSentMs >= 1400L) {
            lastTypingSentMs = now
            viewModelScope.launch(Dispatchers.IO) {
                LibreChatNative.sendTyping(conversationId, true)
            }
        }
        typingAutoStopJob = viewModelScope.launch {
            delay(2800L)
            lastTypingSentMs = 0L
            withContext(Dispatchers.IO) {
                LibreChatNative.sendTyping(conversationId, false)
            }
        }
    }

    fun toggleReaction(conversationId: String, messageId: String, emoji: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                LibreChatNative.toggleReaction(conversationId, messageId, emoji)
            }
            refreshMessages(conversationId)
        }
    }

    fun stageUploadFile(uri: Uri) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val staged = withContext(Dispatchers.IO) { MediaIntentHelper.stageUriToCache(ctx, uri, "outgoing") }
            if (staged == null) {
                _ui.update { it.copy(errorBanner = "Unable to inspect selected file") }
            } else {
                _ui.update { it.copy(stagedUpload = staged) }
            }
        }
    }

    fun cancelStagedUpload() {
        val staged = _ui.value.stagedUpload
        _ui.update { it.copy(stagedUpload = null) }
        if (staged != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { File(staged.path).delete() }
            }
        }
    }

    fun confirmSendStagedFile(conversationId: String, caption: String) {
        val staged = _ui.value.stagedUpload ?: return
        _ui.update { it.copy(stagedUpload = null) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<MessageRecord>(
                    LibreChatNative.sendFile(
                        conversationId,
                        staged.path,
                        staged.fileName,
                        staged.mimeType,
                        caption.trim()
                    )
                )
            }
            if (res.ok) {
                refreshMessages(conversationId)
                refreshLists()
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "File transfer failed") }
            }
        }
    }

    fun sendPickedFile(conversationId: String, uri: Uri, caption: String) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val staged = withContext(Dispatchers.IO) { MediaIntentHelper.stageUriToCache(ctx, uri, "outgoing") }
            if (staged == null) {
                _ui.update { it.copy(errorBanner = "Unable to read selected file") }
                return@launch
            }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<MessageRecord>(
                    LibreChatNative.sendFile(
                        conversationId,
                        staged.path,
                        staged.fileName,
                        staged.mimeType,
                        caption.trim()
                    )
                )
            }
            if (res.ok) {
                refreshMessages(conversationId)
                refreshLists()
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "File transfer failed") }
            }
        }
    }

    fun setPresenceStatus(status: String, customStatus: String, activeGame: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<LocalProfile>(
                    LibreChatNative.setPresenceStatus(
                        status.trim(),
                        customStatus.trim(),
                        activeGame.trim()
                    )
                )
            }
            if (res.ok && res.data != null) {
                _ui.update {
                    it.copy(
                        localProfile = res.data,
                        statusBanner = if (res.data.activeGame.isNotBlank()) {
                            "Playing ${res.data.activeGame} • ${res.data.platform}"
                        } else {
                            "Presence set to ${res.data.presenceStatus}"
                        }
                    )
                }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to update presence") }
            }
        }
    }

    fun setAutoGamePresence(enabled: Boolean) {
        val ctx = getApplication<Application>()
        GamePresenceDetector.setOptInEnabled(ctx, enabled)
        val hasPerm = GamePresenceDetector.hasUsageStatsPermission(ctx)
        _ui.update {
            it.copy(
                autoGamePresenceEnabled = enabled,
                hasUsageStatsAccess = hasPerm
            )
        }
        if (enabled && hasPerm) {
            pollOptInGamePresence()
        } else if (!enabled) {
            _ui.update { it.copy(detectedGameName = null) }
        }
    }

    fun refreshUsageAccessStatus() {
        val ctx = getApplication<Application>()
        val hasPerm = GamePresenceDetector.hasUsageStatsPermission(ctx)
        val optedIn = GamePresenceDetector.isOptInEnabled(ctx)
        _ui.update {
            it.copy(
                hasUsageStatsAccess = hasPerm,
                autoGamePresenceEnabled = optedIn
            )
        }
        if (optedIn && hasPerm && _ui.value.isUnlocked) {
            pollOptInGamePresence()
        }
    }

    private fun pollOptInGamePresence() {
        val ctx = getApplication<Application>()
        val detected = GamePresenceDetector.detectForegroundGame(ctx)
        _ui.update { it.copy(detectedGameName = detected) }
        val prof = _ui.value.localProfile ?: return
        if (detected != null && detected != prof.activeGame) {
            setPresenceStatus(prof.presenceStatus, prof.customStatus, detected)
        }
    }

    fun selectServer(serverId: String?) {
        _ui.update { it.copy(activeServerId = serverId) }
    }

    fun openServerChannel(channel: ServerChannelRecord) {
        if (channel.kind == "server_voice") {
            startVoiceCall(channel.id, channel.name)
        } else {
            openConversation(channel.id)
        }
    }

    fun createServer(
        name: String,
        description: String,
        serverTag: String,
        tagIcon: String,
        vanitySlug: String,
        iconUri: Uri?,
        bannerUri: Uri?,
        extraChannels: List<ChannelCreateSpec>,
        memberNodeIds: List<String>,
    ) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val iconPath = if (iconUri != null) {
                withContext(Dispatchers.IO) {
                    MediaIntentHelper.compressImageToWebp(
                        ctx,
                        iconUri,
                        subdir = "servers",
                        maxWidth = 512,
                        maxHeight = 512,
                        maxBytes = 180 * 1024
                    )?.path.orEmpty()
                }
            } else ""
            val bannerPath = if (bannerUri != null) {
                withContext(Dispatchers.IO) {
                    MediaIntentHelper.compressImageToWebp(
                        ctx,
                        bannerUri,
                        subdir = "servers",
                        maxWidth = 1280,
                        maxHeight = 480,
                        maxBytes = 260 * 1024
                    )?.path.orEmpty()
                }
            } else ""

            val extraJson = json.encodeToString(extraChannels)
            val membersJson = json.encodeToString(memberNodeIds)
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ServerRecord>(
                    LibreChatNative.createServer(
                        name.trim(),
                        description.trim(),
                        serverTag.trim(),
                        tagIcon.trim(),
                        vanitySlug.trim(),
                        iconPath,
                        bannerPath,
                        extraJson,
                        membersJson
                    )
                )
            }
            if (res.ok && res.data != null) {
                refreshLists()
                _ui.update {
                    it.copy(
                        activeServerId = res.data.id,
                        statusBanner = "P2P Server \"${res.data.name}\" created (zero paywall)"
                    )
                }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Server creation failed") }
            }
        }
    }

    fun updateServerMetadata(
        serverId: String,
        name: String,
        description: String,
        serverTag: String,
        tagIcon: String,
        vanitySlug: String,
        iconUri: Uri?,
        bannerUri: Uri?,
    ) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val iconPath = if (iconUri != null) {
                withContext(Dispatchers.IO) {
                    MediaIntentHelper.compressImageToWebp(
                        ctx,
                        iconUri,
                        subdir = "servers",
                        maxWidth = 512,
                        maxHeight = 512,
                        maxBytes = 180 * 1024
                    )?.path.orEmpty()
                }
            } else ""
            val bannerPath = if (bannerUri != null) {
                withContext(Dispatchers.IO) {
                    MediaIntentHelper.compressImageToWebp(
                        ctx,
                        bannerUri,
                        subdir = "servers",
                        maxWidth = 1280,
                        maxHeight = 480,
                        maxBytes = 260 * 1024
                    )?.path.orEmpty()
                }
            } else ""

            val res = withContext(Dispatchers.IO) {
                decodeResponse<ServerRecord>(
                    LibreChatNative.updateServerMetadata(
                        serverId,
                        name.trim(),
                        description.trim(),
                        serverTag.trim(),
                        tagIcon.trim(),
                        vanitySlug.trim(),
                        iconPath,
                        bannerPath
                    )
                )
            }
            if (res.ok && res.data != null) {
                refreshLists()
                _ui.update { it.copy(statusBanner = "Updated server \"${res.data.name}\"") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Server update failed") }
            }
        }
    }

    fun createServerChannel(serverId: String, name: String, topic: String, kind: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ServerRecord>(
                    LibreChatNative.createServerChannel(serverId, name.trim(), topic.trim(), kind)
                )
            }
            if (res.ok && res.data != null) {
                refreshLists()
                _ui.update { it.copy(statusBanner = "Channel #${name.trim()} added") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Channel creation failed") }
            }
        }
    }

    fun setServerMemberRole(serverId: String, targetNodeId: String, role: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ServerRecord>(
                    LibreChatNative.setServerMemberRole(serverId, targetNodeId, role)
                )
            }
            if (res.ok && res.data != null) {
                refreshLists()
                _ui.update { it.copy(statusBanner = "Updated role to ${role.uppercase()}") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Role update failed") }
            }
        }
    }

    fun syncServer(serverId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<ServerRecord>(LibreChatNative.syncServer(serverId))
            }
            if (res.ok) {
                refreshLists()
                _ui.update { it.copy(statusBanner = "Synced server state & history P2P") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Server sync failed") }
            }
        }
    }

    fun handleIncomingDeepLink(rawUri: String) {
        val clean = rawUri.trim()
        if (clean.isEmpty()) return
        if (!_ui.value.isUnlocked) {
            pendingDeepLinkUri = clean
            return
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<DeepLinkInvitePreview>(LibreChatNative.parseDeepLinkInvite(clean))
            }
            if (res.ok && res.data != null) {
                _ui.update { it.copy(pendingInvitePreview = res.data) }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Invalid LibreCord invite link") }
            }
        }
    }

    fun dismissInvitePreview() {
        _ui.update { it.copy(pendingInvitePreview = null) }
    }

    fun confirmAcceptInvite(rawInput: String) {
        _ui.update { it.copy(pendingInvitePreview = null, busyMessage = "Joining P2P invite...") }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<InviteAcceptResult>(LibreChatNative.acceptDeepLinkInvite(rawInput))
            }
            if (res.ok && res.data != null) {
                val acc = res.data
                refreshLists()
                when {
                    acc.server != null -> {
                        _ui.update {
                            it.copy(
                                busyMessage = null,
                                activeServerId = acc.server.id,
                                activeConversationId = null,
                                statusBanner = "Joined server ${acc.server.name}"
                            )
                        }
                    }
                    acc.conversation != null -> {
                        _ui.update {
                            it.copy(
                                busyMessage = null,
                                statusBanner = "Connected to ${acc.conversation.title}"
                            )
                        }
                        openConversation(acc.conversation.id)
                    }
                    else -> {
                        _ui.update { it.copy(busyMessage = null, statusBanner = "Invite accepted") }
                    }
                }
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Failed to accept invite") }
            }
        }
    }

    fun loadWrappedStats() {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<WrappedStats>(LibreChatNative.getWrappedStats())
            }
            if (res.ok && res.data != null) {
                _ui.update { it.copy(wrappedStats = res.data) }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to compute Wrapped stats") }
            }
        }
    }

    private fun onUnlockedSessionReady() {
        startActivityAndGameLoop()
        pendingDeepLinkUri?.let { queued ->
            pendingDeepLinkUri = null
            handleIncomingDeepLink(queued)
        }
    }

    private fun startActivityAndGameLoop() {
        activityHeartbeatJob?.cancel()
        activityHeartbeatJob = viewModelScope.launch {
            while (true) {
                delay(30_000L)
                withContext(Dispatchers.IO) {
                    runCatching { LibreChatNative.recordActivityPulse(30L) }
                }
                val ctx = getApplication<Application>()
                if (GamePresenceDetector.isOptInEnabled(ctx) &&
                    GamePresenceDetector.hasUsageStatsPermission(ctx)
                ) {
                    val detected = withContext(Dispatchers.IO) {
                        GamePresenceDetector.detectForegroundGame(ctx)
                    }
                    _ui.update { it.copy(detectedGameName = detected) }
                    val prof = _ui.value.localProfile
                    if (prof != null && detected != null && detected != prof.activeGame) {
                        setPresenceStatus(prof.presenceStatus, prof.customStatus, detected)
                    }
                }
            }
        }
    }

    fun deleteOwnMessage(conversationId: String, messageId: String, deleteAttachment: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<Boolean>(
                    LibreChatNative.deleteOwnMessage(conversationId, messageId, deleteAttachment)
                )
            }
            if (res.ok) {
                refreshMessages(conversationId)
                refreshLists()
                _ui.update { it.copy(statusBanner = "Message deleted for you & peers") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Cannot delete message") }
            }
        }
    }

    fun forwardMessage(sourceMessageId: String, targetConversationId: String) {
        viewModelScope.launch {
            val targetName = _ui.value.conversations
                .find { it.id == targetConversationId }
                ?.title
                ?: "selected chat"
            val res = withContext(Dispatchers.IO) {
                decodeResponse<MessageRecord>(
                    LibreChatNative.forwardMessage(sourceMessageId, targetConversationId)
                )
            }
            if (res.ok) {
                refreshLists()
                if (_ui.value.activeConversationId == targetConversationId) {
                    refreshMessages(targetConversationId)
                }
                _ui.update { it.copy(statusBanner = "Forwarded message to $targetName") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to forward message") }
            }
        }
    }

    fun setHideIp(enabled: Boolean) {
        viewModelScope.launch {
            _ui.update { it.copy(busyMessage = "Updating IP privacy transport...") }
            val res = withContext(Dispatchers.IO) {
                decodeResponse<AuthBootState>(LibreChatNative.setHideIp(enabled))
            }
            if (res.ok && res.data != null) {
                val boot = res.data
                _ui.update {
                    it.copy(
                        busyMessage = null,
                        hideIp = boot.hideIp,
                        endpointTicket = boot.endpointTicket.ifBlank { it.endpointTicket },
                        statusBanner = if (boot.hideIp) {
                            "Hide IP enabled (relay-only mode active)"
                        } else {
                            "Hide IP disabled (direct + relay mode active)"
                        }
                    )
                }
            } else {
                _ui.update { it.copy(busyMessage = null, errorBanner = res.error ?: "Failed to update Hide IP setting") }
            }
        }
    }

    fun blockPeer(peerNodeId: String, reason: String = "") {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<Boolean>(LibreChatNative.blockPeer(peerNodeId, reason))
            }
            if (res.ok) {
                refreshLists()
                _ui.value.activeConversationId?.let { refreshMessages(it) }
                _ui.update { it.copy(statusBanner = "User blocked and dropped from mesh") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Block failed") }
            }
        }
    }

    fun unblockPeer(peerNodeId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<Boolean>(LibreChatNative.unblockPeer(peerNodeId))
            }
            if (res.ok) {
                refreshLists()
                _ui.value.activeConversationId?.let { refreshMessages(it) }
                _ui.update { it.copy(statusBanner = "User unblocked") }
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Unblock failed") }
            }
        }
    }

    fun startVoiceCall(conversationId: String, title: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<CallStateSnapshot>(LibreChatNative.startVoiceCall(conversationId))
            }
            if (res.ok && res.data != null) {
                _ui.update { it.copy(callState = res.data) }
                val ctx = getApplication<Application>()
                val svcIntent = Intent(ctx, CallMediaService::class.java).apply {
                    action = CallMediaService.ACTION_START_CALL
                    putExtra(CallMediaService.EXTRA_CONVERSATION_ID, conversationId)
                    putExtra(CallMediaService.EXTRA_TITLE, title)
                    putExtra(CallMediaService.EXTRA_SPEAKER_ON, _ui.value.isSpeakerOn)
                }
                ctx.startForegroundService(svcIntent)
            } else {
                _ui.update { it.copy(errorBanner = res.error ?: "Failed to start voice call") }
            }
        }
    }

    fun reportError(message: String) {
        _ui.update { it.copy(errorBanner = message) }
    }

    fun toggleSpeaker() {
        val next = !_ui.value.isSpeakerOn
        _ui.update { it.copy(isSpeakerOn = next) }
        if (_ui.value.callState.active) {
            val ctx = getApplication<Application>()
            ctx.startService(Intent(ctx, CallMediaService::class.java).apply {
                action = CallMediaService.ACTION_TOGGLE_SPEAKER
                putExtra(CallMediaService.EXTRA_SPEAKER_ON, next)
            })
        }
    }

    fun declineIncomingCall() {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<CallStateSnapshot>(LibreChatNative.declineIncomingCall())
            }
            _ui.update { it.copy(callState = res.data ?: CallStateSnapshot()) }
        }
    }

    fun toggleMute() {
        val current = _ui.value.callState
        if (!current.active) return
        val nextMuted = !current.muted
        val nextDeafened = if (!nextMuted) false else current.deafened
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<CallStateSnapshot>(LibreChatNative.setCallMuteDeafen(nextMuted, nextDeafened))
            }
            if (res.ok && res.data != null) {
                _ui.update { it.copy(callState = res.data) }
            }
        }
    }

    fun toggleDeafen() {
        val current = _ui.value.callState
        if (!current.active) return
        val nextDeafened = !current.deafened
        val nextMuted = if (nextDeafened) true else current.muted
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<CallStateSnapshot>(LibreChatNative.setCallMuteDeafen(nextMuted, nextDeafened))
            }
            if (res.ok && res.data != null) {
                _ui.update { it.copy(callState = res.data) }
            }
        }
    }

    fun onMediaProjectionResult(conversationId: String, resultCode: Int, data: Intent?) {
        val ctx = getApplication<Application>()
        val svcIntent = Intent(ctx, CallMediaService::class.java).apply {
            action = CallMediaService.ACTION_START_SCREEN_SHARE
            putExtra(CallMediaService.EXTRA_CONVERSATION_ID, conversationId)
            putExtra(CallMediaService.EXTRA_RESULT_CODE, resultCode)
            putExtra(CallMediaService.EXTRA_RESULT_DATA, data)
        }
        ctx.startForegroundService(svcIntent)
    }

    fun stopScreenShare() {
        val ctx = getApplication<Application>()
        val svcIntent = Intent(ctx, CallMediaService::class.java).apply {
            action = CallMediaService.ACTION_STOP_SCREEN_SHARE
        }
        ctx.startService(svcIntent)
    }

    fun endVoiceCall() {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            ctx.startService(Intent(ctx, CallMediaService::class.java).apply {
                action = CallMediaService.ACTION_STOP_ALL
            })
            val res = withContext(Dispatchers.IO) {
                decodeResponse<CallStateSnapshot>(LibreChatNative.endVoiceCall())
            }
            screenShareDecoder.stop()
            _ui.update { it.copy(callState = res.data ?: CallStateSnapshot()) }
        }
    }

    fun refreshLists() {
        viewModelScope.launch {
            val bundle = withContext(Dispatchers.IO) {
                listOf(
                    decodeResponse<List<PeerRecord>>(LibreChatNative.listPeers()),
                    decodeResponse<List<BlockedPeerRecord>>(LibreChatNative.listBlockedPeers()),
                    decodeResponse<List<ConversationSummary>>(LibreChatNative.listConversations()),
                    decodeResponse<List<ServerRecord>>(LibreChatNative.listServers()),
                    LibreChatNative.getMyEndpointTicket(),
                    LibreChatNative.buildMyInviteUrl("")
                )
            }
            @Suppress("UNCHECKED_CAST")
            val typedPeers = bundle[0] as NativeResponseEnvelope<List<PeerRecord>>
            @Suppress("UNCHECKED_CAST")
            val typedBlocked = bundle[1] as NativeResponseEnvelope<List<BlockedPeerRecord>>
            @Suppress("UNCHECKED_CAST")
            val typedConvs = bundle[2] as NativeResponseEnvelope<List<ConversationSummary>>
            @Suppress("UNCHECKED_CAST")
            val typedServers = bundle[3] as NativeResponseEnvelope<List<ServerRecord>>
            val ticketRes = decodeResponse<String>(bundle[4] as String)
            val inviteUrlRes = decodeResponse<String>(bundle[5] as String)
            val bootRes = withContext(Dispatchers.IO) {
                decodeResponse<AuthBootState>(LibreChatNative.getBootState())
            }
            _ui.update { state ->
                state.copy(
                    localProfile = bootRes.data?.profile ?: state.localProfile,
                    peers = typedPeers.data ?: state.peers,
                    blockedPeers = typedBlocked.data ?: state.blockedPeers,
                    conversations = typedConvs.data ?: state.conversations,
                    servers = typedServers.data ?: state.servers,
                    endpointTicket = ticketRes.data ?: state.endpointTicket,
                    myInviteUrl = inviteUrlRes.data ?: state.myInviteUrl
                )
            }
        }
    }

    fun refreshMessages(conversationId: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                decodeResponse<List<MessageRecord>>(LibreChatNative.listMessages(conversationId, 200))
            }
            if (res.ok && res.data != null) {
                _ui.update { state ->
                    if (state.activeConversationId == conversationId) {
                        state.copy(messages = res.data)
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun clearBanners() {
        _ui.update { it.copy(errorBanner = null, statusBanner = null) }
    }

    override fun onCoreEvent(eventJson: String) {
        val ev = runCatching { json.decodeFromString<CoreEvent>(eventJson) }.getOrNull() ?: return
        viewModelScope.launch(Dispatchers.Main.immediate) {
            when (ev.type) {
                "message_received", "message_updated", "reaction_updated", "read_receipt" -> {
                    if (ev.type == "message_received" && ev.senderNodeId.isNotBlank()) {
                        val key = "${ev.conversationId}:${ev.senderNodeId}"
                        typingExpiryJobs.remove(key)?.cancel()
                        _ui.update { state ->
                            val nextMap = state.typingPeers.toMutableMap()
                            val set = nextMap[ev.conversationId].orEmpty().toMutableSet()
                            if (set.remove(ev.senderNodeId)) {
                                if (set.isEmpty()) nextMap.remove(ev.conversationId) else nextMap[ev.conversationId] = set
                                state.copy(typingPeers = nextMap)
                            } else {
                                state
                            }
                        }
                    }
                    refreshLists()
                    if (_ui.value.activeConversationId == ev.conversationId) {
                        refreshMessages(ev.conversationId)
                        if (ev.type == "message_received") {
                            withContext(Dispatchers.IO) {
                                LibreChatNative.markConversationRead(ev.conversationId)
                            }
                        }
                    }
                }
                "peer_updated", "endpoint_ready", "server_updated" -> refreshLists()
                "typing" -> {
                    val key = "${ev.conversationId}:${ev.senderNodeId}"
                    typingExpiryJobs.remove(key)?.cancel()
                    _ui.update { state ->
                        val nextMap = state.typingPeers.toMutableMap()
                        val set = nextMap[ev.conversationId].orEmpty().toMutableSet()
                        if (ev.isTyping) set.add(ev.senderNodeId) else set.remove(ev.senderNodeId)
                        if (set.isEmpty()) nextMap.remove(ev.conversationId) else nextMap[ev.conversationId] = set
                        state.copy(typingPeers = nextMap)
                    }
                    if (ev.isTyping) {
                        typingExpiryJobs[key] = viewModelScope.launch {
                            delay(3500L)
                            _ui.update { state ->
                                val nextMap = state.typingPeers.toMutableMap()
                                val set = nextMap[ev.conversationId].orEmpty().toMutableSet()
                                set.remove(ev.senderNodeId)
                                if (set.isEmpty()) nextMap.remove(ev.conversationId) else nextMap[ev.conversationId] = set
                                state.copy(typingPeers = nextMap)
                            }
                        }
                    }
                }
                "transfer_progress" -> {
                    val now = System.currentTimeMillis()
                    val prev = transferSamples[ev.transferId]
                    val speed = if (prev != null && now > prev.second && ev.bytesTransferred > prev.first) {
                        val dtSec = (now - prev.second) / 1000.0
                        (ev.bytesTransferred - prev.first) / dtSec
                    } else {
                        _ui.value.transferSpeeds[ev.transferId]?.speedBytesPerSec ?: 0.0
                    }
                    transferSamples[ev.transferId] = ev.bytesTransferred to now
                    _ui.update { state ->
                        val nextSpeeds = state.transferSpeeds.toMutableMap()
                        if (ev.status == "completed") {
                            nextSpeeds.remove(ev.transferId)
                        } else {
                            nextSpeeds[ev.transferId] = TransferSpeedState(
                                bytesTransferred = ev.bytesTransferred,
                                totalBytes = ev.totalBytes,
                                speedBytesPerSec = speed
                            )
                        }
                        state.copy(transferSpeeds = nextSpeeds)
                    }
                    if (_ui.value.activeConversationId == ev.conversationId) {
                        refreshMessages(ev.conversationId)
                    }
                }
                "call_state" -> {
                    val incomingState = ev.callState
                    if (incomingState != null) {
                        _ui.update { current ->
                            if (incomingState.stateSeq != 0L && incomingState.stateSeq < current.callState.stateSeq) {
                                return@update current
                            }
                            if (current.callState.remoteScreenActive && !incomingState.remoteScreenActive) {
                                screenShareDecoder.stop()
                            }
                            current.copy(callState = incomingState)
                        }
                    }
                }
                "screen_frame" -> {
                    if (ev.nalB64.isNotBlank()) {
                        withContext(Dispatchers.Default) {
                            val bytes = Base64.decode(ev.nalB64, Base64.DEFAULT)
                            screenShareDecoder.submitFrame(
                                codecTag = ev.codec,
                                width = ev.width,
                                height = ev.height,
                                isKeyframe = ev.isKeyframe,
                                ptsUs = ev.timestampUs,
                                bytes = bytes
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onScreenShareFrame(
        codec: String,
        width: Int,
        height: Int,
        isKeyframe: Boolean,
        timestampUs: Long,
        nalBytes: ByteArray
    ) {
        screenShareDecoder.submitFrame(
            codecTag = codec,
            width = width,
            height = height,
            isKeyframe = isKeyframe,
            ptsUs = timestampUs,
            bytes = nalBytes
        )
    }

    override fun onCleared() {
        activityHeartbeatJob?.cancel()
        screenShareDecoder.stop()
        runCatching { LibreChatNative.shutdownCore() }
        super.onCleared()
    }

    private inline fun <reified T> decodeResponse(raw: String): NativeResponseEnvelope<T> {
        return runCatching {
            val env = json.decodeFromString<NativeResponseEnvelope<T>>(raw)
            if (!env.ok && !env.error.isNullOrBlank()) {
                AppFileLogger.w("Native", env.error)
            }
            env
        }.getOrElse { err ->
            AppFileLogger.e("Native", "Invalid native response", err)
            NativeResponseEnvelope(ok = false, error = "Invalid native response: ${err.message}")
        }
    }

    private fun decodeError(raw: String): String? {
        return runCatching {
            val err = json.decodeFromString<NativeResponseEnvelope<Unit>>(raw).error
            if (!err.isNullOrBlank()) {
                AppFileLogger.w("Native", err)
            }
            err
        }.getOrNull()
    }
}
