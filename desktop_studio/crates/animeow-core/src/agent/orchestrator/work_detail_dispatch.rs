use super::{classify_error_code, tool_error_json, AgentRuntimeHandles};
use crate::agent::tools_read::exec_get_work_detail_with_dir;
use chrono::Utc;
use serde_json::{json, Value};

pub(super) async fn dispatch_work_detail(
    handles: &AgentRuntimeHandles,
    args: &Value,
    allow_online: bool,
) -> (bool, String, String) {
    let res = (|| {
        let sync = handles
            .sync_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("sync_db 锁异常".into()))?;
        let local = handles
            .local_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
        exec_get_work_detail_with_dir(&sync, &local, Some(&handles.studio_data_dir), args)
    })();
    match res {
        Ok(mut v) => {
            // D5 / #17：默认不阻塞读库，仅在显式传 probe_cover=true 且联网允许时，并发短超时探测未缓存的远程封面（单次上限 5 条）
            let should_probe_cover = allow_online
                && args
                    .get("probe_cover")
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
            if should_probe_cover {
                let mut to_probe = Vec::<String>::new();
                let collect_url = |obj: &Value, buf: &mut Vec<String>| {
                    if obj.get("coverType").and_then(Value::as_str) == Some("remote")
                        && obj.get("coverUpdatedAt").is_none_or(Value::is_null)
                    {
                        if let Some(u) = obj.get("coverUrl").and_then(Value::as_str) {
                            if !buf.iter().any(|x| x == u) && buf.len() < 5 {
                                buf.push(u.to_string());
                            }
                        }
                    }
                };
                if let Some(arr) = v.get("items").and_then(Value::as_array) {
                    for it in arr {
                        collect_url(it, &mut to_probe);
                    }
                } else {
                    collect_url(&v, &mut to_probe);
                }
                if !to_probe.is_empty() {
                    let mut join_set = tokio::task::JoinSet::new();
                    for u in to_probe {
                        join_set.spawn(async move {
                            let ok = tokio::time::timeout(
                                std::time::Duration::from_secs(4),
                                crate::cloud::probe_remote_cover_available(&u),
                            )
                            .await
                            .unwrap_or(false);
                            (u, ok)
                        });
                    }
                    let mut probed = std::collections::HashMap::<String, (bool, String)>::new();
                    while let Some(res) = join_set.join_next().await {
                        if let Ok((u, ok)) = res {
                            let ts = Utc::now().to_rfc3339();
                            if let Ok(local) = handles.local_db.lock() {
                                if let Err(err) = crate::agent::storage::save_cached_cover_probe(&local, &u, ok) {
                                    eprintln!("[animeow-agent] 缓存封面探测结果失败 ({u}): {err}");
                                }
                            }
                            probed.insert(u, (ok, ts));
                        }
                    }
                    let apply_probe = |obj: &mut Value| {
                        if let Some(u) = obj.get("coverUrl").and_then(Value::as_str).map(str::to_string) {
                            if let Some((ok, ts)) = probed.get(&u) {
                                obj["coverAvailable"] = json!(*ok);
                                obj["missingCover"] = json!(!*ok);
                                obj["coverUpdatedAt"] = json!(ts);
                                if let Some(c) = obj.get_mut("cover").and_then(Value::as_object_mut) {
                                    c.insert("available".into(), json!(*ok));
                                }
                            }
                        }
                    };
                    if let Some(arr) = v.get_mut("items").and_then(Value::as_array_mut) {
                        for it in arr {
                            apply_probe(it);
                        }
                    } else {
                        apply_probe(&mut v);
                    }
                }
            }
            let summary = if v.get("mode").and_then(|x| x.as_str()) == Some("batch") {
                let found = v.get("foundCount").and_then(|x| x.as_u64()).unwrap_or(0);
                let req = v.get("requested").and_then(|x| x.as_u64()).unwrap_or(0);
                format!("批量读取 {found}/{req} 部作品详情")
            } else if v.get("ambiguous").and_then(|x| x.as_bool()).unwrap_or(false) {
                "命中多部同名作品，待确认".into()
            } else if let Some(t) = v.get("title").and_then(|x| x.as_str()) {
                if v.get("deleted").and_then(|x| x.as_bool()).unwrap_or(false) {
                    format!("已读取回收站条目《{t}》")
                } else {
                    format!("已读取《{t}》")
                }
            } else {
                "未找到对应作品".into()
            };
            (true, v.to_string(), summary)
        }
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::schema::{init_local_db, init_sync_db};
    use std::sync::{Arc, Mutex};

    #[tokio::test]
    async fn work_detail_skips_remote_cover_probe_without_online_permission() {
        let dir = tempfile::tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = init_local_db(&dir.path().join("local.db")).unwrap();
        sync.execute(
            "INSERT INTO animes (id, title, coverUrl, status, createdAt)
             VALUES (1, '示例作品', 'https://example.com/cover.jpg', '在看', '2026-12-02')",
            [],
        )
        .unwrap();
        let handles = AgentRuntimeHandles {
            studio_data_dir: dir.path().into(),
            sync_db: Arc::new(Mutex::new(sync)),
            local_db: Arc::new(Mutex::new(local)),
        };
        let args = json!({"kind": "anime", "work_id": 1, "probe_cover": true});
        let (ok, payload, summary) = dispatch_work_detail(&handles, &args, false).await;
        assert!(ok, "{payload}");
        assert_eq!(summary, "已读取《示例作品》");
        let detail: Value = serde_json::from_str(&payload).unwrap();
        assert_eq!(detail["coverType"], "remote");
        assert_eq!(detail["coverUrl"], "https://example.com/cover.jpg");
        assert!(detail["coverUpdatedAt"].is_null());
        assert!(detail["coverAvailable"].is_null());
    }
}
