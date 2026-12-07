use std::fs::{self, OpenOptions};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::{Once, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use parking_lot::Mutex;

const MAX_LOG_BYTES: u64 = 2 * 1024 * 1024;
const CORE_LOG_NAME: &str = "core.log";
const CORE_BACKUP_NAME: &str = "core.log.1";
const CORE_PANIC_NAME: &str = "core_panic_last.txt";

static LOG_DIR: OnceLock<Mutex<Option<PathBuf>>> = OnceLock::new();
static PANIC_HOOK_ONCE: Once = Once::new();

fn state() -> &'static Mutex<Option<PathBuf>> {
    LOG_DIR.get_or_init(|| Mutex::new(None))
}

/// Resolves the app-private log directory from `data_dir`.
/// On Android (`.../files/librechat_core`), places logs in `.../files/logs`
/// right alongside Kotlin `app.log`.
pub fn resolve_logs_dir(data_dir: &Path) -> PathBuf {
    if data_dir.file_name().and_then(|s| s.to_str()) == Some("librechat_core") {
        if let Some(parent) = data_dir.parent() {
            return parent.join("logs");
        }
    }
    data_dir.join("logs")
}

/// Initializes file logging inside the app's private data directory and installs a panic hook.
pub fn init_from_data_dir(data_dir: &Path) {
    let logs_dir = resolve_logs_dir(data_dir);
    let _ = fs::create_dir_all(&logs_dir);
    restrict_owner(&logs_dir, true);
    *state().lock() = Some(logs_dir.clone());

    PANIC_HOOK_ONCE.call_once(|| {
        let prev = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            let loc = info
                .location()
                .map(|l| format!("{}:{}", l.file(), l.line()))
                .unwrap_or_else(|| "unknown".to_string());
            let payload = if let Some(s) = info.payload().downcast_ref::<&str>() {
                (*s).to_string()
            } else if let Some(s) = info.payload().downcast_ref::<String>() {
                s.clone()
            } else {
                "non-string panic payload".to_string()
            };
            let line = format!(
                "{} ERROR/PANIC [{}] {}\n",
                now_ms(),
                loc,
                redact_sensitive(&payload)
            );
            if let Some(dir) = state().lock().clone() {
                let crash_path = dir.join(CORE_PANIC_NAME);
                let _ = fs::write(&crash_path, &line);
                restrict_owner(&crash_path, false);
                append_line(&dir, &line);
            }
            prev(info);
        }));
    });

    info("core", &format!("Initialized Rust core file logging at {}", logs_dir.display()));
}

pub fn info(tag: &str, msg: &str) {
    write_entry("INFO", tag, msg);
}

pub fn warn(tag: &str, msg: &str) {
    write_entry("WARN", tag, msg);
}

pub fn error(tag: &str, msg: &str) {
    write_entry("ERROR", tag, msg);
}

pub fn redact_sensitive(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for word in input.split_inclusive(' ') {
        if word.starts_with("LCKEY1:") {
            out.push_str("LCKEY1:[REDACTED]");
            if word.ends_with(' ') {
                out.push(' ');
            }
        } else if word.starts_with("LC1:") && word.len() > 20 {
            out.push_str("LC1:[REDACTED_TICKET]");
            if word.ends_with(' ') {
                out.push(' ');
            }
        } else if let Some(eq_idx) = word.find('=') {
            let key = word[..eq_idx].to_ascii_lowercase();
            if key.contains("passphrase")
                || key.contains("seed")
                || key.contains("mnemonic")
                || key.contains("secret")
            {
                out.push_str(&word[..=eq_idx]);
                out.push_str("[REDACTED]");
                if word.ends_with(' ') {
                    out.push(' ');
                }
            } else {
                out.push_str(word);
            }
        } else {
            out.push_str(word);
        }
    }
    out
}

fn write_entry(level: &str, tag: &str, msg: &str) {
    let guard = state().lock();
    let Some(dir) = guard.as_ref() else {
        return;
    };
    let clean_tag: String = tag
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.') {
                c
            } else {
                '_'
            }
        })
        .take(32)
        .collect();
    let clean_msg: String = redact_sensitive(msg)
        .chars()
        .map(|c| if matches!(c, '\r' | '\n') { ' ' } else { c })
        .take(4096)
        .collect();
    let line = format!("{} {}/{} {}\n", now_ms(), level, clean_tag, clean_msg);
    append_line(dir, &line);
}

fn append_line(dir: &Path, line: &str) {
    let _ = fs::create_dir_all(dir);
    let log_path = dir.join(CORE_LOG_NAME);
    if let Ok(meta) = fs::metadata(&log_path) {
        if meta.len() >= MAX_LOG_BYTES {
            let backup = dir.join(CORE_BACKUP_NAME);
            let _ = fs::remove_file(&backup);
            let _ = fs::rename(&log_path, &backup);
        }
    }
    if let Ok(mut file) = OpenOptions::new().create(true).append(true).open(&log_path) {
        let _ = file.write_all(line.as_bytes());
        restrict_owner(&log_path, false);
    }
}

fn now_ms() -> u128 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis())
        .unwrap_or(0)
}

fn restrict_owner(path: &Path, is_dir: bool) {
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let mode = if is_dir { 0o700 } else { 0o600 };
        let _ = fs::set_permissions(path, fs::Permissions::from_mode(mode));
    }
    #[cfg(not(unix))]
    let _ = (path, is_dir);
}
