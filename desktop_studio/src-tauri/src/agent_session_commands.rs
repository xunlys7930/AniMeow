use super::{map_err, StudioState};
use animeow_core::agent::{
    clear_session_messages as agent_clear_session_core,
    create_session as agent_create_session_core,
    delete_session as agent_delete_session_core,
    export_session_markdown,
    fork_session_from_message as agent_fork_session_core,
    list_sessions as agent_list_sessions_core,
    load_session_messages as agent_load_messages_core,
    load_session_proposals as agent_load_proposals_core,
    recover_proposal_writes,
    switch_message_version as agent_switch_version_core,
    truncate_session_from_message,
    update_session_meta,
    AgentMessage,
    AgentProposal,
    AgentSession,
};
use serde::Serialize;
use tauri::State;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct AgentSessionDataPayload {
    messages: Vec<AgentMessage>,
    proposals: Vec<AgentProposal>,
    last_model_provider: Option<animeow_core::agent::types::AgentConversationProvider>,
    last_used_persona: Option<animeow_core::agent::types::AgentConversationPersona>,
}

#[tauri::command]
pub(super) fn agent_list_sessions(
    state: State<'_, StudioState>,
    include_archived: Option<bool>,
    keyword: Option<String>,
) -> Result<Vec<AgentSession>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_list_sessions_core(&local, include_archived.unwrap_or(false), keyword.as_deref())
        .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_create_session(
    state: State<'_, StudioState>,
    title: Option<String>,
    profile_id: Option<String>,
    persona_id: Option<String>,
) -> Result<AgentSession, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_create_session_core(&local, title.as_deref(), profile_id.as_deref(), persona_id.as_deref())
        .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_update_session(
    state: State<'_, StudioState>,
    session_id: String,
    title: Option<String>,
    pinned: Option<bool>,
    archived: Option<bool>,
    persona_id: Option<String>,
    profile_id: Option<String>,
    rolling_summary: Option<Option<String>>,
) -> Result<AgentSession, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let summary_ref = rolling_summary
        .as_ref()
        .map(|opt| opt.as_deref());
    update_session_meta(
        &local,
        &session_id,
        title.as_deref(),
        pinned,
        archived,
        persona_id.as_deref(),
        profile_id.as_deref(),
        summary_ref,
    )
    .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_clear_session(state: State<'_, StudioState>, session_id: String) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_clear_session_core(&local, &session_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_truncate_session_from(
    state: State<'_, StudioState>,
    session_id: String,
    message_id: String,
) -> Result<usize, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    truncate_session_from_message(&local, &session_id, &message_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_delete_session(state: State<'_, StudioState>, session_id: String) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_delete_session_core(&local, &session_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_load_session_data(
    state: State<'_, StudioState>,
    session_id: String,
) -> Result<AgentSessionDataPayload, String> {
    let sync = state.sync_db.lock().map_err(|_| "藏品库暂不可用")?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    recover_proposal_writes(&sync, &local).map_err(map_err)?;
    let messages = agent_load_messages_core(&local, &session_id).map_err(map_err)?;
    let proposals = agent_load_proposals_core(&local, &session_id).map_err(map_err)?;
    let last_model_provider =
        animeow_core::agent::storage::load_last_conversation_provider(&local, &session_id).map_err(map_err)?;
    let last_used_persona =
        animeow_core::agent::storage::load_last_conversation_persona(&local, &session_id).map_err(map_err)?;
    Ok(AgentSessionDataPayload {
        messages,
        proposals,
        last_model_provider,
        last_used_persona,
    })
}

#[tauri::command]
pub(super) fn agent_export_session_markdown(
    state: State<'_, StudioState>,
    session_id: String,
    output_path: Option<String>,
) -> Result<String, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let md = export_session_markdown(&local, &session_id).map_err(map_err)?;
    if let Some(path) = output_path.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        std::fs::write(path, &md).map_err(map_err)?;
    }
    Ok(md)
}

#[tauri::command]
pub(super) fn agent_fork_session(
    state: State<'_, StudioState>,
    source_session_id: String,
    up_to_message_id: Option<String>,
    title: Option<String>,
) -> Result<AgentSession, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_fork_session_core(
        &local,
        &source_session_id,
        up_to_message_id.as_deref(),
        title.as_deref(),
    )
    .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_switch_message_version(
    state: State<'_, StudioState>,
    session_id: String,
    message_id: String,
    version_idx: usize,
) -> Result<AgentMessage, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_switch_version_core(&local, &session_id, &message_id, version_idx).map_err(map_err)
}
