pub mod commit;
pub mod dry_run;
pub mod parser;

use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;

/// 导入任务状态枚举（单一事实来源）
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ImportJobStatus {
    Draft,
    DryRunReady,
    Committed,
    Reverted,
    Failed,
}

impl ImportJobStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Draft => "draft",
            Self::DryRunReady => "dry_run_ready",
            Self::Committed => "committed",
            Self::Reverted => "reverted",
            Self::Failed => "failed",
        }
    }

    pub fn from_str(raw: &str) -> Option<Self> {
        match raw.trim() {
            "draft" => Some(Self::Draft),
            "dry_run_ready" => Some(Self::DryRunReady),
            "committed" => Some(Self::Committed),
            "reverted" => Some(Self::Reverted),
            "failed" => Some(Self::Failed),
            _ => None,
        }
    }
}

pub fn is_import_job_committed_status(raw: &str) -> bool {
    matches!(ImportJobStatus::from_str(raw), Some(ImportJobStatus::Committed))
}

pub fn is_import_job_ready_status(raw: &str) -> bool {
    matches!(
        ImportJobStatus::from_str(raw),
        Some(ImportJobStatus::DryRunReady | ImportJobStatus::Reverted)
    )
}

/// Dry-Run 明细分类枚举（单一事实来源）
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ImportItemCategory {
    New,
    Conflict,
    Ambiguous,
    Error,
}

impl ImportItemCategory {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::New => "new",
            Self::Conflict => "conflict",
            Self::Ambiguous => "ambiguous",
            Self::Error => "error",
        }
    }

    pub fn from_str(raw: &str) -> Option<Self> {
        match raw.trim() {
            "new" => Some(Self::New),
            "conflict" => Some(Self::Conflict),
            "ambiguous" => Some(Self::Ambiguous),
            "error" => Some(Self::Error),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ColumnValueCount {
    pub value: String,
    pub count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ColumnProfile {
    pub name: String,
    pub non_empty_count: usize,
    pub empty_rate: f64,
    pub unique_count: usize,
    pub top_values: Vec<ColumnValueCount>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ParsedImportRow {
    pub row_index: i64,
    pub cells: BTreeMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FileHealthCard {
    pub file_id: String,
    pub file_name: String,
    pub file_ext: String,
    pub sheet_name: String,
    pub available_sheets: Vec<String>,
    pub encoding_note: Option<String>,
    pub total_rows: usize,
    pub headers: Vec<String>,
    pub column_stats: Vec<ColumnProfile>,
    pub head_rows: Vec<ParsedImportRow>,
    pub tail_rows: Vec<ParsedImportRow>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub struct ImportMappingRules {
    /// 目标媒介类型："auto" | "anime" | "book" | "game" | "audio"
    #[serde(default = "default_auto_kind")]
    pub kind: String,
    /// 必填：标题列名
    pub title_column: String,
    pub original_title_column: Option<String>,
    pub kind_column: Option<String>,
    #[serde(default)]
    pub kind_synonyms: BTreeMap<String, String>,
    pub status_column: Option<String>,
    #[serde(default)]
    pub status_synonyms: BTreeMap<String, String>,
    pub progress_column: Option<String>,
    pub progress_regex: Option<String>,
    pub score_column: Option<String>,
    #[serde(default)]
    pub clear_score_on_empty: bool,
    pub tags_column: Option<String>,
    pub notes_column: Option<String>,
    pub release_date_column: Option<String>,
    pub external_id_column: Option<String>,
    /// 冲突策略："skip_existing" | "fill_missing" | "overwrite_non_user" | "prefer_import"
    #[serde(default = "default_conflict_strategy")]
    pub conflict_strategy: String,
}

fn default_auto_kind() -> String {
    "auto".to_string()
}

fn default_conflict_strategy() -> String {
    "fill_missing".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub struct EdgeRowOverride {
    pub row_index: i64,
    /// "apply" | "skip" | "force_new" | "bind_work_id"
    #[serde(default = "default_override_action")]
    pub action: String,
    pub title: Option<String>,
    pub original_title: Option<String>,
    pub kind: Option<String>,
    pub status: Option<String>,
    pub progress: Option<i64>,
    pub score: Option<i64>,
    pub tags: Option<Vec<String>>,
    pub notes: Option<String>,
    pub matched_work_id: Option<i64>,
}

fn default_override_action() -> String {
    "apply".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DryRunSummary {
    pub total_rows: usize,
    pub new_count: usize,
    pub conflict_count: usize,
    pub ambiguous_count: usize,
    pub error_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DryRunItemSample {
    pub row_index: i64,
    pub category: String,
    pub title: String,
    pub kind: String,
    pub status: Option<String>,
    pub progress: Option<i64>,
    pub score: Option<i64>,
    pub matched_work_id: Option<i64>,
    pub matched_kind: Option<String>,
    pub match_reason: Option<String>,
    pub diff: Option<Value>,
    pub edge_reason: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DryRunReport {
    pub import_job_id: String,
    pub file_id: String,
    pub status: String,
    pub summary: DryRunSummary,
    pub conflict_samples: Vec<DryRunItemSample>,
    pub ambiguous_samples: Vec<DryRunItemSample>,
    pub error_samples: Vec<DryRunItemSample>,
    pub new_samples: Vec<DryRunItemSample>,
}

/// 清空会话消息时：清理未提交的导入预演任务与不再被已提交任务引用的解析文件
pub fn cleanup_session_import_data_on_clear(conn: &Connection, session_id: &str) -> Result<()> {
    conn.execute(
        "DELETE FROM agent_import_jobs WHERE session_id = ?1 AND status != ?2",
        params![session_id, ImportJobStatus::Committed.as_str()],
    )?;
    conn.execute(
        "DELETE FROM agent_import_files
         WHERE session_id = ?1
           AND id NOT IN (SELECT DISTINCT file_id FROM agent_import_jobs WHERE session_id = ?1)",
        params![session_id],
    )?;
    Ok(())
}

/// 删除整个会话时：清理该会话下的所有导入任务与解析文件（级联清理明细与解析行）
pub fn delete_session_import_data(conn: &Connection, session_id: &str) -> Result<()> {
    conn.execute(
        "DELETE FROM agent_import_jobs WHERE session_id = ?1",
        params![session_id],
    )?;
    conn.execute(
        "DELETE FROM agent_import_files WHERE session_id = ?1",
        params![session_id],
    )?;
    Ok(())
}

/// 读取已落盘文件的体检卡
pub fn get_import_file_health_card(conn: &Connection, file_id: &str) -> Result<FileHealthCard> {
    let profile_json: String = conn
        .query_row(
            "SELECT profile_json FROM agent_import_files WHERE id = ?1",
            params![file_id.trim()],
            |r| r.get(0),
        )
        .optional()?
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入文件句柄：{file_id}")))?;
    let card: FileHealthCard = serde_json::from_str(&profile_json)?;
    Ok(card)
}

/// 分页读取已落盘文件的原始解析行（支持指定行号区间或分页）
pub fn read_import_file_rows(
    conn: &Connection,
    file_id: &str,
    offset: usize,
    limit: usize,
    row_indices: Option<&[i64]>,
) -> Result<Value> {
    let exists: Option<i64> = conn
        .query_row(
            "SELECT total_rows FROM agent_import_files WHERE id = ?1",
            params![file_id.trim()],
            |r| r.get(0),
        )
        .optional()?;
    let total_rows = exists
        .ok_or_else(|| StudioError::InvalidInput(format!("未找到导入文件句柄：{file_id}")))?;

    let mut rows = Vec::<ParsedImportRow>::new();
    if let Some(indices) = row_indices.filter(|s| !s.is_empty()) {
        let mut stmt = conn.prepare(
            "SELECT row_index, raw_cells_json FROM agent_import_file_rows WHERE file_id = ?1 AND row_index = ?2",
        )?;
        for &idx in indices.iter().take(100) {
            if let Some((row_index, raw_json)) = stmt
                .query_row(params![file_id.trim(), idx], |r| {
                    Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
                })
                .optional()?
            {
                let cells: BTreeMap<String, String> = serde_json::from_str(&raw_json)?;
                rows.push(ParsedImportRow { row_index, cells });
            }
        }
    } else {
        let safe_limit = limit.clamp(1, 100) as i64;
        let safe_offset = offset as i64;
        let mut stmt = conn.prepare(
            "SELECT row_index, raw_cells_json
             FROM agent_import_file_rows
             WHERE file_id = ?1
             ORDER BY row_index ASC
             LIMIT ?2 OFFSET ?3",
        )?;
        let iter = stmt.query_map(params![file_id.trim(), safe_limit, safe_offset], |r| {
            Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
        })?;
        for item in iter {
            let (row_index, raw_json) = item?;
            let cells: BTreeMap<String, String> = serde_json::from_str(&raw_json)?;
            rows.push(ParsedImportRow { row_index, cells });
        }
    }

    Ok(json!({
        "fileId": file_id.trim(),
        "totalRows": total_rows,
        "offset": offset,
        "returnedCount": rows.len(),
        "rows": rows,
    }))
}

pub(crate) fn now_rfc3339() -> String {
    Utc::now().to_rfc3339()
}

/// 供工具路由器调用：解析本地文件并生成体检卡，或回查已有 `file_id` 的体检卡/分页行
pub fn exec_inspect_import_file(
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<Value> {
    let file_id_opt = args
        .get("file_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty());

    if let Some(file_id) = file_id_opt {
        let row_indices: Option<Vec<i64>> = args
            .get("row_indices")
            .and_then(Value::as_array)
            .map(|arr| arr.iter().filter_map(Value::as_i64).collect());

        let has_paging = args.get("offset").is_some()
            || args.get("limit").is_some()
            || row_indices.as_ref().is_some_and(|v| !v.is_empty());

        if has_paging {
            let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
            let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(30) as usize;
            return read_import_file_rows(
                local_conn,
                file_id,
                offset,
                limit,
                row_indices.as_deref(),
            );
        }

        let card = get_import_file_health_card(local_conn, file_id)?;
        return Ok(serde_json::to_value(card)?);
    }

    if let Some(file_path_str) = args
        .get("file_path")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let sheet_name = args.get("sheet_name").and_then(Value::as_str);
        let card = parser::parse_and_store_import_file(
            local_conn,
            session_id,
            std::path::Path::new(file_path_str),
            sheet_name,
        )?;
        return Ok(serde_json::to_value(card)?);
    }

    Err(StudioError::InvalidInput(
        "请提供 file_id（已解析文件句柄）或 file_path（新解析文件）。".into(),
    ))
}

/// 供工具路由器调用：运行声明式映射规则 Dry-Run、追加边缘行裁决或分页查看预演结果
pub fn exec_prepare_import_dry_run(
    sync_conn: &Connection,
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<Value> {
    if let Some(job_id) = args
        .get("import_job_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        if let Some(overrides_val) = args.get("overrides").and_then(Value::as_array) {
            let overrides: Vec<EdgeRowOverride> =
                serde_json::from_value(Value::Array(overrides_val.clone()))?;
            let report = dry_run::apply_overrides_and_rerun_dry_run(
                sync_conn,
                local_conn,
                session_id,
                job_id,
                &overrides,
            )?;
            return Ok(serde_json::to_value(report)?);
        }
        let category = args.get("category").and_then(Value::as_str);
        let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
        let limit = args.get("limit").and_then(Value::as_u64).unwrap_or(30) as usize;
        return dry_run::query_import_job_items(local_conn, job_id, category, offset, limit);
    }

    let file_id = args
        .get("file_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| {
            StudioError::InvalidInput("请提供 file_id + rules（新建预演）或 import_job_id（裁决/分页查看）。".into())
        })?;
    let rules_val = args
        .get("rules")
        .cloned()
        .ok_or_else(|| StudioError::InvalidInput("新建预演任务必须提供 rules 映射规则。".into()))?;
    let rules: ImportMappingRules = serde_json::from_value(rules_val)?;
    let overrides: Vec<EdgeRowOverride> = args
        .get("overrides")
        .cloned()
        .map(serde_json::from_value)
        .transpose()?
        .unwrap_or_default();

    let report = dry_run::run_import_dry_run(
        sync_conn,
        local_conn,
        session_id,
        file_id,
        &rules,
        &overrides,
        None,
    )?;
    Ok(serde_json::to_value(report)?)
}

/// 供会话压缩摘要汇总活跃的 `file_id` 与 `import_job_id` 句柄
pub fn summarize_session_import_handles(conn: &Connection, session_id: &str) -> Vec<String> {
    let mut lines = Vec::new();
    if let Ok(mut stmt) = conn.prepare(
        "SELECT id, file_name, total_rows FROM agent_import_files
         WHERE session_id = ?1 ORDER BY created_at DESC LIMIT 3",
    ) {
        if let Ok(rows) = stmt.query_map(params![session_id], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, i64>(2)?,
            ))
        }) {
            let items: Vec<String> = rows
                .flatten()
                .map(|(id, name, total)| format!("{id}（{name}，共 {total} 行）"))
                .collect();
            if !items.is_empty() {
                lines.push(format!("- 已解析的导入文件句柄：{}", items.join("；")));
            }
        }
    }
    if let Ok(mut stmt) = conn.prepare(
        "SELECT id, file_id, status, summary_json FROM agent_import_jobs
         WHERE session_id = ?1 ORDER BY updated_at DESC LIMIT 3",
    ) {
        if let Ok(rows) = stmt.query_map(params![session_id], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
            ))
        }) {
            let items: Vec<String> = rows
                .flatten()
                .map(|(id, fid, status, sjson)| {
                    let s: Value = serde_json::from_str(&sjson).unwrap_or_else(|_| json!({}));
                    let n = s["newCount"].as_u64().unwrap_or(0);
                    let c = s["conflictCount"].as_u64().unwrap_or(0);
                    let a = s["ambiguousCount"].as_u64().unwrap_or(0);
                    format!("{id}（文件 {fid}，状态 {status}，新增 {n}/冲突 {c}/待确认 {a}）")
                })
                .collect();
            if !items.is_empty() {
                lines.push(format!("- 导入预演任务句柄：{}", items.join("；")));
            }
        }
    }
    lines
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImportJobSummary {
    pub id: String,
    pub session_id: String,
    pub file_id: String,
    pub file_name: String,
    pub target_kind: String,
    pub status: String,
    pub summary: DryRunSummary,
    pub committed_count: usize,
    pub verify_job_id: Option<String>,
    pub can_revert: bool,
    pub can_start_verify: bool,
    pub can_rehydrate_bound: bool,
    pub bound_rehydrate_count: usize,
    pub unbound_verify_count: usize,
    pub error_message: Option<String>,
    pub created_at: String,
    pub updated_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommittedWorkRef {
    pub kind: String,
    pub work_id: i64,
    pub title: String,
    pub is_new: bool,
    #[serde(default)]
    pub has_external_id: Option<bool>,
}

/// 统一计算已落库批次的「可核实未绑定条目」与「可补全已绑定条目」分流状态。
/// 兼容历史记录（`has_external_id` 为 `None`）：旧数据在卡片层两项入口均保留，
/// 点击后由后端查询实时藏品库精准分流。
fn summarize_committed_refs(
    committed: bool,
    verify_job_id: Option<&str>,
    committed_refs_json: Option<&str>,
) -> (bool, bool, usize, usize) {
    if !committed {
        return (false, false, 0, 0);
    }
    let refs: Vec<CommittedWorkRef> = committed_refs_json
        .and_then(|s| serde_json::from_str::<Vec<CommittedWorkRef>>(s).ok())
        .unwrap_or_default();
    let eligible: Vec<&CommittedWorkRef> = refs
        .iter()
        .filter(|w| matches!(w.kind.as_str(), "anime" | "book"))
        .collect();
    if eligible.is_empty() {
        return (false, false, 0, 0);
    }
    let has_legacy_unknown = eligible.iter().any(|w| w.has_external_id.is_none());
    let bound_count = eligible
        .iter()
        .filter(|w| w.has_external_id == Some(true))
        .count();
    let unbound_count = eligible
        .iter()
        .filter(|w| w.has_external_id == Some(false))
        .count();
    let can_start_verify =
        verify_job_id.is_none() && (unbound_count > 0 || has_legacy_unknown);
    let can_rehydrate_bound = bound_count > 0 || has_legacy_unknown;
    (can_start_verify, can_rehydrate_bound, bound_count, unbound_count)
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CommitImportJobResult {
    pub job: ImportJobSummary,
    pub created_count: usize,
    pub updated_count: usize,
    pub skipped_count: usize,
    pub changed_domains: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RevertImportJobResult {
    pub job: ImportJobSummary,
    pub reverted_count: usize,
    pub changed_domains: Vec<String>,
}

/// 列出当前会话的导入预演任务（用于前端抽屉渲染分组预览入口与状态）
pub fn list_session_import_jobs(local_conn: &Connection, session_id: &str) -> Result<Vec<ImportJobSummary>> {
    let mut stmt = local_conn.prepare(
        "SELECT j.id, j.session_id, j.file_id, COALESCE(f.file_name, j.file_id),
                j.target_kind, j.status, j.summary_json, j.committed_count,
                j.verify_job_id, j.rollback_snapshot_json, j.committed_work_refs_json,
                j.error_message, j.created_at, j.updated_at
         FROM agent_import_jobs j
         LEFT JOIN agent_import_files f ON f.id = j.file_id
         WHERE j.session_id = ?1
         ORDER BY j.updated_at DESC",
    )?;
    let rows = stmt.query_map(params![session_id.trim()], |r| {
        let status: String = r.get(5)?;
        let summary_json: String = r.get(6)?;
        let summary: DryRunSummary = serde_json::from_str(&summary_json).unwrap_or(DryRunSummary {
            total_rows: 0,
            new_count: 0,
            conflict_count: 0,
            ambiguous_count: 0,
            error_count: 0,
        });
        let rollback_snap: Option<String> = r.get(9)?;
        let committed_refs_json: Option<String> = r.get(10)?;
        let verify_job_id: Option<String> = r.get(8)?;
        let committed = is_import_job_committed_status(&status);
        let (can_start_verify, can_rehydrate_bound, bound_rehydrate_count, unbound_verify_count) =
            summarize_committed_refs(
                committed,
                verify_job_id.as_deref(),
                committed_refs_json.as_deref(),
            );
        Ok(ImportJobSummary {
            id: r.get(0)?,
            session_id: r.get(1)?,
            file_id: r.get(2)?,
            file_name: r.get(3)?,
            target_kind: r.get(4)?,
            status: status.clone(),
            summary,
            committed_count: r.get::<_, i64>(7)?.max(0) as usize,
            verify_job_id: verify_job_id.clone(),
            can_revert: committed && rollback_snap.as_deref().is_some_and(|s| !s.trim().is_empty()),
            can_start_verify,
            can_rehydrate_bound,
            bound_rehydrate_count,
            unbound_verify_count,
            error_message: r.get(11)?,
            created_at: r.get(12)?,
            updated_at: r.get(13)?,
        })
    })?;
    let mut out = Vec::new();
    for row in rows {
        out.push(row?);
    }
    Ok(out)
}

pub fn get_import_job_summary(local_conn: &Connection, job_id: &str) -> Result<Option<ImportJobSummary>> {
    let row = local_conn
        .query_row(
            "SELECT j.id, j.session_id, j.file_id, COALESCE(f.file_name, j.file_id),
                    j.target_kind, j.status, j.summary_json, j.committed_count,
                    j.verify_job_id, j.rollback_snapshot_json, j.committed_work_refs_json,
                    j.error_message, j.created_at, j.updated_at
             FROM agent_import_jobs j
             LEFT JOIN agent_import_files f ON f.id = j.file_id
             WHERE j.id = ?1",
            params![job_id.trim()],
            |r| {
                let status: String = r.get(5)?;
                let summary_json: String = r.get(6)?;
                let summary: DryRunSummary = serde_json::from_str(&summary_json).unwrap_or(DryRunSummary {
                    total_rows: 0,
                    new_count: 0,
                    conflict_count: 0,
                    ambiguous_count: 0,
                    error_count: 0,
                });
                let rollback_snap: Option<String> = r.get(9)?;
                let committed_refs_json: Option<String> = r.get(10)?;
                let verify_job_id: Option<String> = r.get(8)?;
                let committed = is_import_job_committed_status(&status);
                let (
                    can_start_verify,
                    can_rehydrate_bound,
                    bound_rehydrate_count,
                    unbound_verify_count,
                ) = summarize_committed_refs(
                    committed,
                    verify_job_id.as_deref(),
                    committed_refs_json.as_deref(),
                );
                Ok(ImportJobSummary {
                    id: r.get(0)?,
                    session_id: r.get(1)?,
                    file_id: r.get(2)?,
                    file_name: r.get(3)?,
                    target_kind: r.get(4)?,
                    status: status.clone(),
                    summary,
                    committed_count: r.get::<_, i64>(7)?.max(0) as usize,
                    verify_job_id: verify_job_id.clone(),
                    can_revert: committed && rollback_snap.as_deref().is_some_and(|s| !s.trim().is_empty()),
                    can_start_verify,
                    can_rehydrate_bound,
                    bound_rehydrate_count,
                    unbound_verify_count,
                    error_message: r.get(11)?,
                    created_at: r.get(12)?,
                    updated_at: r.get(13)?,
                })
            },
        )
        .optional()?;
    Ok(row)
}
