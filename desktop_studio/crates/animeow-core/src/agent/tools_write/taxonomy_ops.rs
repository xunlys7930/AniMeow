use crate::agent::storage::save_proposal_record;
use crate::agent::types::{AgentProposal, ProposalItemDiff, ProposalStatus};
use crate::repository::query_curator_items;
use crate::studio_features::{
    batch_assign_series_with_roles, delete_series, list_series_manage, list_tags_manage, merge_duplicate_group,
    merge_series, merge_tags, purge_unused_tag_by_id, purge_unused_tags_with_snapshot,
    remove_member_from_series, rename_series, rename_tag,
    toggle_tag_blocked, update_series_member_role,
};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{Connection, OptionalExtension};
use serde_json::{json, Value};
use std::collections::HashSet;
use uuid::Uuid;
use super::common::*;

pub fn create_series_mutations_proposal(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let ops = args
        .get("operations")
        .and_then(|v| v.as_array())
        .ok_or_else(|| StudioError::InvalidInput("propose_series_mutations 需要 operations 数组".into()))?;
    if ops.is_empty() {
        return Err(StudioError::InvalidInput("operations 不能为空".into()));
    }

    let items = query_curator_items(sync_conn, local_conn)?;
    let series_list = list_series_manage(sync_conn)?;
    let mut verified_ops = Vec::new();
    let mut diffs = Vec::new();

    for (idx, op) in ops.iter().enumerate() {
        let action = op.get("action").and_then(|v| v.as_str()).unwrap_or("").trim();
        match action {
            "assign_series" => {
                let series_name = op
                    .get("series_name")
                    .and_then(|v| v.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("assign_series 缺少 series_name".into()))?;
                let top_role = op
                    .get("series_role")
                    .or_else(|| op.get("role"))
                    .and_then(|v| v.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty());

                // 同时支持标准 targets 数组（每项可带独立 role）与单部顶层 work_id/kind 简写
                let raw_targets: Vec<Value> = if let Some(arr) = op.get("targets").and_then(|v| v.as_array()) {
                    arr.clone()
                } else if let Some(wid) = op.get("work_id").and_then(|v| v.as_i64()) {
                    let mut single = json!({ "work_id": wid });
                    if let Some(k) = op.get("kind").and_then(|v| v.as_str()) {
                        single["kind"] = json!(k);
                    }
                    if let Some(r) = top_role {
                        single["role"] = json!(r);
                    }
                    vec![single]
                } else {
                    return Err(StudioError::InvalidInput(
                        "assign_series 需要提供 targets 数组（如 [{kind, work_id, role?}]）或单部 work_id".into(),
                    ));
                };

                let mut resolved_names = Vec::new();
                let mut resolved_after_roles = Vec::new();
                let mut resolved_targets = Vec::new();
                for t in &raw_targets {
                    let wid = t.get("work_id").and_then(|v| v.as_i64()).ok_or_else(|| {
                        StudioError::InvalidInput("assign_series target 缺少 work_id".into())
                    })?;
                    let kind = t.get("kind").and_then(|v| v.as_str());
                    let item = resolve_work_by_kind_or_unique(&items, kind, wid)?;
                    let target_role = t
                        .get("role")
                        .or_else(|| t.get("series_role"))
                        .and_then(|v| v.as_str())
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .or(top_role);
                    resolved_names.push(format!(
                        "《{}》({})",
                        item.title,
                        item.series_name.as_deref().unwrap_or("未归类")
                    ));
                    if let Some(r) = target_role {
                        resolved_after_roles.push(format!("《{}》:{r}", item.title));
                    }
                    let mut entry = json!({
                        "kind": item.kind,
                        "work_id": item.id,
                        "_expectedRevision": item_revision(item)?,
                    });
                    if let Some(r) = target_role {
                        entry["role"] = json!(r);
                    }
                    resolved_targets.push(entry);
                }
                if resolved_targets.is_empty() {
                    return Err(StudioError::InvalidInput("assign_series targets 不能为空".into()));
                }
                let mut vop = op.clone();
                vop["targets"] = Value::Array(resolved_targets);
                verified_ops.push(vop);
                let after_text = if resolved_after_roles.is_empty() {
                    format!("统一归入系列「{series_name}」")
                } else {
                    format!(
                        "统一归入系列「{series_name}」（{}）",
                        resolved_after_roles.join("、")
                    )
                };
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("{} 部作品归入「{series_name}」", resolved_names.len()),
                    action_label: "归入系列".into(),
                    before: resolved_names.join("、"),
                    after: after_text,
                });
            }
            "delete_empty_series" => {
                let sid = op["series_id"].as_i64().ok_or_else(|| StudioError::InvalidInput("请选择要删除的空系列。".into()))?;
                let series = series_list.iter().find(|series| series.id == sid && series.member_count == 0)
                    .ok_or_else(|| StudioError::InvalidInput("系列已不存在或还有成员，请先核对成员。".into()))?;
                verified_ops.push(json!({"action": action, "series_id": sid, "expected_name": series.name}));
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("系列「{}」", series.name),
                    action_label: "删除空系列".into(),
                    before: "0 部作品".into(),
                    after: "删除系列记录，保留作品。此操作无法撤销。".into(),
                });
            }
            "rename_series" => {
                let sid = op
                    .get("series_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("rename_series 缺少 series_id".into()))?;
                let new_name = op
                    .get("new_name")
                    .and_then(|v| v.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("rename_series 缺少 new_name".into()))?;
                let s = series_list.iter().find(|x| x.id == sid).ok_or_else(|| {
                    StudioError::InvalidInput(format!("series_id={sid} 不存在"))
                })?;
                let mut vop = op.clone();
                vop["expected_name"] = json!(s.name);
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("系列 #{sid}（{} 部作品）", s.member_count),
                    action_label: "重命名系列".into(),
                    before: s.name.clone(),
                    after: new_name.to_string(),
                });
            }
            "merge_series" => {
                let src_id = op
                    .get("source_series_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("merge_series 缺少 source_series_id".into()))?;
                let dst_id = op
                    .get("target_series_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("merge_series 缺少 target_series_id".into()))?;
                let src = series_list.iter().find(|x| x.id == src_id).ok_or_else(|| {
                    StudioError::InvalidInput(format!("source_series_id={src_id} 不存在"))
                })?;
                let dst = series_list.iter().find(|x| x.id == dst_id).ok_or_else(|| {
                    StudioError::InvalidInput(format!("target_series_id={dst_id} 不存在"))
                })?;
                let mut vop = op.clone();
                vop["expected_source_name"] = json!(src.name);
                vop["expected_target_name"] = json!(dst.name);
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("合并系列「{}」→「{}」", src.name, dst.name),
                    action_label: "合并系列".into(),
                    before: format!("「{}」({}部) + 「{}」({}部)", src.name, src.member_count, dst.name, dst.member_count),
                    after: format!("合并入「{}」", dst.name),
                });
            }
            "update_member_role" => {
                let wid = op
                    .get("work_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("update_member_role 缺少 work_id".into()))?;
                let kind = op.get("kind").and_then(|v| v.as_str());
                let role = op
                    .get("role")
                    .or_else(|| op.get("series_role"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                let item = resolve_work_by_kind_or_unique(&items, kind, wid)?;
                let mut vop = op.clone();
                vop["kind"] = json!(item.kind);
                vop["role"] = json!(role);
                vop["_expectedRevision"] = json!(item_revision(item)?);
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("《{}》", item.title),
                    action_label: "调整系列定位".into(),
                    before: item.series_role.clone().unwrap_or_else(|| "未设置".into()),
                    after: if role.trim().is_empty() { "清除定位".into() } else { role.to_string() },
                });
            }
            "remove_member" => {
                let sid = op
                    .get("series_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("remove_member 缺少 series_id".into()))?;
                let wid = op
                    .get("work_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("remove_member 缺少 work_id".into()))?;
                let kind = op.get("kind").and_then(|v| v.as_str());
                let item = resolve_work_by_kind_or_unique(&items, kind, wid)?;
                let mut vop = op.clone();
                vop["kind"] = json!(item.kind);
                vop["_expectedRevision"] = json!(item_revision(item)?);
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("《{}》", item.title),
                    action_label: "移出系列".into(),
                    before: item.series_name.clone().unwrap_or_else(|| format!("系列 #{sid}")),
                    after: "设为未归类".into(),
                });
            }
            other => {
                return Err(StudioError::InvalidInput(format!(
                    "不支持的系列操作 `{other}`"
                )));
            }
        }
    }

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "series_mutations".into(),
        title: args
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("系列整理方案")
            .to_string(),
        summary: args
            .get("reason")
            .and_then(|v| v.as_str())
            .unwrap_or("智能体生成的系列归并与调整方案")
            .to_string(),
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

pub fn create_tag_mutations_proposal(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let ops = args
        .get("operations")
        .and_then(|v| v.as_array())
        .ok_or_else(|| StudioError::InvalidInput("propose_tag_mutations 需要 operations 数组".into()))?;
    if ops.is_empty() {
        return Err(StudioError::InvalidInput("operations 不能为空".into()));
    }
    let tags = list_tags_manage(sync_conn)?;
    let mut verified_ops = Vec::new();
    let mut diffs = Vec::new();
    let mut seen_purge_ids = HashSet::<i64>::new();

    for op in ops.iter() {
        let action = op.get("action").and_then(|v| v.as_str()).unwrap_or("").trim();
        match action {
            "rename_tag" => {
                let tid = op.get("tag_id").and_then(|v| v.as_i64()).ok_or_else(|| {
                    StudioError::InvalidInput("rename_tag 缺少 tag_id".into())
                })?;
                let new_name = op
                    .get("new_name")
                    .and_then(|v| v.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("rename_tag 缺少 new_name".into()))?;
                let t = tags.iter().find(|x| x.id == tid).ok_or_else(|| {
                    StudioError::InvalidInput(format!("tag_id={tid} 不存在"))
                })?;
                let next_idx = verified_ops.len();
                verified_ops.push(op.clone());
                diffs.push(ProposalItemDiff {
                    index: next_idx,
                    target_label: format!("标签「{}」（{} 次使用）", t.name, t.usage_count),
                    action_label: "重命名标签".into(),
                    before: t.name.clone(),
                    after: new_name.to_string(),
                });
            }
            "merge_tags" => {
                let src_id = op
                    .get("source_tag_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("merge_tags 缺少 source_tag_id".into()))?;
                let dst_id = op
                    .get("target_tag_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput("merge_tags 缺少 target_tag_id".into()))?;
                let src = tags.iter().find(|x| x.id == src_id).ok_or_else(|| {
                    StudioError::InvalidInput(format!("source_tag_id={src_id} 不存在"))
                })?;
                let dst = tags.iter().find(|x| x.id == dst_id).ok_or_else(|| {
                    StudioError::InvalidInput(format!("target_tag_id={dst_id} 不存在"))
                })?;
                let next_idx = verified_ops.len();
                verified_ops.push(op.clone());
                diffs.push(ProposalItemDiff {
                    index: next_idx,
                    target_label: format!("合并标签「{}」→「{}」", src.name, dst.name),
                    action_label: "合并标签".into(),
                    before: format!("「{}」({}条) + 「{}」({}条)", src.name, src.usage_count, dst.name, dst.usage_count),
                    after: format!("统一合并为「{}」", dst.name),
                });
            }
            "purge_unused_tags" => {
                if let Some(tid) = op.get("tag_id").and_then(|v| v.as_i64()) {
                    let t = tags.iter().find(|x| x.id == tid).ok_or_else(|| {
                        StudioError::InvalidInput(format!("tag_id={tid} 不存在"))
                    })?;
                    if t.usage_count > 0 {
                        return Err(StudioError::InvalidInput(format!(
                            "标签「{}」当前被 {} 部作品使用，不属于 0 使用残留标签。",
                            t.name, t.usage_count
                        )));
                    }
                    if seen_purge_ids.insert(t.id) {
                        let next_idx = verified_ops.len();
                        verified_ops.push(json!({
                            "action": "purge_unused_tags",
                            "tag_id": t.id
                        }));
                        diffs.push(ProposalItemDiff {
                            index: next_idx,
                            target_label: format!("标签「{}」", t.name),
                            action_label: "清理 0 使用标签".into(),
                            before: "0 次使用（残留标签）".into(),
                            after: "清理移除".into(),
                        });
                    }
                } else {
                    for t in tags.iter().filter(|t| t.usage_count == 0) {
                        if seen_purge_ids.insert(t.id) {
                            let next_idx = verified_ops.len();
                            verified_ops.push(json!({
                                "action": "purge_unused_tags",
                                "tag_id": t.id
                            }));
                            diffs.push(ProposalItemDiff {
                                index: next_idx,
                                target_label: format!("标签「{}」", t.name),
                                action_label: "清理 0 使用标签".into(),
                                before: "0 次使用（残留标签）".into(),
                                after: "清理移除".into(),
                            });
                        }
                    }
                }
            }
            "toggle_tag_blocked" => {
                let tid = op.get("tag_id").and_then(|v| v.as_i64()).ok_or_else(|| {
                    StudioError::InvalidInput("toggle_tag_blocked 缺少 tag_id".into())
                })?;
                let blocked = op.get("blocked").and_then(|v| v.as_bool()).unwrap_or(true);
                let t = tags.iter().find(|x| x.id == tid).ok_or_else(|| {
                    StudioError::InvalidInput(format!("tag_id={tid} 不存在"))
                })?;
                let next_idx = verified_ops.len();
                verified_ops.push(op.clone());
                diffs.push(ProposalItemDiff {
                    index: next_idx,
                    target_label: format!("标签「{}」", t.name),
                    action_label: if blocked { "设为屏蔽" } else { "取消屏蔽" }.into(),
                    before: if t.blocked { "已屏蔽" } else { "正常" }.into(),
                    after: if blocked { "已屏蔽" } else { "正常" }.into(),
                });
            }
            other => {
                return Err(StudioError::InvalidInput(format!("不支持的标签操作 `{other}`")));
            }
        }
    }
    if verified_ops.is_empty() {
        return Err(StudioError::InvalidInput(
            "当前没有 0 使用的残留标签，无需清理。".into(),
        ));
    }

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "tag_mutations".into(),
        title: args
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("标签整理方案")
            .to_string(),
        summary: args
            .get("reason")
            .and_then(|v| v.as_str())
            .unwrap_or("智能体生成的标签清理与合并方案")
            .to_string(),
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

pub fn create_merge_duplicates_proposal(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let groups = args
        .get("merges")
        .and_then(|v| v.as_array())
        .ok_or_else(|| StudioError::InvalidInput("propose_merge_duplicates 需要 merges 数组".into()))?;
    if groups.is_empty() {
        return Err(StudioError::InvalidInput("merges 不能为空".into()));
    }
    let items = query_curator_items(sync_conn, local_conn)?;
    let mut verified = Vec::new();
    let mut diffs = Vec::new();

    for (idx, g) in groups.iter().enumerate() {
        let keep_id = g
            .get("keep_id")
            .and_then(|v| v.as_i64())
            .ok_or_else(|| StudioError::InvalidInput("merge 缺少 keep_id".into()))?;
        let kind = g.get("kind").and_then(|v| v.as_str());
        let keep_item = resolve_work_by_kind_or_unique(&items, kind, keep_id)?;
        let drop_ids: Vec<i64> = g
            .get("drop_ids")
            .and_then(|v| v.as_array())
            .map(|arr| arr.iter().filter_map(|v| v.as_i64()).collect())
            .unwrap_or_default();
        let mut drop_labels = Vec::new();
        let mut expected_drop_revs = serde_json::Map::new();
        let mut merged_primary = keep_item.progress_primary;
        let mut merged_total = keep_item.progress_total;
        let mut merged_score = keep_item.personal_score;
        let mut merged_tags: Vec<String> = keep_item.tags.clone();
        let mut merged_tag_set: HashSet<String> = keep_item
            .tags
            .iter()
            .map(|t| t.to_ascii_lowercase())
            .collect();
        let mut merged_ext = keep_item
            .external_id
            .as_ref()
            .map(|eid| format!("{}:{}", keep_item.external_source.as_deref().unwrap_or("ext"), eid));
        let mut dropped_ext_notes = Vec::new();
        let mut merged_memo_len = keep_item.memo.as_deref().map(|s| s.chars().count()).unwrap_or(0);
        let mut memo_from_drop = false;

        for &did in &drop_ids {
            if did == keep_id {
                continue;
            }
            let d = find_item(&items, Some(&keep_item.kind), did).ok_or_else(|| {
                StudioError::InvalidInput(format!("drop_id={did} 不存在"))
            })?;
            expected_drop_revs.insert(did.to_string(), json!(item_revision(d)?));
            merged_primary = merged_primary.max(d.progress_primary);
            merged_total = merged_total.max(d.progress_total);
            if merged_score.is_none() && d.personal_score.is_some() {
                merged_score = d.personal_score;
            }
            for t in &d.tags {
                if merged_tag_set.insert(t.to_ascii_lowercase()) {
                    merged_tags.push(t.clone());
                }
            }
            let d_memo_len = d.memo.as_deref().map(|s| s.chars().count()).unwrap_or(0);
            if d_memo_len > merged_memo_len {
                merged_memo_len = d_memo_len;
                memo_from_drop = true;
            }
            if let Some(ref deid) = d.external_id {
                let d_ext_label = format!("{}:{}", d.external_source.as_deref().unwrap_or("ext"), deid);
                if merged_ext.is_none() {
                    merged_ext = Some(format!("{d_ext_label}(从#{did}移交)"));
                } else {
                    dropped_ext_notes.push(format!("#{did}外链{d_ext_label}清空释放"));
                }
            }
            let d_ext_str = d
                .external_id
                .as_ref()
                .map(|eid| format!("外链:{}:{}", d.external_source.as_deref().unwrap_or("ext"), eid))
                .unwrap_or_else(|| "无外链".into());
            drop_labels.push(format!(
                "《{}》(#{}, 进度:{}, 标签:{}个, {})",
                d.title,
                d.id,
                format_progress_preview(&d.kind, d.progress_primary, d.progress_total),
                d.tags.len(),
                d_ext_str
            ));
        }
        if drop_labels.is_empty() {
            return Err(StudioError::InvalidInput("merge 至少需要一个有效的 drop_id".into()));
        }
        verified.push(json!({
            "kind": keep_item.kind,
            "keep_id": keep_id,
            "keep_title": keep_item.title,
            "drop_ids": drop_ids,
            "_expectedKeepRevision": item_revision(keep_item)?,
            "_expectedDropRevisions": Value::Object(expected_drop_revs),
        }));
        let keep_ext_str = keep_item
            .external_id
            .as_ref()
            .map(|eid| format!("外链:{}:{}", keep_item.external_source.as_deref().unwrap_or("ext"), eid))
            .unwrap_or_else(|| "无外链".into());
        let before_str = format!(
            "主条目 #{}（进度:{}, 评分:{}, 标签:{}个, {}）｜待合并：{}",
            keep_item.id,
            format_progress_preview(&keep_item.kind, keep_item.progress_primary, keep_item.progress_total),
            keep_item.personal_score.map(|s| format!("{s:.1}")).unwrap_or_else(|| "未评".into()),
            keep_item.tags.len(),
            keep_ext_str,
            drop_labels.join("；")
        );
        let mut after_parts = vec![
            format!("进度取较大值:{}", format_progress_preview(&keep_item.kind, merged_primary, merged_total)),
            format!("评分:{}", merged_score.map(|s| format!("{s:.1}")).unwrap_or_else(|| "未评".into())),
            format!("标签取并集({}个):[{}]", merged_tags.len(), merged_tags.iter().take(6).cloned().collect::<Vec<_>>().join(",")),
            format!("外链:{}", merged_ext.unwrap_or_else(|| "无".into())),
        ];
        if memo_from_drop {
            after_parts.push("短评保留较长方".into());
        }
        if !dropped_ext_notes.is_empty() {
            after_parts.push(dropped_ext_notes.join("、"));
        }
        after_parts.push("多余项清空外链后移入回收站（支持一键撤销还原两条记录）".into());
        diffs.push(ProposalItemDiff {
            index: idx,
            target_label: format!("保留《{}》(#{})", keep_item.title, keep_item.id),
            action_label: "合并重复条目".into(),
            before: before_str,
            after: after_parts.join(" · "),
        });
    }

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "merge_duplicates".into(),
        title: args
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("重复条目合并方案")
            .to_string(),
        summary: args
            .get("reason")
            .and_then(|v| v.as_str())
            .unwrap_or("智能体生成的重复作品合并方案")
            .to_string(),
        status: ProposalStatus::Pending,
        ops: Value::Array(verified),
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

pub(super) fn commit_series_mutations(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    ops: &[Value],
    selected: Option<&HashSet<usize>>,
    acc: &mut super::tx::CommitAccumulator,
) -> Result<()> {
            let before_items = query_curator_items(sync_conn, local_conn)?;
            let indexed_items: std::collections::HashMap<_, _> = before_items
                .iter()
                .map(|it| ((it.kind.as_str(), it.id), it))
                .collect();
            for (idx, op) in ops.iter().enumerate() {
                if let Some(ref sel) = selected {
                    if !sel.contains(&idx) {
                        continue;
                    }
                }
                let action = op.get("action").and_then(|v| v.as_str()).unwrap_or("");
                match action {
                    "assign_series" => {
                        let sname = op.get("series_name").and_then(|v| v.as_str()).unwrap_or("");
                        let srole = op
                            .get("series_role")
                            .or_else(|| op.get("role"))
                            .and_then(|v| v.as_str());
                        let raw_targets = op
                            .get("targets")
                            .and_then(|v| v.as_array())
                            .cloned()
                            .unwrap_or_default();
                        let mut targets: Vec<(String, i64, Option<String>)> = Vec::new();
                        let mut prev_map = Vec::new();
                        for t in &raw_targets {
                            let Some(kind) = t.get("kind").and_then(Value::as_str) else { continue; };
                            let Some(wid) = t.get("work_id").and_then(Value::as_i64) else { continue; };
                            let live = indexed_items.get(&(kind, wid)).copied();
                            if let Some(expected_rev) = t.get("_expectedRevision").and_then(Value::as_str) {
                                check_revision(live, Some(expected_rev))?;
                            } else if live.is_none() {
                                return Err(StudioError::InvalidInput("系列目标作品已不存在，请重新生成提案。".into()));
                            }
                            let role = t
                                .get("role")
                                .or_else(|| t.get("series_role"))
                                .and_then(|v| v.as_str())
                                .map(str::trim)
                                .filter(|s| !s.is_empty())
                                .map(str::to_string);
                            if let Some(it) = live {
                                prev_map.push(json!({
                                    "kind": kind,
                                    "work_id": wid,
                                    "prev_series": it.series_name,
                                    "prev_role": it.series_role,
                                }));
                            }
                            targets.push((kind.to_string(), wid, role));
                        }
                        let (series_id, _) =
                            batch_assign_series_with_roles(sync_conn, &targets, sname, srole)?;
                        acc.rollback_ops.push(json!({
                            "type": "restore_series_assignments",
                            "series_id": series_id,
                            "series_name": sname,
                            "entries": prev_map,
                        }));
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("series".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "delete_empty_series" => {
                        let sid = op["series_id"].as_i64().unwrap_or_default();
                        let still_empty = list_series_manage(sync_conn)?.into_iter().any(|series|
                            series.id == sid && series.member_count == 0 && Some(series.name.as_str()) == op["expected_name"].as_str()
                        );
                        if !still_empty {
                            return Err(StudioError::InvalidInput("系列已有变更，请重新核对后生成提案。".into()));
                        }
                        delete_series(sync_conn, sid)?;
                        acc.all_reversible = false;
                        acc.changed_domains.insert("series".into());
                        acc.changed_domains.insert("items".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "rename_series" => {
                        let sid = op.get("series_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let new_name = op.get("new_name").and_then(|v| v.as_str()).unwrap_or("");
                        let old_name: Option<String> = sync_conn
                            .query_row("SELECT name FROM series WHERE id = ?1", [sid], |r| r.get(0))
                            .optional()?;
                        if let Some(exp) = op.get("expected_name").and_then(Value::as_str) {
                            if old_name.as_deref() != Some(exp) {
                                return Err(StudioError::InvalidInput("系列名称已变化或提案已过期，请重新生成后确认。".into()));
                            }
                        }
                        rename_series(sync_conn, sid, new_name)?;
                        if let Some(old) = old_name {
                            acc.rollback_ops.push(json!({ "type": "rename_series", "series_id": sid, "old_name": old }));
                        } else {
                            acc.all_reversible = false;
                        }
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("series".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "merge_series" => {
                        let src = op.get("source_series_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let dst = op.get("target_series_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        if let Some(exp_src) = op.get("expected_source_name").and_then(Value::as_str) {
                            let cur: Option<String> = sync_conn.query_row("SELECT name FROM series WHERE id = ?1", [src], |r| r.get(0)).optional()?;
                            if cur.as_deref() != Some(exp_src) {
                                return Err(StudioError::InvalidInput("源系列已变化或提案已过期，请重新生成后确认。".into()));
                            }
                        }
                        if let Some(exp_dst) = op.get("expected_target_name").and_then(Value::as_str) {
                            let cur: Option<String> = sync_conn.query_row("SELECT name FROM series WHERE id = ?1", [dst], |r| r.get(0)).optional()?;
                            if cur.as_deref() != Some(exp_dst) {
                                return Err(StudioError::InvalidInput("目标系列已变化或提案已过期，请重新生成后确认。".into()));
                            }
                        }
                        merge_series(sync_conn, src, dst)?;
                        acc.all_reversible = false;
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("series".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "update_member_role" => {
                        let kind = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                        let wid = op.get("work_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        if let Some(exp_rev) = op.get("_expectedRevision").and_then(Value::as_str) {
                            check_revision(indexed_items.get(&(kind, wid)).copied(), Some(exp_rev))?;
                        }
                        let sid = op
                            .get("series_id")
                            .and_then(|v| v.as_i64())
                            .or_else(|| {
                                sync_conn
                                    .query_row("SELECT seriesId FROM animes WHERE id = ?1", [wid], |r| r.get::<_, Option<i64>>(0))
                                    .ok()
                                    .flatten()
                            })
                            .unwrap_or(0);
                        let role = op
                            .get("role")
                            .or_else(|| op.get("series_role"))
                            .and_then(|v| v.as_str())
                            .unwrap_or("");
                        update_series_member_role(sync_conn, sid, kind, wid, role)?;
                        acc.all_reversible = false;
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("series".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "remove_member" => {
                        let sid = op.get("series_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let kind = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                        let wid = op.get("work_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        if let Some(exp_rev) = op.get("_expectedRevision").and_then(Value::as_str) {
                            check_revision(indexed_items.get(&(kind, wid)).copied(), Some(exp_rev))?;
                        }
                        remove_member_from_series(sync_conn, sid, kind, wid)?;
                        acc.all_reversible = false;
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("series".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    _ => {}
                }
            }
    Ok(())
}

pub(super) fn commit_tag_mutations(
    sync_conn: &mut Connection,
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
                    "rename_tag" => {
                        let tid = op.get("tag_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let new_name = op.get("new_name").and_then(|v| v.as_str()).unwrap_or("");
                        let old_name: Option<String> = sync_conn
                            .query_row("SELECT name FROM tags WHERE id = ?1", [tid], |r| r.get(0))
                            .ok();
                        rename_tag(sync_conn, tid, new_name)?;
                        if let Some(old) = old_name {
                            acc.rollback_ops.push(json!({ "type": "rename_tag", "tag_id": tid, "old_name": old }));
                        } else {
                            acc.all_reversible = false;
                        }
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("tags".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "merge_tags" => {
                        let src = op.get("source_tag_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let dst = op.get("target_tag_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        merge_tags(sync_conn, src, dst)?;
                        acc.all_reversible = false;
                        acc.changed_domains.insert("items".into());
                        acc.changed_domains.insert("tags".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "purge_unused_tags" => {
                        if let Some(tid) = op.get("tag_id").and_then(|v| v.as_i64()) {
                            if let Some(snap) = purge_unused_tag_by_id(sync_conn, tid)? {
                                acc.rollback_ops.push(json!({
                                    "type": "restore_purged_tag",
                                    "snapshot": snap
                                }));
                            }
                        } else {
                            let snaps = purge_unused_tags_with_snapshot(sync_conn)?;
                            for snap in snaps {
                                acc.rollback_ops.push(json!({
                                    "type": "restore_purged_tag",
                                    "snapshot": snap
                                }));
                            }
                        }
                        acc.changed_domains.insert("tags".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "toggle_tag_blocked" => {
                        let tid = op.get("tag_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let blocked = op.get("blocked").and_then(|v| v.as_bool()).unwrap_or(true);
                        toggle_tag_blocked(sync_conn, tid, blocked)?;
                        acc.rollback_ops.push(json!({ "type": "toggle_tag_blocked", "tag_id": tid, "blocked": !blocked }));
                        acc.changed_domains.insert("tags".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    _ => {}
                }
            }
    Ok(())
}

pub(super) fn commit_merge_duplicates(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    ops: &[Value],
    selected: Option<&HashSet<usize>>,
    acc: &mut super::tx::CommitAccumulator,
) -> Result<()> {
            let live_items = query_curator_items(sync_conn, local_conn)?;
            let indexed_live: std::collections::HashMap<_, _> = live_items
                .iter()
                .map(|it| ((it.kind.as_str(), it.id), it))
                .collect();
            for (idx, op) in ops.iter().enumerate() {
                if let Some(ref sel) = selected {
                    if !sel.contains(&idx) {
                        continue;
                    }
                }
                let kind = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                let keep_id = op.get("keep_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let drop_ids: Vec<i64> = op
                    .get("drop_ids")
                    .and_then(|v| v.as_array())
                    .map(|arr| arr.iter().filter_map(|v| v.as_i64()).collect())
                    .unwrap_or_default();
                // 验证 3 & 第 1 项：确认合并前复核主条目与全部待合并条目的版本指纹，过期或换库直接拦截
                let expected_keep_rev = op.get("_expectedKeepRevision").and_then(Value::as_str);
                check_revision(indexed_live.get(&(kind, keep_id)).copied(), expected_keep_rev)?;
                let drop_revs = op.get("_expectedDropRevisions").and_then(Value::as_object);
                for &did in &drop_ids {
                    if did == keep_id {
                        continue;
                    }
                    let exp_d = drop_revs
                        .and_then(|m| m.get(&did.to_string()))
                        .and_then(Value::as_str);
                    check_revision(indexed_live.get(&(kind, did)).copied(), exp_d)?;
                }

                // 抓取合并前完整快照（含标签与外链），支持一键撤销还原两条记录
                let keep_old_fields = raw_work_fields(sync_conn, kind, keep_id)?;
                let keep_old_tags = if matches!(kind, "anime" | "book") {
                    Some(work_tag_links(sync_conn, keep_id)?)
                } else {
                    None
                };
                let keep_old_ext = read_work_external_tuple(sync_conn, kind, keep_id)?;
                let mut drop_snaps = Vec::<Value>::new();
                for &did in &drop_ids {
                    if did == keep_id {
                        continue;
                    }
                    let d_fields = raw_work_fields(sync_conn, kind, did)?;
                    let d_tags = if matches!(kind, "anime" | "book") {
                        Some(work_tag_links(sync_conn, did)?)
                    } else {
                        None
                    };
                    let d_ext = read_work_external_tuple(sync_conn, kind, did)?;
                    drop_snaps.push(json!({
                        "id": did,
                        "oldFields": d_fields,
                        "tagLinks": d_tags,
                        "ext": d_ext,
                    }));
                }

                merge_duplicate_group(sync_conn, kind, keep_id, &drop_ids)?;

                let keep_applied_fields = raw_work_fields(sync_conn, kind, keep_id)?;
                let keep_applied_ext = read_work_external_tuple(sync_conn, kind, keep_id)?;
                acc.rollback_ops.push(json!({
                    "type": "restore_merged_group",
                    "kind": kind,
                    "keepId": keep_id,
                    "keepOldFields": keep_old_fields,
                    "keepAppliedFields": keep_applied_fields,
                    "keepOldTagLinks": keep_old_tags,
                    "keepOldExt": keep_old_ext,
                    "keepAppliedExt": keep_applied_ext,
                    "drops": drop_snaps,
                }));
                acc.changed_domains.insert("items".into());
                if matches!(kind, "anime" | "book") {
                    acc.changed_domains.insert("tags".into());
                }
                acc.applied_indices.push(idx);
                acc.applied_count += 1;
            }
    Ok(())
}
