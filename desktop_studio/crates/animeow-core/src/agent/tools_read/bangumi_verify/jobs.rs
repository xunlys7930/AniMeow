use super::{cached_bangumi_search, evaluate_bangumi_matches_with_mode, normalized_title, LocalWorkVerifyTarget, BANGUMI_BATCH_CONCURRENCY};
use crate::studio_features::RemoteCatalogHit;
use crate::{Result, StudioError};
use rusqlite::{Connection, TransactionBehavior};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::Path;
use std::sync::Arc;

fn verify_title_search_fallback(title: &str, preliminary: &Value) -> Option<String> {
    if preliminary["matchStatus"] == "exact_match" {
        return None;
    }
    let cleaned = title.replace(['-', '－', '–', '—', '/', '／', '·', '・', '《', '》', '【', '】'], " ");
    let cleaned = cleaned.split_whitespace().collect::<Vec<_>>().join(" ");
    (!cleaned.is_empty() && cleaned != title).then_some(cleaned)
}

/// 可续跑的持久化批量核实步进执行器：
/// - 从 `agent_verify_job_items` 取下一批 `pending`（或 `retry_failed=true` 时取 `failed`）作品；
/// - 自动剔除用户在 `agent_verify_rejections` 中标为“都不匹配”的候选；
/// - 将每项完整候选与状态落盘，精确项另存 `ver_...` 凭据；
/// - 默认仅向模型回传汇总数字、`verifyJobId`、`verifyId` 及需要人工判断的例外项（大幅省 Token）。
pub async fn run_verify_job_batch(
    studio_data_dir: &Path,
    local_db: &std::sync::Mutex<Connection>,
    job_id: &str,
    batch_size: usize,
    retry_failed: bool,
) -> Result<Value> {
    let cap = batch_size.clamp(1, 50);
    let (session_id, job_kind, pending_rows, rejected_map) = {
        let conn = local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let summary = crate::agent::storage::get_verify_job_summary(&conn, job_id)?
            .ok_or_else(|| StudioError::InvalidInput(format!("核实任务 `{job_id}` 不存在")))?;
        let status_filter = if retry_failed { "failed" } else { "pending" };
        let items = crate::agent::storage::load_verify_job_items(&conn, job_id, Some(status_filter))?;
        let slice: Vec<_> = items.into_iter().take(cap).collect();
        let mut rej_map = HashMap::<(String, i64), HashSet<String>>::new();
        for it in &slice {
            let set = crate::agent::storage::load_rejected_external_ids(&conn, &it.kind, it.work_id, "bangumi")?;
            if !set.is_empty() {
                rej_map.insert((it.kind.clone(), it.work_id), set);
            }
        }
        (summary.session_id, summary.kind, slice, rej_map)
    };

    if pending_rows.is_empty() {
        let conn = local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let summary = crate::agent::storage::refresh_verify_job_counters(&conn, job_id, None)?;
        return Ok(json!({
            "mode": "verify_job_step",
            "verifyJobId": summary.id,
            "resultId": summary.result_id,
            "status": summary.status,
            "processedThisStep": 0,
            "summary": {
                "total": summary.total_count,
                "processed": summary.processed_count,
                "remaining": summary.total_count.saturating_sub(summary.processed_count),
                "exactMatch": summary.exact_count,
                "probableMatch": summary.probable_count,
                "noMatch": summary.no_match_count,
                "failed": summary.failed_count,
                "readyToBind": summary.ready_to_bind_count,
            },
            "verifyIds": summary.verify_ids,
            "exceptions": [],
            "note": if retry_failed { "当前没有失败项需要重试。" } else { "清单内所有条目均已核实完成。" },
        }));
    }

    let sem = Arc::new(tokio::sync::Semaphore::new(BANGUMI_BATCH_CONCURRENCY));
    let mut join_set = tokio::task::JoinSet::new();
    for (idx, row) in pending_rows.into_iter().enumerate() {
        let dir = studio_data_dir.to_path_buf();
        let permit_sem = sem.clone();
        let rejected = rejected_map
            .get(&(row.kind.clone(), row.work_id))
            .cloned()
            .unwrap_or_default();
        join_set.spawn(async move {
            let _permit = permit_sem.acquire_owned().await;
            let meta = &row.local_meta;
            let target = LocalWorkVerifyTarget {
                work_id: row.work_id,
                kind: row.kind.clone(),
                title: row.title.clone(),
                original_title: row.original_title.clone(),
                release_date: meta["releaseDate"].as_str().unwrap_or("").to_string(),
                total_episodes: meta["totalEpisodes"].as_i64().unwrap_or(0),
                media_format: meta["mediaFormat"].as_str().map(str::to_string),
                tags: meta["tags"]
                    .as_array()
                    .map(|a| a.iter().filter_map(|v| v.as_str().map(str::to_string)).collect())
                    .unwrap_or_default(),
                existing_bangumi_id: (meta["existingExternalSource"].as_str() == Some("bangumi"))
                    .then(|| meta["existingExternalId"].as_str().map(str::to_string))
                    .flatten(),
            };
            let res: Result<Vec<RemoteCatalogHit>> = async {
                let mut hits = cached_bangumi_search(&dir, &target.title, &target.kind).await?;
                if !rejected.is_empty() {
                    hits.retain(|h| !rejected.contains(&h.external_id));
                }
                let preliminary = evaluate_bangumi_matches_with_mode(&target, hits.clone(), 4, false);
                let need_orig = preliminary["matchStatus"] != "exact_match"
                    && !target.original_title.trim().is_empty()
                    && normalized_title(&target.title) != normalized_title(&target.original_title);
                let cleaned = verify_title_search_fallback(&target.title, &preliminary);
                let original = need_orig.then_some(target.original_title.as_str())
                    .filter(|title| Some(*title) != cleaned.as_deref());
                let mut seen: HashSet<String> = hits.iter().map(|h| h.external_id.clone()).collect();
                for keyword in cleaned.as_deref().into_iter().chain(original) {
                    match cached_bangumi_search(&dir, keyword, &target.kind).await {
                        Ok(more) => hits.extend(more.into_iter().filter(|hit| {
                            !rejected.contains(&hit.external_id) && seen.insert(hit.external_id.clone())
                        })),
                        Err(err) => eprintln!("分批核实补查失败：{err}"),
                    }
                }
                Ok(hits)
            }
            .await;
            (idx, row, target, res)
        });
    }

    let mut ordered = Vec::new();
    while let Some(joined) = join_set.join_next().await {
        if let Ok(item) = joined {
            ordered.push(item);
        }
    }
    ordered.sort_by_key(|(idx, _, _, _)| *idx);

    let mut exact_bindings = Vec::<Value>::new();
    let mut exceptions = Vec::<Value>::new();
    let mut processed_this_step = 0;

    {
        let mut conn = local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("local_db 锁异常".into()))?;
        let tx = conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        for (_, row, target, res) in ordered {
            if !crate::agent::storage::verify_job_item_is_current(&tx, &row)? {
                continue;
            }
            processed_this_step += 1;
            match res {
                Ok(hits) => {
                    let full = evaluate_bangumi_matches_with_mode(&target, hits, 4, false);
                    let mstatus = full["matchStatus"].as_str().unwrap_or("no_match");
                    let conf = full["confidence"].as_f64().unwrap_or(0.0);
                    let chosen_eid = full.get("chosen").and_then(|c| c.get("externalId")).and_then(Value::as_str);
                    let chosen_orig = full.get("chosen").and_then(|c| c.get("originalTitle")).and_then(Value::as_str);
                    let cands = full.get("candidates").cloned().unwrap_or_else(|| json!([]));
                    let db_status = match mstatus {
                        "exact_match" => "exact",
                        "probable_match" => "probable",
                        _ => "no_match",
                    };
                    crate::agent::storage::update_verify_job_item_result(
                        &tx,
                        job_id,
                        &row.kind,
                        row.work_id,
                        db_status,
                        Some(mstatus),
                        conf,
                        chosen_eid,
                        chosen_orig,
                        &cands,
                        None,
                    )?;
                    if mstatus == "exact_match" {
                        if let Some(eid) = chosen_eid {
                            let mut obj = serde_json::Map::new();
                            obj.insert("work_id".into(), json!(row.work_id));
                            obj.insert("kind".into(), json!(row.kind));
                            obj.insert("external_source".into(), json!("bangumi"));
                            obj.insert("external_id".into(), json!(eid));
                            if let Some(orig) = chosen_orig.map(str::trim).filter(|s| !s.is_empty()) {
                                obj.insert("original_title".into(), json!(orig));
                            }
                            exact_bindings.push(Value::Object(obj));
                        }
                    } else {
                        exceptions.push(json!({
                            "work_id": row.work_id,
                            "kind": row.kind,
                            "title": row.title,
                            "matchStatus": mstatus,
                            "confidence": conf,
                            "reason": full["reason"],
                            "candidates": cands,
                        }));
                    }
                }
                Err(err) => {
                    let msg = err.to_string();
                    crate::agent::storage::update_verify_job_item_result(
                        &tx,
                        job_id,
                        &row.kind,
                        row.work_id,
                        "failed",
                        Some("error"),
                        0.0,
                        None,
                        None,
                        &json!([]),
                        Some(&msg),
                    )?;
                    exceptions.push(json!({
                        "work_id": row.work_id,
                        "kind": row.kind,
                        "title": row.title,
                        "matchStatus": "error",
                        "error": msg,
                    }));
                }
            }
        }
        let ver_id = if !exact_bindings.is_empty() {
            Some(crate::agent::storage::save_verify_batch_result(&tx, &session_id, &exact_bindings)?)
        } else {
            None
        };
        let summary = crate::agent::storage::refresh_verify_job_counters(&tx, job_id, ver_id.as_deref())?;
        tx.commit()?;
        let remaining = summary.total_count.saturating_sub(summary.processed_count);
        Ok(json!({
            "mode": "verify_job_step",
            "verifyJobId": summary.id,
            "resultId": summary.result_id,
            "kind": job_kind,
            "status": summary.status,
            "processedThisStep": processed_this_step,
            "exactThisStep": exact_bindings.len(),
            "verifyId": ver_id,
            "verifyIds": summary.verify_ids,
            "summary": {
                "total": summary.total_count,
                "processed": summary.processed_count,
                "remaining": remaining,
                "exactMatch": summary.exact_count,
                "probableMatch": summary.probable_count,
                "noMatch": summary.no_match_count,
                "failed": summary.failed_count,
                "readyToBind": summary.ready_to_bind_count,
            },
            "exceptionsCount": exceptions.len(),
            "exceptions": exceptions.into_iter().take(15).collect::<Vec<_>>(),
            "note": if ver_id.is_some() {
                "精确命中项已本地持久化至 verifyId（默认不逐条展开以节省额度），可直接传给 propose_work_mutations(mode=\"bulk_bind\", from_verify_ids=[...])；若仍有 remaining > 0，可传 verify_job_id 继续下一批或由用户在抽屉卡片点击继续。"
            } else {
                "本次未生成新的绑定凭据，可按当前进度继续核实或查看例外项。"
            },
        }))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decorated_titles_get_a_second_search_only_without_exact_match() {
        let miss = json!({"matchStatus": "no_match"});
        let exact = json!({"matchStatus": "exact_match"});
        assert_eq!(
            verify_title_search_fallback("【86 -不存在的战区-】", &miss).as_deref(),
            Some("86 不存在的战区")
        );
        assert_eq!(verify_title_search_fallback("86 -不存在的战区-", &exact), None);
        assert_eq!(verify_title_search_fallback("86 不存在的战区", &miss), None);
        assert_eq!(verify_title_search_fallback("《—》", &miss), None);
    }
}
