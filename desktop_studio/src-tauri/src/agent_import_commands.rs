use super::{map_err, StudioState};
use animeow_core::agent::file_import::{
    commit::{
        commit_import_job, create_rehydrate_proposal_from_import_job, revert_import_job,
        start_verify_from_import_job,
    },
    dry_run::query_import_job_items_filtered,
    list_session_import_jobs,
    parser::parse_and_store_import_file,
    CommitImportJobResult, FileHealthCard, ImportJobSummary, RevertImportJobResult,
};
use animeow_core::agent::VerifyJobSummary;
use tauri::State;

#[tauri::command]
pub(super) fn agent_inspect_import_file(
    state: State<'_, StudioState>,
    session_id: String,
    file_path: String,
    sheet_name: Option<String>,
) -> Result<FileHealthCard, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    parse_and_store_import_file(
        &local,
        &session_id,
        std::path::Path::new(file_path.trim()),
        sheet_name.as_deref(),
    )
    .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_list_import_jobs(
    state: State<'_, StudioState>,
    session_id: String,
) -> Result<Vec<ImportJobSummary>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    list_session_import_jobs(&local, &session_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_query_import_job_items(
    state: State<'_, StudioState>,
    job_id: String,
    category: Option<String>,
    search: Option<String>,
    offset: Option<usize>,
    limit: Option<usize>,
) -> Result<serde_json::Value, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    query_import_job_items_filtered(
        &local,
        &job_id,
        category.as_deref(),
        search.as_deref(),
        offset.unwrap_or(0),
        limit.unwrap_or(50),
    )
    .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_commit_import_job(
    state: State<'_, StudioState>,
    session_id: String,
    job_id: String,
    selected_row_indices: Vec<i64>,
    conflict_strategy: Option<String>,
) -> Result<CommitImportJobResult, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    commit_import_job(
        &mut sync,
        &local,
        &session_id,
        &job_id,
        &selected_row_indices,
        conflict_strategy.as_deref(),
    )
    .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_revert_import_job(
    state: State<'_, StudioState>,
    session_id: String,
    job_id: String,
) -> Result<RevertImportJobResult, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    revert_import_job(&mut sync, &local, &session_id, &job_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_start_verify_from_import_job(
    state: State<'_, StudioState>,
    session_id: String,
    job_id: String,
    kind_filter: Option<String>,
) -> Result<VerifyJobSummary, String> {
    let sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    start_verify_from_import_job(&sync, &local, &session_id, &job_id, kind_filter.as_deref())
        .map_err(map_err)
}

#[tauri::command]
pub(super) async fn agent_rehydrate_from_import_job(
    state: State<'_, StudioState>,
    session_id: String,
    job_id: String,
) -> Result<serde_json::Value, String> {
    let outcome = create_rehydrate_proposal_from_import_job(
        &state.sync_db,
        &state.local_db,
        &state.studio_data_dir,
        &session_id,
        &job_id,
    )
    .await
    .map_err(map_err)?;
    Ok(serde_json::json!({
        "proposal": outcome.proposal,
        "filledCount": outcome.filled_count,
        "remoteCoverCount": outcome.remote_cover_count,
        "localFallbackCoverCount": outcome.local_fallback_cover_count,
        "skippedCount": outcome.skipped.len(),
    }))
}
