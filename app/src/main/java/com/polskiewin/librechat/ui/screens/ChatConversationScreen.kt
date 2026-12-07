package com.polskiewin.librechat.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.polskiewin.librechat.model.CallStateSnapshot
import com.polskiewin.librechat.model.ConversationSummary
import com.polskiewin.librechat.model.MessageRecord
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.model.TransferSpeedState
import com.polskiewin.librechat.ui.components.ExpressiveMediaAttachmentCard
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.components.FullUnicodeEmojiSheet
import com.polskiewin.librechat.ui.components.PlatformIndicatorIcon
import com.polskiewin.librechat.ui.components.ProfileBadgesRow
import com.polskiewin.librechat.ui.components.ServerTagPill
import com.polskiewin.librechat.ui.components.copyToClipboard
import com.polskiewin.librechat.ui.components.formatPresenceLine
import com.polskiewin.librechat.ui.components.parseHexColorOrNull
import com.polskiewin.librechat.ui.components.presenceStatusColor
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LocalLibreThemeSpec
import com.polskiewin.librechat.util.MediaIntentHelper
import com.polskiewin.librechat.util.StagedLocalFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatConversationScreen(
    conversation: ConversationSummary,
    peer: PeerRecord?,
    myNodeId: String,
    messages: List<MessageRecord>,
    conversations: List<ConversationSummary>,
    replyingTo: MessageRecord?,
    stagedUpload: StagedLocalFile?,
    transferSpeeds: Map<String, TransferSpeedState>,
    typingPeerIds: Set<String>,
    callState: CallStateSnapshot,
    onBack: () -> Unit,
    onSendMessage: (String) -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onSetReply: (MessageRecord?) -> Unit,
    onToggleReaction: (messageId: String, emoji: String) -> Unit,
    onForwardMessage: (messageId: String, targetConversationId: String) -> Unit,
    onStageUploadFile: (Uri) -> Unit,
    onCancelStagedUpload: () -> Unit,
    onConfirmSendStagedFile: (caption: String) -> Unit,
    onDeleteOwnMessage: (messageId: String, deleteAttachment: Boolean) -> Unit,
    onBlockPeer: (peerNodeId: String) -> Unit,
    onStartCall: () -> Unit,
    onOpenCallStage: () -> Unit,
    onInspectPeer: (PeerRecord) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val uiScope = rememberCoroutineScope()
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    var composerText by remember { mutableStateOf("") }
    var emojiMode by remember { mutableStateOf<String?>(null) }
    var actionTargetMessage by remember { mutableStateOf<MessageRecord?>(null) }
    var forwardTargetMessage by remember { mutableStateOf<MessageRecord?>(null) }
    var deleteAttachmentToo by remember { mutableStateOf(true) }
    val sendButtonScale = remember { Animatable(1f) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onStageUploadFile(uri)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            MediumFlexibleTopAppBar(
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.clickable(enabled = peer != null) {
                            if (peer != null) onInspectPeer(peer)
                        }
                    ) {
                        if (conversation.kind == "group" || conversation.kind == "server_text" || conversation.kind == "server_voice") {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.Group,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else {
                            ExpressivePeerAvatar(
                                seed = conversation.peerNodeId.ifBlank { conversation.id },
                                displayName = conversation.title,
                                avatarPath = peer?.avatarPath.orEmpty(),
                                size = 36.dp,
                                presenceStatus = peer?.presenceStatus ?: "offline"
                            )
                        }
                        Text(
                            text = if (conversation.kind == "server_text") "#${conversation.title}" else conversation.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (peer != null) {
                            ServerTagPill(
                                tag = peer.serverTag,
                                icon = peer.serverTagIcon,
                                accentColorHex = peer.accentColor
                            )
                            if (peer.isOnline) {
                                PlatformIndicatorIcon(platform = peer.platform)
                            }
                        }
                    }
                },
                subtitle = {
                    val subtitleText = when {
                        typingPeerIds.isNotEmpty() -> {
                            val who = peer?.displayName?.takeIf { conversation.kind == "dm" }
                                ?: if (typingPeerIds.size == 1) "Peer" else "${typingPeerIds.size} people"
                            "$who is typing..."
                        }
                        conversation.kind == "server_text" || conversation.kind == "server_voice" -> {
                            conversation.topic.ifBlank { "${conversation.member_count_label()} · P2P Server Channel" }
                        }
                        conversation.kind == "group" -> "${conversation.member_count_label()} · Encrypted Group"
                        peer?.isBlocked == true -> "Blocked user"
                        peer != null -> formatPresenceLine(
                            presenceStatus = peer.presenceStatus,
                            customStatus = peer.customStatus,
                            activeGame = peer.activeGame,
                            platform = peer.platform
                        )
                        else -> "Offline-first Encrypted"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = when {
                                typingPeerIds.isNotEmpty() -> LibreChatPalette.OnlineMint
                                peer != null -> presenceStatusColor(peer.presenceStatus)
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                        Text(
                            text = subtitleText,
                            color = if (typingPeerIds.isNotEmpty()) LibreChatPalette.OnlineMint else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    if (conversation.inviteCode.isNotBlank()) {
                        FilledTonalIconButton(onClick = {
                            copyToClipboard(context, "Group Invite", conversation.inviteCode)
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy group invite code")
                        }
                    }
                    FilledTonalIconButton(
                        onClick = {
                            if (callState.active && callState.conversationId == conversation.id) {
                                onOpenCallStage()
                            } else {
                                onStartCall()
                            }
                        }
                    ) {
                        Icon(
                            Icons.Rounded.Call,
                            contentDescription = "Voice & Screen Call",
                            tint = if (callState.active) LibreChatPalette.OnlineMint else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedVisibility(visible = typingPeerIds.isNotEmpty()) {
                    val who = peer?.displayName?.takeIf { conversation.kind == "dm" }
                        ?: if (typingPeerIds.size == 1) "Peer" else "${typingPeerIds.size} people"
                    TypingIndicatorBar(label = "$who is typing...")
                }

                // Upload Size Preview Card (exact byte size from ContentResolver OpenableColumns.SIZE)
                AnimatedVisibility(visible = stagedUpload != null) {
                    if (stagedUpload != null) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.InsertDriveFile,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stagedUpload.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Size: ${MediaIntentHelper.formatBytes(stagedUpload.sizeBytes)} · Uncapped BLAKE3 P2P",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                                FilledTonalButton(
                                    onClick = {
                                        val cap = composerText
                                        composerText = ""
                                        onConfirmSendStagedFile(cap)
                                    }
                                ) {
                                    Text("Send")
                                }
                                IconButton(onClick = onCancelStagedUpload) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Cancel upload")
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = replyingTo != null) {
                    if (replyingTo != null) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.Reply,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Replying to ${replyingTo.senderName}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = replyingTo.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { onSetReply(null) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Cancel reply")
                                }
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(32.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Rounded.AttachFile, contentDescription = "Send file")
                        }
                        IconButton(onClick = { emojiMode = "composer" }) {
                            Icon(Icons.Rounded.EmojiEmotions, contentDescription = "Emoji picker")
                        }
                        TextField(
                            value = composerText,
                            onValueChange = { next ->
                                composerText = next
                                onTypingChanged(next.isNotBlank())
                            },
                            placeholder = {
                                Text(
                                    if (stagedUpload != null) "Optional file caption..."
                                    else "Encrypted message..."
                                )
                            },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            ),
                            maxLines = 4,
                            modifier = Modifier.weight(1f)
                        )
                        FilledIconButton(
                            onClick = {
                                val text = composerText
                                composerText = ""
                                onTypingChanged(false)
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (!reduceAnim) {
                                    uiScope.launch {
                                        sendButtonScale.snapTo(1.22f)
                                        sendButtonScale.animateTo(
                                            1f,
                                            spring(
                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                stiffness = Spring.StiffnessMedium
                                            )
                                        )
                                    }
                                }
                                if (stagedUpload != null) {
                                    onConfirmSendStagedFile(text)
                                } else {
                                    onSendMessage(text)
                                }
                            },
                            enabled = composerText.isNotBlank() || stagedUpload != null,
                            modifier = Modifier
                                .size(44.dp)
                                .graphicsLayer {
                                    scaleX = sendButtonScale.value
                                    scaleY = sendButtonScale.value
                                }
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(messages, key = { _, m -> m.id }) { index, msg ->
                val isMine = msg.senderNodeId == myNodeId
                val prevSame = index > 0 && messages[index - 1].senderNodeId == msg.senderNodeId
                val nextSame = index < messages.lastIndex && messages[index + 1].senderNodeId == msg.senderNodeId

                if (msg.isSenderBlocked) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                    ) {
                        Text(
                            text = "Blocked user message (hidden)",
                            style = MaterialTheme.typography.labelSmall.copy(fontStyle = FontStyle.Italic),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                } else {
                    ExpressiveMessageBubble(
                        msg = msg,
                        isMine = isMine,
                        groupedAbove = prevSame,
                        groupedBelow = nextSame,
                        speedState = msg.mediaTransferId?.let { transferSpeeds[it] },
                        onReply = { onSetReply(msg) },
                        onReact = { emoji -> onToggleReaction(msg.id, emoji) },
                        onOpenEmojiPicker = { emojiMode = "react:${msg.id}" },
                        onLongPressMenu = {
                            deleteAttachmentToo = msg.mediaTransferId != null
                            actionTargetMessage = msg
                        },
                        modifier = if (reduceAnim) Modifier else Modifier.animateItem()
                    )
                }
            }

            if (typingPeerIds.isNotEmpty()) {
                // Bottom spacer ensures scrolling clears the last bubble cleanly while typing bar shows in bottomBar.
                item(key = "typing_spacer") {
                    Spacer(Modifier.size(4.dp))
                }
            }
        }
    }

    val activeEmojiMode = emojiMode
    if (activeEmojiMode != null) {
        FullUnicodeEmojiSheet(
            title = if (activeEmojiMode == "composer") "Insert Emoji" else "Add Reaction",
            onSelectEmoji = { emoji ->
                if (activeEmojiMode == "composer") {
                    composerText += emoji
                    onTypingChanged(true)
                } else {
                    val msgId = activeEmojiMode.removePrefix("react:")
                    onToggleReaction(msgId, emoji)
                }
            },
            onDismiss = { emojiMode = null }
        )
    }

    val targetMsg = actionTargetMessage
    if (targetMsg != null) {
        val isMine = targetMsg.senderNodeId == myNodeId
        val canDelete = isMine && targetMsg.kind != "deleted" && targetMsg.kind != "call_log"
        ModalBottomSheet(onDismissRequest = { actionTargetMessage = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Message Actions",
                    style = MaterialTheme.typography.titleLargeEmphasized
                )
                if (targetMsg.kind != "deleted") {
                    FilledTonalButton(
                        onClick = {
                            onSetReply(targetMsg)
                            actionTargetMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Reply")
                    }
                    FilledTonalButton(
                        onClick = {
                            val id = targetMsg.id
                            actionTargetMessage = null
                            emojiMode = "react:$id"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.AddReaction, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add Reaction")
                    }
                    if (targetMsg.kind != "call_log") {
                        FilledTonalButton(
                            onClick = {
                                forwardTargetMessage = targetMsg
                                actionTargetMessage = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Forward, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Forward")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            copyToClipboard(context, "Message", targetMsg.body)
                            actionTargetMessage = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Copy Text")
                    }
                }

                if (canDelete) {
                    if (targetMsg.mediaTransferId != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { deleteAttachmentToo = !deleteAttachmentToo }
                        ) {
                            Checkbox(
                                checked = deleteAttachmentToo,
                                onCheckedChange = { deleteAttachmentToo = it }
                            )
                            Text("Also wipe attached file from local & peer disks")
                        }
                    }
                    Button(
                        onClick = {
                            onDeleteOwnMessage(targetMsg.id, deleteAttachmentToo)
                            actionTargetMessage = null
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LibreChatPalette.LiveCrimson,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete Message")
                    }
                }

                if (!isMine && !targetMsg.isSenderBlocked) {
                    OutlinedButton(
                        onClick = {
                            onBlockPeer(targetMsg.senderNodeId)
                            actionTargetMessage = null
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = LibreChatPalette.LiveCrimson
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Block, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Block ${targetMsg.senderName}")
                    }
                }
            }
        }
    }

    val fwdMsg = forwardTargetMessage
    if (fwdMsg != null) {
        val sortedTargets = remember(conversations, conversation.id) {
            conversations.sortedBy { if (it.id == conversation.id) 1 else 0 }
        }
        ModalBottomSheet(onDismissRequest = { forwardTargetMessage = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Forward Message",
                    style = MaterialTheme.typography.titleLargeEmphasized
                )
                Text(
                    text = fwdMsg.fileName?.takeIf { fwdMsg.mediaTransferId != null } ?: fwdMsg.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (sortedTargets.isEmpty()) {
                    Text(
                        text = "No conversations available",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sortedTargets.forEach { targetConv ->
                            Surface(
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large)
                                    .clickable {
                                        onForwardMessage(fwdMsg.id, targetConv.id)
                                        forwardTargetMessage = null
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (targetConv.kind == "group") {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            modifier = Modifier.size(38.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.Rounded.Group,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    } else {
                                        ExpressivePeerAvatar(
                                            seed = targetConv.peerNodeId.ifBlank { targetConv.id },
                                            displayName = targetConv.title,
                                            avatarPath = "",
                                            size = 38.dp,
                                            presenceStatus = "online"
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = targetConv.title,
                                            style = MaterialTheme.typography.titleSmallEmphasized,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (targetConv.id == conversation.id) {
                                                "Current conversation"
                                            } else if (targetConv.kind == "group") {
                                                targetConv.member_count_label()
                                            } else {
                                                "Encrypted DM"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Forward to ${targetConv.title}",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ConversationSummary.member_count_label(): String =
    if (memberCount == 1L) "1 member" else "$memberCount members"

@Composable
private fun TypingIndicatorBar(label: String) {
    val transition = rememberInfiniteTransition(label = "typingDots")
    val dotOffsets = List(3) { idx ->
        transition.animateFloat(
            initialValue = 0f,
            targetValue = -4f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 420),
                repeatMode = RepeatMode.Reverse,
                initialStartOffset = StartOffset(idx * 130)
            ),
            label = "dot$idx"
        )
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                dotOffsets.forEach { offsetState ->
                    Box(
                        modifier = Modifier
                            .offset(y = offsetState.value.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(LibreChatPalette.OnlineMint)
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = LibreChatPalette.OnlineMint
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ExpressiveMessageBubble(
    msg: MessageRecord,
    isMine: Boolean,
    groupedAbove: Boolean,
    groupedBelow: Boolean,
    speedState: TransferSpeedState?,
    onReply: () -> Unit,
    onReact: (String) -> Unit,
    onOpenEmojiPicker: () -> Unit,
    onLongPressMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && !reduceAnim) 0.94f else 1f,
        animationSpec = if (reduceAnim) snap() else spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "msgPressScale"
    )
    val holdBounce = remember { Animatable(1f) }
    val isFreshMessage = remember(msg.id, reduceAnim) {
        !reduceAnim && (System.currentTimeMillis() - msg.createdAtMs in 0L..4_000L)
    }
    val entranceScale = remember(msg.id) { Animatable(if (isFreshMessage) 0.86f else 1f) }
    val entranceAlpha = remember(msg.id) { Animatable(if (isFreshMessage) 0f else 1f) }

    LaunchedEffect(msg.id) {
        if (isFreshMessage) {
            launch {
                entranceAlpha.animateTo(1f, tween(durationMillis = 150))
            }
            entranceScale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val timeStr = remember(msg.createdAtMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.createdAtMs))
    }

    val bubbleShape = RoundedCornerShape(
        topStart = if (!isMine && groupedAbove) 6.dp else 22.dp,
        topEnd = if (isMine && groupedAbove) 6.dp else 22.dp,
        bottomStart = if (!isMine && groupedBelow) 6.dp else 22.dp,
        bottomEnd = if (isMine && groupedBelow) 6.dp else 22.dp,
    )

    if (msg.kind == "deleted") {
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
        ) {
            Surface(
                shape = bubbleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Message deleted",
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        return
    }

    val bgColor = if (isMine) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fgColor = if (isMine) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val combinedScale = entranceScale.value * pressScale * holdBounce.value
                scaleX = combinedScale
                scaleY = combinedScale
                alpha = entranceAlpha.value
                transformOrigin = TransformOrigin(if (isMine) 0.92f else 0.08f, 0.85f)
            },
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
    ) {
        if (!isMine && !groupedAbove) {
            val senderNameTint = parseHexColorOrNull(msg.senderAccentColor)
                ?: MaterialTheme.colorScheme.primary
            Row(
                modifier = Modifier.padding(start = 10.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = msg.senderName,
                    style = MaterialTheme.typography.labelMedium,
                    color = senderNameTint
                )
                ServerTagPill(
                    tag = msg.senderServerTag,
                    icon = msg.senderServerTagIcon,
                    accentColorHex = msg.senderAccentColor
                )
                PlatformIndicatorIcon(platform = msg.senderPlatform, size = 12.dp)
                if (msg.senderBadges.isNotEmpty()) {
                    ProfileBadgesRow(
                        badges = msg.senderBadges,
                        compact = true
                    )
                }
            }
        }

        Surface(
            shape = bubbleShape,
            color = bgColor,
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(bubbleShape)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    onClick = {},
                    onDoubleClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onReply()
                    },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!reduceAnim) {
                            scope.launch {
                                holdBounce.snapTo(1.06f)
                                holdBounce.animateTo(
                                    1f,
                                    spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessLow
                                    )
                                )
                            }
                        }
                        onLongPressMenu()
                    }
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!msg.replyPreview.isNullOrBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.55f)
                    ) {
                        Text(
                            text = msg.replyPreview,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }

                if (msg.mediaTransferId != null && msg.fileName != null) {
                    val liveBytes = speedState?.bytesTransferred ?: (msg.bytesTransferred ?: 0L)
                    val liveTotal = speedState?.totalBytes?.takeIf { it > 0L } ?: (msg.totalBytes ?: 0L)
                    ExpressiveMediaAttachmentCard(
                        fileName = msg.fileName,
                        mimeType = msg.mimeType.orEmpty(),
                        totalBytes = liveTotal,
                        bytesTransferred = liveBytes,
                        transferStatus = msg.transferStatus ?: "uploading",
                        localPath = msg.localPath,
                        speedBytesPerSec = speedState?.speedBytesPerSec ?: 0.0
                    )
                }

                if (msg.body.isNotBlank()) {
                    Text(
                        text = msg.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = fgColor
                    )
                }

                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Reply,
                        contentDescription = "Reply",
                        modifier = Modifier
                            .size(14.dp)
                            .clickable(onClick = onReply),
                        tint = fgColor.copy(alpha = 0.7f)
                    )
                    Icon(
                        Icons.Rounded.AddReaction,
                        contentDescription = "React",
                        modifier = Modifier
                            .size(14.dp)
                            .clickable(onClick = onOpenEmojiPicker),
                        tint = fgColor.copy(alpha = 0.7f)
                    )
                    Text(
                        text = timeStr,
                        style = MaterialTheme.typography.labelSmall,
                        color = fgColor.copy(alpha = 0.7f)
                    )
                    if (isMine) {
                        val statusIcon = when (msg.status) {
                            "read", "delivered" -> Icons.Rounded.DoneAll
                            "sent" -> Icons.Rounded.Done
                            else -> Icons.Rounded.Schedule
                        }
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = msg.status,
                            modifier = Modifier.size(14.dp),
                            tint = if (msg.status == "read") LibreChatPalette.OnlineMint else fgColor.copy(alpha = 0.75f)
                        )
                    }
                }
            }
        }

        if (msg.reactions.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                msg.reactions.forEach { r ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (r.reactedByMe) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onReact(r.emoji) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(text = r.emoji, fontSize = 13.sp)
                            Text(
                                text = r.count.toString(),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }
    }
}
