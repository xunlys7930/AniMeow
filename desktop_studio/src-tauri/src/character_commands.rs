use super::{map_err, StudioState};
use animeow_core::cloud::{
    fetch_work_characters_via_server_first, search_characters_via_server_first, RemoteCharacterHit,
};
use animeow_core::studio_features::{
    batch_delete_characters, delete_character, delete_character_relation, link_character_work,
    link_character_work_from_catalog, list_characters_manage, list_work_characters,
    set_character_tags, unlink_character_work, upsert_character, upsert_character_relation,
    CharacterManageItem, UpsertCharacterInput, UpsertCharacterRelationInput, WorkCharacterBrief,
};
use tauri::State;

#[tauri::command]
pub(super) fn characters_manage_list(
    state: State<'_, StudioState>,
) -> Result<Vec<CharacterManageItem>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    list_characters_manage(&sync_conn).map_err(map_err)
}

#[tauri::command]
pub(super) fn character_upsert(
    state: State<'_, StudioState>,
    input: UpsertCharacterInput,
) -> Result<i64, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    upsert_character(&sync_conn, &input).map_err(map_err)
}

#[tauri::command]
pub(super) async fn catalog_search_characters(
    state: State<'_, StudioState>,
    keyword: String,
) -> Result<Vec<RemoteCharacterHit>, String> {
    let dir = state.studio_data_dir.clone();
    search_characters_via_server_first(&dir, &keyword)
        .await
        .map_err(map_err)
}

#[tauri::command]
pub(super) async fn catalog_fetch_work_characters(
    state: State<'_, StudioState>,
    subject_id: i64,
) -> Result<Vec<RemoteCharacterHit>, String> {
    let dir = state.studio_data_dir.clone();
    fetch_work_characters_via_server_first(&dir, subject_id)
        .await
        .map_err(map_err)
}

#[tauri::command]
pub(super) fn character_delete(state: State<'_, StudioState>, character_id: i64) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    delete_character(&mut sync_conn, character_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn character_link_work(
    state: State<'_, StudioState>,
    character_id: i64,
    anime_id: i64,
    role_name: Option<String>,
    voice_actor: Option<String>,
    preserve_missing_voice_actor: Option<bool>,
) -> Result<(), String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let save = if preserve_missing_voice_actor.unwrap_or(false) {
        link_character_work_from_catalog
    } else {
        link_character_work
    };
    save(
        &sync_conn,
        character_id,
        anime_id,
        role_name.as_deref(),
        voice_actor.as_deref(),
    )
    .map_err(map_err)
}

#[tauri::command]
pub(super) fn character_unlink_work(
    state: State<'_, StudioState>,
    character_id: i64,
    anime_id: i64,
) -> Result<(), String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    unlink_character_work(&sync_conn, character_id, anime_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn character_relation_upsert(
    state: State<'_, StudioState>,
    input: UpsertCharacterRelationInput,
) -> Result<i64, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    upsert_character_relation(&sync_conn, &input).map_err(map_err)
}

#[tauri::command]
pub(super) fn character_relation_delete(
    state: State<'_, StudioState>,
    relation_id: i64,
) -> Result<(), String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    delete_character_relation(&sync_conn, relation_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn work_list_characters(
    state: State<'_, StudioState>,
    anime_id: i64,
) -> Result<Vec<WorkCharacterBrief>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    list_work_characters(&sync_conn, anime_id).map_err(map_err)
}

#[tauri::command]
pub(super) fn character_set_tags(
    state: State<'_, StudioState>,
    character_id: i64,
    tags: Vec<String>,
) -> Result<(), String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    set_character_tags(&mut sync_conn, character_id, &tags).map_err(map_err)
}

#[tauri::command]
pub(super) fn character_batch_delete(
    state: State<'_, StudioState>,
    character_ids: Vec<i64>,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    batch_delete_characters(&mut sync_conn, &character_ids).map_err(map_err)
}
