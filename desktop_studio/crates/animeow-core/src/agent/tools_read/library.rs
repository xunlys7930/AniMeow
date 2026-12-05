mod external_ids;
mod records;

use external_ids::{collect_works_with_external_id, collect_works_with_source_id};
pub use records::{
    library_item_compact_summary, library_item_summary, library_item_summary_with_source,
    library_record_page, library_record_page_with_local, library_record_page_with_options,
};

use super::is_blank_or_null_field;
use super::covers::inspect_cover_metadata;
use crate::repository::{query_curator_items, CuratorItem};
use crate::studio_features::{
    list_characters_manage, list_series_manage, query_duplicate_groups, query_series_suggestions,
    work_character_counts,
};
use crate::{Result, StudioError};
use rusqlite::Connection;
use serde_json::{json, Value};
use std::collections::HashMap;

pub fn build_library_brief_line(sync_conn: &Connection, local_conn: &Connection) -> String {
    let Ok(items) = query_curator_items(sync_conn, local_conn) else {
        return "藏品库暂未读取".into();
    };
    let mut anime = 0usize;
    let mut book = 0usize;
    let mut game = 0usize;
    let mut audio = 0usize;
    let mut watching_exact = 0usize;
    let mut other_in_progress = 0usize;
    for it in &items {
        match it.kind.as_str() {
            "anime" => anime += 1,
            "book" => book += 1,
            "game" => game += 1,
            "audio" => audio += 1,
            _ => {}
        }
        let st = it.status.trim();
        if st == "在看" {
            watching_exact += 1;
        } else if matches!(st, "在读" | "在玩" | "在听" | "进行中") {
            other_in_progress += 1;
        }
    }
    if other_in_progress > 0 {
        format!(
            "共 {} 部（动画 {} / 书籍 {} / 游戏 {} / 音声 {}），当前在看 {} 部（另有在读/在玩/在听 {} 部）",
            items.len(),
            anime,
            book,
            game,
            audio,
            watching_exact,
            other_in_progress
        )
    } else {
        format!(
            "共 {} 部（动画 {} / 书籍 {} / 游戏 {} / 音声 {}），当前在看 {} 部",
            items.len(),
            anime,
            book,
            game,
            audio,
            watching_exact
        )
    }
}

pub fn infer_personal_score_source(
    personal_score: Option<f64>,
    public_score: Option<f64>,
    explicit_source: Option<&str>,
) -> Option<&'static str> {
    match (personal_score, public_score) {
        (None, _) => None,
        (Some(_), _) if explicit_source == Some("user") => Some("user"),
        (Some(p), Some(pub_s)) if (p - pub_s).abs() < 0.05 => Some("suspected_external"),
        (Some(_), _) => Some("user"),
    }
}

pub fn exec_get_library_overview(sync_conn: &Connection, local_conn: &Connection) -> Result<Value> {
    let items = query_curator_items(sync_conn, local_conn)?;
    let score_sources = crate::agent::storage::load_field_source_map(local_conn, "personal_score");
    let mut by_kind: HashMap<String, usize> = HashMap::new();
    let mut by_status: HashMap<String, usize> = HashMap::new();
    let mut tag_counts: HashMap<String, usize> = HashMap::new();
    let mut scored_sum = 0.0f64;
    let mut scored_count = 0usize;
    let mut suspected_external_score_count = 0usize;
    let mut score_buckets = [0usize; 5]; // <6, 6-7, 7-8, 8-9, 9-10

    for it in &items {
        *by_kind.entry(it.kind.clone()).or_insert(0) += 1;
        *by_status.entry(it.status.clone()).or_insert(0) += 1;
        for t in &it.tags {
            *tag_counts.entry(t.clone()).or_insert(0) += 1;
        }
        if let Some(sc) = it.personal_score {
            scored_sum += sc;
            scored_count += 1;
            let explicit = score_sources
                .get(&(it.kind.clone(), it.id))
                .map(String::as_str);
            if infer_personal_score_source(it.personal_score, it.public_score, explicit)
                == Some("suspected_external")
            {
                suspected_external_score_count += 1;
            }
            if sc < 6.0 {
                score_buckets[0] += 1;
            } else if sc < 7.0 {
                score_buckets[1] += 1;
            } else if sc < 8.0 {
                score_buckets[2] += 1;
            } else if sc < 9.0 {
                score_buckets[3] += 1;
            } else {
                score_buckets[4] += 1;
            }
        }
    }

    let mut top_tags: Vec<(String, usize)> = tag_counts.into_iter().collect();
    top_tags.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    top_tags.truncate(20);

    let series_count = list_series_manage(sync_conn).map(|v| v.len()).unwrap_or(0);
    let char_count = list_characters_manage(sync_conn)
        .map(|v| v.len())
        .unwrap_or(0);
    let dup_count = query_duplicate_groups(sync_conn)
        .map(|v| v.len())
        .unwrap_or(0);
    let suggest_count = query_series_suggestions(sync_conn)
        .map(|v| v.len())
        .unwrap_or(0);
    let watch_statuses = match crate::taxonomy::list_watch_statuses(sync_conn) {
        Ok(list) => list,
        Err(err) => {
            eprintln!("[animeow-agent] 读取自定义状态列表失败: {err}");
            Vec::new()
        }
    };

    Ok(json!({
        "totalWorks": items.len(),
        "byKind": by_kind,
        "byStatus": by_status,
        "availableStatuses": {
            "animeAndBook": watch_statuses.into_iter().map(|s| json!({
                "id": s.id,
                "name": s.name,
                "sortOrder": s.sort_order,
                "usageCount": s.usage_count,
            })).collect::<Vec<_>>(),
            "game": ["想玩", "未玩", "在玩", "已玩", "通关", "搁置", "弃坑"],
            "audio": ["想听", "未听", "在听", "已听", "搁置", "弃坑"],
        },
        "scoredCount": scored_count,
        "suspectedExternalScoreCount": suspected_external_score_count,
        "averageScore": if scored_count > 0 { ((scored_sum / scored_count as f64) * 100.0).round() / 100.0 } else { 0.0 },
        "scoreDistribution": {
            "below6": score_buckets[0],
            "6to7": score_buckets[1],
            "7to8": score_buckets[2],
            "8to9": score_buckets[3],
            "9to10": score_buckets[4],
        },
        "topTags": top_tags.into_iter().map(|(name, count)| json!({ "name": name, "count": count })).collect::<Vec<_>>(),
        "seriesCount": series_count,
        "characterCount": char_count,
        "pendingDuplicateGroups": dup_count,
        "pendingSeriesSuggestions": suggest_count,
        "recommendedExternalSourceByKind": {
            "anime": "bangumi",
            "book": "bangumi",
            "game": "vndb",
            "audio": "dlsite",
        },
    }))
}

pub fn exec_query_library(
    sync_conn: &Connection,
    local_conn: &Connection,
    args: &Value,
) -> Result<Value> {
    let items = query_curator_items(sync_conn, local_conn)?;

    // 批量标题存在性核查模式（一次核查最多 30 部作品是否已在藏品库中，省去循环多次调工具）
    if let Some(kw_arr) = args.get("keywords").and_then(|v| v.as_array()) {
        let queries: Vec<String> = kw_arr
            .iter()
            .filter_map(|v| v.as_str())
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .take(30)
            .collect();
        if !queries.is_empty() {
            let mut results = Vec::with_capacity(queries.len());
            for q in &queries {
                let q_low = q.to_ascii_lowercase();
                let hits: Vec<Value> = items
                    .iter()
                    .filter(|it| {
                        let hay = format!(
                            "{} {} {}",
                            it.title,
                            it.original_title,
                            it.series_name.as_deref().unwrap_or("")
                        )
                        .to_ascii_lowercase();
                        hay.contains(&q_low)
                    })
                    .take(3)
                    .map(|it| {
                        json!({
                            "id": it.id,
                            "kind": it.kind,
                            "title": it.title,
                            "status": it.status,
                            "score": it.personal_score,
                        })
                    })
                    .collect();
                results.push(json!({
                    "query": q,
                    "inLibrary": !hits.is_empty(),
                    "matches": hits,
                }));
            }
            return Ok(json!({
                "mode": "batch_check",
                "checked": results.len(),
                "results": results,
            }));
        }
    }

    validate_query_library_args(args)?;
    let character_counts = work_character_counts(sync_conn)?;
    let matched = filter_library_with_local(sync_conn, Some(local_conn), &items, args, &character_counts);
    let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(20).clamp(1, 30) as usize;
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
    let total = matched.len();
    Ok(library_record_page_with_local(
        Some(local_conn),
        matched.into_iter(),
        total,
        offset,
        limit,
        Some(&character_counts),
    ))
}

pub fn validate_query_library_args(args: &Value) -> Result<()> {
    let missing_external_id = args
        .get("missing_external_id")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let missing_external_source = args
        .get("missing_external_source")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty());
    if missing_external_id && missing_external_source.is_some() {
        return Err(StudioError::InvalidInput(
            "missing_external_id 与 missing_external_source 不能同时传入，请二选一。".into(),
        ));
    }
    if let Some(src) = missing_external_source {
        if !matches!(src, "bangumi" | "vndb" | "dlsite") {
            return Err(StudioError::InvalidInput(format!(
                "不支持的 missing_external_source `{src}`，仅支持 bangumi / vndb / dlsite。"
            )));
        }
    }
    if let Some(ss) = args
        .get("score_source")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        if !matches!(ss, "user" | "suspected_external") {
            return Err(StudioError::InvalidInput(format!(
                "不支持的 score_source `{ss}`，仅支持 user / suspected_external。"
            )));
        }
    }
    Ok(())
}

pub fn filter_library<'a>(
    sync_conn: &Connection,
    items: &'a [CuratorItem],
    args: &Value,
) -> Result<Vec<&'a CuratorItem>> {
    let counts = work_character_counts(sync_conn)?;
    Ok(filter_library_with_local(sync_conn, None, items, args, &counts))
}

fn character_count(item: &CuratorItem, counts: &HashMap<i64, usize>) -> Option<usize> {
    matches!(item.kind.as_str(), "anime" | "book")
        .then(|| counts.get(&item.id).copied().unwrap_or(0))
}

pub fn filter_library_with_local<'a>(
    sync_conn: &Connection,
    local_conn: Option<&Connection>,
    items: &'a [CuratorItem],
    args: &Value,
    character_counts: &HashMap<i64, usize>,
) -> Vec<&'a CuratorItem> {
    let keyword = args
        .get("keyword")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let kind = args
        .get("kind")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty() && *s != "all");
    let status = args
        .get("status")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty() && *s != "all")
        .map(|s| match s {
            "已看" | "已看完" => "看完",
            "抛弃" => "弃坑",
            other => other,
        });
    let series = args
        .get("series")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let unassigned_series = args
        .get("unassigned_series")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let tag = args
        .get("tag")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let min_score = args.get("min_score").and_then(|v| v.as_f64());
    let max_score = args.get("max_score").and_then(|v| v.as_f64());
    let has_characters = args["has_characters"].as_bool();
    let score_source_filter = args
        .get("score_source")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| matches!(*s, "user" | "suspected_external"));
    let score_sources = if score_source_filter.is_some() {
        local_conn
            .map(|c| crate::agent::storage::load_field_source_map(c, "personal_score"))
            .unwrap_or_default()
    } else {
        HashMap::new()
    };
    let progress_total_unknown = args
        .get("progress_total_unknown")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let missing_score = args
        .get("missing_score")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let missing_tags = args
        .get("missing_tags")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let missing_release_date = args
        .get("missing_release_date")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let missing_cover = args
        .get("missing_cover")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let incomplete_metadata = args
        .get("incomplete_metadata")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let incomplete_fields: Vec<String> = args
        .get("incomplete_fields")
        .and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|x| x.as_str().map(|s| s.trim().to_ascii_lowercase()))
                .filter(|s| !s.is_empty())
                .collect()
        })
        .unwrap_or_default();
    let effective_incomplete_fields: Vec<&str> = if !incomplete_fields.is_empty() {
        incomplete_fields.iter().map(String::as_str).collect()
    } else {
        vec!["cover", "release_date", "tags"]
    };
    let missing_external_id = args
        .get("missing_external_id")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let missing_external_source = args
        .get("missing_external_source")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| matches!(*s, "bangumi" | "vndb" | "dlsite"));
    let works_with_ext_id = if missing_external_id {
        Some(collect_works_with_external_id(sync_conn))
    } else {
        None
    };
    let works_with_source_id =
        missing_external_source.map(|src| collect_works_with_source_id(sync_conn, src));
    let works_with_characters: Option<std::collections::HashSet<i64>> =
        if incomplete_metadata && effective_incomplete_fields.iter().any(|f| matches!(*f, "characters" | "character")) {
            let mut set = std::collections::HashSet::new();
            if let Ok(mut stmt) = sync_conn.prepare("SELECT DISTINCT animeId FROM anime_characters") {
                if let Ok(rows) = stmt.query_map([], |r| r.get::<_, i64>(0)) {
                    for id in rows.flatten() {
                        set.insert(id);
                    }
                }
            }
            Some(set)
        } else {
            None
        };
    let works_with_summary: Option<std::collections::HashSet<i64>> =
        if incomplete_metadata && effective_incomplete_fields.iter().any(|f| matches!(*f, "summary" | "synopsis")) {
            let mut set = std::collections::HashSet::new();
            if let Ok(mut stmt) = sync_conn.prepare("SELECT id FROM animes WHERE COALESCE(TRIM(synopsis), '') <> ''") {
                if let Ok(rows) = stmt.query_map([], |r| r.get::<_, i64>(0)) {
                    for id in rows.flatten() {
                        set.insert(id);
                    }
                }
            }
            Some(set)
        } else {
            None
        };
    let sort = args
        .get("sort")
        .and_then(|v| v.as_str())
        .unwrap_or("recent");

    let mut matched: Vec<&CuratorItem> = items
        .iter()
        .filter(|it| {
            if let Some(k) = kind {
                if it.kind != k {
                    return false;
                }
            }
            if let Some(st) = status {
                let actual = it.status.trim();
                let same_status = actual == st
                    || (st == "进行中" && matches!(actual, "在看" | "在读" | "在玩" | "在听" | "进行中"))
                    || matches!((st, actual), ("看完", "已看" | "已看完") | ("弃坑", "抛弃"));
                if !same_status {
                    return false;
                }
            }
            if unassigned_series && it.series_name.as_deref().map(|s| !s.trim().is_empty()).unwrap_or(false) {
                return false;
            }
            if progress_total_unknown && (it.kind == "game" || it.progress_total > 0) {
                return false;
            }
            if missing_score && it.personal_score.is_some() {
                return false;
            }
            if missing_tags && !it.tags.is_empty() {
                return false;
            }
            if missing_release_date && !is_blank_or_null_field(&it.release_date) {
                return false;
            }
            if missing_cover {
                let (_, is_missing) = inspect_cover_metadata(&it.cover_url);
                if !is_missing {
                    return false;
                }
            }
            if incomplete_metadata {
                let has_missing_required = effective_incomplete_fields.iter().any(|field| match *field {
                    "cover" | "cover_url" => inspect_cover_metadata(&it.cover_url).1,
                    "release_date" | "air_date" => is_blank_or_null_field(&it.release_date),
                    "tags" => it.tags.is_empty(),
                    "score" | "personal_score" => it.personal_score.is_none(),
                    "studio" | "studio_or_circle" => is_blank_or_null_field(&it.studio_or_circle),
                    "external_id" => it.external_id.as_deref().map(is_blank_or_null_field).unwrap_or(true),
                    "total_episodes" | "progress_total" => it.kind != "game" && it.progress_total == 0,
                    "characters" | "character" => {
                        matches!(it.kind.as_str(), "anime" | "book")
                            && works_with_characters.as_ref().is_some_and(|s| !s.contains(&it.id))
                    }
                    "summary" | "synopsis" => {
                        matches!(it.kind.as_str(), "anime" | "book")
                            && works_with_summary.as_ref().is_some_and(|s| !s.contains(&it.id))
                    }
                    _ => false,
                });
                if !has_missing_required {
                    return false;
                }
            }
            if let Some(ref ext_set) = works_with_ext_id {
                if ext_set.contains(&(it.kind.clone(), it.id)) {
                    return false;
                }
            }
            if let (Some(src), Some(ref src_set)) = (missing_external_source, &works_with_source_id) {
                let kind_applicable = match src {
                    "bangumi" => {
                        if kind == Some("game") {
                            it.kind == "game"
                        } else {
                            matches!(it.kind.as_str(), "anime" | "book")
                        }
                    }
                    "vndb" => it.kind == "game",
                    "dlsite" => it.kind == "audio",
                    _ => false,
                };
                if !kind_applicable || src_set.contains(&(it.kind.clone(), it.id)) {
                    return false;
                }
            }
            if let Some(ref ser) = series {
                let s_low = it
                    .series_name
                    .as_deref()
                    .unwrap_or("")
                    .to_ascii_lowercase();
                if !s_low.contains(ser) {
                    return false;
                }
            }
            if let Some(ref tg) = tag {
                if !it.tags.iter().any(|t| t.to_ascii_lowercase().contains(tg)) {
                    return false;
                }
            }
            if let Some(expected) = has_characters {
                if character_count(it, character_counts).map(|count| count > 0) != Some(expected) {
                    return false;
                }
            }
            if let Some(min_s) = min_score {
                if it.personal_score.unwrap_or(-1.0) < min_s {
                    return false;
                }
            }
            if let Some(max_s) = max_score {
                if it.personal_score.unwrap_or(999.0) > max_s {
                    return false;
                }
            }
            if let Some(expected_ss) = score_source_filter {
                let explicit = score_sources
                    .get(&(it.kind.clone(), it.id))
                    .map(String::as_str);
                if infer_personal_score_source(it.personal_score, it.public_score, explicit)
                    != Some(expected_ss)
                {
                    return false;
                }
            }
            if let Some(ref kw) = keyword {
                let hay = format!(
                    "{} {} {} {} {}",
                    it.title,
                    it.original_title,
                    it.studio_or_circle,
                    it.series_name.as_deref().unwrap_or(""),
                    it.tags.join(" ")
                )
                .to_ascii_lowercase();
                if !hay.contains(kw) {
                    return false;
                }
            }
            true
        })
        .collect();

    matched.sort_by(|a, b| {
        let order = match sort {
        "score_desc" => {
            b.personal_score
                .unwrap_or(-1.0)
                .partial_cmp(&a.personal_score.unwrap_or(-1.0))
                .unwrap_or(std::cmp::Ordering::Equal)
        }
        "score_asc" => {
            a.personal_score
                .unwrap_or(999.0)
                .partial_cmp(&b.personal_score.unwrap_or(999.0))
                .unwrap_or(std::cmp::Ordering::Equal)
        }
        "public_score_desc" => b.public_score.unwrap_or(0.0).total_cmp(&a.public_score.unwrap_or(0.0)),
        "title" => a.title.cmp(&b.title),
        _ => b.last_modified_at.cmp(&a.last_modified_at),
        };
        order.then_with(|| (&a.kind, a.id).cmp(&(&b.kind, b.id)))
    });

    matched
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::registry::ARTIFACT_SPILL_THRESHOLD_CHARS;
    use crate::schema::{init_local_db, init_sync_db};
    use tempfile::tempdir;

    #[test]
    fn record_pages_cover_every_id_without_counting_games_as_unknown() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "WITH RECURSIVE seq(n) AS (VALUES(1) UNION ALL SELECT n+1 FROM seq WHERE n < 3000)
             INSERT INTO animes (id, title, totalEpisodes)
             SELECT n, '重复标题', 0 FROM seq;
             INSERT INTO games (syncId, title, playMinutes, updatedAt) VALUES ('g', '按时长记录', 0, '2026-11-21');"
        ).unwrap();
        let all = query_curator_items(&sync, &local).unwrap();
        let matches = filter_library(&sync, &all, &json!({"progress_total_unknown":true,"sort":"title"})).unwrap();
        assert_eq!(matches.len(), 3000);
        let full_30 = library_record_page(matches[..30].iter().copied(), 30, 0, 30);
        assert_eq!(full_30["shown"], 30);
        assert_eq!(full_30["hasMore"], false);
        for count in [59, 300, 3000] {
            let mut offset = 0;
            let mut ids = Vec::new();
            loop {
                let page = library_record_page(matches[..count].iter().copied(), count, offset, 30);
                assert!(page.to_string().chars().count() <= ARTIFACT_SPILL_THRESHOLD_CHARS);
                ids.extend(page["items"].as_array().unwrap().iter().map(|row| row["id"].as_i64().unwrap()));
                match page["nextOffset"].as_u64() {
                    Some(next) => { assert!(next as usize > offset); offset = next as usize; }
                    None => break,
                }
            }
            assert_eq!(ids, (1..=count as i64).collect::<Vec<_>>());
        }
    }

    #[test]
    fn query_library_supports_missing_field_filters() {
        let dir = tempdir().unwrap();
        let sync_conn = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local_conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync_conn
            .execute(
                "INSERT INTO animes (id, title, status, watchedEpisodes, totalEpisodes, rating, airDate, externalSource, externalId, subjectType)
                 VALUES
                   (1, '完整番', '看完', 12, 12, 85, '2025-04-01', 'bangumi', '1001', 'anime'),
                   (2, '缺总集缺分缺日期缺外链', '想看', 0, 0, NULL, 'null', NULL, NULL, 'anime'),
                   (3, '连载轻小说', '在看', 3, 0, 78, '2023-01-01', 'bangumi', '2002', 'book')",
                [],
            )
            .unwrap();
        sync_conn
            .execute("INSERT INTO tags (id, name) VALUES (10, '治愈')", [])
            .unwrap();
        sync_conn
            .execute("INSERT INTO anime_tags (animeId, tagId) VALUES (1, 10)", [])
            .unwrap();
        sync_conn.execute_batch(
            "INSERT INTO characters (id, name) VALUES (4, '角色');
             INSERT INTO anime_characters (animeId, characterId) VALUES (1, 4);",
        ).unwrap();
        let with_characters = exec_query_library(&sync_conn, &local_conn, &json!({"has_characters": true})).unwrap();
        assert_eq!(with_characters["total"], 1);
        assert_eq!(with_characters["items"][0]["characterCount"], 1);
        let without_characters = exec_query_library(&sync_conn, &local_conn, &json!({"has_characters": false})).unwrap();
        assert_eq!(without_characters["total"], 2);


        let unknown_res = exec_query_library(
            &sync_conn,
            &local_conn,
            &json!({ "progress_total_unknown": true }),
        )
        .unwrap();
        assert_eq!(unknown_res["total"], 2);

        let missing_score_res = exec_query_library(
            &sync_conn,
            &local_conn,
            &json!({ "missing_score": true }),
        )
        .unwrap();
        assert_eq!(missing_score_res["total"], 1);
        assert_eq!(missing_score_res["items"][0]["id"], 2);

        let missing_tags_res = exec_query_library(
            &sync_conn,
            &local_conn,
            &json!({ "missing_tags": true }),
        )
        .unwrap();
        assert_eq!(missing_tags_res["total"], 2);

        let missing_date_res = exec_query_library(
            &sync_conn,
            &local_conn,
            &json!({ "missing_release_date": true }),
        )
        .unwrap();
        assert_eq!(missing_date_res["total"], 1);
        assert_eq!(missing_date_res["items"][0]["id"], 2);

        let missing_ext_res = exec_query_library(
            &sync_conn,
            &local_conn,
            &json!({ "missing_external_id": true }),
        )
        .unwrap();
        assert_eq!(missing_ext_res["total"], 1);
        assert_eq!(missing_ext_res["items"][0]["id"], 2);
    }

    #[test]
    fn missing_external_filters_share_book_kind_with_library_results() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, subjectType, externalSource, externalId)
             VALUES (1, 'Canonical book', 'book', 'bangumi', '1001'),
                    (2, 'Legacy manga', 'MANGA', 'bangumi', '1002'),
                    (3, 'Legacy novel', 'novel', 'bangumi', '1003'),
                    (4, 'Spaced manga', ' Manga ', 'bangumi', '1004'),
                    (5, 'Unbound legacy book', ' Novel ', NULL, NULL),
                    (6, 'Unbound anime', 'anime', NULL, NULL);",
        )
        .unwrap();

        for filter in [
            json!({"kind": "book", "missing_external_id": true}),
            json!({"kind": "book", "missing_external_source": "bangumi"}),
        ] {
            let result = exec_query_library(&sync, &local, &filter).unwrap();
            let items = result["items"].as_array().unwrap();
            assert_eq!(items.len(), 1, "wrong books returned for {filter}");
            assert_eq!(items[0]["id"], 5);
            assert_eq!(items[0]["kind"], "book");
        }
        let books = exec_query_library(&sync, &local, &json!({"kind": "book"})).unwrap();
        assert_eq!(books["total"], 5);
    }
}
