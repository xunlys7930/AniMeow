use animeow_core::backup::{
    export_native_backup, restore_native_backup, BackupPaths, RestoreSelection, RestoreStrategy,
};
use animeow_core::repository::{update_curator_cell, CellPatch};
use animeow_core::schema::{init_local_db, init_sync_db};
use animeow_core::studio_features::{create_curator_item, record_play_session, NewCuratorItemInput};
use std::fs;
use tempfile::TempDir;
use zip::ZipArchive;

#[test]
fn progress_increment_auto_transitions_status_across_all_media_kinds() {
    let tmp = TempDir::new().unwrap();
    let sync_conn = init_sync_db(&tmp.path().join("animeow.db")).unwrap();
    let local_conn = init_local_db(&tmp.path().join("desktop_local.db")).unwrap();

    let book_id = create_curator_item(
        &sync_conn,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "book".into(),
            title: "转生史莱姆轻小说".into(),
            original_title: None,
            cover_url: None,
            status: Some("未看".into()),
            total_episodes: Some(12),
            studio_or_circle: None,
            release_date: None,
            public_score: None,
            external_source: None,
            external_id: None,
            work_code: None,
            voice_actors: None,
            synopsis: None,
            media_format: None,
        },
    )
    .unwrap();

    let anime_id = create_curator_item(
        &sync_conn,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "anime".into(),
            title: "败犬女主太多了！".into(),
            original_title: None,
            cover_url: None,
            status: Some("未看".into()),
            total_episodes: Some(12),
            studio_or_circle: None,
            release_date: None,
            public_score: None,
            external_source: None,
            external_id: None,
            work_code: None,
            voice_actors: None,
            synopsis: None,
            media_format: None,
        },
    )
    .unwrap();

    let game_id = create_curator_item(
        &sync_conn,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "game".into(),
            title: "命运石之门".into(),
            original_title: None,
            cover_url: None,
            status: Some("未玩".into()),
            total_episodes: None,
            studio_or_circle: None,
            release_date: None,
            public_score: None,
            external_source: None,
            external_id: None,
            work_code: None,
            voice_actors: None,
            synopsis: None,
            media_format: None,
        },
    )
    .unwrap();

    let game_session_id = create_curator_item(
        &sync_conn,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "game".into(),
            title: "白箱视觉小说".into(),
            original_title: None,
            cover_url: None,
            status: Some("想玩".into()),
            total_episodes: None,
            studio_or_circle: None,
            release_date: None,
            public_score: None,
            external_source: None,
            external_id: None,
            work_code: None,
            voice_actors: None,
            synopsis: None,
            media_format: None,
        },
    )
    .unwrap();

    let audio_id = create_curator_item(
        &sync_conn,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "audio".into(),
            title: "耳语音声测试".into(),
            original_title: None,
            cover_url: None,
            status: Some("未听".into()),
            total_episodes: Some(600),
            studio_or_circle: None,
            release_date: None,
            public_score: None,
            external_source: None,
            external_id: None,
            work_code: None,
            voice_actors: None,
            synopsis: None,
            media_format: None,
        },
    )
    .unwrap();

    // 1) 小说从「未看」记录 1 话 -> 自动变为「在看」
    update_curator_cell(
        &sync_conn,
        &CellPatch {
            kind: "book".into(),
            id: book_id,
            progress_primary: Some(1),
            ..Default::default()
        },
    )
    .unwrap();
    let book_status: String = sync_conn
        .query_row("SELECT status FROM animes WHERE id = ?1", [book_id], |r| r.get(0))
        .unwrap();
    assert_eq!(book_status, "在看");

    // 2) 动画直接记录满总集数 -> 自动变为「看完」
    update_curator_cell(
        &sync_conn,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            progress_primary: Some(12),
            ..Default::default()
        },
    )
    .unwrap();
    let anime_status: String = sync_conn
        .query_row("SELECT status FROM animes WHERE id = ?1", [anime_id], |r| r.get(0))
        .unwrap();
    assert_eq!(anime_status, "看完");

    // 3) 游戏从「未玩」累加时长 -> 自动变为「在玩」
    update_curator_cell(
        &sync_conn,
        &CellPatch {
            kind: "game".into(),
            id: game_id,
            progress_primary: Some(30),
            ..Default::default()
        },
    )
    .unwrap();
    let game_status: String = sync_conn
        .query_row("SELECT status FROM games WHERE id = ?1", [game_id], |r| r.get(0))
        .unwrap();
    assert_eq!(game_status, "在玩");

    // 4) 进程伴侣记录游玩会话 -> 「想玩」自动变为「在玩」
    record_play_session(
        &sync_conn,
        &local_conn,
        "game",
        game_session_id,
        None,
        "2026-11-19T10:00:00Z",
        "2026-11-19T10:25:00Z",
        1500,
        None,
    )
    .unwrap();
    let game_session_status: String = sync_conn
        .query_row("SELECT status FROM games WHERE id = ?1", [game_session_id], |r| r.get(0))
        .unwrap();
    assert_eq!(game_session_status, "在玩");

    // 5) 音声从「未听」记录收听时长 -> 自动变为「在听」
    update_curator_cell(
        &sync_conn,
        &CellPatch {
            kind: "audio".into(),
            id: audio_id,
            progress_primary: Some(120),
            ..Default::default()
        },
    )
    .unwrap();
    let audio_status: String = sync_conn
        .query_row(
            "SELECT status FROM audio_works WHERE id = ?1",
            [audio_id],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(audio_status, "在听");
}

#[test]
fn custom_cover_survives_no_cover_restore_and_avoids_nested_restored_prefixes() {
    let tmp = TempDir::new().unwrap();
    let db_path = tmp.path().join("animeow.db");
    let covers_dir = tmp.path().join("covers");
    let audio_dir = tmp.path().join("audio");
    fs::create_dir_all(covers_dir.join("restored_prev").join("custom")).unwrap();
    fs::create_dir_all(&audio_dir).unwrap();

    let local_cover = covers_dir
        .join("restored_prev")
        .join("custom")
        .join("my_novel.jpg");
    fs::write(&local_cover, b"JPEG-CUSTOM-COVER-BYTES").unwrap();

    let mut sync_conn = init_sync_db(&db_path).unwrap();
    let item_id = create_curator_item(
        &sync_conn,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "book".into(),
            title: "自定义封面轻小说".into(),
            original_title: None,
            cover_url: Some("animeow-cover://restored_prev/custom/my_novel.jpg".into()),
            status: Some("在看".into()),
            total_episodes: Some(10),
            studio_or_circle: None,
            release_date: None,
            public_score: None,
            external_source: None,
            external_id: None,
            work_code: None,
            voice_actors: None,
            synopsis: None,
            media_format: None,
        },
    )
    .unwrap();

    let paths = BackupPaths::from_studio_root(tmp.path());

    // 1) 导出不含封面的轻量云同步包，然后覆盖恢复回本机（本机磁盘已有 restored_prev 下的自定义封面）
    let no_cover_zip = tmp.path().join("cloud_no_covers.animeow.zip");
    export_native_backup(&sync_conn, &no_cover_zip, &paths, false, false).unwrap();

    restore_native_backup(
        &mut sync_conn,
        &no_cover_zip,
        &paths,
        RestoreSelection::default(),
        RestoreStrategy::Replace,
    )
    .unwrap();

    let restored_url: String = sync_conn
        .query_row("SELECT coverUrl FROM animes WHERE id = ?1", [item_id], |r| r.get(0))
        .unwrap();
    assert_eq!(
        restored_url, "animeow-cover://restored_prev/custom/my_novel.jpg",
        "无封面恢复后应自动定位回本机现存的 restored_prev 自定义封面"
    );
    let resolved = animeow_core::backup::resolve_existing_cover_file(
        &paths.covers_root,
        restored_url.strip_prefix("animeow-cover://").unwrap(),
    );
    assert!(
        resolved.as_ref().is_some_and(|(_, p)| p.is_file()),
        "恢复后的封面路径必须能解析到磁盘上真实存在的文件"
    );

    // 2) 带封面连续导出 -> 恢复 -> 再导出两轮，确认不会产生 restored_xxx/restored_xxx 嵌套
    let with_cover_zip1 = tmp.path().join("round1.animeow.zip");
    export_native_backup(&sync_conn, &with_cover_zip1, &paths, true, false).unwrap();
    restore_native_backup(
        &mut sync_conn,
        &with_cover_zip1,
        &paths,
        RestoreSelection::default(),
        RestoreStrategy::Replace,
    )
    .unwrap();

    let with_cover_zip2 = tmp.path().join("round2.animeow.zip");
    export_native_backup(&sync_conn, &with_cover_zip2, &paths, true, false).unwrap();

    let archive = ZipArchive::new(fs::File::open(&with_cover_zip2).unwrap()).unwrap();
    let cover_entries: Vec<String> = (0..archive.len())
        .filter_map(|i| {
            let name = archive.name_for_index(i)?.to_string();
            if name.starts_with("covers/") {
                Some(name)
            } else {
                None
            }
        })
        .collect();
    assert!(!cover_entries.is_empty(), "第二轮导出应包含封面文件");
    for entry in &cover_entries {
        assert!(
            !entry.contains("restored_"),
            "导出封面路径不应包含或嵌套 restored_ 前缀，实际为: {entry}"
        );
    }
}

#[test]
fn cross_device_status_changed_at_tag_sort_order_and_settings_passthrough() {
    let tmp = TempDir::new().unwrap();
    let db_path = tmp.path().join("animeow.db");
    let mut sync_conn = init_sync_db(&db_path).unwrap();
    let paths = BackupPaths::from_studio_root(tmp.path());

    // 构造来自手机端的备份包（含 animes.statusChangedAt、tags.sortOrder、手机端外观设置与桌面端设置）
    let mobile_zip = tmp.path().join("mobile_origin.animeow.zip");
    {
        let file = fs::File::create(&mobile_zip).unwrap();
        let mut zip = zip::ZipWriter::new(file);
        let opts = zip::write::SimpleFileOptions::default();
        let db_json = serde_json::json!({
            "watch_statuses": [{ "id": 1, "name": "在看", "color": 4280391411_i64, "sortOrder": 0 }],
            "animes": [{
                "id": 1,
                "title": "跨端同步验证动画",
                "status": "在看",
                "watchedEpisodes": 3,
                "totalEpisodes": 12,
                "subjectType": "anime",
                "statusChangedAt": 1763500000123_i64
            }],
            "tags": [{
                "id": 1,
                "name": "治愈",
                "color": 4283215696_i64,
                "blocked": 0,
                "sortOrder": 7
            }],
            "anime_tags": [{ "animeId": 1, "tagId": 1 }]
        });
        let settings_json = serde_json::json!({
            "appearance": { "themeMode": "DARK", "homeLayout": "GRID" },
            "desktopStudio": { "theme": "cassette", "upscaleMode": "ai_efficiency", "syncDesktopSettings": true }
        });
        let manifest_json = serde_json::json!({
            "type": animeow_core::backup::NATIVE_BACKUP_FORMAT_TYPE,
            "version": 11,
            "createdAt": "2026-11-19T06:00:00Z"
        });
        use std::io::Write;
        zip.start_file("manifest.json", opts).unwrap();
        zip.write_all(manifest_json.to_string().as_bytes()).unwrap();
        zip.start_file("database.json", opts).unwrap();
        zip.write_all(db_json.to_string().as_bytes()).unwrap();
        zip.start_file("settings.json", opts).unwrap();
        zip.write_all(settings_json.to_string().as_bytes()).unwrap();
        zip.start_file("configuration_profiles.json", opts).unwrap();
        zip.write_all(b"{}").unwrap();
        zip.finish().unwrap();
    }

    // 1) 桌面端恢复手机备份
    restore_native_backup(
        &mut sync_conn,
        &mobile_zip,
        &paths,
        RestoreSelection::default(),
        RestoreStrategy::Replace,
    )
    .unwrap();

    let status_changed_at: Option<i64> = sync_conn
        .query_row("SELECT statusChangedAt FROM animes WHERE id = 1", [], |r| r.get(0))
        .unwrap();
    let tag_sort_order: Option<i64> = sync_conn
        .query_row("SELECT sortOrder FROM tags WHERE id = 1", [], |r| r.get(0))
        .unwrap();
    assert_eq!(status_changed_at, Some(1763500000123));
    assert_eq!(tag_sort_order, Some(7));

    let loaded_desktop = animeow_core::backup::load_desktop_settings(&paths).unwrap().unwrap();
    assert_eq!(loaded_desktop["theme"], "cassette");
    assert_eq!(loaded_desktop["upscaleMode"], "ai_efficiency");

    // 2) 桌面端修改自己的设置并重新导出，确认手机端 appearance、statusChangedAt、tags.sortOrder 和新桌面设置全保留
    animeow_core::backup::save_desktop_settings(
        &paths,
        &serde_json::json!({
            "theme": "hinoki",
            "upscaleMode": "ai_quality",
            "syncDesktopSettings": true
        }),
    )
    .unwrap();

    let desktop_reexport = tmp.path().join("desktop_reexport.animeow.zip");
    export_native_backup(&sync_conn, &desktop_reexport, &paths, false, false).unwrap();

    let mut archive = ZipArchive::new(fs::File::open(&desktop_reexport).unwrap()).unwrap();
    let mut db_text = String::new();
    std::io::Read::read_to_string(&mut archive.by_name("database.json").unwrap(), &mut db_text)
        .unwrap();
    let mut settings_text = String::new();
    std::io::Read::read_to_string(
        &mut archive.by_name("settings.json").unwrap(),
        &mut settings_text,
    )
    .unwrap();

    let exported_db: serde_json::Value = serde_json::from_str(&db_text).unwrap();
    let exported_settings: serde_json::Value = serde_json::from_str(&settings_text).unwrap();

    assert_eq!(exported_db["animes"][0]["statusChangedAt"], 1763500000123_i64);
    assert_eq!(exported_db["tags"][0]["sortOrder"], 7);
    assert_eq!(exported_settings["appearance"]["themeMode"], "DARK");
    assert_eq!(exported_settings["desktopStudio"]["theme"], "hinoki");
    assert_eq!(exported_settings["desktopStudio"]["upscaleMode"], "ai_quality");
}

#[test]
fn completed_status_auto_fills_total_episodes() {
    use animeow_core::repository::{batch_update_status, update_curator_cell, CellPatch};
    use animeow_core::studio_features::{create_curator_item, NewCuratorItemInput};

    let tmp = tempfile::tempdir().unwrap();
    let mut sync_conn = init_sync_db(&tmp.path().join("sync.db")).unwrap();

    let make_input = |title: &str, status: &str, total: i64| NewCuratorItemInput {
        tags: Vec::new(),
        kind: "anime".into(),
        title: title.into(),
        original_title: None,
        cover_url: None,
        status: Some(status.into()),
        total_episodes: Some(total),
        studio_or_circle: None,
        release_date: None,
        public_score: None,
        external_source: None,
        external_id: None,
        work_code: None,
        voice_actors: None,
        synopsis: None,
        media_format: None,
    };

    // 1. 新建「看完」直接自动满集 28/28
    let created_id = create_curator_item(&sync_conn, &make_input("葬送的芙莉莲", "看完", 28)).unwrap();
    let ep_after_create: i64 = sync_conn
        .query_row("SELECT watchedEpisodes FROM animes WHERE id = ?1", [created_id], |r| r.get(0))
        .unwrap();
    assert_eq!(ep_after_create, 28);

    // 2. 在看(3/12) -> 单条改为「看完」自动补满为 12/12
    let id2 = create_curator_item(&sync_conn, &make_input("孤独摇滚！", "在看", 12)).unwrap();
    sync_conn
        .execute("UPDATE animes SET watchedEpisodes = 3 WHERE id = ?1", [id2])
        .unwrap();
    update_curator_cell(
        &sync_conn,
        &CellPatch {
            kind: "anime".into(),
            id: id2,
            status: Some("看完".into()),
            ..Default::default()
        },
    )
    .unwrap();
    let ep_after_single: i64 = sync_conn
        .query_row("SELECT watchedEpisodes FROM animes WHERE id = ?1", [id2], |r| r.get(0))
        .unwrap();
    assert_eq!(ep_after_single, 12);

    // 3. 批量改为「看完」自动补满为 24/24
    let id3 = create_curator_item(&sync_conn, &make_input("命运石之门", "在看", 24)).unwrap();
    sync_conn
        .execute("UPDATE animes SET watchedEpisodes = 5 WHERE id = ?1", [id3])
        .unwrap();
    batch_update_status(&mut sync_conn, &[("anime".into(), id3)], "看完").unwrap();
    let ep_after_batch: i64 = sync_conn
        .query_row("SELECT watchedEpisodes FROM animes WHERE id = ?1", [id3], |r| r.get(0))
        .unwrap();
    assert_eq!(ep_after_batch, 24);
}

#[test]
fn duplicate_detection_catches_punctuation_without_season_false_positives() {
    use animeow_core::studio_features::query_duplicate_groups;

    let tmp = tempfile::tempdir().unwrap();
    let sync_conn = init_sync_db(&tmp.path().join("sync.db")).unwrap();

    // 应该被识别为疑似重复：孤独摇滚（手动） vs 孤独摇滚！（Bangumi）
    sync_conn
        .execute(
            "INSERT INTO animes (title, status, subjectType, watchedEpisodes, totalEpisodes)
             VALUES ('孤独摇滚', '看完', 'anime', 12, 12)",
            [],
        )
        .unwrap();
    sync_conn
        .execute(
            "INSERT INTO animes (title, status, subjectType, watchedEpisodes, totalEpisodes, externalSource, externalId)
             VALUES ('孤独摇滚！', '在看', 'anime', 2, 12, 'bangumi', '328609')",
            [],
        )
        .unwrap();

    // 不应该误报重复：一季感叹号 vs 二季双感叹号、问号续季（如辉夜? / 点兔??）、撇号感叹号、不同季、TV vs 剧场版、同源不同 ID
    let non_dup_pairs: [(&str, Option<&str>, Option<&str>); 16] = [
        ("轻音少女！", None, None),
        ("轻音少女！！", None, None),
        ("辉夜大小姐想让我告白～天才们的恋爱头脑战～", None, None),
        ("辉夜大小姐想让我告白?～天才们的恋爱头脑战～", None, None),
        ("请问您今天要来点兔子吗？", None, None),
        ("请问您今天要来点兔子吗？？", None, None),
        ("K-ON!", None, None),
        ("K-ON!!", None, None),
        ("WORKING!!", None, None),
        ("WORKING'!!", None, None),
        ("咒术回战", None, None),
        ("咒术回战 第二季", None, None),
        ("鬼灭之刃", None, None),
        ("鬼灭之刃 剧场版", None, None),
        ("同源作品A", Some("bangumi"), Some("10001")),
        ("同源作品A！", Some("bangumi"), Some("10002")),
    ];
    for (title, src, eid) in non_dup_pairs {
        sync_conn
            .execute(
                "INSERT INTO animes (title, status, subjectType, externalSource, externalId)
                 VALUES (?1, '在看', 'anime', ?2, ?3)",
                rusqlite::params![title, src, eid],
            )
            .unwrap();
    }

    let groups = query_duplicate_groups(&sync_conn).unwrap();
    assert_eq!(
        groups.len(),
        1,
        "expected only 1 duplicate group (孤独摇滚), got: {:?}",
        groups.iter().map(|g| (&g.title, &g.reason)).collect::<Vec<_>>()
    );
    assert_eq!(groups[0].confidence, "suspected");
    assert_eq!(groups[0].candidates.len(), 2);
}

#[test]
fn series_auto_suggestions_clusters_seasons_cross_media_and_existing_series() {
    use animeow_core::studio_features::{batch_assign_series, query_series_suggestions};

    let tmp = tempfile::tempdir().unwrap();
    let mut sync_conn = init_sync_db(&tmp.path().join("sync.db")).unwrap();

    // 1. 已有系列「进击的巨人」+ 未归类续季
    sync_conn
        .execute("INSERT INTO animes (title, status, subjectType) VALUES ('进击的巨人', '看完', 'anime')", [])
        .unwrap();
    let aot1 = sync_conn.last_insert_rowid();
    batch_assign_series(&mut sync_conn, &[("anime".into(), aot1)], "进击的巨人", Some("本篇")).unwrap();
    sync_conn
        .execute("INSERT INTO animes (title, status, subjectType) VALUES ('进击的巨人 第三季', '看完', 'anime')", [])
        .unwrap();

    // 2. 感叹号续季 + 剧场版聚类为「轻音少女」
    for t in ["轻音少女！", "轻音少女！！", "轻音少女 剧场版"] {
        sync_conn
            .execute("INSERT INTO animes (title, status, subjectType) VALUES (?1, '看完', 'anime')", [t])
            .unwrap();
    }

    // 3. 所有格系列名「凉宫春日」
    for t in ["凉宫春日的忧郁", "凉宫春日的消失", "凉宫春日系列"] {
        sync_conn
            .execute("INSERT INTO animes (title, status, subjectType) VALUES (?1, '看完', 'anime')", [t])
            .unwrap();
    }

    // 4. 附带卷号/小数「安达与岛村」
    for t in ["安达与岛村", "安达与岛村99.9"] {
        sync_conn
            .execute("INSERT INTO animes (title, status, subjectType) VALUES (?1, '在读', 'book')", [t])
            .unwrap();
    }

    // 5. 跨载体（动画 + 书籍）「无职转生」
    sync_conn
        .execute(
            "INSERT INTO animes (title, status, subjectType) VALUES ('无职转生 ～到了异世界就拿出真本事～', '看完', 'anime')",
            [],
        )
        .unwrap();
    sync_conn
        .execute(
            "INSERT INTO animes (title, status, subjectType) VALUES ('无职转生 ～到了异世界就拿出真本事～', '在读', 'book')",
            [],
        )
        .unwrap();

    // 6. 纯重复（孤独摇滚 vs 孤独摇滚！）不应被误推成新系列
    sync_conn
        .execute("INSERT INTO animes (title, status, subjectType) VALUES ('孤独摇滚', '看完', 'anime')", [])
        .unwrap();
    sync_conn
        .execute("INSERT INTO animes (title, status, subjectType) VALUES ('孤独摇滚！', '在看', 'anime')", [])
        .unwrap();

    let groups = query_series_suggestions(&sync_conn).unwrap();
    let names: Vec<&str> = groups.iter().map(|g| g.series_name.as_str()).collect();
    assert!(names.contains(&"进击的巨人"), "missing 进击的巨人 in {names:?}");
    assert!(names.contains(&"轻音少女"), "missing 轻音少女 in {names:?}");
    assert!(names.contains(&"凉宫春日"), "missing 凉宫春日 in {names:?}");
    assert!(names.contains(&"安达与岛村"), "missing 安达与岛村 in {names:?}");
    assert!(names.iter().any(|n| n.starts_with("无职转生")), "missing 无职转生 in {names:?}");
    assert!(!names.contains(&"孤独摇滚"), "pure duplicate 孤独摇滚 should not be suggested as series: {names:?}");

    let aot = groups.iter().find(|g| g.series_name == "进击的巨人").unwrap();
    assert!(aot.existing_series);
    assert_eq!(aot.unassigned_count, 1);
    assert_eq!(aot.members.len(), 2);

    let kon = groups.iter().find(|g| g.series_name == "轻音少女").unwrap();
    assert_eq!(kon.members.len(), 3);
    assert_eq!(kon.unassigned_count, 3);
}

#[test]
fn cloud_export_skips_orphan_covers_and_fonts() {
    use animeow_core::backup::export_native_backup_with_options;

    let tmp = tempfile::tempdir().unwrap();
    let studio_root = tmp.path().join("studio");
    let paths = BackupPaths::from_studio_root(&studio_root);
    fs::create_dir_all(paths.covers_root.join("legacy_12345")).unwrap();
    fs::create_dir_all(paths.branding_root.join("fonts")).unwrap();

    let referenced_cover = paths.covers_root.join("used_cover.jpg");
    let orphan_cover = paths.covers_root.join("legacy_12345").join("orphan.jpg");
    let font_file = paths.branding_root.join("fonts").join("custom.ttf");
    fs::write(&referenced_cover, b"referenced-jpg-bytes").unwrap();
    fs::write(&orphan_cover, vec![0xABu8; 64 * 1024]).unwrap();
    fs::write(&font_file, vec![0xCDu8; 128 * 1024]).unwrap();

    let sync_conn = init_sync_db(&studio_root.join("animeow.db")).unwrap();
    sync_conn
        .execute(
            "INSERT INTO animes (title, status, coverUrl) VALUES ('有封面作品', '在看', ?1)",
            [referenced_cover.to_string_lossy().to_string()],
        )
        .unwrap();

    // 1) 云端模式：仅打包数据库实际引用的封面，跳过孤儿封面和字体
    let cloud_zip = tmp.path().join("cloud_referenced_only.animeow.zip");
    let cloud_summary = export_native_backup_with_options(
        &sync_conn,
        &cloud_zip,
        &paths,
        true,
        false,
        true,
    )
    .unwrap();
    assert_eq!(cloud_summary.cover_count, 1);

    let archive = ZipArchive::new(fs::File::open(&cloud_zip).unwrap()).unwrap();
    let names: Vec<String> = (0..archive.len())
        .map(|i| archive.name_for_index(i).unwrap().to_string())
        .collect();
    assert!(names.contains(&"covers/used_cover.jpg".to_string()), "missing referenced cover: {names:?}");
    assert!(!names.iter().any(|n| n.contains("orphan.jpg")), "orphan cover leaked into cloud zip: {names:?}");
    assert!(!names.iter().any(|n| n.starts_with("branding/fonts/")), "font leaked into cloud zip: {names:?}");

    // 2) 当数据库无任何本地封面引用时，即使 covers/ 残留孤儿图也应打包 0 张封面
    sync_conn
        .execute("UPDATE animes SET coverUrl = 'https://lain.bgm.tv/pic/cover/c/example.jpg'", [])
        .unwrap();
    let zero_ref_zip = tmp.path().join("cloud_zero_refs.animeow.zip");
    let zero_summary = export_native_backup_with_options(
        &sync_conn,
        &zero_ref_zip,
        &paths,
        true,
        false,
        true,
    )
    .unwrap();
    assert_eq!(zero_summary.cover_count, 0);
}

#[test]
fn series_clustering_merges_split_series_and_handles_mid_season_titles() {
    use animeow_core::studio_features::{batch_assign_series, query_series_suggestions};

    let tmp = tempfile::tempdir().unwrap();
    let mut sync_conn = init_sync_db(&tmp.path().join("sync.db")).unwrap();

    // 1. 复现用户真实场景：无职转生已被拆成两个系列（带中段「第二季」）
    fn insert_anime(conn: &rusqlite::Connection, title: &str, subj: &str) -> i64 {
        conn.execute(
            "INSERT INTO animes (title, status, subjectType) VALUES (?1, '看完', ?2)",
            rusqlite::params![title, subj],
        )
        .unwrap();
        conn.last_insert_rowid()
    }

    let m1 = insert_anime(&sync_conn, "无职转生～到了异世界就拿出真本事～", "anime");
    let m2 = insert_anime(&sync_conn, "无职转生～到了异世界就拿出真本事～ 第2部分", "anime");
    let m3 = insert_anime(&sync_conn, "无职转生 第二季 ～到了异世界就拿出真本事～", "anime");
    let m4 = insert_anime(&sync_conn, "无职转生 第二季 ～到了异世界就拿出真本事～ 第2部分", "anime");
    batch_assign_series(
        &mut sync_conn,
        &[("anime".into(), m1), ("anime".into(), m2)],
        "无职转生～到了异世界就拿出真本事",
        Some("本篇"),
    )
    .unwrap();
    batch_assign_series(
        &mut sync_conn,
        &[("anime".into(), m3), ("anime".into(), m4)],
        "无职转生 第二季 ～到了异世界就拿出真本事",
        Some("续作"),
    )
    .unwrap();

    // 2. 凉宫春日 vs 凉宫春日的忧郁
    let h1 = insert_anime(&sync_conn, "凉宫春日的消失", "anime");
    let h2 = insert_anime(&sync_conn, "凉宫春日的忧郁", "anime");
    batch_assign_series(&mut sync_conn, &[("anime".into(), h1)], "凉宫春日", Some("剧场版")).unwrap();
    batch_assign_series(&mut sync_conn, &[("anime".into(), h2)], "凉宫春日的忧郁", Some("本篇")).unwrap();

    // 3. fate vs Fate/stay night [Unlimited Blade Works]
    let f1 = insert_anime(&sync_conn, "Fate/Zero", "anime");
    let f2 = insert_anime(&sync_conn, "Fate/stay night [Unlimited Blade Works]", "anime");
    batch_assign_series(&mut sync_conn, &[("anime".into(), f1)], "fate", Some("前传")).unwrap();
    batch_assign_series(
        &mut sync_conn,
        &[("anime".into(), f2)],
        "Fate/stay night [Unlimited Blade Works]",
        Some("本篇"),
    )
    .unwrap();

    let groups = query_series_suggestions(&sync_conn).unwrap();

    let mushoku = groups
        .iter()
        .find(|g| g.series_name.starts_with("无职转生"))
        .expect("should suggest merging split 无职转生 series");
    assert_eq!(mushoku.members.len(), 4);
    assert_eq!(mushoku.unassigned_count, 2);

    let haruhi = groups
        .iter()
        .find(|g| g.series_name == "凉宫春日")
        .expect("should suggest merging 凉宫春日的忧郁 into 凉宫春日");
    assert_eq!(haruhi.members.len(), 2);
    assert_eq!(haruhi.unassigned_count, 1);

    let fate = groups
        .iter()
        .find(|g| g.series_name.eq_ignore_ascii_case("fate"))
        .expect("should suggest merging Fate/stay night UBW into fate");
    assert_eq!(fate.members.len(), 2);
    assert_eq!(fate.unassigned_count, 1);

    // 4. 应用归类合并后，被搬空的旧拆分系列应自动清理，不再残留空系列
    batch_assign_series(
        &mut sync_conn,
        &[("anime".into(), m3), ("anime".into(), m4)],
        &mushoku.series_name,
        Some("续作"),
    )
    .unwrap();
    let old_split_exists: i64 = sync_conn
        .query_row(
            "SELECT COUNT(*) FROM series WHERE name = '无职转生 第二季 ～到了异世界就拿出真本事'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(old_split_exists, 0);
}

#[test]
fn series_tags_and_characters_management_with_canvas_graph() {
    use animeow_core::schema::init_local_db;
    use animeow_core::studio_features::{
        batch_assign_series, batch_delete_characters, delete_character, delete_character_relation,
        delete_series, delete_tag, link_character_work, list_characters_manage, list_series_manage,
        list_tags_manage, list_work_characters, merge_series, merge_tags, purge_unused_tags,
        query_universe_graph, remove_member_from_series, rename_series, rename_tag,
        set_character_tags, toggle_tag_blocked, update_series_member_role, upsert_character,
        upsert_character_relation, UpsertCharacterInput, UpsertCharacterRelationInput,
    };

    let tmp = tempfile::tempdir().unwrap();
    let mut sync_conn = init_sync_db(&tmp.path().join("sync.db")).unwrap();
    let local_conn = init_local_db(&tmp.path().join("local.db")).unwrap();

    sync_conn
        .execute("INSERT INTO animes (title, status, subjectType) VALUES ('葬送的芙莉莲', '看完', 'anime')", [])
        .unwrap();
    let a1 = sync_conn.last_insert_rowid();
    sync_conn
        .execute("INSERT INTO animes (title, status, subjectType) VALUES ('葬送的芙莉莲 第二季', '想看', 'anime')", [])
        .unwrap();
    let a2 = sync_conn.last_insert_rowid();

    // 1. 系列管理：创建、重命名、修改成员关系、合并、移除成员、解散
    batch_assign_series(&mut sync_conn, &[("anime".into(), a1)], "芙莉莲A", Some("本篇")).unwrap();
    batch_assign_series(&mut sync_conn, &[("anime".into(), a2)], "芙莉莲B", Some("续作")).unwrap();
    let s_list = list_series_manage(&sync_conn).unwrap();
    assert_eq!(s_list.len(), 2);
    let sid_a = s_list.iter().find(|s| s.name == "芙莉莲A").unwrap().id;
    let sid_b = s_list.iter().find(|s| s.name == "芙莉莲B").unwrap().id;

    rename_series(&mut sync_conn, sid_a, "葬送的芙莉莲").unwrap();
    let moved = merge_series(&mut sync_conn, sid_b, sid_a).unwrap();
    assert_eq!(moved, 1);
    update_series_member_role(&mut sync_conn, sid_a, "anime", a2, "第二季续作").unwrap();

    let s_after = list_series_manage(&sync_conn).unwrap();
    assert_eq!(s_after.len(), 1);
    assert_eq!(s_after[0].name, "葬送的芙莉莲");
    assert_eq!(s_after[0].members.len(), 2);
    assert!(s_after[0].members.iter().any(|m| m.id == a2 && m.series_role.as_deref() == Some("第二季续作")));

    remove_member_from_series(&mut sync_conn, sid_a, "anime", a2).unwrap();
    assert_eq!(list_series_manage(&sync_conn).unwrap()[0].members.len(), 1);
    delete_series(&mut sync_conn, sid_a).unwrap();
    assert!(list_series_manage(&sync_conn).unwrap().is_empty());

    // 2. 标签管理：列出、重命名、合并、屏蔽、删除、清理未使用
    sync_conn.execute("INSERT INTO tags (name) VALUES ('奇幻'), ('魔幻'), ('闲置标签')", []).unwrap();
    let t1: i64 = sync_conn.query_row("SELECT id FROM tags WHERE name = '奇幻'", [], |r| r.get(0)).unwrap();
    let t2: i64 = sync_conn.query_row("SELECT id FROM tags WHERE name = '魔幻'", [], |r| r.get(0)).unwrap();
    sync_conn.execute("INSERT INTO anime_tags (animeId, tagId) VALUES (?1, ?2), (?3, ?4)", rusqlite::params![a1, t1, a2, t2]).unwrap();

    toggle_tag_blocked(&sync_conn, t1, true).unwrap();
    let tags = list_tags_manage(&sync_conn).unwrap();
    assert_eq!(tags.len(), 3);
    assert!(tags.iter().find(|t| t.id == t1).unwrap().blocked);

    rename_tag(&mut sync_conn, t2, "奇幻冒险").unwrap();
    let merged_tags = merge_tags(&mut sync_conn, t2, t1).unwrap();
    assert_eq!(merged_tags, 1);
    let purged = purge_unused_tags(&mut sync_conn).unwrap();
    assert_eq!(purged, 1);
    let tags_after = list_tags_manage(&sync_conn).unwrap();
    assert_eq!(tags_after.len(), 1);
    assert_eq!(tags_after[0].usage_count, 2);
    delete_tag(&mut sync_conn, t1).unwrap();
    assert!(list_tags_manage(&sync_conn).unwrap().is_empty());

    // 3. 角色管理 + 角色↔动画 + 角色↔角色 + 画布「角色关系图谱」
    let c1 = upsert_character(
        &sync_conn,
        &UpsertCharacterInput {
            id: None,
            bgm_id: None,
            anilist_id: None,
            name: "フリーレン".into(),
            name_cn: Some("芙莉莲".into()),
            image_url: None,
            summary: Some("精灵魔法使".into()),
            gender: Some("女".into()),
            birth_month: None,
            birth_day: None,
            blood_type: None,
            rating: Some(98),
            review: None,
        },
    )
    .unwrap();
    let c2 = upsert_character(
        &sync_conn,
        &UpsertCharacterInput {
            id: None,
            bgm_id: None,
            anilist_id: None,
            name: "フェルン".into(),
            name_cn: Some("菲伦".into()),
            image_url: None,
            summary: None,
            gender: Some("女".into()),
            birth_month: None,
            birth_day: None,
            blood_type: None,
            rating: Some(92),
            review: None,
        },
    )
    .unwrap();

    link_character_work(&sync_conn, c1, a1, Some("主角"), Some("种崎敦美")).unwrap();
    link_character_work(&sync_conn, c2, a1, Some("主要角色"), Some("市之濑加那")).unwrap();
    let rel_id = upsert_character_relation(
        &sync_conn,
        &UpsertCharacterRelationInput {
            id: None,
            source_character_id: c1,
            target_character_id: c2,
            relation_type: "师徒".into(),
            source_role: Some("师父".into()),
            target_role: Some("弟子".into()),
            note: Some("同行旅伴".into()),
            strength: Some(5),
        },
    )
    .unwrap();

    let chars = list_characters_manage(&sync_conn).unwrap();
    assert_eq!(chars.len(), 2);
    assert_eq!(chars[0].name_cn, "芙莉莲");
    assert_eq!(chars[0].works.len(), 1);
    assert_eq!(chars[0].relations.len(), 1);

    let graph = query_universe_graph(&sync_conn, &local_conn, "characters").unwrap();
    assert_eq!(graph.mode, "characters");
    // 1 部作品 + 2 位角色 = 3 节点；2 条作品出演边 + 1 条师徒关系边 = 3 条边
    assert_eq!(graph.nodes.len(), 3);
    assert_eq!(graph.edges.len(), 3);
    assert!(graph.nodes.iter().any(|n| n.node_type == "character" && n.label == "芙莉莲"));
    assert!(graph.edges.iter().any(|e| e.from_id == format!("char:{c1}") && e.to_id == format!("char:{c2}") && e.relation.contains("师徒")));

    // 验证关联角色自动联动绑定作品（定位为「暂定」，且不覆盖已有定位）
    let c3 = upsert_character(
        &sync_conn,
        &UpsertCharacterInput {
            id: None,
            bgm_id: None,
            anilist_id: None,
            name: "シュタルク".into(),
            name_cn: Some("休塔尔克".into()),
            image_url: None,
            summary: None,
            gender: Some("男".into()),
            birth_month: None,
            birth_day: None,
            blood_type: None,
            rating: None,
            review: None,
        },
    )
    .unwrap();
    // 1) 建立 c1 <-> c3 关系时，c1 已绑定 a1，应自动把 c3 也关联到 a1（定位「暂定」）
    upsert_character_relation(
        &sync_conn,
        &UpsertCharacterRelationInput {
            id: None,
            source_character_id: c1,
            target_character_id: c3,
            relation_type: "同伴".into(),
            source_role: None,
            target_role: None,
            note: None,
            strength: Some(4),
        },
    )
    .unwrap();
    let chars_after_rel = list_characters_manage(&sync_conn).unwrap();
    let c3_item = chars_after_rel.iter().find(|c| c.id == c3).unwrap();
    assert!(
        c3_item.works.iter().any(|w| w.anime_id == a1 && w.role_name == "暂定"),
        "related char c3 should auto-link to a1 with role 暂定: {:?}",
        c3_item.works
    );
    // 2) 将 c1 绑定到新作品 a2 时，已有关系的 c2 与 c3 均自动关联到 a2（定位「暂定」），且 c2 在 a1 的原定位不被覆盖
    link_character_work(&sync_conn, c1, a2, Some("主角"), Some("种崎敦美")).unwrap();
    let chars_after_a2 = list_characters_manage(&sync_conn).unwrap();
    let c2_item = chars_after_a2.iter().find(|c| c.id == c2).unwrap();
    assert!(
        c2_item.works.iter().any(|w| w.anime_id == a1 && w.role_name == "主要角色"),
        "existing role on a1 must not be overwritten"
    );
    assert!(
        c2_item.works.iter().any(|w| w.anime_id == a2 && w.role_name == "暂定"),
        "related char c2 should auto-link to a2 with role 暂定: {:?}",
        c2_item.works
    );

    // 验证角色标签与单作品角色查询、批量删除
    set_character_tags(&mut sync_conn, c1, &["精灵".into(), "魔法使".into()]).unwrap();
    let chars_with_tags = list_characters_manage(&sync_conn).unwrap();
    let c1_tagged = chars_with_tags.iter().find(|c| c.id == c1).unwrap();
    assert_eq!(c1_tagged.tags.len(), 2);
    assert!(c1_tagged.tags.contains(&"精灵".to_string()));

    let work_chars = list_work_characters(&sync_conn, a1).unwrap();
    assert_eq!(work_chars.len(), 3);

    delete_character_relation(&sync_conn, rel_id).unwrap();
    let batch_removed = batch_delete_characters(&mut sync_conn, &[c3, c2]).unwrap();
    assert_eq!(batch_removed, 2);
    assert_eq!(list_characters_manage(&sync_conn).unwrap().len(), 1);
    delete_character(&mut sync_conn, c1).unwrap();
    assert!(list_characters_manage(&sync_conn).unwrap().is_empty());
}

#[test]
fn per_item_merge_decisions_and_status_progression_preserve_local_only() {
    use animeow_core::backup::restore_native_backup_with_decisions;
    use animeow_core::merger::MergeItemDecision;
    use animeow_core::studio_features::preview_backup_diff;
    use std::collections::HashMap;

    let tmp = tempfile::tempdir().unwrap();
    let sync_db_path = tmp.path().join("sync.db");
    let paths = BackupPaths::from_studio_root(tmp.path());

    // 1. 构造远端（云端）库并导出备份：
    //    - 作品 A：在看 / 0 集（测试“本机未看 vs 云端在看”且集数为 0 时也能更新）
    //    - 作品 B：看完 / 12 集 / 评分 90
    //    - 作品 C：仅云端新增（将被选择跳过）
    let remote_db_path = tmp.path().join("remote.db");
    let remote_conn = animeow_core::schema::init_sync_db(&remote_db_path).unwrap();
    remote_conn
        .execute(
            "INSERT INTO animes (id, title, subjectType, status, watchedEpisodes, totalEpisodes, rating)
             VALUES (1, '作品A', 'anime', '在看', 0, 12, NULL),
                    (2, '作品B', 'anime', '看完', 12, 12, 90),
                    (3, '作品C-跳过', 'anime', '想看', 0, 12, NULL)",
            [],
        )
        .unwrap();
    let remote_zip = tmp.path().join("remote.animeow.zip");
    export_native_backup(&remote_conn, &remote_zip, &paths, false, false).unwrap();

    // 2. 构造本机库：
    //    - 作品 A：想看 / 0 集
    //    - 作品 B：在看 / 5 集 / 评分 80
    //    - 作品 D：仅本机独有（任何合并操作都不应删除）
    let mut sync_conn = animeow_core::schema::init_sync_db(&sync_db_path).unwrap();
    sync_conn
        .execute(
            "INSERT INTO animes (id, title, subjectType, status, watchedEpisodes, totalEpisodes, rating)
             VALUES (10, '作品A', 'anime', '想看', 0, 12, NULL),
                    (11, '作品B', 'anime', '在看', 5, 12, 80),
                    (12, '作品D-仅本机', 'anime', '在看', 3, 24, NULL)",
            [],
        )
        .unwrap();

    let diffs = preview_backup_diff(&sync_conn, &remote_zip).unwrap();
    let diff_a = diffs.iter().find(|d| d.title == "作品A").unwrap();
    let diff_b = diffs.iter().find(|d| d.title == "作品B").unwrap();
    let diff_c = diffs.iter().find(|d| d.title == "作品C-跳过").unwrap();
    assert_eq!(diff_a.diff_type, "changed");
    assert_eq!(diff_b.diff_type, "changed");
    assert_eq!(diff_c.diff_type, "only_remote");

    // 3. 逐条决策：作品A 采用云端，作品B 保留本机，作品C 跳过不导入
    let mut decisions = HashMap::new();
    decisions.insert(diff_a.item_key.clone(), MergeItemDecision::UseRemote);
    decisions.insert(diff_b.item_key.clone(), MergeItemDecision::KeepLocal);
    decisions.insert(diff_c.item_key.clone(), MergeItemDecision::Skip);

    restore_native_backup_with_decisions(
        &mut sync_conn,
        &remote_zip,
        &paths,
        RestoreSelection::default(),
        RestoreStrategy::MergeKeepLocal,
        &decisions,
    )
    .unwrap();

    let status_a: String = sync_conn
        .query_row("SELECT status FROM animes WHERE title = '作品A'", [], |r| r.get(0))
        .unwrap();
    let (status_b, eps_b): (String, i64) = sync_conn
        .query_row(
            "SELECT status, watchedEpisodes FROM animes WHERE title = '作品B'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .unwrap();
    let count_c: i64 = sync_conn
        .query_row(
            "SELECT COUNT(*) FROM animes WHERE title = '作品C-跳过'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    let count_d: i64 = sync_conn
        .query_row(
            "SELECT COUNT(*) FROM animes WHERE title = '作品D-仅本机'",
            [],
            |r| r.get(0),
        )
        .unwrap();

    assert_eq!(status_a, "在看", "作品A 应按云端决策更新为在看");
    assert_eq!((status_b.as_str(), eps_b), ("在看", 5), "作品B 应严格保留本机进度");
    assert_eq!(count_c, 0, "作品C 应被跳过不导入");
    assert_eq!(count_d, 1, "仅本机独有的作品D 绝不能被删除");

    // 4. 再次对剩余冲突（作品B）执行“冲突项全用云端并合并”，依然保留作品D（仅本机）
    let mut second_decisions = HashMap::new();
    second_decisions.insert(diff_b.item_key.clone(), MergeItemDecision::UseRemote);
    second_decisions.insert(diff_c.item_key.clone(), MergeItemDecision::Skip);
    restore_native_backup_with_decisions(
        &mut sync_conn,
        &remote_zip,
        &paths,
        RestoreSelection::default(),
        RestoreStrategy::MergeKeepLocal,
        &second_decisions,
    )
    .unwrap();

    let (status_b2, eps_b2): (String, i64) = sync_conn
        .query_row(
            "SELECT status, watchedEpisodes FROM animes WHERE title = '作品B'",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .unwrap();
    let count_d2: i64 = sync_conn
        .query_row(
            "SELECT COUNT(*) FROM animes WHERE title = '作品D-仅本机'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!((status_b2.as_str(), eps_b2), ("看完", 12));
    assert_eq!(count_d2, 1, "二次云端优先合并后，本机独有作品D 仍须保留");
}

#[test]
fn series_merge_rejects_deleted_target_and_keeps_linked_members() {
    use animeow_core::studio_features::{batch_assign_series, delete_series, list_series_manage, merge_series};

    let tmp = TempDir::new().unwrap();
    let mut sync = init_sync_db(&tmp.path().join("sync.db")).unwrap();
    let game = create_curator_item(&sync, &NewCuratorItemInput {
        tags: Vec::new(),
        kind: "game".into(),
        title: "测试游戏".into(),
        ..Default::default()
    }).unwrap();
    batch_assign_series(&mut sync, &[("game".into(), game)], "源系列", Some("原作")).unwrap();
    let source_id = list_series_manage(&sync).unwrap()[0].id;
    sync.execute("INSERT INTO series (name) VALUES ('已删除目标')", []).unwrap();
    let target_id = sync.last_insert_rowid();
    delete_series(&mut sync, target_id).unwrap();

    let error = merge_series(&mut sync, source_id, target_id).unwrap_err();
    assert!(error.to_string().contains("目标系列已不存在"));
    let series = list_series_manage(&sync).unwrap();
    assert_eq!(series.len(), 1);
    assert_eq!(series[0].id, source_id);
    assert_eq!(series[0].members[0].id, game);
    assert_eq!(series[0].members[0].series_role.as_deref(), Some("原作"));
}

#[test]
fn duplicate_merge_rejects_trashed_keep_for_every_carrier() {
    use animeow_core::companion_ext::soft_delete_curator_item;
    use animeow_core::repository::query_curator_items;
    use animeow_core::studio_features::merge_duplicate_group;

    let tmp = TempDir::new().unwrap();
    let mut sync = init_sync_db(&tmp.path().join("sync.db")).unwrap();
    let local = init_local_db(&tmp.path().join("local.db")).unwrap();
    for kind in ["anime", "book", "game", "audio"] {
        let make = |title: &str| create_curator_item(&sync, &NewCuratorItemInput {
            tags: Vec::new(),
            kind: kind.into(),
            title: title.into(),
            ..Default::default()
        }).unwrap();
        let keep = make("已移入回收站");
        let drop = make("在库条目");
        soft_delete_curator_item(&sync, kind, keep).unwrap();

        let result = merge_duplicate_group(&mut sync, kind, keep, &[drop]);
        assert!(result.is_err(), "{kind} accepted a deleted keep item");
        let items = query_curator_items(&sync, &local).unwrap();
        assert!(items.iter().any(|item| item.kind == kind && item.id == drop));
    }
}

#[test]
fn duplicate_merge_rejects_a_drop_from_another_carrier_before_writes() {
    use animeow_core::repository::query_curator_items;
    use animeow_core::studio_features::merge_duplicate_group;

    let tmp = TempDir::new().unwrap();
    let mut sync = init_sync_db(&tmp.path().join("sync.db")).unwrap();
    let local = init_local_db(&tmp.path().join("local.db")).unwrap();
    let make = |kind: &str, title: &str| create_curator_item(&sync, &NewCuratorItemInput {
        tags: Vec::new(),
        kind: kind.into(),
        title: title.into(),
        ..Default::default()
    }).unwrap();
    let keep = make("anime", "保留动画");
    let allowed_drop = make("anime", "动画重复项");
    let wrong_drop = make("book", "独立书籍");

    let result = merge_duplicate_group(&mut sync, "anime", keep, &[allowed_drop, wrong_drop]);
    assert!(result.is_err());
    let items = query_curator_items(&sync, &local).unwrap();
    assert!(items.iter().any(|item| item.kind == "anime" && item.id == allowed_drop));
    assert!(items.iter().any(|item| item.kind == "book" && item.id == wrong_drop));
}

#[test]
fn duplicate_merge_accepts_legacy_book_subject_types() {
    use animeow_core::studio_features::merge_duplicate_group;

    let tmp = TempDir::new().unwrap();
    let mut sync = init_sync_db(&tmp.path().join("sync.db")).unwrap();
    sync.execute_batch(
        "INSERT INTO animes (id, title, subjectType) VALUES
         (21, '测试书籍保留项', 'manga'), (22, '测试书籍重复项', 'novel');",
    ).unwrap();

    assert_eq!(merge_duplicate_group(&mut sync, "book", 21, &[22]).unwrap(), 1);
    let keep_removed: bool = sync.query_row(
        "SELECT deletedAt IS NOT NULL FROM animes WHERE id = 21", [], |r| r.get(0),
    ).unwrap();
    let drop_removed: bool = sync.query_row(
        "SELECT deletedAt IS NOT NULL FROM animes WHERE id = 22", [], |r| r.get(0),
    ).unwrap();
    assert!(!keep_removed);
    assert!(drop_removed);
}

#[test]
fn csv_reimport_skips_existing_audio_without_merging_other_carriers() {
    use animeow_core::studio_features::import_works_from_csv;

    let tmp = TempDir::new().unwrap();
    let mut sync = init_sync_db(&tmp.path().join("sync.db")).unwrap();
    let rows = "载体,标题\n音声,测试同名作品\n";
    let first = import_works_from_csv(&mut sync, rows).unwrap();
    assert_eq!(first.imported, 1);
    let second = import_works_from_csv(&mut sync, "载体,标题\n音声,测试同名作品\n游戏,测试同名作品\n").unwrap();
    assert_eq!(second.skipped_duplicates, 1);
    assert_eq!(second.imported, 1);
    let counts: (i64, i64) = sync.query_row(
        "SELECT (SELECT COUNT(*) FROM audio_works), (SELECT COUNT(*) FROM games)",
        [], |row| Ok((row.get(0)?, row.get(1)?)),
    ).unwrap();
    assert_eq!(counts, (1, 1));
}

#[test]
fn watch_dates_roundtrip_validation_and_history_recording() {
    use animeow_core::repository::{
        query_curator_items, update_anime_progress_guarded_with_record,
        update_curator_cell_returning_watch_record,
    };
    use animeow_core::watch_records::list_watch_records;

    let tmp = TempDir::new().unwrap();
    let mut sync = init_sync_db(&tmp.path().join("animeow.db")).unwrap();
    let local = init_local_db(&tmp.path().join("desktop_local.db")).unwrap();

    let anime_id = create_curator_item(
        &sync,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "anime".into(),
            title: "剑豪生死斗".into(),
            status: Some("想看".into()),
            total_episodes: Some(12),
            ..Default::default()
        },
    )
    .unwrap();
    let book_id = create_curator_item(
        &sync,
        &NewCuratorItemInput {
            tags: Vec::new(),
            kind: "book".into(),
            title: "测试书籍".into(),
            status: Some("想看".into()),
            total_episodes: Some(10),
            ..Default::default()
        },
    )
    .unwrap();

    // 1. 非法日期格式拒绝且不产生部分写入（评分不被修改）
    let invalid = update_curator_cell(
        &sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            raw_rating: Some(90),
            watch_finish_date: Some("2026-13-40".into()),
            ..Default::default()
        },
    );
    assert!(invalid.is_err());
    let items_after_err = query_curator_items(&sync, &local).unwrap();
    let item_err = items_after_err.iter().find(|i| i.id == anime_id).unwrap();
    assert_eq!(item_err.raw_rating, None);
    assert_eq!(item_err.watch_finish_date, None);

    // 2. 进度 +1（record_watch_history = true）写入 1 条 watch_records，并自动填 watchStartDate
    let wr1 = update_curator_cell_returning_watch_record(
        &sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            progress_primary: Some(1),
            record_watch_history: true,
            ..Default::default()
        },
    )
    .unwrap();
    assert!(wr1.is_some());
    assert_eq!(list_watch_records(&sync, Some(anime_id)).unwrap().len(), 1);

    // 同日同集重复推进不会产生重复记录
    let wr_dup = update_curator_cell_returning_watch_record(
        &sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            progress_primary: Some(0),
            ..Default::default()
        },
    )
    .unwrap();
    assert_eq!(wr_dup, None);
    let wr_again = update_curator_cell_returning_watch_record(
        &sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            progress_primary: Some(1),
            record_watch_history: true,
            ..Default::default()
        },
    )
    .unwrap();
    assert_eq!(wr_again, None);
    assert_eq!(list_watch_records(&sync, Some(anime_id)).unwrap().len(), 1);

    // 3. 书籍或 record_watch_history = false 不污染 watch_records
    let wr_book = update_curator_cell_returning_watch_record(
        &sync,
        &CellPatch {
            kind: "book".into(),
            id: book_id,
            progress_primary: Some(1),
            record_watch_history: true,
            ..Default::default()
        },
    )
    .unwrap();
    assert_eq!(wr_book, None);
    assert!(list_watch_records(&sync, Some(book_id)).unwrap().is_empty());

    // 4. 同时设状态为「看完」并显式指定历史 watch_finish_date 时，保留用户指定值
    let wr_status = update_curator_cell_returning_watch_record(
        &sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            status: Some("看完".into()),
            watch_start_date: Some("2023-05-01".into()),
            watch_finish_date: Some("2023-06-01".into()),
            ..Default::default()
        },
    )
    .unwrap();
    assert_eq!(wr_status, None);
    let items_custom = query_curator_items(&sync, &local).unwrap();
    let a_custom = items_custom.iter().find(|i| i.id == anime_id).unwrap();
    assert_eq!(a_custom.watch_start_date.as_deref(), Some("2023-05-01"));
    assert_eq!(a_custom.watch_finish_date.as_deref(), Some("2023-06-01"));

    // 5. 清空开始与完成日期
    update_curator_cell(
        &sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            watch_start_date: Some("".into()),
            watch_finish_date: Some("".into()),
            ..Default::default()
        },
    )
    .unwrap();
    let items_cleared = query_curator_items(&sync, &local).unwrap();
    let a_cleared = items_cleared.iter().find(|i| i.id == anime_id).unwrap();
    assert_eq!(a_cleared.watch_start_date, None);
    assert_eq!(a_cleared.watch_finish_date, None);

    // 6. 乐观锁进度更新返回 watch_record_id，不匹配时不写 watch_records
    let guarded_fail = update_anime_progress_guarded_with_record(
        &mut sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            progress_primary: Some(11),
            record_watch_history: true,
            ..Default::default()
        },
        99,
        "看完",
        "剑豪生死斗",
    )
    .unwrap();
    assert!(!guarded_fail.updated);
    assert_eq!(guarded_fail.watch_record_id, None);

    let guarded_ok = update_anime_progress_guarded_with_record(
        &mut sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            status: Some("在看".into()),
            progress_primary: Some(11),
            record_watch_history: true,
            ..Default::default()
        },
        12,
        "看完",
        "剑豪生死斗",
    )
    .unwrap();
    assert!(guarded_ok.updated);
    // 11 < 12 不会触发 clamped > prev_watched，再推进到 12 集应写入第 12 集并标记 completed
    let guarded_advance = update_anime_progress_guarded_with_record(
        &mut sync,
        &CellPatch {
            kind: "anime".into(),
            id: anime_id,
            status: Some("看完".into()),
            progress_primary: Some(12),
            record_watch_history: true,
            ..Default::default()
        },
        11,
        "在看",
        "剑豪生死斗",
    )
    .unwrap();
    assert!(guarded_advance.updated);
    assert!(guarded_advance.watch_record_id.is_some());
    let records = list_watch_records(&sync, Some(anime_id)).unwrap();
    assert_eq!(records.len(), 2);
    let ep12 = records.iter().find(|r| r.episode == 12).unwrap();
    assert_eq!(ep12.status.as_deref(), Some("completed"));
    let undo=CellPatch {
        kind: "anime".into(), id:anime_id, status:Some("在看".into()),
        progress_primary:Some(11), ..Default::default()
    };
    let remove=|db:&mut rusqlite::Connection|animeow_core::repository::apply_video_progress(
        db,&undo,12,"看完","剑豪生死斗",guarded_advance.watch_record_id
    ).unwrap().updated;
    sync.execute("UPDATE watch_records SET recordDateEditedAt=1 WHERE id=?1",[ep12.id]).unwrap();
    assert!(!remove(&mut sync));
    assert_eq!(list_watch_records(&sync,Some(anime_id)).unwrap().len(),2);
    sync.execute("UPDATE watch_records SET recordDateEditedAt=NULL WHERE id=?1",[ep12.id]).unwrap();
    assert!(remove(&mut sync));
    assert!(!remove(&mut sync));
    assert_eq!(list_watch_records(&sync,Some(anime_id)).unwrap().len(),1);
}

#[test]
fn live_action_search_result_keeps_its_category_tags_and_episode_progress() {
    let mut sync = init_sync_db(std::path::Path::new(":memory:")).unwrap();
    let input: NewCuratorItemInput = serde_json::from_value(serde_json::json!({
        "kind": "live_action",
        "title": "迪迦奥特曼",
        "externalSource": "bangumi",
        "externalId": "11304",
        "totalEpisodes": 52,
        "tags": ["特摄"],
        "status": "想看"
    })).unwrap();
    let id = create_curator_item(&sync, &input).unwrap();
    let patch: CellPatch = serde_json::from_value(serde_json::json!({
        "kind": "live_action", "id": id, "progressPrimary": 12
    })).unwrap();
    update_curator_cell(&sync, &patch).unwrap();
    let actual: (String, String, i64, i64, String) = sync.query_row(
        "SELECT a.subjectType, a.status, a.watchedEpisodes, a.totalEpisodes, t.name
         FROM animes a JOIN anime_tags at ON at.animeId = a.id JOIN tags t ON t.id = at.tagId
         WHERE a.id = ?1",
        [id],
        |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
    ).unwrap();
    assert_eq!(actual, ("live_action".into(), "在看".into(), 12, 52, "特摄".into()));

    let remote: animeow_core::cloud::BangumiDiffRow = serde_json::from_value(serde_json::json!({
        "subjectId": 6016,
        "remoteSubjectType": 6,
        "title": "假面骑士空我",
        "diffKind": "only_remote",
        "localSummary": "",
        "remoteSummary": "",
        "remoteStatus": "在看",
        "remoteWatchedEps": 10,
        "remoteTotalEps": 49,
        "remoteCoverUrl": "",
        "remoteAirDate": "",
        "remoteComment": "",
        "remoteTags": ["特摄"]
    })).unwrap();
    assert_eq!(animeow_core::cloud::bangumi_apply_pull_to_local(&mut sync, &[remote], false).unwrap(), 1);
    let imported: (String, i64, i64) = sync.query_row(
        "SELECT subjectType, watchedEpisodes, totalEpisodes FROM animes WHERE externalId = '6016'",
        [], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
    ).unwrap();
    assert_eq!(imported, ("live_action".into(), 10, 49));
}
