use crate::merger::{game_merge_keys, Row};
use crate::{Result, StudioError};
use rusqlite::Connection;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;
use std::io::Read;
use std::path::Path;
use zip::ZipArchive;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackupDiffEntry {
    pub item_key: String,
    pub kind: String,
    pub title: String,
    pub diff_type: String, // "changed" | "only_remote" | "only_local"
    pub local_summary: String,
    pub remote_summary: String,
}

/// 预检 `.animeow.zip` 与当前桌面主库 `animeow.db` 的逐条差异（三栏差异对账视图数据源）
/// 仅在双方均有该条目且进度/状态/评分确实不同时标记为 `changed`；按 `changed` -> `only_remote` -> `only_local` 排序。
pub fn preview_backup_diff(sync_conn: &Connection, zip_path: &Path) -> Result<Vec<BackupDiffEntry>> {
    let file = std::fs::File::open(zip_path)?;
    let mut archive = ZipArchive::new(file)?;
    let mut db_text = String::new();
    {
        let mut db_entry = archive
            .by_name("database.json")
            .map_err(|_| StudioError::BackupFormat("备份包缺少 database.json".into()))?;
        db_entry.read_to_string(&mut db_text)?;
    }
    let root: Value = serde_json::from_str(&db_text)?;
    let mut changed_diffs = Vec::new();
    let mut only_remote_diffs = Vec::new();
    let mut only_local_diffs = Vec::new();

    // 1. 对比 animes / books（按 externalSource+externalId 优先，次按 (载体类别, 标题) 精准配对，避免同名动画与轻小说/漫画互相碰撞）
    struct LocalAnimeItem {
        title: String,
        kind_bucket: &'static str,
        kind_label: &'static str,
        status: String,
        watched_eps: i64,
        rating: Option<i64>,
        ext_key: Option<String>,
    }
    let mut local_animes: Vec<LocalAnimeItem> = Vec::new();
    let mut anime_by_ext: HashMap<String, Vec<usize>> = HashMap::new();
    let mut anime_by_title: HashMap<(String, String), Vec<usize>> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT title, COALESCE(subjectType, 'anime'), status, watchedEpisodes, rating,
                    COALESCE(externalSource, ''), COALESCE(externalId, '')
             FROM animes WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, i64>(3)?,
                r.get::<_, Option<i64>>(4)?,
                r.get::<_, String>(5)?,
                r.get::<_, String>(6)?,
            ))
        })?;
        for r in rows {
            let (title, subj, st, ep, rt, ext_src, ext_id) = r?;
            let is_book = matches!(subj.trim(), "book" | "manga" | "novel");
            let kind_bucket = if is_book { "book" } else { "anime" };
            let kind_label = if is_book { "书籍" } else { "动画" };
            let ext_key = if !ext_src.trim().is_empty() && !ext_id.trim().is_empty() {
                Some(format!(
                    "{}:{}:{}",
                    kind_bucket,
                    ext_src.trim().to_lowercase(),
                    ext_id.trim().to_lowercase()
                ))
            } else {
                None
            };
            let idx = local_animes.len();
            if let Some(ref ek) = ext_key {
                anime_by_ext.entry(ek.clone()).or_default().push(idx);
            }
            anime_by_title
                .entry((kind_bucket.to_string(), title.trim().to_lowercase()))
                .or_default()
                .push(idx);
            local_animes.push(LocalAnimeItem {
                title,
                kind_bucket,
                kind_label,
                status: st,
                watched_eps: ep,
                rating: normalize_rating_opt(rt),
                ext_key,
            });
        }
    }

    let mut matched_local_animes = vec![false; local_animes.len()];
    if let Some(arr) = root.get("animes").and_then(Value::as_array) {
        for item in arr {
            if is_json_soft_deleted(item.get("deletedAt")) {
                continue;
            }
            let title = item.get("title").and_then(Value::as_str).unwrap_or("").trim();
            if title.is_empty() {
                continue;
            }
            let subj = item
                .get("subjectType")
                .and_then(Value::as_str)
                .unwrap_or("anime")
                .trim();
            let is_book = matches!(subj, "book" | "manga" | "novel");
            let kind_bucket = if is_book { "book" } else { "anime" };
            let kind_label = if is_book { "书籍" } else { "动画" };
            let r_status = item.get("status").and_then(Value::as_str).unwrap_or("未看").trim();
            let r_ep = item
                .get("watchedEpisodes")
                .and_then(Value::as_i64)
                .unwrap_or(0);
            let r_rating = parse_json_rating(item.get("rating"));
            let r_sum = format_anime_summary(r_status, r_ep, r_rating);

            let r_ext_src = item.get("externalSource").and_then(Value::as_str).unwrap_or("").trim();
            let r_ext_id = item.get("externalId").and_then(Value::as_str).unwrap_or("").trim();
            let r_ext_key = if !r_ext_src.is_empty() && !r_ext_id.is_empty() {
                Some(format!(
                    "{}:{}:{}",
                    kind_bucket,
                    r_ext_src.to_lowercase(),
                    r_ext_id.to_lowercase()
                ))
            } else {
                None
            };

            let pick_unmatched = |candidates: &[usize], matched: &[bool]| -> Option<usize> {
                candidates
                    .iter()
                    .copied()
                    .find(|&idx| {
                        !matched[idx]
                            && local_animes[idx].status.trim() == r_status
                            && local_animes[idx].watched_eps == r_ep
                            && local_animes[idx].rating == r_rating
                    })
                    .or_else(|| candidates.iter().copied().find(|&idx| !matched[idx]))
            };

            let matched_idx = r_ext_key
                .as_ref()
                .and_then(|ek| anime_by_ext.get(ek))
                .and_then(|c| pick_unmatched(c, &matched_local_animes))
                .or_else(|| {
                    anime_by_title
                        .get(&(kind_bucket.to_string(), title.to_lowercase()))
                        .and_then(|c| pick_unmatched(c, &matched_local_animes))
                });

            let r_item_key = if let Some(ref ek) = r_ext_key {
                format!("anime_ext:{ek}")
            } else {
                format!("anime_title:{kind_bucket}:{}", title.to_lowercase())
            };

            if let Some(idx) = matched_idx {
                matched_local_animes[idx] = true;
                let loc = &local_animes[idx];
                let item_key = if let Some(ref ek) = loc.ext_key {
                    format!("anime_ext:{ek}")
                } else {
                    r_item_key
                };
                if loc.status.trim() != r_status || loc.watched_eps != r_ep || loc.rating != r_rating {
                    changed_diffs.push(BackupDiffEntry {
                        item_key,
                        kind: kind_label.into(),
                        title: title.to_string(),
                        diff_type: "changed".into(),
                        local_summary: format_anime_summary(
                            loc.status.trim(),
                            loc.watched_eps,
                            loc.rating,
                        ),
                        remote_summary: r_sum,
                    });
                }
            } else {
                only_remote_diffs.push(BackupDiffEntry {
                    item_key: r_item_key,
                    kind: kind_label.into(),
                    title: title.to_string(),
                    diff_type: "only_remote".into(),
                    local_summary: "（本机未收录）".into(),
                    remote_summary: r_sum,
                });
            }
        }
    }

    for (idx, loc) in local_animes.into_iter().enumerate() {
        if !matched_local_animes[idx] {
            let item_key = if let Some(ref ek) = loc.ext_key {
                format!("anime_ext:{ek}")
            } else {
                format!("anime_title:{}:{}", loc.kind_bucket, loc.title.trim().to_lowercase())
            };
            only_local_diffs.push(BackupDiffEntry {
                item_key,
                kind: loc.kind_label.into(),
                title: loc.title,
                diff_type: "only_local".into(),
                local_summary: format_anime_summary(loc.status.trim(), loc.watched_eps, loc.rating),
                remote_summary: "（备份包未含此项）".into(),
            });
        }
    }

    // 2. 对比 games（与备份合并共用身份键）
    struct LocalGameItem {
        title: String,
        status: String,
        play_minutes: i64,
        rating: Option<i64>,
        sync_id: String,
    }
    let mut local_games: Vec<LocalGameItem> = Vec::new();
    let mut game_by_identity = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT title, status, playMinutes, rating, COALESCE(syncId, ''), bangumiId, vndbId
             FROM games WHERE deletedAt IS NULL ORDER BY id",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, i64>(2)?,
                r.get::<_, Option<i64>>(3)?,
                r.get::<_, String>(4)?,
                r.get::<_, Option<i64>>(5)?,
                r.get::<_, Option<String>>(6)?,
            ))
        })?;
        for r in rows {
            let (title, st, mins, rt, sync_id, bangumi_id, vndb_id) = r?;
            let idx = local_games.len();
            let identity = Row::from_iter([
                ("syncId".into(), Value::from(sync_id.as_str())),
                ("bangumiId".into(), Value::from(bangumi_id)),
                ("vndbId".into(), Value::from(vndb_id)),
            ]);
            for key in game_merge_keys(&identity) {
                game_by_identity.entry(key).or_insert(idx);
            }
            local_games.push(LocalGameItem {
                title,
                status: st,
                play_minutes: mins,
                rating: normalize_rating_opt(rt),
                sync_id,
            });
        }
    }
    let mut matched_local_games = vec![false; local_games.len()];
    if let Some(arr) = root.get("games").and_then(Value::as_array) {
        for item in arr.iter().filter_map(Value::as_object) {
            if is_json_soft_deleted(item.get("deletedAt")) {
                continue;
            }
            let title = item.get("title").and_then(Value::as_str).unwrap_or("").trim();
            if title.is_empty() {
                continue;
            }
            let r_sync_id = item.get("syncId").and_then(Value::as_str).unwrap_or("").trim();
            let r_status = item.get("status").and_then(Value::as_str).unwrap_or("想玩").trim();
            let r_mins = item.get("playMinutes").and_then(Value::as_i64).unwrap_or(0);
            let r_rating = parse_json_rating(item.get("rating"));
            let r_sum = format_game_summary(r_status, r_mins, r_rating);

            let matched_idx = game_merge_keys(item)
                .iter()
                .filter_map(|key| game_by_identity.get(key).copied())
                .min();

            let r_item_key = if !r_sync_id.is_empty() {
                format!("game_sync:{}", r_sync_id.to_lowercase())
            } else {
                format!("game_title:{}", title.to_lowercase())
            };

            if let Some(idx) = matched_idx {
                matched_local_games[idx] = true;
                let loc = &local_games[idx];
                let item_key = if !loc.sync_id.trim().is_empty() {
                    format!("game_sync:{}", loc.sync_id.trim().to_lowercase())
                } else {
                    r_item_key
                };
                if loc.status.trim() != r_status || loc.play_minutes != r_mins || loc.rating != r_rating {
                    changed_diffs.push(BackupDiffEntry {
                        item_key,
                        kind: "游戏".into(),
                        title: title.to_string(),
                        diff_type: "changed".into(),
                        local_summary: format_game_summary(
                            loc.status.trim(),
                            loc.play_minutes,
                            loc.rating,
                        ),
                        remote_summary: r_sum,
                    });
                }
            } else {
                only_remote_diffs.push(BackupDiffEntry {
                    item_key: r_item_key,
                    kind: "游戏".into(),
                    title: title.to_string(),
                    diff_type: "only_remote".into(),
                    local_summary: "（本机未收录）".into(),
                    remote_summary: r_sum,
                });
            }
        }
    }
    for (idx, loc) in local_games.into_iter().enumerate() {
        if !matched_local_games[idx] {
            let item_key = if !loc.sync_id.trim().is_empty() {
                format!("game_sync:{}", loc.sync_id.trim().to_lowercase())
            } else {
                format!("game_title:{}", loc.title.trim().to_lowercase())
            };
            only_local_diffs.push(BackupDiffEntry {
                item_key,
                kind: "游戏".into(),
                title: loc.title,
                diff_type: "only_local".into(),
                local_summary: format_game_summary(loc.status.trim(), loc.play_minutes, loc.rating),
                remote_summary: "（备份包未含此项）".into(),
            });
        }
    }

    let mut diffs = Vec::with_capacity(
        (changed_diffs.len() + only_remote_diffs.len() + only_local_diffs.len()).min(2000),
    );
    for entry in changed_diffs
        .into_iter()
        .chain(only_remote_diffs)
        .chain(only_local_diffs)
        .take(2000)
    {
        diffs.push(entry);
    }
    Ok(diffs)
}

fn normalize_rating_opt(v: Option<i64>) -> Option<i64> {
    v.filter(|&r| r > 0)
}

fn parse_json_rating(v: Option<&Value>) -> Option<i64> {
    let val = v?;
    let n = val
        .as_i64()
        .or_else(|| val.as_f64().map(|f| f.round() as i64))?;
    (n > 0).then_some(n)
}

fn is_json_soft_deleted(v: Option<&Value>) -> bool {
    match v {
        None | Some(Value::Null) => false,
        Some(Value::String(s)) => !s.trim().is_empty(),
        Some(Value::Number(n)) => n.as_i64().unwrap_or(0) != 0,
        Some(Value::Bool(b)) => *b,
        _ => true,
    }
}

fn format_anime_summary(status: &str, ep: i64, rating: Option<i64>) -> String {
    match rating.filter(|&r| r > 0) {
        Some(r) => format!("{status} · 进度 {ep} · 评分 {:.1}", (r as f64) / 10.0),
        None => format!("{status} · 进度 {ep}"),
    }
}

fn format_game_summary(status: &str, mins: i64, rating: Option<i64>) -> String {
    let dur = if mins >= 60 {
        format!("{}h {}m", mins / 60, mins % 60)
    } else {
        format!("{mins}m")
    };
    match rating.filter(|&r| r > 0) {
        Some(r) => format!("{status} · {dur} · 评分 {:.1}", (r as f64) / 10.0),
        None => format!("{status} · {dur}"),
    }
}
