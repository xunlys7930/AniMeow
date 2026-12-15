use crate::agent::storage::load_library_result;
use crate::agent::types::AgentProposal;
use crate::repository::{
    query_curator_items, update_curator_cell, CellPatch, CuratorItem,
};
use crate::{Result, StudioError};
use rusqlite::Connection;
use serde_json::{json, Value};
use std::collections::HashSet;
use super::common::*;
use super::work_ops::create_work_mutations_proposal;
use super::character_ops::create_character_mutations_proposal;

/// 归一化制作组/社团名（去多余连点/重复空格，避免 `Production.IMS` 与 `ProductionIMS` 并存）
pub fn normalize_studio_name(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let compact: String = trimmed
        .chars()
        .filter(|c| !matches!(c, ' ' | '\t' | '.' | '·' | '・' | '-' | '_' | '/'))
        .collect::<String>()
        .to_ascii_lowercase();
    match compact.as_str() {
        "productionims" => "Production IMS".to_string(),
        "productionig" => "Production I.G".to_string(),
        "jcstaff" => "J.C.STAFF".to_string(),
        "a1pictures" => "A-1 Pictures".to_string(),
        "paworks" => "P.A.WORKS".to_string(),
        "kyotoanimation" | "京阿尼" => "京都动画".to_string(),
        "witstudio" => "WIT STUDIO".to_string(),
        "ufotable" => "ufotable".to_string(),
        "cloverworks" => "CloverWorks".to_string(),
        "mappa" => "MAPPA".to_string(),
        "madhouse" => "MADHOUSE".to_string(),
        "sunrise" => "SUNRISE".to_string(),
        "bones" => "BONES".to_string(),
        "shaft" => "SHAFT".to_string(),
        "trigger" => "TRIGGER".to_string(),
        "silverlink" => "SILVER LINK.".to_string(),
        "geektoys" => "GEEKTOYS".to_string(),
        "dogakobo" | "动画工房" => "动画工房".to_string(),
        "feel" => "feel.".to_string(),
        "whitefox" => "WHITE FOX".to_string(),
        "8bit" => "8bit".to_string(),
        "bind" | "studiobind" => "Studio Bind".to_string(),
        "lidenfilms" => "LIDENFILMS".to_string(),
        _ => trimmed.split_whitespace().collect::<Vec<_>>().join(" "),
    }
}

fn compact_alnum_key(s: &str) -> String {
    s.chars()
        .filter(|c| !matches!(c, ' ' | '\t' | '.' | '·' | '・' | '-' | '_' | '/' | '!' | '！' | '：' | ':'))
        .collect::<String>()
        .to_ascii_lowercase()
}

/// 过滤外部源（Bangumi 等）返回的大众元数据型标签，避免污染用户的题材标签体系。
/// 返回 `(保留的题材标签, 被过滤的元数据标签)`。
pub fn filter_metadata_tags_for_rehydrate(
    raw_tags: &[String],
    work_title: &str,
    studio_opt: Option<&str>,
) -> (Vec<String>, Vec<String>) {
    const FORMAT_TAGS: &[&str] = &[
        "tv", "tv动画", "剧场版", "劇場版", "剧场版动画", "电影", "映画", "movie",
        "ova", "oad", "web", "web动画", "网络动画", "ona", "sp", "特别篇", "特別編",
        "总集篇", "総集編", "短片", "泡面番", "动画", "番剧", "anime", "漫画", "轻小说",
        "小说", "剧场", "ova/oad",
    ];
    const REGION_TAGS: &[&str] = &[
        "日本", "日本动画", "中国", "国产", "国产动画", "国漫", "欧美", "美国", "韩国",
        "英国", "法国", "港台", "台湾", "香港", "中日合作", "日漫",
    ];
    const ADAPTATION_TAGS: &[&str] = &[
        "轻小说改", "小说改", "漫画改", "游戏改", "漫改", "轻改", "游改", "gal改",
        "轻小说改编", "小说改编", "漫画改编", "游戏改编", "原创", "原创动画", "原創",
        "衍生", "续作", "续篇", "前传", "外传",
    ];
    const KNOWN_STUDIO_KEYS: &[&str] = &[
        "productionims", "productionig", "jcstaff", "a1pictures", "paworks",
        "kyotoanimation", "witstudio", "ufotable", "cloverworks", "mappa",
        "madhouse", "sunrise", "bones", "shaft", "trigger", "silverlink",
        "geektoys", "dogakobo", "whitefox", "8bit", "studiobind", "lidenfilms",
        "京都动画", "动画工房", "节操社", "骨头社", "飞碟社", "霸权社", "疯房子", "日升",
        "小丑社", "白狐社", "大沼心", "新房昭之", "宫崎骏", "新海诚",
    ];

    let title_key = compact_alnum_key(work_title);
    let studio_key = studio_opt
        .map(normalize_studio_name)
        .map(|s| compact_alnum_key(&s))
        .unwrap_or_default();

    let mut kept = Vec::new();
    let mut filtered = Vec::new();
    let mut seen = HashSet::<String>::new();

    for t in raw_tags {
        let trimmed = t.trim();
        if trimmed.is_empty() {
            continue;
        }
        let low = trimmed.to_ascii_lowercase();
        let ckey = compact_alnum_key(trimmed);
        let is_year_or_season = (trimmed.len() == 4 && trimmed.chars().all(|c| c.is_ascii_digit()))
            || trimmed.ends_with('年')
            || trimmed.ends_with('月')
            || trimmed.contains("年1月")
            || trimmed.contains("年4月")
            || trimmed.contains("年7月")
            || trimmed.contains("年10月");
        let is_meta = is_year_or_season
            || FORMAT_TAGS.contains(&low.as_str())
            || REGION_TAGS.contains(&low.as_str())
            || ADAPTATION_TAGS.contains(&low.as_str())
            || KNOWN_STUDIO_KEYS.contains(&ckey.as_str())
            || (!studio_key.is_empty() && ckey == studio_key)
            || (!title_key.is_empty()
                && ckey.len() >= 3
                && (ckey == title_key || title_key.starts_with(&ckey)));

        if is_meta {
            filtered.push(trimmed.to_string());
        } else if seen.insert(low) {
            kept.push(trimmed.to_string());
        }
    }
    (kept, filtered)
}

pub struct BuiltRehydrateOp {
    pub op: Option<Value>,
    pub filled_fields: Vec<String>,
    pub missing_remote_fields: Vec<String>,
    pub skipped_not_in_whitelist: Vec<String>,
    pub filtered_meta_tags: Vec<String>,
    pub cover_mode: &'static str, // "remote" | "local" | "none"
}

/// D4/D6：从外部源（Bangumi）构建“只填空值、绝不覆盖用户手填值”的元数据回填更新操作与跳过原因（兼容旧签名）
pub fn build_rehydrate_op_from_detail(
    item: &CuratorItem,
    detail: &crate::cloud::RemoteSubjectDetail,
    fields_whitelist: &[String],
    existing_synopsis_empty: bool,
) -> (Option<Value>, Vec<String>, Vec<String>) {
    let built = build_rehydrate_op_from_detail_full(
        item,
        detail,
        fields_whitelist,
        existing_synopsis_empty,
        None,
        true,
    );
    (built.op, built.filled_fields, built.missing_remote_fields)
}

/// D6(7)：兼容旧签名（传入外部已决议的封面字符串，默认开启元数据标签过滤）
pub fn build_rehydrate_op_from_detail_with_cover(
    item: &CuratorItem,
    detail: &crate::cloud::RemoteSubjectDetail,
    fields_whitelist: &[String],
    existing_synopsis_empty: bool,
    local_cover_result: Option<std::result::Result<String, String>>,
) -> (Option<Value>, Vec<String>, Vec<String>) {
    let cover_target = local_cover_result.map(|res| {
        res.map(|url| {
            let is_local = url.starts_with("animeow-cover://");
            crate::cloud::ResolvedCoverTarget {
                url,
                is_local,
                reason: if is_local {
                    "落盘本地封面".into()
                } else {
                    "远程封面探测可用".into()
                },
            }
        })
    });
    let built = build_rehydrate_op_from_detail_full(
        item,
        detail,
        fields_whitelist,
        existing_synopsis_empty,
        cover_target,
        true,
    );
    (built.op, built.filled_fields, built.missing_remote_fields)
}

/// 完整版元数据回填构造器：
/// - 严格执行 `fields_whitelist` 硬约束，外部源提供了但不在白名单中的字段显式记入 `skipped_not_in_whitelist`；
/// - 封面按 `resolved_cover`（`remote` 优先 / 失败回落本地）写入，探测与下载均失败时绝不写入坏链接；
/// - `tags` 按 `filter_metadata_tags` 默认剥离形态/地区/改编/制作组类元数据标签；
/// - `studio` 经 `normalize_studio_name` 归一化后再写入。
pub fn build_rehydrate_op_from_detail_full(
    item: &CuratorItem,
    detail: &crate::cloud::RemoteSubjectDetail,
    fields_whitelist: &[String],
    existing_synopsis_empty: bool,
    resolved_cover: Option<std::result::Result<crate::cloud::ResolvedCoverTarget, String>>,
    filter_metadata_tags: bool,
) -> BuiltRehydrateOp {
    let want_all = fields_whitelist.is_empty();
    let wants = |f: &str| -> bool {
        want_all
            || fields_whitelist.iter().any(|w| {
                let lw = w.trim().to_ascii_lowercase();
                match f {
                    "cover" => matches!(lw.as_str(), "cover" | "cover_url" | "coverurl"),
                    "release_date" => matches!(lw.as_str(), "release_date" | "releasedate" | "air_date"),
                    "tags" => lw == "tags",
                    "summary" => matches!(lw.as_str(), "summary" | "synopsis"),
                    "total_episodes" => matches!(lw.as_str(), "total_episodes" | "progress_total" | "episodes"),
                    "workType" => matches!(lw.as_str(), "worktype" | "media_format" | "mediaformat" | "work_type"),
                    "studio" => matches!(lw.as_str(), "studio" | "studio_or_circle"),
                    "original_title" => matches!(lw.as_str(), "original_title" | "originaltitle"),
                    "characters" => matches!(lw.as_str(), "characters" | "character"),
                    _ => lw == f,
                }
            })
    };

    let mut op = serde_json::Map::new();
    let mut filled_fields = Vec::<String>::new();
    let mut missing_remote_fields = Vec::<String>::new();
    let mut skipped_not_in_whitelist = Vec::<String>::new();
    let mut filtered_meta_tags = Vec::<String>::new();
    let mut cover_mode: &'static str = "none";

    // 1. cover
    if wants("cover") {
        if item.cover_url.trim().is_empty() {
            match resolved_cover {
                Some(Ok(target)) => {
                    cover_mode = if target.is_local { "local" } else { "remote" };
                    op.insert("cover_url".into(), json!(target.url));
                    op.insert("_coverIsLocal".into(), json!(target.is_local));
                    if !target.reason.trim().is_empty() {
                        op.insert("_coverStrategyReason".into(), json!(target.reason));
                    }
                    filled_fields.push("cover".into());
                }
                Some(Err(err_reason)) => {
                    missing_remote_fields.push(format!("cover(远端封面探测或下载失败：{err_reason}，已跳过以免写入坏链接)"));
                }
                None => {
                    if let Some(ref c) = detail.cover_url {
                        cover_mode = if c.starts_with("animeow-cover://") { "local" } else { "remote" };
                        op.insert("cover_url".into(), json!(c));
                        filled_fields.push("cover".into());
                    } else {
                        missing_remote_fields.push("cover(外部源无封面)".into());
                    }
                }
            }
        }
    } else if detail.cover_url.is_some() {
        skipped_not_in_whitelist.push("cover(跳过：不在白名单)".into());
    }

    // 2. release_date
    if wants("release_date") {
        if item.release_date.trim().is_empty() {
            if let Some(ref rd) = detail.release_date {
                if validate_iso_release_date(rd).is_ok() {
                    op.insert("release_date".into(), json!(rd));
                    filled_fields.push("release_date".into());
                } else {
                    missing_remote_fields.push(format!("release_date(外部源格式非常规:{rd})"));
                }
            } else {
                missing_remote_fields.push("release_date(外部源缺少开播/发售日)".into());
            }
        }
    } else if detail.release_date.is_some() {
        skipped_not_in_whitelist.push("release_date(跳过：不在白名单)".into());
    }

    // 3. tags
    if wants("tags") {
        if item.tags.is_empty() {
            if !detail.tags.is_empty() {
                let final_tags = if filter_metadata_tags {
                    let (kept, dropped) = filter_metadata_tags_for_rehydrate(
                        &detail.tags,
                        &item.title,
                        detail.studio.as_deref(),
                    );
                    filtered_meta_tags = dropped;
                    kept
                } else {
                    detail.tags.clone()
                };
                if !final_tags.is_empty() {
                    op.insert("tags".into(), json!(final_tags));
                    filled_fields.push("tags".into());
                } else {
                    missing_remote_fields.push("tags(外部源标签均为形态/地区/制作组元数据标签，已按规则过滤)".into());
                }
            } else {
                missing_remote_fields.push("tags(外部源无标签)".into());
            }
        }
    } else if !detail.tags.is_empty() {
        skipped_not_in_whitelist.push("tags(跳过：不在白名单)".into());
    }

    // 4. summary
    if wants("summary") {
        if matches!(item.kind.as_str(), "anime" | "book") && existing_synopsis_empty {
            if let Some(ref syn) = detail.summary {
                op.insert("synopsis".into(), json!(syn));
                filled_fields.push("summary".into());
            } else {
                missing_remote_fields.push("summary(外部源无简介)".into());
            }
        }
    } else if detail.summary.is_some() {
        skipped_not_in_whitelist.push("summary(跳过：不在白名单)".into());
    }

    // 5. total_episodes
    if wants("total_episodes") {
        if matches!(item.kind.as_str(), "anime" | "book") && item.progress_total == 0 {
            if let Some(eps) = detail.total_episodes.filter(|&v| v > 0) {
                op.insert("progress_total".into(), json!(eps));
                filled_fields.push("total_episodes".into());
            } else {
                missing_remote_fields.push("total_episodes(外部源无总集/卷数)".into());
            }
        }
    } else if detail.total_episodes.is_some_and(|v| v > 0) {
        skipped_not_in_whitelist.push("total_episodes(跳过：不在白名单)".into());
    }

    // 6. workType / mediaFormat
    if wants("workType") {
        if matches!(item.kind.as_str(), "anime" | "book")
            && item.media_format.as_deref().map(|s| s.trim().is_empty()).unwrap_or(true)
        {
            if let Some(ref mf) = detail.media_format {
                op.insert("media_format".into(), json!(mf));
                filled_fields.push("workType".into());
            } else {
                missing_remote_fields.push("workType(外部源无形态字段)".into());
            }
        }
    } else if detail.media_format.is_some() {
        skipped_not_in_whitelist.push("workType(跳过：不在白名单)".into());
    }

    // 7. studio
    if wants("studio") {
        if item.studio_or_circle.trim().is_empty() {
            if let Some(ref st) = detail.studio {
                let normalized_st = normalize_studio_name(st);
                if !normalized_st.is_empty() {
                    op.insert("studio_or_circle".into(), json!(normalized_st));
                    filled_fields.push("studio".into());
                } else {
                    missing_remote_fields.push("studio(外部源无制作/社团)".into());
                }
            } else {
                missing_remote_fields.push("studio(外部源无制作/社团)".into());
            }
        }
    } else if detail.studio.is_some() {
        skipped_not_in_whitelist.push("studio(跳过：不在白名单)".into());
    }

    // 8. original_title
    if wants("original_title") {
        if item.original_title.trim().is_empty() {
            if let Some(ref ot) = detail.original_title {
                op.insert("original_title".into(), json!(ot));
                filled_fields.push("original_title".into());
            }
        }
    } else if detail.original_title.is_some() {
        skipped_not_in_whitelist.push("original_title(跳过：不在白名单)".into());
    }

    let op_opt = if filled_fields.is_empty() {
        None
    } else {
        op.insert("action".into(), json!("update"));
        op.insert("kind".into(), json!(item.kind));
        op.insert("work_id".into(), json!(item.id));
        op.insert(
            "_rehydrateSource".into(),
            json!(format!("{}:{}", detail.external_source, detail.external_id)),
        );
        Some(Value::Object(op))
    };

    BuiltRehydrateOp {
        op: op_opt,
        filled_fields,
        missing_remote_fields,
        skipped_not_in_whitelist,
        filtered_meta_tags,
        cover_mode,
    }
}

pub struct RehydrateProposalOutcome {
    pub proposal: Option<AgentProposal>,
    pub character_proposal: Option<AgentProposal>,
    pub filled_count: usize,
    pub remote_cover_count: usize,
    pub local_fallback_cover_count: usize,
    pub skipped_cover_count: usize,
    pub skipped: Vec<Value>,
    pub skipped_not_in_whitelist: Vec<Value>,
}

/// 检索入库自动富化：当 `create` 操作携带外部 ID 时，按 `coverStoragePolicy` 补齐缺失封面（默认远程探测可用直接引用，失败回落本地）、
/// 原名、开播日、归一制作方、形态、简介、总集数与经净化的题材标签，避免新建条目变成残缺骨架记录。
pub fn enrich_create_op_from_detail(
    op: &mut Value,
    detail: &crate::cloud::RemoteSubjectDetail,
    resolved_cover_uri: Option<&str>,
) {
    enrich_create_op_from_detail_with_options(op, detail, resolved_cover_uri, true);
}

pub fn enrich_create_op_from_detail_with_options(
    op: &mut Value,
    detail: &crate::cloud::RemoteSubjectDetail,
    resolved_cover_uri: Option<&str>,
    filter_metadata_tags: bool,
) {
    let Some(map) = op.as_object_mut() else {
        return;
    };
    let is_blank_key = |m: &serde_json::Map<String, Value>, k: &str| -> bool {
        m.get(k)
            .and_then(Value::as_str)
            .map(|s| s.trim().is_empty())
            .unwrap_or(true)
    };
    if is_blank_key(map, "cover_url") {
        if let Some(cov_uri) = resolved_cover_uri {
            map.insert("cover_url".into(), json!(cov_uri));
        }
    }
    if is_blank_key(map, "original_title") {
        if let Some(ref ot) = detail.original_title {
            map.insert("original_title".into(), json!(ot));
        }
    }
    if is_blank_key(map, "release_date") {
        if let Some(ref rd) = detail.release_date {
            if validate_iso_release_date(rd).is_ok() {
                map.insert("release_date".into(), json!(rd));
            }
        }
    }
    if is_blank_key(map, "studio_or_circle") {
        if let Some(ref st) = detail.studio {
            let norm = normalize_studio_name(st);
            if !norm.is_empty() {
                map.insert("studio_or_circle".into(), json!(norm));
            }
        }
    }
    if is_blank_key(map, "synopsis") {
        if let Some(ref syn) = detail.summary {
            map.insert("synopsis".into(), json!(syn));
        }
    }
    let has_explicit_format = !is_blank_key(map, "media_format")
        || !is_blank_key(map, "mediaFormat")
        || !is_blank_key(map, "workType")
        || !is_blank_key(map, "work_type")
        || map.contains_key("movieFormat")
        || map.contains_key("movie_format");
    if !has_explicit_format {
        if let Some(ref mf) = detail.media_format {
            map.insert("media_format".into(), json!(mf));
        }
    }
    let has_explicit_total = map.get("total_episodes").and_then(Value::as_i64).is_some_and(|n| n > 0)
        || map.get("progress_total").and_then(Value::as_i64).is_some_and(|n| n > 0);
    if !has_explicit_total {
        if let Some(ep) = detail.total_episodes.filter(|&n| n > 0) {
            map.insert("total_episodes".into(), json!(ep));
        }
    }
    let has_explicit_tags = map
        .get("tags")
        .and_then(Value::as_array)
        .is_some_and(|arr| !arr.is_empty());
    if !has_explicit_tags && !detail.tags.is_empty() {
        let title_str = map
            .get("title")
            .and_then(Value::as_str)
            .or(detail.title.as_deref())
            .unwrap_or("");
        let clean_tags = if filter_metadata_tags {
            filter_metadata_tags_for_rehydrate(&detail.tags, title_str, detail.studio.as_deref()).0
        } else {
            detail.tags.clone()
        };
        if !clean_tags.is_empty() {
            map.insert("tags".into(), json!(clean_tags));
        }
    }
    if !map.contains_key("public_score") {
        if let Some(sc) = detail.public_score {
            map.insert("public_score".into(), json!(sc));
        }
    }
    if !map.contains_key("field_source") {
        map.insert("field_source".into(), json!("external"));
    }
}

pub async fn enrich_create_args_from_bangumi(
    studio_data_dir: &std::path::Path,
    args: &Value,
) -> Value {
    enrich_create_args_from_bangumi_with_policy(studio_data_dir, args, "remote", true).await
}

pub async fn enrich_create_args_from_bangumi_with_policy(
    studio_data_dir: &std::path::Path,
    args: &Value,
    cover_storage_policy: &str,
    filter_metadata_tags: bool,
) -> Value {
    enrich_create_args_from_bangumi_with_policy_and_cache(
        studio_data_dir,
        None,
        args,
        cover_storage_policy,
        filter_metadata_tags,
    )
    .await
}

const ENRICH_BATCH_CONCURRENCY: usize = 6;
const ENRICH_SINGLE_TIMEOUT_SECS: u64 = 10;
const ENRICH_BATCH_SOFT_BUDGET_SECS: u64 = 45;

fn compute_enrich_soft_budget_secs(remote_create_count: usize) -> u64 {
    (remote_create_count as u64)
        .saturating_mul(2)
        .clamp(ENRICH_BATCH_SOFT_BUDGET_SECS, 180)
}

#[derive(Debug, Clone, Default, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EnrichCreateBatchReport {
    pub requested_count: usize,
    pub enriched_count: usize,
    pub cache_fallback_count: usize,
    pub failed_or_timed_out_count: usize,
    pub budget_truncated: bool,
    pub incomplete_external_ids: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EnrichSingleStatus {
    NotApplicable,
    Enriched,
    CacheFallback,
    Failed,
}

fn apply_cached_hit_fallback(
    op: &mut Value,
    hit: &crate::studio_features::RemoteCatalogHit,
    cover_storage_policy: &str,
) {
    let cover_opt = if cover_storage_policy.trim().eq_ignore_ascii_case("local") {
        None
    } else {
        let cov = hit.cover_url.trim();
        (!cov.is_empty() && (cov.starts_with("https://") || cov.starts_with("http://")))
            .then(|| cov.to_string())
    };
    let detail = crate::cloud::RemoteSubjectDetail {
        external_source: hit.external_source.clone(),
        external_id: hit.external_id.clone(),
        title: (!hit.title.trim().is_empty()).then(|| hit.title.clone()),
        title_cn: None,
        original_title: (!hit.original_title.trim().is_empty()).then(|| hit.original_title.clone()),
        cover_url: cover_opt.clone(),
        cover_thumb_url: None,
        release_date: (!hit.release_date.trim().is_empty()).then(|| hit.release_date.clone()),
        total_episodes: (hit.total_episodes > 0).then_some(hit.total_episodes),
        summary: (!hit.synopsis.trim().is_empty()).then(|| hit.synopsis.clone()),
        studio: (!hit.studio_or_circle.trim().is_empty()).then(|| hit.studio_or_circle.clone()),
        media_format: None,
        tags: vec![],
        public_score: hit.public_score,
    };
    enrich_create_op_from_detail_with_options(op, &detail, cover_opt.as_deref(), true);
}

fn fallback_create_op_from_cache(op: Value, cover_storage_policy: &str) -> (Value, bool) {
    let src = op.get("external_source").and_then(Value::as_str).unwrap_or("");
    let eid = op
        .get("external_id")
        .and_then(Value::as_str)
        .map(str::trim)
        .unwrap_or("");
    if src == "bangumi" && !eid.is_empty() {
        if let Some(hit) = crate::agent::tools_read::lookup_cached_bangumi_hit(eid) {
            let mut cloned = op;
            apply_cached_hit_fallback(&mut cloned, &hit, cover_storage_policy);
            return (cloned, true);
        }
    }
    (op, false)
}

async fn enrich_single_create_op(
    studio_data_dir: &std::path::Path,
    local_db: Option<&std::sync::Mutex<Connection>>,
    mut op: Value,
    cover_storage_policy: &str,
    filter_metadata_tags: bool,
) -> (Value, EnrichSingleStatus) {
    if op.get("action").and_then(Value::as_str) != Some("create") {
        return (op, EnrichSingleStatus::NotApplicable);
    }
    let src = op.get("external_source").and_then(Value::as_str).unwrap_or("").to_string();
    let kind = op.get("kind").and_then(Value::as_str).unwrap_or("anime").to_string();
    let eid = op.get("external_id").and_then(Value::as_str).map(str::trim).unwrap_or("").to_string();
    if eid.is_empty() {
        return (op, EnrichSingleStatus::NotApplicable);
    }
    let needs_cover = op
        .get("cover_url")
        .and_then(Value::as_str)
        .map(|s| s.trim().is_empty())
        .unwrap_or(true);

    if src == "bangumi" && eid.chars().all(|c| c.is_ascii_digit()) {
        match crate::cloud::fetch_bangumi_subject_detail_via_server_first(studio_data_dir, &eid).await {
            Ok(detail) => {
                let resolved_cover = if needs_cover {
                    if let Some(ref cov_url) = detail.cover_url {
                        crate::cloud::resolve_remote_cover_by_policy(
                            studio_data_dir,
                            local_db,
                            cov_url,
                            &format!("bgm_{eid}"),
                            cover_storage_policy,
                        )
                        .await
                        .ok()
                        .map(|t| t.url)
                    } else {
                        None
                    }
                } else {
                    None
                };
                enrich_create_op_from_detail_with_options(
                    &mut op,
                    &detail,
                    resolved_cover.as_deref(),
                    filter_metadata_tags,
                );
                return (op, EnrichSingleStatus::Enriched);
            }
            Err(_) => {
                if let Some(hit) = crate::agent::tools_read::lookup_cached_bangumi_hit(&eid) {
                    apply_cached_hit_fallback(&mut op, &hit, cover_storage_policy);
                    return (op, EnrichSingleStatus::CacheFallback);
                }
                return (op, EnrichSingleStatus::Failed);
            }
        }
    } else if src == "vndb" || kind == "game" {
        let query = op
            .get("title")
            .and_then(Value::as_str)
            .filter(|s| !s.trim().is_empty())
            .unwrap_or(&eid)
            .to_string();
        if let Ok(hits) = crate::cloud::search_vndb_and_cloud_games(studio_data_dir, &query).await {
            let matched = hits
                .into_iter()
                .find(|h| h.external_id.eq_ignore_ascii_case(&eid));
            if let Some(hit) = matched {
                let resolved_cover = if needs_cover && !hit.cover_url.trim().is_empty() {
                    crate::cloud::resolve_remote_cover_by_policy(
                        studio_data_dir,
                        local_db,
                        &hit.cover_url,
                        &format!("vndb_{eid}"),
                        cover_storage_policy,
                    )
                    .await
                    .ok()
                    .map(|t| t.url)
                } else {
                    None
                };
                let detail = crate::cloud::RemoteSubjectDetail {
                    external_source: hit.external_source,
                    external_id: hit.external_id,
                    title: (!hit.title.trim().is_empty()).then_some(hit.title),
                    title_cn: None,
                    original_title: (!hit.original_title.trim().is_empty()).then_some(hit.original_title),
                    cover_url: (!hit.cover_url.trim().is_empty()).then_some(hit.cover_url),
                    cover_thumb_url: None,
                    release_date: (!hit.release_date.trim().is_empty()).then_some(hit.release_date),
                    total_episodes: None,
                    summary: (!hit.synopsis.trim().is_empty()).then_some(hit.synopsis),
                    studio: (!hit.studio_or_circle.trim().is_empty()).then_some(hit.studio_or_circle),
                    media_format: None,
                    tags: vec![],
                    public_score: hit.public_score,
                };
                enrich_create_op_from_detail_with_options(
                    &mut op,
                    &detail,
                    resolved_cover.as_deref(),
                    filter_metadata_tags,
                );
                return (op, EnrichSingleStatus::Enriched);
            }
        }
        return (op, EnrichSingleStatus::Failed);
    } else if src == "dlsite" || kind == "audio" {
        if let Ok(hits) = crate::cloud::lookup_dlsite_audio_catalog(studio_data_dir, &eid).await {
            let matched = hits
                .into_iter()
                .find(|h| h.external_id.eq_ignore_ascii_case(&eid));
            if let Some(hit) = matched {
                let resolved_cover = if needs_cover && !hit.cover_url.trim().is_empty() {
                    crate::cloud::resolve_remote_cover_by_policy(
                        studio_data_dir,
                        local_db,
                        &hit.cover_url,
                        &format!("dlsite_{eid}"),
                        cover_storage_policy,
                    )
                    .await
                    .ok()
                    .map(|t| t.url)
                } else {
                    None
                };
                let detail = crate::cloud::RemoteSubjectDetail {
                    external_source: hit.external_source,
                    external_id: hit.external_id,
                    title: (!hit.title.trim().is_empty()).then_some(hit.title),
                    title_cn: None,
                    original_title: (!hit.original_title.trim().is_empty()).then_some(hit.original_title),
                    cover_url: (!hit.cover_url.trim().is_empty()).then_some(hit.cover_url),
                    cover_thumb_url: None,
                    release_date: (!hit.release_date.trim().is_empty()).then_some(hit.release_date),
                    total_episodes: None,
                    summary: (!hit.synopsis.trim().is_empty()).then_some(hit.synopsis),
                    studio: (!hit.studio_or_circle.trim().is_empty()).then_some(hit.studio_or_circle),
                    media_format: None,
                    tags: vec![],
                    public_score: hit.public_score,
                };
                enrich_create_op_from_detail_with_options(
                    &mut op,
                    &detail,
                    resolved_cover.as_deref(),
                    filter_metadata_tags,
                );
                return (op, EnrichSingleStatus::Enriched);
            }
        }
        return (op, EnrichSingleStatus::Failed);
    }
    (op, EnrichSingleStatus::NotApplicable)
}

fn is_remote_enrichable_create(op: &Value) -> bool {
    if op.get("action").and_then(Value::as_str) != Some("create") {
        return false;
    }
    let src = op.get("external_source").and_then(Value::as_str).unwrap_or("");
    let eid = op.get("external_id").and_then(Value::as_str).map(str::trim).unwrap_or("");
    let kind = op.get("kind").and_then(Value::as_str).unwrap_or("anime");
    (src == "bangumi" && !eid.is_empty() && eid.chars().all(|c| c.is_ascii_digit()))
        || ((src == "vndb" || kind == "game") && !eid.is_empty())
        || ((src == "dlsite" || kind == "audio") && !eid.is_empty())
}

pub async fn enrich_create_args_from_bangumi_with_policy_and_cache(
    studio_data_dir: &std::path::Path,
    local_db: Option<std::sync::Arc<std::sync::Mutex<Connection>>>,
    args: &Value,
    cover_storage_policy: &str,
    filter_metadata_tags: bool,
) -> Value {
    enrich_create_args_with_report(
        studio_data_dir,
        local_db,
        args,
        cover_storage_policy,
        filter_metadata_tags,
    )
    .await
    .0
}

pub async fn enrich_create_args_with_report(
    studio_data_dir: &std::path::Path,
    local_db: Option<std::sync::Arc<std::sync::Mutex<Connection>>>,
    args: &Value,
    cover_storage_policy: &str,
    filter_metadata_tags: bool,
) -> (Value, EnrichCreateBatchReport) {
    let mut report = EnrichCreateBatchReport::default();
    let Some(ops_arr) = args.get("operations").and_then(Value::as_array) else {
        return (args.clone(), report);
    };
    let remote_indices: Vec<usize> = ops_arr
        .iter()
        .enumerate()
        .filter_map(|(idx, op)| is_remote_enrichable_create(op).then_some(idx))
        .collect();
    if remote_indices.is_empty() {
        return (args.clone(), report);
    }

    report.requested_count = remote_indices.len();
    let soft_budget_secs = compute_enrich_soft_budget_secs(remote_indices.len());
    let total_ops = ops_arr.len();
    let mut pending = remote_indices.iter().copied().map(|idx| (idx, ops_arr[idx].clone()));
    let mut in_flight = tokio::task::JoinSet::new();
    let batch_deadline =
        tokio::time::Instant::now() + std::time::Duration::from_secs(soft_budget_secs);
    let dir = studio_data_dir.to_path_buf();
    let policy_owned = cover_storage_policy.to_string();

    let spawn_one = |set: &mut tokio::task::JoinSet<(usize, Value, EnrichSingleStatus)>,
                     idx: usize,
                     op: Value,
                     dir: std::path::PathBuf,
                     db: Option<std::sync::Arc<std::sync::Mutex<Connection>>>,
                     policy: String| {
        set.spawn(async move {
            let (fallback, hit_cache) = fallback_create_op_from_cache(op.clone(), &policy);
            let (enriched, status) = match tokio::time::timeout(
                std::time::Duration::from_secs(ENRICH_SINGLE_TIMEOUT_SECS),
                enrich_single_create_op(&dir, db.as_deref(), op, &policy, filter_metadata_tags),
            )
            .await
            {
                Ok(v) => v,
                Err(_) => {
                    eprintln!("[animeow-agent] 批量新建第 {} 项资料补全超时，已使用搜索缓存兜底", idx + 1);
                    let st = if hit_cache {
                        EnrichSingleStatus::CacheFallback
                    } else {
                        EnrichSingleStatus::Failed
                    };
                    (fallback, st)
                }
            };
            (idx, enriched, status)
        });
    };

    for (idx, op) in pending.by_ref().take(ENRICH_BATCH_CONCURRENCY) {
        spawn_one(
            &mut in_flight,
            idx,
            op,
            dir.clone(),
            local_db.clone(),
            policy_owned.clone(),
        );
    }

    let mut collected: Vec<Option<(Value, EnrichSingleStatus)>> = vec![None; total_ops];
    while !in_flight.is_empty() {
        tokio::select! {
            biased;
            _ = tokio::time::sleep_until(batch_deadline) => {
                eprintln!("[animeow-agent] 批量新建资料补全达到 {soft_budget_secs}s 软预算，剩余项改用缓存兜底");
                report.budget_truncated = true;
                in_flight.abort_all();
                break;
            }
            joined = in_flight.join_next() => match joined {
                Some(Ok((idx, enriched, status))) => {
                    if idx < collected.len() {
                        collected[idx] = Some((enriched, status));
                    }
                    if tokio::time::Instant::now() < batch_deadline {
                        if let Some((idx, op)) = pending.next() {
                            spawn_one(
                                &mut in_flight,
                                idx,
                                op,
                                dir.clone(),
                                local_db.clone(),
                                policy_owned.clone(),
                            );
                        }
                    }
                }
                Some(Err(err)) => {
                    eprintln!("[animeow-agent] 批量新建补全任务异常中止: {err}");
                }
                None => break,
            }
        }
    }

    let remote_set: HashSet<usize> = remote_indices.into_iter().collect();
    let mut cloned = args.clone();
    if let Some(ops) = cloned.get_mut("operations").and_then(Value::as_array_mut) {
        for (idx, slot) in ops.iter_mut().enumerate() {
            if !remote_set.contains(&idx) {
                continue;
            }
            let (next_val, status) = if let Some((enriched, st)) = collected.get_mut(idx).and_then(Option::take) {
                (enriched, st)
            } else {
                let (fallback, hit_cache) = fallback_create_op_from_cache(slot.clone(), &policy_owned);
                let st = if hit_cache {
                    EnrichSingleStatus::CacheFallback
                } else {
                    EnrichSingleStatus::Failed
                };
                (fallback, st)
            };
            let eid = next_val
                .get("external_id")
                .and_then(Value::as_str)
                .map(str::trim)
                .unwrap_or("")
                .to_string();
            match status {
                EnrichSingleStatus::Enriched => {
                    report.enriched_count += 1;
                }
                EnrichSingleStatus::CacheFallback => {
                    report.cache_fallback_count += 1;
                    report.failed_or_timed_out_count += 1;
                    if !eid.is_empty() && report.incomplete_external_ids.len() < 50 {
                        report.incomplete_external_ids.push(eid);
                    }
                }
                EnrichSingleStatus::Failed => {
                    report.failed_or_timed_out_count += 1;
                    if !eid.is_empty() && report.incomplete_external_ids.len() < 50 {
                        report.incomplete_external_ids.push(eid);
                    }
                }
                EnrichSingleStatus::NotApplicable => {}
            }
            *slot = next_val;
        }
    }
    (cloned, report)
}

/// D4：批量/单条从外部数据源回填缺失元数据（dry-run 预览 + 待确认提案 + 可整体撤销，最多 500 条）
pub async fn create_rehydrate_metadata_proposal(
    sync_db: &std::sync::Mutex<Connection>,
    local_db: &std::sync::Mutex<Connection>,
    studio_data_dir: &std::path::Path,
    session_id: &str,
    args: &Value,
) -> Result<RehydrateProposalOutcome> {
    let fields: Vec<String> = args
        .get("fields")
        .and_then(Value::as_array)
        .map(|arr| {
            arr.iter()
                .filter_map(|v| v.as_str().map(str::trim))
                .filter(|s| !s.is_empty())
                .map(str::to_string)
                .collect()
        })
        .unwrap_or_else(|| {
            vec![
                "cover".into(),
                "release_date".into(),
                "tags".into(),
                "summary".into(),
                "total_episodes".into(),
                "workType".into(),
                "studio".into(),
            ]
        });

    let want_characters = fields.iter().any(|f| {
        let l = f.trim().to_ascii_lowercase();
        l == "characters" || l == "character"
    });
    let kind_filter = args.get("kind").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let targets: Vec<(CuratorItem, bool, usize)> = {
        let sync = sync_db.lock().map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let all_items = query_curator_items(&sync, &local)?;
        let selected_items: Vec<CuratorItem> = if let Some(rid) = args.get("result_id").and_then(Value::as_str) {
            let captured = load_library_result(&local, rid, Some(session_id))?;
            let live_map: std::collections::HashMap<_, _> = all_items.iter().map(|it| ((it.kind.as_str(), it.id), it)).collect();
            captured
                .iter()
                .filter_map(|c| live_map.get(&(c.kind.as_str(), c.id)).copied().cloned())
                .collect()
        } else if let Some(arr) = args.get("work_ids").and_then(Value::as_array) {
            let mut list = Vec::new();
            for v in arr {
                if let Some(wid) = v.as_i64() {
                    let it = resolve_work_by_kind_or_unique(&all_items, kind_filter, wid)?;
                    list.push(it.clone());
                }
            }
            list
        } else if let Some(wid) = args.get("work_id").and_then(Value::as_i64) {
            vec![resolve_work_by_kind_or_unique(&all_items, kind_filter, wid)?.clone()]
        } else {
            return Err(StudioError::InvalidInput("mode=\"rehydrate\" 需要提供 work_id、work_ids 或 result_id。".into()));
        };
        if selected_items.len() > 500 {
            return Err(StudioError::InvalidInput("单次回填最多支持 500 部作品，请分批执行。".into()));
        }
        let mut out = Vec::with_capacity(selected_items.len());
        for it in selected_items {
            let syn_empty = if matches!(it.kind.as_str(), "anime" | "book") {
                sync.query_row(
                    "SELECT COALESCE(TRIM(synopsis), '') = '' FROM animes WHERE id = ?1",
                    [it.id],
                    |r| r.get::<_, bool>(0),
                )
                .unwrap_or(true)
            } else {
                false
            };
            let existing_char_cnt: usize = if want_characters && matches!(it.kind.as_str(), "anime" | "book") {
                sync.query_row(
                    "SELECT COUNT(*) FROM anime_characters WHERE animeId = ?1",
                    [it.id],
                    |r| r.get::<_, i64>(0),
                )
                .unwrap_or(0)
                .max(0) as usize
            } else {
                0
            };
            out.push((it, syn_empty, existing_char_cnt));
        }
        out
    };

    if targets.is_empty() {
        return Err(StudioError::InvalidInput("未找到需要回填的目标作品。".into()));
    }

    let (cover_storage_policy, filter_metadata_tags) = {
        let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let pol = crate::agent::storage::get_policy_config(&local).unwrap_or_default();
        let cov_pol = args
            .get("cover_storage_policy")
            .or_else(|| args.get("coverStoragePolicy"))
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| matches!(*s, "remote" | "local" | "auto"))
            .map(str::to_string)
            .unwrap_or(pol.cover_storage_policy);
        let filter_tags = args
            .get("filter_metadata_tags")
            .or_else(|| args.get("filterMetadataTags"))
            .and_then(Value::as_bool)
            .unwrap_or(pol.filter_metadata_tags);
        (cov_pol, filter_tags)
    };

    let mut operations = Vec::<Value>::new();
    let mut character_ops = Vec::<Value>::new();
    let mut skipped = Vec::<Value>::new();
    let mut skipped_not_in_whitelist_all = Vec::<Value>::new();
    let mut remote_cover_count = 0usize;
    let mut local_fallback_cover_count = 0usize;
    let mut skipped_cover_count = 0usize;

    for (it, syn_empty, existing_char_cnt) in targets {
        let bgm_id = if it.external_source.as_deref() == Some("bangumi") {
            it.external_id.as_deref().map(str::trim).filter(|s| !s.is_empty())
        } else {
            None
        };
        let Some(sid) = bgm_id else {
            skipped.push(json!({
                "workId": it.id,
                "kind": it.kind,
                "title": it.title,
                "status": "skipped",
                "reason": "未绑定 Bangumi 外部 ID，无法从外部源回填（请先批量核实并绑定）",
            }));
            continue;
        };
        let detail = match crate::cloud::fetch_bangumi_subject_detail_via_server_first(studio_data_dir, sid).await {
            Ok(d) => d,
            Err(err) => {
                skipped.push(json!({
                    "workId": it.id,
                    "kind": it.kind,
                    "title": it.title,
                    "externalId": sid,
                    "status": "skipped",
                    "reason": format!("外部源抓取失败：{err}"),
                }));
                continue;
            }
        };
        let want_cover = fields.is_empty()
            || fields.iter().any(|f| {
                let l = f.trim().to_ascii_lowercase();
                l == "cover" || l == "cover_url" || l == "coverurl"
            });
        let resolved_cover_res = if want_cover && it.cover_url.trim().is_empty() {
            if let Some(ref remote_cov) = detail.cover_url {
                let res = crate::cloud::resolve_remote_cover_by_policy(
                    studio_data_dir,
                    Some(local_db),
                    remote_cov,
                    &format!("{}_{}", it.kind, it.id),
                    &cover_storage_policy,
                )
                .await;
                Some(res)
            } else {
                skipped_cover_count += 1;
                None
            }
        } else {
            None
        };
        let built = build_rehydrate_op_from_detail_full(
            &it,
            &detail,
            &fields,
            syn_empty,
            resolved_cover_res,
            filter_metadata_tags,
        );
        match built.cover_mode {
            "remote" => remote_cover_count += 1,
            "local" => local_fallback_cover_count += 1,
            _ => {
                if want_cover && it.cover_url.trim().is_empty() && detail.cover_url.is_some() {
                    skipped_cover_count += 1;
                }
            }
        }
        if !built.skipped_not_in_whitelist.is_empty() {
            skipped_not_in_whitelist_all.push(json!({
                "workId": it.id,
                "kind": it.kind,
                "title": it.title,
                "fields": built.skipped_not_in_whitelist,
            }));
        }
        let op_opt = built.op;
        let filled = built.filled_fields;
        let mut missing_remote = built.missing_remote_fields;
        // 若白名单包含 characters 且本地尚无关联角色，顺带拉取主要角色生成伴随角色建档提案（支持预览与一键撤销）
        let mut added_chars_for_work = 0usize;
        if want_characters && matches!(it.kind.as_str(), "anime" | "book") && existing_char_cnt == 0 {
            if let Ok(sid_num) = sid.parse::<i64>() {
                match crate::cloud::fetch_work_characters_via_server_first(studio_data_dir, sid_num).await {
                    Ok(chars) if !chars.is_empty() => {
                        for ch in chars.into_iter().take(10) {
                            if character_ops.len() >= 120 {
                                break;
                            }
                            let display_name = if ch.name.trim().is_empty() {
                                ch.name_cn.clone()
                            } else {
                                ch.name.clone()
                            };
                            if display_name.trim().is_empty() {
                                continue;
                            }
                            let mut cop = serde_json::Map::new();
                            cop.insert("action".into(), json!("upsert_character"));
                            cop.insert("name".into(), json!(display_name));
                            if !ch.name_cn.trim().is_empty() {
                                cop.insert("name_cn".into(), json!(ch.name_cn));
                            }
                            if !ch.image_url.trim().is_empty() {
                                cop.insert("image_url".into(), json!(ch.image_url));
                            }
                            if !ch.role_name.trim().is_empty() {
                                cop.insert("role_name".into(), json!(ch.role_name));
                            }
                            if !ch.voice_actor.trim().is_empty() {
                                cop.insert("voice_actor".into(), json!(ch.voice_actor));
                            }
                            if let Some(bid) = ch.bgm_id {
                                cop.insert("bgm_id".into(), json!(bid));
                            }
                            cop.insert("anime_id".into(), json!(it.id));
                            cop.insert("expected_title".into(), json!(it.title));
                            character_ops.push(Value::Object(cop));
                            added_chars_for_work += 1;
                        }
                    }
                    _ => {
                        missing_remote.push("characters(外部源无角色表)".into());
                    }
                }
            }
        }
        if let Some(op) = op_opt {
            operations.push(op);
            if !missing_remote.is_empty() {
                skipped.push(json!({
                    "workId": it.id,
                    "kind": it.kind,
                    "title": it.title,
                    "externalId": sid,
                    "status": "partial_missing_remote",
                    "filledFields": filled,
                    "reason": format!("其余字段外部源缺失：{}", missing_remote.join("、")),
                }));
            }
        } else if added_chars_for_work == 0 {
            let reason = if !missing_remote.is_empty() {
                format!("外部条目 bangumi:{sid} 缺少所需字段：{}", missing_remote.join("、"))
            } else {
                "本地目标字段均已完整（仅填空值不覆盖已有编辑），无需修改".into()
            };
            skipped.push(json!({
                "workId": it.id,
                "kind": it.kind,
                "title": it.title,
                "externalId": sid,
                "status": "skipped",
                "reason": reason,
            }));
        }
    }

    if operations.is_empty() && character_ops.is_empty() {
        return Ok(RehydrateProposalOutcome {
            proposal: None,
            character_proposal: None,
            filled_count: 0,
            remote_cover_count,
            local_fallback_cover_count,
            skipped_cover_count,
            skipped,
            skipped_not_in_whitelist: skipped_not_in_whitelist_all,
        });
    }

    let filled_count = operations.len();
    let sync = sync_db.lock().map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
    let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
    let work_proposal = if !operations.is_empty() {
        let title = args
            .get("title")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| format!("外部元数据补全方案（{filled_count} 部）"));
        let default_reason = if cover_storage_policy == "local" {
            "仅在线补全本地缺失的资料与封面（封面按离线设置保存至本机），绝不覆盖已有内容，支持一键撤销。"
        } else {
            "仅在线补全本地缺失的资料与封面（封面优先使用在线图片链接以控制备份体积，不可用时再保存本机），绝不覆盖已有内容，支持一键撤销。"
        };
        let reason = args
            .get("reason")
            .and_then(Value::as_str)
            .unwrap_or(default_reason);
        let proposal_args = json!({
            "title": title,
            "reason": reason,
            "operations": operations,
        });
        let (proposal, _) = create_work_mutations_proposal(&sync, &local, session_id, &proposal_args)?;
        Some(proposal)
    } else {
        None
    };
    let character_proposal = if !character_ops.is_empty() {
        let c_args = json!({
            "title": format!("外部角色表补全方案（{} 位角色）", character_ops.len()),
            "reason": "为缺失角色表的骨架作品补全 Bangumi 主要出场角色与关联，支持一键撤销。",
            "operations": character_ops,
        });
        create_character_mutations_proposal(&sync, &local, session_id, &c_args).ok()
    } else {
        None
    };
    Ok(RehydrateProposalOutcome {
        proposal: work_proposal,
        character_proposal,
        filled_count,
        remote_cover_count,
        local_fallback_cover_count,
        skipped_cover_count,
        skipped,
        skipped_not_in_whitelist: skipped_not_in_whitelist_all,
    })
}

pub struct MigrateCoversOutcome {
    pub proposal: Option<AgentProposal>,
    pub migrated_count: usize,
    pub kept_local: Vec<Value>,
    pub excluded_user_custom_count: usize,
    pub baseline_stats: crate::agent::types::CoverBaselineStats,
}

/// 本地封面转远程引用瘦身：
/// 仅对 `cover.source == "external_native"`（程序自动落盘封面）生效，所有 `user_custom` 用户手传封面强制排除；
/// 先做真实远程可用性探测，仅探测通过的才生成可撤销提案改写为标准远程 URL（仅更新封面，不动任何其他字段）；
/// 外部源无图或探测失败的保留本地并列入 `kept_local` 与原因。
pub async fn create_migrate_covers_to_remote_proposal(
    sync_db: &std::sync::Mutex<Connection>,
    local_db: &std::sync::Mutex<Connection>,
    studio_data_dir: &std::path::Path,
    session_id: &str,
    args: &Value,
) -> Result<MigrateCoversOutcome> {
    let kind_filter = args.get("kind").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty());
    let (candidates, excluded_user_custom_count, baseline_stats) = {
        let sync = sync_db.lock().map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let baseline = crate::agent::tools_read::compute_cover_baseline_stats(&sync, &local, studio_data_dir)?;
        let all_items = query_curator_items(&sync, &local)?;
        let scope_items: Vec<CuratorItem> = if let Some(rid) = args.get("result_id").and_then(Value::as_str) {
            let captured = load_library_result(&local, rid, Some(session_id))?;
            let live_map: std::collections::HashMap<_, _> = all_items.iter().map(|it| ((it.kind.as_str(), it.id), it)).collect();
            captured
                .iter()
                .filter_map(|c| live_map.get(&(c.kind.as_str(), c.id)).copied().cloned())
                .collect()
        } else if let Some(arr) = args.get("work_ids").and_then(Value::as_array) {
            let mut list = Vec::new();
            for v in arr {
                if let Some(wid) = v.as_i64() {
                    let it = resolve_work_by_kind_or_unique(&all_items, kind_filter, wid)?;
                    list.push(it.clone());
                }
            }
            list
        } else if let Some(wid) = args.get("work_id").and_then(Value::as_i64) {
            vec![resolve_work_by_kind_or_unique(&all_items, kind_filter, wid)?.clone()]
        } else {
            all_items
        };

        let mut auto_native = Vec::<CuratorItem>::new();
        let mut user_custom_cnt = 0usize;
        for it in scope_items {
            if let Some(kf) = kind_filter {
                if it.kind != kf {
                    continue;
                }
            }
            let fsrc = crate::agent::storage::load_work_field_sources(&local, &it.kind, it.id)
                .ok()
                .and_then(|m| m.get("cover").map(|(s, _)| s.clone()));
            let cov = crate::agent::tools_read::inspect_cover_metadata_with_source(
                &it.cover_url,
                fsrc.as_deref(),
                Some(studio_data_dir),
                Some(&local),
            );
            match cov.cover_source {
                "external_native" => auto_native.push(it),
                "user_custom" => user_custom_cnt += 1,
                _ => {}
            }
        }
        (auto_native, user_custom_cnt, baseline)
    };

    if candidates.len() > 500 {
        return Err(StudioError::InvalidInput("单次封面迁移最多处理 500 部作品，请分批执行。".into()));
    }

    let mut operations = Vec::<Value>::new();
    let mut kept_local = Vec::<Value>::new();

    for it in candidates {
        let bgm_id = if it.external_source.as_deref() == Some("bangumi") {
            it.external_id.as_deref().map(str::trim).filter(|s| !s.is_empty())
        } else {
            None
        };
        let Some(sid) = bgm_id else {
            kept_local.push(json!({
                "workId": it.id,
                "kind": it.kind,
                "title": it.title,
                "reason": "未绑定 Bangumi 外部 ID，无可用远程封面源，继续保留本地封面",
            }));
            continue;
        };
        let detail = match crate::cloud::fetch_bangumi_subject_detail_via_server_first(studio_data_dir, sid).await {
            Ok(d) => d,
            Err(err) => {
                kept_local.push(json!({
                    "workId": it.id,
                    "kind": it.kind,
                    "title": it.title,
                    "externalId": sid,
                    "reason": format!("外部源抓取失败（{err}），保留本地封面"),
                }));
                continue;
            }
        };
        let Some(ref raw_remote) = detail.cover_url else {
            kept_local.push(json!({
                "workId": it.id,
                "kind": it.kind,
                "title": it.title,
                "externalId": sid,
                "reason": "外部源未提供封面，保留本地封面",
            }));
            continue;
        };
        match crate::cloud::probe_remote_cover_url(raw_remote).await {
            Ok(verified_url) => {
                if let Ok(local) = local_db.lock() {
                    if let Err(err) = crate::agent::storage::save_cached_cover_probe(&local, &verified_url, true) {
                        eprintln!("[animeow-agent] 缓存封面探测结果失败 ({verified_url}): {err}");
                    }
                }
                operations.push(json!({
                    "action": "update",
                    "kind": it.kind,
                    "work_id": it.id,
                    "cover_url": verified_url,
                    "field_source": "external",
                    "_coverIsLocal": false,
                    "_coverStrategyReason": "本地转远程引用（探测可用）",
                }));
            }
            Err(probe_err) => {
                kept_local.push(json!({
                    "workId": it.id,
                    "kind": it.kind,
                    "title": it.title,
                    "externalId": sid,
                    "reason": format!("远程封面探测不可用（{probe_err}），继续保留本地封面以免破图"),
                }));
            }
        }
    }

    let migrated_count = operations.len();
    if operations.is_empty() {
        return Ok(MigrateCoversOutcome {
            proposal: None,
            migrated_count: 0,
            kept_local,
            excluded_user_custom_count,
            baseline_stats,
        });
    }

    let sync = sync_db.lock().map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
    let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
    let title = args
        .get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("本地封面转远程引用瘦身方案（{migrated_count} 部）"));
    let reason = args
        .get("reason")
        .and_then(Value::as_str)
        .unwrap_or("将程序自动落盘且远程探测可用的本地封面替换为标准远程链接，降低备份包体积；用户自定义封面与探测失败项已自动保留本地，支持整体撤销。");
    let proposal_args = json!({
        "title": title,
        "reason": reason,
        "operations": operations,
    });
    let (proposal, _) = create_work_mutations_proposal(&sync, &local, session_id, &proposal_args)?;
    Ok(MigrateCoversOutcome {
        proposal: Some(proposal),
        migrated_count,
        kept_local,
        excluded_user_custom_count,
        baseline_stats,
    })
}

pub(super) fn apply_direct_rehydrate_patch(
    sync: &mut Connection,
    local: &Connection,
    patch: &CellPatch,
    expected_revision: &str,
    expected_fields: &str,
) -> Result<()> {
    let tx = sync.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    let items = query_curator_items(&tx, local)?;
    let current = items.iter().find(|item| item.id == patch.id && item.kind == patch.kind);
    if check_revision(current, Some(expected_revision)).is_err()
        || raw_work_fields(&tx, &patch.kind, patch.id)? != expected_fields
    {
        return Err(StudioError::InvalidInput("联网期间作品资料已变化，已保留现有资料。请重新补全。".into()));
    }
    update_curator_cell(&tx, patch)?;
    tx.commit()?;
    Ok(())
}

/// 桌面端详情抽屉一键直连回填：从服务器/Bangumi 补全单部已绑定作品的缺失封面与元数据（不覆盖用户已填值）
pub async fn rehydrate_single_work_direct(
    sync_db: &std::sync::Mutex<Connection>,
    local_db: &std::sync::Mutex<Connection>,
    studio_data_dir: &std::path::Path,
    kind: &str,
    work_id: i64,
) -> Result<Value> {
    let (item, syn_empty, bgm_id_opt, expected_revision, expected_fields) = {
        let sync = sync_db.lock().map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let tx = sync.unchecked_transaction()?;
        let all_items = query_curator_items(&tx, &local)?;
        let item = resolve_work_by_kind_or_unique(&all_items, Some(kind), work_id)?.clone();
        let syn_empty = if matches!(item.kind.as_str(), "anime" | "book") {
            tx.query_row(
                "SELECT COALESCE(TRIM(synopsis), '') = '' FROM animes WHERE id = ?1",
                [item.id],
                |r| r.get::<_, bool>(0),
            )?
        } else {
            false
        };
        let bgm_id = if item.external_source.as_deref() == Some("bangumi") {
            item.external_id.clone().filter(|s| !s.trim().is_empty())
        } else {
            item.secondary_bangumi_id.clone()
        };
        let expected_revision = item_revision(&item)?;
        let expected_fields = raw_work_fields(&tx, &item.kind, item.id)?;
        tx.commit()?;
        (item, syn_empty, bgm_id, expected_revision, expected_fields)
    };

    let sid = if let Some(existing_sid) = bgm_id_opt {
        existing_sid
    } else if matches!(item.kind.as_str(), "anime" | "book" | "game") {
        // 尚未绑定外链时，尝试用片名/原名走服务器优先精确匹配一次
        let hits = crate::cloud::search_bangumi_via_server_first(studio_data_dir, &item.title, &item.kind).await?;
        let target = crate::agent::tools_read::LocalWorkVerifyTarget {
            work_id: item.id,
            kind: item.kind.clone(),
            title: item.title.clone(),
            original_title: item.original_title.clone(),
            release_date: item.release_date.clone(),
            total_episodes: item.progress_total,
            media_format: item.media_format.clone(),
            tags: item.tags.clone(),
            existing_bangumi_id: None,
        };
        let eval = crate::agent::tools_read::evaluate_bangumi_matches(&target, hits, 3);
        if eval["matchStatus"] == "exact_match" {
            eval["chosen"]["externalId"]
                .as_str()
                .map(str::to_string)
                .ok_or_else(|| StudioError::InvalidInput("未找到可精确匹配的 Bangumi 条目，请先绑定外部 ID。".into()))?
        } else {
            return Err(StudioError::InvalidInput(
                "该作品尚未绑定 Bangumi ID 且自动检索未能精确唯一命中，请先使用 AI 助手核实或手动绑定后再补全。".into(),
            ));
        }
    } else {
        return Err(StudioError::InvalidInput("当前载体暂不支持直接从 Bangumi 补全元数据。".into()));
    };

    let (cover_storage_policy, filter_metadata_tags) = {
        let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let pol = crate::agent::storage::get_policy_config(&local).unwrap_or_default();
        (pol.cover_storage_policy, pol.filter_metadata_tags)
    };
    let detail = crate::cloud::fetch_bangumi_subject_detail_via_server_first(studio_data_dir, &sid).await?;
    let all_fields: Vec<String> = vec![
        "cover".into(),
        "release_date".into(),
        "tags".into(),
        "summary".into(),
        "total_episodes".into(),
        "workType".into(),
        "studio".into(),
        "original_title".into(),
    ];
    let resolved_cover_res = if item.cover_url.trim().is_empty() {
        if let Some(ref remote_cov) = detail.cover_url {
            let res = crate::cloud::resolve_remote_cover_by_policy(
                studio_data_dir,
                Some(local_db),
                remote_cov,
                &format!("{}_{}", item.kind, item.id),
                &cover_storage_policy,
            )
            .await;
            Some(res)
        } else {
            None
        }
    } else {
        None
    };
    let built = build_rehydrate_op_from_detail_full(
        &item,
        &detail,
        &all_fields,
        syn_empty,
        resolved_cover_res,
        filter_metadata_tags,
    );
    let op_opt = built.op;
    let filled_fields = built.filled_fields;
    let missing_remote = built.missing_remote_fields;
    let mut skipped_existing = Vec::<String>::new();
    if !item.cover_url.trim().is_empty() {
        skipped_existing.push("cover".into());
    }
    if !item.release_date.trim().is_empty() {
        skipped_existing.push("release_date".into());
    }
    if !item.tags.is_empty() {
        skipped_existing.push("tags".into());
    }
    let Some(op) = op_opt else {
        let summary = if !missing_remote.is_empty() {
            format!("外部条目 bangumi:{sid} 暂无可补充的新字段（{}）", missing_remote.join("、"))
        } else {
            "本地封面与元数据均已完整，无需补全。".to_string()
        };
        return Ok(json!({
            "workId": item.id,
            "kind": item.kind,
            "title": item.title,
            "updated": false,
            "externalId": sid,
            "updatedFields": [],
            "filledFields": [],
            "skippedMissingRemote": missing_remote,
            "missingRemoteFields": missing_remote,
            "skippedExisting": skipped_existing,
            "coverUpdated": false,
            "summary": summary,
            "message": summary,
        }));
    };

    let cover_updated = op.get("cover_url").and_then(Value::as_str).is_some();
    {
        let mut sync = sync_db.lock().map_err(|_| StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = local_db.lock().map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let patch = CellPatch {
            kind: item.kind.clone(),
            id: item.id,
            cover_url: op.get("cover_url").and_then(Value::as_str).map(str::to_string),
            release_date: op.get("release_date").and_then(Value::as_str).map(str::to_string),
            studio_or_circle: op.get("studio_or_circle").and_then(Value::as_str).map(str::to_string),
            media_format: op.get("media_format").and_then(Value::as_str).map(str::to_string),
            synopsis: op.get("synopsis").and_then(Value::as_str).map(str::to_string),
            original_title: op.get("original_title").and_then(Value::as_str).map(str::to_string),
            progress_total: op.get("progress_total").and_then(Value::as_i64),
            tags: op.get("tags").and_then(Value::as_array).map(|a| tag_names(a)),
            ..Default::default()
        };
        apply_direct_rehydrate_patch(&mut sync, &local, &patch, &expected_revision, &expected_fields)?;
    }
    if let Ok(local) = local_db.lock() {
        for f in &filled_fields {
            if let Err(err) = crate::agent::storage::record_work_field_source(&local, &item.kind, item.id, f, "external") {
                eprintln!("[animeow-agent] 记录外部字段来源失败 ({} #{} {f}): {err}", item.kind, item.id);
            }
        }
    }
    let summary = format!("已从 bangumi:{sid} 补全：{}", filled_fields.join("、"));
    Ok(json!({
        "workId": item.id,
        "kind": item.kind,
        "title": item.title,
        "updated": true,
        "externalId": sid,
        "updatedFields": filled_fields,
        "filledFields": filled_fields,
        "skippedMissingRemote": missing_remote,
        "missingRemoteFields": missing_remote,
        "skippedExisting": skipped_existing,
        "coverUpdated": cover_updated,
        "summary": summary,
        "message": summary,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::post, Json, Router};
    use std::sync::{Arc, Mutex};
    use tokio::sync::Barrier;

    #[tokio::test]
    async fn enrich_create_args_runs_concurrently_preserves_order_and_caches_cover_probe() {
        let dir = tempfile::tempdir().unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();
        let local_db = Arc::new(Mutex::new(local));

        let cached_cover_url = "https://example.com/cached_cover.jpg";
        {
            let guard = local_db.lock().unwrap();
            crate::agent::storage::save_cached_cover_probe(&guard, cached_cover_url, true).unwrap();
        }

        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let base_url = format!("http://{addr}");
        crate::cloud::save_cloud_endpoint_config(dir.path(), &base_url).unwrap();

        let barrier = Arc::new(Barrier::new(2));
        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(move |Json(body): Json<Value>| {
                let barrier = barrier.clone();
                async move {
                    barrier.wait().await;
                    let path = body["path"].as_str().unwrap_or("");
                    let sid = path.rsplit('/').next().unwrap_or("101");
                    Json(json!({
                        "status": "success",
                        "data": {
                            "id": sid.parse::<i64>().unwrap_or(101),
                            "name": format!("Orig {sid}"),
                            "name_cn": format!("作品 {sid}"),
                            "date": "2024-01-01",
                            "eps": 12,
                            "images": { "large": cached_cover_url }
                        }
                    }))
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        let args = json!({
            "operations": [
                { "action": "create", "kind": "anime", "title": "作品 101", "external_source": "bangumi", "external_id": "101", "status": "想看" },
                { "action": "create", "kind": "anime", "title": "作品 102", "external_source": "bangumi", "external_id": "102", "status": "想看" }
            ]
        });

        let out = enrich_create_args_from_bangumi_with_policy_and_cache(
            dir.path(),
            Some(local_db.clone()),
            &args,
            "remote",
            true,
        )
        .await;

        let ops = out["operations"].as_array().unwrap();
        assert_eq!(ops.len(), 2);
        assert_eq!(ops[0]["external_id"], "101");
        assert_eq!(ops[0]["original_title"], "Orig 101");
        assert_eq!(ops[1]["external_id"], "102");
        assert_eq!(ops[1]["original_title"], "Orig 102");
        assert_eq!(ops[0]["cover_url"], cached_cover_url);
        assert_eq!(ops[1]["cover_url"], cached_cover_url);

        server.abort();
    }

    #[test]
    fn apply_cached_hit_fallback_fills_missing_fields_without_overwriting() {
        let mut op = json!({
            "action": "create",
            "kind": "anime",
            "external_source": "bangumi",
            "external_id": "930001",
            "title": "用户指定片名"
        });
        let hit = crate::studio_features::RemoteCatalogHit {
            tags: Vec::new(),
            kind: "anime".into(),
            external_source: "bangumi".into(),
            external_id: "930001".into(),
            title: "远端片名".into(),
            original_title: "Original Name".into(),
            cover_url: "https://img-bgm.xunlys.top/pic/cover/l/test.jpg".into(),
            release_date: "2025-04-01".into(),
            total_episodes: 12,
            public_score: Some(7.6),
            studio_or_circle: "TestStudio".into(),
            synopsis: "简介".into(),
        };
        apply_cached_hit_fallback(&mut op, &hit, "remote");
        assert_eq!(op["title"], "用户指定片名");
        assert_eq!(op["original_title"], "Original Name");
        assert_eq!(op["release_date"], "2025-04-01");
        assert_eq!(op["total_episodes"], 12);
        assert_eq!(op["cover_url"], "https://img-bgm.xunlys.top/pic/cover/l/test.jpg");
        assert_eq!(op["public_score"], 7.6);
    }

    #[test]
    fn compute_enrich_soft_budget_scales_with_item_count() {
        assert_eq!(compute_enrich_soft_budget_secs(1), 45);
        assert_eq!(compute_enrich_soft_budget_secs(20), 45);
        assert_eq!(compute_enrich_soft_budget_secs(74), 148);
        assert_eq!(compute_enrich_soft_budget_secs(200), 180);
    }

    #[tokio::test]
    async fn enrich_create_args_with_report_falls_back_to_seeded_cache_on_remote_error() {
        let dir = tempfile::tempdir().unwrap();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        crate::cloud::save_cloud_endpoint_config(dir.path(), &format!("http://{addr}")).unwrap();

        let router = Router::new().route(
            "/api/catalog/public/bangumi",
            post(|| async {
                (
                    axum::http::StatusCode::INTERNAL_SERVER_ERROR,
                    Json(json!({"status": "error", "message": "mock upstream error"})),
                )
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        crate::agent::tools_read::seed_bangumi_hit_cache_if_absent(&[
            crate::studio_features::RemoteCatalogHit {
                tags: Vec::new(),
                kind: "anime".into(),
                external_source: "bangumi".into(),
                external_id: "940001".into(),
                title: "缓存兜底测试".into(),
                original_title: "Seeded Original".into(),
                cover_url: "https://img-bgm.xunlys.top/pic/cover/l/940001.jpg".into(),
                release_date: String::new(),
                total_episodes: 0,
                public_score: None,
                studio_or_circle: String::new(),
                synopsis: String::new(),
            },
        ]);

        let args = json!({
            "operations": [
                { "action": "create", "kind": "anime", "title": "缓存兜底测试", "external_source": "bangumi", "external_id": "940001", "status": "待处理" },
                { "action": "create", "kind": "anime", "title": "无缓存条目", "external_source": "bangumi", "external_id": "940002", "status": "待处理" }
            ]
        });

        let (out, report) = enrich_create_args_with_report(
            dir.path(),
            None,
            &args,
            "remote",
            true,
        )
        .await;

        assert_eq!(report.requested_count, 2);
        assert_eq!(report.enriched_count, 0);
        assert_eq!(report.cache_fallback_count, 1);
        assert_eq!(report.failed_or_timed_out_count, 2);
        assert_eq!(report.incomplete_external_ids, vec!["940001", "940002"]);

        let ops = out["operations"].as_array().unwrap();
        assert_eq!(ops[0]["cover_url"], "https://img-bgm.xunlys.top/pic/cover/l/940001.jpg");
        assert_eq!(ops[0]["original_title"], "Seeded Original");

        server.abort();
    }
}
