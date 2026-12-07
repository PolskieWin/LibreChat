package com.polskiewin.librechat

import com.polskiewin.librechat.model.AuthBootState
import com.polskiewin.librechat.model.CallStateSnapshot
import com.polskiewin.librechat.model.CoreEvent
import com.polskiewin.librechat.model.MessageRecord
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
        assertEquals("video/mp4", MediaIntentHelper.guessMimeFromName("clip.mp4"))
        assertEquals("audio/mpeg", MediaIntentHelper.guessMimeFromName("voice.mp3"))
        assertEquals("512 B", MediaIntentHelper.formatBytes(512))
        assertEquals("1.5 MB", MediaIntentHelper.formatBytes(1572864))
        assertEquals("2.00 MB/s", MediaIntentHelper.formatTransferSpeed(2.0 * 1024.0 * 1024.0))
        assertEquals("0.50 MB/s", MediaIntentHelper.formatTransferSpeed(512.0 * 1024.0))
        assertEquals("50 KB/s", MediaIntentHelper.formatTransferSpeed(50.0 * 1024.0))
    }
}
