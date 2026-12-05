use crate::agent::types::{AgentProposal, ProposalItemDiff, ProposalStatus};
use crate::Result;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};

pub fn save_proposal_record(
    conn: &Connection,
    proposal: &AgentProposal,
    rollback_snapshot: Option<&Value>,
) -> Result<()> {
    let ops_json = serde_json::to_string(&proposal.ops)?;
    let diff_json = serde_json::to_string(&proposal.diffs)?;
    let snap_json = rollback_snapshot.and_then(|v| serde_json::to_string(v).ok());
    let applied_indices_json = proposal
        .applied_indices
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let overlap_json = if proposal.overlap_warnings.is_empty() {
        None
    } else {
        serde_json::to_string(&proposal.overlap_warnings).ok()
    };
    conn.execute(
        "INSERT INTO agent_proposals (
            id, session_id, kind, title, summary, status, ops_json, diff_preview_json,
            rollback_snapshot_json, applied_count, applied_indices_json,
            last_attempt_failed, last_error, batch_group_id, overlap_warnings_json,
            created_at, applied_at
        ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17)
        ON CONFLICT(id) DO UPDATE SET
            status = excluded.status,
            rollback_snapshot_json = COALESCE(excluded.rollback_snapshot_json, agent_proposals.rollback_snapshot_json),
            applied_count = COALESCE(excluded.applied_count, agent_proposals.applied_count),
            applied_indices_json = COALESCE(excluded.applied_indices_json, agent_proposals.applied_indices_json),
            last_attempt_failed = excluded.last_attempt_failed,
            last_error = excluded.last_error,
            batch_group_id = COALESCE(excluded.batch_group_id, agent_proposals.batch_group_id),
            overlap_warnings_json = COALESCE(excluded.overlap_warnings_json, agent_proposals.overlap_warnings_json),
            applied_at = excluded.applied_at",
        params![
            proposal.id,
            proposal.session_id,
            proposal.kind,
            proposal.title,
            proposal.summary,
            proposal.status.as_str(),
            ops_json,
            diff_json,
            snap_json,
            proposal.applied_count.map(|n| n as i64),
            applied_indices_json,
            if proposal.last_attempt_failed { 1i64 } else { 0i64 },
            proposal.last_error,
            proposal.batch_group_id,
            overlap_json,
            proposal.created_at,
            proposal.applied_at
        ],
    )?;
    Ok(())
}

/// 覆盖恢复主库后使所有历史待确认提案失效，防止跨库同 ID 误写
pub fn invalidate_pending_proposals_on_overwrite(conn: &Connection) -> Result<usize> {
    let changed = conn.execute(
        "UPDATE agent_proposals SET status = ?1 WHERE status = ?2",
        params![ProposalStatus::Expired.as_str(), ProposalStatus::Pending.as_str()],
    )?;
    Ok(changed)
}

pub fn set_proposal_batch_group(conn: &Connection, proposal_id: &str, batch_group_id: &str) -> Result<()> {
    conn.execute(
        "UPDATE agent_proposals SET batch_group_id = ?1 WHERE id = ?2",
        params![batch_group_id, proposal_id],
    )?;
    Ok(())
}

pub fn mark_proposal_noop(conn: &Connection, proposal_id: &str, note: Option<&str>) -> Result<()> {
    conn.execute(
        "UPDATE agent_proposals
         SET status = ?1, last_attempt_failed = 0, last_error = ?2, applied_count = 0
         WHERE id = ?3 AND status = ?4",
        params![ProposalStatus::Noop.as_str(), note, proposal_id, ProposalStatus::Pending.as_str()],
    )?;
    Ok(())
}

pub fn load_proposals_by_batch_group(conn: &Connection, batch_group_id: &str) -> Result<Vec<AgentProposal>> {
    let mut stmt = conn.prepare(
        "SELECT id, session_id, kind, title, summary, status, ops_json, diff_preview_json,
                rollback_snapshot_json, created_at, applied_at, applied_count, applied_indices_json,
                last_attempt_failed, last_error, batch_group_id, overlap_warnings_json
         FROM agent_proposals
         WHERE batch_group_id = ?1
         ORDER BY applied_at DESC, created_at DESC",
    )?;
    let rows = stmt.query_map(params![batch_group_id], |row| {
        let ops_json: String = row.get(6)?;
        let diff_json: String = row.get(7)?;
        let snap_json: Option<String> = row.get(8)?;
        let status = ProposalStatus::from_db_str(&row.get::<_, String>(5)?);
        let applied_count: Option<usize> = row.get::<_, Option<i64>>(11)?.map(|v| v.max(0) as usize);
        let applied_indices: Option<Vec<usize>> = row
            .get::<_, Option<String>>(12)?
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<usize>>(s).ok());
        let overlap_warnings: Vec<String> = row
            .get::<_, Option<String>>(16)?
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<String>>(s).ok())
            .unwrap_or_default();
        let can_revert = status.is_applied() && snap_json.is_some();
        Ok(AgentProposal {
            id: row.get(0)?,
            session_id: row.get(1)?,
            kind: row.get(2)?,
            title: row.get(3)?,
            summary: row.get(4)?,
            can_revert,
            status,
            ops: serde_json::from_str(&ops_json).unwrap_or(Value::Null),
            diffs: serde_json::from_str::<Vec<ProposalItemDiff>>(&diff_json).unwrap_or_default(),
            applied_count,
            applied_indices,
            last_attempt_failed: row.get::<_, i64>(13).unwrap_or(0) != 0,
            last_error: row.get(14)?,
            batch_group_id: row.get(15)?,
            overlap_warnings,
            created_at: row.get(9)?,
            applied_at: row.get(10)?,
        })
    })?;
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

pub fn load_proposal(conn: &Connection, proposal_id: &str) -> Result<Option<(AgentProposal, Option<Value>)>> {
    let row = conn
        .query_row(
            "SELECT id, session_id, kind, title, summary, status, ops_json, diff_preview_json,
                    rollback_snapshot_json, created_at, applied_at, applied_count, applied_indices_json,
                    last_attempt_failed, last_error, batch_group_id, overlap_warnings_json
             FROM agent_proposals
             WHERE id = ?1",
            params![proposal_id],
            |row| {
                let ops_json: String = row.get(6)?;
                let diff_json: String = row.get(7)?;
                let snap_json: Option<String> = row.get(8)?;
                let snap_val: Option<Value> = snap_json
                    .as_deref()
                    .and_then(|s| serde_json::from_str(s).ok());
                let status = ProposalStatus::from_db_str(&row.get::<_, String>(5)?);
                let can_revert = status.is_applied() && snap_val.is_some();
                let applied_count: Option<usize> = row.get::<_, Option<i64>>(11)?.map(|v| v.max(0) as usize);
                let applied_indices: Option<Vec<usize>> = row
                    .get::<_, Option<String>>(12)?
                    .as_deref()
                    .and_then(|s| serde_json::from_str::<Vec<usize>>(s).ok());
                let overlap_warnings: Vec<String> = row
                    .get::<_, Option<String>>(16)?
                    .as_deref()
                    .and_then(|s| serde_json::from_str::<Vec<String>>(s).ok())
                    .unwrap_or_default();
                Ok((
                    AgentProposal {
                        id: row.get(0)?,
                        session_id: row.get(1)?,
                        kind: row.get(2)?,
                        title: row.get(3)?,
                        summary: row.get(4)?,
                        status,
                        ops: serde_json::from_str(&ops_json).unwrap_or(Value::Null),
                        diffs: serde_json::from_str::<Vec<ProposalItemDiff>>(&diff_json)
                            .unwrap_or_default(),
                        can_revert,
                        applied_count,
                        applied_indices,
                        last_attempt_failed: row.get::<_, i64>(13).unwrap_or(0) != 0,
                        last_error: row.get(14)?,
                        batch_group_id: row.get(15)?,
                        overlap_warnings,
                        created_at: row.get(9)?,
                        applied_at: row.get(10)?,
                    },
                    snap_val,
                ))
            },
        )
        .optional()?;
    Ok(row)
}

pub fn load_session_proposals(conn: &Connection, session_id: &str) -> Result<Vec<AgentProposal>> {
    let mut stmt = conn.prepare(
        "SELECT id, session_id, kind, title, summary, status, ops_json, diff_preview_json,
                rollback_snapshot_json, created_at, applied_at, applied_count, applied_indices_json,
                last_attempt_failed, last_error, batch_group_id, overlap_warnings_json
         FROM agent_proposals
         WHERE session_id = ?1
         ORDER BY created_at ASC",
    )?;
    let rows = stmt.query_map(params![session_id], |row| {
        let ops_json: String = row.get(6)?;
        let diff_json: String = row.get(7)?;
        let snap_json: Option<String> = row.get(8)?;
        let status = ProposalStatus::from_db_str(&row.get::<_, String>(5)?);
        let applied_count: Option<usize> = row.get::<_, Option<i64>>(11)?.map(|v| v.max(0) as usize);
        let applied_indices: Option<Vec<usize>> = row
            .get::<_, Option<String>>(12)?
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<usize>>(s).ok());
        let overlap_warnings: Vec<String> = row
            .get::<_, Option<String>>(16)?
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<String>>(s).ok())
            .unwrap_or_default();
        Ok(AgentProposal {
            id: row.get(0)?,
            session_id: row.get(1)?,
            kind: row.get(2)?,
            title: row.get(3)?,
            summary: row.get(4)?,
            can_revert: status.is_applied() && snap_json.is_some(),
            status,
            ops: serde_json::from_str(&ops_json).unwrap_or(Value::Null),
            diffs: serde_json::from_str::<Vec<ProposalItemDiff>>(&diff_json).unwrap_or_default(),
            applied_count,
            applied_indices,
            last_attempt_failed: row.get::<_, i64>(13).unwrap_or(0) != 0,
            last_error: row.get(14)?,
            batch_group_id: row.get(15)?,
            overlap_warnings,
            created_at: row.get(9)?,
            applied_at: row.get(10)?,
        })
    })?;
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

pub fn read_proposal_statuses(conn: &Connection, session_id: &str, id: Option<&str>) -> Result<Vec<Value>> {
    read_proposal_statuses_paged(conn, session_id, id, 0, 50)
}

pub fn read_proposal_statuses_paged(
    conn: &Connection,
    session_id: &str,
    id: Option<&str>,
    offset: usize,
    limit: usize,
) -> Result<Vec<Value>> {
    let include_details = id.is_some();
    let page_limit = limit.clamp(1, 100);
    let mut stmt = conn.prepare(
        "SELECT id, title, status, json_array_length(ops_json),
                coalesce(applied_count, case when status in ('applied', 'auto_applied') then json_array_length(rollback_snapshot_json) end),
                last_attempt_failed, rollback_snapshot_json, created_at, applied_at, diff_preview_json, applied_indices_json,
                last_error, batch_group_id, overlap_warnings_json
         FROM agent_proposals
         WHERE session_id = ?1 AND (?2 IS NULL OR id = ?2)
         ORDER BY created_at DESC, id DESC LIMIT 10",
    )?;
    let rows = stmt.query_map(params![session_id, id], |row| {
        let status = ProposalStatus::from_db_str(&row.get::<_, String>(2)?);
        let items: usize = row.get(3)?;
        let applied: Option<usize> = row.get(4)?;
        let state = if status.is_applied() && applied.is_some_and(|n| n < items) {
            "partially_applied"
        } else {
            status.as_str()
        };
        let title: String = row.get(1)?;
        let snap_raw: Option<String> = row.get(6)?;
        let created_at: String = row.get(7)?;
        let applied_at: Option<String> = row.get(8)?;
        let diff_raw: Option<String> = row.get(9)?;
        let applied_indices_raw: Option<String> = row.get(10)?;
        let last_error: Option<String> = row.get(11)?;
        let batch_group_id: Option<String> = row.get(12)?;
        let overlap_warnings: Vec<String> = row
            .get::<_, Option<String>>(13)?
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<String>>(s).ok())
            .unwrap_or_default();
        let applied_indices: Option<Vec<usize>> = applied_indices_raw
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<usize>>(s).ok());
        let applied_set: Option<std::collections::HashSet<usize>> = applied_indices
            .as_ref()
            .map(|v| v.iter().copied().collect());
        let can_revert = status.is_applied()
            && snap_raw.as_deref().is_some_and(|s| !s.trim().is_empty());
        let confirmed_by = status.confirmed_by();
        let all_items_applied = applied.is_some_and(|a| a >= items);
        let applied_indices_inline = applied_indices.as_ref().and_then(|v| {
            if all_items_applied && v.len() > 10 {
                None
            } else if v.len() <= 200 {
                Some(v.clone())
            } else {
                None
            }
        });
        let mut entry = json!({
            "proposalId": row.get::<_, String>(0)?,
            "title": title.chars().take(120).collect::<String>(),
            "status": state,
            "itemCount": items,
            "appliedCount": applied,
            "appliedIndices": applied_indices_inline,
            "allItemsApplied": all_items_applied,
            "skippedCount": applied.map(|a| items.saturating_sub(a)),
            "lastAttemptFailed": row.get::<_, bool>(5)?,
            "lastError": last_error,
            "batchGroupId": batch_group_id,
            "overlapWarnings": overlap_warnings,
            "createdAt": created_at,
            "appliedAt": applied_at,
            "confirmedBy": confirmed_by,
            "canRevert": can_revert,
        });
        if include_details {
            if let Some(mut diffs) = diff_raw
                .as_deref()
                .and_then(|s| serde_json::from_str::<Value>(s).ok())
                .and_then(|v| v.as_array().cloned())
            {
                let total_diffs = diffs.len();
                // 若存在逐项执行回执，优先把实际已执行的条目排在前面，避免 80 项中勾第 70 项被前 50 项截断
                if let Some(ref aset) = applied_set {
                    diffs.sort_by_key(|d| {
                        let idx = d["index"].as_u64().unwrap_or(0) as usize;
                        (!aset.contains(&idx), idx)
                    });
                }
                let item_details: Vec<Value> = diffs
                    .into_iter()
                    .skip(offset)
                    .take(page_limit)
                    .map(|d| {
                        let idx = d["index"].as_u64().unwrap_or(0) as usize;
                        let item_status = if let Some(ref aset) = applied_set {
                            if !aset.contains(&idx) {
                                "unselected"
                            } else if status == ProposalStatus::Reverted {
                                "reverted"
                            } else {
                                "applied"
                            }
                        } else if status.is_applied() && applied == Some(items) {
                            "applied"
                        } else if status == ProposalStatus::Reverted {
                            "reverted"
                        } else {
                            status.as_str()
                        };
                        json!({
                            "index": d["index"],
                            "target": d["targetLabel"],
                            "action": d["actionLabel"],
                            "before": d["before"],
                            "after": d["after"],
                            "executionStatus": item_status,
                        })
                    })
                    .collect();
                let shown = item_details.len();
                entry["items"] = json!(item_details);
                entry["itemsTotal"] = json!(total_diffs);
                entry["itemsOffset"] = json!(offset);
                entry["hasMoreItems"] = json!(offset + shown < total_diffs);
            }
        }
        if let Some(arr) = snap_raw
            .as_deref()
            .and_then(|s| serde_json::from_str::<Value>(s).ok())
            .and_then(|v| v.as_array().cloned())
        {
            let affected_series: Vec<Value> = arr
                .iter()
                .filter_map(|op| {
                    let sid = op.get("series_id")?.as_i64()?;
                    let sname = op.get("series_name").and_then(Value::as_str).unwrap_or("");
                    Some(json!({ "seriesId": sid, "seriesName": sname }))
                })
                .collect();
            if !affected_series.is_empty() {
                entry["affectedSeries"] = json!(affected_series);
            }
        }
        Ok(entry)
    })?;
    Ok(rows.collect::<std::result::Result<Vec<_>, _>>()?)
}
