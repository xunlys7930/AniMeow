use super::AgentRuntimeHandles;
use crate::agent::context_budget::{build_compacted_history_archive, build_compaction_transcript};
use crate::agent::llm_client::stream_chat_completion;
use crate::agent::prompt::estimate_tokens;
use crate::agent::providers::WebSearchMode;
use crate::agent::storage::{
    archive_compacted_history_artifact, get_profile, get_session, load_profile_api_key,
    load_session_messages, save_session_compaction, summarize_active_session_handles,
    session_contains_message, touch_session_usage,
};
use crate::agent::types::{AgentMessage, DiagnosticError};
use serde_json::json;
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};
use std::time::Instant;
use tokio_util::sync::CancellationToken;

const COMPACTION_COOLDOWN_SECS: u64 = 600;

static COMPACTION_COOLDOWN: LazyLock<Mutex<HashMap<String, (Instant, usize)>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

pub(super) fn is_compaction_in_cooldown(session_id: &str, current_user_turns: usize) -> bool {
    let Ok(mut map) = COMPACTION_COOLDOWN.lock() else {
        return false;
    };
    let Some(&(failed_at, failed_turns)) = map.get(session_id) else {
        return false;
    };
    if failed_at.elapsed().as_secs() >= COMPACTION_COOLDOWN_SECS
        || current_user_turns >= failed_turns.saturating_add(4)
    {
        map.remove(session_id);
        return false;
    }
    true
}

pub(super) fn record_compaction_cooldown(session_id: &str, current_user_turns: usize) {
    if let Ok(mut map) = COMPACTION_COOLDOWN.lock() {
        if map.len() > 256 {
            map.retain(|_, (ts, _)| ts.elapsed().as_secs() < COMPACTION_COOLDOWN_SECS);
        }
        map.insert(session_id.to_string(), (Instant::now(), current_user_turns));
    }
}

pub(super) fn clear_compaction_cooldown(session_id: &str) {
    if let Ok(mut map) = COMPACTION_COOLDOWN.lock() {
        map.remove(session_id);
    }
}

/// 将被压缩归档的对话原文落盘为可分段回读的 artifact，并把活跃句柄区一并写入滚动摘要。
pub fn finalize_compaction_summary(
    local: &rusqlite::Connection,
    session_id: &str,
    to_compact: &[AgentMessage],
    llm_summary: &str,
    cutoff_id: &str,
) -> crate::Result<String> {
    let tx = local.unchecked_transaction()?;
    let mut summary = llm_summary.trim().to_string();
    let archive = build_compacted_history_archive(to_compact);
    if !archive.content.trim().is_empty() {
        archive_compacted_history_artifact(
            &tx,
            session_id,
            &archive.content,
            &archive.summary_note,
        )?;
    }
    if let Some(handles_block) = summarize_active_session_handles(&tx, session_id)? {
        if !summary.contains("【本地活跃任务与句柄") {
            summary.push_str("\n\n");
            summary.push_str(&handles_block);
        }
    }
    save_session_compaction(&tx, session_id, &summary, cutoff_id)?;
    tx.commit()?;
    Ok(summary)
}

/// 长对话自动/手动滚动摘要压缩
pub async fn compact_session_context(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    profile_id: Option<&str>,
    keep_recent_turns: usize,
) -> std::result::Result<Option<(String, String, usize)>, DiagnosticError> {
    Ok(
        compact_session_context_with_usage(
            handles,
            session_id,
            profile_id,
            keep_recent_turns.max(2),
        )
        .await?
        .map(|(s, c, n, _)| (s, c, n)),
    )
}

pub(super) async fn compact_session_context_with_usage(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    profile_id: Option<&str>,
    keep_recent_turns: usize,
) -> std::result::Result<Option<(String, String, usize, u64)>, DiagnosticError> {
    let (profile, api_key, prev_summary, prev_cutoff, to_compact, cutoff_id) = {
        let local = handles.local_db.lock().map_err(|_| DiagnosticError {
            code: "LOCK_ERROR".into(),
            title: "本地锁异常".into(),
            explanation: "压缩上下文时读取本地数据库失败".into(),
            suggestion: "请稍后重试".into(),
            quick_fix: None,
            suggested_base_url: None,
            technical_detail: "local_db lock failed".into(),
        })?;
        let profile = get_profile(&local, &handles.studio_data_dir, profile_id)
            .ok()
            .flatten()
            .ok_or_else(|| DiagnosticError {
                code: "NO_PROFILE".into(),
                title: "尚未配置模型".into(),
                explanation: "整理压缩上文需要调用你配置的模型".into(),
                suggestion: "请先完成模型接入配置".into(),
                quick_fix: Some("open_config".into()),
                suggested_base_url: None,
                technical_detail: "no profile".into(),
            })?;
        let api_key = load_profile_api_key(&handles.studio_data_dir, &profile.id)
            .ok()
            .flatten();
        let sess = get_session(&local, session_id).ok().flatten();
        let prev_summary = sess.as_ref().and_then(|s| s.rolling_summary.clone());
        let prev_cutoff = sess.as_ref().and_then(|s| s.compacted_up_to_msg_id.clone());
        let history = load_session_messages(&local, session_id).unwrap_or_default();

        let start_idx = prev_cutoff
            .as_deref()
            .and_then(|cid| history.iter().position(|m| m.id == cid).map(|i| i + 1))
            .unwrap_or(0);
        let uncompacted = &history[start_idx..];
        let user_indices: Vec<usize> = uncompacted
            .iter()
            .enumerate()
            .filter(|(_, m)| m.role == "user")
            .map(|(i, _)| i)
            .collect();

        let keep = keep_recent_turns.max(1);
        if user_indices.len() <= keep {
            return Ok(None);
        }
        let split_at = user_indices[user_indices.len() - keep];
        if split_at == 0 {
            return Ok(None);
        }
        let older_slice: Vec<AgentMessage> = uncompacted[..split_at].to_vec();
        let cutoff_id = older_slice.last().map(|m| m.id.clone()).unwrap_or_default();
        (profile, api_key, prev_summary, prev_cutoff, older_slice, cutoff_id)
    };

    if cutoff_id.is_empty() || to_compact.is_empty() {
        return Ok(None);
    }

    let transcript = build_compaction_transcript(&to_compact);

    let mut prompt = String::from(
        "请直接输出一份高信息密度、结构化的简体中文「滚动上下文摘要」（不超过 900 字，不要展开冗长推理），供后续长对话无缝衔接：\n\
         必须保留：1) 讨论过的具体作品名/ID/外部ID/评分/集数进度与防剧透边界；2) 用户的明确偏好、筛选规则与已达成的整理决定；3) 尚未完成的待办清单及进度。\n\
         严禁保留可能随后续操作过时的静态库况总数（如总作品数/标签数）、过时的「零提案/未改动」断言，或臆测的系统状态枚举限制（如「无某状态」），这些信息一律以程序实时查询与活跃句柄为准。不要废话。\n",
    );
    if let Some(prev) = prev_summary.as_deref().filter(|s| !s.trim().is_empty()) {
        prompt.push_str("\n【已有前序摘要（请合并更新，不要丢失关键信息）】\n");
        prompt.push_str(prev);
        prompt.push('\n');
    }
    prompt.push_str("\n【新增待归档对话】\n");
    prompt.push_str(&transcript);

    let req_msgs = vec![json!({ "role": "user", "content": prompt })];
    let cancel = CancellationToken::new();
    let out = stream_chat_completion(
        &profile.base_url,
        api_key.as_deref(),
        &profile.model,
        0.2,
        &req_msgs,
        None,
        None,
        WebSearchMode::None,
        &cancel,
        |_| {},
        |_| {},
    )
    .await?;

    let summary = out.content.trim();
    if summary.is_empty() {
        return Ok(None);
    }

    let local = handles
        .local_db
        .lock()
        .map_err(|_| compaction_save_error("local_db lock failed".into()))?;
    let current_session =
        get_session(&local, session_id).map_err(|err| compaction_save_error(err.to_string()))?;
    let summary_unchanged = current_session.is_some_and(|session| {
        session.rolling_summary == prev_summary && session.compacted_up_to_msg_id == prev_cutoff
    });
    let cutoff_exists = session_contains_message(&local, session_id, &cutoff_id)
        .map_err(|err| compaction_save_error(err.to_string()))?;
    if !summary_unchanged || !cutoff_exists {
        return Err(DiagnosticError {
            code: "COMPACTION_CONTEXT_CHANGED".into(),
            title: "对话已变化，请重新整理".into(),
            explanation: "模型整理期间，对话记录或摘要发生了变化".into(),
            suggestion: "请在当前对话重新发起整理".into(),
            quick_fix: None,
            suggested_base_url: None,
            technical_detail: "session summary or cutoff message changed during compaction".into(),
        });
    }
    let saved = finalize_compaction_summary(&local, session_id, &to_compact, summary, &cutoff_id);
    if let Some(ref u) = out.usage {
        if let Err(err) = touch_session_usage(
            &local,
            session_id,
            None,
            u.prompt_tokens,
            u.completion_tokens,
        ) {
            eprintln!("[animeow-agent] 记录压缩用量失败（session={session_id}）: {err}");
        }
    }
    let summary = saved.map_err(|err| compaction_save_error(err.to_string()))?;

    let used_tokens = out
        .usage
        .as_ref()
        .map(|u| u.total_tokens)
        .unwrap_or_else(|| estimate_tokens(&prompt) + estimate_tokens(&summary));
    Ok(Some((summary, cutoff_id, to_compact.len(), used_tokens)))
}

fn compaction_save_error(technical_detail: String) -> DiagnosticError {
    DiagnosticError {
        code: "COMPACTION_SAVE_FAILED".into(),
        title: "对话摘要保存失败".into(),
        explanation: "保存对话原文或摘要时遇到问题".into(),
        suggestion: "请稍后重试".into(),
        quick_fix: None,
        suggested_base_url: None,
        technical_detail,
    }
}
