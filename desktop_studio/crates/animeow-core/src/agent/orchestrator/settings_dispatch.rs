use crate::agent::storage::{get_policy_config, save_policy_config};
use crate::agent::tools_ui::build_desktop_settings_update;
use crate::agent::types::{AgentStreamEvent, SettingsUndoRecord};
use rusqlite::Connection;
use serde_json::{json, Value};
use std::sync::Mutex;

pub(super) fn dispatch_settings_update(
    local_db: &Mutex<Connection>,
    args: &Value,
    current_settings: Option<&Value>,
    is_regenerate: bool,
    last_settings_undo: &mut Option<SettingsUndoRecord>,
    send_event: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    if is_regenerate {
        return (
            true,
            json!({
                "ok": true,
                "skipped": true,
                "note": "当前处于重新生成模式，已跳过重复修改桌面设置，请基于已有结果直接整理回复。"
            })
            .to_string(),
            "重生成模式已跳过重复改设置".into(),
        );
    }
    match build_desktop_settings_update(args, current_settings) {
        Ok(undo) => {
            // 若本次修改了 coverStoragePolicy，同步持久化至 AgentPolicyConfig 以便后端回填与入库即时生效
            if let Some(cov_pol) = undo.patch.get("coverStoragePolicy").and_then(Value::as_str) {
                let saved = (|| {
                    let local = local_db.lock().map_err(|_| {
                        crate::StudioError::InvalidInput("local_db 锁异常".into())
                    })?;
                    let mut cfg = get_policy_config(&local)?;
                    cfg.cover_storage_policy = cov_pol.to_string();
                    save_policy_config(&local, cfg)
                })();
                if let Err(err) = saved {
                    eprintln!("[animeow-agent] 同步封面策略配置失败: {err}");
                    let message = "封面存放设置暂时无法保存，请稍后重试。";
                    return (false, json!({ "error": message }).to_string(), message.into());
                }
            }
            let sum = undo.summary.clone();
            *last_settings_undo = Some(undo.clone());
            send_event(AgentStreamEvent::SettingsApplied { undo });
            (
                true,
                json!({ "ok": true, "applied": true, "summary": sum, "note": "已直接生效，并在界面提供了一键撤销按钮" }).to_string(),
                sum,
            )
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::RefCell;

    #[test]
    fn cover_policy_save_failure_leaves_settings_unapplied_and_allows_retry() {
        let dir = tempfile::tempdir().unwrap();
        let db = Mutex::new(crate::schema::init_local_db(&dir.path().join("local.db")).unwrap());
        {
            let local = db.lock().unwrap();
            save_policy_config(&local, Default::default()).unwrap();
            local.execute_batch(
                "CREATE TRIGGER fail_policy_save BEFORE INSERT ON agent_kv
                 BEGIN SELECT RAISE(ABORT, 'forced settings failure'); END;",
            ).unwrap();
        }
        let settings = json!({"coverStoragePolicy": "remote", "fontScale": "normal"});
        let patch = json!({"patch": {"coverStoragePolicy": "local", "fontScale": "comfortable"}});
        let events = RefCell::new(Vec::new());
        let emit = |event| events.borrow_mut().push(event);
        let mut undo = None;
        let failed = dispatch_settings_update(&db, &patch, Some(&settings), false, &mut undo, &emit);
        assert!(!failed.0, "{}", failed.1);
        assert!(failed.2.contains("封面存放设置暂时无法保存"));
        assert!(undo.is_none());
        assert!(events.borrow().is_empty());
        {
            let local = db.lock().unwrap();
            assert_eq!(get_policy_config(&local).unwrap().cover_storage_policy, "remote");
            local.execute_batch("DROP TRIGGER fail_policy_save;").unwrap();
        }
        let applied = dispatch_settings_update(&db, &patch, Some(&settings), false, &mut undo, &emit);
        assert!(applied.0, "{}", applied.1);
        assert_eq!(get_policy_config(&db.lock().unwrap()).unwrap().cover_storage_policy, "local");
        assert_eq!(undo.unwrap().revert_patch, settings);
        assert_eq!(events.borrow().len(), 1);
    }

    #[test]
    fn settings_event_and_undo_share_the_validated_patch() {
        let db = Mutex::new(Connection::open_in_memory().unwrap());
        let settings = json!({"fontScale": "normal"});
        let patch = json!({"patch": {"fontScale": "comfortable"}});
        let events = RefCell::new(Vec::new());
        let emit = |event| events.borrow_mut().push(event);
        let mut undo = None;

        let skipped = dispatch_settings_update(&db, &patch, Some(&settings), true, &mut undo, &emit);
        assert_eq!(serde_json::from_str::<Value>(&skipped.1).unwrap()["skipped"], true);
        let invalid = json!({"patch": {"fontScale": "invalid"}});
        let rejected = dispatch_settings_update(&db, &invalid, Some(&settings), false, &mut undo, &emit);
        assert!(!rejected.0);
        assert!(undo.is_none());
        assert!(events.borrow().is_empty());

        let applied = dispatch_settings_update(&db, &patch, Some(&settings), false, &mut undo, &emit);
        assert!(applied.0, "{}", applied.1);
        let stored = undo.unwrap();
        assert_eq!(stored.patch, patch["patch"]);
        assert_eq!(stored.revert_patch, settings);
        let events = events.into_inner();
        assert_eq!(events.len(), 1);
        let AgentStreamEvent::SettingsApplied { undo } = &events[0] else {
            panic!("expected settings event");
        };
        assert_eq!(undo.patch, stored.patch);
        assert_eq!(undo.revert_patch, stored.revert_patch);
        assert_eq!(undo.summary, stored.summary);
    }
}
