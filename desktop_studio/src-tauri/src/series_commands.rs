use super::{map_err, StudioState};
use animeow_core::studio_features::{
    batch_assign_series, delete_series, list_series_manage, merge_series, query_series_suggestions,
    remove_member_from_series, rename_series, update_series_member_role, SeriesManageItem,
    SeriesSuggestionGroup,
};
use tauri::State;

#[tauri::command]
pub(super) fn curator_batch_series(
    state: State<'_, StudioState>,
    targets: Vec<(String, i64)>,
    series_name: String,
    series_role: Option<String>,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    batch_assign_series(&mut sync_conn, &targets, &series_name, series_role.as_deref())
        .map_err(map_err)
}

#[tauri::command]
pub(super) fn series_auto_suggestions(
    state: State<'_, StudioState>,
) -> Result<Vec<SeriesSuggestionGroup>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    query_series_suggestions(&sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn series_manage_list(state: State<'_, StudioState>) -> Result<Vec<SeriesManageItem>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    list_series_manage(&sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn series_rename(
    state: State<'_, StudioState>,
    series_id: i64,
    new_name: String,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    rename_series(&mut sync_conn, series_id, &new_name).map_err(map_err)
}

#[tauri::command]
pub(super) fn series_merge(
    state: State<'_, StudioState>,
    source_series_id: i64,
    target_series_id: i64,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    merge_series(&mut sync_conn, source_series_id, target_series_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn series_delete(state: State<'_, StudioState>, series_id: i64) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    delete_series(&mut sync_conn, series_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn series_remove_member(
    state: State<'_, StudioState>,
    series_id: i64,
    kind: String,
    work_id: i64,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    remove_member_from_series(&mut sync_conn, series_id, &kind, work_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn series_set_member_role(
    state: State<'_, StudioState>,
    series_id: i64,
    kind: String,
    work_id: i64,
    role: String,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    update_series_member_role(&mut sync_conn, series_id, &kind, work_id, &role).map_err(map_err)
}
