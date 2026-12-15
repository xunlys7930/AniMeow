use super::{
    get_import_job_summary, is_import_job_committed_status, is_import_job_ready_status, now_rfc3339,
    CommitImportJobResult, CommittedWorkRef, ImportItemCategory, ImportJobStatus,
    RevertImportJobResult,
};
use crate::agent::storage::{
    create_verify_job_from_items, get_verify_job_summary, load_work_field_sources,
};
use crate::agent::tools_write::{
    apply_deferred_local_effects, create_rehydrate_metadata_proposal, raw_work_fields,
    restore_tag_links, restore_work_fields_from_snapshot, score_to_raw, validate_status,
    work_tag_links, DeferredLocalEffect, RehydrateProposalOutcome,
};
use crate::agent::types::VerifyJobSummary;
use crate::companion_ext::soft_delete_curator_item;
use crate::repository::external_binding::replace_anime_bangumi_binding;
use crate::repository::{query_curator_items, update_curator_cell, CellPatch, CuratorItem};
use crate::studio_features::{create_new_curator_item, NewCuratorItemInput};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::Path;
use std::sync::Mutex;

struct LoadedImportItem {
    row_index: i64,
    category: ImportItemCategory,
    payload: Value,
    matched_work_id: Option<i64>,
    matched_kind: Option<String>,
}

fn is_default_unstarted_status(status: &str) -> bool {
    matches!(
        status.trim(),
        "" | "未看" | "想看" | "未读" | "想读" | "未玩" | "想玩" | "想听"
    )
}

/// 在本地事务中提交勾选的导入预演条目，严格遵守双库事务隔离（先提交 sync_db，再写 local_db）。
pub fn commit_import_job(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    session_id: &str,
    job_id: &str,
    selected_row_indices: &[i64],
    conflict_strategy_override: Option<&str>,
) -> Result<CommitImportJobResult> {
    if !local_conn.is_autocommit() {
        return Err(StudioError::InvalidInput(
            "本地任务状态正忙，请稍后重试。".into(),
        ));
    }
    let job_id = job_id.trim();
    let session_id = session_id.trim();
    if selected_row_indices.is_empty() {
        return Err(StudioError::InvalidInput("请至少勾选 1 条待导入记录。".into()));
    }

    let job_row: Option<(String, String)> = local_conn
        .query_row(
            "SELECT session_id, status FROM agent_import_jobs WHERE id = ?1",
            params![job_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .optional()?;
    let (job_session_id, status) = job_row
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入预演任务：{job_id}")))?;
    if !session_id.is_empty() && job_session_id != session_id {
        return Err(StudioError::InvalidInput("导入任务不属于当前会话。".into()));
    }
    if !is_import_job_ready_status(&status) {
        return Err(StudioError::InvalidInput(format!(
            "该导入任务当前状态为「{status}」，不可重复提交。"
        )));
    }

    let selected_set: HashSet<i64> = selected_row_indices.iter().copied().collect();
    let mut loaded_items = Vec::<LoadedImportItem>::new();
    {
        let mut stmt = local_conn.prepare(
            "SELECT row_index, category, parsed_payload_json, matched_work_id, matched_kind
             FROM agent_import_job_items
             WHERE job_id = ?1
             ORDER BY row_index ASC",
        )?;
        let iter = stmt.query_map(params![job_id], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, Option<i64>>(3)?,
                r.get::<_, Option<String>>(4)?,
            ))
        })?;
        for row in iter {
            let (row_index, cat_str, payload_str, matched_work_id, matched_kind) = row?;
            if !selected_set.contains(&row_index) {
                continue;
            }
            let category = ImportItemCategory::from_str(&cat_str).unwrap_or(ImportItemCategory::Error);
            let payload: Value = serde_json::from_str(&payload_str).unwrap_or_else(|_| json!({}));
            loaded_items.push(LoadedImportItem {
                row_index,
                category,
                payload,
                matched_work_id,
                matched_kind,
            });
        }
    }

    if loaded_items.is_empty() {
        return Err(StudioError::InvalidInput("未找到勾选的导入明细行。".into()));
    }

    // 预读取已有作品索引与字段来源（只读，不写 local_conn）
    let existing_items = query_curator_items(sync_conn, local_conn)?;
    let existing_map: HashMap<(&str, i64), &CuratorItem> = existing_items
        .iter()
        .map(|it| ((it.kind.as_str(), it.id), it))
        .collect();

    let mut existing_sources_map = HashMap::<(String, i64), HashMap<String, String>>::new();
    for it in &loaded_items {
        if let (Some(wid), Some(wkind)) = (it.matched_work_id, it.matched_kind.as_deref()) {
            let key = (wkind.to_string(), wid);
            if let std::collections::hash_map::Entry::Vacant(e) = existing_sources_map.entry(key) {
                let srcs = load_work_field_sources(local_conn, wkind, wid)
                    .unwrap_or_default()
                    .into_iter()
                    .map(|(f, (s, _))| (f, s))
                    .collect();
                e.insert(srcs);
            }
        }
    }

    let mut created_count = 0usize;
    let mut updated_count = 0usize;
    let mut skipped_count = 0usize;
    let mut changed_domains = HashSet::<String>::new();
    let mut rollback_ops = Vec::<Value>::new();
    let mut local_effects = Vec::<DeferredLocalEffect>::new();
    let mut committed_refs = Vec::<CommittedWorkRef>::new();
    let mut committed_row_indices = Vec::<i64>::new();

    sync_conn.execute_batch("BEGIN IMMEDIATE")?;
    let tx_res: Result<()> = (|| {
        for item in &loaded_items {
            if item.category == ImportItemCategory::Error {
                skipped_count += 1;
                continue;
            }
            let title = item
                .payload
                .get("title")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("");
            if title.is_empty() {
                skipped_count += 1;
                continue;
            }
            let kind = item
                .matched_kind
                .as_deref()
                .or_else(|| item.payload.get("kind").and_then(Value::as_str))
                .unwrap_or("anime");
            let status_opt = item
                .payload
                .get("status")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let progress_opt = item.payload.get("progress").and_then(Value::as_i64);
            let score_opt = item.payload.get("score").and_then(Value::as_i64);
            let clear_score_on_empty = item
                .payload
                .get("clearScoreOnEmpty")
                .and_then(Value::as_bool)
                .unwrap_or(false);
            let original_title_opt = item
                .payload
                .get("originalTitle")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let notes_opt = item
                .payload
                .get("notes")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let release_date_opt = item
                .payload
                .get("releaseDate")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let external_id_opt = item
                .payload
                .get("externalId")
                .and_then(Value::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty());
            let tags_vec: Option<Vec<String>> = item
                .payload
                .get("tags")
                .and_then(Value::as_array)
                .map(|arr| {
                    arr.iter()
                        .filter_map(Value::as_str)
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(str::to_string)
                        .collect::<Vec<_>>()
                })
                .filter(|v| !v.is_empty());

            if let Some(wid) = item.matched_work_id {
                // 冲突/绑定现有条目更新路径
                let strategy = conflict_strategy_override
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .or_else(|| {
                        item.payload
                            .get("conflictStrategy")
                            .and_then(Value::as_str)
                            .map(str::trim)
                    })
                    .unwrap_or("fill_missing");

                if strategy == "skip_existing" {
                    skipped_count += 1;
                    continue;
                }

                let before = existing_map.get(&(kind, wid)).copied().ok_or_else(|| {
                    StudioError::InvalidInput(format!("库内作品 #{wid} ({kind}) 已不存在或已删除"))
                })?;
                let field_sources = existing_sources_map
                    .get(&(kind.to_string(), wid))
                    .cloned()
                    .unwrap_or_default();

                let can_write_field = |field_key: &str, is_missing_in_lib: bool| -> bool {
                    match strategy {
                        "prefer_import" => true,
                        "overwrite_non_user" => {
                            field_sources.get(field_key).map(String::as_str) != Some("user")
                        }
                        _ => is_missing_in_lib, // fill_missing
                    }
                };

                let patch_status = status_opt
                    .filter(|st| {
                        *st != before.status.trim()
                            && can_write_field("status", is_default_unstarted_status(&before.status))
                    })
                    .map(str::to_string);
                if let Some(ref st) = patch_status {
                    validate_status(sync_conn, kind, st, None)?;
                }
                let patch_progress = progress_opt.filter(|p| {
                    *p != before.progress_primary
                        && can_write_field("progress", before.progress_primary == 0)
                });
                let patch_rating = if let Some(sc) = score_opt {
                    let raw = score_to_raw(sc as f64);
                    let same_rating = before
                        .personal_score
                        .is_some_and(|cur| score_to_raw(cur) == raw);
                    (!same_rating && can_write_field("personal_score", before.personal_score.is_none()))
                        .then_some(raw)
                } else if clear_score_on_empty
                    && strategy == "prefer_import"
                    && before.personal_score.is_some()
                {
                    Some(0)
                } else {
                    None
                };
                let patch_original_title = original_title_opt
                    .filter(|ot| {
                        *ot != before.original_title.trim()
                            && can_write_field("original_title", before.original_title.trim().is_empty())
                    })
                    .map(str::to_string);
                let patch_release_date = release_date_opt
                    .filter(|rd| {
                        *rd != before.release_date.trim()
                            && can_write_field("release_date", before.release_date.trim().is_empty())
                    })
                    .map(str::to_string);
                let patch_tags = tags_vec
                    .as_ref()
                    .filter(|tags| {
                        *tags != &before.tags && can_write_field("tags", before.tags.is_empty())
                    })
                    .cloned();
                let patch_review = notes_opt
                    .filter(|rv| {
                        *rv != before.review.trim()
                            && can_write_field("review", before.review.trim().is_empty())
                    })
                    .map(str::to_string);

                let will_bind_external = matches!(kind, "anime" | "book")
                    && external_id_opt.is_some()
                    && before
                        .external_id
                        .as_deref()
                        .is_none_or(|s| s.trim().is_empty());

                let has_any_field = patch_status.is_some()
                    || patch_progress.is_some()
                    || patch_rating.is_some()
                    || patch_original_title.is_some()
                    || patch_release_date.is_some()
                    || patch_tags.is_some()
                    || patch_review.is_some()
                    || will_bind_external;

                if !has_any_field {
                    skipped_count += 1;
                    continue;
                }

                let old_raw = raw_work_fields(sync_conn, kind, wid)?;
                let prior_tags = if matches!(kind, "anime" | "book") {
                    work_tag_links(sync_conn, wid)?
                } else {
                    Vec::new()
                };

                let patch = CellPatch {
                    kind: kind.to_string(),
                    id: wid,
                    status: patch_status.clone(),
                    progress_primary: patch_progress,
                    raw_rating: patch_rating,
                    original_title: patch_original_title.clone(),
                    release_date: patch_release_date.clone(),
                    tags: patch_tags.clone(),
                    review: patch_review.clone(),
                    ..Default::default()
                };
                update_curator_cell(sync_conn, &patch)?;
                if patch_tags.is_some() {
                    changed_domains.insert("tags".into());
                }

                let mut prev_field_sources = serde_json::Map::<String, Value>::new();
                let mut record_src = |fname: &str| {
                    let prev_val = field_sources
                        .get(fname)
                        .map(|s| json!(s))
                        .unwrap_or(Value::Null);
                    prev_field_sources.insert(fname.to_string(), prev_val);
                    local_effects.push(DeferredLocalEffect::RecordFieldSource {
                        kind: kind.to_string(),
                        work_id: wid,
                        field: fname.to_string(),
                        source: "import".to_string(),
                    });
                };
                if patch_release_date.is_some() {
                    record_src("release_date");
                }
                if patch_tags.is_some() {
                    record_src("tags");
                }
                if let Some(rt) = patch_rating {
                    if rt > 0 {
                        record_src("personal_score");
                    } else {
                        let prev_val = field_sources
                            .get("personal_score")
                            .map(|s| json!(s))
                            .unwrap_or(Value::Null);
                        prev_field_sources.insert("personal_score".to_string(), prev_val);
                        local_effects.push(DeferredLocalEffect::DeleteFieldSource {
                            kind: kind.to_string(),
                            work_id: wid,
                            field: "personal_score".to_string(),
                        });
                    }
                }

                let mut rollback = json!({
                    "type": "restore_work_fields",
                    "kind": kind,
                    "id": wid,
                    "old": old_raw,
                    "applied": raw_work_fields(sync_conn, kind, wid)?,
                    "tagLinks": prior_tags,
                    "previousFieldSources": prev_field_sources,
                });
                if let Some(ext_id) = external_id_opt.filter(|_| {
                    matches!(kind, "anime" | "book")
                        && before
                            .external_id
                            .as_deref()
                            .is_none_or(|s| s.trim().is_empty())
                }) {
                    rollback["externalLink"] = replace_anime_bangumi_binding(sync_conn, wid, ext_id)?;
                }

                rollback_ops.push(rollback);
                let has_external_after = matches!(kind, "anime" | "book")
                    && (will_bind_external
                        || before
                            .external_id
                            .as_deref()
                            .is_some_and(|s| !s.trim().is_empty()));
                committed_refs.push(CommittedWorkRef {
                    kind: kind.to_string(),
                    work_id: wid,
                    title: before.title.clone(),
                    is_new: false,
                    has_external_id: Some(has_external_after),
                });
                committed_row_indices.push(item.row_index);
                changed_domains.insert("items".into());
                updated_count += 1;
            } else {
                // 新增条目路径（复用领域层 create_new_curator_item + update_curator_cell）
                if let Some(st) = status_opt {
                    validate_status(sync_conn, kind, st, None)?;
                }
                let input = NewCuratorItemInput {
                    tags: Vec::new(),
                    kind: kind.to_string(),
                    title: title.to_string(),
                    original_title: original_title_opt.map(str::to_string),
                    cover_url: None,
                    status: status_opt.map(str::to_string),
                    total_episodes: None,
                    studio_or_circle: None,
                    release_date: release_date_opt.map(str::to_string),
                    public_score: None,
                    external_source: external_id_opt
                        .filter(|_| matches!(kind, "anime" | "book"))
                        .map(|_| "bangumi".to_string()),
                    external_id: external_id_opt
                        .filter(|_| matches!(kind, "anime" | "book"))
                        .map(str::to_string),
                    work_code: None,
                    voice_actors: None,
                    synopsis: None,
                    media_format: None,
                };
                let new_id = create_new_curator_item(sync_conn, &input)?;
                let raw_rating = score_opt.map(|sc| score_to_raw(sc as f64));
                if progress_opt.is_some()
                    || raw_rating.is_some()
                    || tags_vec.is_some()
                    || notes_opt.is_some()
                {
                    let post_patch = CellPatch {
                        kind: kind.to_string(),
                        id: new_id,
                        progress_primary: progress_opt,
                        raw_rating,
                        tags: tags_vec.clone(),
                        review: notes_opt.map(str::to_string),
                        ..Default::default()
                    };
                    update_curator_cell(sync_conn, &post_patch)?;
                    if tags_vec.is_some() {
                        changed_domains.insert("tags".into());
                    }
                }
                if release_date_opt.is_some() {
                    local_effects.push(DeferredLocalEffect::RecordFieldSource {
                        kind: kind.to_string(),
                        work_id: new_id,
                        field: "release_date".to_string(),
                        source: "import".to_string(),
                    });
                }
                if tags_vec.is_some() {
                    local_effects.push(DeferredLocalEffect::RecordFieldSource {
                        kind: kind.to_string(),
                        work_id: new_id,
                        field: "tags".to_string(),
                        source: "import".to_string(),
                    });
                }
                if raw_rating.is_some_and(|r| r > 0) {
                    local_effects.push(DeferredLocalEffect::RecordFieldSource {
                        kind: kind.to_string(),
                        work_id: new_id,
                        field: "personal_score".to_string(),
                        source: "import".to_string(),
                    });
                }

                rollback_ops.push(json!({
                    "type": "soft_delete_created",
                    "kind": kind,
                    "id": new_id,
                    "inserted": true,
                }));
                committed_refs.push(CommittedWorkRef {
                    kind: kind.to_string(),
                    work_id: new_id,
                    title: title.to_string(),
                    is_new: true,
                    has_external_id: Some(
                        matches!(kind, "anime" | "book") && external_id_opt.is_some(),
                    ),
                });
                committed_row_indices.push(item.row_index);
                changed_domains.insert("items".into());
                created_count += 1;
            }
        }
        Ok(())
    })();

    if let Err(err) = tx_res {
        if !sync_conn.is_autocommit() {
            let _ = sync_conn.execute_batch("ROLLBACK");
        }
        return Err(err);
    }

    sync_conn.execute_batch("COMMIT")?;

    // 主库 COMMIT 成功后，再写入 desktop_local.db（任务状态、撤销快照与 DeferredLocalEffect）
    let now = now_rfc3339();
    let total_committed = created_count + updated_count;
    let row_indices_json = serde_json::to_string(&committed_row_indices)?;
    let refs_json = serde_json::to_string(&committed_refs)?;
    let snapshot_json = serde_json::to_string(&rollback_ops)?;

    local_conn.execute(
        "UPDATE agent_import_jobs
         SET status = ?1,
             committed_count = ?2,
             committed_row_indices_json = ?3,
             committed_work_refs_json = ?4,
             rollback_snapshot_json = ?5,
             error_message = NULL,
             updated_at = ?6
         WHERE id = ?7",
        params![
            ImportJobStatus::Committed.as_str(),
            total_committed as i64,
            row_indices_json,
            refs_json,
            snapshot_json,
            now,
            job_id
        ],
    )?;
    apply_deferred_local_effects(local_conn, &local_effects);

    let job = get_import_job_summary(local_conn, job_id)?
        .ok_or_else(|| StudioError::InvalidInput("读取导入任务状态失败".into()))?;
    let mut domains: Vec<String> = changed_domains.into_iter().collect();
    domains.sort();

    Ok(CommitImportJobResult {
        job,
        created_count,
        updated_count,
        skipped_count,
        changed_domains: domains,
    })
}

/// 整批撤销已提交的导入任务：软删除本批新增条目，并按快照还原冲突更新条目。
pub fn revert_import_job(
    sync_conn: &mut Connection,
    local_conn: &Connection,
    session_id: &str,
    job_id: &str,
) -> Result<RevertImportJobResult> {
    if !local_conn.is_autocommit() {
        return Err(StudioError::InvalidInput(
            "本地任务状态正忙，请稍后重试。".into(),
        ));
    }
    let job_id = job_id.trim();
    let session_id = session_id.trim();

    let row: Option<(String, String, Option<String>)> = local_conn
        .query_row(
            "SELECT session_id, status, rollback_snapshot_json
             FROM agent_import_jobs WHERE id = ?1",
            params![job_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .optional()?;
    let (job_session_id, status, snapshot_raw) = row
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入预演任务：{job_id}")))?;
    if !session_id.is_empty() && job_session_id != session_id {
        return Err(StudioError::InvalidInput("导入任务不属于当前会话。".into()));
    }
    if !is_import_job_committed_status(&status) {
        return Err(StudioError::InvalidInput(format!(
            "当前状态「{status}」不支持整批撤销。"
        )));
    }
    let snapshot_str = snapshot_raw
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| StudioError::InvalidInput("该导入任务缺少撤销快照，无法整批撤销。".into()))?;
    let ops: Vec<Value> = serde_json::from_str(&snapshot_str)?;

    let mut reverted_count = 0usize;
    let mut changed_domains = HashSet::<String>::new();
    let mut local_effects = Vec::<DeferredLocalEffect>::new();

    sync_conn.execute_batch("BEGIN IMMEDIATE")?;
    let tx_res: Result<()> = (|| {
        for rop in ops.iter().rev() {
            let op_type = rop.get("type").and_then(Value::as_str).unwrap_or("");
            match op_type {
                "soft_delete_created" => {
                    let kind = rop.get("kind").and_then(Value::as_str).unwrap_or("anime");
                    let id = rop.get("id").and_then(Value::as_i64).unwrap_or(0);
                    soft_delete_curator_item(sync_conn, kind, id)?;
                    changed_domains.insert("items".into());
                    reverted_count += 1;
                }
                "restore_work_fields" => {
                    let kind = rop.get("kind").and_then(Value::as_str).unwrap_or("anime");
                    let id = rop.get("id").and_then(Value::as_i64).unwrap_or(0);
                    if rop["tagLinks"].is_array() || rop["tags"].is_array() {
                        restore_tag_links(sync_conn, id, &rop["tagLinks"], &rop["tags"])?;
                        changed_domains.insert("tags".into());
                    }
                    if let Some(link) = rop.get("externalLink") {
                        let previous: (Option<String>, Option<String>) =
                            serde_json::from_value(link["previous"].clone())?;
                        sync_conn.execute(
                            "UPDATE animes
                             SET externalSource = ?1, externalId = ?2,
                                 externalUrl = CASE WHEN ?4 THEN ?5 ELSE externalUrl END
                             WHERE id = ?3",
                            params![
                                previous.0,
                                previous.1,
                                id,
                                link.get("previousUrl").is_some(),
                                link["previousUrl"].as_str()
                            ],
                        )?;
                    }
                    let now = Utc::now();
                    let updated_at = if matches!(kind, "anime" | "book") {
                        json!(now.timestamp_millis())
                    } else {
                        json!(now.to_rfc3339_opts(chrono::SecondsFormat::Millis, true))
                    };
                    restore_work_fields_from_snapshot(
                        sync_conn,
                        kind,
                        id,
                        rop["old"].as_str().unwrap_or(""),
                        &updated_at.to_string(),
                    )?;
                    if let Some(prev_fsrc) =
                        rop.get("previousFieldSources").and_then(Value::as_object)
                    {
                        for (fname, prev_val) in prev_fsrc {
                            match prev_val.as_str() {
                                Some(src) if !src.trim().is_empty() => {
                                    local_effects.push(DeferredLocalEffect::RecordFieldSource {
                                        kind: kind.to_string(),
                                        work_id: id,
                                        field: fname.clone(),
                                        source: src.to_string(),
                                    });
                                }
                                _ => {
                                    local_effects.push(DeferredLocalEffect::DeleteFieldSource {
                                        kind: kind.to_string(),
                                        work_id: id,
                                        field: fname.clone(),
                                    });
                                }
                            }
                        }
                    }
                    changed_domains.insert("items".into());
                    reverted_count += 1;
                }
                _ => {
                    return Err(StudioError::InvalidInput(format!(
                        "未知的导入撤销操作类型：{op_type}"
                    )));
                }
            }
        }
        Ok(())
    })();

    if let Err(err) = tx_res {
        if !sync_conn.is_autocommit() {
            let _ = sync_conn.execute_batch("ROLLBACK");
        }
        return Err(err);
    }

    sync_conn.execute_batch("COMMIT")?;

    let now = now_rfc3339();
    local_conn.execute(
        "UPDATE agent_import_jobs
         SET status = ?1,
             rollback_snapshot_json = NULL,
             updated_at = ?2
         WHERE id = ?3",
        params![ImportJobStatus::Reverted.as_str(), now, job_id],
    )?;
    apply_deferred_local_effects(local_conn, &local_effects);

    let job = get_import_job_summary(local_conn, job_id)?
        .ok_or_else(|| StudioError::InvalidInput("读取导入任务状态失败".into()))?;
    let mut domains: Vec<String> = changed_domains.into_iter().collect();
    domains.sort();

    Ok(RevertImportJobResult {
        job,
        reverted_count,
        changed_domains: domains,
    })
}

/// 基于已落库的导入批次创建可续跑的 `verify_job_id`（后台限流核实 Bangumi）
pub fn start_verify_from_import_job(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    job_id: &str,
    kind_filter: Option<&str>,
) -> Result<VerifyJobSummary> {
    let job_id = job_id.trim();
    let session_id = session_id.trim();

    let row: Option<(String, String, Option<String>, Option<String>)> = local_conn
        .query_row(
            "SELECT session_id, status, committed_work_refs_json, verify_job_id
             FROM agent_import_jobs WHERE id = ?1",
            params![job_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
        )
        .optional()?;
    let (job_session_id, status, refs_raw, existing_vjob_id) = row
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入预演任务：{job_id}")))?;
    if !session_id.is_empty() && job_session_id != session_id {
        return Err(StudioError::InvalidInput("导入任务不属于当前会话。".into()));
    }
    if !is_import_job_committed_status(&status) {
        return Err(StudioError::InvalidInput("请先确认导入落库，再启动后台核实 Bangumi。".into()));
    }
    if let Some(vjob_id) = existing_vjob_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        if let Some(existing) = get_verify_job_summary(local_conn, vjob_id)? {
            return Ok(existing);
        }
    }

    let refs: Vec<CommittedWorkRef> = refs_raw
        .as_deref()
        .and_then(|s| serde_json::from_str(s).ok())
        .unwrap_or_default();
    let ref_set: HashSet<(String, i64)> = refs
        .into_iter()
        .filter(|r| matches!(r.kind.as_str(), "anime" | "book"))
        .map(|r| (r.kind, r.work_id))
        .collect();
    if ref_set.is_empty() {
        return Err(StudioError::InvalidInput(
            "该导入批次中没有需要核实 Bangumi 的动画或书籍条目。".into(),
        ));
    }

    let all_items = query_curator_items(sync_conn, local_conn)?;
    let matched_items: Vec<CuratorItem> = all_items
        .into_iter()
        .filter(|it| ref_set.contains(&(it.kind.clone(), it.id)))
        .collect();
    if matched_items.is_empty() {
        return Err(StudioError::InvalidInput(
            "已导入的作品未在当前藏品库中找到，可能已被删除。".into(),
        ));
    }
    let target_items: Vec<CuratorItem> = matched_items
        .into_iter()
        .filter(|it| it.external_id.as_deref().map(str::trim).unwrap_or("").is_empty())
        .collect();
    if target_items.is_empty() {
        return Err(StudioError::InvalidInput(
            "该导入批次中的动画或书籍均已绑定 Bangumi 条目，无需再按标题核实；请直接使用「补全已绑定资料与封面」。".into(),
        ));
    }

    let vjob = create_verify_job_from_items(
        local_conn,
        &job_session_id,
        &format!("import:{job_id}"),
        kind_filter.unwrap_or("all"),
        &target_items,
    )?;

    local_conn.execute(
        "UPDATE agent_import_jobs SET verify_job_id = ?1, updated_at = ?2 WHERE id = ?3",
        params![vjob.id, now_rfc3339(), job_id],
    )?;

    Ok(vjob)
}

/// 基于已落库的导入批次，筛出其中已绑定 Bangumi 条目的动画/书籍，复用现有 `rehydrate` 引擎生成缺失资料与封面补全提案。
pub async fn create_rehydrate_proposal_from_import_job(
    sync_db: &Mutex<Connection>,
    local_db: &Mutex<Connection>,
    studio_data_dir: &Path,
    session_id: &str,
    job_id: &str,
) -> Result<RehydrateProposalOutcome> {
    let job_id = job_id.trim();
    let session_id = session_id.trim();

    let (job_session_id, file_name, bound_work_ids): (String, String, Vec<i64>) = {
        let sync = sync_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;

        let row: Option<(String, String, Option<String>, String)> = local
            .query_row(
                "SELECT j.session_id, j.status, j.committed_work_refs_json, COALESCE(f.file_name, j.file_id)
                 FROM agent_import_jobs j
                 LEFT JOIN agent_import_files f ON f.id = j.file_id
                 WHERE j.id = ?1",
                params![job_id],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
            )
            .optional()?;
        let (job_session_id, status, refs_raw, file_name) = row
            .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入预演任务：{job_id}")))?;
        if !session_id.is_empty() && job_session_id != session_id {
            return Err(StudioError::InvalidInput("导入任务不属于当前会话。".into()));
        }
        if !is_import_job_committed_status(&status) {
            return Err(StudioError::InvalidInput(
                "请先确认导入落库，再补全已绑定条目的资料与封面。".into(),
            ));
        }

        let refs: Vec<CommittedWorkRef> = refs_raw
            .as_deref()
            .and_then(|s| serde_json::from_str(s).ok())
            .unwrap_or_default();
        let ref_set: HashSet<(String, i64)> = refs
            .into_iter()
            .filter(|r| matches!(r.kind.as_str(), "anime" | "book"))
            .map(|r| (r.kind, r.work_id))
            .collect();
        if ref_set.is_empty() {
            return Err(StudioError::InvalidInput(
                "该导入批次中没有可补全 Bangumi 资料的动画或书籍条目。".into(),
            ));
        }

        let all_items = query_curator_items(&sync, &local)?;
        let mut work_ids: Vec<i64> = all_items
            .into_iter()
            .filter(|it| ref_set.contains(&(it.kind.clone(), it.id)))
            .filter(|it| {
                it.external_source.as_deref() == Some("bangumi")
                    && it
                        .external_id
                        .as_deref()
                        .is_some_and(|s| !s.trim().is_empty())
            })
            .map(|it| it.id)
            .collect();
        work_ids.sort_unstable();
        work_ids.dedup();

        if work_ids.is_empty() {
            return Err(StudioError::InvalidInput(
                "该导入批次中暂无已绑定 Bangumi 条目的作品；请先核实并绑定条目编号。".into(),
            ));
        }
        (job_session_id, file_name, work_ids)
    };

    let args = json!({
        "title": format!("补全导入批次资料与封面 · {file_name}（{} 部）", bound_work_ids.len()),
        "work_ids": bound_work_ids,
    });
    create_rehydrate_metadata_proposal(sync_db, local_db, studio_data_dir, &job_session_id, &args)
        .await
}
