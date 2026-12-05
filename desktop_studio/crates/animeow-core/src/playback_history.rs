use crate::{backup::BackupPaths, Result};
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{Map, Value};
use sha2::{Digest, Sha256};
use std::{io::Write, path::Path};

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PortablePlaybackRow {
    pub anime_id: i64,
    pub identity: String,
    pub episode: String,
    pub updated_at: i64,
    pub checkpoint: PortablePlaybackCheckpoint,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PortablePlaybackCheckpoint {
    pub source: String,
    pub work_id: String,
    pub episode_id: String,
    pub position: i64,
    pub duration: i64,
    pub saved_at: i64,
    #[serde(default)]
    pub ranges: Vec<[i64; 2]>,
    #[serde(default)]
    pub handled: bool,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavePortablePlayback {
    pub anime_id: i64,
    pub title: String,
    pub episode: String,
    pub checkpoint: PortablePlaybackCheckpoint,
}

fn anime_identity(conn: &Connection, anime_id: i64) -> Result<Option<(String, String)>> {
    let row = conn.query_row(
        "SELECT title, COALESCE(createdAt, ''), COALESCE(externalSource, 'null'), COALESCE(externalId, 'null')
         FROM animes WHERE id = ?1 AND deletedAt IS NULL AND COALESCE(subjectType, 'anime') = 'anime'",
        params![anime_id],
        |row| Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?, row.get::<_, String>(2)?, row.get::<_, String>(3)?)),
    ).optional()?;
    Ok(row.map(|(title, created, source, external)| {
        let digest = Sha256::digest(format!("{anime_id}|{created}|{title}|{source}|{external}"));
        (title, format!("{digest:x}"))
    }))
}

fn playback_sidecar(paths: &BackupPaths) -> std::path::PathBuf {
    paths.persisted_settings_file.with_file_name("desktop-playback-history.json")
}

fn read_json(path: &Path) -> Result<Option<Value>> {
    match std::fs::read_to_string(path) {
        Ok(text) => Ok(Some(serde_json::from_str(&text)?)),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(error) => Err(error.into()),
    }
}

fn sort_trim(rows: &mut Vec<PortablePlaybackRow>) {
    rows.sort_by_key(|row| std::cmp::Reverse(row.updated_at));
    rows.truncate(500);
}

fn valid_row(row: &PortablePlaybackRow) -> bool {
    let point = &row.checkpoint;
    row.anime_id > 0 && row.updated_at >= 0 && row.identity.len() == 64
        && [&point.source, &point.work_id, &point.episode_id].iter().all(|value| !value.trim().is_empty() && value.len() <= 500)
        && (0..=86_400_000).contains(&point.position) && (0..=86_400_000).contains(&point.duration)
}

fn valid_rows(rows: Option<&Value>) -> Vec<PortablePlaybackRow> {
    rows.and_then(Value::as_array).into_iter().flatten().take(500)
        .filter_map(|value| serde_json::from_value::<PortablePlaybackRow>(value.clone()).ok())
        .filter(valid_row)
        .collect()
}

fn current_rows(conn: &Connection, rows: Option<&Value>) -> Result<Vec<PortablePlaybackRow>> {
    let mut out = Vec::new();
    for row in valid_rows(rows) {
        if anime_identity(conn, row.anime_id)?.is_some_and(|(_, identity)| identity == row.identity) {
            out.push(row);
        }
    }
    Ok(out)
}

fn pick_latest(rows: &mut Vec<PortablePlaybackRow>, row: PortablePlaybackRow) {
    if let Some(existing) = rows.iter_mut().find(|entry| entry.anime_id == row.anime_id && entry.identity == row.identity) {
        if row.updated_at > existing.updated_at { *existing = row; }
    } else {
        rows.push(row);
    }
}

pub fn playback_history(conn: &Connection, paths: &BackupPaths) -> Result<Vec<PortablePlaybackRow>> {
    let mobile = read_json(&paths.persisted_settings_file)?;
    let desktop = read_json(&playback_sidecar(paths))?;
    let mut rows = current_rows(conn, mobile.as_ref().and_then(|value| value.get("playbackHistory")))?;
    for row in current_rows(conn, desktop.as_ref())? { pick_latest(&mut rows, row); }
    sort_trim(&mut rows);
    Ok(rows)
}

pub fn save_playback_checkpoint(conn: &Connection, paths: &BackupPaths, input: SavePortablePlayback) -> Result<()> {
    let Some((title, identity)) = anime_identity(conn, input.anime_id)? else { return Ok(()) };
    if title != input.title { return Ok(()); }
    let row = PortablePlaybackRow {
        anime_id: input.anime_id,
        identity,
        episode: input.episode.chars().take(300).collect(),
        updated_at: input.checkpoint.saved_at,
        checkpoint: input.checkpoint,
    };
    if !valid_row(&row) { return Ok(()); }
    let path = playback_sidecar(paths);
    let mut rows = valid_rows(read_json(&path)?.as_ref());
    pick_latest(&mut rows, row);
    sort_trim(&mut rows);
    let parent = path.parent().expect("sidecar path has a parent");
    std::fs::create_dir_all(parent)?;
    let mut file = tempfile::NamedTempFile::new_in(parent)?;
    serde_json::to_writer(file.as_file_mut(), &rows)?;
    file.flush()?;
    file.persist(path).map_err(|error| error.error)?;
    Ok(())
}

pub(crate) fn include_playback_history(
    conn: &Connection, paths: &BackupPaths, settings: &mut Map<String, Value>,
) -> Result<()> {
    if !playback_sidecar(paths).is_file() { return Ok(()); }
    let rows = playback_history(conn, paths)?;
    if !rows.is_empty() {
        settings.insert("playbackHistory".to_string(), serde_json::to_value(rows)?);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::repository::{update_anime_progress_guarded, CellPatch};

    #[test]
    fn desktop_and_android_checkpoints_keep_latest_matching_identity() -> Result<()> {
        let temp = tempfile::tempdir()?;
        let paths = BackupPaths::from_studio_root(temp.path());
        let conn = crate::schema::init_sync_db(&temp.path().join("library.db"))?;
        conn.execute(
            "INSERT INTO animes(id,title,createdAt,externalSource,externalId) VALUES (7,'样例','2026-01-01','bangumi','8')",
            [],
        )?;
        let expected = format!("{:x}", Sha256::digest("7|2026-01-01|样例|bangumi|8"));
        let input = SavePortablePlayback {
            anime_id: 7, title: "样例".into(), episode: "第 2 集".into(),
            checkpoint: PortablePlaybackCheckpoint {
                source: "source".into(), work_id: "work".into(), episode_id: "episode".into(),
                position: 90_000, duration: 120_000, saved_at: 10, ranges: vec![[0, 90_000]], handled: false,
            },
        };
        save_playback_checkpoint(&conn, &paths, input)?;
        let mut merged = Map::new();
        include_playback_history(&conn, &paths, &mut merged)?;
        assert_eq!(merged["playbackHistory"][0]["identity"], expected);
        assert_eq!(merged["playbackHistory"][0]["checkpoint"]["position"], 90_000);

        let mut newer = merged.clone();
        newer["playbackHistory"][0]["updatedAt"] = Value::from(20);
        newer["playbackHistory"][0]["checkpoint"]["savedAt"] = Value::from(20);
        newer["playbackHistory"][0]["checkpoint"]["position"] = Value::from(100_000);
        newer["playbackHistory"][0]["checkpoint"]["handled"] = Value::from(true);
        newer["playbackHistory"][0]["checkpoint"]["ranges"] = serde_json::json!([[0, 100_000]]);
        std::fs::write(&paths.persisted_settings_file, serde_json::to_vec(&newer)?)?;
        let matched = playback_history(&conn, &paths)?;
        assert_eq!(matched[0].checkpoint.position, 100_000);
        assert_eq!(matched[0].checkpoint.ranges, vec![[0, 100_000]]);
        assert!(matched[0].checkpoint.handled);
        conn.execute("UPDATE animes SET title='另一个作品' WHERE id=7", [])?;
        assert!(playback_history(&conn, &paths)?.is_empty());
        Ok(())
    }

    #[test]
    fn guarded_progress_and_undo_reject_stale_or_removed_work() -> Result<()> {
        let temp = tempfile::tempdir()?;
        let mut conn = crate::schema::init_sync_db(&temp.path().join("library.db"))?;
        conn.execute("INSERT INTO animes(id,title,status,watchedEpisodes,totalEpisodes) VALUES(7,'样例','在看',2,10)", [])?;
        let mut patch = CellPatch {
            kind: "anime".into(), id: 7, progress_primary: Some(3), status: Some("在看".into()), ..CellPatch::default()
        };
        assert!(!update_anime_progress_guarded(&mut conn, &patch, 1, "在看", "样例")?);
        assert!(update_anime_progress_guarded(&mut conn, &patch, 2, "在看", "样例")?);
        patch.progress_primary = Some(2);
        assert!(!update_anime_progress_guarded(&mut conn, &patch, 3, "在看", "重新导入的作品")?);
        assert!(!update_anime_progress_guarded(&mut conn, &patch, 3, "看完", "样例")?);
        assert!(update_anime_progress_guarded(&mut conn, &patch, 3, "在看", "样例")?);
        conn.execute("UPDATE animes SET deletedAt='2026-11-28' WHERE id=7", [])?;
        assert!(!update_anime_progress_guarded(&mut conn, &patch, 2, "在看", "样例")?);
        Ok(())
    }
}
