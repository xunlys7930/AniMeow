mod jobs;

pub use jobs::run_verify_job_batch;

use super::bangumi_cache::cached_bangumi_search;
use super::bangumi_matching::{evaluate_bangumi_matches_with_mode, normalized_title, LocalWorkVerifyTarget};
use super::is_blank_or_null_field;
use crate::cloud::{fetch_bangumi_subject_detail_via_server_first, fetch_work_characters_via_server_first};
use crate::studio_features::RemoteCatalogHit;
use crate::Result;
use serde_json::{json, Value};
use std::collections::HashSet;
use std::path::Path;
use std::sync::Arc;

pub const BANGUMI_BATCH_MAX_IDS: usize = 50;
const BANGUMI_BATCH_CONCURRENCY: usize = 4;

pub async fn verify_bangumi_batch(
    studio_data_dir: &Path,
    targets: Vec<LocalWorkVerifyTarget>,
    missing_ids: Vec<i64>,
    kind: &str,
    max_candidates: usize,
    compact: bool,
) -> (Value, Vec<Value>) {
    let sem = Arc::new(tokio::sync::Semaphore::new(BANGUMI_BATCH_CONCURRENCY));
    let mut join_set = tokio::task::JoinSet::new();

    for (idx, target) in targets.into_iter().enumerate() {
        let dir = studio_data_dir.to_path_buf();
        let permit_sem = sem.clone();
        join_set.spawn(async move {
            let _permit = permit_sem.acquire_owned().await;
            let res: Result<Vec<RemoteCatalogHit>> = async {
                let mut hits = cached_bangumi_search(&dir, &target.title, &target.kind).await?;
                let preliminary = evaluate_bangumi_matches_with_mode(&target, hits.clone(), max_candidates, false);
                let need_orig = preliminary["matchStatus"] != "exact_match"
                    && !target.original_title.trim().is_empty()
                    && normalized_title(&target.title) != normalized_title(&target.original_title);
                if need_orig {
                    if let Ok(more) = cached_bangumi_search(&dir, &target.original_title, &target.kind).await {
                        let mut seen: HashSet<String> = hits.iter().map(|h| h.external_id.clone()).collect();
                        hits.extend(more.into_iter().filter(|h| seen.insert(h.external_id.clone())));
                    }
                }
                Ok(hits)
            }
            .await;

            let (item_json, exact_binding) = match res {
                Ok(hits) => {
                    let mut full = evaluate_bangumi_matches_with_mode(&target, hits.clone(), max_candidates, false);
                    // D2：compact=false 时按需补齐远端完整元数据（tags / coverUrl / coverThumbUrl / summary / studio / mediaFormat / characters），缺失显式返回 null
                    if !compact {
                        if let Some(chosen_id) = full
                            .get("chosen")
                            .and_then(|c| c.get("externalId"))
                            .and_then(Value::as_str)
                            .map(str::to_string)
                        {
                            let detail_opt = crate::cloud::fetch_bangumi_subject_detail_via_server_first(&dir, &chosen_id)
                                .await
                                .ok();
                            let chars_opt = chosen_id.parse::<i64>().ok();
                            let char_summary: Option<Vec<Value>> = if let Some(sid_num) = chars_opt {
                                crate::cloud::fetch_work_characters_via_server_first(&dir, sid_num)
                                    .await
                                    .ok()
                                    .map(|list| {
                                        list.into_iter()
                                            .take(12)
                                            .map(|c| {
                                                json!({
                                                    "bgmId": c.bgm_id,
                                                    "name": if c.name_cn.is_empty() { c.name } else { c.name_cn },
                                                    "role": c.role_name,
                                                    "voiceActor": c.voice_actor,
                                                })
                                            })
                                            .collect()
                                    })
                            } else {
                                None
                            };
                            if let Some(chosen_obj) = full.get_mut("chosen").and_then(Value::as_object_mut) {
                                let existing_cov_non_empty = chosen_obj
                                    .get("coverUrl")
                                    .and_then(Value::as_str)
                                    .is_some_and(|s| !s.trim().is_empty());
                                if let Some(det) = detail_opt {
                                    if det.cover_url.as_deref().is_some_and(|s| !s.trim().is_empty())
                                        || !existing_cov_non_empty
                                    {
                                        chosen_obj.insert("coverUrl".into(), json!(det.cover_url));
                                        chosen_obj.insert("cover_url".into(), json!(det.cover_url));
                                    }
                                    chosen_obj.insert("coverThumbUrl".into(), json!(det.cover_thumb_url));
                                    chosen_obj.insert(
                                        "tags".into(),
                                        if det.tags.is_empty() { Value::Null } else { json!(det.tags) },
                                    );
                                    chosen_obj.insert("summary".into(), json!(det.summary));
                                    chosen_obj.insert("studio".into(), json!(det.studio));
                                    chosen_obj.insert("mediaFormat".into(), json!(det.media_format));
                                    if det.release_date.is_some()
                                        && chosen_obj
                                            .get("releaseDate")
                                            .and_then(Value::as_str)
                                            .map(is_blank_or_null_field)
                                            .unwrap_or(true)
                                    {
                                        chosen_obj.insert("releaseDate".into(), json!(det.release_date));
                                    }
                                    if det.total_episodes.is_some()
                                        && chosen_obj.get("totalEpisodes").and_then(Value::as_i64).unwrap_or(0) <= 0
                                    {
                                        chosen_obj.insert("totalEpisodes".into(), json!(det.total_episodes));
                                    }
                                } else {
                                    if !existing_cov_non_empty {
                                        chosen_obj.insert("coverUrl".into(), Value::Null);
                                        chosen_obj.insert("cover_url".into(), Value::Null);
                                    }
                                    chosen_obj.insert("coverThumbUrl".into(), Value::Null);
                                    chosen_obj.insert("tags".into(), Value::Null);
                                    chosen_obj.insert("summary".into(), Value::Null);
                                    chosen_obj.insert("studio".into(), Value::Null);
                                    chosen_obj.insert("mediaFormat".into(), Value::Null);
                                }
                                chosen_obj.insert(
                                    "characters".into(),
                                    match char_summary {
                                        Some(v) if !v.is_empty() => json!(v),
                                        _ => Value::Null,
                                    },
                                );
                            }
                        }
                    }
                    let binding = if full["matchStatus"] == "exact_match" {
                        full.get("chosen").and_then(|c| c.get("externalId")).and_then(Value::as_str).map(|eid| {
                            let orig = full["chosen"]["originalTitle"].as_str().unwrap_or("").trim().to_string();
                            let mut obj = serde_json::Map::new();
                            obj.insert("work_id".into(), json!(target.work_id));
                            obj.insert("kind".into(), json!(target.kind));
                            obj.insert("external_source".into(), json!("bangumi"));
                            obj.insert("external_id".into(), json!(eid));
                            if !orig.is_empty() {
                                obj.insert("original_title".into(), json!(orig));
                            }
                            Value::Object(obj)
                        })
                    } else {
                        None
                    };
                    let shown = if compact {
                        evaluate_bangumi_matches_with_mode(&target, hits, max_candidates, true)
                    } else {
                        full
                    };
                    (shown, binding)
                }
                Err(err) => (
                    json!({
                        "work_id": target.work_id,
                        "matchStatus": "error",
                        "confidence": 0.0,
                        "error": err.to_string(),
                        "code": if err.to_string().contains("429") { "RATE_LIMITED" } else { "REMOTE_ERROR" },
                    }),
                    None,
                ),
            };
            (idx, item_json, exact_binding)
        });
    }

    let mut ordered: Vec<(usize, Value, Option<Value>)> = Vec::new();
    while let Some(joined) = join_set.join_next().await {
        if let Ok(triple) = joined {
            ordered.push(triple);
        }
    }
    ordered.sort_by_key(|(idx, _, _)| *idx);
    let mut results: Vec<Value> = Vec::with_capacity(ordered.len() + missing_ids.len());
    let mut exact_bindings: Vec<Value> = Vec::new();
    for (_, v, b) in ordered {
        results.push(v);
        if let Some(binding) = b {
            exact_bindings.push(binding);
        }
    }

    for mid in missing_ids {
        results.push(json!({
            "work_id": mid,
            "matchStatus": "not_found_local",
            "confidence": 0.0,
            "reason": "本地在库藏品中未找到该 work_id",
        }));
    }

    let mut exact = 0usize;
    let mut probable = 0usize;
    let mut no_match = 0usize;
    let mut errors = 0usize;
    let mut not_found = 0usize;
    for r in &results {
        match r["matchStatus"].as_str().unwrap_or("") {
            "exact_match" => exact += 1,
            "probable_match" => probable += 1,
            "no_match" => no_match += 1,
            "not_found_local" => not_found += 1,
            _ => errors += 1,
        }
    }

    let payload = json!({
        "mode": "batch_verify",
        "compact": compact,
        "source": "bangumi",
        "searchedKind": kind,
        "count": results.len(),
        "summary": {
            "exactMatch": exact,
            "probableMatch": probable,
            "noMatch": no_match,
            "notFoundLocal": not_found,
            "error": errors,
        },
        "note": "默认紧凑投影输出以防触发归档；可将返回的 verifyId 传给 propose_work_mutations(mode=\"bulk_bind\", from_verify_ids=[...]) 直接生成待确认批量绑定提案，或设 compact=false 查看单条完整证据。",
        "results": results,
    });
    (payload, exact_bindings)
}

pub(super) fn bangumi_result(
    mut hits: Vec<RemoteCatalogHit>,
    kind: &str,
    names: &[&str],
    binding: Option<&str>,
    max_candidates: Option<usize>,
    offset: usize,
) -> Value {
    let titles: HashSet<String> = names.iter().map(|name| normalized_title(name))
        .filter(|name| !name.is_empty()).collect();
    let is_match = |hit: &RemoteCatalogHit| {
        hit.kind == kind && if let Some(id) = binding {
            hit.external_id == id
        } else {
            titles.contains(&normalized_title(&hit.title)) || titles.contains(&normalized_title(&hit.original_title))
        }
    };
    let exact_count = hits.iter().filter(|hit| is_match(hit)).count();
    let total = hits.len();
    hits.sort_by_key(|hit| !is_match(hit));
    let cap = max_candidates
        .map(|n| n.clamp(1, 8))
        .unwrap_or_else(|| if exact_count == 1 { 3 } else { 6 });
    let start = offset.min(total);
    let results: Vec<_> = hits.into_iter().skip(start).take(cap).map(|hit| json!({
        "exactMatch": is_match(&hit),
        "kind": hit.kind, "externalSource": hit.external_source, "externalId": hit.external_id,
        "title": hit.title, "originalTitle": hit.original_title, "releaseDate": hit.release_date,
        "publicScore": hit.public_score,
        "totalEpisodes": (hit.total_episodes > 0).then_some(hit.total_episodes),
        "sourceUrl": if hit.external_id.chars().all(|ch| ch.is_ascii_digit()) && !hit.external_id.is_empty() {
            Some(format!("https://bgm.tv/subject/{}", hit.external_id))
        } else { None },
    })).collect();
    let has_more = start + results.len() < total;
    json!({
        "source": "bangumi", "searchedKind": kind, "count": total, "offset": start, "shown": results.len(), "hasMore": has_more,
        "exactMatches": exact_count, "matchStatus": match exact_count {0 => "no_exact_match", 1 => "exact_match", _ => "ambiguous"},
        "note": "只核对本次来源返回的候选及指定载体。总集数为空表示此来源未提供。",
        "results": results,
    })
}

pub async fn verify_bangumi_work(
    studio_data_dir: &Path,
    kind: &str,
    title: &str,
    original: &str,
    binding: Option<&str>,
    compact: bool,
) -> Result<Value> {
    let mut hits = cached_bangumi_search(studio_data_dir, title, kind).await?;
    let names = [title, original];
    let mut result = bangumi_result(hits.clone(), kind, &names, binding, None, 0);
    if result["exactMatches"] == 0 && !original.trim().is_empty() && normalized_title(title) != normalized_title(original) {
        let more = cached_bangumi_search(studio_data_dir, original, kind).await?;
        let mut ids: HashSet<_> = hits.iter().map(|hit| hit.external_id.clone()).collect();
        hits.extend(more.into_iter().filter(|hit| ids.insert(hit.external_id.clone())));
        result = bangumi_result(hits, kind, &names, binding, None, 0);
    }
    if !compact {
        let id = binding.or_else(|| (result["exactMatches"] == 1)
            .then(|| result["results"][0]["externalId"].as_str()).flatten());
        let (detail, detail_error) = if let Some(id) = id {
            match fetch_bangumi_subject_detail_via_server_first(studio_data_dir, id).await {
                Ok(detail) => {
                    let mut detail = json!(detail);
                    if let Ok(subject_id) = id.parse() {
                        match fetch_work_characters_via_server_first(studio_data_dir, subject_id).await {
                            Ok(characters) => detail["characters"] = json!(characters.iter().take(20).map(|c| {
                                json!({"bgmId": c.bgm_id, "name": c.name, "nameCn": c.name_cn, "roleName": c.role_name})
                            }).collect::<Vec<_>>()),
                            Err(err) => {
                                detail["characters"] = Value::Null;
                                detail["charactersError"] = json!(err.to_string());
                            }
                        }
                    }
                    (detail, None)
                }
                Err(err) => (Value::Null, Some(err.to_string())),
            }
        } else {
            (Value::Null, None)
        };
        result["detail"] = detail;
        result["detailError"] = json!(detail_error);
    }
    Ok(result)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bangumi_result_supports_offset_pagination_and_has_more() {
        let hits: Vec<RemoteCatalogHit> = (1..=5)
            .map(|i| RemoteCatalogHit {
                tags: Vec::new(),
                kind: "book".into(),
                external_source: "bangumi".into(),
                external_id: i.to_string(),
                title: format!("测试轻小说 {i}"),
                original_title: String::new(),
                cover_url: String::new(),
                release_date: String::new(),
                total_episodes: 0,
                public_score: None,
                studio_or_circle: String::new(),
                synopsis: String::new(),
            })
            .collect();

        let page1 = bangumi_result(hits.clone(), "book", &["测试轻小说"], None, Some(2), 0);
        assert_eq!(page1["count"], 5);
        assert_eq!(page1["offset"], 0);
        assert_eq!(page1["shown"], 2);
        assert_eq!(page1["hasMore"], true);
        assert_eq!(page1["results"][0]["externalId"], "1");

        let page2 = bangumi_result(hits.clone(), "book", &["测试轻小说"], None, Some(2), 2);
        assert_eq!(page2["offset"], 2);
        assert_eq!(page2["shown"], 2);
        assert_eq!(page2["hasMore"], true);
        assert_eq!(page2["results"][0]["externalId"], "3");

        let page3 = bangumi_result(hits.clone(), "book", &["测试轻小说"], None, Some(2), 4);
        assert_eq!(page3["offset"], 4);
        assert_eq!(page3["shown"], 1);
        assert_eq!(page3["hasMore"], false);
        assert_eq!(page3["results"][0]["externalId"], "5");

        let beyond = bangumi_result(hits, "book", &["测试轻小说"], None, Some(2), 99);
        assert_eq!(beyond["offset"], 5);
        assert_eq!(beyond["shown"], 0);
        assert_eq!(beyond["hasMore"], false);
    }
}
