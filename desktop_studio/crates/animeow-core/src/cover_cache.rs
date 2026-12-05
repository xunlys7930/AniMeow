use crate::cloud::{
    build_remote_cover_candidates, canonicalize_remote_cover_cache_key, detect_image_extension,
    is_valid_proxy_segment_url,
};
use crate::{Result, StudioError};
use axum::http::StatusCode;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, RwLock};
use std::time::{Duration, Instant, SystemTime};
use tokio::sync::{Mutex, Notify, Semaphore};
use uuid::Uuid;

pub const DEFAULT_MAX_CACHE_BYTES: u64 = 1024 * 1024 * 1024;
pub const DEFAULT_MAX_CACHE_FILES: usize = 10_000;
pub const MAX_SINGLE_COVER_BYTES: usize = 12 * 1024 * 1024;
pub const MIN_SINGLE_COVER_BYTES: usize = 64;
pub const NEGATIVE_CACHE_TTL: Duration = Duration::from_secs(60);
pub const MAX_CONCURRENT_FETCHES: usize = 10;
const PRUNE_EVERY_WRITES: usize = 24;
const IMAGE_EXTS: &[&str] = &["jpg", "png", "webp", "gif"];

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoverCacheStats {
    pub file_count: usize,
    pub total_bytes: u64,
    pub max_bytes: u64,
    pub cache_dir: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoverCacheClearResult {
    pub removed_count: usize,
    pub freed_bytes: u64,
    pub message: String,
}

#[derive(Debug, Clone)]
pub struct CachedCoverBytes {
    pub bytes: Vec<u8>,
    pub mime: &'static str,
    pub etag: String,
}

#[derive(Clone)]
pub struct CoverCache {
    cache_dir: Arc<RwLock<Option<PathBuf>>>,
    max_bytes: u64,
    max_files: usize,
    http_client: reqwest::Client,
    fetch_semaphore: Arc<Semaphore>,
    in_flight: Arc<Mutex<HashMap<String, Arc<Notify>>>>,
    negative_cache: Arc<RwLock<HashMap<String, Instant>>>,
    writes_since_prune: Arc<AtomicUsize>,
}

struct InFlightGuard {
    key: String,
    notify: Arc<Notify>,
    map: Arc<Mutex<HashMap<String, Arc<Notify>>>>,
}

impl Drop for InFlightGuard {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.map.try_lock() {
            guard.remove(&self.key);
            self.notify.notify_waiters();
            return;
        }
        if let Ok(handle) = tokio::runtime::Handle::try_current() {
            let key = self.key.clone();
            let notify = Arc::clone(&self.notify);
            let map = Arc::clone(&self.map);
            handle.spawn(async move {
                let mut guard = map.lock().await;
                guard.remove(&key);
                notify.notify_waiters();
            });
        }
    }
}

impl CoverCache {
    pub fn new(cache_dir: Option<PathBuf>) -> Result<Self> {
        Self::new_with_limits(cache_dir, DEFAULT_MAX_CACHE_BYTES, DEFAULT_MAX_CACHE_FILES)
    }

    pub fn new_with_limits(
        cache_dir: Option<PathBuf>,
        max_bytes: u64,
        max_files: usize,
    ) -> Result<Self> {
        let redirect_policy = reqwest::redirect::Policy::custom(|attempt| {
            if attempt.previous().len() >= 5 {
                return attempt.error(std::io::Error::new(
                    std::io::ErrorKind::InvalidInput,
                    "远程封面重定向次数过多",
                ));
            }
            if !is_valid_proxy_segment_url(attempt.url().as_str()) {
                return attempt.error(std::io::Error::new(
                    std::io::ErrorKind::InvalidInput,
                    "远程封面重定向目标地址不受支持",
                ));
            }
            attempt.follow()
        });

        let http_client = reqwest::Client::builder()
            .connect_timeout(Duration::from_secs(3))
            .timeout(Duration::from_secs(6))
            .redirect(redirect_policy)
            .user_agent("AniMeowStudio/2.3 (https://www.xunlys.top)")
            .build()
            .map_err(|e| StudioError::InvalidInput(format!("初始化封面缓存客户端失败：{e}")))?;

        Ok(Self {
            cache_dir: Arc::new(RwLock::new(cache_dir)),
            max_bytes,
            max_files,
            http_client,
            fetch_semaphore: Arc::new(Semaphore::new(MAX_CONCURRENT_FETCHES)),
            in_flight: Arc::new(Mutex::new(HashMap::new())),
            negative_cache: Arc::new(RwLock::new(HashMap::new())),
            writes_since_prune: Arc::new(AtomicUsize::new(0)),
        })
    }

    pub fn set_cache_dir(&self, dir: PathBuf) {
        if let Ok(mut guard) = self.cache_dir.write() {
            *guard = Some(dir);
        }
    }

    fn current_cache_dir(&self) -> Option<PathBuf> {
        self.cache_dir.read().ok().and_then(|g| g.clone())
    }

    pub fn cache_key_hash(raw_url: &str) -> Option<String> {
        let canonical = canonicalize_remote_cover_cache_key(raw_url)?;
        let mut hasher = Sha256::new();
        hasher.update(canonical.as_bytes());
        Some(hex::encode(hasher.finalize()))
    }

    /// 仅根据 URL 计算当前若命中磁盘缓存时的 ETag（免读文件内容即可响应 304）。
    pub fn cached_etag_if_present(&self, raw_url: &str) -> Option<String> {
        if !is_valid_proxy_segment_url(raw_url) {
            return None;
        }
        let hash = Self::cache_key_hash(raw_url)?;
        let dir = self.current_cache_dir()?;
        for ext in IMAGE_EXTS {
            if dir.join(format!("{hash}.{ext}")).is_file() {
                return Some(format!("\"{hash}\""));
            }
        }
        None
    }

    pub fn cached_etag_if_present_sized(
        &self,
        raw_url: &str,
        max_width: Option<u32>,
    ) -> Option<String> {
        let Some(w) = max_width else {
            return self.cached_etag_if_present(raw_url);
        };
        if !is_valid_proxy_segment_url(raw_url) {
            return None;
        }
        let hash = Self::cache_key_hash(raw_url)?;
        let dir = self.current_cache_dir()?;
        if dir.join(format!("{hash}_w{w}.jpg")).is_file() {
            return Some(format!("\"{hash}-w{w}\""));
        }
        None
    }

    pub async fn get_or_fetch_sized(
        &self,
        raw_url: &str,
        max_width: Option<u32>,
    ) -> std::result::Result<CachedCoverBytes, (StatusCode, String)> {
        let Some(w) = max_width else {
            return self.get_or_fetch(raw_url).await;
        };
        let trimmed = raw_url.trim();
        if !is_valid_proxy_segment_url(trimmed) {
            return Err((StatusCode::BAD_REQUEST, "目标封面地址不受支持".into()));
        }
        let Some(hash) = Self::cache_key_hash(trimmed) else {
            return Err((StatusCode::BAD_REQUEST, "目标封面地址为空".into()));
        };

        if let Some(dir) = self.current_cache_dir() {
            let thumb_path = dir.join(format!("{hash}_w{w}.jpg"));
            if thumb_path.is_file() {
                if let Ok(bytes) = tokio::fs::read(&thumb_path).await {
                    if bytes.len() >= MIN_SINGLE_COVER_BYTES {
                        let touch_path = thumb_path.clone();
                        tokio::task::spawn_blocking(move || touch_file_mtime(&touch_path));
                        return Ok(CachedCoverBytes {
                            bytes,
                            mime: "image/jpeg",
                            etag: format!("\"{hash}-w{w}\""),
                        });
                    }
                }
            }
        }

        let original = self.get_or_fetch(trimmed).await?;
        if original.bytes.len() <= 45 * 1024 || original.mime == "image/gif" {
            return Ok(original);
        }

        let src_bytes = original.bytes.clone();
        let thumb_opt = tokio::task::spawn_blocking(move || resize_cover_bytes(&src_bytes, w))
            .await
            .unwrap_or_else(|err| {
                eprintln!("[cover_cache] 缩略图线程执行失败：{err}");
                None
            });

        if let Some(thumb_bytes) = thumb_opt {
            if let Some(dir) = self.current_cache_dir() {
                let filename = format!("{hash}_w{w}.jpg");
                if let Err(err) = write_named_cache_file(&dir, &filename, &thumb_bytes).await {
                    eprintln!("[cover_cache] 落盘缩略图缓存失败：{err}");
                } else {
                    self.maybe_schedule_prune();
                }
            }
            return Ok(CachedCoverBytes {
                bytes: thumb_bytes,
                mime: "image/jpeg",
                etag: format!("\"{hash}-w{w}\""),
            });
        }

        Ok(original)
    }

    pub async fn get_or_fetch(
        &self,
        raw_url: &str,
    ) -> std::result::Result<CachedCoverBytes, (StatusCode, String)> {
        let trimmed = raw_url.trim();
        if !is_valid_proxy_segment_url(trimmed) {
            return Err((StatusCode::BAD_REQUEST, "目标封面地址不受支持".into()));
        }
        let Some(hash) = Self::cache_key_hash(trimmed) else {
            return Err((StatusCode::BAD_REQUEST, "目标封面地址为空".into()));
        };

        if let Some(hit) = self.read_disk_hit(&hash).await {
            return Ok(hit);
        }

        if self.is_negatively_cached(&hash) {
            return Err((StatusCode::BAD_GATEWAY, "远程封面暂不可用（短期冷却中）".into()));
        }

        loop {
            enum FlightRole {
                Leader(InFlightGuard),
                Follower(Arc<Notify>),
            }

            let role = {
                let mut map = self.in_flight.lock().await;
                if let Some(existing) = map.get(&hash) {
                    FlightRole::Follower(Arc::clone(existing))
                } else {
                    let notify = Arc::new(Notify::new());
                    map.insert(hash.clone(), Arc::clone(&notify));
                    FlightRole::Leader(InFlightGuard {
                        key: hash.clone(),
                        notify,
                        map: Arc::clone(&self.in_flight),
                    })
                }
            };

            match role {
                FlightRole::Follower(notify) => {
                    notify.notified().await;
                    if let Some(hit) = self.read_disk_hit(&hash).await {
                        return Ok(hit);
                    }
                    if self.is_negatively_cached(&hash) {
                        return Err((StatusCode::BAD_GATEWAY, "远程封面拉取失败".into()));
                    }
                    // 若领跑者因异常退出，继续下一轮重新竞争
                    continue;
                }
                FlightRole::Leader(_guard) => {
                    // 竞争成为领跑者后再复查一次磁盘，避免刚落盘的并发空窗
                    if let Some(hit) = self.read_disk_hit(&hash).await {
                        return Ok(hit);
                    }
                    return self.fetch_and_store(trimmed, &hash).await;
                }
            }
        }
    }

    async fn read_disk_hit(&self, hash: &str) -> Option<CachedCoverBytes> {
        let dir = self.current_cache_dir()?;
        for ext in IMAGE_EXTS {
            let path = dir.join(format!("{hash}.{ext}"));
            if path.is_file() {
                if let Ok(bytes) = tokio::fs::read(&path).await {
                    if bytes.len() >= MIN_SINGLE_COVER_BYTES {
                        touch_file_mtime(&path);
                        return Some(CachedCoverBytes {
                            bytes,
                            mime: mime_for_ext(ext),
                            etag: format!("\"{hash}\""),
                        });
                    }
                }
            }
        }
        None
    }

    fn maybe_schedule_prune(&self) {
        if self.writes_since_prune.fetch_add(1, Ordering::Relaxed) + 1 >= PRUNE_EVERY_WRITES {
            self.writes_since_prune.store(0, Ordering::Relaxed);
            let cache_clone = self.clone();
            tokio::task::spawn_blocking(move || {
                if let Err(err) = cache_clone.prune_lru() {
                    eprintln!("[cover_cache] 后台清理 LRU 缓存失败：{err}");
                }
            });
        }
    }

    fn is_negatively_cached(&self, hash: &str) -> bool {
        let Ok(guard) = self.negative_cache.read() else {
            return false;
        };
        guard
            .get(hash)
            .is_some_and(|ts| ts.elapsed() < NEGATIVE_CACHE_TTL)
    }

    fn record_negative(&self, hash: &str) {
        if let Ok(mut guard) = self.negative_cache.write() {
            let now = Instant::now();
            guard.retain(|_, ts| now.duration_since(*ts) < NEGATIVE_CACHE_TTL);
            if guard.len() >= 1024 {
                guard.clear();
            }
            guard.insert(hash.to_string(), now);
        }
    }

    async fn fetch_and_store(
        &self,
        raw_url: &str,
        hash: &str,
    ) -> std::result::Result<CachedCoverBytes, (StatusCode, String)> {
        let _permit = self
            .fetch_semaphore
            .acquire()
            .await
            .map_err(|_| (StatusCode::INTERNAL_SERVER_ERROR, "缓存并发队列已关闭".into()))?;

        let candidates = build_remote_cover_candidates(raw_url);
        let mut last_err = String::from("远程封面拉取失败");
        for cand in candidates {
            if !is_valid_proxy_segment_url(&cand) {
                last_err = "候选封面地址不受支持".into();
                continue;
            }
            match self.http_client.get(&cand).send().await {
                Ok(resp) if resp.status().is_success() => {
                    let bytes = match resp.bytes().await {
                        Ok(b) => b.to_vec(),
                        Err(e) => {
                            last_err = format!("读取封面字节失败：{e}");
                            continue;
                        }
                    };
                    if bytes.len() < MIN_SINGLE_COVER_BYTES || bytes.len() > MAX_SINGLE_COVER_BYTES {
                        last_err = format!("封面体积异常（{} 字节）", bytes.len());
                        continue;
                    }
                    let Some(ext) = detect_image_extension(&bytes) else {
                        last_err = "远端返回非有效图片格式".into();
                        continue;
                    };

                    if let Some(dir) = self.current_cache_dir() {
                        if let Err(err) = write_cache_file(&dir, hash, ext, &bytes).await {
                            eprintln!("[cover_cache] 落盘缓存失败：{err}");
                        } else {
                            self.maybe_schedule_prune();
                        }
                    }

                    return Ok(CachedCoverBytes {
                        bytes,
                        mime: mime_for_ext(ext),
                        etag: format!("\"{hash}\""),
                    });
                }
                Ok(resp) => {
                    last_err = format!("HTTP {}", resp.status().as_u16());
                }
                Err(e) => {
                    last_err = format!("{e}");
                }
            }
        }

        self.record_negative(hash);
        Err((StatusCode::BAD_GATEWAY, last_err))
    }

    pub fn stats(&self) -> Result<CoverCacheStats> {
        let Some(dir) = self.current_cache_dir() else {
            return Ok(CoverCacheStats {
                file_count: 0,
                total_bytes: 0,
                max_bytes: self.max_bytes,
                cache_dir: String::new(),
            });
        };
        let mut file_count = 0usize;
        let mut total_bytes = 0u64;
        if dir.is_dir() {
            for entry in std::fs::read_dir(&dir)?.flatten() {
                let path = entry.path();
                if !path.is_file() {
                    continue;
                }
                if path
                    .file_name()
                    .and_then(|s| s.to_str())
                    .is_some_and(|n| n.ends_with(".tmp"))
                {
                    continue;
                }
                file_count += 1;
                total_bytes += entry.metadata().map(|m| m.len()).unwrap_or(0);
            }
        }
        Ok(CoverCacheStats {
            file_count,
            total_bytes,
            max_bytes: self.max_bytes,
            cache_dir: dir.to_string_lossy().into_owned(),
        })
    }

    pub fn clear(&self) -> Result<CoverCacheClearResult> {
        if let Ok(mut neg) = self.negative_cache.write() {
            neg.clear();
        }
        let Some(dir) = self.current_cache_dir() else {
            return Ok(CoverCacheClearResult {
                removed_count: 0,
                freed_bytes: 0,
                message: "缓存目录未配置，无需清理。".into(),
            });
        };
        if !dir.is_dir() {
            return Ok(CoverCacheClearResult {
                removed_count: 0,
                freed_bytes: 0,
                message: "封面加载缓存为空，无需清理。".into(),
            });
        }
        let mut removed_count = 0usize;
        let mut freed_bytes = 0u64;
        for entry in std::fs::read_dir(&dir)?.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let len = entry.metadata().map(|m| m.len()).unwrap_or(0);
            if std::fs::remove_file(&path).is_ok() {
                if !path
                    .file_name()
                    .and_then(|s| s.to_str())
                    .is_some_and(|n| n.ends_with(".tmp"))
                {
                    removed_count += 1;
                    freed_bytes += len;
                }
            }
        }
        let message = if removed_count == 0 {
            "封面加载缓存为空，无需清理。".into()
        } else {
            format!("已清空 {removed_count} 张封面加载缓存（不影响手传封面）。")
        };
        Ok(CoverCacheClearResult {
            removed_count,
            freed_bytes,
            message,
        })
    }

    pub fn prune_lru(&self) -> Result<(usize, u64)> {
        let Some(dir) = self.current_cache_dir() else {
            return Ok((0, 0));
        };
        if !dir.is_dir() {
            return Ok((0, 0));
        }

        struct CacheEntry {
            path: PathBuf,
            len: u64,
            mtime: SystemTime,
        }

        let mut entries = Vec::new();
        let mut total_bytes = 0u64;
        for entry in std::fs::read_dir(&dir)?.flatten() {
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            if path
                .file_name()
                .and_then(|s| s.to_str())
                .is_some_and(|n| n.ends_with(".tmp"))
            {
                let _ = std::fs::remove_file(&path);
                continue;
            }
            let Ok(meta) = entry.metadata() else {
                continue;
            };
            let len = meta.len();
            let mtime = meta.modified().unwrap_or(SystemTime::UNIX_EPOCH);
            total_bytes += len;
            entries.push(CacheEntry { path, len, mtime });
        }

        if total_bytes <= self.max_bytes && entries.len() <= self.max_files {
            return Ok((0, 0));
        }

        let target_bytes = (self.max_bytes * 85) / 100;
        entries.sort_by_key(|e| e.mtime);
        let mut remaining_count = entries.len();
        let mut removed_count = 0usize;
        let mut freed_bytes = 0u64;

        for item in entries {
            if total_bytes <= target_bytes && remaining_count <= self.max_files {
                break;
            }
            if std::fs::remove_file(&item.path).is_ok() {
                total_bytes = total_bytes.saturating_sub(item.len);
                remaining_count = remaining_count.saturating_sub(1);
                removed_count += 1;
                freed_bytes += item.len;
            }
        }
        Ok((removed_count, freed_bytes))
    }
}

pub fn normalize_thumb_width(raw: Option<u32>) -> Option<u32> {
    match raw {
        None | Some(0) => None,
        Some(1..=400) => Some(360),
        Some(401..=640) => Some(540),
        Some(_) => None,
    }
}

pub(crate) fn resize_cover_bytes(raw_bytes: &[u8], max_width: u32) -> Option<Vec<u8>> {
    let img = match image::load_from_memory(raw_bytes) {
        Ok(i) => i,
        Err(err) => {
            eprintln!("[cover_cache] 解码原图生成缩略图失败：{err}");
            return None;
        }
    };
    if img.width() <= max_width {
        return None;
    }
    let resized = img.resize(max_width, u32::MAX, image::imageops::FilterType::Triangle);
    let mut out = Vec::new();
    let mut encoder = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 84);
    if let Err(err) = encoder.encode_image(&resized.to_rgb8()) {
        eprintln!("[cover_cache] 编码 JPEG 缩略图失败：{err}");
        return None;
    }
    if !out.is_empty() && out.len() < raw_bytes.len() {
        Some(out)
    } else {
        None
    }
}

async fn write_named_cache_file(dir: &Path, filename: &str, bytes: &[u8]) -> Result<()> {
    tokio::fs::create_dir_all(dir).await?;
    let target = dir.join(filename);
    let tmp = dir.join(format!("{filename}.{}.tmp", &Uuid::new_v4().simple().to_string()[..8]));
    tokio::fs::write(&tmp, bytes).await?;
    if let Err(err) = tokio::fs::rename(&tmp, &target).await {
        if target.is_file() {
            let _ = tokio::fs::remove_file(&tmp).await;
        } else {
            let _ = tokio::fs::remove_file(&tmp).await;
            return Err(err.into());
        }
    }
    Ok(())
}

async fn write_cache_file(dir: &Path, hash: &str, ext: &str, bytes: &[u8]) -> Result<()> {
    write_named_cache_file(dir, &format!("{hash}.{ext}"), bytes).await
}

fn touch_file_mtime(path: &Path) {
    match std::fs::File::options().write(true).open(path) {
        Ok(file) => {
            if let Err(err) = file.set_modified(SystemTime::now()) {
                eprintln!("[cover_cache] 更新缓存文件时间戳失败：{err}");
            }
        }
        Err(err) => {
            eprintln!("[cover_cache] 打开缓存文件更新时间戳失败：{err}");
        }
    }
}

pub fn mime_for_ext(ext: &str) -> &'static str {
    match ext {
        "png" => "image/png",
        "webp" => "image/webp",
        "gif" => "image/gif",
        _ => "image/jpeg",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn canonicalize_unifies_bgm_and_mirror() {
        let a = CoverCache::cache_key_hash("https://lain.bgm.tv/pic/cover/l/ab/cd/123.jpg").unwrap();
        let b = CoverCache::cache_key_hash("https://img-bgm.xunlys.top/pic/cover/l/ab/cd/123.jpg").unwrap();
        let c = CoverCache::cache_key_hash("http://lain.bgm.tv/pic/cover/l/ab/cd/123.jpg").unwrap();
        assert_eq!(a, b);
        assert_eq!(a, c);
    }

    #[tokio::test]
    async fn blocks_ssrf_local_and_private_urls() {
        let dir = tempfile::tempdir().unwrap();
        let cache = CoverCache::new(Some(dir.path().to_path_buf())).unwrap();
        for bad in [
            "http://127.0.0.1/pic.jpg",
            "http://localhost/pic.jpg",
            "http://192.168.1.10/pic.jpg",
            "file:///C:/Windows/win.ini",
        ] {
            let res = cache.get_or_fetch(bad).await;
            assert!(res.is_err(), "expected SSRF rejection for {bad}");
            assert_eq!(res.unwrap_err().0, StatusCode::BAD_REQUEST);
        }
    }

    #[tokio::test]
    async fn disk_hit_stats_clear_and_lru_prune() {
        let dir = tempfile::tempdir().unwrap();
        let cache = CoverCache::new_with_limits(Some(dir.path().to_path_buf()), 300, 2).unwrap();

        let url1 = "https://example.com/1.jpg";
        let url2 = "https://example.com/2.jpg";
        let url3 = "https://example.com/3.jpg";
        let h1 = CoverCache::cache_key_hash(url1).unwrap();
        let h2 = CoverCache::cache_key_hash(url2).unwrap();
        let h3 = CoverCache::cache_key_hash(url3).unwrap();

        let payload = vec![0xFFu8; 120];
        let mut jpg1 = payload.clone();
        jpg1[0] = 0xFF;
        jpg1[1] = 0xD8;
        jpg1[2] = 0xFF;
        write_cache_file(dir.path(), &h1, "jpg", &jpg1).await.unwrap();
        std::thread::sleep(Duration::from_millis(20));
        write_cache_file(dir.path(), &h2, "jpg", &jpg1).await.unwrap();
        std::thread::sleep(Duration::from_millis(20));
        write_cache_file(dir.path(), &h3, "jpg", &jpg1).await.unwrap();

        let hit = cache.get_or_fetch(url1).await.unwrap();
        assert_eq!(hit.mime, "image/jpeg");
        assert_eq!(hit.bytes.len(), 120);

        let st = cache.stats().unwrap();
        assert_eq!(st.file_count, 3);
        assert_eq!(st.total_bytes, 360);

        // url1 刚被命中刷新过 mtime，淘汰应先删 url2
        let (removed, freed) = cache.prune_lru().unwrap();
        assert_eq!(removed, 1);
        assert_eq!(freed, 120);
        assert!(dir.path().join(format!("{h1}.jpg")).is_file());
        assert!(!dir.path().join(format!("{h2}.jpg")).is_file());

        let cleared = cache.clear().unwrap();
        assert_eq!(cleared.removed_count, 2);
        assert_eq!(cache.stats().unwrap().file_count, 0);
    }

    #[test]
    fn normalize_thumb_width_buckets_inputs() {
        assert_eq!(normalize_thumb_width(None), None);
        assert_eq!(normalize_thumb_width(Some(0)), None);
        assert_eq!(normalize_thumb_width(Some(120)), Some(360));
        assert_eq!(normalize_thumb_width(Some(360)), Some(360));
        assert_eq!(normalize_thumb_width(Some(400)), Some(360));
        assert_eq!(normalize_thumb_width(Some(401)), Some(540));
        assert_eq!(normalize_thumb_width(Some(640)), Some(540));
        assert_eq!(normalize_thumb_width(Some(641)), None);
    }

    #[test]
    fn resize_cover_bytes_shrinks_large_png_and_skips_small_or_corrupt() {
        let mut big = image::RgbImage::new(900, 1350);
        for (x, y, px) in big.enumerate_pixels_mut() {
            *px = image::Rgb([(x % 251) as u8, (y % 251) as u8, ((x + y) % 251) as u8]);
        }
        let mut png_bytes = Vec::new();
        image::DynamicImage::ImageRgb8(big)
            .write_to(&mut std::io::Cursor::new(&mut png_bytes), image::ImageFormat::Png)
            .unwrap();

        let resized = resize_cover_bytes(&png_bytes, 360).expect("expected resized jpeg");
        assert!(resized.len() < png_bytes.len());
        let decoded = image::load_from_memory(&resized).unwrap();
        assert_eq!(decoded.width(), 360);
        assert_eq!(decoded.height(), 540);

        let small = image::RgbImage::new(200, 300);
        let mut small_png = Vec::new();
        image::DynamicImage::ImageRgb8(small)
            .write_to(&mut std::io::Cursor::new(&mut small_png), image::ImageFormat::Png)
            .unwrap();
        assert!(resize_cover_bytes(&small_png, 360).is_none());

        assert!(resize_cover_bytes(b"not-an-image", 360).is_none());
    }

    #[tokio::test]
    async fn sized_thumbnail_roundtrip_managed_by_stats_and_clear() {
        let dir = tempfile::tempdir().unwrap();
        let cache = CoverCache::new(Some(dir.path().to_path_buf())).unwrap();
        let url = "https://example.com/big_cover.png";
        let hash = CoverCache::cache_key_hash(url).unwrap();

        let mut big = image::RgbImage::new(800, 1200);
        for (x, y, px) in big.enumerate_pixels_mut() {
            let h = (x.wrapping_mul(2654435761) ^ y.wrapping_mul(2246822519)).wrapping_mul(1103515245);
            *px = image::Rgb([
                ((h >> 16) & 0xff) as u8,
                ((h >> 8) & 0xff) as u8,
                (h & 0xff) as u8,
            ]);
        }
        let mut png_bytes = Vec::new();
        image::DynamicImage::ImageRgb8(big)
            .write_to(&mut std::io::Cursor::new(&mut png_bytes), image::ImageFormat::Png)
            .unwrap();

        write_cache_file(dir.path(), &hash, "png", &png_bytes).await.unwrap();

        let thumb1 = cache.get_or_fetch_sized(url, Some(360)).await.unwrap();
        assert_eq!(thumb1.mime, "image/jpeg");
        assert_eq!(thumb1.etag, format!("\"{hash}-w360\""));
        assert!(thumb1.bytes.len() < png_bytes.len());
        assert!(dir.path().join(format!("{hash}_w360.jpg")).is_file());
        assert_eq!(
            cache.cached_etag_if_present_sized(url, Some(360)),
            Some(format!("\"{hash}-w360\""))
        );

        let st = cache.stats().unwrap();
        assert_eq!(st.file_count, 2);

        let thumb2 = cache.get_or_fetch_sized(url, Some(360)).await.unwrap();
        assert_eq!(thumb2.bytes, thumb1.bytes);

        let cleared = cache.clear().unwrap();
        assert_eq!(cleared.removed_count, 2);
        assert_eq!(cache.stats().unwrap().file_count, 0);
    }
}
