package com.polskiewin.librechat.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polskiewin.librechat.model.ChannelCreateSpec
import com.polskiewin.librechat.model.ConversationSummary
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.model.ServerChannelRecord
import com.polskiewin.librechat.ui.LibreChatUiState
import com.polskiewin.librechat.ui.components.AddPeerOrGroupSheet
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.components.PlatformIndicatorIcon
import com.polskiewin.librechat.ui.components.ServerTagPill
import com.polskiewin.librechat.ui.components.formatPresenceLine
import com.polskiewin.librechat.ui.components.presenceStatusColor
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import com.polskiewin.librechat.ui.theme.LocalLibreThemeSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    ui: LibreChatUiState,
    onOpenConversation: (String) -> Unit,
    onOpenDmWithPeer: (String) -> Unit,
    onConnectTicket: (String, Boolean) -> Unit,
    onSendFriendRequest: (String) -> Unit,
    onRespondFriendRequest: (String, Boolean) -> Unit,
    onRemoveFriend: (String) -> Unit,
    onCreateGroup: (String, String, List<String>) -> Unit,
    onJoinGroup: (String) -> Unit,
    onSelectServer: (String?) -> Unit,
    onOpenServerChannel: (ServerChannelRecord) -> Unit,
    onCreateServer: (String, String, String, String, String, Uri?, Uri?, List<ChannelCreateSpec>, List<String>) -> Unit,
    onUpdateServer: (String, String, String, String, String, String, Uri?, Uri?) -> Unit,
    onCreateServerChannel: (String, String, String, String) -> Unit,
    onSetServerMemberRole: (String, String, String) -> Unit,
    onSyncServer: (String) -> Unit,
    onEquipServerTag: (String) -> Unit,
    onJoinInviteUrl: (String) -> Unit,
    onUpdateProfile: (String, String, String, String, List<String>, Boolean, String, String, Uri?, Uri?) -> Unit,
    onSavePresence: (String, String, String) -> Unit,
    onToggleAutoGamePresence: (Boolean) -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenWrapped: () -> Unit,
    onToggleBlockPeer: (peerNodeId: String, block: Boolean) -> Unit,
    onExportBackup: (String) -> Unit,
    onClearExportedBackup: () -> Unit,
    onOpenCallStage: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var currentTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Chats, 1 = Servers, 2 = Friends, 3 = Profile
    var searchQuery by remember { mutableStateOf("") }
    var showMeshSheet by remember { mutableStateOf(false) }
    var showSplitMenu by remember { mutableStateOf(false) }
    var inspectedPeer by remember { mutableStateOf<PeerRecord?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pendingFriendCount = remember(ui.peers) {
        ui.peers.count { it.friendStatus == "incoming_pending" && !it.isBlocked }
    }
    val dmAndGroupConvs = remember(ui.conversations) {
        ui.conversations.filter { it.serverId.isBlank() }
    }
    val serverUnreadCount = remember(ui.servers) {
        ui.servers.sumOf { srv -> srv.channels.sumOf { it.unreadCount } }
    }
    val reduceAnim = LocalLibreThemeSpec.current.reduceAnimations

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            MediumFlexibleTopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Text(
                        text = when (currentTab) {
                            0 -> "LibreChat"
                            1 -> "P2P Servers"
                            2 -> "Friends & Mesh"
                            else -> "Sovereign Profile"
                        },
                        style = MaterialTheme.typography.headlineMediumEmphasized
                    )
                },
                subtitle = {
                    val onlineCount = ui.peers.count { it.isOnline }
                    val friendsCount = ui.peers.count { it.friendStatus == "friends" && !it.isBlocked }
                    Text(
                        text = when (currentTab) {
                            0 -> "${dmAndGroupConvs.size} encrypted thread" + if (dmAndGroupConvs.size == 1) "" else "s"
                            1 -> "${ui.servers.size} community server" + if (ui.servers.size == 1) "" else "s" + " · zero paywall"
                            2 -> "$friendsCount friends · $onlineCount online"
                            else -> "@${ui.localProfile?.username ?: "sovereign"}"
                        }
                    )
                },
                actions = {
                    if (currentTab != 3) {
                        Box(modifier = Modifier.padding(end = 8.dp)) {
                            SplitButtonLayout(
                                leadingButton = {
                                    SplitButtonDefaults.LeadingButton(
                                        onClick = { showMeshSheet = true }
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Pair")
                                    }
                                },
                                trailingButton = {
                                    SplitButtonDefaults.TrailingButton(
                                        checked = showSplitMenu,
                                        onCheckedChange = { showSplitMenu = it }
                                    ) {
                                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "More")
                                    }
                                }
                            )
                            DropdownMenu(
                                expanded = showSplitMenu,
                                onDismissRequest = { showSplitMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Share / Scan QR Ticket") },
                                    leadingIcon = { Icon(Icons.Rounded.QrCode2, contentDescription = null) },
                                    onClick = {
                                        showSplitMenu = false
                                        showMeshSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Create Encrypted Group") },
                                    leadingIcon = { Icon(Icons.Rounded.GroupAdd, contentDescription = null) },
                                    onClick = {
                                        showSplitMenu = false
                                        showMeshSheet = true
                                    }
                                )
                            }
                        }
                    }
                    FilledTonalIconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                    }
                }
            )
        },
        bottomBar = {
            ShortNavigationBar {
                ShortNavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Rounded.Forum, contentDescription = "Chats") },
                    label = { Text("Chats") }
                )
                ShortNavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (serverUnreadCount > 0) {
                                    Badge { Text(serverUnreadCount.toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.Dns, contentDescription = "Servers")
                        }
                    },
                    label = { Text("Servers") }
                )
                ShortNavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (pendingFriendCount > 0) {
                                    Badge { Text(pendingFriendCount.toString()) }
                                }
                            }
                        ) {
                            Icon(Icons.Rounded.People, contentDescription = "Friends")
                        }
                    },
                    label = { Text("Friends") }
                )
                ShortNavigationBarItem(
                    selected = currentTab == 3,
                    onClick = { currentTab = 3 },
                    icon = { Icon(Icons.Rounded.Person, contentDescription = "Profile") },
                    label = { Text("Profile") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = ui.callState.active) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(MaterialTheme.shapes.large)
                        .clickable(onClick = onOpenCallStage)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Call,
                            contentDescription = null,
                            tint = LibreChatPalette.OnlineMint
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Active Voice Call · ${ui.callState.title}",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "Tap to return to call & screen share controls",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            if (currentTab == 3) {
                val prof = ui.localProfile
                if (prof != null) {
                    ProfileScreen(
                        profile = prof,
                        servers = ui.servers,
                        endpointTicket = ui.endpointTicket,
                        myInviteUrl = ui.myInviteUrl,
                        exportedBackup = ui.exportedBackup,
                        autoGamePresenceEnabled = ui.autoGamePresenceEnabled,
                        hasUsageStatsAccess = ui.hasUsageStatsAccess,
                        detectedGameName = ui.detectedGameName,
                        onSaveProfile = onUpdateProfile,
                        onSavePresence = onSavePresence,
                        onToggleAutoGamePresence = onToggleAutoGamePresence,
                        onOpenUsageAccessSettings = onOpenUsageAccessSettings,
                        onOpenWrapped = onOpenWrapped,
                        onExportBackup = onExportBackup,
                        onClearExportedBackup = onClearExportedBackup
                    )
                }
            } else if (currentTab == 1) {
                ServersTabContent(
                    servers = ui.servers,
                    peers = ui.peers,
                    localProfile = ui.localProfile,
                    selectedServerId = ui.activeServerId,
                    onSelectServer = onSelectServer,
                    onOpenChannel = onOpenServerChannel,
                    onCreateServer = onCreateServer,
                    onUpdateServer = onUpdateServer,
                    onCreateChannel = onCreateServerChannel,
                    onSetMemberRole = onSetServerMemberRole,
                    onSyncServer = onSyncServer,
                    onEquipServerTag = onEquipServerTag,
                    onJoinInviteUrl = onJoinInviteUrl,
                    onInspectPeer = { p -> inspectedPeer = p }
                )
            } else {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(if (currentTab == 0) "Search conversations..." else "Search friends & peers...")
                    },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )

                if (currentTab == 0) {
                    val filteredConvs = remember(dmAndGroupConvs, searchQuery) {
                        if (searchQuery.isBlank()) dmAndGroupConvs
                        else dmAndGroupConvs.filter {
                            it.title.contains(searchQuery, ignoreCase = true) ||
                                it.lastMessagePreview.contains(searchQuery, ignoreCase = true)
                        }
                    }
                    if (filteredConvs.isEmpty()) {
                        EmptyMeshState(
                            title = "No Encrypted Chats Yet",
                            body = "Tap Pair above to exchange QUIC endpoint tickets via QR or clipboard, or create an encrypted multi-peer group.",
                            actionLabel = "Pair Peer or Create Group",
                            onAction = { showMeshSheet = true }
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(filteredConvs, key = { it.id }) { conv ->
                                val peer = ui.peers.find { it.nodeId == conv.peerNodeId }
                                val isTyping = ui.typingPeers[conv.id]?.isNotEmpty() == true
                                ConversationExpressiveCard(
                                    conv = conv,
                                    peer = peer,
                                    isTyping = isTyping,
                                    onClick = { onOpenConversation(conv.id) },
                                    modifier = if (reduceAnim) Modifier else Modifier.animateItem()
                                )
                            }
                        }
                    }
                } else {
                    val filteredPeers = remember(ui.peers, searchQuery) {
                        if (searchQuery.isBlank()) ui.peers
                        else ui.peers.filter {
                            it.displayName.contains(searchQuery, ignoreCase = true) ||
                                it.username.contains(searchQuery, ignoreCase = true)
                        }
                    }
                    val incomingRequests = remember(filteredPeers) {
                        filteredPeers.filter { it.friendStatus == "incoming_pending" && !it.isBlocked }
                    }
                    val friends = remember(filteredPeers) {
                        filteredPeers.filter { it.friendStatus == "friends" && !it.isBlocked }
                    }
                    val otherPeers = remember(filteredPeers) {
                        filteredPeers.filter {
                            it.friendStatus != "incoming_pending" &&
                                (it.friendStatus != "friends" || it.isBlocked)
                        }
                    }

                    if (filteredPeers.isEmpty()) {
                        EmptyMeshState(
                            title = "No Friends or Peers Yet",
                            body = "Share your Ed25519/iroh QR ticket or paste a peer's LC1:... ticket to pair and send a sovereign friend request.",
                            actionLabel = "Add Friend or Pair Peer",
                            onAction = { showMeshSheet = true }
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (incomingRequests.isNotEmpty()) {
                                item(key = "hdr_incoming") {
                                    Text(
                                        text = "Friend Requests (${incomingRequests.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = LibreChatPalette.OnlineMint,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                                    )
                                }
                                items(incomingRequests, key = { "req_${it.nodeId}" }) { peer ->
                                    FriendRequestCard(
                                        peer = peer,
                                        onAccept = { onRespondFriendRequest(peer.nodeId, true) },
                                        onDecline = { onRespondFriendRequest(peer.nodeId, false) },
                                        onClick = { inspectedPeer = peer }
                                    )
                                }
                            }

                            if (friends.isNotEmpty()) {
                                item(key = "hdr_friends") {
                                    Text(
                                        text = "Friends (${friends.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                }
                                items(friends, key = { "fr_${it.nodeId}" }) { peer ->
                                    PeerExpressiveCard(
                                        peer = peer,
                                        onClick = { inspectedPeer = peer },
                                        onChatClick = { onOpenDmWithPeer(peer.nodeId) },
                                        onAddFriendClick = { onSendFriendRequest(peer.nodeId) }
                                    )
                                }
                            }

                            if (otherPeers.isNotEmpty()) {
                                item(key = "hdr_other") {
                                    Text(
                                        text = "Known Peers & Sent Requests (${otherPeers.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                }
                                items(otherPeers, key = { "peer_${it.nodeId}" }) { peer ->
                                    PeerExpressiveCard(
                                        peer = peer,
                                        onClick = { inspectedPeer = peer },
                                        onChatClick = { onOpenDmWithPeer(peer.nodeId) },
                                        onAddFriendClick = { onSendFriendRequest(peer.nodeId) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMeshSheet) {
        AddPeerOrGroupSheet(
            myTicket = ui.endpointTicket,
            peers = ui.peers,
            onDismiss = { showMeshSheet = false },
            onConnectTicket = onConnectTicket,
            onCreateGroup = onCreateGroup,
            onJoinGroup = onJoinGroup
        )
    }

    val targetPeer = inspectedPeer?.let { current ->
        ui.peers.find { it.nodeId == current.nodeId } ?: current
    }
    if (targetPeer != null) {
        PeerProfileSheet(
            peer = targetPeer,
            onSendFriendRequest = { onSendFriendRequest(targetPeer.nodeId) },
            onRespondFriendRequest = { accept -> onRespondFriendRequest(targetPeer.nodeId, accept) },
            onRemoveFriend = { onRemoveFriend(targetPeer.nodeId) },
            onStartDm = { onOpenDmWithPeer(targetPeer.nodeId) },
            onToggleBlock = { block -> onToggleBlockPeer(targetPeer.nodeId, block) },
            onDismiss = { inspectedPeer = null }
        )
    }
}

@Composable
private fun ConversationExpressiveCard(
    conv: ConversationSummary,
    peer: PeerRecord?,
    isTyping: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val timeText = remember(conv.lastMessageAtMs) {
        if (conv.lastMessageAtMs <= 0L) ""
        else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(conv.lastMessageAtMs))
    }

    Card(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (conv.kind == "group") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Group,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            } else {
                ExpressivePeerAvatar(
                    seed = conv.peerNodeId.ifBlank { conv.id },
                    displayName = conv.title,
                    avatarPath = peer?.avatarPath.orEmpty(),
                    size = 48.dp,
                    presenceStatus = peer?.presenceStatus ?: "offline"
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = conv.title,
                            style = MaterialTheme.typography.titleMediumEmphasized,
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
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            isTyping -> "typing..."
                            conv.lastMessagePreview.isNotBlank() -> conv.lastMessagePreview
                            else -> conv.topic.ifBlank { "End-to-end encrypted" }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isTyping) LibreChatPalette.OnlineMint else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (conv.unreadCount > 0) {
                        Badge { Text(conv.unreadCount.toString()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendRequestCard(
    peer: PeerRecord,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ExpressivePeerAvatar(
                    seed = peer.nodeId,
                    displayName = peer.displayName,
                    avatarPath = peer.avatarPath,
                    size = 44.dp,
                    presenceStatus = peer.presenceStatus
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(peer.displayName, style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        text = "@${peer.username} wants to be friends",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onAccept,
                    colors = ButtonDefaults.buttonColors(containerColor = LibreChatPalette.OnlineMint),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF032117), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Accept", color = Color(0xFF032117), maxLines = 1)
                }
                OutlinedButton(
                    onClick = onDecline,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Decline", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun PeerExpressiveCard(
    peer: PeerRecord,
    onClick: () -> Unit,
    onChatClick: () -> Unit,
    onAddFriendClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ExpressivePeerAvatar(
                seed = peer.nodeId,
                displayName = peer.displayName,
                avatarPath = peer.avatarPath,
                size = 48.dp,
                presenceStatus = peer.presenceStatus
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = peer.displayName,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    ServerTagPill(
                        tag = peer.serverTag,
                        icon = peer.serverTagIcon,
                        accentColorHex = peer.accentColor
                    )
                    if (peer.isOnline) {
                        PlatformIndicatorIcon(platform = peer.platform)
                    }
                    if (peer.friendStatus == "outgoing_pending") {
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "Pending",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "@${peer.username} · ID #${peer.memberNumber}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                val statusSub = if (peer.isBlocked) {
                    "Blocked"
                } else {
                    formatPresenceLine(
                        presenceStatus = peer.presenceStatus,
                        customStatus = peer.customStatus,
                        activeGame = peer.activeGame,
                        platform = peer.platform
                    )
                }
                Text(
                    text = statusSub,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (peer.isBlocked) LibreChatPalette.LiveCrimson else presenceStatusColor(peer.presenceStatus),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!peer.isBlocked && peer.friendStatus == "none") {
                FilledTonalIconButton(onClick = onAddFriendClick) {
                    Icon(Icons.Rounded.PersonAdd, contentDescription = "Add Friend")
                }
            }
            FilledTonalButton(onClick = onChatClick) {
                Icon(Icons.Rounded.ChatBubble, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("DM")
            }
        }
    }
}

@Composable
private fun EmptyMeshState(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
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
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(onClick = onAction) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(actionLabel)
                }
            }
        }
    }
}
