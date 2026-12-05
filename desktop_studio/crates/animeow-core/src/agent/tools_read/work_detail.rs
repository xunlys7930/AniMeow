mod deleted;

use super::covers::inspect_cover_metadata_with_source;
use super::library::infer_personal_score_source;
use super::{clean_opt_str, format_progress_for_ai_with_unit, infer_work_type, is_movie_work, work_type_source};
use crate::repository::{query_curator_items, resolve_effective_progress, CuratorItem};
use crate::studio_features::list_work_characters;
use crate::{Result, StudioError};
use deleted::fetch_deleted_work_detail;
use rusqlite::Connection;
use serde_json::{json, Value};
use std::path::Path;

fn build_active_work_detail(
    sync_conn: &Connection,
    local_conn: &Connection,
    studio_data_dir: Option<&Path>,
    it: &CuratorItem,
    include_review: bool,
    compact: bool,
) -> Value {
    let characters = if !compact && (it.kind == "anime" || it.kind == "book") {
        list_work_characters(sync_conn, it.id).unwrap_or_default()
    } else {
        vec![]
    };

    let (ext_source, ext_id, extra_bgm_id, extra_vndb_id): (
        Option<String>,
        Option<String>,
        Option<i64>,
        Option<String>,
    ) = match it.kind.as_str() {
        "anime" | "book" => {
            let pair = sync_conn
                .query_row(
                    "SELECT externalSource, externalId FROM animes WHERE id = ?1",
                    [it.id],
                    |r| Ok((r.get::<_, Option<String>>(0)?, r.get::<_, Option<String>>(1)?)),
                )
                .ok();
            (
                pair.as_ref().and_then(|x| clean_opt_str(x.0.clone())),
                pair.as_ref().and_then(|x| clean_opt_str(x.1.clone())),
                None,
                None,
            )
        }
        "game" => {
            let pair = sync_conn
                .query_row(
                    "SELECT bangumiId, vndbId FROM games WHERE id = ?1",
                    [it.id],
                    |r| Ok((r.get::<_, Option<i64>>(0)?, r.get::<_, Option<String>>(1)?)),
                )
                .ok();
            let bgm = pair.as_ref().and_then(|x| x.0).filter(|&v| v > 0);
            let vndb = pair.as_ref().and_then(|x| clean_opt_str(x.1.clone()));
            let (s, id) = if let Some(ref v) = vndb {
                (Some("vndb".to_string()), Some(v.clone()))
            } else if let Some(b) = bgm {
                (Some("bangumi".to_string()), Some(b.to_string()))
            } else {
                (None, None)
            };
            (s, id, bgm, vndb)
        }
        "audio" => (it.external_source.clone(), it.external_id.clone(), None, None),
        _ => (None, None, None, None),
    };

    let review_text = if include_review {
        it.review.chars().take(2000).collect::<String>()
    } else if compact {
        it.review.chars().take(120).collect::<String>()
    } else {
        it.review.chars().take(240).collect::<String>()
    };

    let raw_field_sources =
        crate::agent::storage::load_work_field_sources(local_conn, &it.kind, it.id)
            .unwrap_or_default();
    let cov = inspect_cover_metadata_with_source(
        &it.cover_url,
        raw_field_sources.get("cover").map(|(s, _)| s.as_str()),
        studio_data_dir,
        Some(local_conn),
    );
    let mut field_sources: serde_json::Map<String, Value> = raw_field_sources
        .iter()
        .map(|(k, (src, _ts))| (k.clone(), json!(src)))
        .collect();
    // 单一事实来源一致性：保证 `fieldSources.cover` 与 `cover.source` 不矛盾
    match cov.cover_source {
        "user_custom" => {
            field_sources.insert("cover".into(), json!("user"));
        }
        "external_remote" | "external_native" => {
            field_sources.insert("cover".into(), json!("external"));
        }
        _ => {}
    }
    let cover_updated_at = cov.cover_updated_at.or_else(|| {
        raw_field_sources.get("cover").map(|(_, ts)| ts.clone())
    });
    let personal_score_source = infer_personal_score_source(
        it.personal_score,
        it.public_score,
        raw_field_sources.get("personal_score").map(|(s, _)| s.as_str()),
    );
    let (eff_primary, unit) = resolve_effective_progress(it);
    let mut val = json!({
        "found": true,
        "deleted": false,
        "id": it.id,
        "kind": it.kind,
        "title": it.title,
        "originalTitle": it.original_title,
        "status": it.status,
        "progressPrimary": eff_primary,
        "progressTotal": it.progress_total,
        "progressUnit": unit,
        "workType": infer_work_type(it),
        "workTypeSource": work_type_source(it),
        "movieFormat": is_movie_work(it),
        "progressTotalUnknown": it.kind != "game" && it.progress_total == 0,
        "progressText": format_progress_for_ai_with_unit(&it.kind, eff_primary, it.progress_total, unit),
        "personalScore": it.personal_score,
        "personalScoreSource": personal_score_source,
        "publicScore": it.public_score,
        "studioOrCircle": it.studio_or_circle,
        "releaseDate": it.release_date,
        "mediaFormat": it.media_format,
        "coverType": cov.cover_type,
        "coverUrl": cov.cover_url,
        "coverLocalPath": cov.cover_local_path,
        "coverAvailable": cov.cover_available,
        "coverUpdatedAt": cover_updated_at,
        "cover": cov.cover_obj,
        "missingCover": cov.missing_cover,
        "fieldSources": field_sources,
        "seriesName": it.series_name,
        "seriesRole": it.series_role,
        "tags": it.tags,
        "memo": it.memo,
        "reviewPreview": review_text,
        "reviewFullLength": it.review.chars().count(),
        "localFileCount": it.local_file_count,
        "externalSource": ext_source,
        "externalId": ext_id,
        "updatedAt": it.last_modified_at,
    });
    if it.kind == "game" {
        val["bangumiId"] = json!(extra_bgm_id);
        val["vndbId"] = json!(extra_vndb_id);
    } else if it.kind == "book" {
        val["bookVolumes"] = json!(it.book_volumes);
        val["bookChapters"] = json!(it.book_chapters);
    }
    if !compact {
        val["characterTotal"] = json!(characters.len());
        val["characters"] = json!(characters.into_iter().take(25).map(|c| json!({
            "id": c.id,
            "name": if c.name_cn.is_empty() { c.name } else { c.name_cn },
            "role": c.role_name,
            "voiceActor": c.voice_actor,
        })).collect::<Vec<_>>());
    }
    val
}

pub fn exec_get_work_detail(
    sync_conn: &Connection,
    local_conn: &Connection,
    args: &Value,
) -> Result<Value> {
    exec_get_work_detail_with_dir(sync_conn, local_conn, None, args)
}

pub fn exec_get_work_detail_with_dir(
    sync_conn: &Connection,
    local_conn: &Connection,
    studio_data_dir: Option<&Path>,
    args: &Value,
) -> Result<Value> {
    let items = query_curator_items(sync_conn, local_conn)?;
    let kind = args.get("kind").and_then(|v| v.as_str()).map(str::trim);
    let include_review = args
        .get("include_review")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let include_deleted = args
        .get("include_deleted")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);

    // 批量读取详情模式（work_ids 最多 30 条）
    if let Some(id_arr) = args.get("work_ids").and_then(|v| v.as_array()) {
        if id_arr.is_empty() {
            return Err(StudioError::InvalidInput("work_ids 不能为空。".into()));
        }
        if id_arr.len() > 30 {
            return Err(StudioError::InvalidInput(
                "get_work_detail 单次最多批量读取 30 部作品，请分批查询。".into(),
            ));
        }
        let mut results = Vec::new();
        let mut missing_ids = Vec::new();
        for raw in id_arr {
            let Some(wid) = raw.as_i64() else {
                continue;
            };
            if let Some(it) = items
                .iter()
                .find(|it| it.id == wid && kind.map(|k| k == it.kind).unwrap_or(true))
            {
                results.push(build_active_work_detail(sync_conn, local_conn, studio_data_dir, it, include_review, true));
            } else if include_deleted {
                if let Some(del) = fetch_deleted_work_detail(
                    sync_conn,
                    local_conn,
                    studio_data_dir,
                    wid,
                    kind,
                    include_review,
                ) {
                    results.push(del);
                } else {
                    missing_ids.push(wid);
                }
            } else {
                missing_ids.push(wid);
            }
        }
        return Ok(json!({
            "mode": "batch",
            "requested": id_arr.len(),
            "foundCount": results.len(),
            "missingIds": missing_ids,
            "items": results,
        }));
    }

    let work_id = args.get("work_id").and_then(|v| v.as_i64());
    let title_kw = args
        .get("title_keyword")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());

    let target: Option<&CuratorItem> = if let Some(wid) = work_id {
        items
            .iter()
            .find(|it| it.id == wid && kind.map(|k| k == it.kind).unwrap_or(true))
    } else if let Some(ref kw) = title_kw {
        let mut hits: Vec<&CuratorItem> = items
            .iter()
            .filter(|it| kind.is_none_or(|k| k == it.kind))
            .filter(|it| {
                let t = it.title.to_ascii_lowercase();
                let o = it.original_title.to_ascii_lowercase();
                t.contains(kw) || o.contains(kw)
            })
            .collect();
        if hits.len() > 1 {
            // 优先精确匹配
            if let Some(exact) = hits.iter().find(|it| it.title.to_ascii_lowercase() == *kw) {
                Some(*exact)
            } else {
                hits.truncate(10);
                return Ok(json!({
                    "ambiguous": true,
                    "message": format!("匹配到多个包含「{kw}」的作品，请指定精确 work_id"),
                    "candidates": hits.into_iter().map(|it| {
                        let (eff_primary, unit) = resolve_effective_progress(it);
                        json!({
                            "id": it.id,
                            "kind": it.kind,
                            "title": it.title,
                            "originalTitle": it.original_title,
                            "status": it.status,
                            "progress": format_progress_for_ai_with_unit(&it.kind, eff_primary, it.progress_total, unit),
                            "progressUnit": unit,
                            "workType": infer_work_type(it),
                            "progressTotalUnknown": it.kind != "game" && it.progress_total == 0,
                            "score": it.personal_score,
                            "releaseDate": it.release_date,
                            "series": it.series_name,
                            "externalSource": it.external_source,
                            "externalId": it.external_id,
                        })
                    }).collect::<Vec<_>>(),
                }));
            }
        } else {
            hits.first().copied()
        }
    } else {
        return Err(StudioError::InvalidInput("请提供 work_id、work_ids 或 title_keyword".into()));
    };

    if let Some(it) = target {
        return Ok(build_active_work_detail(sync_conn, local_conn, studio_data_dir, it, include_review, false));
    }

    if include_deleted {
        if let Some(wid) = work_id {
            if let Some(del) = fetch_deleted_work_detail(
                sync_conn,
                local_conn,
                studio_data_dir,
                wid,
                kind,
                include_review,
            ) {
                return Ok(del);
            }
        }
    }

    Ok(json!({
        "found": false,
        "code": "NOT_FOUND_LOCAL",
        "message": if include_deleted {
            "藏品库与回收站中均未找到对应作品"
        } else {
            "藏品库中未找到对应作品（若怀疑在回收站，请传 include_deleted=true 查询）"
        }
    }))
}

#[cfg(test)]
mod tests {
    use super::{exec_get_work_detail, exec_get_work_detail_with_dir};
    use crate::schema::{init_local_db, init_sync_db};
    use serde_json::json;
    use tempfile::tempdir;

    #[test]
    fn title_lookup_respects_carrier_for_matches_and_candidates() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, subjectType)
             VALUES (1, 'Shared title', 'anime'), (2, 'Shared title', 'book'),
                    (3, 'Shared: second book', 'novel');
             INSERT INTO games (id, syncId, title, updatedAt)
             VALUES (1, 'game-1', 'Shared title', '2026-12-02');",
        )
        .unwrap();

        let game = exec_get_work_detail(
            &sync, &local, &json!({"kind": "game", "title_keyword": "Shared title"}),
        )
        .unwrap();
        assert_eq!(game["kind"], "game");
        assert_eq!(game["id"], 1);

        let candidates = exec_get_work_detail(
            &sync, &local, &json!({"kind": "book", "title_keyword": "Shared"}),
        )
        .unwrap();
        assert_eq!(candidates["ambiguous"], true);
        let books = candidates["candidates"].as_array().unwrap();
        assert_eq!(books.len(), 2);
        assert!(books.iter().all(|item| item["kind"] == "book"));

        let audio = exec_get_work_detail(
            &sync, &local, &json!({"kind": "audio", "title_keyword": "Shared title"}),
        )
        .unwrap();
        assert_eq!(audio["found"], false);
    }

    #[test]
    fn single_and_batch_detail_recognize_legacy_deleted_books() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, subjectType, mediaFormat, bookReadChapters, deletedAt)
             VALUES (7, 'Legacy manga', ' Manga ', '漫画', 15, '2026-12-02');
             INSERT INTO games (id, syncId, title, updatedAt)
             VALUES (7, 'game-7', 'Different work', '2026-12-02');",
        )
        .unwrap();

        let detail = exec_get_work_detail(
            &sync, &local, &json!({"kind": "book", "work_id": 7, "include_deleted": true}),
        )
        .unwrap();
        assert_eq!(detail["kind"], "book");
        assert_eq!(detail["deleted"], true);
        assert_eq!(detail["progressPrimary"], 15);
        assert_eq!(detail["progressUnit"], "话");

        let batch = exec_get_work_detail(
            &sync, &local, &json!({"kind": "book", "work_ids": [7, 8], "include_deleted": true}),
        )
        .unwrap();
        assert_eq!(batch["foundCount"], 1);
        assert_eq!(batch["missingIds"], json!([8]));
        assert_eq!(batch["items"][0]["kind"], "book");
    }

    #[test]
    fn deleted_detail_checks_native_cover_on_disk_when_directory_is_known() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute(
            "INSERT INTO animes (id, title, coverUrl, deletedAt)
             VALUES (1, 'Deleted anime', 'animeow-cover://native/custom.jpg', '2026-12-02')",
            [],
        )
        .unwrap();

        let args = json!({"kind": "anime", "work_id": 1, "include_deleted": true});
        let missing = exec_get_work_detail_with_dir(&sync, &local, Some(dir.path()), &args).unwrap();
        assert_eq!(missing["deleted"], true);
        assert_eq!(missing["coverAvailable"], false);
        assert_eq!(missing["missingCover"], true);

        let native = dir.path().join("covers").join("native");
        std::fs::create_dir_all(&native).unwrap();
        std::fs::write(native.join("custom.jpg"), b"cover").unwrap();
        let available = exec_get_work_detail_with_dir(&sync, &local, Some(dir.path()), &args).unwrap();
        assert_eq!(available["coverAvailable"], true);
        assert_eq!(available["missingCover"], false);
    }
}
