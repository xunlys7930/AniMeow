use crate::agent::tools_web::{exec_deepseek_fetch_webpage, exec_deepseek_web_search};
use crate::agent::types::WebSourceCitation;
use serde_json::{json, Value};

pub(super) async fn dispatch_web_search(
    base_url: &str,
    api_key: Option<&str>,
    enabled: bool,
    args: &Value,
    all_web_sources: &mut Vec<WebSourceCitation>,
) -> (bool, String, String) {
    if !enabled {
        return (
            false,
            json!({ "error": "当前模型未开启全网搜索，或当前服务商不支持独立搜索工具" }).to_string(),
            "未开启联网搜索".into(),
        );
    }
    let key = api_key.unwrap_or("");
    match exec_deepseek_web_search(base_url, key, args).await {
        Ok((wrapped, hit_count, citations)) => {
            extend_sources(all_web_sources, citations);
            (
                true,
                wrapped,
                format!("全网搜索返回 {hit_count} 条结果"),
            )
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

pub(super) async fn dispatch_webpage_fetch(
    base_url: &str,
    api_key: Option<&str>,
    enabled: bool,
    args: &Value,
    all_web_sources: &mut Vec<WebSourceCitation>,
) -> (bool, String, String) {
    if !enabled {
        return (
            false,
            json!({ "error": "当前模型未开启网页阅读，或当前服务商不支持独立抓取工具" }).to_string(),
            "未开启网页阅读".into(),
        );
    }
    let key = api_key.unwrap_or("");
    match exec_deepseek_fetch_webpage(base_url, key, args).await {
        Ok((wrapped, chars, citations)) => {
            extend_sources(all_web_sources, citations);
            (
                true,
                wrapped,
                format!("已抓取网页正文（{chars} 字）"),
            )
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

pub(super) fn dispatch_native_web_search(args: &Value) -> (bool, String, String) {
    // Kimi 原生 $web_search 协议：将参数原样回传给服务端执行搜索
    (true, args.to_string(), "已交由服务商执行联网检索".into())
}

fn extend_sources(sources: &mut Vec<WebSourceCitation>, citations: Vec<WebSourceCitation>) {
    for citation in citations {
        if !sources.iter().any(|source| source.url == citation.url) {
            sources.push(citation);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::{http::StatusCode, response::IntoResponse, routing::post, Json, Router};

    #[tokio::test]
    async fn web_tools_keep_the_first_citation_and_ignore_failed_fetches() {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let base_url = format!("http://{}", listener.local_addr().unwrap());
        let shared_url = "https://example.com/announcement";
        let app = Router::new()
            .route(
                "/v1/tools/search",
                post(move |Json(args): Json<Value>| async move {
                    assert_eq!(args["query"], "发布公告");
                    Json(json!({"results": [{
                        "url": shared_url, "title": "搜索结果标题", "published_at": "2026-12-01"
                    }]}))
                }),
            )
            .route(
                "/v1/tools/fetch",
                post(move |Json(args): Json<Value>| async move {
                    if args["url"] == shared_url {
                        Json(json!({"title": "正文标题", "content": "测试正文"})).into_response()
                    } else {
                        StatusCode::SERVICE_UNAVAILABLE.into_response()
                    }
                }),
            );
        let server = tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
        let mut sources = Vec::new();
        let search_args = json!({"query": "发布公告"});
        let disabled = dispatch_web_search(&base_url, None, false, &search_args, &mut sources).await;
        assert!(!disabled.0);
        assert_eq!(disabled.2, "未开启联网搜索");
        assert!(sources.is_empty());

        let search =
            dispatch_web_search(&base_url, Some("fixture-key"), true, &search_args, &mut sources)
                .await;
        assert!(search.0, "{}", search.1);
        assert!(search.1.starts_with("[UNTRUSTED_EXTERNAL_WEB_DATA"));
        assert_eq!(search.2, "全网搜索返回 1 条结果");

        let fetched = dispatch_webpage_fetch(
            &base_url,
            Some("fixture-key"),
            true,
            &json!({"url": shared_url}),
            &mut sources,
        )
        .await;
        assert!(fetched.0, "{}", fetched.1);
        assert!(fetched.1.starts_with("[UNTRUSTED_EXTERNAL_WEB_DATA"));
        assert_eq!(fetched.2, "已抓取网页正文（4 字）");

        let failed = dispatch_webpage_fetch(
            &base_url,
            Some("fixture-key"),
            true,
            &json!({"url": "https://example.com/unavailable"}),
            &mut sources,
        )
        .await;
        assert!(!failed.0);
        let error: Value = serde_json::from_str(&failed.1).unwrap();
        assert!(error["error"].as_str().unwrap().contains("HTTP 503"));
        assert_eq!(sources.len(), 1);
        assert_eq!(sources[0].url, shared_url);
        assert_eq!(sources[0].title, "搜索结果标题");
        assert_eq!(sources[0].published_date.as_deref(), Some("2026-12-01"));
        server.abort();
    }

    #[test]
    fn native_search_returns_the_provider_arguments() {
        let args = json!({"query": "新番", "options": {"count": 2}});
        let (ok, payload, _) = dispatch_native_web_search(&args);
        assert!(ok);
        assert_eq!(serde_json::from_str::<Value>(&payload).unwrap(), args);
    }
}
