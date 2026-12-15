use crate::agent::catalog_ratings::bangumi_binding;
use crate::agent::orchestrator::AgentRuntimeHandles;
use crate::agent::storage::load_library_result;
use crate::cloud::{fetch_bangumi_subject_relations_via_server_first, RemoteSubjectRelation};
use crate::repository::external_binding::collect_bangumi_id_sets;
use crate::repository::{query_curator_items, CuratorItem};
use crate::studio_features::RemoteCatalogHit;
use crate::{Result, StudioError};
use chrono::{DateTime, Utc};
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::task::JoinSet;
use uuid::Uuid;

const RELATIONS_CACHE_TTL_SECS: i64 = 7 * 86_400;
const RELATIONS_BATCH_CONCURRENCY: usize = 6;
const RELATIONS_BATCH_SOFT_BUDGET_SECS: u64 = 45;
const RELATIONS_SINGLE_TIMEOUT_SECS: u64 = 20;
const SEQUEL_PREQUEL_RELATIONS: &[&str] = &["前传", "续集", "主线故事"];
const MAINLINE_RELATIONS: &[&str] = &["前传", "续集", "番外篇", "主线故事", "衍生"];
const SERIES_GRAPH_RELATIONS: &[&str] = &["前传", "续集", "主线故事", "番外篇"];
const MAX_REPORTED_FAILED_WORKS: usize = 30;
const MAX_REPORTED_UNBOUND_WORKS: usize = 30;

#[derive(Clone, Serialize, Deserialize)]
struct SourceWorkRef {
    work_id: i64,
    title: String,
    status: String,
    #[serde(default)]
    series_name: Option<String>,
    excluded: bool,
}

#[derive(Clone, Serialize, Deserialize)]
struct UnboundWorkSummary {
    work_id: i64,
    title: String,
    status: String,
}

#[derive(Clone, Serialize, Deserialize)]
struct FailedSourceRecord {
    work_id: i64,
    title: String,
    external_id: String,
    retryable: bool,
    reason: String,
}

struct BoundSource {
    subject_id: i64,
    kind: String,
    works: Vec<SourceWorkRef>,
}

struct AggregatedMissing {
    external_id: String,
    kind: String,
    title: String,
    original_title: String,
    cover_url: String,
    relations: Vec<String>,
    source_works: Vec<SourceWorkRef>,
    excluded_reason: Option<String>,
}

#[derive(Clone, Serialize, Deserialize, PartialEq, Eq)]
enum JobSourceState {
    Pending,
    Done,
    FailedRetryable(String),
    FailedPermanent(String),
}

#[derive(Clone, Serialize, Deserialize)]
struct JobBoundSource {
    subject_id: i64,
    kind: String,
    works: Vec<SourceWorkRef>,
    state: JobSourceState,
}

#[derive(Clone, Serialize, Deserialize)]
struct PersistedMissingWork {
    external_id: String,
    kind: String,
    title: String,
    original_title: String,
    cover_url: String,
    relations: Vec<String>,
    source_works: Vec<SourceWorkRef>,
    excluded_reason: Option<String>,
}

#[derive(Serialize, Deserialize)]
struct RelationsScanJob {
    id: String,
    session_id: String,
    relations_result_id: String,
    relation_scope: String,
    target_kind: String,
    exclude_statuses: Vec<String>,
    include_excluded_details: bool,
    total_items: usize,
    unbound_works: Vec<UnboundWorkSummary>,
    sources: Vec<JobBoundSource>,
    relations_by_subject: BTreeMap<i64, Vec<RemoteSubjectRelation>>,
    final_missing: Vec<PersistedMissingWork>,
}

struct ExclusionContext {
    excluded_series_names: HashSet<String>,
    excluded_bgm_ids: HashSet<i64>,
    excluded_title_by_bgm_id: HashMap<i64, String>,
    cached_excluded_neighbors: HashMap<i64, Vec<RemoteSubjectRelation>>,
}

fn is_rate_limit_or_busy(err_msg: &str) -> bool {
    err_msg.contains("429")
        || err_msg.contains("503")
        || err_msg.contains("较频繁")
        || err_msg.contains("繁忙")
        || err_msg.contains("Public metadata busy")
}

fn is_permanent_relation_error(err_msg: &str) -> bool {
    err_msg.contains("HTTP 404")
        || err_msg.contains("HTTP 400")
        || err_msg.contains("无效的 Bangumi")
}

fn is_retryable_relation_error(err_msg: &str) -> bool {
    is_rate_limit_or_busy(err_msg) || !is_permanent_relation_error(err_msg)
}

fn expected_subject_type(target_kind: &str, source_kind: &str) -> i64 {
    let effective = if target_kind == "same" {
        source_kind
    } else {
        target_kind
    };
    match effective {
        "book" => 1,
        "anime" => 2,
        "game" => 4,
        "audio" => 3,
        _ => 0,
    }
}

fn relation_matches_scope(relation: &str, scope: &str) -> bool {
    let trimmed = relation.trim();
    match scope {
        "all" => true,
        "sequel_prequel" => SEQUEL_PREQUEL_RELATIONS.contains(&trimmed),
        _ => MAINLINE_RELATIONS.contains(&trimmed),
    }
}

fn load_cached_relations_batch(
    local_conn: &rusqlite::Connection,
    subject_ids: &[i64],
) -> HashMap<i64, Vec<RemoteSubjectRelation>> {
    let mut cached = HashMap::new();
    let now = Utc::now();
    let Ok(mut stmt) = local_conn.prepare(
        "SELECT payload_json, fetched_at FROM bangumi_relations_cache WHERE subject_id = ?1",
    ) else {
        return cached;
    };
    for &sid in subject_ids {
        let Ok((payload, fetched_at)) = stmt.query_row([sid], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
        }) else {
            continue;
        };
        let Ok(dt) = DateTime::parse_from_rfc3339(&fetched_at) else {
            continue;
        };
        if now.signed_duration_since(dt.with_timezone(&Utc)).num_seconds() > RELATIONS_CACHE_TTL_SECS
        {
            continue;
        }
        if let Ok(list) = serde_json::from_str::<Vec<RemoteSubjectRelation>>(&payload) {
            cached.insert(sid, list);
        }
    }
    cached
}

fn save_cached_relations_batch(
    local_conn: &rusqlite::Connection,
    entries: &[(i64, Vec<RemoteSubjectRelation>)],
) {
    if entries.is_empty() {
        return;
    }
    let now = Utc::now().to_rfc3339();
    let Ok(mut stmt) = local_conn.prepare(
        "INSERT OR REPLACE INTO bangumi_relations_cache (subject_id, payload_json, fetched_at)
         VALUES (?1, ?2, ?3)",
    ) else {
        return;
    };
    for (sid, list) in entries {
        if let Ok(payload) = serde_json::to_string(list) {
            if let Err(err) = stmt.execute(params![sid, payload, now]) {
                eprintln!("[animeow-agent] 写入关联缓存失败 ({sid}): {err}");
            }
        }
    }
}

fn save_relations_scan_job(local_conn: &rusqlite::Connection, job: &RelationsScanJob) -> Result<()> {
    let full_content = serde_json::to_string(job)?;
    let char_len = full_content.chars().count() as i64;
    let done_cnt = job
        .sources
        .iter()
        .filter(|s| matches!(s.state, JobSourceState::Done))
        .count();
    let preview = format!(
        "relations_scan_job: {done_cnt}/{} bound sources scanned",
        job.sources.len()
    );
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    local_conn.execute(
        "INSERT INTO agent_tool_artifacts (id, session_id, tool_name, char_len, full_content, preview, created_at)
         VALUES (?1, ?2, 'relations_scan_job', ?3, ?4, ?5, ?6)
         ON CONFLICT(id) DO UPDATE SET
            full_content = excluded.full_content,
            char_len = excluded.char_len,
            preview = excluded.preview",
        params![job.id, job.session_id, char_len, full_content, preview, now],
    )?;
    Ok(())
}

fn load_relations_scan_job(
    local_conn: &rusqlite::Connection,
    job_id: &str,
    session_id: Option<&str>,
) -> Result<RelationsScanJob> {
    let content: Option<String> = local_conn
        .query_row(
            "SELECT full_content FROM agent_tool_artifacts
             WHERE id = ?1 AND tool_name = 'relations_scan_job' AND (?2 IS NULL OR session_id = ?2)",
            params![job_id.trim(), session_id],
            |r| r.get(0),
        )
        .optional()?;
    let content = content.ok_or_else(|| {
        StudioError::InvalidInput(format!("关联扫描任务 `{job_id}` 不存在或已过期，请重新扫描。"))
    })?;
    Ok(serde_json::from_str(&content)?)
}

fn build_exclusion_context(
    sync_conn: &rusqlite::Connection,
    local_conn: &rusqlite::Connection,
    exclude_statuses: &HashSet<String>,
) -> Result<ExclusionContext> {
    if exclude_statuses.is_empty() {
        return Ok(ExclusionContext {
            excluded_series_names: HashSet::new(),
            excluded_bgm_ids: HashSet::new(),
            excluded_title_by_bgm_id: HashMap::new(),
            cached_excluded_neighbors: HashMap::new(),
        });
    }
    let all_items: Vec<CuratorItem> = query_curator_items(sync_conn, local_conn)?;
    let mut excluded_series_names = HashSet::new();
    let mut excluded_bgm_ids = HashSet::new();
    let mut excluded_title_by_bgm_id = HashMap::new();
    for item in &all_items {
        if !exclude_statuses.contains(item.status.trim()) {
            continue;
        }
        if let Some(sn) = item
            .series_name
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            excluded_series_names.insert(sn.to_ascii_lowercase());
        }
        if let Some(sid) = bangumi_binding(item) {
            excluded_bgm_ids.insert(sid);
            excluded_title_by_bgm_id
                .entry(sid)
                .or_insert_with(|| item.title.clone());
        }
    }
    let sids: Vec<i64> = excluded_bgm_ids.iter().copied().collect();
    let cached_excluded_neighbors = if sids.is_empty() {
        HashMap::new()
    } else {
        load_cached_relations_batch(local_conn, &sids)
    };
    Ok(ExclusionContext {
        excluded_series_names,
        excluded_bgm_ids,
        excluded_title_by_bgm_id,
        cached_excluded_neighbors,
    })
}

fn seed_relations_hit_cache<'a>(relations: impl Iterator<Item = &'a RemoteSubjectRelation>) {
    let mut seen = HashSet::new();
    let mut hits = Vec::new();
    for rel in relations {
        if rel.subject_id <= 0 || !seen.insert(rel.subject_id) {
            continue;
        }
        hits.push(RemoteCatalogHit {
            tags: Vec::new(),
            kind: rel.kind.clone(),
            external_source: "bangumi".into(),
            external_id: rel.subject_id.to_string(),
            title: rel.title.clone(),
            original_title: rel.original_title.clone(),
            cover_url: rel.cover_url.clone(),
            release_date: String::new(),
            total_episodes: 0,
            public_score: None,
            studio_or_circle: String::new(),
            synopsis: String::new(),
        });
    }
    if !hits.is_empty() {
        crate::agent::tools_read::seed_bangumi_hit_cache_if_absent(&hits);
    }
}

struct UnionFind {
    parent: HashMap<i64, i64>,
}

impl UnionFind {
    fn new() -> Self {
        Self {
            parent: HashMap::new(),
        }
    }

    fn find(&mut self, x: i64) -> i64 {
        let p = *self.parent.entry(x).or_insert(x);
        if p == x {
            return x;
        }
        let root = self.find(p);
        self.parent.insert(x, root);
        root
    }

    fn union(&mut self, a: i64, b: i64) {
        let ra = self.find(a);
        let rb = self.find(b);
        if ra != rb {
            self.parent.insert(rb, ra);
        }
    }
}

fn aggregate_missing_from_sources<'a, I>(
    sources_with_rels: I,
    relation_scope: &str,
    target_kind: &str,
    active_bgm_ids: &HashSet<i64>,
    trashed_bgm_ids: &HashSet<i64>,
    excl_ctx: &ExclusionContext,
    has_exclude_statuses: bool,
) -> (BTreeMap<i64, AggregatedMissing>, BTreeMap<i64, AggregatedMissing>)
where
    I: Iterator<Item = (i64, &'a str, &'a [SourceWorkRef], &'a [RemoteSubjectRelation])> + Clone,
{
    let mut uf = UnionFind::new();
    let mut series_anchor: HashMap<String, i64> = HashMap::new();
    let mut excluded_root_reason: HashMap<i64, String> = HashMap::new();

    if has_exclude_statuses {
        for (&sid, list) in &excl_ctx.cached_excluded_neighbors {
            for rel in list {
                if SERIES_GRAPH_RELATIONS.contains(&rel.relation.trim()) {
                    uf.union(sid, rel.subject_id);
                }
            }
        }
    }

    for (sid, _kind, works, relations) in sources_with_rels.clone() {
        uf.find(sid);
        if has_exclude_statuses {
            for w in works {
                if let Some(sn) = w
                    .series_name
                    .as_deref()
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                {
                    let key = sn.to_ascii_lowercase();
                    if let Some(&anchor) = series_anchor.get(&key) {
                        uf.union(anchor, sid);
                    } else {
                        series_anchor.insert(key, sid);
                    }
                }
            }
        }
        for rel in relations {
            if SERIES_GRAPH_RELATIONS.contains(&rel.relation.trim()) {
                uf.union(sid, rel.subject_id);
            }
        }
    }

    if has_exclude_statuses {
        for &ex_sid in &excl_ctx.excluded_bgm_ids {
            let root = uf.find(ex_sid);
            let reason = excl_ctx
                .excluded_title_by_bgm_id
                .get(&ex_sid)
                .map(|t| format!("同系列《{t}》处于排除状态"))
                .unwrap_or_else(|| "同系列存在排除状态作品".into());
            excluded_root_reason.entry(root).or_insert(reason);
        }
        for (sid, _kind, works, _rels) in sources_with_rels.clone() {
            let root = uf.find(sid);
            if excluded_root_reason.contains_key(&root) {
                continue;
            }
            let direct_excluded = !works.is_empty() && works.iter().all(|w| w.excluded);
            let any_excluded_or_series = works.iter().any(|w| {
                w.excluded
                    || w.series_name
                        .as_deref()
                        .map(str::trim)
                        .filter(|s| !s.is_empty())
                        .is_some_and(|sn| excl_ctx.excluded_series_names.contains(&sn.to_ascii_lowercase()))
            });
            if direct_excluded {
                excluded_root_reason.insert(root, "来源作品处于排除状态".into());
            } else if any_excluded_or_series {
                let title_hint = works
                    .iter()
                    .find(|w| w.excluded)
                    .map(|w| format!("同系列《{}》处于排除状态", w.title))
                    .unwrap_or_else(|| "同系列存在排除状态作品".into());
                excluded_root_reason.insert(root, title_hint);
            }
        }
    }

    let mut missing_by_id: BTreeMap<i64, AggregatedMissing> = BTreeMap::new();
    let mut trash_by_id: BTreeMap<i64, AggregatedMissing> = BTreeMap::new();

    for (sid, src_kind, works, relations) in sources_with_rels {
        let want_type = expected_subject_type(target_kind, src_kind);
        let src_direct_excluded = !works.is_empty() && works.iter().all(|w| w.excluded);
        let src_root = uf.find(sid);
        let src_graph_reason = excluded_root_reason.get(&src_root).cloned();

        for rel in relations {
            if want_type > 0 && rel.subject_type != want_type {
                continue;
            }
            if !relation_matches_scope(&rel.relation, relation_scope) {
                continue;
            }
            if active_bgm_ids.contains(&rel.subject_id) {
                continue;
            }

            let target_map = if trashed_bgm_ids.contains(&rel.subject_id) {
                &mut trash_by_id
            } else {
                &mut missing_by_id
            };

            let rel_root = uf.find(rel.subject_id);
            let item_excl_reason = if !has_exclude_statuses {
                None
            } else if src_direct_excluded {
                Some("来源作品处于排除状态".to_string())
            } else {
                excluded_root_reason
                    .get(&rel_root)
                    .cloned()
                    .or_else(|| src_graph_reason.clone())
            };

            let entry = target_map.entry(rel.subject_id).or_insert_with(|| {
                AggregatedMissing {
                    external_id: rel.subject_id.to_string(),
                    kind: rel.kind.clone(),
                    title: rel.title.clone(),
                    original_title: rel.original_title.clone(),
                    cover_url: rel.cover_url.clone(),
                    relations: Vec::new(),
                    source_works: Vec::new(),
                    excluded_reason: item_excl_reason.clone(),
                }
            });
            if entry.excluded_reason.is_none() && item_excl_reason.is_some() {
                entry.excluded_reason = item_excl_reason;
            }
            if !rel.relation.is_empty() && !entry.relations.contains(&rel.relation) {
                entry.relations.push(rel.relation.clone());
            }
            for w in works {
                if !entry.source_works.iter().any(|existing| existing.work_id == w.work_id) {
                    entry.source_works.push(w.clone());
                }
            }
        }
    }

    (missing_by_id, trash_by_id)
}

fn missing_to_slim_json(m: &AggregatedMissing) -> Value {
    let sources: Vec<Value> = m
        .source_works
        .iter()
        .take(5)
        .map(|w| {
            json!({
                "workId": w.work_id,
                "title": w.title,
                "status": w.status,
            })
        })
        .collect();
    let mut obj = json!({
        "externalSource": "bangumi",
        "externalId": m.external_id,
        "kind": m.kind,
        "title": m.title,
        "relations": m.relations,
        "sourceWorks": sources,
    });
    if !m.original_title.is_empty() && m.original_title != m.title {
        obj["originalTitle"] = json!(m.original_title);
    }
    if let Some(ref reason) = m.excluded_reason {
        obj["excludedReason"] = json!(reason);
    }
    obj
}

fn unbound_to_json(items: &[UnboundWorkSummary]) -> Vec<Value> {
    items
        .iter()
        .take(MAX_REPORTED_UNBOUND_WORKS)
        .map(|u| {
            json!({
                "workId": u.work_id,
                "title": u.title,
                "status": u.status,
            })
        })
        .collect()
}

fn failed_to_json(items: &[FailedSourceRecord]) -> Vec<Value> {
    items
        .iter()
        .take(MAX_REPORTED_FAILED_WORKS)
        .map(|f| {
            json!({
                "workId": f.work_id,
                "title": f.title,
                "externalId": f.external_id,
                "retryable": f.retryable,
                "reason": f.reason,
            })
        })
        .collect()
}

#[cfg(test)]
static TEST_FORCED_ERRORS: std::sync::LazyLock<std::sync::Mutex<HashMap<i64, Vec<String>>>> =
    std::sync::LazyLock::new(|| std::sync::Mutex::new(HashMap::new()));

async fn fetch_relations_batch_concurrent(
    handles: &AgentRuntimeHandles,
    sids: &[i64],
) -> (
    HashMap<i64, std::result::Result<Vec<RemoteSubjectRelation>, String>>,
    usize,
    bool,
) {
    let mut relation_map: HashMap<i64, std::result::Result<Vec<RemoteSubjectRelation>, String>> =
        HashMap::new();
    if sids.is_empty() {
        return (relation_map, 0, false);
    }

    let cached_map = {
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取本地缓存。".into()));
        match local {
            Ok(guard) => load_cached_relations_batch(&guard, sids),
            Err(_) => HashMap::new(),
        }
    };
    let cache_hits = cached_map.len();
    for (sid, list) in cached_map {
        relation_map.insert(sid, Ok(list));
    }

    let to_fetch: Vec<i64> = sids
        .iter()
        .copied()
        .filter(|sid| !relation_map.contains_key(sid))
        .collect();

    let mut rate_limited = false;
    let mut newly_fetched_to_cache: Vec<(i64, Vec<RemoteSubjectRelation>)> = Vec::new();

    if !to_fetch.is_empty() {
        let dir = handles.studio_data_dir.clone();
        let stop_flag = Arc::new(AtomicBool::new(false));
        let deadline =
            tokio::time::Instant::now() + Duration::from_secs(RELATIONS_BATCH_SOFT_BUDGET_SECS);
        let mut pending = to_fetch.into_iter();
        let mut in_flight = JoinSet::new();

        let spawn_fetch =
            |set: &mut JoinSet<(i64, std::result::Result<Vec<RemoteSubjectRelation>, String>)>,
             sid: i64,
             dir: std::path::PathBuf| {
                set.spawn(async move {
                    #[cfg(test)]
                    {
                        if let Ok(mut map) = TEST_FORCED_ERRORS.lock() {
                            if let Some(queue) = map.get_mut(&sid) {
                                if !queue.is_empty() {
                                    let err_msg = queue.remove(0);
                                    return (sid, Err(err_msg));
                                }
                            }
                        }
                    }
                    let res = tokio::time::timeout(
                        Duration::from_secs(RELATIONS_SINGLE_TIMEOUT_SECS),
                        fetch_bangumi_subject_relations_via_server_first(&dir, sid),
                    )
                    .await
                    .map_err(|_| format!("Bangumi 条目 {sid} 关联拉取超时"))
                    .and_then(|r| r.map_err(|e| e.to_string()));
                    (sid, res)
                });
            };

        for sid in pending.by_ref().take(RELATIONS_BATCH_CONCURRENCY) {
            spawn_fetch(&mut in_flight, sid, dir.clone());
        }

        while !in_flight.is_empty() {
            tokio::select! {
                biased;
                _ = tokio::time::sleep_until(deadline) => {
                    in_flight.abort_all();
                    break;
                }
                joined = in_flight.join_next() => match joined {
                    Some(Ok((sid, res))) => {
                        match &res {
                            Ok(list) => newly_fetched_to_cache.push((sid, list.clone())),
                            Err(msg) if is_rate_limit_or_busy(msg) => {
                                rate_limited = true;
                                stop_flag.store(true, Ordering::Relaxed);
                            }
                            Err(_) => {}
                        }
                        relation_map.insert(sid, res);
                        if !stop_flag.load(Ordering::Relaxed)
                            && tokio::time::Instant::now() < deadline
                        {
                            if let Some(next_sid) = pending.next() {
                                spawn_fetch(&mut in_flight, next_sid, dir.clone());
                            }
                        }
                    }
                    Some(Err(err)) => {
                        eprintln!("[animeow-agent] 关联扫描任务异常中止: {err}");
                    }
                    None => break,
                }
            }
        }
    }

    if !newly_fetched_to_cache.is_empty() {
        if let Ok(local) = handles.local_db.lock() {
            save_cached_relations_batch(&local, &newly_fetched_to_cache);
        }
    }

    (relation_map, cache_hits, rate_limited)
}

fn collect_failed_sources<'a>(sources: impl Iterator<Item = &'a JobBoundSource>) -> (Vec<FailedSourceRecord>, usize, usize) {
    let mut records = Vec::new();
    let mut retryable_cnt = 0usize;
    let mut permanent_cnt = 0usize;
    for s in sources {
        match &s.state {
            JobSourceState::FailedRetryable(reason) => {
                retryable_cnt += 1;
                if let Some(w) = s.works.first() {
                    records.push(FailedSourceRecord {
                        work_id: w.work_id,
                        title: w.title.clone(),
                        external_id: s.subject_id.to_string(),
                        retryable: true,
                        reason: reason.clone(),
                    });
                }
            }
            JobSourceState::FailedPermanent(reason) => {
                permanent_cnt += 1;
                if let Some(w) = s.works.first() {
                    records.push(FailedSourceRecord {
                        work_id: w.work_id,
                        title: w.title.clone(),
                        external_id: s.subject_id.to_string(),
                        retryable: false,
                        reason: reason.clone(),
                    });
                }
            }
            JobSourceState::Pending | JobSourceState::Done => {}
        }
    }
    (records, retryable_cnt, permanent_cnt)
}

async fn run_stateful_relations_job_step(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    mut job: RelationsScanJob,
    batch_size: usize,
    retry_failed: bool,
) -> Result<Value> {
    let target_indices: Vec<usize> = job
        .sources
        .iter()
        .enumerate()
        .filter_map(|(idx, s)| {
            let matches = if retry_failed {
                matches!(s.state, JobSourceState::FailedRetryable(_))
            } else {
                matches!(s.state, JobSourceState::Pending)
            };
            matches.then_some(idx)
        })
        .take(batch_size)
        .collect();

    let sids: Vec<i64> = target_indices
        .iter()
        .map(|&idx| job.sources[idx].subject_id)
        .collect();
    let (relation_map, cache_hits, rate_limited) =
        fetch_relations_batch_concurrent(handles, &sids).await;

    let mut scanned_this_step = 0usize;
    for &idx in &target_indices {
        let sid = job.sources[idx].subject_id;
        let Some(outcome) = relation_map.get(&sid) else {
            continue;
        };
        match outcome {
            Ok(list) => {
                scanned_this_step += 1;
                job.sources[idx].state = JobSourceState::Done;
                job.relations_by_subject.insert(sid, list.clone());
            }
            Err(msg) => {
                if is_rate_limit_or_busy(msg) {
                    continue;
                }
                scanned_this_step += 1;
                if is_permanent_relation_error(msg) {
                    job.sources[idx].state = JobSourceState::FailedPermanent(msg.clone());
                } else {
                    job.sources[idx].state = JobSourceState::FailedRetryable(msg.clone());
                }
            }
        }
    }

    let (active_bgm_ids, trashed_bgm_ids, excl_ctx) = {
        let sync = handles
            .sync_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取藏品库。".into()))?;
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取本地缓存。".into()))?;
        let (active, trashed) = collect_bangumi_id_sets(&sync)?;
        let excl_set: HashSet<String> = job.exclude_statuses.iter().cloned().collect();
        let ctx = build_exclusion_context(&sync, &local, &excl_set)?;
        (active, trashed, ctx)
    };

    let sources_iter = job.sources.iter().filter_map(|s| {
        job.relations_by_subject
            .get(&s.subject_id)
            .map(|rels| (s.subject_id, s.kind.as_str(), s.works.as_slice(), rels.as_slice()))
    });

    let (missing_by_id, trash_by_id) = aggregate_missing_from_sources(
        sources_iter,
        &job.relation_scope,
        &job.target_kind,
        &active_bgm_ids,
        &trashed_bgm_ids,
        &excl_ctx,
        !job.exclude_statuses.is_empty(),
    );

    let mut missing_works = Vec::new();
    let mut excluded_status_missing_works = Vec::new();
    let mut persisted_final = Vec::new();
    let mut accumulated_excluded_count = 0usize;

    for item in missing_by_id.into_values() {
        persisted_final.push(PersistedMissingWork {
            external_id: item.external_id.clone(),
            kind: item.kind.clone(),
            title: item.title.clone(),
            original_title: item.original_title.clone(),
            cover_url: item.cover_url.clone(),
            relations: item.relations.clone(),
            source_works: item.source_works.clone(),
            excluded_reason: item.excluded_reason.clone(),
        });
        if item.excluded_reason.is_some() {
            accumulated_excluded_count += 1;
            if job.include_excluded_details {
                excluded_status_missing_works.push(missing_to_slim_json(&item));
            }
        } else {
            missing_works.push(missing_to_slim_json(&item));
        }
    }
    let in_trash_matches: Vec<Value> = trash_by_id.values().map(missing_to_slim_json).collect();

    job.final_missing = persisted_final;
    seed_relations_hit_cache(job.relations_by_subject.values().flatten());

    let remaining_count = job
        .sources
        .iter()
        .filter(|s| matches!(s.state, JobSourceState::Pending))
        .count();
    let processed_count = job.sources.len().saturating_sub(remaining_count);
    let (failed_records, failed_retryable_count, failed_permanent_count) =
        collect_failed_sources(job.sources.iter());
    let failed_count = failed_retryable_count + failed_permanent_count;

    {
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法保存关联扫描进度。".into()))?;
        if job.session_id != session_id {
            return Err(StudioError::InvalidInput("关联扫描任务不属于当前对话。".into()));
        }
        save_relations_scan_job(&local, &job)?;
    }

    if remaining_count > 0 {
        return Ok(json!({
            "mode": "relations_gap_scan",
            "source": "bangumi",
            "relationsJobId": job.id,
            "relationsResultId": job.relations_result_id,
            "relationScope": job.relation_scope,
            "status": "in_progress",
            "totalItems": job.total_items,
            "totalBoundCount": job.sources.len(),
            "unboundCount": job.unbound_works.len(),
            "processedCount": processed_count,
            "remainingCount": remaining_count,
            "scannedThisStep": scanned_this_step,
            "cacheHits": cache_hits,
            "failedCount": failed_count,
            "failedRetryableCount": failed_retryable_count,
            "failedPermanentCount": failed_permanent_count,
            "rateLimited": rate_limited,
            "hasMore": true,
            "hasRetryableFailed": failed_retryable_count > 0,
            "accumulatedMissingCount": missing_works.len(),
            "accumulatedExcludedCount": accumulated_excluded_count,
            "accumulatedInTrashCount": in_trash_matches.len(),
            "note": if rate_limited {
                "触发外部限流已提前收敛本批，请继续调用 search_remote_catalog(source=\"bangumi\", relations_job_id=...) 续扫剩余条目。"
            } else {
                "请继续调用 search_remote_catalog(source=\"bangumi\", relations_job_id=...) 续扫下一批，全部扫完后将一次性返回全局去重后的遗漏清单。"
            }
        }));
    }

    let has_retryable_failed = failed_retryable_count > 0;
    let status_str = if has_retryable_failed {
        "completed_with_retryable_failures"
    } else {
        "completed"
    };

    let note = if has_retryable_failed {
        format!(
            "关联扫描已处理全部条目，但仍有 {failed_retryable_count} 部可重试失败（见 failedWorks）。可调用 search_remote_catalog(source=\"bangumi\", relations_job_id=\"{}\", batch_action=\"retry_failed\") 补扫失败项，或直接调用 propose_work_mutations(from_relations_job_id=\"{}\") 零拷贝提交已扫出的遗漏条目。",
            job.id, job.id
        )
    } else {
        format!(
            "全库关联扫描已全部完成并完成跨批去重与系列级排除。可直接调用 propose_work_mutations(from_relations_job_id=\"{}\", status=\"待处理\", exclude_external_ids=[...]) 零拷贝生成新建提案，无需手抄 operations。",
            job.id
        )
    };

    Ok(json!({
        "mode": "relations_gap_scan",
        "source": "bangumi",
        "relationsJobId": job.id,
        "relationsResultId": job.relations_result_id,
        "relationScope": job.relation_scope,
        "status": status_str,
        "totalItems": job.total_items,
        "totalBoundCount": job.sources.len(),
        "unboundCount": job.unbound_works.len(),
        "unboundWorks": unbound_to_json(&job.unbound_works),
        "processedCount": processed_count,
        "remainingCount": 0,
        "scannedThisStep": scanned_this_step,
        "cacheHits": cache_hits,
        "failedCount": failed_count,
        "failedRetryableCount": failed_retryable_count,
        "failedPermanentCount": failed_permanent_count,
        "failedWorks": failed_to_json(&failed_records),
        "rateLimited": rate_limited,
        "hasMore": false,
        "hasRetryableFailed": has_retryable_failed,
        "missingWorks": missing_works,
        "excludedStatusMissingCount": accumulated_excluded_count,
        "excludedStatusMissingWorks": excluded_status_missing_works,
        "inTrashMatches": in_trash_matches,
        "note": note,
    }))
}

pub(super) async fn scan_bangumi_missing_relations(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    args: &Value,
    read_enabled: bool,
) -> Result<Value> {
    if !read_enabled || args["source"] != "bangumi" {
        return Err(StudioError::InvalidInput(
            "扫描关联前作与续作需要读库权限及 Bangumi 来源。".into(),
        ));
    }
    if [
        "work_id",
        "work_ids",
        "result_id",
        "verify_job_id",
        "score_result_id",
        "keyword",
        "keywords",
    ]
    .iter()
    .any(|key| args.get(key).is_some_and(|value| !value.is_null()))
    {
        return Err(StudioError::InvalidInput(
            "关联缺口扫描不能与作品检索或核实参数混用。".into(),
        ));
    }

    if let Some(job_id) = args
        .get("relations_job_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let mut job = {
            let local = handles
                .local_db
                .lock()
                .map_err(|_| StudioError::InvalidInput("暂时无法读取关联扫描任务。".into()))?;
            load_relations_scan_job(&local, job_id, Some(session_id))?
        };
        if let Some(inc) = args.get("include_excluded_details").and_then(Value::as_bool) {
            job.include_excluded_details = inc;
        }
        let batch_size = args
            .get("batch_size")
            .and_then(Value::as_u64)
            .unwrap_or(150)
            .clamp(1, 200) as usize;
        let retry_failed = args.get("batch_action").and_then(Value::as_str) == Some("retry_failed");
        return run_stateful_relations_job_step(handles, session_id, job, batch_size, retry_failed)
            .await;
    }

    let result_id = args["relations_result_id"]
        .as_str()
        .map(str::trim)
        .filter(|id| !id.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("请选择当前对话保存的藏品清单或传入 relations_job_id。".into()))?;

    let relation_scope = args
        .get("relation_scope")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("mainline");
    if !matches!(relation_scope, "sequel_prequel" | "mainline" | "all") {
        return Err(StudioError::InvalidInput(
            "relation_scope 仅支持 sequel_prequel、mainline 或 all。".into(),
        ));
    }

    let target_kind = args
        .get("target_kind")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("same");
    if !matches!(target_kind, "same" | "anime" | "book") {
        return Err(StudioError::InvalidInput(
            "target_kind 仅支持 same、anime 或 book。".into(),
        ));
    }

    let exclude_statuses_vec: Vec<String> = args
        .get("exclude_statuses")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect()
        })
        .unwrap_or_default();
    let exclude_statuses: HashSet<String> = exclude_statuses_vec.iter().cloned().collect();
    let include_excluded_details = args
        .get("include_excluded_details")
        .and_then(Value::as_bool)
        .unwrap_or(false);

    let items = {
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取藏品清单。".into()))?;
        load_library_result(&local, result_id, Some(session_id))?
    };

    let mut unbound_works: Vec<UnboundWorkSummary> = Vec::new();
    let mut bound_sources: Vec<BoundSource> = Vec::new();
    let mut source_idx_by_id: HashMap<i64, usize> = HashMap::new();

    for it in &items {
        let Some(sid) = bangumi_binding(it) else {
            unbound_works.push(UnboundWorkSummary {
                work_id: it.id,
                title: it.title.clone(),
                status: it.status.clone(),
            });
            continue;
        };
        let excluded = exclude_statuses.contains(it.status.trim());
        let work_ref = SourceWorkRef {
            work_id: it.id,
            title: it.title.clone(),
            status: it.status.clone(),
            series_name: it.series_name.clone(),
            excluded,
        };
        if let Some(&idx) = source_idx_by_id.get(&sid) {
            bound_sources[idx].works.push(work_ref);
        } else {
            let idx = bound_sources.len();
            source_idx_by_id.insert(sid, idx);
            bound_sources.push(BoundSource {
                subject_id: sid,
                kind: it.kind.clone(),
                works: vec![work_ref],
            });
        }
    }

    // 未显式传 offset 时，启用可续跑有状态扫描任务模式
    if args.get("offset").and_then(Value::as_u64).is_none() {
        let batch_size = args
            .get("batch_size")
            .and_then(Value::as_u64)
            .unwrap_or(150)
            .clamp(1, 200) as usize;
        let job = RelationsScanJob {
            id: format!("rjob_{}", &Uuid::new_v4().simple().to_string()[..12]),
            session_id: session_id.to_string(),
            relations_result_id: result_id.to_string(),
            relation_scope: relation_scope.to_string(),
            target_kind: target_kind.to_string(),
            exclude_statuses: exclude_statuses_vec,
            include_excluded_details,
            total_items: items.len(),
            unbound_works,
            sources: bound_sources
                .into_iter()
                .map(|s| JobBoundSource {
                    subject_id: s.subject_id,
                    kind: s.kind,
                    works: s.works,
                    state: JobSourceState::Pending,
                })
                .collect(),
            relations_by_subject: BTreeMap::new(),
            final_missing: Vec::new(),
        };
        {
            let local = handles
                .local_db
                .lock()
                .map_err(|_| StudioError::InvalidInput("暂时无法创建关联扫描任务。".into()))?;
            save_relations_scan_job(&local, &job)?;
        }
        return run_stateful_relations_job_step(handles, session_id, job, batch_size, false).await;
    }

    // 兼容旧无状态 offset 分页模式（严格保证 offset + scannedThisStep == nextOffset）
    let raw_offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0) as usize;
    let batch_size = args
        .get("batch_size")
        .and_then(Value::as_u64)
        .unwrap_or(100)
        .clamp(1, 150) as usize;

    let total_bound = bound_sources.len();
    let offset = raw_offset.min(total_bound);
    let end = (offset + batch_size).min(total_bound);
    let page = &bound_sources[offset..end];
    let page_sids: Vec<i64> = page.iter().map(|s| s.subject_id).collect();

    let (relation_map, cache_hits, rate_limited) =
        fetch_relations_batch_concurrent(handles, &page_sids).await;

    let mut first_uncompleted_rel_idx: Option<usize> = None;
    for (rel_idx, src) in page.iter().enumerate() {
        match relation_map.get(&src.subject_id) {
            None => {
                first_uncompleted_rel_idx = Some(rel_idx);
                break;
            }
            Some(Err(msg)) if is_rate_limit_or_busy(msg) => {
                first_uncompleted_rel_idx = Some(rel_idx);
                break;
            }
            Some(_) => {}
        }
    }

    let advance_end = first_uncompleted_rel_idx.unwrap_or(page.len());
    let mut scanned_this_step = 0usize;
    let mut failed_records: Vec<FailedSourceRecord> = Vec::new();
    let mut failed_retryable_count = 0usize;
    let mut failed_permanent_count = 0usize;
    let mut completed_slices: Vec<(i64, &str, &[SourceWorkRef], &[RemoteSubjectRelation])> =
        Vec::new();

    for src in &page[..advance_end] {
        if let Some(outcome) = relation_map.get(&src.subject_id) {
            match outcome {
                Ok(list) => {
                    scanned_this_step += 1;
                    completed_slices.push((
                        src.subject_id,
                        src.kind.as_str(),
                        src.works.as_slice(),
                        list.as_slice(),
                    ));
                }
                Err(msg) => {
                    scanned_this_step += 1;
                    let retryable = is_retryable_relation_error(msg);
                    if retryable {
                        failed_retryable_count += 1;
                    } else {
                        failed_permanent_count += 1;
                    }
                    if let Some(w) = src.works.first() {
                        failed_records.push(FailedSourceRecord {
                            work_id: w.work_id,
                            title: w.title.clone(),
                            external_id: src.subject_id.to_string(),
                            retryable,
                            reason: msg.clone(),
                        });
                    }
                }
            }
        }
    }

    let (active_bgm_ids, trashed_bgm_ids, excl_ctx) = {
        let sync = handles
            .sync_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取藏品库。".into()))?;
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取本地缓存。".into()))?;
        let (active, trashed) = collect_bangumi_id_sets(&sync)?;
        let ctx = build_exclusion_context(&sync, &local, &exclude_statuses)?;
        (active, trashed, ctx)
    };

    let (missing_by_id, trash_by_id) = aggregate_missing_from_sources(
        completed_slices.iter().copied(),
        relation_scope,
        target_kind,
        &active_bgm_ids,
        &trashed_bgm_ids,
        &excl_ctx,
        !exclude_statuses.is_empty(),
    );
    seed_relations_hit_cache(completed_slices.iter().flat_map(|(_, _, _, rels)| rels.iter()));

    let next_offset_val = offset + advance_end;
    let has_more = next_offset_val < total_bound;
    let failed_count = failed_retryable_count + failed_permanent_count;

    let mut missing_works = Vec::new();
    let mut excluded_status_missing_works = Vec::new();
    let mut excluded_count = 0usize;
    for item in missing_by_id.into_values() {
        if item.excluded_reason.is_some() {
            excluded_count += 1;
            if include_excluded_details {
                excluded_status_missing_works.push(missing_to_slim_json(&item));
            }
        } else {
            missing_works.push(missing_to_slim_json(&item));
        }
    }
    let in_trash_matches: Vec<Value> = trash_by_id.values().map(missing_to_slim_json).collect();

    Ok(json!({
        "mode": "relations_gap_scan",
        "source": "bangumi",
        "relationsResultId": result_id,
        "relationScope": relation_scope,
        "totalItems": items.len(),
        "totalBoundCount": total_bound,
        "unboundCount": unbound_works.len(),
        "unboundWorks": unbound_to_json(&unbound_works),
        "offset": offset,
        "scannedThisStep": scanned_this_step,
        "cacheHits": cache_hits,
        "failedCount": failed_count,
        "failedRetryableCount": failed_retryable_count,
        "failedPermanentCount": failed_permanent_count,
        "failedWorks": failed_to_json(&failed_records),
        "rateLimited": rate_limited,
        "hasMore": has_more,
        "nextOffset": has_more.then_some(next_offset_val),
        "missingWorks": missing_works,
        "excludedStatusMissingCount": excluded_count,
        "excludedStatusMissingWorks": excluded_status_missing_works,
        "inTrashMatches": in_trash_matches,
        "note": if has_more {
            if rate_limited {
                "触发外部限流已提前收敛本批，请用返回的 nextOffset 续扫剩余条目；本批已扫出的遗漏条目可直接加入待确认提案。"
            } else {
                "请用 offset=nextOffset 继续扫描下一批，全部扫完后可汇总缺失条目一次性提交提案。"
            }
        } else {
            "本清单已全部扫描完毕。可将 missingWorks 中的条目直接提交为待处理提案；若存在 failedWorks 可按需补查。"
        }
    }))
}

pub(super) fn expand_relations_job_create_args(
    sync_conn: &rusqlite::Connection,
    local_conn: &rusqlite::Connection,
    session_id: &str,
    args: &Value,
) -> Result<Value> {
    let job_id = args
        .get("from_relations_job_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("from_relations_job_id 不能为空。".into()))?;

    if args.get("operations").is_some()
        || args.get("result_id").is_some()
        || args.get("mode").is_some()
    {
        return Err(StudioError::InvalidInput(
            "from_relations_job_id 不能与 operations、result_id 或 mode 同时使用。".into(),
        ));
    }

    let job = load_relations_scan_job(local_conn, job_id, Some(session_id))?;

    let mut seed_hits = Vec::new();
    for m in &job.final_missing {
        seed_hits.push(RemoteCatalogHit {
            tags: Vec::new(),
            kind: m.kind.clone(),
            external_source: "bangumi".into(),
            external_id: m.external_id.clone(),
            title: m.title.clone(),
            original_title: m.original_title.clone(),
            cover_url: m.cover_url.clone(),
            release_date: String::new(),
            total_episodes: 0,
            public_score: None,
            studio_or_circle: String::new(),
            synopsis: String::new(),
        });
    }
    if !seed_hits.is_empty() {
        crate::agent::tools_read::seed_bangumi_hit_cache_if_absent(&seed_hits);
    }

    let include_excluded_status = args
        .get("include_excluded_status")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let include_ids: Option<HashSet<String>> = args
        .get("include_external_ids")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect()
        });
    let exclude_ids: HashSet<String> = args
        .get("exclude_external_ids")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(Value::as_str)
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect()
        })
        .unwrap_or_default();

    let (active_bgm_ids, _) = collect_bangumi_id_sets(sync_conn)?;
    let requested_status = args
        .get("status")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);

    let mut operations = Vec::new();
    for m in &job.final_missing {
        if !include_excluded_status && m.excluded_reason.is_some() {
            continue;
        }
        if let Some(ref allow) = include_ids {
            if !allow.contains(&m.external_id) {
                continue;
            }
        }
        if exclude_ids.contains(&m.external_id) {
            continue;
        }
        if let Ok(sid) = m.external_id.parse::<i64>() {
            if active_bgm_ids.contains(&sid) {
                continue;
            }
        }
        let default_status = match m.kind.as_str() {
            "game" => "想玩",
            "audio" => "想听",
            _ => "想看",
        };
        let status = requested_status.as_deref().unwrap_or(default_status);
        let mut op = json!({
            "action": "create",
            "kind": m.kind,
            "title": m.title,
            "status": status,
            "external_source": "bangumi",
            "external_id": m.external_id,
        });
        if !m.original_title.trim().is_empty() && m.original_title != m.title {
            op["original_title"] = json!(m.original_title);
        }
        operations.push(op);
    }

    if operations.is_empty() {
        return Err(StudioError::InvalidInput(
            "该关联扫描任务过滤后没有可新增的遗漏条目（可能均已在库或被排除）。".into(),
        ));
    }
    if operations.len() > 500 {
        return Err(StudioError::InvalidInput(format!(
            "筛选后共有 {} 条待新增作品，超出单次 500 条上限，请通过 include_external_ids 分批提交。",
            operations.len()
        )));
    }

    let mut out = args.clone();
    if let Some(map) = out.as_object_mut() {
        map.remove("from_relations_job_id");
        map.remove("status");
        map.remove("include_external_ids");
        map.remove("exclude_external_ids");
        map.remove("include_excluded_status");
        let count = operations.len();
        map.insert("operations".into(), Value::Array(operations));
        if !map.get("title").and_then(Value::as_str).is_some_and(|s| !s.trim().is_empty()) {
            map.insert(
                "title".into(),
                json!(format!(
                    "新增 {count} 部关联遗漏作品至「{}」",
                    requested_status.as_deref().unwrap_or("想看")
                )),
            );
        }
        if !map.get("reason").and_then(Value::as_str).is_some_and(|s| !s.trim().is_empty()) {
            map.insert(
                "reason".into(),
                json!(format!("由关联缺口扫描任务自动汇总生成的 {count} 项新建提案")),
            );
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::post, Json, Router};
    use std::sync::atomic::AtomicUsize;
    use std::sync::Mutex;

    #[tokio::test]
    async fn scans_missing_relations_with_filtering_cache_trash_and_pagination() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, status, subjectType, externalSource, externalId) VALUES
             (1, '本篇A', '看完', 'anime', 'bangumi', '910001'),
             (2, '弃坑B', '弃坑', 'anime', 'bangumi', '910002'),
             (3, '已在库续作', '想看', 'anime', 'bangumi', '910011'),
             (4, '未绑定C', '想看', 'anime', NULL, NULL);
             INSERT INTO animes (id, title, status, subjectType, deletedAt, externalSource, externalId) VALUES
             (5, '回收站外传', '看完', 'anime', '2026-11-22', 'bangumi', '910012');",
        )
        .unwrap();

        let mut items = crate::repository::query_curator_items(&sync, &local).unwrap();
        items.sort_by_key(|it| it.id);
        let sess = crate::agent::storage::create_session(&local, Some("关联扫描"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local,
            &sess.id,
            "library_result",
            &serde_json::to_string(&items).unwrap(),
            0,
        )
        .unwrap();

        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };

        let hit_counter = Arc::new(AtomicUsize::new(0));
        let counter_clone = hit_counter.clone();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();

        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(move |Json(body): Json<Value>| {
                let c = counter_clone.clone();
                async move {
                    c.fetch_add(1, Ordering::Relaxed);
                    let path = body["path"].as_str().unwrap_or("");
                    if path.contains("910001") {
                        Json(json!({
                            "status": "success",
                            "data": [
                                {"id": 910010, "type": 2, "name": "Sequel A", "name_cn": "本篇A 第二季", "relation": "续集"},
                                {"id": 910011, "type": 2, "name": "Existing Sequel", "name_cn": "已在库续作", "relation": "前传"},
                                {"id": 910012, "type": 2, "name": "Trash Side", "name_cn": "回收站外传", "relation": "番外篇"},
                                {"id": 910013, "type": 1, "name": "Novel A", "name_cn": "原作轻小说", "relation": "书籍"},
                                {"id": 910014, "type": 2, "name": "Char Crossover", "name_cn": "角色客串", "relation": "角色出演"}
                            ]
                        }))
                    } else if path.contains("910002") {
                        Json(json!({
                            "status": "success",
                            "data": [
                                {"id": 910020, "type": 2, "name": "Dropped Sequel", "name_cn": "弃坑B 第二季", "relation": "续集"}
                            ]
                        }))
                    } else {
                        Json(json!({ "status": "success", "data": [] }))
                    }
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        // 第 1 页：batch_size=1，扫描 910001
        let page1 = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "exclude_statuses": ["弃坑"],
                "batch_size": 1,
                "offset": 0
            }),
            true,
        )
        .await
        .unwrap();

        assert_eq!(page1["mode"], "relations_gap_scan");
        assert_eq!(page1["totalBoundCount"], 3);
        assert_eq!(page1["unboundCount"], 1);
        assert_eq!(page1["scannedThisStep"], 1);
        assert_eq!(page1["hasMore"], true);
        assert_eq!(page1["nextOffset"], 1);
        assert_eq!(page1["missingWorks"].as_array().unwrap().len(), 1);
        assert_eq!(page1["missingWorks"][0]["externalId"], "910010");
        assert!(page1["missingWorks"][0].get("coverUrl").is_none());
        assert_eq!(page1["inTrashMatches"].as_array().unwrap().len(), 1);
        assert_eq!(page1["inTrashMatches"][0]["externalId"], "910012");

        // 第 2 页：默认 include_excluded_details=false 只给计数，不展开弃坑详情
        let page2 = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "exclude_statuses": ["弃坑"],
                "batch_size": 5,
                "offset": 1
            }),
            true,
        )
        .await
        .unwrap();
        assert_eq!(page2["hasMore"], false);
        assert_eq!(page2["missingWorks"].as_array().unwrap().len(), 0);
        assert_eq!(page2["excludedStatusMissingCount"], 1);
        assert_eq!(page2["excludedStatusMissingWorks"].as_array().unwrap().len(), 0);

        // 显式开启 include_excluded_details=true 可查看被排除的弃坑明细
        let page2_detail = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "exclude_statuses": ["弃坑"],
                "include_excluded_details": true,
                "batch_size": 5,
                "offset": 1
            }),
            true,
        )
        .await
        .unwrap();
        assert_eq!(page2_detail["excludedStatusMissingWorks"].as_array().unwrap().len(), 1);
        assert_eq!(page2_detail["excludedStatusMissingWorks"][0]["externalId"], "910020");

        // 再次扫描第 1 页应命中 SQLite bangumi_relations_cache，不增加网络请求计数
        let calls_before = hit_counter.load(Ordering::Relaxed);
        let page1_cached = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "batch_size": 1,
                "offset": 0
            }),
            true,
        )
        .await
        .unwrap();
        assert_eq!(page1_cached["cacheHits"], 1);
        assert_eq!(hit_counter.load(Ordering::Relaxed), calls_before);

        server.abort();
    }

    #[tokio::test]
    async fn sequel_prequel_scope_filters_out_spinoffs_and_ova() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, status, subjectType, externalSource, externalId) VALUES
             (1, '正篇', '看完', 'anime', 'bangumi', '925001');",
        )
        .unwrap();
        let items = crate::repository::query_curator_items(&sync, &local).unwrap();
        let sess = crate::agent::storage::create_session(&local, Some("范围"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local,
            &sess.id,
            "library_result",
            &serde_json::to_string(&items).unwrap(),
            0,
        )
        .unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();
        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(|| async {
                Json(json!({
                    "status": "success",
                    "data": [
                        {"id": 925010, "type": 2, "name": "S2", "name_cn": "正篇 第二季", "relation": "续集"},
                        {"id": 925011, "type": 2, "name": "S0", "name_cn": "正篇 前传", "relation": "前传"},
                        {"id": 925012, "type": 2, "name": "OVA", "name_cn": "正篇 OVA", "relation": "番外篇"},
                        {"id": 925013, "type": 2, "name": "Mini", "name_cn": "正篇 迷你剧场", "relation": "衍生"}
                    ]
                }))
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        let out = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "relation_scope": "sequel_prequel",
                "offset": 0
            }),
            true,
        )
        .await
        .unwrap();
        let missing = out["missingWorks"].as_array().unwrap();
        assert_eq!(missing.len(), 2);
        let ids: Vec<&str> = missing.iter().map(|m| m["externalId"].as_str().unwrap()).collect();
        assert!(ids.contains(&"925010"));
        assert!(ids.contains(&"925011"));

        server.abort();
    }

    #[tokio::test]
    async fn series_level_exclude_propagates_across_graph_and_series_name() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO series (id, name) VALUES (10, '系列Y');
             INSERT INTO animes (id, title, status, subjectType, externalSource, externalId) VALUES
             (1, '作品X S1', '看完', 'anime', 'bangumi', '930001'),
             (2, '作品X S2', '弃坑', 'anime', 'bangumi', '930002');
             INSERT INTO animes (id, title, status, subjectType, seriesId, externalSource, externalId) VALUES
             (3, '作品Y S1', '看完', 'anime', 10, 'bangumi', '930011'),
             (4, '作品Y S2', '弃坑', 'anime', 10, 'bangumi', '930012');",
        )
        .unwrap();
        let mut items = crate::repository::query_curator_items(&sync, &local).unwrap();
        items.sort_by_key(|it| it.id);
        let sess = crate::agent::storage::create_session(&local, Some("系列排除"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local,
            &sess.id,
            "library_result",
            &serde_json::to_string(&items).unwrap(),
            0,
        )
        .unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();
        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(|Json(body): Json<Value>| async move {
                let path = body["path"].as_str().unwrap_or("");
                if path.contains("930001") {
                    Json(json!({
                        "status": "success",
                        "data": [
                            {"id": 930002, "type": 2, "name": "X S2", "name_cn": "作品X S2", "relation": "续集"},
                            {"id": 930003, "type": 2, "name": "X S0", "name_cn": "作品X 前传", "relation": "前传"}
                        ]
                    }))
                } else if path.contains("930002") {
                    Json(json!({
                        "status": "success",
                        "data": [
                            {"id": 930004, "type": 2, "name": "X S3", "name_cn": "作品X S3", "relation": "续集"}
                        ]
                    }))
                } else if path.contains("930011") {
                    Json(json!({
                        "status": "success",
                        "data": [
                            {"id": 930013, "type": 2, "name": "Y S3", "name_cn": "作品Y S3", "relation": "续集"}
                        ]
                    }))
                } else {
                    Json(json!({ "status": "success", "data": [] }))
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        let out = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "relation_scope": "sequel_prequel",
                "exclude_statuses": ["弃坑"],
                "include_excluded_details": true
            }),
            true,
        )
        .await
        .unwrap();

        assert_eq!(out["hasMore"], false);
        assert_eq!(out["missingWorks"].as_array().unwrap().len(), 0);
        assert_eq!(out["excludedStatusMissingCount"], 3);
        let excl = out["excludedStatusMissingWorks"].as_array().unwrap();
        let excl_ids: Vec<&str> = excl.iter().map(|e| e["externalId"].as_str().unwrap()).collect();
        assert!(excl_ids.contains(&"930003"));
        assert!(excl_ids.contains(&"930004"));
        assert!(excl_ids.contains(&"930013"));

        server.abort();
    }

    #[tokio::test]
    async fn stateful_job_dedups_across_batches_retries_failed_and_expands_create_args() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, status, subjectType, externalSource, externalId) VALUES
             (1, '源1', '看完', 'anime', 'bangumi', '940001'),
             (2, '源2', '看完', 'anime', 'bangumi', '940002');",
        )
        .unwrap();
        let mut items = crate::repository::query_curator_items(&sync, &local).unwrap();
        items.sort_by_key(|it| it.id);
        let sess = crate::agent::storage::create_session(&local, Some("有状态任务"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local,
            &sess.id,
            "library_result",
            &serde_json::to_string(&items).unwrap(),
            0,
        )
        .unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };

        let calls_940001 = Arc::new(AtomicUsize::new(0));
        let calls_940002 = Arc::new(AtomicUsize::new(0));
        let c1 = calls_940001.clone();
        let c2 = calls_940002.clone();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();
        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(move |Json(body): Json<Value>| {
                let c1 = c1.clone();
                let c2 = c2.clone();
                async move {
                    let path = body["path"].as_str().unwrap_or("");
                    if path.contains("940001") {
                        c1.fetch_add(1, Ordering::Relaxed);
                        (
                            axum::http::StatusCode::OK,
                            Json(json!({
                                "status": "success",
                                "data": [
                                    {"id": 940010, "type": 2, "name": "Shared Sequel", "name_cn": "共同续作", "relation": "续集", "images": {"large": "https://img.example/940010.jpg"}}
                                ]
                            })),
                        )
                    } else if path.contains("940002") {
                        c2.fetch_add(1, Ordering::Relaxed);
                        (
                            axum::http::StatusCode::OK,
                            Json(json!({
                                "status": "success",
                                "data": [
                                    {"id": 940010, "type": 2, "name": "Shared Sequel", "name_cn": "共同续作", "relation": "续集"},
                                    {"id": 940020, "type": 2, "name": "Second Sequel", "name_cn": "第二续作", "relation": "续集"}
                                ]
                            })),
                        )
                    } else {
                        (axum::http::StatusCode::OK, Json(json!({"status": "success", "data": []})))
                    }
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        // 第 1 批（不传 offset，自动建立任务）
        let step1 = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "relation_scope": "sequel_prequel",
                "batch_size": 1
            }),
            true,
        )
        .await
        .unwrap();
        assert_eq!(step1["status"], "in_progress");
        assert_eq!(step1["hasMore"], true);
        let job_id = step1["relationsJobId"].as_str().unwrap().to_string();

        // 第 2 批：940002 首次触发可重试 500 失败
        TEST_FORCED_ERRORS
            .lock()
            .unwrap()
            .insert(940002, vec!["HTTP 500 temp error".into()]);
        let step2 = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_job_id": job_id,
                "batch_size": 1
            }),
            true,
        )
        .await
        .unwrap();
        assert_eq!(step2["hasMore"], false);
        assert_eq!(step2["hasRetryableFailed"], true);
        assert_eq!(step2["failedRetryableCount"], 1);
        assert_eq!(step2["failedWorks"][0]["externalId"], "940002");

        // 仅重试失败项：不应重打 940001
        let c1_before_retry = calls_940001.load(Ordering::Relaxed);
        let retry_step = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_job_id": job_id,
                "batch_action": "retry_failed"
            }),
            true,
        )
        .await
        .unwrap();
        assert_eq!(calls_940001.load(Ordering::Relaxed), c1_before_retry);
        assert_eq!(retry_step["status"], "completed");
        assert_eq!(retry_step["hasRetryableFailed"], false);
        // 940010 跨批自动去重，只出现 1 次
        assert_eq!(retry_step["missingWorks"].as_array().unwrap().len(), 2);

        // 零拷贝展开提案参数（排除 940020）
        let expanded = {
            let sync = handles.sync_db.lock().unwrap();
            let local = handles.local_db.lock().unwrap();
            expand_relations_job_create_args(
                &sync,
                &local,
                &sess.id,
                &json!({
                    "from_relations_job_id": job_id,
                    "status": "待处理",
                    "exclude_external_ids": ["940020"]
                }),
            )
            .unwrap()
        };
        let ops = expanded["operations"].as_array().unwrap();
        assert_eq!(ops.len(), 1);
        assert_eq!(ops[0]["external_id"], "940010");
        assert_eq!(ops[0]["status"], "待处理");
        // 验证缓存已补种 940010 的封面
        let cached_hit = crate::agent::tools_read::lookup_cached_bangumi_hit("940010").unwrap();
        assert_eq!(cached_hit.cover_url, "https://img.example/940010.jpg");

        server.abort();
    }

    #[tokio::test]
    async fn relations_scan_converges_gracefully_on_429() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, status, subjectType, externalSource, externalId) VALUES
             (1, '作品1', '看完', 'anime', 'bangumi', '920001'),
             (2, '作品2', '看完', 'anime', 'bangumi', '920002');",
        )
        .unwrap();
        let mut items = crate::repository::query_curator_items(&sync, &local).unwrap();
        items.sort_by_key(|it| it.id);
        let sess = crate::agent::storage::create_session(&local, Some("限流"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local,
            &sess.id,
            "library_result",
            &serde_json::to_string(&items).unwrap(),
            0,
        )
        .unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();
        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(|| async {
                (
                    axum::http::StatusCode::TOO_MANY_REQUESTS,
                    Json(json!({"status": "error", "message": "查询较频繁，请稍后重试"})),
                )
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        let out = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "offset": 0
            }),
            true,
        )
        .await
        .unwrap();

        assert_eq!(out["rateLimited"], true);
        assert_eq!(out["hasMore"], true);
        assert_eq!(out["nextOffset"], 0);
        assert_eq!(out["scannedThisStep"], 0);
        server.abort();
    }

    #[tokio::test]
    async fn legacy_offset_reports_failed_works_and_keeps_offset_invariant() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, status, subjectType, externalSource, externalId) VALUES
             (1, '正常作品', '看完', 'anime', 'bangumi', '950001'),
             (2, '失败作品', '看完', 'anime', 'bangumi', '950002'),
             (3, '后续作品', '看完', 'anime', 'bangumi', '950003');",
        )
        .unwrap();
        let mut items = crate::repository::query_curator_items(&sync, &local).unwrap();
        items.sort_by_key(|it| it.id);
        let sess = crate::agent::storage::create_session(&local, Some("失败明细"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local,
            &sess.id,
            "library_result",
            &serde_json::to_string(&items).unwrap(),
            0,
        )
        .unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();
        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(|Json(body): Json<Value>| async move {
                let path = body["path"].as_str().unwrap_or("");
                if path.contains("950002") {
                    (
                        axum::http::StatusCode::INTERNAL_SERVER_ERROR,
                        Json(json!({"status": "error", "message": "HTTP 500 boom"})),
                    )
                } else {
                    (
                        axum::http::StatusCode::OK,
                        Json(json!({"status": "success", "data": []})),
                    )
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        TEST_FORCED_ERRORS
            .lock()
            .unwrap()
            .insert(950002, vec!["Bangumi 条目 950002 关联拉取超时".into()]);

        let out = scan_bangumi_missing_relations(
            &handles,
            &sess.id,
            &json!({
                "source": "bangumi",
                "relations_result_id": result_id,
                "offset": 0,
                "batch_size": 2
            }),
            true,
        )
        .await
        .unwrap();

        assert_eq!(out["offset"], 0);
        assert_eq!(out["scannedThisStep"], 2);
        assert_eq!(out["nextOffset"], 2);
        assert_eq!(out["failedCount"], 1);
        assert_eq!(out["failedRetryableCount"], 1);
        assert_eq!(out["failedWorks"][0]["externalId"], "950002");
        assert_eq!(out["failedWorks"][0]["retryable"], true);
        server.abort();
    }
}
