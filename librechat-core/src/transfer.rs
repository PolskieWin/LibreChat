use std::fs::{File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use crate::crypto::now_ms;
use crate::error::{LibreChatError, Result};
use crate::storage::{FileTransferRecord, Storage};
use crate::wire::{FileChunkRequest, FileChunkResponse};

/// 512 KiB chunk size for high-throughput BLAKE3-verified streaming over pipelined QUIC streams.
pub const DEFAULT_CHUNK_SIZE: u32 = 512 * 1024;

/// Prepare an outgoing file transfer: computes whole-file BLAKE3 root hash,
/// builds full chunk bitmap, and stores metadata in SQLite.
pub fn prepare_outgoing_file(
    storage: &Storage,
    transfer_id: &str,
    conversation_id: &str,
    message_id: &str,
    source_path: &str,
    file_name: &str,
    mime_type: &str,
) -> Result<FileTransferRecord> {
    let path = Path::new(source_path);
    let mut file = File::open(path).map_err(|e| {
        LibreChatError::Transfer(format!("cannot open outgoing file '{source_path}': {e}"))
    })?;
    let total_bytes = file.metadata()?.len();
    if total_bytes == 0 {
        return Err(LibreChatError::Transfer("cannot transfer empty 0-byte file".into()));
    }

    let mut hasher = blake3::Hasher::new();
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    let root_hash = hasher.finalize().to_hex().to_string();

    let total_chunks = total_bytes.div_ceil(u64::from(DEFAULT_CHUNK_SIZE)) as u32;
    let bitmap_len = (total_chunks as usize).div_ceil(8);
    let mut bitmap = vec![0xFFu8; bitmap_len];
    let rem = total_chunks % 8;
    if rem != 0 && !bitmap.is_empty() {
        let last = bitmap.len() - 1;
        bitmap[last] = (1u8 << rem) - 1;
    }

    let record = FileTransferRecord {
        id: transfer_id.to_string(),
        conversation_id: conversation_id.to_string(),
        message_id: message_id.to_string(),
        file_name: file_name.to_string(),
        mime_type: mime_type.to_string(),
        total_bytes,
        chunk_size: DEFAULT_CHUNK_SIZE,
        total_chunks,
        blake3_hash: root_hash,
        local_path: source_path.to_string(),
        direction: "send".to_string(),
        status: "uploading".to_string(),
        bytes_transferred: 0,
        bitmap_blob: bitmap,
        created_at_ms: now_ms(),
    };
    storage.upsert_file_transfer(&record)?;
    Ok(record)
}

/// Record outgoing chunk progress on the sender side so upload bars and MB/s speed update live.
pub fn mark_outgoing_chunk_served(
    storage: &Storage,
    transfer_id: &str,
    chunk_bytes: usize,
) -> Result<Option<FileTransferRecord>> {
    let Some(mut ft) = storage.get_file_transfer(transfer_id)? else {
        return Ok(None);
    };
    if ft.direction != "send" {
        return Ok(Some(ft));
    }
    ft.bytes_transferred = (ft.bytes_transferred + chunk_bytes as u64).min(ft.total_bytes);
    ft.status = if ft.bytes_transferred >= ft.total_bytes {
        "completed".to_string()
    } else {
        "uploading".to_string()
    };
    storage.upsert_file_transfer(&ft)?;
    Ok(Some(ft))
}

/// Serve a specific chunk requested by a peer, computing its per-chunk BLAKE3 digest.
pub fn serve_chunk_request(storage: &Storage, req: &FileChunkRequest) -> Result<FileChunkResponse> {
    let ft = storage
        .get_file_transfer(&req.transfer_id)?
        .ok_or_else(|| LibreChatError::NotFound(format!("transfer {} not found", req.transfer_id)))?;
    if ft.blake3_hash != req.blake3_root {
        return Err(LibreChatError::Transfer(
            "requested blake3_root does not match local file".into(),
        ));
    }
    if req.chunk_index >= ft.total_chunks {
        return Err(LibreChatError::Transfer(format!(
            "chunk index {} out of range ({})",
            req.chunk_index, ft.total_chunks
        )));
    }

    let offset = u64::from(req.chunk_index) * u64::from(ft.chunk_size);
    let remaining = ft.total_bytes.saturating_sub(offset);
    let read_len = remaining.min(u64::from(ft.chunk_size)) as usize;

    let mut file = File::open(&ft.local_path)?;
    file.seek(SeekFrom::Start(offset))?;
    let mut data = vec![0u8; read_len];
    file.read_exact(&mut data)?;

    let chunk_hash = *blake3::hash(&data).as_bytes();
    Ok(FileChunkResponse {
        transfer_id: ft.id,
        chunk_index: req.chunk_index,
        total_chunks: ft.total_chunks,
        total_bytes: ft.total_bytes,
        chunk_blake3: chunk_hash,
        data,
    })
}

/// Initialize or resume an incoming file transfer, preserving prior partial bitmap progress.
pub fn init_or_resume_incoming_transfer(
    storage: &Storage,
    transfer_id: &str,
    conversation_id: &str,
    message_id: &str,
    file_name: &str,
    mime_type: &str,
    total_bytes: u64,
    chunk_size: u32,
    blake3_root: &str,
    media_dir: &Path,
) -> Result<FileTransferRecord> {
    if let Some(existing) = storage.get_file_transfer(transfer_id)? {
        return Ok(existing);
    }
    if total_bytes == 0 || chunk_size == 0 {
        return Err(LibreChatError::Transfer("invalid incoming transfer size".into()));
    }

    let recv_dir = media_dir.join("received");
    std::fs::create_dir_all(&recv_dir)?;
    let sanitized = sanitize_filename(file_name);
    let final_path = unique_dest_path(&recv_dir, &sanitized, transfer_id);

    let total_chunks = total_bytes.div_ceil(u64::from(chunk_size)) as u32;
    let bitmap_len = (total_chunks as usize).div_ceil(8);

    let record = FileTransferRecord {
        id: transfer_id.to_string(),
        conversation_id: conversation_id.to_string(),
        message_id: message_id.to_string(),
        file_name: file_name.to_string(),
        mime_type: mime_type.to_string(),
        total_bytes,
        chunk_size,
        total_chunks,
        blake3_hash: blake3_root.to_string(),
        local_path: final_path.to_string_lossy().into_owned(),
        direction: "recv".to_string(),
        status: "downloading".to_string(),
        bytes_transferred: 0,
        bitmap_blob: vec![0u8; bitmap_len],
        created_at_ms: now_ms(),
    };
    storage.upsert_file_transfer(&record)?;
    Ok(record)
}

/// Verify chunk BLAKE3 digest, write at deterministic offset in `.part` file, update SQLite bitmap,
/// and finalize with whole-file BLAKE3 verification when all chunks arrive.
pub fn apply_incoming_chunk(storage: &Storage, resp: &FileChunkResponse) -> Result<FileTransferRecord> {
    let mut ft = storage
        .get_file_transfer(&resp.transfer_id)?
        .ok_or_else(|| LibreChatError::NotFound(format!("transfer {} not found", resp.transfer_id)))?;

    if resp.chunk_index >= ft.total_chunks {
        return Err(LibreChatError::Transfer("chunk index out of bounds".into()));
    }
    let actual_chunk_hash = *blake3::hash(&resp.data).as_bytes();
    if actual_chunk_hash != resp.chunk_blake3 {
        return Err(LibreChatError::Transfer(format!(
            "BLAKE3 chunk {} verification failed",
            resp.chunk_index
        )));
    }

    let part_path = part_file_path(&ft.local_path);
    if let Some(parent) = part_path.parent() {
        std::fs::create_dir_all(parent)?;
    }

    let offset = u64::from(resp.chunk_index) * u64::from(ft.chunk_size);
    let expected_len = ft.total_bytes.saturating_sub(offset).min(u64::from(ft.chunk_size)) as usize;
    if resp.data.len() != expected_len {
        return Err(LibreChatError::Transfer(format!(
            "chunk {} size mismatch (expected {}, got {})",
            resp.chunk_index,
            expected_len,
            resp.data.len()
        )));
    }

    let mut file = OpenOptions::new()
        .create(true)
        .read(true)
        .write(true)
        .open(&part_path)?;
    if file.metadata()?.len() != ft.total_bytes {
        file.set_len(ft.total_bytes)?;
    }
    file.seek(SeekFrom::Start(offset))?;
    file.write_all(&resp.data)?;
    drop(file);

    if !is_chunk_set(&ft.bitmap_blob, resp.chunk_index) {
        set_chunk_bit(&mut ft.bitmap_blob, resp.chunk_index);
        ft.bytes_transferred = compute_received_bytes(&ft);
    }

    if all_chunks_received(&ft.bitmap_blob, ft.total_chunks) {
        let whole_hash = hash_file_blake3(&part_path)?;
        if whole_hash != ft.blake3_hash {
            ft.status = "corrupt".to_string();
            storage.upsert_file_transfer(&ft)?;
            return Err(LibreChatError::Transfer(
                "whole-file BLAKE3 root verification failed".into(),
            ));
        }
        std::fs::rename(&part_path, &ft.local_path)?;
        ft.bytes_transferred = ft.total_bytes;
        ft.status = "completed".to_string();
    } else {
        ft.status = "downloading".to_string();
    }

    storage.upsert_file_transfer(&ft)?;
    Ok(ft)
}

/// Return up to `max_count` missing chunk indices for resumable pull scheduling.
pub fn missing_chunk_indices(ft: &FileTransferRecord, max_count: usize) -> Vec<u32> {
    let mut missing = Vec::new();
    for idx in 0..ft.total_chunks {
        if !is_chunk_set(&ft.bitmap_blob, idx) {
            missing.push(idx);
            if missing.len() >= max_count {
                break;
            }
        }
    }
    missing
}

fn is_chunk_set(bitmap: &[u8], idx: u32) -> bool {
    let byte = (idx / 8) as usize;
    let bit = (idx % 8) as u8;
    bitmap.get(byte).is_some_and(|b| (b & (1u8 << bit)) != 0)
}

fn set_chunk_bit(bitmap: &mut Vec<u8>, idx: u32) {
    let byte = (idx / 8) as usize;
    let bit = (idx % 8) as u8;
    if byte >= bitmap.len() {
        bitmap.resize(byte + 1, 0);
    }
    bitmap[byte] |= 1u8 << bit;
}

fn all_chunks_received(bitmap: &[u8], total_chunks: u32) -> bool {
    (0..total_chunks).all(|idx| is_chunk_set(bitmap, idx))
}

fn compute_received_bytes(ft: &FileTransferRecord) -> u64 {
    let mut total = 0u64;
    for idx in 0..ft.total_chunks {
        if is_chunk_set(&ft.bitmap_blob, idx) {
            let offset = u64::from(idx) * u64::from(ft.chunk_size);
            total += ft.total_bytes.saturating_sub(offset).min(u64::from(ft.chunk_size));
        }
    }
    total
}

fn hash_file_blake3(path: &Path) -> Result<String> {
    let mut file = File::open(path)?;
    let mut hasher = blake3::Hasher::new();
    let mut buf = vec![0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hasher.finalize().to_hex().to_string())
}

fn part_file_path(final_path: &str) -> PathBuf {
    PathBuf::from(format!("{final_path}.part"))
}

fn sanitize_filename(name: &str) -> String {
    let trimmed = Path::new(name)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("file.bin");
    let cleaned: String = trimmed
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') {
                c
            } else {
                '_'
            }
        })
        .collect();
    if cleaned.is_empty() {
        "file.bin".to_string()
    } else {
        cleaned
    }
}

fn unique_dest_path(dir: &Path, sanitized_name: &str, transfer_id: &str) -> PathBuf {
    let prefix = transfer_id.chars().take(8).collect::<String>();
    dir.join(format!("{prefix}_{sanitized_name}"))
}
