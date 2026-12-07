pub mod crypto;
pub mod engine;
pub mod error;
pub mod network;
pub mod storage;
pub mod transfer;
pub mod voice;
pub mod wire;

#[cfg(test)]
mod tests {
    use std::io::Write;
    use tempfile::tempdir;

    use crate::crypto::{
        now_ms, verify_delete_message, verify_presence_heartbeat, verify_profile_packet,
        SovereignIdentity,
    };
    use crate::storage::{LocalProfile, PeerRecord, Storage};
    use crate::transfer::{
        apply_incoming_chunk, init_or_resume_incoming_transfer, mark_outgoing_chunk_served,
        missing_chunk_indices, prepare_outgoing_file, serve_chunk_request, DEFAULT_CHUNK_SIZE,
    };
    use crate::wire::{
        decode_datagram, decode_wire_frame, encode_datagram, encode_wire_frame,
        EphemeralDatagram, FileChunkRequest, SignedProfilePacket, WireFrame,
    };

    #[test]
    fn phase1_identity_backup_and_profile_signing_roundtrip() {
        let alice = SovereignIdentity::generate().unwrap();
        let phrase = alice.to_recovery_phrase().unwrap();
        assert_eq!(phrase.split_whitespace().count(), 24);

        let restored = SovereignIdentity::from_recovery_phrase(&phrase).unwrap();
        assert_eq!(alice.ed25519_public(), restored.ed25519_public());
        assert_eq!(alice.x25519_public(), restored.x25519_public());

        let armored = alice.export_armored_backup("hunter42!").unwrap();
        let imported = SovereignIdentity::import_armored_backup(&armored, "hunter42!").unwrap();
        assert_eq!(alice.node_id_hex(), imported.node_id_hex());
        assert!(SovereignIdentity::import_armored_backup(&armored, "wrong-pin").is_err());

        let signed = alice.sign_profile(SignedProfilePacket {
            node_id: [0; 32],
            x25519_pub: [0; 32],
            member_number: 1,
            username: "alice".into(),
            display_name: "Alice".into(),
            pronouns: "she/her".into(),
            bio: "Sovereign P2P builder".into(),
            presence_status: "online".into(),
            custom_status: "Coding Rust".into(),
            joined_at_ms: 1700000000000,
            updated_at_ms: 1700000000001,
            avatar_blake3: String::new(),
            avatar_bytes: vec![],
            banner_blake3: String::new(),
            banner_bytes: vec![],
            signature: [0; 64],
        });
        verify_profile_packet(&signed).unwrap();

        let encoded = encode_wire_frame(&WireFrame::ProfilePacket(signed.clone())).unwrap();
        let decoded = decode_wire_frame(&encoded).unwrap();
        assert_eq!(decoded, WireFrame::ProfilePacket(signed));
    }

    #[test]
    fn phase2_e2ee_pairwise_and_sqlite_storage() {
        let alice = SovereignIdentity::generate().unwrap();
        let bob = SovereignIdentity::generate().unwrap();

        let env = alice
            .seal_pairwise_message(
                &bob.x25519_public(),
                "msg-1".into(),
                "conv-1".into(),
                "dm".into(),
                None,
                "text".into(),
                b"Hello Bob over E2EE QUIC!",
                None,
                now_ms(),
            )
            .unwrap();

        let decrypted = bob.open_pairwise_message(&env).unwrap();
        assert_eq!(decrypted, b"Hello Bob over E2EE QUIC!");

        let storage = Storage::open_in_memory().unwrap();
        let n1 = storage.allocate_next_member_number().unwrap();
        assert_eq!(n1, 1);

        let prof = LocalProfile {
            node_id: alice.node_id_hex(),
            x25519_pub: hex::encode(alice.x25519_public()),
            member_number: n1,
            username: "alice".into(),
            display_name: "Alice".into(),
            pronouns: "they/them".into(),
            bio: "Zero telemetry".into(),
            presence_status: "online".into(),
            custom_status: "In Mesh".into(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: 12345,
            updated_at_ms: 12345,
        };
        let blob = alice.encrypt_seed_with_passphrase("pin1234").unwrap();
        storage.save_identity(&prof, &blob).unwrap();
        assert!(storage.has_identity().unwrap());

        let conv_id = storage
            .ensure_dm_conversation(&alice.node_id_hex(), &bob.node_id_hex(), "Bob", 100)
            .unwrap();
        storage
            .insert_message(
                "m1",
                &conv_id,
                &alice.node_id_hex(),
                None,
                "First encrypted msg",
                "text",
                None,
                "sent",
                101,
                false,
            )
            .unwrap();
        assert!(storage
            .toggle_reaction("m1", &bob.node_id_hex(), "🔥", 102)
            .unwrap());
        let msgs = storage
            .list_messages(&conv_id, &bob.node_id_hex(), 20)
            .unwrap();
        assert_eq!(msgs.len(), 1);
        assert_eq!(msgs[0].reactions[0].emoji, "🔥");
        assert!(msgs[0].reactions[0].reacted_by_me);

        let dg = EphemeralDatagram::Typing {
            conversation_id: conv_id,
            sender_node_id: alice.ed25519_public(),
            is_typing: true,
            sent_at_ms: 999,
        };
        let dg_bytes = encode_datagram(&dg).unwrap();
        assert_eq!(decode_datagram(&dg_bytes).unwrap(), dg);
    }

    #[test]
    fn phase3_resumable_blake3_chunked_file_transfer() {
        let dir = tempdir().unwrap();
        let src_path = dir.path().join("payload.bin");
        let payload_len = (DEFAULT_CHUNK_SIZE as usize) * 2 + 1337;
        let payload: Vec<u8> = (0..payload_len).map(|i| (i % 251) as u8).collect();
        std::fs::File::create(&src_path)
            .unwrap()
            .write_all(&payload)
            .unwrap();

        let sender_db = Storage::open_in_memory().unwrap();
        let recv_db = Storage::open_in_memory().unwrap();
        sender_db
            .create_group_conversation("grp:test", "Files", "", "me", "", &["me".into()], 1)
            .unwrap();
        recv_db
            .create_group_conversation("grp:test", "Files", "", "me", "", &["me".into()], 1)
            .unwrap();

        let out_ft = prepare_outgoing_file(
            &sender_db,
            "tr-1",
            "grp:test",
            "m-file",
            src_path.to_str().unwrap(),
            "payload.bin",
            "application/octet-stream",
        )
        .unwrap();
        assert_eq!(out_ft.total_chunks, 3);
        assert_eq!(out_ft.bytes_transferred, 0);

        let recv_ft = init_or_resume_incoming_transfer(
            &recv_db,
            &out_ft.id,
            "grp:test",
            "m-file",
            &out_ft.file_name,
            &out_ft.mime_type,
            out_ft.total_bytes,
            out_ft.chunk_size,
            &out_ft.blake3_hash,
            dir.path(),
        )
        .unwrap();

        let chunk2 = serve_chunk_request(
            &sender_db,
            &FileChunkRequest {
                transfer_id: out_ft.id.clone(),
                conversation_id: "grp:test".into(),
                message_id: "m-file".into(),
                blake3_root: out_ft.blake3_hash.clone(),
                chunk_index: 2,
            },
        )
        .unwrap();
        let sent_prog = mark_outgoing_chunk_served(&sender_db, &out_ft.id, chunk2.data.len())
            .unwrap()
            .unwrap();
        assert_eq!(sent_prog.bytes_transferred, 1337);

        let mid = apply_incoming_chunk(&recv_db, &chunk2).unwrap();
        assert_eq!(mid.status, "downloading");
        assert_eq!(missing_chunk_indices(&mid, 10), vec![0, 1]);

        for idx in [0u32, 1u32] {
            let resp = serve_chunk_request(
                &sender_db,
                &FileChunkRequest {
                    transfer_id: out_ft.id.clone(),
                    conversation_id: "grp:test".into(),
                    message_id: "m-file".into(),
                    blake3_root: out_ft.blake3_hash.clone(),
                    chunk_index: idx,
                },
            )
            .unwrap();
            let done = apply_incoming_chunk(&recv_db, &resp).unwrap();
            if idx == 1 {
                assert_eq!(done.status, "completed");
                let saved = std::fs::read(&done.local_path).unwrap();
                assert_eq!(saved, payload);
            }
        }
        let _ = recv_ft;
    }

    #[test]
    fn librecord2_delete_ownership_presence_blocking_and_member_ids() {
        let dir = tempdir().unwrap();
        let cached_file = dir.path().join("attached.pdf");
        std::fs::write(&cached_file, b"PDFDATA").unwrap();

        let alice = SovereignIdentity::generate().unwrap();
        let bob = SovereignIdentity::generate().unwrap();
        let db = Storage::open_in_memory().unwrap();

        // Sequential Profile IDs: #1 local account, #2 Bob
        let my_num = db.allocate_next_member_number().unwrap();
        assert_eq!(my_num, 1);
        db.upsert_peer(&PeerRecord {
            node_id: bob.node_id_hex(),
            x25519_pub: hex::encode(bob.x25519_public()),
            member_number: 0,
            username: "bob".into(),
            display_name: "Bob".into(),
            pronouns: String::new(),
            bio: String::new(),
            presence_status: "online".into(),
            custom_status: "Playing GD".into(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: 100,
            last_seen_ms: 100,
            relay_url: String::new(),
            is_online: true,
            is_blocked: false,
            friend_status: "none".to_string(),
        })
        .unwrap();
        let bob_stored = db.get_peer(&bob.node_id_hex()).unwrap().unwrap();
        assert_eq!(bob_stored.member_number, 2);

        // Signed presence heartbeat roundtrip
        let hb = alice.sign_presence_heartbeat("dnd".into(), "Playing GD".into(), 5555);
        if let EphemeralDatagram::PresenceHeartbeat {
            sender_node_id,
            status,
            custom_status,
            sent_at_ms,
            signature,
        } = &hb
        {
            verify_presence_heartbeat(sender_node_id, status, custom_status, *sent_at_ms, signature)
                .unwrap();
        } else {
            panic!("expected presence heartbeat");
        }

        // Signed message + attachment deletion ownership verification
        let conv_id = db
            .ensure_dm_conversation(&alice.node_id_hex(), &bob.node_id_hex(), "Bob", 100)
            .unwrap();
        let ft = prepare_outgoing_file(
            &db,
            "ft-del",
            &conv_id,
            "m-del",
            cached_file.to_str().unwrap(),
            "attached.pdf",
            "application/pdf",
        )
        .unwrap();
        db.insert_message(
            "m-del",
            &conv_id,
            &alice.node_id_hex(),
            None,
            "Sent file: attached.pdf",
            "file",
            Some(&ft.id),
            "sent",
            101,
            false,
        )
        .unwrap();

        let del_pkt = alice.sign_delete_message("m-del".into(), conv_id.clone(), true, 200);
        verify_delete_message(&del_pkt).unwrap();
        let (owner, _, _, _) = db.get_message_owner_info("m-del").unwrap().unwrap();
        assert_eq!(owner, alice.node_id_hex());
        assert_ne!(owner, bob.node_id_hex());

        let wiped_path = db.wipe_deleted_message("m-del", true, 200).unwrap().unwrap();
        std::fs::remove_file(&wiped_path).unwrap();
        assert!(!cached_file.exists());
        let msgs = db.list_messages(&conv_id, &alice.node_id_hex(), 10).unwrap();
        assert_eq!(msgs[0].kind, "deleted");
        assert_eq!(msgs[0].body, "Message deleted");

        // Peer blocking
        db.block_peer(&bob.node_id_hex(), "spam", 300).unwrap();
        assert!(db.is_peer_blocked(&bob.node_id_hex()).unwrap());
        let blocked_list = db.list_blocked_peers().unwrap();
        assert_eq!(blocked_list.len(), 1);
        db.unblock_peer(&bob.node_id_hex()).unwrap();
        assert!(!db.is_peer_blocked(&bob.node_id_hex()).unwrap());
    }

    #[test]
    fn engine_sign_up_and_unlock_starts_p2p_without_panic() {
        let dir = tempdir().unwrap();
        let cb: crate::network::EventCallback = std::sync::Arc::new(|_| {});
        let engine = crate::engine::LibreChatEngine::initialize(dir.path(), cb.clone()).unwrap();
        let boot0 = engine.get_boot_state().unwrap();
        assert!(!boot0.has_identity);

        let su = engine
            .sign_up("tester", "Tester", "123456", "they/them", "bio")
            .unwrap();
        assert!(su.endpoint_ticket.starts_with("LC1:"));
        engine.shutdown();

        let engine2 = crate::engine::LibreChatEngine::initialize(dir.path(), cb).unwrap();
        let boot1 = engine2.get_boot_state().unwrap();
        assert!(boot1.has_identity);
        let unlocked = engine2.login_unlock("123456").unwrap();
        assert!(unlocked.has_identity);
        assert!(unlocked.endpoint_ticket.starts_with("LC1:"));
        engine2.shutdown();
    }

    #[test]
    fn outbound_frames_queue_and_voice_screen_state_invariants() {
        let db = Storage::open_in_memory().unwrap();
        db.queue_outbound_frame("peer-1", "msg-1", "dm:me:peer-1", true, b"frame-blob", 100)
            .unwrap();
        let queued = db.list_outbound_frames_for_peer("peer-1").unwrap();
        assert_eq!(queued.len(), 1);
        assert_eq!(queued[0].1, "msg-1");
        assert!(queued[0].3);
        assert_eq!(db.list_outbound_frame_targets().unwrap(), vec!["peer-1".to_string()]);
        db.remove_outbound_frame(queued[0].0).unwrap();
        assert!(db.list_outbound_frames_for_peer("peer-1").unwrap().is_empty());

        // Outgoing unread status protection: opening conv marks delivered msgs read, keeps pending/sending intact.
        db.ensure_dm_conversation("me", "peer-1", "Peer", 10).unwrap();
        db.insert_message("m-out", "dm:me:peer-1", "me", None, "hi", "text", None, "sending", 20, false)
            .unwrap();
        db.mark_message_pending_if_sending("m-out").unwrap();
        db.insert_message("m-in", "dm:me:peer-1", "peer-1", None, "hey", "text", None, "delivered", 21, true)
            .unwrap();
        db.mark_conversation_read("dm:me:peer-1").unwrap();
        let msgs = db.list_messages("dm:me:peer-1", "me", 10).unwrap();
        assert_eq!(msgs[0].status, "pending");
        assert_eq!(msgs[1].status, "read");

        // VoiceEngine keeps remote_screen_active strictly for remote peers, protects mute/deaf
        // from stale VoiceOpus overrides, maintains monotonic state_seq, and encodes/decodes PCM.
        let voice = crate::voice::VoiceEngine::new();
        let st = voice
            .start_call("call-1".into(), "conv-1".into(), "Test".into(), "me".into(), "Me".into())
            .unwrap();
        assert!(st.active);
        let seq0 = st.state_seq;
        assert!(seq0 > 0);

        let st_local = voice.set_local_screen_sharing("me", true);
        assert!(st_local.screen_sharing);
        assert!(!st_local.remote_screen_active);
        assert!(st_local.state_seq > seq0);

        let (st_remote_sync, changed_sync) = voice.apply_remote_call_sync(
            "peer-1", "Peer", "call-1", "conv-1", true, true, true, true, 5000,
        );
        assert!(changed_sync);
        assert!(st_remote_sync.remote_screen_active);
        assert!(st_remote_sync.state_seq > st_local.state_seq);
        let remote_p = st_remote_sync.participants.iter().find(|p| p.node_id == "peer-1").unwrap();
        assert!(remote_p.muted && remote_p.deafened && remote_p.screen_sharing);

        // Older timestamp sync is ignored.
        let (_, changed_old) = voice.apply_remote_call_sync(
            "peer-1", "Peer", "call-1", "conv-1", true, false, false, false, 4000,
        );
        assert!(!changed_old);

        // VoiceOpus activity must never clobber authoritative muted/deafened/screen_sharing state.
        let (st_opus, _) = voice.apply_remote_voice_activity(
            "peer-1", "Peer", "call-1", "conv-1", false, false, true,
        );
        assert!(st_opus.remote_screen_active);
        let remote_after_opus = st_opus.participants.iter().find(|p| p.node_id == "peer-1").unwrap();
        assert!(remote_after_opus.muted);
        assert!(remote_after_opus.deafened);

        // Real Opus PCM push -> TX packet -> RX push -> playout pop roundtrip (440 Hz sine wave).
        let mut max_decoded_amp: u16 = 0;
        for frame_idx in 0..3 {
            let tone: Vec<i16> = (0..crate::voice::VOICE_FRAME_SAMPLES)
                .map(|i| {
                    let t = (frame_idx * crate::voice::VOICE_FRAME_SAMPLES + i) as f32 / 48_000.0;
                    ((2.0 * std::f32::consts::PI * 440.0 * t).sin() * 12_000.0) as i16
                })
                .collect();
            let rms = voice.push_local_pcm_and_encode(&tone);
            assert!(rms > 0.1);
            let (pkt, speaking) = voice.poll_tx_packet().unwrap();
            assert!(speaking);
            voice.push_remote_opus_frame(&pkt);
            let mut played = vec![0i16; crate::voice::VOICE_FRAME_SAMPLES];
            let popped = voice.pop_playout_pcm(&mut played);
            assert_eq!(popped, crate::voice::VOICE_FRAME_SAMPLES);
            if let Some(&pk) = played.iter().max_by_key(|s| s.unsigned_abs()) {
                max_decoded_amp = max_decoded_amp.max(pk.unsigned_abs());
            }
        }
        assert!(max_decoded_amp > 500, "expected audible Opus output, peak={max_decoded_amp}");

        // Mute suppresses TX, Deafen suppresses both TX and RX playout.
        let muted_st = voice.set_mute_deafen("me", true, false);
        assert!(muted_st.muted);
        assert_eq!(voice.push_local_pcm_and_encode(&vec![8000i16; crate::voice::VOICE_FRAME_SAMPLES]), 0.0);
        assert!(voice.poll_tx_packet().is_none());
        let deaf_st = voice.set_mute_deafen("me", true, true);
        assert!(deaf_st.muted && deaf_st.deafened);
        let mut silenced = vec![1234i16; crate::voice::VOICE_FRAME_SAMPLES];
        assert_eq!(voice.pop_playout_pcm(&mut silenced), 0);
        assert!(silenced.iter().all(|&s| s == 0));

        // WireFrame::CallStateSync & CallDatagramPing roundtrip
        let cs_wire = WireFrame::CallStateSync(crate::wire::CallStatePacket {
            call_id: "call-1".into(),
            conversation_id: "conv-1".into(),
            sender_node_id: [7u8; 32],
            in_call: true,
            muted: true,
            deafened: true,
            screen_sharing: false,
            updated_at_ms: 9999,
        });
        assert_eq!(decode_wire_frame(&encode_wire_frame(&cs_wire).unwrap()).unwrap(), cs_wire);

        // SignedFriendAction + friend_status storage transitions + aligned ScreenShare frame decode
        let bob = SovereignIdentity::generate().unwrap();
        let friend_pkt = bob.sign_friend_action(
            "bob".into(),
            "Bob".into(),
            [1u8; 32],
            "request".into(),
            123456,
        );
        crate::crypto::verify_friend_action(&friend_pkt).unwrap();
        let fa_bytes = encode_wire_frame(&WireFrame::FriendAction(friend_pkt.clone())).unwrap();
        assert_eq!(decode_wire_frame(&fa_bytes).unwrap(), WireFrame::FriendAction(friend_pkt));

        db.upsert_peer(&PeerRecord {
            node_id: "peer-1".into(),
            x25519_pub: "aa".repeat(32),
            member_number: 2,
            username: "peer1".into(),
            display_name: "Peer 1".into(),
            pronouns: String::new(),
            bio: String::new(),
            presence_status: "online".into(),
            custom_status: String::new(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: 10,
            last_seen_ms: 10,
            relay_url: String::new(),
            is_online: true,
            is_blocked: false,
            friend_status: "outgoing_pending".into(),
        })
        .unwrap();
        db.update_peer_friend_status("peer-1", "friends").unwrap();
        // Profile upsert with default 'none' must not clobber accepted 'friends' status.
        db.upsert_peer(&PeerRecord {
            node_id: "peer-1".into(),
            x25519_pub: "aa".repeat(32),
            member_number: 2,
            username: "peer1".into(),
            display_name: "Peer 1 Renamed".into(),
            pronouns: String::new(),
            bio: String::new(),
            presence_status: "online".into(),
            custom_status: String::new(),
            avatar_path: String::new(),
            banner_path: String::new(),
            joined_at_ms: 10,
            last_seen_ms: 20,
            relay_url: String::new(),
            is_online: true,
            is_blocked: false,
            friend_status: "none".into(),
        })
        .unwrap();
        assert_eq!(db.get_peer_friend_status("peer-1").unwrap(), "friends");

        let ss_bytes = encode_wire_frame(&WireFrame::ScreenFrame(crate::wire::ScreenSharePacket {
            call_id: "call-1".into(),
            conversation_id: "conv-1".into(),
            sender_node_id: [2u8; 32],
            seq: 1,
            width: 960,
            height: 2128,
            codec: "h264".into(),
            is_keyframe: true,
            timestamp_us: 1000,
            nal_bytes: vec![0, 0, 0, 1, 0x67, 0x42],
        }))
        .unwrap();
        assert!(matches!(decode_wire_frame(&ss_bytes).unwrap(), WireFrame::ScreenFrame(_)));

        voice.stop_call();
    }

    #[test]
    fn hide_ip_defaults_on_strips_ticket_ips_and_forwards_messages() {
        let dir = tempdir().unwrap();
        let cb: crate::network::EventCallback = std::sync::Arc::new(|_| {});
        let engine = crate::engine::LibreChatEngine::initialize(dir.path(), cb.clone()).unwrap();
        assert!(engine.get_hide_ip().unwrap());

        let su = engine
            .sign_up("privacy", "Privacy User", "pass1234", "", "")
            .unwrap();
        let parsed = crate::network::P2pNode::parse_ticket(&su.endpoint_ticket).unwrap();
        assert_eq!(parsed.endpoint_addr.ip_addrs().count(), 0);

        let toggled_off = engine.set_hide_ip(false).unwrap();
        assert!(!toggled_off.hide_ip);
        assert!(!engine.get_hide_ip().unwrap());

        let reopened = {
            engine.shutdown();
            crate::engine::LibreChatEngine::initialize(dir.path(), cb).unwrap()
        };
        assert!(!reopened.get_hide_ip().unwrap());
        let unlocked = reopened.login_unlock("pass1234").unwrap();
        assert!(!unlocked.hide_ip);

        let toggled_on = reopened.set_hide_ip(true).unwrap();
        assert!(toggled_on.hide_ip);
        let parsed_hidden =
            crate::network::P2pNode::parse_ticket(&toggled_on.endpoint_ticket).unwrap();
        assert_eq!(parsed_hidden.endpoint_addr.ip_addrs().count(), 0);

        let g1 = reopened.create_group("Source Room", "src", vec![]).unwrap();
        let g2 = reopened.create_group("Target Room", "dst", vec![]).unwrap();
        let sent_txt = reopened.send_message(&g1.id, "hello forward", None).unwrap();
        let fwd_txt = reopened.forward_message(&sent_txt.id, &g2.id).unwrap();
        assert_eq!(fwd_txt.conversation_id, g2.id);
        assert_eq!(fwd_txt.body, "hello forward");
        assert_eq!(fwd_txt.kind, "text");

        let src_file = dir.path().join("sample.txt");
        std::fs::write(&src_file, b"forwarded media payload").unwrap();
        let sent_file = reopened
            .send_file(
                &g1.id,
                src_file.to_string_lossy().as_ref(),
                "sample.txt",
                "text/plain",
                "check this",
            )
            .unwrap();
        let fwd_file = reopened.forward_message(&sent_file.id, &g2.id).unwrap();
        assert_eq!(fwd_file.conversation_id, g2.id);
        assert_eq!(fwd_file.kind, "file");
        assert_eq!(fwd_file.body, "check this");
        assert_ne!(fwd_file.media_transfer_id, sent_file.media_transfer_id);

        reopened.delete_own_message(&g1.id, &sent_txt.id, true).unwrap();
        assert!(reopened.forward_message(&sent_txt.id, &g2.id).is_err());

        reopened.shutdown();
    }
}
