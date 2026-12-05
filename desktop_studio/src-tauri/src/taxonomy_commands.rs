use super::{map_err, StudioState};
use animeow_core::studio_features::{
    delete_tag, list_tags_manage, merge_tags, purge_unused_tags, rename_tag, toggle_tag_blocked,
    TagManageItem,
};
use animeow_core::taxonomy::{
    delete_watch_status, list_watch_statuses, reorder_tags, reorder_watch_statuses,
    save_watch_status, update_tag_color, WatchStatusItem,
};
use tauri::State;

#[tauri::command]
pub(super) fn tags_manage_list(state: State<'_, StudioState>) -> Result<Vec<TagManageItem>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    list_tags_manage(&sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn tag_rename(
    state: State<'_, StudioState>,
    tag_id: i64,
    new_name: String,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    rename_tag(&mut sync_conn, tag_id, &new_name).map_err(map_err)
}

#[tauri::command]
pub(super) fn tag_merge(
    state: State<'_, StudioState>,
    source_tag_id: i64,
    target_tag_id: i64,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    merge_tags(&mut sync_conn, source_tag_id, target_tag_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn tag_delete(state: State<'_, StudioState>, tag_id: i64) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    delete_tag(&mut sync_conn, tag_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn tag_purge_unused(state: State<'_, StudioState>) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    purge_unused_tags(&mut sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn tag_toggle_blocked(
    state: State<'_, StudioState>,
    tag_id: i64,
    blocked: bool,
) -> Result<(), String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    toggle_tag_blocked(&sync_conn, tag_id, blocked).map_err(map_err)
}

#[tauri::command]
pub(super) fn watch_statuses_list(state: State<'_, StudioState>) -> Result<Vec<WatchStatusItem>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    list_watch_statuses(&sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn watch_status_save(
    state: State<'_, StudioState>,
    id: Option<i64>,
    name: String,
    color: i64,
) -> Result<WatchStatusItem, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    save_watch_status(&mut sync_conn, id, &name, color).map_err(map_err)
}

#[tauri::command]
pub(super) fn watch_status_delete(
    state: State<'_, StudioState>,
    id: i64,
    replacement_status_id: Option<i64>,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    delete_watch_status(&mut sync_conn, id, replacement_status_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn watch_statuses_reorder(
    state: State<'_, StudioState>,
    ordered_ids: Vec<i64>,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    reorder_watch_statuses(&mut sync_conn, &ordered_ids).map_err(map_err)
}

#[tauri::command]
pub(super) fn tag_update_color(
    state: State<'_, StudioState>,
    tag_id: i64,
    color: Option<i64>,
) -> Result<(), String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    update_tag_color(&sync_conn, tag_id, color).map_err(map_err)
}

#[tauri::command]
pub(super) fn tags_reorder(
    state: State<'_, StudioState>,
    ordered_ids: Vec<i64>,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    reorder_tags(&mut sync_conn, &ordered_ids).map_err(map_err)
}
