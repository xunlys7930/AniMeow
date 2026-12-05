use animeow_core::agent::{
    commit_mcp_call_proposal, create_mcp_call_proposal, create_session, get_policy_config,
    load_proposal, load_session_messages, load_session_proposals, load_session_trajectory,
    reject_proposal, run_agent_turn, save_mcp_server, save_policy_config, save_profile,
    AgentRuntimeHandles, AgentStreamEvent, ProposalStatus, SendAgentMessageInput,
};
use animeow_core::schema::{init_local_db, init_sync_db};
use axum::{
    body::Body, extract::State, http::StatusCode, response::IntoResponse, routing::post, Json,
    Router,
};
use serde_json::{json, Value};
use std::io;
use std::pin::Pin;
use std::sync::{
    atomic::{AtomicBool, AtomicUsize, Ordering},
    Arc, Mutex,
};
use std::task::{Context, Poll};
use std::time::Duration;
use tokio::io::{AsyncRead, ReadBuf};
use tokio::sync::Notify;
use tokio_util::io::ReaderStream;
use tokio_util::sync::CancellationToken;

struct InterruptedBody;

impl AsyncRead for InterruptedBody {
    fn poll_read(
        self: Pin<&mut Self>,
        _: &mut Context<'_>,
        _: &mut ReadBuf<'_>,
    ) -> Poll<io::Result<()>> {
        Poll::Ready(Err(io::ErrorKind::ConnectionReset.into()))
    }
}

#[derive(Default)]
struct ServerState {
    calls: AtomicUsize,
    redirect_listing: AtomicBool,
    redirected_requests: AtomicUsize,
    hold_listing: AtomicBool,
    started: Notify,
    release: Notify,
}

async fn mock_service(State(state): State<Arc<ServerState>>, Json(request): Json<Value>) -> impl IntoResponse {
    let mut result = json!({"protocolVersion": "2025-03-26", "capabilities": {}});
    if request["method"] == "tools/list" {
        if state.hold_listing.load(Ordering::SeqCst) {
            state.started.notify_one();
            state.release.notified().await;
        }
        if state.redirect_listing.load(Ordering::SeqCst) {
            return (StatusCode::TEMPORARY_REDIRECT, [("location", "/redirected")]).into_response();
        }
        result = json!({"tools": [
            {"name": "search_notes", "description": "Search notes", "inputSchema": {"type": "object"}},
            {"name": "create_note", "description": "Create a note", "inputSchema": {"type": "object"}},
            {"name": "search_private", "description": "Search private notes", "inputSchema": {"type": "object"}},
            {"name": "search_blocked", "description": "Search blocked notes", "inputSchema": {"type": "object"}},
            {"name": "search_action", "description": "Write a note", "inputSchema": {"type": "object"}},
            {"name": "hold_read", "description": "Read notes", "inputSchema": {"type": "object"}}
        ]});
    } else if request["method"] == "tools/call" {
        state.calls.fetch_add(1, Ordering::SeqCst);
        result = json!({"content": [{"type": "text", "text": "本机测试成功"}]});
        match request["params"]["name"].as_str() {
            Some("hold_write" | "hold_read") => {
                state.started.notify_one();
                state.release.notified().await;
            }
            Some("disconnect_write") => return Body::from_stream(ReaderStream::new(InterruptedBody)).into_response(),
            Some("empty_write") => return StatusCode::NO_CONTENT.into_response(),
            Some("failed_write") => result["isError"] = json!(true),
            Some("mismatched_write") => return Json(json!({"jsonrpc":"2.0","id":99,"result":result})).into_response(),
            Some("redirect_write") => return (StatusCode::TEMPORARY_REDIRECT, [("location", "/mcp")]).into_response(),
            _ => {}
        }
    }
    Json(json!({"jsonrpc": "2.0", "id": request["id"], "result": result})).into_response()
}

#[tokio::test]
async fn mcp_turn_preserves_discovery_dispatch_and_confirmation_boundaries() {
    let dir = tempfile::tempdir().unwrap();
    let local = init_local_db(&dir.path().join("local.db")).unwrap();
    let sync = init_sync_db(&dir.path().join("sync.db")).unwrap();
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let base = format!("http://{}", listener.local_addr().unwrap());
    let server_name = "本机测试服务";
    save_mcp_server(&local, dir.path(), serde_json::from_value(json!({
        "name": server_name, "transport": "http", "enabled": true,
        "endpointOrCmd": format!("{base}/mcp"),
        "disabledTools": ["search_blocked"],
        "requireConfirmTools": ["search_private"]
    })).unwrap()).unwrap();
    let profile = save_profile(&local, dir.path(), serde_json::from_value(json!({
        "name": "fixture", "providerId": "custom", "model": "fixture",
        "baseUrl": format!("{base}/v1"), "supportsTools": true, "isDefault": true
    })).unwrap()).unwrap();
    let mut policy = get_policy_config(&local).unwrap();
    policy.enabled_groups.mcp = true;
    policy.trust_mode = "quick_log".into();
    save_policy_config(&local, policy.clone()).unwrap();
    let handles = AgentRuntimeHandles {
        studio_data_dir: dir.path().into(),
        local_db: Arc::new(Mutex::new(local)),
        sync_db: Arc::new(Mutex::new(sync)),
    };
    let state = Arc::new(ServerState::default());
    let next_calls = Arc::new(Mutex::new(None::<Vec<(&str, Value)>>));
    let app = Router::new().route("/mcp", post(mock_service))
        .route("/redirected", post(|State(state): State<Arc<ServerState>>| async move {
            state.redirected_requests.fetch_add(1, Ordering::SeqCst);
            StatusCode::BAD_REQUEST
        }))
        .with_state(state.clone())
        .route("/v1/chat/completions", post({
            let next_calls = next_calls.clone();
            move |Json(request): Json<Value>| {
                let next_calls = next_calls.clone();
                async move {
                    let title_request = request["messages"][0]["content"].as_str()
                        .is_some_and(|text| text.contains("你是对话标题概括助手"));
                    let calls = if title_request { None } else { next_calls.lock().unwrap().take() };
                    let (delta, reason) = match calls {
                        Some(calls) => {
                            let calls: Vec<_> = calls.into_iter().enumerate()
                                .map(|(index, (name, args))| json!({
                                    "id": format!("mcp_{index}"), "index": index, "type": "function",
                                    "function": {"name": name, "arguments": args.to_string()}
                                })).collect();
                            (json!({"tool_calls": calls}), "tool_calls")
                        }
                        None => (json!({"content": "已处理。"}), "stop"),
                    };
                    let frame = json!({"choices": [{"index": 0, "delta": delta, "finish_reason": reason}]});
                    ([("content-type", "text/event-stream")], format!("data: {frame}\n\ndata: [DONE]\n\n"))
                }
            }
        }));
    let server = tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    let call = |name| ("mcp_call_tool", json!({"server_name": server_name, "tool_name": name}));
    let proposal_events = Arc::new(AtomicUsize::new(0));
    let run = |run_id: &str, calls, cancel| {
        let session = create_session(&handles.local_db.lock().unwrap(), None, Some(&profile.id), None).unwrap();
        *next_calls.lock().unwrap() = Some(calls);
        let input = SendAgentMessageInput {
            session_id: session.id.clone(), profile_id: Some(profile.id.clone()),
            user_message: "测试外部工具".into(), slash_command: None, context_chip: None,
            current_settings: None, regenerate_message_id: None, session_autopilot: false,
            attached_file: None,
        };
        let events = proposal_events.clone();
        let handles = handles.clone();
        let run_id = run_id.to_owned();
        async move {
            run_agent_turn(handles, run_id, input, cancel, move |event| {
                if matches!(event.event, AgentStreamEvent::ProposalCreated { .. }) {
                    events.fetch_add(1, Ordering::SeqCst);
                }
            }).await;
            session.id
        }
    };
    let list_id = run("mcp-list", vec![("mcp_list_tools", json!({"server_name": server_name}))],
                      CancellationToken::new()).await;
    let outputs = |session_id: &str| -> Vec<String> {
        load_session_messages(&handles.local_db.lock().unwrap(), session_id).unwrap().into_iter()
            .filter(|msg| msg.role == "tool").map(|msg| msg.content).collect()
    };
    let listed: Value = serde_json::from_str(&outputs(&list_id)[0]).unwrap();
    let tools = listed["servers"][0]["tools"].as_array().unwrap();
    assert_eq!(listed["totalTools"], 5);
    assert_eq!(tools[0]["requiresConfirm"], false);
    assert_eq!(tools[1]["requiresConfirm"], true);
    assert_eq!(tools[2]["requiresConfirm"], true);
    assert_eq!(tools[3]["name"], "search_action");
    assert_eq!(tools[3]["requiresConfirm"], true);

    let turn_id = run("mcp-dispatch", vec![call("search_notes"), call("search_blocked"),
        call("create_note"), call("search_private"), call("search_other")],
        CancellationToken::new()).await;
    let returned = outputs(&turn_id);
    assert!(returned[0].starts_with("[UNTRUSTED_EXTERNAL_MCP_DATA"));
    assert!(returned[1].contains("已被用户禁用"));
    let proposals = load_session_proposals(&handles.local_db.lock().unwrap(), &turn_id).unwrap();
    assert_eq!(proposals.len(), 3);
    assert_eq!(proposal_events.load(Ordering::SeqCst), 3);
    for proposal in &proposals {
        assert_eq!(proposal.status, ProposalStatus::Pending);
        assert!(returned[2..].iter().any(|message| message.contains(&proposal.id)));
    }
    assert_eq!(state.calls.load(Ordering::SeqCst), 1);

    state.redirect_listing.store(true, Ordering::SeqCst);
    let uncertain_id = run("mcp-uncertain", vec![call("search_notes")], CancellationToken::new()).await;
    state.redirect_listing.store(false, Ordering::SeqCst);
    let uncertain = load_session_proposals(&handles.local_db.lock().unwrap(), &uncertain_id).unwrap();
    assert_eq!(uncertain.len(), 1);
    assert_eq!(uncertain[0].status, ProposalStatus::Pending);
    assert_eq!(state.redirected_requests.load(Ordering::SeqCst), 0);
    assert_eq!(state.calls.load(Ordering::SeqCst), 1);

    for (run_id, tool) in [
        ("mcp-mutation", "create_note"),
        ("mcp-required", "search_private"),
        ("mcp-description", "search_action"),
        ("mcp-unlisted", "search_unknown"),
    ] {
        let id = run(run_id, vec![call(tool)], CancellationToken::new()).await;
        let proposals = load_session_proposals(&handles.local_db.lock().unwrap(), &id).unwrap();
        assert_eq!(proposals.len(), 1, "{tool} must wait for confirmation");
        assert_eq!(proposals[0].status, ProposalStatus::Pending);
        assert_eq!(state.calls.load(Ordering::SeqCst), 1);
    }
    assert_eq!(state.calls.load(Ordering::SeqCst), 1);

    for (hold_listing, tool, expected_calls) in [(true, "search_notes", 1), (false, "hold_read", 2)] {
        state.hold_listing.store(hold_listing, Ordering::SeqCst);
        let cancel = CancellationToken::new();
        let stopped_id = tokio::time::timeout(Duration::from_secs(5), async {
            let (id, ()) = tokio::join!(
                run(tool, vec![call(tool), call("create_note")], cancel.clone()),
                async { state.started.notified().await; cancel.cancel(); },
            );
            id
        }).await.unwrap();
        let local = handles.local_db.lock().unwrap();
        let stopped = load_session_trajectory(&local, &stopped_id).unwrap();
        assert_eq!(stopped.events.last().unwrap().payload["cancelled"], true);
        assert!(load_session_proposals(&local, &stopped_id).unwrap().is_empty());
        assert_eq!(state.calls.load(Ordering::SeqCst), expected_calls);
    }
    let confirmed = commit_mcp_call_proposal(&handles.local_db, dir.path(), &uncertain[0].id)
        .await.unwrap();
    assert_eq!(confirmed.proposal.status, ProposalStatus::Applied);
    assert_eq!(state.calls.load(Ordering::SeqCst), 3);
    server.abort();
}

#[tokio::test]
async fn confirmed_mcp_proposal_dispatches_once_and_never_replays_an_unknown_result() {
    let dir = tempfile::tempdir().unwrap();
    let local_path = dir.path().join("desktop_local.db");
    let local = Arc::new(Mutex::new(init_local_db(&local_path).unwrap()));
    let other_window = Arc::new(Mutex::new(init_local_db(&local_path).unwrap()));
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let state = Arc::new(ServerState::default());
    let app = Router::new().route("/mcp", post(mock_service)).with_state(state.clone());
    {
        let local = local.lock().unwrap();
        save_mcp_server(&local, dir.path(), serde_json::from_value(json!({
            "name": "本机测试服务", "transport": "http", "enabled": true,
            "endpointOrCmd": format!("http://{}/mcp", listener.local_addr().unwrap())
        })).unwrap()).unwrap();
    }
    let server = tokio::spawn(async move { axum::serve(listener, app).await.unwrap() });
    let session = create_session(&local.lock().unwrap(), None, None, None).unwrap();
    let proposal = |name: &str| {
        create_mcp_call_proposal(&local.lock().unwrap(), &session.id, "本机测试服务", name, &json!({})).unwrap()
    };
    let confirm_in_background = |id: String| {
        let db = local.clone();
        let root = dir.path().to_owned();
        tokio::spawn(async move { commit_mcp_call_proposal(&db, &root, &id).await })
    };
    let first = proposal("hold_write");
    let in_flight = confirm_in_background(first.id.clone());
    tokio::time::timeout(Duration::from_secs(5), state.started.notified()).await.unwrap();
    assert!(commit_mcp_call_proposal(&other_window, dir.path(), &first.id).await.is_err());
    assert!(reject_proposal(&other_window.lock().unwrap(), &first.id).is_err());
    assert_eq!(state.calls.load(Ordering::SeqCst), 1);
    state.release.notify_one();
    let result = in_flight.await.unwrap().unwrap();
    assert_eq!(result.proposal.status, ProposalStatus::Applied);
    assert_eq!(result.applied_count, 1);
    let saved = load_proposal(&other_window.lock().unwrap(), &first.id).unwrap().unwrap().0;
    assert_eq!(saved.status, ProposalStatus::Applied);
    assert!(commit_mcp_call_proposal(&other_window, dir.path(), &first.id).await.is_err());

    for (index, tool) in ["disconnect_write", "empty_write", "failed_write", "mismatched_write", "redirect_write"].into_iter().enumerate() {
        let pending = proposal(tool);
        let result = commit_mcp_call_proposal(&local, dir.path(), &pending.id).await.unwrap();
        assert_eq!(result.applied_count, 0);
        assert_eq!(result.proposal.status, ProposalStatus::Unconfirmed);
        assert!(result.proposal.applied_at.is_none());
        let reopened = Arc::new(Mutex::new(init_local_db(&local_path).unwrap()));
        let saved = load_proposal(&reopened.lock().unwrap(), &pending.id).unwrap().unwrap().0;
        assert_eq!(saved.status, ProposalStatus::Unconfirmed);
        assert!(commit_mcp_call_proposal(&reopened, dir.path(), &pending.id).await.is_err());
        assert_eq!(state.calls.load(Ordering::SeqCst), index + 2);
    }

    let interrupted = proposal("hold_write");
    let in_flight = confirm_in_background(interrupted.id.clone());
    tokio::time::timeout(Duration::from_secs(5), state.started.notified()).await.unwrap();
    in_flight.abort();
    assert!(in_flight.await.unwrap_err().is_cancelled());
    assert!(commit_mcp_call_proposal(&other_window, dir.path(), &interrupted.id).await.is_err());
    assert_eq!(state.calls.load(Ordering::SeqCst), 7);
    state.release.notify_one();
    server.abort();
}
