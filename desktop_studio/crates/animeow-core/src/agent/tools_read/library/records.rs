use super::super::covers::inspect_cover_metadata;
use super::super::{format_progress_for_ai_with_unit, infer_work_type, is_movie_work};
use super::{character_count, infer_personal_score_source};
use crate::agent::registry::ARTIFACT_SPILL_THRESHOLD_CHARS;
use crate::repository::{resolve_effective_progress, CuratorItem};
use rusqlite::Connection;
use serde_json::{json, Value};
use std::collections::HashMap;

pub fn library_record_page<'a>(
    items: impl Iterator<Item = &'a CuratorItem>,
    total: usize,
    offset: usize,
    limit: usize,
) -> Value {
    library_record_page_with_local(None, items, total, offset, limit, None)
}

pub fn library_record_page_with_local<'a>(
    local_conn: Option<&Connection>,
    items: impl Iterator<Item = &'a CuratorItem>,
    total: usize,
    offset: usize,
    limit: usize,
    character_counts: Option<&HashMap<i64, usize>>,
) -> Value {
    library_record_page_with_options(
        local_conn,
        items,
        total,
        offset,
        limit,
        character_counts,
        false,
    )
}

pub fn library_record_page_with_options<'a>(
    local_conn: Option<&Connection>,
    items: impl Iterator<Item = &'a CuratorItem>,
    total: usize,
    offset: usize,
    limit: usize,
    character_counts: Option<&HashMap<i64, usize>>,
    compact: bool,
) -> Value {
    let score_sources = if compact {
        HashMap::new()
    } else {
        local_conn
            .map(|c| crate::agent::storage::load_field_source_map(c, "personal_score"))
            .unwrap_or_default()
    };
    let mut page = Vec::new();
    let mut chars = 256;
    for item in items.skip(offset).take(limit) {
        let row = if compact {
            library_item_compact_summary(item)
        } else {
            let explicit = score_sources
                .get(&(item.kind.clone(), item.id))
                .map(String::as_str);
            let mut full = library_item_summary_with_source(item, explicit);
            if let Some(counts) = character_counts {
                full["characterCount"] = json!(character_count(item, counts));
            }
            full
        };
        let length = row.to_string().chars().count() + 1;
        if !page.is_empty() && chars + length > ARTIFACT_SPILL_THRESHOLD_CHARS {
            break;
        }
        chars += length;
        page.push(row);
    }
    let shown = page.len();
    let end = offset.saturating_add(shown);
    json!({
        "total": total,
        "offset": offset,
        "shown": shown,
        "compact": compact,
        "coverageNote": "已读取本页，尚需逐条核验",
        "hasMore": end < total,
        "nextOffset": (end < total).then_some(end),
        "items": page,
    })
}

pub fn library_item_compact_summary(it: &CuratorItem) -> Value {
    let (eff_primary, unit) = resolve_effective_progress(it);
    let mut map = serde_json::Map::new();
    map.insert("id".into(), json!(it.id));
    map.insert("kind".into(), json!(it.kind));
    map.insert(
        "title".into(),
        json!(it.title.chars().take(180).collect::<String>()),
    );
    let orig = it.original_title.trim();
    if !orig.is_empty() && orig != it.title.trim() {
        map.insert(
            "originalTitle".into(),
            json!(orig.chars().take(180).collect::<String>()),
        );
    }
    map.insert(
        "status".into(),
        json!(it.status.chars().take(40).collect::<String>()),
    );
    map.insert(
        "progress".into(),
        json!(format_progress_for_ai_with_unit(
            &it.kind,
            eff_primary,
            it.progress_total,
            unit
        )),
    );
    map.insert("workType".into(), json!(infer_work_type(it)));
    let release = it.release_date.trim();
    if !release.is_empty() {
        map.insert(
            "releaseDate".into(),
            json!(release.chars().take(40).collect::<String>()),
        );
    }
    if let Some(series) = it.series_name.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        map.insert(
            "series".into(),
            json!(series.chars().take(80).collect::<String>()),
        );
    }
    if let Some(src) = it.external_source.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        map.insert("externalSource".into(), json!(src));
    }
    if let Some(eid) = it.external_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        map.insert("externalId".into(), json!(eid));
    }
    if let Some(sc) = it.personal_score {
        map.insert("score".into(), json!(sc));
    }
    if let Some(psc) = it.public_score {
        map.insert("publicScore".into(), json!(psc));
    }
    Value::Object(map)
}

pub fn library_item_summary(it: &CuratorItem) -> Value {
    library_item_summary_with_source(it, None)
}

pub fn library_item_summary_with_source(it: &CuratorItem, explicit_score_source: Option<&str>) -> Value {
    let (_, missing_cover) = inspect_cover_metadata(&it.cover_url);
    let score_source = infer_personal_score_source(
        it.personal_score,
        it.public_score,
        explicit_score_source,
    );
    let (eff_primary, unit) = resolve_effective_progress(it);
    let mut obj = json!({
        "id": it.id,
        "kind": it.kind,
        "title": it.title.chars().take(180).collect::<String>(),
        "originalTitle": it.original_title.chars().take(180).collect::<String>(),
        "status": it.status.chars().take(40).collect::<String>(),
        "progress": format_progress_for_ai_with_unit(&it.kind, eff_primary, it.progress_total, unit),
        "progressUnit": unit,
        "workType": infer_work_type(it),
        "progressTotalUnknown": it.kind != "game" && it.progress_total == 0,
        "score": it.personal_score,
        "publicScore": it.public_score,
        "personalScoreSource": score_source,
        "releaseDate": it.release_date.chars().take(40).collect::<String>(),
        "missingCover": missing_cover,
        "series": it.series_name.as_ref().map(|name| name.chars().take(80).collect::<String>()),
        "tags": it.tags.iter().take(6).map(|tag| tag.chars().take(24).collect::<String>()).collect::<Vec<_>>(),
        "mediaFormat": it.media_format.as_ref().map(|name| name.chars().take(40).collect::<String>()),
        "movieFormat": is_movie_work(it),
        "externalSource": it.external_source,
        "externalId": it.external_id,
        "updatedAt": it.last_modified_at,
    });
    if it.kind == "book" {
        if let Some(map) = obj.as_object_mut() {
            map.insert("bookVolumes".into(), json!(it.book_volumes));
            map.insert("bookChapters".into(), json!(it.book_chapters));
        }
    }
    obj
}
