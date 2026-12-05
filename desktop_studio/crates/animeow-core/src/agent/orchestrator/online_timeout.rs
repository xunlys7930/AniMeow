use super::tool_error_json;
use crate::agent::tool_parallel::PrefetchedResult;
use serde_json::json;
use tokio::time::Instant;

pub(super) const STEP_TOOL_TIMEOUT_SECS: u64 = 90;

pub(super) fn prefetched_timeout_outcome(
    result: Option<&PrefetchedResult>,
    turn_deadline: Instant,
    limited: &mut bool,
) -> Option<(bool, String, String)> {
    matches!(result, Some((_, None))).then(|| online_tool_timeout_outcome(turn_deadline, limited))
}

pub(super) fn online_tool_timeout_outcome(
    turn_deadline: Instant,
    limited: &mut bool,
) -> (bool, String, String) {
    if Instant::now() >= turn_deadline {
        *limited = true;
        (
            false,
            json!({"error": "联网工具已到达本轮时限。"}).to_string(),
            "工具超时".into(),
        )
    } else {
        (
            false,
            tool_error_json(
                "TOOL_TIMEOUT",
                format!("该联网工具单次调用超时（>{STEP_TOOL_TIMEOUT_SECS} 秒），请缩小单次范围或基于已有结果继续。"),
            ),
            "单步工具超时".into(),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::tool_parallel::{collect_batch, run_batch};
    use crate::agent::types::ToolCallRecord;
    use axum::{extract::Query, routing::get, Json, Router};
    use serde_json::Value;
    use std::collections::{HashMap, HashSet};
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::Arc;
    use std::time::Duration;
    use tokio_util::sync::CancellationToken;

    #[tokio::test]
    async fn discovery_batch_keeps_successful_page_and_reports_other_page_timeout() {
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
                move |Query(query): Query<HashMap<String, String>>| {
                    requests.fetch_add(1, Ordering::SeqCst);
                    async move {
                        if query["offset"] == "20" {
                            std::future::pending::<()>().await;
                        }
                        Json(json!({"data": [{"id": 501, "title": "测试游戏"}]}))
                    }
                }
            }),
        );
        let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });

        let calls = [1, 2].map(|page| ToolCallRecord {
            id: format!("discovery_{page}"),
            name: "get_discovery_feed".into(),
            arguments: json!({"kind": "game", "page": page}).to_string(),
            extra_content: None,
        });
        let allowed = HashSet::from(["get_discovery_feed"]);
        let empty = HashSet::new();
        let batch = collect_batch(&calls, 0, &allowed, &empty, &empty, false);
        let cancel = CancellationToken::new();
        let step_deadline = Instant::now() + Duration::from_secs(2);
        let results = run_batch(dir.path(), batch, &cancel, step_deadline).await;
        server.abort();

        let page = results[&0].1.as_ref().unwrap().as_ref().unwrap();
        assert_eq!(page["items"][0]["title"], "测试游戏");
        assert_eq!(requests.load(Ordering::SeqCst), 2);
        let mut limited = false;
        let turn_deadline = Instant::now() + Duration::from_secs(10);
        assert!(prefetched_timeout_outcome(results.get(&0), turn_deadline, &mut limited).is_none());
        let receipt = prefetched_timeout_outcome(results.get(&1), turn_deadline, &mut limited).unwrap();
        assert_eq!(receipt, online_tool_timeout_outcome(turn_deadline, &mut limited));
        assert!(!receipt.0);
        let payload: Value = serde_json::from_str(&receipt.1).unwrap();
        assert_eq!(payload["code"], "TOOL_TIMEOUT");
        assert!(!limited);

        let turn_deadline = Instant::now();
        let receipt = prefetched_timeout_outcome(results.get(&1), turn_deadline, &mut limited).unwrap();
        assert!(limited);
        assert_eq!(receipt, online_tool_timeout_outcome(turn_deadline, &mut limited));
        let payload: Value = serde_json::from_str(&receipt.1).unwrap();
        assert_eq!(payload["error"], "联网工具已到达本轮时限。");
    }
}
