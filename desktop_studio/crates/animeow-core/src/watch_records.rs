use crate::repository::automatic_progress_status;
use crate::{Result, StudioError};
use chrono::{Local, NaiveDate, Utc};
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct WatchRecordRow {
    pub id: i64,
    pub anime_id: i64,
    pub anime_title: String,
    pub anime_cover_url: String,
    pub anime_status: String,
    pub anime_total_episodes: i64,
    pub episode: i64,
    pub status: Option<String>,
    pub record_date: Option<String>,
    pub normalized_date: Option<String>,
    pub record_sync_id: Option<String>,
    pub original_record_date: Option<String>,
    pub record_date_edited_at: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChangeWatchRecordDateInput {
    pub record_id: i64,
    pub expected_anime_id: i64,
    pub expected_episode: i64,
    pub expected_record_date: Option<String>,
    pub expected_record_date_edited_at: Option<i64>,
    pub new_date: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BackfillWatchRecordsInput {
    pub anime_id: i64,
    pub date: String,
    pub first_episode: i64,
    pub last_episode: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BackfillWatchRecordsResult {
    pub inserted_count: usize,
    pub inserted_record_ids: Vec<i64>,
    pub progress_updated: bool,
    pub previous_watched_episodes: i64,
    pub new_watched_episodes: i64,
    pub previous_status: String,
    pub new_status: String,
    pub previous_watch_start_date: Option<String>,
    pub previous_watch_finish_date: Option<String>,
    pub previous_status_changed_at: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UndoBackfillWatchRecordsInput {
    pub anime_id: i64,
    pub inserted_record_ids: Vec<i64>,
    pub progress_updated: bool,
    pub previous_watched_episodes: i64,
    pub expected_watched_episodes: i64,
    pub previous_status: String,
    pub expected_status: String,
    pub previous_watch_start_date: Option<String>,
    pub previous_watch_finish_date: Option<String>,
    pub previous_status_changed_at: Option<i64>,
}

/// 将存储的 `recordDate`（支持 `YYYY-MM-DD` 或带时间戳的 ISO 字符串）规范化为 `YYYY-MM-DD`。
pub fn normalize_watch_record_date(raw: Option<&str>) -> Option<String> {
    let trimmed = raw?.trim();
    let prefix: String = trimmed.chars().take(10).collect();
    if prefix.len() != 10 {
        return None;
    }
    NaiveDate::parse_from_str(&prefix, "%Y-%m-%d")
        .ok()
        .map(|d| d.format("%Y-%m-%d").to_string())
}

/// 校验用户输入的观看日期必须为合法 `YYYY-MM-DD` 且不晚于 `today`。
pub fn parse_valid_watch_date(raw: &str, today: NaiveDate) -> Result<NaiveDate> {
    let trimmed = raw.trim();
    if trimmed.len() != 10 {
        return Err(StudioError::InvalidInput("请输入有效观看日期（YYYY-MM-DD）".into()));
    }
    let date = NaiveDate::parse_from_str(trimmed, "%Y-%m-%d")
        .map_err(|_| StudioError::InvalidInput("请输入有效观看日期（YYYY-MM-DD）".into()))?;
    if date > today {
        return Err(StudioError::InvalidInput("观看日期不能晚于今天".into()));
    }
    Ok(date)
}

#[derive(Debug, Clone)]
struct StoredWatchRecord {
    id: i64,
    anime_id: i64,
    episode: i64,
    record_date: Option<String>,
    original_record_date: Option<String>,
    record_date_edited_at: Option<i64>,
}

fn map_watch_record_row(r: &rusqlite::Row<'_>) -> rusqlite::Result<WatchRecordRow> {
    let record_date: Option<String> = r.get(7)?;
    let normalized_date = normalize_watch_record_date(record_date.as_deref());
    Ok(WatchRecordRow {
        id: r.get(0)?,
        anime_id: r.get(1)?,
        anime_title: r.get(2)?,
        anime_cover_url: r.get(3)?,
        anime_status: r.get(4)?,
        anime_total_episodes: r.get(5)?,
        episode: r.get(6)?,
        status: r.get(8)?,
        record_date,
        normalized_date,
        record_sync_id: r.get(9)?,
        original_record_date: r.get(10)?,
        record_date_edited_at: r.get(11)?,
    })
}

fn query_single_watch_record(conn: &Connection, record_id: i64) -> Result<WatchRecordRow> {
    conn.query_row(
        "SELECT wr.id, wr.animeId, COALESCE(a.title, ''), COALESCE(a.coverUrl, ''),
                COALESCE(a.status, ''), COALESCE(a.totalEpisodes, 0), wr.episode,
                wr.recordDate, wr.status, wr.recordSyncId, wr.originalRecordDate, wr.recordDateEditedAt
         FROM watch_records wr
         INNER JOIN animes a ON a.id = wr.animeId
         WHERE wr.id = ?1 AND a.deletedAt IS NULL AND COALESCE(a.subjectType, 'anime') IN ('anime','live_action')",
        params![record_id],
        map_watch_record_row,
    )
    .map_err(StudioError::from)
}

/// 读取未软删动画的单集观看记录；传入 `anime_id` 时仅返回该作品记录。
pub fn list_watch_records(sync_conn: &Connection, anime_id: Option<i64>) -> Result<Vec<WatchRecordRow>> {
    let sql = "SELECT wr.id, wr.animeId, COALESCE(a.title, ''), COALESCE(a.coverUrl, ''),
                      COALESCE(a.status, ''), COALESCE(a.totalEpisodes, 0), wr.episode,
                      wr.recordDate, wr.status, wr.recordSyncId, wr.originalRecordDate, wr.recordDateEditedAt
               FROM watch_records wr
               INNER JOIN animes a ON a.id = wr.animeId
               WHERE a.deletedAt IS NULL
                 AND COALESCE(a.subjectType, 'anime') IN ('anime','live_action')
                 AND (?1 IS NULL OR wr.animeId = ?1)
               ORDER BY COALESCE(SUBSTR(TRIM(wr.recordDate), 1, 10), '') DESC, wr.id DESC";
    let mut stmt = sync_conn.prepare(sql)?;
    let rows = stmt.query_map(params![anime_id], map_watch_record_row)?;
    let mut out = Vec::new();
    for row in rows {
        out.push(row?);
    }
    Ok(out)
}

/// 修改单条动画观看记录的日期，保持与 Android 端一致的防重、原日期保留与同步时间戳规则。
pub fn change_watch_record_date(
    sync_conn: &mut Connection,
    input: &ChangeWatchRecordDateInput,
) -> Result<WatchRecordRow> {
    let today = Local::now().date_naive();
    let now_ms = Utc::now().timestamp_millis();
    change_watch_record_date_at(sync_conn, input, today, now_ms)
}

pub(crate) fn change_watch_record_date_at(
    sync_conn: &mut Connection,
    input: &ChangeWatchRecordDateInput,
    today: NaiveDate,
    now_ms: i64,
) -> Result<WatchRecordRow> {
    let target_date = parse_valid_watch_date(&input.new_date, today)?;
    let target_date_str = target_date.format("%Y-%m-%d").to_string();

    let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let anime_exists: Option<i64> = tx
        .query_row(
            "SELECT id FROM animes WHERE id = ?1 AND deletedAt IS NULL AND COALESCE(subjectType, 'anime') IN ('anime','live_action')",
            params![input.expected_anime_id],
            |r| r.get(0),
        )
        .optional()?;
    if anime_exists.is_none() {
        return Err(StudioError::InvalidInput("作品已被移除".into()));
    }

    let mut stmt = tx.prepare(
        "SELECT id, animeId, episode, recordDate, originalRecordDate, recordDateEditedAt
         FROM watch_records
         WHERE animeId = ?1",
    )?;
    let records: Vec<StoredWatchRecord> = stmt
        .query_map(params![input.expected_anime_id], |r| {
            Ok(StoredWatchRecord {
                id: r.get(0)?,
                anime_id: r.get(1)?,
                episode: r.get(2)?,
                record_date: r.get(3)?,
                original_record_date: r.get(4)?,
                record_date_edited_at: r.get(5)?,
            })
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    drop(stmt);

    let Some(record) = records.iter().find(|r| r.id == input.record_id) else {
        return Err(StudioError::InvalidInput("观看记录已变更，请重新选择".into()));
    };

    if record.anime_id != input.expected_anime_id
        || record.episode != input.expected_episode
        || record.record_date != input.expected_record_date
        || record.record_date_edited_at != input.expected_record_date_edited_at
    {
        return Err(StudioError::InvalidInput("观看记录已变更，请重新选择".into()));
    }

    if normalize_watch_record_date(record.record_date.as_deref()).as_deref() == Some(target_date_str.as_str()) {
        let current_row = query_single_watch_record(&tx, record.id)?;
        tx.commit()?;
        return Ok(current_row);
    }

    let has_duplicate = records.iter().any(|other| {
        other.id != record.id
            && other.episode == record.episode
            && normalize_watch_record_date(other.record_date.as_deref()).as_deref()
                == Some(target_date_str.as_str())
    });
    if has_duplicate {
        return Err(StudioError::InvalidInput("所选日期已有这一集的观看记录".into()));
    }

    let prev_edited = record.record_date_edited_at.unwrap_or(0).min(i64::MAX - 1);
    let edited_at = now_ms.max(prev_edited + 1);
    let original_record_date = record
        .original_record_date
        .as_deref()
        .filter(|s| !s.trim().is_empty())
        .map(str::to_string)
        .or_else(|| record.record_date.clone());

    let affected = tx.execute(
        "UPDATE watch_records
         SET recordDate = ?1, originalRecordDate = ?2, recordDateEditedAt = ?3
         WHERE id = ?4",
        params![target_date_str, original_record_date, edited_at, record.id],
    )?;
    if affected != 1 {
        return Err(StudioError::InvalidInput("观看记录已变更，请重新选择".into()));
    }

    let updated_row = query_single_watch_record(&tx, record.id)?;
    tx.commit()?;
    Ok(updated_row)
}

/// 按指定日期为动画补录单集或连续多集观看记录，衔接当前进度时自动推进作品进度与状态。
pub fn backfill_watch_records(
    sync_conn: &mut Connection,
    input: &BackfillWatchRecordsInput,
) -> Result<BackfillWatchRecordsResult> {
    let today = Local::now().date_naive();
    let now_ms = Utc::now().timestamp_millis();
    backfill_watch_records_at(sync_conn, input, today, now_ms)
}

pub(crate) fn backfill_watch_records_at(
    sync_conn: &mut Connection,
    input: &BackfillWatchRecordsInput,
    today: NaiveDate,
    now_ms: i64,
) -> Result<BackfillWatchRecordsResult> {
    let date = parse_valid_watch_date(&input.date, today)?;
    let date_str = date.format("%Y-%m-%d").to_string();

    if input.first_episode <= 0 || input.last_episode < input.first_episode {
        return Err(StudioError::InvalidInput("补录集数范围无效".into()));
    }
    if input.last_episode - input.first_episode >= 500 {
        return Err(StudioError::InvalidInput("单次最多补录 500 集".into()));
    }

    let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let anime_row: Option<(i64, i64, String, Option<String>, Option<String>, Option<i64>)> = tx
        .query_row(
            "SELECT COALESCE(watchedEpisodes, 0), COALESCE(totalEpisodes, 0), COALESCE(status, ''),
                    watchStartDate, watchFinishDate, statusChangedAt
             FROM animes
             WHERE id = ?1 AND deletedAt IS NULL AND COALESCE(subjectType, 'anime') IN ('anime','live_action')",
            params![input.anime_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?)),
        )
        .optional()?;
    let Some((
        watched_episodes,
        total_episodes,
        current_status,
        watch_start_date,
        watch_finish_date,
        status_changed_at,
    )) = anime_row
    else {
        return Err(StudioError::InvalidInput("作品不存在或已被移除".into()));
    };

    if total_episodes > 0 && input.last_episode > total_episodes {
        return Err(StudioError::InvalidInput(format!(
            "结束集数不能超过总集数（{total_episodes} 集）"
        )));
    }

    let mut stmt = tx.prepare(
        "SELECT episode, recordDate FROM watch_records WHERE animeId = ?1",
    )?;
    let existing_same_day: HashSet<i64> = stmt
        .query_map(params![input.anime_id], |r| {
            Ok((r.get::<_, i64>(0)?, r.get::<_, Option<String>>(1)?))
        })?
        .filter_map(|res| {
            res.ok().and_then(|(ep, raw_date)| {
                (normalize_watch_record_date(raw_date.as_deref()).as_deref()
                    == Some(date_str.as_str()))
                .then_some(ep)
            })
        })
        .collect();
    drop(stmt);

    let missing_episodes: Vec<i64> = (input.first_episode..=input.last_episode)
        .filter(|ep| !existing_same_day.contains(ep))
        .collect();

    if missing_episodes.is_empty() {
        tx.commit()?;
        return Ok(BackfillWatchRecordsResult {
            inserted_count: 0,
            inserted_record_ids: Vec::new(),
            progress_updated: false,
            previous_watched_episodes: watched_episodes,
            new_watched_episodes: watched_episodes,
            previous_status: current_status.clone(),
            new_status: current_status,
            previous_watch_start_date: watch_start_date,
            previous_watch_finish_date: watch_finish_date,
            previous_status_changed_at: status_changed_at,
        });
    }

    let connects_to_progress = input.first_episode <= watched_episodes + 1;
    let mut inserted_record_ids = Vec::with_capacity(missing_episodes.len());
    for ep in missing_episodes {
        let ep_status = if total_episodes > 0 && ep == total_episodes && connects_to_progress {
            "completed"
        } else {
            "watched"
        };
        let sync_id = Uuid::new_v4().to_string();
        tx.execute(
            "INSERT INTO watch_records (animeId, episode, status, recordDate, recordSyncId)
             VALUES (?1, ?2, ?3, ?4, ?5)",
            params![input.anime_id, ep, ep_status, date_str, sync_id],
        )?;
        inserted_record_ids.push(tx.last_insert_rowid());
    }

    let mut progress_updated = false;
    let mut new_watched_episodes = watched_episodes;
    let mut new_status = current_status.clone();

    if connects_to_progress && input.last_episode > watched_episodes {
        progress_updated = true;
        new_watched_episodes = input.last_episode;
        let reached_end = total_episodes > 0 && new_watched_episodes >= total_episodes;
        if let Some(auto_status) =
            automatic_progress_status("anime", current_status.trim(), reached_end)
        {
            new_status = auto_status.to_string();
        }
        let next_start_date = watch_start_date
            .as_deref()
            .filter(|s| !s.trim().is_empty())
            .map(str::to_string)
            .or_else(|| (watched_episodes == 0).then(|| date_str.clone()));
        let next_finish_date = if reached_end && new_status == "看完" {
            Some(date_str.clone())
        } else {
            watch_finish_date.clone()
        };
        let next_status_changed_at = if new_status != current_status {
            Some(now_ms)
        } else {
            status_changed_at
        };

        tx.execute(
            "UPDATE animes
             SET watchedEpisodes = ?1,
                 status = ?2,
                 statusChangedAt = ?3,
                 watchStartDate = ?4,
                 watchFinishDate = ?5,
                 updatedAt = ?6
             WHERE id = ?7",
            params![
                new_watched_episodes,
                new_status,
                next_status_changed_at,
                next_start_date,
                next_finish_date,
                now_ms,
                input.anime_id,
            ],
        )?;
    }

    tx.commit()?;
    Ok(BackfillWatchRecordsResult {
        inserted_count: inserted_record_ids.len(),
        inserted_record_ids,
        progress_updated,
        previous_watched_episodes: watched_episodes,
        new_watched_episodes,
        previous_status: current_status,
        new_status,
        previous_watch_start_date: watch_start_date,
        previous_watch_finish_date: watch_finish_date,
        previous_status_changed_at: status_changed_at,
    })
}

/// 撤销一次按日期补录多集的操作：仅在作品未软删、所插入记录仍在且联动进度未被后续改动时执行。
pub fn undo_backfill_watch_records(
    sync_conn: &mut Connection,
    input: &UndoBackfillWatchRecordsInput,
) -> Result<bool> {
    if input.inserted_record_ids.is_empty() {
        return Ok(false);
    }

    let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let current_anime: Option<(i64, String)> = tx
        .query_row(
            "SELECT COALESCE(watchedEpisodes, 0), COALESCE(status, '')
             FROM animes
             WHERE id = ?1 AND deletedAt IS NULL AND COALESCE(subjectType, 'anime') IN ('anime','live_action')",
            params![input.anime_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?;
    let Some((cur_watched, cur_status)) = current_anime else {
        return Ok(false);
    };

    for record_id in &input.inserted_record_ids {
        let owner: Option<i64> = tx
            .query_row(
                "SELECT animeId FROM watch_records WHERE id = ?1 AND recordDateEditedAt IS NULL",
                params![record_id],
                |r| r.get(0),
            )
            .optional()?;
        if owner != Some(input.anime_id) {
            return Ok(false);
        }
    }

    if input.progress_updated {
        if cur_watched != input.expected_watched_episodes || cur_status != input.expected_status {
            return Ok(false);
        }
        let now_ms = Utc::now().timestamp_millis();
        tx.execute(
            "UPDATE animes
             SET watchedEpisodes = ?1,
                 status = ?2,
                 watchStartDate = ?3,
                 watchFinishDate = ?4,
                 statusChangedAt = ?5,
                 updatedAt = ?6
             WHERE id = ?7",
            params![
                input.previous_watched_episodes,
                input.previous_status,
                input.previous_watch_start_date,
                input.previous_watch_finish_date,
                input.previous_status_changed_at,
                now_ms,
                input.anime_id,
            ],
        )?;
    }

    for record_id in &input.inserted_record_ids {
        tx.execute("DELETE FROM watch_records WHERE id = ?1", params![record_id])?;
    }

    tx.commit()?;
    Ok(true)
}

/// 删除单条观看记录（不自动倒扣 `animes.watchedEpisodes`，与 Android 端保持一致）。
pub fn delete_confirmed(sync_conn: &mut Connection, expected: &WatchRecordRow) -> Result<bool> {
    let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    if query_single_watch_record(&tx, expected.id)? != *expected {
        return Err(StudioError::InvalidInput("记录已变化，请重新核对后删除".into()));
    }
    let affected = tx.execute("DELETE FROM watch_records WHERE id = ?1", [expected.id])?;
    tx.commit()?;
    Ok(affected == 1)
}

pub fn delete_watch_record(sync_conn: &mut Connection, record_id: i64) -> Result<bool> {
    let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let affected = tx.execute("DELETE FROM watch_records WHERE id = ?1", params![record_id])?;
    tx.commit()?;
    Ok(affected > 0)
}

/// 为动画单集推进写入一条本地观看记录；同日同集已存在记录时防重返回 `Ok(None)`。
pub fn insert_anime_watch_record(
    sync_conn: &Connection,
    anime_id: i64,
    episode: i64,
    total_episodes: i64,
) -> Result<Option<i64>> {
    insert_anime_watch_record_at(sync_conn, anime_id, episode, total_episodes, Local::now())
}

pub(crate) fn insert_anime_watch_record_at(
    sync_conn: &Connection,
    anime_id: i64,
    episode: i64,
    total_episodes: i64,
    recorded_at: chrono::DateTime<Local>,
) -> Result<Option<i64>> {
    if episode <= 0 {
        return Ok(None);
    }
    let anime_exists: Option<i64> = sync_conn
        .query_row(
            "SELECT id FROM animes WHERE id = ?1 AND deletedAt IS NULL AND COALESCE(subjectType, 'anime') IN ('anime','live_action')",
            params![anime_id],
            |r| r.get(0),
        )
        .optional()?;
    if anime_exists.is_none() {
        return Ok(None);
    }

    let today_str = recorded_at.date_naive().format("%Y-%m-%d").to_string();
    let mut stmt = sync_conn.prepare(
        "SELECT recordDate FROM watch_records WHERE animeId = ?1 AND episode = ?2",
    )?;
    let already_recorded_today = stmt
        .query_map(params![anime_id, episode], |r| r.get::<_, Option<String>>(0))?
        .filter_map(|res| res.ok())
        .any(|raw| normalize_watch_record_date(raw.as_deref()).as_deref() == Some(today_str.as_str()));
    drop(stmt);
    if already_recorded_today {
        return Ok(None);
    }

    let ep_status = if total_episodes > 0 && episode >= total_episodes {
        "completed"
    } else {
        "watched"
    };
    let record_date = recorded_at.to_rfc3339_opts(chrono::SecondsFormat::Secs, false);
    let sync_id = Uuid::new_v4().to_string();
    sync_conn.execute(
        "INSERT INTO watch_records (animeId, episode, status, recordDate, recordSyncId)
         VALUES (?1, ?2, ?3, ?4, ?5)",
        params![anime_id, episode, ep_status, record_date, sync_id],
    )?;
    Ok(Some(sync_conn.last_insert_rowid()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::merger::merge_native_snapshots;
    use crate::schema::apply_sync_schema;
    use serde_json::{json, Map, Value};

    fn open_test_db() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        apply_sync_schema(&conn).unwrap();
        conn
    }

    fn insert_anime(
        conn: &Connection,
        id: i64,
        title: &str,
        status: &str,
        watched: i64,
        total: i64,
        subject_type: Option<&str>,
        deleted_at: Option<i64>,
    ) {
        conn.execute(
            "INSERT INTO animes (id, title, status, watchedEpisodes, totalEpisodes, subjectType, deletedAt)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![id, title, status, watched, total, subject_type, deleted_at],
        )
        .unwrap();
    }

    fn today() -> NaiveDate {
        NaiveDate::from_ymd_opt(2026, 12, 1).unwrap()
    }

    #[test]
    fn list_filters_books_and_deleted_and_normalizes_dates() {
        let conn = open_test_db();
        insert_anime(&conn, 1, "可显示番剧", "在看", 2, 12, Some("anime"), None);
        insert_anime(&conn, 2, "已删番剧", "在看", 1, 12, Some("anime"), Some(1000));
        insert_anime(&conn, 3, "轻小说条目", "在看", 1, 12, Some("book"), None);

        conn.execute(
            "INSERT INTO watch_records (id, animeId, episode, status, recordDate)
             VALUES (10, 1, 1, 'watched', '2026-11-28T21:30:00+08:00'),
                    (11, 1, 2, 'watched', '2026-11-30'),
                    (12, 2, 1, 'watched', '2026-11-30'),
                    (13, 3, 1, 'watched', '2026-11-30')",
            [],
        )
        .unwrap();

        let all = list_watch_records(&conn, None).unwrap();
        assert_eq!(all.len(), 2);
        assert_eq!(all[0].id, 11);
        assert_eq!(all[0].normalized_date.as_deref(), Some("2026-11-30"));
        assert_eq!(all[1].id, 10);
        assert_eq!(all[1].normalized_date.as_deref(), Some("2026-11-28"));

        let filtered = list_watch_records(&conn, Some(1)).unwrap();
        assert_eq!(filtered.len(), 2);
        assert!(list_watch_records(&conn, Some(3)).unwrap().is_empty());
    }

    #[test]
    fn change_date_preserves_original_date_enforces_guards_and_merges_cleanly() {
        let mut conn = open_test_db();
        insert_anime(&conn, 1, "葬送的芙莉莲", "在看", 5, 28, Some("anime"), None);
        insert_anime(&conn, 2, "书籍作品", "在看", 1, 10, Some("book"), None);
        insert_anime(&conn, 3, "软删作品", "在看", 1, 10, Some("anime"), Some(999));

        conn.execute(
            "INSERT INTO watch_records (id, animeId, episode, status, recordDate)
             VALUES (1, 1, 5, 'watched', '2026-11-30T20:00:00+08:00'),
                    (2, 1, 5, 'watched', '2026-11-25'),
                    (3, 2, 1, 'watched', '2026-11-20'),
                    (4, 3, 1, 'watched', '2026-11-20')",
            [],
        )
        .unwrap();

        // 未来日期拒绝
        let future_err = change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 1,
                expected_anime_id: 1,
                expected_episode: 5,
                expected_record_date: Some("2026-11-30T20:00:00+08:00".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-12-02".into(),
            },
            today(),
            1000,
        )
        .unwrap_err();
        assert!(future_err.to_string().contains("不能晚于今天"));

        // 同集同日重复拒绝
        let dup_err = change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 1,
                expected_anime_id: 1,
                expected_episode: 5,
                expected_record_date: Some("2026-11-30T20:00:00+08:00".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-11-25".into(),
            },
            today(),
            1000,
        )
        .unwrap_err();
        assert!(dup_err.to_string().contains("已有这一集"));

        // 书籍/软删拦截
        assert!(change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 3,
                expected_anime_id: 2,
                expected_episode: 1,
                expected_record_date: Some("2026-11-20".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-11-19".into(),
            },
            today(),
            1000,
        )
        .is_err());
        assert!(change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 4,
                expected_anime_id: 3,
                expected_episode: 1,
                expected_record_date: Some("2026-11-20".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-11-19".into(),
            },
            today(),
            1000,
        )
        .is_err());

        // 同日幂等 no-op
        let noop = change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 1,
                expected_anime_id: 1,
                expected_episode: 5,
                expected_record_date: Some("2026-11-30T20:00:00+08:00".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-11-30".into(),
            },
            today(),
            1000,
        )
        .unwrap();
        assert_eq!(noop.record_date_edited_at, None);

        // 首次修改日期：记录 originalRecordDate 和 recordDateEditedAt
        let first_edit = change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 1,
                expected_anime_id: 1,
                expected_episode: 5,
                expected_record_date: Some("2026-11-30T20:00:00+08:00".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-11-29".into(),
            },
            today(),
            5000,
        )
        .unwrap();
        assert_eq!(first_edit.record_date.as_deref(), Some("2026-11-29"));
        assert_eq!(
            first_edit.original_record_date.as_deref(),
            Some("2026-11-30T20:00:00+08:00")
        );
        assert_eq!(first_edit.record_date_edited_at, Some(5000));

        // 陈旧快照拒绝
        let stale_err = change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 1,
                expected_anime_id: 1,
                expected_episode: 5,
                expected_record_date: Some("2026-11-30T20:00:00+08:00".into()),
                expected_record_date_edited_at: None,
                new_date: "2026-11-28".into(),
            },
            today(),
            6000,
        )
        .unwrap_err();
        assert!(stale_err.to_string().contains("已变更"));

        // 二次修改（即使系统时间退回）仍保留首次原日期并单调递增 editedAt
        let second_edit = change_watch_record_date_at(
            &mut conn,
            &ChangeWatchRecordDateInput {
                record_id: 1,
                expected_anime_id: 1,
                expected_episode: 5,
                expected_record_date: first_edit.record_date.clone(),
                expected_record_date_edited_at: first_edit.record_date_edited_at,
                new_date: "2026-11-28".into(),
            },
            today(),
            4000,
        )
        .unwrap();
        assert_eq!(second_edit.record_date.as_deref(), Some("2026-11-28"));
        assert_eq!(
            second_edit.original_record_date.as_deref(),
            Some("2026-11-30T20:00:00+08:00")
        );
        assert_eq!(second_edit.record_date_edited_at, Some(5001));

        // 与未改日期的旧快照双向合并：不重复、改后日期胜出
        let desktop_snapshot = json!({
            "animes": [{"id": 1, "title": "葬送的芙莉莲"}],
            "watch_records": [{
                "id": 1,
                "animeId": 1,
                "episode": 5,
                "status": "watched",
                "recordDate": second_edit.record_date,
                "originalRecordDate": second_edit.original_record_date,
                "recordDateEditedAt": second_edit.record_date_edited_at
            }]
        });
        let legacy_snapshot = json!({
            "animes": [{"id": 9, "title": "葬送的芙莉莲"}],
            "watch_records": [{
                "id": 99,
                "animeId": 9,
                "episode": 5,
                "status": "watched",
                "recordDate": "2026-11-30T20:00:00+08:00"
            }]
        });
        let merged = merge_native_snapshots(
            legacy_snapshot.as_object().unwrap(),
            desktop_snapshot.as_object().unwrap(),
            true,
            false,
        ).unwrap();
        let merged_records: &Vec<Value> = merged["watch_records"].as_array().unwrap();
        assert_eq!(merged_records.len(), 1);
        let rec: &Map<String, Value> = merged_records[0].as_object().unwrap();
        assert_eq!(rec["recordDate"], "2026-11-28");
        assert_eq!(rec["recordDateEditedAt"], 5001);
    }

    #[test]
    fn backfill_advances_connected_progress_protects_custom_status_and_supports_undo() {
        let mut conn = open_test_db();
        insert_anime(&conn, 1, "想看测试", "想看", 0, 3, Some("anime"), None);
        insert_anime(&conn, 2, "自定义状态", "二刷", 1, 12, Some("anime"), None);

        // 先在 2026-11-29 存在第 2 集记录，补录 1..=3 应跳过第 2 集并衔接推进到看完
        conn.execute(
            "INSERT INTO watch_records (animeId, episode, status, recordDate)
             VALUES (1, 2, 'watched', '2026-11-29')",
            [],
        )
        .unwrap();

        let res = backfill_watch_records_at(
            &mut conn,
            &BackfillWatchRecordsInput {
                anime_id: 1,
                date: "2026-11-29".into(),
                first_episode: 1,
                last_episode: 3,
            },
            today(),
            9000,
        )
        .unwrap();
        assert_eq!(res.inserted_count, 2);
        assert!(res.progress_updated);
        assert_eq!(res.new_watched_episodes, 3);
        assert_eq!(res.new_status, "看完");

        let (watched, status, start_d, finish_d): (i64, String, Option<String>, Option<String>) = conn
            .query_row(
                "SELECT watchedEpisodes, status, watchStartDate, watchFinishDate FROM animes WHERE id = 1",
                [],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
            )
            .unwrap();
        assert_eq!(watched, 3);
        assert_eq!(status, "看完");
        assert_eq!(start_d.as_deref(), Some("2026-11-29"));
        assert_eq!(finish_d.as_deref(), Some("2026-11-29"));

        let all_for_1 = list_watch_records(&conn, Some(1)).unwrap();
        assert_eq!(all_for_1.len(), 3);
        let inserted_rows: Vec<_> = all_for_1
            .iter()
            .filter(|r| res.inserted_record_ids.contains(&r.id))
            .collect();
        assert!(inserted_rows
            .iter()
            .all(|r| r.record_sync_id.as_deref().is_some_and(|id| !id.is_empty())));

        // 撤销补录应完整还原记录与 animes 字段
        let undone = undo_backfill_watch_records(
            &mut conn,
            &UndoBackfillWatchRecordsInput {
                anime_id: 1,
                inserted_record_ids: res.inserted_record_ids.clone(),
                progress_updated: res.progress_updated,
                previous_watched_episodes: res.previous_watched_episodes,
                expected_watched_episodes: res.new_watched_episodes,
                previous_status: res.previous_status.clone(),
                expected_status: res.new_status.clone(),
                previous_watch_start_date: res.previous_watch_start_date.clone(),
                previous_watch_finish_date: res.previous_watch_finish_date.clone(),
                previous_status_changed_at: res.previous_status_changed_at,
            },
        )
        .unwrap();
        assert!(undone);
        assert_eq!(list_watch_records(&conn, Some(1)).unwrap().len(), 1);
        let (reverted_watched, reverted_status, reverted_start): (i64, String, Option<String>) = conn
            .query_row(
                "SELECT watchedEpisodes, status, watchStartDate FROM animes WHERE id = 1",
                [],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
            )
            .unwrap();
        assert_eq!(reverted_watched, 0);
        assert_eq!(reverted_status, "想看");
        assert_eq!(reverted_start, None);

        // 自定义状态 "二刷" 在补录满集时保持不被覆盖，有断层时仅插入记录不推进进度
        let gap_res = backfill_watch_records_at(
            &mut conn,
            &BackfillWatchRecordsInput {
                anime_id: 2,
                date: "2026-11-28".into(),
                first_episode: 5,
                last_episode: 6,
            },
            today(),
            9100,
        )
        .unwrap();
        assert_eq!(gap_res.inserted_count, 2);
        assert!(!gap_res.progress_updated);
        assert_eq!(gap_res.new_watched_episodes, 1);

        let full_custom = backfill_watch_records_at(
            &mut conn,
            &BackfillWatchRecordsInput {
                anime_id: 2,
                date: "2026-11-30".into(),
                first_episode: 2,
                last_episode: 12,
            },
            today(),
            9200,
        )
        .unwrap();
        assert!(full_custom.progress_updated);
        assert_eq!(full_custom.new_watched_episodes, 12);
        assert_eq!(full_custom.new_status, "二刷");

        // 若外部修改了进度，撤销必须返回 false 且不删记录
        conn.execute("UPDATE animes SET watchedEpisodes = 11 WHERE id = 2", [])
            .unwrap();
        let blocked_undo = undo_backfill_watch_records(
            &mut conn,
            &UndoBackfillWatchRecordsInput {
                anime_id: 2,
                inserted_record_ids: full_custom.inserted_record_ids.clone(),
                progress_updated: full_custom.progress_updated,
                previous_watched_episodes: full_custom.previous_watched_episodes,
                expected_watched_episodes: full_custom.new_watched_episodes,
                previous_status: full_custom.previous_status.clone(),
                expected_status: full_custom.new_status.clone(),
                previous_watch_start_date: full_custom.previous_watch_start_date.clone(),
                previous_watch_finish_date: full_custom.previous_watch_finish_date.clone(),
                previous_status_changed_at: full_custom.previous_status_changed_at,
            },
        )
        .unwrap();
        assert!(!blocked_undo);

        // 单条删除
        let some_id = full_custom.inserted_record_ids[0];
        assert!(delete_watch_record(&mut conn, some_id).unwrap());
        assert!(!delete_watch_record(&mut conn, some_id).unwrap());
    }

    #[test]
    fn insert_anime_watch_record_dedupes_same_day_marks_completed_and_skips_books() {
        use chrono::TimeZone;

        let conn = open_test_db();
        insert_anime(&conn, 1, "电锯人", "在看", 0, 12, Some("anime"), None);
        insert_anime(&conn, 2, "轻小说", "在看", 0, 12, Some("book"), None);

        let day1 = Local.with_ymd_and_hms(2026, 12, 5, 20, 30, 0).unwrap();
        let day2 = Local.with_ymd_and_hms(2026, 12, 6, 10, 0, 0).unwrap();

        // 首次写入第 1 集 -> watched，返回新记录 ID
        let id1 = insert_anime_watch_record_at(&conn, 1, 1, 12, day1).unwrap();
        assert!(id1.is_some());

        // 同日同集防重 -> 返回 None
        let dup = insert_anime_watch_record_at(&conn, 1, 1, 12, day1).unwrap();
        assert_eq!(dup, None);

        // 跨日同集允许再记
        let id1_next_day = insert_anime_watch_record_at(&conn, 1, 1, 12, day2).unwrap();
        assert!(id1_next_day.is_some());

        // 满集写入 -> status = completed
        let id_last = insert_anime_watch_record_at(&conn, 1, 12, 12, day1).unwrap();
        assert!(id_last.is_some());
        let rows = list_watch_records(&conn, Some(1)).unwrap();
        assert_eq!(rows.len(), 3);
        let last_row = rows.iter().find(|r| r.id == id_last.unwrap()).unwrap();
        assert_eq!(last_row.status.as_deref(), Some("completed"));
        assert_eq!(last_row.normalized_date.as_deref(), Some("2026-12-05"));
        assert!(last_row
            .record_sync_id
            .as_deref()
            .is_some_and(|s| !s.is_empty()));

        // 书籍不写入 watch_records
        assert_eq!(insert_anime_watch_record_at(&conn, 2, 1, 12, day1).unwrap(), None);
    }
}
