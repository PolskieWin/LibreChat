package com.polskiewin.librechat.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.peerBadgeShape
import com.polskiewin.librechat.util.MediaIntentHelper
import com.polskiewin.librechat.util.QrCodeGenerator
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun ExpressivePeerAvatar(
    seed: String,
    displayName: String,
    avatarPath: String,
    size: Dp = 46.dp,
    isOnline: Boolean = false,
    presenceStatus: String? = null,
    showStatusDot: Boolean = true,
    speakingScale: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val shape = peerBadgeShape(seed)
    val scaleAnim by animateFloatAsState(
        targetValue = speakingScale,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "avatarScale"
    )
    val tintColor = remember(seed) {
        val h = ((seed.hashCode() and 0x7FFFFFFF) % 360).toFloat()
        Color.hsv(h, 0.45f, 0.34f)
    }

    Box(
        modifier = modifier
            .size(size)
            .scale(scaleAnim),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            tintColor,
                            MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            if (avatarPath.isNotBlank() && File(avatarPath).exists()) {
                AsyncImage(
                    model = File(avatarPath),
                    contentDescription = displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val initials = displayName
                    .trim()
                    .split(" ")
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("") { it.take(1).uppercase() }
                    .ifBlank { "?" }
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        if (showStatusDot) {
            val resolvedStatus = presenceStatus ?: if (isOnline) "online" else "offline"
            val dotColor by animateColorAsState(
                targetValue = presenceStatusColor(resolvedStatus),
                label = "onlineDot"
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}

fun presenceStatusColor(status: String): Color = when (status.lowercase()) {
    "online" -> LibreChatPalette.OnlineMint
    "idle" -> LibreChatPalette.WarningAmber
    "dnd" -> LibreChatPalette.LiveCrimson
    else -> Color(0xFF8B8696)
}

fun presenceStatusLabel(status: String): String = when (status.lowercase()) {
    "online" -> "Online"
    "idle" -> "Idle"
    "dnd" -> "Do Not Disturb"
    else -> "Invisible / Offline"
}

@Composable
fun ExpressiveMediaAttachmentCard(
    fileName: String,
    mimeType: String,
    totalBytes: Long,
    bytesTransferred: Long,
    transferStatus: String,
    localPath: String?,
    speedBytesPerSec: Double = 0.0,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolvedFile = localPath?.let { File(it) }?.takeIf { it.exists() }
    val isCompleted = transferStatus == "completed" || transferStatus == "ready"
    val isImage = mimeType.startsWith("image/")
    val isVideo = mimeType.startsWith("video/") || fileName.endsWith(".mp4", ignoreCase = true)
    val isAudio = mimeType.startsWith("audio/") || fileName.endsWith(".mp3", ignoreCase = true)
    val isApk = mimeType == "application/vnd.android.package-archive" || fileName.endsWith(".apk", ignoreCase = true)
    val isPdf = mimeType == "application/pdf" || fileName.endsWith(".pdf", ignoreCase = true)
    var showFullscreenImage by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isImage && isCompleted && resolvedFile != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .clip(MaterialTheme.shapes.small)
                        .clickable { showFullscreenImage = true }
                ) {
                    AsyncImage(
                        model = resolvedFile,
                        contentDescription = fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.6f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fullscreen,
                            contentDescription = "Fullscreen image",
                            tint = Color.White,
                            modifier = Modifier
                                .padding(6.dp)
                                .size(18.dp)
                        )
                    }
                }
            } else if (isVideo && isCompleted && resolvedFile != null) {
                InlineVideoPlayer(
                    file = resolvedFile,
                    fileName = fileName,
                    mimeType = mimeType
                )
            } else if (isAudio && isCompleted && resolvedFile != null) {
                InlineAudioPlayer(file = resolvedFile, title = fileName)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when {
                                isApk -> Icons.Rounded.Android
                                isPdf -> Icons.Rounded.PictureAsPdf
                                isAudio -> Icons.Rounded.AudioFile
                                else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val pct = if (totalBytes > 0L) {
                        ((bytesTransferred.toDouble() / totalBytes.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                    } else 0
                    val speedStr = MediaIntentHelper.formatTransferSpeed(speedBytesPerSec)
                    val statusLabel = when {
                        isCompleted -> "${MediaIntentHelper.formatBytes(totalBytes)} · BLAKE3 Verified"
                        else -> buildString {
                            append("${MediaIntentHelper.formatBytes(bytesTransferred)} / ${MediaIntentHelper.formatBytes(totalBytes)} ($pct%)")
                            if (speedStr.isNotEmpty()) append(" · $speedStr")
                            else append(" · $transferStatus")
                        }
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCompleted) LibreChatPalette.OnlineMint else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isCompleted && resolvedFile != null) {
                    FilledTonalIconButton(
                        onClick = {
                            MediaIntentHelper.openLocalFileIntent(context, resolvedFile.absolutePath, mimeType)
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = if (isApk) "Install APK" else "Open file"
                        )
                    }
                }
            }

            if (!isCompleted && totalBytes > 0L) {
                val progress = (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                )
            }
        }
    }

    if (showFullscreenImage && resolvedFile != null) {
        FullscreenImageViewerDialog(
            file = resolvedFile,
            fileName = fileName,
            mimeType = mimeType,
            onDismiss = { showFullscreenImage = false }
        )
    }
}

@Composable
private fun FullscreenImageViewerDialog(
    file: File,
    fileName: String,
    mimeType: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var showHud by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showHud = !showHud },
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                        scale = nextScale
                        offset = if (nextScale > 1f) {
                            offset + pan
                        } else {
                            Offset.Zero
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = file,
                contentDescription = fileName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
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
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Text(
                            text = fileName,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(
                            onClick = {
                                MediaIntentHelper.openLocalFileIntent(context, file.absolutePath, mimeType)
                            },
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.72f),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open externally")
                        }
                        IconButton(
                            onClick = onDismiss,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Black.copy(alpha = 0.72f),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close fullscreen")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineAudioPlayer(file: File, title: String) {
    val context = LocalContext.current
    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            prepare()
        }
    }
    var playing by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1L) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(playing) {
        while (playing) {
            positionMs = player.currentPosition
            durationMs = player.duration.coerceAtLeast(1L)
            delay(200L)
        }
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalIconButton(
                onClick = { if (player.isPlaying) player.pause() else player.play() }
            ) {
                Icon(
                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "Pause audio" else "Play audio"
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun InlineVideoPlayer(
    file: File,
    fileName: String,
    mimeType: String,
) {
    val context = LocalContext.current
    var activatePlayer by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var resumePositionMs by remember { mutableLongStateOf(0L) }

    if (!activatePlayer) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(MaterialTheme.shapes.small)
                .clickable { activatePlayer = true },
            color = MaterialTheme.colorScheme.surfaceContainerLowest
        ) {
            Box(contentAlignment = Alignment.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { activatePlayer = true }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Play Video")
                    }
                    FilledTonalIconButton(
                        onClick = {
                            resumePositionMs = 0L
                            isFullscreen = true
                        }
                    ) {
                        Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen video")
                    }
                }
            }
        }
    } else if (!isFullscreen) {
        val player = remember(file.absolutePath) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
                prepare()
                if (resumePositionMs > 0L) seekTo(resumePositionMs)
                playWhenReady = true
            }
        }
        DisposableEffect(player) {
            onDispose {
                resumePositionMs = player.currentPosition
                player.release()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(MaterialTheme.shapes.small)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                }
            )
            IconButton(
                onClick = {
                    resumePositionMs = player.currentPosition
                    player.pause()
                    isFullscreen = true
                },
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.65f),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen video")
            }
        }
    } else {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(MaterialTheme.shapes.small),
            color = Color.Black
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text("Playing in fullscreen...", style = MaterialTheme.typography.labelMedium, color = Color.White)
            }
        }
    }

    if (isFullscreen) {
        FullscreenVideoPlayerDialog(
            file = file,
            fileName = fileName,
            mimeType = mimeType,
            initialPositionMs = resumePositionMs,
            onDismiss = { lastPosMs ->
                resumePositionMs = lastPosMs
                isFullscreen = false
            }
        )
    }
}

@Composable
private fun FullscreenVideoPlayerDialog(
    file: File,
    fileName: String,
    mimeType: String,
    initialPositionMs: Long,
    onDismiss: (lastPosMs: Long) -> Unit,
) {
    val context = LocalContext.current
    val player = remember(file.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            prepare()
            if (initialPositionMs > 0L) seekTo(initialPositionMs)
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }

    Dialog(
        onDismissRequest = { onDismiss(player.currentPosition) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler { onDismiss(player.currentPosition) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = true
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                }
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(
                        onClick = {
                            MediaIntentHelper.openLocalFileIntent(context, file.absolutePath, mimeType)
                        },
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.72f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open externally")
                    }
                    IconButton(
                        onClick = { onDismiss(player.currentPosition) },
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.72f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Rounded.FullscreenExit, contentDescription = "Exit fullscreen video")
                    }
                }
            }
        }
    }
}

@Composable
fun AddPeerOrGroupSheet(
    myTicket: String,
    peers: List<PeerRecord>,
    onDismiss: () -> Unit,
    onConnectTicket: (String, Boolean) -> Unit,
    onCreateGroup: (title: String, topic: String, members: List<String>) -> Unit,
    onJoinGroup: (inviteCode: String) -> Unit,
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(0) } // 0 = Pair/Friend, 1 = New Group, 2 = Join Group
    var ticketInput by remember { mutableStateOf("") }
    var sendFriendRequestOnPair by remember { mutableStateOf(true) }
    var groupTitle by remember { mutableStateOf("") }
    var groupTopic by remember { mutableStateOf("") }
    var inviteInput by remember { mutableStateOf("") }
    val selectedMembers = remember { mutableStateListOf<String>() }
    val qrBitmap = remember(myTicket) {
        QrCodeGenerator.generateMatrixBitmap(
            myTicket,
            sizePx = 420,
            foregroundArgb = Color.White.toArgb(),
            backgroundArgb = android.graphics.Color.TRANSPARENT
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Peer & Group Mesh",
                style = MaterialTheme.typography.headlineSmall
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            ) {
                val titles = listOf("Pair Peer", "New Group", "Join Code")
                titles.forEachIndexed { idx, label ->
                    val shapes = when (idx) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        titles.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButton(
                        checked = tab == idx,
                        onCheckedChange = { tab = idx },
                        shapes = shapes,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            when (tab) {
                0 -> {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null)
                                Text("Your QUIC Endpoint QR Ticket", style = MaterialTheme.typography.titleSmall)
                            }
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "Your Peer QR Code",
                                    modifier = Modifier
                                        .size(164.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(Color(0xFF13101C))
                                        .padding(8.dp)
                                )
                            }
                            FilledTonalButton(
                                onClick = { copyToClipboard(context, "LibreChat Ticket", myTicket) }
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Copy My Ticket")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = ticketInput,
                        onValueChange = { ticketInput = it },
                        label = { Text("Paste Peer Ticket (LC1:...)") },
                        singleLine = false,
                        maxLines = 3,
                        trailingIcon = {
                            IconButton(onClick = {
                                ticketInput = readClipboardText(context).orEmpty()
                            }) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable { sendFriendRequestOnPair = !sendFriendRequestOnPair }
                    ) {
                        Checkbox(
                            checked = sendFriendRequestOnPair,
                            onCheckedChange = { sendFriendRequestOnPair = it }
                        )
                        Text(
                            text = "Also send sovereign friend request",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }

                    Button(
                        onClick = {
                            if (ticketInput.isNotBlank()) {
                                onConnectTicket(ticketInput, sendFriendRequestOnPair)
                                onDismiss()
                            }
                        },
                        enabled = ticketInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.PersonAdd, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (sendFriendRequestOnPair) "Connect & Add Friend"
                            else "Connect & Exchange Keys"
                        )
                    }
                }

                1 -> {
                    OutlinedTextField(
                        value = groupTitle,
                        onValueChange = { groupTitle = it },
                        label = { Text("Group Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = groupTopic,
                        onValueChange = { groupTopic = it },
                        label = { Text("Topic / Channel Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Select Peers to Invite (${selectedMembers.size})", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                        items(peers, key = { it.nodeId }) { peer ->
                            val checked = selectedMembers.contains(peer.nodeId)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable {
                                        if (checked) selectedMembers.remove(peer.nodeId)
                                        else selectedMembers.add(peer.nodeId)
                                    }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        if (it) selectedMembers.add(peer.nodeId)
                                        else selectedMembers.remove(peer.nodeId)
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("${peer.displayName} (@${peer.username})")
                            }
                        }
                    }
                    Button(
                        onClick = {
                            if (groupTitle.isNotBlank()) {
                                onCreateGroup(groupTitle, groupTopic, selectedMembers.toList())
                                onDismiss()
                            }
                        },
                        enabled = groupTitle.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.GroupAdd, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Create Encrypted Group")
                    }
                }

                2 -> {
                    OutlinedTextField(
                        value = inviteInput,
                        onValueChange = { inviteInput = it },
                        label = { Text("Group Invite Code (LCGRP1:...)") },
                        maxLines = 4,
                        trailingIcon = {
                            IconButton(onClick = {
                                inviteInput = readClipboardText(context).orEmpty()
                            }) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            if (inviteInput.isNotBlank()) {
                                onJoinGroup(inviteInput)
                                onDismiss()
                            }
                        },
                        enabled = inviteInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Join Group & Pair Host")
                    }
                }
            }
        }
    }
}

private val EMOJI_CATEGORIES: List<Pair<String, List<String>>> = listOf(
    "Smileys" to listOf(
        "😀", "😃", "😄", "😁", "😆", "😅", "😂", "🤣", "😊", "😇", "🙂", "🙃", "😉", "😌", "😍", "🥰",
        "😘", "😗", "😋", "😛", "😜", "🤪", "🤨", "🧐", "🤓", "😎", "🥳", "😏", "😒", "😞", "😔", "😟",
        "😕", "🙁", "😣", "😖", "😫", "😩", "🥺", "😢", "😭", "😤", "😠", "😡", "🤯", "😳", "🥵", "🥶",
        "😱", "😨", "😰", "🤗", "🤔", "🤫", "🤭", "🫡", "🤐", "😶", "😴", "🤤", "😵", "🤮", "🤧", "😷"
    ),
    "Gestures & Hearts" to listOf(
        "👍", "👎", "👌", "🤌", "🤏", "✌️", "🤞", "🫰", "🤟", "🤘", "🤙", "👈", "👉", "👆", "👇", "☝️",
        "✋", "🤚", "🖐️", "🖖", "👋", "🤝", "🙏", "💪", "👏", "🙌", "🫶", "❤️", "🧡", "💛", "💚", "💙",
        "💜", "🖤", "🤍", "🤎", "💔", "❤️‍🔥", "💖", "💘", "💝", "💯", "✨", "🔥", "⚡", "💥", "🎉", "🎊"
    ),
    "Tech & Media" to listOf(
        "🔒", "🔓", "🔑", "🛡️", "📡", "🛰️", "💻", "🖥️", "📱", "⌨️", "🎧", "🎙️", "🔊", "📹", "📷", "📁",
        "📄", "📦", "🚀", "⚙️", "🔧", "🧪", "🧬", "🦀", "🤖", "👾", "🎮", "🕹️", "🏆", "🥇", "🎯", "💎"
    ),
    "Nature & Food" to listOf(
        "🐶", "🐱", "🦊", "🐺", "🐻", "🐼", "🦁", "🐸", "🐙", "🦋", "🐝", "🦅", "🦉", "🐢", "🐉", "🌵",
        "🌲", "🌸", "🌹", "🌻", "🌙", "⭐", "☀️", "🌈", "🌊", "🍕", "🍔", "🌮", "🍣", "RAMEN", "☕", "🍵"
    ).map { if (it == "RAMEN") "🍜" else it }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullUnicodeEmojiSheet(
    title: String,
    onSelectEmoji: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(0) }
    var customEmoji by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.titleLargeEmphasized)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = customEmoji,
                    onValueChange = { customEmoji = it },
                    label = { Text("Custom Unicode / Reaction") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = {
                        val trimmed = customEmoji.trim()
                        if (trimmed.isNotEmpty()) {
                            onSelectEmoji(trimmed)
                            onDismiss()
                        }
                    },
                    enabled = customEmoji.isNotBlank()
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EMOJI_CATEGORIES.forEachIndexed { idx, (name, _) ->
                    ToggleButton(
                        checked = selectedCategory == idx,
                        onCheckedChange = { selectedCategory = idx }
                    ) {
                        Text(name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            val emojis = EMOJI_CATEGORIES[selectedCategory].second
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 46.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
            ) {
                items(emojis) { emoji ->
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(MaterialTheme.shapes.small)
                            .clickable {
                                onSelectEmoji(emoji)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = emoji, fontSize = 24.sp)
                    }
                }
            }
        }
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
}
