use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use std::cmp::Reverse;
use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TagManageItem {
    pub id: i64,
    pub name: String,
    pub blocked: bool,
    pub usage_count: i64,
    pub color: Option<i64>,
    pub sort_order: Option<i64>,
}

fn csv_tag_names(raw: &str) -> impl Iterator<Item = &str> {
    raw.split([',', '，', ';'])
        .map(str::trim)
        .filter(|name| !name.is_empty())
}

fn active_csv_tag_counts(conn: &Connection, name: Option<&str>) -> Result<HashMap<String, i64>> {
    let mut stmt = conn.prepare(
        "SELECT tags FROM games
         WHERE deletedAt IS NULL AND tags != ''
           AND (?1 IS NULL OR instr(lower(tags), lower(?1)) > 0)
         UNION ALL
         SELECT tags FROM audio_works
         WHERE deletedAt IS NULL AND tags != ''
           AND (?1 IS NULL OR instr(lower(tags), lower(?1)) > 0)",
    )?;
    let rows = stmt.query_map([name], |row| row.get::<_, String>(0))?;
    let mut counts = HashMap::new();
    for raw in rows {
        let raw = raw?;
        let names: HashSet<_> = csv_tag_names(&raw).map(str::to_ascii_lowercase).collect();
        for name in names {
            *counts.entry(name).or_insert(0) += 1;
        }
    }
    Ok(counts)
}

fn tags_with_usage(sync_conn: &Connection, tag_id: Option<i64>) -> Result<Vec<TagManageItem>> {
    let filter = if tag_id.is_some() {
        "WHERE t.id = ?1"
    } else {
        "WHERE ?1 IS NULL"
    };
    let mut stmt = sync_conn.prepare(&format!(
        "SELECT t.id, t.name, COALESCE(t.blocked, 0),
                COUNT(CASE WHEN a.id IS NOT NULL AND a.deletedAt IS NULL THEN 1 END),
                t.color, t.sortOrder
         FROM tags t
         LEFT JOIN anime_tags at ON at.tagId = t.id
         LEFT JOIN animes a ON a.id = at.animeId
         {filter}
         GROUP BY t.id, t.name, t.blocked, t.color, t.sortOrder
         ORDER BY t.name COLLATE NOCASE ASC",
    ))?;
    let mut tags = stmt
        .query_map([tag_id], |row| {
            Ok(TagManageItem {
                id: row.get(0)?,
                name: row.get(1)?,
                blocked: row.get::<_, i64>(2)? != 0,
                usage_count: row.get(3)?,
                color: row.get::<_, Option<i64>>(4)?.map(crate::taxonomy::normalize_argb_color),
                sort_order: row.get(5)?,
            })
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    if tags.is_empty() {
        return Ok(tags);
    }
    let selected_name = tag_id.map(|_| tags[0].name.as_str());
    let csv_counts = active_csv_tag_counts(sync_conn, selected_name)?;
    for tag in &mut tags {
        tag.usage_count += csv_counts.get(&tag.name.to_ascii_lowercase()).copied().unwrap_or(0);
    }
    Ok(tags)
}

pub fn list_tags_manage(sync_conn: &Connection) -> Result<Vec<TagManageItem>> {
    let mut tags = tags_with_usage(sync_conn, None)?;
    tags.sort_by_key(|tag| (tag.sort_order.is_none(), tag.sort_order, Reverse(tag.usage_count)));
    Ok(tags)
}

fn rewrite_csv_tags_in_table(
    tx: &Connection,
    table: &str,
    old_name: &str,
    new_name: Option<&str>,
) -> Result<()> {
    let mut rows_to_update: Vec<(i64, String)> = Vec::new();
    {
        let mut stmt = tx.prepare(&format!("SELECT id, tags FROM {table} WHERE tags != ''"))?;
        let rows = stmt.query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))?;
        for r in rows {
            let (id, raw) = r?;
            let mut changed = false;
            let mut seen = HashSet::new();
            let mut next = Vec::new();
            for p in csv_tag_names(&raw) {
                if p.eq_ignore_ascii_case(old_name) {
                    changed = true;
                    if let Some(rep) = new_name {
                        let key = rep.to_lowercase();
                        if seen.insert(key) {
                            next.push(rep.to_string());
                        }
                    }
                } else {
                    let key = p.to_lowercase();
                    if seen.insert(key) {
                        next.push(p.to_string());
                    }
                }
            }
            if changed {
                rows_to_update.push((id, next.join(", ")));
            }
        }
    }
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    for (id, joined) in rows_to_update {
        tx.execute(
            &format!("UPDATE {table} SET tags = ?1, updatedAt = ?2 WHERE id = ?3"),
            params![joined, now, id],
        )?;
    }
    Ok(())
}

pub fn rename_tag(sync_conn: &mut Connection, tag_id: i64, new_name: &str) -> Result<()> {
    let clean = new_name.trim().trim_start_matches('#').trim();
    if clean.is_empty() {
        return Err(StudioError::InvalidInput("标签名称不能为空".into()));
    }
    let existing_other: Option<i64> = sync_conn
        .query_row(
            "SELECT id FROM tags WHERE name = ?1 AND id != ?2 LIMIT 1",
            params![clean, tag_id],
            |r| r.get(0),
        )
        .optional()?;
    if let Some(target_id) = existing_other {
        return merge_tags(sync_conn, tag_id, target_id).map(|_| ());
    }
    let old_name: Option<String> = sync_conn
        .query_row("SELECT name FROM tags WHERE id = ?1", params![tag_id], |r| r.get(0))
        .optional()?;
    let tx = sync_conn.savepoint()?;
    tx.execute("UPDATE tags SET name = ?1 WHERE id = ?2", params![clean, tag_id])?;
    if let Some(old) = old_name {
        rewrite_csv_tags_in_table(&tx, "games", &old, Some(clean))?;
        rewrite_csv_tags_in_table(&tx, "audio_works", &old, Some(clean))?;
    }
    tx.commit()?;
    Ok(())
}

pub fn merge_tags(
    sync_conn: &mut Connection,
    source_tag_id: i64,
    target_tag_id: i64,
) -> Result<usize> {
    if source_tag_id == target_tag_id {
        return Ok(0);
    }
    let old_name: Option<String> = sync_conn
        .query_row("SELECT name FROM tags WHERE id = ?1", params![source_tag_id], |r| r.get(0))
        .optional()?;
    let new_name: String = sync_conn.query_row(
        "SELECT name FROM tags WHERE id = ?1",
        params![target_tag_id],
        |r| r.get(0),
    )?;
    let tx = sync_conn.savepoint()?;
    let moved = tx.execute(
        "INSERT OR IGNORE INTO anime_tags (animeId, tagId)
         SELECT animeId, ?1 FROM anime_tags WHERE tagId = ?2",
        params![target_tag_id, source_tag_id],
    )?;
    tx.execute("DELETE FROM anime_tags WHERE tagId = ?1", params![source_tag_id])?;
    tx.execute("DELETE FROM tags WHERE id = ?1", params![source_tag_id])?;
    if let Some(old) = old_name {
        rewrite_csv_tags_in_table(&tx, "games", &old, Some(&new_name))?;
        rewrite_csv_tags_in_table(&tx, "audio_works", &old, Some(&new_name))?;
    }
    tx.commit()?;
    Ok(moved)
}

pub fn delete_tag(sync_conn: &mut Connection, tag_id: i64) -> Result<()> {
    let old_name: Option<String> = sync_conn
        .query_row("SELECT name FROM tags WHERE id = ?1", params![tag_id], |r| r.get(0))
        .optional()?;
    let tx = sync_conn.transaction()?;
    tx.execute("DELETE FROM anime_tags WHERE tagId = ?1", params![tag_id])?;
    tx.execute("DELETE FROM tags WHERE id = ?1", params![tag_id])?;
    if let Some(old) = old_name {
        rewrite_csv_tags_in_table(&tx, "games", &old, None)?;
        rewrite_csv_tags_in_table(&tx, "audio_works", &old, None)?;
    }
    tx.commit()?;
    Ok(())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PurgedTagSnapshot {
    pub id: i64,
    pub name: String,
    pub color: Option<i64>,
    pub blocked: bool,
    pub sort_order: Option<i64>,
    pub deleted_anime_links: Vec<i64>,
}

fn load_tag_snapshot_for_purge(sync_conn: &Connection, tag_id: i64) -> Result<Option<PurgedTagSnapshot>> {
    let row: Option<(i64, String, Option<i64>, i64, Option<i64>)> = sync_conn
        .query_row(
            "SELECT id, name, color, COALESCE(blocked, 0), sortOrder FROM tags WHERE id = ?1",
            params![tag_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
        )
        .optional()?;
    let Some((id, name, color, blocked_int, sort_order)) = row else {
        return Ok(None);
    };
    let mut stmt = sync_conn.prepare("SELECT animeId FROM anime_tags WHERE tagId = ?1")?;
    let links = stmt
        .query_map(params![tag_id], |r| r.get::<_, i64>(0))?
        .collect::<std::result::Result<Vec<_>, _>>()?;
    Ok(Some(PurgedTagSnapshot {
        id,
        name,
        color,
        blocked: blocked_int != 0,
        sort_order,
        deleted_anime_links: links,
    }))
}

fn delete_tag_with_snapshot(sync_conn: &Connection, tag_id: i64) -> Result<Option<PurgedTagSnapshot>> {
    let Some(snap) = load_tag_snapshot_for_purge(sync_conn, tag_id)? else {
        return Ok(None);
    };
    sync_conn.execute("DELETE FROM anime_tags WHERE tagId = ?1", params![tag_id])?;
    sync_conn.execute("DELETE FROM tags WHERE id = ?1", params![tag_id])?;
    Ok(Some(snap))
}

pub fn purge_unused_tag_by_id(sync_conn: &Connection, tag_id: i64) -> Result<Option<PurgedTagSnapshot>> {
    let Some(tag) = tags_with_usage(sync_conn, Some(tag_id))?.pop() else {
        return Ok(None);
    };
    let active_refs = tag.usage_count;
    if active_refs > 0 {
        return Err(StudioError::InvalidInput(format!(
            "标签（#{tag_id}）当前仍被 {active_refs} 部作品使用，无法按 0 使用标签清理。"
        )));
    }
    delete_tag_with_snapshot(sync_conn, tag_id)
}

pub fn purge_unused_tags_with_snapshot(sync_conn: &Connection) -> Result<Vec<PurgedTagSnapshot>> {
    let mut ids: Vec<_> = list_tags_manage(sync_conn)?
        .into_iter()
        .filter(|tag| tag.usage_count == 0)
        .map(|tag| tag.id)
        .collect();
    ids.sort_unstable();
    let mut snapshots = Vec::new();
    for tag_id in ids {
        if let Some(snap) = delete_tag_with_snapshot(sync_conn, tag_id)? {
            snapshots.push(snap);
        }
    }
    Ok(snapshots)
}

pub fn restore_purged_tag(sync_conn: &Connection, snap: &PurgedTagSnapshot) -> Result<()> {
    let existing_by_name: Option<i64> = sync_conn
        .query_row("SELECT id FROM tags WHERE name = ?1", params![snap.name], |r| r.get(0))
        .optional()?;
    let restored_id = if let Some(eid) = existing_by_name {
        eid
    } else {
        let existing_by_id: Option<String> = sync_conn
            .query_row("SELECT name FROM tags WHERE id = ?1", params![snap.id], |r| r.get(0))
            .optional()?;
        if existing_by_id.is_none() {
            sync_conn.execute(
                "INSERT INTO tags (id, name, color, blocked, sortOrder) VALUES (?1, ?2, ?3, ?4, ?5)",
                params![
                    snap.id,
                    snap.name,
                    snap.color,
                    if snap.blocked { 1 } else { 0 },
                    snap.sort_order,
                ],
            )?;
            snap.id
        } else {
            sync_conn.execute(
                "INSERT INTO tags (name, color, blocked, sortOrder) VALUES (?1, ?2, ?3, ?4)",
                params![
                    snap.name,
                    snap.color,
                    if snap.blocked { 1 } else { 0 },
                    snap.sort_order,
                ],
            )?;
            sync_conn.last_insert_rowid()
        }
    };
    for anime_id in &snap.deleted_anime_links {
        let exists: i64 = sync_conn
            .query_row("SELECT COUNT(1) FROM animes WHERE id = ?1", params![anime_id], |r| r.get(0))
            .unwrap_or(0);
        if exists > 0 {
            sync_conn.execute(
                "INSERT OR IGNORE INTO anime_tags (animeId, tagId) VALUES (?1, ?2)",
                params![anime_id, restored_id],
            )?;
        }
    }
    Ok(())
}

pub fn purge_unused_tags(sync_conn: &mut Connection) -> Result<usize> {
    let tx = sync_conn.savepoint()?;
    let deleted = purge_unused_tags_with_snapshot(&tx)?;
    tx.commit()?;
    Ok(deleted.len())
}

pub fn toggle_tag_blocked(sync_conn: &Connection, tag_id: i64, blocked: bool) -> Result<()> {
    sync_conn.execute(
        "UPDATE tags SET blocked = ?1 WHERE id = ?2",
        params![if blocked { 1 } else { 0 }, tag_id],
    )?;
    Ok(())
}
