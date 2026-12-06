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
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polskiewin.librechat.model.ConversationSummary
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.ui.LibreChatUiState
import com.polskiewin.librechat.ui.components.AddPeerOrGroupSheet
import com.polskiewin.librechat.ui.components.ExpressivePeerAvatar
import com.polskiewin.librechat.ui.components.presenceStatusColor
import com.polskiewin.librechat.ui.components.presenceStatusLabel
import com.polskiewin.librechat.ui.theme.LibreChatPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    ui: LibreChatUiState,
    onOpenConversation: (String) -> Unit,
    onOpenDmWithPeer: (String) -> Unit,
    onConnectTicket: (String) -> Unit,
    onCreateGroup: (String, String, List<String>) -> Unit,
    onJoinGroup: (String) -> Unit,
    onUpdateProfile: (String, String, String, Uri?, Uri?) -> Unit,
    onSavePresence: (String, String) -> Unit,
    onToggleBlockPeer: (peerNodeId: String, block: Boolean) -> Unit,
    onExportBackup: (String) -> Unit,
    onClearExportedBackup: () -> Unit,
    onOpenCallStage: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var currentTab by remember { mutableIntStateOf(0) } // 0 = Chats, 1 = Peers, 2 = Profile
    var searchQuery by remember { mutableStateOf("") }
    var showMeshSheet by remember { mutableStateOf(false) }
    var showSplitMenu by remember { mutableStateOf(false) }
    var inspectedPeer by remember { mutableStateOf<PeerRecord?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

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
                            1 -> "Peer Mesh"
                            else -> "Sovereign Profile"
                        },
                        style = MaterialTheme.typography.headlineMediumEmphasized
                    )
                },
                subtitle = {
                    val onlineCount = ui.peers.count { it.isOnline }
                    Text(
                        text = when (currentTab) {
                            0 -> "${ui.conversations.size} encrypted threads"
                            1 -> "$onlineCount online · ${ui.peers.size} known peers"
                            else -> "@${ui.localProfile?.username ?: "sovereign"}"
                        }
                    )
                },
                actions = {
                    if (currentTab != 2) {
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
                    icon = { Icon(Icons.Rounded.People, contentDescription = "Peers") },
                    label = { Text("Peers") }
                )
                ShortNavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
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

            if (currentTab == 2) {
                val prof = ui.localProfile
                if (prof != null) {
                    ProfileScreen(
                        profile = prof,
                        endpointTicket = ui.endpointTicket,
                        exportedBackup = ui.exportedBackup,
                        onSaveProfile = onUpdateProfile,
                        onSavePresence = onSavePresence,
                        onExportBackup = onExportBackup,
                        onClearExportedBackup = onClearExportedBackup
                    )
                }
            } else {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(if (currentTab == 0) "Search conversations..." else "Search peers...")
                    },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )

                if (currentTab == 0) {
                    val filteredConvs = remember(ui.conversations, searchQuery) {
                        if (searchQuery.isBlank()) ui.conversations
                        else ui.conversations.filter {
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
                                    onClick = { onOpenConversation(conv.id) }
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
                    if (filteredPeers.isEmpty()) {
                        EmptyMeshState(
                            title = "No Peers Connected",
                            body = "Share your Ed25519/iroh QR ticket or paste a peer's LC1:... ticket to hole-punch a direct P2P QUIC channel.",
                            actionLabel = "Pair First Peer",
                            onAction = { showMeshSheet = true }
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(filteredPeers, key = { it.nodeId }) { peer ->
                                PeerExpressiveCard(
                                    peer = peer,
                                    onClick = { inspectedPeer = peer },
                                    onChatClick = { onOpenDmWithPeer(peer.nodeId) }
                                )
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

    val targetPeer = inspectedPeer
    if (targetPeer != null) {
        PeerProfileSheet(
            peer = targetPeer,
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
) {
    val timeText = remember(conv.lastMessageAtMs) {
        if (conv.lastMessageAtMs <= 0L) ""
        else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(conv.lastMessageAtMs))
    }

    Card(
        onClick = onClick,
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
                    Text(
                        text = conv.title,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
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
private fun PeerExpressiveCard(
    peer: PeerRecord,
    onClick: () -> Unit,
    onChatClick: () -> Unit,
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
                Text(peer.displayName, style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    text = "@${peer.username} · ID #${peer.memberNumber}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                val statusSub = buildString {
                    append(if (peer.isBlocked) "Blocked" else presenceStatusLabel(peer.presenceStatus))
                    if (!peer.isBlocked && peer.customStatus.isNotBlank()) append(" · ${peer.customStatus}")
                }
                Text(
                    text = statusSub,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (peer.isBlocked) LibreChatPalette.LiveCrimson else presenceStatusColor(peer.presenceStatus),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
