mod bangumi_cache;
mod bangumi_matching;
mod bangumi_verify;
mod covers;
mod diagnostics;
mod external_usage;
mod library;
mod remote_catalog;
mod taxonomy;
mod work_detail;
mod work_display;

pub(super) use bangumi_cache::cached_bangumi_search;
pub(crate) use bangumi_cache::{lookup_cached_bangumi_hit, seed_bangumi_hit_cache_if_absent};
pub use bangumi_verify::{run_verify_job_batch, verify_bangumi_batch, verify_bangumi_work, BANGUMI_BATCH_MAX_IDS};

pub use bangumi_matching::{
    compare_dates, evaluate_bangumi_matches, evaluate_bangumi_matches_with_mode,
    score_bangumi_candidate, LocalWorkVerifyTarget, ScoredCandidate,
};
pub(crate) use bangumi_matching::normalized_title;

pub use covers::{
    cleanup_orphan_native_covers, collect_protected_native_cover_filenames,
    compute_cover_baseline_stats, inspect_cover_metadata, inspect_cover_metadata_detailed,
    inspect_cover_metadata_with_source, is_auto_native_cover_rel, CoverProjection,
};

pub use external_usage::exec_find_external_id_usage;
pub use library::{
    build_library_brief_line, exec_get_library_overview, exec_query_library, filter_library,
    filter_library_with_local, infer_personal_score_source, library_item_compact_summary,
    library_item_summary, library_item_summary_with_source, library_record_page,
    library_record_page_with_local, library_record_page_with_options, validate_query_library_args,
};

pub use remote_catalog::{exec_get_discovery_feed, exec_search_remote_catalog};
pub use work_detail::{exec_get_work_detail, exec_get_work_detail_with_dir};

pub use diagnostics::{
    exec_run_library_diagnostics, scan_nonstandard_release_dates, suggest_normalized_release_date,
};
pub use taxonomy::exec_list_taxonomy;
pub use work_display::{
    infer_progress_unit, infer_progress_unit_from_parts, infer_work_type, is_movie_work,
    work_type_source,
};
use work_display::{clean_opt_str, format_progress_for_ai_with_unit, is_blank_or_null_field};

use crate::agent::knowledge::search_app_knowledge;
use serde_json::Value;

pub fn exec_query_app_knowledge(args: &Value, current_settings: Option<&Value>) -> Value {
    let topic = args.get("topic").and_then(|v| v.as_str()).unwrap_or("");
    let include_current = args
        .get("include_current_settings")
        .and_then(|v| v.as_bool())
        .unwrap_or(true);
    search_app_knowledge(topic, include_current, current_settings)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::repository::query_curator_items;
    use serde_json::json;

    #[test]
    fn taxonomy_character_returns_image_url_and_brief_matches_watching_status() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();

        sync.execute(
            "INSERT INTO animes (id, title, status) VALUES (1, '在看动画', '在看'), (2, '看完动画', '看完')",
            [],
        )
        .unwrap();
        sync.execute(
            "INSERT INTO games (syncId, title, status, updatedAt) VALUES ('g1', '在玩游戏', '在玩', '2026-11-25T00:00:00Z')",
            [],
        )
        .unwrap();
        sync.execute(
            "INSERT INTO characters (id, name, nameCn, imageUrl) VALUES (10, 'Frieren', '芙莉莲', 'https://example.com/frieren.jpg'), (11, 'NoImg', '无图', '')",
            [],
        )
        .unwrap();

        let brief = build_library_brief_line(&sync, &local);
        let q = exec_query_library(&sync, &local, &json!({ "status": "在看" })).unwrap();
        assert_eq!(q["total"], 1);
        assert!(brief.contains("当前在看 1 部（另有在读/在玩/在听 1 部）"), "brief={brief}");

        let tax = exec_list_taxonomy(&sync, &json!({ "entity": "character" })).unwrap();
        let items = tax["items"].as_array().unwrap();
        let frieren = items.iter().find(|i| i["id"] == 10).unwrap();
        let noimg = items.iter().find(|i| i["id"] == 11).unwrap();
        assert_eq!(frieren["imageUrl"].as_str(), Some("https://example.com/frieren.jpg"));
        assert!(noimg["imageUrl"].is_null());
    }

    #[test]
    fn overview_and_taxonomy_expose_zero_usage_custom_statuses_and_compact_page_shrinks_payload() {
        let dir = tempfile::tempdir().unwrap();
        let mut sync = crate::schema::init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();

        crate::taxonomy::save_watch_status(&mut sync, None, "待处理", 0xFF336699).unwrap();

        for i in 1..=35 {
            sync.execute(
                "INSERT INTO series (id, name) VALUES (?1, ?2)",
                rusqlite::params![i, format!("系列{i:02}")],
            )
            .unwrap();
            sync.execute(
                "INSERT INTO animes (id, title, originalTitle, status) VALUES (?1, ?2, ?2, '想看')",
                rusqlite::params![i, format!("测试动画 {i:02}")],
            )
            .unwrap();
        }

        let overview = exec_get_library_overview(&sync, &local).unwrap();
        let anime_statuses = overview["availableStatuses"]["animeAndBook"]
            .as_array()
            .unwrap();
        assert!(
            anime_statuses.iter().any(|s| s["name"] == "待处理" && s["usageCount"] == 0),
            "even 0-usage custom status must be exposed in availableStatuses"
        );

        let tax_status = exec_list_taxonomy(&sync, &json!({ "entity": "status", "keyword": "待" })).unwrap();
        assert_eq!(tax_status["entity"], "status");
        assert_eq!(tax_status["total"], 1);
        assert_eq!(tax_status["items"][0]["name"], "待处理");

        let tax_series = exec_list_taxonomy(&sync, &json!({ "entity": "series", "limit": 80 })).unwrap();
        assert_eq!(tax_series["total"], 35);
        assert_eq!(tax_series["shown"], 35);
        assert_eq!(tax_series["hasMore"], false);

        let all_items = query_curator_items(&sync, &local).unwrap();
        let full_page = library_record_page_with_options(
            Some(&local),
            all_items.iter(),
            all_items.len(),
            0,
            30,
            None,
            false,
        );
        let compact_page = library_record_page_with_options(
            Some(&local),
            all_items.iter(),
            all_items.len(),
            0,
            35,
            None,
            true,
        );
        assert_eq!(compact_page["compact"], true);
        assert_eq!(compact_page["shown"], 35);
        assert!(
            compact_page.to_string().len() < full_page.to_string().len(),
            "compact page with 35 items should still be smaller than full page with 30 items"
        );
        let first_compact = &compact_page["items"][0];
        assert!(first_compact.get("tags").is_none());
        assert!(first_compact.get("originalTitle").is_none(), "equal originalTitle should be omitted in compact");
    }
}
