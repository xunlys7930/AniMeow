use super::{get_session, is_proposal_lifecycle_event_type, load_session_proposals};
use crate::agent::types::{AgentProposal, AgentRunEvent, AgentTrajectorySummary};
use crate::Result;
use chrono::Utc;
use rusqlite::{params, Connection};
use serde_json::{json, Value};

pub fn load_session_trajectory(
    conn: &Connection,
    session_id: &str,
) -> Result<AgentTrajectorySummary> {
    let sess = get_session(conn, session_id)?;
    let session_title = sess
        .as_ref()
        .map(|s| s.title.clone())
        .unwrap_or_else(|| "当前对话".into());

    let mut stmt = conn.prepare(
        "SELECT id, run_id, session_id, step, event_type, title, status, duration_ms, payload_json, created_at
         FROM agent_run_events
         WHERE session_id = ?1
         ORDER BY id ASC",
    )?;
    let rows = stmt.query_map(params![session_id], |row| {
        let pjson: String = row.get(8)?;
        Ok(AgentRunEvent {
            id: row.get(0)?,
            run_id: row.get(1)?,
            session_id: row.get(2)?,
            step: row.get::<_, i64>(3)?.max(0) as u32,
            event_type: row.get(4)?,
            title: crate::agent::providers::redact_credentials(&row.get::<_, String>(5)?),
            status: row.get(6)?,
            duration_ms: row.get::<_, i64>(7)?.max(0) as u64,
            payload: serde_json::from_str(&crate::agent::providers::redact_credentials(&pjson)).unwrap_or(Value::Null),
            created_at: row.get(9)?,
        })
    })?;

    let mut events = Vec::new();
    let mut run_ids = std::collections::HashSet::<String>::new();
    let mut total_llm_steps = 0usize;
    let mut total_tool_calls = 0usize;
    let mut failed_tool_calls = 0usize;
    let mut guard_triggers = 0usize;
    let mut total_prompt_tokens = 0u64;
    let mut total_cached_tokens = 0u64;
    let mut total_completion_tokens = 0u64;
    let mut total_duration_ms = 0u64;

    for r in rows {
        let ev = r?;
        if !is_proposal_lifecycle_event_type(&ev.event_type) {
            run_ids.insert(ev.run_id.clone());
        }
        match ev.event_type.as_str() {
            "llm_step" => {
                total_llm_steps += 1;
                total_prompt_tokens += ev
                    .payload
                    .get("promptTokens")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
                total_cached_tokens += ev
                    .payload
                    .get("cachedTokens")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
                total_completion_tokens += ev
                    .payload
                    .get("completionTokens")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0);
            }
            "tool_call" => {
                total_tool_calls += 1;
                if ev.status != "ok" {
                    failed_tool_calls += 1;
                }
            }
            "guard" | "compaction" => {
                guard_triggers += 1;
            }
            "run_end" | "run_error" => {
                total_duration_ms += ev.duration_ms;
            }
            _ => {}
        }
        events.push(ev);
    }

    Ok(AgentTrajectorySummary {
        session_id: session_id.to_string(),
        session_title,
        total_runs: run_ids.len(),
        total_llm_steps,
        total_tool_calls,
        failed_tool_calls,
        guard_triggers,
        total_prompt_tokens,
        total_cached_tokens,
        total_completion_tokens,
        total_duration_ms,
        events,
    })
}

fn proposal_item_counts(p: &AgentProposal) -> (usize, usize) {
    let total = if p.diffs.is_empty() && p.kind == "mcp_call" {
        1
    } else {
        p.diffs.len()
    };
    let applied = p.applied_count.unwrap_or_else(|| {
        if p.status.is_applied() {
            total
        } else {
            0
        }
    });
    (applied, total)
}

fn escape_md_table_cell(s: &str) -> String {
    crate::agent::providers::redact_credentials(s)
        .replace('|', "\\|")
        .replace('\r', "")
        .replace('\n', " ")
}

/// 导出追番喵 AI 运行记录的 JSONL 原始数据或 Markdown 报告。
pub fn export_session_trajectory(
    conn: &Connection,
    session_id: &str,
    format: &str,
) -> Result<String> {
    let traj = load_session_trajectory(conn, session_id)?;
    let proposals = load_session_proposals(conn, session_id)?;
    let session_title = crate::agent::providers::redact_credentials(&traj.session_title);
    if format.eq_ignore_ascii_case("jsonl") {
        let mut lines = Vec::with_capacity(traj.events.len() + 1);
        lines.push(
            serde_json::json!({
                "type": "trajectory_meta",
                "format": "animeow-agent-trace-jsonl-v1",
                "proposals": proposals.iter().map(|p| {
                    let (applied_count, total_count) = proposal_item_counts(p);
                    serde_json::json!({
                        "id": p.id,
                        "kind": p.kind,
                        "title": crate::agent::providers::redact_credentials(&p.title),
                        "status": p.status,
                        "appliedCount": applied_count,
                        "totalCount": total_count,
                        "createdAt": p.created_at,
                        "appliedAt": p.applied_at,
                        "lastAttemptFailed": p.last_attempt_failed,
                        "lastError": p.last_error.as_deref().map(crate::agent::providers::redact_credentials),
                        "batchGroupId": p.batch_group_id,
                    })
                }).collect::<Vec<_>>(),
                "sessionId": traj.session_id,
                "sessionTitle": session_title,
                "exportedAt": Utc::now().to_rfc3339(),
                "summary": {
                    "totalRuns": traj.total_runs,
                    "totalLlmSteps": traj.total_llm_steps,
                    "totalToolCalls": traj.total_tool_calls,
                    "failedToolCalls": traj.failed_tool_calls,
                    "guardTriggers": traj.guard_triggers,
                    "totalPromptTokens": traj.total_prompt_tokens,
                    "totalCachedTokens": traj.total_cached_tokens,
                    "totalCompletionTokens": traj.total_completion_tokens,
                    "totalDurationMs": traj.total_duration_ms,
                }
            })
            .to_string(),
        );
        for ev in &traj.events {
            lines.push(serde_json::to_string(ev)?);
        }
        return Ok(lines.join("\n"));
    }

    // Markdown 运行报告
    let cache_pct = if traj.total_prompt_tokens > 0 {
        (traj.total_cached_tokens as f64 / traj.total_prompt_tokens as f64) * 100.0
    } else {
        0.0
    };
    let mut md = format!(
        "# AI 运行报告：{}\n\n\
         > 导出时间：{} · 会话 ID：`{}`\n\n\
         ## 全局指标概览\n\n\
         | 指标 | 数值 |\n\
         | :--- | :--- |\n\
         | 对话运行轮数（Runs） | {} |\n\
         | LLM 推理步数 | {} |\n\
         | 工具调用总数 / 失败数 | {} / {} |\n\
         | 护栏与压缩触发次数 | {} |\n\
         | 累计输入 Token / 缓存命中 | {} / {} ({:.1}%) |\n\
         | 累计输出 Token | {} |\n\
         | 累计总耗时 | {:.2}s |\n\n\
         ## 提案状态与执行记录\n\n",
        session_title,
        Utc::now().to_rfc3339(),
        traj.session_id,
        traj.total_runs,
        traj.total_llm_steps,
        traj.total_tool_calls,
        traj.failed_tool_calls,
        traj.guard_triggers,
        traj.total_prompt_tokens,
        traj.total_cached_tokens,
        cache_pct,
        traj.total_completion_tokens,
        traj.total_duration_ms as f64 / 1000.0,
    );

    if proposals.is_empty() {
        md.push_str("当前会话暂无变更提案记录。\n\n");
    } else {
        md.push_str("| 提案标题 | 类型 | 状态 | 生效 / 总项数 | 创建时间 | 生效时间 | 错误信息 |\n");
        md.push_str("| :--- | :--- | :--- | :--- | :--- | :--- | :--- |\n");
        for p in &proposals {
            let (applied_count, total_count) = proposal_item_counts(p);
            let title = escape_md_table_cell(&p.title);
            let kind = escape_md_table_cell(&p.kind);
            let applied_at = p.applied_at.as_deref().unwrap_or("-");
            let err = p
                .last_error
                .as_deref()
                .map(escape_md_table_cell)
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "-".into());
            md.push_str(&format!(
                "| {title} | {kind} | `{}` | {applied_count} / {total_count} | `{}` | `{applied_at}` | {err} |\n",
                p.status, p.created_at
            ));
        }
        md.push('\n');
    }
    md.push_str("## 详细执行时间线\n\n");

    let mut last_run = String::new();
    for ev in &traj.events {
        if ev.run_id != last_run {
            last_run = ev.run_id.clone();
            if let Some(pid) = last_run.strip_prefix("proposal:") {
                md.push_str(&format!("### 提案生命周期 `{}`\n\n", &pid[..pid.len().min(12)]));
            } else {
                md.push_str(&format!("### Run `{}`\n\n", &last_run[..last_run.len().min(8)]));
            }
        }
        let status_tag = match ev.status.as_str() {
            "error" => "[ERROR]",
            "warn" => "[WARN]",
            _ => "[OK]",
        };
        md.push_str(&format!(
            "- **{status_tag} [Step {} · {}]** {}（`{}ms` · `{}`）\n",
            ev.step, ev.event_type, ev.title, ev.duration_ms, ev.created_at
        ));
        if let Some(obj) = ev.payload.as_object() {
            if !obj.is_empty() {
                let mut preview = obj.clone();
                let mut truncated = false;
                for value in preview.values_mut() {
                    if let Some(s) = value.as_str().filter(|s| s.chars().count() > 1000) {
                        *value = Value::String(s.chars().take(1000).collect());
                        truncated = true;
                    }
                }
                if truncated {
                    preview.insert("reportPreviewTruncated".into(), Value::Bool(true));
                }
                let pretty = serde_json::to_string_pretty(&preview).unwrap_or_default();
                md.push_str("  ```json\n");
                for line in pretty.lines() {
                    md.push_str("  ");
                    md.push_str(line);
                    md.push('\n');
                }
                md.push_str("  ```\n");
            }
        }
    }

    Ok(md)
}

/// 反馈用精简脱敏诊断导出：严禁包含会话标题、用户提问、作品名、私评、工具入参或结果预览。
/// 仅保留软件版本、各步事件类型、工具名、状态、耗时、错误分类和用量来源。
pub fn export_session_feedback_diagnostics(
    conn: &Connection,
    session_id: &str,
    app_version: &str,
) -> Result<String> {
    let traj = load_session_trajectory(conn, session_id)?;
    let sanitized_events: Vec<Value> = traj
        .events
        .iter()
        .map(|ev| {
            let p = &ev.payload;
            let tool_name = p.get("tool").or_else(|| p.get("name")).and_then(Value::as_str);
            let error_code = p.get("code").or_else(|| p.get("reason")).and_then(Value::as_str);
            let usage_source = p.get("usageSource").and_then(Value::as_str);
            let request_kind = p.get("requestKind").and_then(Value::as_str);
            let prompt_tokens = p.get("promptTokens").and_then(Value::as_u64);
            let cached_tokens = p.get("cachedTokens").and_then(Value::as_u64);
            let completion_tokens = p.get("completionTokens").and_then(Value::as_u64);
            let mut obj = serde_json::Map::new();
            obj.insert("runId".into(), json!(&ev.run_id[..ev.run_id.len().min(8)]));
            obj.insert("step".into(), json!(ev.step));
            obj.insert("eventType".into(), json!(ev.event_type));
            obj.insert("status".into(), json!(ev.status));
            obj.insert("durationMs".into(), json!(ev.duration_ms));
            obj.insert("createdAt".into(), json!(ev.created_at));
            if let Some(t) = tool_name {
                obj.insert("tool".into(), json!(t));
            }
            if let Some(c) = error_code {
                obj.insert("category".into(), json!(c));
            }
            if let Some(us) = usage_source {
                obj.insert("usageSource".into(), json!(us));
            }
            if let Some(rk) = request_kind {
                obj.insert("requestKind".into(), json!(rk));
            }
            if let Some(pt) = prompt_tokens {
                obj.insert("promptTokens".into(), json!(pt));
            }
            if let Some(ct) = cached_tokens {
                obj.insert("cachedTokens".into(), json!(ct));
            }
            if let Some(ot) = completion_tokens {
                obj.insert("completionTokens".into(), json!(ot));
            }
            Value::Object(obj)
        })
        .collect();

    let report = json!({
        "format": "animeow-feedback-diagnostics-v1",
        "privacyNotice": "已自动移除会话标题、聊天正文、作品名称、私人备注及工具入参/输出预览，仅保留排障所需的技术指标。",
        "appVersion": app_version,
        "exportedAt": Utc::now().to_rfc3339(),
        "summary": {
            "totalRuns": traj.total_runs,
            "totalLlmSteps": traj.total_llm_steps,
            "totalToolCalls": traj.total_tool_calls,
            "failedToolCalls": traj.failed_tool_calls,
            "guardTriggers": traj.guard_triggers,
            "totalPromptTokens": traj.total_prompt_tokens,
            "totalCachedTokens": traj.total_cached_tokens,
            "totalCompletionTokens": traj.total_completion_tokens,
            "totalDurationMs": traj.total_duration_ms,
        },
        "events": sanitized_events,
    });
    Ok(serde_json::to_string_pretty(&report)?)
}
