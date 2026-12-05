use animeow_core::agent::storage::{
    create_verify_job_from_items, get_verify_job_summary, load_verify_batch_bindings,
    load_verify_job_items,
};
use animeow_core::agent::tools_read::run_verify_job_batch;
use animeow_core::cloud::save_cloud_endpoint_config;
use animeow_core::repository::query_curator_items;
use animeow_core::schema::{init_local_db, init_sync_db};
use axum::{routing::post, Json, Router};
use rusqlite::Connection;
use serde_json::{json, Value};
use std::sync::Mutex;
use tempfile::TempDir;
use tokio::task::JoinHandle;

async fn verify_job_fixture() -> (TempDir, Mutex<Connection>, String, JoinHandle<()>) {
    let dir = tempfile::tempdir().unwrap();
    let sync = init_sync_db(&dir.path().join("sync.db")).unwrap();
    let local = init_local_db(&dir.path().join("local.db")).unwrap();
    sync.execute_batch(
        "INSERT INTO animes (id, title, airDate, totalEpisodes)
         VALUES (1, 'Verify Alpha', '2025-01-10', 12),
                (2, 'Verify Beta', '2025-01-10', 12);",
    )
    .unwrap();
    let items = query_curator_items(&sync, &local).unwrap();
    let job = create_verify_job_from_items(&local, "test-session", "test-library", "anime", &items)
        .unwrap();

    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let endpoint = format!("http://{}", listener.local_addr().unwrap());
    save_cloud_endpoint_config(dir.path(), &endpoint).unwrap();
    let router = Router::new().route(
        "/api/catalog/public/bangumi",
        post(|Json(req): Json<Value>| async move {
            let title = req["body"]["keyword"].as_str().unwrap();
            let id = if title == "Verify Alpha" { 501 } else { 502 };
            Json(json!({"data": {"data": [{
                "id": id, "type": 2, "name": title, "name_cn": title,
                "date": "2025-01-10", "eps": 12
            }]}}))
        }),
    );
    let server = tokio::spawn(async move { axum::serve(listener, router).await.unwrap() });
    (dir, Mutex::new(local), job.id, server)
}

#[tokio::test]
async fn failed_receipt_write_rolls_back_job_step_and_can_resume() {
    let (dir, local, job, server) = verify_job_fixture().await;
    local.lock().unwrap().execute_batch(
        "CREATE TRIGGER fail_verify_receipt BEFORE INSERT ON agent_tool_artifacts
         WHEN NEW.tool_name = 'verify_batch_result'
         BEGIN SELECT RAISE(ABORT, 'forced verify receipt failure'); END;",
    )
    .unwrap();

    let failed = run_verify_job_batch(dir.path(), &local, &job, 1, false).await;
    assert!(matches!(failed, Err(animeow_core::StudioError::Database(_))));
    {
        let conn = local.lock().unwrap();
        let summary = get_verify_job_summary(&conn, &job).unwrap().unwrap();
        assert_eq!(summary.processed_count, 0);
        assert!(summary.verify_ids.is_empty());
        assert_eq!(load_verify_job_items(&conn, &job, Some("pending")).unwrap().len(), 2);
        conn.execute_batch("DROP TRIGGER fail_verify_receipt;").unwrap();
    }

    let resumed = run_verify_job_batch(dir.path(), &local, &job, 1, false).await.unwrap();
    assert_eq!(resumed["processedThisStep"], 1);
    assert_eq!(resumed["summary"]["remaining"], 1);
    let receipt = resumed["verifyId"].as_str().unwrap();
    let bindings = load_verify_batch_bindings(&local.lock().unwrap(), receipt, Some("test-session")).unwrap();
    assert_eq!(bindings.len(), 1);

    let done = run_verify_job_batch(dir.path(), &local, &job, 1, false).await.unwrap();
    assert_eq!(done["status"], "completed");
    assert_eq!(done["summary"]["processed"], 2);
    assert_eq!(done["verifyIds"].as_array().unwrap().len(), 2);
    server.abort();
}

#[tokio::test]
async fn overlapping_continue_steps_record_each_work_once() {
    let (dir, local, job, server) = verify_job_fixture().await;
    let (first, second) = tokio::join!(
        run_verify_job_batch(dir.path(), &local, &job, 1, false),
        run_verify_job_batch(dir.path(), &local, &job, 1, false),
    );
    let first = first.unwrap();
    let second = second.unwrap();
    assert_eq!(
        first["processedThisStep"].as_u64().unwrap()
            + second["processedThisStep"].as_u64().unwrap(),
        1,
    );
    let conn = local.lock().unwrap();
    let summary = get_verify_job_summary(&conn, &job).unwrap().unwrap();
    assert_eq!(summary.processed_count, 1);
    assert_eq!(summary.verify_ids.len(), 1);
    assert_eq!(load_verify_job_items(&conn, &job, Some("pending")).unwrap().len(), 1);
    server.abort();
}

#[tokio::test]
async fn unavailable_rejection_records_stop_verification() {
    let (dir, local, job, server) = verify_job_fixture().await;
    local.lock().unwrap().execute_batch(
        "ALTER TABLE agent_verify_rejections RENAME TO unavailable_rejections;",
    )
    .unwrap();
    let failed = run_verify_job_batch(dir.path(), &local, &job, 1, false).await;
    assert!(matches!(failed, Err(animeow_core::StudioError::Database(_))));
    let conn = local.lock().unwrap();
    assert_eq!(load_verify_job_items(&conn, &job, Some("pending")).unwrap().len(), 2);
    assert!(get_verify_job_summary(&conn, &job).unwrap().unwrap().verify_ids.is_empty());
    server.abort();
}
