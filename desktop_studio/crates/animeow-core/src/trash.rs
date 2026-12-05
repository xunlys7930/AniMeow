use crate::{Result, StudioError};
use rusqlite::Connection;
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrashItem {
    pub kind: String,
    pub id: i64,
    pub title: String,
    pub status: String,
    pub progress_text: String,
    pub rating: Option<f64>,
    pub deleted_at: String,
}

pub fn query_trash_items(sync_conn: &Connection) -> Result<Vec<TrashItem>> {
    let mut out = Vec::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, COALESCE(subjectType, 'anime'), status, watchedEpisodes, totalEpisodes, rating, COALESCE(deletedAt, '')
             FROM animes WHERE deletedAt IS NOT NULL AND TRIM(deletedAt) != ''
             ORDER BY deletedAt DESC, id DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let subj: String = r.get(2)?;
            let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                "book".to_string()
            } else {
                "anime".to_string()
            };
            let watched: i64 = r.get(4)?;
            let total: i64 = r.get(5)?;
            let rating = r
                .get::<_, Option<i64>>(6)?
                .filter(|&v| v > 0)
                .map(|v| (v as f64) / 10.0);
            let progress_text = if total > 0 {
                format!("{watched} / {total}")
            } else {
                format!("{watched}")
            };
            Ok(TrashItem {
                kind,
                id: r.get(0)?,
                title: r.get(1)?,
                status: r.get(3)?,
                progress_text,
                rating,
                deleted_at: r.get(7)?,
            })
        })?;
        for row in rows {
            out.push(row?);
        }
    }
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, status, playMinutes, rating, COALESCE(deletedAt, '')
             FROM games WHERE deletedAt IS NOT NULL AND TRIM(deletedAt) != ''
             ORDER BY deletedAt DESC, id DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let mins: i64 = r.get(3)?;
            let rating = r
                .get::<_, Option<i64>>(4)?
                .filter(|&v| v > 0)
                .map(|v| (v as f64) / 10.0);
            let progress_text = if mins >= 60 {
                format!("{}h {}m", mins / 60, mins % 60)
            } else {
                format!("{mins}m")
            };
            Ok(TrashItem {
                kind: "game".into(),
                id: r.get(0)?,
                title: r.get(1)?,
                status: r.get(2)?,
                progress_text,
                rating,
                deleted_at: r.get(5)?,
            })
        })?;
        for row in rows {
            out.push(row?);
        }
    }
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, status, listenedSeconds, rating, COALESCE(deletedAt, '')
             FROM audio_works WHERE deletedAt IS NOT NULL AND TRIM(deletedAt) != ''
             ORDER BY deletedAt DESC, id DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let secs: i64 = r.get(3)?;
            let rating = r
                .get::<_, Option<i64>>(4)?
                .filter(|&v| v > 0)
                .map(|v| (v as f64) / 10.0);
            let mins = secs / 60;
            Ok(TrashItem {
                kind: "audio".into(),
                id: r.get(0)?,
                title: r.get(1)?,
                status: r.get(2)?,
                progress_text: format!("已听 {mins}m"),
                rating,
                deleted_at: r.get(5)?,
            })
        })?;
        for row in rows {
            out.push(row?);
        }
    }
    out.sort_by(|a, b| b.deleted_at.cmp(&a.deleted_at));
    Ok(out)
}

fn trash_table(kind: &str) -> Result<&'static str> {
    match kind {
        "anime" | "book" | "manga" | "novel" => Ok("animes"),
        "game" => Ok("games"),
        "audio" => Ok("audio_works"),
        other => Err(StudioError::InvalidInput(format!("不支持的藏品载体：{other}"))),
    }
}

pub fn restore_trash_items(sync_conn: &mut Connection, items: &[(String, i64)]) -> Result<usize> {
    let tx = sync_conn.transaction()?;
    let mut restored = 0usize;
    for (kind, id) in items {
        let table = trash_table(kind)?;
        restored += tx.execute(
            &format!("UPDATE {table} SET deletedAt = NULL WHERE id = ?1 AND deletedAt IS NOT NULL AND TRIM(deletedAt) != ''"),
            [id],
        )?;
    }
    tx.commit()?;
    Ok(restored)
}

pub fn purge_trash_items(sync_conn: &mut Connection, items: &[(String, i64)]) -> Result<usize> {
    let tx = sync_conn.transaction()?;
    let mut purged = 0usize;
    if items.is_empty() {
        for table in ["animes", "games", "audio_works"] {
            purged += tx.execute(&format!("DELETE FROM {table} WHERE deletedAt IS NOT NULL AND TRIM(deletedAt) != ''"), [])?;
        }
    } else {
        for (kind, id) in items {
            let table = trash_table(kind)?;
            purged += tx.execute(
                &format!("DELETE FROM {table} WHERE id = ?1 AND deletedAt IS NOT NULL AND TRIM(deletedAt) != ''"),
                [id],
            )?;
        }
    }
    tx.commit()?;
    Ok(purged)
}
