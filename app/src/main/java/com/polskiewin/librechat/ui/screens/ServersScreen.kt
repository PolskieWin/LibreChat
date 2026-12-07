package com.polskiewin.librechat.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.polskiewin.librechat.model.ChannelCreateSpec
import com.polskiewin.librechat.model.LocalProfile
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.model.ServerChannelRecord
import com.polskiewin.librechat.model.ServerMemberRecord
import com.polskiewin.librechat.model.ServerRecord
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.components.PlatformIndicatorIcon
import com.polskiewin.librechat.ui.components.ServerTagPill
import com.polskiewin.librechat.ui.components.copyToClipboard
import com.polskiewin.librechat.ui.components.formatPresenceLine
import com.polskiewin.librechat.ui.components.presenceStatusColor
import com.polskiewin.librechat.ui.components.readClipboardText
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LocalLibreThemeSpec
import com.polskiewin.librechat.util.QrCodeGenerator
import java.io.File

private val TAG_ICON_PRESETS = listOf("⚡", "👑", "🎮", "🦀", "🔥", "💎", "🛡️", "🚀")

@Composable
fun ServersTabContent(
    servers: List<ServerRecord>,
    peers: List<PeerRecord>,
    localProfile: LocalProfile?,
    selectedServerId: String?,
    onSelectServer: (String?) -> Unit,
    onOpenChannel: (ServerChannelRecord) -> Unit,
    onCreateServer: (
        name: String,
        description: String,
        serverTag: String,
        tagIcon: String,
        vanitySlug: String,
        iconUri: Uri?,
        bannerUri: Uri?,
        extraChannels: List<ChannelCreateSpec>,
        memberNodeIds: List<String>,
    ) -> Unit,
    onUpdateServer: (
        serverId: String,
        name: String,
        description: String,
        serverTag: String,
        tagIcon: String,
        vanitySlug: String,
        iconUri: Uri?,
        bannerUri: Uri?,
    ) -> Unit,
    onCreateChannel: (serverId: String, name: String, topic: String, kind: String) -> Unit,
    onSetMemberRole: (serverId: String, targetNodeId: String, role: String) -> Unit,
    onSyncServer: (serverId: String) -> Unit,
    onEquipServerTag: (serverId: String) -> Unit,
    onJoinInviteUrl: (String) -> Unit,
    onInspectPeer: (PeerRecord) -> Unit,
) {
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations
    var showCreateDialog by remember { mutableStateOf(false) }
    var showJoinDialog by remember { mutableStateOf(false) }

    val activeServer = remember(servers, selectedServerId) {
        servers.find { it.id == selectedServerId }
    }

    AnimatedContent(
        targetState = activeServer,
        transitionSpec = {
            if (reduceAnim) fadeIn(snap()) togetherWith fadeOut(snap())
            else fadeIn(tween(180)) togetherWith fadeOut(tween(150))
        },
        label = "serversTransition"
    ) { srv ->
        if (srv == null) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { showCreateDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create Server", maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = { showJoinDialog = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Join Invite URL", maxLines = 1)
                    }
                }

                if (servers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            shape = MaterialTheme.shapes.extraLarge,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Dns,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text("No P2P Servers Yet", style = MaterialTheme.typography.headlineSmall)
                                Text(
                                    text = "Create a free multi-channel P2P Server with #general, #clips, #voice, custom 4-char Server Tag, free banner/icon, and uncapped file uploads — synced directly peer-to-peer.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(servers, key = { it.id }) { server ->
                            ServerSummaryCard(
                                server = server,
                                isEquipped = localProfile?.activeServerId == server.id,
                                onClick = { onSelectServer(server.id) }
                            )
                        }
                    }
                }
            }
        } else {
            ServerDetailView(
                server = srv,
                peers = peers,
                localProfile = localProfile,
                onBack = { onSelectServer(null) },
                onOpenChannel = onOpenChannel,
                onUpdateServer = { n, d, tag, icon, slug, iconUri, bannerUri ->
                    onUpdateServer(srv.id, n, d, tag, icon, slug, iconUri, bannerUri)
                },
                onCreateChannel = { n, t, k -> onCreateChannel(srv.id, n, t, k) },
                onSetMemberRole = { nodeId, role -> onSetMemberRole(srv.id, nodeId, role) },
                onSyncServer = { onSyncServer(srv.id) },
                onEquipServerTag = { onEquipServerTag(srv.id) },
                onInspectPeer = onInspectPeer
            )
        }
    }

    if (showCreateDialog) {
        ServerEditorSheet(
            title = "Create P2P Server",
            initialName = "",
            initialDescription = "",
            initialTag = "",
            initialTagIcon = "⚡",
            initialVanity = "",
            peers = peers,
            showChannelAndMemberOptions = true,
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, desc, tag, icon, vanity, iconUri, bannerUri, extraCh, members ->
                onCreateServer(name, desc, tag, icon, vanity, iconUri, bannerUri, extraCh, members)
                showCreateDialog = false
            }
        )
    }

    if (showJoinDialog) {
        JoinByUrlDialog(
            onDismiss = { showJoinDialog = false },
            onJoin = { raw ->
                onJoinInviteUrl(raw)
                showJoinDialog = false
            }
        )
    }
}

@Composable
private fun ServerSummaryCard(
    server: ServerRecord,
    isEquipped: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.tertiaryContainer
                            )
                        )
                    )
            ) {
                if (server.bannerPath.isNotBlank() && File(server.bannerPath).exists()) {
                    AsyncImage(
                        model = File(server.bannerPath),
                        contentDescription = server.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (isEquipped) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = LibreChatPalette.OnlineMint,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "Tag Equipped",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color(0xFF032117),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ServerIconAvatar(server = server, size = 48.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = server.name,
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        ServerTagPill(tag = server.serverTag, icon = server.tagIcon)
                    }
                    Text(
                        text = "${server.channels.size} channels · ${server.memberCount} member" +
                            if (server.memberCount == 1L) "" else "s" +
                                if (server.description.isNotBlank()) " · ${server.description}" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerIconAvatar(server: ServerRecord, size: androidx.compose.ui.unit.Dp) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(size)
    ) {
        if (server.iconPath.isNotBlank() && File(server.iconPath).exists()) {
            AsyncImage(
                model = File(server.iconPath),
                contentDescription = server.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                val initials = server.name.trim().split(" ").filter { it.isNotBlank() }
                    .take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "S" }
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun ServerDetailView(
    server: ServerRecord,
    peers: List<PeerRecord>,
    localProfile: LocalProfile?,
    onBack: () -> Unit,
    onOpenChannel: (ServerChannelRecord) -> Unit,
    onUpdateServer: (String, String, String, String, String, Uri?, Uri?) -> Unit,
    onCreateChannel: (name: String, topic: String, kind: String) -> Unit,
    onSetMemberRole: (targetNodeId: String, role: String) -> Unit,
    onSyncServer: () -> Unit,
    onEquipServerTag: () -> Unit,
    onInspectPeer: (PeerRecord) -> Unit,
) {
    val context = LocalContext.current
    var showEditSheet by remember { mutableStateOf(false) }
    var showInviteSheet by remember { mutableStateOf(false) }
    var showAddChannelDialog by remember { mutableStateOf(false) }

    val isOwner = server.myRole == "owner"
    val canManageChannels = isOwner || server.myRole == "admin"
    val isTagEquipped = localProfile?.activeServerId == server.id

    val textChannels = remember(server.channels) { server.channels.filter { it.kind == "server_text" } }
    val voiceChannels = remember(server.channels) { server.channels.filter { it.kind == "server_voice" } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "srv_banner") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.tertiaryContainer,
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        )
                    )
            ) {
                if (server.bannerPath.isNotBlank() && File(server.bannerPath).exists()) {
                    AsyncImage(
                        model = File(server.bannerPath),
                        contentDescription = server.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FilledTonalIconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "All servers")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton(onClick = onSyncServer) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Sync P2P server")
                        }
                        FilledTonalIconButton(onClick = { showInviteSheet = true }) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = "Share server invite")
                        }
                        if (isOwner) {
                            FilledTonalIconButton(onClick = { showEditSheet = true }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit server")
                            }
                        }
                    }
                }
            }
        }

        item(key = "srv_header") {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ServerIconAvatar(server = server, size = 54.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = server.name,
                                style = MaterialTheme.typography.headlineSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            ServerTagPill(tag = server.serverTag, icon = server.tagIcon)
                        }
                        Text(
                            text = "Role: ${server.myRole.uppercase()} · ${server.memberCount} members · Uncapped P2P",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (server.description.isNotBlank()) {
                    Text(
                        text = server.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (server.serverTag.isNotBlank()) {
                        FilledTonalButton(
                            onClick = onEquipServerTag,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Badge, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isTagEquipped) "Tag Equipped" else "Wear [${server.serverTag}] Tag",
                                maxLines = 1
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { showInviteSheet = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Invite URL", maxLines = 1)
                    }
                }
            }
        }

        item(key = "hdr_text_ch") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TEXT CHANNELS",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (canManageChannels) {
                    TextButton(onClick = { showAddChannelDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Channel")
                    }
                }
            }
        }

        items(textChannels, key = { it.id }) { ch ->
            Card(
                onClick = { onOpenChannel(ch) },
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.Tag,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "#${ch.name}",
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                        Text(
                            text = ch.lastMessagePreview.ifBlank { ch.topic.ifBlank { "E2EE channel" } },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (ch.unreadCount > 0L) {
                        Badge { Text(ch.unreadCount.toString()) }
                    }
                }
            }
        }

        item(key = "hdr_voice_ch") {
            Text(
                text = "VOICE CHANNELS",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        items(voiceChannels, key = { it.id }) { ch ->
            Card(
                onClick = { onOpenChannel(ch) },
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = LibreChatPalette.OnlineMint
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ch.name,
                            style = MaterialTheme.typography.titleMediumEmphasized
                        )
                        Text(
                            text = ch.topic.ifBlank { "Opus 48kHz VoIP + Screen Share" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item(key = "hdr_members") {
            Text(
                text = "MEMBERS (${server.members.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        items(server.members, key = { "${it.serverId}_${it.nodeId}" }) { member ->
            ServerMemberRow(
                member = member,
                canEditRole = isOwner && member.nodeId != server.ownerNodeId,
                onSetRole = { role -> onSetMemberRole(member.nodeId, role) },
                onClick = {
                    val peerMatch = peers.find { it.nodeId == member.nodeId }
                    if (peerMatch != null) onInspectPeer(peerMatch)
                }
            )
        }
    }

    if (showEditSheet) {
        ServerEditorSheet(
            title = "Edit Server & 4-Char Tag",
            initialName = server.name,
            initialDescription = server.description,
            initialTag = server.serverTag,
            initialTagIcon = server.tagIcon.ifBlank { "⚡" },
            initialVanity = server.vanitySlug,
            peers = peers,
            showChannelAndMemberOptions = false,
            onDismiss = { showEditSheet = false },
            onConfirm = { name, desc, tag, icon, vanity, iconUri, bannerUri, _, _ ->
                onUpdateServer(name, desc, tag, icon, vanity, iconUri, bannerUri)
                showEditSheet = false
            }
        )
    }

    if (showAddChannelDialog) {
        CreateChannelDialog(
            onDismiss = { showAddChannelDialog = false },
            onCreate = { name, topic, kind ->
                onCreateChannel(name, topic, kind)
                showAddChannelDialog = false
            }
        )
    }

    if (showInviteSheet) {
        val url = server.inviteUrl
        val qr = remember(url) {
            QrCodeGenerator.generateMatrixBitmap(
                url,
                460,
                Color.White.toArgb(),
                android.graphics.Color.TRANSPARENT
            )
        }
        AlertDialog(
            onDismissRequest = { showInviteSheet = false },
            title = { Text("Share ${server.name} Invite") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (qr != null) {
                        Image(
                            bitmap = qr.asImageBitmap(),
                            contentDescription = "Server Invite QR",
                            modifier = Modifier
                                .size(196.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(Color(0xFF13101C))
                                .padding(10.dp)
                        )
                    }
                    Text(
                        text = "Contains only public NodeId + invite token (zero private keys). Redirects via polskiewin.github.io straight into LibreCord.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = LibreChatPalette.MonospaceFont),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    copyToClipboard(context, "LibreCord Server Invite", url)
                    showInviteSheet = false
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Invite URL")
                }
            },
            dismissButton = {
                TextButton(onClick = { showInviteSheet = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun ServerMemberRow(
    member: ServerMemberRecord,
    canEditRole: Boolean,
    onSetRole: (String) -> Unit,
    onClick: () -> Unit,
) {
    var roleMenuOpen by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ExpressivePeerAvatar(
                seed = member.nodeId,
                displayName = member.displayName.ifBlank { member.username },
                avatarPath = member.avatarPath,
                size = 40.dp,
                presenceStatus = member.presenceStatus
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = member.displayName.ifBlank { member.username },
                        style = MaterialTheme.typography.titleSmallEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    PlatformIndicatorIcon(platform = member.platform)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = member.role.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                        )
                    }
                }
                Text(
                    text = formatPresenceLine(
                        presenceStatus = member.presenceStatus,
                        customStatus = "",
                        activeGame = member.activeGame,
                        platform = member.platform
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = presenceStatusColor(member.presenceStatus),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (canEditRole) {
                Box {
                    IconButton(onClick = { roleMenuOpen = true }) {
                        Icon(Icons.Rounded.AdminPanelSettings, contentDescription = "Set role")
                    }
                    DropdownMenu(
                        expanded = roleMenuOpen,
                        onDismissRequest = { roleMenuOpen = false }
                    ) {
                        listOf("admin", "moderator", "member").forEach { role ->
                            DropdownMenuItem(
                                text = { Text("Set role: ${role.uppercase()}") },
                                onClick = {
                                    roleMenuOpen = false
                                    onSetRole(role)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerEditorSheet(
    title: String,
    initialName: String,
    initialDescription: String,
    initialTag: String,
    initialTagIcon: String,
    initialVanity: String,
    peers: List<PeerRecord>,
    showChannelAndMemberOptions: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (
        name: String,
        description: String,
        serverTag: String,
        tagIcon: String,
        vanitySlug: String,
        iconUri: Uri?,
        bannerUri: Uri?,
        extraChannels: List<ChannelCreateSpec>,
        memberNodeIds: List<String>,
    ) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var description by remember { mutableStateOf(initialDescription) }
    var serverTag by remember { mutableStateOf(initialTag) }
    var tagIcon by remember { mutableStateOf(initialTagIcon) }
    var vanitySlug by remember { mutableStateOf(initialVanity) }
    var iconUri by remember { mutableStateOf<Uri?>(null) }
    var bannerUri by remember { mutableStateOf<Uri?>(null) }
    var extraChannelName by remember { mutableStateOf("") }
    val selectedMembers = remember { mutableStateListOf<String>() }

    val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) iconUri = uri
    }
    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) bannerUri = uri
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.headlineSmall)

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Server Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description (optional)") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = serverTag,
                    onValueChange = { next ->
                        if (next.length <= 4) serverTag = next.uppercase()
                    },
                    label = { Text("4-Char Tag", maxLines = 1) },
                    placeholder = { Text("GD") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = vanitySlug,
                    onValueChange = { vanitySlug = it },
                    label = { Text("Vanity Invite Slug", maxLines = 1) },
                    placeholder = { Text("gd-hub") },
                    singleLine = true,
                    modifier = Modifier.weight(1.4f)
                )
            }

            Text("Mini Tag Icon", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TAG_ICON_PRESETS.forEach { ic ->
                    ToggleButton(
                        checked = tagIcon == ic,
                        onCheckedChange = { tagIcon = ic }
                    ) {
                        Text(ic, fontSize = 16.sp)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(
                    onClick = { iconPicker.launch("image/*") },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (iconUri != null) "Icon Selected" else "Free Server Icon", maxLines = 1)
                }
                FilledTonalButton(
                    onClick = { bannerPicker.launch("image/*") },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (bannerUri != null) "Banner WebP" else "Free Banner", maxLines = 1)
                }
            }

            if (showChannelAndMemberOptions) {
                OutlinedTextField(
                    value = extraChannelName,
                    onValueChange = { extraChannelName = it },
                    label = { Text("Extra Channel Name (defaults include #general, #clips, #voice)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (peers.isNotEmpty()) {
                    Text(
                        text = "Invite Peers / Headless Nodes (${selectedMembers.size})",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        peers.filter { !it.isBlocked }.forEach { peer ->
                            val checked = selectedMembers.contains(peer.nodeId)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (checked) selectedMembers.remove(peer.nodeId)
                                        else selectedMembers.add(peer.nodeId)
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        if (it) selectedMembers.add(peer.nodeId)
                                        else selectedMembers.remove(peer.nodeId)
                                    }
                                )
                                Text("${peer.displayName} (@${peer.username})")
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val extras = if (extraChannelName.isNotBlank()) {
                        listOf(ChannelCreateSpec(name = extraChannelName.trim(), kind = "server_text"))
                    } else {
                        emptyList()
                    }
                    onConfirm(
                        name,
                        description,
                        serverTag,
                        tagIcon,
                        vanitySlug,
                        iconUri,
                        bannerUri,
                        extras,
                        selectedMembers.toList()
                    )
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Sign & Save Server")
            }
        }
    }
}

@Composable
private fun CreateChannelDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, topic: String, kind: String) -> Unit,
) {
    var chName by remember { mutableStateOf("") }
    var chTopic by remember { mutableStateOf("") }
    var chKindIdx by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Channel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
                ) {
                    ToggleButton(
                        checked = chKindIdx == 0,
                        onCheckedChange = { chKindIdx = 0 },
                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                        modifier = Modifier.weight(1f)
                    ) { Text("# Text") }
                    ToggleButton(
                        checked = chKindIdx == 1,
                        onCheckedChange = { chKindIdx = 1 },
                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                        modifier = Modifier.weight(1f)
                    ) { Text("Voice") }
                }
                OutlinedTextField(
                    value = chName,
                    onValueChange = { chName = it },
                    label = { Text("Channel Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = chTopic,
                    onValueChange = { chTopic = it },
                    label = { Text("Topic (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val kind = if (chKindIdx == 1) "server_voice" else "server_text"
                    onCreate(chName, chTopic, kind)
                },
                enabled = chName.isNotBlank()
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun JoinByUrlDialog(
    onDismiss: () -> Unit,
    onJoin: (String) -> Unit,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join Server / Invite URL") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste a polskiewin.github.io/librecord/invite/... URL, librecord://invite/... link, or LCGRP1:/LC1: invite.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Invite URL or Code") },
                    maxLines = 4,
                    trailingIcon = {
                        IconButton(onClick = { input = readClipboardText(context).orEmpty() }) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onJoin(input) },
                enabled = input.isNotBlank()
            ) { Text("Preview & Join") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
