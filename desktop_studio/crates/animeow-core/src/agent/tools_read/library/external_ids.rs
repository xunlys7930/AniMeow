use super::super::is_blank_or_null_field;
use crate::merger::normalize_subject_type;
use rusqlite::Connection;
use std::collections::HashSet;

pub(super) fn collect_works_with_external_id(sync_conn: &Connection) -> HashSet<(String, i64)> {
    let mut set = HashSet::new();
    if let Ok(mut stmt) = sync_conn.prepare(
        "SELECT id, COALESCE(subjectType, 'anime'), externalId
         FROM animes
         WHERE deletedAt IS NULL",
    ) {
        if let Ok(rows) = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, Option<String>>(2)?,
            ))
        }) {
            for row in rows.flatten() {
                if let Some(ext) = row.2 {
                    if !is_blank_or_null_field(&ext) {
                        set.insert((normalize_subject_type(Some(&row.1)), row.0));
                    }
                }
            }
        }
    }
    if let Ok(mut stmt) = sync_conn.prepare(
        "SELECT id, bangumiId, vndbId
         FROM games
         WHERE deletedAt IS NULL",
    ) {
        if let Ok(rows) = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, Option<i64>>(1)?,
                r.get::<_, Option<String>>(2)?,
            ))
        }) {
            for row in rows.flatten() {
                let has_bgm = row.1.map(|id| id > 0).unwrap_or(false);
                let has_vndb = row
                    .2
                    .as_deref()
                    .map(|s| !is_blank_or_null_field(s))
                    .unwrap_or(false);
                if has_bgm || has_vndb {
                    set.insert(("game".to_string(), row.0));
                }
            }
        }
    }
    if let Ok(mut stmt) = sync_conn.prepare(
        "SELECT id, workCode, sourceUrl
         FROM audio_works
         WHERE deletedAt IS NULL",
    ) {
        if let Ok(rows) = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, Option<String>>(1)?,
                r.get::<_, Option<String>>(2)?,
            ))
        }) {
            for row in rows.flatten() {
                let has_code = row
                    .1
                    .as_deref()
                    .map(|s| !is_blank_or_null_field(s))
                    .unwrap_or(false);
                let has_url = row
                    .2
                    .as_deref()
                    .map(|s| !is_blank_or_null_field(s))
                    .unwrap_or(false);
                if has_code || has_url {
                    set.insert(("audio".to_string(), row.0));
                }
            }
        }
    }
    set
}

pub(super) fn collect_works_with_source_id(sync_conn: &Connection, source: &str) -> HashSet<(String, i64)> {
    let mut set = HashSet::new();
    match source {
        "bangumi" => {
            if let Ok(mut stmt) = sync_conn.prepare(
                "SELECT id, COALESCE(subjectType, 'anime'), externalSource, externalId
                 FROM animes
                 WHERE deletedAt IS NULL",
            ) {
                if let Ok(rows) = stmt.query_map([], |r| {
                    Ok((
                        r.get::<_, i64>(0)?,
                        r.get::<_, String>(1)?,
                        r.get::<_, Option<String>>(2)?,
                        r.get::<_, Option<String>>(3)?,
                    ))
                }) {
                    for row in rows.flatten() {
                        let is_bgm = row
                            .2
                            .as_deref()
                            .map(|s| s.trim().eq_ignore_ascii_case("bangumi"))
                            .unwrap_or(false);
                        let has_id = row
                            .3
                            .as_deref()
                            .map(|s| !is_blank_or_null_field(s))
                            .unwrap_or(false);
                        if is_bgm && has_id {
                            set.insert((normalize_subject_type(Some(&row.1)), row.0));
                        }
                    }
                }
            }
            if let Ok(mut stmt) =
                sync_conn.prepare("SELECT id, bangumiId FROM games WHERE deletedAt IS NULL")
            {
                if let Ok(rows) = stmt.query_map([], |r| {
                    Ok((r.get::<_, i64>(0)?, r.get::<_, Option<i64>>(1)?))
                }) {
                    for row in rows.flatten() {
                        if row.1.map(|id| id > 0).unwrap_or(false) {
                            set.insert(("game".to_string(), row.0));
                        }
                    }
                }
            }
        }
        "vndb" => {
            if let Ok(mut stmt) =
                sync_conn.prepare("SELECT id, vndbId FROM games WHERE deletedAt IS NULL")
            {
                if let Ok(rows) = stmt.query_map([], |r| {
                    Ok((r.get::<_, i64>(0)?, r.get::<_, Option<String>>(1)?))
                }) {
                    for row in rows.flatten() {
                        if row
                            .1
                            .as_deref()
                            .map(|s| !is_blank_or_null_field(s))
                            .unwrap_or(false)
                        {
                            set.insert(("game".to_string(), row.0));
                        }
                    }
                }
            }
        }
        "dlsite" => {
            if let Ok(mut stmt) =
                sync_conn.prepare("SELECT id, workCode FROM audio_works WHERE deletedAt IS NULL")
            {
                if let Ok(rows) = stmt.query_map([], |r| {
                    Ok((r.get::<_, i64>(0)?, r.get::<_, Option<String>>(1)?))
                }) {
                    for row in rows.flatten() {
                        if row
                            .1
                            .as_deref()
                            .map(|s| !is_blank_or_null_field(s))
                            .unwrap_or(false)
                        {
                            set.insert(("audio".to_string(), row.0));
                        }
                    }
                }
            }
        }
        _ => {}
    }
    set
}
