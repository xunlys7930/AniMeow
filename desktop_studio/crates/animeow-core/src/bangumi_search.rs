use crate::studio_features::RemoteCatalogHit;
use crate::{Result, StudioError};
use serde_json::{json, Value};
use std::collections::HashSet;

const BANGUMI_PRIMARY: &str = "https://api.bgm.tv";
const BANGUMI_MIRROR: &str = "https://api-bgm.xunlys.top";
const STUDIO_USER_AGENT: &str = "AniMeowStudio/0.2.0 (+https://github.com/xunlys7930/AniMeow)";

static SHARED_BGM_SEARCH_CLIENT: std::sync::LazyLock<std::result::Result<reqwest::Client, String>> =
    std::sync::LazyLock::new(|| {
        reqwest::Client::builder()
            .user_agent(STUDIO_USER_AGENT)
            .connect_timeout(std::time::Duration::from_secs(3))
            .timeout(std::time::Duration::from_secs(5))
            .build()
            .map_err(|e| format!("HTTP 客户端初始化失败：{e}"))
    });

pub(crate) fn live_action_tags(subject: &Value, subject_type: i64) -> Vec<String> {
    if subject_type != 6 {
        return Vec::new();
    }
    subject["tags"].as_array().into_iter().flatten()
        .filter_map(|tag| tag["name"].as_str())
        .map(|name| match name.trim() {
            "特撮" | "特攝" => "特摄",
            trimmed => trimmed,
        })
        .filter(|name| !name.is_empty())
        .take(20)
        .map(str::to_owned)
        .collect()
}

/// 通过官方 HTTPS 线路（超时自动回退 `api-bgm.xunlys.top` 镜像）检索 Bangumi 四类条目，供 `Ctrl+K` 极速入库使用
pub async fn search_bangumi_subjects(keyword: &str, kind: &str) -> Result<Vec<RemoteCatalogHit>> {
    let q = keyword.trim();
    if q.is_empty() {
        return Ok(Vec::new());
    }
    let bgm_type = match kind {
        "book" => 1,
        "audio" => 3,
        "game" => 4,
        "live_action" => 6,
        _ => 2,
    };
    let normalized_kind = match bgm_type {
        1 => "book",
        3 => "audio",
        4 => "game",
        6 => "live_action",
        _ => "anime",
    };

    let client = SHARED_BGM_SEARCH_CLIENT
        .as_ref()
        .cloned()
        .map_err(|e| StudioError::InvalidInput(e.clone()))?;

    let body = json!({
        "keyword": q,
        "filter": { "type": [bgm_type] }
    });

    // 国内免梯子优先走自建镜像，失败再回退 Bangumi 官方线路
    let payload = match post_bgm_search(&client, BANGUMI_MIRROR, &body).await {
        Ok(val) => val,
        Err(_) => post_bgm_search(&client, BANGUMI_PRIMARY, &body).await?,
    };

    let mut hits = Vec::new();
    if let Some(arr) = payload.get("data").and_then(Value::as_array) {
        for item in arr.iter().take(12) {
            if item["type"].as_i64().is_some_and(|item_type| item_type != bgm_type) {
                continue;
            }
            let Some(id_num) = item.get("id").and_then(Value::as_i64) else {
                continue;
            };
            let name = item.get("name").and_then(Value::as_str).unwrap_or("").trim();
            let name_cn = item
                .get("name_cn")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim();
            let title = if !name_cn.is_empty() { name_cn } else { name };
            if title.is_empty() {
                continue;
            }
            let cover = item
                .get("images")
                .and_then(|im| {
                    im.get("common")
                        .or_else(|| im.get("medium"))
                        .or_else(|| im.get("large"))
                })
                .and_then(Value::as_str)
                .unwrap_or("")
                .replace("http://", "https://");
            let date = item
                .get("date")
                .and_then(Value::as_str)
                .unwrap_or("")
                .trim()
                .to_string();
            let eps = item
                .get("eps")
                .or_else(|| item.get("total_episodes"))
                .and_then(Value::as_i64)
                .unwrap_or(0);
            let score = item
                .get("rating")
                .and_then(|r| r.get("score"))
                .and_then(Value::as_f64)
                .filter(|&s| s > 0.0);
            let summary = item
                .get("summary")
                .and_then(Value::as_str)
                .unwrap_or("")
                .chars()
                .take(180)
                .collect::<String>();
            let platform = item
                .get("platform")
                .and_then(Value::as_str)
                .unwrap_or("")
                .to_string();

            hits.push(RemoteCatalogHit {
                tags: live_action_tags(item, bgm_type),
                kind: normalized_kind.to_string(),
                external_source: "bangumi".into(),
                external_id: id_num.to_string(),
                title: title.to_string(),
                original_title: name.to_string(),
                cover_url: cover,
                release_date: date,
                total_episodes: eps,
                public_score: score,
                studio_or_circle: platform,
                synopsis: summary,
            });
        }
    }
    if should_fallback_legacy_bgm_search(&hits, q, normalized_kind) {
        match get_bgm_legacy_search_direct(q, bgm_type, normalized_kind).await {
            Ok(legacy_hits) => {
                hits = merge_bgm_hits_with_exact_top(hits, legacy_hits, q);
            }
            Err(err) => {
                eprintln!("[animeow-bangumi] 直连旧版全文补查失败，保留 v0 结果: {err}");
            }
        }
    }
    Ok(hits)
}

pub(crate) fn is_exact_bgm_title_match(hit: &RemoteCatalogHit, keyword: &str) -> bool {
    let norm_kw = crate::agent::tools_read::normalized_title(keyword);
    !norm_kw.is_empty()
        && (crate::agent::tools_read::normalized_title(&hit.title) == norm_kw
            || crate::agent::tools_read::normalized_title(&hit.original_title) == norm_kw)
}

pub(crate) fn should_fallback_legacy_bgm_search(
    hits: &[RemoteCatalogHit],
    keyword: &str,
    kind: &str,
) -> bool {
    let has_exact = hits.iter().any(|h| is_exact_bgm_title_match(h, keyword));
    !has_exact && (kind == "book" || hits.len() < 8)
}

pub(crate) fn merge_bgm_hits_with_exact_top(
    mut primary: Vec<RemoteCatalogHit>,
    secondary: Vec<RemoteCatalogHit>,
    keyword: &str,
) -> Vec<RemoteCatalogHit> {
    let mut seen: HashSet<String> = primary.iter().map(|h| h.external_id.clone()).collect();
    for hit in secondary {
        if seen.insert(hit.external_id.clone()) {
            primary.push(hit);
        }
    }
    primary.sort_by_key(|h| !is_exact_bgm_title_match(h, keyword));
    primary
}

pub(crate) fn parse_bgm_legacy_search_list(
    payload: &Value,
    bgm_type: i64,
    normalized_kind: &str,
    api_base: Option<&str>,
) -> Vec<RemoteCatalogHit> {
    if payload.get("code").and_then(Value::as_i64) == Some(404) {
        return Vec::new();
    }
    let Some(arr) = payload.get("list").and_then(Value::as_array) else {
        return Vec::new();
    };
    let mut hits = Vec::new();
    for item in arr.iter().take(16) {
        if item["type"].as_i64().is_some_and(|t| t != bgm_type) {
            continue;
        }
        let Some(id_num) = item.get("id").and_then(Value::as_i64).filter(|&v| v > 0) else {
            continue;
        };
        let name = item.get("name").and_then(Value::as_str).unwrap_or("").trim();
        let name_cn = item
            .get("name_cn")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim();
        let title = if !name_cn.is_empty() { name_cn } else { name };
        if title.is_empty() {
            continue;
        }
        let raw_cover = item
            .get("images")
            .and_then(Value::as_object)
            .and_then(|im| {
                im.get("common")
                    .or_else(|| im.get("medium"))
                    .or_else(|| im.get("large"))
            })
            .or_else(|| item.get("image"))
            .and_then(Value::as_str)
            .unwrap_or("")
            .replace("http://", "https://");
        let cover_url = match api_base {
            Some(base) => crate::cloud::rewrite_public_cover_url(base, &raw_cover),
            None => raw_cover,
        };
        let release_date = item
            .get("air_date")
            .or_else(|| item.get("date"))
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_string();
        let total_episodes = item
            .get("eps")
            .or_else(|| item.get("total_episodes"))
            .and_then(Value::as_i64)
            .unwrap_or(0);
        let public_score = item
            .get("rating")
            .and_then(|r| r.get("score"))
            .and_then(Value::as_f64)
            .or_else(|| item.get("score").and_then(Value::as_f64))
            .filter(|&s| s > 0.0);
        let synopsis = item
            .get("summary")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .chars()
            .take(180)
            .collect::<String>();
        let studio_or_circle = item
            .get("platform")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        hits.push(RemoteCatalogHit {
            tags: Vec::new(),
            kind: normalized_kind.to_string(),
            external_source: "bangumi".into(),
            external_id: id_num.to_string(),
            title: title.to_string(),
            original_title: name.to_string(),
            cover_url,
            release_date,
            total_episodes,
            public_score,
            studio_or_circle,
            synopsis,
        });
    }
    hits
}

pub(crate) async fn get_bgm_legacy_search_direct(
    keyword: &str,
    bgm_type: i64,
    normalized_kind: &str,
) -> Result<Vec<RemoteCatalogHit>> {
    let q = keyword.trim();
    if q.is_empty() || q == "." || q == ".." {
        return Ok(Vec::new());
    }
    let client = reqwest::Client::builder()
        .user_agent(STUDIO_USER_AGENT)
        .connect_timeout(std::time::Duration::from_secs(3))
        .timeout(std::time::Duration::from_secs(5))
        .build()
        .map_err(|e| StudioError::InvalidInput(format!("HTTP 客户端初始化失败：{e}")))?;
    let encoded = crate::cloud::urlencoding_component(q);
    let payload = match get_bgm_legacy_search(&client, BANGUMI_MIRROR, &encoded, bgm_type).await {
        Ok(val) => val,
        Err(_) => get_bgm_legacy_search(&client, BANGUMI_PRIMARY, &encoded, bgm_type).await?,
    };
    Ok(parse_bgm_legacy_search_list(
        &payload,
        bgm_type,
        normalized_kind,
        None,
    ))
}

async fn get_bgm_legacy_search(
    client: &reqwest::Client,
    base: &str,
    encoded_keyword: &str,
    bgm_type: i64,
) -> Result<Value> {
    let url = format!(
        "{base}/search/subject/{encoded_keyword}?type={bgm_type}&responseGroup=medium&max_results=16"
    );
    let resp = client
        .get(url)
        .send()
        .await
        .map_err(|e| StudioError::InvalidInput(format!("外部资料源连接失败：{e}")))?;
    if !resp.status().is_success() {
        return Err(StudioError::InvalidInput(format!(
            "外部资料源返回状态码 {}",
            resp.status().as_u16()
        )));
    }
    resp.json::<Value>()
        .await
        .map_err(|e| StudioError::InvalidInput(format!("外部资料响应解析失败：{e}")))
}

async fn post_bgm_search(client: &reqwest::Client, base: &str, body: &Value) -> Result<Value> {
    let url = format!("{base}/v0/search/subjects?limit=12");
    let resp = client
        .post(url)
        .json(body)
        .send()
        .await
        .map_err(|e| StudioError::InvalidInput(format!("外部资料源连接失败：{e}")))?;
    if !resp.status().is_success() {
        return Err(StudioError::InvalidInput(format!(
            "外部资料源返回状态码 {}",
            resp.status().as_u16()
        )));
    }
    resp.json::<Value>()
        .await
        .map_err(|e| StudioError::InvalidInput(format!("外部资料响应解析失败：{e}")))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn mk_hit(id: &str, kind: &str, title: &str, original: &str) -> RemoteCatalogHit {
        RemoteCatalogHit {
            tags: Vec::new(),
            kind: kind.to_string(),
            external_source: "bangumi".to_string(),
            external_id: id.to_string(),
            title: title.to_string(),
            original_title: original.to_string(),
            cover_url: String::new(),
            release_date: String::new(),
            total_episodes: 0,
            public_score: None,
            studio_or_circle: String::new(),
            synopsis: String::new(),
        }
    }

    #[test]
    fn urlencoding_component_uses_uppercase_hex_and_escapes_slash() {
        let encoded = crate::cloud::urlencoding_component("Fate/stay night 魔法");
        assert_eq!(encoded, "Fate%2Fstay%20night%20%E9%AD%94%E6%B3%95");
    }

    #[test]
    fn parse_bgm_legacy_search_list_handles_404_null_images_and_type_filter() {
        let not_found = json!({ "request": "/search/subject/x", "code": 404, "error": "Not Found" });
        assert!(parse_bgm_legacy_search_list(&not_found, 1, "book", None).is_empty());

        let payload = json!({
            "results": 2,
            "list": [
                {
                    "id": 291471,
                    "type": 1,
                    "name": "魔法使い黎明期",
                    "name_cn": "魔法使黎明期",
                    "images": null,
                    "air_date": "2018-08-31"
                },
                {
                    "id": 999999,
                    "type": 2,
                    "name": "动画条目",
                    "name_cn": "动画条目",
                    "images": { "common": "http://lain.bgm.tv/pic/cover/c/ab.jpg" }
                }
            ]
        });
        let hits = parse_bgm_legacy_search_list(&payload, 1, "book", Some("https://api.example.com"));
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].external_id, "291471");
        assert_eq!(hits[0].title, "魔法使黎明期");
        assert_eq!(hits[0].cover_url, "");

        let anime_hits = parse_bgm_legacy_search_list(&payload, 2, "anime", Some("https://api.example.com"));
        assert_eq!(anime_hits.len(), 1);
        assert_eq!(anime_hits[0].cover_url, "https://img-bgm.xunlys.top/pic/cover/c/ab.jpg");
    }

    #[test]
    fn fallback_trigger_and_merge_dedup_exact_top() {
        let v0_hits: Vec<RemoteCatalogHit> = (1..=10)
            .map(|i| mk_hit(&i.to_string(), "book", &format!("无关书籍 {i}"), ""))
            .collect();
        // 书籍无精确命中即使 >= 8 条也触发旧接口补查
        assert!(should_fallback_legacy_bgm_search(&v0_hits, "魔法使黎明期", "book"));
        // 动画 >= 8 条且无精确命中不触发
        assert!(!should_fallback_legacy_bgm_search(&v0_hits, "魔法使黎明期", "anime"));
        // 动画 < 8 条且无精确命中触发
        assert!(should_fallback_legacy_bgm_search(&v0_hits[..3], "魔法使黎明期", "anime"));

        let legacy_hits = vec![
            mk_hit("2", "book", "无关书籍 2", ""),
            mk_hit("291471", "book", "魔法使黎明期", "魔法使い黎明期"),
        ];
        let merged = merge_bgm_hits_with_exact_top(v0_hits, legacy_hits, "魔法使黎明期");
        assert_eq!(merged.len(), 11);
        assert_eq!(merged[0].external_id, "291471");
        assert!(!should_fallback_legacy_bgm_search(&merged, "魔法使黎明期", "book"));
    }
}
