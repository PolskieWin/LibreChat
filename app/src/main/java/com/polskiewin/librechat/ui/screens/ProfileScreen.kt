package com.polskiewin.librechat.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.polskiewin.librechat.model.LocalProfile
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.model.ServerRecord
import com.polskiewin.librechat.ui.components.AccentColorPickerRow
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.components.PlatformIndicatorIcon
import com.polskiewin.librechat.ui.components.ProfileBadgesRow
import com.polskiewin.librechat.ui.components.SELECTABLE_BADGES
import com.polskiewin.librechat.ui.components.ServerTagPill
import com.polskiewin.librechat.ui.components.copyToClipboard
import com.polskiewin.librechat.ui.components.formatPresenceLine
import com.polskiewin.librechat.ui.components.parseHexColorOrNull
import com.polskiewin.librechat.ui.components.presenceStatusColor
import com.polskiewin.librechat.ui.components.presenceStatusLabel
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LocalLibreThemeSpec
import com.polskiewin.librechat.util.BiometricVault
import com.polskiewin.librechat.util.QrCodeGenerator
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    profile: LocalProfile,
    servers: List<ServerRecord>,
    endpointTicket: String,
    myInviteUrl: String,
    exportedBackup: String?,
    autoGamePresenceEnabled: Boolean,
    hasUsageStatsAccess: Boolean,
    detectedGameName: String?,
    onSaveProfile: (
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
    ) -> Unit,
    onSavePresence: (status: String, customStatus: String, activeGame: String) -> Unit,
    onToggleAutoGamePresence: (Boolean) -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenWrapped: () -> Unit,
    onExportBackup: (passphrase: String) -> Unit,
    onClearExportedBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations
    var displayName by remember(profile.displayName) { mutableStateOf(profile.displayName) }
    var pronouns by remember(profile.pronouns) { mutableStateOf(profile.pronouns) }
    var bio by remember(profile.bio) { mutableStateOf(profile.bio) }
    var accentColor by remember(profile.accentColor) { mutableStateOf(profile.accentColor) }
    var selectedBadges by remember(profile.badges) { mutableStateOf(profile.badges) }
    var showHoursBadge by remember(profile.showHoursBadge) { mutableStateOf(profile.showHoursBadge) }
    var gamePlaytimeTag by remember(profile.gamePlaytimeTag) { mutableStateOf(profile.gamePlaytimeTag) }
    var activeServerId by remember(profile.activeServerId) { mutableStateOf(profile.activeServerId) }
    var presenceStatus by remember(profile.presenceStatus) { mutableStateOf(profile.presenceStatus) }
    var customStatus by remember(profile.customStatus) { mutableStateOf(profile.customStatus) }
    var activeGame by remember(profile.activeGame) { mutableStateOf(profile.activeGame) }
    var pendingAvatarUri by remember { mutableStateOf<Uri?>(null) }
    var pendingBannerUri by remember { mutableStateOf<Uri?>(null) }
    var showExportPrompt by remember { mutableStateOf(false) }
    var exportPass by remember { mutableStateOf("") }
    var showQrModal by remember { mutableStateOf(false) }
    var biometricDialogPass by remember { mutableStateOf("") }
    var showBiometricEnrollDialog by remember { mutableStateOf(false) }
    var biometricEnrolled by remember { mutableStateOf(BiometricVault.isEnrolled(context)) }
    val biometricSupported = remember { BiometricVault.canUseBiometric(context) }

    val resolvedAccent by animateColorAsState(
        targetValue = parseHexColorOrNull(accentColor) ?: MaterialTheme.colorScheme.primaryContainer,
        animationSpec = if (reduceAnim) snap() else spring(),
        label = "profileAccent"
    )

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) pendingAvatarUri = uri
    }
    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) pendingBannerUri = uri
    }

    val joinedText = remember(profile.joinedAtMs) {
        if (profile.joinedAtMs <= 0L) "Today"
        else SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date(profile.joinedAtMs))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Banner + Overlapping Expressive Morph Avatar
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                resolvedAccent,
                                MaterialTheme.colorScheme.tertiaryContainer,
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        )
                    )
                    .clickable { bannerPicker.launch("image/*") }
            ) {
                val bannerModel: Any? = pendingBannerUri
                    ?: profile.bannerPath.takeIf { it.isNotBlank() && File(it).exists() }?.let { File(it) }
                if (bannerModel != null) {
                    AsyncImage(
                        model = bannerModel,
                        contentDescription = "Profile Banner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                FilledTonalIconButton(
                    onClick = { bannerPicker.launch("image/*") },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) {
                    Icon(Icons.Rounded.PhotoCamera, contentDescription = "Change banner (free WebP)")
                }
            }

            Box(
                modifier = Modifier
                    .padding(start = 20.dp)
                    .offset(y = 114.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(MaterialShapes.Cookie7Sided.toShape())
                        .background(resolvedAccent)
                        .padding(4.dp)
                        .clickable { avatarPicker.launch("image/*") }
                ) {
                    if (pendingAvatarUri != null) {
                        AsyncImage(
                            model = pendingAvatarUri,
                            contentDescription = "Selected Avatar",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(MaterialShapes.Cookie7Sided.toShape())
                        )
                    } else {
                        ExpressivePeerAvatar(
                            seed = profile.nodeId,
                            displayName = profile.displayName,
                            avatarPath = profile.avatarPath,
                            size = 88.dp,
                            presenceStatus = profile.presenceStatus,
                            showStatusDot = true
                        )
                    }
                }
                FilledTonalIconButton(
                    onClick = { avatarPicker.launch("image/*") },
                    modifier = Modifier
                        .size(32.dp)
                        .align(Alignment.BottomEnd)
                ) {
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = "Change avatar",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(44.dp))

        Column(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = profile.displayName,
                    style = MaterialTheme.typography.headlineMediumEmphasized
                )
                ServerTagPill(
                    tag = profile.serverTag,
                    icon = profile.serverTagIcon,
                    accentColorHex = profile.accentColor
                )
                PlatformIndicatorIcon(platform = profile.platform, size = 18.dp)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "@${profile.username}",
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = "ID #${profile.memberNumber}",
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                if (profile.pronouns.isNotBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = profile.pronouns,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            ProfileBadgesRow(
                badges = profile.badges,
                showHoursBadge = profile.showHoursBadge,
                activeHoursTenths = profile.activeHoursTenths,
                gamePlaytimeTag = profile.gamePlaytimeTag
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = {},
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text("Joined $joinedText") }
                )
                FilledTonalButton(onClick = onOpenWrapped) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("LibreCord Wrapped")
                }
            }

            // Presence, Game Presence & Opt-In UsageStats Card
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(presenceStatusColor(presenceStatus))
                        )
                        Text(
                            text = "Presence & Game Activity (${profile.platform})",
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                    }

                    val row1 = listOf("online" to "Online", "idle" to "Idle")
                    val row2 = listOf("dnd" to "Do Not Disturb", "offline" to "Invisible")
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(row1, row2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                pair.forEachIndexed { idx, (key, label) ->
                                    val shapes = if (idx == 0) {
                                        ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    } else {
                                        ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    }
                                    ToggleButton(
                                        checked = presenceStatus == key,
                                        onCheckedChange = {
                                            presenceStatus = key
                                            onSavePresence(key, customStatus, activeGame)
                                        },
                                        shapes = shapes,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = activeGame,
                        onValueChange = { activeGame = it },
                        label = { Text("Active Game (broadcasts Playing • ${profile.platform})") },
                        placeholder = { Text("e.g. Geometry Dash") },
                        leadingIcon = { Icon(Icons.Rounded.SportsEsports, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Geometry Dash", "Minecraft", "osu!lazer", "").forEach { preset ->
                            AssistChip(
                                onClick = {
                                    activeGame = preset
                                    onSavePresence(presenceStatus, customStatus, preset)
                                },
                                label = { Text(if (preset.isEmpty()) "Clear Game" else preset) }
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customStatus,
                            onValueChange = { customStatus = it },
                            label = { Text("Custom status", maxLines = 1) },
                            placeholder = {
                                Text(
                                    text = "e.g. Grinding extremes",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { onSavePresence(presenceStatus, customStatus, activeGame) }
                        ) {
                            Text("Set", maxLines = 1)
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "Opt-In Auto Game Presence",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "Uses Android UsageStatsManager only if enabled & granted.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = autoGamePresenceEnabled,
                                    onCheckedChange = onToggleAutoGamePresence
                                )
                            }
                            if (autoGamePresenceEnabled && !hasUsageStatsAccess) {
                                OutlinedButton(
                                    onClick = onOpenUsageAccessSettings,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Grant Optional Usage Access in Settings")
                                }
                            } else if (autoGamePresenceEnabled && !detectedGameName.isNullOrBlank()) {
                                Text(
                                    text = "Detected foreground game: $detectedGameName",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LibreChatPalette.OnlineMint
                                )
                            }
                        }
                    }
                }
            }

            // Rich Profile Editor Card (Free Banners, Accent Colors, Badges, Server Tag)
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Customize Profile & Signed Metadata (100% Free)",
                        style = MaterialTheme.typography.titleMediumEmphasized
                    )
                    Text(
                        text = "Profile Accent Color",
                        style = MaterialTheme.typography.labelLarge
                    )
                    AccentColorPickerRow(
                        selectedHex = accentColor,
                        onSelectHex = { accentColor = it }
                    )

                    Text(
                        text = "Profile Vector Badges",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SELECTABLE_BADGES.forEach { badge ->
                            val isChecked = selectedBadges.contains(badge.id)
                            ToggleButton(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    selectedBadges = if (checked) {
                                        (selectedBadges + badge.id).distinct()
                                    } else {
                                        selectedBadges.filterNot { it == badge.id }
                                    }
                                }
                            ) {
                                Icon(
                                    badge.icon,
                                    contentDescription = badge.label,
                                    tint = badge.tint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(badge.label)
                            }
                        }
                    }

                    if (servers.isNotEmpty()) {
                        Text(
                            text = "Equipped 4-Char Server Tag",
                            style = MaterialTheme.typography.labelLarge
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ToggleButton(
                                checked = activeServerId.isBlank(),
                                onCheckedChange = { if (it) activeServerId = "" }
                            ) {
                                Text("None")
                            }
                            servers.filter { it.serverTag.isNotBlank() }.forEach { srv ->
                                ToggleButton(
                                    checked = activeServerId == srv.id,
                                    onCheckedChange = { checked ->
                                        activeServerId = if (checked) srv.id else ""
                                    }
                                ) {
                                    Text("${srv.tagIcon} ${srv.serverTag}".trim())
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Show \"Hours Active\" Badge", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Tracked locally in SQLite (${String.format("%.1fh", profile.activeHoursTenths / 10.0)})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = showHoursBadge,
                            onCheckedChange = { showHoursBadge = it }
                        )
                    }

                    OutlinedTextField(
                        value = gamePlaytimeTag,
                        onValueChange = { gamePlaytimeTag = it },
                        label = { Text("Self-Reported Game Playtime Tag (optional)") },
                        placeholder = { Text("e.g. GD · 420h") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Display Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pronouns,
                        onValueChange = { pronouns = it },
                        label = { Text("Pronouns") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = bio,
                        onValueChange = { bio = it },
                        label = { Text("Bio") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            onSaveProfile(
                                displayName,
                                pronouns,
                                bio,
                                accentColor,
                                selectedBadges,
                                showHoursBadge,
                                gamePlaytimeTag,
                                activeServerId,
                                pendingAvatarUri,
                                pendingBannerUri
                            )
                            pendingAvatarUri = null
                            pendingBannerUri = null
                        },
                        enabled = displayName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Sign & Broadcast Profile")
                    }
                }
            }

            // Sovereign Identity & Deep-Link Invite Card
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Sovereign Node Identity & Invite Link",
                        style = MaterialTheme.typography.titleMediumEmphasized
                    )
                    Text(
                        text = "Ed25519: ${profile.nodeId}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "X25519:  ${profile.x25519Pub}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (myInviteUrl.isNotBlank()) {
                        OutlinedButton(
                            onClick = { copyToClipboard(context, "LibreCord Invite URL", myInviteUrl) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Copy polskiewin.github.io Invite URL", maxLines = 1)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { showQrModal = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Share QR")
                        }
                        OutlinedButton(
                            onClick = { showExportPrompt = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Key, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Export Keys")
                        }
                    }

                    if (biometricSupported && activity != null) {
                        OutlinedButton(
                            onClick = {
                                if (biometricEnrolled) {
                                    BiometricVault.clearEnrollment(context)
                                    biometricEnrolled = false
                                } else {
                                    showBiometricEnrollDialog = true
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (biometricEnrolled) "Disable Biometric Unlock"
                                else "Enable Biometric Unlock"
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQrModal) {
        val bmp = remember(endpointTicket) {
            QrCodeGenerator.generateMatrixBitmap(
                endpointTicket,
                460,
                Color.White.toArgb(),
                android.graphics.Color.TRANSPARENT
            )
        }
        AlertDialog(
            onDismissRequest = { showQrModal = false },
            title = { Text("Share Your P2P Ticket") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Endpoint QR",
                            modifier = Modifier
                                .size(200.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(Color(0xFF13101C))
                                .padding(10.dp)
                        )
                    }
                    Text(
                        text = endpointTicket.take(64) + "...",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                        maxLines = 2
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    copyToClipboard(context, "LibreChat Ticket", endpointTicket)
                    showQrModal = false
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Ticket")
                }
            }
        )
    }

    if (showExportPrompt) {
        AlertDialog(
            onDismissRequest = { showExportPrompt = false },
            title = { Text("Encrypt Seed Backup") },
            text = {
                OutlinedTextField(
                    value = exportPass,
                    onValueChange = { exportPass = it },
                    label = { Text("Passphrase for LCKEY1 export") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onExportBackup(exportPass)
                        exportPass = ""
                        showExportPrompt = false
                    },
                    enabled = exportPass.isNotBlank()
                ) {
                    Text("Export")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportPrompt = false }) { Text("Cancel") }
            }
        )
    }

    if (!exportedBackup.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = onClearExportedBackup,
            title = { Text("Sovereign Key Backup") },
            text = {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Text(
                        text = exportedBackup,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                        modifier = Modifier.padding(12.dp)
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    copyToClipboard(context, "LibreChat Backup", exportedBackup)
                    onClearExportedBackup()
                }) {
                    Text("Copy & Close")
                }
            }
        )
    }

    if (showBiometricEnrollDialog && activity != null) {
        AlertDialog(
            onDismissRequest = { showBiometricEnrollDialog = false },
            title = { Text("Bind Biometrics") },
            text = {
                OutlinedTextField(
                    value = biometricDialogPass,
                    onValueChange = { biometricDialogPass = it },
                    label = { Text("Confirm current vault PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pin = biometricDialogPass
                        biometricDialogPass = ""
                        showBiometricEnrollDialog = false
                        BiometricVault.enrollWithBiometric(
                            activity = activity,
                            passphrase = pin,
                            onSuccess = { biometricEnrolled = true },
                            onError = {}
                        )
                    },
                    enabled = biometricDialogPass.isNotBlank()
                ) {
                    Text("Enroll")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBiometricEnrollDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun PeerProfileSheet(
    peer: PeerRecord,
    onSendFriendRequest: () -> Unit = {},
    onRespondFriendRequest: (accept: Boolean) -> Unit = {},
    onRemoveFriend: () -> Unit = {},
    onStartDm: () -> Unit,
    onToggleBlock: (block: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val joinedStr = remember(peer.joinedAtMs) {
        if (peer.joinedAtMs <= 0L) "Unknown"
        else SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date(peer.joinedAtMs))
    }

    val peerAccent = parseHexColorOrNull(peer.accentColor)
        ?: MaterialTheme.colorScheme.primaryContainer

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                peerAccent,
                                MaterialTheme.colorScheme.secondaryContainer
                            )
                        )
                    )
            ) {
                if (peer.bannerPath.isNotBlank() && File(peer.bannerPath).exists()) {
                    AsyncImage(
                        model = File(peer.bannerPath),
                        contentDescription = "Peer banner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ExpressivePeerAvatar(
                        seed = peer.nodeId,
                        displayName = peer.displayName,
                        avatarPath = peer.avatarPath,
                        size = 64.dp,
                        presenceStatus = peer.presenceStatus
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(peer.displayName, style = MaterialTheme.typography.headlineSmall)
                            ServerTagPill(
                                tag = peer.serverTag,
                                icon = peer.serverTagIcon,
                                accentColorHex = peer.accentColor
                            )
                            PlatformIndicatorIcon(platform = peer.platform, size = 16.dp)
                        }
                        Text(
                            text = "@${peer.username} · ID #${peer.memberNumber}" +
                                if (peer.pronouns.isNotBlank()) " · ${peer.pronouns}" else "",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val statusLine = formatPresenceLine(
                            presenceStatus = peer.presenceStatus,
                            customStatus = peer.customStatus,
                            activeGame = peer.activeGame,
                            platform = peer.platform
                        )
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.labelMedium,
                            color = presenceStatusColor(peer.presenceStatus)
                        )
                    }
                }

                ProfileBadgesRow(
                    badges = peer.badges,
                    showHoursBadge = peer.showHoursBadge,
                    activeHoursTenths = peer.activeHoursTenths,
                    gamePlaytimeTag = peer.gamePlaytimeTag
                )

                if (peer.bio.isNotBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = peer.bio,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(onClick = {}, label = { Text("Joined $joinedStr", maxLines = 1, softWrap = false) })
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (peer.isOnline) "QUIC Direct/Relay" else "Offline",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                    if (peer.friendStatus == "friends") {
                        AssistChip(
                            onClick = {},
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = LibreChatPalette.OnlineMint,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Friend", maxLines = 1, softWrap = false) }
                        )
                    }
                }

                if (!peer.isBlocked) {
                    when (peer.friendStatus) {
                        "incoming_pending" -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        onRespondFriendRequest(true)
                                        onDismiss()
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = LibreChatPalette.OnlineMint),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF032117))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Accept Friend", color = Color(0xFF032117), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        onRespondFriendRequest(false)
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Decline", maxLines = 1)
                                }
                            }
                        }

                        "outgoing_pending" -> {
                            OutlinedButton(
                                onClick = {
                                    onRemoveFriend()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Friend Request Pending (Cancel)")
                            }
                        }

                        "friends" -> {
                            OutlinedButton(
                                onClick = {
                                    onRemoveFriend()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.PersonRemove, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Remove Friend")
                            }
                        }

                        else -> {
                            FilledTonalButton(
                                onClick = {
                                    onSendFriendRequest()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.PersonAdd, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Add Friend")
                            }
                        }
                    }
                }

                Text(
                    text = "NodeId: ${peer.nodeId}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            onStartDm()
                            onDismiss()
                        },
                        enabled = !peer.isBlocked,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.ChatBubble, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Encrypted Chat", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            onToggleBlock(!peer.isBlocked)
                            onDismiss()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (peer.isBlocked) MaterialTheme.colorScheme.primary else LibreChatPalette.LiveCrimson
                        )
                    ) {
                        Icon(Icons.Rounded.Block, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (peer.isBlocked) "Unblock" else "Block", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}
