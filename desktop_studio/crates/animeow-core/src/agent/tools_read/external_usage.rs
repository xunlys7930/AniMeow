use crate::repository::external_binding::find_external_id_holders;
use crate::{Result, StudioError};
use rusqlite::Connection;
use serde_json::{json, Value};

pub fn exec_find_external_id_usage(sync_conn: &Connection, args: &Value) -> Result<Value> {
    let source_filter = args
        .get("source")
        .and_then(|v| v.as_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty() && s != "all");
    if let Some(ref src) = source_filter {
        if !matches!(src.as_str(), "bangumi" | "vndb" | "dlsite") {
            return Err(StudioError::InvalidInput(format!(
                "不支持的 source `{src}`，仅支持 bangumi / vndb / dlsite。"
            )));
        }
    }

    let mut targets = Vec::<String>::new();
    if let Some(single) = args.get("external_id").and_then(|v| v.as_str()).map(str::trim).filter(|s| !s.is_empty()) {
        targets.push(single.to_string());
    } else if let Some(single_num) = args.get("external_id").and_then(|v| v.as_i64()) {
        targets.push(single_num.to_string());
    }
    if let Some(arr) = args.get("external_ids").and_then(|v| v.as_array()) {
        if arr.len() + targets.len() > 30 {
            return Err(StudioError::InvalidInput(
                "find_external_id_usage 单次最多反查 30 个外部 ID。".into(),
            ));
        }
        for item in arr {
            if let Some(s) = item.as_str().map(str::trim).filter(|s| !s.is_empty()) {
                targets.push(s.to_string());
            } else if let Some(n) = item.as_i64() {
                targets.push(n.to_string());
            }
        }
    }
    if targets.is_empty() {
        return Err(StudioError::InvalidInput(
            "请提供 external_id 或 external_ids 数组。".into(),
        ));
    }

    let mut matches = Vec::<Value>::new();
    for eid in &targets {
        let holders = find_external_id_holders(sync_conn, source_filter.as_deref(), eid)?;
        matches.push(json!({
            "externalId": eid,
            "inUse": !holders.is_empty(),
            "holders": holders,
        }));
    }

    if targets.len() == 1 {
        let first = matches.into_iter().next().unwrap();
        Ok(json!({
            "source": source_filter,
            "externalId": first["externalId"],
            "inUse": first["inUse"],
            "holders": first["holders"],
        }))
    } else {
        Ok(json!({
            "source": source_filter,
            "checked": matches.len(),
            "results": matches,
        }))
    }
}

#[cfg(test)]
mod tests {
    use super::exec_find_external_id_usage;
    use crate::schema::init_sync_db;
    use serde_json::json;
    use std::path::Path;

    #[test]
    fn usage_preserves_legacy_book_kind_and_separates_carriers_with_same_id() {
        let sync = init_sync_db(Path::new(":memory:")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes (id, title, subjectType, externalSource, externalId, deletedAt)
             VALUES (1, 'Legacy book', ' Manga ', 'bangumi', '100', '2026-12-02');
             INSERT INTO games (id, syncId, title, bangumiId, vndbId, updatedAt)
             VALUES (1, 'game-1', 'Game', 100, 'v17', '2026-12-02');
             INSERT INTO audio_works (id, syncId, title, workCode, updatedAt)
             VALUES (1, 'audio-1', 'Audio', 'RJ01122334', '2026-12-02');",
        )
        .unwrap();

        let usage = exec_find_external_id_usage(
            &sync,
            &json!({"source": "bangumi", "external_id": 100}),
        )
        .unwrap();
        assert_eq!(usage["inUse"], true);
        let holders = usage["holders"].as_array().unwrap();
        assert_eq!(holders.len(), 2);
        assert_eq!(holders[0]["kind"], "book");
        assert_eq!(holders[0]["workId"], 1);
        assert_eq!(holders[0]["deleted"], true);
        assert_eq!(holders[1]["kind"], "game");
        assert_eq!(holders[1]["workId"], 1);
        assert_eq!(holders[1]["deleted"], false);

        let batch = exec_find_external_id_usage(
            &sync,
            &json!({"external_ids": ["V17", "rj01122334", "missing"]}),
        )
        .unwrap();
        assert_eq!(batch["checked"], 3);
        assert_eq!(batch["results"][0]["holders"][0]["kind"], "game");
        assert_eq!(batch["results"][1]["holders"][0]["kind"], "audio");
        assert_eq!(batch["results"][2]["inUse"], false);
    }

    #[test]
    fn usage_surfaces_failed_holder_lookup_instead_of_reporting_unoccupied() {
        let sync = init_sync_db(Path::new(":memory:")).unwrap();
        sync.execute_batch("ALTER TABLE games RENAME TO unavailable_games;")
            .unwrap();
        let result = exec_find_external_id_usage(
            &sync,
            &json!({"source": "bangumi", "external_id": "100"}),
        );
        assert!(matches!(result, Err(crate::StudioError::Database(_))));
    }

    #[test]
    fn usage_limits_combined_single_and_batch_ids_to_thirty() {
        let sync = init_sync_db(Path::new(":memory:")).unwrap();
        let result = exec_find_external_id_usage(
            &sync,
            &json!({"source": "bangumi", "external_id": 1, "external_ids": (2..=31).collect::<Vec<_>>() }),
        );
        assert!(matches!(result, Err(crate::StudioError::InvalidInput(_))));

        let result = exec_find_external_id_usage(
            &sync,
            &json!({"source": "bangumi", "external_id": 1, "external_ids": (2..=30).collect::<Vec<_>>() }),
        )
        .unwrap();
        assert_eq!(result["checked"], 30);
    }
}
