use crate::agent::storage::recall_memories_local_with_tier;
use crate::agent::tools_ui::exec_update_user_memory;
use crate::agent::types::{AgentStreamEvent, MemoryChangeEvent};
use rusqlite::Connection;
use serde_json::{json, Value};
use std::sync::Mutex;

pub(super) fn dispatch_recall(
    local_db: &Mutex<Connection>,
    args: &Value,
) -> (bool, String, String) {
    let res: crate::Result<Value> = (|| {
        let query = args.get("query").and_then(|v| v.as_str()).unwrap_or("");
        let cat = args.get("category").and_then(|v| v.as_str());
        let tier = args.get("tier").and_then(|v| v.as_str());
        let match_mode = args.get("match_mode").and_then(|v| v.as_str()).unwrap_or("and");
        let local = local_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
        let hits = recall_memories_local_with_tier(&local, query, cat, tier, match_mode)?;
        Ok(json!({
            "count": hits.len(),
            "tier": tier.unwrap_or("all"),
            "matchMode": match_mode,
            "memories": hits.into_iter().map(|m| json!({
                "id": m.id,
                "category": m.category,
                "tier": m.tier,
                "content": m.content,
            })).collect::<Vec<_>>(),
        }))
    })();
    match res {
        Ok(v) => {
            let cnt = v.get("count").and_then(|x| x.as_u64()).unwrap_or(0);
            (true, v.to_string(), format!("召回 {cnt} 条记忆"))
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

pub(super) fn dispatch_update(
    local_db: &Mutex<Connection>,
    args: &Value,
    is_regenerate: bool,
    all_memory_events: &mut Vec<MemoryChangeEvent>,
    send_ev: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    if is_regenerate {
        return (
            true,
            json!({
                "ok": true,
                "skipped": true,
                "note": "当前处于重新生成模式，已跳过重复写入长期记忆，请直接整理回复。"
            })
            .to_string(),
            "重生成模式已跳过重复写记忆".into(),
        );
    }
    let res = (|| {
        let local = local_db
            .lock()
            .map_err(|_| crate::StudioError::InvalidInput("local_db 锁异常".into()))?;
        exec_update_user_memory(&local, args)
    })();
    match res {
        Ok((val, mem_ev)) => {
            let lbl = if mem_ev.action == "deleted" {
                mem_ev.content.clone()
            } else {
                let preview: String = mem_ev.content.chars().take(24).collect();
                format!("已记忆：{preview}")
            };
            all_memory_events.push(mem_ev.clone());
            send_ev(AgentStreamEvent::MemoryChanged { event: mem_ev });
            (true, val.to_string(), lbl)
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::RefCell;

    #[test]
    fn memory_dispatch_recalls_updates_and_reports_deletion() {
        let dir = tempfile::tempdir().unwrap();
        let db = Mutex::new(crate::schema::init_local_db(&dir.path().join("local.db")).unwrap());
        let events = RefCell::new(Vec::new());
        let emit = |event| events.borrow_mut().push(event);
        let mut recorded = Vec::new();

        let pref = json!({"content": "喜欢侦探小说"});
        let skipped = dispatch_update(&db, &pref, true, &mut recorded, &emit);
        let skipped_payload: Value = serde_json::from_str(&skipped.1).unwrap();
        assert_eq!(skipped_payload["skipped"], true);
        assert!(recorded.is_empty());
        let added = dispatch_update(&db, &pref, false, &mut recorded, &emit);
        assert!(added.0, "{}", added.1);
        let id = recorded[0].id.clone();
        let query = json!({"query": "侦探小说"});
        let recalled = dispatch_recall(&db, &query);
        let result: Value = serde_json::from_str(&recalled.1).unwrap();
        assert_eq!(result["memories"][0]["id"], id);

        let removed = dispatch_update(
            &db,
            &json!({"action": "delete", "id": id}),
            false,
            &mut recorded,
            &emit,
        );
        assert!(removed.0, "{}", removed.1);
        assert_eq!(removed.2, "已移除该条记忆");
        assert_eq!(recorded[1].action, "deleted");
        let events = events.into_inner();
        assert_eq!(events.len(), 2);
        assert!(matches!(&events[1], AgentStreamEvent::MemoryChanged { event } if event.id == id && event.action == "deleted"));
        let missing = dispatch_recall(&db, &query);
        let outcome: Value = serde_json::from_str(&missing.1).unwrap();
        assert_eq!(outcome["count"], 0);
    }
}
