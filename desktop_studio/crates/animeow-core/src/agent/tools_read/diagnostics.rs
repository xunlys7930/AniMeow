use super::bangumi_matching::title_similarity;
use super::work_display::{clean_opt_str, format_progress_for_ai, is_blank_or_null_field};
use crate::repository::query_curator_items;
use crate::studio_features::{list_tags_manage, query_duplicate_groups, query_series_suggestions};
use crate::Result;
use rusqlite::Connection;
use serde_json::{json, Value};
use std::collections::HashSet;

pub fn exec_run_library_diagnostics(sync_conn: &Connection, args: &Value) -> Result<Value> {
    let scope = args.get("scope").and_then(|v| v.as_str()).unwrap_or("all");
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
    let mut out = json!({ "scope": scope, "offset": offset, "note": "候选为分页结果，处理范围以本页条目为准。" });

    if scope == "all" || scope == "series" {
        let groups = query_series_suggestions(sync_conn)?;
        out["seriesSuggestionsTotal"] = json!(groups.len());
        out["seriesSuggestions"] = json!(groups
            .into_iter()
            .skip(offset)
            .take(12)
            .map(|g| json!({
                "suggestedName": g.series_name,
                "reason": g.reason,
                "existingSeries": g.existing_series,
                "members": g.members.into_iter().map(|m| json!({
                    "kind": m.kind,
                    "id": m.id,
                    "title": m.title,
                    "currentSeries": m.current_series_name,
                })).collect::<Vec<_>>(),
            }))
            .collect::<Vec<_>>());
    }

    if scope == "all" || scope == "duplicates" {
        let dups = query_duplicate_groups(sync_conn)?;
        out["duplicateGroupsTotal"] = json!(dups.len());
        out["duplicateGroups"] = json!(dups
            .into_iter()
            .skip(offset)
            .take(10)
            .map(|g| {
                let titles: Vec<String> = g.candidates.iter().map(|c| c.title.clone()).collect();
                let similarity = if titles.len() >= 2 {
                    let mut max_sim = 0.0f64;
                    for i in 0..titles.len() {
                        for j in (i + 1)..titles.len() {
                            let s = title_similarity(&titles[i], &titles[j]);
                            if s > max_sim {
                                max_sim = s;
                            }
                        }
                    }
                    ((max_sim * 100.0).round()) / 100.0
                } else {
                    1.0
                };
                let candidates: Vec<Value> = g.candidates.into_iter().map(|c| {
                    let (orig, rel_date, series_name, ext_src, ext_id, tags_count, has_memo) =
                        load_duplicate_candidate_meta(sync_conn, &g.kind, c.id);
                    json!({
                        "id": c.id,
                        "title": c.title,
                        "originalTitle": orig,
                        "releaseDate": rel_date,
                        "seriesName": series_name,
                        "externalSource": ext_src,
                        "externalId": ext_id,
                        "tagsCount": tags_count,
                        "hasMemo": has_memo,
                        "status": c.status,
                        "progress": format_progress_for_ai(&g.kind, c.progress_primary, c.progress_total),
                        "score": c.rating.map(|r| (r as f64) / 10.0),
                    })
                }).collect();
                let same_date = {
                    let dates: HashSet<&str> = candidates
                        .iter()
                        .filter_map(|c| c["releaseDate"].as_str().map(str::trim).filter(|s| !s.is_empty()))
                        .collect();
                    dates.len() == 1 && candidates.iter().filter(|c| !c["releaseDate"].as_str().unwrap_or("").trim().is_empty()).count() >= 2
                };
                let same_progress = {
                    let progs: HashSet<&str> = candidates.iter().filter_map(|c| c["progress"].as_str()).collect();
                    progs.len() == 1
                };
                json!({
                    "kind": g.kind,
                    "reason": g.reason,
                    "similarity": similarity,
                    "evidence": {
                        "sameReleaseDate": same_date,
                        "sameProgress": same_progress,
                    },
                    "suggestedKeepId": g.recommended_keep_id,
                    "candidates": candidates,
                })
            })
            .collect::<Vec<_>>());
    }

    if scope == "all" || scope == "unused_tags" {
        let tags = list_tags_manage(sync_conn)?;
        let unused: Vec<Value> = tags
            .iter()
            .filter(|t| t.usage_count == 0)
            .skip(offset)
            .take(30)
            .map(|t| json!({ "id": t.id, "name": t.name }))
            .collect();
        let total_unused = tags.iter().filter(|t| t.usage_count == 0).count();
        out["unusedTagsTotal"] = json!(total_unused);
        out["unusedTagsSample"] = json!(unused);
    }

    Ok(out)
}

fn load_duplicate_candidate_meta(
    sync_conn: &Connection,
    kind: &str,
    id: i64,
) -> (String, String, Option<String>, Option<String>, Option<String>, i64, bool) {
    match kind {
        "game" => {
            if let Ok((orig, date, bgm, vndb, tags_raw)) = sync_conn.query_row(
                "SELECT COALESCE(originalTitle, ''), COALESCE(releaseDate, ''), bangumiId, vndbId, COALESCE(tags, '')
                 FROM games WHERE id = ?1",
                [id],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, Option<i64>>(2)?,
                        r.get::<_, Option<String>>(3)?,
                        r.get::<_, String>(4)?,
                    ))
                },
            ) {
                let vndb_clean = clean_opt_str(vndb);
                let bgm_clean = bgm.filter(|&b| b > 0);
                let (es, eid) = if let Some(v) = vndb_clean {
                    (Some("vndb".into()), Some(v))
                } else if let Some(b) = bgm_clean {
                    (Some("bangumi".into()), Some(b.to_string()))
                } else {
                    (None, None)
                };
                let tcnt = tags_raw
                    .split([',', '，', ';'])
                    .filter(|s| !s.trim().is_empty())
                    .count() as i64;
                return (orig, date, None, es, eid, tcnt, false);
            }
        }
        "audio" => {
            if let Ok((orig, date, code, tags_raw)) = sync_conn.query_row(
                "SELECT COALESCE(originalTitle, ''), COALESCE(releaseDate, ''), COALESCE(workCode, ''), COALESCE(tags, '')
                 FROM audio_works WHERE id = ?1",
                [id],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, String>(2)?,
                        r.get::<_, String>(3)?,
                    ))
                },
            ) {
                let clean = (!is_blank_or_null_field(&code)).then(|| code.trim().to_string());
                let tcnt = tags_raw
                    .split([',', '，', ';'])
                    .filter(|s| !s.trim().is_empty())
                    .count() as i64;
                return (orig, date, None, clean.as_ref().map(|_| "dlsite".into()), clean, tcnt, false);
            }
        }
        _ => {
            if let Ok((orig, date, sname, es, eid, memo)) = sync_conn.query_row(
                "SELECT COALESCE(a.originalTitle, ''), COALESCE(a.airDate, ''), s.name,
                        a.externalSource, a.externalId, COALESCE(a.memo, '')
                 FROM animes a
                 LEFT JOIN series s ON s.id = a.seriesId
                 WHERE a.id = ?1",
                [id],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, Option<String>>(2)?,
                        r.get::<_, Option<String>>(3)?,
                        r.get::<_, Option<String>>(4)?,
                        r.get::<_, String>(5)?,
                    ))
                },
            ) {
                let tcnt: i64 = sync_conn
                    .query_row("SELECT COUNT(*) FROM anime_tags WHERE animeId = ?1", [id], |r| r.get(0))
                    .unwrap_or(0);
                return (
                    orig,
                    date,
                    sname,
                    clean_opt_str(es),
                    clean_opt_str(eid),
                    tcnt,
                    !memo.trim().is_empty(),
                );
            }
        }
    }
    (String::new(), String::new(), None, None, None, 0, false)
}

/// 将历史遗留的 ISO UTC 时间戳（如 `2026-10-10T16:00:00.000Z`）按东八区（UTC+8）换算为标准 `YYYY-MM-DD`，
/// 避免直接截断前 10 位导致少一天；同时识别 `/` 分隔等非常规日期格式。
pub fn suggest_normalized_release_date(raw: &str) -> Option<String> {
    let s = raw.trim();
    if s.is_empty() {
        return None;
    }
    // 已经是合法 YYYY / YYYY-MM / YYYY-MM-DD 时返回 None（无需归一）
    if (s.len() == 4 && s.chars().all(|c| c.is_ascii_digit()))
        || (s.len() == 7
            && s.as_bytes()[4] == b'-'
            && chrono::NaiveDate::parse_from_str(&format!("{s}-01"), "%Y-%m-%d").is_ok())
        || (s.len() == 10 && chrono::NaiveDate::parse_from_str(s, "%Y-%m-%d").is_ok())
    {
        return None;
    }
    if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(s) {
        let cst = chrono::FixedOffset::east_opt(8 * 3600)?;
        return Some(dt.with_timezone(&cst).format("%Y-%m-%d").to_string());
    }
    // 处理 YYYY/MM/DD 或 YYYY.MM.DD
    let replaced = s.replace(['/', '.'], "-");
    let parts: Vec<&str> = replaced.split('-').collect();
    if parts.len() == 3 {
        if let (Ok(y), Ok(m), Ok(d)) = (
            parts[0].parse::<i32>(),
            parts[1].parse::<u32>(),
            parts[2].chars().take(2).collect::<String>().parse::<u32>(),
        ) {
            if let Some(nd) = chrono::NaiveDate::from_ymd_opt(y, m, d) {
                return Some(nd.format("%Y-%m-%d").to_string());
            }
        }
    }
    None
}

/// 扫描全库存量中非标准格式的 `release_date`（只报不改，返回每条的当前值与东八区推荐归一值，供进一步提交提案）。
pub fn scan_nonstandard_release_dates(
    sync_conn: &Connection,
    local_conn: &Connection,
) -> Result<Value> {
    let items = query_curator_items(sync_conn, local_conn)?;
    let mut findings = Vec::<Value>::new();
    for it in &items {
        let raw = it.release_date.trim();
        if raw.is_empty() {
            continue;
        }
        let is_standard = (raw.len() == 4 && raw.chars().all(|c| c.is_ascii_digit()))
            || (raw.len() == 7
                && raw.as_bytes()[4] == b'-'
                && chrono::NaiveDate::parse_from_str(&format!("{raw}-01"), "%Y-%m-%d").is_ok())
            || (raw.len() == 10 && chrono::NaiveDate::parse_from_str(raw, "%Y-%m-%d").is_ok());
        if !is_standard {
            findings.push(json!({
                "workId": it.id,
                "kind": it.kind,
                "title": it.title,
                "currentReleaseDate": raw,
                "suggestedReleaseDate": suggest_normalized_release_date(raw),
            }));
        }
    }
    Ok(json!({
        "totalScanned": items.len(),
        "nonstandardCount": findings.len(),
        "items": findings,
        "note": "此为只读扫描结果；如需修正，请通过 propose_work_mutations(operations=[{action:'update', work_id, kind, release_date}]) 提交可撤销提案。"
    }))
}
