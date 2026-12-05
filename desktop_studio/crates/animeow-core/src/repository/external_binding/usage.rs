use crate::merger::normalize_subject_type;
use crate::Result;
use rusqlite::{params, Connection, Params, Row};
use serde_json::{json, Value};

fn query_holders(
    conn: &Connection,
    sql: &str,
    bindings: impl Params,
    project: impl FnMut(&Row<'_>) -> rusqlite::Result<Value>,
) -> Result<Vec<Value>> {
    let mut stmt = conn.prepare(sql)?;
    let rows = stmt.query_map(bindings, project)?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

pub(crate) fn find_external_id_holders(
    sync_conn: &Connection,
    source_filter: Option<&str>,
    eid: &str,
) -> Result<Vec<Value>> {
    let mut holders = Vec::new();
    if matches!(source_filter, None | Some("bangumi")) {
        holders.extend(query_holders(
            sync_conn,
            "SELECT id, COALESCE(subjectType, 'anime'), title, COALESCE(originalTitle, ''),
                    externalSource, externalId, deletedAt
             FROM animes
             WHERE externalId = ?1
               AND (?2 IS NULL OR LOWER(COALESCE(externalSource, '')) = ?2)",
            params![eid, source_filter],
            |row| {
                let subject_type: String = row.get(1)?;
                let deleted_at: Option<String> = row.get(6)?;
                Ok(json!({
                    "workId": row.get::<_, i64>(0)?,
                    "kind": normalize_subject_type(Some(&subject_type)),
                    "title": row.get::<_, String>(2)?,
                    "originalTitle": row.get::<_, String>(3)?,
                    "externalSource": row.get::<_, Option<String>>(4)?,
                    "externalId": row.get::<_, Option<String>>(5)?,
                    "deleted": deleted_at.as_deref().is_some_and(|s| !s.trim().is_empty()),
                    "deletedAt": deleted_at,
                }))
            },
        )?);
        if let Ok(num_id) = eid.parse::<i64>() {
            holders.extend(query_holders(
                sync_conn,
                "SELECT id, title, COALESCE(originalTitle, ''), deletedAt
                 FROM games WHERE bangumiId = ?1",
                [num_id],
                |row| {
                    let deleted_at: Option<String> = row.get(3)?;
                    Ok(json!({
                        "workId": row.get::<_, i64>(0)?,
                        "kind": "game",
                        "title": row.get::<_, String>(1)?,
                        "originalTitle": row.get::<_, String>(2)?,
                        "externalSource": "bangumi",
                        "externalId": num_id.to_string(),
                        "deleted": deleted_at.as_deref().is_some_and(|s| !s.trim().is_empty()),
                        "deletedAt": deleted_at,
                    }))
                },
            )?);
        }
    }
    if matches!(source_filter, None | Some("vndb")) {
        holders.extend(query_holders(
            sync_conn,
            "SELECT id, title, COALESCE(originalTitle, ''), vndbId, deletedAt
             FROM games WHERE LOWER(COALESCE(vndbId, '')) = LOWER(?1)",
            [eid],
            |row| {
                let deleted_at: Option<String> = row.get(4)?;
                Ok(json!({
                    "workId": row.get::<_, i64>(0)?,
                    "kind": "game",
                    "title": row.get::<_, String>(1)?,
                    "originalTitle": row.get::<_, String>(2)?,
                    "externalSource": "vndb",
                    "externalId": row.get::<_, Option<String>>(3)?,
                    "deleted": deleted_at.as_deref().is_some_and(|s| !s.trim().is_empty()),
                    "deletedAt": deleted_at,
                }))
            },
        )?);
    }
    if matches!(source_filter, None | Some("dlsite")) {
        holders.extend(query_holders(
            sync_conn,
            "SELECT id, title, COALESCE(originalTitle, ''), workCode, deletedAt
             FROM audio_works WHERE UPPER(COALESCE(workCode, '')) = UPPER(?1)",
            [eid],
            |row| {
                let deleted_at: Option<String> = row.get(4)?;
                Ok(json!({
                    "workId": row.get::<_, i64>(0)?,
                    "kind": "audio",
                    "title": row.get::<_, String>(1)?,
                    "originalTitle": row.get::<_, String>(2)?,
                    "externalSource": "dlsite",
                    "externalId": row.get::<_, Option<String>>(3)?,
                    "deleted": deleted_at.as_deref().is_some_and(|s| !s.trim().is_empty()),
                    "deletedAt": deleted_at,
                }))
            },
        )?);
    }
    Ok(holders)
}
