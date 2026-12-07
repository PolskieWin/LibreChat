package com.polskiewin.librechat.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polskiewin.librechat.model.LocalProfile
import com.polskiewin.librechat.model.WrappedStats
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.components.ProfileBadgesRow
import com.polskiewin.librechat.ui.components.parseHexColorOrNull
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LocalLibreThemeSpec
import com.polskiewin.librechat.util.MediaIntentHelper

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WrappedScreen(
    localProfile: LocalProfile?,
    stats: WrappedStats?,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations
    val cardScale = remember { Animatable(if (reduceAnim) 1f else 0.94f) }

    LaunchedEffect(stats) {
        if (!reduceAnim) {
            cardScale.snapTo(0.94f)
            cardScale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } else {
            cardScale.snapTo(1f)
        }
    }

    val accent = localProfile?.accentColor?.let(::parseHexColorOrNull)
        ?: MaterialTheme.colorScheme.primary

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
                    Text(
                        text = "LibreCord Wrapped",
                        style = MaterialTheme.typography.headlineMediumEmphasized
                    )
                },
                subtitle = {
                    Text("100% Offline SQLite Stats · Zero Analytics")
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh stats")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (stats == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                ContainedLoadingIndicator(modifier = Modifier.size(48.dp))
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .graphicsLayer {
                    scaleX = cardScale.value
                    scaleY = cardScale.value
                },
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Hero Banner Card
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, accent.copy(alpha = 0.45f), MaterialTheme.shapes.extraLarge)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    accent.copy(alpha = 0.30f),
                                    MaterialTheme.colorScheme.surfaceContainerHigh,
                                    LibreChatPalette.OnlineMint.copy(alpha = 0.16f)
                                )
                            )
                        )
                        .padding(20.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = accent
                            )
                            Text(
                                text = "@${localProfile?.username ?: "sovereign"} · Local Recap",
                                style = MaterialTheme.typography.titleLargeEmphasized,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "Every metric below is computed strictly on-device from your encrypted SQLite store. Zero telemetry leaves your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.72f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = LibreChatPalette.OnlineMint,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "On-Device SQLite • ${stats.serversJoined} P2P server" +
                                        if (stats.serversJoined == 1L) "" else "s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = LibreChatPalette.OnlineMint
                                )
                            }
                        }
                    }
                }
            }

            // Key Stat Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WrappedMetricCard(
                    title = "Messages Sent",
                    value = stats.totalMessagesSent.toString(),
                    subtitle = "${stats.totalMessagesReceived} received",
                    icon = Icons.Rounded.Forum,
                    tint = accent,
                    modifier = Modifier.weight(1f)
                )
                WrappedMetricCard(
                    title = "Data Shared",
                    value = formatMbClean(stats.totalBytesShared),
                    subtitle = "${stats.totalFilesShared} file" +
                        if (stats.totalFilesShared == 1L) "" else "s" +
                            " · ${formatMbClean(stats.totalBytesReceived)} rx",
                    icon = Icons.Rounded.CloudUpload,
                    tint = LibreChatPalette.OnlineMint,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WrappedMetricCard(
                    title = "Longest Voice Call",
                    value = formatDurationShort(stats.longestCallSeconds),
                    subtitle = stats.longestCallTitle.ifBlank { "No calls logged yet" },
                    icon = Icons.Rounded.Call,
                    tint = Color(0xFF7CC8FF),
                    modifier = Modifier.weight(1f)
                )
                WrappedMetricCard(
                    title = "Top Emoji",
                    value = stats.mostUsedEmoji.ifBlank { "—" },
                    subtitle = if (stats.mostUsedEmojiCount > 0L) {
                        "Used ${stats.mostUsedEmojiCount}x locally"
                    } else {
                        "React or send emojis"
                    },
                    icon = Icons.Rounded.EmojiEmotions,
                    tint = LibreChatPalette.WarningAmber,
                    valueFontSizeSp = 28,
                    modifier = Modifier.weight(1f)
                )
            }

            // Top Friend Spotlight
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = Color(0xFFFF7A90),
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Top Friend / Peer",
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                    }
                    if (stats.topFriendNodeId.isBlank()) {
                        Text(
                            text = "Pair a peer and exchange encrypted messages to reveal your #1 chat partner.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            ExpressivePeerAvatar(
                                seed = stats.topFriendNodeId,
                                displayName = stats.topFriendName.ifBlank { stats.topFriendUsername },
                                avatarPath = stats.topFriendAvatarPath,
                                size = 54.dp,
                                showStatusDot = false
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stats.topFriendName.ifBlank { stats.topFriendUsername },
                                    style = MaterialTheme.typography.titleLargeEmphasized,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "@${stats.topFriendUsername} · ${stats.topFriendMessageCount} messages",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            // Local Activity Hours & Earned Badges
            Card(
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = LibreChatPalette.OnlineMint
                        )
                        Text(
                            text = "Local Activity & Milestone Badges",
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                    }
                    Text(
                        text = "App time: ${formatDurationShort(stats.appActiveSeconds)} · Voice time: ${formatDurationShort(stats.totalCallSeconds)} (${stats.totalCallsCount} calls)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (stats.earnedBadges.isNotEmpty()) {
                        ProfileBadgesRow(
                            badges = stats.earnedBadges,
                            showHoursBadge = true,
                            activeHoursTenths = (stats.appActiveSeconds + stats.totalCallSeconds) / 360L
                        )
                    } else {
                        Text(
                            text = "Keep chatting, calling, and hosting P2P servers to unlock local milestone badges.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WrappedMetricCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    valueFontSizeSp: Int = 24,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = valueFontSizeSp.sp,
                    fontWeight = FontWeight.ExtraBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatDurationShort(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0m"
    val hrs = totalSeconds / 3600L
    val mins = (totalSeconds % 3600L) / 60L
    val secs = totalSeconds % 60L
    return when {
        hrs > 0L -> "${hrs}h ${mins}m"
        mins > 0L -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}

private fun formatMbClean(bytes: Long): String {
    if (bytes <= 0L) return "0.0 MB"
    return if (bytes < 1024L * 1024L) {
        MediaIntentHelper.formatBytes(bytes)
    } else {
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0)
        else String.format("%.1f MB", mb)
    }
}
