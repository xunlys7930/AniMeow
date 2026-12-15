mod agent_session_commands;
mod taxonomy_commands;
mod canvas_commands;
mod playback_commands;
mod duplicate_commands;
mod series_commands;
mod character_commands;
mod agent_import_commands;
mod agent_proposal_commands;
mod bangumi_callback;
#[cfg(windows)]
mod local_cast;
use animeow_core::agent::{
    cleanup_orphan_native_covers,
    collect_verify_job_bindable_entries, compact_session_context,
    compute_cover_baseline_stats, create_bulk_bind_proposal,
     delete_mcp_server as agent_delete_mcp_core,
    delete_memory as agent_delete_memory_core, delete_profile as agent_delete_profile_core,
    delete_slash_command as agent_delete_slash_command_core, draft_memories_from_library,
    export_session_feedback_diagnostics,  export_session_trajectory,
    fetch_provider_models,
    get_policy_config as agent_get_policy_core, get_verify_job_detail,
    invalidate_pending_proposals_on_overwrite, is_verify_item_already_bound,
    list_mcp_servers as agent_list_mcp_core,
    list_memories as agent_list_memories_core, list_personas as agent_list_personas_core,
    list_profiles as agent_list_profiles_core, save_persona as agent_save_persona_core,
    delete_persona as agent_delete_persona_core, generate_persona_card_draft,
    list_provider_presets, list_session_verify_jobs,
    list_slash_commands as agent_list_commands_core, load_mcp_auth_token,
     load_session_trajectory,
    parse_mcp_servers_json_snippet, probe_agent_profile, read_tool_artifact,
     rehydrate_single_work_direct, resolve_verify_job_item_decision,
    run_agent_turn,
    run_verify_job_batch, save_filter_snapshot, save_mcp_server as agent_save_mcp_core,
    save_policy_config as agent_save_policy_core, save_profile as agent_save_profile_core,
    save_slash_command as agent_save_command_core,
    storage::{load_library_result, load_profile_api_key, update_profile_probe},
    tools_read::library_item_summary,
     test_and_list_mcp_tools,
     update_mcp_server_status,
    upsert_memory as agent_upsert_memory_core, AgentMemory,  AgentPolicyConfig,
    AgentProfile,  AgentRuntimeHandles,  AgentSlashCommand,
    AgentTrajectorySummary,
    CoverBaselineStats, FetchModelsResult, McpServerConfig, McpTestResult,
    OrphanCoverCleanupResult, ProbeResult, ProviderPreset,
    SaveAgentProfileInput, SaveMcpServerInput, SendAgentMessageInput, VerifyJobDetail,
    VerifyJobSummary,
};
use animeow_core::backup::{
    export_native_backup, export_native_backup_with_options, inspect_native_backup,
    load_desktop_settings, restore_native_backup_with_decisions, save_desktop_settings,
    BackupPaths, BackupSummary, RestoreResult, RestoreSelection, RestoreStrategy,
};
use animeow_core::merger::MergeItemDecision;
use animeow_core::cloud::{
    bangumi_apply_pull_to_local, bangumi_complete_oauth, bangumi_preview_diff,
    bangumi_push_local_anime, bangumi_start_authorize, bangumi_unbind_account,
    cloud_delete_backup, cloud_download_backup_to_staging,
    cloud_list_backups, cloud_login_device, cloud_login_password, cloud_publish_review_post,
    cloud_refresh_session_profile, cloud_register_account, cloud_upload_backup_file,
    fetch_bangumi_calendar, fetch_discovery_feed,
    load_cloud_endpoint_config, lookup_dlsite_audio_catalog,
    save_cloud_endpoint_config, search_bangumi_via_server_first,
    search_vndb_and_cloud_games,
    BangumiAuthorizeStart, BangumiCalendarResponse, BangumiDiffRow, CloudBackupRow,
    CloudEndpointConfig, CommunityPublishResult, DiscoveryFeedRequest,
    DiscoveryPage,
};
use animeow_core::companion_ext::{
    bind_game_launcher, delete_local_capture, export_curator_csv, list_game_launchers,
    list_local_captures, list_tier_entries, query_work_reference_bundle, save_local_capture,
    save_tier_entry, scan_external_players, soft_delete_curator_item, ExternalPlayerDetection,
    LocalCaptureRow, TierListEntry, WorkReferenceBundle,
};
use animeow_core::cover_cache::{CoverCacheClearResult, CoverCacheStats};
use animeow_core::dpapi::{
    clear_cloud_session, ensure_device_registration_id, load_cloud_session,
    PublicCloudSessionInfo,
};
use animeow_core::legacy::{
    discover_legacy_electron_data, import_legacy_electron_copy, LegacyDiscovery, LegacyImportReport,
};
use animeow_core::media_server::{LocalMediaServer, LocalPlaybackTicket};
use animeow_core::repository::external_binding::{
    normalize_external_id, update_work_external_binding, BindingMode, ExternalBindingRequest, ExternalSource,
};
use animeow_core::repository::{
    batch_update_status, bind_vault_file, list_vault_files, list_vault_roots, mount_and_scan_vault,
    query_curator_items, update_curator_cell_returning_watch_record, CellPatch, CuratorItem,
    VaultFileRow, VaultRootRow,
};
use animeow_core::schema::{init_local_db, init_sync_db};
use animeow_core::watch_records::{
    backfill_watch_records, change_watch_record_date, delete_watch_record, list_watch_records,
    undo_backfill_watch_records, BackfillWatchRecordsInput, BackfillWatchRecordsResult,
    ChangeWatchRecordDateInput, UndoBackfillWatchRecordsInput, WatchRecordRow,
};
use animeow_core::studio_features::{
    create_curator_item,
    import_works_from_csv,
    list_play_sessions,
    preview_backup_diff, purge_trash_items,
    query_trash_items,
    record_play_session, restore_trash_items,
    save_png_data_url,
    BackupDiffEntry,
    CsvImportReport, NewCuratorItemInput, PlaySessionRow, RemoteCatalogHit,
    TrashItem,
};
use chrono::Utc;
use rusqlite::Connection;
use serde::Serialize;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Instant;
use tokio_util::sync::CancellationToken;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{
    AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, Position, RunEvent, Size, State,
    WebviewWindowBuilder,
};
use tauri_plugin_updater::UpdaterExt;

struct ActiveCompanionTracker {
    work_id: i64,
    work_title: String,
    exe_path: String,
    pid: u32,
    started_instant: Instant,
    started_iso: String,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct ActiveCompanionInfo {
    work_id: i64,
    work_title: String,
    exe_path: String,
    pid: u32,
    elapsed_seconds: u64,
    started_at: String,
}

struct PendingUpdaterPayload {
    update: tauri_plugin_updater::Update,
    downloaded_bytes: Option<Vec<u8>>,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct DesktopUpdaterCheckResult {
    available: bool,
    current_version: String,
    version: Option<String>,
    notes: Option<String>,
    pub_date: Option<String>,
    downloaded: bool,
    endpoint: String,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct DesktopUpdaterProgress {
    downloaded: u64,
    total: Option<u64>,
    percent: Option<f64>,
    phase: String,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct DesktopUpdaterDownloadResult {
    version: String,
    total_bytes: u64,
}

#[derive(Clone, Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct AgentPillSnapshot {
    status: String,
    title: String,
    detail: String,
    pending_proposal_count: usize,
    can_stop: bool,
}

impl Default for AgentPillSnapshot {
    fn default() -> Self {
        Self {
            status: "idle".to_string(),
            title: "AI 助手".to_string(),
            detail: String::new(),
            pending_proposal_count: 0,
            can_stop: false,
        }
    }
}

struct StudioState {
    studio_data_dir: PathBuf,
    appdata_roaming_dir: PathBuf,
    sync_db: Arc<Mutex<Connection>>,
    local_db: Arc<Mutex<Connection>>,
    media_server: LocalMediaServer,
    active_companion: Mutex<Option<ActiveCompanionTracker>>,
    pending_update: Mutex<Option<PendingUpdaterPayload>>,
    bangumi_oauth: tokio::sync::Mutex<Option<bangumi_callback::PendingBangumiOAuth>>,
    agent_runs: Arc<Mutex<HashMap<String, CancellationToken>>>,
    explicit_quit: AtomicBool,
    minimize_to_tray: AtomicBool,
    agent_pill_snapshot: Mutex<AgentPillSnapshot>,
    agent_pill_pos: Mutex<Option<(i32, i32)>>,
    agent_is_floating: AtomicBool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct StudioBootstrap {
    studio_data_dir: String,
    media_base_url: String,
    legacy_discovery: LegacyDiscovery,
    items: Vec<CuratorItem>,
    vault_roots: Vec<VaultRootRow>,
    active_companion: Option<ActiveCompanionInfo>,
}

fn map_err<E: std::fmt::Display>(err: E) -> String {
    err.to_string()
}

fn snapshot_companion(state: &StudioState) -> Option<ActiveCompanionInfo> {
    let guard = state.active_companion.lock().ok()?;
    guard.as_ref().map(|c| ActiveCompanionInfo {
        work_id: c.work_id,
        work_title: c.work_title.clone(),
        exe_path: c.exe_path.clone(),
        pid: c.pid,
        elapsed_seconds: c.started_instant.elapsed().as_secs(),
        started_at: c.started_iso.clone(),
    })
}

#[tauri::command]
fn studio_bootstrap(state: State<'_, StudioState>) -> Result<StudioBootstrap, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    let items = query_curator_items(&sync_conn, &local_conn).map_err(map_err)?;
    let vault_roots = list_vault_roots(&local_conn).map_err(map_err)?;
    let legacy_discovery = discover_legacy_electron_data(&state.appdata_roaming_dir);
    let active_companion = snapshot_companion(&state);

    Ok(StudioBootstrap {
        studio_data_dir: state.studio_data_dir.to_string_lossy().into_owned(),
        media_base_url: state.media_server.base_url(),
        legacy_discovery,
        items,
        vault_roots,
        active_companion,
    })
}

#[tauri::command]
fn collection_batch(state:State<'_,StudioState>,jobs:Vec<animeow_core::collection_batch::Job>) -> Result<Vec<animeow_core::collection_batch::Receipt>,String> {
    let mut sync=state.sync_db.lock().map_err(|_|"本地数据正忙，请稍后重试")?;
    let local=state.local_db.lock().map_err(|_|"本地数据正忙，请稍后重试")?;
    animeow_core::collection_batch::apply(&mut sync,&local,jobs).map_err(map_err)
}

#[tauri::command]
fn curator_list(state: State<'_, StudioState>) -> Result<Vec<CuratorItem>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    query_curator_items(&sync_conn, &local_conn).map_err(map_err)
}

#[tauri::command]
fn curator_create_item(
    state: State<'_, StudioState>,
    input: NewCuratorItemInput,
) -> Result<i64, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    create_curator_item(&sync_conn, &input).map_err(map_err)
}

#[tauri::command]
fn curator_update_anime_progress_guarded(
    state: State<'_, StudioState>,
    patch: CellPatch,
    expected_progress: i64,
    expected_status: String,
    expected_title: String,
    remove_record: Option<i64>,
) -> Result<animeow_core::repository::GuardedAnimeProgressResult, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    animeow_core::repository::apply_video_progress(
        &mut sync_conn, &patch, expected_progress, &expected_status, &expected_title, remove_record,
    ).map_err(map_err)
}

#[tauri::command]
fn curator_update_cell(state: State<'_, StudioState>, patch: CellPatch) -> Result<Option<i64>, String> {
    let inserted_watch_record_id = {
        let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
        update_curator_cell_returning_watch_record(&sync_conn, &patch).map_err(map_err)?
    };
    if let Ok(local) = state.local_db.lock() {
        let mark = |field: &str| {
            let _ = animeow_core::agent::storage::record_work_field_source(
                &local,
                &patch.kind,
                patch.id,
                field,
                "user",
            );
        };
        if patch.cover_url.is_some() { mark("cover"); }
        if patch.release_date.is_some() { mark("release_date"); }
        if patch.tags.is_some() { mark("tags"); }
        if patch.synopsis.is_some() { mark("summary"); }
        if patch.studio_or_circle.is_some() { mark("studio"); }
        if patch.media_format.is_some() { mark("mediaFormat"); }
        if patch.progress_total.is_some() { mark("total_episodes"); }
        if patch.original_title.is_some() { mark("original_title"); }
        if let Some(rt) = patch.raw_rating {
            if rt > 0 {
                mark("personal_score");
            } else {
                let _ = animeow_core::agent::storage::delete_work_field_source(
                    &local,
                    &patch.kind,
                    patch.id,
                    "personal_score",
                );
            }
        }
    }
    Ok(inserted_watch_record_id)
}

#[tauri::command]
fn curator_batch_status(
    state: State<'_, StudioState>,
    targets: Vec<(String, i64)>,
    status: String,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    batch_update_status(&mut sync_conn, &targets, &status).map_err(map_err)
}

#[tauri::command]
async fn catalog_search_bangumi(
    state: State<'_, StudioState>,
    keyword: String,
    kind: String,
) -> Result<Vec<RemoteCatalogHit>, String> {
    let dir = state.studio_data_dir.clone();
    search_bangumi_via_server_first(&dir, &keyword, &kind)
        .await
        .map_err(map_err)
}

#[tauri::command]
async fn catalog_fetch_bangumi_subject(
    state: State<'_, StudioState>,
    input: String,
) -> Result<animeow_core::cloud::RemoteSubjectDetail, String> {
    let id = normalize_external_id(ExternalSource::Bangumi, &input).map_err(map_err)?;
    animeow_core::cloud::fetch_bangumi_subject_detail_via_server_first(&state.studio_data_dir, &id)
        .await.map_err(map_err)
}

#[tauri::command]
async fn work_update_external_binding(
    state: State<'_, StudioState>,
    request: ExternalBindingRequest,
    candidate: Option<RemoteCatalogHit>,
) -> Result<Option<String>, String> {
    use animeow_core::cloud::{fetch_bangumi_subject_detail_via_server_first, resolve_remote_cover_by_policy, RemoteSubjectDetail};

    let mut metadata = match (&request.external_id, &request.mode, request.source) {
        (Some(input), mode, source) if !matches!(mode, BindingMode::None) => {
            let id = normalize_external_id(source, input).map_err(map_err)?;
            match source {
                ExternalSource::Bangumi => Some(fetch_bangumi_subject_detail_via_server_first(&state.studio_data_dir, &id).await.map_err(map_err)?),
                _ => candidate.filter(|hit| hit.external_id == id && hit.kind == request.kind).map(|hit| RemoteSubjectDetail {
                    external_source: hit.external_source,
                    external_id: hit.external_id,
                    title: Some(hit.title),
                    title_cn: None,
                    original_title: Some(hit.original_title),
                    cover_url: Some(hit.cover_url),
                    cover_thumb_url: None,
                    release_date: Some(hit.release_date),
                    total_episodes: None,
                    summary: Some(hit.synopsis),
                    studio: Some(hit.studio_or_circle),
                    media_format: None,
                    tags: Vec::new(),
                    public_score: hit.public_score,
                }),
            }
        }
        _ => None,
    };
    if let Some(detail) = &mut metadata {
        let policy = {
            let local = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
            agent_get_policy_core(&local).map_err(map_err)?
        };
        if policy.filter_metadata_tags {
            detail.tags = animeow_core::agent::tools_write::filter_metadata_tags_for_rehydrate(
                &detail.tags, detail.title.as_deref().unwrap_or_default(), detail.studio.as_deref(),
            ).0;
        }
        let selected = !matches!(request.mode, BindingMode::OverwriteSelected)
            || request.fields.iter().any(|field| field == "cover_url");
        if let Some(cover) = detail.cover_url.as_deref().filter(|cover| selected && !cover.trim().is_empty()) {
            detail.cover_url = Some(resolve_remote_cover_by_policy(
                &state.studio_data_dir, Some(&state.local_db), cover, &detail.external_id,
                &policy.cover_storage_policy,
            ).await?.url);
        }
    }
    let mut sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let mut local = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    update_work_external_binding(&mut sync, &mut local, &request, metadata.as_ref()).map_err(map_err)
}

#[tauri::command]
fn legacy_import_copy(state: State<'_, StudioState>) -> Result<LegacyImportReport, String> {
    let discovery = discover_legacy_electron_data(&state.appdata_roaming_dir);
    if !discovery.database_exists {
        return Err("未检测到可用的旧版 Electron 资料库".into());
    }
    let source_dir = PathBuf::from(&discovery.effective_data_dir);

    let mut sync_guard = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let placeholder = Connection::open_in_memory().map_err(map_err)?;
    let old_conn = std::mem::replace(&mut *sync_guard, placeholder);
    drop(old_conn);

    let report = import_legacy_electron_copy(&source_dir, &state.studio_data_dir);
    let reopened = init_sync_db(&state.studio_data_dir.join("animeow.db")).map_err(map_err)?;
    *sync_guard = reopened;
    state
        .media_server
        .set_covers_root(state.studio_data_dir.join("covers"));

    report.map_err(map_err)
}

#[tauri::command]
async fn backup_inspect(
    state: State<'_, StudioState>,
    zip_path: String,
) -> Result<BackupSummary, String> {
    let dir = state.studio_data_dir.clone();
    tokio::task::spawn_blocking(move || {
        let paths = BackupPaths::from_studio_root(&dir);
        inspect_native_backup(Path::new(&zip_path), &paths).map_err(map_err)
    })
    .await
    .map_err(|e| format!("后台任务执行失败：{e}"))?
}

#[tauri::command]
async fn backup_preview_diff(
    state: State<'_, StudioState>,
    zip_path: String,
) -> Result<Vec<BackupDiffEntry>, String> {
    let sync_db = Arc::clone(&state.sync_db);
    tokio::task::spawn_blocking(move || {
        let sync_conn = sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
        preview_backup_diff(&sync_conn, Path::new(&zip_path)).map_err(map_err)
    })
    .await
    .map_err(|e| format!("后台任务执行失败：{e}"))?
}

#[tauri::command]
fn backup_revision(state:State<'_,StudioState>)->Result<String,String>{
    let db=state.sync_db.lock().map_err(|_|"本地数据正忙，请稍后重试")?;
    backup_guard(&db)
}
fn backup_guard(db:&rusqlite::Connection)->Result<String,String>{
    db.query_row("SELECT total_changes(),data_version FROM pragma_data_version",[],|r| Ok(format!("{}:{}",r.get::<_,i64>(0)?,r.get::<_,i64>(1)?))).map_err(|e|e.to_string())
}

#[tauri::command]
async fn backup_restore(
    state: State<'_, StudioState>,
    zip_path: String,
    strategy: RestoreStrategy,
    revision: String, fingerprint:String, owner:Option<i64>,
    item_decisions: Option<std::collections::HashMap<String, MergeItemDecision>>,
) -> Result<RestoreResult, String> {
    let dir = state.studio_data_dir.clone();
    let sync_db = Arc::clone(&state.sync_db);
    let local_db = Arc::clone(&state.local_db);
    let decisions = item_decisions.unwrap_or_default();
    tokio::task::spawn_blocking(move || {
        let paths = BackupPaths::from_studio_root(&dir);
        let result = {
            let mut sync_conn = sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
            if revision!=backup_guard(&sync_conn)? {return Err("预览后本机内容已变化，请重新对比".into())}
            let checked=inspect_native_backup(Path::new(&zip_path),&paths).map_err(map_err)?;
            if checked.fingerprint_matches==Some(false)||checked.data_fingerprint!=fingerprint{
                return Err("备份内容已变化，请重新选择并核对".into())
            }
            if owner.is_some()&&load_cloud_session(&dir).map_err(map_err)?.map(|s|s.user_id)!=owner{
                return Err("当前账号与预览时不一致，请重新下载备份".into())
            }
            restore_native_backup_with_decisions(
                &mut sync_conn,
                Path::new(&zip_path),
                &paths,
                RestoreSelection::default(),
                strategy,
                &decisions,
            )
            .map_err(map_err)?
        };
        // 覆盖恢复会替换整份主库，立刻将尚未执行的 AI 提案标记为已过期，防止误点旧提案写错恢复后的条目
        if matches!(strategy, RestoreStrategy::Replace) {
            if let Ok(local) = local_db.lock() {
                if let Err(err) = invalidate_pending_proposals_on_overwrite(&local) {
                    eprintln!("[backup] 失效旧提案失败：{err}");
                }
                if let Err(err) =
                    animeow_core::title_align::invalidate_title_align_batches_on_overwrite(&local)
                {
                    eprintln!("[backup] 失效旧标题对齐批次失败：{err}");
                }
            }
        }
        Ok(result)
    })
    .await
    .map_err(|e| format!("后台任务执行失败：{e}"))?
}

#[tauri::command]
fn backup_export(
    state: State<'_, StudioState>,
    output_path: String,
    include_covers: bool,
) -> Result<BackupSummary, String> {
    let paths = BackupPaths::from_studio_root(&state.studio_data_dir);
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    export_native_backup(
        &sync_conn,
        Path::new(&output_path),
        &paths,
        include_covers,
        true,
    )
    .map_err(map_err)
}

#[tauri::command]
fn vault_mount_scan(
    state: State<'_, StudioState>,
    dir_path: String,
    media_kind: String,
) -> Result<VaultRootRow, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let mut local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    mount_and_scan_vault(&sync_conn, &mut local_conn, Path::new(&dir_path), &media_kind)
        .map_err(map_err)
}

#[tauri::command]
fn vault_list_files(
    state: State<'_, StudioState>,
    bound_kind: Option<String>,
    bound_work_id: Option<i64>,
) -> Result<Vec<VaultFileRow>, String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    list_vault_files(&local_conn, bound_kind.as_deref(), bound_work_id).map_err(map_err)
}

#[tauri::command]
fn vault_bind_file(
    state: State<'_, StudioState>,
    vault_file_id: i64,
    bound_kind: Option<String>,
    bound_work_id: Option<i64>,
) -> Result<(), String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    bind_vault_file(
        &local_conn,
        vault_file_id,
        bound_kind.as_deref(),
        bound_work_id,
    )
    .map_err(map_err)
}

#[tauri::command]
fn player_open_local(
    state: State<'_, StudioState>,
    file_path: String,
    subtitle_path: Option<String>,
    script_path: Option<String>,
) -> Result<LocalPlaybackTicket, String> {
    let media = Path::new(&file_path);
    let sub = subtitle_path.as_deref().map(Path::new);
    let scr = script_path.as_deref().map(Path::new);
    state
        .media_server
        .register_file(media, sub, scr)
        .map_err(map_err)
}

#[tauri::command]
fn player_open_external(file_path: String, reveal_in_folder: bool) -> Result<(), String> {
    let target = Path::new(&file_path);
    if !target.exists() {
        return Err(format!("本机文件不存在：{file_path}"));
    }
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        if reveal_in_folder {
            std::process::Command::new("explorer.exe")
                .arg(format!("/select,{}", target.display()))
                .creation_flags(CREATE_NO_WINDOW)
                .spawn()
                .map_err(map_err)?;
        } else {
            std::process::Command::new("cmd.exe")
                .args(["/C", "start", "", &file_path])
                .creation_flags(CREATE_NO_WINDOW)
                .spawn()
                .map_err(map_err)?;
        }
    }
    Ok(())
}

#[tauri::command]
fn companion_launch_game(
    app: AppHandle,
    state: State<'_, StudioState>,
    work_id: i64,
    work_title: String,
    exe_path: String,
) -> Result<ActiveCompanionInfo, String> {
    let target = Path::new(&exe_path);
    if !target.is_file() {
        return Err("指定的游戏启动器文件不存在，请检查本机路径".into());
    }
    {
        let active_guard = state.active_companion.lock().map_err(|_| "伴侣状态锁失败")?;
        if let Some(existing) = active_guard.as_ref() {
            return Err(format!("当前已有游戏「{}」正在后台计时中", existing.work_title));
        }
    }

    let mut cmd = std::process::Command::new(target);
    if let Some(parent) = target.parent() {
        cmd.current_dir(parent);
    }
    let mut child = cmd.spawn().map_err(|e| format!("启动游戏进程失败：{e}"))?;
    let pid = child.id();
    let started_iso = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    let started_instant = Instant::now();

    let info = ActiveCompanionInfo {
        work_id,
        work_title: work_title.clone(),
        exe_path: exe_path.clone(),
        pid,
        elapsed_seconds: 0,
        started_at: started_iso.clone(),
    };

    {
        let mut active_guard = state.active_companion.lock().map_err(|_| "伴侣状态锁失败")?;
        *active_guard = Some(ActiveCompanionTracker {
            work_id,
            work_title,
            exe_path: exe_path.clone(),
            pid,
            started_instant,
            started_iso: started_iso.clone(),
        });
    }

    let app_clone = app.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let _ = child.wait();
        let duration_secs = started_instant.elapsed().as_secs() as i64;
        let ended_iso = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
        if let Some(st) = app_clone.try_state::<StudioState>() {
            if let (Ok(sync_conn), Ok(local_conn)) = (st.sync_db.lock(), st.local_db.lock()) {
                let _ = record_play_session(
                    &sync_conn,
                    &local_conn,
                    "game",
                    work_id,
                    Some(&exe_path),
                    &started_iso,
                    &ended_iso,
                    duration_secs.max(1),
                    Some("进程伴侣自动归档"),
                );
            }
            if let Ok(mut guard) = st.active_companion.lock() {
                *guard = None;
            }
        }
    });

    Ok(info)
}

#[tauri::command]
fn companion_status(state: State<'_, StudioState>) -> Result<Option<ActiveCompanionInfo>, String> {
    Ok(snapshot_companion(&state))
}

#[tauri::command]
fn companion_list_sessions(state: State<'_, StudioState>) -> Result<Vec<PlaySessionRow>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    list_play_sessions(&sync_conn, &local_conn).map_err(map_err)
}

#[tauri::command]
async fn reader_unpack(request: tauri::ipc::Request<'_>) -> Result<serde_json::Value,String> {
    let tauri::ipc::InvokeBody::Raw(data)=request.body() else {return Err("请选择电子书".into())};
    let bytes=data.clone();
    tauri::async_runtime::spawn_blocking(move||animeow_core::reader::unpack(&bytes).map_err(map_err)).await.map_err(|e|e.to_string())?
}

#[tauri::command]
async fn reader_online(query:String,book:Option<String>,file:Option<String>,edition:Option<String>) -> Result<serde_json::Value,String> {
    animeow_core::reader::online(query,book,file,edition).await.map_err(map_err)
}

#[tauri::command]
fn reader_position(state:State<'_,StudioState>,id:i64,update:Option<serde_json::Value>) -> Result<serde_json::Value,String> {
    let mut db=state.sync_db.lock().map_err(|_|"本地数据正忙，请稍后重试")?;
    animeow_core::reader::position(&mut db,id,update).map_err(map_err)
}

#[tauri::command]
fn rewatch_rounds(
    state: State<'_, StudioState>, anime_id:i64, last_id:Option<String>,
    action:Option<animeow_core::rewatch::Action>, episode:Option<i64>,
) -> Result<Vec<animeow_core::rewatch::Round>, String> {
    let mut db=state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    match action {
        Some(action) => animeow_core::rewatch::append(&mut db,anime_id,last_id,action,episode),
        None => animeow_core::rewatch::list(&db,anime_id),
    }.map_err(map_err)
}

#[tauri::command]
fn watch_records_list(
    state: State<'_, StudioState>,
    anime_id: Option<i64>,
) -> Result<Vec<WatchRecordRow>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let mut records=list_watch_records(&sync_conn, anime_id).map_err(map_err)?;
    if anime_id.is_none() {
        records.extend(animeow_core::rewatch::calendar(&sync_conn).map_err(map_err)?);
        records.sort_by(|a,b| b.normalized_date.cmp(&a.normalized_date));
    }
    Ok(records)
}

#[tauri::command]
fn watch_records_change_date(
    state: State<'_, StudioState>,
    input: ChangeWatchRecordDateInput,
) -> Result<WatchRecordRow, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    change_watch_record_date(&mut sync_conn, &input).map_err(map_err)
}

#[tauri::command]
fn watch_records_backfill(
    state: State<'_, StudioState>,
    input: BackfillWatchRecordsInput,
) -> Result<BackfillWatchRecordsResult, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    backfill_watch_records(&mut sync_conn, &input).map_err(map_err)
}

#[tauri::command]
fn watch_records_undo_backfill(
    state: State<'_, StudioState>,
    input: UndoBackfillWatchRecordsInput,
) -> Result<bool, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    undo_backfill_watch_records(&mut sync_conn, &input).map_err(map_err)
}

#[tauri::command]
fn watch_records_delete(
    state: State<'_, StudioState>,
    record_id: i64,
    expected: Option<WatchRecordRow>,
) -> Result<bool, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    if let Some(row)=expected {
        if row.id != record_id { return Err("记录已变化".into()); }
        return animeow_core::watch_records::delete_confirmed(&mut sync_conn,&row).map_err(map_err);
    }
    delete_watch_record(&mut sync_conn, record_id).map_err(map_err)
}

#[tauri::command]
fn review_export_markdown(output_path: String, content: String) -> Result<(), String> {
    if let Some(parent) = Path::new(&output_path).parent() {
        std::fs::create_dir_all(parent).map_err(map_err)?;
    }
    std::fs::write(&output_path, content).map_err(map_err)
}

#[tauri::command]
fn curator_soft_delete(
    state: State<'_, StudioState>,
    kind: String,
    id: i64,
) -> Result<(), String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    soft_delete_curator_item(&sync_conn, &kind, id).map_err(map_err)
}

#[tauri::command]
fn curator_export_csv(
    state: State<'_, StudioState>,
    output_path: String,
) -> Result<usize, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    let items = query_curator_items(&sync_conn, &local_conn).map_err(map_err)?;
    export_curator_csv(Path::new(&output_path), &items).map_err(map_err)
}

#[tauri::command]
fn agent_library_result(
    state: State<'_, StudioState>,
    result_id: String,
    offset: usize,
) -> Result<serde_json::Value, String> {
    let local = state.local_db.lock().map_err(|_| "本地数据暂不可用")?;
    let items = load_library_result(&local, &result_id, None).map_err(map_err)?;
    let rows: Vec<_> = items.iter().skip(offset).take(30).map(library_item_summary).collect();
    Ok(serde_json::json!({ "total": items.len(), "items": rows }))
}

#[tauri::command]
fn agent_export_library_result(
    state: State<'_, StudioState>,
    result_id: String,
    output_path: String,
) -> Result<usize, String> {
    let items = {
        let local = state.local_db.lock().map_err(|_| "本地数据暂不可用")?;
        load_library_result(&local, &result_id, None).map_err(map_err)?
    };
    export_curator_csv(Path::new(&output_path), &items).map_err(map_err)
}

#[tauri::command]
async fn catalog_search_vndb(
    state: State<'_, StudioState>,
    keyword: String,
    direct: Option<bool>,
) -> Result<Vec<RemoteCatalogHit>, String> {
    if let Some(direct) = direct {
        let query = if direct {
            normalize_external_id(ExternalSource::Vndb, &keyword).map_err(map_err)?
        } else {
            keyword.trim().to_owned()
        };
        return animeow_core::cloud::search_vndb_catalog(&query, direct).await.map_err(map_err);
    }
    let dir = state.studio_data_dir.clone();
    search_vndb_and_cloud_games(&dir, &keyword)
        .await
        .map_err(map_err)
}

#[tauri::command]
async fn catalog_lookup_dlsite(
    state: State<'_, StudioState>,
    input: String,
) -> Result<Vec<RemoteCatalogHit>, String> {
    let dir = state.studio_data_dir.clone();
    lookup_dlsite_audio_catalog(&dir, &input)
        .await
        .map_err(map_err)
}

#[tauri::command]
fn capture_save(
    state: State<'_, StudioState>,
    work_kind: String,
    work_id: i64,
    work_title: String,
    note: String,
    episode_hint: Option<i64>,
    image_base64: Option<String>,
    append_to_memo: bool,
) -> Result<LocalCaptureRow, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    save_local_capture(
        &state.studio_data_dir,
        &sync_conn,
        &local_conn,
        &work_kind,
        work_id,
        &work_title,
        &note,
        episode_hint,
        image_base64.as_deref(),
        append_to_memo,
    )
    .map_err(map_err)
}

#[tauri::command]
fn capture_list(
    state: State<'_, StudioState>,
    work_kind: Option<String>,
    work_id: Option<i64>,
) -> Result<Vec<LocalCaptureRow>, String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    list_local_captures(&local_conn, work_kind.as_deref(), work_id).map_err(map_err)
}

#[tauri::command]
fn capture_delete(state: State<'_, StudioState>, capture_id: i64) -> Result<(), String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    delete_local_capture(&state.studio_data_dir, &local_conn, capture_id).map_err(map_err)
}

#[tauri::command]
fn work_query_references(
    state: State<'_, StudioState>,
    work_kind: String,
    work_id: i64,
) -> Result<WorkReferenceBundle, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    query_work_reference_bundle(&sync_conn, &local_conn, &work_kind, work_id).map_err(map_err)
}

#[tauri::command]
fn companion_bind_launcher(
    state: State<'_, StudioState>,
    work_id: i64,
    exe_path: String,
) -> Result<(), String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    bind_game_launcher(&local_conn, work_id, &exe_path).map_err(map_err)
}

#[tauri::command]
fn companion_list_launchers(
    state: State<'_, StudioState>,
) -> Result<HashMap<i64, String>, String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    list_game_launchers(&local_conn).map_err(map_err)
}

#[tauri::command]
fn companion_scan_external_players(
    state: State<'_, StudioState>,
) -> Result<Vec<ExternalPlayerDetection>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    scan_external_players(&sync_conn).map_err(map_err)
}

#[tauri::command]
fn tier_list_get(state: State<'_, StudioState>) -> Result<Vec<TierListEntry>, String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    list_tier_entries(&local_conn).map_err(map_err)
}

#[tauri::command]
fn tier_list_save(
    state: State<'_, StudioState>,
    work_kind: String,
    work_id: i64,
    tier: Option<String>,
    sort_order: i64,
) -> Result<(), String> {
    let local_conn = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败")?;
    save_tier_entry(&local_conn, &work_kind, work_id, tier.as_deref(), sort_order).map_err(map_err)
}

#[tauri::command]
fn cloud_get_config(state: State<'_, StudioState>) -> CloudEndpointConfig {
    load_cloud_endpoint_config(&state.studio_data_dir)
}

#[tauri::command]
async fn cloud_set_config(
    state: State<'_, StudioState>,
    api_base: String,
) -> Result<CloudEndpointConfig, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let config = save_cloud_endpoint_config(&state.studio_data_dir, &api_base).map_err(map_err)?;
    *pending = None;
    Ok(config)
}

#[tauri::command]
fn playback_portable_history(state: State<'_, StudioState>) -> Result<Vec<animeow_core::playback_history::PortablePlaybackRow>, String> {
    let conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    animeow_core::playback_history::playback_history(&conn, &BackupPaths::from_studio_root(&state.studio_data_dir))
        .map_err(map_err)
}

#[tauri::command]
fn playback_save_portable_history(
    state: State<'_, StudioState>,
    input: animeow_core::playback_history::SavePortablePlayback,
) -> Result<(), String> {
    let conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    animeow_core::playback_history::save_playback_checkpoint(&conn, &BackupPaths::from_studio_root(&state.studio_data_dir), input)
        .map_err(map_err)
}

#[tauri::command]
async fn cloud_playback_discussion(
    state: State<'_, StudioState>,
    request: animeow_core::cloud::PlaybackDiscussionRequest,
) -> Result<serde_json::Value, String> {
    animeow_core::cloud::cloud_playback_discussion(&state.studio_data_dir, request)
        .await
        .map_err(map_err)
}

#[tauri::command]
fn cloud_session_status(state: State<'_, StudioState>) -> Result<PublicCloudSessionInfo, String> {
    match load_cloud_session(&state.studio_data_dir).map_err(map_err)? {
        Some(s) => Ok(PublicCloudSessionInfo::from_stored(&s)),
        None => Ok(PublicCloudSessionInfo::logged_out()),
    }
}

#[tauri::command]
async fn cloud_session_refresh(
    state: State<'_, StudioState>,
) -> Result<PublicCloudSessionInfo, String> {
    let _guard = state.bangumi_oauth.lock().await;
    let dir = state.studio_data_dir.clone();
    cloud_refresh_session_profile(&dir).await.map_err(map_err)
}

#[tauri::command]
async fn cloud_login(
    state: State<'_, StudioState>,
    username: String,
    password: String,
) -> Result<PublicCloudSessionInfo, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let session = cloud_login_password(&state.studio_data_dir, &username, &password)
        .await
        .map_err(map_err)?;
    *pending = None;
    Ok(session)
}

#[tauri::command]
async fn cloud_register(
    state: State<'_, StudioState>,
    username: String,
    password: String,
) -> Result<PublicCloudSessionInfo, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let dir = state.studio_data_dir.clone();
    let roaming = state.appdata_roaming_dir.clone();
    let dev_id = ensure_device_registration_id(&dir, Some(&roaming)).map_err(map_err)?;
    let session = cloud_register_account(&dir, &username, &password, &dev_id)
        .await
        .map_err(map_err)?;
    *pending = None;
    Ok(session)
}

#[tauri::command]
async fn cloud_device_auth(
    state: State<'_, StudioState>,
) -> Result<PublicCloudSessionInfo, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let dir = state.studio_data_dir.clone();
    let roaming = state.appdata_roaming_dir.clone();
    let dev_id = ensure_device_registration_id(&dir, Some(&roaming)).map_err(map_err)?;
    let session = cloud_login_device(&dir, &dev_id).await.map_err(map_err)?;
    *pending = None;
    Ok(session)
}

#[tauri::command]
async fn cloud_logout(state: State<'_, StudioState>) -> Result<(), String> {
    let mut pending = state.bangumi_oauth.lock().await;
    clear_cloud_session(&state.studio_data_dir).map_err(map_err)?;
    *pending = None;
    Ok(())
}

#[tauri::command]
async fn cloud_backups_list(
    state: State<'_, StudioState>,
) -> Result<Vec<CloudBackupRow>, String> {
    let dir = state.studio_data_dir.clone();
    cloud_list_backups(&dir).await.map_err(map_err)
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct CloudBackupUploadOutcome {
    #[serde(flatten)]
    backup: CloudBackupRow,
    cover_count: usize,
    covers_dropped_due_to_size: bool,
    requested_include_covers: bool,
}

#[tauri::command]
async fn cloud_backups_upload(
    state: State<'_, StudioState>,
    include_covers: bool,
) -> Result<CloudBackupUploadOutcome, String> {
    let dir = state.studio_data_dir.clone();
    let roaming = state.appdata_roaming_dir.clone();
    let dev_id = ensure_device_registration_id(&dir, Some(&roaming)).map_err(map_err)?;
    let staging_dir = dir.join("cloud_staging");
    std::fs::create_dir_all(&staging_dir).map_err(map_err)?;
    let out_zip = staging_dir.join(format!(
        "AniMeow_Studio_{}.animeow.zip",
        Utc::now().format("%Y%m%d_%H%M%S")
    ));
    let (actual_cover_count, covers_dropped_due_to_size) = {
        // 后端 USER_BACKUP_MAX_BYTES 默认 30 MiB，这里取 28 MiB 给 JSON/Base64 留足余量
        const MAX_CLOUD_BACKUP_BYTES: u64 = 28 * 1024 * 1024;
        let paths = BackupPaths::from_studio_root(&dir);
        let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
        let mut summary = export_native_backup_with_options(
            &sync_conn,
            &out_zip,
            &paths,
            include_covers,
            false,
            true,
        )
        .map_err(map_err)?;
        let mut dropped = false;
        if include_covers {
            if let Ok(meta) = std::fs::metadata(&out_zip) {
                if meta.len() > MAX_CLOUD_BACKUP_BYTES {
                    let _ = std::fs::remove_file(&out_zip);
                    summary = export_native_backup_with_options(
                        &sync_conn,
                        &out_zip,
                        &paths,
                        false,
                        false,
                        true,
                    )
                    .map_err(map_err)?;
                    dropped = true;
                }
            }
        }
        (summary.cover_count, dropped)
    };
    let result = cloud_upload_backup_file(&dir, &out_zip, &dev_id)
        .await
        .map_err(map_err);
    let _ = std::fs::remove_file(&out_zip);
    let backup = result?;
    Ok(CloudBackupUploadOutcome {
        backup,
        cover_count: actual_cover_count,
        covers_dropped_due_to_size,
        requested_include_covers: include_covers,
    })
}

#[tauri::command]
fn import_custom_cover(
    state: State<'_, StudioState>,
    source_path: String,
) -> Result<String, String> {
    let paths = BackupPaths::from_studio_root(&state.studio_data_dir);
    animeow_core::backup::import_local_custom_cover(&paths.covers_root, Path::new(&source_path))
        .map_err(map_err)
}

#[tauri::command]
async fn cloud_backups_download(
    state: State<'_, StudioState>,
    backup_id: i64,
    expected_hash: Option<String>,
) -> Result<String, String> {
    let dir = state.studio_data_dir.clone();
    cloud_download_backup_to_staging(&dir, backup_id, expected_hash.as_deref())
        .await
        .map_err(map_err)
}

#[tauri::command]
async fn cloud_backups_delete(
    state: State<'_, StudioState>,
    backup_id: i64,
) -> Result<(), String> {
    let dir = state.studio_data_dir.clone();
    cloud_delete_backup(&dir, backup_id).await.map_err(map_err)
}

#[tauri::command]
async fn cloud_publish_review(
    state: State<'_, StudioState>,
    headline: String,
    work_title: String,
    carrier_label: String,
    personal_score: Option<f64>,
    spoiler_warning: bool,
    review_markdown: String,
) -> Result<CommunityPublishResult, String> {
    let dir = state.studio_data_dir.clone();
    cloud_publish_review_post(
        &dir,
        &headline,
        &work_title,
        &carrier_label,
        personal_score,
        spoiler_warning,
        &review_markdown,
    )
    .await
    .map_err(map_err)
}

#[tauri::command]
async fn bangumi_oauth_start(
    state: State<'_, StudioState>,
) -> Result<BangumiAuthorizeStart, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let session = load_cloud_session(&state.studio_data_dir)
        .map_err(map_err)?
        .ok_or("请先登录追番喵账号")?;
    #[cfg(windows)]
    bangumi_callback::register_protocol().map_err(|error| {
        eprintln!("无法注册 AniMeow 授权回调：{error}");
        "无法设置浏览器返回追番喵，请重新打开追番喵后再试".to_string()
    })?;
    let start = bangumi_start_authorize(&state.studio_data_dir).await.map_err(map_err)?;
    *pending = Some(bangumi_callback::PendingBangumiOAuth {
        state: start.state.clone(),
        user_id: session.user_id,
    });
    Ok(start)
}

#[tauri::command]
async fn bangumi_oauth_complete(
    state: State<'_, StudioState>,
    callback_or_ticket: String,
    expected_state: Option<String>,
) -> Result<PublicCloudSessionInfo, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let session = bangumi_complete_oauth(
        &state.studio_data_dir,
        &callback_or_ticket,
        expected_state.as_deref(),
    )
    .await
    .map_err(map_err)?;
    *pending = None;
    Ok(session)
}

#[tauri::command]
async fn bangumi_oauth_unbind(
    state: State<'_, StudioState>,
) -> Result<PublicCloudSessionInfo, String> {
    let mut pending = state.bangumi_oauth.lock().await;
    let session = bangumi_unbind_account(&state.studio_data_dir).await.map_err(map_err)?;
    *pending = None;
    Ok(session)
}

#[tauri::command]
async fn bangumi_sync_preview(
    state: State<'_, StudioState>,
    expected_bangumi_id: i64,
) -> Result<Vec<BangumiDiffRow>, String> {
    let dir = state.studio_data_dir.clone();
    let local_animes = {
        let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
        let mut stmt = sync_conn
            .prepare(
                "SELECT id, title, status, watchedEpisodes, totalEpisodes, rating, externalId
                 FROM animes
                 WHERE deletedAt IS NULL AND subjectType IN ('anime', 'live_action') AND externalSource = 'bangumi'",
            )
            .map_err(map_err)?;
        let rows = stmt
            .query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, i64>(3)?,
                    r.get::<_, i64>(4)?,
                    r.get::<_, Option<i64>>(5)?,
                    r.get::<_, Option<String>>(6)?,
                ))
            })
            .map_err(map_err)?
            .collect::<std::result::Result<Vec<_>, _>>()
            .map_err(map_err)?;
        rows.into_iter().map(|(id,title,status,watched,total,rating,ext)| {
            let fields = animeow_core::cloud::bangumi_fields::snapshot(&sync_conn,id).map_err(map_err)?;
            Ok((id,title,status,watched,total,rating,ext,fields))
        }).collect::<Result<Vec<_>,String>>()?
    };
    bangumi_preview_diff(&dir, local_animes, expected_bangumi_id)
        .await
        .map_err(map_err)
}

#[tauri::command]
fn bangumi_sync_pull(
    state: State<'_, StudioState>,
    rows: Vec<BangumiDiffRow>,
    prefer_remote_on_conflict: bool,
) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    bangumi_apply_pull_to_local(&mut sync_conn, &rows, prefer_remote_on_conflict).map_err(map_err)
}

#[tauri::command]
async fn bangumi_media_read(state:State<'_,StudioState>,kind:i64,account:i64)->Result<Vec<serde_json::Value>,String>{
    animeow_core::cloud::bangumi_media::read(&state.studio_data_dir,kind,account).await.map_err(map_err)
}
#[tauri::command]
async fn bangumi_media_apply(state:State<'_,StudioState>,choice:animeow_core::cloud::bangumi_media::Choice,upload:bool,account:i64)->Result<(),String>{
    let body={
        let mut db=state.sync_db.lock().map_err(|_|"本地数据正忙，请稍后重试")?;
        let local=state.local_db.lock().map_err(|_|"本地数据正忙，请稍后重试")?;
        animeow_core::cloud::bangumi_media::prepare(&mut db,&local,choice,upload,account).map_err(map_err)?
    };
    if let Some(body)=body{animeow_core::cloud::bangumi_media::send(&state.studio_data_dir,body).await.map_err(map_err)?;}
    Ok(())
}

#[tauri::command]
async fn bangumi_sync_fields(state: State<'_, StudioState>, row: BangumiDiffRow, fields: Vec<String>, expected_bangumi_id: i64) -> Result<(), String> {
    let values = {
        let db = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
        animeow_core::cloud::bangumi_fields::selected(&db, &row, &fields).map_err(map_err)?
    };
    animeow_core::cloud::bangumi_fields::upload(&state.studio_data_dir, &row, values, expected_bangumi_id).await.map_err(map_err)
}

#[tauri::command]
async fn bangumi_sync_push_one(
    state: State<'_, StudioState>,
    subject_id: i64,
    local_status: String,
    local_watched_eps: i64,
    local_rating_100: Option<i64>,
    expected_bangumi_id: i64,
) -> Result<(), String> {
    let dir = state.studio_data_dir.clone();
    bangumi_push_local_anime(
        &dir,
        subject_id,
        &local_status,
        local_watched_eps,
        local_rating_100,
        expected_bangumi_id,
    )
    .await
    .map_err(map_err)
}

#[tauri::command]
async fn calendar_fetch_bangumi(
    state: State<'_, StudioState>,
) -> Result<BangumiCalendarResponse, String> {
    let dir = state.studio_data_dir.clone();
    fetch_bangumi_calendar(&dir).await.map_err(map_err)
}

#[tauri::command]
async fn discovery_fetch(
    state: State<'_, StudioState>,
    req: DiscoveryFeedRequest,
) -> Result<DiscoveryPage, String> {
    let dir = state.studio_data_dir.clone();
    fetch_discovery_feed(&dir, req).await.map_err(map_err)
}

#[tauri::command]
fn trash_list(state: State<'_, StudioState>) -> Result<Vec<TrashItem>, String> {
    let sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    query_trash_items(&sync_conn).map_err(map_err)
}

#[tauri::command]
fn trash_restore(state: State<'_, StudioState>, items: Vec<(String, i64)>) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    restore_trash_items(&mut sync_conn, &items).map_err(map_err)
}

#[tauri::command]
fn trash_purge(state: State<'_, StudioState>, items: Vec<(String, i64)>) -> Result<usize, String> {
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    purge_trash_items(&mut sync_conn, &items).map_err(map_err)
}

#[tauri::command]
fn curator_import_csv(
    state: State<'_, StudioState>,
    csv_path: String,
) -> Result<CsvImportReport, String> {
    let content = std::fs::read_to_string(&csv_path)
        .map_err(|e| format!("读取 CSV 文件失败：{e}"))?;
    let mut sync_conn = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试")?;
    import_works_from_csv(&mut sync_conn, &content).map_err(map_err)
}

#[tauri::command]
fn system_save_png_base64(output_path: String, data_url: String) -> Result<(), String> {
    save_png_data_url(Path::new(&output_path), &data_url).map_err(map_err)
}

#[cfg(target_os = "windows")]
fn open_url_windows_shell(url: &str) -> Result<(), String> {
    use std::ffi::c_void;
    use std::os::windows::ffi::OsStrExt;
    use std::ptr::null;

    #[link(name = "shell32")]
    extern "system" {
        fn ShellExecuteW(
            hwnd: *mut c_void,
            lp_operation: *const u16,
            lp_file: *const u16,
            lp_parameters: *const u16,
            lp_directory: *const u16,
            n_show_cmd: i32,
        ) -> isize;
    }

    let to_wide = |s: &str| -> Vec<u16> {
        std::ffi::OsStr::new(s)
            .encode_wide()
            .chain(std::iter::once(0))
            .collect()
    };

    let op = to_wide("open");
    let target = to_wide(url);
    const SW_SHOWNORMAL: i32 = 1;

    // 直接调用 Win32 ShellExecuteW 交给默认浏览器打开完整 URL，
    // 避免 explorer.exe 解析含 & / = / % 的 OAuth 链接失败后退化打开“文档”文件夹。
    let rc = unsafe {
        ShellExecuteW(
            std::ptr::null_mut(),
            op.as_ptr(),
            target.as_ptr(),
            null(),
            null(),
            SW_SHOWNORMAL,
        )
    };
    if rc <= 32 {
        return Err(format!("无法调用系统默认浏览器打开链接（ShellExecuteW={rc}）"));
    }
    Ok(())
}

#[tauri::command]
fn system_open_https_url(url: String) -> Result<(), String> {
    let trimmed = url.trim();
    if !trimmed.starts_with("https://") {
        return Err("安全限制：仅允许在浏览器打开 HTTPS 链接".into());
    }
    #[cfg(target_os = "windows")]
    {
        open_url_windows_shell(trimmed)?;
    }
    Ok(())
}

#[cfg(target_os = "windows")]
const AUTOSTART_REG_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
#[cfg(target_os = "windows")]
const AUTOSTART_REG_VALUE: &str = "AniMeow Studio";

#[tauri::command]
fn system_get_autostart() -> Result<bool, String> {
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let out = std::process::Command::new("reg.exe")
            .args(["query", AUTOSTART_REG_KEY, "/v", AUTOSTART_REG_VALUE])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
            .map_err(map_err)?;
        Ok(out.status.success())
    }
    #[cfg(not(target_os = "windows"))]
    {
        Ok(false)
    }
}

#[tauri::command]
fn system_set_autostart(enabled: bool) -> Result<bool, String> {
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        if enabled {
            let exe = std::env::current_exe().map_err(map_err)?;
            let exe_quoted = format!("\"{}\"", exe.to_string_lossy());
            let out = std::process::Command::new("reg.exe")
                .args([
                    "add",
                    AUTOSTART_REG_KEY,
                    "/v",
                    AUTOSTART_REG_VALUE,
                    "/t",
                    "REG_SZ",
                    "/d",
                    &exe_quoted,
                    "/f",
                ])
                .creation_flags(CREATE_NO_WINDOW)
                .output()
                .map_err(map_err)?;
            if !out.status.success() {
                return Err("写入 Windows 开机自启动注册表项失败".into());
            }
            Ok(true)
        } else {
            let _ = std::process::Command::new("reg.exe")
                .args(["delete", AUTOSTART_REG_KEY, "/v", AUTOSTART_REG_VALUE, "/f"])
                .creation_flags(CREATE_NO_WINDOW)
                .output();
            Ok(false)
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = enabled;
        Ok(false)
    }
}

#[tauri::command]
fn system_set_close_to_tray(
    state: State<'_, StudioState>,
    enabled: bool,
) -> Result<(), String> {
    state.minimize_to_tray.store(enabled, Ordering::SeqCst);
    Ok(())
}

#[tauri::command]
fn settings_get_desktop(state: State<'_, StudioState>) -> Result<Option<serde_json::Value>, String> {
    let paths = BackupPaths::from_studio_root(&state.studio_data_dir);
    load_desktop_settings(&paths).map_err(map_err)
}

#[tauri::command]
fn settings_save_desktop(
    state: State<'_, StudioState>,
    settings: serde_json::Value,
) -> Result<(), String> {
    if let Some(close_to_tray) = settings.get("closeToTray").and_then(|v| v.as_bool()) {
        state.minimize_to_tray.store(close_to_tray, Ordering::SeqCst);
    }
    if let Some(cov_pol) = settings
        .get("coverStoragePolicy")
        .and_then(|v| v.as_str())
        .filter(|s| matches!(*s, "remote" | "local" | "auto"))
    {
        if let Ok(local) = state.local_db.lock() {
            if let Ok(mut cfg) = agent_get_policy_core(&local) {
                cfg.cover_storage_policy = cov_pol.to_string();
                let _ = agent_save_policy_core(&local, cfg);
            }
        }
    }
    let paths = BackupPaths::from_studio_root(&state.studio_data_dir);
    save_desktop_settings(&paths, &settings).map_err(map_err)
}

#[tauri::command]
fn system_get_data_dir_info(
    app: AppHandle,
    state: State<'_, StudioState>,
) -> Result<serde_json::Value, String> {
    Ok(serde_json::json!({
        "dataDir": state.studio_data_dir.to_string_lossy().to_string(),
        "appVersion": app.package_info().version.to_string(),
    }))
}

#[tauri::command]
fn system_open_data_dir(state: State<'_, StudioState>) -> Result<(), String> {
    let dir = state.studio_data_dir.clone();
    std::fs::create_dir_all(&dir).map_err(map_err)?;
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        std::process::Command::new("explorer.exe")
            .arg(&dir)
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map_err(map_err)?;
    }
    Ok(())
}

fn build_desktop_updater(
    app: &AppHandle,
    studio_data_dir: &Path,
) -> Result<(tauri_plugin_updater::Updater, String), String> {
    let cfg = load_cloud_endpoint_config(studio_data_dir);
    let base = cfg.api_base.trim().trim_end_matches('/');
    let endpoint_str = if base.starts_with("https://") || base.starts_with("http://") {
        format!("{base}/api/desktop-updater/latest.json")
    } else {
        "https://www.xunlys.top/api/desktop-updater/latest.json".to_string()
    };

    let mut builder = app.updater_builder();
    if let Ok(parsed) = url::Url::parse(&endpoint_str) {
        if parsed.scheme() == "https" {
            builder = builder.endpoints(vec![parsed]).map_err(map_err)?;
        }
    }
    let updater = builder.build().map_err(map_err)?;
    Ok((updater, endpoint_str))
}

#[tauri::command]
async fn updater_check(
    app: AppHandle,
    state: State<'_, StudioState>,
) -> Result<DesktopUpdaterCheckResult, String> {
    let dir = state.studio_data_dir.clone();
    let current_version = app.package_info().version.to_string();
    let (updater, endpoint) = build_desktop_updater(&app, &dir)?;

    let found = updater.check().await.map_err(|err| format!("检查新版本失败：{err}"))?;
    let mut guard = state
        .pending_update
        .lock()
        .map_err(|_| "更新状态异常，请稍后重试".to_string())?;

    if let Some(update) = found {
        let already_downloaded = guard
            .as_ref()
            .is_some_and(|p| p.update.version == update.version && p.downloaded_bytes.is_some());
        if !already_downloaded {
            *guard = Some(PendingUpdaterPayload {
                update: update.clone(),
                downloaded_bytes: None,
            });
        }
        return Ok(DesktopUpdaterCheckResult {
            available: true,
            current_version,
            version: Some(update.version),
            notes: update.body,
            pub_date: update.date.map(|d| d.to_string()),
            downloaded: already_downloaded,
            endpoint,
        });
    }

    *guard = None;
    Ok(DesktopUpdaterCheckResult {
        available: false,
        current_version,
        version: None,
        notes: None,
        pub_date: None,
        downloaded: false,
        endpoint,
    })
}

#[tauri::command]
async fn updater_download(
    app: AppHandle,
    state: State<'_, StudioState>,
) -> Result<DesktopUpdaterDownloadResult, String> {
    let update = {
        let guard = state
            .pending_update
            .lock()
            .map_err(|_| "更新状态异常，请稍后重试".to_string())?;
        if let Some(payload) = guard.as_ref() {
            if let Some(ref bytes) = payload.downloaded_bytes {
                return Ok(DesktopUpdaterDownloadResult {
                    version: payload.update.version.clone(),
                    total_bytes: bytes.len() as u64,
                });
            }
            payload.update.clone()
        } else {
            return Err("尚未检测到可下载的新版本，请先检查更新".to_string());
        }
    };

    let _ = app.emit(
        "updater://progress",
        DesktopUpdaterProgress {
            downloaded: 0,
            total: None,
            percent: Some(0.0),
            phase: "downloading".to_string(),
        },
    );

    let app_for_chunk = app.clone();
    let app_for_finish = app.clone();
    let mut downloaded_so_far: u64 = 0;
    let mut last_emitted: u64 = 0;

    let bytes = update
        .download(
            move |chunk_len, content_length| {
                downloaded_so_far += chunk_len as u64;
                let should_emit = downloaded_so_far.saturating_sub(last_emitted) >= 131_072
                    || content_length.is_some_and(|total| downloaded_so_far >= total);
                if should_emit {
                    last_emitted = downloaded_so_far;
                    let percent = content_length.and_then(|t| {
                        if t > 0 {
                            Some(((downloaded_so_far as f64 / t as f64) * 100.0).min(100.0))
                        } else {
                            None
                        }
                    });
                    let _ = app_for_chunk.emit(
                        "updater://progress",
                        DesktopUpdaterProgress {
                            downloaded: downloaded_so_far,
                            total: content_length,
                            percent,
                            phase: "downloading".to_string(),
                        },
                    );
                }
            },
            move || {
                let _ = app_for_finish.emit(
                    "updater://progress",
                    DesktopUpdaterProgress {
                        downloaded: downloaded_so_far,
                        total: Some(downloaded_so_far),
                        percent: Some(100.0),
                        phase: "verifying".to_string(),
                    },
                );
            },
        )
        .await
        .map_err(|err| format!("下载或校验更新包失败：{err}"))?;

    let total_bytes = bytes.len() as u64;
    let version = update.version.clone();
    {
        let mut guard = state
            .pending_update
            .lock()
            .map_err(|_| "更新状态异常，请稍后重试".to_string())?;
        *guard = Some(PendingUpdaterPayload {
            update,
            downloaded_bytes: Some(bytes),
        });
    }

    let _ = app.emit(
        "updater://progress",
        DesktopUpdaterProgress {
            downloaded: total_bytes,
            total: Some(total_bytes),
            percent: Some(100.0),
            phase: "ready".to_string(),
        },
    );

    Ok(DesktopUpdaterDownloadResult {
        version,
        total_bytes,
    })
}

#[tauri::command]
async fn updater_install_and_restart(
    app: AppHandle,
    state: State<'_, StudioState>,
) -> Result<(), String> {
    let (update, bytes) = {
        let mut guard = state
            .pending_update
            .lock()
            .map_err(|_| "更新状态异常，请稍后重试".to_string())?;
        let payload = guard
            .take()
            .ok_or_else(|| "尚未下载更新包，请先完成下载".to_string())?;
        let bytes = payload
            .downloaded_bytes
            .ok_or_else(|| "更新包尚未下载完成，请先下载".to_string())?;
        (payload.update, bytes)
    };

    // 解除托盘常驻拦截，确保静默安装器能顺利接管并重启新版
    state.explicit_quit.store(true, Ordering::SeqCst);

    if let Err(err) = update.install(&bytes) {
        state.explicit_quit.store(false, Ordering::SeqCst);
        if let Ok(mut guard) = state.pending_update.lock() {
            *guard = Some(PendingUpdaterPayload {
                update,
                downloaded_bytes: Some(bytes),
            });
        }
        return Err(format!("启动更新安装程序失败：{err}"));
    }

    #[cfg(not(windows))]
    {
        app.restart();
    }
    #[cfg(windows)]
    {
        let _ = app;
    }
    Ok(())
}

// ============================================================================
// 桌面端独有 AI 智能体（AniMeow Agent Harness）命令
// ============================================================================

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct MemoryDraftItem {
    category: String,
    content: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct CompactSessionPayload {
    compacted: bool,
    summary: Option<String>,
    compacted_messages: usize,
}

#[tauri::command]
fn agent_list_providers() -> Vec<ProviderPreset> {
    list_provider_presets()
}

#[tauri::command]
fn agent_list_profiles(state: State<'_, StudioState>) -> Result<Vec<AgentProfile>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_list_profiles_core(&local, &state.studio_data_dir).map_err(map_err)
}

#[tauri::command]
fn agent_save_profile(
    state: State<'_, StudioState>,
    input: SaveAgentProfileInput,
) -> Result<AgentProfile, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_save_profile_core(&local, &state.studio_data_dir, input).map_err(map_err)
}

#[tauri::command]
fn agent_delete_profile(
    state: State<'_, StudioState>,
    profile_id: String,
) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_delete_profile_core(&local, &state.studio_data_dir, &profile_id).map_err(map_err)
}

#[tauri::command]
async fn agent_fetch_models(
    state: State<'_, StudioState>,
    base_url: String,
    api_key: Option<String>,
    profile_id: Option<String>,
) -> Result<FetchModelsResult, String> {
    let effective_key = match api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(k) => Some(k.to_string()),
        None => {
            if let Some(pid) = profile_id.as_deref().filter(|s| !s.trim().is_empty()) {
                load_profile_api_key(&state.studio_data_dir, pid).ok().flatten()
            } else {
                None
            }
        }
    };
    fetch_provider_models(&base_url, effective_key.as_deref())
        .await
        .map_err(|diag| serde_json::to_string(&diag).unwrap_or(diag.title))
}

#[tauri::command]
async fn agent_probe_profile(
    state: State<'_, StudioState>,
    base_url: String,
    model: String,
    api_key: Option<String>,
    profile_id: Option<String>,
) -> Result<ProbeResult, String> {
    let effective_key = match api_key.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(k) => Some(k.to_string()),
        None => {
            if let Some(pid) = profile_id.as_deref().filter(|s| !s.trim().is_empty()) {
                load_profile_api_key(&state.studio_data_dir, pid).ok().flatten()
            } else {
                None
            }
        }
    };
    let probe = probe_agent_profile(&base_url, effective_key.as_deref(), &model).await;
    if let Some(pid) = profile_id.as_deref().filter(|s| !s.trim().is_empty()) {
        if probe.ok {
            if let Ok(local) = state.local_db.lock() {
                let _ = update_profile_probe(&local, pid, &probe);
            }
        }
    }
    Ok(probe)
}

#[tauri::command]
fn agent_get_policy(state: State<'_, StudioState>) -> Result<AgentPolicyConfig, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_get_policy_core(&local).map_err(map_err)
}

#[tauri::command]
fn agent_save_policy(
    state: State<'_, StudioState>,
    config: AgentPolicyConfig,
) -> Result<AgentPolicyConfig, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_save_policy_core(&local, config).map_err(map_err)
}

#[tauri::command]
async fn agent_compact_session(
    state: State<'_, StudioState>,
    session_id: String,
    profile_id: Option<String>,
    keep_recent_turns: Option<usize>,
) -> Result<CompactSessionPayload, String> {
    let handles = AgentRuntimeHandles {
        studio_data_dir: state.studio_data_dir.clone(),
        sync_db: Arc::clone(&state.sync_db),
        local_db: Arc::clone(&state.local_db),
    };
    let keep = keep_recent_turns.unwrap_or(6).clamp(2, 20);
    match compact_session_context(&handles, &session_id, profile_id.as_deref(), keep).await {
        Ok(Some((summary, _, cnt))) => Ok(CompactSessionPayload {
            compacted: true,
            summary: Some(summary),
            compacted_messages: cnt,
        }),
        Ok(None) => Ok(CompactSessionPayload {
            compacted: false,
            summary: None,
            compacted_messages: 0,
        }),
        Err(diag) => Err(diag.title),
    }
}

#[tauri::command]
fn agent_send_message(
    app: AppHandle,
    state: State<'_, StudioState>,
    input: SendAgentMessageInput,
) -> Result<String, String> {
    let run_id = uuid::Uuid::new_v4().to_string();
    let cancel = CancellationToken::new();
    {
        let mut runs = state
            .agent_runs
            .lock()
            .map_err(|_| "运行表锁获取失败".to_string())?;
        runs.insert(run_id.clone(), cancel.clone());
    }

    let handles = AgentRuntimeHandles {
        studio_data_dir: state.studio_data_dir.clone(),
        sync_db: Arc::clone(&state.sync_db),
        local_db: Arc::clone(&state.local_db),
    };
    let runs_arc = Arc::clone(&state.agent_runs);
    let run_id_bg = run_id.clone();
    let app_bg = app.clone();

    tauri::async_runtime::spawn(async move {
        let app_emit = app_bg.clone();
        run_agent_turn(handles, run_id_bg.clone(), input, cancel, move |env| {
            let _ = app_emit.emit("agent://stream", &env);
        })
        .await;
        if let Ok(mut runs) = runs_arc.lock() {
            runs.remove(&run_id_bg);
        }
    });

    Ok(run_id)
}

#[tauri::command]
fn agent_cancel_run(state: State<'_, StudioState>, run_id: String) -> Result<bool, String> {
    let runs = state
        .agent_runs
        .lock()
        .map_err(|_| "运行表锁获取失败".to_string())?;
    if let Some(tok) = runs.get(&run_id) {
        tok.cancel();
        return Ok(true);
    }
    Ok(false)
}

#[tauri::command]
fn get_cover_baseline_stats(state: State<'_, StudioState>) -> Result<CoverBaselineStats, String> {
    let sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    compute_cover_baseline_stats(&sync, &local, &state.studio_data_dir).map_err(map_err)
}

#[tauri::command]
fn cleanup_orphan_covers(
    state: State<'_, StudioState>,
    dry_run: Option<bool>,
) -> Result<OrphanCoverCleanupResult, String> {
    let sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    cleanup_orphan_native_covers(&sync, &local, &state.studio_data_dir, dry_run.unwrap_or(true))
        .map_err(map_err)
}

#[tauri::command]
async fn get_cover_cache_stats(state: State<'_, StudioState>) -> Result<CoverCacheStats, String> {
    let cache = state.media_server.cover_cache();
    tokio::task::spawn_blocking(move || cache.stats().map_err(map_err))
        .await
        .map_err(|e| format!("读取封面缓存统计失败：{e}"))?
}

#[tauri::command]
async fn clear_cover_cache(state: State<'_, StudioState>) -> Result<CoverCacheClearResult, String> {
    let cache = state.media_server.cover_cache();
    tokio::task::spawn_blocking(move || cache.clear().map_err(map_err))
        .await
        .map_err(|e| format!("清空封面缓存失败：{e}"))?
}

#[tauri::command]
fn agent_list_memories(state: State<'_, StudioState>) -> Result<Vec<AgentMemory>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_list_memories_core(&local).map_err(map_err)
}

#[tauri::command]
fn agent_list_personas(state: State<'_, StudioState>) -> Result<Vec<animeow_core::agent::AgentPersona>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_list_personas_core(&local).map_err(map_err)
}

#[tauri::command]
fn agent_save_persona(
    state: State<'_, StudioState>,
    input: animeow_core::agent::SaveAgentPersonaInput,
) -> Result<animeow_core::agent::AgentPersona, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_save_persona_core(&local, input).map_err(map_err)
}

#[tauri::command]
fn agent_delete_persona(state: State<'_, StudioState>, id: String) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_delete_persona_core(&local, &id).map_err(map_err)
}

#[tauri::command]
async fn agent_generate_persona_card(
    state: State<'_, StudioState>,
    input: animeow_core::agent::GeneratePersonaCardInput,
) -> Result<animeow_core::agent::GeneratedPersonaCardDraft, String> {
    let handles = AgentRuntimeHandles {
        studio_data_dir: state.studio_data_dir.clone(),
        sync_db: Arc::clone(&state.sync_db),
        local_db: Arc::clone(&state.local_db),
    };
    generate_persona_card_draft(&handles, input)
        .await
        .map_err(map_err)
}

#[tauri::command]
fn agent_upsert_memory(
    state: State<'_, StudioState>,
    id: Option<String>,
    category: String,
    tier: Option<String>,
    content: String,
    enabled: bool,
) -> Result<AgentMemory, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_upsert_memory_core(
        &local,
        id.as_deref(),
        &category,
        tier.as_deref(),
        &content,
        enabled,
    )
    .map_err(map_err)
}

#[tauri::command]
fn agent_delete_memory(state: State<'_, StudioState>, id: String) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_delete_memory_core(&local, &id).map_err(map_err)
}

#[tauri::command]
fn agent_draft_memories_from_library(
    state: State<'_, StudioState>,
) -> Result<Vec<MemoryDraftItem>, String> {
    let sync = state.sync_db.lock().map_err(|_| "sync_db 锁获取失败".to_string())?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let raw = draft_memories_from_library(&sync, &local).map_err(map_err)?;
    Ok(raw
        .into_iter()
        .map(|(category, content)| MemoryDraftItem { category, content })
        .collect())
}

#[tauri::command]
fn agent_list_commands(state: State<'_, StudioState>) -> Result<Vec<AgentSlashCommand>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_list_commands_core(&local).map_err(map_err)
}

#[tauri::command]
fn agent_save_command(
    state: State<'_, StudioState>,
    id: Option<String>,
    command: String,
    label: String,
    description: String,
    prompt_template: String,
    skill_guide: Option<String>,
    tool_scope: Option<Vec<String>>,
) -> Result<AgentSlashCommand, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_save_command_core(
        &local,
        id.as_deref(),
        &command,
        &label,
        &description,
        &prompt_template,
        skill_guide.as_deref(),
        tool_scope,
    )
    .map_err(map_err)
}

#[tauri::command]
fn agent_delete_command(state: State<'_, StudioState>, id: String) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_delete_slash_command_core(&local, &id).map_err(map_err)
}

#[tauri::command]
fn agent_mcp_list(state: State<'_, StudioState>) -> Result<Vec<McpServerConfig>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_list_mcp_core(&local, &state.studio_data_dir).map_err(map_err)
}

#[tauri::command]
fn agent_mcp_save(
    state: State<'_, StudioState>,
    input: SaveMcpServerInput,
) -> Result<McpServerConfig, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_save_mcp_core(&local, &state.studio_data_dir, input).map_err(map_err)
}

#[tauri::command]
fn agent_mcp_delete(state: State<'_, StudioState>, server_id: String) -> Result<(), String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    agent_delete_mcp_core(&local, &state.studio_data_dir, &server_id).map_err(map_err)
}

#[tauri::command]
async fn agent_mcp_test(
    state: State<'_, StudioState>,
    server_id: String,
) -> Result<McpTestResult, String> {
    let (server, auth_token) = {
        let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
        let srv = agent_list_mcp_core(&local, &state.studio_data_dir)
            .map_err(map_err)?
            .into_iter()
            .find(|s| s.id == server_id)
            .ok_or_else(|| "MCP 服务不存在".to_string())?;
        let tok = load_mcp_auth_token(&state.studio_data_dir, &srv.id)
            .ok()
            .flatten();
        (srv, tok)
    };
    let result = test_and_list_mcp_tools(&server, auth_token.as_deref()).await;
    if let Ok(local) = state.local_db.lock() {
        let status_text = if result.ok {
            format!("正常 · {} 个工具", result.tools.len())
        } else {
            format!("异常 · {}", result.error.as_deref().unwrap_or("连接失败"))
        };
        let _ = update_mcp_server_status(&local, &server.id, &status_text, result.latency_ms);
    }
    Ok(result)
}

#[tauri::command]
fn agent_mcp_import_json(
    state: State<'_, StudioState>,
    raw_json: String,
) -> Result<Vec<McpServerConfig>, String> {
    let parsed = parse_mcp_servers_json_snippet(&raw_json).map_err(map_err)?;
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let mut saved = Vec::new();
    for item in parsed {
        saved.push(agent_save_mcp_core(&local, &state.studio_data_dir, item).map_err(map_err)?);
    }
    Ok(saved)
}

#[tauri::command]
fn agent_load_trajectory(
    state: State<'_, StudioState>,
    session_id: String,
) -> Result<AgentTrajectorySummary, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    load_session_trajectory(&local, &session_id).map_err(map_err)
}

#[tauri::command]
fn agent_export_trajectory(
    state: State<'_, StudioState>,
    session_id: String,
    format: String,
    output_path: Option<String>,
) -> Result<String, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let content = export_session_trajectory(&local, &session_id, &format).map_err(map_err)?;
    if let Some(path) = output_path.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        std::fs::write(path, &content).map_err(map_err)?;
    }
    Ok(content)
}

#[tauri::command]
fn agent_read_artifact(
    state: State<'_, StudioState>,
    artifact_id: String,
    offset: Option<usize>,
    limit: Option<usize>,
) -> Result<serde_json::Value, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    read_tool_artifact(&local, &artifact_id, offset.unwrap_or(0), limit.unwrap_or(4500))
        .map_err(map_err)
}

#[tauri::command]
async fn rehydrate_work_from_remote(
    state: State<'_, StudioState>,
    kind: String,
    work_id: i64,
) -> Result<serde_json::Value, String> {
    let sync_db = state.sync_db.clone();
    let local_db = state.local_db.clone();
    let studio_data_dir = state.studio_data_dir.clone();
    rehydrate_single_work_direct(&sync_db, &local_db, &studio_data_dir, &kind, work_id)
        .await
        .map_err(map_err)
}

#[tauri::command]
fn title_align_list_candidates(
    state: State<'_, StudioState>,
    kind_filter: String,
) -> Result<animeow_core::title_align::TitleAlignCandidateList, String> {
    let sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let local = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败".to_string())?;
    animeow_core::title_align::list_bound_bangumi_candidates(&sync, &local, &kind_filter)
        .map_err(map_err)
}

#[tauri::command]
async fn title_align_fetch_batch(
    state: State<'_, StudioState>,
    targets: Vec<animeow_core::title_align::TitleAlignCandidate>,
) -> Result<Vec<animeow_core::title_align::TitleAlignPreviewRow>, String> {
    let dir = state.studio_data_dir.clone();
    animeow_core::title_align::fetch_title_align_batch(&dir, &targets)
        .await
        .map_err(map_err)
}

#[tauri::command]
fn title_align_apply(
    state: State<'_, StudioState>,
    request: animeow_core::title_align::ApplyTitleAlignRequest,
) -> Result<animeow_core::title_align::TitleAlignBatchSummary, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let mut local = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败".to_string())?;
    animeow_core::title_align::apply_title_align_batch(&mut sync, &mut local, &request)
        .map_err(map_err)
}

#[tauri::command]
fn title_align_list_batches(
    state: State<'_, StudioState>,
) -> Result<Vec<animeow_core::title_align::TitleAlignBatchSummary>, String> {
    let local = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败".to_string())?;
    animeow_core::title_align::list_title_align_batches(&local).map_err(map_err)
}

#[tauri::command]
fn title_align_revert(
    state: State<'_, StudioState>,
    batch_id: String,
) -> Result<animeow_core::title_align::RevertTitleAlignResult, String> {
    let mut sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let mut local = state.local_db.lock().map_err(|_| "本地扩展库锁获取失败".to_string())?;
    animeow_core::title_align::revert_title_align_batch(&mut sync, &mut local, &batch_id)
        .map_err(map_err)
}

#[tauri::command]
fn agent_save_filter_snapshot(
    state: State<'_, StudioState>,
    session_id: String,
    items: Vec<CuratorItem>,
    label: String,
) -> Result<String, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    save_filter_snapshot(&local, &session_id, &items, &label).map_err(map_err)
}

#[tauri::command]
fn agent_export_feedback_diagnostics(
    state: State<'_, StudioState>,
    session_id: String,
    output_path: Option<String>,
) -> Result<String, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let content =
        export_session_feedback_diagnostics(&local, &session_id, env!("CARGO_PKG_VERSION"))
            .map_err(map_err)?;
    if let Some(path) = output_path.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        std::fs::write(path, &content).map_err(map_err)?;
    }
    Ok(content)
}

#[tauri::command]
fn agent_list_verify_jobs(
    state: State<'_, StudioState>,
    session_id: String,
) -> Result<Vec<VerifyJobSummary>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    list_session_verify_jobs(&local, &session_id).map_err(map_err)
}

#[tauri::command]
fn agent_get_verify_job(
    state: State<'_, StudioState>,
    job_id: String,
) -> Result<Option<VerifyJobDetail>, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    get_verify_job_detail(&local, &job_id).map_err(map_err)
}

#[tauri::command]
async fn agent_run_verify_job_step(
    state: State<'_, StudioState>,
    job_id: String,
    batch_size: Option<usize>,
    retry_failed: Option<bool>,
) -> Result<serde_json::Value, String> {
    let local_db = state.local_db.clone();
    let studio_data_dir = state.studio_data_dir.clone();
    run_verify_job_batch(
        &studio_data_dir,
        &local_db,
        &job_id,
        batch_size.unwrap_or(20),
        retry_failed.unwrap_or(false),
    )
    .await
    .map_err(map_err)
}

#[tauri::command]
fn agent_resolve_verify_item(
    state: State<'_, StudioState>,
    job_id: String,
    kind: String,
    work_id: i64,
    decision: String,
    external_id: Option<String>,
    original_title: Option<String>,
) -> Result<VerifyJobDetail, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    resolve_verify_job_item_decision(
        &local,
        &job_id,
        &kind,
        work_id,
        &decision,
        external_id.as_deref(),
        original_title.as_deref(),
    )
    .map_err(map_err)
}

#[tauri::command]
fn agent_create_proposal_from_verify_job(
    state: State<'_, StudioState>,
    session_id: String,
    job_id: String,
) -> Result<serde_json::Value, String> {
    let local = state.local_db.lock().map_err(|_| "local_db 锁获取失败".to_string())?;
    let sync = state.sync_db.lock().map_err(|_| "本地数据正忙，请稍后重试".to_string())?;
    let detail = get_verify_job_detail(&local, &job_id)
        .map_err(map_err)?
        .ok_or_else(|| format!("未找到核实任务 {job_id}"))?;
    let bindings = collect_verify_job_bindable_entries(&detail);
    if bindings.is_empty() {
        let msg = if detail.items.iter().any(is_verify_item_already_bound) {
            "该核实任务中已核实的作品本地均已存在外部绑定，无新增待绑定项"
        } else {
            "该核实任务当前没有可直接绑定的条目（请先核实或手动点选候选）"
        };
        return Err(msg.to_string());
    }
    let total_bindable = bindings.len();
    let batch: Vec<_> = bindings.into_iter().take(500).collect();
    let args = serde_json::json!({
        "title": format!("批量绑定 Bangumi 外部 ID（{} 条）", batch.len()),
        "bindings": batch,
    });
    let outcome = create_bulk_bind_proposal(&sync, &local, &session_id, &args).map_err(map_err)?;
    Ok(serde_json::json!({
        "proposal": outcome.proposal,
        "validCount": outcome.valid_count,
        "conflicts": outcome.conflicts,
        "skipped": outcome.skipped,
        "remainingBindableCount": total_bindable.saturating_sub(500),
    }))
}

const AGENT_WINDOW_LABEL: &str = "popout-agent";
const AGENT_PILL_WINDOW_LABEL: &str = "popout-agent-pill";

fn compute_agent_window_state(app: &AppHandle, state: &StudioState) -> &'static str {
    if state.agent_is_floating.load(Ordering::SeqCst)
        && app.get_webview_window(AGENT_PILL_WINDOW_LABEL).is_some()
    {
        "floating"
    } else if app.get_webview_window(AGENT_WINDOW_LABEL).is_some() {
        "open"
    } else {
        "closed"
    }
}

fn emit_agent_window_state(app: &AppHandle) {
    if let Some(state) = app.try_state::<StudioState>() {
        let win_state = compute_agent_window_state(app, &state);
        let _ = app.emit(
            "studio://agent-window-state",
            serde_json::json!({ "state": win_state }),
        );
    }
}

fn clamp_pos_to_monitors(
    app: &AppHandle,
    x: i32,
    y: i32,
    win_w: i32,
    win_h: i32,
) -> Option<(i32, i32)> {
    let monitors = app.available_monitors().ok()?;
    let cx = x.saturating_add(win_w / 2);
    let cy = y.saturating_add(win_h / 2);
    for mon in monitors {
        let pos = mon.position();
        let size = mon.size();
        let mon_x = pos.x;
        let mon_y = pos.y;
        let mon_w = size.width as i32;
        let mon_h = size.height as i32;
        if cx >= mon_x && cx < mon_x + mon_w && cy >= mon_y && cy < mon_y + mon_h {
            let max_x = (mon_x + mon_w - win_w).max(mon_x);
            let max_y = (mon_y + mon_h - win_h).max(mon_y);
            return Some((x.clamp(mon_x, max_x), y.clamp(mon_y, max_y)));
        }
    }
    None
}

fn default_pill_position(
    app: &AppHandle,
    preferred_window_label: &str,
    pill_phys_w: i32,
    pill_phys_h: i32,
) -> Option<(i32, i32)> {
    let monitor = app
        .get_webview_window(preferred_window_label)
        .and_then(|w| w.current_monitor().ok().flatten())
        .or_else(|| {
            app.get_webview_window("main")
                .and_then(|w| w.current_monitor().ok().flatten())
        })
        .or_else(|| app.primary_monitor().ok().flatten())?;
    let pos = monitor.position();
    let size = monitor.size();
    let mon_x = pos.x;
    let mon_y = pos.y;
    let mon_w = size.width as i32;
    let mon_h = size.height as i32;
    let max_x = (mon_x + mon_w - pill_phys_w).max(mon_x);
    let max_y = (mon_y + mon_h - pill_phys_h).max(mon_y);
    let target_x = (mon_x + mon_w - pill_phys_w - 24).clamp(mon_x, max_x);
    let target_y = (mon_y + mon_h - pill_phys_h - 68).clamp(mon_y, max_y);
    Some((target_x, target_y))
}

fn exit_agent_floating_pill_inner(app: &AppHandle, state: &StudioState, focus_agent: bool) {
    state.agent_is_floating.store(false, Ordering::SeqCst);
    if let Some(pill) = app.get_webview_window(AGENT_PILL_WINDOW_LABEL) {
        if let Ok(pos) = pill.outer_position() {
            if let Ok(mut guard) = state.agent_pill_pos.lock() {
                *guard = Some((pos.x, pos.y));
            }
        }
        let _ = pill.close();
    }
    if focus_agent {
        if let Some(agent_win) = app.get_webview_window(AGENT_WINDOW_LABEL) {
            let _ = agent_win.unminimize();
            let _ = agent_win.show();
            let _ = agent_win.set_focus();
            let _ = app.emit(
                "studio://agent-pill-action",
                serde_json::json!({ "action": "expanded" }),
            );
        }
    }
    emit_agent_window_state(app);
}

#[tauri::command]
async fn studio_open_popout_window(
    app: AppHandle,
    state: State<'_, StudioState>,
    label: String,
    title: String,
    query: String,
    width: Option<f64>,
    height: Option<f64>,
) -> Result<(), String> {
    let clean_label = label.trim();
    if !clean_label.starts_with("popout-")
        || clean_label.len() > 64
        || !clean_label
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return Err("无效的独立窗口标识".to_string());
    }
    if clean_label == AGENT_WINDOW_LABEL
        && (state.agent_is_floating.load(Ordering::SeqCst)
            || app.get_webview_window(AGENT_PILL_WINDOW_LABEL).is_some())
    {
        exit_agent_floating_pill_inner(&app, &state, true);
        if app.get_webview_window(AGENT_WINDOW_LABEL).is_some() {
            return Ok(());
        }
    }
    if let Some(existing) = app.get_webview_window(clean_label) {
        let _ = existing.unminimize();
        let _ = existing.show();
        let _ = existing.set_focus();
        if clean_label == AGENT_WINDOW_LABEL {
            emit_agent_window_state(&app);
        }
        return Ok(());
    }
    let w = width.unwrap_or(680.0).clamp(380.0, 1440.0);
    let h = height.unwrap_or(640.0).clamp(320.0, 1080.0);
    let safe_query = query.trim().trim_start_matches('?');
    let rel = if safe_query.is_empty() {
        "index.html".to_string()
    } else {
        format!("index.html?{safe_query}")
    };
    let url = tauri::WebviewUrl::App(PathBuf::from(rel));
    let win_title = if title.trim().is_empty() {
        "追番喵"
    } else {
        title.trim()
    };
    let win = WebviewWindowBuilder::new(&app, clean_label, url)
        .title(win_title)
        .inner_size(w, h)
        .min_inner_size(380.0, 320.0)
        .resizable(true)
        .decorations(false)
        .always_on_top(clean_label == "popout-mini-playback")
        .shadow(true)
        .center()
        .build()
        .map_err(|e| format!("无法打开独立窗口：{e}"))?;
    let _ = win.show();
    let _ = win.set_focus();
    if clean_label == AGENT_WINDOW_LABEL {
        emit_agent_window_state(&app);
    }
    Ok(())
}

#[tauri::command]
async fn studio_enter_agent_floating_pill(
    app: AppHandle,
    state: State<'_, StudioState>,
    snapshot: Option<AgentPillSnapshot>,
) -> Result<(), String> {
    if let Some(snap) = snapshot {
        if let Ok(mut guard) = state.agent_pill_snapshot.lock() {
            *guard = snap;
        }
    }

    let logical_w = 304.0;
    let logical_h = 74.0;
    let scale = app
        .get_webview_window(AGENT_WINDOW_LABEL)
        .and_then(|w| w.current_monitor().ok().flatten())
        .or_else(|| {
            app.get_webview_window("main")
                .and_then(|w| w.current_monitor().ok().flatten())
        })
        .or_else(|| app.primary_monitor().ok().flatten())
        .map(|m| m.scale_factor())
        .unwrap_or(1.0);
    let est_phys_w = (logical_w * scale).round() as i32;
    let est_phys_h = (logical_h * scale).round() as i32;

    let saved_pos = state.agent_pill_pos.lock().ok().and_then(|g| *g);
    let target_pos = saved_pos
        .and_then(|(x, y)| clamp_pos_to_monitors(&app, x, y, est_phys_w, est_phys_h))
        .or_else(|| default_pill_position(&app, AGENT_WINDOW_LABEL, est_phys_w, est_phys_h));

    if let Some(agent_win) = app.get_webview_window(AGENT_WINDOW_LABEL) {
        let _ = agent_win.hide();
    }
    state.agent_is_floating.store(true, Ordering::SeqCst);

    if let Some(existing) = app.get_webview_window(AGENT_PILL_WINDOW_LABEL) {
        let _ = existing.set_always_on_top(true);
        let _ = existing.show();
    } else {
        let url = tauri::WebviewUrl::App(PathBuf::from("index.html?popout=agent-pill"));
        let mut builder = WebviewWindowBuilder::new(&app, AGENT_PILL_WINDOW_LABEL, url)
            .title("追番喵 · AI 悬浮球")
            .inner_size(logical_w, logical_h)
            .resizable(false)
            .maximizable(false)
            .minimizable(false)
            .decorations(false)
            .transparent(true)
            .shadow(false)
            .always_on_top(true)
            .skip_taskbar(true);
        if let Some((tx, ty)) = target_pos {
            builder = builder.position(f64::from(tx) / scale, f64::from(ty) / scale);
        }
        let pill = builder
            .build()
            .map_err(|e| format!("无法创建悬浮球窗口：{e}"))?;
        if let Some((tx, ty)) = target_pos {
            let _ = pill.set_position(Position::Physical(PhysicalPosition::new(tx, ty)));
        }
        let _ = pill.show();
    }

    if let Ok(guard) = state.agent_pill_snapshot.lock() {
        let _ = app.emit("studio://agent-pill-state", &*guard);
    }
    emit_agent_window_state(&app);
    Ok(())
}

#[tauri::command]
fn studio_exit_agent_floating_pill(
    app: AppHandle,
    state: State<'_, StudioState>,
    focus_agent: bool,
) -> Result<(), String> {
    exit_agent_floating_pill_inner(&app, &state, focus_agent);
    Ok(())
}

#[tauri::command]
fn studio_sync_agent_pill_state(
    app: AppHandle,
    state: State<'_, StudioState>,
    snapshot: AgentPillSnapshot,
) -> Result<(), String> {
    if let Ok(mut guard) = state.agent_pill_snapshot.lock() {
        *guard = snapshot.clone();
    }
    let _ = app.emit("studio://agent-pill-state", &snapshot);
    Ok(())
}

#[tauri::command]
fn studio_get_agent_pill_state(state: State<'_, StudioState>) -> Result<AgentPillSnapshot, String> {
    state
        .agent_pill_snapshot
        .lock()
        .map(|g| g.clone())
        .map_err(|_| "获取悬浮球状态失败".to_string())
}

#[tauri::command]
fn studio_get_agent_window_state(
    app: AppHandle,
    state: State<'_, StudioState>,
) -> Result<String, String> {
    Ok(compute_agent_window_state(&app, &state).to_string())
}

#[tauri::command]
fn studio_resize_agent_pill(
    app: AppHandle,
    state: State<'_, StudioState>,
    width: f64,
    height: f64,
) -> Result<(), String> {
    let Some(pill) = app.get_webview_window(AGENT_PILL_WINDOW_LABEL) else {
        return Ok(());
    };
    let w = width.clamp(140.0, 340.0);
    let h = height.clamp(48.0, 100.0);
    let scale = pill.scale_factor().unwrap_or(1.0);
    let new_pw = (w * scale).round() as i32;
    let new_ph = (h * scale).round() as i32;
    let old_size = pill.outer_size().ok();
    let old_pos = pill.outer_position().ok();

    if let Some(os) = old_size {
        if (os.width as i32 - new_pw).abs() < 2 && (os.height as i32 - new_ph).abs() < 2 {
            return Ok(());
        }
    }

    let mut next_pos: Option<(i32, i32)> = None;
    if let (Some(op), Some(os)) = (old_pos, old_size) {
        let old_pw = os.width as i32;
        if let Ok(Some(mon)) = pill.current_monitor() {
            let mp = mon.position();
            let ms = mon.size();
            let mon_x = mp.x;
            let mon_y = mp.y;
            let mon_w = ms.width as i32;
            let mon_h = ms.height as i32;
            let center_x = op.x + old_pw / 2;
            let mut target_x = if center_x >= mon_x + mon_w / 2 {
                op.x + (old_pw - new_pw)
            } else {
                op.x
            };
            let mut target_y = op.y;
            let max_x = (mon_x + mon_w - new_pw).max(mon_x);
            let max_y = (mon_y + mon_h - new_ph).max(mon_y);
            target_x = target_x.clamp(mon_x, max_x);
            target_y = target_y.clamp(mon_y, max_y);
            if target_x != op.x || target_y != op.y {
                next_pos = Some((target_x, target_y));
            }
        }
    }

    pill.set_size(Size::Logical(LogicalSize::new(w, h)))
        .map_err(map_err)?;
    if let Some((nx, ny)) = next_pos {
        let _ = pill.set_position(Position::Physical(PhysicalPosition::new(nx, ny)));
        if let Ok(mut guard) = state.agent_pill_pos.lock() {
            *guard = Some((nx, ny));
        }
    }
    Ok(())
}

#[tauri::command]
fn studio_close_agent_and_pill(
    app: AppHandle,
    state: State<'_, StudioState>,
) -> Result<(), String> {
    exit_agent_floating_pill_inner(&app, &state, false);
    if let Some(agent_win) = app.get_webview_window(AGENT_WINDOW_LABEL) {
        let _ = agent_win.close();
    }
    emit_agent_window_state(&app);
    Ok(())
}

#[tauri::command]
fn studio_focus_popout_if_open(app: AppHandle, label: String) -> Result<bool, String> {
    let clean_label = label.trim();
    if !clean_label.starts_with("popout-")
        || clean_label.len() > 64
        || !clean_label
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return Ok(false);
    }
    if let Some(existing) = app.get_webview_window(clean_label) {
        let _ = existing.unminimize();
        let _ = existing.show();
        let _ = existing.set_focus();
        return Ok(true);
    }
    Ok(false)
}

#[tauri::command]
fn studio_show_main_window(app: AppHandle) -> Result<(), String> {
    show_or_recreate_main_window(&app);
    Ok(())
}

fn show_or_recreate_main_window(app: &AppHandle) {
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
        return;
    }
    if let Some(cfg) = app.config().app.windows.first() {
        if let Ok(builder) = WebviewWindowBuilder::from_config(app, cfg) {
            if let Ok(win) = builder.build() {
                let _ = win.show();
                let _ = win.set_focus();
            }
        }
    }
}

pub fn run() {
    let builder = tauri::Builder::default();
    #[cfg(windows)]
    let builder = builder.manage(local_cast::CastSession::default());
    let app = builder
        .plugin(tauri_plugin_single_instance::init(|app, args, _cwd| {
            show_or_recreate_main_window(app);
            bangumi_callback::receive(app, &args);
        }))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .setup(|app| {
            let studio_data_dir = app
                .path()
                .app_data_dir()
                .unwrap_or_else(|_| std::env::temp_dir().join("com.animeow.studio.dev"));
            let appdata_roaming_dir = app
                .path()
                .data_dir()
                .unwrap_or_else(|_| studio_data_dir.parent().unwrap_or(&studio_data_dir).to_path_buf());

            std::fs::create_dir_all(&studio_data_dir)?;
            let sync_conn = init_sync_db(&studio_data_dir.join("animeow.db"))?;
            let local_conn = init_local_db(&studio_data_dir.join("desktop_local.db"))?;

            let covers_dir = studio_data_dir.join("covers");
            let media_server = tauri::async_runtime::block_on(LocalMediaServer::start(Some(covers_dir)))?;

            let initial_close_to_tray = load_desktop_settings(&BackupPaths::from_studio_root(&studio_data_dir))
                .ok()
                .flatten()
                .and_then(|v| v.get("closeToTray").and_then(|b| b.as_bool()))
                .unwrap_or(true);

            app.manage(StudioState {
                studio_data_dir,
                appdata_roaming_dir,
                sync_db: Arc::new(Mutex::new(sync_conn)),
                local_db: Arc::new(Mutex::new(local_conn)),
                media_server,
                active_companion: Mutex::new(None),
                pending_update: Mutex::new(None),
                bangumi_oauth: tokio::sync::Mutex::new(None),
                agent_runs: Arc::new(Mutex::new(HashMap::new())),
                explicit_quit: AtomicBool::new(false),
                minimize_to_tray: AtomicBool::new(initial_close_to_tray),
                agent_pill_snapshot: Mutex::new(AgentPillSnapshot::default()),
                agent_pill_pos: Mutex::new(None),
                agent_is_floating: AtomicBool::new(false),
            });

            let open_item = MenuItem::with_id(app, "open_studio", "打开追番喵", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(app, "quit_studio", "退出追番喵", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open_item, &quit_item])?;

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&menu)
                .tooltip("追番喵 (后台运行中)")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "open_studio" => show_or_recreate_main_window(app),
                    "quit_studio" => {
                        if let Some(st) = app.try_state::<StudioState>() {
                            st.explicit_quit.store(true, Ordering::SeqCst);
                        }
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_or_recreate_main_window(tray.app_handle());
                    }
                });

            if let Some(icon) = app.default_window_icon().cloned() {
                tray_builder = tray_builder.icon(icon);
            }
            let _tray = tray_builder.build(app)?;

            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            studio_bootstrap,
            collection_batch,
            curator_list,
            curator_create_item,
            curator_update_cell,
            curator_update_anime_progress_guarded,
            curator_batch_status,
            series_commands::curator_batch_series,
            curator_soft_delete,
            curator_export_csv,
            catalog_search_bangumi,
            catalog_fetch_bangumi_subject,
            work_update_external_binding,
            catalog_search_vndb,
            catalog_lookup_dlsite,
            character_commands::catalog_search_characters,
            character_commands::catalog_fetch_work_characters,
            canvas_commands::universe_query_graph,
            canvas_commands::universe_save_layout,
            legacy_import_copy,
            backup_inspect,
            backup_preview_diff,
            backup_revision,
            backup_restore,
            backup_export,
            vault_mount_scan,
            vault_list_files,
            vault_bind_file,
            player_open_local,
            player_open_external,
            playback_commands::playback_sources,
            playback_commands::playback_search,
            playback_commands::playback_episodes,
            playback_commands::playback_resolve,
            companion_launch_game,
            companion_status,
            companion_list_sessions,
            reader_unpack, reader_online, reader_position,
            rewatch_rounds,
            watch_records_list,
            watch_records_change_date,
            watch_records_backfill,
            watch_records_undo_backfill,
            watch_records_delete,
            companion_bind_launcher,
            companion_list_launchers,
            companion_scan_external_players,
            capture_save,
            capture_list,
            capture_delete,
            work_query_references,
            tier_list_get,
            tier_list_save,
            cloud_get_config,
            cloud_set_config,
            cloud_session_status,
            cloud_playback_discussion,
            playback_portable_history,
            #[cfg(windows)]
            local_cast::local_cast_devices,
            #[cfg(windows)]
            local_cast::local_cast_start,
            #[cfg(windows)]
            local_cast::local_cast_stop,
            playback_save_portable_history,
            cloud_session_refresh,
            cloud_login,
            cloud_register,
            cloud_device_auth,
            cloud_logout,
            cloud_backups_list,
            cloud_backups_upload,
            import_custom_cover,
            cloud_backups_download,
            cloud_backups_delete,
            cloud_publish_review,
            bangumi_oauth_start,
            bangumi_oauth_complete,
            bangumi_oauth_unbind,
            bangumi_sync_preview,
            bangumi_sync_pull,
            bangumi_media_read,bangumi_media_apply,
            bangumi_sync_fields,
            bangumi_sync_push_one,
            review_export_markdown,
            calendar_fetch_bangumi,
            discovery_fetch,
            trash_list,
            trash_restore,
            trash_purge,
            duplicate_commands::duplicates_list,
            duplicate_commands::duplicates_merge,
            series_commands::series_auto_suggestions,
            series_commands::series_manage_list,
            series_commands::series_rename,
            series_commands::series_merge,
            series_commands::series_delete,
            series_commands::series_remove_member,
            series_commands::series_set_member_role,
            taxonomy_commands::tags_manage_list,
            taxonomy_commands::tag_rename,
            taxonomy_commands::tag_merge,
            taxonomy_commands::tag_delete,
            taxonomy_commands::tag_purge_unused,
            taxonomy_commands::tag_toggle_blocked,
            taxonomy_commands::watch_statuses_list,
            taxonomy_commands::watch_status_save,
            taxonomy_commands::watch_status_delete,
            taxonomy_commands::watch_statuses_reorder,
            taxonomy_commands::tag_update_color,
            taxonomy_commands::tags_reorder,
            character_commands::characters_manage_list,
            character_commands::character_upsert,
            character_commands::character_delete,
            character_commands::character_link_work,
            character_commands::character_unlink_work,
            character_commands::character_relation_upsert,
            character_commands::character_relation_delete,
            character_commands::work_list_characters,
            character_commands::character_set_tags,
            character_commands::character_batch_delete,
            system_save_png_base64,
            curator_import_csv,
            canvas_commands::universe_load_custom,
            canvas_commands::universe_save_custom,
            system_open_https_url,
            system_get_autostart,
            system_set_autostart,
            system_set_close_to_tray,
            settings_get_desktop,
            settings_save_desktop,
            system_get_data_dir_info,
            system_open_data_dir,
            updater_check,
            updater_download,
            updater_install_and_restart,
            agent_list_providers,
            agent_list_profiles,
            agent_save_profile,
            agent_delete_profile,
            agent_fetch_models,
            agent_probe_profile,
            agent_get_policy,
            agent_save_policy,
            agent_session_commands::agent_list_sessions,
            agent_session_commands::agent_create_session,
            agent_session_commands::agent_update_session,
            agent_session_commands::agent_clear_session,
            agent_session_commands::agent_truncate_session_from,
            agent_session_commands::agent_delete_session,
            agent_session_commands::agent_load_session_data,
            agent_session_commands::agent_export_session_markdown,
            agent_compact_session,
            agent_send_message,
            agent_cancel_run,
            agent_session_commands::agent_fork_session,
            agent_session_commands::agent_switch_message_version,
            agent_proposal_commands::agent_commit_proposal,
            agent_proposal_commands::agent_reject_proposal,
            agent_proposal_commands::agent_revert_proposal,
            agent_proposal_commands::agent_commit_proposals_batch,
            agent_proposal_commands::agent_revert_proposals_batch,
            get_cover_baseline_stats,
            cleanup_orphan_covers,
            get_cover_cache_stats,
            clear_cover_cache,
            agent_list_memories,
            agent_list_personas,
            agent_save_persona,
            agent_delete_persona,
            agent_generate_persona_card,
            agent_upsert_memory,
            agent_delete_memory,
            agent_draft_memories_from_library,
            agent_list_commands,
            agent_save_command,
            agent_delete_command,
            agent_mcp_list,
            agent_mcp_save,
            agent_mcp_delete,
            agent_mcp_test,
            agent_mcp_import_json,
            agent_load_trajectory,
            agent_export_trajectory,
            agent_export_feedback_diagnostics,
            agent_read_artifact,
            agent_library_result,
            agent_export_library_result,
            agent_save_filter_snapshot,
            agent_list_verify_jobs,
            agent_get_verify_job,
            agent_run_verify_job_step,
            agent_resolve_verify_item,
            agent_create_proposal_from_verify_job,
            agent_import_commands::agent_inspect_import_file,
            agent_import_commands::agent_list_import_jobs,
            agent_import_commands::agent_query_import_job_items,
            agent_import_commands::agent_commit_import_job,
            agent_import_commands::agent_revert_import_job,
            agent_import_commands::agent_start_verify_from_import_job,
            agent_import_commands::agent_rehydrate_from_import_job,
            rehydrate_work_from_remote,
            title_align_list_candidates,
            title_align_fetch_batch,
            title_align_apply,
            title_align_list_batches,
            title_align_revert,
            studio_open_popout_window,
            studio_focus_popout_if_open,
            studio_show_main_window,
            studio_enter_agent_floating_pill,
            studio_exit_agent_floating_pill,
            studio_sync_agent_pill_state,
            studio_get_agent_pill_state,
            studio_get_agent_window_state,
            studio_resize_agent_pill,
            studio_close_agent_and_pill,
        ])
        .build(tauri::generate_context!())
        .expect("追番喵启动失败");

    app.run(|app_handle, event| {
        if let RunEvent::WindowEvent {
            label,
            event: tauri::WindowEvent::Moved(pos),
            ..
        } = &event
        {
            if label == AGENT_PILL_WINDOW_LABEL {
                if let Some(st) = app_handle.try_state::<StudioState>() {
                    if let Ok(mut guard) = st.agent_pill_pos.lock() {
                        *guard = Some((pos.x, pos.y));
                    }
                }
            }
        }
        if let RunEvent::WindowEvent {
            label,
            event: tauri::WindowEvent::Destroyed,
            ..
        } = &event
        {
            if label == "main" {
                let keep_in_tray = app_handle
                    .try_state::<StudioState>()
                    .map(|s| s.minimize_to_tray.load(Ordering::SeqCst))
                    .unwrap_or(false);
                if !keep_in_tray {
                    for (win_label, win) in app_handle.webview_windows() {
                        if win_label.starts_with("popout-") {
                            let _ = win.close();
                        }
                    }
                }
            } else if label == AGENT_WINDOW_LABEL {
                if let Some(st) = app_handle.try_state::<StudioState>() {
                    st.agent_is_floating.store(false, Ordering::SeqCst);
                }
                if let Some(pill) = app_handle.get_webview_window(AGENT_PILL_WINDOW_LABEL) {
                    let _ = pill.close();
                }
                emit_agent_window_state(app_handle);
            } else if label == AGENT_PILL_WINDOW_LABEL {
                let was_floating = app_handle
                    .try_state::<StudioState>()
                    .map(|st| st.agent_is_floating.swap(false, Ordering::SeqCst))
                    .unwrap_or(false);
                if was_floating {
                    if let Some(agent_win) = app_handle.get_webview_window(AGENT_WINDOW_LABEL) {
                        let _ = agent_win.unminimize();
                        let _ = agent_win.show();
                        let _ = agent_win.set_focus();
                        let _ = app_handle.emit(
                            "studio://agent-pill-action",
                            serde_json::json!({ "action": "expanded" }),
                        );
                    }
                }
                emit_agent_window_state(app_handle);
            }
        }
        if let RunEvent::ExitRequested { api, code, .. } = event {
            let (explicit, keep_in_tray) = app_handle
                .try_state::<StudioState>()
                .map(|s| {
                    (
                        s.explicit_quit.load(Ordering::SeqCst),
                        s.minimize_to_tray.load(Ordering::SeqCst),
                    )
                })
                .unwrap_or((true, false));
            if code.is_none() && !explicit && keep_in_tray {
                api.prevent_exit();
            }
        }
    });
}
