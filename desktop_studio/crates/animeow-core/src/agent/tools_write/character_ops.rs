use crate::agent::storage::save_proposal_record;
use crate::agent::types::{AgentProposal, ProposalItemDiff, ProposalStatus};
use crate::repository::query_curator_items;
use crate::studio_features::{
    character_id_by_bangumi, delete_character,
    delete_character_relation, link_character_work_with_propagation,
    list_characters_manage, set_character_tags, unlink_character_work, upsert_character,
    upsert_character_relation_with_propagation, read_character_fields, save_character_profile, UpsertCharacterInput,
    UpsertCharacterRelationInput,
};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashSet};
use uuid::Uuid;
use super::common::*;

pub(super) fn character_link_fields<'a>(
    op: &'a Value,
    previous: Option<&'a (Option<String>, Option<String>)>,
) -> (Option<&'a str>, Option<&'a str>) {
    let field = |key, fallback| op.get(key).map_or(fallback, Value::as_str);
    let role = previous.and_then(|(role, _)| role.as_deref());
    let actor = previous.and_then(|(_, actor)| actor.as_deref());
    (field("role_name", role), field("voice_actor", actor))
}

pub(super) fn character_profile_undo(id: i64, before: &Value, after: &Value) -> Value {
    let mut previous = serde_json::Map::new();
    let mut applied = serde_json::Map::new();
    if let Some(fields) = before.as_object() {
        for (field, value) in fields {
            if after[field] != *value {
                previous.insert(field.clone(), value.clone());
                applied.insert(field.clone(), after[field].clone());
            }
        }
    }
    json!({"type": "restore_character_fields", "character_id": id, "previous": previous, "applied": applied})
}

pub fn create_character_mutations_proposal(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let ops = args
        .get("operations")
        .and_then(|v| v.as_array())
        .ok_or_else(|| StudioError::InvalidInput("propose_character_mutations 需要 operations 数组".into()))?;
    if ops.is_empty() {
        return Err(StudioError::InvalidInput("operations 不能为空".into()));
    }
    let items = query_curator_items(sync_conn, local_conn)?;
    let chars = list_characters_manage(sync_conn)?;
    let mut verified_ops = Vec::new();
    let mut diffs = Vec::new();
    let mut affected_works = BTreeMap::<i64, String>::new();

    for (idx, op) in ops.iter().enumerate() {
        let action = op.get("action").and_then(|v| v.as_str()).unwrap_or("").trim();
        match action {
            "upsert_character" => {
                let existing = match op.get("id").and_then(Value::as_i64) {
                    Some(id) => Some(chars.iter().find(|c| c.id == id).ok_or_else(|| {
                        StudioError::InvalidInput(format!("找不到角色 #{id}"))
                    })?),
                    None => None,
                };
                let name = op.get("name").and_then(Value::as_str).map(str::trim)
                    .filter(|name| !name.is_empty())
                    .or_else(|| existing.map(|c| c.name.as_str()))
                    .ok_or_else(|| StudioError::InvalidInput("新建角色需要 name".into()))?;
                let name_cn = op.get("name_cn").map(|value| value.as_str().unwrap_or(""))
                    .or_else(|| existing.map(|c| c.name_cn.as_str())).unwrap_or("");
                let display = if name_cn.trim().is_empty() { name } else { name_cn.trim() };
                let mut vop = op.clone();
                if let Some(aid) = op.get("anime_id").and_then(|v| v.as_i64()) {
                    let item = find_item(&items, None, aid).ok_or_else(|| {
                        StudioError::InvalidInput(format!("作品 anime_id={aid} 不存在"))
                    })?;
                    check_expected_title(op, item)?;
                    vop["_resolvedWorkTitle"] = json!(item.title);
                    affected_works.insert(aid, item.title.clone());
                }
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("角色「{display}」"),
                    action_label: if existing.is_some() { "更新角色档案" } else { "新建角色" }.into(),
                    before: existing
                        .map(|c| format!("已有角色 #{}", c.id))
                        .unwrap_or_else(|| "新建档案".into()),
                    after: if let Some(aid) = op.get("anime_id").and_then(|v| v.as_i64()) {
                        let wtitle = affected_works.get(&aid).map(String::as_str).unwrap_or("");
                        format!("保存角色「{display}」并关联《{wtitle}》(#{aid})")
                    } else {
                        format!("保存角色「{display}」")
                    },
                });
            }
            "link_work" => {
                let anime_id = op
                    .get("anime_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("link_work 缺少 anime_id".into()))?;
                let item = find_item(&items, None, anime_id).ok_or_else(|| {
                    StudioError::InvalidInput(format!("作品 anime_id={anime_id} 不存在"))
                })?;
                check_expected_title(op, item)?;
                let char_label = op
                    .get("character_name")
                    .and_then(|v| v.as_str())
                    .map(str::to_string)
                    .or_else(|| {
                        op.get("character_id")
                            .and_then(|v| v.as_i64())
                            .and_then(|cid| chars.iter().find(|c| c.id == cid))
                            .map(|c| if c.name_cn.is_empty() { c.name.clone() } else { c.name_cn.clone() })
                    })
                    .unwrap_or_else(|| "指定角色".into());
                let role = op.get("role_name").and_then(|v| v.as_str()).unwrap_or("出场");
                let mut vop = op.clone();
                vop["_resolvedWorkTitle"] = json!(item.title);
                affected_works.insert(anime_id, item.title.clone());
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("角色「{char_label}」↔ 《{}》(#{anime_id})", item.title),
                    action_label: "绑定出场作品".into(),
                    before: "未关联或更新定位".into(),
                    after: format!("定位：{role}"),
                });
            }
            "unlink_work" => {
                let anime_id = op
                    .get("anime_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("unlink_work 缺少 anime_id".into()))?;
                let item = find_item(&items, None, anime_id).ok_or_else(|| {
                    StudioError::InvalidInput(format!("作品 anime_id={anime_id} 不存在"))
                })?;
                check_expected_title(op, item)?;
                let cid = resolve_character_id_by_name_or_id(
                    sync_conn,
                    op.get("character_id").and_then(|v| v.as_i64()),
                    op.get("character_name").and_then(|v| v.as_str()),
                )?;
                let c = chars.iter().find(|x| x.id == cid).ok_or_else(|| {
                    StudioError::InvalidInput(format!("character_id={cid} 不存在"))
                })?;
                let linked = c.works.iter().find(|w| w.anime_id == anime_id);
                if linked.is_none() {
                    return Err(StudioError::InvalidInput(format!(
                        "角色「{}」(#{cid}) 当前未关联作品《{}》(#{anime_id})。",
                        if c.name_cn.is_empty() { &c.name } else { &c.name_cn },
                        item.title
                    )));
                }
                let char_label = if c.name_cn.is_empty() { &c.name } else { &c.name_cn };
                let old_role = linked
                    .map(|w| w.role_name.as_str())
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or("出场");
                let mut vop = op.clone();
                vop["character_id"] = json!(cid);
                vop["_resolvedWorkTitle"] = json!(item.title);
                affected_works.insert(anime_id, item.title.clone());
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("角色「{char_label}」× 《{}》(#{anime_id})", item.title),
                    action_label: "解除作品关联".into(),
                    before: format!("已关联（定位：{old_role}）"),
                    after: "解除关联（可撤销恢复）".into(),
                });
            }
            "upsert_relation" => {
                let src_label = op
                    .get("source_name")
                    .and_then(|v| v.as_str())
                    .map(str::to_string)
                    .or_else(|| {
                        op.get("source_character_id")
                            .and_then(|v| v.as_i64())
                            .and_then(|cid| chars.iter().find(|c| c.id == cid))
                            .map(|c| if c.name_cn.is_empty() { c.name.clone() } else { c.name_cn.clone() })
                    })
                    .ok_or_else(|| StudioError::InvalidInput("upsert_relation 缺少源角色标识".into()))?;
                let dst_label = op
                    .get("target_name")
                    .and_then(|v| v.as_str())
                    .map(str::to_string)
                    .or_else(|| {
                        op.get("target_character_id")
                            .and_then(|v| v.as_i64())
                            .and_then(|cid| chars.iter().find(|c| c.id == cid))
                            .map(|c| if c.name_cn.is_empty() { c.name.clone() } else { c.name_cn.clone() })
                    })
                    .ok_or_else(|| StudioError::InvalidInput("upsert_relation 缺少目标角色标识".into()))?;
                let rel_type = op
                    .get("relation_type")
                    .and_then(|v| v.as_str())
                    .unwrap_or("关联");
                verified_ops.push(op.clone());
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("{src_label} ↔ {dst_label}"),
                    action_label: "建立角色关系".into(),
                    before: "新增或更新关系连线".into(),
                    after: format!("关系：{rel_type}"),
                });
            }
            "delete_relation" => {
                let rel_id_opt = op
                    .get("relation_id")
                    .or_else(|| op.get("id"))
                    .and_then(|v| v.as_i64())
                    .filter(|&id| id > 0);
                let resolved_rel: Option<(i64, i64, i64, String)> = if let Some(rid) = rel_id_opt {
                    sync_conn
                        .query_row(
                            "SELECT id, sourceCharacterId, targetCharacterId, COALESCE(relationType, '关联')
                             FROM character_relations WHERE id = ?1",
                            [rid],
                            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                        )
                        .optional()?
                } else {
                    let src_id = resolve_character_id_by_name_or_id(
                        sync_conn,
                        op.get("source_character_id").and_then(|v| v.as_i64()),
                        op.get("source_name").and_then(|v| v.as_str()),
                    )?;
                    let dst_id = resolve_character_id_by_name_or_id(
                        sync_conn,
                        op.get("target_character_id").and_then(|v| v.as_i64()),
                        op.get("target_name").and_then(|v| v.as_str()),
                    )?;
                    let rtype = op
                        .get("relation_type")
                        .and_then(|v| v.as_str())
                        .map(str::trim)
                        .filter(|s| !s.is_empty());
                    sync_conn
                        .query_row(
                            "SELECT id, sourceCharacterId, targetCharacterId, COALESCE(relationType, '关联')
                             FROM character_relations
                             WHERE ((sourceCharacterId = ?1 AND targetCharacterId = ?2)
                                 OR (sourceCharacterId = ?2 AND targetCharacterId = ?1))
                               AND (?3 IS NULL OR relationType = ?3)
                             LIMIT 1",
                            params![src_id, dst_id, rtype],
                            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                        )
                        .optional()?
                };
                let (rid, sid, tid, rtype) = resolved_rel.ok_or_else(|| {
                    StudioError::InvalidInput("delete_relation 未找到匹配的人物关系记录。".into())
                })?;
                let name_of = |cid: i64| -> String {
                    chars
                        .iter()
                        .find(|c| c.id == cid)
                        .map(|c| if c.name_cn.is_empty() { c.name.clone() } else { c.name_cn.clone() })
                        .unwrap_or_else(|| format!("#{cid}"))
                };
                let mut vop = op.clone();
                vop["relation_id"] = json!(rid);
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("{} ↔ {}（关系 #{rid}）", name_of(sid), name_of(tid)),
                    action_label: "删除角色关系".into(),
                    before: format!("关系：{rtype}"),
                    after: "删除该关系（可撤销恢复）".into(),
                });
            }
            "delete_character" => {
                let cid = resolve_character_id_by_name_or_id(
                    sync_conn,
                    op.get("character_id").or_else(|| op.get("id")).and_then(|v| v.as_i64()),
                    op.get("character_name").or_else(|| op.get("name")).and_then(|v| v.as_str()),
                )?;
                let c = chars.iter().find(|x| x.id == cid).ok_or_else(|| {
                    StudioError::InvalidInput(format!("character_id={cid} 不存在"))
                })?;
                let char_label = if c.name_cn.is_empty() { &c.name } else { &c.name_cn };
                let mut vop = op.clone();
                vop["character_id"] = json!(cid);
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("角色「{char_label}」(#{cid})"),
                    action_label: "删除角色".into(),
                    before: format!("已关联 {} 部作品 · {} 条关系", c.works.len(), c.relations.len()),
                    after: "删除角色及其关联/关系（支持一键撤销完整还原）".into(),
                });
            }
            "set_tags" => {
                let cid = op
                    .get("character_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("set_tags 缺少 character_id".into()))?;
                let c = chars.iter().find(|x| x.id == cid).ok_or_else(|| {
                    StudioError::InvalidInput(format!("character_id={cid} 不存在"))
                })?;
                let new_tags: Vec<String> = op
                    .get("tags")
                    .and_then(|v| v.as_array())
                    .map(|arr| {
                        arr.iter()
                            .filter_map(|x| x.as_str().map(str::trim))
                            .filter(|s| !s.is_empty())
                            .map(str::to_string)
                            .collect()
                    })
                    .unwrap_or_default();
                verified_ops.push(op.clone());
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!(
                        "角色「{}」",
                        if c.name_cn.is_empty() { &c.name } else { &c.name_cn }
                    ),
                    action_label: "设置角色标签".into(),
                    before: format!("[{}]", c.tags.join(", ")),
                    after: format!("[{}]", new_tags.join(", ")),
                });
            }
            other => {
                return Err(StudioError::InvalidInput(format!(
                    "不支持的角色变更动作 `{other}`，可选 upsert_character / link_work / unlink_work / upsert_relation / delete_relation / delete_character / set_tags"
                )));
            }
        }
    }

    let base_summary = args
        .get("reason")
        .and_then(|v| v.as_str())
        .unwrap_or("智能体生成的角色及人物关系写入方案")
        .trim()
        .to_string();
    let final_summary = if affected_works.is_empty() {
        base_summary
    } else {
        let works_text: Vec<String> = affected_works
            .iter()
            .map(|(aid, wtitle)| format!("《{wtitle}》(#{aid})"))
            .collect();
        format!("{base_summary}｜涉及关联作品：{}", works_text.join("、"))
    };

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "character_mutations".into(),
        title: args
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("角色与关系建档方案")
            .to_string(),
        summary: final_summary,
        status: ProposalStatus::Pending,
        ops: Value::Array(verified_ops),
        diffs,
        can_revert: false,
        applied_count: None,
        applied_indices: None,
        last_attempt_failed: false,
        last_error: None,
        batch_group_id: None,
        overlap_warnings: Vec::new(),
        created_at: Utc::now().to_rfc3339(),
        applied_at: None,
    };
    save_proposal_record(local_conn, &proposal, None)?;
    Ok(proposal)
}

pub(super) fn resolve_character_id_by_name_or_id(
    sync_conn: &Connection,
    id: Option<i64>,
    name: Option<&str>,
) -> Result<i64> {
    if let Some(cid) = id {
        return Ok(cid);
    }
    let Some(n) = name.map(str::trim).filter(|s| !s.is_empty()) else {
        return Err(StudioError::InvalidInput("缺少角色 ID 或名称".into()));
    };
    let chars = list_characters_manage(sync_conn)?;
    if let Some(found) = chars
        .iter()
        .find(|c| c.name.eq_ignore_ascii_case(n) || c.name_cn.eq_ignore_ascii_case(n))
    {
        return Ok(found.id);
    }
    // 找不到时自动创建一个基础角色节点，保证多步提案内“先建角色再建关系”顺畅执行
    upsert_character(
        sync_conn,
        &UpsertCharacterInput {
            id: None,
            bgm_id: None,
            anilist_id: None,
            name: n.to_string(),
            name_cn: Some(n.to_string()),
            image_url: None,
            summary: None,
            gender: None,
            birth_month: None,
            birth_day: None,
            blood_type: None,
            rating: None,
            review: None,
        },
    )
}

pub(super) fn commit_character_mutations(
    sync_conn: &mut Connection,
    _local_conn: &Connection,
    ops: &[Value],
    selected: Option<&HashSet<usize>>,
    acc: &mut super::tx::CommitAccumulator,
) -> Result<()> {
            for (idx, op) in ops.iter().enumerate() {
                if let Some(ref sel) = selected {
                    if !sel.contains(&idx) {
                        continue;
                    }
                }
                let action = op.get("action").and_then(|v| v.as_str()).unwrap_or("");
                match action {
                    "upsert_character" => {
                        let existing_id = op.get("id").and_then(Value::as_i64);
                        let found_id = match (existing_id, op.get("bgm_id").and_then(Value::as_i64)) {
                            (Some(id), _) => Some(id),
                            (None, Some(bgm_id)) if bgm_id > 0 => character_id_by_bangumi(sync_conn, bgm_id)?,
                            _ => None,
                        };
                        let before = found_id.map(|id| read_character_fields(sync_conn, id)).transpose()?;
                        let is_new = before.is_none();
                        let input = UpsertCharacterInput {
                            id: existing_id,
                            bgm_id: op.get("bgm_id").and_then(|v| v.as_i64()),
                            anilist_id: op.get("anilist_id").and_then(|v| v.as_i64()),
                            name: op.get("name").and_then(|v| v.as_str()).unwrap_or("").into(),
                            name_cn: op.get("name_cn").and_then(|v| v.as_str()).map(str::to_string),
                            image_url: op.get("image_url").and_then(|v| v.as_str()).map(str::to_string),
                            summary: op.get("summary").and_then(|v| v.as_str()).map(str::to_string),
                            gender: op.get("gender").and_then(|v| v.as_str()).map(str::to_string),
                            birth_month: op.get("birth_month").and_then(|v| v.as_i64()),
                            birth_day: op.get("birth_day").and_then(|v| v.as_i64()),
                            blood_type: op.get("blood_type").and_then(|v| v.as_str()).map(str::to_string),
                            rating: op.get("rating").and_then(|v| v.as_i64()),
                            review: op.get("review").and_then(|v| v.as_str()).map(str::to_string),
                        };
                        let cid = save_character_profile(sync_conn, &input, Some(op))?;
                        if let Some(before) = before {
                            let after = read_character_fields(sync_conn, cid)?;
                            acc.rollback_ops.push(character_profile_undo(cid, &before, &after));
                        } else {
                            acc.rollback_ops.push(json!({ "type": "delete_character", "character_id": cid }));
                        }
                        if let Some(aid) = op.get("anime_id").and_then(|v| v.as_i64()) {
                            let prev_link: Option<(Option<String>, Option<String>)> = sync_conn
                                .query_row(
                                    "SELECT roleName, voiceActor FROM anime_characters WHERE animeId = ?1 AND characterId = ?2",
                                    params![aid, cid],
                                    |r| Ok((r.get(0)?, r.get(1)?)),
                                )
                                .optional()?;
                            let (role, va) = character_link_fields(op, prev_link.as_ref());
                            link_character_work_with_propagation(sync_conn, cid, aid, role, va, false)?;
                            if let Some((old_role, old_va)) = prev_link {
                                acc.rollback_ops.push(json!({
                                    "type": "relink_work",
                                    "character_id": cid,
                                    "anime_id": aid,
                                    "role_name": old_role,
                                    "voice_actor": old_va,
                                }));
                            } else if !is_new {
                                acc.rollback_ops.push(json!({ "type": "unlink_work", "character_id": cid, "anime_id": aid }));
                            }
                        }
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "link_work" => {
                        let cid = resolve_character_id_by_name_or_id(
                            sync_conn,
                            op.get("character_id").and_then(|v| v.as_i64()),
                            op.get("character_name").and_then(|v| v.as_str()),
                        )?;
                        let aid = op.get("anime_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let prev_link: Option<(Option<String>, Option<String>)> = sync_conn
                            .query_row(
                                "SELECT roleName, voiceActor FROM anime_characters WHERE animeId = ?1 AND characterId = ?2",
                                params![aid, cid],
                                |r| Ok((r.get(0)?, r.get(1)?)),
                            )
                            .optional()?;
                        // 提案提交禁用静默「暂定」扩散，保证预览里列了几条就只写几条
                        let (role, va) = character_link_fields(op, prev_link.as_ref());
                        link_character_work_with_propagation(sync_conn, cid, aid, role, va, false)?;
                        if let Some((old_role, old_va)) = prev_link {
                            acc.rollback_ops.push(json!({
                                "type": "relink_work",
                                "character_id": cid,
                                "anime_id": aid,
                                "role_name": old_role,
                                "voice_actor": old_va,
                            }));
                        } else {
                            acc.rollback_ops.push(json!({ "type": "unlink_work", "character_id": cid, "anime_id": aid }));
                        }
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "unlink_work" => {
                        let cid = resolve_character_id_by_name_or_id(
                            sync_conn,
                            op.get("character_id").and_then(|v| v.as_i64()),
                            op.get("character_name").and_then(|v| v.as_str()),
                        )?;
                        let aid = op.get("anime_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let prev_link: Option<(Option<String>, Option<String>)> = sync_conn
                            .query_row(
                                "SELECT roleName, voiceActor FROM anime_characters WHERE animeId = ?1 AND characterId = ?2",
                                params![aid, cid],
                                |r| Ok((r.get(0)?, r.get(1)?)),
                            )
                            .optional()?;
                        unlink_character_work(sync_conn, cid, aid)?;
                        if let Some((old_role, old_va)) = prev_link {
                            acc.rollback_ops.push(json!({
                                "type": "relink_work",
                                "character_id": cid,
                                "anime_id": aid,
                                "role_name": old_role,
                                "voice_actor": old_va,
                            }));
                        }
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "upsert_relation" => {
                        let src_id = resolve_character_id_by_name_or_id(
                            sync_conn,
                            op.get("source_character_id").and_then(|v| v.as_i64()),
                            op.get("source_name").and_then(|v| v.as_str()),
                        )?;
                        let dst_id = resolve_character_id_by_name_or_id(
                            sync_conn,
                            op.get("target_character_id").and_then(|v| v.as_i64()),
                            op.get("target_name").and_then(|v| v.as_str()),
                        )?;
                        let explicit_rel_id = op.get("id").and_then(|v| v.as_i64());
                        let prev_rel: Option<Value> = if let Some(erid) = explicit_rel_id {
                            sync_conn
                                .query_row(
                                    "SELECT id, sourceCharacterId, targetCharacterId, relationType,
                                            sourceRole, targetRole, note, strength
                                     FROM character_relations WHERE id = ?1",
                                    [erid],
                                    |r| {
                                        Ok(json!({
                                            "id": r.get::<_, i64>(0)?,
                                            "source_character_id": r.get::<_, i64>(1)?,
                                            "target_character_id": r.get::<_, i64>(2)?,
                                            "relation_type": r.get::<_, String>(3)?,
                                            "source_role": r.get::<_, Option<String>>(4)?,
                                            "target_role": r.get::<_, Option<String>>(5)?,
                                            "note": r.get::<_, Option<String>>(6)?,
                                            "strength": r.get::<_, Option<i64>>(7)?,
                                        }))
                                    },
                                )
                                .optional()?
                        } else {
                            None
                        };
                        if explicit_rel_id.is_some() && prev_rel.is_none() {
                            return Err(StudioError::InvalidInput("待修改的角色关系已不存在。".into()));
                        }
                        let field = |key: &str| op.get(key).or_else(|| prev_rel.as_ref().and_then(|old| old.get(key)));
                        // 提案提交禁用静默「暂定」跨作品扩散
                        let rel_id = upsert_character_relation_with_propagation(
                            sync_conn,
                            &UpsertCharacterRelationInput {
                                id: explicit_rel_id,
                                source_character_id: src_id,
                                target_character_id: dst_id,
                                relation_type: field("relation_type")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("关联")
                                    .into(),
                                source_role: field("source_role").and_then(|v| v.as_str()).map(str::to_string),
                                target_role: field("target_role").and_then(|v| v.as_str()).map(str::to_string),
                                note: field("note").and_then(|v| v.as_str()).map(str::to_string),
                                strength: field("strength").and_then(|v| v.as_i64()),
                            },
                            false,
                        )?;
                        if let Some(prev) = prev_rel {
                            acc.rollback_ops.push(json!({ "type": "restore_relation_exact", "relation": prev }));
                        } else {
                            acc.rollback_ops.push(json!({ "type": "delete_relation", "relation_id": rel_id }));
                        }
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "delete_relation" => {
                        let rid = op
                            .get("relation_id")
                            .or_else(|| op.get("id"))
                            .and_then(|v| v.as_i64())
                            .unwrap_or(0);
                        let snapshot: Option<Value> = sync_conn
                            .query_row(
                                "SELECT id, sourceCharacterId, targetCharacterId, relationType,
                                        sourceRole, targetRole, note, strength
                                 FROM character_relations WHERE id = ?1",
                                [rid],
                                |r| {
                                    Ok(json!({
                                        "id": r.get::<_, i64>(0)?,
                                        "source_character_id": r.get::<_, i64>(1)?,
                                        "target_character_id": r.get::<_, i64>(2)?,
                                        "relation_type": r.get::<_, String>(3)?,
                                        "source_role": r.get::<_, Option<String>>(4)?,
                                        "target_role": r.get::<_, Option<String>>(5)?,
                                        "note": r.get::<_, Option<String>>(6)?,
                                        "strength": r.get::<_, Option<i64>>(7)?,
                                    }))
                                },
                            )
                            .optional()?;
                        delete_character_relation(sync_conn, rid)?;
                        if let Some(snap) = snapshot {
                            acc.rollback_ops.push(json!({
                                "type": "restore_relation",
                                "relation": snap,
                            }));
                        }
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "delete_character" => {
                        let cid = resolve_character_id_by_name_or_id(
                            sync_conn,
                            op.get("character_id").or_else(|| op.get("id")).and_then(|v| v.as_i64()),
                            op.get("character_name").or_else(|| op.get("name")).and_then(|v| v.as_str()),
                        )?;
                        let char_snap: Option<Value> = sync_conn
                            .query_row(
                                "SELECT id, bgmId, name, nameCn, imageUrl, summary, gender,
                                        birthMonth, birthDay, bloodType, rating, review
                                 FROM characters WHERE id = ?1",
                                [cid],
                                |r| {
                                    Ok(json!({
                                        "id": r.get::<_, i64>(0)?,
                                        "bgm_id": r.get::<_, Option<i64>>(1)?,
                                        "name": r.get::<_, String>(2)?,
                                        "name_cn": r.get::<_, Option<String>>(3)?,
                                        "image_url": r.get::<_, Option<String>>(4)?,
                                        "summary": r.get::<_, Option<String>>(5)?,
                                        "gender": r.get::<_, Option<String>>(6)?,
                                        "birth_month": r.get::<_, Option<i64>>(7)?,
                                        "birth_day": r.get::<_, Option<i64>>(8)?,
                                        "blood_type": r.get::<_, Option<String>>(9)?,
                                        "rating": r.get::<_, Option<i64>>(10)?,
                                        "review": r.get::<_, Option<String>>(11)?,
                                    }))
                                },
                            )
                            .optional()?;
                        let mut work_links = Vec::<Value>::new();
                        {
                            let mut stmt = sync_conn.prepare(
                                "SELECT animeId, roleName, voiceActor FROM anime_characters WHERE characterId = ?1",
                            )?;
                            let rows = stmt.query_map([cid], |r| {
                                Ok(json!({
                                    "anime_id": r.get::<_, i64>(0)?,
                                    "role_name": r.get::<_, Option<String>>(1)?,
                                    "voice_actor": r.get::<_, Option<String>>(2)?,
                                }))
                            })?;
                            for row in rows {
                                work_links.push(row?);
                            }
                        }
                        let mut rel_snaps = Vec::<Value>::new();
                        {
                            let mut stmt = sync_conn.prepare(
                                "SELECT sourceCharacterId, targetCharacterId, relationType, sourceRole, targetRole, note, strength
                                 FROM character_relations WHERE sourceCharacterId = ?1 OR targetCharacterId = ?1",
                            )?;
                            let rows = stmt.query_map([cid], |r| {
                                Ok(json!({
                                    "source_character_id": r.get::<_, i64>(0)?,
                                    "target_character_id": r.get::<_, i64>(1)?,
                                    "relation_type": r.get::<_, String>(2)?,
                                    "source_role": r.get::<_, Option<String>>(3)?,
                                    "target_role": r.get::<_, Option<String>>(4)?,
                                    "note": r.get::<_, Option<String>>(5)?,
                                    "strength": r.get::<_, Option<i64>>(6)?,
                                }))
                            })?;
                            for row in rows {
                                rel_snaps.push(row?);
                            }
                        }
                        let mut tag_names_vec = Vec::<String>::new();
                        {
                            let mut stmt = sync_conn.prepare(
                                "SELECT ct.name FROM character_tags ct
                                 JOIN character_tag_links ctl ON ctl.tagId = ct.id
                                 WHERE ctl.characterId = ?1",
                            )?;
                            let rows = stmt.query_map([cid], |r| r.get::<_, String>(0))?;
                            for t in rows {
                                tag_names_vec.push(t?);
                            }
                        }
                        delete_character(sync_conn, cid)?;
                        if let Some(cs) = char_snap {
                            acc.rollback_ops.push(json!({
                                "type": "restore_character",
                                "character": cs,
                                "works": work_links,
                                "relations": rel_snaps,
                                "tags": tag_names_vec,
                            }));
                        } else {
                            acc.all_reversible = false;
                        }
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "set_tags" => {
                        let cid = op.get("character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let mut prev_tags = Vec::<String>::new();
                        {
                            let mut stmt = sync_conn.prepare(
                                "SELECT ct.name FROM character_tags ct
                                 JOIN character_tag_links ctl ON ctl.tagId = ct.id
                                 WHERE ctl.characterId = ?1",
                            )?;
                            let rows = stmt.query_map([cid], |r| r.get::<_, String>(0))?;
                            for t in rows {
                                prev_tags.push(t?);
                            }
                        }
                        let new_tags: Vec<String> = op
                            .get("tags")
                            .and_then(|v| v.as_array())
                            .map(|arr| {
                                arr.iter()
                                    .filter_map(|x| x.as_str().map(str::trim))
                                    .filter(|s| !s.is_empty())
                                    .map(str::to_string)
                                    .collect()
                            })
                            .unwrap_or_default();
                        set_character_tags(sync_conn, cid, &new_tags)?;
                        acc.rollback_ops.push(json!({
                            "type": "restore_character_tags",
                            "character_id": cid,
                            "tags": prev_tags,
                        }));
                        acc.changed_domains.insert("characters".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    _ => {}
                }
            }
    Ok(())
}
