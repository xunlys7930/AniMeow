use crate::studio_features::{list_characters_manage, list_series_manage, list_tags_manage};
use crate::{Result, StudioError};
use rusqlite::Connection;
use serde_json::{json, Value};

pub fn exec_list_taxonomy(sync_conn: &Connection, args: &Value) -> Result<Value> {
    let entity = args
        .get("entity")
        .and_then(|v| v.as_str())
        .unwrap_or("series");
    let kw = args
        .get("keyword")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty());
    let max_limit = if entity == "character" { 30 } else { 80 };
    let limit = args
        .get("limit")
        .and_then(|v| v.as_u64())
        .unwrap_or(25)
        .clamp(1, max_limit) as usize;
    let offset = args.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;

    match entity {
        "series" => {
            let all = list_series_manage(sync_conn)?;
            let filtered: Vec<_> = all
                .into_iter()
                .filter(|s| {
                    kw.as_ref()
                        .map(|k| {
                            s.name.to_ascii_lowercase().contains(k)
                                || s.members
                                    .iter()
                                    .any(|m| m.title.to_ascii_lowercase().contains(k))
                        })
                        .unwrap_or(true)
                })
                .collect();
            let total = filtered.len();
            let items: Vec<Value> = filtered
                .into_iter()
                .skip(offset)
                .take(limit)
                .map(|s| {
                    json!({
                        "id": s.id,
                        "name": s.name,
                        "memberCount": s.member_count,
                        "sampleMembers": s.members.iter().take(5).map(|m| json!({
                            "kind": m.kind,
                            "id": m.id,
                            "title": m.title,
                            "role": m.series_role,
                        })).collect::<Vec<_>>(),
                    })
                })
                .collect();
            Ok(json!({ "entity": "series", "total": total, "offset": offset, "shown": items.len(),
                "hasMore": offset.saturating_add(items.len()) < total, "items": items }))
        }
        "tag" => {
            let all = list_tags_manage(sync_conn)?;
            let filtered: Vec<_> = all
                .into_iter()
                .filter(|t| {
                    kw.as_ref()
                        .map(|k| t.name.to_ascii_lowercase().contains(k))
                        .unwrap_or(true)
                })
                .collect();
            let total = filtered.len();
            let items: Vec<Value> = filtered
                .into_iter()
                .skip(offset)
                .take(limit)
                .map(|t| {
                    json!({
                        "id": t.id,
                        "name": t.name,
                        "usageCount": t.usage_count,
                        "blocked": t.blocked,
                    })
                })
                .collect();
            Ok(json!({ "entity": "tag", "total": total, "offset": offset, "shown": items.len(),
                "hasMore": offset.saturating_add(items.len()) < total, "items": items }))
        }
        "character" => {
            let all = list_characters_manage(sync_conn)?;
            let filtered: Vec<_> = all
                .into_iter()
                .filter(|c| {
                    kw.as_ref()
                        .map(|k| {
                            c.name.to_ascii_lowercase().contains(k)
                                || c.name_cn.to_ascii_lowercase().contains(k)
                                || c.works
                                    .iter()
                                    .any(|w| w.title.to_ascii_lowercase().contains(k))
                        })
                        .unwrap_or(true)
                })
                .collect();
            let total = filtered.len();
            let work_limit = args
                .get("work_limit")
                .and_then(|v| v.as_u64())
                .unwrap_or(10)
                .clamp(1, 30) as usize;
            let relation_limit = args
                .get("relation_limit")
                .and_then(|v| v.as_u64())
                .unwrap_or(15)
                .clamp(1, 50) as usize;
            let items: Vec<Value> = filtered
                .into_iter()
                .skip(offset)
                .take(limit)
                .map(|c| {
                    json!({
                        "id": c.id,
                        "name": c.name,
                        "nameCn": c.name_cn,
                        "bgmId": c.bgm_id,
                        "imageUrl": if c.image_url.trim().is_empty() { Value::Null } else { json!(c.image_url.trim()) },
                        "hasImage": !c.image_url.trim().is_empty(),
                        "hasSummary": !c.summary.trim().is_empty(),
                        "hasReview": !c.review.trim().is_empty(),
                        "tags": c.tags,
                        "workTotal": c.works.len(),
                        "relationTotal": c.relations.len(),
                        "works": c.works.iter().take(work_limit).map(|w| json!({
                            "animeId": w.anime_id,
                            "title": w.title,
                            "role": w.role_name,
                            "voiceActor": w.voice_actor,
                        })).collect::<Vec<_>>(),
                        "relations": c.relations.iter().take(relation_limit).map(|r| json!({
                            "id": r.id,
                            "source": r.source_name,
                            "target": r.target_name,
                            "type": r.relation_type,
                        })).collect::<Vec<_>>(),
                    })
                })
                .collect();
            Ok(json!({ "entity": "character", "total": total, "offset": offset, "shown": items.len(),
                "hasMore": offset.saturating_add(items.len()) < total, "items": items }))
        }
        "status" => {
            let all = crate::taxonomy::list_watch_statuses(sync_conn)?;
            let filtered: Vec<_> = all
                .into_iter()
                .filter(|s| {
                    kw.as_ref()
                        .map(|k| s.name.to_ascii_lowercase().contains(k))
                        .unwrap_or(true)
                })
                .collect();
            let total = filtered.len();
            let items: Vec<Value> = filtered
                .into_iter()
                .skip(offset)
                .take(limit)
                .map(|s| {
                    json!({
                        "id": s.id,
                        "name": s.name,
                        "sortOrder": s.sort_order,
                        "usageCount": s.usage_count,
                    })
                })
                .collect();
            Ok(json!({
                "entity": "status",
                "total": total,
                "offset": offset,
                "shown": items.len(),
                "hasMore": offset.saturating_add(items.len()) < total,
                "note": "自定义观看/阅读状态适用于动画与书籍（含当前作品数为 0 的状态）。",
                "items": items
            }))
        }
        other => Err(StudioError::InvalidInput(format!(
            "不支持的分类实体类型 `{other}`，仅支持 series / tag / character / status"
        ))),
    }
}
