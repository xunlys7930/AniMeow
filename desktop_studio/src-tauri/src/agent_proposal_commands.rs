use super::{map_err, StudioState};
use animeow_core::agent::{
    commit_mcp_call_proposal, commit_proposal, commit_proposals_batch, load_proposal,
    recover_proposal_writes, reject_proposal, revert_proposal, revert_proposals_batch, AgentProposal,
    BatchProposalCommitResult, BatchProposalRevertResult, ProposalApplyResult,
};
use tauri::State;

#[tauri::command]
pub(super) async fn agent_commit_proposal(
    state: State<'_, StudioState>,
    proposal_id: String,
    selected_indices: Option<Vec<usize>>,
) -> Result<ProposalApplyResult, String> {
    let is_mcp = {
        let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
        load_proposal(&local, &proposal_id)
            .map_err(map_err)?
            .map(|(p, _)| p.kind == "mcp_call")
            .unwrap_or(false)
    };
    if is_mcp {
        return commit_mcp_call_proposal(&state.local_db, &state.studio_data_dir, &proposal_id)
            .await
            .map_err(map_err);
    }
    let mut sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    commit_proposal(&mut sync, &local, &proposal_id, selected_indices.as_deref())
        .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_reject_proposal(
    state: State<'_, StudioState>,
    proposal_id: String,
) -> Result<AgentProposal, String> {
    let sync = state.sync_db.lock().map_err(|_| "藏品库暂不可用")?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    recover_proposal_writes(&sync, &local).map_err(map_err)?;
    reject_proposal(&local, &proposal_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_revert_proposal(
    state: State<'_, StudioState>,
    proposal_id: String,
) -> Result<ProposalApplyResult, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    revert_proposal(&mut sync, &local, &proposal_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_commit_proposals_batch(
    state: State<'_, StudioState>,
    proposal_ids: Vec<String>,
    safe_only: Option<bool>,
) -> Result<BatchProposalCommitResult, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    commit_proposals_batch(&mut sync, &local, &proposal_ids, safe_only.unwrap_or(false))
        .map_err(map_err)
}

#[tauri::command]
pub(super) fn agent_revert_proposals_batch(
    state: State<'_, StudioState>,
    batch_group_id: String,
) -> Result<BatchProposalRevertResult, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    revert_proposals_batch(&mut sync, &local, &batch_group_id).map_err(map_err)
}
