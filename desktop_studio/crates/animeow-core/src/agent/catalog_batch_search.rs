use crate::agent::orchestrator::AgentRuntimeHandles;
use crate::agent::storage::save_tool_artifact;
use crate::agent::tools_read::{cached_bangumi_search, normalized_title};
use crate::cloud::search_vndb_and_cloud_games;
use crate::studio_features::RemoteCatalogHit;
use crate::{Result, StudioError};
use serde_json::{json, Value};
use std::collections::HashSet;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::task::JoinSet;

pub const BATCH_KEYWORDS_MAX: usize = 30;
const DEFAULT_FALLBACK_CANDIDATES: usize = 3;
const BATCH_KEYWORD_TIMEOUT_SECS: u64 = 20;
const BATCH_SEARCH_SOFT_BUDGET_SECS: u64 = 55;
const CONSECUTIVE_FAILURE_FAST_FAIL_CAP: usize = 6;
const BATCH_MAX_CONCURRENCY: usize = 3;

struct KeywordSearchOutcome {
    index: usize,
    keyword: String,
    result: std::result::Result<Vec<RemoteCatalogHit>, String>,
}

fn compact_candidate(hit: &RemoteCatalogHit, include_external_source: bool) -> Value {
    let mut obj = serde_json::Map::new();
    if include_external_source {
        obj.insert("externalSource".into(), json!(hit.external_source));
    }
    obj.insert("externalId".into(), json!(hit.external_id));
    obj.insert("title".into(), json!(hit.title));
    if !hit.original_title.trim().is_empty() {
        obj.insert("originalTitle".into(), json!(hit.original_title));
    }
    if !hit.release_date.trim().is_empty() {
        obj.insert("releaseDate".into(), json!(hit.release_date));
    }
    if hit.public_score.is_some() {
        obj.insert("publicScore".into(), json!(hit.public_score));
    }
    Value::Object(obj)
}

fn full_candidate(hit: &RemoteCatalogHit, is_exact: bool) -> Value {
    json!({
        "exactMatch": is_exact,
        "kind": hit.kind,
        "externalSource": hit.external_source,
        "externalId": hit.external_id,
        "title": hit.title,
        "originalTitle": hit.original_title,
        "releaseDate": hit.release_date,
        "publicScore": hit.public_score,
        "totalEpisodes": (hit.total_episodes > 0).then_some(hit.total_episodes),
        "studio": hit.studio_or_circle,
        "coverUrl": hit.cover_url,
        "synopsis": hit.synopsis,
    })
}

fn parse_and_dedup_keywords(args: &Value) -> Result<Vec<String>> {
    if !args
        .get("keyword")
        .and_then(Value::as_str)
        .unwrap_or("")
        .trim()
        .is_empty()
    {
        return Err(StudioError::InvalidInput(
            "keyword 与 keywords 不能同时传入，请二选一。".into(),
        ));
    }
    let Some(arr) = args.get("keywords").and_then(Value::as_array) else {
        return Err(StudioError::InvalidInput("keywords 必须为字符串数组。".into()));
    };
    let mut seen = HashSet::new();
    let mut deduped = Vec::with_capacity(arr.len());
    for raw in arr {
        let Some(s) = raw.as_str() else {
            return Err(StudioError::InvalidInput(
                "keywords 中每项必须为字符串。".into(),
            ));
        };
        let trimmed = s.trim();
        if trimmed.is_empty() {
            continue;
        }
        if seen.insert(trimmed.to_ascii_lowercase()) {
            deduped.push(trimmed.to_string());
        }
    }
    if deduped.is_empty() {
        return Err(StudioError::InvalidInput(
            "keywords 不能为空，请提供 1~30 个检索关键词。".into(),
        ));
    }
    if deduped.len() > BATCH_KEYWORDS_MAX {
        return Err(StudioError::InvalidInput(format!(
            "keywords 单次最多支持 {BATCH_KEYWORDS_MAX} 个关键词（去重后为 {} 个），请分批调用。",
            deduped.len()
        )));
    }
    Ok(deduped)
}

async fn run_batch_keyword_outcomes<F, Fut>(
    keywords: Vec<String>,
    soft_budget: Duration,
    runner: F,
) -> Vec<KeywordSearchOutcome>
where
    F: Fn(String) -> Fut + Send + Sync + 'static,
    Fut: std::future::Future<Output = Result<Vec<RemoteCatalogHit>>> + Send + 'static,
{
    let total = keywords.len();
    let consecutive_failures = Arc::new(AtomicUsize::new(0));
    let runner = Arc::new(runner);
    let batch_deadline = tokio::time::Instant::now() + soft_budget;

    let mut pending = keywords.iter().cloned().enumerate();
    let mut in_flight = JoinSet::new();

    let spawn_one = |set: &mut JoinSet<KeywordSearchOutcome>,
                     index: usize,
                     keyword: String,
                     runner: Arc<F>,
                     fail_streak: Arc<AtomicUsize>| {
        set.spawn(async move {
            if fail_streak.load(Ordering::Relaxed) >= CONSECUTIVE_FAILURE_FAST_FAIL_CAP {
                return KeywordSearchOutcome {
                    index,
                    keyword,
                    result: Err("上游资料源连续连接异常，本批已快速收敛，请稍后重试剩余关键词".into()),
                };
            }
            let result = match tokio::time::timeout(
                Duration::from_secs(BATCH_KEYWORD_TIMEOUT_SECS),
                runner(keyword.clone()),
            )
            .await
            {
                Ok(Ok(hits)) => {
                    fail_streak.store(0, Ordering::Relaxed);
                    Ok(hits)
                }
                Ok(Err(e)) => {
                    fail_streak.fetch_add(1, Ordering::Relaxed);
                    Err(e.to_string())
                }
                Err(_) => {
                    fail_streak.fetch_add(1, Ordering::Relaxed);
                    Err(format!("单个关键词检索超时（>{BATCH_KEYWORD_TIMEOUT_SECS}s）"))
                }
            };
            KeywordSearchOutcome {
                index,
                keyword,
                result,
            }
        });
    };

    for (index, keyword) in pending.by_ref().take(BATCH_MAX_CONCURRENCY) {
        spawn_one(
            &mut in_flight,
            index,
            keyword,
            runner.clone(),
            consecutive_failures.clone(),
        );
    }

    let mut collected: Vec<Option<KeywordSearchOutcome>> = (0..total).map(|_| None).collect();
    while !in_flight.is_empty() {
        tokio::select! {
            biased;
            _ = tokio::time::sleep_until(batch_deadline) => {
                in_flight.abort_all();
                break;
            }
            joined = in_flight.join_next() => match joined {
                Some(Ok(outcome)) => {
                    let idx = outcome.index;
                    if idx < collected.len() {
                        collected[idx] = Some(outcome);
                    }
                    if tokio::time::Instant::now() < batch_deadline {
                        if let Some((index, keyword)) = pending.next() {
                            spawn_one(
                                &mut in_flight,
                                index,
                                keyword,
                                runner.clone(),
                                consecutive_failures.clone(),
                            );
                        }
                    }
                }
                Some(Err(err)) => {
                    eprintln!("[animeow-agent] 批量检索任务异常中止: {err}");
                }
                None => break,
            }
        }
    }

    let soft_msg = format!(
        "批量检索达到单批软时限（{}s），已优先保留已完成结果，请对剩余关键词分批重试",
        soft_budget.as_secs()
    );
    keywords
        .into_iter()
        .enumerate()
        .map(|(index, keyword)| {
            collected[index].take().unwrap_or(KeywordSearchOutcome {
                index,
                keyword,
                result: Err(soft_msg.clone()),
            })
        })
        .collect()
}

/// 批量在线目录检索（受控并发 + 顺序汇总 + 严格裁剪上下文字段 + 完整候选落盘为 artifact）
pub(super) async fn exec_batch_keyword_search(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    args: &Value,
) -> Result<Value> {
    let source = args
        .get("source")
        .and_then(Value::as_str)
        .unwrap_or("bangumi")
        .trim();
    if !matches!(source, "bangumi" | "anime" | "book" | "game") {
        return Err(StudioError::InvalidInput(
            "批量 keywords 检索仅支持 bangumi / book / game 来源。".into(),
        ));
    }
    let is_game = source == "game";
    let kind = if is_game {
        "game".to_string()
    } else {
        let k = args
            .get("kind")
            .and_then(Value::as_str)
            .unwrap_or(if source == "book" { "book" } else { "anime" });
        if !matches!(k, "anime" | "book" | "live_action") {
            return Err(StudioError::InvalidInput(
                "bangumi/anime/book 检索的 kind 仅支持 anime、live_action 或 book。".into(),
            ));
        }
        k.to_string()
    };

    let keywords = parse_and_dedup_keywords(args)?;
    let max_candidates = args
        .get("max_candidates")
        .and_then(Value::as_u64)
        .map(|n| (n as usize).clamp(1, 5));

    let dir = handles.studio_data_dir.clone();
    let kind_owned = kind.clone();
    let mut outcomes = run_batch_keyword_outcomes(
        keywords.clone(),
        Duration::from_secs(BATCH_SEARCH_SOFT_BUDGET_SECS),
        move |keyword| {
            let dir = dir.clone();
            let kind = kind_owned.clone();
            async move {
                if is_game {
                    search_vndb_and_cloud_games(&dir, &keyword).await
                } else {
                    cached_bangumi_search(&dir, &keyword, &kind).await
                }
            }
        },
    )
    .await;

    outcomes.sort_by_key(|o| o.index);

    let mut exact_count = 0usize;
    let mut candidate_only_count = 0usize;
    let mut no_match_count = 0usize;
    let mut failed_count = 0usize;

    let mut compact_results = Vec::with_capacity(outcomes.len());
    let mut full_results = Vec::with_capacity(outcomes.len());

    for outcome in outcomes {
        let norm_kw = normalized_title(&outcome.keyword);
        match outcome.result {
            Err(err_msg) => {
                failed_count += 1;
                compact_results.push(json!({
                    "keyword": outcome.keyword,
                    "matchStatus": "error",
                    "error": err_msg,
                }));
                full_results.push(json!({
                    "keyword": outcome.keyword,
                    "matchStatus": "error",
                    "error": err_msg,
                    "hits": [],
                }));
            }
            Ok(mut hits) => {
                if !is_game {
                    hits.retain(|h| h.kind == kind);
                }
                let is_exact = |hit: &RemoteCatalogHit| -> bool {
                    !norm_kw.is_empty()
                        && (normalized_title(&hit.title) == norm_kw
                            || normalized_title(&hit.original_title) == norm_kw)
                };
                let exact_hits = hits.iter().filter(|h| is_exact(h)).count();
                hits.sort_by_key(|h| !is_exact(h));

                let full_hits: Vec<Value> = hits.iter().map(|h| full_candidate(h, is_exact(h))).collect();

                let (match_status, compact_entry) = if exact_hits == 1 && max_candidates.is_none_or(|c| c == 1) {
                    exact_count += 1;
                    let best = compact_candidate(&hits[0], is_game);
                    (
                        "exact_match",
                        json!({
                            "keyword": outcome.keyword,
                            "matchStatus": "exact_match",
                            "bestMatch": best,
                        }),
                    )
                } else if hits.is_empty() {
                    no_match_count += 1;
                    (
                        "no_match",
                        json!({
                            "keyword": outcome.keyword,
                            "matchStatus": "no_match",
                        }),
                    )
                } else {
                    let status = if exact_hits > 1 {
                        exact_count += 1;
                        "ambiguous"
                    } else if exact_hits == 1 {
                        exact_count += 1;
                        "exact_match"
                    } else {
                        candidate_only_count += 1;
                        "no_exact_match"
                    };
                    let cap = max_candidates.unwrap_or(DEFAULT_FALLBACK_CANDIDATES);
                    let candidates: Vec<Value> = hits
                        .iter()
                        .take(cap)
                        .map(|h| compact_candidate(h, is_game))
                        .collect();
                    (
                        status,
                        json!({
                            "keyword": outcome.keyword,
                            "matchStatus": status,
                            "candidates": candidates,
                        }),
                    )
                };

                compact_results.push(compact_entry);
                full_results.push(json!({
                    "keyword": outcome.keyword,
                    "matchStatus": match_status,
                    "totalHits": full_hits.len(),
                    "hits": full_hits,
                }));
            }
        }
    }

    let full_payload = json!({
        "mode": "batch_keyword_search_full",
        "source": if is_game { "game" } else { "bangumi" },
        "searchedKind": kind,
        "count": keywords.len(),
        "results": full_results,
    });

    let artifact_id = {
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let serialized = serde_json::to_string(&full_payload)?;
        let (id, _) = save_tool_artifact(
            &local,
            session_id,
            "search_remote_catalog_batch",
            &serialized,
            0,
        )?;
        id
    };

    Ok(json!({
        "mode": "batch_keyword_search",
        "source": if is_game { "game" } else { "bangumi" },
        "searchedKind": kind,
        "count": keywords.len(),
        "summary": {
            "exactMatch": exact_count,
            "noExactMatch": candidate_only_count,
            "noMatch": no_match_count,
            "failed": failed_count,
        },
        "artifactId": artifact_id,
        "note": "已按输入顺序返回精简候选；完整候选详情（含简介、封面与更多候选）已落盘至 artifactId，可按需用 read_tool_artifact 回查。",
        "results": compact_results,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::storage::{create_session, read_tool_artifact};
    use axum::{routing::post, Json, Router};
    use std::sync::{Arc, Mutex};

    #[tokio::test]
    async fn batch_keyword_search_preserves_order_trims_fields_and_saves_artifact() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let session = create_session(&local, Some("批查"), None, None).unwrap();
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
                let kw = body["body"]["keyword"].as_str().unwrap_or("");
                match kw {
                    "作品甲" => Json(json!({
                        "status": "success",
                        "data": {
                            "data": [
                                {
                                    "id": 1001,
                                    "type": 1,
                                    "name": "Work Alpha JP",
                                    "name_cn": "作品甲",
                                    "date": "2024-01-10",
                                    "rating": { "score": 8.4 },
                                    "summary": "超长简介内容不应该出现在精简上下文中",
                                    "images": { "large": "https://example.com/a.jpg" }
                                },
                                {
                                    "id": 1002,
                                    "type": 1,
                                    "name": "Other Alpha",
                                    "name_cn": "作品甲外传",
                                    "date": "2024-06-01",
                                    "rating": { "score": 7.1 }
                                }
                            ]
                        }
                    })),
                    "作品乙" => Json(json!({
                        "status": "success",
                        "data": {
                            "data": [
                                {
                                    "id": 2001,
                                    "type": 1,
                                    "name": "Work Beta",
                                    "name_cn": "作品乙 第一部",
                                    "date": "2023-05-01",
                                    "rating": { "score": 7.8 },
                                    "summary": "乙的简介"
                                },
                                {
                                    "id": 2002,
                                    "type": 1,
                                    "name": "Work Beta 2",
                                    "name_cn": "作品乙 第二部",
                                    "date": "2024-05-01",
                                    "rating": { "score": 8.0 }
                                }
                            ]
                        }
                    })),
                    _ => Json(json!({ "status": "success", "data": { "data": [] } })),
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        let args = json!({
            "source": "book",
            "keywords": [" 作品甲 ", "作品乙", "作品甲", "不存在的作品", "  "]
        });
        let out = exec_batch_keyword_search(&handles, &session.id, &args)
            .await
            .unwrap();

        assert_eq!(out["mode"], "batch_keyword_search");
        assert_eq!(out["searchedKind"], "book");
        assert_eq!(out["count"], 3);
        assert_eq!(out["summary"]["exactMatch"], 1);
        assert_eq!(out["summary"]["noExactMatch"], 1);
        assert_eq!(out["summary"]["noMatch"], 1);
        assert_eq!(out["summary"]["failed"], 0);

        let results = out["results"].as_array().unwrap();
        assert_eq!(results.len(), 3);
        // 严格保持输入顺序
        assert_eq!(results[0]["keyword"], "作品甲");
        assert_eq!(results[0]["matchStatus"], "exact_match");
        assert_eq!(results[0]["bestMatch"]["externalId"], "1001");
        assert_eq!(results[0]["bestMatch"]["title"], "作品甲");
        assert_eq!(results[0]["bestMatch"]["originalTitle"], "Work Alpha JP");
        // 精简结构不含 synopsis / coverUrl
        assert!(results[0]["bestMatch"].get("synopsis").is_none());
        assert!(results[0]["bestMatch"].get("coverUrl").is_none());

        assert_eq!(results[1]["keyword"], "作品乙");
        assert_eq!(results[1]["matchStatus"], "no_exact_match");
        assert_eq!(results[1]["candidates"].as_array().unwrap().len(), 2);

        assert_eq!(results[2]["keyword"], "不存在的作品");
        assert_eq!(results[2]["matchStatus"], "no_match");

        // 完整候选已落盘为 artifactId，可通过 read_tool_artifact 读回
        let art_id = out["artifactId"].as_str().unwrap();
        assert!(art_id.starts_with("art_"));
        let local_guard = handles.local_db.lock().unwrap();
        let art = read_tool_artifact(&local_guard, art_id, 0, 4500).unwrap();
        let full_text = art["content"].as_str().unwrap();
        assert!(full_text.contains("超长简介内容不应该出现在精简上下文中"));
        assert!(full_text.contains("https://example.com/a.jpg"));

        server.abort();
    }

    #[tokio::test]
    async fn batch_keyword_search_rejects_invalid_inputs() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let session = create_session(&local, Some("校验"), None, None).unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };

        // 超过 30 个关键词
        let over_30: Vec<String> = (1..=31).map(|i| format!("作品{i}")).collect();
        let err = exec_batch_keyword_search(
            &handles,
            &session.id,
            &json!({"source": "bangumi", "keywords": over_30}),
        )
        .await
        .unwrap_err();
        assert!(err.to_string().contains("30"));

        // keyword 与 keywords 互斥
        let err = exec_batch_keyword_search(
            &handles,
            &session.id,
            &json!({"source": "bangumi", "keyword": "单条", "keywords": ["批量"]}),
        )
        .await
        .unwrap_err();
        assert!(err.to_string().contains("二选一"));

        // 不支持的 source
        let err = exec_batch_keyword_search(
            &handles,
            &session.id,
            &json!({"source": "character", "keywords": ["角色"]}),
        )
        .await
        .unwrap_err();
        assert!(err.to_string().contains("bangumi / book / game"));
    }

    #[tokio::test]
    async fn batch_keyword_search_fast_fails_after_consecutive_network_errors() {
        let keywords: Vec<String> = (1..=8).map(|i| format!("Fail_{i}")).collect();
        let mut outcomes = run_batch_keyword_outcomes(
            keywords,
            Duration::from_secs(10),
            |_kw| async { Err(StudioError::InvalidInput("外部资料源连接失败".into())) },
        )
        .await;
        outcomes.sort_by_key(|o| o.index);

        assert_eq!(outcomes.len(), 8);
        assert!(outcomes.iter().all(|o| o.result.is_err()));
        assert!(
            outcomes.iter().any(|o| {
                o.result
                    .as_ref()
                    .err()
                    .is_some_and(|e| e.contains("本批已快速收敛"))
            }),
            "after 6 consecutive failures remaining keywords should fast-fail"
        );
    }

    #[tokio::test]
    async fn batch_keyword_search_preserves_partial_results_on_soft_budget() {
        let keywords = vec![
            "Fast1".to_string(),
            "Slow1".to_string(),
            "Fast2".to_string(),
            "Slow2".to_string(),
        ];
        let started = std::time::Instant::now();
        let outcomes = run_batch_keyword_outcomes(
            keywords,
            Duration::from_millis(80),
            |kw| async move {
                if kw.starts_with("Slow") {
                    tokio::time::sleep(Duration::from_millis(500)).await;
                } else {
                    tokio::time::sleep(Duration::from_millis(5)).await;
                }
                Ok(vec![])
            },
        )
        .await;
        let elapsed = started.elapsed();

        assert!(elapsed < Duration::from_millis(350), "soft budget should abort slow tasks early (elapsed={elapsed:?})");
        assert_eq!(outcomes.len(), 4);
        assert!(outcomes[0].result.is_ok());
        assert!(outcomes[2].result.is_ok());
        assert!(outcomes[1].result.as_ref().err().is_some_and(|e| e.contains("单批软时限")));
        assert!(outcomes[3].result.as_ref().err().is_some_and(|e| e.contains("单批软时限")));
    }
}
