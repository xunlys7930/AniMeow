use crate::agent::storage::load_work_field_sources;
use crate::agent::tools_write::tx::{apply_deferred_local_effects, DeferredLocalEffect};
use crate::cloud::fetch_bangumi_subject_detail_via_server_first;
use crate::repository::{query_curator_items, update_curator_cell, CellPatch, CuratorItem};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;
use std::sync::Arc;
use tokio::sync::Semaphore;
use tokio::task::JoinSet;
use uuid::Uuid;

const TITLE_ALIGN_FETCH_CONCURRENCY: usize = 4;
const TITLE_ALIGN_FETCH_MAX_BATCH: usize = 50;

/// 单一判定源：标题对齐批处理状态。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TitleAlignBatchStatus {
    Applied,
    Reverted,
    Invalidated,
}

impl TitleAlignBatchStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Applied => "applied",
            Self::Reverted => "reverted",
            Self::Invalidated => "invalidated",
        }
    }

    pub fn parse(raw: &str) -> Self {
        match raw.trim() {
            "reverted" => Self::Reverted,
            "invalidated" => Self::Invalidated,
            _ => Self::Applied,
        }
    }

    pub fn can_revert(self) -> bool {
        matches!(self, Self::Applied)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TitleAlignCandidate {
    pub kind: String,
    pub work_id: i64,
    pub bangumi_id: i64,
    pub current_title: String,
    pub current_original_title: String,
    pub title_is_user_edited: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TitleAlignCandidateList {
    pub kind_filter: String,
    pub total_in_scope: usize,
    pub bound_count: usize,
    pub skipped_unbound_count: usize,
    pub candidates: Vec<TitleAlignCandidate>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TitleAlignPreviewRow {
    pub kind: String,
    pub work_id: i64,
    pub bangumi_id: i64,
    pub current_title: String,
    pub current_original_title: String,
    pub title_is_user_edited: bool,
    pub status: String,
    pub diff_kind: String,
    pub remote_title_cn: Option<String>,
    pub remote_original_title: Option<String>,
    pub can_fill_original_title: bool,
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ApplyTitleAlignItem {
    pub kind: String,
    pub work_id: i64,
    pub expected_current_title: String,
    pub new_title: String,
    #[serde(default)]
    pub new_original_title: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ApplyTitleAlignRequest {
    #[serde(default = "default_kind_filter")]
    pub kind_filter: String,
    pub items: Vec<ApplyTitleAlignItem>,
}

fn default_kind_filter() -> String {
    "anime".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TitleAlignBatchSummary {
    pub id: String,
    pub status: TitleAlignBatchStatus,
    pub kind_filter: String,
    pub applied_count: usize,
    pub created_at: String,
    pub reverted_at: Option<String>,
    pub can_revert: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RevertTitleAlignResult {
    pub batch: TitleAlignBatchSummary,
    pub reverted_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct TitleAlignRollbackEntry {
    kind: String,
    work_id: i64,
    previous_title: String,
    applied_title: String,
    previous_title_source: Option<String>,
    changed_original_title: bool,
    previous_original_title: String,
    applied_original_title: String,
    previous_original_title_source: Option<String>,
}

fn extract_bangumi_id(item: &CuratorItem) -> Option<i64> {
    let primary = if item.external_source.as_deref() == Some("bangumi") {
        item.external_id.as_deref()
    } else {
        None
    };
    [primary, item.secondary_bangumi_id.as_deref()]
        .into_iter()
        .flatten()
        .find_map(|raw| raw.trim().parse::<i64>().ok().filter(|id| *id > 0))
}

fn matches_kind_filter(kind: &str, kind_filter: &str) -> bool {
    match kind_filter {
        "anime" | "book" | "game" => kind == kind_filter,
        "all" | "" => matches!(kind, "anime" | "book" | "game"),
        _ => false,
    }
}

fn normalize_kind_filter(raw: &str) -> Result<&'static str> {
    match raw.trim() {
        "" | "anime" => Ok("anime"),
        "book" => Ok("book"),
        "game" => Ok("game"),
        "all" => Ok("all"),
        other => Err(StudioError::InvalidInput(format!(
            "不支持的筛选范围：{other}"
        ))),
    }
}

fn normalize_title_for_punct_diff(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        let mapped = match ch {
            '\u{3000}' | ' ' | '\t' | '\n' | '\r' => continue,
            '\u{FF01}'..='\u{FF5E}' => {
                let code = ch as u32 - 0xFEE0;
                char::from_u32(code).unwrap_or(ch)
            }
            '∶' => ':',
            '、' => ',',
            '。' => '.',
            '·' | '・' | '･' => '·',
            '—' | '–' | '―' => '-',
            '〜' => '~',
            '【' | '「' | '『' | '《' => '[',
            '】' | '」' | '』' | '》' => ']',
            other => other,
        };
        if matches!(
            mapped,
            '!' | '?' | ':' | ',' | '.' | '·' | '-' | '~' | '(' | ')' | '[' | ']' | '"' | '\'' | '/' | '／'
        ) {
            continue;
        }
        for lc in mapped.to_lowercase() {
            out.push(lc);
        }
    }
    out
}

fn classify_title_diff(local_title: &str, remote_title_cn: Option<&str>) -> &'static str {
    let Some(remote_cn) = remote_title_cn.map(str::trim).filter(|s| !s.is_empty()) else {
        return "missing_cn";
    };
    let local_trimmed = local_title.trim();
    if local_trimmed == remote_cn {
        return "same";
    }
    if normalize_title_for_punct_diff(local_trimmed) == normalize_title_for_punct_diff(remote_cn) {
        return "punctuation_only";
    }
    "title_changed"
}

fn friendly_fetch_error(err: &StudioError) -> String {
    let raw = err.to_string();
    if raw.contains("429") {
        return "Bangumi 访问过于频繁，请稍后重试".to_string();
    }
    if raw.contains("404") {
        return "Bangumi 未找到对应条目（可能已被删除或合并）".to_string();
    }
    if raw.to_ascii_lowercase().contains("timeout") || raw.contains("超时") {
        return "连接超时，请稍后重试".to_string();
    }
    "拉取 Bangumi 资料失败，请稍后重试".to_string()
}

/// 列出在库且已绑定有效 Bangumi ID 的候选作品（未绑定作品严格跳过并计入统计）。
pub fn list_bound_bangumi_candidates(
    sync_conn: &Connection,
    local_conn: &Connection,
    kind_filter: &str,
) -> Result<TitleAlignCandidateList> {
    let normalized_filter = normalize_kind_filter(kind_filter)?;
    let all_items = query_curator_items(sync_conn, local_conn)?;

    let mut total_in_scope = 0usize;
    let mut skipped_unbound_count = 0usize;
    let mut candidates = Vec::new();

    for item in all_items {
        if !matches_kind_filter(&item.kind, normalized_filter) {
            continue;
        }
        total_in_scope += 1;
        let Some(bgm_id) = extract_bangumi_id(&item) else {
            skipped_unbound_count += 1;
            continue;
        };
        let sources = load_work_field_sources(local_conn, &item.kind, item.id).unwrap_or_default();
        let title_is_user_edited = sources
            .get("title")
            .is_some_and(|(src, _)| src.eq_ignore_ascii_case("user"));
        candidates.push(TitleAlignCandidate {
            kind: item.kind,
            work_id: item.id,
            bangumi_id: bgm_id,
            current_title: item.title,
            current_original_title: item.original_title,
            title_is_user_edited,
        });
    }

    candidates.sort_by(|a, b| {
        a.kind
            .cmp(&b.kind)
            .then_with(|| a.current_title.cmp(&b.current_title))
            .then_with(|| a.work_id.cmp(&b.work_id))
    });

    Ok(TitleAlignCandidateList {
        kind_filter: normalized_filter.to_string(),
        total_in_scope,
        bound_count: candidates.len(),
        skipped_unbound_count,
        candidates,
    })
}

/// 并发拉取一批已绑定作品的 Bangumi 中文译名与原名，并与本地标题做确定性对比。
pub async fn fetch_title_align_batch(
    studio_data_dir: &Path,
    targets: &[TitleAlignCandidate],
) -> Result<Vec<TitleAlignPreviewRow>> {
    if targets.len() > TITLE_ALIGN_FETCH_MAX_BATCH {
        return Err(StudioError::InvalidInput(format!(
            "单批最多对比 {TITLE_ALIGN_FETCH_MAX_BATCH} 部作品"
        )));
    }
    let sem = Arc::new(Semaphore::new(TITLE_ALIGN_FETCH_CONCURRENCY));
    let mut join_set = JoinSet::new();

    for (idx, cand) in targets.iter().cloned().enumerate() {
        let dir = studio_data_dir.to_path_buf();
        let permit_sem = sem.clone();
        join_set.spawn(async move {
            let _permit = permit_sem.acquire_owned().await;
            let res =
                fetch_bangumi_subject_detail_via_server_first(&dir, &cand.bangumi_id.to_string())
                    .await;
            let row = match res {
                Ok(detail) => {
                    let remote_cn = detail
                        .title_cn
                        .as_deref()
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(str::to_string);
                    let remote_orig = detail
                        .original_title
                        .as_deref()
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .map(str::to_string);
                    let diff_kind =
                        classify_title_diff(&cand.current_title, remote_cn.as_deref()).to_string();
                    let can_fill_original_title =
                        cand.current_original_title.trim().is_empty() && remote_orig.is_some();
                    TitleAlignPreviewRow {
                        kind: cand.kind,
                        work_id: cand.work_id,
                        bangumi_id: cand.bangumi_id,
                        current_title: cand.current_title,
                        current_original_title: cand.current_original_title,
                        title_is_user_edited: cand.title_is_user_edited,
                        status: "ok".to_string(),
                        diff_kind,
                        remote_title_cn: remote_cn,
                        remote_original_title: remote_orig,
                        can_fill_original_title,
                        error_message: None,
                    }
                }
                Err(err) => TitleAlignPreviewRow {
                    kind: cand.kind,
                    work_id: cand.work_id,
                    bangumi_id: cand.bangumi_id,
                    current_title: cand.current_title,
                    current_original_title: cand.current_original_title,
                    title_is_user_edited: cand.title_is_user_edited,
                    status: "failed".to_string(),
                    diff_kind: "failed".to_string(),
                    remote_title_cn: None,
                    remote_original_title: None,
                    can_fill_original_title: false,
                    error_message: Some(friendly_fetch_error(&err)),
                },
            };
            (idx, row)
        });
    }

    let mut ordered = Vec::with_capacity(targets.len());
    while let Some(joined) = join_set.join_next().await {
        if let Ok(pair) = joined {
            ordered.push(pair);
        }
    }
    ordered.sort_by_key(|(idx, _)| *idx);
    Ok(ordered.into_iter().map(|(_, row)| row).collect())
}

/// 在单事务内批量更新选中作品标题，主库提交成功后落盘持久化撤销快照与字段来源。
pub fn apply_title_align_batch(
    sync_conn: &mut Connection,
    local_conn: &mut Connection,
    req: &ApplyTitleAlignRequest,
) -> Result<TitleAlignBatchSummary> {
    let kind_filter = normalize_kind_filter(&req.kind_filter)?;
    if req.items.is_empty() {
        return Err(StudioError::InvalidInput("请至少勾选 1 部需要更新标题的作品。".into()));
    }

    let mut deduped = Vec::<ApplyTitleAlignItem>::new();
    let mut seen = HashSet::<(String, i64)>::new();
    for raw in &req.items {
        let kind = raw.kind.trim().to_string();
        if !matches!(kind.as_str(), "anime" | "book" | "game") {
            return Err(StudioError::InvalidInput(format!("不支持的作品类型：{kind}")));
        }
        if !seen.insert((kind.clone(), raw.work_id)) {
            continue;
        }
        let new_title = raw.new_title.trim().to_string();
        if new_title.is_empty() {
            return Err(StudioError::InvalidInput("目标标题不能为空。".into()));
        }
        deduped.push(ApplyTitleAlignItem {
            kind,
            work_id: raw.work_id,
            expected_current_title: raw.expected_current_title.trim().to_string(),
            new_title,
            new_original_title: raw
                .new_original_title
                .as_deref()
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(str::to_string),
        });
    }

    // 事务外只读预取本地字段来源快照，严禁在主库事务未提交前写入 local_conn
    let mut prev_sources = HashMap::<(String, i64), BTreeMap<String, (String, String)>>::new();
    for item in &deduped {
        let map = load_work_field_sources(local_conn, &item.kind, item.work_id).unwrap_or_default();
        prev_sources.insert((item.kind.clone(), item.work_id), map);
    }

    let mut rollback_entries = Vec::<TitleAlignRollbackEntry>::new();
    let mut local_effects = Vec::<DeferredLocalEffect>::new();

    {
        let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let current_items = query_curator_items(&tx, local_conn)?;
        let indexed: HashMap<(String, i64), CuratorItem> = current_items
            .into_iter()
            .map(|it| ((it.kind.clone(), it.id), it))
            .collect();

        for req_item in &deduped {
            let Some(cur) = indexed.get(&(req_item.kind.clone(), req_item.work_id)) else {
                return Err(StudioError::InvalidInput(format!(
                    "作品《{}》已不在藏品库中，本次批量更新已取消（未写入任何改动）。",
                    req_item.expected_current_title
                )));
            };
            if cur.title.trim() != req_item.expected_current_title {
                return Err(StudioError::InvalidInput(format!(
                    "作品《{}》当前标题已变更为《{}》，请重新扫描后再确认（未写入任何改动）。",
                    req_item.expected_current_title, cur.title
                )));
            }
            if extract_bangumi_id(cur).is_none() {
                return Err(StudioError::InvalidInput(format!(
                    "作品《{}》尚未绑定 Bangumi 条目，无法对齐标题。",
                    cur.title
                )));
            }

            let title_changed = cur.title.trim() != req_item.new_title;
            let fill_orig = req_item
                .new_original_title
                .as_deref()
                .filter(|_| cur.original_title.trim().is_empty())
                .map(str::to_string);

            if !title_changed && fill_orig.is_none() {
                continue;
            }

            let patch = CellPatch {
                id: cur.id,
                kind: cur.kind.clone(),
                title: title_changed.then(|| req_item.new_title.clone()),
                original_title: fill_orig.clone(),
                ..CellPatch::default()
            };
            update_curator_cell(&tx, &patch)?;

            let prev_map = prev_sources
                .get(&(cur.kind.clone(), cur.id))
                .cloned()
                .unwrap_or_default();

            let applied_title = if title_changed {
                req_item.new_title.clone()
            } else {
                cur.title.clone()
            };
            let applied_orig = fill_orig
                .clone()
                .unwrap_or_else(|| cur.original_title.clone());

            if title_changed {
                local_effects.push(DeferredLocalEffect::RecordFieldSource {
                    kind: cur.kind.clone(),
                    work_id: cur.id,
                    field: "title".to_string(),
                    source: "external".to_string(),
                });
            }
            if fill_orig.is_some() {
                local_effects.push(DeferredLocalEffect::RecordFieldSource {
                    kind: cur.kind.clone(),
                    work_id: cur.id,
                    field: "original_title".to_string(),
                    source: "external".to_string(),
                });
            }

            rollback_entries.push(TitleAlignRollbackEntry {
                kind: cur.kind.clone(),
                work_id: cur.id,
                previous_title: cur.title.clone(),
                applied_title,
                previous_title_source: prev_map.get("title").map(|(src, _)| src.clone()),
                changed_original_title: fill_orig.is_some(),
                previous_original_title: cur.original_title.clone(),
                applied_original_title: applied_orig,
                previous_original_title_source: prev_map
                    .get("original_title")
                    .map(|(src, _)| src.clone()),
            });
        }

        if rollback_entries.is_empty() {
            return Err(StudioError::InvalidInput(
                "所选作品标题已与目标一致，无需更新。".into(),
            ));
        }

        tx.commit()?;
    }

    let batch_id = format!("talign_{}", &Uuid::new_v4().simple().to_string()[..12]);
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    let snapshot_json = serde_json::to_string(&rollback_entries)?;
    let applied_count = rollback_entries.len();

    {
        let local_tx = local_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        local_tx.execute(
            "INSERT INTO studio_title_align_batches (
                id, status, kind_filter, applied_count, rollback_snapshot_json, created_at
            ) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
            params![
                batch_id,
                TitleAlignBatchStatus::Applied.as_str(),
                kind_filter,
                applied_count as i64,
                snapshot_json,
                now
            ],
        )?;
        local_tx.commit()?;
    }
    apply_deferred_local_effects(local_conn, &local_effects);

    Ok(TitleAlignBatchSummary {
        id: batch_id,
        status: TitleAlignBatchStatus::Applied,
        kind_filter: kind_filter.to_string(),
        applied_count,
        created_at: now,
        reverted_at: None,
        can_revert: true,
    })
}

/// 列出最近 5 条标题对齐批次，用于界面展示“撤销上次修改”入口。
pub fn list_title_align_batches(local_conn: &Connection) -> Result<Vec<TitleAlignBatchSummary>> {
    let mut stmt = local_conn.prepare(
        "SELECT id, status, kind_filter, applied_count, created_at, reverted_at
         FROM studio_title_align_batches
         ORDER BY created_at DESC
         LIMIT 5",
    )?;
    let rows = stmt.query_map([], |r| {
        let status_raw: String = r.get(1)?;
        let status = TitleAlignBatchStatus::parse(&status_raw);
        Ok(TitleAlignBatchSummary {
            id: r.get(0)?,
            status,
            kind_filter: r.get(2)?,
            applied_count: r.get::<_, i64>(3).unwrap_or(0).max(0) as usize,
            created_at: r.get(4)?,
            reverted_at: r.get(5)?,
            can_revert: status.can_revert(),
        })
    })?;
    Ok(rows.collect::<std::result::Result<Vec<_>, _>>()?)
}

/// 整批完整撤销已执行的标题对齐，带乐观锁校验并精准还原字段来源。
pub fn revert_title_align_batch(
    sync_conn: &mut Connection,
    local_conn: &mut Connection,
    batch_id: &str,
) -> Result<RevertTitleAlignResult> {
    let row: Option<(String, String, usize, String, String, Option<String>)> = local_conn
        .query_row(
            "SELECT status, kind_filter, applied_count, rollback_snapshot_json, created_at, reverted_at
             FROM studio_title_align_batches WHERE id = ?1",
            [batch_id],
            |r| {
                Ok((
                    r.get(0)?,
                    r.get(1)?,
                    r.get::<_, i64>(2).unwrap_or(0).max(0) as usize,
                    r.get(3)?,
                    r.get(4)?,
                    r.get(5)?,
                ))
            },
        )
        .optional()?;

    let Some((status_raw, kind_filter, _applied_count, snapshot_raw, created_at, _reverted_at)) = row
    else {
        return Err(StudioError::InvalidInput("未找到该次标题对齐记录。".into()));
    };

    let status = TitleAlignBatchStatus::parse(&status_raw);
    match status {
        TitleAlignBatchStatus::Reverted => {
            return Err(StudioError::InvalidInput("该次标题对齐已经撤销过了。".into()));
        }
        TitleAlignBatchStatus::Invalidated => {
            return Err(StudioError::InvalidInput(
                "藏品库此前已执行过覆盖恢复，无法撤销旧批次标题改动。".into(),
            ));
        }
        TitleAlignBatchStatus::Applied => {}
    }

    let entries: Vec<TitleAlignRollbackEntry> = serde_json::from_str(&snapshot_raw)?;
    if entries.is_empty() {
        return Err(StudioError::InvalidInput("该次标题对齐记录为空，无法撤销。".into()));
    }

    let mut local_effects = Vec::<DeferredLocalEffect>::new();

    {
        let tx = sync_conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let current_items = query_curator_items(&tx, local_conn)?;
        let indexed: HashMap<(String, i64), CuratorItem> = current_items
            .into_iter()
            .map(|it| ((it.kind.clone(), it.id), it))
            .collect();

        let mut conflicts = Vec::<String>::new();
        for entry in &entries {
            let Some(cur) = indexed.get(&(entry.kind.clone(), entry.work_id)) else {
                conflicts.push(format!("《{}》（已不在藏品库中）", entry.applied_title));
                continue;
            };
            if cur.title.trim() != entry.applied_title.trim() {
                conflicts.push(format!(
                    "《{}》（当前已被修改为《{}》）",
                    entry.applied_title, cur.title
                ));
                continue;
            }
            if entry.changed_original_title
                && cur.original_title.trim() != entry.applied_original_title.trim()
            {
                conflicts.push(format!(
                    "《{}》（原名已被修改为《{}》）",
                    entry.applied_title, cur.original_title
                ));
            }
        }
        if !conflicts.is_empty() {
            let sample = conflicts.iter().take(5).cloned().collect::<Vec<_>>().join("、");
            return Err(StudioError::InvalidInput(format!(
                "以下 {} 部作品在批量对齐后又有新改动，已取消整批撤销以避免覆盖：{sample}",
                conflicts.len()
            )));
        }

        for entry in &entries {
            let title_changed = entry.previous_title.trim() != entry.applied_title.trim();
            let patch = CellPatch {
                id: entry.work_id,
                kind: entry.kind.clone(),
                title: title_changed.then(|| entry.previous_title.clone()),
                original_title: entry
                    .changed_original_title
                    .then(|| entry.previous_original_title.clone()),
                ..CellPatch::default()
            };
            update_curator_cell(&tx, &patch)?;

            if title_changed {
                match entry.previous_title_source.as_deref() {
                    Some(prev_src) => local_effects.push(DeferredLocalEffect::RecordFieldSource {
                        kind: entry.kind.clone(),
                        work_id: entry.work_id,
                        field: "title".to_string(),
                        source: prev_src.to_string(),
                    }),
                    None => local_effects.push(DeferredLocalEffect::DeleteFieldSource {
                        kind: entry.kind.clone(),
                        work_id: entry.work_id,
                        field: "title".to_string(),
                    }),
                }
            }
            if entry.changed_original_title {
                match entry.previous_original_title_source.as_deref() {
                    Some(prev_src) => local_effects.push(DeferredLocalEffect::RecordFieldSource {
                        kind: entry.kind.clone(),
                        work_id: entry.work_id,
                        field: "original_title".to_string(),
                        source: prev_src.to_string(),
                    }),
                    None => local_effects.push(DeferredLocalEffect::DeleteFieldSource {
                        kind: entry.kind.clone(),
                        work_id: entry.work_id,
                        field: "original_title".to_string(),
                    }),
                }
            }
        }

        tx.commit()?;
    }

    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    local_conn.execute(
        "UPDATE studio_title_align_batches
         SET status = ?1, reverted_at = ?2
         WHERE id = ?3",
        params![TitleAlignBatchStatus::Reverted.as_str(), now, batch_id],
    )?;
    apply_deferred_local_effects(local_conn, &local_effects);

    let reverted_count = entries.len();
    Ok(RevertTitleAlignResult {
        batch: TitleAlignBatchSummary {
            id: batch_id.to_string(),
            status: TitleAlignBatchStatus::Reverted,
            kind_filter,
            applied_count: reverted_count,
            created_at,
            reverted_at: Some(now),
            can_revert: false,
        },
        reverted_count,
    })
}

/// 覆盖恢复备份时，将历史已应用的标题对齐撤销快照置为失效。
pub fn invalidate_title_align_batches_on_overwrite(local_conn: &Connection) -> Result<usize> {
    let updated = local_conn.execute(
        "UPDATE studio_title_align_batches SET status = ?1 WHERE status = ?2",
        params![
            TitleAlignBatchStatus::Invalidated.as_str(),
            TitleAlignBatchStatus::Applied.as_str()
        ],
    )?;
    Ok(updated)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::storage::record_work_field_source;
    use crate::schema::{init_local_db, init_sync_db};
    use serde_json::json;
    use tempfile::tempdir;

    #[test]
    fn list_candidates_skips_unbound_and_trashed_items() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = init_local_db(&dir.path().join("local.db")).unwrap();

        sync.execute_batch(
            "INSERT INTO animes(id, title, originalTitle, subjectType, externalSource, externalId) VALUES
             (1, '已绑动画', 'Orig 1', 'anime', 'bangumi', '1001'),
             (2, '未绑动画', 'Orig 2', 'anime', NULL, NULL),
             (3, '已绑书籍', '', 'book', 'bangumi', '2001');
             INSERT INTO animes(id, title, subjectType, deletedAt, externalSource, externalId) VALUES
             (4, '回收站动画', 'anime', '2026-11-26', 'bangumi', '3001');
             INSERT INTO games(id, syncId, title, bangumiId, updatedAt) VALUES
             (1, 'g1', '已绑游戏', 4001, '2026-11-26'),
             (2, 'g2', '未绑游戏', NULL, '2026-11-26');",
        )
        .unwrap();
        record_work_field_source(&local, "anime", 1, "title", "user").unwrap();

        let anime_only = list_bound_bangumi_candidates(&sync, &local, "anime").unwrap();
        assert_eq!(anime_only.total_in_scope, 2);
        assert_eq!(anime_only.bound_count, 1);
        assert_eq!(anime_only.skipped_unbound_count, 1);
        assert_eq!(anime_only.candidates[0].work_id, 1);
        assert!(anime_only.candidates[0].title_is_user_edited);

        let all_res = list_bound_bangumi_candidates(&sync, &local, "all").unwrap();
        assert_eq!(all_res.total_in_scope, 5);
        assert_eq!(all_res.bound_count, 3);
        assert_eq!(all_res.skipped_unbound_count, 2);
    }

    #[test]
    fn classify_title_diff_distinguishes_missing_cn_same_punct_and_changed() {
        assert_eq!(classify_title_diff("旧标题", None), "missing_cn");
        assert_eq!(classify_title_diff("旧标题", Some("   ")), "missing_cn");
        assert_eq!(classify_title_diff("孤独摇滚！", Some("孤独摇滚！")), "same");
        assert_eq!(
            classify_title_diff("孤独摇滚!", Some("孤独摇滚！")),
            "punctuation_only"
        );
        assert_eq!(
            classify_title_diff("Re：从零开始的异世界生活", Some("Re:从零开始的异世界生活")),
            "punctuation_only"
        );
        assert_eq!(
            classify_title_diff("葬送的芙莉莲", Some("芙莉莲")),
            "title_changed"
        );
    }

    #[test]
    fn apply_rollback_on_item_failure_leaves_both_dbs_clean() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("sync.db")).unwrap();
        let mut local = init_local_db(&dir.path().join("local.db")).unwrap();

        sync.execute_batch(
            "INSERT INTO animes(id, title, subjectType, externalSource, externalId) VALUES
             (1, '旧标题一', 'anime', 'bangumi', '101'),
             (2, '旧标题二', 'anime', 'bangumi', '102');",
        )
        .unwrap();

        let err = apply_title_align_batch(
            &mut sync,
            &mut local,
            &ApplyTitleAlignRequest {
                kind_filter: "anime".into(),
                items: vec![
                    ApplyTitleAlignItem {
                        kind: "anime".into(),
                        work_id: 1,
                        expected_current_title: "旧标题一".into(),
                        new_title: "新标题一".into(),
                        new_original_title: None,
                    },
                    ApplyTitleAlignItem {
                        kind: "anime".into(),
                        work_id: 2,
                        expected_current_title: "过期标题二".into(),
                        new_title: "新标题二".into(),
                        new_original_title: None,
                    },
                ],
            },
        )
        .unwrap_err()
        .to_string();
        assert!(err.contains("未写入任何改动"));

        let t1: String = sync
            .query_row("SELECT title FROM animes WHERE id = 1", [], |r| r.get(0))
            .unwrap();
        assert_eq!(t1, "旧标题一");
        assert!(list_title_align_batches(&local).unwrap().is_empty());
        assert!(load_work_field_sources(&local, "anime", 1)
            .unwrap()
            .is_empty());
    }

    #[test]
    fn apply_and_revert_restore_titles_and_field_sources_with_optimistic_lock() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("sync.db")).unwrap();
        let mut local = init_local_db(&dir.path().join("local.db")).unwrap();

        sync.execute_batch(
            "INSERT INTO animes(id, title, originalTitle, subjectType, externalSource, externalId) VALUES
             (1, '手改标题一', '', 'anime', 'bangumi', '101'),
             (2, '普通标题二', '已有原名', 'anime', 'bangumi', '102');",
        )
        .unwrap();
        record_work_field_source(&local, "anime", 1, "title", "user").unwrap();

        let batch = apply_title_align_batch(
            &mut sync,
            &mut local,
            &ApplyTitleAlignRequest {
                kind_filter: "anime".into(),
                items: vec![
                    ApplyTitleAlignItem {
                        kind: "anime".into(),
                        work_id: 1,
                        expected_current_title: "手改标题一".into(),
                        new_title: "官方标题一".into(),
                        new_original_title: Some("Orig 1".into()),
                    },
                    ApplyTitleAlignItem {
                        kind: "anime".into(),
                        work_id: 2,
                        expected_current_title: "普通标题二".into(),
                        new_title: "官方标题二".into(),
                        new_original_title: Some("应忽略的原名".into()),
                    },
                ],
            },
        )
        .unwrap();
        assert_eq!(batch.applied_count, 2);
        assert!(batch.can_revert);

        let (t1, o1): (String, String) = sync
            .query_row(
                "SELECT title, COALESCE(originalTitle, '') FROM animes WHERE id = 1",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .unwrap();
        assert_eq!((t1.as_str(), o1.as_str()), ("官方标题一", "Orig 1"));
        let (_, o2): (String, String) = sync
            .query_row(
                "SELECT title, COALESCE(originalTitle, '') FROM animes WHERE id = 2",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .unwrap();
        assert_eq!(o2, "已有原名");
        assert_eq!(
            load_work_field_sources(&local, "anime", 1)
                .unwrap()
                .get("title")
                .map(|(src, _)| src.as_str()),
            Some("external")
        );

        // 模拟用户手动改动第 2 条后尝试撤销 -> 必须整批拦截不回写第 1 条
        sync.execute("UPDATE animes SET title = '用户后续又改了' WHERE id = 2", [])
            .unwrap();
        let conflict_err = revert_title_align_batch(&mut sync, &mut local, &batch.id)
            .unwrap_err()
            .to_string();
        assert!(conflict_err.contains("已取消整批撤销"));
        let still_1: String = sync
            .query_row("SELECT title FROM animes WHERE id = 1", [], |r| r.get(0))
            .unwrap();
        assert_eq!(still_1, "官方标题一");

        // 还原第 2 条为批量对齐后的标题后再次撤销 -> 成功且精准还原字段来源
        sync.execute("UPDATE animes SET title = '官方标题二' WHERE id = 2", [])
            .unwrap();
        let reverted = revert_title_align_batch(&mut sync, &mut local, &batch.id).unwrap();
        assert_eq!(reverted.reverted_count, 2);
        assert!(!reverted.batch.can_revert);

        let (rt1, ro1): (String, String) = sync
            .query_row(
                "SELECT title, COALESCE(originalTitle, '') FROM animes WHERE id = 1",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .unwrap();
        assert_eq!((rt1.as_str(), ro1.as_str()), ("手改标题一", ""));
        assert_eq!(
            load_work_field_sources(&local, "anime", 1)
                .unwrap()
                .get("title")
                .map(|(src, _)| src.as_str()),
            Some("user")
        );
        assert!(load_work_field_sources(&local, "anime", 1)
            .unwrap()
            .get("original_title")
            .is_none());
        assert!(load_work_field_sources(&local, "anime", 2)
            .unwrap()
            .get("title")
            .is_none());

        // 覆盖恢复备份后历史批次必须标记为失效
        let b2 = apply_title_align_batch(
            &mut sync,
            &mut local,
            &ApplyTitleAlignRequest {
                kind_filter: "anime".into(),
                items: vec![ApplyTitleAlignItem {
                    kind: "anime".into(),
                    work_id: 1,
                    expected_current_title: "手改标题一".into(),
                    new_title: "官方标题一".into(),
                    new_original_title: None,
                }],
            },
        )
        .unwrap();
        assert_eq!(invalidate_title_align_batches_on_overwrite(&local).unwrap(), 1);
        let inv_err = revert_title_align_batch(&mut sync, &mut local, &b2.id)
            .unwrap_err()
            .to_string();
        assert!(inv_err.contains("覆盖恢复"));
    }

    #[test]
    fn cloud_parse_bgm_subject_detail_preserves_distinct_title_cn() {
        let raw_no_cn = json!({
            "id": 999,
            "name": "日本語タイトル",
            "name_cn": ""
        });
        let detail = crate::cloud::parse_bgm_subject_detail_value_for_test(&raw_no_cn, "999");
        assert_eq!(detail.title_cn, None);
        assert_eq!(detail.original_title.as_deref(), Some("日本語タイトル"));
    }
}
