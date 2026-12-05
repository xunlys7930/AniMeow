use crate::Result;
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};

pub fn clear_session_messages(conn: &Connection, session_id: &str) -> Result<()> {
    let tx = conn.unchecked_transaction()?;
    crate::agent::file_import::cleanup_session_import_data_on_clear(&tx, session_id)?;
    let now = Utc::now().to_rfc3339();
    tx.execute("DELETE FROM agent_proposals WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_messages WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_run_events WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_tool_artifacts WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_verify_jobs WHERE session_id = ?1", params![session_id])?;
    tx.execute(
        "UPDATE agent_sessions
         SET rolling_summary = NULL, compacted_up_to_msg_id = NULL, updated_at = ?1
         WHERE id = ?2",
        params![now, session_id],
    )?;
    tx.commit()?;
    Ok(())
}

/// 删除指定消息及其之后的全部消息（用于「重新生成最后一条回复」或「修改某条问题并重发」）
pub fn truncate_session_from_message(conn: &Connection, session_id: &str, message_id: &str) -> Result<usize> {
    let rowid: Option<i64> = conn
        .query_row(
            "SELECT rowid FROM agent_messages WHERE session_id = ?1 AND id = ?2",
            params![session_id, message_id],
            |r| r.get(0),
        )
        .optional()?;
    let Some(rid) = rowid else {
        return Ok(0);
    };
    let deleted = conn.execute(
        "DELETE FROM agent_messages WHERE session_id = ?1 AND rowid >= ?2",
        params![session_id, rid],
    )?;
    Ok(deleted)
}

pub fn delete_session(conn: &Connection, session_id: &str) -> Result<()> {
    let tx = conn.unchecked_transaction()?;
    tx.execute("DELETE FROM agent_proposals WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_messages WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_run_events WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_tool_artifacts WHERE session_id = ?1", params![session_id])?;
    tx.execute("DELETE FROM agent_verify_jobs WHERE session_id = ?1", params![session_id])?;
    crate::agent::file_import::delete_session_import_data(&tx, session_id)?;
    tx.execute("DELETE FROM agent_sessions WHERE id = ?1", params![session_id])?;
    tx.commit()?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::storage::{create_session, get_session, load_session_messages, save_session_compaction};
    use crate::schema::init_local_db;

    fn assert_cleanup_rolls_back(
        operation: fn(&Connection, &str) -> Result<()>,
        trigger_event: &str,
        deletes_session: bool,
    ) {
        let dir = tempfile::tempdir().unwrap();
        let conn = init_local_db(&dir.path().join("local.db")).unwrap();
        let session = create_session(&conn, Some("会话清理回归"), None, None).unwrap();
        conn.execute(
            "INSERT INTO agent_messages (id, session_id, role, content, created_at)
             VALUES ('fixture', ?1, 'user', '原始消息', '2026-12-02T12:00:00Z')",
            [&session.id],
        )
        .unwrap();
        save_session_compaction(&conn, &session.id, "原有摘要", "fixture").unwrap();
        conn.execute_batch(&format!(
            "CREATE TRIGGER block_cleanup BEFORE {trigger_event} ON agent_sessions
             BEGIN SELECT RAISE(ABORT, 'fixture cleanup blocked'); END;"
        ))
        .unwrap();

        let error = operation(&conn, &session.id).unwrap_err();
        assert!(error.to_string().contains("fixture cleanup blocked"));
        let before_retry = get_session(&conn, &session.id).unwrap().unwrap();
        assert_eq!(before_retry.rolling_summary.as_deref(), Some("原有摘要"));
        assert_eq!(before_retry.compacted_up_to_msg_id.as_deref(), Some("fixture"));
        let messages = load_session_messages(&conn, &session.id).unwrap();
        assert_eq!(messages.len(), 1);
        assert_eq!(messages[0].content, "原始消息");

        conn.execute_batch("DROP TRIGGER block_cleanup;").unwrap();
        operation(&conn, &session.id).unwrap();
        assert!(load_session_messages(&conn, &session.id).unwrap().is_empty());
        let after_retry = get_session(&conn, &session.id).unwrap();
        if deletes_session {
            assert!(after_retry.is_none());
        } else {
            let session = after_retry.unwrap();
            assert!(session.rolling_summary.is_none());
            assert!(session.compacted_up_to_msg_id.is_none());
        }
    }

    #[test]
    fn clear_session_rolls_back_before_retry() {
        assert_cleanup_rolls_back(clear_session_messages, "UPDATE", false);
    }

    #[test]
    fn delete_session_rolls_back_before_retry() {
        assert_cleanup_rolls_back(delete_session, "DELETE", true);
    }
}
