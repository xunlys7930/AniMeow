use crate::agent::registry::canonical_call_signature;
use crate::agent::tools_read::{exec_get_discovery_feed, exec_search_remote_catalog};
use crate::agent::types::ToolCallRecord;
use crate::Result;
use serde_json::Value;
use std::collections::{HashMap, HashSet};
use std::future::Future;
use std::path::Path;
use std::time::Instant;
use tokio::task::JoinSet;
use tokio_util::sync::CancellationToken;

const MAX_CONCURRENT_ONLINE_TOOLS: usize = 5;

pub(super) struct ParallelOnlineTask {
    index: usize,
    tool_name: String,
    args: Value,
}

pub(super) fn collect_batch(
    calls: &[ToolCallRecord],
    start: usize,
    allowed: &HashSet<&str>,
    disabled: &HashSet<String>,
    seen: &HashSet<String>,
    catalog_locked: bool,
) -> Vec<ParallelOnlineTask> {
    let mut batch = Vec::new();
    let mut signatures = HashSet::new();
    for (index, call) in calls.iter().enumerate().skip(start).take(MAX_CONCURRENT_ONLINE_TOOLS) {
        let Ok(args) = serde_json::from_str::<Value>(&call.arguments) else { break };
        let source = args["source"].as_str().unwrap_or("bangumi");
        let pure_read = match call.name.as_str() {
            "get_discovery_feed" => true,
            "search_remote_catalog" => {
                ["work_id", "work_ids", "result_id", "verify_job_id", "score_result_id", "relations_result_id", "relations_job_id", "keywords"]
                    .iter().all(|key| args.get(key).is_none())
                    && (!catalog_locked || source == "character")
            }
            _ => false,
        };
        if !pure_read || !allowed.contains(call.name.as_str()) || disabled.contains(&call.name) {
            break;
        }
        let signature = canonical_call_signature(&call.name, &args);
        if seen.contains(&signature) || !signatures.insert(signature) {
            break;
        }
        batch.push(ParallelOnlineTask { index, tool_name: call.name.clone(), args });
    }
    batch
}

pub(super) type PrefetchedResult = (u64, Option<Result<Value>>);

pub(super) async fn run_batch(
    dir: &Path,
    batch: Vec<ParallelOnlineTask>,
    cancel: &CancellationToken,
    deadline: tokio::time::Instant,
) -> HashMap<usize, PrefetchedResult> {
    let mut tasks = JoinSet::new();
    for task in batch {
        let dir = dir.to_path_buf();
        tasks.spawn(async move {
            let started = Instant::now();
            let execution = async {
                match task.tool_name.as_str() {
                    "get_discovery_feed" => exec_get_discovery_feed(&dir, &task.args).await,
                    _ => exec_search_remote_catalog(&dir, &task.args).await,
                }
            };
            let result = tokio::time::timeout_at(deadline, execution).await.ok();
            (task.index, (started.elapsed().as_millis() as u64, result))
        });
    }
    let mut results = HashMap::new();
    loop {
        tokio::select! {
            biased;
            _ = cancel.cancelled() => break,
            joined = tasks.join_next() => match joined {
                Some(Ok((index, result))) => { results.insert(index, result); }
                Some(Err(err)) => eprintln!("[animeow-agent] 并发联网工具异常中止: {err}"),
                None => break,
            },
        }
    }
    results
}

pub(super) async fn bounded_online_map<T, R, F, Fut>(items: Vec<T>, execute: F) -> Vec<R>
where
    T: Send + 'static,
    R: Send + 'static,
    F: Fn(T) -> Fut,
    Fut: Future<Output = R> + Send + 'static,
{
    let mut items = items.into_iter();
    let mut in_flight = JoinSet::new();
    for item in items.by_ref().take(MAX_CONCURRENT_ONLINE_TOOLS) {
        in_flight.spawn(execute(item));
    }
    let mut results = Vec::new();
    while let Some(result) = in_flight.join_next().await {
        match result {
            Ok(value) => results.push(value),
            Err(err) => eprintln!("[animeow-agent] 在线读取任务异常中止: {err}"),
        }
        if let Some(item) = items.next() {
            in_flight.spawn(execute(item));
        }
    }
    results
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{routing::post, Json, Router};
    use serde_json::json;
    use std::sync::Arc;
    use std::time::Duration;
    use tokio::sync::Barrier;

    #[test]
    fn gathers_only_contiguous_unique_authorized_reads() {
        let call = |name: &str, args: Value| ToolCallRecord {
            id: String::new(), name: name.into(), arguments: args.to_string(),
            extra_content: None,
        };
        let calls = [
            call("get_discovery_feed", json!({"page": 2})),
            call("search_remote_catalog", json!({"source":"character","bangumi_subject_id":1})),
            call("get_discovery_feed", json!({"page": 2})),
            call("search_remote_catalog", json!({"work_id":1})),
        ];
        let allowed = HashSet::from(["get_discovery_feed", "search_remote_catalog"]);
        let none = HashSet::new();
        assert_eq!(collect_batch(&calls, 0, &allowed, &none, &none, true).len(), 2);
        assert_eq!(collect_batch(&calls, 2, &allowed, &none, &none, false).len(), 1);
        assert!(collect_batch(&calls, 3, &allowed, &none, &none, false).is_empty());
        assert!(collect_batch(&calls, 0, &allowed, &HashSet::from(["get_discovery_feed".into()]), &none, false).is_empty());
    }

    #[tokio::test]
    async fn network_reads_overlap_and_keep_their_original_indexes() {
        let dir = tempfile::tempdir().unwrap();
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        crate::cloud::save_cloud_endpoint_config(
            dir.path(), &format!("http://{}", listener.local_addr().unwrap()),
        ).unwrap();
        let barrier = Arc::new(Barrier::new(2));
        let router = Router::new().route("/api/catalog/public/bangumi", post(move |Json(body): Json<Value>| {
            let barrier = barrier.clone();
            async move {
                let id: i64 = body["path"].as_str().unwrap().split('/').nth(3).unwrap().parse().unwrap();
                barrier.wait().await;
                Json(json!({"status":"success","data":[{"id":id,"name":"角色","name_cn":"已有中文名"}]}))
            }
        }));
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
        let batch = [(7, 101), (8, 102)].into_iter().map(|(index, subject_id)| ParallelOnlineTask {
            index, tool_name: "search_remote_catalog".into(),
            args: json!({"source":"character","bangumi_subject_id":subject_id}),
        }).collect();
        let cancel = CancellationToken::new();
        let deadline = tokio::time::Instant::now() + Duration::from_secs(3);
        let results = run_batch(dir.path(), batch, &cancel, deadline).await;
        assert_eq!(results[&7].1.as_ref().unwrap().as_ref().unwrap()["subjectId"], 101);
        assert_eq!(results[&8].1.as_ref().unwrap().as_ref().unwrap()["subjectId"], 102);

        cancel.cancel();
        let batch = vec![ParallelOnlineTask {
            index: 9, tool_name: "search_remote_catalog".into(),
            args: json!({"source":"character","bangumi_subject_id":103}),
        }];
        assert!(run_batch(dir.path(), batch, &cancel, deadline).await.is_empty());
        server.abort();
    }
}
