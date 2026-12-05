use super::{map_err, StudioState};
use animeow_core::cloud::{
    fetch_playback_episodes, fetch_playback_sources, resolve_playback_stream,
    search_playback_works, PlaybackLine, PlaybackSource, PlaybackWork,
};
use animeow_core::media_server::RemoteStreamTicket;
use tauri::State;

#[tauri::command]
pub(super) async fn playback_sources(state: State<'_, StudioState>) -> Result<Vec<PlaybackSource>, String> {
    let dir = state.studio_data_dir.clone();
    fetch_playback_sources(&dir).await.map_err(map_err)
}

#[tauri::command]
pub(super) async fn playback_search(
    state: State<'_, StudioState>,
    source: String,
    query: String,
) -> Result<Vec<PlaybackWork>, String> {
    let dir = state.studio_data_dir.clone();
    search_playback_works(&dir, &source, &query)
        .await
        .map_err(map_err)
}

#[tauri::command]
pub(super) async fn playback_episodes(
    state: State<'_, StudioState>,
    source: String,
    work_id: String,
) -> Result<Vec<PlaybackLine>, String> {
    let dir = state.studio_data_dir.clone();
    fetch_playback_episodes(&dir, &source, &work_id)
        .await
        .map_err(map_err)
}

#[tauri::command]
pub(super) async fn playback_resolve(
    state: State<'_, StudioState>,
    source: String,
    work_id: String,
    episode_id: String,
) -> Result<RemoteStreamTicket, String> {
    let dir = state.studio_data_dir.clone();
    let stream = resolve_playback_stream(&dir, &source, &work_id, &episode_id)
        .await
        .map_err(map_err)?;
    state
        .media_server
        .register_remote_stream(stream.url, stream.mime_type, stream.headers)
        .map_err(map_err)
}
