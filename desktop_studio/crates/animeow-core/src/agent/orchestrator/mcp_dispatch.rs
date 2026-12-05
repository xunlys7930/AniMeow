use super::{
    classify_error_code, push_unique_proposal, tool_error_json, AgentRuntimeHandles,
    MAX_PROPOSALS_PER_TURN,
};
use crate::agent::mcp::{
    inspect_mcp_tools_before_call, invoke_mcp_tool, test_and_list_mcp_tools, tool_looks_mutating,
    wrap_untrusted_mcp_output,
};
use crate::agent::storage::{list_mcp_servers, load_mcp_auth_token};
use crate::agent::tools_write::create_mcp_call_proposal;
use crate::agent::types::AgentStreamEvent;
use serde_json::{json, Value};

pub(super) async fn dispatch_mcp_list(
    handles: &AgentRuntimeHandles,
    args: &Value,
) -> (bool, String, String) {
    // 纯异步发现外部 MCP 工具（绝不持有 DB 锁期间 await）
    let target_server = args
        .get("server_name")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    let servers_with_tokens: Vec<_> = {
        let Ok(local) = handles.local_db.lock() else {
            return (false, json!({ "error": "local_db 锁异常" }).to_string(), "锁异常".into());
        };
        let all = list_mcp_servers(&local, &handles.studio_data_dir).unwrap_or_default();
        all.into_iter()
            .filter(|s| s.enabled)
            .filter(|s| target_server.as_deref().map(|n| n == s.name).unwrap_or(true))
            .map(|s| {
                let tok = load_mcp_auth_token(&handles.studio_data_dir, &s.id)
                    .ok()
                    .flatten();
                (s, tok)
            })
            .collect()
    };

    if servers_with_tokens.is_empty() {
        return (
            true,
            json!({ "servers": [], "note": "当前没有已启用的 MCP Server" }).to_string(),
            "无已启用 MCP".into(),
        );
    }

    let mut out_servers = Vec::new();
    let mut total_tools = 0usize;
    for (srv, tok) in servers_with_tokens {
        let res = test_and_list_mcp_tools(&srv, tok.as_deref()).await;
        let active_tools: Vec<Value> = res
            .tools
            .into_iter()
            .filter(|t| !t.disabled)
            .map(|t| {
                total_tools += 1;
                json!({
                    "name": t.name,
                    "description": t.description,
                    "requiresConfirm": t.requires_confirm,
                    "inputSchema": t.input_schema,
                })
            })
            .collect();
        out_servers.push(json!({
            "serverName": srv.name,
            "ok": res.ok,
            "error": res.error,
            "tools": active_tools,
        }));
    }
    (
        true,
        json!({ "totalTools": total_tools, "servers": out_servers }).to_string(),
        format!("发现 {total_tools} 个外部 MCP 工具"),
    )
}

pub(super) async fn dispatch_mcp_call(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    strict: bool,
    used_external_data: bool,
    args: &Value,
    created_proposal_ids: &mut Vec<String>,
    send_ev: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    let server_name = args
        .get("server_name")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let mcp_tool = args
        .get("tool_name")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .trim()
        .to_string();
    let mcp_args = args
        .get("arguments")
        .cloned()
        .unwrap_or_else(|| json!({}));

    let server_opt = {
        let Ok(local) = handles.local_db.lock() else {
            return (false, json!({ "error": "local_db 锁异常" }).to_string(), "锁异常".into());
        };
        list_mcp_servers(&local, &handles.studio_data_dir)
            .unwrap_or_default()
            .into_iter()
            .find(|s| s.name == server_name && s.enabled)
            .map(|s| {
                let tok = load_mcp_auth_token(&handles.studio_data_dir, &s.id)
                    .ok()
                    .flatten();
                (s, tok)
            })
    };

    let Some((server, auth_token)) = server_opt else {
        return (
            false,
            json!({ "error": format!("MCP 服务 `{server_name}` 不存在或未启用") }).to_string(),
            "MCP 未启用".into(),
        );
    };
    if server.disabled_tools.iter().any(|d| d == &mcp_tool) {
        return (
            false,
            json!({ "error": format!("工具 `{mcp_tool}` 已被用户禁用") }).to_string(),
            "工具已禁用".into(),
        );
    }

    let mut needs_confirm = server.require_confirm_tools.iter().any(|c| c == &mcp_tool)
        || tool_looks_mutating(&mcp_tool, "")
        || strict
        || used_external_data;

    if !needs_confirm {
        // 直调前沿用发现列表的判定，找不到工具条目时仍由用户决定是否执行。
        let discovered = inspect_mcp_tools_before_call(&server, auth_token.as_deref()).await;
        needs_confirm = discovered
            .tools
            .iter()
            .find(|tool| tool.name == mcp_tool)
            .is_none_or(|tool| tool.requires_confirm);
    }

    if needs_confirm {
        if created_proposal_ids.len() >= MAX_PROPOSALS_PER_TURN {
            return (
                false,
                tool_error_json(
                    "PROPOSAL_LIMIT_REACHED",
                    format!("本轮已达变更方案数量上限（{MAX_PROPOSALS_PER_TURN} 份）。"),
                ),
                "已达本轮方案上限".into(),
            );
        }
        let prop_res = (|| {
            let local = handles
                .local_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
            create_mcp_call_proposal(
                &local,
                session_id,
                &server.name,
                &mcp_tool,
                &mcp_args,
            )
        })();
        match prop_res {
            Ok(proposal) => {
                push_unique_proposal(created_proposal_ids, proposal.id.clone());
                send_ev(AgentStreamEvent::ProposalCreated {
                    proposal: proposal.clone(),
                });
                return (
                    true,
                    json!({
                        "status": "pending_user_confirmation",
                        "proposalId": proposal.id,
                        "note": "该外部 MCP 工具需要用户确认，已生成审批卡片等待点击确认"
                    })
                    .to_string(),
                    format!("外部 MCP `{mcp_tool}` 待确认"),
                );
            }
            Err(e) => {
                let msg = e.to_string();
                return (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg);
            }
        }
    }

    // 只读外部 MCP 工具：异步执行 + 不可信隔离标签包裹
    match invoke_mcp_tool(&server, auth_token.as_deref(), &mcp_tool, &mcp_args).await {
        Ok(raw_text) => {
            let wrapped = wrap_untrusted_mcp_output(&server.name, &mcp_tool, &raw_text);
            (true, wrapped, format!("MCP `{mcp_tool}` 已返回"))
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}
