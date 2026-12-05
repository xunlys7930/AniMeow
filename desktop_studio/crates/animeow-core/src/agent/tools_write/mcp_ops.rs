use crate::agent::storage::{
    load_proposal, save_proposal_record, PROPOSAL_EVENT_APPLIED,
    PROPOSAL_EVENT_APPLY_FAILED,
};
use crate::agent::types::{AgentProposal, ProposalApplyResult, ProposalItemDiff, ProposalStatus};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection};
use serde_json::{json, Value};
use uuid::Uuid;
use super::tx::log_proposal_lifecycle_event;

/// 外部 MCP 写操作审批提案（防止 Prompt Injection 绕过用户静默执行外部写动作）
pub fn create_mcp_call_proposal(
    local_conn: &Connection,
    session_id: &str,
    server_name: &str,
    tool_name: &str,
    arguments: &Value,
) -> Result<AgentProposal> {
    let args_preview: String = serde_json::to_string_pretty(arguments)
        .unwrap_or_else(|_| arguments.to_string())
        .chars()
        .take(260)
        .collect();
    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "mcp_call".into(),
        title: format!("外部 MCP 写入调用：{server_name} · {tool_name}"),
        summary: "该外部 MCP 工具带有写入或副作用风险，已按安全护栏挂起，经你确认后才会实际调用。".into(),
        status: ProposalStatus::Pending,
        ops: json!({
            "serverName": server_name,
            "toolName": tool_name,
            "arguments": arguments,
        }),
        diffs: vec![ProposalItemDiff {
            index: 0,
            target_label: format!("MCP 服务「{server_name}」/ 工具 `{tool_name}`"),
            action_label: "外部 MCP 调用".into(),
            before: "尚未发送外部请求".into(),
            after: format!("参数：{args_preview}"),
        }],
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

/// 异步执行经用户确认的 MCP 调用提案（绝不持有 DB 锁期间 await）
pub async fn commit_mcp_call_proposal(
    local_db: &std::sync::Arc<std::sync::Mutex<Connection>>,
    studio_data_dir: &std::path::Path,
    proposal_id: &str,
) -> Result<ProposalApplyResult> {
    const UNCONFIRMED: &str = "外部服务的执行结果还未确认。请先核对外部服务的记录，再决定是否创建新提案。";
    let (mut proposal, server, auth_token, tool_name, arguments) = {
        let local = local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let (mut proposal, _) = load_proposal(&local, proposal_id)?
            .ok_or_else(|| StudioError::InvalidInput("提案不存在".into()))?;
        if proposal.kind != "mcp_call" {
            return Err(StudioError::InvalidInput("该提案不是 MCP 调用类型".into()));
        }
        if proposal.status == ProposalStatus::Unconfirmed {
            return Err(StudioError::InvalidInput(UNCONFIRMED.into()));
        }
        if !proposal.status.is_pending() {
            return Err(StudioError::InvalidInput("该审批已处理，无法重复执行。".into()));
        }
        let server_name = proposal
            .ops
            .get("serverName")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let tool_name = proposal
            .ops
            .get("toolName")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let arguments = proposal
            .ops
            .get("arguments")
            .cloned()
            .unwrap_or_else(|| json!({}));

        let servers = crate::agent::storage::list_mcp_servers(&local, studio_data_dir)?;
        let server = servers
            .into_iter()
            .find(|s| s.name == server_name && s.enabled)
            .ok_or_else(|| {
                StudioError::InvalidInput(format!("MCP 服务「{server_name}」不存在或已禁用"))
            })?;
        let auth_token = crate::agent::storage::load_mcp_auth_token(studio_data_dir, &server.id)
            .ok()
            .flatten();
        if tool_name.trim().is_empty() || server.disabled_tools.contains(&tool_name) {
            return Err(StudioError::InvalidInput("外部工具不存在或已禁用。".into()));
        }
        // 请求发送前持久化占用。即使回包丢失或进程退出，同一审批也不能再次派发。
        let claimed = local.execute(
            "UPDATE agent_proposals SET status = ?3, summary = ?2
             WHERE id = ?1 AND kind = 'mcp_call' AND status = ?4",
            params![
                proposal.id,
                UNCONFIRMED,
                ProposalStatus::Unconfirmed.as_str(),
                ProposalStatus::Pending.as_str()
            ],
        )?;
        if claimed != 1 {
            return Err(StudioError::InvalidInput("该审批已被处理，请重新打开对话核对结果。".into()));
        }
        proposal.status = ProposalStatus::Unconfirmed;
        proposal.summary = UNCONFIRMED.into();
        (proposal, server, auth_token, tool_name, arguments)
    };

    let result = crate::agent::mcp::invoke_mcp_tool(
        &server,
        auth_token.as_deref(),
        &tool_name,
        &arguments,
    )
    .await;
    let (message, applied_count) = match result {
        Ok(raw_output) => {
            let applied_at = Utc::now().to_rfc3339();
            let recorded = local_db.lock().is_ok_and(|local| {
                let ok = local
                    .execute(
                        "UPDATE agent_proposals SET status = ?3, applied_at = ?2, summary = '外部服务已确认成功。'
                         WHERE id = ?1 AND status = ?4",
                        params![
                            proposal.id,
                            applied_at,
                            ProposalStatus::Applied.as_str(),
                            ProposalStatus::Unconfirmed.as_str()
                        ],
                    )
                    .is_ok();
                if ok {
                    log_proposal_lifecycle_event(
                        &local,
                        &proposal.session_id,
                        &proposal.id,
                        PROPOSAL_EVENT_APPLIED,
                        &format!("确认执行外部工具提案：{}", proposal.title),
                        "ok",
                        &json!({
                            "proposalId": proposal.id,
                            "kind": proposal.kind,
                            "serverName": server.name,
                            "toolName": tool_name,
                            "proposalStatus": "applied",
                            "appliedCount": 1,
                        }),
                    );
                }
                ok
            });
            if recorded {
                let safe_output = crate::agent::providers::redact_credentials(&raw_output);
                let snippet: String = safe_output.chars().take(240).collect();
                proposal.status = ProposalStatus::Applied;
                proposal.applied_at = Some(applied_at);
                proposal.summary = format!("外部服务已确认成功，返回结果为 {snippet}");
                ("外部工具已执行。".into(), 1)
            } else {
                if let Ok(local) = local_db.lock() {
                    log_proposal_lifecycle_event(
                        &local,
                        &proposal.session_id,
                        &proposal.id,
                        PROPOSAL_EVENT_APPLY_FAILED,
                        &format!("外部工具提案状态回写失败：{}", proposal.title),
                        "error",
                        &json!({
                            "proposalId": proposal.id,
                            "kind": proposal.kind,
                            "serverName": server.name,
                            "toolName": tool_name,
                            "proposalStatus": "unconfirmed",
                            "error": UNCONFIRMED,
                        }),
                    );
                }
                (UNCONFIRMED.into(), 0)
            }
        }
        Err(err) => {
            let err_text = err.to_string();
            if let Ok(local) = local_db.lock() {
                log_proposal_lifecycle_event(
                    &local,
                    &proposal.session_id,
                    &proposal.id,
                    PROPOSAL_EVENT_APPLY_FAILED,
                    &format!("外部工具提案执行失败：{}", proposal.title),
                    "error",
                    &json!({
                        "proposalId": proposal.id,
                        "kind": proposal.kind,
                        "serverName": server.name,
                        "toolName": tool_name,
                        "proposalStatus": "unconfirmed",
                        "error": err_text,
                    }),
                );
            }
            (UNCONFIRMED.into(), 0)
        }
    };

    Ok(ProposalApplyResult {
        message,
        proposal,
        applied_count,
        applied_indices: if applied_count > 0 { vec![0] } else { vec![] },
        changed_domains: vec![],
    })
}
