use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};

/// 将多部不同载体的藏品归入同一跨媒体企划系列（同步维护 `series` 与 `series.linkedMediaJson`）
pub fn batch_assign_series(
    sync_conn: &mut Connection,
    targets: &[(String, i64)],
    series_name: &str,
    series_role: Option<&str>,
) -> Result<usize> {
    let entries: Vec<(String, i64, Option<String>)> = targets
        .iter()
        .map(|(k, id)| (k.clone(), *id, None))
        .collect();
    let (_series_id, affected) =
        batch_assign_series_with_roles(sync_conn, &entries, series_name, series_role)?;
    Ok(affected)
}

/// 将多部不同载体的藏品归入同一跨媒体企划系列，支持为每个成员单独指定定位，并返回创建或命中的 `series_id`。
pub fn batch_assign_series_with_roles(
    sync_conn: &mut Connection,
    targets: &[(String, i64, Option<String>)],
    series_name: &str,
    default_role: Option<&str>,
) -> Result<(i64, usize)> {
    let clean_name = series_name.trim();
    if clean_name.is_empty() {
        return Err(StudioError::InvalidInput("系列企划名称不能为空".into()));
    }
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    let tx = sync_conn.savepoint()?;

    let series_id: i64 = match tx
        .query_row(
            "SELECT id FROM series WHERE name = ?1 LIMIT 1",
            params![clean_name],
            |r| r.get(0),
        )
        .optional()?
    {
        Some(id) => id,
        None => {
            tx.execute(
                "INSERT INTO series (name, createdAt, linkedMediaJson) VALUES (?1, ?2, '[]')",
                params![clean_name, now],
            )?;
            tx.last_insert_rowid()
        }
    };

    let existing_linked_raw: Option<String> = tx
        .query_row(
            "SELECT linkedMediaJson FROM series WHERE id = ?1",
            params![series_id],
            |r| r.get(0),
        )
        .optional()?
        .flatten();
    let mut linked_arr: Vec<Value> = existing_linked_raw
        .as_deref()
        .and_then(|s| serde_json::from_str(s).ok())
        .unwrap_or_default();

    let default_role_opt = default_role.map(str::trim).filter(|s| !s.is_empty());

    let mut affected = 0usize;
    let updated_ms = Utc::now().timestamp_millis();
    let mut touched_old_series_ids: HashSet<i64> = HashSet::new();
    for (kind, id, item_role) in targets {
        let effective_role = item_role
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .or(default_role_opt);
        let role_for_linked = effective_role.unwrap_or("关联作");
        match kind.as_str() {
            "anime" | "book" | "live_action" => {
                if let Ok(Some(old_sid)) = tx
                    .query_row(
                        "SELECT seriesId FROM animes WHERE id = ?1",
                        params![id],
                        |r| r.get::<_, Option<i64>>(0),
                    )
                    .optional()
                    .map(|opt| opt.flatten())
                {
                    if old_sid != series_id {
                        touched_old_series_ids.insert(old_sid);
                    }
                }
                affected += tx.execute(
                    "UPDATE animes SET seriesId = ?1, seriesRole = COALESCE(?2, seriesRole), updatedAt = ?3 WHERE id = ?4",
                    params![series_id, effective_role, updated_ms, id],
                )?;
            }
            "game" => {
                if let Some(sync_id) = tx
                    .query_row("SELECT syncId FROM games WHERE id = ?1", params![id], |r| {
                        r.get::<_, String>(0)
                    })
                    .optional()?
                {
                    remove_linked_media_from_other_series(&tx, series_id, "GAME", &sync_id, &mut touched_old_series_ids)?;
                    upsert_linked_media(&mut linked_arr, "GAME", &sync_id, role_for_linked);
                    affected += 1;
                }
            }
            "audio" => {
                if let Some(sync_id) = tx
                    .query_row(
                        "SELECT syncId FROM audio_works WHERE id = ?1",
                        params![id],
                        |r| r.get::<_, String>(0),
                    )
                    .optional()?
                {
                    remove_linked_media_from_other_series(&tx, series_id, "AUDIO", &sync_id, &mut touched_old_series_ids)?;
                    upsert_linked_media(&mut linked_arr, "AUDIO", &sync_id, role_for_linked);
                    affected += 1;
                }
            }
            _ => {}
        }
    }

    tx.execute(
        "UPDATE series SET linkedMediaJson = ?1 WHERE id = ?2",
        params![serde_json::to_string(&linked_arr)?, series_id],
    )?;

    // 自动清理被全部迁空的历史拆分系列，避免左侧系列列表残留 0 项空壳
    for old_sid in touched_old_series_ids {
        cleanup_series_if_empty(&tx, old_sid)?;
    }
    tx.commit()?;
    Ok((series_id, affected))
}

fn remove_linked_media_from_other_series(
    tx: &Connection,
    keep_series_id: i64,
    kind_upper: &str,
    work_sync_id: &str,
    touched: &mut HashSet<i64>,
) -> Result<()> {
    let mut updates: Vec<(i64, String)> = Vec::new();
    {
        let mut stmt = tx.prepare(
            "SELECT id, COALESCE(linkedMediaJson, '[]') FROM series WHERE id != ?1",
        )?;
        let rows = stmt.query_map(params![keep_series_id], |r| {
            Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
        })?;
        for row in rows {
            let (sid, raw) = row?;
            if let Ok(mut arr) = serde_json::from_str::<Vec<Value>>(&raw) {
                let before = arr.len();
                arr.retain(|e| {
                    !(e.get("kind").and_then(Value::as_str) == Some(kind_upper)
                        && e.get("workSyncId").and_then(Value::as_str) == Some(work_sync_id))
                });
                if arr.len() != before {
                    updates.push((sid, serde_json::to_string(&arr)?));
                }
            }
        }
    }
    for (sid, next_json) in updates {
        tx.execute(
            "UPDATE series SET linkedMediaJson = ?1 WHERE id = ?2",
            params![next_json, sid],
        )?;
        touched.insert(sid);
    }
    Ok(())
}

fn cleanup_series_if_empty(tx: &Connection, sid: i64) -> Result<()> {
    let active_animes: i64 = tx.query_row(
        "SELECT COUNT(*) FROM animes WHERE seriesId = ?1 AND deletedAt IS NULL",
        params![sid],
        |r| r.get(0),
    )?;
    if active_animes > 0 {
        return Ok(());
    }
    let linked_raw: Option<String> = tx
        .query_row(
            "SELECT linkedMediaJson FROM series WHERE id = ?1",
            params![sid],
            |r| r.get(0),
        )
        .optional()?
        .flatten();
    let linked_cnt = linked_raw
        .as_deref()
        .and_then(|s| serde_json::from_str::<Vec<Value>>(s).ok())
        .map(|v| v.len())
        .unwrap_or(0);
    if linked_cnt == 0 {
        tx.execute("DELETE FROM series WHERE id = ?1", params![sid])?;
    }
    Ok(())
}

fn upsert_linked_media(arr: &mut Vec<Value>, kind_upper: &str, work_sync_id: &str, role: &str) {
    for entry in arr.iter_mut() {
        if entry.get("kind").and_then(Value::as_str) == Some(kind_upper)
            && entry.get("workSyncId").and_then(Value::as_str) == Some(work_sync_id)
        {
            entry["role"] = Value::String(role.to_string());
            return;
        }
    }
    arr.push(json!({
        "kind": kind_upper,
        "workSyncId": work_sync_id,
        "role": role
    }));
}

// ============================================================================
// 系列企划管理（重命名 / 合并 / 解散 / 成员角色关系维护）
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SeriesManageMember {
    pub kind: String,
    pub id: i64,
    pub title: String,
    pub status: String,
    pub series_role: Option<String>,
    pub cover_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SeriesManageItem {
    pub id: i64,
    pub name: String,
    pub description: Option<String>,
    pub member_count: usize,
    pub members: Vec<SeriesManageMember>,
}

pub fn list_series_manage(sync_conn: &Connection) -> Result<Vec<SeriesManageItem>> {
    let mut game_by_sync: HashMap<String, (i64, String, String, String)> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, syncId, title, status, COALESCE(coverUrl, '') FROM games WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, String>(4)?,
            ))
        })?;
        for r in rows {
            let (id, sid, title, status, cover) = r?;
            game_by_sync.insert(sid, (id, title, status, cover));
        }
    }
    let mut audio_by_sync: HashMap<String, (i64, String, String, String)> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, syncId, title, status, COALESCE(coverUrl, '') FROM audio_works WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, String>(4)?,
            ))
        })?;
        for r in rows {
            let (id, sid, title, status, cover) = r?;
            audio_by_sync.insert(sid, (id, title, status, cover));
        }
    }

    let mut members_by_series: HashMap<i64, Vec<SeriesManageMember>> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, COALESCE(subjectType, 'anime'), title, status, seriesId, seriesRole, COALESCE(coverUrl, '')
             FROM animes
             WHERE deletedAt IS NULL AND seriesId IS NOT NULL
             ORDER BY COALESCE(airDate, ''), id ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, i64>(4)?,
                r.get::<_, Option<String>>(5)?,
                r.get::<_, String>(6)?,
            ))
        })?;
        for r in rows {
            let (id, subj, title, status, sid, role, cover) = r?;
            let kind = if matches!(subj.to_ascii_lowercase().as_str(), "book" | "manga" | "novel") {
                "book".to_string()
            } else {
                "anime".to_string()
            };
            members_by_series.entry(sid).or_default().push(SeriesManageMember {
                kind,
                id,
                title,
                status,
                series_role: role.filter(|s| !s.trim().is_empty()),
                cover_url: cover,
            });
        }
    }

    let mut out: Vec<SeriesManageItem> = Vec::new();
    let mut stmt = sync_conn.prepare(
        "SELECT id, name, description, COALESCE(linkedMediaJson, '[]') FROM series ORDER BY name COLLATE NOCASE ASC",
    )?;
    let rows = stmt.query_map([], |r| {
        Ok((
            r.get::<_, i64>(0)?,
            r.get::<_, String>(1)?,
            r.get::<_, Option<String>>(2)?,
            r.get::<_, String>(3)?,
        ))
    })?;
    for r in rows {
        let (sid, name, desc, linked_json) = r?;
        let mut members = members_by_series.remove(&sid).unwrap_or_default();
        if let Ok(arr) = serde_json::from_str::<Vec<Value>>(&linked_json) {
            for entry in arr {
                let kind_up = entry.get("kind").and_then(Value::as_str).unwrap_or("");
                let wsid = entry.get("workSyncId").and_then(Value::as_str).unwrap_or("");
                let role = entry
                    .get("role")
                    .and_then(Value::as_str)
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty());
                if kind_up.eq_ignore_ascii_case("GAME") {
                    if let Some((gid, title, status, cover)) = game_by_sync.get(wsid) {
                        members.push(SeriesManageMember {
                            kind: "game".into(),
                            id: *gid,
                            title: title.clone(),
                            status: status.clone(),
                            series_role: role,
                            cover_url: cover.clone(),
                        });
                    }
                } else if kind_up.eq_ignore_ascii_case("AUDIO") {
                    if let Some((aid, title, status, cover)) = audio_by_sync.get(wsid) {
                        members.push(SeriesManageMember {
                            kind: "audio".into(),
                            id: *aid,
                            title: title.clone(),
                            status: status.clone(),
                            series_role: role,
                            cover_url: cover.clone(),
                        });
                    }
                }
            }
        }
        let member_count = members.len();
        out.push(SeriesManageItem {
            id: sid,
            name,
            description: desc.filter(|s| !s.trim().is_empty()),
            member_count,
            members,
        });
    }
    out.sort_by(|a, b| b.member_count.cmp(&a.member_count).then_with(|| a.name.cmp(&b.name)));
    Ok(out)
}

pub fn rename_series(sync_conn: &mut Connection, series_id: i64, new_name: &str) -> Result<()> {
    let clean = new_name.trim();
    if clean.is_empty() {
        return Err(StudioError::InvalidInput("系列名称不能为空".into()));
    }
    let existing_other: Option<i64> = sync_conn
        .query_row(
            "SELECT id FROM series WHERE name = ?1 AND id != ?2 LIMIT 1",
            params![clean, series_id],
            |r| r.get(0),
        )
        .optional()?;
    if let Some(target_id) = existing_other {
        return merge_series(sync_conn, series_id, target_id).map(|_| ());
    }
    sync_conn.execute(
        "UPDATE series SET name = ?1 WHERE id = ?2",
        params![clean, series_id],
    )?;
    Ok(())
}

pub fn merge_series(
    sync_conn: &mut Connection,
    source_series_id: i64,
    target_series_id: i64,
) -> Result<usize> {
    if source_series_id == target_series_id {
        return Ok(0);
    }
    let tx = sync_conn.savepoint()?;
    let dst_linked: Option<String> = tx
        .query_row(
            "SELECT linkedMediaJson FROM series WHERE id = ?1",
            params![target_series_id],
            |r| r.get(0),
        )
        .optional()?
        .ok_or_else(|| StudioError::InvalidInput("目标系列已不存在".into()))?;
    let updated_ms = Utc::now().timestamp_millis();
    let moved_animes = tx.execute(
        "UPDATE animes SET seriesId = ?1, updatedAt = ?2 WHERE seriesId = ?3",
        params![target_series_id, updated_ms, source_series_id],
    )?;

    let src_linked: Option<String> = tx
        .query_row(
            "SELECT linkedMediaJson FROM series WHERE id = ?1",
            params![source_series_id],
            |r| r.get(0),
        )
        .optional()?
        .flatten();

    let mut dst_arr: Vec<Value> = dst_linked
        .as_deref()
        .and_then(|s| serde_json::from_str(s).ok())
        .unwrap_or_default();
    let src_arr: Vec<Value> = src_linked
        .as_deref()
        .and_then(|s| serde_json::from_str(s).ok())
        .unwrap_or_default();
    let mut moved_linked = 0usize;
    for entry in src_arr {
        if let (Some(k), Some(wsid)) = (
            entry.get("kind").and_then(Value::as_str),
            entry.get("workSyncId").and_then(Value::as_str),
        ) {
            let role = entry
                .get("role")
                .and_then(Value::as_str)
                .unwrap_or("关联作");
            upsert_linked_media(&mut dst_arr, k, wsid, role);
            moved_linked += 1;
        }
    }
    tx.execute(
        "UPDATE series SET linkedMediaJson = ?1 WHERE id = ?2",
        params![serde_json::to_string(&dst_arr)?, target_series_id],
    )?;
    tx.execute("DELETE FROM series WHERE id = ?1", params![source_series_id])?;
    tx.commit()?;
    Ok(moved_animes + moved_linked)
}

pub fn delete_series(sync_conn: &mut Connection, series_id: i64) -> Result<()> {
    let tx = sync_conn.savepoint()?;
    let updated_ms = Utc::now().timestamp_millis();
    tx.execute(
        "UPDATE animes SET seriesId = NULL, seriesRole = NULL, updatedAt = ?1 WHERE seriesId = ?2",
        params![updated_ms, series_id],
    )?;
    tx.execute("DELETE FROM series WHERE id = ?1", params![series_id])?;
    tx.commit()?;
    Ok(())
}

pub fn remove_member_from_series(
    sync_conn: &mut Connection,
    series_id: i64,
    kind: &str,
    work_id: i64,
) -> Result<()> {
    let tx = sync_conn.savepoint()?;
    let updated_ms = Utc::now().timestamp_millis();
    match kind {
        "anime" | "book" | "live_action" => {
            tx.execute(
                "UPDATE animes SET seriesId = NULL, seriesRole = NULL, updatedAt = ?1 WHERE id = ?2 AND seriesId = ?3",
                params![updated_ms, work_id, series_id],
            )?;
        }
        "game" | "audio" => {
            let table = if kind == "game" { "games" } else { "audio_works" };
            let kind_upper = if kind == "game" { "GAME" } else { "AUDIO" };
            if let Some(sync_id) = tx
                .query_row(
                    &format!("SELECT syncId FROM {table} WHERE id = ?1"),
                    params![work_id],
                    |r| r.get::<_, String>(0),
                )
                .optional()?
            {
                let raw: Option<String> = tx
                    .query_row(
                        "SELECT linkedMediaJson FROM series WHERE id = ?1",
                        params![series_id],
                        |r| r.get(0),
                    )
                    .optional()?
                    .flatten();
                let mut arr: Vec<Value> = raw
                    .as_deref()
                    .and_then(|s| serde_json::from_str(s).ok())
                    .unwrap_or_default();
                arr.retain(|e| {
                    !(e.get("kind").and_then(Value::as_str) == Some(kind_upper)
                        && e.get("workSyncId").and_then(Value::as_str) == Some(sync_id.as_str()))
                });
                tx.execute(
                    "UPDATE series SET linkedMediaJson = ?1 WHERE id = ?2",
                    params![serde_json::to_string(&arr)?, series_id],
                )?;
            }
        }
        _ => {}
    }
    tx.commit()?;
    Ok(())
}

pub fn update_series_member_role(
    sync_conn: &mut Connection,
    series_id: i64,
    kind: &str,
    work_id: i64,
    role: &str,
) -> Result<()> {
    let clean_role = role.trim();
    let role_opt = (!clean_role.is_empty()).then_some(clean_role);
    let tx = sync_conn.savepoint()?;
    let updated_ms = Utc::now().timestamp_millis();
    match kind {
        "anime" | "book" | "live_action" => {
            tx.execute(
                "UPDATE animes SET seriesRole = ?1, updatedAt = ?2 WHERE id = ?3 AND seriesId = ?4",
                params![role_opt, updated_ms, work_id, series_id],
            )?;
        }
        "game" | "audio" => {
            let table = if kind == "game" { "games" } else { "audio_works" };
            let kind_upper = if kind == "game" { "GAME" } else { "AUDIO" };
            if let Some(sync_id) = tx
                .query_row(
                    &format!("SELECT syncId FROM {table} WHERE id = ?1"),
                    params![work_id],
                    |r| r.get::<_, String>(0),
                )
                .optional()?
            {
                let raw: Option<String> = tx
                    .query_row(
                        "SELECT linkedMediaJson FROM series WHERE id = ?1",
                        params![series_id],
                        |r| r.get(0),
                    )
                    .optional()?
                    .flatten();
                let mut arr: Vec<Value> = raw
                    .as_deref()
                    .and_then(|s| serde_json::from_str(s).ok())
                    .unwrap_or_default();
                upsert_linked_media(&mut arr, kind_upper, &sync_id, role_opt.unwrap_or("关联作"));
                tx.execute(
                    "UPDATE series SET linkedMediaJson = ?1 WHERE id = ?2",
                    params![serde_json::to_string(&arr)?, series_id],
                )?;
            }
        }
        _ => {}
    }
    tx.commit()?;
    Ok(())
}
