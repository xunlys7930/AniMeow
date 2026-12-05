use super::super::covers::inspect_cover_metadata_detailed;
use super::super::{clean_opt_str, format_progress_for_ai_with_unit, is_blank_or_null_field};
use crate::merger::normalize_subject_type;
use crate::repository::resolve_effective_progress_parts;
use rusqlite::{Connection, OptionalExtension};
use serde_json::{json, Value};
use std::path::Path;

pub(super) fn fetch_deleted_work_detail(
    sync_conn: &Connection,
    local_conn: &Connection,
    studio_data_dir: Option<&Path>,
    work_id: i64,
    kind: Option<&str>,
    include_review: bool,
) -> Option<Value> {
    let review_cap = if include_review { 2000 } else { 240 };
    if kind.is_none() || matches!(kind, Some("anime" | "book")) {
        let row: Option<(
            i64,
            String,
            String,
            String,
            String,
            i64,
            i64,
            Option<i64>,
            String,
            String,
            Option<String>,
            Option<String>,
            Option<String>,
            String,
            Option<String>,
            Option<String>,
            Option<String>,
            Option<String>,
        )> = sync_conn
            .query_row(
                "SELECT a.id, COALESCE(a.subjectType, 'anime'), a.title, COALESCE(a.originalTitle, ''),
                        a.status, a.watchedEpisodes, a.totalEpisodes, a.rating,
                        COALESCE(a.studio, ''), COALESCE(a.airDate, ''), a.mediaFormat,
                        s.name, a.seriesRole, COALESCE(a.review, ''), a.memo,
                        a.externalSource, a.externalId, a.deletedAt
                 FROM animes a
                 LEFT JOIN series s ON s.id = a.seriesId
                 WHERE a.id = ?1 AND a.deletedAt IS NOT NULL",
                [work_id],
                |r| {
                    Ok((
                        r.get(0)?,
                        r.get(1)?,
                        r.get(2)?,
                        r.get(3)?,
                        r.get(4)?,
                        r.get(5)?,
                        r.get(6)?,
                        r.get(7)?,
                        r.get(8)?,
                        r.get(9)?,
                        r.get(10)?,
                        r.get(11)?,
                        r.get(12)?,
                        r.get(13)?,
                        r.get(14)?,
                        r.get(15)?,
                        r.get(16)?,
                        r.get(17)?,
                    ))
                },
            )
            .optional()
            .ok()
            .flatten();
        if let Some((
            id,
            raw_subj,
            title,
            original_title,
            status,
            watched,
            total,
            raw_rating,
            studio,
            air_date,
            media_format,
            series_name,
            series_role,
            review,
            memo,
            ext_src,
            ext_id,
            deleted_at,
        )) = row
        {
            let resolved_kind = normalize_subject_type(Some(&raw_subj));
            let resolved_kind = resolved_kind.as_str();
            if kind.is_none() || kind == Some(resolved_kind) {
                let (book_volumes, book_chapters, cover_raw, updated_raw): (
                    Option<i64>,
                    Option<i64>,
                    String,
                    Option<i64>,
                ) = sync_conn
                    .query_row(
                        "SELECT bookReadVolumes, bookReadChapters, COALESCE(coverUrl, ''), updatedAt
                         FROM animes WHERE id = ?1",
                        [id],
                        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                    )
                    .unwrap_or((None, None, String::new(), None));
                let del_tags: Vec<String> = sync_conn
                    .prepare(
                        "SELECT t.name FROM tags t JOIN anime_tags at ON at.tagId = t.id WHERE at.animeId = ?1",
                    )
                    .and_then(|mut s| {
                        let rows = s.query_map([id], |r| r.get::<_, String>(0))?;
                        Ok(rows.flatten().collect())
                    })
                    .unwrap_or_default();
                let (eff_primary, unit) = resolve_effective_progress_parts(
                    resolved_kind,
                    media_format.as_deref(),
                    &del_tags,
                    watched,
                    book_volumes,
                    book_chapters,
                );
                let cov = inspect_cover_metadata_detailed(&cover_raw, studio_data_dir, Some(local_conn));
                let mut val = json!({
                    "found": true,
                    "deleted": true,
                    "deletedAt": deleted_at,
                    "id": id,
                    "kind": resolved_kind,
                    "title": title,
                    "originalTitle": original_title,
                    "status": status,
                    "progressPrimary": eff_primary,
                    "progressTotal": total,
                    "progressUnit": unit,
                    "progressTotalUnknown": total == 0,
                    "progressText": format_progress_for_ai_with_unit(resolved_kind, eff_primary, total, unit),
                    "personalScore": raw_rating.map(|v| (v as f64) / 10.0),
                    "studioOrCircle": studio,
                    "releaseDate": air_date,
                    "mediaFormat": clean_opt_str(media_format),
                    "seriesName": series_name,
                    "seriesRole": series_role,
                    "tags": del_tags,
                    "coverType": cov.cover_type,
                    "coverUrl": cov.cover_url,
                    "coverLocalPath": cov.cover_local_path,
                    "coverAvailable": cov.cover_available,
                    "coverUpdatedAt": cov.cover_updated_at,
                    "cover": cov.cover_obj,
                    "missingCover": cov.missing_cover,
                    "memo": memo,
                    "reviewPreview": review.chars().take(review_cap).collect::<String>(),
                    "externalSource": clean_opt_str(ext_src),
                    "externalId": clean_opt_str(ext_id),
                    "updatedAt": updated_raw,
                });
                if resolved_kind == "book" {
                    val["bookVolumes"] = json!(book_volumes);
                    val["bookChapters"] = json!(book_chapters);
                }
                return Some(val);
            }
        }
    }
    if kind.is_none() || kind == Some("game") {
        let row: Option<(
            i64,
            String,
            String,
            String,
            i64,
            i64,
            String,
            String,
            String,
            String,
            Option<i64>,
            Option<String>,
            Option<String>,
        )> = sync_conn
            .query_row(
                "SELECT id, title, COALESCE(originalTitle, ''), status, playMinutes, rating,
                        COALESCE(developer, ''), COALESCE(releaseDate, ''), COALESCE(tags, ''),
                        COALESCE(review, ''), bangumiId, vndbId, deletedAt
                 FROM games WHERE id = ?1 AND deletedAt IS NOT NULL",
                [work_id],
                |r| {
                    Ok((
                        r.get(0)?,
                        r.get(1)?,
                        r.get(2)?,
                        r.get(3)?,
                        r.get(4)?,
                        r.get(5)?,
                        r.get(6)?,
                        r.get(7)?,
                        r.get(8)?,
                        r.get(9)?,
                        r.get(10)?,
                        r.get(11)?,
                        r.get(12)?,
                    ))
                },
            )
            .optional()
            .ok()
            .flatten();
        if let Some((
            id,
            title,
            original_title,
            status,
            play_minutes,
            rating,
            developer,
            release_date,
            tags_raw,
            review,
            bgm_id,
            vndb_id,
            deleted_at,
        )) = row
        {
            let clean_vndb = clean_opt_str(vndb_id);
            let clean_bgm = bgm_id.filter(|&v| v > 0);
            let (ext_src, ext_id) = if let Some(ref vid) = clean_vndb {
                (Some("vndb".to_string()), Some(vid.clone()))
            } else if let Some(bid) = clean_bgm {
                (Some("bangumi".to_string()), Some(bid.to_string()))
            } else {
                (None, None)
            };
            let tags: Vec<String> = tags_raw
                .split([',', '，', ';'])
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect();
            return Some(json!({
                "found": true,
                "deleted": true,
                "deletedAt": deleted_at,
                "id": id,
                "kind": "game",
                "title": title,
                "originalTitle": original_title,
                "status": status,
                "progressPrimary": play_minutes,
                "progressTotal": 0,
                "progressUnit": "分钟",
                "workType": "游戏",
                "personalScore": (rating > 0).then(|| if rating > 10 { (rating as f64) / 10.0 } else { rating as f64 }),
                "studioOrCircle": developer,
                "releaseDate": release_date,
                "tags": tags,
                "reviewPreview": review.chars().take(review_cap).collect::<String>(),
                "externalSource": ext_src,
                "externalId": ext_id,
                "bangumiId": clean_bgm,
                "vndbId": clean_vndb,
            }));
        }
    }
    if kind.is_none() || kind == Some("audio") {
        let row: Option<(
            i64,
            String,
            String,
            String,
            i64,
            i64,
            String,
            String,
            String,
            String,
            Option<String>,
        )> = sync_conn
            .query_row(
                "SELECT id, title, COALESCE(originalTitle, ''), status, listenedSeconds, durationSeconds,
                        COALESCE(circle, ''), COALESCE(releaseDate, ''), COALESCE(workCode, ''),
                        COALESCE(review, ''), deletedAt
                 FROM audio_works WHERE id = ?1 AND deletedAt IS NOT NULL",
                [work_id],
                |r| {
                    Ok((
                        r.get(0)?,
                        r.get(1)?,
                        r.get(2)?,
                        r.get(3)?,
                        r.get(4)?,
                        r.get(5)?,
                        r.get(6)?,
                        r.get(7)?,
                        r.get(8)?,
                        r.get(9)?,
                        r.get(10)?,
                    ))
                },
            )
            .optional()
            .ok()
            .flatten();
        if let Some((
            id,
            title,
            original_title,
            status,
            listened,
            duration,
            circle,
            release_date,
            work_code,
            review,
            deleted_at,
        )) = row
        {
            let clean_code = (!is_blank_or_null_field(&work_code)).then(|| work_code.trim().to_string());
            return Some(json!({
                "found": true,
                "deleted": true,
                "deletedAt": deleted_at,
                "id": id,
                "kind": "audio",
                "title": title,
                "originalTitle": original_title,
                "status": status,
                "progressPrimary": listened,
                "progressTotal": duration,
                "progressUnit": "秒",
                "workType": "音声",
                "studioOrCircle": circle,
                "releaseDate": release_date,
                "reviewPreview": review.chars().take(review_cap).collect::<String>(),
                "externalSource": clean_code.as_ref().map(|_| "dlsite"),
                "externalId": clean_code,
            }));
        }
    }
    None
}
