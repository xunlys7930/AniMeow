use super::{classify_error_code, tool_error_json, AgentRuntimeHandles};
use crate::agent::catalog_batch_search::exec_batch_keyword_search;
use crate::agent::catalog_ratings::{bangumi_binding, read_bangumi_scores};
use crate::agent::catalog_relations::scan_bangumi_missing_relations;
use crate::agent::storage::{
    create_verify_job_from_items, load_library_result, save_verify_batch_result,
};
use crate::agent::tools_read::{
    exec_get_discovery_feed, exec_get_work_detail_with_dir, exec_search_remote_catalog, run_verify_job_batch,
    verify_bangumi_batch, verify_bangumi_work, LocalWorkVerifyTarget, BANGUMI_BATCH_MAX_IDS,
};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::Path;

pub(super) async fn dispatch_discovery_feed(
    studio_data_dir: &Path,
    args: &Value,
    prefetched: Option<crate::Result<Value>>,
) -> (bool, String, String) {
    let res = match prefetched {
        Some(result) => result,
        None => exec_get_discovery_feed(studio_data_dir, args).await,
    };
    match res {
        Ok(v) => {
            let shown = v.get("shown").and_then(|x| x.as_u64()).unwrap_or(0);
            let src = v
                .get("sourceLabel")
                .and_then(|x| x.as_str())
                .unwrap_or("发现页");
            (true, v.to_string(), format!("拉取 {shown} 条（{src}）"))
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

pub(super) async fn dispatch_remote_catalog(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    can_read: bool,
    anti_spoiler_active: bool,
    catalog_target: &mut Option<(String, i64)>,
    args: &Value,
    prefetched: Option<crate::Result<Value>>,
) -> (bool, String, String) {
    let res = async {
        if args.get("score_result_id").is_some() {
            return read_bangumi_scores(handles, session_id, args, can_read).await;
        }
        if args.get("relations_result_id").is_some() || args.get("relations_job_id").is_some() {
            return scan_bangumi_missing_relations(handles, session_id, args, can_read).await;
        }
        let has_work_id = args.get("work_id").and_then(Value::as_i64).is_some();
        let has_work_ids = args.get("work_ids").and_then(Value::as_array).is_some();
        if has_work_id && has_work_ids {
            return Err(crate::StudioError::InvalidInput(
                "work_id 与 work_ids 不能同时传入，请二选一。".into(),
            ));
        }

        // 可续跑批量核实模式：直接接收 result_id（清单快照）或 verify_job_id（续跑/仅重试失败项）
        if let Some(job_id) = args
            .get("verify_job_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            let retry_failed = args
                .get("batch_action")
                .and_then(Value::as_str)
                == Some("retry_failed");
            let batch_size = args
                .get("batch_size")
                .and_then(Value::as_u64)
                .unwrap_or(30) as usize;
            return run_verify_job_batch(
                &handles.studio_data_dir,
                &handles.local_db,
                job_id,
                batch_size,
                retry_failed,
            )
            .await;
        }
        if let Some(result_id) = args
            .get("result_id")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
        {
            if !can_read {
                return Err(crate::StudioError::InvalidInput("批量核实清单需要读库权限。".into()));
            }
            let kind = args.get("kind").and_then(Value::as_str).unwrap_or("all");
            let batch_size = args
                .get("batch_size")
                .and_then(Value::as_u64)
                .unwrap_or(30) as usize;
            let (unbound_items, skipped_already_bound) = {
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                let items = load_library_result(&local, result_id, Some(session_id))?;
                filter_unbound_bangumi_verify_items(&items, kind)
            };
            if unbound_items.is_empty() {
                let message = if skipped_already_bound > 0 {
                    format!(
                        "清单中的 {skipped_already_bound} 部动画/书籍均已绑定外部条目，无需重跑分批核实；若需按已绑定 Bangumi 批量对齐标题，请调用 navigate_ui(target=\"maintenance\", section=\"title_align\") 打开标题对齐工具。"
                    )
                } else {
                    "清单中没有可核实 Bangumi 的未绑定动画或书籍条目。".to_string()
                };
                return Ok(json!({
                    "mode": "verify_job_skipped_all_bound",
                    "resultId": result_id,
                    "kind": kind,
                    "unboundCount": 0,
                    "skippedAlreadyBoundCount": skipped_already_bound,
                    "message": message,
                }));
            }
            let job = {
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                create_verify_job_from_items(&local, session_id, result_id, kind, &unbound_items)?
            };
            let mut out = run_verify_job_batch(
                &handles.studio_data_dir,
                &handles.local_db,
                &job.id,
                batch_size,
                false,
            )
            .await?;
            if skipped_already_bound > 0 {
                if let Some(obj) = out.as_object_mut() {
                    obj.insert(
                        "skippedAlreadyBoundCount".into(),
                        json!(skipped_already_bound),
                    );
                    obj.insert(
                        "filteredNote".into(),
                        json!(format!(
                            "已自动过滤 {skipped_already_bound} 部已绑定外部条目的作品，仅对余下 {} 部未绑定条目启动分批核实。",
                            unbound_items.len()
                        )),
                    );
                }
            }
            return Ok(out);
        }

        // 批量核实模式：work_ids (1..=50)
        if let Some(id_arr) = args.get("work_ids").and_then(Value::as_array) {
            if catalog_target.is_some() {
                return Err(crate::StudioError::InvalidInput(
                    "本轮已锁定核实对象，请继续核实这部作品。".into(),
                ));
            }
            if id_arr.is_empty() {
                return Err(crate::StudioError::InvalidInput("work_ids 不能为空。".into()));
            }
            if id_arr.len() > BANGUMI_BATCH_MAX_IDS {
                return Err(crate::StudioError::InvalidInput(format!(
                    "work_ids 单次最多核实 {BANGUMI_BATCH_MAX_IDS} 部（本次传入 {} 部），请分批调用。",
                    id_arr.len()
                )));
            }
            let kind = args.get("kind").and_then(Value::as_str).unwrap_or("");
            if !can_read || !matches!(kind, "anime" | "book") {
                return Err(crate::StudioError::InvalidInput(
                    "批量核实库内作品需要读库权限与明确的动画或书籍载体。".into(),
                ));
            }
            let max_candidates = args
                .get("max_candidates")
                .and_then(Value::as_u64)
                .map(|n| n as usize)
                .unwrap_or(3);
            let mut req_ids = Vec::with_capacity(id_arr.len());
            let mut seen = HashSet::new();
            for raw in id_arr {
                let Some(wid) = raw.as_i64() else {
                    return Err(crate::StudioError::InvalidInput(
                        "work_ids 中每项必须为整数作品 ID。".into(),
                    ));
                };
                if seen.insert(wid) {
                    req_ids.push(wid);
                }
            }

            let (targets, missing_ids) = {
                let sync = handles
                    .sync_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
                let local = handles
                    .local_db
                    .lock()
                    .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
                let all_items = crate::repository::query_curator_items(&sync, &local)?;
                let map: HashMap<i64, _> = all_items
                    .into_iter()
                    .filter(|it| it.kind == kind)
                    .map(|it| (it.id, it))
                    .collect();
                let mut found = Vec::new();
                let mut missing = Vec::new();
                for wid in req_ids {
                    if let Some(it) = map.get(&wid) {
                        let existing_bgm = (it.external_source.as_deref() == Some("bangumi"))
                            .then(|| it.external_id.clone())
                            .flatten()
                            .filter(|s| !s.trim().is_empty());
                        found.push(LocalWorkVerifyTarget {
                            work_id: it.id,
                            kind: it.kind.clone(),
                            title: it.title.clone(),
                            original_title: it.original_title.clone(),
                            release_date: it.release_date.clone(),
                            total_episodes: it.progress_total,
                            media_format: it.media_format.clone(),
                            tags: it.tags.clone(),
                            existing_bangumi_id: existing_bgm,
                        });
                    } else {
                        missing.push(wid);
                    }
                }
                (found, missing)
            };

            let compact = args
                .get("compact")
                .and_then(Value::as_bool)
                .unwrap_or(true);
            let (mut batch_json, exact_bindings) = verify_bangumi_batch(
                &handles.studio_data_dir,
                targets,
                missing_ids,
                kind,
                max_candidates,
                compact,
            )
            .await;
            if !exact_bindings.is_empty() {
                let receipt = (|| {
                    let local = handles.local_db.lock().map_err(|_| {
                        crate::StudioError::InvalidInput("local_db 锁异常".into())
                    })?;
                    save_verify_batch_result(&local, session_id, &exact_bindings)
                })();
                let ver_id = receipt.map_err(|err| {
                    eprintln!("[animeow-agent] 保存批量核实回执失败: {err}");
                    crate::StudioError::InvalidInput(
                        "保存核实结果失败，请重试这批核实。".into(),
                    )
                })?;
                batch_json["verifyId"] = json!(ver_id);
                batch_json["exactBindableCount"] = json!(exact_bindings.len());
            }
            return Ok(batch_json);
        }

        // 批量关键词检索模式：keywords (1..=30)
        if args.get("keywords").is_some_and(|v| !v.is_null()) {
            if catalog_target.is_some() {
                return Err(crate::StudioError::InvalidInput(
                    "本轮已锁定核实对象，请继续核实这部作品。".into(),
                ));
            }
            return exec_batch_keyword_search(handles, session_id, args).await;
        }

        let Some(id) = args.get("work_id").and_then(Value::as_i64) else {
            let source = args
                .get("source")
                .and_then(Value::as_str)
                .unwrap_or("bangumi")
                .trim();
            // 查作品角色表（source="character"）属于只读补充角色资料，不受单作品核实锁拦截
            if catalog_target.is_some() && source != "character" {
                return Err(crate::StudioError::InvalidInput(
                    "本轮已锁定核实对象，请继续核实这部作品（查角色表请传 source=\"character\"）。".into(),
                ));
            }
            let mut out = match prefetched {
                Some(result) => result?,
                None => exec_search_remote_catalog(&handles.studio_data_dir, args).await?,
            };
            // 防剧透保护：开着防剧透时收起在线角色简介，避免后期黑幕/结局剧透喂给模型
            if anti_spoiler_active && source == "character"
                && !completed_bangumi_work(handles, can_read, &out)
            {
                if let Some(arr) = out.get_mut("results").and_then(Value::as_array_mut) {
                    for item in arr {
                        if let Some(obj) = item.as_object_mut() {
                            if obj.get("summary").and_then(Value::as_str).is_some_and(|s| !s.trim().is_empty()) {
                                obj.insert(
                                    "summary".into(),
                                    json!("[防剧透已折叠：角色生平简介可能含后期剧情，请仅基于用户已看进度讨论]"),
                                );
                            }
                        }
                    }
                }
                if let Some(obj) = out.as_object_mut() {
                    obj.insert("antiSpoilerRedacted".into(), json!(true));
                }
            }
            return Ok(out);
        };
        let kind = args.get("kind").and_then(Value::as_str).unwrap_or("");
        if !can_read || !matches!(kind, "anime" | "book") {
            return Err(crate::StudioError::InvalidInput("核实库内作品需要读库权限与明确的动画或书籍载体。".into()));
        }
        let target = (kind.to_string(), id);
        if catalog_target.as_ref().is_some_and(|previous| previous != &target) {
            return Err(crate::StudioError::InvalidInput("本轮已锁定核实对象，请继续核实这部作品。".into()));
        }
        let work = {
            let sync = handles.sync_db.lock().map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
            let local = handles.local_db.lock().map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
            exec_get_work_detail_with_dir(&sync, &local, Some(&handles.studio_data_dir), &json!({"work_id": id, "kind": kind}))?
        };
        let title = work["title"].as_str().filter(|title| !title.trim().is_empty())
            .ok_or_else(|| crate::StudioError::InvalidInput("藏品中找不到这部作品。".into()))?;
        let original = work["originalTitle"].as_str().unwrap_or("");
        let binding = (work["externalSource"] == "bangumi").then(|| work["externalId"].as_str())
            .flatten().filter(|id| !id.is_empty());
        *catalog_target = Some(target);
        let compact = args["compact"].as_bool().unwrap_or(true);
        verify_bangumi_work(&handles.studio_data_dir, kind, title, original, binding, compact).await
    }.await;
    match res {
        Ok(v) => {
            let summary = if v["mode"] == "bangumi_score_page" {
                format!("已查公开评分，本批返回 {} 部有评分作品", v["scoredCount"])
            } else if v.get("mode").and_then(Value::as_str) == Some("batch_keyword_search") {
                let cnt = v.get("count").and_then(Value::as_u64).unwrap_or(0);
                let exact = v["summary"]["exactMatch"].as_u64().unwrap_or(0);
                let cand = v["summary"]["noExactMatch"].as_u64().unwrap_or(0);
                let none = v["summary"]["noMatch"].as_u64().unwrap_or(0);
                let failed = v["summary"]["failed"].as_u64().unwrap_or(0);
                if failed > 0 {
                    format!("批量检索 {cnt} 个关键词（精确 {exact} / 候选 {cand} / 无结果 {none} / 失败 {failed}）")
                } else {
                    format!("批量检索 {cnt} 个关键词（精确 {exact} / 候选 {cand} / 无结果 {none}）")
                }
            } else if v.get("mode").and_then(Value::as_str) == Some("batch_verify") {
                let cnt = v.get("count").and_then(Value::as_u64).unwrap_or(0);
                let exact = v["summary"]["exactMatch"].as_u64().unwrap_or(0);
                let prob = v["summary"]["probableMatch"].as_u64().unwrap_or(0);
                let no_m = v["summary"]["noMatch"].as_u64().unwrap_or(0);
                format!("批量核实 {cnt} 部（精确 {exact} / 疑似 {prob} / 无匹配 {no_m}）")
            } else if v.get("mode").and_then(Value::as_str) == Some("verify_job_step") {
                let step_cnt = v
                    .get("processedThisStep")
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let processed = v["summary"]["processed"].as_u64().unwrap_or(step_cnt);
                let total = v["summary"]["total"].as_u64().unwrap_or(processed);
                let exact = v["summary"]["exactMatch"].as_u64().unwrap_or(0);
                let prob = v["summary"]["probableMatch"].as_u64().unwrap_or(0);
                let no_m = v["summary"]["noMatch"].as_u64().unwrap_or(0);
                format!(
                    "分批核实本批 {step_cnt} 部（累计 {processed}/{total} · 精确 {exact} / 待选 {prob} / 无匹配 {no_m}）"
                )
            } else if v.get("mode").and_then(Value::as_str) == Some("relations_gap_scan") {
                let step_cnt = v
                    .get("scannedThisStep")
                    .and_then(Value::as_u64)
                    .unwrap_or(0);
                let processed = v
                    .get("processedCount")
                    .and_then(Value::as_u64)
                    .unwrap_or_else(|| {
                        let offset = v.get("offset").and_then(Value::as_u64).unwrap_or(0);
                        v.get("nextOffset")
                            .and_then(Value::as_u64)
                            .unwrap_or(offset.saturating_add(step_cnt))
                    });
                let total = v
                    .get("totalBoundCount")
                    .and_then(Value::as_u64)
                    .unwrap_or(processed);
                let missing_cnt = v
                    .get("accumulatedMissingCount")
                    .and_then(Value::as_u64)
                    .unwrap_or_else(|| {
                        v["missingWorks"].as_array().map_or(0, Vec::len) as u64
                    });
                let excl_cnt = v
                    .get("accumulatedExcludedCount")
                    .and_then(Value::as_u64)
                    .or_else(|| v.get("excludedStatusMissingCount").and_then(Value::as_u64))
                    .unwrap_or_else(|| {
                        v["excludedStatusMissingWorks"].as_array().map_or(0, Vec::len) as u64
                    });
                let cache_hits = v.get("cacheHits").and_then(Value::as_u64).unwrap_or(0);
                let failed = v.get("failedCount").and_then(Value::as_u64).unwrap_or(0);
                format!(
                    "关联扫描本批 {step_cnt} 部（累计 {processed}/{total} · 发现 {missing_cnt} 部遗漏 / 排除状态 {excl_cnt} / 缓存 {cache_hits} / 失败 {failed}）"
                )
            } else {
                let cnt = v.get("count").and_then(|x| x.as_u64()).unwrap_or(0);
                match v["matchStatus"].as_str() {
                    Some("exact_match") => format!("在线返回 {cnt} 个候选，精确匹配 1 条"),
                    Some("no_exact_match") => format!("在线返回 {cnt} 个候选，无精确匹配"),
                    Some("ambiguous") => format!("在线返回 {cnt} 个候选，存在多个精确匹配"),
                    _ => format!("在线返回 {cnt} 条结果"),
                }
            };
            (true, v.to_string(), summary)
        }
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}

fn completed_bangumi_work(handles: &AgentRuntimeHandles, can_read: bool, result: &Value) -> bool {
    let Some(subject_id) = result["subjectId"].as_i64().filter(|_| can_read) else { return false };
    let items = (|| {
        let sync = handles.sync_db.lock()
            .map_err(|_| crate::StudioError::InvalidInput("暂时无法读取藏品库。".into()))?;
        let local = handles.local_db.lock()
            .map_err(|_| crate::StudioError::InvalidInput("暂时无法读取本机作品资料。".into()))?;
        crate::repository::query_curator_items(&sync, &local)
    })();
    match items {
        Ok(items) => items.iter().any(|item| {
            crate::repository::is_completed_status(&item.status)
                && bangumi_binding(item) == Some(subject_id)
        }),
        Err(err) => {
            eprintln!("[animeow-agent] 无法核对完成进度，继续折叠角色简介: {err}");
            false
        }
    }
}

/// 过滤出尚未绑定任何外部条目的动画/书籍，避免对全库已绑定作品重跑分批核实导致 180s 超时。
pub fn filter_unbound_bangumi_verify_items(
    items: &[crate::repository::CuratorItem],
    kind: &str,
) -> (Vec<crate::repository::CuratorItem>, usize) {
    let mut unbound = Vec::new();
    let mut skipped_bound = 0usize;
    for it in items {
        if !(kind == "all" || it.kind == kind) || !matches!(it.kind.as_str(), "anime" | "book") {
            continue;
        }
        let has_external = it
            .external_id
            .as_deref()
            .map(str::trim)
            .is_some_and(|s| !s.is_empty() && !s.eq_ignore_ascii_case("null"));
        if has_external {
            skipped_bound += 1;
        } else {
            unbound.push(it.clone());
        }
    }
    (unbound, skipped_bound)
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::{get, post}, Json, Router};
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex};

    #[tokio::test]
    async fn discovery_dispatch_reuses_prefetched_results() {
        let dir = tempfile::tempdir().unwrap();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(),
            &format!("http://{}", listener.local_addr().unwrap()),
        )
        .unwrap();
        let requests = Arc::new(AtomicUsize::new(0));
        let router = Router::new().route(
            "/api/games/discover",
            get({
                let requests = requests.clone();
                move || {
                    requests.fetch_add(1, Ordering::SeqCst);
                    async { Json(json!({"data": [{"id": 501, "title": "测试游戏"}]})) }
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
        let args = json!({"kind": "game", "feed": "popular", "compact": true});
        let serial = dispatch_discovery_feed(dir.path(), &args, None).await;
        assert!(serial.0, "{}", serial.1);
        assert!(serial.2.starts_with("拉取 1 条"));
        let payload: Value = serde_json::from_str(&serial.1).unwrap();
        assert_eq!(payload["items"][0]["title"], "测试游戏");
        let prefetched = dispatch_discovery_feed(dir.path(), &args, Some(Ok(payload))).await;
        assert_eq!(prefetched, serial);
        assert_eq!(requests.load(Ordering::SeqCst), 1);
        server.abort();
    }

    #[tokio::test]
    async fn batch_verification_reports_receipt_write_failure_and_can_retry() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, airDate, totalEpisodes)
             VALUES (1, 'Verify Alpha', '2025-01-10', 12);",
        )
        .unwrap();
        local.execute_batch(
            "CREATE TRIGGER fail_verify_receipt BEFORE INSERT ON agent_tool_artifacts
             WHEN NEW.tool_name = 'verify_batch_result'
             BEGIN SELECT RAISE(ABORT, 'forced verify receipt failure'); END;",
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
                Json(json!({"data": {"data": [{
                    "id": 501, "type": 2, "name": "Verify Alpha", "name_cn": "Verify Alpha",
                    "date": "2025-01-10", "eps": 12
                }]}}))
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
        let args = json!({"source": "bangumi", "kind": "anime", "work_ids": [1]});
        let session_id = "verify-session";
        let (ok, output, _) =
            dispatch_remote_catalog(&handles, session_id, true, false, &mut None, &args, None).await;
        assert!(!ok, "receipt write failed but tool returned success: {output}");
        let failure: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(failure["code"], "VERIFY_RESULT_SAVE_FAILED");
        assert!(failure["error"].as_str().unwrap().contains("保存核实结果失败"));
        {
            let local = handles.local_db.lock().unwrap();
            let receipts: i64 = local
                .query_row(
                    "SELECT COUNT(*) FROM agent_tool_artifacts WHERE tool_name = 'verify_batch_result'",
                    [],
                    |row| row.get(0),
                )
                .unwrap();
            assert_eq!(receipts, 0);
            local.execute_batch("DROP TRIGGER fail_verify_receipt;").unwrap();
        }

        let (ok, output, _) =
            dispatch_remote_catalog(&handles, session_id, true, false, &mut None, &args, None).await;
        server.abort();
        assert!(ok, "{output}");
        let retry: Value = serde_json::from_str(&output).unwrap();
        assert_eq!(retry["exactBindableCount"], 1);
        let local = handles.local_db.lock().unwrap();
        let bindings = crate::agent::storage::load_verify_batch_bindings(
            &local,
            retry["verifyId"].as_str().unwrap(),
            Some(session_id),
        )
        .unwrap();
        assert_eq!(bindings.len(), 1);
        assert_eq!(bindings[0]["work_id"], 1);
    }

    #[test]
    fn character_summaries_are_unfolded_only_for_verified_completed_works() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, status, externalSource, externalId)
             VALUES (1, '看完的作品', '看完', 'bangumi', '101'),
                    (2, '在看的作品', '在看', 'bangumi', '102');",
        ).unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };
        assert!(completed_bangumi_work(&handles, true, &json!({"subjectId":101})));
        assert!(!completed_bangumi_work(&handles, true, &json!({"subjectId":102})));
        assert!(!completed_bangumi_work(&handles, true, &json!({"subjectId":103})));
        assert!(!completed_bangumi_work(&handles, false, &json!({"subjectId":101})));
        assert!(!completed_bangumi_work(&handles, true, &json!({"source":"character"})));
    }
}
