use super::{map_err, StudioState};
use animeow_core::studio_features::{merge_duplicate_group, query_duplicate_groups, DuplicateGroup};
use tauri::State;

#[tauri::command]
pub(super) fn duplicates_list(state: State<'_, StudioState>) -> Result<Vec<DuplicateGroup>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    query_duplicate_groups(&sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn duplicates_merge(
    state: State<'_, StudioState>,
    kind: String,
    keep_id: i64,
    drop_ids: Vec<i64>,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    merge_duplicate_group(&mut sync_conn, &kind, keep_id, &drop_ids).map_err(map_err)
}
