use std::path::Path;
use std::sync::Arc;

use parking_lot::Mutex;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};

use crate::error::{LibreChatError, Result};

/// Local user profile record persisted in SQLite.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LocalProfile {
    pub node_id: String,
    pub x25519_pub: String,
    pub member_number: u64,
    pub username: String,
    pub display_name: String,
    pub pronouns: String,
    pub bio: String,
    #[serde(default)]
    pub accent_color: String,
    #[serde(default = "default_platform")]
    pub platform: String,
    pub presence_status: String,
    pub custom_status: String,
    #[serde(default)]
    pub active_game: String,
    #[serde(default)]
    pub badges: Vec<String>,
    #[serde(default = "default_true")]
    pub show_hours_badge: bool,
    #[serde(default)]
    pub active_hours_tenths: u64,
    #[serde(default)]
    pub game_playtime_tag: String,
    #[serde(default)]
    pub active_server_id: String,
    #[serde(default)]
    pub server_tag: String,
    #[serde(default)]
    pub server_tag_icon: String,
    pub avatar_path: String,
    pub banner_path: String,
    pub joined_at_ms: i64,
    pub updated_at_ms: i64,
}

fn default_platform() -> String {
    crate::crypto::current_platform_tag().to_string()
}

fn default_true() -> bool {
    true
}

/// Known remote peer metadata and cryptographic keys.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PeerRecord {
    pub node_id: String,
    pub x25519_pub: String,
    pub member_number: u64,
    pub username: String,
    pub display_name: String,
    pub pronouns: String,
    pub bio: String,
    #[serde(default)]
    pub accent_color: String,
    #[serde(default)]
    pub platform: String,
    pub presence_status: String,
    pub custom_status: String,
    #[serde(default)]
    pub active_game: String,
    #[serde(default)]
    pub badges: Vec<String>,
    #[serde(default)]
    pub show_hours_badge: bool,
    #[serde(default)]
    pub active_hours_tenths: u64,
    #[serde(default)]
    pub game_playtime_tag: String,
    #[serde(default)]
    pub active_server_id: String,
    #[serde(default)]
    pub server_tag: String,
    #[serde(default)]
    pub server_tag_icon: String,
    pub avatar_path: String,
    pub banner_path: String,
    pub joined_at_ms: i64,
    pub last_seen_ms: i64,
    pub relay_url: String,
    pub is_online: bool,
    pub is_blocked: bool,
    #[serde(default = "default_friend_status")]
    pub friend_status: String,
}

fn default_friend_status() -> String {
    "none".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BlockedPeerRecord {
    pub node_id: String,
    pub username: String,
    pub display_name: String,
    pub reason: String,
    pub blocked_at_ms: i64,
}

/// Conversation summary (1-on-1 DM, multi-peer encrypted group, or server channel).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ConversationSummary {
    pub id: String,
    pub kind: String,
    pub title: String,
    pub topic: String,
    pub peer_node_id: String,
    pub invite_code: String,
    #[serde(default)]
    pub server_id: String,
    #[serde(default)]
    pub channel_order: i64,
    pub member_count: i64,
    pub last_message_preview: String,
    pub last_message_at_ms: i64,
    pub unread_count: i64,
}

/// Message item with reply target & reactions for UI rendering.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MessageRecord {
    pub id: String,
    pub conversation_id: String,
    pub sender_node_id: String,
    pub sender_name: String,
    #[serde(default)]
    pub sender_platform: String,
    #[serde(default)]
    pub sender_server_tag: String,
    #[serde(default)]
    pub sender_server_tag_icon: String,
    #[serde(default)]
    pub sender_badges: Vec<String>,
    #[serde(default)]
    pub sender_accent_color: String,
    pub reply_to_id: Option<String>,
    pub reply_preview: Option<String>,
    pub body: String,
    pub kind: String,
    pub status: String,
    pub media_transfer_id: Option<String>,
    pub file_name: Option<String>,
    pub mime_type: Option<String>,
    pub total_bytes: Option<i64>,
    pub bytes_transferred: Option<i64>,
    pub transfer_status: Option<String>,
    pub local_path: Option<String>,
    pub created_at_ms: i64,
    pub reactions: Vec<ReactionSummary>,
    pub is_sender_blocked: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ServerChannelRecord {
    pub id: String,
    pub server_id: String,
    pub name: String,
    pub topic: String,
    pub kind: String,
    pub position: i64,
    pub unread_count: i64,
    pub last_message_preview: String,
    pub last_message_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ServerMemberRecord {
    pub server_id: String,
    pub node_id: String,
    pub username: String,
    pub display_name: String,
    pub avatar_path: String,
    pub presence_status: String,
    pub platform: String,
    pub active_game: String,
    pub role: String,
    pub joined_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ServerRecord {
    pub id: String,
    pub name: String,
    pub description: String,
    pub owner_node_id: String,
    pub server_tag: String,
    pub tag_icon: String,
    pub icon_path: String,
    pub banner_path: String,
    pub invite_token: String,
    pub vanity_slug: String,
    pub invite_url: String,
    pub member_count: i64,
    pub channels: Vec<ServerChannelRecord>,
    pub members: Vec<ServerMemberRecord>,
    pub my_role: String,
    pub created_at_ms: i64,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WrappedStats {
    pub total_messages_sent: u64,
    pub total_messages_received: u64,
    pub top_friend_node_id: String,
    pub top_friend_name: String,
    pub top_friend_username: String,
    pub top_friend_avatar_path: String,
    pub top_friend_message_count: u64,
    pub longest_call_seconds: u64,
    pub longest_call_title: String,
    pub total_call_seconds: u64,
    pub total_calls_count: u64,
    pub app_active_seconds: u64,
    pub most_used_emoji: String,
    pub most_used_emoji_count: u64,
    pub total_bytes_shared: u64,
    pub total_bytes_received: u64,
    pub total_files_shared: u64,
    pub servers_joined: u64,
    pub earned_badges: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ReactionSummary {
    pub emoji: String,
    pub count: i64,
    pub reacted_by_me: bool,
}

/// Resumable BLAKE3 file transfer metadata row.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FileTransferRecord {
    pub id: String,
    pub conversation_id: String,
    pub message_id: String,
    pub file_name: String,
    pub mime_type: String,
    pub total_bytes: u64,
    pub chunk_size: u32,
    pub total_chunks: u32,
    pub blake3_hash: String,
    pub local_path: String,
    pub direction: String,
    pub status: String,
    pub bytes_transferred: u64,
    pub bitmap_blob: Vec<u8>,
    pub created_at_ms: i64,
}

/// Embedded SQLite repository (thread-safe via internal mutex).
#[derive(Clone)]
pub struct Storage {
    conn: Arc<Mutex<Connection>>,
}

impl Storage {
    /// Open or initialize the SQLite database at `db_path` with WAL mode and migrations.
    pub fn open<P: AsRef<Path>>(db_path: P) -> Result<Self> {
        let db_ref = db_path.as_ref();
        if let Some(parent) = db_ref.parent() {
            std::fs::create_dir_all(parent)?;
            #[cfg(unix)]
            {
                use std::os::unix::fs::PermissionsExt;
                let _ = std::fs::set_permissions(parent, std::fs::Permissions::from_mode(0o700));
            }
        }
        let conn = Connection::open(db_ref)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(db_ref, std::fs::Permissions::from_mode(0o600));
        }
        conn.execute_batch(
            "
            PRAGMA journal_mode = WAL;
            PRAGMA synchronous = NORMAL;
            PRAGMA foreign_keys = ON;
            PRAGMA temp_store = MEMORY;
            ",
        )?;
        let storage = Self {
            conn: Arc::new(Mutex::new(conn)),
        };
        storage.migrate()?;
        Ok(storage)
    }

    /// Open an in-memory SQLite database (for deterministic unit tests).
    pub fn open_in_memory() -> Result<Self> {
        let conn = Connection::open_in_memory()?;
        conn.execute_batch("PRAGMA foreign_keys = ON;")?;
        let storage = Self {
            conn: Arc::new(Mutex::new(conn)),
        };
        storage.migrate()?;
        Ok(storage)
    }

    fn migrate(&self) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute_batch(
            "
            CREATE TABLE IF NOT EXISTS identity (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                node_id TEXT NOT NULL,
                x25519_pub TEXT NOT NULL,
                member_number INTEGER NOT NULL DEFAULT 1,
                username TEXT NOT NULL,
                display_name TEXT NOT NULL,
                pronouns TEXT NOT NULL DEFAULT '',
                bio TEXT NOT NULL DEFAULT '',
                accent_color TEXT NOT NULL DEFAULT '',
                platform TEXT NOT NULL DEFAULT 'Mobile',
                presence_status TEXT NOT NULL DEFAULT 'online',
                custom_status TEXT NOT NULL DEFAULT '',
                active_game TEXT NOT NULL DEFAULT '',
                badges_json TEXT NOT NULL DEFAULT '[]',
                show_hours_badge INTEGER NOT NULL DEFAULT 1,
                game_playtime_tag TEXT NOT NULL DEFAULT '',
                active_server_id TEXT NOT NULL DEFAULT '',
                server_tag TEXT NOT NULL DEFAULT '',
                server_tag_icon TEXT NOT NULL DEFAULT '',
                avatar_path TEXT NOT NULL DEFAULT '',
                banner_path TEXT NOT NULL DEFAULT '',
                joined_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                encrypted_secret_blob BLOB NOT NULL
            );

            CREATE TABLE IF NOT EXISTS peers (
                node_id TEXT PRIMARY KEY,
                x25519_pub TEXT NOT NULL,
                member_number INTEGER NOT NULL DEFAULT 0,
                username TEXT NOT NULL,
                display_name TEXT NOT NULL,
                pronouns TEXT NOT NULL DEFAULT '',
                bio TEXT NOT NULL DEFAULT '',
                accent_color TEXT NOT NULL DEFAULT '',
                platform TEXT NOT NULL DEFAULT '',
                presence_status TEXT NOT NULL DEFAULT 'offline',
                custom_status TEXT NOT NULL DEFAULT '',
                active_game TEXT NOT NULL DEFAULT '',
                badges_json TEXT NOT NULL DEFAULT '[]',
                show_hours_badge INTEGER NOT NULL DEFAULT 1,
                active_hours_tenths INTEGER NOT NULL DEFAULT 0,
                game_playtime_tag TEXT NOT NULL DEFAULT '',
                active_server_id TEXT NOT NULL DEFAULT '',
                server_tag TEXT NOT NULL DEFAULT '',
                server_tag_icon TEXT NOT NULL DEFAULT '',
                avatar_path TEXT NOT NULL DEFAULT '',
                banner_path TEXT NOT NULL DEFAULT '',
                joined_at_ms INTEGER NOT NULL DEFAULT 0,
                last_seen_ms INTEGER NOT NULL DEFAULT 0,
                relay_url TEXT NOT NULL DEFAULT '',
                is_trusted INTEGER NOT NULL DEFAULT 1,
                friend_status TEXT NOT NULL DEFAULT 'none'
            );

            CREATE TABLE IF NOT EXISTS blocked_peers (
                node_id TEXT PRIMARY KEY,
                reason TEXT NOT NULL DEFAULT '',
                blocked_at_ms INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS member_sequence (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                next_number INTEGER NOT NULL DEFAULT 1
            );

            CREATE TABLE IF NOT EXISTS outbound_tombstones (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_node_id TEXT NOT NULL,
                message_id TEXT NOT NULL,
                payload_blob BLOB NOT NULL,
                created_at_ms INTEGER NOT NULL,
                UNIQUE(target_node_id, message_id)
            );

            CREATE TABLE IF NOT EXISTS outbound_frames (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                target_node_id TEXT NOT NULL,
                message_id TEXT NOT NULL,
                conversation_id TEXT NOT NULL,
                update_status INTEGER NOT NULL DEFAULT 1,
                payload_blob BLOB NOT NULL,
                created_at_ms INTEGER NOT NULL,
                UNIQUE(target_node_id, message_id)
            );

            CREATE TABLE IF NOT EXISTS conversations (
                id TEXT PRIMARY KEY,
                kind TEXT NOT NULL CHECK (kind IN ('dm', 'group', 'server_text', 'server_voice')),
                title TEXT NOT NULL,
                topic TEXT NOT NULL DEFAULT '',
                peer_node_id TEXT NOT NULL DEFAULT '',
                creator_node_id TEXT NOT NULL,
                invite_code TEXT NOT NULL DEFAULT '',
                server_id TEXT NOT NULL DEFAULT '',
                channel_order INTEGER NOT NULL DEFAULT 0,
                created_at_ms INTEGER NOT NULL,
                last_message_at_ms INTEGER NOT NULL,
                unread_count INTEGER NOT NULL DEFAULT 0
            );

            CREATE TABLE IF NOT EXISTS conversation_members (
                conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                node_id TEXT NOT NULL,
                role TEXT NOT NULL DEFAULT 'member',
                sender_key_blob BLOB,
                joined_at_ms INTEGER NOT NULL,
                PRIMARY KEY (conversation_id, node_id)
            );

            CREATE TABLE IF NOT EXISTS messages (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                sender_node_id TEXT NOT NULL,
                reply_to_id TEXT,
                body TEXT NOT NULL,
                kind TEXT NOT NULL DEFAULT 'text',
                media_transfer_id TEXT,
                status TEXT NOT NULL DEFAULT 'sent',
                created_at_ms INTEGER NOT NULL,
                edited_at_ms INTEGER
            );

            CREATE INDEX IF NOT EXISTS idx_messages_conv_time
                ON messages(conversation_id, created_at_ms ASC);

            CREATE TABLE IF NOT EXISTS reactions (
                message_id TEXT NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
                reactor_node_id TEXT NOT NULL,
                emoji TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                PRIMARY KEY (message_id, reactor_node_id, emoji)
            );

            CREATE TABLE IF NOT EXISTS file_transfers (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                message_id TEXT NOT NULL,
                file_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                total_bytes INTEGER NOT NULL,
                chunk_size INTEGER NOT NULL,
                total_chunks INTEGER NOT NULL,
                blake3_hash TEXT NOT NULL,
                local_path TEXT NOT NULL,
                direction TEXT NOT NULL CHECK (direction IN ('send', 'recv')),
                status TEXT NOT NULL,
                bytes_transferred INTEGER NOT NULL DEFAULT 0,
                bitmap_blob BLOB NOT NULL,
                created_at_ms INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS call_logs (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL,
                ended_at_ms INTEGER,
                had_video INTEGER NOT NULL DEFAULT 0,
                participant_count INTEGER NOT NULL DEFAULT 1
            );

            CREATE TABLE IF NOT EXISTS app_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS servers (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                owner_node_id TEXT NOT NULL,
                server_tag TEXT NOT NULL DEFAULT '',
                tag_icon TEXT NOT NULL DEFAULT '',
                icon_path TEXT NOT NULL DEFAULT '',
                banner_path TEXT NOT NULL DEFAULT '',
                invite_token TEXT NOT NULL DEFAULT '',
                vanity_slug TEXT NOT NULL DEFAULT '',
                manifest_blob BLOB,
                created_at_ms INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL
            );

            CREATE TABLE IF NOT EXISTS server_members (
                server_id TEXT NOT NULL REFERENCES servers(id) ON DELETE CASCADE,
                node_id TEXT NOT NULL,
                role TEXT NOT NULL DEFAULT 'member',
                joined_at_ms INTEGER NOT NULL,
                PRIMARY KEY (server_id, node_id)
            );

            CREATE TABLE IF NOT EXISTS local_activity (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                app_active_seconds INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL DEFAULT 0
            );
            ",
        )?;

        // Idempotent column migrations for databases created prior to bugpatch1.
        for ddl in [
            "ALTER TABLE identity ADD COLUMN member_number INTEGER NOT NULL DEFAULT 1",
            "ALTER TABLE identity ADD COLUMN presence_status TEXT NOT NULL DEFAULT 'online'",
            "ALTER TABLE identity ADD COLUMN custom_status TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE identity ADD COLUMN accent_color TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE identity ADD COLUMN platform TEXT NOT NULL DEFAULT 'Mobile'",
            "ALTER TABLE identity ADD COLUMN active_game TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE identity ADD COLUMN badges_json TEXT NOT NULL DEFAULT '[]'",
            "ALTER TABLE identity ADD COLUMN show_hours_badge INTEGER NOT NULL DEFAULT 1",
            "ALTER TABLE identity ADD COLUMN game_playtime_tag TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE identity ADD COLUMN active_server_id TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE identity ADD COLUMN server_tag TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE identity ADD COLUMN server_tag_icon TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN member_number INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE peers ADD COLUMN presence_status TEXT NOT NULL DEFAULT 'offline'",
            "ALTER TABLE peers ADD COLUMN custom_status TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN friend_status TEXT NOT NULL DEFAULT 'none'",
            "ALTER TABLE peers ADD COLUMN accent_color TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN platform TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN active_game TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN badges_json TEXT NOT NULL DEFAULT '[]'",
            "ALTER TABLE peers ADD COLUMN show_hours_badge INTEGER NOT NULL DEFAULT 1",
            "ALTER TABLE peers ADD COLUMN active_hours_tenths INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE peers ADD COLUMN game_playtime_tag TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN active_server_id TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN server_tag TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE peers ADD COLUMN server_tag_icon TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE conversations ADD COLUMN server_id TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE conversations ADD COLUMN channel_order INTEGER NOT NULL DEFAULT 0",
        ] {
            let _ = conn.execute(ddl, []);
        }

        // Upgrade pre-bugpatch1 `conversations` CHECK constraint cleanly without losing rows.
        let conv_sql: Option<String> = conn
            .query_row(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'conversations'",
                [],
                |r| r.get(0),
            )
            .optional()?;
        if let Some(sql) = conv_sql {
            if !sql.contains("server_text") {
                conn.execute_batch(
                    "
                    PRAGMA foreign_keys = OFF;
                    BEGIN IMMEDIATE;
                    CREATE TABLE conversations_v2 (
                        id TEXT PRIMARY KEY,
                        kind TEXT NOT NULL CHECK (kind IN ('dm', 'group', 'server_text', 'server_voice')),
                        title TEXT NOT NULL,
                        topic TEXT NOT NULL DEFAULT '',
                        peer_node_id TEXT NOT NULL DEFAULT '',
                        creator_node_id TEXT NOT NULL,
                        invite_code TEXT NOT NULL DEFAULT '',
                        server_id TEXT NOT NULL DEFAULT '',
                        channel_order INTEGER NOT NULL DEFAULT 0,
                        created_at_ms INTEGER NOT NULL,
                        last_message_at_ms INTEGER NOT NULL,
                        unread_count INTEGER NOT NULL DEFAULT 0
                    );
                    INSERT INTO conversations_v2 (
                        id, kind, title, topic, peer_node_id, creator_node_id, invite_code,
                        server_id, channel_order, created_at_ms, last_message_at_ms, unread_count
                    )
                    SELECT id, kind, title, topic, peer_node_id, creator_node_id, invite_code,
                           COALESCE(server_id, ''), COALESCE(channel_order, 0),
                           created_at_ms, last_message_at_ms, unread_count
                    FROM conversations;
                    DROP TABLE conversations;
                    ALTER TABLE conversations_v2 RENAME TO conversations;
                    COMMIT;
                    PRAGMA foreign_keys = ON;
                    ",
                )?;
            }
        }
        Ok(())
    }

    pub fn allocate_next_member_number(&self) -> Result<u64> {
        let conn = self.conn.lock();
        conn.execute(
            "INSERT OR IGNORE INTO member_sequence (id, next_number) VALUES (1, 1)",
            [],
        )?;
        let current: i64 = conn.query_row(
            "SELECT next_number FROM member_sequence WHERE id = 1",
            [],
            |r| r.get(0),
        )?;
        conn.execute(
            "UPDATE member_sequence SET next_number = next_number + 1 WHERE id = 1",
            [],
        )?;
        Ok(current.max(1) as u64)
    }

    pub fn has_identity(&self) -> Result<bool> {
        let conn = self.conn.lock();
        let count: i64 =
            conn.query_row("SELECT COUNT(*) FROM identity WHERE id = 1", [], |r| r.get(0))?;
        Ok(count > 0)
    }

    pub fn save_identity(&self, profile: &LocalProfile, encrypted_secret_blob: &[u8]) -> Result<()> {
        let conn = self.conn.lock();
        let badges_json = serde_json::to_string(&profile.badges).unwrap_or_else(|_| "[]".to_string());
        conn.execute(
            "
            INSERT INTO identity (
                id, node_id, x25519_pub, member_number, username, display_name, pronouns,
                bio, accent_color, platform, presence_status, custom_status, active_game,
                badges_json, show_hours_badge, game_playtime_tag, active_server_id,
                server_tag, server_tag_icon, avatar_path, banner_path,
                joined_at_ms, updated_at_ms, encrypted_secret_blob
            ) VALUES (1, ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23)
            ON CONFLICT(id) DO UPDATE SET
                node_id = excluded.node_id,
                x25519_pub = excluded.x25519_pub,
                member_number = excluded.member_number,
                username = excluded.username,
                display_name = excluded.display_name,
                pronouns = excluded.pronouns,
                bio = excluded.bio,
                accent_color = excluded.accent_color,
                platform = excluded.platform,
                presence_status = excluded.presence_status,
                custom_status = excluded.custom_status,
                active_game = excluded.active_game,
                badges_json = excluded.badges_json,
                show_hours_badge = excluded.show_hours_badge,
                game_playtime_tag = excluded.game_playtime_tag,
                active_server_id = excluded.active_server_id,
                server_tag = excluded.server_tag,
                server_tag_icon = excluded.server_tag_icon,
                avatar_path = excluded.avatar_path,
                banner_path = excluded.banner_path,
                updated_at_ms = excluded.updated_at_ms,
                encrypted_secret_blob = excluded.encrypted_secret_blob
            ",
            params![
                profile.node_id,
                profile.x25519_pub,
                profile.member_number as i64,
                profile.username,
                profile.display_name,
                profile.pronouns,
                profile.bio,
                profile.accent_color,
                profile.platform,
                profile.presence_status,
                profile.custom_status,
                profile.active_game,
                badges_json,
                if profile.show_hours_badge { 1 } else { 0 },
                profile.game_playtime_tag,
                profile.active_server_id,
                profile.server_tag,
                profile.server_tag_icon,
                profile.avatar_path,
                profile.banner_path,
                profile.joined_at_ms,
                profile.updated_at_ms,
                encrypted_secret_blob,
            ],
        )?;
        Ok(())
    }

    pub fn load_encrypted_secret_blob(&self) -> Result<(LocalProfile, Vec<u8>)> {
        let (active_secs, call_secs) = self.get_total_active_seconds()?;
        let active_hours_tenths = (active_secs + call_secs) / 360;
        let conn = self.conn.lock();
        conn.query_row(
            "
            SELECT node_id, x25519_pub, member_number, username, display_name, pronouns, bio,
                   accent_color, platform, presence_status, custom_status, active_game,
                   badges_json, show_hours_badge, game_playtime_tag, active_server_id,
                   server_tag, server_tag_icon, avatar_path, banner_path,
                   joined_at_ms, updated_at_ms, encrypted_secret_blob
            FROM identity WHERE id = 1
            ",
            [],
            |r| {
                let badges_raw: String = r.get(12)?;
                let profile = LocalProfile {
                    node_id: r.get(0)?,
                    x25519_pub: r.get(1)?,
                    member_number: r.get::<_, i64>(2)?.max(1) as u64,
                    username: r.get(3)?,
                    display_name: r.get(4)?,
                    pronouns: r.get(5)?,
                    bio: r.get(6)?,
                    accent_color: r.get(7)?,
                    platform: r.get(8)?,
                    presence_status: r.get(9)?,
                    custom_status: r.get(10)?,
                    active_game: r.get(11)?,
                    badges: parse_badges_json(&badges_raw),
                    show_hours_badge: r.get::<_, i64>(13)? > 0,
                    active_hours_tenths,
                    game_playtime_tag: r.get(14)?,
                    active_server_id: r.get(15)?,
                    server_tag: r.get(16)?,
                    server_tag_icon: r.get(17)?,
                    avatar_path: r.get(18)?,
                    banner_path: r.get(19)?,
                    joined_at_ms: r.get(20)?,
                    updated_at_ms: r.get(21)?,
                };
                let blob: Vec<u8> = r.get(22)?;
                Ok((profile, blob))
            },
        )
        .map_err(|e| match e {
            rusqlite::Error::QueryReturnedNoRows => {
                LibreChatError::NotFound("local identity not initialized".into())
            }
            other => LibreChatError::Database(other),
        })
    }

    pub fn get_local_profile(&self) -> Result<Option<LocalProfile>> {
        let (active_secs, call_secs) = self.get_total_active_seconds()?;
        let active_hours_tenths = (active_secs + call_secs) / 360;
        let conn = self.conn.lock();
        conn.query_row(
            "
            SELECT node_id, x25519_pub, member_number, username, display_name, pronouns, bio,
                   accent_color, platform, presence_status, custom_status, active_game,
                   badges_json, show_hours_badge, game_playtime_tag, active_server_id,
                   server_tag, server_tag_icon, avatar_path, banner_path,
                   joined_at_ms, updated_at_ms
            FROM identity WHERE id = 1
            ",
            [],
            |r| {
                let badges_raw: String = r.get(12)?;
                Ok(LocalProfile {
                    node_id: r.get(0)?,
                    x25519_pub: r.get(1)?,
                    member_number: r.get::<_, i64>(2)?.max(1) as u64,
                    username: r.get(3)?,
                    display_name: r.get(4)?,
                    pronouns: r.get(5)?,
                    bio: r.get(6)?,
                    accent_color: r.get(7)?,
                    platform: r.get(8)?,
                    presence_status: r.get(9)?,
                    custom_status: r.get(10)?,
                    active_game: r.get(11)?,
                    badges: parse_badges_json(&badges_raw),
                    show_hours_badge: r.get::<_, i64>(13)? > 0,
                    active_hours_tenths,
                    game_playtime_tag: r.get(14)?,
                    active_server_id: r.get(15)?,
                    server_tag: r.get(16)?,
                    server_tag_icon: r.get(17)?,
                    avatar_path: r.get(18)?,
                    banner_path: r.get(19)?,
                    joined_at_ms: r.get(20)?,
                    updated_at_ms: r.get(21)?,
                })
            },
        )
        .optional()
        .map_err(Into::into)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn update_local_profile(
        &self,
        display_name: &str,
        pronouns: &str,
        bio: &str,
        accent_color: &str,
        badges: &[String],
        show_hours_badge: bool,
        game_playtime_tag: &str,
        active_server_id: &str,
        server_tag: &str,
        server_tag_icon: &str,
        avatar_path: &str,
        banner_path: &str,
        updated_at_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        let badges_json = serde_json::to_string(badges).unwrap_or_else(|_| "[]".to_string());
        let rows = conn.execute(
            "
            UPDATE identity SET
                display_name = ?1,
                pronouns = ?2,
                bio = ?3,
                accent_color = ?4,
                badges_json = ?5,
                show_hours_badge = ?6,
                game_playtime_tag = ?7,
                active_server_id = ?8,
                server_tag = ?9,
                server_tag_icon = ?10,
                avatar_path = ?11,
                banner_path = ?12,
                updated_at_ms = ?13
            WHERE id = 1
            ",
            params![
                display_name,
                pronouns,
                bio,
                accent_color,
                badges_json,
                if show_hours_badge { 1 } else { 0 },
                game_playtime_tag,
                active_server_id,
                server_tag,
                server_tag_icon,
                avatar_path,
                banner_path,
                updated_at_ms
            ],
        )?;
        if rows == 0 {
            return Err(LibreChatError::NotFound("no local profile to update".into()));
        }
        Ok(())
    }

    pub fn update_local_presence(
        &self,
        presence_status: &str,
        custom_status: &str,
        active_game: &str,
        platform: &str,
        updated_at_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        let rows = conn.execute(
            "
            UPDATE identity SET
                presence_status = ?1,
                custom_status = ?2,
                active_game = ?3,
                platform = ?4,
                updated_at_ms = ?5
            WHERE id = 1
            ",
            params![presence_status, custom_status, active_game, platform, updated_at_ms],
        )?;
        if rows == 0 {
            return Err(LibreChatError::NotFound("no local profile to update presence".into()));
        }
        Ok(())
    }

    pub fn upsert_peer(&self, peer: &PeerRecord) -> Result<()> {
        let existing_num: Option<i64> = {
            let conn = self.conn.lock();
            conn.query_row(
                "SELECT member_number FROM peers WHERE node_id = ?1",
                params![peer.node_id],
                |r| r.get(0),
            )
            .optional()?
        };
        let assigned_num = match existing_num {
            Some(n) if n > 0 => n as u64,
            _ => {
                if peer.member_number > 0 {
                    peer.member_number
                } else {
                    self.allocate_next_member_number()?
                }
            }
        };

        let conn = self.conn.lock();
        let norm_friend = if peer.friend_status.is_empty() {
            "none"
        } else {
            peer.friend_status.as_str()
        };
        let badges_json = serde_json::to_string(&peer.badges).unwrap_or_else(|_| "[]".to_string());
        conn.execute(
            "
            INSERT INTO peers (
                node_id, x25519_pub, member_number, username, display_name, pronouns, bio,
                accent_color, platform, presence_status, custom_status, active_game,
                badges_json, show_hours_badge, active_hours_tenths, game_playtime_tag,
                active_server_id, server_tag, server_tag_icon,
                avatar_path, banner_path,
                joined_at_ms, last_seen_ms, relay_url, is_trusted, friend_status
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, 1, ?25)
            ON CONFLICT(node_id) DO UPDATE SET
                x25519_pub = CASE WHEN excluded.x25519_pub != '' THEN excluded.x25519_pub ELSE peers.x25519_pub END,
                member_number = CASE WHEN peers.member_number > 0 THEN peers.member_number ELSE excluded.member_number END,
                username = CASE WHEN excluded.username != '' THEN excluded.username ELSE peers.username END,
                display_name = CASE WHEN excluded.display_name != '' THEN excluded.display_name ELSE peers.display_name END,
                pronouns = excluded.pronouns,
                bio = excluded.bio,
                accent_color = CASE WHEN excluded.accent_color != '' THEN excluded.accent_color ELSE peers.accent_color END,
                platform = CASE WHEN excluded.platform != '' THEN excluded.platform ELSE peers.platform END,
                presence_status = CASE WHEN excluded.presence_status != '' THEN excluded.presence_status ELSE peers.presence_status END,
                custom_status = excluded.custom_status,
                active_game = excluded.active_game,
                badges_json = CASE WHEN excluded.badges_json != '[]' THEN excluded.badges_json ELSE peers.badges_json END,
                show_hours_badge = excluded.show_hours_badge,
                active_hours_tenths = CASE WHEN excluded.active_hours_tenths > 0 THEN excluded.active_hours_tenths ELSE peers.active_hours_tenths END,
                game_playtime_tag = excluded.game_playtime_tag,
                active_server_id = excluded.active_server_id,
                server_tag = excluded.server_tag,
                server_tag_icon = excluded.server_tag_icon,
                avatar_path = CASE WHEN excluded.avatar_path != '' THEN excluded.avatar_path ELSE peers.avatar_path END,
                banner_path = CASE WHEN excluded.banner_path != '' THEN excluded.banner_path ELSE peers.banner_path END,
                joined_at_ms = CASE WHEN excluded.joined_at_ms > 0 THEN excluded.joined_at_ms ELSE peers.joined_at_ms END,
                last_seen_ms = excluded.last_seen_ms,
                relay_url = CASE WHEN excluded.relay_url != '' THEN excluded.relay_url ELSE peers.relay_url END,
                friend_status = CASE WHEN peers.friend_status = 'none' AND excluded.friend_status != 'none' THEN excluded.friend_status ELSE peers.friend_status END
            ",
            params![
                peer.node_id,
                peer.x25519_pub,
                assigned_num as i64,
                peer.username,
                peer.display_name,
                peer.pronouns,
                peer.bio,
                peer.accent_color,
                peer.platform,
                peer.presence_status,
                peer.custom_status,
                peer.active_game,
                badges_json,
                if peer.show_hours_badge { 1 } else { 0 },
                peer.active_hours_tenths as i64,
                peer.game_playtime_tag,
                peer.active_server_id,
                peer.server_tag,
                peer.server_tag_icon,
                peer.avatar_path,
                peer.banner_path,
                peer.joined_at_ms,
                peer.last_seen_ms,
                peer.relay_url,
                norm_friend,
            ],
        )?;
        Ok(())
    }

    pub fn update_peer_friend_status(&self, node_id: &str, friend_status: &str) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "UPDATE peers SET friend_status = ?2 WHERE node_id = ?1",
            params![node_id, friend_status],
        )?;
        Ok(())
    }

    pub fn get_peer_friend_status(&self, node_id: &str) -> Result<String> {
        let conn = self.conn.lock();
        let st: Option<String> = conn
            .query_row(
                "SELECT friend_status FROM peers WHERE node_id = ?1",
                params![node_id],
                |r| r.get(0),
            )
            .optional()?;
        Ok(st.unwrap_or_else(|| "none".to_string()))
    }

    pub fn update_peer_presence(
        &self,
        node_id: &str,
        presence_status: &str,
        custom_status: &str,
        platform: &str,
        active_game: &str,
        last_seen_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            UPDATE peers SET
                presence_status = ?2,
                custom_status = ?3,
                platform = CASE WHEN ?4 != '' THEN ?4 ELSE platform END,
                active_game = ?5,
                last_seen_ms = ?6
            WHERE node_id = ?1
            ",
            params![node_id, presence_status, custom_status, platform, active_game, last_seen_ms],
        )?;
        Ok(())
    }

    pub fn get_peer(&self, node_id: &str) -> Result<Option<PeerRecord>> {
        let conn = self.conn.lock();
        conn.query_row(
            "
            SELECT p.node_id, p.x25519_pub, p.member_number, p.username, p.display_name,
                   p.pronouns, p.bio, p.accent_color, p.platform,
                   p.presence_status, p.custom_status, p.active_game,
                   p.badges_json, p.show_hours_badge, p.active_hours_tenths, p.game_playtime_tag,
                   p.active_server_id, p.server_tag, p.server_tag_icon,
                   p.avatar_path, p.banner_path, p.joined_at_ms, p.last_seen_ms, p.relay_url,
                   EXISTS(SELECT 1 FROM blocked_peers bp WHERE bp.node_id = p.node_id) AS is_blocked,
                   p.friend_status
            FROM peers p WHERE p.node_id = ?1
            ",
            params![node_id],
            |r| row_to_peer_record(r),
        )
        .optional()
        .map_err(Into::into)
    }

    pub fn list_peers(&self) -> Result<Vec<PeerRecord>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT p.node_id, p.x25519_pub, p.member_number, p.username, p.display_name,
                   p.pronouns, p.bio, p.accent_color, p.platform,
                   p.presence_status, p.custom_status, p.active_game,
                   p.badges_json, p.show_hours_badge, p.active_hours_tenths, p.game_playtime_tag,
                   p.active_server_id, p.server_tag, p.server_tag_icon,
                   p.avatar_path, p.banner_path, p.joined_at_ms, p.last_seen_ms, p.relay_url,
                   EXISTS(SELECT 1 FROM blocked_peers bp WHERE bp.node_id = p.node_id) AS is_blocked,
                   p.friend_status
            FROM peers p
            ORDER BY CASE p.friend_status
                WHEN 'incoming_pending' THEN 0
                WHEN 'friends' THEN 1
                WHEN 'outgoing_pending' THEN 2
                ELSE 3
            END, p.last_seen_ms DESC, p.display_name ASC
            ",
        )?;
        let rows = stmt.query_map([], row_to_peer_record)?;
        let mut peers = Vec::new();
        for row in rows {
            peers.push(row?);
        }
        Ok(peers)
    }

    pub fn block_peer(&self, node_id: &str, reason: &str, blocked_at_ms: i64) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO blocked_peers (node_id, reason, blocked_at_ms)
            VALUES (?1, ?2, ?3)
            ON CONFLICT(node_id) DO UPDATE SET
                reason = excluded.reason,
                blocked_at_ms = excluded.blocked_at_ms
            ",
            params![node_id, reason, blocked_at_ms],
        )?;
        conn.execute(
            "UPDATE peers SET presence_status = 'offline' WHERE node_id = ?1",
            params![node_id],
        )?;
        Ok(())
    }

    pub fn unblock_peer(&self, node_id: &str) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute("DELETE FROM blocked_peers WHERE node_id = ?1", params![node_id])?;
        Ok(())
    }

    pub fn is_peer_blocked(&self, node_id: &str) -> Result<bool> {
        let conn = self.conn.lock();
        let cnt: i64 = conn.query_row(
            "SELECT COUNT(*) FROM blocked_peers WHERE node_id = ?1",
            params![node_id],
            |r| r.get(0),
        )?;
        Ok(cnt > 0)
    }

    pub fn list_blocked_node_ids(&self) -> Result<Vec<String>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare("SELECT node_id FROM blocked_peers")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn list_blocked_peers(&self) -> Result<Vec<BlockedPeerRecord>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT bp.node_id,
                   COALESCE(p.username, substr(bp.node_id, 1, 8)),
                   COALESCE(p.display_name, substr(bp.node_id, 1, 8)),
                   bp.reason,
                   bp.blocked_at_ms
            FROM blocked_peers bp
            LEFT JOIN peers p ON p.node_id = bp.node_id
            ORDER BY bp.blocked_at_ms DESC
            ",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(BlockedPeerRecord {
                node_id: r.get(0)?,
                username: r.get(1)?,
                display_name: r.get(2)?,
                reason: r.get(3)?,
                blocked_at_ms: r.get(4)?,
            })
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn ensure_dm_conversation(
        &self,
        local_node_id: &str,
        peer_node_id: &str,
        title: &str,
        now_ms: i64,
    ) -> Result<String> {
        let conv_id = canonical_dm_id(local_node_id, peer_node_id);
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO conversations (
                id, kind, title, topic, peer_node_id, creator_node_id, invite_code, created_at_ms, last_message_at_ms
            ) VALUES (?1, 'dm', ?2, 'End-to-end encrypted DM', ?3, ?4, '', ?5, ?5)
            ON CONFLICT(id) DO UPDATE SET
                title = CASE WHEN excluded.title != '' THEN excluded.title ELSE conversations.title END
            ",
            params![conv_id, title, peer_node_id, local_node_id, now_ms],
        )?;
        conn.execute(
            "INSERT OR IGNORE INTO conversation_members (conversation_id, node_id, role, joined_at_ms) VALUES (?1, ?2, 'owner', ?3)",
            params![conv_id, local_node_id, now_ms],
        )?;
        conn.execute(
            "INSERT OR IGNORE INTO conversation_members (conversation_id, node_id, role, joined_at_ms) VALUES (?1, ?2, 'member', ?3)",
            params![conv_id, peer_node_id, now_ms],
        )?;
        Ok(conv_id)
    }

    pub fn create_group_conversation(
        &self,
        conversation_id: &str,
        title: &str,
        topic: &str,
        creator_node_id: &str,
        invite_code: &str,
        member_node_ids: &[String],
        now_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO conversations (
                id, kind, title, topic, peer_node_id, creator_node_id, invite_code, created_at_ms, last_message_at_ms
            ) VALUES (?1, 'group', ?2, ?3, '', ?4, ?5, ?6, ?6)
            ON CONFLICT(id) DO UPDATE SET
                title = excluded.title,
                topic = excluded.topic,
                invite_code = CASE WHEN excluded.invite_code != '' THEN excluded.invite_code ELSE conversations.invite_code END
            ",
            params![conversation_id, title, topic, creator_node_id, invite_code, now_ms],
        )?;
        for member in member_node_ids {
            let role = if member == creator_node_id { "owner" } else { "member" };
            conn.execute(
                "INSERT OR IGNORE INTO conversation_members (conversation_id, node_id, role, joined_at_ms) VALUES (?1, ?2, ?3, ?4)",
                params![conversation_id, member, role, now_ms],
            )?;
        }
        Ok(())
    }

    pub fn list_conversation_members(&self, conversation_id: &str) -> Result<Vec<String>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "SELECT node_id FROM conversation_members WHERE conversation_id = ?1",
        )?;
        let rows = stmt.query_map(params![conversation_id], |r| r.get::<_, String>(0))?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn list_conversations(&self) -> Result<Vec<ConversationSummary>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT
                c.id,
                c.kind,
                c.title,
                c.topic,
                c.peer_node_id,
                c.invite_code,
                c.server_id,
                c.channel_order,
                (SELECT COUNT(*) FROM conversation_members cm WHERE cm.conversation_id = c.id) AS member_count,
                COALESCE((SELECT m.body FROM messages m WHERE m.conversation_id = c.id ORDER BY m.created_at_ms DESC LIMIT 1), '') AS last_preview,
                c.last_message_at_ms,
                c.unread_count
            FROM conversations c
            ORDER BY c.last_message_at_ms DESC
            ",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(ConversationSummary {
                id: r.get(0)?,
                kind: r.get(1)?,
                title: r.get(2)?,
                topic: r.get(3)?,
                peer_node_id: r.get(4)?,
                invite_code: r.get(5)?,
                server_id: r.get(6)?,
                channel_order: r.get(7)?,
                member_count: r.get(8)?,
                last_message_preview: r.get(9)?,
                last_message_at_ms: r.get(10)?,
                unread_count: r.get(11)?,
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn insert_message(
        &self,
        id: &str,
        conversation_id: &str,
        sender_node_id: &str,
        reply_to_id: Option<&str>,
        body: &str,
        kind: &str,
        media_transfer_id: Option<&str>,
        status: &str,
        created_at_ms: i64,
        increment_unread: bool,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT OR IGNORE INTO messages (
                id, conversation_id, sender_node_id, reply_to_id, body, kind, media_transfer_id, status, created_at_ms
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
            ",
            params![
                id,
                conversation_id,
                sender_node_id,
                reply_to_id,
                body,
                kind,
                media_transfer_id,
                status,
                created_at_ms,
            ],
        )?;
        let unread_delta = if increment_unread { 1 } else { 0 };
        conn.execute(
            "
            UPDATE conversations SET
                last_message_at_ms = MAX(last_message_at_ms, ?2),
                unread_count = unread_count + ?3
            WHERE id = ?1
            ",
            params![conversation_id, created_at_ms, unread_delta],
        )?;
        Ok(())
    }

    pub fn get_hide_ip(&self) -> Result<bool> {
        let conn = self.conn.lock();
        let val: Option<String> = conn
            .query_row(
                "SELECT value FROM app_settings WHERE key = 'hide_ip'",
                [],
                |r| r.get(0),
            )
            .optional()?;
        Ok(match val.as_deref() {
            Some("0") | Some("false") => false,
            _ => true,
        })
    }

    pub fn set_hide_ip(&self, enabled: bool) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "INSERT INTO app_settings (key, value) VALUES ('hide_ip', ?1)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![if enabled { "1" } else { "0" }],
        )?;
        Ok(())
    }

    /// Return `(sender_node_id, conversation_id, kind, media_transfer_id)` for ownership checks.
    pub fn get_message_owner_info(
        &self,
        message_id: &str,
    ) -> Result<Option<(String, String, String, Option<String>)>> {
        let conn = self.conn.lock();
        conn.query_row(
            "SELECT sender_node_id, conversation_id, kind, media_transfer_id FROM messages WHERE id = ?1",
            params![message_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
        )
        .optional()
        .map_err(Into::into)
    }

    /// Return `(kind, body, Option<(local_path, file_name, mime_type)>)` for forwarding.
    pub fn get_message_for_forward(
        &self,
        message_id: &str,
    ) -> Result<Option<(String, String, Option<(String, String, String)>)>> {
        let conn = self.conn.lock();
        conn.query_row(
            "
            SELECT m.kind, m.body, ft.local_path, ft.file_name, ft.mime_type
            FROM messages m
            LEFT JOIN file_transfers ft ON ft.id = m.media_transfer_id
            WHERE m.id = ?1
            ",
            params![message_id],
            |r| {
                let kind: String = r.get(0)?;
                let body: String = r.get(1)?;
                let path: Option<String> = r.get(2)?;
                let fname: Option<String> = r.get(3)?;
                let mime: Option<String> = r.get(4)?;
                let media = match (path, fname, mime) {
                    (Some(p), Some(f), Some(mt)) if !p.is_empty() => Some((p, f, mt)),
                    _ => None,
                };
                Ok((kind, body, media))
            },
        )
        .optional()
        .map_err(Into::into)
    }

    /// Tombstone a message in SQLite, drop reactions, remove `file_transfers` row,
    /// and return any cached `local_path` (for disk cleanup).
    pub fn wipe_deleted_message(
        &self,
        message_id: &str,
        delete_attachment: bool,
        deleted_at_ms: i64,
    ) -> Result<Option<String>> {
        let conn = self.conn.lock();
        let transfer_info: Option<(String, String)> = conn
            .query_row(
                "
                SELECT ft.id, ft.local_path
                FROM messages m
                JOIN file_transfers ft ON ft.id = m.media_transfer_id
                WHERE m.id = ?1
                ",
                params![message_id],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;

        conn.execute("DELETE FROM reactions WHERE message_id = ?1", params![message_id])?;
        conn.execute(
            "
            UPDATE messages SET
                body = 'Message deleted',
                kind = 'deleted',
                reply_to_id = NULL,
                media_transfer_id = NULL,
                edited_at_ms = ?2
            WHERE id = ?1
            ",
            params![message_id, deleted_at_ms],
        )?;

        if delete_attachment {
            if let Some((ft_id, local_path)) = transfer_info {
                conn.execute("DELETE FROM file_transfers WHERE id = ?1", params![ft_id])?;
                return Ok(Some(local_path));
            }
        }
        Ok(None)
    }

    pub fn queue_outbound_tombstone(
        &self,
        target_node_id: &str,
        message_id: &str,
        payload_blob: &[u8],
        created_at_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT OR REPLACE INTO outbound_tombstones (target_node_id, message_id, payload_blob, created_at_ms)
            VALUES (?1, ?2, ?3, ?4)
            ",
            params![target_node_id, message_id, payload_blob, created_at_ms],
        )?;
        Ok(())
    }

    pub fn list_outbound_tombstones_for_peer(&self, target_node_id: &str) -> Result<Vec<(i64, Vec<u8>)>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "SELECT id, payload_blob FROM outbound_tombstones WHERE target_node_id = ?1 ORDER BY created_at_ms ASC",
        )?;
        let rows = stmt.query_map(params![target_node_id], |r| Ok((r.get(0)?, r.get(1)?)))?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn remove_outbound_tombstone(&self, row_id: i64) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute("DELETE FROM outbound_tombstones WHERE id = ?1", params![row_id])?;
        Ok(())
    }

    pub fn queue_outbound_frame(
        &self,
        target_node_id: &str,
        message_id: &str,
        conversation_id: &str,
        update_status: bool,
        payload_blob: &[u8],
        created_at_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT OR REPLACE INTO outbound_frames (
                target_node_id, message_id, conversation_id, update_status, payload_blob, created_at_ms
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6)
            ",
            params![
                target_node_id,
                message_id,
                conversation_id,
                if update_status { 1 } else { 0 },
                payload_blob,
                created_at_ms,
            ],
        )?;
        Ok(())
    }

    pub fn list_outbound_frames_for_peer(
        &self,
        target_node_id: &str,
    ) -> Result<Vec<(i64, String, String, bool, Vec<u8>)>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT id, message_id, conversation_id, update_status, payload_blob
            FROM outbound_frames
            WHERE target_node_id = ?1
            ORDER BY created_at_ms ASC
            ",
        )?;
        let rows = stmt.query_map(params![target_node_id], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, i64>(3)? > 0,
                r.get::<_, Vec<u8>>(4)?,
            ))
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn list_outbound_frame_targets(&self) -> Result<Vec<String>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT DISTINCT target_node_id FROM outbound_frames
            UNION
            SELECT DISTINCT target_node_id FROM outbound_tombstones
            ",
        )?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn remove_outbound_frame(&self, row_id: i64) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute("DELETE FROM outbound_frames WHERE id = ?1", params![row_id])?;
        Ok(())
    }

    pub fn mark_conversation_read(&self, conversation_id: &str) -> Result<Option<String>> {
        let conn = self.conn.lock();
        conn.execute(
            "UPDATE conversations SET unread_count = 0 WHERE id = ?1",
            params![conversation_id],
        )?;
        conn.execute(
            "UPDATE messages SET status = 'read' WHERE conversation_id = ?1 AND status = 'delivered'",
            params![conversation_id],
        )?;
        let last_id = conn
            .query_row(
                "SELECT id FROM messages WHERE conversation_id = ?1 ORDER BY created_at_ms DESC LIMIT 1",
                params![conversation_id],
                |r| r.get::<_, String>(0),
            )
            .optional()?;
        Ok(last_id)
    }

    pub fn update_message_status(&self, message_id: &str, status: &str) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "UPDATE messages SET status = ?2 WHERE id = ?1",
            params![message_id, status],
        )?;
        Ok(())
    }

    pub fn mark_message_pending_if_sending(&self, message_id: &str) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "UPDATE messages SET status = 'pending' WHERE id = ?1 AND status = 'sending'",
            params![message_id],
        )?;
        Ok(())
    }

    pub fn toggle_reaction(
        &self,
        message_id: &str,
        reactor_node_id: &str,
        emoji: &str,
        now_ms: i64,
    ) -> Result<bool> {
        let conn = self.conn.lock();
        let exists: i64 = conn.query_row(
            "SELECT COUNT(*) FROM reactions WHERE message_id = ?1 AND reactor_node_id = ?2 AND emoji = ?3",
            params![message_id, reactor_node_id, emoji],
            |r| r.get(0),
        )?;
        if exists > 0 {
            conn.execute(
                "DELETE FROM reactions WHERE message_id = ?1 AND reactor_node_id = ?2 AND emoji = ?3",
                params![message_id, reactor_node_id, emoji],
            )?;
            Ok(false)
        } else {
            conn.execute(
                "INSERT INTO reactions (message_id, reactor_node_id, emoji, created_at_ms) VALUES (?1, ?2, ?3, ?4)",
                params![message_id, reactor_node_id, emoji, now_ms],
            )?;
            Ok(true)
        }
    }

    pub fn set_reaction_from_peer(
        &self,
        message_id: &str,
        reactor_node_id: &str,
        emoji: &str,
        added: bool,
        now_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        if added {
            conn.execute(
                "INSERT OR IGNORE INTO reactions (message_id, reactor_node_id, emoji, created_at_ms) VALUES (?1, ?2, ?3, ?4)",
                params![message_id, reactor_node_id, emoji, now_ms],
            )?;
        } else {
            conn.execute(
                "DELETE FROM reactions WHERE message_id = ?1 AND reactor_node_id = ?2 AND emoji = ?3",
                params![message_id, reactor_node_id, emoji],
            )?;
        }
        Ok(())
    }

    pub fn list_messages(
        &self,
        conversation_id: &str,
        local_node_id: &str,
        limit: i64,
    ) -> Result<Vec<MessageRecord>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT
                m.id,
                m.conversation_id,
                m.sender_node_id,
                COALESCE(p.display_name, i.display_name, substr(m.sender_node_id, 1, 8)) AS sender_name,
                COALESCE(p.platform, i.platform, '') AS sender_platform,
                COALESCE(p.server_tag, i.server_tag, '') AS sender_server_tag,
                COALESCE(p.server_tag_icon, i.server_tag_icon, '') AS sender_server_tag_icon,
                COALESCE(p.badges_json, i.badges_json, '[]') AS sender_badges_json,
                COALESCE(p.accent_color, i.accent_color, '') AS sender_accent_color,
                m.reply_to_id,
                (SELECT rm.body FROM messages rm WHERE rm.id = m.reply_to_id) AS reply_preview,
                m.body,
                m.kind,
                m.status,
                m.media_transfer_id,
                ft.file_name,
                ft.mime_type,
                ft.total_bytes,
                ft.bytes_transferred,
                ft.status,
                ft.local_path,
                m.created_at_ms,
                EXISTS(SELECT 1 FROM blocked_peers bp WHERE bp.node_id = m.sender_node_id) AS is_sender_blocked
            FROM messages m
            LEFT JOIN peers p ON p.node_id = m.sender_node_id
            LEFT JOIN identity i ON i.node_id = m.sender_node_id
            LEFT JOIN file_transfers ft ON ft.id = m.media_transfer_id
            WHERE m.conversation_id = ?1
            ORDER BY m.created_at_ms DESC
            LIMIT ?2
            ",
        )?;
        let rows = stmt.query_map(params![conversation_id, limit], |r| {
            let badges_raw: String = r.get(7)?;
            Ok(MessageRecord {
                id: r.get(0)?,
                conversation_id: r.get(1)?,
                sender_node_id: r.get(2)?,
                sender_name: r.get(3)?,
                sender_platform: r.get(4)?,
                sender_server_tag: r.get(5)?,
                sender_server_tag_icon: r.get(6)?,
                sender_badges: parse_badges_json(&badges_raw),
                sender_accent_color: r.get(8)?,
                reply_to_id: r.get(9)?,
                reply_preview: r.get(10)?,
                body: r.get(11)?,
                kind: r.get(12)?,
                status: r.get(13)?,
                media_transfer_id: r.get(14)?,
                file_name: r.get(15)?,
                mime_type: r.get(16)?,
                total_bytes: r.get(17)?,
                bytes_transferred: r.get(18)?,
                transfer_status: r.get(19)?,
                local_path: r.get(20)?,
                created_at_ms: r.get(21)?,
                reactions: Vec::new(),
                is_sender_blocked: r.get::<_, i64>(22)? > 0,
            })
        })?;
        let mut messages = Vec::new();
        for row in rows {
            messages.push(row?);
        }
        messages.reverse();

        let mut react_stmt = conn.prepare(
            "
            SELECT emoji, COUNT(*) AS cnt,
                   MAX(CASE WHEN reactor_node_id = ?2 THEN 1 ELSE 0 END) AS mine
            FROM reactions
            WHERE message_id = ?1
            GROUP BY emoji
            ORDER BY MIN(created_at_ms) ASC
            ",
        )?;
        for msg in &mut messages {
            if msg.kind == "deleted" || msg.is_sender_blocked {
                continue;
            }
            let react_rows = react_stmt.query_map(params![msg.id, local_node_id], |r| {
                Ok(ReactionSummary {
                    emoji: r.get(0)?,
                    count: r.get(1)?,
                    reacted_by_me: r.get::<_, i64>(2)? > 0,
                })
            })?;
            for rr in react_rows {
                msg.reactions.push(rr?);
            }
        }
        Ok(messages)
    }

    pub fn upsert_file_transfer(&self, ft: &FileTransferRecord) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO file_transfers (
                id, conversation_id, message_id, file_name, mime_type, total_bytes,
                chunk_size, total_chunks, blake3_hash, local_path, direction, status,
                bytes_transferred, bitmap_blob, created_at_ms
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15)
            ON CONFLICT(id) DO UPDATE SET
                status = excluded.status,
                bytes_transferred = excluded.bytes_transferred,
                bitmap_blob = excluded.bitmap_blob,
                local_path = excluded.local_path
            ",
            params![
                ft.id,
                ft.conversation_id,
                ft.message_id,
                ft.file_name,
                ft.mime_type,
                ft.total_bytes as i64,
                ft.chunk_size as i64,
                ft.total_chunks as i64,
                ft.blake3_hash,
                ft.local_path,
                ft.direction,
                ft.status,
                ft.bytes_transferred as i64,
                ft.bitmap_blob,
                ft.created_at_ms,
            ],
        )?;
        Ok(())
    }

    pub fn get_file_transfer(&self, transfer_id: &str) -> Result<Option<FileTransferRecord>> {
        let conn = self.conn.lock();
        conn.query_row(
            "
            SELECT id, conversation_id, message_id, file_name, mime_type, total_bytes,
                   chunk_size, total_chunks, blake3_hash, local_path, direction, status,
                   bytes_transferred, bitmap_blob, created_at_ms
            FROM file_transfers WHERE id = ?1
            ",
            params![transfer_id],
            |r| {
                Ok(FileTransferRecord {
                    id: r.get(0)?,
                    conversation_id: r.get(1)?,
                    message_id: r.get(2)?,
                    file_name: r.get(3)?,
                    mime_type: r.get(4)?,
                    total_bytes: r.get::<_, i64>(5)? as u64,
                    chunk_size: r.get::<_, i64>(6)? as u32,
                    total_chunks: r.get::<_, i64>(7)? as u32,
                    blake3_hash: r.get(8)?,
                    local_path: r.get(9)?,
                    direction: r.get(10)?,
                    status: r.get(11)?,
                    bytes_transferred: r.get::<_, i64>(12)? as u64,
                    bitmap_blob: r.get(13)?,
                    created_at_ms: r.get(14)?,
                })
            },
        )
        .optional()
        .map_err(Into::into)
    }

    pub fn list_incomplete_recv_transfers(&self) -> Result<Vec<FileTransferRecord>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT id, conversation_id, message_id, file_name, mime_type, total_bytes,
                   chunk_size, total_chunks, blake3_hash, local_path, direction, status,
                   bytes_transferred, bitmap_blob, created_at_ms
            FROM file_transfers
            WHERE direction = 'recv' AND status != 'completed'
            ",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(FileTransferRecord {
                id: r.get(0)?,
                conversation_id: r.get(1)?,
                message_id: r.get(2)?,
                file_name: r.get(3)?,
                mime_type: r.get(4)?,
                total_bytes: r.get::<_, i64>(5)? as u64,
                chunk_size: r.get::<_, i64>(6)? as u32,
                total_chunks: r.get::<_, i64>(7)? as u32,
                blake3_hash: r.get(8)?,
                local_path: r.get(9)?,
                direction: r.get(10)?,
                status: r.get(11)?,
                bytes_transferred: r.get::<_, i64>(12)? as u64,
                bitmap_blob: r.get(13)?,
                created_at_ms: r.get(14)?,
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn record_call_log(
        &self,
        id: &str,
        conversation_id: &str,
        started_at_ms: i64,
        ended_at_ms: Option<i64>,
        had_video: bool,
        participant_count: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO call_logs (id, conversation_id, started_at_ms, ended_at_ms, had_video, participant_count)
            VALUES (?1, ?2, ?3, ?4, ?5, ?6)
            ON CONFLICT(id) DO UPDATE SET
                ended_at_ms = excluded.ended_at_ms,
                had_video = MAX(call_logs.had_video, excluded.had_video),
                participant_count = MAX(call_logs.participant_count, excluded.participant_count)
            ",
            params![
                id,
                conversation_id,
                started_at_ms,
                ended_at_ms,
                if had_video { 1 } else { 0 },
                participant_count
            ],
        )?;
        Ok(())
    }

    pub fn record_app_active_seconds(&self, delta_seconds: u64, now_ms: i64) -> Result<u64> {
        let conn = self.conn.lock();
        conn.execute(
            "INSERT OR IGNORE INTO local_activity (id, app_active_seconds, updated_at_ms) VALUES (1, 0, ?1)",
            params![now_ms],
        )?;
        if delta_seconds > 0 {
            conn.execute(
                "UPDATE local_activity SET app_active_seconds = app_active_seconds + ?1, updated_at_ms = ?2 WHERE id = 1",
                params![delta_seconds as i64, now_ms],
            )?;
        }
        let total: i64 = conn.query_row(
            "SELECT app_active_seconds FROM local_activity WHERE id = 1",
            [],
            |r| r.get(0),
        )?;
        Ok(total.max(0) as u64)
    }

    pub fn get_total_active_seconds(&self) -> Result<(u64, u64)> {
        let conn = self.conn.lock();
        let app_secs: i64 = conn
            .query_row(
                "SELECT COALESCE((SELECT app_active_seconds FROM local_activity WHERE id = 1), 0)",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let call_ms: i64 = conn
            .query_row(
                "SELECT COALESCE(SUM(MAX(0, COALESCE(ended_at_ms, started_at_ms) - started_at_ms)), 0) FROM call_logs",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        Ok((app_secs.max(0) as u64, (call_ms.max(0) as u64) / 1000))
    }

    #[allow(clippy::too_many_arguments)]
    pub fn upsert_server(
        &self,
        server_id: &str,
        name: &str,
        description: &str,
        owner_node_id: &str,
        server_tag: &str,
        tag_icon: &str,
        icon_path: &str,
        banner_path: &str,
        invite_token: &str,
        vanity_slug: &str,
        manifest_blob: Option<&[u8]>,
        created_at_ms: i64,
        updated_at_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO servers (
                id, name, description, owner_node_id, server_tag, tag_icon,
                icon_path, banner_path, invite_token, vanity_slug, manifest_blob,
                created_at_ms, updated_at_ms
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)
            ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                description = excluded.description,
                server_tag = excluded.server_tag,
                tag_icon = excluded.tag_icon,
                icon_path = CASE WHEN excluded.icon_path != '' THEN excluded.icon_path ELSE servers.icon_path END,
                banner_path = CASE WHEN excluded.banner_path != '' THEN excluded.banner_path ELSE servers.banner_path END,
                invite_token = CASE WHEN excluded.invite_token != '' THEN excluded.invite_token ELSE servers.invite_token END,
                vanity_slug = excluded.vanity_slug,
                manifest_blob = COALESCE(excluded.manifest_blob, servers.manifest_blob),
                updated_at_ms = excluded.updated_at_ms
            ",
            params![
                server_id,
                name,
                description,
                owner_node_id,
                server_tag,
                tag_icon,
                icon_path,
                banner_path,
                invite_token,
                vanity_slug,
                manifest_blob,
                created_at_ms,
                updated_at_ms,
            ],
        )?;
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub fn upsert_server_channel(
        &self,
        channel_id: &str,
        server_id: &str,
        name: &str,
        topic: &str,
        kind: &str,
        position: i64,
        creator_node_id: &str,
        now_ms: i64,
    ) -> Result<()> {
        let norm_kind = if kind == "server_voice" {
            "server_voice"
        } else {
            "server_text"
        };
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO conversations (
                id, kind, title, topic, peer_node_id, creator_node_id, invite_code,
                server_id, channel_order, created_at_ms, last_message_at_ms
            ) VALUES (?1, ?2, ?3, ?4, '', ?5, '', ?6, ?7, ?8, ?8)
            ON CONFLICT(id) DO UPDATE SET
                kind = excluded.kind,
                title = excluded.title,
                topic = excluded.topic,
                server_id = excluded.server_id,
                channel_order = excluded.channel_order
            ",
            params![
                channel_id,
                norm_kind,
                name,
                topic,
                creator_node_id,
                server_id,
                position,
                now_ms,
            ],
        )?;
        Ok(())
    }

    pub fn upsert_server_member(
        &self,
        server_id: &str,
        node_id: &str,
        role: &str,
        joined_at_ms: i64,
    ) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT INTO server_members (server_id, node_id, role, joined_at_ms)
            VALUES (?1, ?2, ?3, ?4)
            ON CONFLICT(server_id, node_id) DO UPDATE SET
                role = excluded.role
            ",
            params![server_id, node_id, role, joined_at_ms],
        )?;
        Ok(())
    }

    pub fn sync_server_channel_members(&self, server_id: &str) -> Result<()> {
        let conn = self.conn.lock();
        conn.execute(
            "
            INSERT OR IGNORE INTO conversation_members (conversation_id, node_id, role, joined_at_ms)
            SELECT c.id, sm.node_id, sm.role, sm.joined_at_ms
            FROM conversations c
            JOIN server_members sm ON sm.server_id = c.server_id
            WHERE c.server_id = ?1
            ",
            params![server_id],
        )?;
        Ok(())
    }

    pub fn get_server_member_role(&self, server_id: &str, node_id: &str) -> Result<Option<String>> {
        let conn = self.conn.lock();
        conn.query_row(
            "SELECT role FROM server_members WHERE server_id = ?1 AND node_id = ?2",
            params![server_id, node_id],
            |r| r.get(0),
        )
        .optional()
        .map_err(Into::into)
    }

    pub fn list_server_member_ids(&self, server_id: &str) -> Result<Vec<String>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "SELECT node_id FROM server_members WHERE server_id = ?1 ORDER BY joined_at_ms ASC",
        )?;
        let rows = stmt.query_map(params![server_id], |r| r.get::<_, String>(0))?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn get_server_manifest_blob(&self, server_id: &str) -> Result<Option<Vec<u8>>> {
        let conn = self.conn.lock();
        conn.query_row(
            "SELECT manifest_blob FROM servers WHERE id = ?1",
            params![server_id],
            |r| r.get::<_, Option<Vec<u8>>>(0),
        )
        .optional()
        .map(|opt| opt.flatten())
        .map_err(Into::into)
    }

    pub fn get_server(&self, server_id: &str, local_node_id: &str) -> Result<Option<ServerRecord>> {
        let servers = self.list_servers(local_node_id)?;
        Ok(servers.into_iter().find(|s| s.id == server_id))
    }

    pub fn list_servers(&self, local_node_id: &str) -> Result<Vec<ServerRecord>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT id, name, description, owner_node_id, server_tag, tag_icon,
                   icon_path, banner_path, invite_token, vanity_slug,
                   created_at_ms, updated_at_ms
            FROM servers
            ORDER BY updated_at_ms DESC, created_at_ms DESC
            ",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, String>(4)?,
                r.get::<_, String>(5)?,
                r.get::<_, String>(6)?,
                r.get::<_, String>(7)?,
                r.get::<_, String>(8)?,
                r.get::<_, String>(9)?,
                r.get::<_, i64>(10)?,
                r.get::<_, i64>(11)?,
            ))
        })?;
        let mut raw_servers = Vec::new();
        for r in rows {
            raw_servers.push(r?);
        }
        drop(stmt);

        let mut ch_stmt = conn.prepare(
            "
            SELECT c.id, c.server_id, c.title, c.topic, c.kind, c.channel_order,
                   c.unread_count,
                   COALESCE((SELECT m.body FROM messages m WHERE m.conversation_id = c.id ORDER BY m.created_at_ms DESC LIMIT 1), ''),
                   c.last_message_at_ms
            FROM conversations c
            WHERE c.server_id = ?1
            ORDER BY CASE c.kind WHEN 'server_text' THEN 0 ELSE 1 END, c.channel_order ASC, c.created_at_ms ASC
            ",
        )?;
        let mut mb_stmt = conn.prepare(
            "
            SELECT sm.server_id, sm.node_id,
                   COALESCE(p.username, i.username, substr(sm.node_id, 1, 8)),
                   COALESCE(p.display_name, i.display_name, substr(sm.node_id, 1, 8)),
                   COALESCE(p.avatar_path, i.avatar_path, ''),
                   COALESCE(p.presence_status, i.presence_status, 'offline'),
                   COALESCE(p.platform, i.platform, ''),
                   COALESCE(p.active_game, i.active_game, ''),
                   sm.role,
                   sm.joined_at_ms
            FROM server_members sm
            LEFT JOIN peers p ON p.node_id = sm.node_id
            LEFT JOIN identity i ON i.node_id = sm.node_id
            WHERE sm.server_id = ?1
            ORDER BY CASE sm.role WHEN 'owner' THEN 0 WHEN 'admin' THEN 1 WHEN 'moderator' THEN 2 ELSE 3 END, sm.joined_at_ms ASC
            ",
        )?;

        let mut out = Vec::with_capacity(raw_servers.len());
        for (
            id,
            name,
            description,
            owner_node_id,
            server_tag,
            tag_icon,
            icon_path,
            banner_path,
            invite_token,
            vanity_slug,
            created_at_ms,
            updated_at_ms,
        ) in raw_servers
        {
            let ch_rows = ch_stmt.query_map(params![id], |r| {
                Ok(ServerChannelRecord {
                    id: r.get(0)?,
                    server_id: r.get(1)?,
                    name: r.get(2)?,
                    topic: r.get(3)?,
                    kind: r.get(4)?,
                    position: r.get(5)?,
                    unread_count: r.get(6)?,
                    last_message_preview: r.get(7)?,
                    last_message_at_ms: r.get(8)?,
                })
            })?;
            let mut channels = Vec::new();
            for ch in ch_rows {
                channels.push(ch?);
            }

            let mb_rows = mb_stmt.query_map(params![id], |r| {
                Ok(ServerMemberRecord {
                    server_id: r.get(0)?,
                    node_id: r.get(1)?,
                    username: r.get(2)?,
                    display_name: r.get(3)?,
                    avatar_path: r.get(4)?,
                    presence_status: r.get(5)?,
                    platform: r.get(6)?,
                    active_game: r.get(7)?,
                    role: r.get(8)?,
                    joined_at_ms: r.get(9)?,
                })
            })?;
            let mut members = Vec::new();
            let mut my_role = if owner_node_id == local_node_id {
                "owner".to_string()
            } else {
                "member".to_string()
            };
            for mb in mb_rows {
                let m = mb?;
                if m.node_id == local_node_id {
                    my_role = m.role.clone();
                }
                members.push(m);
            }
            let member_count = members.len() as i64;
            out.push(ServerRecord {
                id,
                name,
                description,
                owner_node_id,
                server_tag,
                tag_icon,
                icon_path,
                banner_path,
                invite_token,
                vanity_slug,
                invite_url: String::new(),
                member_count,
                channels,
                members,
                my_role,
                created_at_ms,
                updated_at_ms,
            });
        }
        Ok(out)
    }

    pub fn list_channel_messages_since(
        &self,
        channel_id: &str,
        since_ms: i64,
        limit: i64,
    ) -> Result<Vec<(String, String, String, Option<String>, String, String, i64)>> {
        let conn = self.conn.lock();
        let mut stmt = conn.prepare(
            "
            SELECT m.id, m.conversation_id, m.sender_node_id, m.reply_to_id, m.body, m.kind, m.created_at_ms
            FROM messages m
            WHERE m.conversation_id = ?1 AND m.created_at_ms > ?2 AND m.kind = 'text'
            ORDER BY m.created_at_ms ASC
            LIMIT ?3
            ",
        )?;
        let rows = stmt.query_map(params![channel_id, since_ms, limit], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, Option<String>>(3)?,
                r.get::<_, String>(4)?,
                r.get::<_, String>(5)?,
                r.get::<_, i64>(6)?,
            ))
        })?;
        let mut out = Vec::new();
        for r in rows {
            out.push(r?);
        }
        Ok(out)
    }

    pub fn get_wrapped_stats(&self, local_node_id: &str) -> Result<WrappedStats> {
        let (app_active_seconds, total_call_seconds) = self.get_total_active_seconds()?;
        let conn = self.conn.lock();

        let total_messages_sent: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM messages WHERE sender_node_id = ?1 AND kind != 'deleted'",
                params![local_node_id],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let total_messages_received: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM messages WHERE sender_node_id != ?1 AND kind != 'deleted'",
                params![local_node_id],
                |r| r.get(0),
            )
            .unwrap_or(0);

        let top_friend = conn
            .query_row(
                "
                SELECT p.node_id, p.display_name, p.username, p.avatar_path, COUNT(m.id) AS msg_cnt
                FROM peers p
                JOIN conversations c ON c.kind = 'dm' AND c.peer_node_id = p.node_id
                LEFT JOIN messages m ON m.conversation_id = c.id AND m.kind != 'deleted'
                GROUP BY p.node_id
                ORDER BY msg_cnt DESC, p.last_seen_ms DESC
                LIMIT 1
                ",
                [],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, String>(3)?,
                        r.get::<_, i64>(4)?,
                    ))
                },
            )
            .optional()?
            .unwrap_or_default();

        let longest_call = conn
            .query_row(
                "
                SELECT MAX(0, COALESCE(cl.ended_at_ms, cl.started_at_ms) - cl.started_at_ms) AS dur_ms,
                       COALESCE(c.title, 'Encrypted Voice Call')
                FROM call_logs cl
                LEFT JOIN conversations c ON c.id = cl.conversation_id
                ORDER BY dur_ms DESC
                LIMIT 1
                ",
                [],
                |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)),
            )
            .optional()?
            .unwrap_or((0, String::new()));

        let total_calls_count: i64 = conn
            .query_row("SELECT COUNT(*) FROM call_logs", [], |r| r.get(0))
            .unwrap_or(0);

        let total_bytes_shared: i64 = conn
            .query_row(
                "SELECT COALESCE(SUM(total_bytes), 0) FROM file_transfers WHERE direction = 'send'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let total_bytes_received: i64 = conn
            .query_row(
                "SELECT COALESCE(SUM(bytes_transferred), 0) FROM file_transfers WHERE direction = 'recv'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let total_files_shared: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM file_transfers WHERE direction = 'send'",
                [],
                |r| r.get(0),
            )
            .unwrap_or(0);
        let servers_joined: i64 = conn
            .query_row("SELECT COUNT(*) FROM servers", [], |r| r.get(0))
            .unwrap_or(0);

        // Compute most used emoji offline from local reactions + sent text messages.
        let mut emoji_counts: std::collections::HashMap<String, u64> =
            std::collections::HashMap::new();
        {
            let mut rstmt = conn.prepare(
                "SELECT emoji, COUNT(*) FROM reactions WHERE reactor_node_id = ?1 GROUP BY emoji",
            )?;
            let rrows = rstmt.query_map(params![local_node_id], |r| {
                Ok((r.get::<_, String>(0)?, r.get::<_, i64>(1)?))
            })?;
            for row in rrows {
                if let Ok((em, cnt)) = row {
                    *emoji_counts.entry(em).or_insert(0) += cnt.max(0) as u64;
                }
            }
        }
        {
            let mut mstmt = conn.prepare(
                "SELECT body FROM messages WHERE sender_node_id = ?1 AND kind = 'text' ORDER BY created_at_ms DESC LIMIT 500",
            )?;
            let mrows = mstmt.query_map(params![local_node_id], |r| r.get::<_, String>(0))?;
            for row in mrows {
                if let Ok(body) = row {
                    for ch in body.chars() {
                        if is_emoji_char(ch) {
                            *emoji_counts.entry(ch.to_string()).or_insert(0) += 1;
                        }
                    }
                }
            }
        }
        let (most_used_emoji, most_used_emoji_count) = emoji_counts
            .into_iter()
            .max_by(|a, b| a.1.cmp(&b.1).then_with(|| b.0.cmp(&a.0)))
            .unwrap_or_else(|| (String::new(), 0));

        let member_num: i64 = conn
            .query_row(
                "SELECT COALESCE((SELECT member_number FROM identity WHERE id = 1), 1)",
                [],
                |r| r.get(0),
            )
            .unwrap_or(1);

        let earned_badges = compute_earned_badges(
            member_num.max(1) as u64,
            total_messages_sent.max(0) as u64,
            total_call_seconds,
            total_bytes_shared.max(0) as u64,
            servers_joined.max(0) as u64,
        );

        Ok(WrappedStats {
            total_messages_sent: total_messages_sent.max(0) as u64,
            total_messages_received: total_messages_received.max(0) as u64,
            top_friend_node_id: top_friend.0,
            top_friend_name: top_friend.1,
            top_friend_username: top_friend.2,
            top_friend_avatar_path: top_friend.3,
            top_friend_message_count: top_friend.4.max(0) as u64,
            longest_call_seconds: (longest_call.0.max(0) as u64) / 1000,
            longest_call_title: longest_call.1,
            total_call_seconds,
            total_calls_count: total_calls_count.max(0) as u64,
            app_active_seconds,
            most_used_emoji,
            most_used_emoji_count,
            total_bytes_shared: total_bytes_shared.max(0) as u64,
            total_bytes_received: total_bytes_received.max(0) as u64,
            total_files_shared: total_files_shared.max(0) as u64,
            servers_joined: servers_joined.max(0) as u64,
            earned_badges,
        })
    }
}

fn row_to_peer_record(r: &rusqlite::Row<'_>) -> rusqlite::Result<PeerRecord> {
    let status: String = r.get(9)?;
    let badges_raw: String = r.get(12)?;
    Ok(PeerRecord {
        node_id: r.get(0)?,
        x25519_pub: r.get(1)?,
        member_number: r.get::<_, i64>(2)?.max(0) as u64,
        username: r.get(3)?,
        display_name: r.get(4)?,
        pronouns: r.get(5)?,
        bio: r.get(6)?,
        accent_color: r.get(7)?,
        platform: r.get(8)?,
        presence_status: status.clone(),
        custom_status: r.get(10)?,
        active_game: r.get(11)?,
        badges: parse_badges_json(&badges_raw),
        show_hours_badge: r.get::<_, i64>(13)? > 0,
        active_hours_tenths: r.get::<_, i64>(14)?.max(0) as u64,
        game_playtime_tag: r.get(15)?,
        active_server_id: r.get(16)?,
        server_tag: r.get(17)?,
        server_tag_icon: r.get(18)?,
        avatar_path: r.get(19)?,
        banner_path: r.get(20)?,
        joined_at_ms: r.get(21)?,
        last_seen_ms: r.get(22)?,
        relay_url: r.get(23)?,
        is_online: status != "offline",
        is_blocked: r.get::<_, i64>(24)? > 0,
        friend_status: r.get(25)?,
    })
}

fn parse_badges_json(raw: &str) -> Vec<String> {
    serde_json::from_str::<Vec<String>>(raw).unwrap_or_default()
}

fn is_emoji_char(ch: char) -> bool {
    let cp = ch as u32;
    (0x1F300..=0x1FAFF).contains(&cp)
        || (0x2600..=0x27BF).contains(&cp)
        || matches!(ch, '❤' | '⭐' | '⚡' | '✨')
}

pub fn compute_earned_badges(
    member_number: u64,
    messages_sent: u64,
    call_seconds: u64,
    bytes_shared: u64,
    servers_joined: u64,
) -> Vec<String> {
    let mut out = Vec::new();
    if member_number <= 10 {
        out.push("early_node".to_string());
    }
    if messages_sent >= 100 {
        out.push("chatter_100".to_string());
    }
    if call_seconds >= 3600 {
        out.push("voice_1h".to_string());
    }
    if bytes_shared >= 50 * 1024 * 1024 {
        out.push("sharer_50mb".to_string());
    }
    if servers_joined >= 1 {
        out.push("server_creator".to_string());
    }
    out
}

/// Canonical deterministic DM conversation ID independent of sender/receiver order.
pub fn canonical_dm_id(a: &str, b: &str) -> String {
    if a <= b {
        format!("dm:{a}:{b}")
    } else {
        format!("dm:{b}:{a}")
    }
}
