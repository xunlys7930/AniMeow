use super::{classify_error_code, format_json_result, push_unique_proposal, tool_error_json, AgentRuntimeHandles};
use crate::agent::tools_write::{
    create_command_mutations_proposal, create_memory_optimization_proposal,
    create_persona_mutations_proposal, summarize_assistant_configs_json,
};
use crate::agent::types::AgentStreamEvent;
use serde_json::{json, Value};

pub(super) fn list_assistant_configs(
    handles: &AgentRuntimeHandles,
    args: &Value,
) -> (bool, String, String) {
    let scope = args.get("scope").and_then(Value::as_str).unwrap_or("all");
    let persona_id = args.get("persona_id").and_then(Value::as_str);
    let include_full_prompt = args
        .get("include_full_prompt")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let res = (|| {
        let local = handles
            .local_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
        summarize_assistant_configs_json(&local, scope, persona_id, include_full_prompt)
    })();
    format_json_result(res, "已读取人设、指令与记忆配置")
}

pub(super) fn dispatch_assistant_config_proposal(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    tool_name: &str,
    args: &Value,
    is_regenerate: bool,
    created_proposal_ids: &mut Vec<String>,
    send_ev: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    if is_regenerate {
        return (
            true,
            json!({
                "ok": true,
                "skipped": true,
                "note": "当前处于重新生成模式，已跳过重复生成配置变更提案，请直接基于现有内容回复。"
            })
            .to_string(),
            "重生成模式已跳过重复提案".into(),
        );
    }
    let prop_res = (|| {
        let sync = if tool_name == "propose_persona_mutations" {
            Some(
                handles
                    .sync_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?,
            )
        } else {
            None
        };
        let local = handles
            .local_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
        match tool_name {
            "propose_persona_mutations" => create_persona_mutations_proposal(
                &local,
                sync.as_deref(),
                session_id,
                args,
            ),
            "propose_memory_optimization" => {
                create_memory_optimization_proposal(&local, session_id, args)
            }
            _ => create_command_mutations_proposal(&local, session_id, args),
        }
    })();
    match prop_res {
        Ok(proposal) => {
            let count = proposal.diffs.len();
            let pid = proposal.id.clone();
            push_unique_proposal(created_proposal_ids, pid.clone());
            send_ev(AgentStreamEvent::ProposalCreated {
                proposal: proposal.clone(),
            });
            (
                true,
                json!({
                    "status": "pending_user_confirmation",
                    "proposalId": pid,
                    "title": proposal.title,
                    "itemCount": count,
                    "note": "已生成待确认方案卡片（支持逐项勾选与一键撤销），请等待用户点击确认后生效。"
                })
                .to_string(),
                format!("待确认方案（{count} 项）"),
            )
        }
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}
