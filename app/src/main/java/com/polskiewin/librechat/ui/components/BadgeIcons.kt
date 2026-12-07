package com.polskiewin.librechat.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LocalLibreThemeSpec

/** Crisp custom vector Sword badge icon. */
val BadgeSwordIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BadgeSword",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.White),
            stroke = null
        ) {
            moveTo(20.5f, 3.5f)
            lineTo(14.2f, 4.7f)
            lineTo(7.1f, 11.8f)
            lineTo(9.2f, 13.9f)
            lineTo(16.3f, 6.8f)
            close()
        }
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.1f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.0f, 11.0f)
            lineTo(13.0f, 18.0f)
            moveTo(9.0f, 15.0f)
            lineTo(4.2f, 19.8f)
            moveTo(3.5f, 18.5f)
            lineTo(5.5f, 20.5f)
        }
    }.build()
}

data class BadgeDescriptor(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val tint: Color,
    val isMilestone: Boolean = false,
)

val SELECTABLE_BADGES: List<BadgeDescriptor> = listOf(
    BadgeDescriptor("sword", "Blade", BadgeSwordIcon, Color(0xFFFF7A90)),
    BadgeDescriptor("controller", "Gamer", Icons.Rounded.SportsEsports, Color(0xFF7BE8B7)),
    BadgeDescriptor("monitor", "Desktop", Icons.Rounded.Computer, Color(0xFF8CC8FF)),
)

val MILESTONE_BADGES: List<BadgeDescriptor> = listOf(
    BadgeDescriptor("early_node", "Early Node", Icons.Rounded.AutoAwesome, Color(0xFFFFD166), true),
    BadgeDescriptor("chatter_100", "100+ Msgs", Icons.Rounded.Forum, Color(0xFFD2BCFF), true),
    BadgeDescriptor("voice_1h", "Voice 1h+", Icons.Rounded.Mic, Color(0xFF5CE6B0), true),
    BadgeDescriptor("sharer_50mb", "50MB+ P2P", Icons.Rounded.UploadFile, Color(0xFF81D4FA), true),
    BadgeDescriptor("server_creator", "Server Host", Icons.Rounded.Dns, Color(0xFFFFB74D), true),
)

fun findBadgeDescriptor(id: String): BadgeDescriptor? {
    val norm = id.trim().lowercase()
    return (SELECTABLE_BADGES + MILESTONE_BADGES).find { it.id == norm }
}

fun parseHexColorOrNull(raw: String): Color? {
    val clean = raw.trim().removePrefix("#")
    if (clean.length != 6 && clean.length != 8) return null
    val parsed = clean.toLongOrNull(16) ?: return null
    val argb = if (clean.length == 6) (0xFF000000L or parsed) else parsed
    return Color(argb.toInt())
}

val PROFILE_ACCENT_PRESETS: List<Pair<String, String>> = listOf(
    "" to "Default",
    "#D2BCFF" to "Lavender",
    "#5CE6B0" to "Mint",
    "#7CC8FF" to "Sky",
    "#FF7A90" to "Rose",
    "#FFC971" to "Amber",
    "#FF9E64" to "Tangerine",
)

@Composable
fun PlatformIndicatorIcon(
    platform: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    size: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    if (platform.isBlank()) return
    val isDesktop = platform.equals("Desktop", ignoreCase = true)
    Icon(
        imageVector = if (isDesktop) Icons.Rounded.Computer else Icons.Rounded.Smartphone,
        contentDescription = platform,
        tint = tint,
        modifier = modifier.size(size)
    )
}

@Composable
fun ServerTagPill(
    tag: String,
    icon: String = "",
    accentColorHex: String = "",
    modifier: Modifier = Modifier,
) {
    if (tag.isBlank()) return
    val accent = parseHexColorOrNull(accentColorHex) ?: MaterialTheme.colorScheme.tertiary
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = accent.copy(alpha = 0.18f),
        modifier = modifier.border(0.8.dp, accent.copy(alpha = 0.48f), RoundedCornerShape(6.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (icon.isNotBlank()) {
                Text(text = icon, fontSize = 10.sp)
            } else {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(10.dp)
                )
            }
            Text(
                text = tag.take(4).uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                ),
                color = accent,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileBadgesRow(
    badges: List<String>,
    showHoursBadge: Boolean = false,
    activeHoursTenths: Long = 0L,
    gamePlaytimeTag: String = "",
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val resolved = badges.mapNotNull(::findBadgeDescriptor)
    val showHours = showHoursBadge && activeHoursTenths > 0L
    if (resolved.isEmpty() && !showHours && gamePlaytimeTag.isBlank()) return

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        resolved.forEach { badge ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = badge.tint.copy(alpha = 0.16f),
                modifier = Modifier.border(0.8.dp, badge.tint.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
            ) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = if (compact) 5.dp else 8.dp,
                        vertical = if (compact) 2.dp else 4.dp
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = badge.icon,
                        contentDescription = badge.label,
                        tint = badge.tint,
                        modifier = Modifier.size(if (compact) 12.dp else 14.dp)
                    )
                    if (!compact) {
                        Text(
                            text = badge.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = badge.tint
                        )
                    }
                }
            }
        }

        if (showHours) {
            val hoursStr = String.format("%.1fh", activeHoursTenths / 10.0)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = LibreChatPalette.OnlineMint.copy(alpha = 0.16f),
                modifier = Modifier.border(
                    0.8.dp,
                    LibreChatPalette.OnlineMint.copy(alpha = 0.42f),
                    RoundedCornerShape(8.dp)
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = LibreChatPalette.OnlineMint,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "$hoursStr active",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = LibreChatPalette.OnlineMint
                    )
                }
            }
        }

        if (gamePlaytimeTag.isNotBlank() && !compact) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SportsEsports,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = gamePlaytimeTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
fun AccentColorPickerRow(
    selectedHex: String,
    onSelectHex: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PROFILE_ACCENT_PRESETS.forEach { (hex, label) ->
            val selected = selectedHex.equals(hex, ignoreCase = true)
            val dotColor = parseHexColorOrNull(hex) ?: MaterialTheme.colorScheme.primaryContainer
            val sizeAnim by animateDpAsState(
                targetValue = if (selected) 34.dp else 28.dp,
                animationSpec = if (reduceAnim) snap() else spring(),
                label = "swatchSize"
            )
            val borderColor by animateColorAsState(
                targetValue = if (selected) Color.White else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                animationSpec = if (reduceAnim) snap() else spring(),
                label = "swatchBorder"
            )
            Box(
                modifier = Modifier
                    .size(sizeAnim)
                    .clip(CircleShape)
                    .background(dotColor)
                    .border(if (selected) 2.5.dp else 1.dp, borderColor, CircleShape)
                    .clickable { onSelectHex(hex) },
                contentAlignment = Alignment.Center
            ) {
                if (hex.isEmpty()) {
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else if (selected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                    )
                }
                val _unused = label
            }
        }
    }
}

fun formatPresenceLine(
    presenceStatus: String,
    customStatus: String,
    activeGame: String,
    platform: String,
): String {
    val base = if (activeGame.isNotBlank()) {
        buildString {
            append("Playing $activeGame")
            if (platform.isNotBlank()) append(" • $platform")
        }
    } else {
        buildString {
            append(presenceStatusLabel(presenceStatus))
            if (platform.isNotBlank() && presenceStatus != "offline") append(" • $platform")
        }
    }
    return if (customStatus.isNotBlank()) "$base · $customStatus" else base
}
