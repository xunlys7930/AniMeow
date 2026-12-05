use crate::agent::storage::{
    load_proposal,
    record_proposal_lifecycle_event, PROPOSAL_EVENT_APPLIED,
    PROPOSAL_EVENT_APPLY_FAILED, PROPOSAL_EVENT_REJECTED, PROPOSAL_EVENT_REVERTED,
};
use crate::agent::types::{AgentProposal, ProposalApplyResult, ProposalStatus};
use crate::companion_ext::soft_delete_curator_item;
use crate::repository::query_curator_items;
use crate::studio_features::{
    batch_assign_series, delete_character,
    delete_character_relation, link_character_work_with_propagation, rename_series, rename_tag, restore_purged_tag, set_character_tags,
    toggle_tag_blocked, unlink_character_work,
    upsert_character_relation_with_propagation, read_character_fields,
    write_character_fields, PurgedTagSnapshot,
    UpsertCharacterRelationInput,
};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection};
use serde_json::{json, Value};
use std::collections::HashSet;
use uuid::Uuid;
use super::common::*;

pub(super) struct CommitAccumulator {
    pub applied_count: usize,
    pub noop_skipped_count: usize,
    pub applied_indices: Vec<usize>,
    pub all_reversible: bool,
    pub changed_domains: HashSet<String>,
    pub rollback_ops: Vec<Value>,
    pub local_effects: Vec<DeferredLocalEffect>,
}

impl CommitAccumulator {
    pub fn new() -> Self {
        Self {
            applied_count: 0,
            noop_skipped_count: 0,
            applied_indices: Vec::new(),
            all_reversible: true,
            changed_domains: HashSet::new(),
            rollback_ops: Vec::new(),
            local_effects: Vec::new(),
        }
    }
}
pub(super) fn settle_proposal_writes(sync: &Connection, local: &Connection) -> Result<()> {
    let mut pending = local.prepare(
        "SELECT id FROM agent_proposal_transitions ORDER BY id",
    )?;
    let rows = pending.query_map([], |row| row.get::<_, String>(0))?;
    let ids = rows.collect::<std::result::Result<Vec<_>, _>>()?;
    if ids.is_empty() {
        return Ok(());
    }
    let tx = local.unchecked_transaction()?;
    for id in &ids {
        let committed: bool = sync.query_row(
            "SELECT EXISTS (SELECT 1 FROM agent_proposal_commits WHERE id = ?1)",
            [id],
            |row| row.get(0),
        )?;
        if committed {
            tx.execute(
                "UPDATE agent_proposals
                 SET last_attempt_failed = 0, last_error = NULL, (status, applied_at, rollback_snapshot_json, applied_count, applied_indices_json) = (
                     SELECT status, applied_at, rollback_snapshot_json,
                            coalesce(applied_count, agent_proposals.applied_count),
                            coalesce(applied_indices_json, agent_proposals.applied_indices_json)
                     FROM agent_proposal_transitions WHERE id = ?1
                 )
                 WHERE id = (SELECT proposal_id FROM agent_proposal_transitions WHERE id = ?1)",
                [id],
            )?;
        }
        tx.execute("DELETE FROM agent_proposal_transitions WHERE id = ?1", [id])?;
    }
    tx.commit()?;
    for id in &ids {
        sync.execute("DELETE FROM agent_proposal_commits WHERE id = ?1", [id])?;
    }
    Ok(())
}

pub fn recover_proposal_writes(sync: &Connection, local: &Connection) -> Result<()> {
    let has_pending: bool = local.query_row(
        "SELECT EXISTS (SELECT 1 FROM agent_proposal_transitions)",
        [],
        |row| row.get(0),
    )?;
    if has_pending {
        let tx = rusqlite::Transaction::new_unchecked(sync, rusqlite::TransactionBehavior::Immediate)?;
        settle_proposal_writes(&tx, local)?;
        tx.commit()?;
    }
    Ok(())
}

/// 延迟到主库 `sync_conn` 事务真正 COMMIT 后再写入 `desktop_local.db` 的本地库副作用。
/// 严禁在 `sync_conn` 事务块内直接写入处于 autocommit 的 `local_conn`，避免主库回滚时产生跨库脏数据。
pub(crate) enum DeferredLocalEffect {
    RecordFieldSource {
        kind: String,
        work_id: i64,
        field: String,
        source: String,
    },
    DeleteFieldSource {
        kind: String,
        work_id: i64,
        field: String,
    },
}

pub(crate) fn apply_deferred_local_effects(local: &Connection, effects: &[DeferredLocalEffect]) {
    if effects.is_empty() {
        return;
    }
    let started_tx = match local.execute_batch("BEGIN IMMEDIATE") {
        Ok(()) => true,
        Err(err) => {
            eprintln!("[agent] 延迟写入本地库开启事务失败，改为逐条提交：{err}");
            false
        }
    };
    for effect in effects {
        match effect {
            DeferredLocalEffect::RecordFieldSource {
                kind,
                work_id,
                field,
                source,
            } => {
                if let Err(err) = crate::agent::storage::record_work_field_source(
                    local, kind, *work_id, field, source,
                ) {
                    eprintln!(
                        "[agent] 记录字段来源失败 ({kind} #{work_id} {field}={source})：{err}"
                    );
                }
            }
            DeferredLocalEffect::DeleteFieldSource {
                kind,
                work_id,
                field,
            } => {
                if let Err(err) =
                    crate::agent::storage::delete_work_field_source(local, kind, *work_id, field)
                {
                    eprintln!("[agent] 清理字段来源失败 ({kind} #{work_id} {field})：{err}");
                }
            }
        }
    }
    if started_tx {
        if let Err(err) = local.execute_batch("COMMIT") {
            eprintln!("[agent] 延迟写入本地库提交事务失败，执行回滚避免锁残留：{err}");
            let _ = local.execute_batch("ROLLBACK");
        }
    }
}

fn atomic_write(
    sync: &mut Connection,
    local: &Connection,
    perform: impl FnOnce(&mut Connection) -> Result<(ProposalApplyResult, Option<Value>, Vec<DeferredLocalEffect>)>,
) -> Result<ProposalApplyResult> {
    if !local.is_autocommit() {
        return Err(StudioError::InvalidInput("提案暂时无法写入，请稍后重试。".into()));
    }
    sync.execute_batch("BEGIN IMMEDIATE")?;
    let staged: Result<(ProposalApplyResult, Vec<DeferredLocalEffect>)> = (|| {
        settle_proposal_writes(sync, local)?;
        let (result, snapshot, local_effects) = perform(sync)?;
        let id = Uuid::new_v4().to_string();
        let proposal = &result.proposal;
        let snapshot_json = snapshot.map(|value| value.to_string());
        let is_applied_status = proposal.status.is_applied();
        let applied_indices_json = (is_applied_status && !result.applied_indices.is_empty())
            .then(|| serde_json::to_string(&result.applied_indices).ok())
            .flatten();
        // 私有库先保存待完成状态，由藏品事务中的凭据决定重开时是否发布。
        sync.execute("INSERT INTO agent_proposal_commits (id) VALUES (?1)", [&id])?;
        local.execute(
            "INSERT INTO agent_proposal_transitions
             (id, proposal_id, status, applied_at, rollback_snapshot_json, applied_count, applied_indices_json)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
            params![
                id,
                proposal.id,
                proposal.status.as_str(),
                proposal.applied_at,
                snapshot_json,
                (is_applied_status || proposal.status == ProposalStatus::Noop).then_some(result.applied_count),
                applied_indices_json
            ],
        )?;
        sync.execute_batch("COMMIT")?;
        Ok((result, local_effects))
    })();
    if staged.is_err() && !sync.is_autocommit() {
        sync.execute_batch("ROLLBACK")?;
    }
    let (result, local_effects) = staged?;
    // 数据已提交。若私有库暂时无法同步，下次读取或执行提案时继续恢复。
    recover_proposal_writes(sync, local).map_err(|_| {
        StudioError::InvalidInput("藏品变更已保存，提案状态暂时无法同步。请重新打开对话查看。".into())
    })?;
    apply_deferred_local_effects(local, &local_effects);
    Ok(result)
}

pub fn cancel_pending_proposal(
    local_conn: &Connection,
    session_id: &str,
    proposal_id: &str,
    reason: Option<&str>,
) -> Result<Value> {
    let pid = proposal_id.trim();
    if pid.is_empty() {
        return Err(StudioError::InvalidInput("cancel_proposal 需要提供 proposal_id。".into()));
    }
    let Some((proposal, _)) = load_proposal(local_conn, pid)? else {
        return Err(StudioError::InvalidInput(format!("未找到提案 `{pid}`。")));
    };
    if proposal.session_id != session_id {
        return Err(StudioError::InvalidInput("不能撤回其他会话的提案。".into()));
    }
    if !proposal.status.is_pending() {
        return Err(StudioError::InvalidInput(format!(
            "提案 `{pid}` 当前状态为 `{}`，仅可撤回尚未确认的 pending 提案（已落库提案请提示用户点击卡片上的「撤销变更」或提交反向修正提案）。",
            proposal.status
        )));
    }
    reject_proposal(local_conn, pid)?;
    Ok(json!({
        "status": "cancelled",
        "proposalId": pid,
        "title": proposal.title,
        "reason": reason.unwrap_or("智能体已主动撤回该待确认提案"),
        "note": "该待确认提案已标记为已撤回/拒绝，不会写入资料库。",
    }))
}

/// 确认执行提案：抓取执行前快照、落地数据库变更并标记 `applied`（或在所有目标字段已达成时标为 `noop`）
pub fn commit_proposal(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_id: &str,
    selected_indices: Option<&[usize]>,
) -> Result<ProposalApplyResult> {
    commit_proposal_with_status(sync_conn, local_conn, proposal_id, selected_indices, ProposalStatus::Applied)
}

/// 分级自动审批提交：走与手动确认完全相同的事务与撤销快照链路，状态标记为 `auto_applied`（支持随时一键撤销）
pub fn commit_proposal_as_auto(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_id: &str,
) -> Result<ProposalApplyResult> {
    commit_proposal_with_status(sync_conn, local_conn, proposal_id, None, ProposalStatus::AutoApplied)
}

pub(super) fn log_proposal_lifecycle_event(
    local_conn: &Connection,
    session_id: &str,
    proposal_id: &str,
    event_type: &str,
    title: &str,
    status: &str,
    payload: &Value,
) {
    if let Err(err) = record_proposal_lifecycle_event(
        local_conn,
        session_id,
        proposal_id,
        event_type,
        title,
        status,
        payload,
    ) {
        eprintln!(
            "[animeow-agent] 记录提案生命周期轨迹失败 ({event_type} / {proposal_id}): {err}"
        );
    }
}

fn commit_proposal_with_status(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_id: &str,
    selected_indices: Option<&[usize]>,
    target_status: ProposalStatus,
) -> Result<ProposalApplyResult> {
    if let Ok(Some((prop, _))) = load_proposal(local_conn, proposal_id) {
        if super::assistant_ops::is_local_only_proposal_kind(&prop.kind) {
            return super::assistant_ops::commit_assistant_proposal(
                local_conn,
                proposal_id,
                selected_indices,
                target_status,
            );
        }
    }
    let result = atomic_write(sync_conn, local_conn, |sync| {
        commit_proposal_inner(sync, local_conn, proposal_id, selected_indices, target_status)
    });
    match &result {
        Ok(res) => {
            let prefix = if target_status == ProposalStatus::AutoApplied {
                "自动审批执行提案"
            } else {
                "确认执行提案"
            };
            log_proposal_lifecycle_event(
                local_conn,
                &res.proposal.session_id,
                &res.proposal.id,
                PROPOSAL_EVENT_APPLIED,
                &format!("{prefix}：{}", res.proposal.title),
                "ok",
                &json!({
                    "proposalId": res.proposal.id,
                    "kind": res.proposal.kind,
                    "proposalStatus": res.proposal.status,
                    "appliedCount": res.applied_count,
                    "appliedIndices": res.applied_indices,
                    "changedDomains": res.changed_domains,
                }),
            );
        }
        Err(err) => {
            let err_text = err.to_string();
            if let Err(update_err) = local_conn.execute(
                "UPDATE agent_proposals
                 SET last_attempt_failed = 1, last_error = ?2
                 WHERE id = ?1 AND status = 'pending'
                   AND NOT EXISTS (SELECT 1 FROM agent_proposal_transitions WHERE proposal_id = ?1)",
                params![proposal_id, err_text],
            ) {
                eprintln!(
                    "[animeow-agent] 记录提案失败状态异常 ({proposal_id}): {update_err}"
                );
            }
            if let Ok(Some((prop, _))) = load_proposal(local_conn, proposal_id) {
                log_proposal_lifecycle_event(
                    local_conn,
                    &prop.session_id,
                    &prop.id,
                    PROPOSAL_EVENT_APPLY_FAILED,
                    &format!("提案执行失败：{}", prop.title),
                    "error",
                    &json!({
                        "proposalId": prop.id,
                        "kind": prop.kind,
                        "proposalStatus": prop.status,
                        "targetStatus": target_status,
                        "error": err_text,
                    }),
                );
            }
        }
    }
    result
}

/// 多提案一键批量顺序提交：共享 `batch_group_id` 支持整批一键撤销；
/// 配合字段级乐观锁，修改不重叠字段的多份提案可连续成功提交；若某份提案全部目标已达成则标记 `noop`，字段冲突则跳过并保留精确报错。
pub fn commit_proposals_batch(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_ids: &[String],
    safe_only: bool,
) -> Result<crate::agent::types::BatchProposalCommitResult> {
    if proposal_ids.is_empty() {
        return Err(StudioError::InvalidInput("请选择至少一份待确认提案。".into()));
    }
    let batch_group_id = format!("bat_{}", &Uuid::new_v4().simple().to_string()[..12]);
    let mut outcomes = Vec::<crate::agent::types::BatchProposalItemOutcome>::new();
    let mut changed_domains = HashSet::<String>::new();
    let mut applied_proposals = 0usize;
    let mut noop_proposals = 0usize;
    let mut skipped_or_failed_proposals = 0usize;
    let mut total_applied_items = 0usize;

    for pid in proposal_ids {
        let Some((prop, _)) = load_proposal(local_conn, pid)? else {
            skipped_or_failed_proposals += 1;
            outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                proposal_id: pid.clone(),
                title: "未知提案".into(),
                outcome: "failed".into(),
                applied_count: 0,
                message: "提案不存在或已被清理".into(),
                proposal: None,
            });
            continue;
        };
        if !prop.status.is_pending() {
            let outcome_kind = if prop.status == ProposalStatus::Noop {
                noop_proposals += 1;
                "noop"
            } else {
                skipped_or_failed_proposals += 1;
                "skipped"
            };
            outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                proposal_id: prop.id.clone(),
                title: prop.title.clone(),
                outcome: outcome_kind.into(),
                applied_count: 0,
                message: format!("当前状态为 `{}`，已跳过", prop.status),
                proposal: Some(prop),
            });
            continue;
        }
        if safe_only && proposal_has_non_revertible_or_destructive_ops(&prop) {
            skipped_or_failed_proposals += 1;
            outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                proposal_id: prop.id.clone(),
                title: prop.title.clone(),
                outcome: "skipped".into(),
                applied_count: 0,
                message: "含删除或不可撤销操作，已按安全过滤跳过（请单独确认）".into(),
                proposal: Some(prop),
            });
            continue;
        }
        match commit_proposal(sync_conn, local_conn, pid, None) {
            Ok(mut applied) => {
                if applied.proposal.status == ProposalStatus::Noop {
                    noop_proposals += 1;
                    outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                        proposal_id: prop.id.clone(),
                        title: prop.title.clone(),
                        outcome: "noop".into(),
                        applied_count: 0,
                        message: applied.message,
                        proposal: Some(applied.proposal),
                    });
                } else {
                    if let Err(err) = crate::agent::storage::set_proposal_batch_group(local_conn, pid, &batch_group_id) {
                        eprintln!("[animeow-agent] 记录批量提交分组失败 ({pid} -> {batch_group_id}): {err}");
                    }
                    applied.proposal.batch_group_id = Some(batch_group_id.clone());
                    applied_proposals += 1;
                    total_applied_items += applied.applied_count;
                    for d in &applied.changed_domains {
                        changed_domains.insert(d.clone());
                    }
                    outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                        proposal_id: prop.id.clone(),
                        title: prop.title.clone(),
                        outcome: "applied".into(),
                        applied_count: applied.applied_count,
                        message: applied.message,
                        proposal: Some(applied.proposal),
                    });
                }
            }
            Err(err) => {
                skipped_or_failed_proposals += 1;
                let msg = err.to_string();
                let is_conflict = msg.contains("已被其他操作修改") || msg.contains("已过期") || msg.contains("已变化");
                let refreshed = load_proposal(local_conn, pid).ok().flatten().map(|(p, _)| p);
                outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                    proposal_id: prop.id.clone(),
                    title: prop.title.clone(),
                    outcome: if is_conflict { "conflict_skipped" } else { "failed" }.into(),
                    applied_count: 0,
                    message: msg,
                    proposal: refreshed,
                });
            }
        }
    }

    let mut domains: Vec<String> = changed_domains.into_iter().collect();
    domains.sort();
    let message = format!(
        "批量审批完成：已执行 {applied_proposals} 份提案（共 {total_applied_items} 项改动），无需执行 {noop_proposals} 份，跳过/失败 {skipped_or_failed_proposals} 份。"
    );
    Ok(crate::agent::types::BatchProposalCommitResult {
        batch_group_id,
        applied_proposals,
        noop_proposals,
        skipped_or_failed_proposals,
        total_applied_items,
        changed_domains: domains,
        outcomes,
        message,
    })
}

/// 按逆序整批撤销同属一个 `batch_group_id` 的所有可撤销提案。
pub fn revert_proposals_batch(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    batch_group_id: &str,
) -> Result<crate::agent::types::BatchProposalRevertResult> {
    let list = crate::agent::storage::load_proposals_by_batch_group(local_conn, batch_group_id)?;
    if list.is_empty() {
        return Err(StudioError::InvalidInput("未找到对应的批量提交记录。".into()));
    }
    let mut reverted_proposals = 0usize;
    let mut failed_proposals = 0usize;
    let mut changed_domains = HashSet::<String>::new();
    let mut outcomes = Vec::<crate::agent::types::BatchProposalItemOutcome>::new();

    for prop in list {
        if !prop.status.is_applied() || !prop.can_revert {
            continue;
        }
        match revert_proposal(sync_conn, local_conn, &prop.id) {
            Ok(res) => {
                reverted_proposals += 1;
                for d in &res.changed_domains {
                    changed_domains.insert(d.clone());
                }
                outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                    proposal_id: prop.id.clone(),
                    title: prop.title.clone(),
                    outcome: "reverted".into(),
                    applied_count: res.applied_count,
                    message: res.message,
                    proposal: Some(res.proposal),
                });
            }
            Err(err) => {
                failed_proposals += 1;
                outcomes.push(crate::agent::types::BatchProposalItemOutcome {
                    proposal_id: prop.id.clone(),
                    title: prop.title.clone(),
                    outcome: "failed".into(),
                    applied_count: 0,
                    message: err.to_string(),
                    proposal: Some(prop),
                });
            }
        }
    }

    let mut domains: Vec<String> = changed_domains.into_iter().collect();
    domains.sort();
    let message = format!(
        "整批撤销完成：已撤销 {reverted_proposals} 份提案，失败 {failed_proposals} 份。"
    );
    Ok(crate::agent::types::BatchProposalRevertResult {
        batch_group_id: batch_group_id.to_string(),
        reverted_proposals,
        failed_proposals,
        changed_domains: domains,
        outcomes,
        message,
    })
}

fn commit_proposal_inner(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_id: &str,
    selected_indices: Option<&[usize]>,
    target_status: ProposalStatus,
) -> Result<(ProposalApplyResult, Option<Value>, Vec<DeferredLocalEffect>)> {
    let (mut proposal, _) = load_proposal(local_conn, proposal_id)?
        .ok_or_else(|| StudioError::InvalidInput("提案不存在或已被清理".into()))?;
    if !proposal.status.is_pending() {
        return Err(StudioError::InvalidInput(format!(
            "该提案当前状态为 `{}`，无法重复执行",
            proposal.status
        )));
    }

    let ops = proposal
        .ops
        .as_array()
        .cloned()
        .filter(|ops| !ops.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("这份提案没有可执行的项目。".into()))?;
    let selected: Option<HashSet<usize>> =
        selected_indices.map(|sl| sl.iter().copied().collect());
    if selected.as_ref().is_some_and(|indices| indices.is_empty() || indices.iter().any(|&i| i >= ops.len())) {
        return Err(StudioError::InvalidInput("请选择有效的提案项目。".into()));
    }

    let mut acc = CommitAccumulator::new();
    match proposal.kind.as_str() {
        "work_mutations" => {
            super::work_ops::commit_work_mutations(
                sync_conn,
                local_conn,
                &ops,
                selected.as_ref(),
                &mut acc,
            )?;
        }
        "series_mutations" => {
            super::taxonomy_ops::commit_series_mutations(
                sync_conn,
                local_conn,
                &ops,
                selected.as_ref(),
                &mut acc,
            )?;
        }
        "tag_mutations" => {
            super::taxonomy_ops::commit_tag_mutations(
                sync_conn,
                &ops,
                selected.as_ref(),
                &mut acc,
            )?;
        }
        "character_mutations" => {
            super::character_ops::commit_character_mutations(
                sync_conn,
                local_conn,
                &ops,
                selected.as_ref(),
                &mut acc,
            )?;
        }
        "merge_duplicates" => {
            super::taxonomy_ops::commit_merge_duplicates(
                sync_conn,
                local_conn,
                &ops,
                selected.as_ref(),
                &mut acc,
            )?;
        }
        _ => {}
    }
    let CommitAccumulator {
        applied_count,
        noop_skipped_count,
        applied_indices,
        all_reversible,
        changed_domains,
        rollback_ops,
        local_effects,
    } = acc;

    if applied_count == 0 && noop_skipped_count > 0 {
        proposal.status = ProposalStatus::Noop;
        proposal.applied_at = None;
        proposal.applied_count = Some(0);
        proposal.applied_indices = Some(Vec::new());
        proposal.can_revert = false;
        proposal.last_attempt_failed = false;
        proposal.last_error = Some("所有目标字段当前值已达成，无需重复执行。".into());
        return Ok((
            ProposalApplyResult {
                message: "所有目标字段当前值已达成，已标记为无需重复执行（no-op）。".into(),
                proposal,
                applied_count: 0,
                applied_indices: Vec::new(),
                changed_domains: Vec::new(),
            },
            None,
            Vec::new(),
        ));
    }

    proposal.status = target_status;
    proposal.applied_at = Some(Utc::now().to_rfc3339());
    proposal.applied_count = Some(applied_count);
    proposal.applied_indices = Some(applied_indices.clone());
    proposal.last_attempt_failed = false;
    proposal.last_error = None;
    let snap = if rollback_ops.is_empty() || !all_reversible {
        None
    } else {
        Some(Value::Array(rollback_ops))
    };
    proposal.can_revert = snap.is_some();

    let mut domains: Vec<String> = changed_domains.into_iter().collect();
    domains.sort();

    Ok((ProposalApplyResult {
        message: if applied_count < ops.len() {
            format!("已执行 {} 项变更，未勾选或已达成 {} 项", applied_count, ops.len() - applied_count)
        } else {
            format!("已执行 {} 项变更", applied_count)
        },
        proposal,
        applied_count,
        applied_indices,
        changed_domains: domains,
    }, snap, local_effects))
}

pub fn reject_proposal(local_conn: &Connection, proposal_id: &str) -> Result<AgentProposal> {
    let (mut proposal, _) = load_proposal(local_conn, proposal_id)?
        .ok_or_else(|| StudioError::InvalidInput("提案不存在".into()))?;
    let changed = local_conn.execute(
        "UPDATE agent_proposals SET status = ?1 WHERE id = ?2 AND status = ?3",
        params![
            ProposalStatus::Rejected.as_str(),
            proposal_id,
            ProposalStatus::Pending.as_str()
        ],
    )?;
    if changed != 1 {
        return Err(StudioError::InvalidInput("该提案已被处理，请重新打开对话查看。".into()));
    }
    proposal.status = ProposalStatus::Rejected;
    proposal.can_revert = false;
    log_proposal_lifecycle_event(
        local_conn,
        &proposal.session_id,
        &proposal.id,
        PROPOSAL_EVENT_REJECTED,
        &format!("拒绝提案：{}", proposal.title),
        "ok",
        &json!({
            "proposalId": proposal.id,
            "kind": proposal.kind,
            "proposalStatus": "rejected",
        }),
    );
    Ok(proposal)
}

pub fn revert_proposal(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_id: &str,
) -> Result<ProposalApplyResult> {
    if let Ok(Some((prop, _))) = load_proposal(local_conn, proposal_id) {
        if super::assistant_ops::is_local_only_proposal_kind(&prop.kind) {
            return super::assistant_ops::revert_assistant_proposal(local_conn, proposal_id);
        }
    }
    let result = atomic_write(sync_conn, local_conn, |sync| {
        revert_proposal_inner(sync, local_conn, proposal_id)
    })?;
    log_proposal_lifecycle_event(
        local_conn,
        &result.proposal.session_id,
        &result.proposal.id,
        PROPOSAL_EVENT_REVERTED,
        &format!("撤销提案：{}", result.proposal.title),
        "ok",
        &json!({
            "proposalId": result.proposal.id,
            "kind": result.proposal.kind,
            "proposalStatus": result.proposal.status,
            "revertedCount": result.applied_count,
            "changedDomains": result.changed_domains,
        }),
    );
    Ok(result)
}

fn revert_proposal_inner(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    proposal_id: &str,
) -> Result<(ProposalApplyResult, Option<Value>, Vec<DeferredLocalEffect>)> {
    let (mut proposal, snap_opt) = load_proposal(local_conn, proposal_id)?
        .ok_or_else(|| StudioError::InvalidInput("提案不存在".into()))?;
    if !proposal.status.is_applied() {
        return Err(StudioError::InvalidInput("只有已执行的提案才支持撤销".into()));
    }
    let Some(Value::Array(rollback_ops)) = snap_opt else {
        return Err(StudioError::InvalidInput("该提案未记录可逆快照，无法自动撤销".into()));
    };

    let mut reverted = 0usize;
    let mut changed_domains = HashSet::<String>::new();
    let mut local_effects = Vec::<DeferredLocalEffect>::new();

    let current_items = if proposal.kind == "work_mutations" { query_curator_items(sync_conn, local_conn)? } else { Vec::new() };
    let indexed: std::collections::HashMap<_, _> = current_items.iter()
        .map(|item| ((item.kind.as_str(), item.id), item)).collect();
    for rop in rollback_ops.iter().rev() {
        let typ = rop.get("type").and_then(|v| v.as_str()).unwrap_or("");
        match typ {
            "restore_work_fields" => {
                let kind = rop["kind"].as_str().unwrap_or("");
                let id = rop["id"].as_i64().unwrap_or(0);
                let item = indexed.get(&(kind, id)).copied();
                let old_snapshot = rop["old"].as_str().unwrap_or("");
                let applied_snapshot = rop["applied"].as_str().unwrap_or("");
                let current = raw_work_fields_matching_snapshot(sync_conn, kind, id, applied_snapshot)?;
                let rev_mismatch = if let Some(expected_content) =
                    rop.get("expectedContentRevision").and_then(Value::as_str)
                {
                    check_content_revision(item, Some(expected_content)).is_err()
                } else if let Some(expected) = rop.get("expectedRevision").and_then(Value::as_str) {
                    check_revision(item, Some(expected)).is_err()
                } else {
                    false
                };
                if current.as_str() != applied_snapshot
                    || item.is_none()
                    || rev_mismatch
                {
                    return Err(StudioError::InvalidInput("作品在提案应用后已有新修改，无法安全撤销。".into()));
                }
                if rop["tagLinks"].is_array() || rop["tags"].is_array() {
                    restore_tag_links(sync_conn, id, &rop["tagLinks"], &rop["tags"])?;
                    changed_domains.insert("tags".into());
                }
                if let Some(link) = rop.get("externalLink") {
                    crate::repository::external_binding::revert_anime_bangumi_binding(sync_conn, id, link)?;
                }
                let now = Utc::now();
                let updated_at = if matches!(kind, "anime" | "book") {
                    json!(now.timestamp_millis())
                } else {
                    json!(now.to_rfc3339_opts(chrono::SecondsFormat::Millis, true))
                };
                restore_work_fields_from_snapshot(sync_conn, kind, id, old_snapshot, &updated_at.to_string())?;
                if let Some(prev_fsrc) = rop.get("previousFieldSources").and_then(Value::as_object) {
                    for (fname, prev_val) in prev_fsrc {
                        match prev_val.as_str() {
                            Some(src) if !src.trim().is_empty() => {
                                local_effects.push(DeferredLocalEffect::RecordFieldSource {
                                    kind: kind.to_string(),
                                    work_id: id,
                                    field: fname.clone(),
                                    source: src.to_string(),
                                });
                            }
                            _ => {
                                local_effects.push(DeferredLocalEffect::DeleteFieldSource {
                                    kind: kind.to_string(),
                                    work_id: id,
                                    field: fname.clone(),
                                });
                            }
                        }
                    }
                }
                changed_domains.insert("items".into());
                reverted += 1;
            }
            "restore_cell" => {
                return Err(StudioError::InvalidInput("旧版提案缺少用于安全撤销的记录，请在作品详情中核对。".into()));
            }
            "soft_delete_created" => {
                if rop["inserted"] != true {
                    return Err(StudioError::InvalidInput("旧提案无法确认是否新增了此作品。请在藏品详情中核对。".into()));
                }
                let kind = rop.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                let id = rop.get("id").and_then(|v| v.as_i64()).unwrap_or(0);
                if let Some(expected_content) =
                    rop.get("expectedContentRevision").and_then(Value::as_str)
                {
                    check_content_revision(indexed.get(&(kind, id)).copied(), Some(expected_content))?;
                } else {
                    check_revision(indexed.get(&(kind, id)).copied(), rop["expectedRevision"].as_str())?;
                }
                soft_delete_curator_item(sync_conn, kind, id)?;
                changed_domains.insert("items".into());
                reverted += 1;
            }
            "restore_soft_deleted" => {
                let kind = rop.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                let id = rop.get("id").and_then(|v| v.as_i64()).unwrap_or(0);
                let applied_snapshot = rop["applied"].as_str().unwrap_or("");
                if raw_work_fields_matching_snapshot(sync_conn, kind, id, applied_snapshot)?.as_str() != applied_snapshot {
                    return Err(StudioError::InvalidInput("回收站里的作品已变化，无法安全撤销。".into()));
                }
                let table = match kind {
                    "game" => "games",
                    "audio" => "audio_works",
                    _ => "animes",
                };
                let changed = sync_conn.execute(
                    &format!("UPDATE {table} SET deletedAt = NULL WHERE id = ?1 AND deletedAt IS NOT NULL"),
                    params![id],
                )?;
                if changed != 1 {
                    return Err(StudioError::InvalidInput("回收站里的作品已变化，无法安全撤销。".into()));
                }
                changed_domains.insert("items".into());
                reverted += 1;
            }
            "restore_series_assignments" => {
                if let Some(entries) = rop.get("entries").and_then(|v| v.as_array()) {
                    for e in entries {
                        let kind = e.get("kind").and_then(|v| v.as_str()).unwrap_or("anime");
                        let wid = e.get("work_id").and_then(|v| v.as_i64()).unwrap_or(0);
                        let prev = e.get("prev_series").and_then(|v| v.as_str());
                        let prev_role = e.get("prev_role").and_then(|v| v.as_str());
                        if let Some(ps) = prev {
                            batch_assign_series(
                                sync_conn,
                                &[(kind.to_string(), wid)],
                                ps,
                                prev_role,
                            )?;
                        } else if kind == "anime" || kind == "book" {
                            sync_conn.execute(
                                "UPDATE animes SET seriesId = NULL, seriesRole = NULL WHERE id = ?1",
                                params![wid],
                            )?;
                        }
                    }
                    changed_domains.insert("items".into());
                    changed_domains.insert("series".into());
                    reverted += 1;
                }
            }
            "rename_series" => {
                let sid = rop.get("series_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let old = rop.get("old_name").and_then(|v| v.as_str()).unwrap_or("");
                rename_series(sync_conn, sid, old)?;
                changed_domains.insert("items".into());
                changed_domains.insert("series".into());
                reverted += 1;
            }
            "rename_tag" => {
                let tid = rop.get("tag_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let old = rop.get("old_name").and_then(|v| v.as_str()).unwrap_or("");
                rename_tag(sync_conn, tid, old)?;
                changed_domains.insert("items".into());
                changed_domains.insert("tags".into());
                reverted += 1;
            }
            "toggle_tag_blocked" => {
                let tid = rop.get("tag_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let blocked = rop.get("blocked").and_then(|v| v.as_bool()).unwrap_or(false);
                toggle_tag_blocked(sync_conn, tid, blocked)?;
                changed_domains.insert("tags".into());
                reverted += 1;
            }
            "restore_purged_tag" => {
                let snap: PurgedTagSnapshot = serde_json::from_value(
                    rop.get("snapshot").cloned().unwrap_or(Value::Null),
                )
                .map_err(|e| StudioError::InvalidInput(format!("无法读取被清理标签快照：{e}")))?;
                restore_purged_tag(sync_conn, &snap)?;
                changed_domains.insert("tags".into());
                reverted += 1;
            }
            "delete_character" => {
                let cid = rop.get("character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                delete_character(sync_conn, cid)?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "unlink_work" => {
                let cid = rop.get("character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let aid = rop.get("anime_id").and_then(|v| v.as_i64()).unwrap_or(0);
                unlink_character_work(sync_conn, cid, aid)?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "relink_work" => {
                let cid = rop.get("character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let aid = rop.get("anime_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let role = rop.get("role_name").and_then(|v| v.as_str());
                let va = rop.get("voice_actor").and_then(|v| v.as_str());
                link_character_work_with_propagation(sync_conn, cid, aid, role, va, false)?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "delete_relation" => {
                let rid = rop.get("relation_id").and_then(|v| v.as_i64()).unwrap_or(0);
                delete_character_relation(sync_conn, rid)?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "restore_relation" => {
                if let Some(rel) = rop.get("relation") {
                    let src_id = rel.get("source_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                    let dst_id = rel.get("target_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                    if src_id > 0 && dst_id > 0 {
                        let _ = upsert_character_relation_with_propagation(
                            sync_conn,
                            &UpsertCharacterRelationInput {
                                id: None,
                                source_character_id: src_id,
                                target_character_id: dst_id,
                                relation_type: rel
                                    .get("relation_type")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("关联")
                                    .into(),
                                source_role: rel.get("source_role").and_then(|v| v.as_str()).map(str::to_string),
                                target_role: rel.get("target_role").and_then(|v| v.as_str()).map(str::to_string),
                                note: rel.get("note").and_then(|v| v.as_str()).map(str::to_string),
                                strength: rel.get("strength").and_then(|v| v.as_i64()),
                            },
                            false,
                        )?;
                    }
                }
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "restore_character_row" => {
                let cs = &rop["character"];
                let id = cs["id"].as_i64().ok_or_else(|| StudioError::InvalidInput("缺少待恢复的角色编号".into()))?;
                write_character_fields(sync_conn, id, cs)?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "restore_character_fields" => {
                let id = rop["character_id"].as_i64().ok_or_else(|| StudioError::InvalidInput("缺少待恢复的角色编号".into()))?;
                let current = read_character_fields(sync_conn, id)?;
                let applied = rop["applied"].as_object().ok_or_else(|| StudioError::InvalidInput("角色撤销记录不完整".into()))?;
                if applied.iter().any(|(field, value)| current.get(field) != Some(value)) {
                    return Err(StudioError::InvalidInput(format!("角色 #{id} 的提案字段已被再次修改，无法安全撤销。")));
                }
                write_character_fields(sync_conn, id, &rop["previous"])?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "restore_character_tags" => {
                let cid = rop.get("character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                let tvec: Vec<String> = rop
                    .get("tags")
                    .and_then(|v| v.as_array())
                    .map(|arr| arr.iter().filter_map(|v| v.as_str().map(str::to_string)).collect())
                    .unwrap_or_default();
                set_character_tags(sync_conn, cid, &tvec)?;
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "restore_relation_exact" => {
                if let Some(rel) = rop.get("relation") {
                    let rid = rel.get("id").and_then(|v| v.as_i64());
                    let src_id = rel.get("source_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                    let dst_id = rel.get("target_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                    if src_id > 0 && dst_id > 0 {
                        let _ = upsert_character_relation_with_propagation(
                            sync_conn,
                            &UpsertCharacterRelationInput {
                                id: rid,
                                source_character_id: src_id,
                                target_character_id: dst_id,
                                relation_type: rel
                                    .get("relation_type")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("关联")
                                    .into(),
                                source_role: rel.get("source_role").and_then(|v| v.as_str()).map(str::to_string),
                                target_role: rel.get("target_role").and_then(|v| v.as_str()).map(str::to_string),
                                note: rel.get("note").and_then(|v| v.as_str()).map(str::to_string),
                                strength: rel.get("strength").and_then(|v| v.as_i64()),
                            },
                            false,
                        )?;
                    }
                }
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            "restore_merged_group" => {
                let kind = rop["kind"].as_str().unwrap_or("anime");
                let keep_id = rop["keepId"].as_i64().unwrap_or(0);
                let keep_applied_snapshot = rop["keepAppliedFields"].as_str().unwrap_or("");
                let cur_keep = raw_work_fields_matching_snapshot(sync_conn, kind, keep_id, keep_applied_snapshot)?;
                if cur_keep.as_str() != keep_applied_snapshot {
                    return Err(StudioError::InvalidInput(format!(
                        "主条目 #{keep_id} 在合并后又有新修改，无法安全撤销。"
                    )));
                }
                let cur_keep_ext = read_work_external_tuple(sync_conn, kind, keep_id)?;
                if cur_keep_ext != rop["keepAppliedExt"] {
                    return Err(StudioError::InvalidInput(format!(
                        "主条目 #{keep_id} 的外部绑定在合并后已变化，无法安全撤销。"
                    )));
                }
                // 1) 先清空主条目外链，避免恢复副条目外链时撞唯一索引
                write_work_external_tuple(sync_conn, kind, keep_id, &json!(null))?;
                // 2) 还原主条目字段与标签
                let now = Utc::now();
                let updated_at = if matches!(kind, "anime" | "book") {
                    json!(now.timestamp_millis())
                } else {
                    json!(now.to_rfc3339_opts(chrono::SecondsFormat::Millis, true))
                };
                restore_work_fields_from_snapshot(
                    sync_conn,
                    kind,
                    keep_id,
                    rop["keepOldFields"].as_str().unwrap_or(""),
                    &updated_at.to_string(),
                )?;
                if rop["keepOldTagLinks"].is_array() {
                    restore_tag_links(sync_conn, keep_id, &rop["keepOldTagLinks"], &Value::Null)?;
                    changed_domains.insert("tags".into());
                }
                write_work_external_tuple(sync_conn, kind, keep_id, &rop["keepOldExt"])?;
                // 3) 还原每一条被合并的副条目（字段、标签与外链）
                if let Some(drops) = rop["drops"].as_array() {
                    for d in drops {
                        let did = d["id"].as_i64().unwrap_or(0);
                        restore_work_fields_from_snapshot(
                            sync_conn,
                            kind,
                            did,
                            d["oldFields"].as_str().unwrap_or(""),
                            &updated_at.to_string(),
                        )?;
                        if d["tagLinks"].is_array() {
                            restore_tag_links(sync_conn, did, &d["tagLinks"], &Value::Null)?;
                        }
                        write_work_external_tuple(sync_conn, kind, did, &d["ext"])?;
                    }
                }
                changed_domains.insert("items".into());
                reverted += 1;
            }
            "restore_character" => {
                if let Some(cs) = rop.get("character") {
                    let orig_id = cs.get("id").and_then(|v| v.as_i64()).unwrap_or(0);
                    // 撤销前先核对关联作品与关系对端角色是否仍存在，任何缺失均触发事务回滚并明确提示
                    if let Some(links) = rop.get("works").and_then(|v| v.as_array()) {
                        for lk in links {
                            let aid = lk.get("anime_id").and_then(|v| v.as_i64()).unwrap_or(0);
                            if aid > 0 {
                                let exists: bool = sync_conn.query_row(
                                    "SELECT EXISTS(SELECT 1 FROM animes WHERE id = ?1 AND deletedAt IS NULL)",
                                    [aid],
                                    |r| r.get(0),
                                )?;
                                if !exists {
                                    return Err(StudioError::InvalidInput(format!(
                                        "无法完整撤销删除角色 #{orig_id}：关联作品 #{aid} 已不存在或已入回收站，请先恢复该作品。"
                                    )));
                                }
                            }
                        }
                    }
                    if let Some(rels) = rop.get("relations").and_then(|v| v.as_array()) {
                        for rel in rels {
                            let sid = rel.get("source_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                            let tid = rel.get("target_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                            let peer = if sid == orig_id { tid } else { sid };
                            if peer > 0 && peer != orig_id {
                                let exists: bool = sync_conn.query_row(
                                    "SELECT EXISTS(SELECT 1 FROM characters WHERE id = ?1)",
                                    [peer],
                                    |r| r.get(0),
                                )?;
                                if !exists {
                                    let rtype = rel.get("relation_type").and_then(Value::as_str).unwrap_or("关联");
                                    return Err(StudioError::InvalidInput(format!(
                                        "无法完整撤销删除角色 #{orig_id}：关系「{rtype}」的对端角色 #{peer} 已不存在，已回滚本次撤销。"
                                    )));
                                }
                            }
                        }
                    }

                    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
                    sync_conn.execute(
                        "INSERT OR REPLACE INTO characters
                         (id, bgmId, name, nameCn, imageUrl, summary, gender, birthMonth, birthDay, bloodType, rating, review, updatedAt)
                         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
                        params![
                            orig_id,
                            cs.get("bgm_id").and_then(|v| v.as_i64()),
                            cs.get("name").and_then(|v| v.as_str()).unwrap_or(""),
                            cs.get("name_cn").and_then(|v| v.as_str()),
                            cs.get("image_url").and_then(|v| v.as_str()),
                            cs.get("summary").and_then(|v| v.as_str()),
                            cs.get("gender").and_then(|v| v.as_str()),
                            cs.get("birth_month").and_then(|v| v.as_i64()),
                            cs.get("birth_day").and_then(|v| v.as_i64()),
                            cs.get("blood_type").and_then(|v| v.as_str()),
                            cs.get("rating").and_then(|v| v.as_i64()),
                            cs.get("review").and_then(|v| v.as_str()),
                            now,
                        ],
                    )?;
                    if let Some(links) = rop.get("works").and_then(|v| v.as_array()) {
                        for lk in links {
                            let aid = lk.get("anime_id").and_then(|v| v.as_i64()).unwrap_or(0);
                            if aid > 0 {
                                link_character_work_with_propagation(
                                    sync_conn,
                                    orig_id,
                                    aid,
                                    lk.get("role_name").and_then(|v| v.as_str()),
                                    lk.get("voice_actor").and_then(|v| v.as_str()),
                                    false,
                                )?;
                            }
                        }
                    }
                    if let Some(rels) = rop.get("relations").and_then(|v| v.as_array()) {
                        for rel in rels {
                            let sid = rel.get("source_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                            let tid = rel.get("target_character_id").and_then(|v| v.as_i64()).unwrap_or(0);
                            if sid > 0 && tid > 0 {
                                upsert_character_relation_with_propagation(
                                    sync_conn,
                                    &UpsertCharacterRelationInput {
                                        id: None,
                                        source_character_id: sid,
                                        target_character_id: tid,
                                        relation_type: rel
                                            .get("relation_type")
                                            .and_then(|v| v.as_str())
                                            .unwrap_or("关联")
                                            .into(),
                                        source_role: rel.get("source_role").and_then(|v| v.as_str()).map(str::to_string),
                                        target_role: rel.get("target_role").and_then(|v| v.as_str()).map(str::to_string),
                                        note: rel.get("note").and_then(|v| v.as_str()).map(str::to_string),
                                        strength: rel.get("strength").and_then(|v| v.as_i64()),
                                    },
                                    false,
                                )?;
                            }
                        }
                    }
                    if let Some(tags) = rop.get("tags").and_then(|v| v.as_array()) {
                        let tvec: Vec<String> = tags
                            .iter()
                            .filter_map(|v| v.as_str().map(str::to_string))
                            .collect();
                        if !tvec.is_empty() {
                            set_character_tags(sync_conn, orig_id, &tvec)?;
                        }
                    }
                }
                changed_domains.insert("characters".into());
                reverted += 1;
            }
            _ => return Err(StudioError::InvalidInput("提案包含无法撤销的操作。".into())),
        }
    }

    if let Some(created) = rollback_ops.first().and_then(|op| op.get("createdTags")) {
        let created: Vec<(i64, String)> = serde_json::from_value(created.clone())?;
        let mut stmt = sync_conn.prepare_cached(
            "DELETE FROM tags WHERE id = ?1 AND json_array(name,color,blocked,sortOrder) = ?2
             AND NOT EXISTS (SELECT 1 FROM anime_tags WHERE tagId = ?1)
             AND NOT EXISTS (SELECT 1 FROM games WHERE instr(lower(games.tags), lower(tags.name)) > 0)
             AND NOT EXISTS (SELECT 1 FROM audio_works WHERE instr(lower(audio_works.tags), lower(tags.name)) > 0)",
        )?;
        for (id, definition) in created {
            stmt.execute(params![id, definition])?;
        }
    }

    proposal.status = ProposalStatus::Reverted;
    proposal.can_revert = false;
    let mut domains: Vec<String> = changed_domains.into_iter().collect();
    domains.sort();

    Ok((ProposalApplyResult {
        message: format!("已撤销 {reverted} 项变更并恢复原值"),
        proposal,
        applied_count: reverted,
        applied_indices: vec![],
        changed_domains: domains,
    }, None, local_effects))
}
