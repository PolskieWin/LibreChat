use thiserror::Error;

/// Unified error type for `librechat-core` operations across crypto, storage,
/// zero-copy wire framing, P2P QUIC transport, file streaming, and audio/media.
#[derive(Debug, Error)]
pub enum LibreChatError {
    #[error("invalid cryptographic key or signature: {0}")]
    Crypto(String),

    #[error("authentication or unlock failed: {0}")]
    Auth(String),

    #[error("database error: {0}")]
    Database(#[from] rusqlite::Error),

    #[error("wire serialization or validation error: {0}")]
    Wire(String),

    #[error("p2p transport error: {0}")]
    Network(String),

    #[error("file transfer error: {0}")]
    Transfer(String),

    #[error("media or voice engine error: {0}")]
    Media(String),

    #[error("invalid input: {0}")]
    InvalidInput(String),

    #[error("not found: {0}")]
    NotFound(String),

    #[error("io error: {0}")]
    Io(#[from] std::io::Error),

    #[error("json serialization error: {0}")]
    Json(#[from] serde_json::Error),
}

pub type Result<T> = std::result::Result<T, LibreChatError>;
