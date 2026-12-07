package com.polskiewin.librechat

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.ui.LibreChatViewModel
import com.polskiewin.librechat.ui.components.ServerTagPill
import com.polskiewin.librechat.ui.screens.ChatConversationScreen
import com.polskiewin.librechat.ui.screens.HomeScreen
import com.polskiewin.librechat.ui.screens.OnboardingScreen
import com.polskiewin.librechat.ui.screens.PeerProfileSheet
import com.polskiewin.librechat.ui.screens.SettingsScreen
import com.polskiewin.librechat.ui.screens.VoiceCallOverlay
import com.polskiewin.librechat.ui.screens.WrappedScreen
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LibreChatTheme
import com.polskiewin.librechat.ui.theme.LibreThemeManager
import com.polskiewin.librechat.util.GamePresenceDetector
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : FragmentActivity() {
    private val viewModel: LibreChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        LibreThemeManager.init(applicationContext)
        dispatchDeepLinkIntent(intent)

        setContent {
            val activeThemeSpec by LibreThemeManager.themeSpec.collectAsStateWithLifecycle()
            LaunchedEffect(activeThemeSpec.sourceLabel, activeThemeSpec.isCustom, activeThemeSpec.name) {
                withFrameNanos { }
                LibreThemeManager.markThemeRenderedCleanly(applicationContext)
            }
            LibreChatTheme(themeSpec = activeThemeSpec) {
                val ui by viewModel.ui.collectAsStateWithLifecycle()
                val snackbarHostState = remember { SnackbarHostState() }
                val uiScope = rememberCoroutineScope()
                var showCallStage by rememberSaveable { mutableStateOf(false) }
                var showSettings by remember { mutableStateOf(false) }
                var showWrapped by remember { mutableStateOf(false) }
                var inspectedPeerInChat by remember { mutableStateOf<PeerRecord?>(null) }
                var pendingCallConversation by remember { mutableStateOf<Pair<String, String>?>(null) }

                LaunchedEffect(activeThemeSpec.safeModeRecovered) {
                    if (activeThemeSpec.safeModeRecovered) {
                        val msg = LibreThemeManager.lastError.value
                            ?: "Safe mode active: custom theme reset to default after crash."
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                val audioPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val pending = pendingCallConversation
                    pendingCallConversation = null
                    if (micGranted && pending != null) {
                        viewModel.startVoiceCall(pending.first, pending.second)
                        showCallStage = true
                    } else if (!micGranted && pending != null) {
                        viewModel.reportError("Microphone permission is required for voice calls")
                    }
                }

                val projectionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult()
                ) { res ->
                    val convId = ui.callState.conversationId
                    if (res.resultCode == Activity.RESULT_OK && res.data != null && convId.isNotBlank()) {
                        viewModel.onMediaProjectionResult(convId, res.resultCode, res.data)
                    }
                }

                LaunchedEffect(ui.isUnlocked, ui.errorBanner, ui.statusBanner) {
                    // OnboardingScreen already shows ui.errorBanner inline; avoid double banner + snackbar popup.
                    val msg = if (ui.isUnlocked) {
                        ui.errorBanner ?: ui.statusBanner
                    } else {
                        ui.statusBanner
                    }
                    if (!msg.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(msg)
                        viewModel.clearBanners()
                    }
                }

                LaunchedEffect(ui.callState.active) {
                    if (!ui.callState.active) showCallStage = false
                }

                BackHandler(
                    enabled = showCallStage || showWrapped || showSettings ||
                        ui.activeConversationId != null || ui.activeServerId != null
                ) {
                    when {
                        showCallStage -> showCallStage = false
                        showWrapped -> showWrapped = false
                        showSettings -> showSettings = false
                        ui.activeConversationId != null -> viewModel.openConversation(null)
                        ui.activeServerId != null -> viewModel.selectServer(null)
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val wallpaperPath = activeThemeSpec.wallpaperPath
                        if (!wallpaperPath.isNullOrBlank() &&
                            LibreThemeManager.isPathInsideThemesSandbox(applicationContext, wallpaperPath)
                        ) {
                            val composeContext = LocalContext.current
                            val wallpaperRequest = remember(wallpaperPath) {
                                ImageRequest.Builder(composeContext)
                                    .data(File(wallpaperPath))
                                    .size(1920, 1920)
                                    .allowHardware(false)
                                    .build()
                            }
                            AsyncImage(
                                model = wallpaperRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .alpha(activeThemeSpec.wallpaperAlpha)
                            )
                        }

                        when {
                            !ui.bootLoaded -> {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    ContainedLoadingIndicator(modifier = Modifier.size(48.dp))
                                }
                            }

                            !ui.isUnlocked || ui.signupResult != null -> {
                                OnboardingScreen(
                                    ui = ui,
                                    onSignUp = viewModel::signUp,
                                    onLoginUnlock = viewModel::loginWithPassphrase,
                                    onImportPhrase = viewModel::importRecoveryPhrase,
                                    onImportBackup = viewModel::importArmoredBackup,
                                    onDismissSignupVault = viewModel::dismissSignupResult,
                                    onClearError = viewModel::clearBanners
                                )
                            }

                            showCallStage && ui.callState.active -> {
                                VoiceCallOverlay(
                                    callState = ui.callState,
                                    screenShareDecoder = viewModel.screenShareDecoder,
                                    isSpeakerOn = ui.isSpeakerOn,
                                    onToggleMute = viewModel::toggleMute,
                                    onToggleDeafen = viewModel::toggleDeafen,
                                    onToggleSpeaker = viewModel::toggleSpeaker,
                                    onToggleScreenShare = {
                                        if (ui.callState.screenSharing) {
                                            viewModel.stopScreenShare()
                                        } else {
                                            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                            projectionLauncher.launch(mpm.createScreenCaptureIntent())
                                        }
                                    },
                                    onEndCall = {
                                        viewModel.endVoiceCall()
                                        showCallStage = false
                                    },
                                    onMinimize = { showCallStage = false }
                                )
                            }

                            showWrapped -> {
                                WrappedScreen(
                                    localProfile = ui.localProfile,
                                    stats = ui.wrappedStats,
                                    onRefresh = viewModel::loadWrappedStats,
                                    onBack = { showWrapped = false }
                                )
                            }

                            showSettings -> {
                                SettingsScreen(
                                    localProfile = ui.localProfile,
                                    blockedPeers = ui.blockedPeers,
                                    hideIp = ui.hideIp,
                                    onToggleHideIp = viewModel::setHideIp,
                                    onUnblockPeer = viewModel::unblockPeer,
                                    onOpenWrapped = {
                                        viewModel.loadWrappedStats()
                                        showWrapped = true
                                    },
                                    onBack = { showSettings = false },
                                    onShowMessage = { msg ->
                                        uiScope.launch { snackbarHostState.showSnackbar(msg) }
                                    }
                                )
                            }

                            else -> {
                                val activeId = ui.activeConversationId

                                AnimatedContent(
                                    targetState = activeId,
                                    transitionSpec = {
                                        if (activeThemeSpec.reduceAnimations) {
                                            fadeIn(snap()) togetherWith fadeOut(snap())
                                        } else {
                                            fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                                        }
                                    },
                                    label = "rootNav"
                                ) { convId ->
                                    val conv = ui.conversations.find { it.id == convId }
                                    if (conv != null) {
                                        val peer = ui.peers.find { it.nodeId == conv.peerNodeId }
                                        ChatConversationScreen(
                                            conversation = conv,
                                            peer = peer,
                                            myNodeId = ui.localProfile?.nodeId.orEmpty(),
                                            messages = ui.messages,
                                            conversations = ui.conversations,
                                            replyingTo = ui.replyingTo,
                                            stagedUpload = ui.stagedUpload,
                                            transferSpeeds = ui.transferSpeeds,
                                            typingPeerIds = ui.typingPeers[conv.id].orEmpty(),
                                            callState = ui.callState,
                                            onBack = { viewModel.openConversation(null) },
                                            onSendMessage = { body -> viewModel.sendMessage(conv.id, body) },
                                            onTypingChanged = { typing -> viewModel.onComposerTyping(conv.id, typing) },
                                            onSetReply = viewModel::setReplyingTo,
                                            onToggleReaction = { msgId, emoji ->
                                                viewModel.toggleReaction(conv.id, msgId, emoji)
                                            },
                                            onForwardMessage = viewModel::forwardMessage,
                                            onStageUploadFile = viewModel::stageUploadFile,
                                            onCancelStagedUpload = viewModel::cancelStagedUpload,
                                            onConfirmSendStagedFile = { caption ->
                                                viewModel.confirmSendStagedFile(conv.id, caption)
                                            },
                                            onDeleteOwnMessage = { msgId, deleteAttachment ->
                                                viewModel.deleteOwnMessage(conv.id, msgId, deleteAttachment)
                                            },
                                            onBlockPeer = { peerId ->
                                                viewModel.blockPeer(peerId)
                                            },
                                            onStartCall = {
                                                val hasMic = ContextCompat.checkSelfPermission(
                                                    this@MainActivity,
                                                    Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED
                                                if (hasMic) {
                                                    viewModel.startVoiceCall(conv.id, conv.title)
                                                    showCallStage = true
                                                } else {
                                                    pendingCallConversation = conv.id to conv.title
                                                    val perms = buildList {
                                                        add(Manifest.permission.RECORD_AUDIO)
                                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                                        }
                                                    }.toTypedArray()
                                                    audioPermissionLauncher.launch(perms)
                                                }
                                            },
                                            onOpenCallStage = { showCallStage = true },
                                            onInspectPeer = { p -> inspectedPeerInChat = p }
                                        )
                                    } else {
                                        HomeScreen(
                                            ui = ui,
                                            onOpenConversation = viewModel::openConversation,
                                            onOpenDmWithPeer = viewModel::openDmWithPeer,
                                            onConnectTicket = viewModel::connectPeerTicket,
                                            onSendFriendRequest = viewModel::sendFriendRequest,
                                            onRespondFriendRequest = viewModel::respondFriendRequest,
                                            onRemoveFriend = viewModel::removeFriend,
                                            onCreateGroup = viewModel::createGroup,
                                            onJoinGroup = viewModel::joinGroupByInvite,
                                            onSelectServer = viewModel::selectServer,
                                            onOpenServerChannel = { ch ->
                                                if (ch.kind == "server_voice") {
                                                    val hasMic = ContextCompat.checkSelfPermission(
                                                        this@MainActivity,
                                                        Manifest.permission.RECORD_AUDIO
                                                    ) == PackageManager.PERMISSION_GRANTED
                                                    if (hasMic) {
                                                        viewModel.startVoiceCall(ch.id, "#${ch.name}")
                                                        showCallStage = true
                                                    } else {
                                                        pendingCallConversation = ch.id to "#${ch.name}"
                                                        val perms = buildList {
                                                            add(Manifest.permission.RECORD_AUDIO)
                                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                                            }
                                                        }.toTypedArray()
                                                        audioPermissionLauncher.launch(perms)
                                                    }
                                                } else {
                                                    viewModel.openConversation(ch.id)
                                                }
                                            },
                                            onCreateServer = viewModel::createServer,
                                            onUpdateServer = viewModel::updateServerMetadata,
                                            onCreateServerChannel = viewModel::createServerChannel,
                                            onSetServerMemberRole = viewModel::setServerMemberRole,
                                            onSyncServer = viewModel::syncServer,
                                            onEquipServerTag = viewModel::equipServerTag,
                                            onJoinInviteUrl = viewModel::handleIncomingDeepLink,
                                            onUpdateProfile = viewModel::updateProfile,
                                            onSavePresence = viewModel::setPresenceStatus,
                                            onToggleAutoGamePresence = viewModel::setAutoGamePresence,
                                            onOpenUsageAccessSettings = {
                                                GamePresenceDetector.openUsageAccessSettings(this@MainActivity)
                                            },
                                            onOpenWrapped = {
                                                viewModel.loadWrappedStats()
                                                showWrapped = true
                                            },
                                            onToggleBlockPeer = { peerId, block ->
                                                if (block) viewModel.blockPeer(peerId) else viewModel.unblockPeer(peerId)
                                            },
                                            onExportBackup = viewModel::exportBackup,
                                            onClearExportedBackup = viewModel::clearExportedBackup,
                                            onOpenCallStage = { showCallStage = true },
                                            onOpenSettings = { showSettings = true }
                                        )
                                    }
                                }
                            }
                        }

                        if (ui.isUnlocked && ui.signupResult == null && ui.callState.incomingActive && !ui.callState.active) {
                            Card(
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "Incoming P2P Voice Call · ${ui.callState.title.ifBlank { "Peer" }}",
                                        style = MaterialTheme.typography.titleMediumEmphasized,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(
                                            onClick = {
                                                val convId = ui.callState.conversationId
                                                val title = ui.callState.title
                                                val hasMic = ContextCompat.checkSelfPermission(
                                                    this@MainActivity,
                                                    Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED
                                                if (hasMic) {
                                                    viewModel.startVoiceCall(convId, title)
                                                    showCallStage = true
                                                } else {
                                                    pendingCallConversation = convId to title
                                                    val perms = buildList {
                                                        add(Manifest.permission.RECORD_AUDIO)
                                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                            add(Manifest.permission.POST_NOTIFICATIONS)
                                                        }
                                                    }.toTypedArray()
                                                    audioPermissionLauncher.launch(perms)
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = LibreChatPalette.OnlineMint),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.Call, contentDescription = null, tint = androidx.compose.ui.graphics.Color(0xFF032117))
                                            Text(" Join Call", color = androidx.compose.ui.graphics.Color(0xFF032117))
                                        }
                                        OutlinedButton(
                                            onClick = viewModel::declineIncomingCall,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.CallEnd, contentDescription = null, tint = LibreChatPalette.LiveCrimson)
                                            Text(" Decline", color = LibreChatPalette.LiveCrimson)
                                        }
                                    }
                                }
                            }
                        }

                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 84.dp)
                        )
                    }
                }

                val invitePreview = ui.pendingInvitePreview
                if (invitePreview != null) {
                    AlertDialog(
                        onDismissRequest = viewModel::dismissInvitePreview,
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(invitePreview.title.ifBlank { "LibreCord Invite" })
                                ServerTagPill(
                                    tag = invitePreview.serverTag,
                                    icon = invitePreview.tagIcon
                                )
                            }
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = invitePreview.subtitle,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "NodeId: ${invitePreview.nodeId.take(24)}...",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = { viewModel.confirmAcceptInvite(invitePreview.rawInput) }) {
                                Text(if (invitePreview.kind == "server") "Join Server" else "Connect Peer")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = viewModel::dismissInvitePreview) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                val peerSheet = inspectedPeerInChat?.let { target ->
                    ui.peers.find { it.nodeId == target.nodeId } ?: target
                }
                if (peerSheet != null) {
                    PeerProfileSheet(
                        peer = peerSheet,
                        onSendFriendRequest = { viewModel.sendFriendRequest(peerSheet.nodeId) },
                        onRespondFriendRequest = { accept -> viewModel.respondFriendRequest(peerSheet.nodeId, accept) },
                        onRemoveFriend = { viewModel.removeFriend(peerSheet.nodeId) },
                        onStartDm = { viewModel.openDmWithPeer(peerSheet.nodeId) },
                        onToggleBlock = { block ->
                            if (block) viewModel.blockPeer(peerSheet.nodeId)
                            else viewModel.unblockPeer(peerSheet.nodeId)
                        },
                        onDismiss = { inspectedPeerInChat = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchDeepLinkIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshUsageAccessStatus()
    }

    private fun dispatchDeepLinkIntent(intent: Intent?) {
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        viewModel.handleIncomingDeepLink(data.toString())
    }
}
