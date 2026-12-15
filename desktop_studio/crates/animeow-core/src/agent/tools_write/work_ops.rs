use crate::repository::external_binding::{find_active_bangumi_holder, replace_anime_bangumi_binding};
use crate::agent::storage::{
    load_library_result, load_proposal, load_verify_batch_bindings, save_proposal_record,
};
use crate::agent::types::{AgentProposal, ProposalItemDiff, ProposalStatus};
use crate::companion_ext::soft_delete_curator_item;
use crate::repository::{
    normalize_tag_list,
    query_curator_items, resolve_effective_progress, update_curator_cell, CellPatch,
};
use crate::studio_features::{
    batch_assign_series_with_roles, carrier_label, create_new_curator_item, NewCuratorItemInput,
};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use std::collections::HashSet;
use uuid::Uuid;
use super::common::*;
use super::tx::DeferredLocalEffect;

pub fn create_work_mutations_proposal(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<(AgentProposal, bool)> {
    let items = query_curator_items(sync_conn, local_conn)?;
    let selection = args.get("result_id").and_then(Value::as_str);
    let mut batch_unchanged_note: Option<String> = None;
    let derived_ops;
    let ops = if let Some(result_id) = selection {
        let captured = load_library_result(local_conn, result_id, Some(session_id))?;
        let patch = args.get("patch").and_then(Value::as_object)
            .ok_or_else(|| StudioError::InvalidInput("批量提案需要为清单指定同一项修改。".into()))?;
        if args.get("operations").is_some() {
            return Err(StudioError::InvalidInput("批量清单与逐项操作请分别提交。".into()));
        }
        if patch.keys().any(|key| {
            !matches!(
                key.as_str(),
                "status" | "tags" | "add_tags" | "remove_tags" | "personal_score"
            )
        }) {
            return Err(StudioError::InvalidInput(
                "清单批量修改支持状态、个人评分、替换标签(tags)、追加标签(add_tags)和移除标签(remove_tags)。".into(),
            ));
        }
        let has_replace_tags = patch.contains_key("tags");
        let has_delta_tags = patch.contains_key("add_tags") || patch.contains_key("remove_tags");
        if has_replace_tags && has_delta_tags {
            return Err(StudioError::InvalidInput(
                "tags（整组替换）与 add_tags/remove_tags（增量修改）不能同时使用，请二选一。".into(),
            ));
        }
        let add_tags: Vec<String> = patch
            .get("add_tags")
            .and_then(Value::as_array)
            .map(|a| normalize_tag_list(&tag_names(a)))
            .unwrap_or_default();
        let remove_tags: HashSet<String> = patch
            .get("remove_tags")
            .and_then(Value::as_array)
            .map(|a| {
                normalize_tag_list(&tag_names(a))
                    .into_iter()
                    .map(|t| t.to_ascii_lowercase())
                    .collect()
            })
            .unwrap_or_default();
        if patch.contains_key("add_tags") && add_tags.is_empty() && remove_tags.is_empty() {
            return Err(StudioError::InvalidInput("add_tags 不能为空。".into()));
        }
        if patch.contains_key("remove_tags") && remove_tags.is_empty() && add_tags.is_empty() {
            return Err(StudioError::InvalidInput("remove_tags 不能为空。".into()));
        }
        let existing: std::collections::HashMap<_, _> = items.iter()
            .map(|item| ((item.kind.as_str(), item.id), item)).collect();
        let mut built = Vec::new();
        let mut unchanged_cnt = 0usize;
        for target in &captured {
            let live = existing.get(&(target.kind.as_str(), target.id)).copied();
            check_revision(live, Some(&item_revision(target)?))?;
            let live_item = live.unwrap();
            let mut op_map = patch.clone();
            op_map.remove("add_tags");
            op_map.remove("remove_tags");
            if has_delta_tags {
                let mut next_tags: Vec<String> = live_item
                    .tags
                    .iter()
                    .filter(|t| !remove_tags.contains(&t.to_ascii_lowercase()))
                    .cloned()
                    .collect();
                let mut seen_lower: HashSet<String> = next_tags
                    .iter()
                    .map(|t| t.to_ascii_lowercase())
                    .collect();
                for a in &add_tags {
                    if seen_lower.insert(a.to_ascii_lowercase()) {
                        next_tags.push(a.clone());
                    }
                }
                let tags_changed = next_tags != live_item.tags;
                if tags_changed {
                    op_map.insert("tags".into(), json!(next_tags));
                } else if op_map.is_empty() {
                    unchanged_cnt += 1;
                    continue;
                }
            }
            let mut op = Value::Object(op_map);
            op["action"] = json!("update");
            op["work_id"] = json!(target.id);
            op["kind"] = json!(target.kind);
            built.push(op);
        }
        if built.is_empty() {
            return Err(StudioError::InvalidInput(format!(
                "清单中全部 {} 部作品均已满足目标标签/字段，无需修改。",
                captured.len()
            )));
        }
        if unchanged_cnt > 0 {
            batch_unchanged_note = Some(format!("另有 {unchanged_cnt} 部作品无需改动已自动跳过"));
        }
        derived_ops = built;
        &derived_ops
    } else {
        args
        .get("operations")
        .and_then(|v| v.as_array())
        .ok_or_else(|| StudioError::InvalidInput("请选择要修改的作品。".into()))?
    };
    if ops.is_empty() {
        return Err(StudioError::InvalidInput("operations 不能为空".into()));
    }
    if selection.is_none() && ops.len() > 500 {
        return Err(StudioError::InvalidInput("单次提案最多包含 500 条作品变更，请分批整理".into()));
    }

    let indexed: std::collections::HashMap<_, _> = items.iter()
        .map(|item| ((item.kind.as_str(), item.id), item)).collect();
    let mut verified_ops = Vec::<Value>::new();
    let mut diffs = Vec::<ProposalItemDiff>::new();
    let mut targets = HashSet::new();
    let mut claimed_bangumi_ids = HashSet::<String>::new();
    let mut is_single_quick_log = ops.len() == 1 && selection.is_none();

    for (idx, op) in ops.iter().enumerate() {
        if !op.is_object() || op.get("action").is_some_and(|action| !action.is_string()) {
            return Err(StudioError::InvalidInput(format!("第 {} 项的动作格式不正确。", idx + 1)));
        }
        let action = op
            .get("action")
            .and_then(|v| v.as_str())
            .unwrap_or("update")
            .trim();
        match action {
            "create" => {
                is_single_quick_log = false;
                validate_work_create(op)?;
                let title = op
                    .get("title")
                    .and_then(|v| v.as_str())
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput(format!("第 {} 项新增作品缺少 title", idx + 1)))?;
                let kind = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                let status = op.get("status").and_then(Value::as_str).map(str::trim).unwrap_or(match kind {
                    "game" => "想玩", "audio" => "想听", _ => "在看",
                });
                validate_status(sync_conn, kind, status, None)?;
                let resolved_mf = resolve_op_media_format(op, kind)?;
                let mut verified = op.clone();
                verified["action"] = json!(action);
                verified["status"] = json!(status);
                if let Some(ref mf) = resolved_mf {
                    verified["media_format"] = json!(mf);
                }
                if let Some(total) = extract_op_progress_total(op) {
                    verified["total_episodes"] = json!(total);
                }
                let mut after_parts = vec![format!("入库 · 状态：{status}")];
                if let Some(ref mf) = resolved_mf.as_deref().filter(|s| !s.is_empty()) {
                    after_parts.push(format!("形态：{mf}"));
                }
                let (c_prim, c_vol, c_ch) = resolve_book_progress_fields_for_patch(
                    kind,
                    op,
                    None,
                    resolved_mf.as_deref(),
                );
                if let Some(v) = c_vol {
                    after_parts.push(format!("已读卷数：{v}"));
                }
                if let Some(c) = c_ch {
                    after_parts.push(format!("已读话数：{c}"));
                }
                if let Some(primary) = c_prim {
                    let tot = extract_op_progress_total(op).unwrap_or(0);
                    after_parts.push(format!("进度：{}", format_progress_preview(kind, primary, tot)));
                } else if c_vol.is_none() && c_ch.is_none() {
                    if let Some(tot) = extract_op_progress_total(op).filter(|&t| t > 0) {
                        after_parts.push(format!("总进度：{tot}"));
                    }
                }
                if let Some(rd) = op.get("release_date").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                    after_parts.push(format!("日期：{rd}"));
                }
                if let Some(sn) = op.get("series_name").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                    after_parts.push(format!("系列：{sn}"));
                }
                if let Some(tags) = op.get("tags").and_then(Value::as_array) {
                    let t = normalize_tag_list(&tag_names(tags));
                    if !t.is_empty() {
                        after_parts.push(format!("标签：[{}]", t.join(",")));
                    }
                }
                if op.get("cover_url").and_then(Value::as_str).map(str::trim).is_some_and(|s| !s.is_empty()) {
                    after_parts.push("含封面".into());
                }
                verified_ops.push(verified);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("《{title}》（{}）", carrier_label(kind)),
                    action_label: "新增作品".into(),
                    before: "库中无此条目".into(),
                    after: after_parts.join(" · "),
                });
            }
            "soft_delete" => {
                is_single_quick_log = false;
                let wid = op
                    .get("work_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput(format!("第 {} 项缺少 work_id", idx + 1)))?;
                let item = match op.get("kind") {
                    Some(kind) => kind.as_str().and_then(|kind| indexed.get(&(kind, wid)).copied())
                        .ok_or_else(|| StudioError::InvalidInput("找不到该载体下的作品。".into()))?,
                    None => resolve_work(&items, wid)?,
                };
                check_expected_title(op, item)?;
                let mut vop = op.clone();
                vop["action"] = json!(action);
                vop["kind"] = json!(item.kind);
                vop["resolvedTitle"] = json!(item.title);
                vop["_expectedRevision"] = json!(item_revision(item)?);
                if !targets.insert((item.kind.as_str(), item.id)) {
                    return Err(StudioError::InvalidInput("同一作品在提案中只能出现一次。".into()));
                }
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("《{}》（{} #{}）", item.title, carrier_label(&item.kind), item.id),
                    action_label: "移入回收站".into(),
                    before: format!("状态：{}", item.status),
                    after: "移入回收站（可恢复）".into(),
                });
            }
            "update" => {
                let wid = op
                    .get("work_id")
                    .and_then(|v| v.as_i64())
                    .ok_or_else(|| StudioError::InvalidInput(format!("第 {} 项更新缺少 work_id", idx + 1)))?;
                let item = match op.get("kind") {
                    Some(kind) => kind.as_str().and_then(|kind| indexed.get(&(kind, wid)).copied())
                        .ok_or_else(|| StudioError::InvalidInput("找不到该载体下的作品。".into()))?,
                    None => resolve_work(&items, wid)?,
                };
                check_expected_title(op, item)?;
                validate_work_update(op, item, sync_conn)?;

                let mut before_parts = Vec::new();
                let mut after_parts = Vec::new();
                let mut touched_heavy = false;

                let status = op.get("status").and_then(Value::as_str).map(str::trim);
                if let Some(st) = status {
                    before_parts.push(format!("状态:{}", item.status));
                    after_parts.push(format!("状态:{st}"));
                    touched_heavy = true;
                }
                let new_total = extract_op_progress_total(op);
                let progress = work_progress_preview(sync_conn, op, item)?;
                if progress.show_progress {
                    let (eff_before, _) = resolve_effective_progress(item);
                    before_parts.push(format!(
                        "进度:{}",
                        format_progress_preview(&item.kind, eff_before, item.progress_total)
                    ));
                    after_parts.push(format!(
                        "进度:{}",
                        format_progress_preview(&item.kind, progress.primary, progress.total)
                    ));
                    if new_total.is_some() {
                        touched_heavy = true;
                    }
                }
                for (label, before, after) in &progress.effects {
                    before_parts.push(format!("{label}:{before}"));
                    after_parts.push(format!("{label}:{after}"));
                }
                if let Some(sc) = op.get("personal_score").and_then(parse_personal_score_input) {
                    let old_s = item
                        .personal_score
                        .map(|s| format!("{s:.1}"))
                        .unwrap_or_else(|| "未评".into());
                    before_parts.push(format!("评分:{old_s}"));
                    after_parts.push(if score_to_raw(sc) == 0 { "评分:未评".into() } else { format!("评分:{sc:.1}") });
                }
                if let Some(memo) = op.get("memo").and_then(|v| v.as_str()) {
                    before_parts.push(format!("短评:{}", item.memo.as_deref().unwrap_or("空")));
                    after_parts.push(format!("短评:{}", memo.trim()));
                }
                if let Some(rev) = op.get("review").and_then(|v| v.as_str()) {
                    before_parts.push(format!("长评\n{}", if item.review.is_empty() { "未填写" } else { &item.review }));
                    after_parts.push(format!("长评\n{}", if rev.is_empty() { "清空" } else { rev }));
                    touched_heavy = true;
                }
                if let Some(tags) = op.get("tags").and_then(|v| v.as_array()) {
                    let new_tags = normalize_tag_list(&tag_names(tags));
                    before_parts.push(format!("标签:[{}]", item.tags.join(",")));
                    after_parts.push(format!("标签:[{}]", new_tags.join(",")));
                    touched_heavy = true;
                }
                if let Some(external_id) = op["external_id"].as_str() {
                    if !claimed_bangumi_ids.insert(external_id.to_string()) {
                        return Err(StudioError::InvalidInput(format!(
                            "同一份提案中不能将 Bangumi 条目（{external_id}）重复绑定到多部作品。"
                        )));
                    }
                    before_parts.push("Bangumi：未绑定".into());
                    after_parts.push(format!("Bangumi：{external_id}"));
                    touched_heavy = true;
                }
                let clear_orig = op
                    .get("clear_original_title")
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
                let orig_input = op["original_title"].as_str().map(str::trim).filter(|s| !s.is_empty());
                if clear_orig && orig_input.is_some() {
                    return Err(StudioError::InvalidInput(
                        "original_title 与 clear_original_title 不能同时设置。".into(),
                    ));
                }
                let mut effective_orig_title: Option<String> = None;
                if clear_orig {
                    if !item.original_title.trim().is_empty() {
                        before_parts.push(format!("原名:{}", item.original_title.trim()));
                        after_parts.push("原名:清空".into());
                        effective_orig_title = Some(String::new());
                        touched_heavy = true;
                    }
                } else if let Some(orig) = orig_input {
                    if item.original_title.trim().is_empty() {
                        before_parts.push("原名:空".into());
                        after_parts.push(format!("原名:{orig}"));
                        effective_orig_title = Some(orig.to_string());
                        touched_heavy = true;
                    }
                }
                if let Some(rd) = op.get("release_date").and_then(Value::as_str) {
                    let rd_trimmed = rd.trim();
                    let old_rd = if item.release_date.trim().is_empty() { "空" } else { item.release_date.trim() };
                    before_parts.push(format!("日期:{old_rd}"));
                    after_parts.push(format!("日期:{}", if rd_trimmed.is_empty() { "清空" } else { rd_trimmed }));
                    touched_heavy = true;
                }
                if let Some(cov) = op.get("cover_url").and_then(Value::as_str) {
                    let cov_trimmed = cov.trim();
                    let old_cov = if item.cover_url.trim().is_empty() {
                        "无封面"
                    } else if item.cover_url.trim().starts_with("animeow-cover://") {
                        "本地封面"
                    } else {
                        "远程封面"
                    };
                    let strategy_reason = op
                        .get("_coverStrategyReason")
                        .and_then(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty());
                    let new_cov = if cov_trimmed.is_empty() {
                        "清空".to_string()
                    } else if cov_trimmed.starts_with("animeow-cover://") {
                        match strategy_reason {
                            Some(r) => format!("落盘本地（{r}）"),
                            None => "落盘本地".to_string(),
                        }
                    } else {
                        match strategy_reason {
                            Some(r) => format!("远程引用（{r}）"),
                            None => "远程引用".to_string(),
                        }
                    };
                    before_parts.push(format!("封面:{old_cov}"));
                    after_parts.push(format!("封面:{new_cov}"));
                    touched_heavy = true;
                }
                if let Some(st) = op.get("studio_or_circle").and_then(Value::as_str) {
                    let old_st = if item.studio_or_circle.trim().is_empty() { "空" } else { item.studio_or_circle.trim() };
                    before_parts.push(format!("制作/社团:{old_st}"));
                    after_parts.push(format!("制作/社团:{}", if st.trim().is_empty() { "清空" } else { st.trim() }));
                    touched_heavy = true;
                }
                let resolved_update_mf = resolve_op_media_format(op, &item.kind)?;
                if let Some(ref mf) = resolved_update_mf {
                    let old_mf_display = match item.media_format.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
                        Some(explicit) => explicit.to_string(),
                        None => format!("空（当前推断:{}）", crate::agent::tools_read::infer_work_type(item)),
                    };
                    before_parts.push(format!("形态:{old_mf_display}"));
                    after_parts.push(format!("形态:{}", if mf.trim().is_empty() { "清空" } else { mf.trim() }));
                    touched_heavy = true;
                }
                if let Some(syn) = op.get("synopsis").and_then(Value::as_str) {
                    let live_syn = read_live_synopsis(sync_conn, &item.kind, item.id);
                    let old_syn = if live_syn.trim().is_empty() {
                        "空".to_string()
                    } else {
                        format!("{}字", live_syn.trim().chars().count())
                    };
                    before_parts.push(format!("简介:{old_syn}"));
                    after_parts.push(format!("简介:{}字", syn.trim().chars().count()));
                    touched_heavy = true;
                }

                if after_parts.is_empty() {
                    return Err(StudioError::InvalidInput(format!(
                        "第 {} 项更新未提供任何有效修改字段。update 支持字段：{WORK_UPDATE_SUPPORTED_FIELDS}。",
                        idx + 1
                    )));
                }
                if touched_heavy {
                    is_single_quick_log = false;
                }

                let mut vop = op.clone();
                vop["action"] = json!(action);
                vop["kind"] = json!(item.kind);
                if let Some(status) = status {
                    vop["status"] = json!(status);
                }
                if let Some(ref mf) = resolved_update_mf {
                    vop["media_format"] = json!(mf);
                }
                vop["resolvedTitle"] = json!(item.title);
                vop["_expectedRevision"] = json!(item_revision(item)?);
                vop["_previewVersion"] = json!(2);
                if let Some(fields) = vop.as_object_mut() {
                    fields.remove("title");
                    fields.remove("_progressEffects");
                    if let Some(orig) = effective_orig_title {
                        fields.insert("original_title".into(), json!(orig));
                    } else {
                        fields.remove("original_title");
                    }
                    if !progress.effects.is_empty() {
                        fields.insert("_progressEffects".into(), json!(progress.effects));
                    }
                }
                if !targets.insert((item.kind.as_str(), item.id)) {
                    return Err(StudioError::InvalidInput("同一作品在提案中只能出现一次。".into()));
                }
                if let Some(t) = new_total {
                    vop["progress_total"] = json!(t);
                }
                let mut field_baselines = capture_work_field_baselines(&vop, item, sync_conn);
                if !field_baselines.is_empty() {
                    field_baselines.insert("_identityTitle".into(), json!(item.title));
                    vop["_fieldBaselines"] = Value::Object(field_baselines);
                }
                if selection.is_some() {
                    vop["_fromResultSnapshot"] = json!(true);
                }
                verified_ops.push(vop);
                diffs.push(ProposalItemDiff {
                    index: idx,
                    target_label: format!("《{}》（{} #{}）", item.title, carrier_label(&item.kind), item.id),
                    action_label: "修改作品".into(),
                    before: before_parts.join(" · "),
                    after: after_parts.join(" · "),
                });
            }
            other => {
                return Err(StudioError::InvalidInput(format!(
                    "不支持的作品变更动作 `{other}`，可选 create / update / soft_delete"
                )));
            }
        }
    }

    let title = args
        .get("title")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("藏品条目变更方案（{} 项）", diffs.len()));
    let mut summary = args
        .get("reason")
        .and_then(|v| v.as_str())
        .unwrap_or("由智能体根据当前指令生成的作品修改方案")
        .to_string();
    if let Some(note) = batch_unchanged_note {
        summary = format!("{summary}（{note}）");
    }

    let all_updates_already_satisfied = !verified_ops.is_empty()
        && verified_ops.iter().all(|vop| {
            if vop.get("action").and_then(Value::as_str) != Some("update") {
                return false;
            }
            let k = vop.get("kind").and_then(Value::as_str).unwrap_or("anime");
            let wid = vop.get("work_id").and_then(Value::as_i64).unwrap_or(0);
            indexed
                .get(&(k, wid))
                .copied()
                .is_some_and(|it| is_work_update_already_satisfied(vop, it, sync_conn))
        });

    let (initial_status, initial_error, initial_applied_count, overlap_warnings) = if all_updates_already_satisfied {
        is_single_quick_log = false;
        (
            ProposalStatus::Noop,
            Some("所有目标字段当前值已达成，无需重复执行。".to_string()),
            Some(0usize),
            Vec::new(),
        )
    } else {
        (
            ProposalStatus::Pending,
            None,
            None,
            detect_session_proposal_overlaps(local_conn, session_id, &verified_ops),
        )
    };

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "work_mutations".into(),
        title,
        summary,
        status: initial_status,
        ops: Value::Array(verified_ops),
        diffs,
        can_revert: false,
        applied_count: initial_applied_count,
        applied_indices: None,
        last_attempt_failed: false,
        last_error: initial_error,
        batch_group_id: None,
        overlap_warnings,
        created_at: Utc::now().to_rfc3339(),
        applied_at: None,
    };
    if proposal.status.is_pending() {
        let existing_id: Option<String> = local_conn.query_row(
            "SELECT id FROM agent_proposals WHERE session_id = ?1 AND kind = ?2
             AND status = ?3 AND ops_json = ?4 ORDER BY created_at DESC LIMIT 1",
            params![
                session_id,
                proposal.kind,
                ProposalStatus::Pending.as_str(),
                proposal.ops.to_string()
            ], |row| row.get(0),
        ).optional()?;
        if let Some(id) = existing_id {
            if let Some((existing, _)) = load_proposal(local_conn, &id)? {
                return Ok((existing, false));
            }
        }
    }
    save_proposal_record(local_conn, &proposal, None)?;
    Ok((proposal, is_single_quick_log))
}

pub struct BulkBindProposalOutcome {
    pub proposal: Option<AgentProposal>,
    pub valid_count: usize,
    pub conflicts: Vec<Value>,
    pub skipped: Vec<Value>,
}

/// 批量 Bangumi 绑定提案：将有效条目归并成单份可确认/可整体撤销的提案，冲突项与跳过项独立报告、绝不阻断其余条目。
/// 支持直接传 `bindings` 数组，或传 `from_verify_ids`（由 `search_remote_catalog` 批量核实返回的 `verifyId` 句柄列表）零拷贝合并精确命中项。
pub fn create_bulk_bind_proposal(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<BulkBindProposalOutcome> {
    let exclude_ids: HashSet<i64> = args
        .get("exclude_work_ids")
        .and_then(Value::as_array)
        .map(|arr| arr.iter().filter_map(Value::as_i64).collect())
        .unwrap_or_default();

    let mut combined_bindings: Vec<Value> = Vec::new();
    if let Some(ver_ids) = args.get("from_verify_ids").and_then(Value::as_array) {
        for raw_vid in ver_ids {
            if let Some(vid) = raw_vid.as_str().map(str::trim).filter(|s| !s.is_empty()) {
                let loaded = load_verify_batch_bindings(local_conn, vid, Some(session_id))?;
                for entry in loaded {
                    let wid = entry.get("work_id").and_then(Value::as_i64).unwrap_or(-1);
                    if !exclude_ids.contains(&wid) {
                        combined_bindings.push(entry);
                    }
                }
            }
        }
    } else if let Some(single_vid) = args
        .get("from_verify_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let loaded = load_verify_batch_bindings(local_conn, single_vid, Some(session_id))?;
        for entry in loaded {
            let wid = entry.get("work_id").and_then(Value::as_i64).unwrap_or(-1);
            if !exclude_ids.contains(&wid) {
                combined_bindings.push(entry);
            }
        }
    }
    if let Some(manual) = args.get("bindings").and_then(Value::as_array) {
        for entry in manual {
            let wid = entry.get("work_id").and_then(Value::as_i64).unwrap_or(-1);
            if !exclude_ids.contains(&wid) {
                combined_bindings.push(entry.clone());
            }
        }
    }
    if combined_bindings.is_empty() {
        return Err(StudioError::InvalidInput(
            "bulk_bind 模式需要提供非空的 bindings 数组或有效的 from_verify_ids 句柄列表。".into(),
        ));
    }
    if combined_bindings.len() > 500 {
        return Err(StudioError::InvalidInput(
            "单次 bulk_bind 最多包含 500 条绑定，请分批提交。".into(),
        ));
    }
    let bindings = &combined_bindings;

    let items = query_curator_items(sync_conn, local_conn)?;
    let indexed: std::collections::HashMap<_, _> = items
        .iter()
        .map(|item| ((item.kind.as_str(), item.id), item))
        .collect();

    let mut valid_ops = Vec::<Value>::new();
    let mut conflicts = Vec::<Value>::new();
    let mut skipped = Vec::<Value>::new();
    let mut seen_works = HashSet::<(String, i64)>::new();
    let mut seen_ext_ids = HashSet::<String>::new();

    for entry in bindings {
        let Some(wid) = entry.get("work_id").and_then(Value::as_i64) else {
            skipped.push(json!({
                "entry": entry,
                "code": "VALIDATION_ERROR",
                "reason": "缺少有效的 work_id",
            }));
            continue;
        };
        let kind = entry
            .get("kind")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("anime");
        let ext_source = entry
            .get("external_source")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .unwrap_or("bangumi");
        let ext_id = entry
            .get("external_id")
            .and_then(|v| v.as_str().map(str::to_string).or_else(|| v.as_i64().map(|n| n.to_string())))
            .unwrap_or_default();
        let ext_id = ext_id.trim().to_string();

        if !matches!(kind, "anime" | "book")
            || ext_source != "bangumi"
            || !ext_id.parse::<u64>().is_ok_and(|id| id > 0 && id.to_string() == ext_id)
        {
            skipped.push(json!({
                "work_id": wid,
                "kind": kind,
                "external_id": ext_id,
                "code": "VALIDATION_ERROR",
                "reason": "绑定仅支持动画或书籍、Bangumi 来源及正整数条目 ID",
            }));
            continue;
        }
        let Some(item) = indexed.get(&(kind, wid)).copied() else {
            skipped.push(json!({
                "work_id": wid,
                "kind": kind,
                "external_id": ext_id,
                "code": "NOT_FOUND_LOCAL",
                "reason": "在库藏品中未找到该作品",
            }));
            continue;
        };
        if !seen_works.insert((kind.to_string(), wid)) {
            skipped.push(json!({
                "work_id": wid,
                "kind": kind,
                "title": item.title,
                "external_id": ext_id,
                "code": "VALIDATION_ERROR",
                "reason": "同一作品在本次批量中重复出现，已跳过后续项",
            }));
            continue;
        }
        if has_anime_external_id(sync_conn, wid)? {
            conflicts.push(json!({
                "work_id": wid,
                "kind": kind,
                "title": item.title,
                "external_id": ext_id,
                "code": "ALREADY_BOUND",
                "reason": format!("作品 #{wid}《{}》已存在外部绑定，请先核对详情", item.title),
            }));
            continue;
        }
        if let Some((holder_id, holder_kind, holder_title)) =
            find_active_bangumi_holder(sync_conn, &ext_id, wid)?
        {
            conflicts.push(json!({
                "work_id": wid,
                "kind": kind,
                "title": item.title,
                "external_id": ext_id,
                "code": "CONFLICT_EXTERNAL_ID",
                "conflictWorkId": holder_id,
                "conflictKind": holder_kind,
                "conflictTitle": holder_title,
                "reason": format!(
                    "Bangumi {ext_id} 已被在库作品《{holder_title}》（{} #{holder_id}）占用",
                    carrier_label(&holder_kind)
                ),
            }));
            continue;
        }
        if !seen_ext_ids.insert(ext_id.clone()) {
            conflicts.push(json!({
                "work_id": wid,
                "kind": kind,
                "title": item.title,
                "external_id": ext_id,
                "code": "CONFLICT_EXTERNAL_ID",
                "reason": format!("Bangumi {ext_id} 在本批次内已被前面另一部作品选用"),
            }));
            continue;
        }

        let mut op = json!({
            "action": "update",
            "work_id": wid,
            "kind": kind,
            "external_source": "bangumi",
            "external_id": ext_id,
        });
        if let Some(orig) = entry
            .get("original_title")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if item.original_title.trim().is_empty() {
                op["original_title"] = json!(orig);
            }
        }
        valid_ops.push(op);
    }

    if valid_ops.is_empty() {
        return Ok(BulkBindProposalOutcome {
            proposal: None,
            valid_count: 0,
            conflicts,
            skipped,
        });
    }

    let title = args
        .get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("批量绑定 Bangumi 条目（{} 项）", valid_ops.len()));
    let reason = args
        .get("reason")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| {
            if conflicts.is_empty() && skipped.is_empty() {
                "批量核实后的 Bangumi 外部条目绑定方案（支持一键整体撤销）".into()
            } else {
                format!(
                    "批量绑定方案：可绑定 {} 项，已自动隔离 {} 项冲突与 {} 项跳过（支持一键整体撤销）",
                    valid_ops.len(),
                    conflicts.len(),
                    skipped.len()
                )
            }
        });

    let delegated = json!({
        "title": title,
        "reason": reason,
        "operations": valid_ops,
    });
    let (proposal, _) = create_work_mutations_proposal(sync_conn, local_conn, session_id, &delegated)?;
    let valid_count = proposal.diffs.len();
    Ok(BulkBindProposalOutcome {
        proposal: Some(proposal),
        valid_count,
        conflicts,
        skipped,
    })
}

/// 分级自动审批资格判定（含硬性安全红线守卫）：
/// 任何删除、不可撤销、覆盖用户已有值、清空字段、存在重叠警告、低置信度或超上限提案一律返回 `false` 强制人工确认。
pub fn should_auto_approve_work_proposal(
    proposal: &AgentProposal,
    policy: &crate::agent::types::AgentPolicyConfig,
    session_autopilot: bool,
    category: &str, // "quick_log" | "rehydrate_empty" | "high_confidence_bind" | "create_from_catalog" | "append_tags_only" | "other_safe"
    is_regenerate: bool,
    local_conn: &Connection,
) -> bool {
    if is_regenerate || !proposal.status.is_pending() {
        return false;
    }
    if policy.trust_mode == "strict" && !session_autopilot {
        return false;
    }
    if !proposal.overlap_warnings.is_empty() {
        return false;
    }
    if proposal_has_non_revertible_or_destructive_ops(proposal) {
        return false;
    }
    let Some(ops) = proposal.ops.as_array() else {
        return false;
    };
    let cap = policy.auto_approve.max_items_per_auto_batch.max(1);
    if ops.is_empty() || ops.len() > cap {
        return false;
    }
    // 硬红线：绝不自动覆盖用户手填字段或清空已有长评/评分/封面/日期
    for op in ops {
        let act = op.get("action").and_then(Value::as_str).unwrap_or("update");
        if act == "update" {
            let kind = op.get("kind").and_then(Value::as_str).unwrap_or("anime");
            let wid = op.get("work_id").and_then(Value::as_i64).unwrap_or(0);
            let fsrc = crate::agent::storage::load_work_field_sources(local_conn, kind, wid)
                .unwrap_or_default();
            for (op_key, src_keys) in [
                ("cover_url", &["cover"][..]),
                ("coverUrl", &["cover"][..]),
                ("release_date", &["release_date"][..]),
                ("releaseDate", &["release_date"][..]),
                ("airDate", &["release_date"][..]),
                ("tags", &["tags"][..]),
                ("synopsis", &["summary"][..]),
                ("summary", &["summary"][..]),
                ("studio_or_circle", &["studio"][..]),
                ("studio", &["studio"][..]),
                ("media_format", &["mediaFormat", "workType"][..]),
                ("mediaFormat", &["mediaFormat", "workType"][..]),
                ("workType", &["workType", "mediaFormat"][..]),
                ("work_type", &["workType", "mediaFormat"][..]),
                ("movieFormat", &["movieFormat", "workType", "mediaFormat"][..]),
                ("movie_format", &["movieFormat", "workType", "mediaFormat"][..]),
                ("progress_total", &["total_episodes"][..]),
                ("total_episodes", &["total_episodes"][..]),
                ("original_title", &["original_title"][..]),
            ] {
                if let Some(val) = op.get(op_key) {
                    // 清空已有字段绝不自动放行
                    let is_clearing = val.as_str().is_some_and(|s| s.trim().is_empty())
                        || val.as_array().is_some_and(|a| a.is_empty());
                    if is_clearing && category != "quick_log" {
                        return false;
                    }
                    // 若该字段已由用户手工编辑，非 quick_log 绝不自动覆盖
                    if category != "quick_log"
                        && src_keys
                            .iter()
                            .any(|sk| fsrc.get(*sk).is_some_and(|(s, _)| s == "user"))
                    {
                        return false;
                    }
                }
            }
            if op.get("review").and_then(Value::as_str).is_some_and(|s| s.trim().is_empty()) {
                return false;
            }
        }
    }

    if session_autopilot {
        return true;
    }
    match policy.trust_mode.as_str() {
        "quick_log" => category == "quick_log",
        "auto_safe" => match category {
            "quick_log" => policy.auto_approve.quick_log,
            "rehydrate_empty" => policy.auto_approve.rehydrate_empty,
            "high_confidence_bind" => policy.auto_approve.high_confidence_bind,
            "create_from_catalog" => policy.auto_approve.create_from_catalog,
            "append_tags_only" => policy.auto_approve.append_tags_only,
            _ => false,
        },
        _ => false,
    }
}

pub(super) fn commit_work_mutations(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    ops: &[Value],
    selected: Option<&HashSet<usize>>,
    acc: &mut super::tx::CommitAccumulator,
) -> Result<()> {
            let items = query_curator_items(sync_conn, local_conn)?;
            let indexed: std::collections::HashMap<_, _> = items.iter()
                .map(|item| ((item.kind.as_str(), item.id), item)).collect();
            let modifies_anime_tags = ops.iter().enumerate().any(|(idx, op)| {
                selected.as_ref().is_none_or(|indices| indices.contains(&idx))
                    && matches!(op["kind"].as_str(), Some("anime" | "book"))
                    && op["tags"].is_array()
            });
            let previous_tag_ids = if modifies_anime_tags {
                tag_definitions(sync_conn)?.into_iter().map(|(id, _)| id).collect::<HashSet<_>>()
            } else {
                HashSet::new()
            };
            for (idx, op) in ops.iter().enumerate() {
                if let Some(ref sel) = selected {
                    if !sel.contains(&idx) {
                        continue;
                    }
                }
                let action = op.get("action").and_then(|v| v.as_str()).unwrap_or("update");
                match action {
                    "create" => {
                        validate_work_create(op)?;
                        let kind_str = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                        let resolved_mf = resolve_op_media_format(op, kind_str)?;
                        let input = NewCuratorItemInput {
                            tags: Vec::new(),
                            kind: kind_str.into(),
                            title: op.get("title").and_then(|v| v.as_str()).unwrap_or("").into(),
                            original_title: op.get("original_title").and_then(|v| v.as_str()).map(str::to_string),
                            cover_url: op.get("cover_url").and_then(|v| v.as_str()).map(str::to_string),
                            status: op.get("status").and_then(|v| v.as_str()).map(str::to_string),
                            total_episodes: extract_op_progress_total(op),
                            studio_or_circle: op.get("studio_or_circle").and_then(|v| v.as_str()).map(str::to_string),
                            release_date: op.get("release_date").and_then(|v| v.as_str()).map(str::to_string),
                            public_score: op.get("public_score").and_then(|v| v.as_f64()),
                            external_source: op.get("external_source").and_then(|v| v.as_str()).map(str::to_string),
                            external_id: op.get("external_id").and_then(|v| v.as_str()).map(str::to_string),
                            work_code: None,
                            voice_actors: None,
                            synopsis: op.get("synopsis").and_then(|v| v.as_str()).map(str::to_string),
                            media_format: resolved_mf.clone(),
                        };
                        if let Some(status) = input.status.as_deref() {
                            validate_status(sync_conn, &input.kind, status, None)?;
                        }
                        let new_id = create_new_curator_item(sync_conn, &input)?;
                        let (create_primary, create_vol, create_ch) =
                            resolve_book_progress_fields_for_patch(
                                &input.kind,
                                op,
                                None,
                                resolved_mf.as_deref(),
                            );
                        let create_tags = op.get("tags").and_then(Value::as_array).map(|a| tag_names(a));
                        if create_primary.is_some()
                            || create_vol.is_some()
                            || create_ch.is_some()
                            || create_tags.is_some()
                        {
                            let post_patch = CellPatch {
                                kind: input.kind.clone(),
                                id: new_id,
                                progress_primary: create_primary,
                                book_volumes: create_vol,
                                book_chapters: create_ch,
                                tags: create_tags.clone(),
                                ..Default::default()
                            };
                            update_curator_cell(sync_conn, &post_patch)?;
                            if create_tags.is_some() {
                                acc.changed_domains.insert("tags".into());
                            }
                        }
                        let src_tag = op.get("field_source").and_then(Value::as_str).unwrap_or("user");
                        let mut queue_create_src = |fname: &str| {
                            acc.local_effects.push(DeferredLocalEffect::RecordFieldSource {
                                kind: input.kind.clone(),
                                work_id: new_id,
                                field: fname.to_string(),
                                source: src_tag.to_string(),
                            });
                        };
                        if input.cover_url.as_deref().is_some_and(|s| !s.trim().is_empty()) {
                            queue_create_src("cover");
                        }
                        if input.release_date.as_deref().is_some_and(|s| !s.trim().is_empty()) {
                            queue_create_src("release_date");
                        }
                        if create_tags.as_ref().is_some_and(|t| !t.is_empty()) {
                            queue_create_src("tags");
                        }
                        if resolved_mf.as_deref().is_some_and(|s| !s.trim().is_empty()) {
                            queue_create_src("mediaFormat");
                        }
                        if let Some(series_name) = op
                            .get("series_name")
                            .and_then(|v| v.as_str())
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                        {
                            let srole = op
                                .get("series_role")
                                .or_else(|| op.get("role"))
                                .and_then(|v| v.as_str())
                                .map(|s| s.trim().to_string())
                                .filter(|s| !s.is_empty());
                            let _ = batch_assign_series_with_roles(
                                sync_conn,
                                &[(input.kind.clone(), new_id, srole.clone())],
                                series_name,
                                srole.as_deref(),
                            )?;
                            acc.changed_domains.insert("series".into());
                        }
                        acc.rollback_ops.push(json!({
                            "type": "soft_delete_created",
                            "kind": input.kind,
                            "id": new_id,
                            "inserted": true,
                        }));
                        acc.changed_domains.insert("items".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "soft_delete" => {
                        let kind = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                        let wid = op.get("work_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        check_revision(indexed.get(&(kind, wid)).copied(), op["_expectedRevision"].as_str())?;
                        soft_delete_curator_item(sync_conn, kind, wid)?;
                        acc.rollback_ops.push(json!({
                            "type": "restore_soft_deleted",
                            "kind": kind,
                            "id": wid,
                            "applied": raw_work_fields(sync_conn, kind, wid)?,
                        }));
                        acc.changed_domains.insert("items".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    "update" => {
                        let kind = op.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                        let wid = op.get("work_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let before = indexed.get(&(kind, wid)).copied();
                        check_work_update_optimistic_lock(op, before, sync_conn)?;
                        let before = before.ok_or_else(|| StudioError::InvalidInput("作品已不存在。".into()))?;
                        if is_work_update_already_satisfied(op, before, sync_conn) {
                            acc.noop_skipped_count += 1;
                            continue;
                        }
                        validate_work_update(op, before, sync_conn)?;
                        let progress = work_progress_preview(sync_conn, op, before)?;
                        if (op.get("_progressEffects").is_some() || !progress.effects.is_empty())
                            && op["_progressEffects"] != json!(progress.effects)
                        {
                            return Err(StudioError::InvalidInput("进度关联的状态或日期预览已过期，请重新生成提案后确认。".into()));
                        }
                        if op["review"].is_string() && op["_previewVersion"] != 2 {
                            return Err(StudioError::InvalidInput("旧提案未预览完整长评。请重新生成后确认。".into()));
                        }
                        let prior_tags = if matches!(kind, "anime" | "book") && op["tags"].is_array() {
                            Some(work_tag_links(sync_conn, wid)?)
                        } else {
                            None
                        };
                        let old = raw_work_fields(sync_conn, kind, wid)?;
                        let clear_original_title = op
                            .get("clear_original_title")
                            .and_then(Value::as_bool)
                            .unwrap_or(false)
                            || op
                                .get("original_title")
                                .and_then(Value::as_str)
                                .is_some_and(|s| s.trim().is_empty());
                        let fill_original_title = if clear_original_title {
                            (!before.original_title.trim().is_empty()).then(String::new)
                        } else {
                            op.get("original_title")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .filter(|s| !s.is_empty() && before.original_title.trim().is_empty())
                                .map(str::to_string)
                        };
                        let resolved_commit_mf = resolve_op_media_format(op, kind)?;
                        let (upd_primary, upd_vol, upd_ch) = resolve_book_progress_fields_for_patch(
                            kind,
                            op,
                            Some(before),
                            resolved_commit_mf.as_deref(),
                        );
                        let patch = CellPatch {
                            kind: kind.to_string(),
                            id: wid,
                            status: op.get("status").and_then(Value::as_str).map(str::trim).map(str::to_string),
                            progress_primary: upd_primary,
                            progress_total: extract_op_progress_total(op),
                            book_volumes: upd_vol,
                            book_chapters: upd_ch,
                            raw_rating: op
                                .get("personal_score")
                                .and_then(parse_personal_score_input)
                                .map(score_to_raw),
                            memo: op.get("memo").and_then(|v| v.as_str()).map(str::to_string),
                            review: op.get("review").and_then(|v| v.as_str()).map(str::to_string),
                            original_title: fill_original_title,
                            release_date: op.get("release_date").and_then(Value::as_str).map(str::to_string),
                            cover_url: op.get("cover_url").and_then(Value::as_str).map(str::to_string),
                            studio_or_circle: op.get("studio_or_circle").and_then(Value::as_str).map(str::to_string),
                            media_format: resolved_commit_mf.clone(),
                            synopsis: op.get("synopsis").and_then(Value::as_str).map(str::to_string),
                            tags: op["tags"].as_array().map(|tags| tag_names(tags)),
                            ..Default::default()
                        };
                        if patch.tags.is_some() {
                            acc.changed_domains.insert("tags".into());
                        }
                        let mut existing_fsrc: std::collections::HashMap<String, Option<String>> =
                            crate::agent::storage::load_work_field_sources(local_conn, kind, wid)
                                .unwrap_or_default()
                                .into_iter()
                                .map(|(f, (s, _))| (f, Some(s)))
                                .collect();
                        for eff in &acc.local_effects {
                            match eff {
                                DeferredLocalEffect::RecordFieldSource {
                                    kind: ek,
                                    work_id: ewid,
                                    field,
                                    source,
                                } if ek == kind && *ewid == wid => {
                                    existing_fsrc.insert(field.clone(), Some(source.clone()));
                                }
                                DeferredLocalEffect::DeleteFieldSource {
                                    kind: ek,
                                    work_id: ewid,
                                    field,
                                } if ek == kind && *ewid == wid => {
                                    existing_fsrc.insert(field.clone(), None);
                                }
                                _ => {}
                            }
                        }
                        update_curator_cell(sync_conn, &patch)?;
                        let field_src = if op.get("_rehydrateSource").and_then(Value::as_str).is_some() {
                            "external"
                        } else {
                            op.get("field_source").and_then(Value::as_str).unwrap_or("user")
                        };
                        let mut prev_field_sources = serde_json::Map::<String, Value>::new();
                        let mut record_src = |fname: &str| {
                            let prev_val = existing_fsrc
                                .get(fname)
                                .and_then(|opt| opt.as_ref())
                                .map(|s| json!(s))
                                .unwrap_or(Value::Null);
                            prev_field_sources.insert(fname.to_string(), prev_val);
                            acc.local_effects.push(DeferredLocalEffect::RecordFieldSource {
                                kind: kind.to_string(),
                                work_id: wid,
                                field: fname.to_string(),
                                source: field_src.to_string(),
                            });
                        };
                        if patch.cover_url.is_some() {
                            record_src("cover");
                        }
                        if patch.release_date.is_some() {
                            record_src("release_date");
                        }
                        if patch.tags.is_some() {
                            record_src("tags");
                        }
                        if patch.synopsis.is_some() {
                            record_src("summary");
                        }
                        if patch.studio_or_circle.is_some() {
                            record_src("studio");
                        }
                        if patch.media_format.is_some() {
                            record_src("mediaFormat");
                            record_src("workType");
                        }
                        if patch.progress_total.is_some() {
                            record_src("total_episodes");
                        }
                        if let Some(rt) = patch.raw_rating {
                            if rt > 0 {
                                record_src("personal_score");
                            } else {
                                let prev_val = existing_fsrc
                                    .get("personal_score")
                                    .and_then(|opt| opt.as_ref())
                                    .map(|s| json!(s))
                                    .unwrap_or(Value::Null);
                                prev_field_sources.insert("personal_score".to_string(), prev_val);
                                acc.local_effects.push(DeferredLocalEffect::DeleteFieldSource {
                                    kind: kind.to_string(),
                                    work_id: wid,
                                    field: "personal_score".to_string(),
                                });
                            }
                        }
                        let mut rollback = json!({
                            "type": "restore_work_fields", "kind": kind, "id": wid,
                            "old": old, "applied": raw_work_fields(sync_conn, kind, wid)?,
                            "tagLinks": prior_tags,
                            "previousFieldSources": prev_field_sources,
                        });
                        if let Some(external_id) = op["external_id"].as_str() {
                            rollback["externalLink"] = replace_anime_bangumi_binding(sync_conn, wid, external_id)?;
                        }
                        acc.rollback_ops.push(rollback);
                        acc.changed_domains.insert("items".into());
                        acc.applied_indices.push(idx);
                        acc.applied_count += 1;
                    }
                    _ => return Err(StudioError::InvalidInput("提案包含无法执行的作品操作。".into())),
                }
            }
            if modifies_anime_tags {
                if let Some(first) = acc.rollback_ops.first_mut() {
                    let created: Vec<_> = tag_definitions(sync_conn)?.into_iter()
                        .filter(|(id, _)| !previous_tag_ids.contains(id)).collect();
                    first["createdTags"] = json!(created);
                }
            }
            let after = query_curator_items(sync_conn, local_conn)?;
            let rows: std::collections::HashMap<_, _> = after.iter()
                .map(|item| ((item.kind.as_str(), item.id), item)).collect();
            for operation in &mut acc.rollback_ops {
                if matches!(operation["type"].as_str(), Some("restore_work_fields" | "soft_delete_created")) {
                    let (rev, content_rev) = {
                        let key = (operation["kind"].as_str().unwrap_or(""), operation["id"].as_i64().unwrap_or(0));
                        let item = rows.get(&key).ok_or_else(|| StudioError::InvalidInput("提案写入后无法核对作品".into()))?;
                        (item_revision(item)?, item_content_revision(item)?)
                    };
                    operation["expectedRevision"] = json!(rev);
                    operation["expectedContentRevision"] = json!(content_rev);
                }
            }
    Ok(())
}
