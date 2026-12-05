use super::{map_err, StudioState};
use animeow_core::studio_features::{
    load_canvas_custom_state, query_universe_graph, save_canvas_custom_state, save_canvas_layout,
    CanvasCustomState, UniverseGraph,
};
use std::collections::HashMap;
use tauri::State;

#[tauri::command]
pub(super) fn universe_query_graph(
    state: State<'_, StudioState>,
    mode: String,
) -> Result<UniverseGraph, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    query_universe_graph(&sync_conn, &local_conn, &mode).map_err(map_err)
}

#[tauri::command]
pub(super) fn universe_save_layout(
    state: State<'_, StudioState>,
    mode: String,
    coords: HashMap<String, [f64; 2]>,
) -> Result<(), String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    save_canvas_layout(&local_conn, &mode, &coords).map_err(map_err)
}

#[tauri::command]
pub(super) fn universe_load_custom(
    state: State<'_, StudioState>,
    mode: String,
) -> Result<CanvasCustomState, String> {
    let local_conn = state.local_db.lock().map_err(|_| "本机库锁获取失败")?;
    load_canvas_custom_state(&local_conn, &mode).map_err(map_err)
}

#[tauri::command]
pub(super) fn universe_save_custom(
    state: State<'_, StudioState>,
    mode: String,
    custom: CanvasCustomState,
) -> Result<(), String> {
    let local_conn = state.local_db.lock().map_err(|_| "本机库锁获取失败")?;
    save_canvas_custom_state(&local_conn, &mode, &custom).map_err(map_err)
}
