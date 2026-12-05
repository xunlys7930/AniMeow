use super::{classify_error_code, push_unique_proposal, tool_error_json, AgentRuntimeHandles};
use crate::agent::tools_write::{
    create_character_mutations_proposal, create_merge_duplicates_proposal,
    create_series_mutations_proposal, create_tag_mutations_proposal,
};
use crate::agent::types::AgentStreamEvent;
use serde_json::{json, Value};

pub(super) fn dispatch_library_proposal(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    tool_name: &str,
    args: &Value,
    created_proposal_ids: &mut Vec<String>,
    send_ev: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    let res: crate::Result<(crate::agent::types::AgentProposal, Vec<Value>)> = (|| {
        let sync = handles
            .sync_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = handles
            .local_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
        let mut resolved_series = Vec::new();
        let proposal = match tool_name {
            "propose_series_mutations" => {
                let p = create_series_mutations_proposal(&sync, &local, session_id, args)?;
                let existing_series = crate::studio_features::list_series_manage(&sync).unwrap_or_default();
                if let Some(ops) = p.ops.as_array() {
                    for op in ops {
                        if op["action"] == "assign_series" {
                            if let Some(sname) = op["series_name"].as_str().map(str::trim) {
                                let found_id = existing_series
                                    .iter()
                                    .find(|s| s.name == sname)
                                    .map(|s| s.id);
                                resolved_series.push(json!({
                                    "seriesName": sname,
                                    "seriesId": found_id,
                                    "willCreate": found_id.is_none(),
                                }));
                            }
                        }
                    }
                }
                p
            }
            "propose_tag_mutations" => {
                create_tag_mutations_proposal(&sync, &local, session_id, args)?
            }
            "propose_character_mutations" => {
                create_character_mutations_proposal(&sync, &local, session_id, args)?
            }
            _ => create_merge_duplicates_proposal(&sync, &local, session_id, args)?,
        };
        Ok((proposal, resolved_series))
    })();
    match res {
        Ok((proposal, resolved_series)) => {
            push_unique_proposal(created_proposal_ids, proposal.id.clone());
            let count = proposal.diffs.len();
            send_ev(AgentStreamEvent::ProposalCreated {
                proposal: proposal.clone(),
            });
            let mut out = json!({
                "status": "pending_user_confirmation",
                "proposalVersion": 1,
                "proposalId": proposal.id,
                "itemCount": count,
                "statusNote": "此回执仅代表提案刚创建时的初始状态；用户可能在界面随时确认或撤销，后续回答前务必以最新运行时摘要或 get_proposal_status(proposal_id) 核实真实状态。",
                "note": "已生成变更预览卡片，请向用户说明方案并等待点击确认"
            });
            if tool_name == "propose_character_mutations" {
                if let Some(ops) = proposal.ops.as_array() {
                    let mut works_map = std::collections::BTreeMap::<i64, String>::new();
                    for op in ops {
                        if let (Some(aid), Some(wt)) = (
                            op.get("anime_id").and_then(Value::as_i64),
                            op.get("_resolvedWorkTitle").and_then(Value::as_str),
                        ) {
                            works_map.insert(aid, wt.to_string());
                        }
                    }
                    if !works_map.is_empty() {
                        out["affectedWorks"] = Value::Array(
                            works_map
                                .into_iter()
                                .map(|(wid, title)| json!({ "workId": wid, "title": title }))
                                .collect(),
                        );
                    }
                }
            }
            if !resolved_series.is_empty() {
                out["resolvedSeries"] = Value::Array(resolved_series);
                out["note"] = json!("已生成系列变更预览卡片；新建系列的 seriesId 将在用户确认执行后生成，可通过 get_proposal_status 查看。");
            }
            (
                true,
                out.to_string(),
                format!("已生成 {count} 项待确认提案"),
            )
        }
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}
