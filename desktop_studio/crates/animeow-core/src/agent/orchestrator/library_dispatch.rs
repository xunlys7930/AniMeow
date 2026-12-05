use super::{classify_error_code, format_json_result, tool_error_json, AgentRuntimeHandles};
use crate::agent::storage::{load_library_result, save_tool_artifact};
use crate::agent::tools_read::{
    exec_get_library_overview, exec_query_library, filter_library_with_local,
    library_record_page_with_options, validate_query_library_args,
};
use crate::agent::types::UiActionCommand;
use serde_json::{json, Value};

pub(super) fn dispatch_library_page(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    args: &Value,
) -> (bool, String, String) {
    let result = (|| {
        let id = args["result_id"].as_str().unwrap_or_default();
        let offset = args["offset"].as_u64().unwrap_or(0) as usize;
        let compact = args["compact"].as_bool().unwrap_or(false);
        let limit = if compact {
            args["limit"].as_u64().unwrap_or(60).clamp(1, 65) as usize
        } else {
            args["limit"].as_u64().unwrap_or(20).clamp(1, 30) as usize
        };
        let sync = handles.sync_db.lock()
            .map_err(|_| crate::StudioError::InvalidInput("暂时无法读取藏品库。".into()))?;
        let local = handles.local_db.lock()
            .map_err(|_| crate::StudioError::InvalidInput("暂时无法读取藏品清单。".into()))?;
        let items = load_library_result(&local, id, Some(session_id))?;
        let character_counts = if compact {
            None
        } else {
            Some(crate::studio_features::work_character_counts(&sync)?)
        };
        let mut page = library_record_page_with_options(
            Some(&local),
            items.iter(),
            items.len(),
            offset,
            limit,
            character_counts.as_ref(),
            compact,
        );
        page["resultId"] = json!(id);
        Ok(page)
    })();
    format_json_result(result, "已读取藏品清单中的作品记录")
}

pub(super) fn dispatch_library_overview(
    handles: &AgentRuntimeHandles,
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
        exec_get_library_overview(&sync, &local)
    })();
    format_json_result(res, "已读取藏品库概况")
}

pub(super) fn dispatch_library_query(
    handles: &AgentRuntimeHandles,
    session_id: &str,
    args: &Value,
    all_ui_actions: &mut Vec<UiActionCommand>,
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
        let limit = args.get("limit").and_then(Value::as_u64);
        if args.get("keywords").is_none()
            && (args.get("complete").and_then(Value::as_bool) == Some(true)
                || limit.is_some_and(|n| n > 30))
        {
            validate_query_library_args(args)?;
            if limit == Some(0) || args.get("offset").and_then(Value::as_u64).unwrap_or(0) != 0 {
                return Err(crate::StudioError::InvalidInput("本地清单从首条开始生成，条数应大于零或省略。".into()));
            }
            let items = crate::repository::query_curator_items(&sync, &local)?;
            let counts = crate::studio_features::work_character_counts(&sync)?;
            let mut matches = filter_library_with_local(&sync, Some(&local), &items, args, &counts);
            let total = matches.len();
            matches.truncate(limit.unwrap_or(u64::MAX).try_into().unwrap_or(usize::MAX));
            let count = matches.len();
            let (id, _) = save_tool_artifact(
                &local, session_id, "library_result",
                &serde_json::to_string(&matches)?, 0,
            )?;
            all_ui_actions.push(UiActionCommand {
                action: "library_result".into(),
                label: format!("藏品清单 · {count} 条"),
                payload: json!({"resultId": id, "total": total, "count": count}),
            });
            return Ok(json!({
                "resultId": id, "total": total, "delivered": count,
                "readByModel": 0,
                "note": "清单已保存，可在对话的卡片查看或导出 CSV。若还需逐条核验，从 read_library_page(result_id) 开始。"
            }));
        }
        exec_query_library(&sync, &local, args)
    })();
    match res {
        Ok(v) => {
            let total = v.get("total").and_then(|x| x.as_u64()).unwrap_or(0);
            if let Some(count) = v.get("delivered").and_then(Value::as_u64) {
                return (true, v.to_string(), format!("匹配 {total} 条，已生成 {count} 条的本地清单"));
            }
            if let Some(checked) = v.get("checked").and_then(Value::as_u64) {
                return (true, v.to_string(), format!("已核查 {checked} 个标题"));
            }
            let shown = v.get("shown").and_then(|x| x.as_u64()).unwrap_or(0);
            (true, v.to_string(), format!("命中 {total} 条（展示 {shown} 条）"))
        }
        Err(e) => {
            let msg = e.to_string();
            (false, tool_error_json(classify_error_code(&msg), msg.clone()), msg)
        }
    }
}
