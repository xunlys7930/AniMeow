mod assistant_config_dispatch;
mod catalog_dispatch;
mod compaction;
mod library_dispatch;
mod library_proposal_dispatch;
mod mcp_dispatch;
mod memory_dispatch;
mod online_timeout;
mod settings_dispatch;
mod ui_dispatch;
mod web_dispatch;
mod work_detail_dispatch;
mod work_proposal_dispatch;

use catalog_dispatch::{dispatch_discovery_feed, dispatch_remote_catalog};
use online_timeout::{online_tool_timeout_outcome, prefetched_timeout_outcome, STEP_TOOL_TIMEOUT_SECS};
pub use catalog_dispatch::filter_unbound_bangumi_verify_items;
use compaction::{
    clear_compaction_cooldown, compact_session_context_with_usage, is_compaction_in_cooldown,
    record_compaction_cooldown,
};
pub use compaction::{compact_session_context, finalize_compaction_summary};

use crate::agent::context_budget::{
    build_soft_budget_reminder, build_soft_step_reminder, build_wrap_up_prompt,
    prune_oversized_historical_tool_messages, resolve_compaction_keep_turns, WrapUpReason,
};
use crate::agent::llm_client::stream_chat_completion;
use crate::agent::personas::{build_linked_work_anti_spoiler_note, resolve_effective_persona};
use crate::agent::prompt::{
    append_turn_tail_notes, assemble_history_messages, build_static_system_prompt_with_persona,
    build_trailing_runtime_reminder, estimate_messages_tokens, estimate_tokens,
    should_apply_assistant_roleplay_anchor, ASSISTANT_ROLEPLAY_RECENCY_ANCHOR,
    PURE_ROLEPLAY_RECENCY_ANCHOR,
};
use crate::agent::providers::{detect_web_search_mode, WebSearchMode};
use crate::agent::registry::{
    build_stable_tool_schemas, canonical_call_signature, is_tool_allowed_in_pure_roleplay,
    tool_meta, ARTIFACT_PREVIEW_CHARS, ARTIFACT_SPILL_THRESHOLD_CHARS,
};
use crate::agent::storage::{
    append_assistant_version,
    get_policy_config, get_profile, get_session, insert_message, list_mcp_servers, list_memories,
    list_slash_commands, load_profile_api_key,
    load_proposal, load_session_messages, load_skill_guide, read_proposal_statuses_paged,
    read_tool_artifact, record_run_event,
    save_tool_artifact,
    summarize_session_runtime_stats, touch_session_usage,
    update_session_meta, update_session_title_if_matches,
};
use crate::agent::tools_read::{
    build_library_brief_line, compute_cover_baseline_stats, exec_find_external_id_usage,
    exec_list_taxonomy, exec_query_app_knowledge, exec_run_library_diagnostics,
    scan_nonstandard_release_dates,
};
use crate::agent::tools_ui::{
    exec_apply_library_filter, exec_focus_canvas, exec_navigate_ui,
};
use crate::agent::tools_write::{
    cancel_pending_proposal,
    recover_proposal_writes,
};
use crate::agent::types::{
    AgentMessage, AgentStreamEnvelope, AgentStreamEvent, DiagnosticError, MemoryChangeEvent,
    MessageVersion, SendAgentMessageInput, SettingsUndoRecord, TokenUsage, ToolTraceItem,
    UiActionCommand, WebSourceCitation,
};
use chrono::Utc;
use rusqlite::Connection;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

const TURN_TOTAL_TIMEOUT_SECS: u64 = 600;
const TURN_SOFT_WRAP_UP_SECS: u64 = 540;
const STEP_LLM_TIMEOUT_SECS: u64 = 150;
const COMPACTION_TIMEOUT_SECS: u64 = 20;
const CONSECUTIVE_ERROR_CAP: u32 = 3;
const MAX_PROPOSALS_PER_TURN: usize = 6;

fn classify_error_code(msg: &str) -> &'static str {
    if msg.contains("TITLE_MISMATCH") {
        "TITLE_MISMATCH"
    } else if msg.contains("已绑定到在库作品") || msg.contains("已绑定其他作品") || msg.contains("重复绑定") {
        "CONFLICT_EXTERNAL_ID"
    } else if msg.contains("已有外部绑定") {
        "ALREADY_BOUND"
    } else if msg.contains("找不到") || msg.contains("不存在") || msg.contains("未找到") {
        "NOT_FOUND_LOCAL"
    } else if msg.contains("已锁定核实对象") {
        "LOCKED_BY_TARGET"
    } else if msg.contains("保存核实结果失败") {
        "VERIFY_RESULT_SAVE_FAILED"
    } else if msg.contains("变更方案数量上限") || msg.contains("已生成一份变更方案") {
        "PROPOSAL_LIMIT_REACHED"
    } else if msg.contains("read_library_page") {
        "WRONG_TOOL"
    } else if msg.contains("429") || msg.contains("限流") || msg.contains("较频繁") {
        "RATE_LIMITED"
    } else if msg.contains("外部资料源连接失败")
        || msg.contains("无法连接")
        || msg.contains("检索超时")
        || msg.contains("timed out")
        || msg.contains("timeout")
        || msg.contains("HTTP 502")
        || msg.contains("HTTP 503")
        || msg.contains("HTTP 504")
        || msg.contains("资料服务繁忙")
    {
        "NETWORK_ERROR"
    } else if msg.contains("已过期") || msg.contains("已变化") {
        "STALE_REVISION"
    } else if msg.contains("未授权") || msg.contains("权限") {
        "PERMISSION_DENIED"
    } else {
        "VALIDATION_ERROR"
    }
}

fn is_non_circuit_guard_error(raw_output: &str) -> bool {
    let Ok(v) = serde_json::from_str::<Value>(raw_output) else {
        return false;
    };
    matches!(
        v.get("code").and_then(Value::as_str),
        Some(
            "LOCKED_BY_TARGET"
                | "DUPLICATE_CALL"
                | "PROPOSAL_LIMIT_REACHED"
                | "WRONG_TOOL"
                | "TITLE_MISMATCH"
                | "VALIDATION_ERROR"
                | "NOT_FOUND_LOCAL"
                | "CONFLICT_EXTERNAL_ID"
                | "ALREADY_BOUND"
        )
    )
}

fn tool_error_json(code: &str, message: impl Into<String>) -> String {
    json!({ "error": message.into(), "code": code }).to_string()
}

fn push_unique_proposal(list: &mut Vec<String>, id: String) {
    if !list.iter().any(|existing| existing == &id) {
        list.push(id);
    }
}

#[derive(Clone)]
pub struct AgentRuntimeHandles {
    pub studio_data_dir: PathBuf,
    pub sync_db: Arc<Mutex<Connection>>,
    pub local_db: Arc<Mutex<Connection>>,
}

/// 执行一轮完整的追番喵桌面端确定性智能体循环：
/// - 严格 Prefix-Cache 纪律（静态系统前缀 + 固定工具表 + Append-Only 历史与每轮运行态快照）
/// - 大工具结果一次性溢写落盘为 Artifact，支持 `read_tool_artifact` 分页回读
/// - 支持无损重新生成（追加为 assistant 消息的新微版本，保留旧版本可切换）
/// - 5 道防死循环与预算熔断闸门
/// - 短锁原则：绝不在持有任何 DB Mutex 时 await
pub async fn run_agent_turn<FEmit>(
    handles: AgentRuntimeHandles,
    run_id: String,
    input: SendAgentMessageInput,
    cancel: CancellationToken,
    emit: FEmit,
) where
    FEmit: Fn(AgentStreamEnvelope) + Send + Sync + 'static,
{
    let send_ev = |event: AgentStreamEvent| {
        emit(AgentStreamEnvelope {
            run_id: run_id.clone(),
            session_id: input.session_id.clone(),
            event,
        });
    };

    let regenerate_id = input
        .regenerate_message_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    // 1. 短拿锁：读取 Profile、Policy、Memories、Skills、MCP 状态、会话历史与藏品库概况
    let prep = (|| -> std::result::Result<_, DiagnosticError> {
        let sync = handles.sync_db.lock().map_err(|_| DiagnosticError {
            code: "LOCK_ERROR".into(),
            title: "藏品库暂不可用".into(),
            explanation: "读取藏品库时发生错误。".into(),
            suggestion: "请稍后重试。".into(),
            quick_fix: None,
            suggested_base_url: None,
            technical_detail: "sync_db mutex poisoned".into(),
        })?;
        let local = handles.local_db.lock().map_err(|_| DiagnosticError {
            code: "LOCK_ERROR".into(),
            title: "本地状态锁异常".into(),
            explanation: "读取桌面端本地数据库时锁状态异常。".into(),
            suggestion: "请重启追番喵桌面端后重试。".into(),
            quick_fix: None,
            suggested_base_url: None,
            technical_detail: "local_db mutex poisoned".into(),
        })?;

        let profile = get_profile(&local, &handles.studio_data_dir, input.profile_id.as_deref())
            .map_err(|e| DiagnosticError {
                code: "STORAGE_ERROR".into(),
                title: "读取模型档案失败".into(),
                explanation: e.to_string(),
                suggestion: "请打开右上角配置检查模型设置。".into(),
                quick_fix: Some("open_config".into()),
                suggested_base_url: None,
                technical_detail: e.to_string(),
            })?
            .ok_or_else(|| DiagnosticError {
                code: "NO_PROFILE".into(),
                title: "尚未配置大模型接入".into(),
                explanation: "开始对话前，请先选一个预设服务商并填入你的 API Key（或选择本地 Ollama 免 Key）。".into(),
                suggestion: "点击下方按钮打开模型接入配置，30 秒即可完成。".into(),
                quick_fix: Some("open_config".into()),
                suggested_base_url: None,
                technical_detail: "No agent_profiles found".into(),
            })?;

        let api_key = load_profile_api_key(&handles.studio_data_dir, &profile.id).map_err(|e| {
            DiagnosticError {
                code: "DPAPI_ERROR".into(),
                title: "读取本地加密 API Key 失败".into(),
                explanation: e.to_string(),
                suggestion: "请在模型配置中重新输入并保存 API Key。".into(),
                quick_fix: Some("open_config".into()),
                suggested_base_url: None,
                technical_detail: e.to_string(),
            }
        })?;

        let policy = get_policy_config(&local).unwrap_or_default();
        let memories = if policy.enabled_groups.memory {
            list_memories(&local).unwrap_or_default()
        } else {
            Vec::new()
        };
        let slash_commands = list_slash_commands(&local).unwrap_or_default();
        let has_enabled_mcp = list_mcp_servers(&local, &handles.studio_data_dir)
            .map(|list| list.iter().any(|s| s.enabled))
            .unwrap_or(false);

        let mut session_meta = get_session(&local, &input.session_id).ok().flatten();
        let resolved_persona = resolve_effective_persona(
            &local,
            &policy,
            session_meta.as_ref().map(|s| s.persona_id.as_str()),
        );
        let allow_read_in_turn = policy.enabled_groups.read
            && (!resolved_persona.mode.is_pure_roleplay() || resolved_persona.allow_library_read);
        let library_brief = if allow_read_in_turn {
            build_library_brief_line(&sync, &local)
        } else if resolved_persona.mode.is_pure_roleplay() {
            String::new()
        } else {
            "已关闭读取藏品库".into()
        };
        let context = if allow_read_in_turn {
            input.context_chip.as_ref()
        } else {
            None
        };
        let mut trailing_reminder = build_trailing_runtime_reminder(&policy, context, &library_brief);
        if resolved_persona.anti_spoiler_work_lock {
            if let Some(note) = build_linked_work_anti_spoiler_note(&sync, &resolved_persona) {
                trailing_reminder.push_str(&format!("\n{note}"));
            }
        }
        if let Some(ref f) = input.attached_file {
            let sheet_lbl = if f.sheet_name.trim().is_empty() {
                "默认"
            } else {
                f.sheet_name.trim()
            };
            trailing_reminder.push_str(&format!(
                "\n\n[已附加导入文件] file_id: {} | 文件名: {} | 工作表: {} | 总行数: {} | 表头: {}",
                f.file_id,
                f.file_name,
                sheet_lbl,
                f.total_rows,
                f.headers.join(", ")
            ));
        }

        let (user_msg, history, regen_prior_note, was_untitled, placeholder_title) =
            if let Some(ref regen_mid) = regenerate_id {
            // 无损重新生成：不插入新 user 消息，截取该 assistant 消息之前的历史上下文重跑
            let all_msgs = load_session_messages(&local, &input.session_id).unwrap_or_default();
            let cutoff = all_msgs
                .iter()
                .position(|m| m.id == *regen_mid)
                .ok_or_else(|| DiagnosticError {
                    code: "MSG_NOT_FOUND".into(),
                    title: "未找到要重新生成的消息".into(),
                    explanation: "目标回复消息不存在或已被清空。".into(),
                    suggestion: "请刷新对话后重试。".into(),
                    quick_fix: None,
                    suggested_base_url: None,
                    technical_detail: format!("regenerate_message_id={regen_mid} not found"),
                })?;
            let history_before = all_msgs[..cutoff].to_vec();
            let orig_target_msg = &all_msgs[cutoff];
            let mut prior_applied_notes = Vec::<String>::new();
            let mut seen_prior_pids = HashSet::<String>::new();
            let candidate_pids = orig_target_msg
                .proposal_ids
                .iter()
                .chain(orig_target_msg.proposal_id.iter())
                .chain(orig_target_msg.versions.iter().flat_map(|v| {
                    v.proposal_ids.iter().chain(v.proposal_id.iter())
                }));
            for pid in candidate_pids {
                if !seen_prior_pids.insert(pid.clone()) {
                    continue;
                }
                if let Ok(Some((prop, _))) = load_proposal(&local, pid) {
                    if prop.status.is_applied() {
                        prior_applied_notes.push(format!(
                            "提案 {}「{}」已执行（{} 项，可撤销）",
                            prop.id,
                            prop.title,
                            prop.applied_count.unwrap_or(prop.diffs.len())
                        ));
                    }
                }
            }
            let last_user = history_before
                .iter()
                .rev()
                .find(|m| m.role == "user")
                .cloned()
                .ok_or_else(|| DiagnosticError {
                    code: "NO_USER_MSG".into(),
                    title: "未找到对应的提问消息".into(),
                    explanation: "无法在目标回复之前找到用户提问。".into(),
                    suggestion: "请直接重新输入问题发送。".into(),
                    quick_fix: None,
                    suggested_base_url: None,
                    technical_detail: "no user message before regenerate target".into(),
                })?;
            let regen_note = if prior_applied_notes.is_empty() {
                None
            } else {
                Some(format!(
                    "[重新生成说明] 原回复关联的写库操作已生效：{}。请直接基于已保存结果重新整理答复，不要重复追加相同进度或再次修改。",
                    prior_applied_notes.join("；")
                ))
            };
            (last_user, history_before, regen_note, false, String::new())
        } else {
            // 正常发送：解析可选 `/` 快捷技能指令并追加写入新 user 消息（附带本轮运行态上下文快照以保住跨轮 KV 缓存）
            let mut expanded_prompt = input.user_message.trim().to_string();
            if expanded_prompt.is_empty() && input.attached_file.is_some() {
                expanded_prompt = "请帮我整理这份文件并生成分组导入预览。".to_string();
            }
            if let Some(ref cmd_name) = input.slash_command {
                if let Some(sc) = slash_commands
                    .iter()
                    .find(|c| c.command.eq_ignore_ascii_case(cmd_name.trim()))
                {
                    if expanded_prompt.is_empty() || expanded_prompt == sc.command {
                        expanded_prompt = sc.prompt_template.clone();
                    } else {
                        expanded_prompt =
                            format!("{}\n\n【补充说明】{}", sc.prompt_template, expanded_prompt);
                    }
                }
            }

            let user_msg = AgentMessage {
                id: Uuid::new_v4().to_string(),
                session_id: input.session_id.clone(),
                role: "user".into(),
                content: expanded_prompt,
                reasoning_content: None,
                tool_calls: None,
                tool_call_id: None,
                tool_name: None,
                tool_traces: vec![],
                ui_actions: vec![],
                settings_undo: None,
                memory_events: vec![],
                proposal_id: None,
                proposal_ids: vec![],
                diagnostic_error: None,
                token_usage: None,
                versions: vec![],
                active_version_idx: 0,
                runtime_context: Some(trailing_reminder.clone()),
                stopped: false,
                web_sources: vec![],
                attached_file: input.attached_file.clone(),
                created_at: Utc::now().to_rfc3339(),
            };
            if let Err(err) = insert_message(&local, &user_msg) {
                eprintln!("[animeow-agent] 写入用户消息失败 ({}): {err}", input.session_id);
            }
            let session_title_seed = if !input.user_message.trim().is_empty() {
                Some(input.user_message.clone())
            } else {
                input
                    .attached_file
                    .as_ref()
                    .map(|f| format!("整理「{}」", f.file_name))
            };
            let orig_title_before = get_session(&local, &input.session_id)
                .ok()
                .flatten()
                .map(|s| s.title)
                .unwrap_or_default();
            let was_untitled = matches!(orig_title_before.as_str(), "新对话" | "文件整理导入");
            let placeholder_title: String = session_title_seed
                .as_deref()
                .map(str::trim)
                .unwrap_or("")
                .chars()
                .take(28)
                .collect();
            if let Err(err) = touch_session_usage(
                &local,
                &input.session_id,
                session_title_seed.as_deref(),
                0,
                0,
            ) {
                eprintln!("[animeow-agent] 更新会话时间失败 ({}): {err}", input.session_id);
            }
            let history = load_session_messages(&local, &input.session_id).unwrap_or_default();
            (user_msg, history, None, was_untitled, placeholder_title)
        };

        if session_meta
            .as_ref()
            .and_then(|s| s.profile_id.as_deref())
            != Some(profile.id.as_str())
        {
            match update_session_meta(
                &local,
                &input.session_id,
                None,
                None,
                None,
                None,
                Some(&profile.id),
                None,
            ) {
                Ok(updated) => session_meta = Some(updated),
                Err(err) => eprintln!(
                    "[animeow-agent] 绑定会话模型失败 ({} / {}): {err}",
                    input.session_id, profile.id
                ),
            }
        }

        Ok((
            profile,
            api_key,
            policy,
            memories,
            slash_commands,
            has_enabled_mcp,
            session_meta,
            resolved_persona,
            user_msg,
            history,
            trailing_reminder,
            regen_prior_note,
            was_untitled,
            placeholder_title,
        ))
    })();

    let (
        profile,
        api_key,
        policy,
        memories,
        slash_commands,
        has_enabled_mcp,
        session_meta,
        resolved_persona,
        user_msg,
        mut history,
        trailing_reminder,
        regen_prior_note,
        was_untitled_before_turn,
        placeholder_title,
    ) = match prep {
        Ok(p) => p,
        Err(diag) => {
            send_ev(AgentStreamEvent::DiagnosticError {
                error: diag,
                partial_message: None,
            });
            return;
        }
    };

    let key_for_report = api_key.as_deref().filter(|key| key.len() >= 8);
    let encoded_key = key_for_report.map(|key| serde_json::to_string(key).unwrap_or_default());
    let log_traj = |step: u32, event_type: &str, title: &str, status: &str, duration_ms: u64, payload: Value| {
        if let Ok(local) = handles.local_db.lock() {
            let title = key_for_report.map_or_else(|| title.to_string(), |key| title.replace(key, "[REDACTED]"));
            let payload = if let Some(key) = encoded_key.as_deref().and_then(|key| key.strip_prefix('"')?.strip_suffix('"')) {
                serde_json::from_str(&payload.to_string().replace(key, "[REDACTED]")).unwrap_or(Value::Null)
            } else {
                payload
            };
            if let Err(err) = record_run_event(&local, &run_id, &input.session_id, step, event_type, &title, status, duration_ms, &payload) {
                eprintln!("[animeow-agent] 记录运行轨迹失败 ({run_id} / {event_type}): {err}");
            }
        }
    };

    // 纯角色陪伴模式：双层硬隔离（工具表 + 执行入口）默认仅保留记忆工具，
    // 仅当人设显式开启 allow_library_read 时才额外开放只读查库；禁用写入、界面操控、联网与外部 MCP
    let mut effective_groups = policy.enabled_groups.clone();
    if resolved_persona.mode.is_pure_roleplay() {
        if !resolved_persona.allow_library_read {
            effective_groups.read = false;
        }
        effective_groups.write = false;
        effective_groups.ui = false;
        effective_groups.mcp = false;
        effective_groups.online = false;
    }

    let mut active_groups_vec = Vec::<String>::new();
    if effective_groups.read {
        active_groups_vec.push("read".into());
    }
    if effective_groups.online {
        active_groups_vec.push("online".into());
    }
    if effective_groups.ui {
        active_groups_vec.push("ui".into());
    }
    if effective_groups.write {
        active_groups_vec.push("write".into());
    }
    if effective_groups.memory {
        active_groups_vec.push("memory".into());
    }
    if effective_groups.mcp && has_enabled_mcp {
        active_groups_vec.push("mcp".into());
    }

    let user_summary_seed = user_msg.content.clone();
    let attached_name_seed = user_msg.attached_file.as_ref().map(|f| f.file_name.clone());

    send_ev(AgentStreamEvent::Started {
        user_message: user_msg,
        active_groups: active_groups_vec.clone(),
        model_provider: crate::agent::types::AgentConversationProvider {
            name: profile.name.clone(),
            provider_id: Some(profile.provider_id.clone()),
            base_url: profile.base_url.clone(),
            profile_id: Some(profile.id.clone()),
        },
        persona: Some(resolved_persona.to_conversation_persona()),
    });

    let static_system_prompt = build_static_system_prompt_with_persona(
        &policy,
        &resolved_persona,
        &memories,
        &slash_commands,
        profile.supports_tools,
    );

    let effective_web_mode = if profile.enable_web_search && effective_groups.online {
        detect_web_search_mode(&profile.provider_id, &profile.base_url)
    } else {
        WebSearchMode::None
    };
    let enable_deepseek_web_tools = effective_web_mode == WebSearchMode::DeepSeekTools
        && api_key
            .as_deref()
            .map(|k| !k.trim().is_empty())
            .unwrap_or(false);
    let mut stable_tools_schema = if profile.supports_tools {
        build_stable_tool_schemas(
            &effective_groups,
            has_enabled_mcp,
            enable_deepseek_web_tools,
        )
    } else {
        vec![]
    };
    if resolved_persona.mode.is_pure_roleplay() {
        stable_tools_schema.retain(|t| {
            t.get("function")
                .and_then(|f| f.get("name"))
                .and_then(Value::as_str)
                .map(|name| is_tool_allowed_in_pure_roleplay(name, resolved_persona.allow_library_read))
                .unwrap_or(false)
        });
    }

    let mut rolling_summary = session_meta
        .as_ref()
        .and_then(|s| s.rolling_summary.clone());
    let mut compacted_up_to = session_meta
        .as_ref()
        .and_then(|s| s.compacted_up_to_msg_id.clone());

    let mut messages = assemble_history_messages(
        &static_system_prompt,
        rolling_summary.as_deref(),
        compacted_up_to.as_deref(),
        &history,
        &trailing_reminder,
    );

    // 长对话自动滚动摘要压缩：当上下文超过阈值（默认 32k tokens）时自动归档较早轮次
    let turn_started = Instant::now();
    let turn_started_tokio = tokio::time::Instant::now();
    let deadline = turn_started_tokio + Duration::from_secs(TURN_TOTAL_TIMEOUT_SECS);
    let soft_wrap_up_deadline = turn_started_tokio + Duration::from_secs(TURN_SOFT_WRAP_UP_SECS);
    let estimated_ctx_tokens = estimate_messages_tokens(&messages);
    log_traj(
        0,
        "run_start",
        &format!("启动推理 · {} ({})", profile.name, profile.model),
        "ok",
        0,
        json!({
            "model": profile.model,
            "baseUrl": profile.base_url,
            "profileId": profile.id,
            "profileName": profile.name,
            "providerId": profile.provider_id,
            "persona": resolved_persona.id,
            "personaName": resolved_persona.name,
            "personaMode": resolved_persona.mode.as_str(),
            "personaFingerprint": resolved_persona.fingerprint,
            "supportsTools": profile.supports_tools,
            "enableWebSearch": profile.enable_web_search,
            "webSearchMode": effective_web_mode.as_str(),
            "regenerate": regenerate_id.is_some(),
            "enabledGroups": active_groups_vec,
            "messagesCount": messages.len(),
            "estimatedContextTokens": estimated_ctx_tokens,
            "userMessage": input.user_message.chars().take(300).collect::<String>(),
        }),
    );

    let mut compaction_tokens = 0u64;
    let run_prune = |hist: &mut Vec<AgentMessage>, cutoff: Option<&str>, persist: bool| {
        if persist {
            match handles.local_db.lock() {
                Ok(local) => prune_oversized_historical_tool_messages(
                    Some(&local),
                    &input.session_id,
                    hist,
                    cutoff,
                    true,
                ),
                Err(_) => prune_oversized_historical_tool_messages(
                    None,
                    &input.session_id,
                    hist,
                    cutoff,
                    false,
                ),
            }
        } else {
            prune_oversized_historical_tool_messages(
                None,
                &input.session_id,
                hist,
                cutoff,
                false,
            )
        }
    };

    // 第一步先执行 0ms 确定性旧轮次只读工具结果折叠，优先释放上百 KB 冗余 JSON；
    // 若折叠后已低于阈值，直接跳过耗时的 LLM 滚动压缩并保住近期上下文。
    if estimated_ctx_tokens >= policy.auto_compact_tokens as u64 {
        let prune_report = run_prune(&mut history, compacted_up_to.as_deref(), regenerate_id.is_none());
        if prune_report.pruned_count > 0 {
            messages = assemble_history_messages(
                &static_system_prompt,
                rolling_summary.as_deref(),
                compacted_up_to.as_deref(),
                &history,
                &trailing_reminder,
            );
            let after_prune_tokens = estimate_messages_tokens(&messages);
            log_traj(
                0,
                "compaction",
                &format!(
                    "旧轮次大型只读工具结果自动归档瘦身（折叠 {} 条，释放约 {} 字符）",
                    prune_report.pruned_count, prune_report.saved_chars
                ),
                "ok",
                0,
                json!({
                    "kind": "historical_tool_prune",
                    "prunedMessages": prune_report.pruned_count,
                    "persistedMessages": prune_report.persisted_count,
                    "savedChars": prune_report.saved_chars,
                    "beforeTokens": estimated_ctx_tokens,
                    "afterTokens": after_prune_tokens,
                    "threshold": policy.auto_compact_tokens,
                }),
            );
        }
    }

    let post_prune_est_tokens = estimate_messages_tokens(&messages);
    let uncompacted_user_turns = {
        let start_idx = compacted_up_to
            .as_deref()
            .and_then(|cid| history.iter().position(|m| m.id == cid).map(|i| i + 1))
            .unwrap_or(0);
        history[start_idx..].iter().filter(|m| m.role == "user").count()
    };
    if regenerate_id.is_none() {
        if let Some(keep_turns) = resolve_compaction_keep_turns(
            uncompacted_user_turns,
            policy.max_history_turns as usize,
            post_prune_est_tokens,
            policy.auto_compact_tokens as u64,
        ) {
            if is_compaction_in_cooldown(&input.session_id, uncompacted_user_turns) {
                log_traj(
                    0,
                    "compaction",
                    "滚动摘要压缩处于冷却期，已跳过（保留确定性折叠结果）",
                    "info",
                    0,
                    json!({
                        "kind": "compaction_cooldown_skipped",
                        "uncompactedUserTurns": uncompacted_user_turns,
                        "triggerTokens": post_prune_est_tokens,
                    }),
                );
            } else {
                let t_comp = Instant::now();
                let compact_deadline =
                    (tokio::time::Instant::now() + Duration::from_secs(COMPACTION_TIMEOUT_SECS)).min(deadline);
                let compaction = compact_session_context_with_usage(
                    &handles,
                    &input.session_id,
                    Some(&profile.id),
                    keep_turns,
                );
                let compacted = tokio::select! {
                    biased;
                    _ = cancel.cancelled() => None,
                    result = tokio::time::timeout_at(compact_deadline, compaction) => match result {
                        Ok(Ok(v)) => {
                            if v.is_some() {
                                clear_compaction_cooldown(&input.session_id);
                            }
                            v
                        }
                        Ok(Err(err)) => {
                            record_compaction_cooldown(&input.session_id, uncompacted_user_turns);
                            eprintln!("[animeow-agent] 自动滚动压缩失败，继续使用当前上下文: {}", err.technical_detail);
                            log_traj(
                                0,
                                "compaction",
                                "自动滚动压缩失败，已进入冷却期并继续主轮推理",
                                "warn",
                                t_comp.elapsed().as_millis() as u64,
                                json!({
                                    "kind": "compaction_failed",
                                    "error": err.technical_detail,
                                    "triggerTokens": post_prune_est_tokens,
                                }),
                            );
                            None
                        }
                        Err(_) => {
                            record_compaction_cooldown(&input.session_id, uncompacted_user_turns);
                            eprintln!("[animeow-agent] 自动滚动压缩超过 {COMPACTION_TIMEOUT_SECS}s 已跳过，避免挤占主轮时间");
                            log_traj(
                                0,
                                "compaction",
                                &format!("自动滚动压缩超时（>{COMPACTION_TIMEOUT_SECS}s），已进入冷却期并跳过"),
                                "warn",
                                t_comp.elapsed().as_millis() as u64,
                                json!({
                                    "kind": "compaction_timeout",
                                    "timeoutSecs": COMPACTION_TIMEOUT_SECS,
                                    "triggerTokens": post_prune_est_tokens,
                                }),
                            );
                            None
                        }
                    },
                };
                if let Some((new_summary, cutoff_id, compacted_cnt, used_tok)) = compacted {
                    compaction_tokens = compaction_tokens.saturating_add(used_tok);
                    rolling_summary = Some(new_summary.clone());
                    compacted_up_to = Some(cutoff_id);
                    log_traj(
                        0,
                        "compaction",
                        &format!("长对话自动整理压缩（归档 {compacted_cnt} 条历史）"),
                        "ok",
                        t_comp.elapsed().as_millis() as u64,
                        json!({
                            "compactedMessages": compacted_cnt,
                            "compactionTokens": used_tok,
                            "keepRecentTurns": keep_turns,
                            "triggerTokens": post_prune_est_tokens,
                            "threshold": policy.auto_compact_tokens,
                            "summaryPreview": new_summary.chars().take(400).collect::<String>(),
                        }),
                    );
                    send_ev(AgentStreamEvent::ContextCompacted {
                        summary: new_summary,
                        compacted_messages: compacted_cnt,
                    });
                    messages = assemble_history_messages(
                        &static_system_prompt,
                        rolling_summary.as_deref(),
                        compacted_up_to.as_deref(),
                        &history,
                        &trailing_reminder,
                    );
                }
            }
        }
    }

    // 兜底幂等瘦身：若 LLM 压缩后估算上下文仍超阈，再补跑一次确定性折叠。
    let post_compact_est_tokens = estimate_messages_tokens(&messages);
    if post_compact_est_tokens >= policy.auto_compact_tokens as u64 {
        let prune_report = run_prune(&mut history, compacted_up_to.as_deref(), regenerate_id.is_none());
        if prune_report.pruned_count > 0 {
            messages = assemble_history_messages(
                &static_system_prompt,
                rolling_summary.as_deref(),
                compacted_up_to.as_deref(),
                &history,
                &trailing_reminder,
            );
            let after_prune_tokens = estimate_messages_tokens(&messages);
            log_traj(
                0,
                "compaction",
                &format!(
                    "旧轮次大型只读工具结果自动归档瘦身（折叠 {} 条，释放约 {} 字符）",
                    prune_report.pruned_count, prune_report.saved_chars
                ),
                "ok",
                0,
                json!({
                    "kind": "historical_tool_prune",
                    "prunedMessages": prune_report.pruned_count,
                    "persistedMessages": prune_report.persisted_count,
                    "savedChars": prune_report.saved_chars,
                    "beforeTokens": post_compact_est_tokens,
                    "afterTokens": after_prune_tokens,
                    "threshold": policy.auto_compact_tokens,
                }),
            );
        }
    }

    // 运行期状态与 5 道熔断闸门计数器
    let max_steps = profile.max_steps.clamp(2, 24);
    let mut tail_notes = Vec::<String>::new();
    if let Some(ref note) = regen_prior_note {
        tail_notes.push(note.clone());
    }
    if effective_groups.read {
        if let Ok(proposals) = current_proposal_statuses(&handles, &input.session_id, None) {
            // 只精简携带仍待确认的提案 + 最近最多 3 条状态变化（已执行/部分执行/已撤销/失败/过期），避免闲聊反复带 10 份完整 JSON
            let mut compact_props = Vec::<Value>::new();
            let mut changed_included = 0usize;
            for p in &proposals {
                let st = p["status"].as_str().unwrap_or("");
                let failed = p["lastAttemptFailed"].as_bool().unwrap_or(false);
                let keep = if st == crate::agent::types::ProposalStatus::Pending.as_str() || failed {
                    true
                } else if changed_included < 3 {
                    changed_included += 1;
                    true
                } else {
                    false
                };
                if keep {
                    compact_props.push(json!({
                        "id": p["proposalId"],
                        "title": p["title"],
                        "status": st,
                        "appliedCount": p["appliedCount"],
                        "itemCount": p["itemCount"],
                        "canRevert": p["canRevert"],
                        "failed": failed,
                    }));
                }
            }
            if !compact_props.is_empty() {
                tail_notes.push(format!(
                    "[本机最新提案摘要] {}（详细逐项回执或旧方案请调 get_proposal_status(proposal_id)）。",
                    json!(compact_props)
                ));
            }
        }
    }
    if resolved_persona.mode.is_pure_roleplay() {
        tail_notes.push(PURE_ROLEPLAY_RECENCY_ANCHOR.to_string());
    } else if should_apply_assistant_roleplay_anchor(&resolved_persona, &policy) {
        tail_notes.push(ASSISTANT_ROLEPLAY_RECENCY_ANCHOR.to_string());
    }
    // 合并入最后一条 user 消息尾部（仅当轮内存态、绝不落盘），避免连续两条 role="user" 触发兼容问题，同时保住 KV 缓存
    append_turn_tail_notes(&mut messages, &tail_notes);

    let anti_spoiler_active = input
        .context_chip
        .as_ref()
        .map(|c| c.anti_spoiler_enabled)
        .unwrap_or(policy.default_anti_spoiler);
    let tools_schema_est_tokens: u64 = if profile.supports_tools && !stable_tools_schema.is_empty() {
        estimate_tokens(&serde_json::to_string(&stable_tools_schema).unwrap_or_default())
    } else {
        0
    };

    let max_turn_tokens = profile.max_turn_tokens.max(8_000) as u64;

    let mut seen_call_sigs = HashSet::<String>::new();
    let mut tool_fail_streaks = HashMap::<String, u32>::new();
    let mut disabled_tools_this_turn = HashSet::<String>::new();
    let mut pending_wrap_up: Option<WrapUpReason> = None;
    let mut soft_budget_warned = false;
    let mut soft_step_warned = false;
    let mut limited = false;
    let mut used_external_data = false;
    let mut catalog_target = None;
    let allowed_tools: HashSet<&str> = stable_tools_schema.iter()
        .filter_map(|schema| schema["function"]["name"].as_str()).collect();
    let mut total_error_streak = 0u32;

    let mut all_traces = Vec::<ToolTraceItem>::new();
    let mut library_reads = std::collections::BTreeMap::<String, (usize, HashSet<usize>)>::new();
    let mut all_ui_actions = Vec::<UiActionCommand>::new();
    let mut last_settings_undo: Option<SettingsUndoRecord> = None;
    let mut all_memory_events = Vec::<MemoryChangeEvent>::new();
    let mut all_web_sources = Vec::<WebSourceCitation>::new();
    let mut created_proposal_ids: Vec<String> = Vec::new();

    let mut final_content = String::new();
    let mut final_reasoning = String::new();
    let mut acc_prompt_tokens = 0u64;
    let mut acc_completion_tokens = 0u64;
    let mut acc_cached_tokens = 0u64;
    let mut reported_steps = 0u32;
    let mut estimated_steps = 0u32;
    let mut request_count = 0u32;
    let mut was_cancelled = false;
    let mut executed_steps = 0u32;

    for step in 1..=max_steps {
        if cancel.is_cancelled() {
            was_cancelled = true;
            break;
        }
        if tokio::time::Instant::now() >= deadline {
            limited = true;
            log_traj(
                step,
                "guard",
                &format!("触发总耗时安全熔断（{TURN_TOTAL_TIMEOUT_SECS}s）"),
                "warn",
                turn_started.elapsed().as_millis() as u64,
                json!({ "reason": format!("turn_timeout_{TURN_TOTAL_TIMEOUT_SECS}s"), "timeoutSecs": TURN_TOTAL_TIMEOUT_SECS }),
            );
            final_content.push_str(&format!(
                "\n\n> [超时保护] 本轮处理已达到安全总耗时上限（{TURN_TOTAL_TIMEOUT_SECS} 秒），已自动收尾。如需继续请直接告诉我。"
            ));
            break;
        }

        executed_steps = step;
        send_ev(AgentStreamEvent::StepStart { step, max_steps });

        // 闸门 ①：收尾步保持稳定 tools 定义与 tool_choice="auto" 不变（保住服务端 KV Prefix-Cache 高命中），
        // 仅靠末尾单条收尾指令约束直接总结，并在编排层拦截越界工具调用！
        let is_last_step = step == max_steps;
        if is_last_step && pending_wrap_up.is_none() {
            limited = true;
        }
        let wrap_up_reason = pending_wrap_up.take().or_else(|| is_last_step.then_some(WrapUpReason::MaxSteps));
        let disallow_tools_this_step = wrap_up_reason.is_some();
        let tools_schema = &stable_tools_schema;

        if let Some(reason) = wrap_up_reason.filter(|_| profile.supports_tools) {
            messages.push(json!({
                "role": "user",
                "content": build_wrap_up_prompt(reason)
            }));
        }

        let tool_choice = if tools_schema.is_empty() {
            None
        } else {
            Some("auto")
        };

        let t_llm = Instant::now();
        // 对收尾步延迟检查前缀，避免模型若意外泄露 DSML 标签时直接闪现到前端气泡
        let mut step_delta_buf = String::new();
        let mut streamed_content = String::new();
        let mut streamed_reasoning = String::new();
        let mut step_delta_flushed = !disallow_tools_this_step;
        let mut need_step_gap = !final_content.is_empty() && !final_content.ends_with('\n');
        let stream = stream_chat_completion(
            &profile.base_url,
            api_key.as_deref(),
            &profile.model,
            profile.temperature,
            &messages,
            if tools_schema.is_empty() {
                None
            } else {
                Some(tools_schema.as_slice())
            },
            tool_choice,
            effective_web_mode,
            &cancel,
            |delta| {
                if step_delta_flushed {
                    streamed_content.push_str(delta);
                    if need_step_gap && !delta.is_empty() {
                        need_step_gap = false;
                        send_ev(AgentStreamEvent::Delta {
                            text: "\n\n".to_string(),
                        });
                    }
                    send_ev(AgentStreamEvent::Delta {
                        text: delta.to_string(),
                    });
                } else {
                    step_delta_buf.push_str(delta);
                    let trimmed = step_delta_buf.trim_start();
                    if contains_raw_tool_markup(trimmed) {
                        // 拦截裸工具标签，不向前端推送
                    } else if trimmed.len() >= 18
                        || (!trimmed.is_empty() && !trimmed.starts_with('<'))
                    {
                        step_delta_flushed = true;
                        streamed_content.push_str(&step_delta_buf);
                        if need_step_gap {
                            need_step_gap = false;
                            send_ev(AgentStreamEvent::Delta {
                                text: "\n\n".to_string(),
                            });
                        }
                        send_ev(AgentStreamEvent::Delta {
                            text: std::mem::take(&mut step_delta_buf),
                        });
                    }
                }
            },
            |reason| {
                streamed_reasoning.push_str(reason);
                send_ev(AgentStreamEvent::ReasoningDelta {
                    text: reason.to_string(),
                });
            },
        );
        let llm_step_deadline =
            (tokio::time::Instant::now() + Duration::from_secs(STEP_LLM_TIMEOUT_SECS)).min(deadline);
        let outcome = tokio::time::timeout_at(llm_step_deadline, stream).await;
        if !matches!(&outcome, Ok(Ok(_))) {
            if !streamed_content.is_empty() {
                if !final_content.is_empty() {
                    final_content.push_str("\n\n");
                }
                final_content.push_str(&streamed_content);
            }
            final_reasoning.push_str(&streamed_reasoning);
        }
        let step_out = match outcome {
            Err(_) => {
                limited = true;
                if tokio::time::Instant::now() >= deadline {
                    final_content.push_str(&format!("\n\n> [超时保护] 等待模型达到本轮时限（{TURN_TOTAL_TIMEOUT_SECS} 秒），结果可能不完整。"));
                    log_traj(step, "guard", &format!("等待模型达到本轮时限（{TURN_TOTAL_TIMEOUT_SECS}s）"), "warn", t_llm.elapsed().as_millis() as u64,
                        json!({"reason": format!("turn_timeout_{TURN_TOTAL_TIMEOUT_SECS}s"), "timeoutSecs": TURN_TOTAL_TIMEOUT_SECS}));
                } else {
                    final_content.push_str(&format!("\n\n> [超时保护] 单步推理超过 {STEP_LLM_TIMEOUT_SECS} 秒未完成，已停止当前步骤。"));
                    log_traj(step, "guard", &format!("单步推理超过 {STEP_LLM_TIMEOUT_SECS}s"), "warn", t_llm.elapsed().as_millis() as u64,
                        json!({"reason": format!("step_llm_timeout_{STEP_LLM_TIMEOUT_SECS}s"), "timeoutSecs": STEP_LLM_TIMEOUT_SECS}));
                }
                break;
            }
            Ok(Ok(out)) => out,
            Ok(Err(diag)) => {
                log_traj(
                    step,
                    "run_error",
                    &format!("模型调用失败：{}", diag.title),
                    "error",
                    turn_started.elapsed().as_millis() as u64,
                    json!({
                        "code": diag.code,
                        "title": diag.title,
                        "explanation": diag.explanation,
                        "technicalDetail": diag.technical_detail,
                    }),
                );
                let partial = persist_or_append_assistant_message(
                    &handles,
                    &input.session_id,
                    regenerate_id.as_deref(),
                    final_content,
                    final_reasoning,
                    all_traces,
                    all_ui_actions,
                    last_settings_undo,
                    all_memory_events,
                    created_proposal_ids,
                    Some(diag.clone()),
                    build_usage(
                        acc_prompt_tokens,
                        acc_completion_tokens,
                        acc_cached_tokens,
                        reported_steps,
                        estimated_steps,
                        request_count,
                        compaction_tokens,
                    ),
                    was_cancelled,
                    all_web_sources,
                );
                send_ev(AgentStreamEvent::DiagnosticError {
                    error: diag,
                    partial_message: partial,
                });
                return;
            }
        };
        let llm_ms = t_llm.elapsed().as_millis() as u64;
        request_count += 1;

        let (step_pt, step_ct, step_cached, step_usage_source) = if let Some(u) = step_out.usage.as_ref() {
            acc_prompt_tokens += u.prompt_tokens;
            acc_completion_tokens += u.completion_tokens;
            acc_cached_tokens += u.cached_tokens;
            reported_steps += 1;
            (u.prompt_tokens, u.completion_tokens, u.cached_tokens, "reported")
        } else {
            let prompt_est: u64 = messages
                .iter()
                .map(|m| estimate_tokens(&m.to_string()))
                .sum::<u64>()
                .saturating_add(tools_schema_est_tokens);
            let tc_est: u64 = step_out
                .tool_calls
                .iter()
                .map(|tc| estimate_tokens(&tc.name) + estimate_tokens(&tc.arguments))
                .sum();
            let comp_est = estimate_tokens(&step_out.content)
                + estimate_tokens(&step_out.reasoning_content)
                + tc_est;
            acc_prompt_tokens += prompt_est;
            acc_completion_tokens += comp_est;
            estimated_steps += 1;
            (prompt_est, comp_est, 0, "estimated")
        };

        let cache_pct = if step_pt > 0 {
            ((step_cached as f64 / step_pt as f64) * 1000.0).round() / 10.0
        } else {
            0.0
        };
        let incomplete_reason = step_out.finish_reason.as_deref()
            .filter(|reason| matches!(*reason, "length" | "content_filter"));
        log_traj(
            step,
            "llm_step",
            &format!(
                "LLM 推理第 {step} 步（{}）",
                if !step_out.tool_calls.is_empty() {
                    format!("发起 {} 次工具调用", step_out.tool_calls.len())
                } else {
                    "输出最终答复".into()
                }
            ),
            if step_out.cancelled || incomplete_reason.is_some() { "warn" } else { "ok" },
            llm_ms,
            json!({
                "finishReason": step_out.finish_reason,
                "messagesIn": messages.len(),
                "toolsExposed": tools_schema.len(),
                "toolCallsCount": step_out.tool_calls.len(),
                "promptTokens": step_pt,
                "cachedTokens": step_cached,
                "cacheHitPct": cache_pct,
                "completionTokens": step_ct,
                "usageSource": step_usage_source,
                "requestKind": "main",
                "reasoningChars": step_out.reasoning_content.chars().count(),
                "contentChars": step_out.content.chars().count(),
                "reasoningPreview": step_out.reasoning_content.chars().take(600).collect::<String>(),
                "contentPreview": step_out.content.chars().take(600).collect::<String>(),
            }),
        );

        if !step_out.reasoning_content.is_empty() {
            if !final_reasoning.is_empty() {
                final_reasoning.push('\n');
            }
            final_reasoning.push_str(&step_out.reasoning_content);
        }

        // 若模型在无工具调用返回中意外泄露原始 DSML / XML 工具标签，自动拦截并补发一次纯文本收尾总结
        if step_out.tool_calls.is_empty()
            && !step_out.cancelled
            && contains_raw_tool_markup(&step_out.content)
        {
            log_traj(
                step,
                "guard",
                "拦截模型裸输出的工具调用标签（DSML），自动补发纯文本最终总结",
                "warn",
                0,
                json!({
                    "reason": "raw_tool_markup_leak",
                    "rawPreview": step_out.content.chars().take(240).collect::<String>(),
                }),
            );
            let mut clean_messages = messages.clone();
            clean_messages.push(json!({
                "role": "user",
                "content": "[重要修正] 禁止输出任何 <DSML> / XML / 工具调用格式。现在立刻用纯中文 Markdown 直接回答用户刚才的请求，给出完整结论和理由。"
            }));
            let recovery = stream_chat_completion(
                &profile.base_url,
                api_key.as_deref(),
                &profile.model,
                profile.temperature,
                &clean_messages,
                None,
                None,
                WebSearchMode::None,
                &cancel,
                |delta| {
                    send_ev(AgentStreamEvent::Delta {
                        text: delta.to_string(),
                    });
                },
                |reason| {
                    send_ev(AgentStreamEvent::ReasoningDelta {
                        text: reason.to_string(),
                    });
                },
            );
            if let Ok(Ok(recovery)) = tokio::time::timeout_at(deadline, recovery).await {
                was_cancelled = recovery.cancelled;
                if let Some(u) = recovery.usage.as_ref() {
                    acc_prompt_tokens += u.prompt_tokens;
                    acc_completion_tokens += u.completion_tokens;
                    acc_cached_tokens += u.cached_tokens;
                }
                if !recovery.content.is_empty() && !contains_raw_tool_markup(&recovery.content) {
                    final_content.push_str(&recovery.content);
                } else {
                    final_content.push_str(&strip_raw_tool_markup(&recovery.content));
                }
            } else {
                limited = true;
                final_content.push_str(&strip_raw_tool_markup(&step_out.content));
            }
            break;
        }

        if !step_delta_flushed && !step_delta_buf.is_empty() {
            if need_step_gap {
                send_ev(AgentStreamEvent::Delta {
                    text: "\n\n".to_string(),
                });
            }
            send_ev(AgentStreamEvent::Delta {
                text: std::mem::take(&mut step_delta_buf),
            });
        }
        if !step_out.content.is_empty() {
            if !final_content.is_empty() && !final_content.ends_with('\n') {
                final_content.push_str("\n\n");
            }
            final_content.push_str(&step_out.content);
        }

        if step_out.cancelled {
            was_cancelled = true;
            break;
        }

        if let Some(reason) = incomplete_reason {
            limited = true;
            final_content.push_str("\n\n> 模型提前结束了回复，本轮结果可能不完整。");
            log_traj(step, "guard", "模型提前结束回复", "warn", 0, json!({"finishReason":reason}));
            break;
        }

        if step_out.tool_calls.is_empty() {
            break;
        }

        // 收尾步越界拦截：模型在禁止调工具的收尾步仍然发起了 tool_calls，绝不执行，直接拦截并补发一次纯文本收尾总结
        if disallow_tools_this_step {
            limited = true;
            log_traj(
                step,
                "guard",
                "拦截收尾步越界工具调用，自动整理最终答复",
                "warn",
                0,
                json!({
                    "reason": "final_step_tool_call_intercepted",
                    "attemptedTools": step_out.tool_calls.iter().map(|t| t.name.as_str()).collect::<Vec<_>>(),
                }),
            );
            if step_out.content.trim().is_empty() {
                let mut clean_messages = messages.clone();
                clean_messages.push(json!({
                    "role": "user",
                    "content": "[最终收尾] 工具权限已关闭，请不要再调用工具，立刻用清晰完整的简体中文总结前面已查到的全部结果。"
                }));
                let recovery = stream_chat_completion(
                    &profile.base_url,
                    api_key.as_deref(),
                    &profile.model,
                    profile.temperature,
                    &clean_messages,
                    None,
                    None,
                    WebSearchMode::None,
                    &cancel,
                    |delta| {
                        send_ev(AgentStreamEvent::Delta {
                            text: delta.to_string(),
                        });
                    },
                    |reason| {
                        send_ev(AgentStreamEvent::ReasoningDelta {
                            text: reason.to_string(),
                        });
                    },
                );
                if let Ok(Ok(recovery)) = tokio::time::timeout_at(deadline, recovery).await {
                    was_cancelled = recovery.cancelled;
                    if let Some(u) = recovery.usage.as_ref() {
                        acc_prompt_tokens += u.prompt_tokens;
                        acc_completion_tokens += u.completion_tokens;
                        acc_cached_tokens += u.cached_tokens;
                    }
                    let cleaned = if contains_raw_tool_markup(&recovery.content) {
                        strip_raw_tool_markup(&recovery.content)
                    } else {
                        recovery.content
                    };
                    if !cleaned.trim().is_empty() {
                        if !final_content.is_empty() && !final_content.ends_with('\n') {
                            final_content.push_str("\n\n");
                        }
                        final_content.push_str(&cleaned);
                    }
                }
            }
            break;
        }

        let mut assistant_turn_val = json!({
            "role": "assistant",
            "content": step_out.content,
            "tool_calls": step_out.tool_calls.iter().map(crate::agent::types::ToolCallRecord::to_openai_wire_value).collect::<Vec<_>>()
        });
        if !step_out.reasoning_content.is_empty() {
            assistant_turn_val["reasoning_content"] = json!(step_out.reasoning_content);
        }
        messages.push(assistant_turn_val);

        // 同步落盘本步带 tool_calls 的 assistant 中间记录，确保后续多轮历史中每条 role="tool"
        // 前面都有合法的 preceding assistant(tool_calls) 消息，符合 DeepSeek/OpenAI 协议并保持 KV 缓存命中！
        if regenerate_id.is_none() {
            if let Ok(local) = handles.local_db.lock() {
                let amsg = AgentMessage {
                    id: Uuid::new_v4().to_string(),
                    session_id: input.session_id.clone(),
                    role: "assistant".into(),
                    content: step_out.content.clone(),
                    reasoning_content: if step_out.reasoning_content.is_empty() {
                        None
                    } else {
                        Some(step_out.reasoning_content.clone())
                    },
                    tool_calls: Some(step_out.tool_calls.clone()),
                    tool_call_id: None,
                    tool_name: None,
                    tool_traces: vec![],
                    ui_actions: vec![],
                    settings_undo: None,
                    memory_events: vec![],
                    proposal_id: None,
                    proposal_ids: vec![],
                    diagnostic_error: None,
                    token_usage: None,
                    versions: vec![],
                    active_version_idx: 0,
                    runtime_context: None,
                    stopped: false,
                    web_sources: vec![],
                    attached_file: None,
                    created_at: Utc::now().to_rfc3339(),
                };
                if let Err(err) = insert_message(&local, &amsg) {
                    eprintln!("[animeow-agent] 写入工具调用消息失败 ({}): {err}", input.session_id);
                }
            }
        }

        let mut prefetched = HashMap::new();
        let mut step_had_success = false;
        let mut step_had_non_online_error = false;
        let mut step_had_online_transient = false;
        for (index, tc) in step_out.tool_calls.iter().enumerate() {
            if cancel.is_cancelled() {
                was_cancelled = true;
                break;
            }

            let (label, group) = tool_meta(&tc.name);
            let args_preview: String = tc.arguments.chars().take(120).collect();
            send_ev(AgentStreamEvent::ToolStart {
                id: tc.id.clone(),
                name: tc.name.clone(),
                label: label.to_string(),
                group: group.to_string(),
                args_preview: args_preview.clone(),
            });

            let t_tool = Instant::now();
            if prefetched.is_empty() {
                let batch = crate::agent::tool_parallel::collect_batch(
                    &step_out.tool_calls, index, &allowed_tools, &disabled_tools_this_turn,
                    &seen_call_sigs, catalog_target.is_some(),
                );
                if batch.len() > 1 {
                    let batch_deadline =
                        (tokio::time::Instant::now() + Duration::from_secs(STEP_TOOL_TIMEOUT_SECS)).min(deadline);
                    prefetched = crate::agent::tool_parallel::run_batch(
                        &handles.studio_data_dir, batch, &cancel, batch_deadline,
                    ).await;
                    if cancel.is_cancelled() {
                        was_cancelled = true;
                        break;
                    }
                }
            }
            let prefetched_result = prefetched.remove(&index);
            let prefetched_ms = prefetched_result.as_ref().map(|(ms, _)| *ms);
            let parsed_args: std::result::Result<Value, String> =
                serde_json::from_str::<Value>(&tc.arguments)
                    .map_err(|e| format!("JSON 参数解析失败：{e}，请检查引号与字段格式后重试"));

            let (tool_ok, raw_output, trace_summary) = match parsed_args {
                Err(parse_err) => {
                    (false, tool_error_json("VALIDATION_ERROR", parse_err), "参数格式错误".into())
                }
                Ok(_) if !allowed_tools.contains(tc.name.as_str())
                    && !(tc.name == "$web_search" && effective_web_mode == WebSearchMode::MoonshotNative) =>
                {
                    (false, tool_error_json("PERMISSION_DENIED", "当前对话未授权此功能。"), "权限已拦截".into())
                }
                Ok(_) if used_external_data
                    && matches!(tc.name.as_str(), "update_desktop_settings" | "update_user_memory") =>
                {
                    (false, tool_error_json("PERMISSION_DENIED", "本轮已读取外部内容。请在独立对话轮次明确请求这项修改。"), "已保护本机设置与记忆".into())
                }
                Ok(_) if created_proposal_ids.len() >= MAX_PROPOSALS_PER_TURN && group == "write" => {
                    (
                        false,
                        tool_error_json(
                            "PROPOSAL_LIMIT_REACHED",
                            format!("本轮已达变更方案数量上限（{MAX_PROPOSALS_PER_TURN} 份）。请先确认当前方案，再在下一轮继续提交。"),
                        ),
                        "已达本轮方案上限".into(),
                    )
                }
                Ok(args_val) => {
                    // 闸门 ②：单工具熔断拦截 + 精确重复调用熔断（不中途删减 tools_schema 以保住 KV 缓存）
                    if disabled_tools_this_turn.contains(&tc.name) {
                        (
                            false,
                            tool_error_json(
                                "CIRCUIT_OPEN",
                                format!("工具 `{}` 本轮连续多次失败已临时熔断，请换用其他工具或直接基于已有信息答复。", tc.name),
                            ),
                            "已熔断跳过".into(),
                        )
                    } else {
                        let sig = canonical_call_signature(&tc.name, &args_val);
                        if seen_call_sigs.contains(&sig) {
                            (
                                false,
                                tool_error_json(
                                    "DUPLICATE_CALL",
                                    "重复调用拦截：你刚用完全相同的参数成功调用过该工具，结果已在上下文中，请勿重复调用，直接整合已有数据回答或更换查询条件（如加 offset/keyword 翻页筛选）。",
                                ),
                                "拦截重复调用".into(),
                            )
                        } else if let Some(timeout) =
                            prefetched_timeout_outcome(prefetched_result.as_ref(), deadline, &mut limited)
                        {
                            timeout
                        } else {
                            let prefetched_value = prefetched_result.and_then(|(_, result)| result);
                            let execution = execute_single_tool(
                                &handles,
                                &input,
                                &profile,
                                api_key.as_deref(),
                                enable_deepseek_web_tools,
                                &policy,
                                used_external_data,
                                regenerate_id.is_some(),
                                anti_spoiler_active,
                                resolved_persona.mode.is_pure_roleplay(),
                                resolved_persona.allow_library_read,
                                &mut catalog_target,
                                &tc.name,
                                &args_val,
                                prefetched_value,
                                &mut all_ui_actions,
                                &mut last_settings_undo,
                                &mut all_memory_events,
                                &mut all_web_sources,
                                &mut created_proposal_ids,
                                &send_ev,
                            );
                            let outcome = if prefetched_ms.is_none() && matches!(group, "online" | "mcp") {
                                let tool_deadline =
                                    (tokio::time::Instant::now() + Duration::from_secs(STEP_TOOL_TIMEOUT_SECS)).min(deadline);
                                tokio::select! {
                                    biased;
                                    _ = cancel.cancelled() => {
                                        was_cancelled = true;
                                        (false, json!({"error":"已停止联网工具。"}).to_string(), "已取消".into())
                                    }
                                    result = tokio::time::timeout_at(tool_deadline, execution) => match result {
                                        Ok(outcome) => outcome,
                                        Err(_) => online_tool_timeout_outcome(deadline, &mut limited),
                                    }
                                }
                            } else {
                                execution.await
                            };
                            if outcome.0 {
                                match call_signature_effect(group, &tc.name, &outcome.1) {
                                    CallSignatureEffect::Clear => seen_call_sigs.clear(),
                                    CallSignatureEffect::Skip => {}
                                    CallSignatureEffect::Record => {
                                        seen_call_sigs.insert(sig);
                                    }
                                }
                            }
                            outcome
                        }
                    }
                }
            };
            if matches!(group, "online" | "mcp") && tool_ok {
                used_external_data = true;
            }

            let duration_ms = prefetched_ms.unwrap_or_else(|| t_tool.elapsed().as_millis() as u64);
            if tool_ok {
                step_had_success = true;
                tool_fail_streaks.insert(tc.name.clone(), 0);
            } else {
                let err_code = serde_json::from_str::<Value>(&raw_output)
                    .ok()
                    .and_then(|v| v.get("code").and_then(Value::as_str).map(str::to_string))
                    .unwrap_or_default();
                let is_online_transient = group == "online"
                    && matches!(
                        err_code.as_str(),
                        "NETWORK_ERROR" | "RATE_LIMITED" | "TOOL_TIMEOUT"
                    );
                if is_online_transient {
                    step_had_online_transient = true;
                } else {
                    step_had_non_online_error = true;
                }
                if !is_non_circuit_guard_error(&raw_output) || is_online_transient {
                    // 单工具连续失败达到上限后仅熔断该工具，不直接锁死整轮写提案能力
                    let streak = tool_fail_streaks.entry(tc.name.clone()).or_insert(0);
                    *streak += 1;
                    if *streak >= CONSECUTIVE_ERROR_CAP {
                        disabled_tools_this_turn.insert(tc.name.clone());
                    }
                }
            }

            if tool_ok && tc.name == "read_library_page" {
                if let Ok(page) = serde_json::from_str::<Value>(&raw_output) {
                    if let (Some(id), Some(total), Some(offset), Some(shown)) = (
                        page["resultId"].as_str(), page["total"].as_u64(), page["offset"].as_u64(), page["shown"].as_u64(),
                    ) {
                        let (_, read) = library_reads.entry(id.into()).or_insert_with(|| (total as usize, HashSet::new()));
                        read.extend(offset as usize..(offset.saturating_add(shown)) as usize);
                    }
                }
            }

            // 超长工具输出归档：一次性落盘，历史上下文固定保存紧凑预览 + 句柄（既省 Token 又不丢信息、不破坏 KV Cache）
            let raw_output_chars = raw_output.chars().count();
            let mut spilled_artifact_id: Option<String> = None;
            let (final_tool_text, spilled) = if raw_output_chars > ARTIFACT_SPILL_THRESHOLD_CHARS
                && tc.name != "read_tool_artifact"
            {
                if let Ok(local) = handles.local_db.lock() {
                    match save_tool_artifact(
                        &local,
                        &input.session_id,
                        &tc.name,
                        &raw_output,
                        ARTIFACT_PREVIEW_CHARS,
                    ) {
                        Ok((art_id, preview)) => {
                            spilled_artifact_id = Some(art_id);
                            (preview, true)
                        }
                        Err(_) => {
                            let head: String = raw_output.chars().take(ARTIFACT_PREVIEW_CHARS).collect();
                            (format!("{head}\n... [输出已截断]"), true)
                        }
                    }
                } else {
                    let head: String = raw_output.chars().take(ARTIFACT_PREVIEW_CHARS).collect();
                    (format!("{head}\n... [输出已截断]"), true)
                }
            } else {
                (raw_output, false)
            };

            let parsed_args_for_log: Value =
                serde_json::from_str(&tc.arguments).unwrap_or_else(|_| json!(tc.arguments));
            log_traj(
                step,
                "tool_call",
                &format!("{label}（{}）", tc.name),
                if was_cancelled { "warn" } else if tool_ok { "ok" } else { "error" },
                duration_ms,
                json!({
                    "toolCallId": tc.id,
                    "toolName": tc.name,
                    "group": group,
                    "ok": tool_ok,
                    "cancelled": was_cancelled,
                    "summary": trace_summary,
                    "args": parsed_args_for_log,
                    "outputChars": raw_output_chars,
                    "spilledArtifactId": spilled_artifact_id,
                    "outputPreview": final_tool_text.chars().take(1800).collect::<String>(),
                }),
            );

            let trace = ToolTraceItem {
                id: tc.id.clone(),
                name: tc.name.clone(),
                label: label.to_string(),
                group: group.to_string(),
                args_preview,
                ok: tool_ok,
                summary: if spilled {
                    format!("{trace_summary} · 已溢写归档")
                } else {
                    trace_summary
                },
                duration_ms,
                truncated: spilled,
            };
            all_traces.push(trace.clone());
            send_ev(AgentStreamEvent::ToolResult { trace });

            messages.push(json!({
                "role": "tool",
                "tool_call_id": tc.id,
                "content": final_tool_text,
            }));

            // 仅正常发送轮次将 tool 消息落入历史（无损重生成不破坏原消息顺序）
            if regenerate_id.is_none() {
                if let Ok(local) = handles.local_db.lock() {
                    let history_content = if tool_ok
                        && tc.name == "read_tool_artifact"
                        && final_tool_text.chars().count() > 3_000
                    {
                        serde_json::from_str::<Value>(&final_tool_text).map(|mut page| {
                            if let Some(fields) = page.as_object_mut() {
                                fields.remove("content");
                            }
                            page["note"] = json!("历史字符片段已保存在归档，可按原位置重新读取。");
                            page.to_string()
                        }).unwrap_or(final_tool_text)
                    } else {
                        final_tool_text
                    };
                    let tmsg = AgentMessage {
                        id: Uuid::new_v4().to_string(),
                        session_id: input.session_id.clone(),
                        role: "tool".into(),
                        content: history_content,
                        reasoning_content: None,
                        tool_calls: None,
                        tool_call_id: Some(tc.id.clone()),
                        tool_name: Some(tc.name.clone()),
                        tool_traces: vec![],
                        ui_actions: vec![],
                        settings_undo: None,
                        memory_events: vec![],
                        proposal_id: None,
                        proposal_ids: vec![],
                        diagnostic_error: None,
                        token_usage: None,
                        versions: vec![],
                        active_version_idx: 0,
                        runtime_context: None,
                        stopped: false,
                        web_sources: vec![],
                        attached_file: None,
                        created_at: Utc::now().to_rfc3339(),
                    };
                    if let Err(err) = insert_message(&local, &tmsg) {
                        eprintln!("[animeow-agent] 写入工具结果消息失败 ({}): {err}", input.session_id);
                    }
                }
            }
            if was_cancelled || tokio::time::Instant::now() >= deadline {
                break;
            }
        }

        if step_had_success {
            total_error_streak = 0;
        } else if step_had_non_online_error {
            total_error_streak += 1;
        } else if step_had_online_transient {
            // 同一步并发多次在线瞬态超时最多按单步记 1 次；且不因单纯联网抖动禁止下一步调用 propose_* 收尾
            total_error_streak = total_error_streak.saturating_add(1).min(CONSECUTIVE_ERROR_CAP.saturating_sub(1));
        }

        // 闸门 ③ & ④：连续错误熔断 / Token 总预算熔断 / 步数软提醒（只设原因，统一由下一步开头推送单条收尾提示）
        if total_error_streak >= CONSECUTIVE_ERROR_CAP {
            limited = true;
            log_traj(
                step,
                "guard",
                "触发连续工具错误熔断，转入总结收尾",
                "warn",
                0,
                json!({ "consecutiveErrors": total_error_streak }),
            );
            pending_wrap_up = Some(WrapUpReason::ConsecutiveErrors);
        }

        if pending_wrap_up.is_none()
            && tokio::time::Instant::now() >= soft_wrap_up_deadline
            && tokio::time::Instant::now() < deadline
        {
            limited = true;
            log_traj(
                step,
                "guard",
                &format!("已达本轮软收尾时限（{TURN_SOFT_WRAP_UP_SECS}s），转入总结收尾"),
                "warn",
                turn_started.elapsed().as_millis() as u64,
                json!({
                    "reason": "turn_soft_wrap_up",
                    "elapsedSecs": turn_started.elapsed().as_secs(),
                    "softSecs": TURN_SOFT_WRAP_UP_SECS,
                    "timeoutSecs": TURN_TOTAL_TIMEOUT_SECS,
                }),
            );
            pending_wrap_up = Some(WrapUpReason::TurnTimeout);
        }

        let budget_tokens = acc_prompt_tokens.saturating_sub(acc_cached_tokens).saturating_add(acc_completion_tokens);
        if budget_tokens >= max_turn_tokens {
            limited = true;
            log_traj(
                step,
                "guard",
                "触发单轮 Token 预算熔断，转入总结收尾",
                "warn",
                0,
                json!({
                    "accumulatedTokens": budget_tokens,
                    "cachedInputTokens": acc_cached_tokens,
                    "budget": max_turn_tokens,
                }),
            );
            if pending_wrap_up.is_none() {
                pending_wrap_up = Some(WrapUpReason::TokenBudget);
            }
        } else if !soft_budget_warned
            && pending_wrap_up.is_none()
            && profile.supports_tools
            && step + 1 < max_steps
            && budget_tokens.saturating_mul(5) >= max_turn_tokens.saturating_mul(4)
        {
            soft_budget_warned = true;
            log_traj(
                step,
                "guard",
                "单轮 Token 预算已使用 80%，注入软收尾提醒",
                "info",
                0,
                json!({
                    "accumulatedTokens": budget_tokens,
                    "cachedInputTokens": acc_cached_tokens,
                    "budget": max_turn_tokens,
                }),
            );
            messages.push(json!({
                "role": "user",
                "content": build_soft_budget_reminder(budget_tokens, max_turn_tokens),
            }));
        }

        if !soft_step_warned
            && pending_wrap_up.is_none()
            && profile.supports_tools
            && max_steps >= 4
            && step + 2 == max_steps
        {
            soft_step_warned = true;
            log_traj(
                step,
                "guard",
                "本轮剩余最后 1 个工具步，注入步数软收尾提醒",
                "info",
                0,
                json!({
                    "step": step,
                    "maxSteps": max_steps,
                }),
            );
            messages.push(json!({
                "role": "user",
                "content": build_soft_step_reminder(step, max_steps),
            }));
        }
    }

    let library_coverage: Vec<_> = library_reads.iter().map(|(id, (total, read))| {
        json!({"resultId": id, "total": total, "recordsRead": read.len()})
    }).collect();
    for (total, read) in library_reads.values() {
        if read.len() < *total {
            final_content.push_str(&format!("\n\n本轮从一份藏品清单读取了 {} / {total} 条记录，仍有 {} 条未读取。", read.len(), total - read.len()));
        }
    }
    log_traj(
        executed_steps,
        "run_end",
        if was_cancelled {
            "本轮对话已手动中止"
        } else if limited {
            "本轮到达处理限制，结果可能不完整"
        } else {
            "本轮对话完成"
        },
        if was_cancelled || limited { "warn" } else { "ok" },
        turn_started.elapsed().as_millis() as u64,
        json!({
            "steps": executed_steps,
            "toolCalls": all_traces.len(),
            "promptTokens": acc_prompt_tokens,
            "cachedTokens": acc_cached_tokens,
            "completionTokens": acc_completion_tokens,
            "cancelled": was_cancelled,
            "limited": limited,
            "hasProposal": !created_proposal_ids.is_empty(),
            "proposalCount": created_proposal_ids.len(),
            "libraryReadCoverage": library_coverage,
        }),
    );

    let final_usage = build_usage(
        acc_prompt_tokens,
        acc_completion_tokens,
        acc_cached_tokens,
        reported_steps,
        estimated_steps,
        request_count,
        compaction_tokens,
    );
    if let Some(ref u) = final_usage {
        send_ev(AgentStreamEvent::Usage { usage: u.clone() });
        if let Ok(local) = handles.local_db.lock() {
            if let Err(err) = touch_session_usage(
                &local,
                &input.session_id,
                None,
                u.prompt_tokens,
                u.completion_tokens,
            ) {
                eprintln!("[animeow-agent] 累计会话 Token 用量失败 ({}): {err}", input.session_id);
            }
        }
    }

    let assistant_msg = persist_or_append_assistant_message(
        &handles,
        &input.session_id,
        regenerate_id.as_deref(),
        final_content,
        final_reasoning,
        all_traces,
        all_ui_actions,
        last_settings_undo,
        all_memory_events,
        created_proposal_ids,
        None,
        final_usage,
        was_cancelled,
        all_web_sources,
    )
    .unwrap_or_else(|| AgentMessage {
        id: Uuid::new_v4().to_string(),
        session_id: input.session_id.clone(),
        role: "assistant".into(),
        content: String::new(),
        reasoning_content: None,
        tool_calls: None,
        tool_call_id: None,
        tool_name: None,
        tool_traces: vec![],
        ui_actions: vec![],
        settings_undo: None,
        memory_events: vec![],
        proposal_id: None,
        proposal_ids: vec![],
        diagnostic_error: None,
        token_usage: None,
        versions: vec![],
        active_version_idx: 0,
        runtime_context: None,
        stopped: was_cancelled,
        web_sources: vec![],
        attached_file: None,
        created_at: Utc::now().to_rfc3339(),
    });

    let assistant_summary_seed = assistant_msg.content.clone();

    send_ev(AgentStreamEvent::Done {
        assistant_message: assistant_msg,
        cancelled: was_cancelled,
    });

    if !was_cancelled
        && regenerate_id.is_none()
        && was_untitled_before_turn
        && !assistant_summary_seed.trim().is_empty()
    {
        let handles_bg = handles.clone();
        let run_id_bg = run_id.clone();
        let session_id_bg = input.session_id.clone();
        let base_url_bg = profile.base_url.clone();
        let api_key_bg = api_key.clone();
        let model_bg = profile.model.clone();
        let placeholder_bg = placeholder_title.clone();
        let emit_bg = emit;
        tokio::spawn(async move {
            let user_clip: String = user_summary_seed.chars().take(400).collect();
            let assistant_clip: String = assistant_summary_seed.chars().take(400).collect();
            let file_note = attached_name_seed
                .map(|n| format!("\n附加文件：{n}"))
                .unwrap_or_default();
            let title_messages = vec![
                json!({
                    "role": "system",
                    "content": "你是对话标题概括助手。请根据用户的第一轮提问和助手回复，提炼一个简洁、准确、自然的中文对话标题。要求：4到16个汉字；只输出标题正文，不要加引号、多余标点、前缀（如“标题：”）、解释或 Emoji。"
                }),
                json!({
                    "role": "user",
                    "content": format!("用户提问：{user_clip}{file_note}\n\n助手回复：{assistant_clip}")
                }),
            ];
            let bg_cancel = CancellationToken::new();
            let res = tokio::time::timeout(
                Duration::from_secs(15),
                stream_chat_completion(
                    &base_url_bg,
                    api_key_bg.as_deref(),
                    &model_bg,
                    0.2,
                    &title_messages,
                    None,
                    None,
                    WebSearchMode::None,
                    &bg_cancel,
                    |_| {},
                    |_| {},
                ),
            )
            .await;
            if let Ok(Ok(out)) = res {
                if let Some(clean_title) = sanitize_generated_session_title(&out.content) {
                    let updated = handles_bg
                        .local_db
                        .lock()
                        .ok()
                        .and_then(|local| {
                            update_session_title_if_matches(
                                &local,
                                &session_id_bg,
                                &["新对话", "文件整理导入", placeholder_bg.as_str()],
                                &clean_title,
                            )
                            .ok()
                        })
                        .unwrap_or(false);
                    if updated {
                        emit_bg(AgentStreamEnvelope {
                            run_id: run_id_bg,
                            session_id: session_id_bg.clone(),
                            event: AgentStreamEvent::SessionTitleUpdated {
                                session_id: session_id_bg,
                                title: clean_title,
                            },
                        });
                    }
                }
            }
        });
    }
}

pub fn sanitize_generated_session_title(raw: &str) -> Option<String> {
    let first_line = raw
        .lines()
        .map(str::trim)
        .find(|l| !l.is_empty())?;
    let mut s = first_line.to_string();
    for prefix in ["标题：", "标题:", "对话标题：", "对话标题:", "Title:", "title:"] {
        if let Some(rest) = s.strip_prefix(prefix) {
            s = rest.trim().to_string();
            break;
        }
    }
    let trim_chars: &[char] = &[
        '"', '\'', '“', '”', '‘', '’', '「', '」', '《', '》', '【', '】', '`', '*', '。', '.', '！', '!',
    ];
    let cleaned = s.trim_matches(trim_chars).trim();
    if cleaned.chars().count() < 2 {
        return None;
    }
    let final_title: String = cleaned.chars().take(22).collect();
    Some(final_title)
}

fn current_proposal_statuses(handles: &AgentRuntimeHandles, session_id: &str, id: Option<&str>) -> crate::Result<Vec<Value>> {
    current_proposal_statuses_paged(handles, session_id, id, 0, 50)
}

fn current_proposal_statuses_paged(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    id: Option<&str>,
    offset: usize,
    limit: usize,
) -> crate::Result<Vec<Value>> {
    let sync = handles.sync_db.lock()
        .map_err(|_| crate::StudioError::InvalidInput("暂时无法读取藏品。".into()))?;
    let local = handles.local_db.lock()
        .map_err(|_| crate::StudioError::InvalidInput("暂时无法读取提案。".into()))?;
    recover_proposal_writes(&sync, &local)?;
    read_proposal_statuses_paged(&local, session_id, id, offset, limit)
}

#[allow(clippy::too_many_arguments)]
async fn execute_single_tool<FEmit>(
    handles: &AgentRuntimeHandles,
    input: &SendAgentMessageInput,
    profile: &crate::agent::types::AgentProfile,
    api_key: Option<&str>,
    enable_deepseek_web_tools: bool,
    policy: &crate::agent::types::AgentPolicyConfig,
    used_external_data: bool,
    is_regenerate: bool,
    anti_spoiler_active: bool,
    pure_roleplay_mode: bool,
    pure_roleplay_allow_read: bool,
    catalog_target: &mut Option<(String, i64)>,
    tool_name: &str,
    args: &Value,
    prefetched: Option<crate::Result<Value>>,
    all_ui_actions: &mut Vec<UiActionCommand>,
    last_settings_undo: &mut Option<SettingsUndoRecord>,
    all_memory_events: &mut Vec<MemoryChangeEvent>,
    all_web_sources: &mut Vec<WebSourceCitation>,
    created_proposal_ids: &mut Vec<String>,
    send_ev: &FEmit,
) -> (bool, String, String)
where
    FEmit: Fn(AgentStreamEvent),
{
    if pure_roleplay_mode && !is_tool_allowed_in_pure_roleplay(tool_name, pure_roleplay_allow_read) {
        let msg = if pure_roleplay_allow_read {
            "当前人设处于「纯角色陪伴模式」，仅开放只读查库与记忆读取/更新工具。"
        } else {
            "当前人设处于「纯角色陪伴模式」，默认仅开放记忆读取与更新工具。"
        };
        return (
            false,
            tool_error_json("PURE_ROLEPLAY_RESTRICTED", msg),
            "纯扮演模式已拦截操作".into(),
        );
    }

    match tool_name {
        "get_proposal_status" => {
            let id = args.get("proposal_id").and_then(Value::as_str);
            let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
            let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(50) as usize;
            let result = current_proposal_statuses_paged(handles, &input.session_id, id, offset, limit).map(|proposals| {
                json!({"proposals": proposals, "note": "空结果表示当前对话未找到该提案。状态与逐项回执以本次查询为准。"})
            });
            format_json_result(result, "已读取提案当前状态")
        }
        "get_runtime_stats" => {
            let res = (|| {
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                summarize_session_runtime_stats(&local, &input.session_id)
            })();
            format_json_result(res, "已读取会话运行与缓存统计")
        }
        "read_library_page" => {
            library_dispatch::dispatch_library_page(handles, &input.session_id, args)
        }
        "read_tool_artifact" => {
            let res = (|| {
                let aid = args
                    .get("artifact_id")
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                let offset = args.get("offset").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                let limit = args.get("limit").and_then(|v| v.as_u64()).unwrap_or(3000) as usize;
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                let source: String = local.query_row(
                    "SELECT tool_name FROM agent_tool_artifacts WHERE id = ?1 AND session_id = ?2",
                    rusqlite::params![aid, input.session_id],
                    |row| row.get(0),
                ).map_err(|_| crate::StudioError::InvalidInput("当前对话无法访问这份记录。".into()))?;
                if source == "library_result" {
                    return Err(crate::StudioError::InvalidInput(format!(
                        "该 ID（{aid}）是本地藏品清单快照，不能用 read_tool_artifact 字符回读；请改用 read_library_page(result_id=\"{aid}\", offset=0, limit=30) 按作品记录翻页。"
                    )));
                }
                let allowed = if matches!(source.as_str(), "compacted_history" | "user_input") {
                    true
                } else {
                    match tool_meta(&source).1 {
                        "read" => policy.enabled_groups.read,
                        "online" => policy.enabled_groups.online,
                        "mcp" => policy.enabled_groups.mcp,
                        "memory" => policy.enabled_groups.memory,
                        _ => false,
                    }
                };
                if !allowed {
                    return Err(crate::StudioError::InvalidInput("当前对话未授权读取这份记录。".into()));
                }
                read_tool_artifact(&local, aid, offset, limit)
            })();
            format_json_result(res, "已分页回读溢写数据")
        }
        "load_skill" => {
            let res = (|| {
                let name = args.get("name").and_then(|v| v.as_str()).unwrap_or("");
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                match load_skill_guide(&local, name)? {
                    Some(sc) => Ok(json!({
                        "command": sc.command,
                        "label": sc.label,
                        "description": sc.description,
                        "guide": sc.skill_guide.unwrap_or(sc.prompt_template),
                    })),
                    None => Err(crate::StudioError::InvalidInput(format!(
                        "未找到名为 `{name}` 的追番技能"
                    ))),
                }
            })();
            format_json_result(res, "已加载追番技能规程")
        }
        "recall_memories" => {
            memory_dispatch::dispatch_recall(&handles.local_db, args)
        }
        "mcp_list_tools" => mcp_dispatch::dispatch_mcp_list(handles, args).await,
        "mcp_call_tool" => {
            mcp_dispatch::dispatch_mcp_call(
                handles,
                &input.session_id,
                policy.trust_mode == "strict",
                used_external_data,
                args,
                created_proposal_ids,
                send_ev,
            )
            .await
        }
        "get_library_overview" => {
            library_dispatch::dispatch_library_overview(handles)
        }
        "query_library" => {
            library_dispatch::dispatch_library_query(handles, &input.session_id, args, all_ui_actions)
        }
        "get_work_detail" => {
            work_detail_dispatch::dispatch_work_detail(handles, args, policy.enabled_groups.online).await
        }
        "find_external_id_usage" => {
            let res = (|| {
                let sync = handles
                    .sync_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
                exec_find_external_id_usage(&sync, args)
            })();
            format_json_result(res, "已完成外部条目占用反查")
        }
        "list_taxonomy" => {
            let res = (|| {
                let sync = handles
                    .sync_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
                exec_list_taxonomy(&sync, args)
            })();
            match res {
                Ok(v) => {
                    let total = v.get("total").and_then(|x| x.as_u64()).unwrap_or(0);
                    (true, v.to_string(), format!("共 {total} 项"))
                }
                Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
            }
        }
        "run_library_diagnostics" => {
            let scope = args.get("scope").and_then(Value::as_str).unwrap_or("all");
            let res: crate::Result<Value> = (|| {
                let sync = handles
                    .sync_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
                if scope == "covers" {
                    let local = handles
                        .local_db
                        .lock()
                        .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                    let stats = compute_cover_baseline_stats(&sync, &local, &handles.studio_data_dir)?;
                    return Ok(json!({
                        "scope": "covers",
                        "baselineStats": stats,
                        "note": "以上为全库封面分布与 covers/native/ 真实磁盘字节统计；如需将程序自动落盘（external_native）的本地封面瘦身替换为远程链接，可调用 propose_work_mutations(mode=\"migrate_covers_to_remote\")。"
                    }));
                }
                if scope == "dates" {
                    let local = handles
                        .local_db
                        .lock()
                        .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                    return scan_nonstandard_release_dates(&sync, &local);
                }
                exec_run_library_diagnostics(&sync, args)
            })();
            format_json_result(res, "已完成全库诊断")
        }
        "query_app_knowledge" => {
            let val = exec_query_app_knowledge(args, input.current_settings.as_ref());
            (true, val.to_string(), "已查阅内置手册与设置注册表".into())
        }
        "inspect_import_file" => {
            let res = (|| -> crate::Result<Value> {
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                crate::agent::file_import::exec_inspect_import_file(&local, &input.session_id, args)
            })();
            format_json_result(res, "已完成文件本地解析与体检卡读取")
        }
        "prepare_import_dry_run" => {
            let res = (|| -> crate::Result<Value> {
                let sync = handles
                    .sync_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                crate::agent::file_import::exec_prepare_import_dry_run(
                    &sync,
                    &local,
                    &input.session_id,
                    args,
                )
            })();
            format_json_result(res, "已完成本地全量去重比对预演")
        }
        "search_remote_catalog" => {
            dispatch_remote_catalog(
                handles,
                &input.session_id,
                policy.enabled_groups.read,
                anti_spoiler_active,
                catalog_target,
                args,
                prefetched,
            )
            .await
        }
        "get_discovery_feed" => {
            dispatch_discovery_feed(&handles.studio_data_dir, args, prefetched).await
        }
        "web_search" => {
            web_dispatch::dispatch_web_search(
                &profile.base_url, api_key, enable_deepseek_web_tools, args, all_web_sources,
            ).await
        }
        "fetch_webpage" => {
            web_dispatch::dispatch_webpage_fetch(
                &profile.base_url, api_key, enable_deepseek_web_tools, args, all_web_sources,
            ).await
        }
        "$web_search" => web_dispatch::dispatch_native_web_search(args),
        "navigate_ui" => ui_dispatch::dispatch_ui_action(
            exec_navigate_ui(args), all_ui_actions, send_ev,
        ),
        "apply_library_filter" => ui_dispatch::dispatch_ui_action(
            exec_apply_library_filter(args), all_ui_actions, send_ev,
        ),
        "focus_canvas" => ui_dispatch::dispatch_ui_action(
            exec_focus_canvas(args), all_ui_actions, send_ev,
        ),
        "list_assistant_configs" => assistant_config_dispatch::list_assistant_configs(handles, args),
        "propose_persona_mutations" | "propose_memory_optimization" | "propose_command_mutations" => {
            assistant_config_dispatch::dispatch_assistant_config_proposal(
                handles, &input.session_id, tool_name, args, is_regenerate, created_proposal_ids, send_ev,
            )
        }
        "update_desktop_settings" => settings_dispatch::dispatch_settings_update(
            &handles.local_db,
            args,
            input.current_settings.as_ref(),
            is_regenerate,
            last_settings_undo,
            send_ev,
        ),
        "update_user_memory" => {
            memory_dispatch::dispatch_update(&handles.local_db, args, is_regenerate, all_memory_events, send_ev)
        }
        "propose_work_mutations" => {
            work_proposal_dispatch::dispatch_work_proposal(
                handles, input, policy, used_external_data, is_regenerate, args, created_proposal_ids, send_ev,
            )
            .await
        }
        "propose_series_mutations"
        | "propose_tag_mutations"
        | "propose_character_mutations"
        | "propose_merge_duplicates" => {
            library_proposal_dispatch::dispatch_library_proposal(
                handles, &input.session_id, tool_name, args, created_proposal_ids, send_ev,
            )
        }
        "cancel_proposal" => {
            let res = (|| {
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                let pid = args.get("proposal_id").and_then(Value::as_str).unwrap_or("");
                let reason = args.get("reason").and_then(Value::as_str);
                cancel_pending_proposal(&local, &input.session_id, pid, reason)
            })();
            match res {
                Ok(v) => (true, v.to_string(), "已撤回待确认提案".into()),
                Err(e) => {
                    let msg = e.to_string();
                    (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
                }
            }
        }
        other => (
            false,
            tool_error_json("UNKNOWN_TOOL", format!("未知或未授权的工具 `{other}`")),
            "未知工具".into(),
        ),
    }
}

fn format_json_result(res: crate::Result<Value>, ok_summary: &str) -> (bool, String, String) {
    match res {
        Ok(v) => (true, v.to_string(), ok_summary.to_string()),
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}

fn build_usage(
    prompt: u64,
    completion: u64,
    cached: u64,
    reported_steps: u32,
    estimated_steps: u32,
    request_count: u32,
    compaction_tokens: u64,
) -> Option<TokenUsage> {
    if prompt == 0 && completion == 0 {
        return None;
    }
    let usage_source = match (reported_steps > 0, estimated_steps > 0) {
        (true, false) => "reported",
        (false, true) => "estimated",
        (true, true) => "mixed",
        (false, false) => "missing",
    };
    Some(TokenUsage {
        prompt_tokens: prompt,
        completion_tokens: completion,
        total_tokens: prompt + completion,
        cached_tokens: cached,
        estimated: estimated_steps > 0,
        usage_source: Some(usage_source.to_string()),
        request_count: (request_count > 0).then_some(request_count),
        compaction_tokens: (compaction_tokens > 0).then_some(compaction_tokens),
    })
}

#[allow(clippy::too_many_arguments)]
fn persist_or_append_assistant_message(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    regenerate_message_id: Option<&str>,
    content: String,
    reasoning_content: String,
    tool_traces: Vec<ToolTraceItem>,
    ui_actions: Vec<UiActionCommand>,
    settings_undo: Option<SettingsUndoRecord>,
    memory_events: Vec<MemoryChangeEvent>,
    proposal_ids: Vec<String>,
    diagnostic_error: Option<DiagnosticError>,
    token_usage: Option<TokenUsage>,
    stopped: bool,
    web_sources: Vec<WebSourceCitation>,
) -> Option<AgentMessage> {
    let reasoning_opt = if reasoning_content.trim().is_empty() {
        None
    } else {
        Some(reasoning_content)
    };
    let primary_proposal_id = proposal_ids.first().cloned();
    let now = Utc::now().to_rfc3339();

    if let Some(regen_id) = regenerate_message_id {
        let ver = MessageVersion {
            content,
            reasoning_content: reasoning_opt,
            tool_traces,
            ui_actions,
            settings_undo,
            memory_events,
            proposal_id: primary_proposal_id,
            proposal_ids,
            diagnostic_error,
            token_usage,
            stopped,
            web_sources,
            created_at: now,
        };
        if let Ok(local) = handles.local_db.lock() {
            if let Ok(updated) = append_assistant_version(&local, session_id, regen_id, ver) {
                return Some(updated);
            }
        }
        return None;
    }

    let msg = AgentMessage {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        role: "assistant".into(),
        content,
        reasoning_content: reasoning_opt,
        tool_calls: None,
        tool_call_id: None,
        tool_name: None,
        tool_traces,
        ui_actions,
        settings_undo,
        memory_events,
        proposal_id: primary_proposal_id,
        proposal_ids,
        diagnostic_error,
        token_usage,
        versions: vec![],
        active_version_idx: 0,
        runtime_context: None,
        stopped,
        web_sources,
        attached_file: None,
        created_at: now,
    };
    if let Ok(local) = handles.local_db.lock() {
        if let Err(err) = insert_message(&local, &msg) {
            eprintln!("[animeow-agent] 写入助手消息失败 ({}): {err}", msg.session_id);
        }
    }
    Some(msg)
}

fn contains_raw_tool_markup(text: &str) -> bool {
    text.contains("DSML｜")
        || text.contains("DSML|")
        || text.contains("<|tool_call")
        || text.contains("<｜tool▁call")
        || text.contains("<function_calls>")
        || text.contains("<invoke name=")
}

fn strip_raw_tool_markup(text: &str) -> String {
    let mut out = String::new();
    for line in text.lines() {
        let t = line.trim();
        if t.contains("DSML")
            || t.starts_with("<|tool_call")
            || t.starts_with("<｜tool")
            || t.starts_with("<function_calls")
            || t.starts_with("</function_calls")
            || t.starts_with("<invoke ")
            || t.starts_with("</invoke")
            || t.starts_with("<parameter ")
            || t.starts_with("</parameter")
        {
            continue;
        }
        if !out.is_empty() {
            out.push('\n');
        }
        out.push_str(line);
    }
    let cleaned = out.trim().to_string();
    if cleaned.is_empty() {
        "已完成信息检索，但在整理最终答复时模型输出格式异常，请点下方「重新生成」再试一次。".into()
    } else {
        cleaned
    }
}

#[derive(Debug, PartialEq, Eq)]
enum CallSignatureEffect {
    Record,
    Skip,
    Clear,
}

fn call_signature_effect(group: &str, tool_name: &str, payload: &str) -> CallSignatureEffect {
    if matches!(group, "write" | "settings")
        || matches!(tool_name, "update_user_memory" | "cancel_proposal")
    {
        return CallSignatureEffect::Clear;
    }
    if tool_name == "search_remote_catalog"
        && serde_json::from_str::<Value>(payload).is_ok_and(|value| {
            (value["mode"] == "verify_job_step"
                && value["processedThisStep"].as_u64().unwrap_or_default() > 0
                && value["summary"]["remaining"].as_u64().unwrap_or_default() > 0)
                || (value["mode"] == "relations_gap_scan"
                    && value["scannedThisStep"].as_u64().unwrap_or_default() > 0
                    && (value["hasMore"].as_bool().unwrap_or(false)
                        || value["hasRetryableFailed"].as_bool().unwrap_or(false)))
        })
    {
        return CallSignatureEffect::Skip;
    }
    CallSignatureEffect::Record
}

#[cfg(test)]
mod call_signature_tests {
    use super::*;

    #[test]
    fn sanitize_generated_session_title_cleans_prefixes_quotes_and_length() {
        assert_eq!(
            sanitize_generated_session_title("标题：「十月新番追番排期」\n多余说明"),
            Some("十月新番追番排期".into())
        );
        assert_eq!(
            sanitize_generated_session_title("  \"高分悬疑动画推荐。\"  "),
            Some("高分悬疑动画推荐".into())
        );
        assert_eq!(sanitize_generated_session_title("   "), None);
        assert_eq!(sanitize_generated_session_title("啊"), None);
        let long = "这是一个非常非常长超过二十二个字的自动总结对话标题样本";
        assert_eq!(
            sanitize_generated_session_title(long).unwrap().chars().count(),
            22
        );
    }

    #[test]
    fn records_stalled_and_finished_batches_but_allows_progressing_batches() {
        for (processed, remaining, expected) in [
            (50, 70, CallSignatureEffect::Skip),
            (50, 0, CallSignatureEffect::Record),
            (0, 70, CallSignatureEffect::Record),
        ] {
            let payload = json!({
                "mode": "verify_job_step",
                "processedThisStep": processed,
                "summary": {"remaining": remaining},
            });
            assert_eq!(call_signature_effect("online", "search_remote_catalog", &payload.to_string()), expected);
        }
    }

    #[test]
    fn records_regular_reads_and_clears_after_writes() {
        assert_eq!(call_signature_effect("online", "search_remote_catalog", "{}"), CallSignatureEffect::Record);
        assert_eq!(call_signature_effect("write", "propose_work_mutations", "{}"), CallSignatureEffect::Clear);
        let rel_more = json!({
            "mode": "relations_gap_scan",
            "scannedThisStep": 50,
            "hasMore": true,
        });
        assert_eq!(
            call_signature_effect("online", "search_remote_catalog", &rel_more.to_string()),
            CallSignatureEffect::Skip
        );
        let rel_retry = json!({
            "mode": "relations_gap_scan",
            "scannedThisStep": 50,
            "hasMore": false,
            "hasRetryableFailed": true,
        });
        assert_eq!(
            call_signature_effect("online", "search_remote_catalog", &rel_retry.to_string()),
            CallSignatureEffect::Skip
        );
    }

    #[test]
    fn classifies_network_errors_and_tracks_compaction_cooldown() {
        assert_eq!(
            classify_error_code("外部资料源连接失败：error sending request"),
            "NETWORK_ERROR"
        );
        assert_eq!(classify_error_code("HTTP 503：资料服务繁忙"), "NETWORK_ERROR");
        assert_eq!(classify_error_code("HTTP 429：查询较频繁"), "RATE_LIMITED");

        let sid = "test-compaction-cooldown-sess";
        clear_compaction_cooldown(sid);
        assert!(!is_compaction_in_cooldown(sid, 2));
        record_compaction_cooldown(sid, 2);
        assert!(is_compaction_in_cooldown(sid, 2));
        assert!(is_compaction_in_cooldown(sid, 5));
        assert!(!is_compaction_in_cooldown(sid, 6));
        clear_compaction_cooldown(sid);
    }
}
