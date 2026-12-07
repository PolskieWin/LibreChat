use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use bip39::{Language, Mnemonic};
use chacha20poly1305::{
    aead::{Aead, KeyInit, Payload},
    ChaCha20Poly1305, Key, Nonce,
};
use ed25519_dalek::{Signature, Signer, SigningKey, Verifier, VerifyingKey};
use serde::{Deserialize, Serialize};
use x25519_dalek::{EphemeralSecret, PublicKey as X25519PublicKey, StaticSecret as X25519StaticSecret};
use zeroize::{Zeroize, Zeroizing};

use crate::error::{LibreChatError, Result};
use crate::wire::{
    EncryptedChatEnvelope, EphemeralDatagram, SignedDeleteMessage, SignedFriendAction,
    SignedGroupInvite, SignedProfilePacket, SignedReadReceipt, SignedServerJoinRequest,
    SignedServerManifest, SignedServerRoleUpdate, SignedServerSyncRequest,
};

const BACKUP_MAGIC: &str = "LCKEY1";
const KDF_ITERATIONS: u32 = 120_000;

/// Sovereign local cryptographic identity holding Ed25519 signing keys
/// (identical to the `iroh::EndpointId`) and derived X25519 DH static key.
pub struct SovereignIdentity {
    master_seed: Zeroizing<[u8; 32]>,
    signing_key: SigningKey,
    x25519_secret: X25519StaticSecret,
}

impl SovereignIdentity {
    /// Generate a fresh sovereign identity using OS CSPRNG (`getrandom`).
    pub fn generate() -> Result<Self> {
        let mut seed = [0u8; 32];
        getrandom::fill(&mut seed)
            .map_err(|e| LibreChatError::Crypto(format!("csprng failure: {e}")))?;
        let id = Self::from_master_seed(seed);
        seed.zeroize();
        Ok(id)
    }

    /// Reconstruct sovereign identity deterministically from a 32-byte seed.
    /// Ed25519 signing key uses the raw 32-byte seed so `iroh::SecretKey::from_bytes(&seed)`
    /// produces the exact same `EndpointId`, while X25519 uses a domain-separated BLAKE3 KDF.
    pub fn from_master_seed(master_seed: [u8; 32]) -> Self {
        let signing_key = SigningKey::from_bytes(&master_seed);
        let x25519_seed = blake3::derive_key("LibreChat/v1/X25519StaticSecret", &master_seed);
        let x25519_secret = X25519StaticSecret::from(x25519_seed);
        Self {
            master_seed: Zeroizing::new(master_seed),
            signing_key,
            x25519_secret,
        }
    }

    /// Reconstruct identity from a 24-word BIP-39 English recovery phrase.
    pub fn from_recovery_phrase(phrase: &str) -> Result<Self> {
        let normalized = phrase.split_whitespace().collect::<Vec<_>>().join(" ");
        let mnemonic = Mnemonic::parse_in(Language::English, &normalized)
            .map_err(|e| LibreChatError::Auth(format!("invalid recovery phrase: {e}")))?;
        let entropy = mnemonic.to_entropy();
        if entropy.len() != 32 {
            return Err(LibreChatError::Auth(format!(
                "expected 24-word (32-byte) recovery phrase, got {} bytes",
                entropy.len()
            )));
        }
        let mut seed = [0u8; 32];
        seed.copy_from_slice(&entropy);
        let identity = Self::from_master_seed(seed);
        seed.zeroize();
        Ok(identity)
    }

    /// Reconstruct identity from a 64-character hex private seed.
    pub fn from_hex_seed(hex_seed: &str) -> Result<Self> {
        let cleaned = hex_seed.trim();
        let bytes = hex::decode(cleaned)
            .map_err(|e| LibreChatError::Auth(format!("invalid hex seed: {e}")))?;
        if bytes.len() != 32 {
            return Err(LibreChatError::Auth(format!(
                "expected 32-byte hex seed, got {} bytes",
                bytes.len()
            )));
        }
        let mut seed = [0u8; 32];
        seed.copy_from_slice(&bytes);
        let identity = Self::from_master_seed(seed);
        seed.zeroize();
        Ok(identity)
    }

    /// Export 24-word BIP-39 recovery phrase.
    pub fn to_recovery_phrase(&self) -> Result<Zeroizing<String>> {
        let mnemonic = Mnemonic::from_entropy_in(Language::English, self.master_seed.as_ref())
            .map_err(|e| LibreChatError::Crypto(format!("mnemonic encode failed: {e}")))?;
        Ok(Zeroizing::new(mnemonic.to_string()))
    }

    pub fn master_seed(&self) -> &[u8; 32] {
        &self.master_seed
    }

    pub fn ed25519_public(&self) -> [u8; 32] {
        self.signing_key.verifying_key().to_bytes()
    }

    pub fn node_id_hex(&self) -> String {
        hex::encode(self.ed25519_public())
    }

    pub fn x25519_public(&self) -> [u8; 32] {
        X25519PublicKey::from(&self.x25519_secret).to_bytes()
    }

    pub fn iroh_secret_key(&self) -> iroh::SecretKey {
        iroh::SecretKey::from_bytes(&self.master_seed)
    }

    /// Encrypt the sovereign master seed for local storage or portable backup export
    /// using iterated BLAKE3 key stretching + ChaCha20-Poly1305 AEAD.
    pub fn encrypt_seed_with_passphrase(&self, passphrase: &str) -> Result<Vec<u8>> {
        if passphrase.is_empty() {
            return Err(LibreChatError::InvalidInput(
                "passphrase/PIN cannot be empty".into(),
            ));
        }
        let mut salt = [0u8; 16];
        let mut nonce_bytes = [0u8; 12];
        getrandom::fill(&mut salt)
            .map_err(|e| LibreChatError::Crypto(format!("salt rng failed: {e}")))?;
        getrandom::fill(&mut nonce_bytes)
            .map_err(|e| LibreChatError::Crypto(format!("nonce rng failed: {e}")))?;

        let derived = stretch_passphrase(passphrase.as_bytes(), &salt);
        let key = Key::from(*derived);
        let cipher = ChaCha20Poly1305::new(&key);
        let nonce = Nonce::from(nonce_bytes);
        let ciphertext = cipher
            .encrypt(
                &nonce,
                Payload {
                    msg: self.master_seed.as_ref(),
                    aad: b"LibreChat-Seed-Wrap-v1",
                },
            )
            .map_err(|e| LibreChatError::Crypto(format!("seed wrap encrypt failed: {e}")))?;

        let blob = EncryptedSeedBlob {
            version: 1,
            salt: B64.encode(salt),
            nonce: B64.encode(nonce_bytes),
            ciphertext: B64.encode(ciphertext),
        };
        Ok(serde_json::to_vec(&blob)?)
    }

    /// Decrypt an encrypted local or exported seed blob using the user's passphrase/PIN.
    pub fn decrypt_seed_with_passphrase(blob_bytes: &[u8], passphrase: &str) -> Result<Self> {
        let blob: EncryptedSeedBlob = serde_json::from_slice(blob_bytes)
            .map_err(|e| LibreChatError::Auth(format!("corrupt keystore blob: {e}")))?;
        if blob.version != 1 {
            return Err(LibreChatError::Auth(format!(
                "unsupported keystore version {}",
                blob.version
            )));
        }
        let salt = B64
            .decode(&blob.salt)
            .map_err(|e| LibreChatError::Auth(format!("invalid salt b64: {e}")))?;
        let nonce_vec = B64
            .decode(&blob.nonce)
            .map_err(|e| LibreChatError::Auth(format!("invalid nonce b64: {e}")))?;
        let ciphertext = B64
            .decode(&blob.ciphertext)
            .map_err(|e| LibreChatError::Auth(format!("invalid ciphertext b64: {e}")))?;

        if salt.len() != 16 || nonce_vec.len() != 12 {
            return Err(LibreChatError::Auth("malformed keystore salt/nonce".into()));
        }

        let derived = stretch_passphrase(passphrase.as_bytes(), &salt);
        let key = Key::from(*derived);
        let cipher = ChaCha20Poly1305::new(&key);
        let mut nonce_arr = [0u8; 12];
        nonce_arr.copy_from_slice(&nonce_vec);
        let nonce = Nonce::from(nonce_arr);

        let plaintext = cipher
            .decrypt(
                &nonce,
                Payload {
                    msg: &ciphertext,
                    aad: b"LibreChat-Seed-Wrap-v1",
                },
            )
            .map_err(|_| LibreChatError::Auth("wrong PIN or recovery passphrase".into()))?;

        if plaintext.len() != 32 {
            return Err(LibreChatError::Auth("decrypted seed length mismatch".into()));
        }
        let mut seed = [0u8; 32];
        seed.copy_from_slice(&plaintext);
        let identity = Self::from_master_seed(seed);
        seed.zeroize();
        Ok(identity)
    }

    /// Export a portable armored backup string (`LCKEY1:...`).
    pub fn export_armored_backup(&self, passphrase: &str) -> Result<String> {
        let raw = self.encrypt_seed_with_passphrase(passphrase)?;
        Ok(format!("{BACKUP_MAGIC}:{}", B64.encode(raw)))
    }

    /// Import an armored backup string (`LCKEY1:...`).
    pub fn import_armored_backup(armored: &str, passphrase: &str) -> Result<Self> {
        let trimmed = armored.trim();
        let encoded = trimmed.strip_prefix(&format!("{BACKUP_MAGIC}:")).ok_or_else(|| {
            LibreChatError::Auth("invalid backup header (expected LCKEY1:...)".into())
        })?;
        let raw = B64
            .decode(encoded)
            .map_err(|e| LibreChatError::Auth(format!("invalid backup base64: {e}")))?;
        Self::decrypt_seed_with_passphrase(&raw, passphrase)
    }

    /// Sign an outgoing profile metadata packet.
    pub fn sign_profile(&self, mut packet: SignedProfilePacket) -> SignedProfilePacket {
        packet.node_id = self.ed25519_public();
        packet.x25519_pub = self.x25519_public();
        let digest = profile_signing_digest(&packet);
        let sig: Signature = self.signing_key.sign(&digest);
        packet.signature = sig.to_bytes();
        packet
    }

    /// Encrypt and sign a 1-on-1 or pairwise fan-out chat message payload for `recipient_x25519_pub`.
    pub fn seal_pairwise_message(
        &self,
        recipient_x25519_pub: &[u8; 32],
        msg_id: String,
        conversation_id: String,
        conversation_kind: String,
        reply_to_id: Option<String>,
        msg_kind: String,
        plaintext: &[u8],
        sender_key_id: Option<String>,
        timestamp_ms: i64,
    ) -> Result<EncryptedChatEnvelope> {
        let mut eph_seed = [0u8; 32];
        getrandom::fill(&mut eph_seed)
            .map_err(|e| LibreChatError::Crypto(format!("ephemeral rng failed: {e}")))?;
        let eph_secret = X25519StaticSecret::from(eph_seed);
        eph_seed.zeroize();
        let eph_pub = X25519PublicKey::from(&eph_secret).to_bytes();

        let recipient_pub = X25519PublicKey::from(*recipient_x25519_pub);
        let shared = eph_secret.diffie_hellman(&recipient_pub);
        let msg_key = derive_message_key(shared.as_bytes(), &eph_pub, recipient_x25519_pub, &msg_id);

        let mut nonce_bytes = [0u8; 12];
        getrandom::fill(&mut nonce_bytes)
            .map_err(|e| LibreChatError::Crypto(format!("nonce rng failed: {e}")))?;
        let cipher = ChaCha20Poly1305::new(&Key::from(*msg_key));
        let aad = envelope_aad(&msg_id, &conversation_id, timestamp_ms);
        let ciphertext = cipher
            .encrypt(
                &Nonce::from(nonce_bytes),
                Payload {
                    msg: plaintext,
                    aad: &aad,
                },
            )
            .map_err(|e| LibreChatError::Crypto(format!("aead encrypt failed: {e}")))?;

        let mut env = EncryptedChatEnvelope {
            msg_id,
            conversation_id,
            conversation_kind,
            sender_node_id: self.ed25519_public(),
            reply_to_id,
            msg_kind,
            ephemeral_x25519_pub: eph_pub,
            nonce: nonce_bytes,
            ciphertext,
            sender_key_id,
            timestamp_ms,
            signature: [0u8; 64],
        };
        let sig_digest = envelope_signing_digest(&env);
        env.signature = self.signing_key.sign(&sig_digest).to_bytes();
        Ok(env)
    }

    /// Verify Ed25519 signature and decrypt a pairwise E2EE `EncryptedChatEnvelope`.
    pub fn open_pairwise_message(&self, env: &EncryptedChatEnvelope) -> Result<Vec<u8>> {
        verify_envelope_signature(env)?;
        let eph_pub = X25519PublicKey::from(env.ephemeral_x25519_pub);
        let shared = self.x25519_secret.diffie_hellman(&eph_pub);
        let our_x25519 = self.x25519_public();
        let msg_key = derive_message_key(
            shared.as_bytes(),
            &env.ephemeral_x25519_pub,
            &our_x25519,
            &env.msg_id,
        );
        let cipher = ChaCha20Poly1305::new(&Key::from(*msg_key));
        let aad = envelope_aad(&env.msg_id, &env.conversation_id, env.timestamp_ms);
        cipher
            .decrypt(
                &Nonce::from(env.nonce),
                Payload {
                    msg: &env.ciphertext,
                    aad: &aad,
                },
            )
            .map_err(|_| LibreChatError::Crypto("aead decryption or authentication failed".into()))
    }

    /// Encrypt and sign a group sender-key invite envelope for a specific peer.
    pub fn seal_group_invite(
        &self,
        recipient_x25519_pub: &[u8; 32],
        conversation_id: String,
        title: String,
        topic: String,
        member_node_ids: Vec<[u8; 32]>,
        sender_key: &[u8; 32],
        created_at_ms: i64,
    ) -> Result<SignedGroupInvite> {
        let mut eph_seed = [0u8; 32];
        getrandom::fill(&mut eph_seed)
            .map_err(|e| LibreChatError::Crypto(format!("ephemeral rng failed: {e}")))?;
        let eph_secret = X25519StaticSecret::from(eph_seed);
        eph_seed.zeroize();
        let eph_pub = X25519PublicKey::from(&eph_secret).to_bytes();
        let shared = eph_secret.diffie_hellman(&X25519PublicKey::from(*recipient_x25519_pub));
        let key_bytes = derive_message_key(
            shared.as_bytes(),
            &eph_pub,
            recipient_x25519_pub,
            &conversation_id,
        );
        let mut nonce_bytes = [0u8; 12];
        getrandom::fill(&mut nonce_bytes)
            .map_err(|e| LibreChatError::Crypto(format!("nonce rng failed: {e}")))?;
        let cipher = ChaCha20Poly1305::new(&Key::from(*key_bytes));
        let encrypted_sender_key = cipher
            .encrypt(
                &Nonce::from(nonce_bytes),
                Payload {
                    msg: sender_key,
                    aad: conversation_id.as_bytes(),
                },
            )
            .map_err(|e| LibreChatError::Crypto(format!("group key encrypt failed: {e}")))?;

        let mut invite = SignedGroupInvite {
            conversation_id,
            title,
            topic,
            creator_node_id: self.ed25519_public(),
            member_node_ids,
            ephemeral_x25519_pub: eph_pub,
            nonce: nonce_bytes,
            encrypted_sender_key,
            created_at_ms,
            signature: [0u8; 64],
        };
        let digest = group_invite_digest(&invite);
        invite.signature = self.signing_key.sign(&digest).to_bytes();
        Ok(invite)
    }

    /// Verify and unwrap a received `SignedGroupInvite` to recover the group's 32-byte sender key.
    pub fn open_group_invite(&self, invite: &SignedGroupInvite) -> Result<[u8; 32]> {
        let verifying_key = VerifyingKey::from_bytes(&invite.creator_node_id)
            .map_err(|e| LibreChatError::Crypto(format!("invalid creator key: {e}")))?;
        let sig = Signature::from_bytes(&invite.signature);
        let digest = group_invite_digest(invite);
        verifying_key
            .verify(&digest, &sig)
            .map_err(|_| LibreChatError::Crypto("group invite signature invalid".into()))?;

        let shared = self
            .x25519_secret
            .diffie_hellman(&X25519PublicKey::from(invite.ephemeral_x25519_pub));
        let key_bytes = derive_message_key(
            shared.as_bytes(),
            &invite.ephemeral_x25519_pub,
            &self.x25519_public(),
            &invite.conversation_id,
        );
        let cipher = ChaCha20Poly1305::new(&Key::from(*key_bytes));
        let pt = cipher
            .decrypt(
                &Nonce::from(invite.nonce),
                Payload {
                    msg: &invite.encrypted_sender_key,
                    aad: invite.conversation_id.as_bytes(),
                },
            )
            .map_err(|_| LibreChatError::Crypto("group sender key decrypt failed".into()))?;
        if pt.len() != 32 {
            return Err(LibreChatError::Crypto("invalid group sender key length".into()));
        }
        let mut sk = [0u8; 32];
        sk.copy_from_slice(&pt);
        Ok(sk)
    }

    /// Sign a read receipt packet.
    pub fn sign_read_receipt(
        &self,
        conversation_id: String,
        message_id: String,
        read_at_ms: i64,
    ) -> SignedReadReceipt {
        let mut receipt = SignedReadReceipt {
            conversation_id,
            message_id,
            reader_node_id: self.ed25519_public(),
            read_at_ms,
            signature: [0u8; 64],
        };
        let digest = read_receipt_digest(&receipt);
        receipt.signature = self.signing_key.sign(&digest).to_bytes();
        receipt
    }

    /// Sign a sender-only message & attachment deletion control packet.
    pub fn sign_delete_message(
        &self,
        message_id: String,
        conversation_id: String,
        delete_attachment: bool,
        deleted_at_ms: i64,
    ) -> SignedDeleteMessage {
        let mut pkt = SignedDeleteMessage {
            message_id,
            conversation_id,
            sender_node_id: self.ed25519_public(),
            delete_attachment,
            deleted_at_ms,
            signature: [0u8; 64],
        };
        let digest = delete_message_digest(&pkt);
        pkt.signature = self.signing_key.sign(&digest).to_bytes();
        pkt
    }

    /// Sign a sovereign friend request/accept/decline/remove action.
    pub fn sign_friend_action(
        &self,
        sender_username: String,
        sender_display_name: String,
        target_node_id: [u8; 32],
        action: String,
        sent_at_ms: i64,
    ) -> SignedFriendAction {
        let mut pkt = SignedFriendAction {
            sender_node_id: self.ed25519_public(),
            sender_x25519_pub: self.x25519_public(),
            sender_username,
            sender_display_name,
            target_node_id,
            action,
            sent_at_ms,
            signature: [0u8; 64],
        };
        let digest = friend_action_digest(&pkt);
        pkt.signature = self.signing_key.sign(&digest).to_bytes();
        pkt
    }

    /// Sign a presence heartbeat datagram.
    pub fn sign_presence_heartbeat(
        &self,
        status: String,
        custom_status: String,
        platform: String,
        active_game: String,
        sent_at_ms: i64,
    ) -> EphemeralDatagram {
        let node = self.ed25519_public();
        let digest = presence_digest(
            &node,
            &status,
            &custom_status,
            &platform,
            &active_game,
            sent_at_ms,
        );
        let sig = self.signing_key.sign(&digest).to_bytes();
        EphemeralDatagram::PresenceHeartbeat {
            sender_node_id: node,
            status,
            custom_status,
            platform,
            active_game,
            sent_at_ms,
            signature: sig,
        }
    }

    /// Sign a P2P server manifest as its sovereign owner.
    pub fn sign_server_manifest(&self, mut manifest: SignedServerManifest) -> SignedServerManifest {
        manifest.owner_node_id = self.ed25519_public();
        manifest.owner_x25519_pub = self.x25519_public();
        let digest = server_manifest_digest(&manifest);
        manifest.signature = self.signing_key.sign(&digest).to_bytes();
        manifest
    }

    /// Sign a P2P server join request carrying the invite token.
    pub fn sign_server_join_request(
        &self,
        server_id: String,
        invite_token: String,
        joiner_username: String,
        joiner_display_name: String,
        sent_at_ms: i64,
    ) -> SignedServerJoinRequest {
        let mut pkt = SignedServerJoinRequest {
            server_id,
            invite_token,
            joiner_node_id: self.ed25519_public(),
            joiner_x25519_pub: self.x25519_public(),
            joiner_username,
            joiner_display_name,
            sent_at_ms,
            signature: [0u8; 64],
        };
        let digest = server_join_request_digest(&pkt);
        pkt.signature = self.signing_key.sign(&digest).to_bytes();
        pkt
    }

    /// Sign a P2P server role update as owner.
    pub fn sign_server_role_update(
        &self,
        server_id: String,
        target_node_id: [u8; 32],
        role: String,
        updated_at_ms: i64,
    ) -> SignedServerRoleUpdate {
        let mut pkt = SignedServerRoleUpdate {
            server_id,
            owner_node_id: self.ed25519_public(),
            target_node_id,
            role,
            updated_at_ms,
            signature: [0u8; 64],
        };
        let digest = server_role_update_digest(&pkt);
        pkt.signature = self.signing_key.sign(&digest).to_bytes();
        pkt
    }

    /// Sign a request to sync server manifest and missed channel messages.
    pub fn sign_server_sync_request(
        &self,
        server_id: String,
        since_ms: i64,
    ) -> SignedServerSyncRequest {
        let mut pkt = SignedServerSyncRequest {
            server_id,
            requester_node_id: self.ed25519_public(),
            requester_x25519_pub: self.x25519_public(),
            since_ms,
            signature: [0u8; 64],
        };
        let digest = server_sync_request_digest(&pkt);
        pkt.signature = self.signing_key.sign(&digest).to_bytes();
        pkt
    }
}

/// Verify Ed25519 signature of a peer's `SignedProfilePacket`.
pub fn verify_profile_packet(packet: &SignedProfilePacket) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&packet.node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid peer ed25519 pubkey: {e}")))?;
    let sig = Signature::from_bytes(&packet.signature);
    let digest = profile_signing_digest(packet);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("profile signature verification failed".into()))
}

/// Verify Ed25519 signature of an `EncryptedChatEnvelope`.
pub fn verify_envelope_signature(env: &EncryptedChatEnvelope) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&env.sender_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid sender ed25519 pubkey: {e}")))?;
    let sig = Signature::from_bytes(&env.signature);
    let digest = envelope_signing_digest(env);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("message signature verification failed".into()))
}

/// Verify Ed25519 signature of a `SignedReadReceipt`.
pub fn verify_read_receipt(receipt: &SignedReadReceipt) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&receipt.reader_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid reader ed25519 pubkey: {e}")))?;
    let sig = Signature::from_bytes(&receipt.signature);
    let digest = read_receipt_digest(receipt);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("read receipt signature verification failed".into()))
}

/// Verify Ed25519 ownership signature of a `SignedDeleteMessage`.
pub fn verify_delete_message(pkt: &SignedDeleteMessage) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&pkt.sender_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid deleter ed25519 pubkey: {e}")))?;
    let sig = Signature::from_bytes(&pkt.signature);
    let digest = delete_message_digest(pkt);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("delete message signature verification failed".into()))
}

/// Verify Ed25519 signature of an `EphemeralDatagram::PresenceHeartbeat`.
pub fn verify_presence_heartbeat(
    sender_node_id: &[u8; 32],
    status: &str,
    custom_status: &str,
    platform: &str,
    active_game: &str,
    sent_at_ms: i64,
    signature: &[u8; 64],
) -> Result<()> {
    let vk = VerifyingKey::from_bytes(sender_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid presence ed25519 pubkey: {e}")))?;
    let sig = Signature::from_bytes(signature);
    let digest = presence_digest(
        sender_node_id,
        status,
        custom_status,
        platform,
        active_game,
        sent_at_ms,
    );
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("presence heartbeat signature invalid".into()))
}

/// Verify Ed25519 signature of a `SignedFriendAction`.
pub fn verify_friend_action(pkt: &SignedFriendAction) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&pkt.sender_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid friend action ed25519 pubkey: {e}")))?;
    let sig = Signature::from_bytes(&pkt.signature);
    let digest = friend_action_digest(pkt);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("friend action signature invalid".into()))
}

/// Verify Ed25519 owner signature of a `SignedServerManifest`.
pub fn verify_server_manifest(manifest: &SignedServerManifest) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&manifest.owner_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid server owner pubkey: {e}")))?;
    let sig = Signature::from_bytes(&manifest.signature);
    let digest = server_manifest_digest(manifest);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("server manifest signature invalid".into()))
}

/// Verify Ed25519 signature of a `SignedServerJoinRequest`.
pub fn verify_server_join_request(pkt: &SignedServerJoinRequest) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&pkt.joiner_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid joiner pubkey: {e}")))?;
    let sig = Signature::from_bytes(&pkt.signature);
    let digest = server_join_request_digest(pkt);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("server join request signature invalid".into()))
}

/// Verify Ed25519 signature of a `SignedServerRoleUpdate`.
pub fn verify_server_role_update(pkt: &SignedServerRoleUpdate) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&pkt.owner_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid owner pubkey: {e}")))?;
    let sig = Signature::from_bytes(&pkt.signature);
    let digest = server_role_update_digest(pkt);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("server role update signature invalid".into()))
}

/// Verify Ed25519 signature of a `SignedServerSyncRequest`.
pub fn verify_server_sync_request(pkt: &SignedServerSyncRequest) -> Result<()> {
    let vk = VerifyingKey::from_bytes(&pkt.requester_node_id)
        .map_err(|e| LibreChatError::Crypto(format!("invalid requester pubkey: {e}")))?;
    let sig = Signature::from_bytes(&pkt.signature);
    let digest = server_sync_request_digest(pkt);
    vk.verify(&digest, &sig)
        .map_err(|_| LibreChatError::Crypto("server sync request signature invalid".into()))
}

/// Derive a 32-byte key from an ephemeral X25519 shared secret with transcript binding.
fn derive_message_key(
    shared_secret: &[u8; 32],
    eph_pub: &[u8; 32],
    recipient_pub: &[u8; 32],
    context_id: &str,
) -> Zeroizing<[u8; 32]> {
    let mut hasher = blake3::Hasher::new_derive_key("LibreChat/v1/PairwiseAEAD");
    hasher.update(shared_secret);
    hasher.update(eph_pub);
    hasher.update(recipient_pub);
    hasher.update(context_id.as_bytes());
    let mut out = [0u8; 32];
    hasher.finalize_xof().fill(&mut out);
    Zeroizing::new(out)
}

fn stretch_passphrase(passphrase: &[u8], salt: &[u8]) -> Zeroizing<[u8; 32]> {
    let mut state = blake3::Hasher::new();
    state.update(b"LibreChat/v1/PassphraseWrap");
    state.update(salt);
    state.update(passphrase);
    let mut digest = *state.finalize().as_bytes();
    for round in 0..KDF_ITERATIONS {
        let mut h = blake3::Hasher::new();
        h.update(&digest);
        h.update(&round.to_le_bytes());
        h.update(salt);
        digest = *h.finalize().as_bytes();
    }
    Zeroizing::new(digest)
}

fn envelope_aad(msg_id: &str, conversation_id: &str, timestamp_ms: i64) -> Vec<u8> {
    let mut aad = Vec::with_capacity(msg_id.len() + conversation_id.len() + 16);
    aad.extend_from_slice(msg_id.as_bytes());
    aad.push(0);
    aad.extend_from_slice(conversation_id.as_bytes());
    aad.push(0);
    aad.extend_from_slice(&timestamp_ms.to_le_bytes());
    aad
}

fn profile_signing_digest(p: &SignedProfilePacket) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v2/SignedProfile");
    h.update(&p.node_id);
    h.update(&p.x25519_pub);
    h.update(&p.member_number.to_le_bytes());
    h.update(&(p.username.len() as u32).to_le_bytes());
    h.update(p.username.as_bytes());
    h.update(&(p.display_name.len() as u32).to_le_bytes());
    h.update(p.display_name.as_bytes());
    h.update(&(p.pronouns.len() as u32).to_le_bytes());
    h.update(p.pronouns.as_bytes());
    h.update(&(p.bio.len() as u32).to_le_bytes());
    h.update(p.bio.as_bytes());
    h.update(&(p.accent_color.len() as u32).to_le_bytes());
    h.update(p.accent_color.as_bytes());
    h.update(&(p.platform.len() as u32).to_le_bytes());
    h.update(p.platform.as_bytes());
    h.update(&(p.presence_status.len() as u32).to_le_bytes());
    h.update(p.presence_status.as_bytes());
    h.update(&(p.custom_status.len() as u32).to_le_bytes());
    h.update(p.custom_status.as_bytes());
    h.update(&(p.active_game.len() as u32).to_le_bytes());
    h.update(p.active_game.as_bytes());
    h.update(&(p.badges.len() as u32).to_le_bytes());
    for badge in &p.badges {
        h.update(&(badge.len() as u32).to_le_bytes());
        h.update(badge.as_bytes());
    }
    h.update(&[u8::from(p.show_hours_badge)]);
    h.update(&p.active_hours_tenths.to_le_bytes());
    h.update(&(p.game_playtime_tag.len() as u32).to_le_bytes());
    h.update(p.game_playtime_tag.as_bytes());
    h.update(&(p.active_server_id.len() as u32).to_le_bytes());
    h.update(p.active_server_id.as_bytes());
    h.update(&(p.server_tag.len() as u32).to_le_bytes());
    h.update(p.server_tag.as_bytes());
    h.update(&(p.server_tag_icon.len() as u32).to_le_bytes());
    h.update(p.server_tag_icon.as_bytes());
    h.update(&p.joined_at_ms.to_le_bytes());
    h.update(&p.updated_at_ms.to_le_bytes());
    h.update(p.avatar_blake3.as_bytes());
    h.update(&(p.avatar_bytes.len() as u32).to_le_bytes());
    h.update(&p.avatar_bytes);
    h.update(p.banner_blake3.as_bytes());
    h.update(&(p.banner_bytes.len() as u32).to_le_bytes());
    h.update(&p.banner_bytes);
    *h.finalize().as_bytes()
}

fn envelope_signing_digest(e: &EncryptedChatEnvelope) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/EncryptedEnvelope");
    h.update(&e.sender_node_id);
    h.update(e.msg_id.as_bytes());
    h.update(e.conversation_id.as_bytes());
    h.update(e.conversation_kind.as_bytes());
    h.update(e.msg_kind.as_bytes());
    h.update(&e.ephemeral_x25519_pub);
    h.update(&e.nonce);
    h.update(&(e.ciphertext.len() as u32).to_le_bytes());
    h.update(&e.ciphertext);
    h.update(&e.timestamp_ms.to_le_bytes());
    if let Some(reply) = &e.reply_to_id {
        h.update(reply.as_bytes());
    }
    *h.finalize().as_bytes()
}

fn group_invite_digest(g: &SignedGroupInvite) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/GroupInvite");
    h.update(&g.creator_node_id);
    h.update(g.conversation_id.as_bytes());
    h.update(g.title.as_bytes());
    h.update(g.topic.as_bytes());
    h.update(&(g.member_node_ids.len() as u32).to_le_bytes());
    for m in &g.member_node_ids {
        h.update(m);
    }
    h.update(&g.ephemeral_x25519_pub);
    h.update(&g.nonce);
    h.update(&g.encrypted_sender_key);
    h.update(&g.created_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn read_receipt_digest(r: &SignedReadReceipt) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/ReadReceipt");
    h.update(&r.reader_node_id);
    h.update(r.conversation_id.as_bytes());
    h.update(r.message_id.as_bytes());
    h.update(&r.read_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn delete_message_digest(d: &SignedDeleteMessage) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/DeleteMessage");
    h.update(&d.sender_node_id);
    h.update(d.conversation_id.as_bytes());
    h.update(d.message_id.as_bytes());
    h.update(&[u8::from(d.delete_attachment)]);
    h.update(&d.deleted_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn presence_digest(
    sender_node_id: &[u8; 32],
    status: &str,
    custom_status: &str,
    platform: &str,
    active_game: &str,
    sent_at_ms: i64,
) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v2/PresenceHeartbeat");
    h.update(sender_node_id);
    h.update(&(status.len() as u32).to_le_bytes());
    h.update(status.as_bytes());
    h.update(&(custom_status.len() as u32).to_le_bytes());
    h.update(custom_status.as_bytes());
    h.update(&(platform.len() as u32).to_le_bytes());
    h.update(platform.as_bytes());
    h.update(&(active_game.len() as u32).to_le_bytes());
    h.update(active_game.as_bytes());
    h.update(&sent_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn friend_action_digest(f: &SignedFriendAction) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/FriendAction");
    h.update(&f.sender_node_id);
    h.update(&f.sender_x25519_pub);
    h.update(&(f.sender_username.len() as u32).to_le_bytes());
    h.update(f.sender_username.as_bytes());
    h.update(&(f.sender_display_name.len() as u32).to_le_bytes());
    h.update(f.sender_display_name.as_bytes());
    h.update(&f.target_node_id);
    h.update(&(f.action.len() as u32).to_le_bytes());
    h.update(f.action.as_bytes());
    h.update(&f.sent_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn server_manifest_digest(m: &SignedServerManifest) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/ServerManifest");
    h.update(&m.owner_node_id);
    h.update(&m.owner_x25519_pub);
    h.update(&(m.server_id.len() as u32).to_le_bytes());
    h.update(m.server_id.as_bytes());
    h.update(&(m.name.len() as u32).to_le_bytes());
    h.update(m.name.as_bytes());
    h.update(&(m.description.len() as u32).to_le_bytes());
    h.update(m.description.as_bytes());
    h.update(&(m.server_tag.len() as u32).to_le_bytes());
    h.update(m.server_tag.as_bytes());
    h.update(&(m.tag_icon.len() as u32).to_le_bytes());
    h.update(m.tag_icon.as_bytes());
    h.update(&(m.vanity_slug.len() as u32).to_le_bytes());
    h.update(m.vanity_slug.as_bytes());
    h.update(&(m.invite_token.len() as u32).to_le_bytes());
    h.update(m.invite_token.as_bytes());
    h.update(m.icon_blake3.as_bytes());
    h.update(&(m.icon_bytes.len() as u32).to_le_bytes());
    h.update(&m.icon_bytes);
    h.update(m.banner_blake3.as_bytes());
    h.update(&(m.banner_bytes.len() as u32).to_le_bytes());
    h.update(&m.banner_bytes);
    h.update(&(m.channels.len() as u32).to_le_bytes());
    for ch in &m.channels {
        h.update(&(ch.channel_id.len() as u32).to_le_bytes());
        h.update(ch.channel_id.as_bytes());
        h.update(&(ch.name.len() as u32).to_le_bytes());
        h.update(ch.name.as_bytes());
        h.update(&(ch.topic.len() as u32).to_le_bytes());
        h.update(ch.topic.as_bytes());
        h.update(&(ch.kind.len() as u32).to_le_bytes());
        h.update(ch.kind.as_bytes());
        h.update(&ch.position.to_le_bytes());
    }
    h.update(&(m.members.len() as u32).to_le_bytes());
    for mb in &m.members {
        h.update(&mb.node_id);
        h.update(&(mb.role.len() as u32).to_le_bytes());
        h.update(mb.role.as_bytes());
        h.update(&mb.joined_at_ms.to_le_bytes());
    }
    h.update(&m.created_at_ms.to_le_bytes());
    h.update(&m.updated_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn server_join_request_digest(r: &SignedServerJoinRequest) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/ServerJoinRequest");
    h.update(&r.joiner_node_id);
    h.update(&r.joiner_x25519_pub);
    h.update(&(r.server_id.len() as u32).to_le_bytes());
    h.update(r.server_id.as_bytes());
    h.update(&(r.invite_token.len() as u32).to_le_bytes());
    h.update(r.invite_token.as_bytes());
    h.update(&(r.joiner_username.len() as u32).to_le_bytes());
    h.update(r.joiner_username.as_bytes());
    h.update(&(r.joiner_display_name.len() as u32).to_le_bytes());
    h.update(r.joiner_display_name.as_bytes());
    h.update(&r.sent_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn server_role_update_digest(u: &SignedServerRoleUpdate) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/ServerRoleUpdate");
    h.update(&u.owner_node_id);
    h.update(&(u.server_id.len() as u32).to_le_bytes());
    h.update(u.server_id.as_bytes());
    h.update(&u.target_node_id);
    h.update(&(u.role.len() as u32).to_le_bytes());
    h.update(u.role.as_bytes());
    h.update(&u.updated_at_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

fn server_sync_request_digest(s: &SignedServerSyncRequest) -> [u8; 32] {
    let mut h = blake3::Hasher::new();
    h.update(b"LibreChat/v1/ServerSyncRequest");
    h.update(&s.requester_node_id);
    h.update(&s.requester_x25519_pub);
    h.update(&(s.server_id.len() as u32).to_le_bytes());
    h.update(s.server_id.as_bytes());
    h.update(&s.since_ms.to_le_bytes());
    *h.finalize().as_bytes()
}

/// Active build target platform tag broadcast inside presence packets.
pub fn current_platform_tag() -> &'static str {
    if cfg!(target_os = "android") {
        "Mobile"
    } else {
        "Desktop"
    }
}

/// Deterministic display timestamp helper in milliseconds.
pub fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

#[derive(Serialize, Deserialize)]
struct EncryptedSeedBlob {
    version: u8,
    salt: String,
    nonce: String,
    ciphertext: String,
}

#[allow(dead_code)]
fn _assert_x25519_ephemeral_unused_check() {
    let _ = std::any::type_name::<EphemeralSecret>();
}
