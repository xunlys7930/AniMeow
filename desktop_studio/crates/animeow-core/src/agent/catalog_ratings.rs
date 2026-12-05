use crate::agent::orchestrator::AgentRuntimeHandles;
use crate::agent::storage::load_library_result;
use crate::agent::tool_parallel::bounded_online_map;
use crate::cloud::fetch_bangumi_subject_detail_via_server_first;
use crate::repository::CuratorItem;
use crate::{Result, StudioError};
use serde_json::{json, Value};
use std::collections::HashMap;

pub(super) fn bangumi_binding(item: &CuratorItem) -> Option<i64> {
    let primary = if item.external_source.as_deref() == Some("bangumi") {
        item.external_id.as_deref()
    } else {
        None
    };
    [primary, item.secondary_bangumi_id.as_deref()].into_iter().flatten()
        .find_map(|id| id.trim().parse::<i64>().ok().filter(|id| *id > 0))
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::post, Json, Router};
    use std::sync::{Arc, Mutex};

    #[tokio::test]
    async fn reads_only_bound_ids_and_reports_page_coverage() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, externalSource, externalId)
             VALUES (1, 'A', 'bangumi', '101'), (2, 'B', 'bangumi', '102'),
                    (3, 'C', 'bangumi', '103'), (4, 'D', NULL, NULL);",
        ).unwrap();
        let mut items = crate::repository::query_curator_items(&sync, &local).unwrap();
        items.sort_by_key(|item| item.id);
        let session = crate::agent::storage::create_session(&local, Some("评分"), None, None).unwrap();
        let (result_id, _) = crate::agent::storage::save_tool_artifact(
            &local, &session.id, "library_result", &serde_json::to_string(&items).unwrap(), 0,
        ).unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(), &format!("http://{}", listener.local_addr().unwrap()),
        ).unwrap();
        let router = Router::new().route("/api/catalog/public/bangumi", post(|Json(body): Json<Value>| async move {
            let id: i64 = body["path"].as_str().unwrap().rsplit('/').next().unwrap().parse().unwrap();
            let score = match id { 101 => 7.8, 102 => 8.9, 103 => 0.0, _ => panic!("意外的条目 {id}") };
            Json(json!({"status":"success","data":{"id":id,"rating":{"score":score}}}))
        }));
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
        let mut args = json!({"source":"bangumi","score_result_id":result_id,"limit":2});
        assert!(read_bangumi_scores(&handles, "wrong-session", &args, true).await.is_err());
        let first = read_bangumi_scores(&handles, &session.id, &args, true).await.unwrap();
        assert_eq!(first["results"][0]["workId"], 2);
        assert_eq!(first["results"][1]["workId"], 1);
        args["offset"] = first["nextOffset"].clone();
        let last = read_bangumi_scores(&handles, &session.id, &args, true).await.unwrap();
        assert_eq!(last["unratedCount"], 1);
        assert_eq!(last["unboundCount"], 1);
        assert_eq!(last["failedCount"], 0);
        assert_eq!(last["hasMore"], false);
        server.abort();
    }
}

pub(super) async fn read_bangumi_scores(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    args: &Value,
    read_enabled: bool,
) -> Result<Value> {
    let result_id = args["score_result_id"].as_str().filter(|id| !id.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("请选择当前对话保存的藏品清单。".into()))?;
    if !read_enabled || args["source"] != "bangumi" {
        return Err(StudioError::InvalidInput("查询藏品公开评分需要读库权限及 Bangumi 来源。".into()));
    }
    if ["work_id", "work_ids", "result_id", "verify_job_id", "relations_result_id", "relations_job_id", "keyword", "keywords"]
        .iter().any(|key| args.get(key).is_some_and(|value| !value.is_null()))
    {
        return Err(StudioError::InvalidInput("公开评分查询不能与作品检索或核实参数混用。".into()));
    }
    let items = {
        let local = handles.local_db.lock()
            .map_err(|_| StudioError::InvalidInput("暂时无法读取藏品清单。".into()))?;
        load_library_result(&local, result_id, Some(session_id))?
    };
    let offset = args["offset"].as_u64().unwrap_or(0).min(items.len() as u64) as usize;
    let limit = args["limit"].as_u64().unwrap_or(30).clamp(1, 50) as usize;
    let end = (offset + limit).min(items.len());
    let page = &items[offset..end];
    let mut subject_ids: Vec<_> = page.iter().filter_map(bangumi_binding).collect();
    subject_ids.sort_unstable();
    subject_ids.dedup();

    let scores: HashMap<_, _> = bounded_online_map(subject_ids, |id| {
        let dir = handles.studio_data_dir.clone();
        async move {
            let result = fetch_bangumi_subject_detail_via_server_first(&dir, &id.to_string())
                .await
                .map(|detail| detail.public_score);
            (id, result)
        }
    }).await.into_iter().collect();

    let mut unbound = 0;
    let mut unrated = 0;
    let mut failed = 0;
    let mut ranked = Vec::new();
    for item in page {
        let Some(id) = bangumi_binding(item) else {
            unbound += 1;
            continue;
        };
        match scores.get(&id) {
            Some(Ok(Some(score))) => ranked.push((item, id, *score)),
            Some(Ok(None)) => unrated += 1,
            Some(Err(err)) => {
                eprintln!("[animeow-agent] 无法获取 Bangumi 条目 {id} 的评分: {err}");
                failed += 1;
            }
            None => failed += 1,
        }
    }
    ranked.sort_by(|(left, _, a), (right, _, b)| {
        b.total_cmp(a).then_with(|| (&left.kind, left.id).cmp(&(&right.kind, right.id)))
    });
    let results: Vec<_> = ranked.into_iter().map(|(item, id, score)| json!({
        "workId": item.id,
        "kind": item.kind,
        "subjectId": id,
        "publicScore": score,
    })).collect();
    Ok(json!({
        "mode": "bangumi_score_page", "source": "bangumi",
        "resultId": result_id, "total": items.len(), "offset": offset, "checked": page.len(),
        "hasMore": end < items.len(), "nextOffset": (end < items.len()).then_some(end),
        "scoredCount": results.len(), "unboundCount": unbound, "unratedCount": unrated,
        "failedCount": failed, "results": results,
        "note": "结果按本页公开分排序。跨页榜单需合并排序；未绑定、未评分和读取失败的作品未参与排序。",
    }))
}
