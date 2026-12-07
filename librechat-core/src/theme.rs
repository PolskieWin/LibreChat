use std::fs;
use std::io::Read;
use std::path::{Component, Path, PathBuf};

use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};

pub const MAX_THEME_JSON_BYTES: usize = 512 * 1024;
pub const MAX_THEME_ASSET_BYTES: u64 = 10 * 1024 * 1024;
pub const MAX_THEME_IMAGE_DIM: u32 = 4096;

pub const MIN_FONT_SCALE: f32 = 0.75;
pub const MAX_FONT_SCALE: f32 = 1.50;
pub const MIN_CORNER_RADIUS_DP: f32 = 0.0;
pub const MAX_CORNER_RADIUS_DP: f32 = 32.0;
pub const MIN_WALLPAPER_ALPHA: f32 = 0.0;
pub const MAX_WALLPAPER_ALPHA: f32 = 0.80;

const ALLOWED_FONT_EXTS: &[&str] = &["ttf", "otf"];
const ALLOWED_IMAGE_EXTS: &[&str] = &["png", "jpg", "jpeg", "webp"];
const SENSITIVE_PATH_SEGMENTS: &[&str] = &[
    "databases",
    "shared_prefs",
    "keystore",
    "librechat_core",
    "recovery",
    "backup",
];
const SENSITIVE_SUFFIXES: &[&str] = &[
    ".db", ".sqlite", ".sqlite3", ".wal", ".shm", ".key", ".pem", ".enc", ".jks", ".bks", ".p12",
    ".pfx",
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ThemeAssetKind {
    Font,
    Image,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct SanitizedThemeSpec {
    pub name: String,
    pub is_custom: bool,
    pub primary: String,
    pub on_primary: String,
    pub primary_container: String,
    pub on_primary_container: String,
    pub secondary: String,
    pub on_secondary: String,
    pub secondary_container: String,
    pub on_secondary_container: String,
    pub tertiary: String,
    pub on_tertiary: String,
    pub tertiary_container: String,
    pub on_tertiary_container: String,
    pub background: String,
    pub on_background: String,
    pub surface: String,
    pub on_surface: String,
    pub surface_container: String,
    pub surface_container_high: String,
    pub surface_container_highest: String,
    pub outline: String,
    pub radius_small_dp: f32,
    pub radius_medium_dp: f32,
    pub radius_large_dp: f32,
    pub font_scale: f32,
    pub body_font_path: Option<String>,
    pub mono_font_path: Option<String>,
    pub wallpaper_path: Option<String>,
    pub icon_path: Option<String>,
    pub wallpaper_alpha: f32,
    pub warnings: Vec<String>,
}

impl Default for SanitizedThemeSpec {
    fn default() -> Self {
        Self {
            name: "LibreCord Obsidian Expressive".to_string(),
            is_custom: false,
            primary: "#D2BCFF".to_string(),
            on_primary: "#391D72".to_string(),
            primary_container: "#51348B".to_string(),
            on_primary_container: "#EBDDFF".to_string(),
            secondary: "#CFC2DE".to_string(),
            on_secondary: "#352D43".to_string(),
            secondary_container: "#4C435A".to_string(),
            on_secondary_container: "#EBDFF9".to_string(),
            tertiary: "#8BE2C6".to_string(),
            on_tertiary: "#00382B".to_string(),
            tertiary_container: "#005140".to_string(),
            on_tertiary_container: "#A7FFE2".to_string(),
            background: "#0F0D14".to_string(),
            on_background: "#E7E0EC".to_string(),
            surface: "#121018".to_string(),
            on_surface: "#E7E0EC".to_string(),
            surface_container: "#1D1A26".to_string(),
            surface_container_high: "#282433".to_string(),
            surface_container_highest: "#342E41".to_string(),
            outline: "#938E9E".to_string(),
            radius_small_dp: 14.0,
            radius_medium_dp: 22.0,
            radius_large_dp: 28.0,
            font_scale: 1.0,
            body_font_path: None,
            mono_font_path: None,
            wallpaper_path: None,
            icon_path: None,
            wallpaper_alpha: 0.25,
            warnings: Vec::new(),
        }
    }
}

/// Returns true if a string contains any outbound/external URI scheme or UNC path.
pub fn contains_disallowed_uri(raw: &str) -> bool {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return false;
    }
    let lower = trimmed.to_ascii_lowercase();
    let compact: String = lower
        .chars()
        .filter(|c| !c.is_whitespace() && !c.is_control())
        .collect();

    const BLOCKED: &[&str] = &[
        "http://",
        "https://",
        "ftp://",
        "ftps://",
        "ws://",
        "wss://",
        "file://",
        "content://",
        "intent://",
        "javascript:",
        "vbscript:",
        "data:",
        "blob:",
        "about:",
    ];

    if BLOCKED
        .iter()
        .any(|pat| lower.contains(pat) || compact.contains(pat))
    {
        return true;
    }
    if compact.starts_with("//") || trimmed.starts_with("\\\\") {
        return true;
    }
    if let Some(colon_idx) = compact.find("://") {
        let prefix = &compact[..colon_idx];
        if !prefix.is_empty()
            && prefix
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'-' | b'.'))
        {
            return true;
        }
    }
    false
}

/// Parse strictly `#RRGGBB` / `#AARRGGBB`, rejecting any non-hex input or URL.
pub fn sanitize_hex_color(raw: &str) -> Option<String> {
    if contains_disallowed_uri(raw) {
        return None;
    }
    let trimmed = raw.trim();
    let hex = trimmed.strip_prefix('#').unwrap_or(trimmed);
    if (hex.len() == 6 || hex.len() == 8) && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        Some(format!("#{}", hex.to_ascii_uppercase()))
    } else {
        None
    }
}

/// Validates font magic header bytes (`00 01 00 00`, `OTTO`, `true`, `typ1`, `ttcf`).
pub fn is_valid_font_header(header: &[u8]) -> bool {
    if header.len() < 4 {
        return false;
    }
    if header[..4] == [0x00, 0x01, 0x00, 0x00] {
        return true;
    }
    matches!(
        &header[..4],
        b"OTTO" | b"true" | b"typ1" | b"ttcf"
    )
}

/// Inspects PNG/GIF/WebP/JPEG headers for pixel dimensions without decoding pixel buffers.
pub fn inspect_image_header_dimensions(header: &[u8]) -> Option<(u32, u32)> {
    if header.len() < 10 {
        return None;
    }
    // PNG
    if header.len() >= 24 && header[..8] == [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A] {
        let w = u32::from_be_bytes([header[16], header[17], header[18], header[19]]);
        let h = u32::from_be_bytes([header[20], header[21], header[22], header[23]]);
        return (w > 0 && h > 0).then_some((w, h));
    }
    // GIF
    if header.starts_with(b"GIF") {
        let w = u16::from_le_bytes([header[6], header[7]]) as u32;
        let h = u16::from_le_bytes([header[8], header[9]]) as u32;
        return (w > 0 && h > 0).then_some((w, h));
    }
    // WebP
    if header.len() >= 30 && &header[..4] == b"RIFF" && &header[8..12] == b"WEBP" {
        return match &header[12..16] {
            b"VP8 " => {
                let w = (u16::from_le_bytes([header[26], header[27]]) & 0x3FFF) as u32;
                let h = (u16::from_le_bytes([header[28], header[29]]) & 0x3FFF) as u32;
                (w > 0 && h > 0).then_some((w, h))
            }
            b"VP8L" => {
                let bits = u32::from_le_bytes([header[21], header[22], header[23], header[24]]);
                let w = (bits & 0x3FFF) + 1;
                let h = ((bits >> 14) & 0x3FFF) + 1;
                (w > 0 && h > 0).then_some((w, h))
            }
            b"VP8X" => {
                let w = u32::from_le_bytes([header[24], header[25], header[26], 0]) + 1;
                let h = u32::from_le_bytes([header[27], header[28], header[29], 0]) + 1;
                (w > 0 && h > 0).then_some((w, h))
            }
            _ => None,
        };
    }
    // JPEG
    if header[0] == 0xFF && header[1] == 0xD8 {
        let mut pos = 2usize;
        while pos + 3 < header.len() {
            while pos < header.len() && header[pos] != 0xFF {
                pos += 1;
            }
            while pos < header.len() && header[pos] == 0xFF {
                pos += 1;
            }
            if pos >= header.len() {
                break;
            }
            let marker = header[pos];
            pos += 1;
            if matches!(marker, 0xD8 | 0xD9 | 0x00 | 0xD0..=0xD7) {
                continue;
            }
            if pos + 1 >= header.len() {
                break;
            }
            let seg_len = u16::from_be_bytes([header[pos], header[pos + 1]]) as usize;
            if seg_len < 2 || pos + seg_len > header.len() {
                break;
            }
            if matches!(
                marker,
                0xC0..=0xC3 | 0xC5..=0xC7 | 0xC9..=0xCB | 0xCD..=0xCF
            ) {
                if pos + 7 > header.len() {
                    break;
                }
                let h = u16::from_be_bytes([header[pos + 3], header[pos + 4]]) as u32;
                let w = u16::from_be_bytes([header[pos + 5], header[pos + 6]]) as u32;
                return (w > 0 && h > 0).then_some((w, h));
            }
            pos += seg_len;
        }
    }
    None
}

/// Validates and resolves an asset path strictly inside `allowed_themes_dir` and `theme_dir`.
/// Blocks `..`, absolute paths, URIs, symlinks pointing inside/outside, DB/keystore targets,
/// oversized files (> 10 MB), image bombs (> 4096x4096), and corrupt font/image headers.
pub fn resolve_sandboxed_theme_asset(
    allowed_themes_dir: &Path,
    theme_dir: &Path,
    relative_path: &str,
    asset_kind: ThemeAssetKind,
) -> Option<PathBuf> {
    let trimmed = relative_path.trim();
    if trimmed.is_empty()
        || trimmed.contains('\0')
        || trimmed.contains('\\')
        || trimmed.contains(':')
        || trimmed.starts_with('/')
        || trimmed.contains("..")
        || contains_disallowed_uri(trimmed)
        || has_sensitive_segment(trimmed)
    {
        return None;
    }

    let rel = Path::new(trimmed);
    for comp in rel.components() {
        match comp {
            Component::Normal(seg) => {
                let s = seg.to_string_lossy();
                if s.is_empty() || has_sensitive_segment(&s) {
                    return None;
                }
            }
            _ => return None,
        }
    }

    let ext = rel.extension()?.to_string_lossy().to_ascii_lowercase();
    let allowed_exts = match asset_kind {
        ThemeAssetKind::Font => ALLOWED_FONT_EXTS,
        ThemeAssetKind::Image => ALLOWED_IMAGE_EXTS,
    };
    if !allowed_exts.contains(&ext.as_str()) {
        return None;
    }

    let allowed_canon = fs::canonicalize(allowed_themes_dir).ok()?;
    let theme_canon = fs::canonicalize(theme_dir).ok()?;
    if !theme_canon.starts_with(&allowed_canon) {
        return None;
    }

    // Reject symlinks anywhere along the traversed path inside theme_dir
    let mut walk = theme_dir.to_path_buf();
    for comp in rel.components() {
        walk.push(comp);
        let sym = fs::symlink_metadata(&walk).ok()?;
        if sym.file_type().is_symlink() {
            return None;
        }
    }

    let candidate = theme_dir.join(rel);
    let canon = fs::canonicalize(&candidate).ok()?;
    if !canon.starts_with(&allowed_canon) || !canon.starts_with(&theme_canon) || canon == allowed_canon {
        return None;
    }
    if has_sensitive_segment(&canon.to_string_lossy()) {
        return None;
    }

    let meta = fs::metadata(&canon).ok()?;
    if !meta.is_file() || meta.len() == 0 || meta.len() > MAX_THEME_ASSET_BYTES {
        return None;
    }

    let mut file = fs::File::open(&canon).ok()?;
    let read_cap = (meta.len() as usize).min(65536);
    let mut header = vec![0u8; read_cap];
    let n = file.read(&mut header).ok()?;
    header.truncate(n);

    match asset_kind {
        ThemeAssetKind::Font => {
            if n < 12 || !is_valid_font_header(&header) {
                return None;
            }
        }
        ThemeAssetKind::Image => {
            let (w, h) = inspect_image_header_dimensions(&header)?;
            if w == 0 || h == 0 || w > MAX_THEME_IMAGE_DIM || h > MAX_THEME_IMAGE_DIM {
                return None;
            }
        }
    }

    Some(canon)
}

/// Parses untrusted `theme.json` bytes/text without panicking (`unwrap`/`expect` forbidden).
pub fn parse_and_sanitize_theme_json(
    raw_json: &str,
    allowed_themes_dir: Option<&Path>,
    theme_dir: Option<&Path>,
) -> SanitizedThemeSpec {
    let mut spec = SanitizedThemeSpec::default();
    if raw_json.len() > MAX_THEME_JSON_BYTES {
        spec.warnings
            .push("theme.json exceeds 512 KB size limit".to_string());
        return spec;
    }

    let parsed: Value = match serde_json::from_str(raw_json) {
        Ok(v) => v,
        Err(_) => {
            spec.warnings
                .push("Malformed theme.json syntax; default theme applied".to_string());
            return spec;
        }
    };
    let Some(obj) = parsed.as_object() else {
        spec.warnings
            .push("theme.json root must be a JSON object; default theme applied".to_string());
        return spec;
    };

    spec.is_custom = true;
    scan_value_for_uris(&parsed, "$", &mut spec.warnings);

    if let Some(raw_name) = read_safe_string(obj, "name", &mut spec.warnings) {
        let sanitized: String = raw_name
            .chars()
            .filter(|c| !c.is_control())
            .collect::<String>()
            .trim()
            .chars()
            .take(64)
            .collect();
        if !sanitized.is_empty() {
            spec.name = sanitized;
        }
    }

    spec.primary = read_color(obj, "primary", &spec.primary, &mut spec.warnings);
    spec.on_primary = read_color(obj, "on_primary", &spec.on_primary, &mut spec.warnings);
    spec.primary_container = read_color(
        obj,
        "primary_container",
        &spec.primary_container,
        &mut spec.warnings,
    );
    spec.on_primary_container = read_color(
        obj,
        "on_primary_container",
        &spec.on_primary_container,
        &mut spec.warnings,
    );
    spec.secondary = read_color(obj, "secondary", &spec.secondary, &mut spec.warnings);
    spec.on_secondary = read_color(obj, "on_secondary", &spec.on_secondary, &mut spec.warnings);
    spec.secondary_container = read_color(
        obj,
        "secondary_container",
        &spec.secondary_container,
        &mut spec.warnings,
    );
    spec.on_secondary_container = read_color(
        obj,
        "on_secondary_container",
        &spec.on_secondary_container,
        &mut spec.warnings,
    );
    spec.tertiary = read_color(obj, "tertiary", &spec.tertiary, &mut spec.warnings);
    spec.on_tertiary = read_color(obj, "on_tertiary", &spec.on_tertiary, &mut spec.warnings);
    spec.tertiary_container = read_color(
        obj,
        "tertiary_container",
        &spec.tertiary_container,
        &mut spec.warnings,
    );
    spec.on_tertiary_container = read_color(
        obj,
        "on_tertiary_container",
        &spec.on_tertiary_container,
        &mut spec.warnings,
    );
    spec.background = read_color(obj, "background", &spec.background, &mut spec.warnings);
    spec.on_background = read_color(obj, "on_background", &spec.on_background, &mut spec.warnings);
    spec.surface = read_color(obj, "surface", &spec.surface, &mut spec.warnings);
    spec.on_surface = read_color(obj, "on_surface", &spec.on_surface, &mut spec.warnings);
    spec.surface_container = read_color(
        obj,
        "surface_container",
        &spec.surface_container,
        &mut spec.warnings,
    );
    spec.surface_container_high = read_color(
        obj,
        "surface_container_high",
        &spec.surface_container_high,
        &mut spec.warnings,
    );
    spec.surface_container_highest = read_color(
        obj,
        "surface_container_highest",
        &spec.surface_container_highest,
        &mut spec.warnings,
    );
    spec.outline = read_color(obj, "outline", &spec.outline, &mut spec.warnings);

    spec.radius_small_dp = read_clamped_f32(
        obj,
        "radius_small_dp",
        spec.radius_small_dp,
        MIN_CORNER_RADIUS_DP,
        MAX_CORNER_RADIUS_DP,
        &mut spec.warnings,
    );
    spec.radius_medium_dp = read_clamped_f32(
        obj,
        "radius_medium_dp",
        spec.radius_medium_dp,
        MIN_CORNER_RADIUS_DP,
        MAX_CORNER_RADIUS_DP,
        &mut spec.warnings,
    );
    spec.radius_large_dp = read_clamped_f32(
        obj,
        "radius_large_dp",
        spec.radius_large_dp,
        MIN_CORNER_RADIUS_DP,
        MAX_CORNER_RADIUS_DP,
        &mut spec.warnings,
    );
    spec.font_scale = read_clamped_f32(
        obj,
        "font_scale",
        spec.font_scale,
        MIN_FONT_SCALE,
        MAX_FONT_SCALE,
        &mut spec.warnings,
    );
    spec.wallpaper_alpha = read_clamped_f32(
        obj,
        "wallpaper_alpha",
        spec.wallpaper_alpha,
        MIN_WALLPAPER_ALPHA,
        MAX_WALLPAPER_ALPHA,
        &mut spec.warnings,
    );

    if let (Some(allowed), Some(tdir)) = (allowed_themes_dir, theme_dir) {
        spec.body_font_path = read_safe_string(obj, "body_font_file", &mut spec.warnings)
            .and_then(|rel| {
                resolve_sandboxed_theme_asset(allowed, tdir, &rel, ThemeAssetKind::Font)
                    .map(|p| p.to_string_lossy().into_owned())
                    .or_else(|| {
                        spec.warnings
                            .push(format!("Rejected unsafe or corrupt font '{rel}'"));
                        None
                    })
            });
        spec.mono_font_path = read_safe_string(obj, "mono_font_file", &mut spec.warnings)
            .and_then(|rel| {
                resolve_sandboxed_theme_asset(allowed, tdir, &rel, ThemeAssetKind::Font)
                    .map(|p| p.to_string_lossy().into_owned())
                    .or_else(|| {
                        spec.warnings
                            .push(format!("Rejected unsafe or corrupt font '{rel}'"));
                        None
                    })
            });
        spec.wallpaper_path = read_safe_string(obj, "wallpaper_file", &mut spec.warnings)
            .and_then(|rel| {
                resolve_sandboxed_theme_asset(allowed, tdir, &rel, ThemeAssetKind::Image)
                    .map(|p| p.to_string_lossy().into_owned())
                    .or_else(|| {
                        spec.warnings
                            .push(format!("Rejected unsafe/oversized wallpaper '{rel}'"));
                        None
                    })
            });
        spec.icon_path = read_safe_string(obj, "icon_file", &mut spec.warnings)
            .and_then(|rel| {
                resolve_sandboxed_theme_asset(allowed, tdir, &rel, ThemeAssetKind::Image)
                    .map(|p| p.to_string_lossy().into_owned())
                    .or_else(|| {
                        spec.warnings
                            .push(format!("Rejected unsafe/oversized icon '{rel}'"));
                        None
                    })
            });
    } else {
        for asset_key in ["body_font_file", "mono_font_file", "wallpaper_file", "icon_file"] {
            let _ = read_safe_string(obj, asset_key, &mut spec.warnings);
        }
    }

    spec
}

fn read_safe_string<'a>(
    obj: &'a Map<String, Value>,
    key: &str,
    warnings: &mut Vec<String>,
) -> Option<String> {
    let val = obj.get(key)?;
    if val.is_null() {
        return None;
    }
    let Some(s) = val.as_str() else {
        warnings.push(format!("Non-string value ignored in '{key}'"));
        return None;
    };
    if contains_disallowed_uri(s) {
        warnings.push(format!("Blocked disallowed URI in '{key}'"));
        return None;
    }
    Some(s.to_string())
}

fn read_color(
    obj: &Map<String, Value>,
    key: &str,
    default: &str,
    warnings: &mut Vec<String>,
) -> String {
    match obj.get(key) {
        None | Some(Value::Null) => default.to_string(),
        Some(Value::String(raw)) => sanitize_hex_color(raw).unwrap_or_else(|| {
            warnings.push(format!("Invalid color or disallowed URI in '{key}'"));
            default.to_string()
        }),
        Some(_) => {
            warnings.push(format!("Non-string color ignored in '{key}'"));
            default.to_string()
        }
    }
}

fn read_clamped_f32(
    obj: &Map<String, Value>,
    key: &str,
    default: f32,
    min: f32,
    max: f32,
    warnings: &mut Vec<String>,
) -> f32 {
    let Some(val) = obj.get(key) else {
        return default;
    };
    if val.is_null() {
        return default;
    }
    let Some(raw) = val.as_f64() else {
        warnings.push(format!("Invalid numeric value in '{key}', defaulted"));
        return default;
    };
    if !raw.is_finite() {
        warnings.push(format!("Non-finite value in '{key}', defaulted"));
        return default;
    }
    let f = raw as f32;
    if !f.is_finite() {
        warnings.push(format!("Out-of-range float in '{key}', defaulted"));
        return default;
    }
    f.clamp(min, max)
}

fn scan_value_for_uris(val: &Value, path: &str, warnings: &mut Vec<String>) {
    match val {
        Value::Object(map) => {
            for (k, v) in map {
                if let Value::String(s) = v {
                    if !matches!(
                        k.as_str(),
                        "name"
                            | "primary"
                            | "on_primary"
                            | "primary_container"
                            | "on_primary_container"
                            | "secondary"
                            | "on_secondary"
                            | "secondary_container"
                            | "on_secondary_container"
                            | "tertiary"
                            | "on_tertiary"
                            | "tertiary_container"
                            | "on_tertiary_container"
                            | "background"
                            | "on_background"
                            | "surface"
                            | "on_surface"
                            | "surface_container"
                            | "surface_container_high"
                            | "surface_container_highest"
                            | "outline"
                            | "body_font_file"
                            | "mono_font_file"
                            | "wallpaper_file"
                            | "icon_file"
                    ) && contains_disallowed_uri(s)
                    {
                        warnings.push(format!("Blocked disallowed URI in '{path}.{k}'"));
                    }
                } else {
                    scan_value_for_uris(v, &format!("{path}.{k}"), warnings);
                }
            }
        }
        Value::Array(items) => {
            for (idx, item) in items.iter().enumerate() {
                scan_value_for_uris(item, &format!("{path}[{idx}]"), warnings);
            }
        }
        Value::String(s) if path.contains('[') && contains_disallowed_uri(s) => {
            warnings.push(format!("Blocked disallowed URI in '{path}'"));
        }
        _ => {}
    }
}

fn has_sensitive_segment(path: &str) -> bool {
    let lower = path.to_ascii_lowercase();
    for seg in lower.split(['/', '\\']).filter(|s| !s.is_empty()) {
        if SENSITIVE_PATH_SEGMENTS.contains(&seg) {
            return true;
        }
    }
    SENSITIVE_SUFFIXES.iter().any(|suf| lower.ends_with(suf))
}
