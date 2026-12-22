//! Blockium launcher self-update.
//!
//! The website's admin panel publishes a new launcher executable
//! (`GET /api/launcher/update`); when its sha256 differs from the running
//! `current_exe()`, the top bar shows a small green download button. Clicking
//! it downloads the new executable into the cache, verifies its size and
//! sha256, replaces the running executable in place and restarts the app.
//!
//! These are plain app commands rather than plugin ones: the app's own handler
//! needs no capability entry (same reasoning as `save_minecraft_look`).

use std::path::{Path, PathBuf};
use std::sync::OnceLock;
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::ipc::Channel;
use tauri_plugin_http::reqwest;
use tokio::io::AsyncWriteExt;

use crate::api::Result;

const UPDATE_DIR_NAME: &str = "blockium-updates";
const MIN_UPDATE_BYTES: u64 = 1024 * 1024;
const MAX_UPDATE_BYTES: u64 = 160 * 1024 * 1024;
const CHECK_TIMEOUT_SECS: u64 = 20;
const DOWNLOAD_TIMEOUT_SECS: u64 = 15 * 60;

/// Update description returned by the site's `/api/launcher/update`.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumUpdateInfo {
    #[serde(default)]
    pub version: String,
    #[serde(default)]
    pub notes: String,
    #[serde(default)]
    pub filename: String,
    #[serde(default)]
    pub size_bytes: u64,
    #[serde(default)]
    pub sha256: String,
    #[serde(default)]
    pub parts: u32,
    #[serde(default)]
    pub uploaded_at: u64,
    #[serde(default)]
    pub download_url: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct BlockiumUpdateCheck {
    pub available: bool,
    pub current: String,
    pub update: Option<BlockiumUpdateInfo>,
}

#[derive(Debug, Deserialize)]
struct UpdateCheckResponse {
    #[serde(default)]
    available: bool,
    #[serde(default)]
    current: Option<String>,
    #[serde(default)]
    update: Option<BlockiumUpdateInfo>,
}

static CURRENT_EXE_SHA: OnceLock<String> = OnceLock::new();

fn to_hex(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        out.push_str(&format!("{byte:02x}"));
    }
    out
}

fn sha256_file(path: &Path) -> std::io::Result<String> {
    use std::io::Read;
    let mut file = std::fs::File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; 1024 * 1024];
    loop {
        let read = file.read(&mut buf)?;
        if read == 0 {
            break;
        }
        hasher.update(&buf[..read]);
    }
    let digest = hasher.finalize();
    Ok(to_hex(digest.as_slice()))
}

fn sibling_path(exe: &Path, suffix: &str) -> PathBuf {
    let mut name = exe.as_os_str().to_os_string();
    name.push(suffix);
    PathBuf::from(name)
}

/// Removes leftovers (`<exe>.old`, `<exe>.update`) from an earlier in-place
/// update. Called once at startup; failures are ignored (the previous process
/// may still hold the `.old` file on Windows for a moment).
pub fn cleanup_stale_files() {
    let Ok(exe) = std::env::current_exe() else {
        return;
    };
    let exe = exe.canonicalize().unwrap_or(exe);
    for suffix in [".old", ".update"] {
        let path = sibling_path(&exe, suffix);
        if path.exists() {
            let _ = std::fs::remove_file(path);
        }
    }
}

async fn current_exe_sha() -> Result<String> {
    if let Some(sha) = CURRENT_EXE_SHA.get() {
        return Ok(sha.clone());
    }
    let exe = std::env::current_exe()?;
    let sha = tauri::async_runtime::spawn_blocking(move || sha256_file(&exe)).await??;
    let _ = CURRENT_EXE_SHA.set(sha.clone());
    Ok(sha)
}

fn http_client(timeout_secs: u64) -> anyhow::Result<reqwest::Client> {
    let client = reqwest::Client::builder()
        .user_agent(theseus::launcher_user_agent())
        .connect_timeout(Duration::from_secs(10))
        .timeout(Duration::from_secs(timeout_secs))
        .build()?;
    Ok(client)
}

fn clean_sha(value: &str) -> anyhow::Result<String> {
    let sha = value.trim().to_ascii_lowercase();
    if sha.len() != 64 || !sha.bytes().all(|b| b.is_ascii_hexdigit()) {
        anyhow::bail!("Güncelleme bilgisi geçersiz: dosya özeti hatalı.");
    }
    Ok(sha)
}

fn validate_update(update: &BlockiumUpdateInfo) -> anyhow::Result<String> {
    let sha = clean_sha(&update.sha256)?;
    if update.size_bytes < MIN_UPDATE_BYTES || update.size_bytes > MAX_UPDATE_BYTES {
        anyhow::bail!("Güncelleme boyutu beklenen aralığın dışında.");
    }
    let origin = theseus::mr_auth::blockium_site_origin();
    let expected_prefix = format!("{origin}/api/launcher/update/file");
    if !update.download_url.starts_with(&expected_prefix) {
        anyhow::bail!("Güncelleme adresi bu siteye ait değil.");
    }
    Ok(sha)
}

async fn cache_path_for(sha: &str) -> anyhow::Result<PathBuf> {
    let state = theseus::State::get().await?;
    Ok(state
        .directories
        .caches_dir()
        .join(UPDATE_DIR_NAME)
        .join(format!("blockium-app-{sha}.exe")))
}

/// Checks whether the site has a launcher executable newer than the running one.
#[tauri::command]
pub async fn blockium_update_check() -> Result<BlockiumUpdateCheck> {
    let current = current_exe_sha().await.unwrap_or_default();
    let origin = theseus::mr_auth::blockium_site_origin();
    let url = format!("{origin}/api/launcher/update?current={current}");
    let client = http_client(CHECK_TIMEOUT_SECS)?;
    let response = client
        .get(&url)
        .header("Accept", "application/json")
        .send()
        .await?;
    if !response.status().is_success() {
        return Err(anyhow::anyhow!(
            "Güncelleme sunucusu yanıt vermedi ({}).",
            response.status().as_u16()
        )
        .into());
    }
    let body: UpdateCheckResponse = serde_json::from_str(&response.text().await?)?;
    let valid_update = body.update.filter(|update| {
        validate_update(update).is_ok() && clean_sha(&update.sha256).is_ok_and(|sha| sha != current)
    });
    let available = body.available && valid_update.is_some();
    Ok(BlockiumUpdateCheck {
        available,
        current: body.current.unwrap_or(current),
        update: if available { valid_update } else { None },
    })
}

/// Downloads the published executable into the cache, verifying size and
/// sha256 while streaming. Returns the cached file path. Progress is reported
/// through `on_progress` as the number of bytes received so far.
#[tauri::command]
pub async fn blockium_update_download(
    update: BlockiumUpdateInfo,
    on_progress: Channel<u64>,
) -> Result<String> {
    let expected = validate_update(&update)?;
    let expected_size = update.size_bytes;
    let cache_path = cache_path_for(&expected).await?;
    let cache_dir = cache_path
        .parent()
        .map(Path::to_path_buf)
        .ok_or_else(|| anyhow::anyhow!("Güncelleme klasörü bulunamadı."))?;

    // Reuse an already downloaded file when it is still intact.
    let check_path = cache_path.clone();
    let check_sha = expected.clone();
    let cached_ok = tauri::async_runtime::spawn_blocking(move || match std::fs::metadata(&check_path) {
        Ok(meta) if meta.len() == expected_size => {
            sha256_file(&check_path).map(|sha| sha == check_sha).unwrap_or(false)
        }
        _ => false,
    })
    .await?;
    if cached_ok {
        let _ = on_progress.send(expected_size);
        return Ok(cache_path.to_string_lossy().to_string());
    }
    let _ = tokio::fs::remove_file(&cache_path).await;

    let dir_for_create = cache_dir.clone();
    tauri::async_runtime::spawn_blocking(move || std::fs::create_dir_all(&dir_for_create)).await??;

    let client = http_client(DOWNLOAD_TIMEOUT_SECS)?;
    let mut response = client
        .get(&update.download_url)
        .header("Accept", "application/octet-stream")
        .send()
        .await?;
    let status = response.status();
    if !status.is_success() {
        if status.as_u16() == 409 {
            return Err(anyhow::anyhow!("Güncelleme bu sırada değişti; lütfen tekrar dene.").into());
        }
        return Err(anyhow::anyhow!("Güncelleme indirilemedi ({}).", status.as_u16()).into());
    }
    if let Some(length) = response.content_length() {
        if length != expected_size {
            return Err(anyhow::anyhow!("Güncelleme dosyası sunucudaki boyutla uyuşmuyor.").into());
        }
    }

    let tmp_path = cache_dir.join(format!("blockium-app-{expected}.part"));
    let _ = tokio::fs::remove_file(&tmp_path).await;
    let result: anyhow::Result<()> = async {
        let mut file = tokio::fs::File::create(&tmp_path).await?;
        let mut hasher = Sha256::new();
        let mut received: u64 = 0;
        let mut last_sent = Instant::now();
        while let Some(chunk) = response.chunk().await? {
            received += chunk.len() as u64;
            if received > expected_size {
                anyhow::bail!("Güncelleme dosyası beklenenden büyük.");
            }
            hasher.update(&chunk);
            file.write_all(&chunk).await?;
            if last_sent.elapsed() >= Duration::from_millis(150) {
                let _ = on_progress.send(received);
                last_sent = Instant::now();
            }
        }
        file.flush().await?;
        drop(file);
        if received != expected_size {
            anyhow::bail!(
                "İndirme yarım kaldı ({received} / {expected_size} bayt). Lütfen tekrar dene."
            );
        }
        let digest = hasher.finalize();
        let actual = to_hex(digest.as_slice());
        if actual != expected {
            anyhow::bail!("İndirilen dosya doğrulanamadı (sha256 uyuşmuyor). Lütfen tekrar dene.");
        }
        Ok(())
    }
    .await;
    if let Err(error) = result {
        let _ = tokio::fs::remove_file(&tmp_path).await;
        return Err(error.into());
    }
    tokio::fs::rename(&tmp_path, &cache_path).await?;
    let _ = on_progress.send(expected_size);
    Ok(cache_path.to_string_lossy().to_string())
}

fn install_update(cache: &Path, expected_sha: &str) -> anyhow::Result<()> {
    let exe = std::env::current_exe()?;
    let exe = exe.canonicalize().unwrap_or(exe);
    let update_path = sibling_path(&exe, ".update");
    let old_path = sibling_path(&exe, ".old");

    let _ = std::fs::remove_file(&update_path);
    std::fs::copy(cache, &update_path)
        .map_err(|error| anyhow::anyhow!("Yeni sürüm kopyalanamadı: {error}"))?;
    if sha256_file(&update_path)? != expected_sha {
        let _ = std::fs::remove_file(&update_path);
        anyhow::bail!("Kopyalanan güncelleme dosyası doğrulanamadı.");
    }

    #[cfg(target_os = "windows")]
    {
        let _ = std::fs::remove_file(&old_path);
        std::fs::rename(&exe, &old_path)
            .map_err(|error| anyhow::anyhow!("Çalışan launcher yeniden adlandırılamadı: {error}"))?;
        if let Err(error) = std::fs::rename(&update_path, &exe) {
            // Roll back so the launcher keeps working.
            let _ = std::fs::rename(&old_path, &exe);
            let _ = std::fs::remove_file(&update_path);
            anyhow::bail!("Yeni sürüm yerine konulamadı: {error}");
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        if let Err(error) = std::fs::rename(&update_path, &exe) {
            let _ = std::fs::remove_file(&update_path);
            anyhow::bail!("Yeni sürüm yerine konulamadı: {error}");
        }
    }
    Ok(())
}

/// Replaces the running executable with the downloaded update and restarts
/// the launcher. The cache file is verified again before it is installed.
#[tauri::command]
pub async fn blockium_update_apply(app: tauri::AppHandle, update: BlockiumUpdateInfo) -> Result<()> {
    let expected = validate_update(&update)?;
    let expected_size = update.size_bytes;
    let cache_path = cache_path_for(&expected).await?;

    let check_path = cache_path.clone();
    let check_sha = expected.clone();
    let cached_ok = tauri::async_runtime::spawn_blocking(move || match std::fs::metadata(&check_path) {
        Ok(meta) if meta.len() == expected_size => {
            sha256_file(&check_path).map(|sha| sha == check_sha).unwrap_or(false)
        }
        _ => false,
    })
    .await?;
    if !cached_ok {
        return Err(anyhow::anyhow!("İndirilen güncelleme dosyası bulunamadı ya da bozuk. Lütfen tekrar indir.").into());
    }

    let install_sha = expected.clone();
    tauri::async_runtime::spawn_blocking(move || install_update(&cache_path, &install_sha))
        .await??;

    tracing::info!("Installed launcher update {}; restarting", update.version);
    app.restart();
}
