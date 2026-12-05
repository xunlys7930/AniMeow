use crate::cloud::search_bangumi_via_server_first;
use crate::studio_features::RemoteCatalogHit;
use crate::{Result, StudioError};
use std::collections::HashMap;
use std::path::Path;
use std::sync::{LazyLock, Mutex};
use std::time::{Duration, Instant};

const BANGUMI_CACHE_TTL: Duration = Duration::from_secs(600);

static BANGUMI_SEARCH_CACHE: LazyLock<
    Mutex<HashMap<(String, String), (Instant, Vec<RemoteCatalogHit>)>>,
> = LazyLock::new(|| Mutex::new(HashMap::new()));

static BANGUMI_HIT_BY_ID_CACHE: LazyLock<
    Mutex<HashMap<String, (Instant, RemoteCatalogHit)>>,
> = LazyLock::new(|| Mutex::new(HashMap::new()));

pub(crate) fn lookup_cached_bangumi_hit(subject_id: &str) -> Option<RemoteCatalogHit> {
    let sid = subject_id.trim();
    if sid.is_empty() {
        return None;
    }
    let cache = BANGUMI_HIT_BY_ID_CACHE.lock().ok()?;
    let (ts, hit) = cache.get(sid)?;
    (ts.elapsed() < Duration::from_secs(1800)).then(|| hit.clone())
}

fn record_bangumi_hits_by_id(hits: &[RemoteCatalogHit]) {
    if hits.is_empty() {
        return;
    }
    if let Ok(mut cache) = BANGUMI_HIT_BY_ID_CACHE.lock() {
        if cache.len() >= 2048 {
            cache.retain(|_, (ts, _)| ts.elapsed() < Duration::from_secs(1800));
        }
        let now = Instant::now();
        for h in hits {
            if !h.external_id.trim().is_empty() {
                cache.insert(h.external_id.trim().to_string(), (now, h.clone()));
            }
        }
    }
}

/// 仅在缓存缺失或已过期时补种轻量 Bangumi 条目信息（绝不覆盖搜索写入的更完整条目），
/// 供关联缺口扫描提前缓存封面/原名，在批量新建超时兜底时避免落成无封面骨架。
pub(crate) fn seed_bangumi_hit_cache_if_absent(hits: &[RemoteCatalogHit]) {
    if hits.is_empty() {
        return;
    }
    if let Ok(mut cache) = BANGUMI_HIT_BY_ID_CACHE.lock() {
        if cache.len() >= 2048 {
            cache.retain(|_, (ts, _)| ts.elapsed() < Duration::from_secs(1800));
        }
        let now = Instant::now();
        for h in hits {
            let sid = h.external_id.trim();
            if sid.is_empty() {
                continue;
            }
            let fresh_exists = cache
                .get(sid)
                .is_some_and(|(ts, _)| ts.elapsed() < Duration::from_secs(1800));
            if !fresh_exists {
                cache.insert(sid.to_string(), (now, h.clone()));
            }
        }
    }
}

pub(in crate::agent) async fn cached_bangumi_search(
    studio_data_dir: &Path,
    keyword: &str,
    kind: &str,
) -> Result<Vec<RemoteCatalogHit>> {
    let clean_kw = keyword.trim();
    if clean_kw.is_empty() {
        return Ok(Vec::new());
    }
    let key = (
        format!("{}::{kind}", studio_data_dir.to_string_lossy()),
        clean_kw.to_ascii_lowercase(),
    );
    if let Ok(cache) = BANGUMI_SEARCH_CACHE.lock() {
        if let Some((ts, hits)) = cache.get(&key) {
            if ts.elapsed() < BANGUMI_CACHE_TTL {
                return Ok(hits.clone());
            }
        }
    }

    let mut last_err = None;
    for attempt in 0..2 {
        match search_bangumi_via_server_first(studio_data_dir, clean_kw, kind).await {
            Ok(hits) => {
                record_bangumi_hits_by_id(&hits);
                if let Ok(mut cache) = BANGUMI_SEARCH_CACHE.lock() {
                    if cache.len() > 512 {
                        cache.retain(|_, (ts, _)| ts.elapsed() < BANGUMI_CACHE_TTL);
                    }
                    cache.insert(key, (Instant::now(), hits.clone()));
                }
                return Ok(hits);
            }
            Err(e) => {
                let msg = e.to_string();
                let retryable = msg.contains("429")
                    || msg.contains("timeout")
                    || msg.contains("timed out")
                    || msg.contains("502")
                    || msg.contains("503")
                    || msg.contains("504");
                last_err = Some(e);
                if retryable && attempt == 0 {
                    tokio::time::sleep(Duration::from_millis(350)).await;
                    continue;
                }
                break;
            }
        }
    }
    Err(last_err.unwrap_or_else(|| StudioError::InvalidInput("Bangumi 检索失败".into())))
}
