use super::{classify_error_code, push_unique_proposal, tool_error_json, AgentRuntimeHandles};
use crate::agent::catalog_relations::expand_relations_job_create_args;
use crate::agent::tools_write::{
    commit_proposal_as_auto, create_bulk_bind_proposal, create_migrate_covers_to_remote_proposal,
    create_rehydrate_metadata_proposal, create_work_mutations_proposal, enrich_create_args_with_report,
    should_auto_approve_work_proposal, EnrichCreateBatchReport,
};
use crate::agent::types::{AgentPolicyConfig, AgentStreamEvent, SendAgentMessageInput};
use serde_json::{json, Value};

#[allow(clippy::too_many_arguments)]
pub(super) async fn dispatch_work_proposal(
    handles: &AgentRuntimeHandles,
    input: &SendAgentMessageInput,
    policy: &AgentPolicyConfig,
    used_external_data: bool,
    is_regenerate: bool,
    args: &Value,
    created_proposal_ids: &mut Vec<String>,
    send_ev: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    let mode_str = args.get("mode").and_then(Value::as_str).unwrap_or("");
    if mode_str == "migrate_covers_to_remote" {
        let res = create_migrate_covers_to_remote_proposal(
            &handles.sync_db,
            &handles.local_db,
            &handles.studio_data_dir,
            &input.session_id,
            args,
        )
        .await;
        return match res {
            Ok(outcome) => {
                let kept_cnt = outcome.kept_local.len();
                let excl_cnt = outcome.excluded_user_custom_count;
                if let Some(proposal) = outcome.proposal {
                    push_unique_proposal(created_proposal_ids, proposal.id.clone());
                    let count = proposal.diffs.len();
                    send_ev(AgentStreamEvent::ProposalCreated {
                        proposal: proposal.clone(),
                    });
                    (
                        true,
                        json!({
                            "mode": "migrate_covers_to_remote",
                            "status": if proposal.status == crate::agent::types::ProposalStatus::Noop { "noop" } else { "pending_user_confirmation" },
                            "proposalVersion": 1,
                            "proposalId": proposal.id,
                            "migratedCount": count,
                            "keptLocalCount": kept_cnt,
                            "keptLocal": outcome.kept_local,
                            "excludedUserCustomCount": excl_cnt,
                            "baselineStats": outcome.baseline_stats,
                            "statusNote": "此回执仅代表提案刚创建时的初始状态；用户可能在界面随时确认或撤销，后续回答前务必以最新运行时摘要或 get_proposal_status(proposal_id) 核实真实状态。",
                            "note": "已生成本地封面转远程瘦身提案（仅针对程序自动落盘封面，已自动排除所有用户手传封面，支持整体撤销）。确认执行后可再提醒用户于设置或同步页安全清理无引用孤儿文件。"
                        })
                        .to_string(),
                        format!("已生成 {count} 部本地封面转远程提案（保留本地 {kept_cnt} / 排除手传 {excl_cnt}）"),
                    )
                } else {
                    (
                        true,
                        json!({
                            "mode": "migrate_covers_to_remote",
                            "status": "skipped",
                            "migratedCount": 0,
                            "keptLocalCount": kept_cnt,
                            "keptLocal": outcome.kept_local,
                            "excludedUserCustomCount": excl_cnt,
                            "baselineStats": outcome.baseline_stats,
                            "note": "当前无可替换为远程链接的程序落盘封面（用户自定义封面已自动排除，远程不可达项已继续保留本地）。"
                        })
                        .to_string(),
                        format!("无可替换本地封面（保留本地 {kept_cnt} / 排除手传 {excl_cnt}）"),
                    )
                }
            }
            Err(e) => {
                let msg = e.to_string();
                (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
            }
        };
    }

    if mode_str == "rehydrate" {
        let res = create_rehydrate_metadata_proposal(
            &handles.sync_db,
            &handles.local_db,
            &handles.studio_data_dir,
            &input.session_id,
            args,
        )
        .await;
        return match res {
            Ok(outcome) => {
                let s_cnt = outcome.skipped.len();
                let char_prop_info = if let Some(cp) = outcome.character_proposal {
                    let c_id = cp.id.clone();
                    let c_cnt = cp.diffs.len();
                    push_unique_proposal(created_proposal_ids, cp.id.clone());
                    send_ev(AgentStreamEvent::ProposalCreated { proposal: cp });
                    Some((c_id, c_cnt))
                } else {
                    None
                };
                if let Some(proposal) = outcome.proposal {
                    let auto_result = (|| -> Option<(crate::agent::types::AgentProposal, Vec<String>)> {
                        let mut sync = handles.sync_db.lock().ok()?;
                        let local = handles.local_db.lock().ok()?;
                        if should_auto_approve_work_proposal(
                            &proposal,
                            policy,
                            input.session_autopilot,
                            "rehydrate_empty",
                            is_regenerate,
                            &local,
                        ) {
                            commit_proposal_as_auto(&mut sync, &local, &proposal.id)
                                .ok()
                                .map(|a| (a.proposal, a.changed_domains))
                        } else {
                            None
                        }
                    })();
                    if let Some((applied_prop, domains)) = auto_result {
                        push_unique_proposal(created_proposal_ids, applied_prop.id.clone());
                        let count = applied_prop.applied_count.unwrap_or(applied_prop.diffs.len());
                        let summary = format!("已自动补全 {} 部作品缺失资料（支持一键撤销）", count);
                        send_ev(AgentStreamEvent::AutoApplied {
                            changed_domains: domains,
                            summary: summary.clone(),
                            proposal: applied_prop.clone(),
                        });
                        let mut payload = json!({
                            "mode": "rehydrate",
                            "status": "auto_applied",
                            "proposalVersion": 1,
                            "proposalId": applied_prop.id,
                            "itemCount": count,
                            "remoteCoverCount": outcome.remote_cover_count,
                            "localFallbackCoverCount": outcome.local_fallback_cover_count,
                            "skippedCoverCount": outcome.skipped_cover_count,
                            "skippedCount": s_cnt,
                            "skipped": outcome.skipped,
                            "skippedNotInWhitelist": outcome.skipped_not_in_whitelist,
                            "summary": summary,
                            "note": "已按当前安全自动审批策略落库（支持界面一键撤销），可直接继续后续步骤或汇报结果。"
                        });
                        if let Some((cid, ccnt)) = &char_prop_info {
                            payload["characterProposalId"] = json!(cid);
                            payload["characterItemCount"] = json!(ccnt);
                        }
                        return (true, payload.to_string(), format!("已自动补全 {count} 部作品资料"));
                    }

                    push_unique_proposal(created_proposal_ids, proposal.id.clone());
                    let count = proposal.diffs.len();
                    send_ev(AgentStreamEvent::ProposalCreated {
                        proposal: proposal.clone(),
                    });
                    let mut payload = json!({
                        "mode": "rehydrate",
                        "status": if proposal.status == crate::agent::types::ProposalStatus::Noop { "noop" } else { "pending_user_confirmation" },
                        "proposalVersion": 1,
                        "proposalId": proposal.id,
                        "itemCount": count,
                        "remoteCoverCount": outcome.remote_cover_count,
                        "localFallbackCoverCount": outcome.local_fallback_cover_count,
                        "skippedCoverCount": outcome.skipped_cover_count,
                        "skippedCount": s_cnt,
                        "skipped": outcome.skipped,
                        "skippedNotInWhitelist": outcome.skipped_not_in_whitelist,
                        "overlapWarnings": proposal.overlap_warnings,
                        "statusNote": "此回执仅代表提案刚创建时的初始状态；用户可能在界面随时确认或撤销，后续回答前务必以最新运行时摘要或 get_proposal_status(proposal_id) 核实真实状态。",
                        "note": "已生成外部元数据补全提案（仅填空值、绝不覆盖用户手填值；封面默认采用探测通过的远程链接以控制备份体积，支持整体撤销）。"
                    });
                    if let Some((cid, ccnt)) = &char_prop_info {
                        payload["characterProposalId"] = json!(cid);
                        payload["characterItemCount"] = json!(ccnt);
                    }
                    (
                        true,
                        payload.to_string(),
                        format!("已生成 {count} 部元数据补全提案（远程封面 {} / 本地回落 {} / 跳过 {}）", outcome.remote_cover_count, outcome.local_fallback_cover_count, s_cnt),
                    )
                } else if let Some((cid, ccnt)) = char_prop_info {
                    (
                        true,
                        json!({
                            "mode": "rehydrate",
                            "status": "pending_user_confirmation",
                            "proposalVersion": 1,
                            "proposalId": cid,
                            "characterProposalId": cid,
                            "characterItemCount": ccnt,
                            "itemCount": ccnt,
                            "skippedCount": s_cnt,
                            "skipped": outcome.skipped,
                            "statusNote": "此回执仅代表提案刚创建时的初始状态；用户可能在界面随时确认或撤销，后续回答前务必以最新运行时摘要或 get_proposal_status(proposal_id) 核实真实状态。",
                            "note": "基础元数据已完整，已为缺失角色表的作品生成角色补全提案（支持一键撤销）。"
                        })
                        .to_string(),
                        format!("已生成 {ccnt} 位角色补全提案"),
                    )
                } else {
                    (
                        true,
                        json!({
                            "mode": "rehydrate",
                            "status": "skipped",
                            "itemCount": 0,
                            "remoteCoverCount": outcome.remote_cover_count,
                            "localFallbackCoverCount": outcome.local_fallback_cover_count,
                            "skippedCoverCount": outcome.skipped_cover_count,
                            "skippedCount": s_cnt,
                            "skipped": outcome.skipped,
                            "skippedNotInWhitelist": outcome.skipped_not_in_whitelist,
                            "note": "本次未生成新修改，请查看 skipped 中的逐条原因（如本地已完整或外部源缺少对应字段）。"
                        })
                        .to_string(),
                        format!("无需回填或外部源缺字段（跳过 {s_cnt} 项）"),
                    )
                }
            }
            Err(e) => {
                let msg = e.to_string();
                (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
            }
        };
    }
    let is_bulk_bind = mode_str == "bulk_bind"
        || args.get("bindings").is_some()
        || args.get("from_verify_ids").is_some()
        || args.get("from_verify_id").is_some();
    if is_bulk_bind {
        let from_verify = args.get("from_verify_ids").is_some() || args.get("from_verify_id").is_some();
        let res = (|| {
            let sync = handles
                .sync_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
            let local = handles
                .local_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
            create_bulk_bind_proposal(&sync, &local, &input.session_id, args)
        })();
        return match res {
            Ok(outcome) => {
                let c_cnt = outcome.conflicts.len();
                let s_cnt = outcome.skipped.len();
                if let Some(proposal) = outcome.proposal {
                    if from_verify && c_cnt == 0 {
                        let auto_bind = (|| -> Option<(crate::agent::types::AgentProposal, Vec<String>)> {
                            let mut sync = handles.sync_db.lock().ok()?;
                            let local = handles.local_db.lock().ok()?;
                            if should_auto_approve_work_proposal(
                                &proposal,
                                policy,
                                input.session_autopilot,
                                "high_confidence_bind",
                                is_regenerate,
                                &local,
                            ) {
                                commit_proposal_as_auto(&mut sync, &local, &proposal.id)
                                    .ok()
                                    .map(|a| (a.proposal, a.changed_domains))
                            } else {
                                None
                            }
                        })();
                        if let Some((applied_prop, domains)) = auto_bind {
                            push_unique_proposal(created_proposal_ids, applied_prop.id.clone());
                            let count = applied_prop.applied_count.unwrap_or(applied_prop.diffs.len());
                            let summary = format!("已自动完成 {count} 项高置信度外部绑定（支持一键撤销）");
                            send_ev(AgentStreamEvent::AutoApplied {
                                changed_domains: domains,
                                summary: summary.clone(),
                                proposal: applied_prop.clone(),
                            });
                            return (
                                true,
                                json!({
                                    "mode": "bulk_bind",
                                    "status": "auto_applied",
                                    "proposalId": applied_prop.id,
                                    "itemCount": count,
                                    "conflictsCount": c_cnt,
                                    "skippedCount": s_cnt,
                                    "summary": summary,
                                    "note": "高置信度绑定已按安全自动审批策略生效（支持一键撤销），可直接继续后续回填步骤。"
                                })
                                .to_string(),
                                format!("已自动绑定 {count} 部作品"),
                            );
                        }
                    }
                    push_unique_proposal(created_proposal_ids, proposal.id.clone());
                    let count = proposal.diffs.len();
                    send_ev(AgentStreamEvent::ProposalCreated {
                        proposal: proposal.clone(),
                    });
                    (
                        true,
                        json!({
                            "mode": "bulk_bind",
                            "status": "pending_user_confirmation",
                            "proposalVersion": 1,
                            "proposalId": proposal.id,
                            "itemCount": count,
                            "conflictsCount": c_cnt,
                            "skippedCount": s_cnt,
                            "conflicts": outcome.conflicts,
                            "skipped": outcome.skipped,
                            "statusNote": "此回执仅代表提案刚创建时的初始状态；用户可能在界面随时确认或撤销，后续回答前务必以最新运行时摘要或 get_proposal_status(proposal_id) 核实真实状态。",
                            "note": "已生成批量绑定确认卡片（支持一键确认落库与整体撤销）；冲突项与跳过项已单列，不阻断其余条目。"
                        })
                        .to_string(),
                        format!("已生成 {count} 项批量绑定提案（冲突 {c_cnt} / 跳过 {s_cnt}）"),
                    )
                } else {
                    (
                        true,
                        json!({
                            "mode": "bulk_bind",
                            "status": "no_valid_bindings",
                            "itemCount": 0,
                            "conflictsCount": c_cnt,
                            "skippedCount": s_cnt,
                            "conflicts": outcome.conflicts,
                            "skipped": outcome.skipped,
                            "note": "本批次没有可新绑定的有效条目，请先核查冲突或跳过原因。"
                        })
                        .to_string(),
                        format!("无有效可绑条目（冲突 {c_cnt} / 跳过 {s_cnt}）"),
                    )
                }
            }
            Err(e) => {
                let msg = e.to_string();
                (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
            }
        };
    }

    let effective_args = if args.get("from_relations_job_id").is_some() {
        let expanded: crate::Result<Value> = (|| {
            let sync = handles
                .sync_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
            let local = handles
                .local_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
            expand_relations_job_create_args(&sync, &local, &input.session_id, args)
        })();
        match expanded {
            Ok(v) => v,
            Err(e) => {
                let msg = e.to_string();
                return (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg);
            }
        }
    } else {
        args.clone()
    };

    let (enriched_args, enrich_report): (Value, EnrichCreateBatchReport) =
        enrich_create_args_with_report(
            &handles.studio_data_dir,
            Some(handles.local_db.clone()),
            &effective_args,
            &policy.cover_storage_policy,
            policy.filter_metadata_tags,
        )
        .await;
    let is_direct_append_tags_only = enriched_args
        .get("operations")
        .and_then(Value::as_array)
        .is_some_and(|ops| {
            !ops.is_empty()
                && ops.iter().all(|o| {
                    let Some(map) = o.as_object() else {
                        return false;
                    };
                    let act = map.get("action").and_then(Value::as_str).unwrap_or("update");
                    if act != "update" || !map.contains_key("add_tags") {
                        return false;
                    }
                    map.keys().all(|k| {
                        matches!(
                            k.as_str(),
                            "action"
                                | "kind"
                                | "work_id"
                                | "id"
                                | "expected_title"
                                | "add_tags"
                                | "_expectedRevision"
                                | "_fieldBaselines"
                                | "_identityTitle"
                        )
                    })
                })
        });
    let auto_category: &'static str = if (args.get("result_id").is_some()
        && args
            .get("patch")
            .and_then(Value::as_object)
            .is_some_and(|p| p.len() == 1 && p.contains_key("add_tags")))
        || is_direct_append_tags_only
    {
        "append_tags_only"
    } else if enriched_args
        .get("operations")
        .and_then(Value::as_array)
        .is_some_and(|ops| {
            !ops.is_empty()
                && ops.iter().all(|o| {
                    o.get("action").and_then(Value::as_str) == Some("create")
                        && o.get("external_id").and_then(Value::as_str).is_some_and(|s| !s.trim().is_empty())
                })
        })
    {
        "create_from_catalog"
    } else {
        "other_safe"
    };
    let res: crate::Result<(crate::agent::types::AgentProposal, Option<Vec<String>>, bool)> =
        (|| {
            let mut sync = handles
                .sync_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
            let local = handles
                .local_db
                .lock()
                .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
            let (proposal, is_quick_log) =
                create_work_mutations_proposal(&sync, &local, &input.session_id, &enriched_args)?;
            if proposal.status == crate::agent::types::ProposalStatus::Noop {
                return Ok((proposal, None, false));
            }
            let eff_cat = if is_quick_log && !used_external_data {
                "quick_log"
            } else {
                auto_category
            };
            if should_auto_approve_work_proposal(
                &proposal,
                policy,
                input.session_autopilot,
                eff_cat,
                is_regenerate,
                &local,
            ) {
                let applied = commit_proposal_as_auto(&mut sync, &local, &proposal.id)?;
                Ok((applied.proposal, Some(applied.changed_domains), eff_cat == "quick_log"))
            } else {
                Ok((proposal, None, false))
            }
        })();
    match res {
        Ok((proposal, Some(domains), is_ql)) => {
            push_unique_proposal(created_proposal_ids, proposal.id.clone());
            let summary = if is_ql {
                format!("已快捷记账：{}（支持一键撤销）", proposal.title)
            } else {
                format!("已自动执行：{}（支持一键撤销）", proposal.title)
            };
            if is_ql {
                send_ev(AgentStreamEvent::QuickApplied {
                    changed_domains: domains,
                    summary: summary.clone(),
                    proposal: proposal.clone(),
                });
            } else {
                send_ev(AgentStreamEvent::AutoApplied {
                    changed_domains: domains,
                    summary: summary.clone(),
                    proposal: proposal.clone(),
                });
            }
            let mut payload = json!({
                "status": if is_ql { "quick_applied" } else { "auto_applied" },
                "proposalId": proposal.id,
                "summary": summary
            });
            if enrich_report.requested_count > 0 {
                payload["enrichmentSummary"] = serde_json::to_value(&enrich_report).unwrap_or(Value::Null);
            }
            (
                true,
                payload.to_string(),
                if is_ql { "快捷记账已生效" } else { "已按策略自动生效" }.into(),
            )
        }
        Ok((proposal, None, _)) => {
            push_unique_proposal(created_proposal_ids, proposal.id.clone());
            let count = proposal.diffs.len();
            send_ev(AgentStreamEvent::ProposalCreated {
                proposal: proposal.clone(),
            });
            if proposal.status == crate::agent::types::ProposalStatus::Noop {
                return (
                    true,
                    json!({
                        "status": "noop",
                        "proposalVersion": 1,
                        "proposalId": proposal.id,
                        "itemCount": count,
                        "note": "所有目标字段当前值均已达成，已自动标记为无需重复执行（no-op）。"
                    })
                    .to_string(),
                    "目标已达成（无需执行）".into(),
                );
            }
            let sample_diffs: Vec<Value> = proposal
                .diffs
                .iter()
                .take(3)
                .map(|d| {
                    let clip = |s: &str| -> String {
                        let mut out: String = s.chars().take(120).collect();
                        if s.chars().count() > 120 {
                            out.push('…');
                        }
                        out
                    };
                    json!({
                        "target": clip(&d.target_label),
                        "action": clip(&d.action_label),
                        "before": clip(&d.before),
                        "after": clip(&d.after),
                    })
                })
                .collect();
            let note = if enrich_report.failed_or_timed_out_count > 0 || enrich_report.budget_truncated {
                format!(
                    "已生成变更预览卡片（sampleDiffs 展示了实际生效前后效果），请向用户简要解释改动并提醒点击「确认执行」。注意：本次批量新建中有 {} 部未能完整拉取远端详情（其中 {} 部已通过轻量缓存补齐封面/原名），确认入库后可按需再补全完整简介与标签。",
                    enrich_report.failed_or_timed_out_count,
                    enrich_report.cache_fallback_count
                )
            } else {
                "已生成变更预览卡片（sampleDiffs 展示了实际生效前后效果），请向用户简要解释改动并提醒点击「确认执行」".to_string()
            };
            let mut payload = json!({
                "status": "pending_user_confirmation",
                "proposalVersion": 1,
                "proposalId": proposal.id,
                "itemCount": count,
                "sampleDiffs": sample_diffs,
                "overlapWarnings": proposal.overlap_warnings,
                "statusNote": "此回执仅代表提案刚创建时的初始状态；用户可能在界面随时确认或撤销，后续回答前务必以最新运行时摘要或 get_proposal_status(proposal_id) 核实真实状态。",
                "note": note
            });
            if enrich_report.requested_count > 0 {
                payload["enrichmentSummary"] = serde_json::to_value(&enrich_report).unwrap_or(Value::Null);
            }
            (
                true,
                payload.to_string(),
                format!("已生成 {count} 项待确认提案"),
            )
        }
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}
