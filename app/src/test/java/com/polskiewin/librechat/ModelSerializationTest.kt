package com.polskiewin.librechat

import com.polskiewin.librechat.model.AuthBootState
import com.polskiewin.librechat.model.CallStateSnapshot
import com.polskiewin.librechat.model.CoreEvent
import com.polskiewin.librechat.model.DeepLinkInvitePreview
import com.polskiewin.librechat.model.LocalProfile
import com.polskiewin.librechat.model.MessageRecord
import com.polskiewin.librechat.model.PeerRecord
import com.polskiewin.librechat.model.ServerRecord
import com.polskiewin.librechat.model.WrappedStats
import com.polskiewin.librechat.util.MediaIntentHelper
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSerializationTest {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Test
    fun decodesNativeCoreEventAndCallSnapshot() {
        val raw = """
            {
              "type": "call_state",
              "conversation_id": "dm:a:b",
              "call_state": {
                "active": true,
                "incoming_active": false,
                "local_node_id": "abcd",
                "call_id": "c-1",
                "conversation_id": "dm:a:b",
                "title": "Alice",
                "muted": true,
                "deafened": false,
                "screen_sharing": true,
                "remote_screen_active": false,
                "participants": [
                  {
                    "node_id": "abcd",
                    "display_name": "Alice",
                    "muted": true,
                    "deafened": false,
                    "screen_sharing": true,
                    "speaking": false
                  }
                ],
                "started_at_ms": 1700000000000,
                "mic_level": 0.0,
                "state_seq": 7
              }
            }
        """.trimIndent()

        val ev = json.decodeFromString<CoreEvent>(raw)
        assertEquals("call_state", ev.type)
        val snap: CallStateSnapshot = ev.callState!!
        assertTrue(snap.active)
        assertEquals(false, snap.incomingActive)
        assertEquals("abcd", snap.localNodeId)
        assertTrue(snap.muted)
        assertTrue(snap.screenSharing)
        assertEquals(7L, snap.stateSeq)
        assertEquals(1, snap.participants.size)
    }

    @Test
    fun decodesBootAndMessageDefaults() {
        val boot = json.decodeFromString<AuthBootState>("""{"has_identity":false}""")
        assertEquals(false, boot.hasIdentity)
        assertTrue(boot.hideIp)
        val bootNoHide = json.decodeFromString<AuthBootState>("""{"has_identity":true,"hide_ip":false}""")
        assertEquals(false, bootNoHide.hideIp)

        val msg = json.decodeFromString<MessageRecord>(
            """{"id":"m1","conversation_id":"dm:1:2","sender_node_id":"1","sender_name":"Bob","body":"hi"}"""
        )
        assertEquals("text", msg.kind)
        assertEquals(emptyList<Any>(), msg.reactions)

        val peerDefault = json.decodeFromString<com.polskiewin.librechat.model.PeerRecord>(
            """{"node_id":"n1","x25519_pub":"x1","username":"bob","display_name":"Bob"}"""
        )
        assertEquals("none", peerDefault.friendStatus)
        val peerFriend = json.decodeFromString<com.polskiewin.librechat.model.PeerRecord>(
            """{"node_id":"n1","x25519_pub":"x1","username":"bob","display_name":"Bob","friend_status":"friends"}"""
        )
        assertEquals("friends", peerFriend.friendStatus)
    }

    @Test
    fun resolvesMediaMimeAndSizeFormatting() {
        assertEquals("application/vnd.android.package-archive", MediaIntentHelper.guessMimeFromName("app-release.apk"))
        assertEquals("application/pdf", MediaIntentHelper.guessMimeFromName("whitepaper.pdf"))
        assertEquals("image/webp", MediaIntentHelper.guessMimeFromName("banner.webp"))
        assertEquals("video/mp4", MediaIntentHelper.guessMimeFromName("clip.mp4"))
        assertEquals("audio/mpeg", MediaIntentHelper.guessMimeFromName("voice.mp3"))
        assertEquals("512 B", MediaIntentHelper.formatBytes(512))
        assertEquals("1.5 MB", MediaIntentHelper.formatBytes(1572864))
        assertEquals("2.00 MB/s", MediaIntentHelper.formatTransferSpeed(2.0 * 1024.0 * 1024.0))
        assertEquals("0.50 MB/s", MediaIntentHelper.formatTransferSpeed(512.0 * 1024.0))
        assertEquals("50 KB/s", MediaIntentHelper.formatTransferSpeed(50.0 * 1024.0))
    }

    @Test
    fun decodesProfileServerWrappedAndDeepLinkModels() {
        val profile = json.decodeFromString<LocalProfile>(
            """
            {
              "node_id": "n_self",
              "x25519_pub": "x_self",
              "member_number": 7,
              "username": "dash",
              "display_name": "Dash",
              "accent_color": "#00FFA3",
              "platform": "Mobile",
              "active_game": "Geometry Dash",
              "badges": ["sword", "controller", "milestone_1k"],
              "show_hours_badge": true,
              "active_hours_tenths": 125,
              "game_playtime_tag": "GD 420h",
              "active_server_id": "srv_1",
              "server_tag": "DASH",
              "server_tag_icon": "gamepad",
              "banner_path": "/tmp/banner.webp"
            }
            """.trimIndent()
        )
        assertEquals("#00FFA3", profile.accentColor)
        assertEquals("Mobile", profile.platform)
        assertEquals("Geometry Dash", profile.activeGame)
        assertEquals(listOf("sword", "controller", "milestone_1k"), profile.badges)
        assertTrue(profile.showHoursBadge)
        assertEquals(125L, profile.activeHoursTenths)
        assertEquals("DASH", profile.serverTag)
        assertEquals("gamepad", profile.serverTagIcon)

        val peer = json.decodeFromString<PeerRecord>(
            """{"node_id":"n1","x25519_pub":"x1","username":"bob","display_name":"Bob","platform":"Desktop","active_game":"Celeste","server_tag":"LIBR","server_tag_icon":"sword"}"""
        )
        assertEquals("Desktop", peer.platform)
        assertEquals("Celeste", peer.activeGame)
        assertEquals("LIBR", peer.serverTag)
        assertEquals("sword", peer.serverTagIcon)

        val server = json.decodeFromString<ServerRecord>(
            """
            {
              "id": "srv_1",
              "name": "LibreCord Hub",
              "owner_node_id": "n_self",
              "server_tag": "LIBR",
              "tag_icon": "sword",
              "vanity_slug": "librecord",
              "member_count": 2,
              "my_role": "owner",
              "channels": [
                {"id": "srvch:srv_1:general", "server_id": "srv_1", "name": "general", "kind": "server_text", "position": 0},
                {"id": "srvch:srv_1:voice", "server_id": "srv_1", "name": "voice", "kind": "server_voice", "position": 1}
              ],
              "members": [
                {"server_id": "srv_1", "node_id": "n_self", "username": "dash", "display_name": "Dash", "role": "owner", "platform": "Mobile"}
              ]
            }
            """.trimIndent()
        )
        assertEquals("LIBR", server.serverTag)
        assertEquals("owner", server.myRole)
        assertEquals(2, server.channels.size)
        assertEquals(1, server.members.size)

        val wrapped = json.decodeFromString<WrappedStats>(
            """
            {
              "total_messages_sent": 420,
              "total_messages_received": 512,
              "top_friend_node_id": "n1",
              "top_friend_name": "Bob",
              "top_friend_message_count": 300,
              "longest_call_seconds": 3720,
              "most_used_emoji": "🔥",
              "most_used_emoji_count": 48,
              "total_bytes_shared": 10485760,
              "earned_badges": ["sword", "milestone_100"]
            }
            """.trimIndent()
        )
        assertEquals(420L, wrapped.totalMessagesSent)
        assertEquals("Bob", wrapped.topFriendName)
        assertEquals(3720L, wrapped.longestCallSeconds)
        assertEquals("🔥", wrapped.mostUsedEmoji)
        assertEquals(10485760L, wrapped.totalBytesShared)

        val invite = json.decodeFromString<DeepLinkInvitePreview>(
            """{"kind":"server","node_id":"n_self","server_id":"srv_1","title":"LibreCord Hub","server_tag":"LIBR","tag_icon":"sword","vanity_slug":"librecord"}"""
        )
        assertEquals("server", invite.kind)
        assertEquals("srv_1", invite.serverId)
        assertEquals("LIBR", invite.serverTag)
        assertEquals("librecord", invite.vanitySlug)
    }
}
