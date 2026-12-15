use super::{bangumi_verify::bangumi_result, cached_bangumi_search};
use crate::cloud::{
    fetch_bangumi_calendar, fetch_discovery_feed, fetch_work_characters_via_server_first,
    search_characters_via_server_first, search_vndb_and_cloud_games, DiscoveryFeedRequest,
};
use crate::{Result, StudioError};
use chrono::{Datelike, Local};
use serde_json::{json, Value};
use std::path::Path;

/// 异步在线目录检索（绝不在持有 DB Mutex 时调用！）
pub async fn exec_search_remote_catalog(studio_data_dir: &Path, args: &Value) -> Result<Value> {
    let source = args
        .get("source")
        .and_then(|v| v.as_str())
        .unwrap_or("bangumi");
    let keyword = args
        .get("keyword")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim();
    let max_candidates = args
        .get("max_candidates")
        .and_then(|v| v.as_u64())
        .map(|n| n as usize);

    match source {
        "bangumi" | "anime" | "book" => {
            if keyword.is_empty() {
                return Err(StudioError::InvalidInput("在线检索需要提供 keyword".into()));
            }
            let kind = args
                .get("kind")
                .and_then(|v| v.as_str())
                .unwrap_or(if source == "book" { "book" } else { "anime" });
            if !matches!(kind, "anime" | "live_action" | "book") {
                return Err(StudioError::InvalidInput("请明确指定动画、真人影视或书籍类型".into()));
            }
            let offset = args
                .get("offset")
                .and_then(|v| v.as_u64())
                .unwrap_or(0) as usize;
            let hits = cached_bangumi_search(studio_data_dir, keyword, kind).await?;
            Ok(bangumi_result(hits, kind, &[keyword], None, max_candidates, offset))
        }
        "game" => {
            if keyword.is_empty() {
                return Err(StudioError::InvalidInput("游戏检索需要提供 keyword".into()));
            }
            let hits = search_vndb_and_cloud_games(studio_data_dir, keyword).await?;
            Ok(json!({
                "source": "game",
                "count": hits.len(),
                "results": hits.into_iter().take(8).map(|h| json!({
                    "kind": h.kind,
                    "externalSource": h.external_source,
                    "externalId": h.external_id,
                    "title": h.title,
                    "originalTitle": h.original_title,
                    "releaseDate": h.release_date,
                    "publicScore": h.public_score,
                    "studio": h.studio_or_circle,
                    "coverUrl": h.cover_url,
                    "synopsis": h.synopsis.chars().take(160).collect::<String>(),
                })).collect::<Vec<_>>(),
            }))
        }
        "character" => {
            if let Some(subject_id) = args.get("bangumi_subject_id").and_then(|v| v.as_i64()) {
                let mut hits =
                    fetch_work_characters_via_server_first(studio_data_dir, subject_id).await?;
                let role_rank = |role: &str| -> u8 {
                    let r = role.trim();
                    if r.contains("主角") {
                        0
                    } else if r.contains("主要") {
                        1
                    } else if r.contains("配角") {
                        2
                    } else if r.contains("客串") {
                        4
                    } else {
                        3
                    }
                };
                // 稳定按主次排序：主角 → 主要角色 → 配角 → 其他 → 客串，避免客串占满前排
                hits.sort_by_key(|c| role_rank(&c.role_name));

                let filter_kw = keyword.trim().to_ascii_lowercase();
                if !filter_kw.is_empty() {
                    hits.retain(|c| {
                        c.name.to_ascii_lowercase().contains(&filter_kw)
                            || c.name_cn.to_ascii_lowercase().contains(&filter_kw)
                            || c.voice_actor.to_ascii_lowercase().contains(&filter_kw)
                    });
                }

                let total = hits.len();
                let offset = args.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                let limit = args
                    .get("limit")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(30)
                    .clamp(1, 50) as usize;
                let mut selected: Vec<_> = hits.into_iter().skip(offset).take(limit).collect();
                crate::cloud::enrich_bangumi_character_names(studio_data_dir, &mut selected).await;
                let page: Vec<Value> = selected.into_iter()
                    .map(|c| {
                        json!({
                            "bgmId": c.bgm_id,
                            "name": c.name,
                            "nameCn": c.name_cn,
                            "roleName": c.role_name,
                            "voiceActor": c.voice_actor,
                            "imageUrl": c.image_url,
                            "summary": c.summary.chars().take(80).collect::<String>(),
                        })
                    })
                    .collect();
                let shown = page.len();
                let has_more = offset.saturating_add(shown) < total;
                return Ok(json!({
                    "source": "work_characters",
                    "subjectId": subject_id,
                    "filterKeyword": (!filter_kw.is_empty()).then_some(keyword),
                    "total": total,
                    "count": total,
                    "offset": offset,
                    "shown": shown,
                    "hasMore": has_more,
                    "nextOffset": has_more.then_some(offset.saturating_add(shown)),
                    "results": page,
                }));
            }
            if keyword.is_empty() {
                return Err(StudioError::InvalidInput(
                    "角色搜索需要提供 keyword 或 bangumi_subject_id".into(),
                ));
            }
            let hits = search_characters_via_server_first(studio_data_dir, keyword).await?;
            let limit = args
                .get("limit")
                .and_then(|v| v.as_u64())
                .unwrap_or(15)
                .clamp(1, 30) as usize;
            Ok(json!({
                "source": "character",
                "count": hits.len(),
                "results": hits.into_iter().take(limit).map(|c| json!({
                    "bgmId": c.bgm_id,
                    "name": c.name,
                    "nameCn": c.name_cn,
                    "gender": c.gender,
                    "imageUrl": c.image_url,
                    "summary": c.summary.chars().take(100).collect::<String>(),
                })).collect::<Vec<_>>(),
            }))
        }
        "calendar" => {
            let cal = fetch_bangumi_calendar(studio_data_dir).await?;
            let day_filter = args.get("day").and_then(|v| v.as_i64());
            let days: Vec<Value> = cal
                .days
                .into_iter()
                .filter(|d| day_filter.map(|f| d.weekday_id == f).unwrap_or(true))
                .map(|d| {
                    json!({
                        "weekdayId": d.weekday_id,
                        "weekdayCn": d.weekday_cn,
                        "items": d.items.into_iter().take(10).map(|it| json!({
                            "subjectId": it.id,
                            "title": it.title,
                            "score": it.score,
                            "airDate": it.air_date,
                        })).collect::<Vec<_>>(),
                    })
                })
                .collect();
            Ok(json!({ "source": "calendar", "days": days }))
        }
        other => Err(StudioError::InvalidInput(format!(
            "不支持的在线源 `{other}`，可选 bangumi / book / game / character / calendar"
        ))),
    }
}

fn current_season_year_month() -> (i32, i32) {
    let now = Local::now();
    let month = match now.month() {
        1..=3 => 1,
        4..=6 => 4,
        7..=9 => 7,
        _ => 10,
    };
    (now.year(), month)
}

fn next_season_year_month(year: i32, month: i32) -> (i32, i32) {
    match month {
        1 => (year, 4),
        4 => (year, 7),
        7 => (year, 10),
        _ => (year + 1, 1),
    }
}

/// 异步拉取追番喵自有发现页榜单（全模型免费通用，绝不在持有 DB Mutex 时调用！）
pub async fn exec_get_discovery_feed(studio_data_dir: &Path, args: &Value) -> Result<Value> {
    let kind = match args.get("kind").and_then(|v| v.as_str()).unwrap_or("anime").trim() {
        "book" => "book".to_string(),
        "game" => "game".to_string(),
        _ => "anime".to_string(),
    };
    let raw_feed = args
        .get("feed")
        .and_then(|v| v.as_str())
        .unwrap_or("seasonal")
        .trim();
    let (cur_year, cur_month) = current_season_year_month();
    let (feed, default_year, default_month) = match raw_feed {
        "upcoming" => {
            let (ny, nm) = next_season_year_month(cur_year, cur_month);
            ("seasonal".to_string(), Some(ny), Some(nm))
        }
        "ranking" => ("ranking".to_string(), None, None),
        "popular" => ("popular".to_string(), None, None),
        _ => ("seasonal".to_string(), Some(cur_year), Some(cur_month)),
    };
    let year = args
        .get("year")
        .and_then(|v| v.as_i64())
        .map(|y| y as i32)
        .or(default_year);
    let month = args
        .get("month")
        .and_then(|v| v.as_i64())
        .map(|m| m as i32)
        .or(default_month);
    let sort = args
        .get("sort")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    let query = args
        .get("query")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    let tag = args
        .get("tag")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    let page = args
        .get("page")
        .and_then(|v| v.as_u64())
        .unwrap_or(1)
        .clamp(1, 20) as u32;
    let limit = args
        .get("limit")
        .and_then(|v| v.as_u64())
        .unwrap_or(24)
        .clamp(1, 24) as usize;
    let offset = args["offset"].as_u64().unwrap_or(0).min(24) as usize;
    let compact = args["compact"].as_bool().unwrap_or(false);

    let req = DiscoveryFeedRequest {
        kind: kind.clone(),
        feed: feed.clone(),
        sort,
        query,
        year,
        month,
        page: Some(page),
        tag,
    };
    let res = fetch_discovery_feed(studio_data_dir, req).await?;
    Ok(discovery_tool_page(res, &kind, raw_feed, year, month, offset, limit, compact))
}

fn discovery_tool_page(
    res: crate::cloud::DiscoveryPage,
    kind: &str, raw_feed: &str, year: Option<i32>, month: Option<i32>,
    offset: usize, limit: usize, compact: bool,
) -> Value {
    let available = res.items.len();
    let shown_items: Vec<Value> = res
        .items
        .into_iter()
        .skip(offset)
        .take(limit)
        .map(|it| {
            let mut item = json!({
                "kind": it.kind,
                "externalSource": it.external_source,
                "externalId": it.external_id,
                "title": it.title,
                "originalTitle": it.original_title,
                "airDate": it.air_date,
                "score": it.score,
                "rank": it.rank,
                "totalEpisodes": it.total_episodes,
                "studioOrDev": it.studio_or_dev,
                "mediaFormat": it.media_format,
                "tags": it.tags.into_iter().take(4).collect::<Vec<_>>(),
            });
            if !compact {
                item["summary"] = json!(it.summary.chars().take(120).collect::<String>());
            }
            item
        })
        .collect();
    let count = shown_items.len();
    let end = offset.saturating_add(count);
    let next = if end < available {
        Some((res.page, end))
    } else if res.has_more && res.page < 20 {
        Some((res.page + 1, 0))
    } else {
        None
    };

    json!({
        "kind": kind,
        "feed": raw_feed,
        "year": year,
        "month": month,
        "page": res.page,
        "offset": offset,
        "total": res.total,
        "shown": count,
        "hasMore": next.is_some(),
        "nextPage": next.map(|(page, _)| page),
        "nextOffset": next.map(|(_, offset)| offset),
        "pageLimitReached": res.has_more && res.page >= 20 && next.is_none(),
        "sourceLabel": res.source_label,
        "updatedAt": res.updated_at,
        "items": shown_items,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn discovery_preserves_all_ranked_entries_when_limit_splits_an_upstream_page() {
        let page = crate::cloud::DiscoveryPage {
            items: (1..=24).map(|rank| crate::cloud::DiscoveryItem {
                kind: "anime".into(), external_source: "bangumi".into(),
                external_id: rank.to_string(), title: format!("条目 {rank}"),
                original_title: String::new(), cover_url: String::new(),
                air_date: String::new(), score: Some(8.0), rating_count: 10,
                rank: Some(rank), total_episodes: 12, summary: "简介".into(),
                tags: Vec::new(), studio_or_dev: String::new(), media_format: None,
            }).collect(),
            page: 1, has_more: true, total: 72, source_label: "Bangumi".into(),
            updated_at: None, stale: false,
        };
        let first = discovery_tool_page(page.clone(), "anime", "ranking", None, None, 0, 20, true);
        assert_eq!(first["shown"], 20);
        assert_eq!(first["nextPage"], 1);
        assert_eq!(first["nextOffset"], 20);
        assert!(first["items"][0].get("summary").is_none());
        let rest = discovery_tool_page(page, "anime", "ranking", None, None, 20, 20, false);
        assert_eq!(rest["shown"], 4);
        assert_eq!(rest["items"][3]["rank"], 24);
        assert_eq!(rest["items"][3]["summary"], "简介");
        assert_eq!(rest["nextPage"], 2);
        assert_eq!(rest["nextOffset"], 0);
    }
}
