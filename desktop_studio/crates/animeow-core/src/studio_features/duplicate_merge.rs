use crate::merger::normalize_subject_type;
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashSet;

// ============================================================================
// 重复藏品安全合并（合并最优进度/评分/长评，重复项软删可回收）
// ============================================================================

fn merge_csv_tag_union(base: &str, extra: &str) -> String {
    let mut seen = HashSet::<String>::new();
    let mut out = Vec::<String>::new();
    for raw in [base, extra] {
        for piece in raw.split([',', '，', ';']) {
            let trimmed = piece.trim();
            if trimmed.is_empty() {
                continue;
            }
            let key = trimmed.to_ascii_lowercase();
            if seen.insert(key) {
                out.push(trimmed.to_string());
            }
        }
    }
    out.join(", ")
}

fn non_blank_opt(raw: Option<String>) -> Option<String> {
    raw.map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty() && !s.eq_ignore_ascii_case("null"))
}

pub fn merge_duplicate_group(
    sync_conn: &mut Connection,
    kind: &str,
    keep_id: i64,
    drop_ids: &[i64],
) -> Result<usize> {
    let clean_drops: Vec<i64> = drop_ids.iter().copied().filter(|&id| id != keep_id).collect();
    if clean_drops.is_empty() {
        return Ok(0);
    }
    let now = Utc::now().to_rfc3339();
    let updated_ms = Utc::now().timestamp_millis();
    let tx = sync_conn.savepoint()?;
    {
        let (sql, shared_table) = match kind {
            "anime" | "book" | "live_action" => (
                "SELECT subjectType FROM animes WHERE id = ?1 AND deletedAt IS NULL",
                true,
            ),
            "game" => ("SELECT 1 FROM games WHERE id = ?1 AND deletedAt IS NULL", false),
            "audio" => ("SELECT 1 FROM audio_works WHERE id = ?1 AND deletedAt IS NULL", false),
            _ => return Err(StudioError::InvalidInput("不支持合并这种藏品类型。".into())),
        };
        let mut active = tx.prepare(sql)?;
        for id in std::iter::once(keep_id).chain(clean_drops.iter().copied()) {
            let exists = if shared_table {
                active
                    .query_row([id], |row| row.get::<_, Option<String>>(0))
                    .optional()?
                    .is_some_and(|subject| normalize_subject_type(subject.as_deref()) == kind)
            } else {
                active.exists([id])?
            };
            if !exists {
                return Err(StudioError::InvalidInput(format!(
                    "藏品 #{id} 已不在当前类型的列表中，请刷新后重试。"
                )));
            }
        }
    }
    let mut dropped = 0usize;

    if kind == "game" {
        let (
            mut k_mins,
            mut k_rating,
            mut k_review,
            mut k_cover,
            mut k_tags,
            mut k_orig,
            mut k_date,
            mut k_dev,
            mut k_bgm_id,
            mut k_vndb_id,
        ): (
            i64,
            Option<i64>,
            String,
            String,
            String,
            String,
            String,
            String,
            Option<i64>,
            Option<String>,
        ) = tx.query_row(
            "SELECT playMinutes, rating, COALESCE(review, ''), COALESCE(coverUrl, ''),
                    COALESCE(tags, ''), COALESCE(originalTitle, ''), COALESCE(releaseDate, ''),
                    COALESCE(developer, ''), bangumiId, vndbId
             FROM games WHERE id = ?1",
            [keep_id],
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
                ))
            },
        )?;
        k_bgm_id = k_bgm_id.filter(|&id| id > 0);
        k_vndb_id = non_blank_opt(k_vndb_id);
        for &did in &clean_drops {
            if let Ok((d_mins, d_rating, d_review, d_cover, d_tags, d_orig, d_date, d_dev, d_bgm, d_vndb)) =
                tx.query_row(
                    "SELECT playMinutes, rating, COALESCE(review, ''), COALESCE(coverUrl, ''),
                            COALESCE(tags, ''), COALESCE(originalTitle, ''), COALESCE(releaseDate, ''),
                            COALESCE(developer, ''), bangumiId, vndbId
                     FROM games WHERE id = ?1",
                    [did],
                    |r| {
                        Ok((
                            r.get::<_, i64>(0)?,
                            r.get::<_, Option<i64>>(1)?,
                            r.get::<_, String>(2)?,
                            r.get::<_, String>(3)?,
                            r.get::<_, String>(4)?,
                            r.get::<_, String>(5)?,
                            r.get::<_, String>(6)?,
                            r.get::<_, String>(7)?,
                            r.get::<_, Option<i64>>(8)?,
                            r.get::<_, Option<String>>(9)?,
                        ))
                    },
                )
            {
                k_mins = k_mins.max(d_mins);
                if k_rating.filter(|&v| v > 0).is_none() {
                    k_rating = d_rating.filter(|&v| v > 0);
                }
                if d_review.chars().count() > k_review.chars().count() {
                    k_review = d_review;
                }
                if k_cover.trim().is_empty() && !d_cover.trim().is_empty() {
                    k_cover = d_cover;
                }
                k_tags = merge_csv_tag_union(&k_tags, &d_tags);
                if k_orig.trim().is_empty() && !d_orig.trim().is_empty() {
                    k_orig = d_orig;
                }
                if k_date.trim().is_empty() && !d_date.trim().is_empty() {
                    k_date = d_date;
                }
                if k_dev.trim().is_empty() && !d_dev.trim().is_empty() {
                    k_dev = d_dev;
                }
                if k_bgm_id.is_none() {
                    k_bgm_id = d_bgm.filter(|&id| id > 0);
                }
                if k_vndb_id.is_none() {
                    k_vndb_id = non_blank_opt(d_vndb);
                }
            }
            // 同事务内先清空被删条目的唯一外部 ID，避免回收站幽灵占位阻塞主条目移交或后续绑定
            dropped += tx.execute(
                "UPDATE games SET deletedAt = ?1, bangumiId = NULL, vndbId = NULL, updatedAt = ?1 WHERE id = ?2",
                params![now, did],
            )?;
        }
        tx.execute(
            "UPDATE games
             SET playMinutes = ?1, rating = ?2, review = ?3, coverUrl = ?4, tags = ?5,
                 originalTitle = ?6, releaseDate = ?7, developer = ?8, bangumiId = ?9, vndbId = ?10, updatedAt = ?11
             WHERE id = ?12",
            params![
                k_mins, k_rating, k_review, k_cover, k_tags, k_orig, k_date, k_dev, k_bgm_id,
                k_vndb_id, now, keep_id
            ],
        )?;
    } else if kind == "audio" {
        let (mut k_secs, mut k_rating, mut k_review, mut k_cover, mut k_tags, mut k_orig, mut k_code, mut k_url): (
            i64,
            Option<i64>,
            String,
            String,
            String,
            String,
            String,
            String,
        ) = tx.query_row(
            "SELECT listenedSeconds, rating, COALESCE(review, ''), COALESCE(coverUrl, ''),
                    COALESCE(tags, ''), COALESCE(originalTitle, ''), COALESCE(workCode, ''), COALESCE(sourceUrl, '')
             FROM audio_works WHERE id = ?1",
            [keep_id],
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
                ))
            },
        )?;
        for &did in &clean_drops {
            if let Ok((d_secs, d_rating, d_review, d_cover, d_tags, d_orig, d_code, d_url)) =
                tx.query_row(
                    "SELECT listenedSeconds, rating, COALESCE(review, ''), COALESCE(coverUrl, ''),
                            COALESCE(tags, ''), COALESCE(originalTitle, ''), COALESCE(workCode, ''), COALESCE(sourceUrl, '')
                     FROM audio_works WHERE id = ?1",
                    [did],
                    |r| {
                        Ok((
                            r.get::<_, i64>(0)?,
                            r.get::<_, Option<i64>>(1)?,
                            r.get::<_, String>(2)?,
                            r.get::<_, String>(3)?,
                            r.get::<_, String>(4)?,
                            r.get::<_, String>(5)?,
                            r.get::<_, String>(6)?,
                            r.get::<_, String>(7)?,
                        ))
                    },
                )
            {
                k_secs = k_secs.max(d_secs);
                if k_rating.filter(|&v| v > 0).is_none() {
                    k_rating = d_rating.filter(|&v| v > 0);
                }
                if d_review.chars().count() > k_review.chars().count() {
                    k_review = d_review;
                }
                if k_cover.trim().is_empty() && !d_cover.trim().is_empty() {
                    k_cover = d_cover;
                }
                k_tags = merge_csv_tag_union(&k_tags, &d_tags);
                if k_orig.trim().is_empty() && !d_orig.trim().is_empty() {
                    k_orig = d_orig;
                }
                if k_code.trim().is_empty() && !d_code.trim().is_empty() {
                    k_code = d_code;
                }
                if k_url.trim().is_empty() && !d_url.trim().is_empty() {
                    k_url = d_url;
                }
            }
            dropped += tx.execute(
                "UPDATE audio_works SET deletedAt = ?1, updatedAt = ?1 WHERE id = ?2",
                params![now, did],
            )?;
        }
        tx.execute(
            "UPDATE audio_works
             SET listenedSeconds = ?1, rating = ?2, review = ?3, coverUrl = ?4, tags = ?5,
                 originalTitle = ?6, workCode = ?7, sourceUrl = ?8, updatedAt = ?9
             WHERE id = ?10",
            params![k_secs, k_rating, k_review, k_cover, k_tags, k_orig, k_code, k_url, now, keep_id],
        )?;
    } else {
        let (
            mut k_ep,
            mut k_total,
            mut k_rating,
            mut k_review,
            mut k_memo,
            mut k_cover,
            mut k_orig,
            mut k_air_date,
            mut k_studio,
            mut k_media_format,
            mut k_ext_source,
            mut k_ext_id,
            mut k_ext_url,
        ): (
            i64,
            i64,
            Option<i64>,
            String,
            String,
            String,
            Option<String>,
            Option<String>,
            Option<String>,
            Option<String>,
            Option<String>,
            Option<String>,
            Option<String>,
        ) = tx.query_row(
            "SELECT watchedEpisodes, totalEpisodes, rating, COALESCE(review, ''), COALESCE(memo, ''),
                    COALESCE(coverUrl, ''), originalTitle, airDate, studio, mediaFormat,
                    externalSource, externalId, externalUrl
             FROM animes WHERE id = ?1",
            [keep_id],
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
        )?;
        k_orig = non_blank_opt(k_orig);
        k_air_date = non_blank_opt(k_air_date);
        k_studio = non_blank_opt(k_studio);
        k_media_format = non_blank_opt(k_media_format);
        k_ext_source = non_blank_opt(k_ext_source);
        k_ext_id = non_blank_opt(k_ext_id);
        k_ext_url = non_blank_opt(k_ext_url);

        for &did in &clean_drops {
            // 合并标签取并集，避免仅保留主条目而丢失副条目已有标签
            tx.execute(
                "INSERT OR IGNORE INTO anime_tags (animeId, tagId)
                 SELECT ?1, tagId FROM anime_tags WHERE animeId = ?2",
                params![keep_id, did],
            )?;
            if let Ok((
                d_ep,
                d_total,
                d_rating,
                d_review,
                d_memo,
                d_cover,
                d_orig,
                d_air_date,
                d_studio,
                d_media_format,
                d_ext_source,
                d_ext_id,
                d_ext_url,
            )) = tx.query_row(
                "SELECT watchedEpisodes, totalEpisodes, rating, COALESCE(review, ''), COALESCE(memo, ''),
                        COALESCE(coverUrl, ''), originalTitle, airDate, studio, mediaFormat,
                        externalSource, externalId, externalUrl
                 FROM animes WHERE id = ?1",
                [did],
                |r| {
                    Ok((
                        r.get::<_, i64>(0)?,
                        r.get::<_, i64>(1)?,
                        r.get::<_, Option<i64>>(2)?,
                        r.get::<_, String>(3)?,
                        r.get::<_, String>(4)?,
                        r.get::<_, String>(5)?,
                        r.get::<_, Option<String>>(6)?,
                        r.get::<_, Option<String>>(7)?,
                        r.get::<_, Option<String>>(8)?,
                        r.get::<_, Option<String>>(9)?,
                        r.get::<_, Option<String>>(10)?,
                        r.get::<_, Option<String>>(11)?,
                        r.get::<_, Option<String>>(12)?,
                    ))
                },
            ) {
                k_ep = k_ep.max(d_ep);
                k_total = k_total.max(d_total);
                if k_rating.filter(|&v| v > 0).is_none() {
                    k_rating = d_rating.filter(|&v| v > 0);
                }
                if d_review.chars().count() > k_review.chars().count() {
                    k_review = d_review;
                }
                if d_memo.chars().count() > k_memo.chars().count() {
                    k_memo = d_memo;
                }
                if k_cover.trim().is_empty() && !d_cover.trim().is_empty() {
                    k_cover = d_cover;
                }
                if k_orig.is_none() {
                    k_orig = non_blank_opt(d_orig);
                }
                if k_air_date.is_none() {
                    k_air_date = non_blank_opt(d_air_date);
                }
                if k_studio.is_none() {
                    k_studio = non_blank_opt(d_studio);
                }
                if k_media_format.is_none() {
                    k_media_format = non_blank_opt(d_media_format);
                }
                if k_ext_id.is_none() {
                    if let (Some(src), Some(eid)) = (non_blank_opt(d_ext_source), non_blank_opt(d_ext_id)) {
                        k_ext_source = Some(src);
                        k_ext_id = Some(eid);
                        if k_ext_url.is_none() {
                            k_ext_url = non_blank_opt(d_ext_url);
                        }
                    }
                }
            }
            // 同事务内显式清空被合并条目的 externalSource/externalId/externalUrl，杜绝回收站幽灵占位
            dropped += tx.execute(
                "UPDATE animes
                 SET deletedAt = ?1, externalSource = NULL, externalId = NULL, externalUrl = NULL, updatedAt = ?2
                 WHERE id = ?3",
                params![now, updated_ms, did],
            )?;
        }
        tx.execute(
            "UPDATE animes
             SET watchedEpisodes = ?1, totalEpisodes = ?2, rating = ?3, review = ?4, memo = ?5,
                 coverUrl = ?6, originalTitle = ?7, airDate = ?8, studio = ?9, mediaFormat = ?10,
                 externalSource = ?11, externalId = ?12, externalUrl = ?13, updatedAt = ?14
             WHERE id = ?15",
            params![
                k_ep,
                k_total,
                k_rating,
                k_review,
                k_memo,
                k_cover,
                k_orig,
                k_air_date,
                k_studio,
                k_media_format,
                k_ext_source,
                k_ext_id,
                k_ext_url,
                updated_ms,
                keep_id
            ],
        )?;
    }

    tx.commit()?;
    Ok(dropped)
}
