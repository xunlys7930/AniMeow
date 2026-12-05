use crate::agent::types::{AgentStreamEvent, UiActionCommand};
use serde_json::{json, Value};

pub(super) fn dispatch_ui_action(
    result: crate::Result<(Value, UiActionCommand)>,
    actions: &mut Vec<UiActionCommand>,
    send_event: &impl Fn(AgentStreamEvent),
) -> (bool, String, String) {
    match result {
        Ok((val, cmd)) => {
            let lbl = cmd.label.clone();
            actions.push(cmd.clone());
            send_event(AgentStreamEvent::UiAction { action: cmd });
            (true, val.to_string(), lbl)
        }
        Err(e) => (false, json!({ "error": e.to_string() }).to_string(), e.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::tools_ui::{exec_apply_library_filter, exec_focus_canvas, exec_navigate_ui};
    use std::cell::RefCell;

    #[test]
    fn selection_without_inspector_reports_only_selection() {
        let mut actions = Vec::new();
        let (ok, receipt, summary) = dispatch_ui_action(
            exec_apply_library_filter(&json!({"select_work_id": 8, "open_inspector": false})),
            &mut actions,
            &|_| {},
        );
        assert!(ok, "{receipt}");
        assert_eq!(actions[0].payload["openInspector"], false);
        assert_eq!(summary, "在藏品库中定位作品 #8");
        assert_eq!(actions[0].label, summary);
        let receipt: Value = serde_json::from_str(&receipt).unwrap();
        assert_eq!(receipt["executed"], summary);
    }

    #[test]
    fn accepted_commands_are_recorded_and_emitted_in_order() {
        let events = RefCell::new(Vec::new());
        let send = |event| events.borrow_mut().push(event);
        let mut actions = Vec::new();
        for (result, expected_action, expected_payload) in [
            (
                exec_navigate_ui(&json!({"target": "maintenance", "section": "title_align"})),
                "navigate",
                ("section", json!("title_align")),
            ),
            (
                exec_apply_library_filter(&json!({"keyword": "作品", "select_work_id": 8})),
                "apply_filter",
                ("openInspector", json!(true)),
            ),
            (
                exec_focus_canvas(&json!({"mode": "characters", "character_id": 19})),
                "focus_canvas",
                ("nodeId", json!("char:19")),
            ),
        ] {
            let (ok, receipt, summary) = dispatch_ui_action(result, &mut actions, &send);
            assert!(ok, "{receipt}");
            let receipt: Value = serde_json::from_str(&receipt).unwrap();
            assert_eq!(receipt["executed"], summary);
            let last = actions.last().unwrap();
            assert_eq!(last.action, expected_action);
            assert_eq!(last.payload[expected_payload.0], expected_payload.1);
        }

        let (ok, error, _) = dispatch_ui_action(
            exec_focus_canvas(&json!({"mode": "unknown"})),
            &mut actions,
            &send,
        );
        assert!(!ok);
        assert!(serde_json::from_str::<Value>(&error).unwrap()["error"].is_string());
        let events = events.into_inner();
        assert_eq!(actions.len(), 3);
        assert_eq!(events.len(), actions.len());
        for (event, recorded) in events.into_iter().zip(actions) {
            let AgentStreamEvent::UiAction { action } = event else {
                panic!("expected UI action event");
            };
            assert_eq!(action.action, recorded.action);
            assert_eq!(action.label, recorded.label);
            assert_eq!(action.payload, recorded.payload);
        }
    }
}
