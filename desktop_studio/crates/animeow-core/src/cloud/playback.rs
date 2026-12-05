use super::{cloud_json_request, urlencoding_component};
use crate::{Result, StudioError};
use reqwest::Method;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::Path;

// ============================================================================
// 在线追番播放源网关（复用 Android 端 /api/playback/* 同源服务契约）
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackSource {
    pub id: String,
    pub name: String,
    pub version: String,
    pub rules_version: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackWork {
    pub id: String,
    pub title: String,
    pub cover_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackEpisode {
    pub id: String,
    pub label: String,
    pub number: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackLine {
    pub id: String,
    pub name: String,
    pub episodes: Vec<PlaybackEpisode>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaybackStream {
    pub url: String,
    pub mime_type: String,
    pub headers: HashMap<String, String>,
}

fn is_public_playback_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    if lower.is_empty()
        || !lower.contains('.')
        || lower.starts_with('[')
        || lower == "localhost"
        || lower.ends_with(".local")
        || lower.ends_with(".internal")
        || lower.ends_with(".localhost")
    {
        return false;
    }
    if lower.parse::<std::net::IpAddr>().is_ok() {
        return false;
    }
    true
}

pub fn is_valid_playback_url(raw: &str) -> bool {
    let Ok(parsed) = reqwest::Url::parse(raw.trim()) else {
        return false;
    };
    if parsed.scheme() != "https" || !parsed.username().is_empty() || parsed.password().is_some() {
        return false;
    }
    if let Some(port) = parsed.port() {
        if port != 443 {
            return false;
        }
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    is_public_playback_host(host)
}

/// 本地 HLS 代理重写分片校验：允许公网域名 http/https，依然严格拒绝回环、内网与裸 IP
pub fn is_valid_proxy_segment_url(raw: &str) -> bool {
    let Ok(parsed) = reqwest::Url::parse(raw.trim()) else {
        return false;
    };
    if !matches!(parsed.scheme(), "https" | "http")
        || !parsed.username().is_empty()
        || parsed.password().is_some()
    {
        return false;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    is_public_playback_host(host)
}

pub async fn fetch_playback_sources(studio_data_dir: &Path) -> Result<Vec<PlaybackSource>> {
    let val = cloud_json_request(
        studio_data_dir,
        Method::GET,
        "api/playback/sources",
        None,
        false,
        15,
    )
    .await?;
    let mut out = Vec::new();
    let rows_opt = val
        .as_array()
        .or_else(|| val.get("data").and_then(|d| d.as_array()));
    if let Some(rows) = rows_opt {
        for r in rows {
            let id = r.get("id").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
            let name = r.get("name").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
            if id.is_empty() || name.is_empty() {
                continue;
            }
            out.push(PlaybackSource {
                id,
                name,
                version: r.get("version").and_then(|v| v.as_str()).unwrap_or("").to_string(),
                rules_version: r
                    .get("rulesVersion")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string(),
            });
        }
    }
    Ok(out)
}

pub async fn search_playback_works(
    studio_data_dir: &Path,
    source: &str,
    query: &str,
) -> Result<Vec<PlaybackWork>> {
    let q = query.trim();
    if q.is_empty() {
        return Ok(Vec::new());
    }
    let path = format!(
        "api/playback/search?source={}&q={}",
        urlencoding_component(source.trim()),
        urlencoding_component(q)
    );
    let val = cloud_json_request(studio_data_dir, Method::GET, &path, None, false, 18).await?;
    let mut out = Vec::new();
    let rows_opt = val
        .as_array()
        .or_else(|| val.get("data").and_then(|d| d.as_array()));
    if let Some(rows) = rows_opt {
        for r in rows {
            let id = r.get("id").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
            let title = r.get("title").and_then(|v| v.as_str()).unwrap_or("").trim().to_string();
            if id.is_empty() || title.is_empty() {
                continue;
            }
            out.push(PlaybackWork {
                id,
                title,
                cover_url: r.get("coverUrl").and_then(|v| v.as_str()).unwrap_or("").to_string(),
            });
        }
    }
    Ok(out)
}

pub async fn fetch_playback_episodes(
    studio_data_dir: &Path,
    source: &str,
    work_id: &str,
) -> Result<Vec<PlaybackLine>> {
    let path = format!(
        "api/playback/episodes?source={}&workId={}",
        urlencoding_component(source.trim()),
        urlencoding_component(work_id.trim())
    );
    let val = cloud_json_request(studio_data_dir, Method::GET, &path, None, false, 18).await?;
    let mut lines = Vec::new();
    let arr_opt = val
        .get("lines")
        .or_else(|| val.get("data").and_then(|d| d.get("lines")))
        .and_then(|l| l.as_array());
    if let Some(arr) = arr_opt {
        for line in arr {
            let id = line.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
            let name = line.get("name").and_then(|v| v.as_str()).unwrap_or("默认线路").to_string();
            let mut eps = Vec::new();
            if let Some(ep_arr) = line.get("episodes").and_then(|e| e.as_array()) {
                for ep in ep_arr {
                    let eid = ep.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
                    let label = ep.get("label").and_then(|v| v.as_str()).unwrap_or("").to_string();
                    if eid.is_empty() {
                        continue;
                    }
                    let number = ep.get("number").and_then(|v| v.as_i64()).filter(|&n| n > 0);
                    eps.push(PlaybackEpisode {
                        id: eid,
                        label,
                        number,
                    });
                }
            }
            lines.push(PlaybackLine {
                id,
                name,
                episodes: eps,
            });
        }
    }
    Ok(lines)
}

pub async fn resolve_playback_stream(
    studio_data_dir: &Path,
    source: &str,
    work_id: &str,
    episode_id: &str,
) -> Result<PlaybackStream> {
    let path = format!(
        "api/playback/resolve?source={}&workId={}&episodeId={}",
        urlencoding_component(source.trim()),
        urlencoding_component(work_id.trim()),
        urlencoding_component(episode_id.trim())
    );
    let val = cloud_json_request(studio_data_dir, Method::GET, &path, None, false, 22).await?;
    let data = val.get("data").unwrap_or(&val);
    let url = data
        .get("url")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    if !is_valid_playback_url(&url) {
        return Err(StudioError::InvalidInput(
            "来源返回的播放地址不可用，请切换其他线路".into(),
        ));
    }
    let mime_type = data
        .get("mimeType")
        .and_then(|v| v.as_str())
        .unwrap_or("application/x-mpegURL")
        .to_string();
    let mut headers = HashMap::new();
    if let Some(obj) = data.get("headers").and_then(|v| v.as_object()) {
        for key in ["Referer", "User-Agent"] {
            if let Some(hv) = obj.get(key).and_then(|v| v.as_str()) {
                let clean = hv.trim();
                if !clean.is_empty() && !clean.contains('\r') && !clean.contains('\n') {
                    headers.insert(key.to_string(), clean.to_string());
                }
            }
        }
    }
    Ok(PlaybackStream {
        url,
        mime_type,
        headers,
    })
}
