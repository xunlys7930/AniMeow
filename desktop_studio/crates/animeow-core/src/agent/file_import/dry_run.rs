use super::{
    now_rfc3339, DryRunItemSample, DryRunReport, DryRunSummary, EdgeRowOverride,
    ImportItemCategory, ImportJobStatus, ImportMappingRules,
};
use crate::agent::tools_read::normalized_title;
use crate::{Result, StudioError};
use regex::Regex;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap};
use uuid::Uuid;

const MAX_SAMPLES_CONFLICT: usize = 15;
const MAX_SAMPLES_AMBIGUOUS: usize = 20;
const MAX_SAMPLES_ERROR: usize = 15;
const MAX_SAMPLES_NEW: usize = 10;

#[derive(Debug, Clone)]
struct LibWorkRef {
    id: i64,
    kind: String,
    title: String,
    original_title: String,
    status: String,
    progress: i64,
    rating: Option<i64>,
    external_id: Option<String>,
}

struct LibraryDedupIndex {
    by_norm_title: HashMap<String, Vec<LibWorkRef>>,
    by_external_id: HashMap<String, Vec<LibWorkRef>>,
}

impl LibraryDedupIndex {
    fn load(sync_conn: &Connection) -> Result<Self> {
        let mut by_norm_title: HashMap<String, Vec<LibWorkRef>> = HashMap::new();
        let mut by_external_id: HashMap<String, Vec<LibWorkRef>> = HashMap::new();

        let mut push_entry = |entry: LibWorkRef| {
            let nt = normalized_title(&entry.title);
            if !nt.is_empty() {
                by_norm_title.entry(nt.clone()).or_default().push(entry.clone());
            }
            let no = normalized_title(&entry.original_title);
            if !no.is_empty() && no != nt {
                by_norm_title.entry(no).or_default().push(entry.clone());
            }
            if let Some(ext) = entry.external_id.as_deref().map(str::trim).filter(|s| !s.is_empty())
            {
                by_external_id
                    .entry(ext.to_ascii_lowercase())
                    .or_default()
                    .push(entry);
            }
        };

        // 1. animes (包含 anime 与 book)
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, title, COALESCE(originalTitle, ''), COALESCE(subjectType, 'anime'),
                        COALESCE(status, '未看'), COALESCE(watchedEpisodes, 0),
                        COALESCE(bookReadVolumes, 0), rating, externalId
                 FROM animes
                 WHERE deletedAt IS NULL",
            )?;
            let rows = stmt.query_map([], |r| {
                let kind: String = r.get(3)?;
                let watched: i64 = r.get(5)?;
                let book_vols: i64 = r.get(6)?;
                let progress = if kind == "book" && book_vols > 0 {
                    book_vols
                } else {
                    watched
                };
                Ok(LibWorkRef {
                    id: r.get(0)?,
                    kind,
                    title: r.get(1)?,
                    original_title: r.get(2)?,
                    status: r.get(4)?,
                    progress,
                    rating: r.get(7)?,
                    external_id: r.get(8)?,
                })
            })?;
            for item in rows {
                push_entry(item?);
            }
        }

        // 2. games
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, title, COALESCE(originalTitle, ''), COALESCE(status, '想玩'),
                        COALESCE(playMinutes, 0), rating, bangumiId, vndbId
                 FROM games
                 WHERE deletedAt IS NULL",
            )?;
            let rows = stmt.query_map([], |r| {
                let rating_val: i64 = r.get(5)?;
                let bgm: Option<i64> = r.get(6)?;
                let vndb: Option<String> = r.get(7)?;
                let ext = bgm
                    .map(|id| id.to_string())
                    .or_else(|| vndb.filter(|s| !s.trim().is_empty()));
                Ok(LibWorkRef {
                    id: r.get(0)?,
                    kind: "game".to_string(),
                    title: r.get(1)?,
                    original_title: r.get(2)?,
                    status: r.get(3)?,
                    progress: r.get(4)?,
                    rating: (rating_val > 0).then_some(rating_val),
                    external_id: ext,
                })
            })?;
            for item in rows {
                push_entry(item?);
            }
        }

        // 3. audio_works
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, title, COALESCE(originalTitle, ''), COALESCE(status, '想听'),
                        COALESCE(listenedSeconds, 0), rating, workCode
                 FROM audio_works
                 WHERE deletedAt IS NULL",
            )?;
            let rows = stmt.query_map([], |r| {
                let rating_val: i64 = r.get(5)?;
                let code: String = r.get(6)?;
                Ok(LibWorkRef {
                    id: r.get(0)?,
                    kind: "audio".to_string(),
                    title: r.get(1)?,
                    original_title: r.get(2)?,
                    status: r.get(3)?,
                    progress: r.get(4)?,
                    rating: (rating_val > 0).then_some(rating_val),
                    external_id: (!code.trim().is_empty()).then_some(code),
                })
            })?;
            for item in rows {
                push_entry(item?);
            }
        }

        Ok(Self {
            by_norm_title,
            by_external_id,
        })
    }
}

/// 创建并执行导入任务 Dry-Run，返回统计与分类抽样
pub fn run_import_dry_run(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    file_id: &str,
    rules: &ImportMappingRules,
    overrides: &[EdgeRowOverride],
    existing_job_id: Option<&str>,
) -> Result<DryRunReport> {
    let file_id = file_id.trim();
    let headers_json: String = local_conn
        .query_row(
            "SELECT headers_json FROM agent_import_files WHERE id = ?1",
            params![file_id],
            |r| r.get(0),
        )
        .optional()?
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入文件句柄：{file_id}")))?;
    let headers: Vec<String> = serde_json::from_str(&headers_json)?;

    if rules.title_column.trim().is_empty() {
        return Err(StudioError::InvalidInput(
            "映射规则缺少必填字段 title_column。".into(),
        ));
    }
    if !headers.iter().any(|h| h == rules.title_column.trim()) {
        return Err(StudioError::InvalidInput(format!(
            "映射规则中的标题列「{}」不在文件表头中（可用列：{}）。",
            rules.title_column,
            headers.join("、")
        )));
    }

    let progress_re = if let Some(pat) = rules.progress_regex.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        Some(Regex::new(pat).map_err(|e| {
            StudioError::InvalidInput(format!("progress_regex 正则无效：{e}"))
        })?)
    } else {
        None
    };

    let mut raw_rows = Vec::<(i64, BTreeMap<String, String>)>::new();
    {
        let mut stmt = local_conn.prepare(
            "SELECT row_index, raw_cells_json
             FROM agent_import_file_rows
             WHERE file_id = ?1
             ORDER BY row_index ASC",
        )?;
        let iter = stmt.query_map(params![file_id], |r| {
            Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
        })?;
        for item in iter {
            let (row_index, raw_json) = item?;
            let cells: BTreeMap<String, String> = serde_json::from_str(&raw_json)?;
            raw_rows.push((row_index, cells));
        }
    }

    let override_map: HashMap<i64, &EdgeRowOverride> =
        overrides.iter().map(|o| (o.row_index, o)).collect();
    let lib_index = LibraryDedupIndex::load(sync_conn)?;
    let mut seen_in_file: HashMap<String, i64> = HashMap::new();

    struct ComputedItem {
        row_index: i64,
        category: ImportItemCategory,
        norm_title: String,
        payload_json: String,
        matched_work_id: Option<i64>,
        matched_kind: Option<String>,
        match_reason: Option<String>,
        diff_json: Option<String>,
        edge_reason: Option<String>,
        sample: DryRunItemSample,
    }

    let mut computed = Vec::<ComputedItem>::with_capacity(raw_rows.len());
    let mut new_count = 0usize;
    let mut conflict_count = 0usize;
    let mut ambiguous_count = 0usize;
    let mut error_count = 0usize;

    for (row_index, cells) in &raw_rows {
        let ov = override_map.get(row_index).copied();
        if let Some(o) = ov {
            if o.action == "skip" {
                error_count += 1;
                let title = o
                    .title
                    .clone()
                    .or_else(|| cells.get(rules.title_column.trim()).cloned())
                    .unwrap_or_default();
                let reason = "已按边缘行裁决跳过".to_string();
                let payload = json!({ "title": title, "skipped": true });
                computed.push(ComputedItem {
                    row_index: *row_index,
                    category: ImportItemCategory::Error,
                    norm_title: normalized_title(&title),
                    payload_json: payload.to_string(),
                    matched_work_id: None,
                    matched_kind: None,
                    match_reason: None,
                    diff_json: None,
                    edge_reason: Some(reason.clone()),
                    sample: DryRunItemSample {
                        row_index: *row_index,
                        category: ImportItemCategory::Error.as_str().to_string(),
                        title,
                        kind: rules.kind.clone(),
                        status: None,
                        progress: None,
                        score: None,
                        matched_work_id: None,
                        matched_kind: None,
                        match_reason: None,
                        diff: None,
                        edge_reason: Some(reason),
                    },
                });
                continue;
            }
        }

        let title = ov
            .and_then(|o| o.title.as_deref())
            .or_else(|| cells.get(rules.title_column.trim()).map(String::as_str))
            .map(str::trim)
            .unwrap_or("")
            .to_string();

        if title.is_empty() {
            error_count += 1;
            let reason = "标题列为空，无法识别作品".to_string();
            computed.push(ComputedItem {
                row_index: *row_index,
                category: ImportItemCategory::Error,
                norm_title: String::new(),
                payload_json: json!({ "raw": cells }).to_string(),
                matched_work_id: None,
                matched_kind: None,
                match_reason: None,
                diff_json: None,
                edge_reason: Some(reason.clone()),
                sample: DryRunItemSample {
                    row_index: *row_index,
                    category: ImportItemCategory::Error.as_str().to_string(),
                    title: String::new(),
                    kind: rules.kind.clone(),
                    status: None,
                    progress: None,
                    score: None,
                    matched_work_id: None,
                    matched_kind: None,
                    match_reason: None,
                    diff: None,
                    edge_reason: Some(reason),
                },
            });
            continue;
        }

        let original_title = ov
            .and_then(|o| o.original_title.as_deref())
            .or_else(|| {
                rules
                    .original_title_column
                    .as_deref()
                    .and_then(|c| cells.get(c.trim()).map(String::as_str))
            })
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);

        let mut edge_reasons = Vec::<String>::new();

        // 1. 媒介类型解析
        let raw_kind = ov
            .and_then(|o| o.kind.as_deref())
            .or_else(|| {
                rules
                    .kind_column
                    .as_deref()
                    .and_then(|c| cells.get(c.trim()).map(String::as_str))
            })
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let kind = resolve_kind(raw_kind, &rules.kind, &rules.kind_synonyms, &mut edge_reasons);

        // 2. 状态解析
        let raw_status = ov
            .and_then(|o| o.status.as_deref())
            .or_else(|| {
                rules
                    .status_column
                    .as_deref()
                    .and_then(|c| cells.get(c.trim()).map(String::as_str))
            })
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let status = raw_status.and_then(|raw| {
            resolve_status(raw, &kind, &rules.status_synonyms, &mut edge_reasons)
        });

        // 3. 进度解析
        let progress = if let Some(p) = ov.and_then(|o| o.progress) {
            Some(p)
        } else if let Some(col) = rules.progress_column.as_deref() {
            cells
                .get(col.trim())
                .map(String::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .and_then(|raw| parse_progress_value(raw, progress_re.as_ref(), &mut edge_reasons))
        } else {
            None
        };

        // 4. 评分解析
        let score = if let Some(s) = ov.and_then(|o| o.score) {
            Some(s)
        } else if let Some(col) = rules.score_column.as_deref() {
            cells
                .get(col.trim())
                .map(String::as_str)
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .and_then(|raw| parse_score_value(raw, &mut edge_reasons))
        } else {
            None
        };

        // 5. 标签 / 备注 / 首播日期 / 外部 ID
        let tags: Vec<String> = if let Some(t) = ov.and_then(|o| o.tags.as_ref()) {
            t.clone()
        } else if let Some(col) = rules.tags_column.as_deref() {
            cells
                .get(col.trim())
                .map(|s| split_tags(s))
                .unwrap_or_default()
        } else {
            Vec::new()
        };

        let notes = ov
            .and_then(|o| o.notes.as_deref())
            .or_else(|| {
                rules
                    .notes_column
                    .as_deref()
                    .and_then(|c| cells.get(c.trim()).map(String::as_str))
            })
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);

        let release_date = rules
            .release_date_column
            .as_deref()
            .and_then(|c| cells.get(c.trim()).map(String::as_str))
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);

        let external_id = rules
            .external_id_column
            .as_deref()
            .and_then(|c| cells.get(c.trim()).map(String::as_str))
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);

        let norm_title = normalized_title(&title);
        if norm_title.is_empty() {
            error_count += 1;
            let reason = "标题仅含标点或空白字符，归一化后为空".to_string();
            computed.push(ComputedItem {
                row_index: *row_index,
                category: ImportItemCategory::Error,
                norm_title,
                payload_json: json!({ "title": title }).to_string(),
                matched_work_id: None,
                matched_kind: None,
                match_reason: None,
                diff_json: None,
                edge_reason: Some(reason.clone()),
                sample: DryRunItemSample {
                    row_index: *row_index,
                    category: ImportItemCategory::Error.as_str().to_string(),
                    title,
                    kind,
                    status,
                    progress,
                    score,
                    matched_work_id: None,
                    matched_kind: None,
                    match_reason: None,
                    diff: None,
                    edge_reason: Some(reason),
                },
            });
            continue;
        }

        // 检查文件内部重复行
        let file_dedup_key = format!("{kind}::{norm_title}");
        if let Some(first_row) = seen_in_file.get(&file_dedup_key) {
            if ov.is_none() {
                edge_reasons.push(format!("文件内与第 {first_row} 行标题重复"));
            }
        } else {
            seen_in_file.insert(file_dedup_key, *row_index);
        }

        let payload = json!({
            "title": title,
            "originalTitle": original_title,
            "kind": kind,
            "status": status,
            "progress": progress,
            "score": score,
            "clearScoreOnEmpty": rules.clear_score_on_empty && score.is_none(),
            "tags": tags,
            "notes": notes,
            "releaseDate": release_date,
            "externalId": external_id,
            "conflictStrategy": rules.conflict_strategy,
        });

        // 全库去重比对
        let (category, matched_work_id, matched_kind, match_reason, diff_val) = if !edge_reasons.is_empty() {
            (ImportItemCategory::Ambiguous, None, None, None, None)
        } else if let Some(o) = ov.filter(|o| o.action == "force_new") {
            let _ = o;
            (ImportItemCategory::New, None, None, None, None)
        } else if let Some(bind_id) = ov.filter(|o| o.action == "bind_work_id").and_then(|o| o.matched_work_id) {
            (
                ImportItemCategory::Conflict,
                Some(bind_id),
                Some(kind.clone()),
                Some("边缘行裁决指定绑定".to_string()),
                None,
            )
        } else {
            match_against_library(
                &lib_index,
                &norm_title,
                original_title.as_deref(),
                external_id.as_deref(),
                &kind,
                status.as_deref(),
                progress,
                score,
                &mut edge_reasons,
            )
        };

        match category {
            ImportItemCategory::New => new_count += 1,
            ImportItemCategory::Conflict => conflict_count += 1,
            ImportItemCategory::Ambiguous => ambiguous_count += 1,
            ImportItemCategory::Error => error_count += 1,
        }

        let edge_reason = (!edge_reasons.is_empty()).then(|| edge_reasons.join("；"));
        let diff_json = diff_val.as_ref().map(|v| v.to_string());

        computed.push(ComputedItem {
            row_index: *row_index,
            category,
            norm_title,
            payload_json: payload.to_string(),
            matched_work_id,
            matched_kind: matched_kind.clone(),
            match_reason: match_reason.clone(),
            diff_json,
            edge_reason: edge_reason.clone(),
            sample: DryRunItemSample {
                row_index: *row_index,
                category: category.as_str().to_string(),
                title,
                kind,
                status,
                progress,
                score,
                matched_work_id,
                matched_kind,
                match_reason,
                diff: diff_val,
                edge_reason,
            },
        });
    }

    let job_id = existing_job_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("imp_{}", &Uuid::new_v4().simple().to_string()[..12]));

    let summary = DryRunSummary {
        total_rows: raw_rows.len(),
        new_count,
        conflict_count,
        ambiguous_count,
        error_count,
    };

    let rules_json = serde_json::to_string(rules)?;
    let overrides_json = serde_json::to_string(overrides)?;
    let summary_json = serde_json::to_string(&summary)?;
    let now = now_rfc3339();

    local_conn.execute_batch("BEGIN IMMEDIATE")?;
    let write_res: Result<()> = (|| {
        local_conn.execute(
            "INSERT INTO agent_import_jobs (
                id, session_id, file_id, target_kind, rules_json, overrides_json,
                status, summary_json, error_message, created_at, updated_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, NULL, ?9, ?9)
             ON CONFLICT(id) DO UPDATE SET
                rules_json = excluded.rules_json,
                overrides_json = excluded.overrides_json,
                status = excluded.status,
                summary_json = excluded.summary_json,
                error_message = NULL,
                updated_at = excluded.updated_at",
            params![
                job_id,
                session_id,
                file_id,
                rules.kind,
                rules_json,
                overrides_json,
                ImportJobStatus::DryRunReady.as_str(),
                summary_json,
                now,
            ],
        )?;
        local_conn.execute(
            "DELETE FROM agent_import_job_items WHERE job_id = ?1",
            params![job_id],
        )?;

        let mut stmt = local_conn.prepare(
            "INSERT INTO agent_import_job_items (
                job_id, row_index, category, normalized_title, parsed_payload_json,
                matched_work_id, matched_kind, match_reason, diff_json, edge_reason
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
        )?;
        for item in &computed {
            stmt.execute(params![
                job_id,
                item.row_index,
                item.category.as_str(),
                item.norm_title,
                item.payload_json,
                item.matched_work_id,
                item.matched_kind,
                item.match_reason,
                item.diff_json,
                item.edge_reason,
            ])?;
        }
        Ok(())
    })();

    match write_res {
        Ok(()) => local_conn.execute_batch("COMMIT")?,
        Err(err) => {
            let _ = local_conn.execute_batch("ROLLBACK");
            return Err(err);
        }
    }

    let mut conflict_samples = Vec::new();
    let mut ambiguous_samples = Vec::new();
    let mut error_samples = Vec::new();
    let mut new_samples = Vec::new();

    for item in computed {
        match item.category {
            ImportItemCategory::Conflict if conflict_samples.len() < MAX_SAMPLES_CONFLICT => {
                conflict_samples.push(item.sample);
            }
            ImportItemCategory::Ambiguous if ambiguous_samples.len() < MAX_SAMPLES_AMBIGUOUS => {
                ambiguous_samples.push(item.sample);
            }
            ImportItemCategory::Error if error_samples.len() < MAX_SAMPLES_ERROR => {
                error_samples.push(item.sample);
            }
            ImportItemCategory::New if new_samples.len() < MAX_SAMPLES_NEW => {
                new_samples.push(item.sample);
            }
            _ => {}
        }
    }

    Ok(DryRunReport {
        import_job_id: job_id,
        file_id: file_id.to_string(),
        status: ImportJobStatus::DryRunReady.as_str().to_string(),
        summary,
        conflict_samples,
        ambiguous_samples,
        error_samples,
        new_samples,
    })
}

/// 对已有的 `import_job_id` 追加或更新边缘行裁决并重跑 Dry-Run
pub fn apply_overrides_and_rerun_dry_run(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    job_id: &str,
    new_overrides: &[EdgeRowOverride],
) -> Result<DryRunReport> {
    let job_id = job_id.trim();
    let row: Option<(String, String, String)> = local_conn
        .query_row(
            "SELECT file_id, rules_json, overrides_json FROM agent_import_jobs WHERE id = ?1",
            params![job_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .optional()?;
    let (file_id, rules_json, old_overrides_json) = row
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入预演任务：{job_id}")))?;
    let rules: ImportMappingRules = serde_json::from_str(&rules_json)?;
    let mut merged: BTreeMap<i64, EdgeRowOverride> = serde_json::from_str::<Vec<EdgeRowOverride>>(&old_overrides_json)
        .unwrap_or_default()
        .into_iter()
        .map(|o| (o.row_index, o))
        .collect();
    for ov in new_overrides {
        merged.insert(ov.row_index, ov.clone());
    }
    let merged_vec: Vec<EdgeRowOverride> = merged.into_values().collect();
    run_import_dry_run(
        sync_conn,
        local_conn,
        session_id,
        &file_id,
        &rules,
        &merged_vec,
        Some(job_id),
    )
}

/// 分页查询 Dry-Run 预演明细（按分类过滤）
pub fn query_import_job_items(
    local_conn: &Connection,
    job_id: &str,
    category: Option<&str>,
    offset: usize,
    limit: usize,
) -> Result<Value> {
    query_import_job_items_filtered(local_conn, job_id, category, None, offset, limit)
}

/// 分页查询 Dry-Run 预演明细（支持分类过滤 + 标题关键字筛选）
pub fn query_import_job_items_filtered(
    local_conn: &Connection,
    job_id: &str,
    category: Option<&str>,
    search: Option<&str>,
    offset: usize,
    limit: usize,
) -> Result<Value> {
    let job_id = job_id.trim();
    let summary_json: String = local_conn
        .query_row(
            "SELECT summary_json FROM agent_import_jobs WHERE id = ?1",
            params![job_id],
            |r| r.get(0),
        )
        .optional()?
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入预演任务：{job_id}")))?;

    let cat_filter = match category.map(str::trim).filter(|s| !s.is_empty() && *s != "all") {
        Some(raw) => {
            let parsed = ImportItemCategory::from_str(raw).ok_or_else(|| {
                StudioError::InvalidInput(format!(
                    "无效分类「{raw}」，可选：all / new / conflict / ambiguous / error"
                ))
            })?;
            Some(parsed.as_str().to_string())
        }
        None => None,
    };

    let search_like = search
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(|s| format!("%{}%", s.to_lowercase()));

    let safe_limit = limit.clamp(1, 200) as i64;
    let safe_offset = offset as i64;
    let mut items = Vec::<Value>::new();

    let mut where_parts = vec!["job_id = ?1".to_string()];
    let mut sql_params: Vec<rusqlite::types::Value> = vec![job_id.to_string().into()];
    if let Some(cat) = &cat_filter {
        where_parts.push(format!("category = ?{}", sql_params.len() + 1));
        sql_params.push(cat.clone().into());
    }
    if let Some(like) = &search_like {
        let idx = sql_params.len() + 1;
        where_parts.push(format!(
            "(LOWER(normalized_title) LIKE ?{idx} OR LOWER(parsed_payload_json) LIKE ?{idx})"
        ));
        sql_params.push(like.clone().into());
    }
    let where_clause = where_parts.join(" AND ");

    let total_filtered_count: i64 = local_conn.query_row(
        &format!("SELECT COUNT(*) FROM agent_import_job_items WHERE {where_clause}"),
        rusqlite::params_from_iter(sql_params.iter()),
        |r| r.get(0),
    )?;

    let mut page_params = sql_params;
    let limit_idx = page_params.len() + 1;
    let offset_idx = page_params.len() + 2;
    page_params.push(safe_limit.into());
    page_params.push(safe_offset.into());

    let mut stmt = local_conn.prepare(&format!(
        "SELECT row_index, category, normalized_title, parsed_payload_json,
                matched_work_id, matched_kind, match_reason, diff_json, edge_reason
         FROM agent_import_job_items
         WHERE {where_clause}
         ORDER BY row_index ASC
         LIMIT ?{limit_idx} OFFSET ?{offset_idx}"
    ))?;
    let iter = stmt.query_map(rusqlite::params_from_iter(page_params.iter()), row_to_item_json)?;
    for item in iter {
        items.push(item?);
    }

    let summary: Value = serde_json::from_str(&summary_json).unwrap_or_else(|_| json!({}));
    Ok(json!({
        "importJobId": job_id,
        "category": cat_filter.unwrap_or_else(|| "all".to_string()),
        "offset": offset,
        "returnedCount": items.len(),
        "totalFilteredCount": total_filtered_count,
        "summary": summary,
        "items": items,
    }))
}

fn row_to_item_json(r: &rusqlite::Row<'_>) -> rusqlite::Result<Value> {
    let payload_str: String = r.get(3)?;
    let diff_str: Option<String> = r.get(7)?;
    let payload: Value = serde_json::from_str(&payload_str).unwrap_or_else(|_| json!({}));
    let diff: Option<Value> = diff_str.and_then(|s| serde_json::from_str(&s).ok());
    Ok(json!({
        "rowIndex": r.get::<_, i64>(0)?,
        "category": r.get::<_, String>(1)?,
        "normalizedTitle": r.get::<_, String>(2)?,
        "payload": payload,
        "matchedWorkId": r.get::<_, Option<i64>>(4)?,
        "matchedKind": r.get::<_, Option<String>>(5)?,
        "matchReason": r.get::<_, Option<String>>(6)?,
        "diff": diff,
        "edgeReason": r.get::<_, Option<String>>(8)?,
    }))
}

fn resolve_kind(
    raw: Option<&str>,
    default_kind: &str,
    synonyms: &BTreeMap<String, String>,
    edge_reasons: &mut Vec<String>,
) -> String {
    let normalize_k = |s: &str| -> Option<String> {
        let low = s.trim().to_ascii_lowercase();
        match low.as_str() {
            "anime" | "动画" | "番剧" | "tv" | "ova" | "剧场版" | "映画" => {
                Some("anime".to_string())
            }
            "book" | "书籍" | "轻小说" | "小说" | "漫画" | "manga" | "novel" => {
                Some("book".to_string())
            }
            "game" | "游戏" | "galgame" | "视觉小说" => Some("game".to_string()),
            "audio" | "音声" | "广播剧" | "asmr" => Some("audio".to_string()),
            _ => None,
        }
    };

    if let Some(r) = raw {
        if let Some(mapped) = synonyms.get(r).and_then(|v| normalize_k(v)) {
            return mapped;
        }
        if let Some(direct) = normalize_k(r) {
            return direct;
        }
        edge_reasons.push(format!("无法识别媒介类型「{r}」"));
    }

    normalize_k(default_kind).unwrap_or_else(|| "anime".to_string())
}

fn resolve_status(
    raw: &str,
    kind: &str,
    synonyms: &BTreeMap<String, String>,
    edge_reasons: &mut Vec<String>,
) -> Option<String> {
    let trimmed = raw.trim();
    if let Some(mapped) = synonyms.get(trimmed) {
        return Some(mapped.clone());
    }
    let low = trimmed.to_ascii_lowercase();
    let canonical = match low.as_str() {
        "未看" | "想看" | "想读" | "想玩" | "想听" | "计划" | "待看" | "wish" | "plan" => {
            match kind {
                "game" => "想玩",
                "audio" => "想听",
                _ => "想看",
            }
        }
        "在看" | "在读" | "在玩" | "在听" | "追番" | "追番中" | "连载中" | "watching"
        | "reading" | "playing" => match kind {
            "game" => "在玩",
            "audio" => "在听",
            _ => "在看",
        },
        "已看" | "看完" | "补完" | "已读" | "读完" | "已玩" | "通关" | "已听" | "听完"
        | "completed" | "watched" | "done" => match kind {
            "game" => "已玩",
            "audio" => "已听",
            _ => "已看",
        },
        "搁置" | "暂停" | "on_hold" | "hold" => "搁置",
        "抛弃" | "弃番" | "弃坑" | "dropped" | "drop" => "抛弃",
        _ => {
            edge_reasons.push(format!("无法识别状态「{trimmed}」"));
            return None;
        }
    };
    Some(canonical.to_string())
}

fn parse_progress_value(
    raw: &str,
    custom_re: Option<&Regex>,
    edge_reasons: &mut Vec<String>,
) -> Option<i64> {
    let trimmed = raw.trim();
    if let Some(re) = custom_re {
        if let Some(caps) = re.captures(trimmed) {
            let matched = caps.get(1).or_else(|| caps.get(0)).map(|m| m.as_str()).unwrap_or("");
            if let Ok(v) = matched.parse::<i64>() {
                return Some(v.max(0));
            }
        }
        edge_reasons.push(format!("进度「{trimmed}」未匹配规则"));
        return None;
    }

    if let Ok(v) = trimmed.parse::<i64>() {
        return Some(v.max(0));
    }

    // 处理常见 "12/24"、"第12集"、"第 3 卷"
    if let Some((left, _)) = trimmed.split_once('/') {
        if let Ok(v) = left.trim().parse::<i64>() {
            return Some(v.max(0));
        }
    }
    let digits: String = trimmed
        .chars()
        .skip_while(|c| !c.is_ascii_digit())
        .take_while(|c| c.is_ascii_digit())
        .collect();
    if !digits.is_empty() && !trimmed.contains('-') && !trimmed.contains('~') {
        if let Ok(v) = digits.parse::<i64>() {
            return Some(v.max(0));
        }
    }

    edge_reasons.push(format!("进度「{trimmed}」含歧义文本，需裁决"));
    None
}

fn parse_score_value(raw: &str, edge_reasons: &mut Vec<String>) -> Option<i64> {
    let trimmed = raw.trim().trim_end_matches('分').trim();
    if let Ok(f) = trimmed.parse::<f64>() {
        if (0.0..=10.0).contains(&f) {
            return Some(f.round() as i64);
        }
        edge_reasons.push(format!("评分「{trimmed}」超出 0~10 范围"));
        return None;
    }
    edge_reasons.push(format!("评分「{trimmed}」非数字，需裁决"));
    None
}

fn split_tags(raw: &str) -> Vec<String> {
    raw.split([',', '，', '/', '|', '、', ';', '；'])
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .collect()
}

fn match_against_library(
    index: &LibraryDedupIndex,
    norm_title: &str,
    original_title: Option<&str>,
    external_id: Option<&str>,
    kind: &str,
    status: Option<&str>,
    progress: Option<i64>,
    score: Option<i64>,
    edge_reasons: &mut Vec<String>,
) -> (
    ImportItemCategory,
    Option<i64>,
    Option<String>,
    Option<String>,
    Option<Value>,
) {
    // 1. 优先外部 ID 精确匹配
    if let Some(ext) = external_id.map(str::trim).filter(|s| !s.is_empty()) {
        if let Some(hits) = index.by_external_id.get(&ext.to_ascii_lowercase()) {
            let same_kind: Vec<&LibWorkRef> = hits.iter().filter(|w| w.kind == kind).collect();
            if same_kind.len() == 1 {
                let w = same_kind[0];
                let diff = build_diff(w, status, progress, score);
                return (
                    ImportItemCategory::Conflict,
                    Some(w.id),
                    Some(w.kind.clone()),
                    Some("外部 ID 精确匹配".to_string()),
                    Some(diff),
                );
            } else if same_kind.len() > 1 {
                edge_reasons.push(format!("库内存在 {} 条相同外部 ID 记录", same_kind.len()));
                return (ImportItemCategory::Ambiguous, None, None, None, None);
            }
        }
    }

    // 2. 标题归一化匹配（含原名交叉）
    let mut candidates = Vec::<&LibWorkRef>::new();
    let mut seen_ids = HashMap::<(String, i64), ()>::new();
    for key in std::iter::once(norm_title.to_string()).chain(
        original_title
            .map(normalized_title)
            .filter(|s| !s.is_empty() && s != norm_title),
    ) {
        if let Some(list) = index.by_norm_title.get(&key) {
            for w in list {
                if seen_ids.insert((w.kind.clone(), w.id), ()).is_none() {
                    candidates.push(w);
                }
            }
        }
    }

    if candidates.is_empty() {
        return (ImportItemCategory::New, None, None, None, None);
    }

    let same_kind: Vec<&LibWorkRef> = candidates.iter().copied().filter(|w| w.kind == kind).collect();
    if same_kind.len() == 1 {
        let w = same_kind[0];
        let diff = build_diff(w, status, progress, score);
        return (
            ImportItemCategory::Conflict,
            Some(w.id),
            Some(w.kind.clone()),
            Some("标题归一化精确匹配".to_string()),
            Some(diff),
        );
    }
    if same_kind.len() > 1 {
        edge_reasons.push(format!("库内存在 {} 条同名同类型记录，需确认归属", same_kind.len()));
        return (ImportItemCategory::Ambiguous, None, None, None, None);
    }

    // 仅命中了其他媒介类型
    edge_reasons.push(format!(
        "库内存在同名但不同媒介类型的作品（{}）",
        candidates[0].kind
    ));
    (ImportItemCategory::Ambiguous, None, None, None, None)
}

fn build_diff(
    existing: &LibWorkRef,
    status: Option<&str>,
    progress: Option<i64>,
    score: Option<i64>,
) -> Value {
    json!({
        "existingTitle": existing.title,
        "existingStatus": existing.status,
        "importStatus": status,
        "existingProgress": existing.progress,
        "importProgress": progress,
        "existingRating": existing.rating,
        "importScore": score,
    })
}
