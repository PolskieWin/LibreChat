package com.polskiewin.librechat.ui.screens

import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.StopScreenShare
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.HeadsetOff
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PresentToAll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.polskiewin.librechat.call.ScreenShareDecoder
import com.polskiewin.librechat.call.VoiceAudioEngine
import com.polskiewin.librechat.model.CallParticipantState
import com.polskiewin.librechat.model.CallStateSnapshot
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceCallOverlay(
    callState: CallStateSnapshot,
    screenShareDecoder: ScreenShareDecoder,
    isSpeakerOn: Boolean,
    onToggleMute: () -> Unit,
    onToggleDeafen: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onEndCall: () -> Unit,
    onMinimize: () -> Unit,
) {
    val videoSize by screenShareDecoder.videoSize.collectAsStateWithLifecycle()
    val liveLocalMicLevel by VoiceAudioEngine.liveMicLevel.collectAsStateWithLifecycle()
    val videoRatio = remember(videoSize) {
        if (videoSize.first > 0 && videoSize.second > 0) {
            (videoSize.first.toFloat() / videoSize.second.toFloat()).coerceIn(0.35f, 2.8f)
        } else {
            9f / 20f
        }
    }
    var isFullscreenScreenShare by rememberSaveable { mutableStateOf(false) }
    var elapsedSec by remember(callState.startedAtMs) { mutableLongStateOf(0L) }

    LaunchedEffect(callState.remoteScreenActive) {
        if (!callState.remoteScreenActive) {
            isFullscreenScreenShare = false
        }
    }

    LaunchedEffect(callState.active, callState.startedAtMs) {
        while (callState.active) {
            elapsedSec = ((System.currentTimeMillis() - callState.startedAtMs).coerceAtLeast(0L)) / 1000L
            delay(500L)
        }
    }

    val mins = elapsedSec / 60
    val secs = elapsedSec % 60
    val timerText = String.format("%02d:%02d", mins, secs)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.surfaceContainerLowest
                        )
                    )
                )
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = onMinimize) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Minimize call")
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = callState.title.ifBlank { "Encrypted Voice Call" },
                            style = MaterialTheme.typography.titleLargeEmphasized
                        )
                        Text(
                            text = "Opus 48kHz VoIP · $timerText",
                            style = MaterialTheme.typography.labelMedium,
                            color = LibreChatPalette.OnlineMint
                        )
                    }
                    FilledTonalIconButton(onClick = onToggleSpeaker) {
                        Icon(
                            imageVector = if (isSpeakerOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.PhoneInTalk,
                            contentDescription = if (isSpeakerOn) "Speakerphone On" else "Earpiece Mode"
                        )
                    }
                }

                // Inline Remote Hardware-Decoded Screen Share Stage (tappable to Fullscreen)
                AnimatedVisibility(visible = callState.remoteScreenActive && !isFullscreenScreenShare) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = Color.Black,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 200.dp, max = 380.dp)
                            .clickable { isFullscreenScreenShare = true }
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            val boxRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
                            val inlineModifier = if (videoRatio > boxRatio) {
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(videoRatio)
                            } else {
                                Modifier
                                    .heightIn(max = 380.dp)
                                    .aspectRatio(videoRatio, matchHeightConstraintsFirst = true)
                            }
                            ScreenShareSurface(
                                screenShareDecoder = screenShareDecoder,
                                modifier = inlineModifier
                            )

                            val resLabel = if (videoSize.first > 0 && videoSize.second > 0) {
                                " · ${videoSize.first}×${videoSize.second}"
                            } else {
                                ""
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = Color.Black.copy(alpha = 0.68f),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "LIVE SCREEN SHARE$resLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LibreChatPalette.OnlineMint,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }

                            IconButton(
                                onClick = { isFullscreenScreenShare = true },
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = Color.Black.copy(alpha = 0.68f),
                                    contentColor = Color.White
                                ),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                            ) {
                                Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen screen share")
                            }
                        }
                    }
                }

                if (callState.screenSharing) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Broadcasting your screen via MediaProjection + MediaCodec over P2P stream",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Participants Grid
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    contentPadding = PaddingValues(bottom = 110.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(callState.participants, key = { it.nodeId }) { participant ->
                        ParticipantStageCard(
                            participant = participant,
                            localMicLevel = if (participant.nodeId == callState.localNodeId && !callState.muted) {
                                maxOf(liveLocalMicLevel, callState.micLevel)
                            } else {
                                0f
                            }
                        )
                    }
                }
            }

            // Bottom Material 3 Expressive HorizontalFloatingToolbar with End Call FAB
            CallToolbar(
                callState = callState,
                onToggleMute = onToggleMute,
                onToggleDeafen = onToggleDeafen,
                onToggleScreenShare = onToggleScreenShare,
                onEndCall = onEndCall,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 18.dp)
            )
        }
    }

    if (isFullscreenScreenShare && callState.remoteScreenActive) {
        FullscreenScreenShareDialog(
            callState = callState,
            timerText = timerText,
            videoRatio = videoRatio,
            screenShareDecoder = screenShareDecoder,
            isSpeakerOn = isSpeakerOn,
            onToggleSpeaker = onToggleSpeaker,
            onToggleMute = onToggleMute,
            onToggleDeafen = onToggleDeafen,
            onToggleScreenShare = onToggleScreenShare,
            onEndCall = {
                isFullscreenScreenShare = false
                onEndCall()
            },
            onExitFullscreen = { isFullscreenScreenShare = false }
        )
    }
}

@Composable
private fun FullscreenScreenShareDialog(
    callState: CallStateSnapshot,
    timerText: String,
    videoRatio: Float,
    screenShareDecoder: ScreenShareDecoder,
    isSpeakerOn: Boolean,
    onToggleSpeaker: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleDeafen: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onEndCall: () -> Unit,
    onExitFullscreen: () -> Unit,
) {
    var showHud by remember { mutableStateOf(true) }
    val interactionSource = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onExitFullscreen,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onExitFullscreen)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(interactionSource = interactionSource, indication = null) {
                    showHud = !showHud
                },
            contentAlignment = Alignment.Center
        ) {
            val containerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else 1f
            val videoModifier = if (videoRatio > containerRatio) {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(videoRatio)
            } else {
                Modifier
                    .fillMaxSize()
                    .aspectRatio(videoRatio, matchHeightConstraintsFirst = true)
            }

            ScreenShareSurface(
                screenShareDecoder = screenShareDecoder,
                modifier = videoModifier
            )

            AnimatedVisibility(
                visible = showHud,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = Color.Black.copy(alpha = 0.72f)
                        ) {
                            Text(
                                text = "LIVE · ${callState.title} · $timerText",
                                style = MaterialTheme.typography.labelMedium,
                                color = LibreChatPalette.OnlineMint,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                        val remoteStatuses = callState.participants
                            .filter { it.nodeId != callState.localNodeId && (it.muted || it.deafened) }
                        if (remoteStatuses.isNotEmpty()) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = Color.Black.copy(alpha = 0.72f)
                            ) {
                                val summary = remoteStatuses.joinToString(" · ") { p ->
                                    val tag = if (p.deafened) "Deafened" else "Muted"
                                    "${p.displayName}: $tag"
                                }
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LibreChatPalette.WarningAmber,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(
                            onClick = onToggleSpeaker,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.72f),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(
                                imageVector = if (isSpeakerOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.Rounded.PhoneInTalk,
                                contentDescription = "Speaker"
                            )
                        }
                        IconButton(
                            onClick = onExitFullscreen,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.72f),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.FullscreenExit, contentDescription = "Exit fullscreen")
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showHud,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(bottom = 18.dp)
            ) {
                CallToolbar(
                    callState = callState,
                    onToggleMute = onToggleMute,
                    onToggleDeafen = onToggleDeafen,
                    onToggleScreenShare = onToggleScreenShare,
                    onEndCall = onEndCall
                )
            }
        }
    }
}

@Composable
private fun ScreenShareSurface(
    screenShareDecoder: ScreenShareDecoder,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {
                        screenShareDecoder.attachSurface(h.surface, scope)
                    }

                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) {
                        screenShareDecoder.attachSurface(h.surface, scope)
                    }

                    override fun surfaceDestroyed(h: SurfaceHolder) {
                        screenShareDecoder.detachSurface(h.surface)
                    }
                })
            }
        }
    )
}

@Composable
private fun CallToolbar(
    callState: CallStateSnapshot,
    onToggleMute: () -> Unit,
    onToggleDeafen: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HorizontalFloatingToolbar(
        expanded = true,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onEndCall,
                containerColor = LibreChatPalette.LiveCrimson,
                contentColor = Color.White
            ) {
                Icon(Icons.Rounded.CallEnd, contentDescription = "End Call")
            }
        },
        colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
        modifier = modifier
    ) {
        ToggleButton(
            checked = callState.muted,
            onCheckedChange = { onToggleMute() },
            colors = ToggleButtonDefaults.colors(
                checkedContainerColor = LibreChatPalette.LiveCrimson,
                checkedContentColor = Color.White
            )
        ) {
            Icon(
                imageVector = if (callState.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                contentDescription = "Mute"
            )
            Spacer(Modifier.width(4.dp))
            Text(if (callState.muted) "Muted" else "Mute")
        }

        Spacer(Modifier.width(6.dp))

        ToggleButton(
            checked = callState.deafened,
            onCheckedChange = { onToggleDeafen() },
            colors = ToggleButtonDefaults.colors(
                checkedContainerColor = LibreChatPalette.WarningAmber,
                checkedContentColor = Color(0xFF281800)
            )
        ) {
            Icon(
                imageVector = if (callState.deafened) Icons.Rounded.HeadsetOff else Icons.Rounded.Headset,
                contentDescription = "Deafen"
            )
            Spacer(Modifier.width(4.dp))
            Text(if (callState.deafened) "Deaf" else "Audio")
        }

        Spacer(Modifier.width(6.dp))

        ToggleButton(
            checked = callState.screenSharing,
            onCheckedChange = { onToggleScreenShare() }
        ) {
            Icon(
                imageVector = if (callState.screenSharing) Icons.AutoMirrored.Rounded.StopScreenShare else Icons.Rounded.PresentToAll,
                contentDescription = "Screen Share"
            )
            Spacer(Modifier.width(4.dp))
            Text(if (callState.screenSharing) "Stop" else "Share")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParticipantStageCard(
    participant: CallParticipantState,
    localMicLevel: Float,
) {
    val effectiveSpeaking = !participant.muted && !participant.deafened &&
        (participant.speaking || localMicLevel > 0.015f)
    val activeScale = if (effectiveSpeaking) {
        1.0f + (localMicLevel.coerceAtLeast(0.18f) * 0.25f).coerceAtMost(0.14f)
    } else {
        1.0f
    }
    val cardBorder = when {
        effectiveSpeaking -> BorderStroke(2.dp, LibreChatPalette.OnlineMint)
        participant.deafened -> BorderStroke(1.5.dp, LibreChatPalette.WarningAmber.copy(alpha = 0.7f))
        participant.muted -> BorderStroke(1.5.dp, LibreChatPalette.LiveCrimson.copy(alpha = 0.65f))
        else -> null
    }

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        border = cardBorder,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ExpressivePeerAvatar(
                seed = participant.nodeId,
                displayName = participant.displayName,
                avatarPath = "",
                size = 72.dp,
                isOnline = true,
                showStatusDot = false,
                speakingScale = activeScale
            )
            Text(
                text = participant.displayName,
                style = MaterialTheme.typography.titleMediumEmphasized,
                maxLines = 1
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (participant.muted) LibreChatPalette.LiveCrimson.copy(alpha = 0.22f)
                    else MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (participant.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = if (participant.muted) LibreChatPalette.LiveCrimson else LibreChatPalette.OnlineMint,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (participant.muted) "Muted" else if (effectiveSpeaking) "Speaking" else "Live",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (participant.muted) LibreChatPalette.LiveCrimson else LibreChatPalette.OnlineMint
                        )
                    }
                }
                if (participant.deafened) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = LibreChatPalette.WarningAmber.copy(alpha = 0.24f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.HeadsetOff,
                                contentDescription = "Deafened",
                                tint = LibreChatPalette.WarningAmber,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Deaf",
                                style = MaterialTheme.typography.labelSmall,
                                color = LibreChatPalette.WarningAmber
                            )
                        }
                    }
                }
                if (participant.screenSharing) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PresentToAll,
                                contentDescription = "Sharing Screen",
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Screen",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }
        }
    }
}
