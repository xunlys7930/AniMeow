mod csv_import;
pub use csv_import::{import_works_from_csv, CsvImportReport};

mod duplicate_merge;
pub use duplicate_merge::merge_duplicate_group;

mod duplicate_detection;
mod title_matching;
pub use duplicate_detection::{query_duplicate_groups, DuplicateCandidate, DuplicateGroup};

mod canvas;
pub use canvas::{
    load_canvas_custom_state, query_universe_graph, save_canvas_custom_state, save_canvas_layout,
    CanvasCustomEdge, CanvasCustomNode, CanvasCustomState, CanvasEdge, CanvasNode, UniverseGraph,
};

mod series;
pub use series::{
    batch_assign_series, batch_assign_series_with_roles, delete_series, list_series_manage,
    merge_series, remove_member_from_series, rename_series, update_series_member_role,
    SeriesManageItem, SeriesManageMember,
};

mod series_suggestions;
pub use series_suggestions::{query_series_suggestions, SeriesSuggestionGroup, SeriesSuggestionMember};

mod characters;

pub use characters::{
    batch_delete_characters, delete_character, delete_character_relation, link_character_work,
    link_character_work_from_catalog, link_character_work_with_propagation, list_characters_manage,
    list_work_characters, set_character_tags, unlink_character_work, upsert_character,
    upsert_character_relation, upsert_character_relation_with_propagation, CharacterManageItem,
    CharacterRelationItem, CharacterWorkLink, UpsertCharacterInput, UpsertCharacterRelationInput,
    WorkCharacterBrief,
};
pub(crate) use characters::{
    character_id_by_bangumi, read_character_fields, save_character_profile, work_character_counts,
    write_character_fields,
};

use crate::repository::is_completed_status;
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::json;
use uuid::Uuid;

pub use crate::backup::diff::{preview_backup_diff, BackupDiffEntry};
pub(crate) use crate::bangumi_search::live_action_tags;
pub use crate::bangumi_search::search_bangumi_subjects;
pub use crate::taxonomy::tag_management::{
    delete_tag, list_tags_manage, merge_tags, purge_unused_tag_by_id, purge_unused_tags,
    purge_unused_tags_with_snapshot, rename_tag, restore_purged_tag, toggle_tag_blocked,
    PurgedTagSnapshot, TagManageItem,
};
pub use crate::trash::{purge_trash_items, query_trash_items, restore_trash_items, TrashItem};
#[allow(unused_imports)]
pub(crate) use crate::bangumi_search::{
    get_bgm_legacy_search_direct, is_exact_bgm_title_match, merge_bgm_hits_with_exact_top,
    parse_bgm_legacy_search_list, should_fallback_legacy_bgm_search,
};

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NewCuratorItemInput {
    pub kind: String, // "anime" | "book" | "game" | "audio"
    pub title: String,
    pub original_title: Option<String>,
    pub cover_url: Option<String>,
    pub status: Option<String>,
    pub total_episodes: Option<i64>,
    pub studio_or_circle: Option<String>,
    pub release_date: Option<String>,
    pub public_score: Option<f64>,
    pub external_source: Option<String>,
    pub external_id: Option<String>,
    pub work_code: Option<String>,
    pub voice_actors: Option<String>,
    pub synopsis: Option<String>,
    #[serde(default)]
    pub media_format: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteCatalogHit {
    pub kind: String,
    pub external_source: String,
    pub external_id: String,
    pub title: String,
    pub original_title: String,
    pub cover_url: String,
    pub release_date: String,
    pub total_episodes: i64,
    pub public_score: Option<f64>,
    pub studio_or_circle: String,
    pub synopsis: String,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub tags: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlaySessionRow {
    pub id: i64,
    pub work_kind: String,
    pub work_id: i64,
    pub work_title: String,
    pub launcher_path: Option<String>,
    pub started_at: String,
    pub ended_at: String,
    pub duration_seconds: i64,
    pub note: Option<String>,
}

/// 在跨端主库 `animeow.db` 中新建藏品（支持动画、书籍、游戏、音声四类载体，幂等防重复外部源）
pub fn create_curator_item(sync_conn: &Connection, input: &NewCuratorItemInput) -> Result<i64> {
    if input.kind != "live_action" || input.tags.is_empty() {
        return insert_curator_item(sync_conn, input, true);
    }
    let tx = sync_conn.unchecked_transaction()?;
    let id = insert_curator_item(&tx, input, true)?;
    crate::repository::append_anime_tags(&tx, id, &input.tags, false)?;
    tx.commit()?;
    Ok(id)
}

pub(crate) fn create_new_curator_item(sync_conn: &Connection, input: &NewCuratorItemInput) -> Result<i64> {
    insert_curator_item(sync_conn, input, false)
}

fn insert_curator_item(sync_conn: &Connection, input: &NewCuratorItemInput, allow_existing: bool) -> Result<i64> {
    let duplicate = || StudioError::InvalidInput(
        "这个来源已绑定藏品（可能在回收站）。请选择现有条目修改或恢复。".into(),
    );
    let title = input.title.trim();
    if title.is_empty() {
        return Err(StudioError::InvalidInput("作品标题不能为空".into()));
    }
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    let orig = input.original_title.as_deref().unwrap_or("").trim();
    let cover = input.cover_url.as_deref().unwrap_or("").trim();
    let maker = input.studio_or_circle.as_deref().unwrap_or("").trim();
    let rel_date = input.release_date.as_deref().unwrap_or("").trim();
    let va = input.voice_actors.as_deref().unwrap_or("").trim();
    let syn = input.synopsis.as_deref().unwrap_or("").trim();

    match input.kind.as_str() {
        "anime" | "book" | "live_action" => {
            let default_status = "在看";
            let status = input
                .status
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or(default_status);
            let ext_src = input
                .external_source
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let ext_id = input
                .external_id
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty());

            if let (Some(src), Some(eid)) = (ext_src, ext_id) {
                if let Some(existing_id) = sync_conn
                    .query_row(
                        "SELECT id FROM animes WHERE externalSource = ?1 AND externalId = ?2",
                        params![src, eid],
                        |r| r.get::<_, i64>(0),
                    )
                    .optional()?
                {
                    if !allow_existing {
                        return Err(duplicate());
                    }
                    let today = chrono::Local::now().date_naive().format("%Y-%m-%d").to_string();
                    let status_changed_at = Utc::now().timestamp_millis();
                    if is_completed_status(status) {
                        sync_conn.execute(
                            "UPDATE animes
                             SET deletedAt = NULL,
                                 status = ?1,
                                 statusChangedAt = ?2,
                                 watchedEpisodes = CASE WHEN COALESCE(totalEpisodes, 0) > 0 THEN totalEpisodes ELSE watchedEpisodes END,
                                 watchFinishDate = CASE WHEN COALESCE(watchFinishDate, '') = '' THEN ?3 ELSE watchFinishDate END
                             WHERE id = ?4",
                            params![status, status_changed_at, today, existing_id],
                        )?;
                    } else {
                        sync_conn.execute(
                            "UPDATE animes SET deletedAt = NULL, status = ?1, statusChangedAt = ?2 WHERE id = ?3",
                            params![status, status_changed_at, existing_id],
                        )?;
                    }
                    return Ok(existing_id);
                }
            }

            let source_rating_json = input.public_score.filter(|&sc| sc > 0.0).map(|sc| {
                json!({
                    "source": ext_src.unwrap_or("bangumi"),
                    "id": ext_id.unwrap_or(""),
                    "score": sc,
                    "updatedAt": now
                })
                .to_string()
            });

            let subject_type = input.kind.as_str();
            let total_eps = input.total_episodes.unwrap_or(0).max(0);
            let completed = is_completed_status(status);
            let initial_watched = if completed && total_eps > 0 { total_eps } else { 0 };
            let finish_date = if completed {
                Some(chrono::Local::now().date_naive().format("%Y-%m-%d").to_string())
            } else {
                None
            };
            let status_changed_at = Utc::now().timestamp_millis();

            let media_format = input
                .media_format
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty() && !s.eq_ignore_ascii_case("null"));

            sync_conn.execute(
                "INSERT INTO animes (
                    title, originalTitle, coverUrl, status, watchedEpisodes, totalEpisodes,
                    subjectType, createdAt, airDate, studio, externalSource, externalId,
                    sourceRatingJson, voiceActors, synopsis, statusChangedAt, watchFinishDate, mediaFormat, updatedAt
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19)",
                params![
                    title,
                    (!orig.is_empty()).then_some(orig),
                    (!cover.is_empty()).then_some(cover),
                    status,
                    initial_watched,
                    total_eps,
                    subject_type,
                    now,
                    (!rel_date.is_empty()).then_some(rel_date),
                    (!maker.is_empty()).then_some(maker),
                    ext_src,
                    ext_id,
                    source_rating_json,
                    (!va.is_empty()).then_some(va),
                    (!syn.is_empty()).then_some(syn),
                    status_changed_at,
                    finish_date,
                    media_format,
                    status_changed_at,
                ],
            )?;
            Ok(sync_conn.last_insert_rowid())
        }
        "game" => {
            let status = input
                .status
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or("想玩");
            let bgm_id = if input.external_source.as_deref() == Some("bangumi") {
                input
                    .external_id
                    .as_deref()
                    .and_then(|s| s.parse::<i64>().ok())
            } else {
                None
            };
            if let Some(bid) = bgm_id {
                if let Some(existing_id) = sync_conn
                    .query_row(
                        "SELECT id FROM games WHERE bangumiId = ?1",
                        params![bid],
                        |r| r.get::<_, i64>(0),
                    )
                    .optional()?
                {
                    if !allow_existing {
                        return Err(duplicate());
                    }
                    sync_conn.execute(
                        "UPDATE games SET deletedAt = NULL, status = ?1, updatedAt = ?2 WHERE id = ?3",
                        params![status, now, existing_id],
                    )?;
                    return Ok(existing_id);
                }
            }
            let sync_id = format!("studio-game-{}", Uuid::new_v4());
            let score = input.public_score.unwrap_or(0.0).max(0.0);
            sync_conn.execute(
                "INSERT INTO games (
                    syncId, bangumiId, title, originalTitle, coverUrl, synopsis,
                    releaseDate, developer, score, status, playMinutes, updatedAt
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, 0, ?11)",
                params![
                    sync_id,
                    bgm_id,
                    title,
                    orig,
                    cover,
                    syn,
                    rel_date,
                    maker,
                    score,
                    status,
                    now
                ],
            )?;
            Ok(sync_conn.last_insert_rowid())
        }
        "audio" => {
            let status = input
                .status
                .as_deref()
                .filter(|s| !s.trim().is_empty())
                .unwrap_or("想听");
            let code = input
                .work_code
                .as_deref()
                .or(input.external_id.as_deref())
                .unwrap_or("")
                .trim()
                .to_ascii_uppercase();
            if !code.is_empty() {
                if let Some(existing_id) = sync_conn
                    .query_row(
                        "SELECT id FROM audio_works WHERE workCode = ?1 LIMIT 1",
                        params![code],
                        |r| r.get::<_, i64>(0),
                    )
                    .optional()?
                {
                    if !allow_existing {
                        return Err(duplicate());
                    }
                    sync_conn.execute(
                        "UPDATE audio_works SET deletedAt = NULL, status = ?1, updatedAt = ?2 WHERE id = ?3",
                        params![status, now, existing_id],
                    )?;
                    return Ok(existing_id);
                }
            }
            let sync_id = format!("studio-audio-{}", Uuid::new_v4());
            sync_conn.execute(
                "INSERT INTO audio_works (
                    syncId, title, originalTitle, coverUrl, voiceActors, circle,
                    releaseDate, workCode, status, updatedAt
                ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                params![sync_id, title, orig, cover, va, maker, rel_date, code, status, now],
            )?;
            Ok(sync_conn.last_insert_rowid())
        }
        other => Err(StudioError::InvalidInput(format!("不支持的载体类型：{other}"))),
    }
}

/// 记录一次游玩/观看会话流水，若为游戏则同步累加 `games.playMinutes`
pub fn record_play_session(
    sync_conn: &Connection,
    local_conn: &Connection,
    work_kind: &str,
    work_id: i64,
    launcher_path: Option<&str>,
    started_at: &str,
    ended_at: &str,
    duration_seconds: i64,
    note: Option<&str>,
) -> Result<()> {
    let clean_secs = duration_seconds.max(1);
    local_conn.execute(
        "INSERT INTO play_sessions (work_kind, work_id, launcher_path, started_at, ended_at, duration_seconds, note)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
        params![work_kind, work_id, launcher_path, started_at, ended_at, clean_secs, note],
    )?;

    if work_kind == "game" {
        let added_minutes = ((clean_secs + 59) / 60).max(1);
        sync_conn.execute(
            "UPDATE games
             SET playMinutes = playMinutes + ?1,
                 status = CASE WHEN TRIM(status) IN ('想玩', '未玩') THEN '在玩' ELSE status END,
                 updatedAt = ?2
             WHERE id = ?3",
            params![added_minutes, ended_at, work_id],
        )?;
    }
    Ok(())
}

pub fn list_play_sessions(
    sync_conn: &Connection,
    local_conn: &Connection,
) -> Result<Vec<PlaySessionRow>> {
    let mut stmt = local_conn.prepare(
        "SELECT id, work_kind, work_id, launcher_path, started_at, ended_at, duration_seconds, note
         FROM play_sessions ORDER BY id DESC LIMIT 40",
    )?;
    let raw_rows: Vec<(i64, String, i64, Option<String>, String, String, i64, Option<String>)> = stmt
        .query_map([], |r| {
            Ok((
                r.get(0)?,
                r.get(1)?,
                r.get(2)?,
                r.get(3)?,
                r.get(4)?,
                r.get(5)?,
                r.get(6)?,
                r.get(7)?,
            ))
        })?
        .collect::<std::result::Result<Vec<_>, _>>()?;

    let mut out = Vec::new();
    for (id, wkind, wid, lpath, start, end, dur, note) in raw_rows {
        let title = lookup_work_title(sync_conn, &wkind, wid).unwrap_or_else(|| format!("#{wid}"));
        out.push(PlaySessionRow {
            id,
            work_kind: wkind,
            work_id: wid,
            work_title: title,
            launcher_path: lpath,
            started_at: start,
            ended_at: end,
            duration_seconds: dur,
            note,
        });
    }
    Ok(out)
}

fn lookup_work_title(sync_conn: &Connection, kind: &str, id: i64) -> Option<String> {
    let sql = match kind {
        "game" => "SELECT title FROM games WHERE id = ?1",
        "audio" => "SELECT title FROM audio_works WHERE id = ?1",
        _ => "SELECT title FROM animes WHERE id = ?1",
    };
    sync_conn
        .query_row(sql, params![id], |r| r.get::<_, String>(0))
        .optional()
        .ok()
        .flatten()
}

pub(crate) fn carrier_label(kind: &str) -> &'static str {
    match kind {
        "book" => "书籍",
        "game" => "游戏",
        "audio" => "音声",
        _ => "动画",
    }
}

pub fn save_png_data_url(output_path: &std::path::Path, data_url: &str) -> Result<()> {
    use base64::Engine;
    let payload = data_url
        .split_once(',')
        .map(|(_, b64)| b64)
        .unwrap_or(data_url)
        .trim();
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(payload)
        .map_err(|e| StudioError::InvalidInput(format!("PNG 图片解码失败：{e}")))?;
    if let Some(parent) = output_path.parent() {
        if !parent.as_os_str().is_empty() {
            std::fs::create_dir_all(parent)?;
        }
    }
    std::fs::write(output_path, bytes)?;
    Ok(())
}
