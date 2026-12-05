use crate::agent::types::{
    AgentMessage, AttachedImportFileMeta, DiagnosticError, MemoryChangeEvent, MessageVersion,
    SettingsUndoRecord, TokenUsage, ToolCallRecord, ToolTraceItem, UiActionCommand, WebSourceCitation,
};
use crate::{Result, StudioError};
use rusqlite::{params, Connection};

pub fn update_message_content(conn: &Connection, message_id: &str, content: &str) -> Result<()> {
    conn.execute(
        "UPDATE agent_messages SET content = ?1 WHERE id = ?2",
        params![content, message_id],
    )?;
    Ok(())
}

pub fn insert_message(conn: &Connection, msg: &AgentMessage) -> Result<()> {
    let tool_calls_json = msg
        .tool_calls
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let tool_traces_json = if msg.tool_traces.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.tool_traces).ok()
    };
    let ui_actions_json = if msg.ui_actions.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.ui_actions).ok()
    };
    let settings_undo_json = msg
        .settings_undo
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let memory_events_json = if msg.memory_events.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.memory_events).ok()
    };
    let diagnostic_error_json = msg
        .diagnostic_error
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let token_usage_json = msg
        .token_usage
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let proposal_ids_json = if msg.proposal_ids.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.proposal_ids).ok()
    };
    let versions_json = if msg.versions.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.versions).ok()
    };
    let web_sources_json = if msg.web_sources.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.web_sources).ok()
    };
    let attached_file_json = msg
        .attached_file
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());

    conn.execute(
        "INSERT INTO agent_messages (
            id, session_id, role, content, reasoning_content, tool_calls_json, tool_call_id,
            tool_name, tool_traces_json, ui_actions_json, settings_undo_json, memory_events_json,
            proposal_id, proposal_ids_json, diagnostic_error_json, token_usage_json, versions_json, active_version_idx,
            runtime_context, stopped, web_sources_json, attached_file_json, created_at
        ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23)",
        params![
            msg.id,
            msg.session_id,
            msg.role,
            msg.content,
            msg.reasoning_content,
            tool_calls_json,
            msg.tool_call_id,
            msg.tool_name,
            tool_traces_json,
            ui_actions_json,
            settings_undo_json,
            memory_events_json,
            msg.proposal_id,
            proposal_ids_json,
            diagnostic_error_json,
            token_usage_json,
            versions_json,
            msg.active_version_idx as i64,
            msg.runtime_context,
            if msg.stopped { 1i64 } else { 0i64 },
            web_sources_json,
            attached_file_json,
            msg.created_at
        ],
    )?;
    Ok(())
}

pub(in crate::agent) fn session_contains_message(
    conn: &Connection,
    session_id: &str,
    message_id: &str,
) -> Result<bool> {
    let exists = conn.query_row(
        "SELECT EXISTS(SELECT 1 FROM agent_messages WHERE id = ?1 AND session_id = ?2)",
        params![message_id, session_id],
        |row| row.get(0),
    )?;
    Ok(exists)
}

pub fn load_session_messages(conn: &Connection, session_id: &str) -> Result<Vec<AgentMessage>> {
    let mut stmt = conn.prepare(
        "SELECT id, session_id, role, content, reasoning_content, tool_calls_json, tool_call_id,
                tool_name, tool_traces_json, ui_actions_json, settings_undo_json, memory_events_json,
                proposal_id, proposal_ids_json, diagnostic_error_json, token_usage_json, versions_json, active_version_idx,
                runtime_context, COALESCE(stopped, 0), web_sources_json, attached_file_json, created_at
         FROM agent_messages
         WHERE session_id = ?1
         ORDER BY rowid ASC",
    )?;
    let rows = stmt.query_map(params![session_id], |row| {
        let tool_calls_json: Option<String> = row.get(5)?;
        let tool_traces_json: Option<String> = row.get(8)?;
        let ui_actions_json: Option<String> = row.get(9)?;
        let settings_undo_json: Option<String> = row.get(10)?;
        let mem_events_json: Option<String> = row.get(11)?;
        let proposal_id: Option<String> = row.get(12)?;
        let proposal_ids_json: Option<String> = row.get(13)?;
        let mut proposal_ids = proposal_ids_json
            .as_deref()
            .and_then(|s| serde_json::from_str::<Vec<String>>(s).ok())
            .unwrap_or_default();
        if proposal_ids.is_empty() {
            if let Some(ref pid) = proposal_id {
                proposal_ids.push(pid.clone());
            }
        }
        let diag_json: Option<String> = row.get(14)?;
        let usage_json: Option<String> = row.get(15)?;
        let versions_json: Option<String> = row.get(16)?;
        let active_idx = row.get::<_, i64>(17).unwrap_or(0).max(0) as usize;
        let stopped = row.get::<_, i64>(19).unwrap_or(0) != 0;
        let web_sources_json: Option<String> = row.get(20)?;
        let attached_file_json: Option<String> = row.get(21)?;

        Ok(AgentMessage {
            id: row.get(0)?,
            session_id: row.get(1)?,
            role: row.get(2)?,
            content: row.get(3)?,
            reasoning_content: row.get(4)?,
            tool_calls: tool_calls_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<Vec<ToolCallRecord>>(s).ok()),
            tool_call_id: row.get(6)?,
            tool_name: row.get(7)?,
            tool_traces: tool_traces_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<Vec<ToolTraceItem>>(s).ok())
                .unwrap_or_default(),
            ui_actions: ui_actions_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<Vec<UiActionCommand>>(s).ok())
                .unwrap_or_default(),
            settings_undo: settings_undo_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<SettingsUndoRecord>(s).ok()),
            memory_events: mem_events_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<Vec<MemoryChangeEvent>>(s).ok())
                .unwrap_or_default(),
            proposal_id,
            proposal_ids,
            diagnostic_error: diag_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<DiagnosticError>(s).ok()),
            token_usage: usage_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<TokenUsage>(s).ok()),
            versions: versions_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<Vec<MessageVersion>>(s).ok())
                .unwrap_or_default(),
            active_version_idx: active_idx,
            runtime_context: row.get(18)?,
            stopped,
            web_sources: web_sources_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<Vec<WebSourceCitation>>(s).ok())
                .unwrap_or_default(),
            attached_file: attached_file_json
                .as_deref()
                .and_then(|s| serde_json::from_str::<AttachedImportFileMeta>(s).ok()),
            created_at: row.get(22)?,
        })
    })?;
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

fn message_to_version(msg: &AgentMessage) -> MessageVersion {
    MessageVersion {
        content: msg.content.clone(),
        reasoning_content: msg.reasoning_content.clone(),
        tool_traces: msg.tool_traces.clone(),
        ui_actions: msg.ui_actions.clone(),
        settings_undo: msg.settings_undo.clone(),
        memory_events: msg.memory_events.clone(),
        proposal_id: msg.proposal_id.clone(),
        proposal_ids: msg.proposal_ids.clone(),
        diagnostic_error: msg.diagnostic_error.clone(),
        token_usage: msg.token_usage.clone(),
        stopped: msg.stopped,
        web_sources: msg.web_sources.clone(),
        created_at: msg.created_at.clone(),
    }
}

/// 无损重新生成：将新生成的回答追加为指定 assistant 消息的新微版本，旧版本完整保留可切换！
pub fn append_assistant_version(
    conn: &Connection,
    session_id: &str,
    message_id: &str,
    new_ver: MessageVersion,
) -> Result<AgentMessage> {
    let msgs = load_session_messages(conn, session_id)?;
    let mut target = msgs
        .into_iter()
        .find(|m| m.id == message_id && m.role == "assistant")
        .ok_or_else(|| StudioError::InvalidInput("未找到要重新生成的回复消息".into()))?;

    if target.versions.is_empty() {
        target.versions.push(message_to_version(&target));
    }
    target.versions.push(new_ver.clone());
    target.active_version_idx = target.versions.len() - 1;
    apply_version_to_message(&mut target, &new_ver);
    persist_message_versions_update(conn, &target)?;
    Ok(target)
}

/// 切换某条 assistant 消息的当前展示版本（◀ 1/2 ▶）
pub fn switch_message_version(
    conn: &Connection,
    session_id: &str,
    message_id: &str,
    version_idx: usize,
) -> Result<AgentMessage> {
    let msgs = load_session_messages(conn, session_id)?;
    let mut target = msgs
        .into_iter()
        .find(|m| m.id == message_id && m.role == "assistant")
        .ok_or_else(|| StudioError::InvalidInput("未找到对应回复消息".into()))?;
    if version_idx >= target.versions.len() {
        return Err(StudioError::InvalidInput("目标版本索引越界".into()));
    }
    let chosen = target.versions[version_idx].clone();
    target.active_version_idx = version_idx;
    apply_version_to_message(&mut target, &chosen);
    persist_message_versions_update(conn, &target)?;
    Ok(target)
}

fn apply_version_to_message(msg: &mut AgentMessage, ver: &MessageVersion) {
    msg.content = ver.content.clone();
    msg.reasoning_content = ver.reasoning_content.clone();
    msg.tool_traces = ver.tool_traces.clone();
    msg.ui_actions = ver.ui_actions.clone();
    msg.settings_undo = ver.settings_undo.clone();
    msg.memory_events = ver.memory_events.clone();
    msg.proposal_id = ver.proposal_id.clone();
    msg.proposal_ids = if !ver.proposal_ids.is_empty() {
        ver.proposal_ids.clone()
    } else {
        ver.proposal_id.iter().cloned().collect()
    };
    msg.diagnostic_error = ver.diagnostic_error.clone();
    msg.token_usage = ver.token_usage.clone();
    msg.stopped = ver.stopped;
    msg.web_sources = ver.web_sources.clone();
}

fn persist_message_versions_update(conn: &Connection, msg: &AgentMessage) -> Result<()> {
    let tool_traces_json = if msg.tool_traces.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.tool_traces).ok()
    };
    let ui_actions_json = if msg.ui_actions.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.ui_actions).ok()
    };
    let settings_undo_json = msg
        .settings_undo
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let memory_events_json = if msg.memory_events.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.memory_events).ok()
    };
    let proposal_ids_json = if msg.proposal_ids.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.proposal_ids).ok()
    };
    let diagnostic_error_json = msg
        .diagnostic_error
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let token_usage_json = msg
        .token_usage
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    let versions_json = serde_json::to_string(&msg.versions)?;
    let web_sources_json = if msg.web_sources.is_empty() {
        None
    } else {
        serde_json::to_string(&msg.web_sources).ok()
    };

    conn.execute(
        "UPDATE agent_messages
         SET content = ?1,
             reasoning_content = ?2,
             tool_traces_json = ?3,
             ui_actions_json = ?4,
             settings_undo_json = ?5,
             memory_events_json = ?6,
             proposal_id = ?7,
             proposal_ids_json = ?8,
             diagnostic_error_json = ?9,
             token_usage_json = ?10,
             versions_json = ?11,
             active_version_idx = ?12,
             stopped = ?13,
             web_sources_json = ?14
         WHERE id = ?15",
        params![
            msg.content,
            msg.reasoning_content,
            tool_traces_json,
            ui_actions_json,
            settings_undo_json,
            memory_events_json,
            msg.proposal_id,
            proposal_ids_json,
            diagnostic_error_json,
            token_usage_json,
            versions_json,
            msg.active_version_idx as i64,
            if msg.stopped { 1i64 } else { 0i64 },
            web_sources_json,
            msg.id
        ],
    )?;
    Ok(())
}
