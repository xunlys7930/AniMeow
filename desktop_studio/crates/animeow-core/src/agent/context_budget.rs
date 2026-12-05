use crate::agent::storage::{save_tool_artifact, update_message_content};
use crate::agent::types::AgentMessage;
use rusqlite::Connection;
use serde_json::{json, Value};

/// 旧轮次只读工具输出超过该字符数且整段上下文超阈时，做确定性归档折叠，
/// 将原文转存为 `art_...` 句柄，历史中只保留紧凑元信息 + 头部预览。
pub const HISTORICAL_TOOL_PRUNE_THRESHOLD_CHARS: usize = 2_800;
/// 当历史中存在大批 `search_remote_catalog` 只读结果（常见 1,200~2,800 字符）且上下文超阈时，
/// 降低折叠阈值至 1,200 字符，避免上百条在线检索结果撑爆上下文并触发无谓压缩。
pub const HISTORICAL_BATCH_SEARCH_PRUNE_THRESHOLD_CHARS: usize = 1_200;
const HISTORICAL_BATCH_SEARCH_MIN_COUNT: usize = 4;
const HISTORICAL_USER_INPUT_HIGHLIGHT_CHARS: usize = 1_200;
const HISTORICAL_TOOL_PREVIEW_CHARS: usize = 360;
const TRANSCRIPT_MAX_CHARS: usize = 12_000;

/// 触发收尾步的具体原因，用于在单条 `role="user"` 消息中精准合并说明，避免连续推送两条 `role="user"`。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WrapUpReason {
    ConsecutiveErrors,
    TokenBudget,
    MaxSteps,
    TurnTimeout,
}

pub fn build_wrap_up_prompt(reason: WrapUpReason) -> &'static str {
    match reason {
        WrapUpReason::ConsecutiveErrors => {
            "[系统收尾提示] 连续多次工具调用未成功，请停止继续调用工具。请直接向用户说明当前遇到的问题、实际完成的查询范围及未核验项；分别列出已生成的提案和未提交的修改，不要在正文输出工具调用标签。"
        }
        WrapUpReason::TokenBudget => {
            "[系统收尾提示] 本轮已达到未缓存输入与输出 Token 预算上限，请停止继续调用工具。保留已取得的结果，清楚说明实际完成的查询范围、尚未核验或未提交的事项，并分别列出已生成的提案；不要把历史回执说成当前状态，也不要在正文输出工具调用标签。"
        }
        WrapUpReason::MaxSteps => {
            "[系统收尾提示] 本轮工具调用步数已用尽。请直接回答，说明实际完成的查询范围及未核验项。分别列出已生成的提案和未提交的修改，不把历史回执说成当前状态，不在正文输出工具调用标签。"
        }
        WrapUpReason::TurnTimeout => {
            "[系统收尾提示] 本轮已接近总耗时上限，请立即停止继续调用工具。请直接向用户清晰汇报本轮已完成范围、已生成的提案以及尚未核验或待继续的条目，不要在正文输出工具调用标签。"
        }
    }
}

pub fn build_soft_budget_reminder(used_tokens: u64, max_turn_tokens: u64) -> String {
    let pct = if max_turn_tokens > 0 {
        ((used_tokens.saturating_mul(100)) / max_turn_tokens).min(99)
    } else {
        80
    };
    format!(
        "[系统预算提醒] 本轮 Token 预算已使用约 {pct}%（{used_tokens}/{max_turn_tokens}）。请优先把目前已经核对完成的修改直接提交为提案，不要再继续大批量展开新检索；其余未处理条目可明确列出范围并留到下一轮继续。"
    )
}

pub fn build_soft_step_reminder(completed_steps: u32, max_steps: u32) -> String {
    let remaining_tool_steps = max_steps.saturating_sub(completed_steps).saturating_sub(1);
    format!(
        "[系统步数提醒] 本轮已完成 {completed_steps}/{max_steps} 步，仅剩最后 {remaining_tool_steps} 个工具步（最后 1 步将自动关闭工具用于总结）。请立刻优先调用 `propose_*` 工具把目前已核对完成的条目打包提交为待确认提案，切勿把结果只写在回复正文里；尚未查完的剩余范围可说明并留待下一轮继续。"
    )
}

/// 根据当前上下文体量与用户轮次决定自动压缩时应保留的最近轮数。
///
/// 解决「仅 2~4 轮对话但单轮穿插几十次工具调用、上下文飙至 200K 却因 `user_indices.len() <= keep` 永远跳过压缩」的死锁：
/// - `user_turn_count <= 1` 时没有已完成的旧轮次可压缩，返回 `None`；
/// - 正常超阈且旧轮次足够时尊重 `configured_keep.clamp(4, 16)`；
/// - 当 `estimated_ctx_tokens >= auto_compact_tokens * 3` 时，才允许极端降级至保留 1 轮（仅原文保留当前最新一轮）；
/// - 当 `estimated_ctx_tokens >= auto_compact_tokens` 但轮数少于 `configured_keep` 时，优先保留最近 `min(2, user_turn_count - 1)` 轮，避免 2~3 轮大任务轻易把上一轮上下文一起清空。
pub fn resolve_compaction_keep_turns(
    user_turn_count: usize,
    configured_keep: usize,
    estimated_ctx_tokens: u64,
    auto_compact_tokens: u64,
) -> Option<usize> {
    if user_turn_count <= 1 {
        return None;
    }
    let threshold = auto_compact_tokens.max(1);
    if estimated_ctx_tokens < threshold {
        return None;
    }
    let base_keep = configured_keep.clamp(4, 16);
    if user_turn_count > base_keep {
        return Some(base_keep);
    }
    if estimated_ctx_tokens >= threshold.saturating_mul(3) {
        Some(1)
    } else {
        Some((user_turn_count - 1).min(2).max(1))
    }
}

fn compact_tool_handle_note(msg: &AgentMessage) -> Option<String> {
    if msg.role != "tool" {
        return None;
    }
    let tool_name = msg.tool_name.as_deref().unwrap_or("tool");
    let parsed = serde_json::from_str::<Value>(&msg.content).ok()?;
    let mut parts = Vec::new();
    for key in ["resultId", "verifyId", "verifyJobId", "proposalId", "artifactId"] {
        if let Some(val) = parsed.get(key).and_then(Value::as_str).filter(|s| !s.is_empty()) {
            parts.push(format!("{key}={val}"));
        }
    }
    if let Some(total) = parsed.get("total").and_then(Value::as_u64) {
        parts.push(format!("total={total}"));
    }
    if parts.is_empty() {
        return None;
    }
    Some(format!("[工具 {tool_name} 关键句柄: {}]", parts.join(", ")))
}

/// 构造交给滚动摘要模型的精炼素材，提高对长结论列表的保留度，并附带旧工具关键句柄避免失忆。
pub fn build_compaction_transcript(to_compact: &[AgentMessage]) -> String {
    let mut transcript = String::new();
    for m in to_compact {
        if transcript.chars().count() >= TRANSCRIPT_MAX_CHARS {
            transcript.push_str("\n[较早记录因过长已按上限截断]\n");
            break;
        }
        match m.role.as_str() {
            "user" => {
                transcript.push_str("用户：");
                transcript.push_str(&m.content.chars().take(1_000).collect::<String>());
                transcript.push('\n');
            }
            "assistant" => {
                let text = m.content.trim();
                if !text.is_empty() {
                    transcript.push_str("助手：");
                    transcript.push_str(&text.chars().take(2_200).collect::<String>());
                    transcript.push('\n');
                }
            }
            "tool" => {
                if let Some(note) = compact_tool_handle_note(m) {
                    transcript.push_str(&note);
                    transcript.push('\n');
                }
            }
            _ => {}
        }
    }
    transcript
}

#[derive(Debug, Clone)]
pub struct CompactedHistoryArchive {
    pub content: String,
    pub summary_note: String,
    pub turn_count: usize,
    pub long_user_inputs: Vec<(usize, usize, usize)>,
}

/// 将被滚动压缩归档的历史消息整理为可分段回读的完整原文：
/// - 完整保留每一轮的用户原始输入与助手完整回复（不截断长清单/表格）；
/// - 剥离大段冗余工具 JSON，仅保留工具调用名称摘要与关键句柄引用；
/// - 记录超长用户输入（>= 1,200 字符）在归档文本中的字符偏移，便于模型精准分段回读。
pub fn build_compacted_history_archive(to_compact: &[AgentMessage]) -> CompactedHistoryArchive {
    let mut body = String::new();
    let mut turn_idx = 0usize;
    let mut long_user_inputs = Vec::<(usize, usize, usize)>::new();

    for m in to_compact {
        match m.role.as_str() {
            "user" => {
                turn_idx += 1;
                body.push_str(&format!("\n--- [第 {turn_idx} 轮 · 用户原始输入] ---\n"));
                let char_offset = body.chars().count();
                let char_len = m.content.chars().count();
                if char_len >= HISTORICAL_USER_INPUT_HIGHLIGHT_CHARS {
                    long_user_inputs.push((turn_idx, char_offset, char_len));
                }
                body.push_str(&m.content);
                if !m.content.ends_with('\n') {
                    body.push('\n');
                }
            }
            "assistant" => {
                let text = m.content.trim();
                let tool_names: Vec<&str> = m
                    .tool_calls
                    .as_ref()
                    .map(|calls| calls.iter().map(|c| c.name.as_str()).collect())
                    .unwrap_or_default();
                if text.is_empty() && tool_names.is_empty() {
                    continue;
                }
                let display_turn = turn_idx.max(1);
                body.push_str(&format!("\n--- [第 {display_turn} 轮 · 助手完整回复] ---\n"));
                if !text.is_empty() {
                    body.push_str(text);
                    body.push('\n');
                }
                if !tool_names.is_empty() {
                    body.push_str(&format!("[调用工具: {}]\n", tool_names.join(", ")));
                }
            }
            "tool" => {
                if let Some(note) = compact_tool_handle_note(m) {
                    body.push_str(&note);
                    body.push('\n');
                }
            }
            _ => {}
        }
    }

    let content = body.trim_start_matches('\n').to_string();
    let leading_trimmed = body.chars().count().saturating_sub(content.chars().count());
    let adjusted_long_inputs: Vec<(usize, usize, usize)> = long_user_inputs
        .into_iter()
        .map(|(t, off, len)| (t, off.saturating_sub(leading_trimmed), len))
        .collect();

    let total_chars = content.chars().count();
    let turn_label = if turn_idx > 0 {
        format!("共 {turn_idx} 轮对话原文（{total_chars} 字符）")
    } else {
        format!("共 {} 条历史记录（{total_chars} 字符）", to_compact.len())
    };
    let summary_note = if adjusted_long_inputs.is_empty() {
        turn_label
    } else {
        let highlights: Vec<String> = adjusted_long_inputs
            .iter()
            .take(3)
            .map(|(t, off, len)| format!("第{t}轮超长输入 {len} 字符 @ offset={off}"))
            .collect();
        format!("{turn_label}；含 {}", highlights.join("、"))
    };

    CompactedHistoryArchive {
        content,
        summary_note,
        turn_count: turn_idx,
        long_user_inputs: adjusted_long_inputs,
    }
}

fn is_prunable_readonly_tool(tool_name: Option<&str>) -> bool {
    matches!(
        tool_name,
        Some(
            "query_library"
                | "read_library_page"
                | "get_discovery_feed"
                | "list_taxonomy"
                | "get_work_detail"
                | "search_remote_catalog"
                | "query_app_knowledge"
                | "run_library_diagnostics"
                | "get_proposal_status"
                | "web_search"
                | "fetch_webpage"
        )
    )
}

fn build_pruned_tool_placeholder(
    tool_name: &str,
    raw_content: &str,
    artifact_id: Option<&str>,
) -> String {
    let raw_chars = raw_content.chars().count();
    let mut meta = serde_json::Map::new();
    meta.insert("prunedHistoricalToolOutput".into(), json!(true));
    meta.insert("tool".into(), json!(tool_name));
    meta.insert("originalChars".into(), json!(raw_chars));

    if let Ok(parsed) = serde_json::from_str::<Value>(raw_content) {
        for key in [
            "mode",
            "source",
            "kind",
            "feed",
            "entity",
            "keyword",
            "query",
            "workId",
            "resultId",
            "verifyId",
            "verifyJobId",
            "proposalId",
            "subjectId",
            "page",
            "offset",
            "shown",
            "total",
            "count",
            "matchStatus",
            "hasMore",
            "nextOffset",
        ] {
            if let Some(v) = parsed.get(key) {
                if !v.is_null() {
                    meta.insert(key.into(), v.clone());
                }
            }
        }
        if tool_name == "search_remote_catalog" {
            let mut compact_hits = Vec::new();
            let push_hit = |list: &mut Vec<Value>, item: &Value| {
                if list.len() >= 12 {
                    return;
                }
                let ext_id = item
                    .get("externalId")
                    .and_then(Value::as_str)
                    .or_else(|| item.get("subjectId").and_then(Value::as_i64).map(|_| ""))
                    .unwrap_or("");
                let title = item.get("title").and_then(Value::as_str).unwrap_or("");
                if title.is_empty() && ext_id.is_empty() {
                    return;
                }
                let mut entry = serde_json::Map::new();
                if let Some(id_str) = item.get("externalId").and_then(Value::as_str) {
                    entry.insert("externalId".into(), json!(id_str));
                } else if let Some(sid) = item.get("subjectId").and_then(Value::as_i64) {
                    entry.insert("subjectId".into(), json!(sid));
                }
                if !title.is_empty() {
                    entry.insert("title".into(), json!(title));
                }
                if let Some(rd) = item.get("releaseDate").and_then(Value::as_str).filter(|s| !s.is_empty()) {
                    entry.insert("releaseDate".into(), json!(rd));
                }
                list.push(Value::Object(entry));
            };
            if let Some(results) = parsed.get("results").and_then(Value::as_array) {
                for r in results {
                    if let Some(best) = r.get("bestMatch").filter(|v| v.is_object()) {
                        push_hit(&mut compact_hits, best);
                    } else if let Some(cands) = r.get("candidates").and_then(Value::as_array) {
                        if let Some(first) = cands.first() {
                            push_hit(&mut compact_hits, first);
                        }
                    } else {
                        push_hit(&mut compact_hits, r);
                    }
                }
            } else if let Some(cands) = parsed.get("candidates").and_then(Value::as_array) {
                for c in cands {
                    push_hit(&mut compact_hits, c);
                }
            }
            if !compact_hits.is_empty() {
                meta.insert("compactHits".into(), Value::Array(compact_hits));
            }
        }
    }

    let head: String = raw_content.chars().take(HISTORICAL_TOOL_PREVIEW_CHARS).collect();
    meta.insert("preview".into(), json!(head));
    if let Some(aid) = artifact_id {
        meta.insert("artifactId".into(), json!(aid));
        meta.insert(
            "note".into(),
            json!(format!(
                "旧轮次大型只读结果已自动归档以节省上下文，原文共 {raw_chars} 字符。如需回查请调用 read_tool_artifact(artifact_id=\"{aid}\")。"
            )),
        );
    } else {
        meta.insert(
            "note".into(),
            json!(format!(
                "旧轮次大型只读结果已自动折叠以节省上下文（原文共 {raw_chars} 字符）。"
            )),
        );
    }
    Value::Object(meta).to_string()
}

#[derive(Debug, Clone, Default)]
pub struct ToolPruneReport {
    pub pruned_count: usize,
    pub saved_chars: usize,
    pub persisted_count: usize,
}

/// 当上下文在滚动摘要后仍超过阈值（例如重生成跳过了摘要，或摘要失败/未压缩到当前轮）时，
/// 对「早于最新一轮 `user` 消息」的旧轮次大体积只读 `tool` 消息做确定性归档折叠。
///
/// - `persist_to_db = true`（正常对话轮）：将原文溢写为 `agent_tool_artifacts` 并把折叠后文本落盘至
///   `agent_messages`，从而保证后续所有轮次加载历史时字节完全稳定、维持 Append-Only KV Cache；
/// - `persist_to_db = false`（重生成轮）：仅修改内存中的 `history` 切片副本，不破坏已落盘历史。
pub fn prune_oversized_historical_tool_messages(
    local_conn: Option<&Connection>,
    session_id: &str,
    history: &mut [AgentMessage],
    compacted_up_to: Option<&str>,
    persist_to_db: bool,
) -> ToolPruneReport {
    let mut report = ToolPruneReport::default();
    let start_idx = compacted_up_to
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .and_then(|cid| history.iter().position(|m| m.id == cid).map(|i| i + 1))
        .unwrap_or(0);

    let Some(last_user_rel) = history[start_idx..]
        .iter()
        .enumerate()
        .rev()
        .find(|(_, m)| m.role == "user")
        .map(|(i, _)| i)
    else {
        return report;
    };

    let cutoff = start_idx + last_user_rel;
    if cutoff <= start_idx {
        return report;
    }

    let batch_search_count = history[start_idx..cutoff]
        .iter()
        .filter(|m| {
            m.role == "tool"
                && m.tool_name.as_deref() == Some("search_remote_catalog")
                && !m.content.contains("\"prunedHistoricalToolOutput\":true")
                && m.content.chars().count() >= HISTORICAL_BATCH_SEARCH_PRUNE_THRESHOLD_CHARS
        })
        .count();
    let enable_batch_search_prune = batch_search_count >= HISTORICAL_BATCH_SEARCH_MIN_COUNT;

    for msg in &mut history[start_idx..cutoff] {
        if msg.role != "tool" || !is_prunable_readonly_tool(msg.tool_name.as_deref()) {
            continue;
        }
        if msg.content.contains("\"prunedHistoricalToolOutput\":true") {
            continue;
        }
        let orig_chars = msg.content.chars().count();
        let is_batch_search = enable_batch_search_prune
            && msg.tool_name.as_deref() == Some("search_remote_catalog");
        if is_batch_search {
            if orig_chars < HISTORICAL_BATCH_SEARCH_PRUNE_THRESHOLD_CHARS {
                continue;
            }
        } else if orig_chars <= HISTORICAL_TOOL_PRUNE_THRESHOLD_CHARS {
            continue;
        }
        let tool_name = msg.tool_name.as_deref().unwrap_or("tool");
        let artifact_id = if persist_to_db {
            local_conn.and_then(|conn| {
                match save_tool_artifact(
                    conn,
                    session_id,
                    tool_name,
                    &msg.content,
                    HISTORICAL_TOOL_PREVIEW_CHARS,
                ) {
                    Ok((aid, _)) => Some(aid),
                    Err(err) => {
                        eprintln!(
                            "[animeow-agent] 归档旧轮次工具结果失败（msg={} tool={}）: {err}",
                            msg.id, tool_name
                        );
                        None
                    }
                }
            })
        } else {
            None
        };

        let compact_text = build_pruned_tool_placeholder(tool_name, &msg.content, artifact_id.as_deref());
        let new_chars = compact_text.chars().count();
        if new_chars >= orig_chars {
            continue;
        }

        if persist_to_db {
            if let Some(conn) = local_conn {
                match update_message_content(conn, &msg.id, &compact_text) {
                    Ok(()) => {
                        report.persisted_count += 1;
                    }
                    Err(err) => {
                        eprintln!(
                            "[animeow-agent] 持久化折叠历史工具消息失败（msg={}）: {err}",
                            msg.id
                        );
                    }
                }
            }
        }

        msg.content = compact_text;
        report.pruned_count += 1;
        report.saved_chars = report.saved_chars.saturating_add(orig_chars - new_chars);
    }

    report
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::schema::init_local_db;

    fn mk_msg(id: &str, role: &str, tool_name: Option<&str>, content: &str) -> AgentMessage {
        AgentMessage {
            id: id.into(),
            session_id: "sess-1".into(),
            role: role.into(),
            content: content.into(),
            reasoning_content: None,
            tool_calls: None,
            tool_call_id: (role == "tool").then(|| format!("call_{id}")),
            tool_name: tool_name.map(str::to_string),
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
            created_at: "2026-11-23T00:00:00Z".into(),
        }
    }

    #[test]
    fn resolve_compaction_keep_turns_unblocks_few_turns_high_token_runs() {
        // 仅 1 轮用户消息，没有已完成旧轮次
        assert_eq!(resolve_compaction_keep_turns(1, 8, 200_000, 32_000), None);
        // 未达阈值不触发
        assert_eq!(resolve_compaction_keep_turns(10, 8, 20_000, 32_000), None);
        // 正常多轮超阈尊重配置 8 轮
        assert_eq!(resolve_compaction_keep_turns(10, 8, 40_000, 32_000), Some(8));
        // 少轮次（3 轮）但 2x 超阈（165K vs 80K），收敛为保留 2 轮，不轻易一把清空上一轮
        assert_eq!(resolve_compaction_keep_turns(3, 8, 165_000, 80_000), Some(2));
        // 少轮次（3 轮）且极端超阈（>= 3x），才降至保留 1 轮打破死锁
        assert_eq!(resolve_compaction_keep_turns(3, 8, 240_000, 80_000), Some(1));
        assert_eq!(resolve_compaction_keep_turns(3, 8, 196_000, 32_000), Some(1));
        // 少轮次（4 轮）轻度超阈（1x~3x），降级为保留 2 轮
        assert_eq!(resolve_compaction_keep_turns(4, 8, 45_000, 32_000), Some(2));
        // 2 轮轻度超阈，保留最新 1 轮
        assert_eq!(resolve_compaction_keep_turns(2, 8, 40_000, 32_000), Some(1));
    }

    #[test]
    fn prune_historical_tool_messages_persists_and_preserves_latest_turn() {
        let dir = tempfile::tempdir().unwrap();
        let conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let sess = crate::agent::storage::create_session(&conn, Some("测试"), None, Some("curator")).unwrap();

        let big_payload = json!({
            "kind": "anime",
            "feed": "ranking",
            "page": 3,
            "total": 9134,
            "shown": 24,
            "items": vec!["x".repeat(250); 20]
        })
        .to_string();
        assert!(big_payload.chars().count() > HISTORICAL_TOOL_PRUNE_THRESHOLD_CHARS);

        let mut u1 = mk_msg("u1", "user", None, "查高分");
        u1.session_id = sess.id.clone();
        let mut t1 = mk_msg("t1", "tool", Some("get_discovery_feed"), &big_payload);
        t1.session_id = sess.id.clone();
        let mut a1 = mk_msg("a1", "assistant", None, "已查第 3 页");
        a1.session_id = sess.id.clone();
        let mut u2 = mk_msg("u2", "user", None, "继续");
        u2.session_id = sess.id.clone();
        let mut t2 = mk_msg("t2", "tool", Some("read_library_page"), &big_payload);
        t2.session_id = sess.id.clone();

        for m in [&u1, &t1, &a1, &u2, &t2] {
            crate::agent::storage::insert_message(&conn, m).unwrap();
        }
        let mut history = vec![u1, t1, a1, u2, t2];

        let report = prune_oversized_historical_tool_messages(
            Some(&conn),
            &sess.id,
            &mut history,
            None,
            true,
        );
        assert_eq!(report.pruned_count, 1);
        assert_eq!(report.persisted_count, 1);
        assert!(report.saved_chars > 2_000);

        // 旧轮次的 t1 已被归档折叠且保留关键元字段与 artifactId
        let t1_val: Value = serde_json::from_str(&history[1].content).unwrap();
        assert_eq!(t1_val["prunedHistoricalToolOutput"], true);
        assert_eq!(t1_val["page"], 3);
        let art_id = t1_val["artifactId"].as_str().unwrap();
        assert!(art_id.starts_with("art_"));

        // 原文仍可通过 read_tool_artifact 完整读回
        let read_back = crate::agent::storage::read_tool_artifact(&conn, art_id, 0, 1000).unwrap();
        assert!(read_back["content"].as_str().unwrap().contains("\"feed\":\"ranking\""));

        // 最新轮次（u2 之后）的 t2 不被触碰
        assert_eq!(history[4].content, big_payload);

        // 二次调用幂等，不重复改写（保住 KV Cache）
        let report2 = prune_oversized_historical_tool_messages(
            Some(&conn),
            &sess.id,
            &mut history,
            None,
            true,
        );
        assert_eq!(report2.pruned_count, 0);
    }

    #[test]
    fn wrap_up_prompts_are_distinct_and_non_empty() {
        let e = build_wrap_up_prompt(WrapUpReason::ConsecutiveErrors);
        let b = build_wrap_up_prompt(WrapUpReason::TokenBudget);
        let s = build_wrap_up_prompt(WrapUpReason::MaxSteps);
        let t = build_wrap_up_prompt(WrapUpReason::TurnTimeout);
        assert_ne!(e, b);
        assert_ne!(b, s);
        assert_ne!(s, t);
        assert_ne!(e, t);
        assert!(b.contains("预算"));
        assert!(e.contains("连续多次工具调用未成功"));
        assert!(s.contains("步数已用尽"));
        assert!(t.contains("总耗时上限"));
    }

    #[test]
    fn compaction_rolls_back_when_either_write_fails_and_can_retry() {
        let dir = tempfile::tempdir().unwrap();
        let conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let session = crate::agent::storage::create_session(&conn, None, None, Some("curator"))
            .unwrap();
        let history = [mk_msg("u1", "user", None, "需要可回读的原文")];
        crate::agent::storage::save_session_compaction(&conn, &session.id, "已有摘要", "u0")
            .unwrap();

        for operation in [
            "INSERT ON agent_tool_artifacts",
            "UPDATE OF compacted_up_to_msg_id ON agent_sessions",
        ] {
            conn.execute_batch(&format!(
                "CREATE TEMP TRIGGER fail_compaction BEFORE {operation}
                 BEGIN SELECT RAISE(ABORT, 'injected compaction failure'); END;"
            ))
            .unwrap();

            let result = crate::agent::orchestrator::finalize_compaction_summary(
                &conn,
                &session.id,
                &history,
                "新摘要",
                "u1",
            );
            let stored = crate::agent::storage::get_session(&conn, &session.id)
                .unwrap()
                .unwrap();
            let archive_count: i64 = conn
                .query_row("SELECT COUNT(*) FROM agent_tool_artifacts", [], |row| row.get(0))
                .unwrap();
            assert_eq!(stored.compacted_up_to_msg_id.as_deref(), Some("u0"), "{operation}");
            assert_eq!(stored.rolling_summary.as_deref(), Some("已有摘要"), "{operation}");
            assert_eq!(archive_count, 0, "{operation}");
            assert!(result.is_err(), "{operation}");

            conn.execute_batch("DROP TRIGGER fail_compaction;").unwrap();
        }

        let summary = crate::agent::orchestrator::finalize_compaction_summary(
            &conn,
            &session.id,
            &history,
            "新摘要",
            "u1",
        )
        .unwrap();
        let stored = crate::agent::storage::get_session(&conn, &session.id)
            .unwrap()
            .unwrap();
        let archive_count: i64 = conn
            .query_row("SELECT COUNT(*) FROM agent_tool_artifacts", [], |row| row.get(0))
            .unwrap();
        assert_eq!(stored.compacted_up_to_msg_id.as_deref(), Some("u1"));
        assert_eq!(stored.rolling_summary.as_deref(), Some(summary.as_str()));
        assert_eq!(archive_count, 1);
    }

    #[test]
    fn compaction_of_missing_session_leaves_no_archive() {
        let dir = tempfile::tempdir().unwrap();
        let conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let history = [mk_msg("u1", "user", None, "需要可回读的原文")];
        let result = crate::agent::orchestrator::finalize_compaction_summary(
            &conn,
            "deleted-session",
            &history,
            "新摘要",
            "u1",
        );
        let archive_count: i64 = conn
            .query_row("SELECT COUNT(*) FROM agent_tool_artifacts", [], |row| row.get(0))
            .unwrap();
        assert_eq!(archive_count, 0);
        assert!(result.is_err());
    }

    #[test]
    fn compacted_history_archive_preserves_long_user_table_and_cleans_up_on_clear_and_delete() {
        let dir = tempfile::tempdir().unwrap();
        let conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let sess1 =
            crate::agent::storage::create_session(&conn, Some("长书单压缩测试"), None, Some("curator"))
                .unwrap();
        let sess2 =
            crate::agent::storage::create_session(&conn, Some("删除清理测试"), None, Some("curator"))
                .unwrap();

        let mut table = String::from("| 序号 | 作品名 | 状态 | 个人评分 |\n| --- | --- | --- | --- |\n");
        for i in 1..=45 {
            table.push_str(&format!("| {i} | 轻小说测试条目第{i:02}卷 | 想看 | 8.5 |\n"));
        }
        assert!(table.chars().count() >= 1_200);

        let mut u1 = mk_msg("u1", "user", None, &table);
        u1.session_id = sess1.id.clone();
        let big_tool_json = json!({
            "resultId": "art_lib_demo01",
            "total": 45,
            "items": vec!["冗长工具明细".repeat(40); 12]
        })
        .to_string();
        let mut t1 = mk_msg("t1", "tool", Some("query_library"), &big_tool_json);
        t1.session_id = sess1.id.clone();
        let assistant_reply = "已收到 45 部轻小说清单，当前已核对前 10 部并准备提交第一批提案。";
        let mut a1 = mk_msg("a1", "assistant", None, assistant_reply);
        a1.session_id = sess1.id.clone();
        let to_compact = vec![u1, t1, a1];

        let summary = crate::agent::orchestrator::finalize_compaction_summary(
            &conn,
            &sess1.id,
            &to_compact,
            "第1轮摘要：正在核对 45 部轻小说。",
            "a1",
        )
        .unwrap();

        assert!(summary.contains("已归档较早对话原文"));
        assert!(summary.contains("read_tool_artifact"));
        assert!(summary.contains("超长输入"));
        assert!(summary.contains("offset="));

        // 从落盘句柄中提取 art_... 并分段回读完整原文
        let art_pos = summary.find("art_").expect("摘要应包含归档原文句柄");
        let art_id: String = summary[art_pos..]
            .chars()
            .take_while(|c| c.is_ascii_alphanumeric() || *c == '_')
            .collect();
        assert!(art_id.starts_with("art_"));

        let mut reconstructed = String::new();
        let mut offset = 0usize;
        loop {
            let page = crate::agent::storage::read_tool_artifact(&conn, &art_id, offset, 800).unwrap();
            assert_eq!(page["toolName"], "compacted_history");
            reconstructed.push_str(page["content"].as_str().unwrap());
            if page["hasMore"].as_bool().unwrap_or(false) {
                offset = page["nextOffset"].as_u64().unwrap() as usize;
            } else {
                break;
            }
        }
        assert!(reconstructed.contains(&table), "分段回读应完整还原原始长表格");
        assert!(reconstructed.contains(assistant_reply), "分段回读应完整还原助手回复");
        assert!(reconstructed.contains("resultId=art_lib_demo01"), "应保留关键工具句柄");
        assert!(!reconstructed.contains("冗长工具明细"), "应剥离大段冗余工具 JSON");

        // 清空会话时应连同归档原文 artifact 一并清理
        let count_before: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM agent_tool_artifacts WHERE session_id = ?1",
                [&sess1.id],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(count_before, 1);
        crate::agent::storage::clear_session_messages(&conn, &sess1.id).unwrap();
        let count_after_clear: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM agent_tool_artifacts WHERE session_id = ?1",
                [&sess1.id],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(count_after_clear, 0);

        // 删除会话时也应一并清理无残留
        crate::agent::orchestrator::finalize_compaction_summary(
            &conn,
            &sess2.id,
            &to_compact,
            "第1轮摘要",
            "a1",
        )
        .unwrap();
        let count_sess2_before: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM agent_tool_artifacts WHERE session_id = ?1",
                [&sess2.id],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(count_sess2_before, 1);
        crate::agent::storage::delete_session(&conn, &sess2.id).unwrap();
        let count_sess2_after: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM agent_tool_artifacts WHERE session_id = ?1",
                [&sess2.id],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(count_sess2_after, 0);
    }

    #[test]
    fn batch_search_remote_catalog_messages_are_deterministically_folded() {
        let dir = tempfile::tempdir().unwrap();
        let conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let sess =
            crate::agent::storage::create_session(&conn, Some("批量检索折叠测试"), None, Some("curator"))
                .unwrap();

        let mk_search_payload = |idx: usize| -> String {
            json!({
                "source": "bangumi",
                "keyword": format!("测试轻小说_{idx}"),
                "matchStatus": "exact",
                "candidates": vec![json!({
                    "subjectId": 10000 + idx,
                    "title": format!("测试轻小说_{idx}"),
                    "summary": "候选简介".repeat(60)
                }); 4]
            })
            .to_string()
        };

        // 1) 仅 2 条 1,200~2,800 字符的 search_remote_catalog 不触发批折叠
        let small_batch = vec![
            mk_msg("u1", "user", None, "查两本"),
            mk_msg("s1", "tool", Some("search_remote_catalog"), &mk_search_payload(1)),
            mk_msg("s2", "tool", Some("search_remote_catalog"), &mk_search_payload(2)),
            mk_msg("u2", "user", None, "继续"),
        ];
        let mut small_hist = small_batch;
        let small_report = prune_oversized_historical_tool_messages(
            Some(&conn),
            &sess.id,
            &mut small_hist,
            None,
            false,
        );
        assert_eq!(small_report.pruned_count, 0);

        // 2) 大批（>= 4 条）1,200~2,800 字符的历史 search_remote_catalog 应触发确定性折叠，且不触碰最新轮
        let mut u1 = mk_msg("u1", "user", None, "批量查 5 本");
        u1.session_id = sess.id.clone();
        let mut history = vec![u1];
        for i in 1..=5 {
            let payload = mk_search_payload(i);
            let chars = payload.chars().count();
            assert!(
                (HISTORICAL_BATCH_SEARCH_PRUNE_THRESHOLD_CHARS..HISTORICAL_TOOL_PRUNE_THRESHOLD_CHARS)
                    .contains(&chars),
                "测试样本应落在 1,200~2,800 漏网区间，实际为 {chars}"
            );
            let mut m = mk_msg(&format!("s{i}"), "tool", Some("search_remote_catalog"), &payload);
            m.session_id = sess.id.clone();
            history.push(m);
        }
        let mut a1 = mk_msg("a1", "assistant", None, "第一批检索完成");
        a1.session_id = sess.id.clone();
        let mut u2 = mk_msg("u2", "user", None, "查第 6 本");
        u2.session_id = sess.id.clone();
        let current_payload = mk_search_payload(6);
        let mut s6 = mk_msg("s6", "tool", Some("search_remote_catalog"), &current_payload);
        s6.session_id = sess.id.clone();
        history.push(a1);
        history.push(u2);
        history.push(s6);

        for m in &history {
            crate::agent::storage::insert_message(&conn, m).unwrap();
        }

        let report = prune_oversized_historical_tool_messages(
            Some(&conn),
            &sess.id,
            &mut history,
            None,
            true,
        );
        assert_eq!(report.pruned_count, 5);
        assert_eq!(report.persisted_count, 5);

        let folded_s1: Value = serde_json::from_str(&history[1].content).unwrap();
        assert_eq!(folded_s1["prunedHistoricalToolOutput"], true);
        assert_eq!(folded_s1["keyword"], "测试轻小说_1");
        assert_eq!(folded_s1["matchStatus"], "exact");
        let s1_art = folded_s1["artifactId"].as_str().unwrap();
        let read_s1 = crate::agent::storage::read_tool_artifact(&conn, s1_art, 0, 2000).unwrap();
        assert!(read_s1["content"].as_str().unwrap().contains("测试轻小说_1"));

        // 最新一轮的 s6 保持原样不折叠
        assert_eq!(history.last().unwrap().content, current_payload);
    }

    #[test]
    fn soft_step_reminder_and_compact_hits_placeholder_work() {
        let reminder = build_soft_step_reminder(10, 12);
        assert!(reminder.contains("10/12"));
        assert!(reminder.contains("最后 1 个工具步"));
        assert!(reminder.contains("propose_*"));

        let batch_json = json!({
            "mode": "batch_keyword_search",
            "source": "bangumi",
            "count": 2,
            "results": [
                {
                    "keyword": "作品A",
                    "matchStatus": "exact_match",
                    "bestMatch": { "externalId": "1001", "title": "作品A", "releaseDate": "2024-01-01" }
                },
                {
                    "keyword": "作品B",
                    "matchStatus": "no_exact_match",
                    "candidates": [
                        { "externalId": "1002", "title": "作品B 第一季", "releaseDate": "2023-04-01" }
                    ]
                }
            ]
        })
        .to_string();
        let placeholder = build_pruned_tool_placeholder("search_remote_catalog", &batch_json, Some("art_demo"));
        let parsed: Value = serde_json::from_str(&placeholder).unwrap();
        let hits = parsed["compactHits"].as_array().unwrap();
        assert_eq!(hits.len(), 2);
        assert_eq!(hits[0]["externalId"], "1001");
        assert_eq!(hits[1]["externalId"], "1002");
    }
}
