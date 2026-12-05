use animeow_core::schema::init_sync_db;
use animeow_core::studio_features::{purge_trash_items, query_trash_items, restore_trash_items};
use rusqlite::Connection;

fn trash_fixture() -> Connection {
    let conn = init_sync_db(std::path::Path::new(":memory:")).unwrap();
    conn.execute_batch(
        "INSERT INTO animes (id, title, subjectType, watchedEpisodes, totalEpisodes, rating, deletedAt)
         VALUES (1, 'Anime', 'anime', 3, 12, 85, '2026-11-30'),
                (2, 'Manga', 'manga', 4, 0, NULL, '2026-11-29'),
                (3, 'Novel', 'novel', 0, 0, NULL, '2026-11-29'),
                (4, 'Book', 'book', 0, 0, NULL, '2026-11-29'),
                (5, 'Active anime', 'anime', 0, 0, NULL, NULL),
                (6, 'Legacy blank marker', 'anime', 0, 0, NULL, '   ');
         INSERT INTO games (id, syncId, title, playMinutes, updatedAt, deletedAt)
         VALUES (1, 'game-1', 'Game', 65, '2026-12-01', '2026-12-01'),
                (5, 'game-5', 'Active game', 0, '2026-12-01', NULL);
         INSERT INTO audio_works (id, syncId, title, listenedSeconds, updatedAt, deletedAt)
         VALUES (1, 'audio-1', 'Audio', 119, '2026-12-01', '2026-11-28'),
                (5, 'audio-5', 'Active audio', 0, '2026-12-01', NULL);",
    )
    .unwrap();
    conn
}

#[test]
fn trash_listing_restore_and_purge_preserve_carrier_and_scope() {
    let mut conn = trash_fixture();
    let trash = query_trash_items(&conn).unwrap();
    let keys: Vec<_> = trash.iter().map(|item| (item.kind.as_str(), item.id)).collect();
    assert_eq!(
        keys,
        [("game", 1), ("anime", 1), ("book", 4), ("book", 3), ("book", 2), ("audio", 1)]
    );
    assert_eq!(trash[0].progress_text, "1h 5m");
    assert_eq!(trash[1].progress_text, "3 / 12");
    assert_eq!(trash[1].rating, Some(8.5));
    assert_eq!(trash[4].progress_text, "4");
    assert_eq!(trash[5].progress_text, "已听 1m");
    let serialized = serde_json::to_value(&trash[1]).unwrap();
    assert_eq!(serialized["progressText"], "3 / 12");
    assert_eq!(serialized["deletedAt"], "2026-11-30");

    let restore = [("book".into(), 2), ("game".into(), 1), ("audio".into(), 5)];
    assert_eq!(restore_trash_items(&mut conn, &restore).unwrap(), 2);
    assert_eq!(restore_trash_items(&mut conn, &restore).unwrap(), 0);

    let purge = [("audio".into(), 1), ("anime".into(), 5)];
    assert_eq!(purge_trash_items(&mut conn, &purge).unwrap(), 1);
    assert_eq!(purge_trash_items(&mut conn, &purge).unwrap(), 0);
    assert_eq!(purge_trash_items(&mut conn, &[]).unwrap(), 3);
    assert!(query_trash_items(&conn).unwrap().is_empty());
    assert_eq!(purge_trash_items(&mut conn, &[]).unwrap(), 0);

    for (sql, expected) in [
        ("SELECT title FROM animes ORDER BY id", vec!["Manga", "Active anime", "Legacy blank marker"]),
        ("SELECT title FROM games ORDER BY id", vec!["Game", "Active game"]),
        ("SELECT title FROM audio_works ORDER BY id", vec!["Active audio"]),
    ] {
        let mut stmt = conn.prepare(sql).unwrap();
        let titles: Vec<String> = stmt
            .query_map([], |row| row.get(0))
            .unwrap()
            .collect::<rusqlite::Result<_>>()
            .unwrap();
        assert_eq!(titles, expected);
    }
}

#[test]
fn trash_write_failure_rolls_back_earlier_items_and_allows_retry() {
    let mut conn = trash_fixture();
    let items = [("anime".into(), 1), ("game".into(), 1)];
    conn.execute_batch(
        "CREATE TRIGGER fail_game_restore BEFORE UPDATE OF deletedAt ON games
         BEGIN SELECT RAISE(ABORT, 'forced restore failure'); END;
         CREATE TRIGGER fail_game_purge BEFORE DELETE ON games
         BEGIN SELECT RAISE(ABORT, 'forced purge failure'); END;",
    )
    .unwrap();

    assert!(restore_trash_items(&mut conn, &items).unwrap_err().to_string().contains("forced restore failure"));
    assert!(purge_trash_items(&mut conn, &items).unwrap_err().to_string().contains("forced purge failure"));
    assert!(purge_trash_items(&mut conn, &[]).unwrap_err().to_string().contains("forced purge failure"));
    assert_eq!(query_trash_items(&conn).unwrap().len(), 6);

    conn.execute_batch("DROP TRIGGER fail_game_restore; DROP TRIGGER fail_game_purge;")
        .unwrap();
    assert_eq!(restore_trash_items(&mut conn, &items).unwrap(), 2);
    assert_eq!(purge_trash_items(&mut conn, &[]).unwrap(), 4);
}

#[test]
fn unknown_carrier_cannot_restore_an_anime_with_the_same_id() {
    let mut conn = trash_fixture();
    let items = [("game".into(), 1), ("unknown".into(), 1)];
    assert!(matches!(
        restore_trash_items(&mut conn, &items),
        Err(animeow_core::StudioError::InvalidInput(_))
    ));
    assert_eq!(query_trash_items(&conn).unwrap().len(), 6);
}

#[test]
fn unknown_carrier_cannot_purge_an_anime_with_the_same_id() {
    let mut conn = trash_fixture();
    let items = [("game".into(), 1), ("unknown".into(), 1)];
    assert!(matches!(
        purge_trash_items(&mut conn, &items),
        Err(animeow_core::StudioError::InvalidInput(_))
    ));
    assert_eq!(query_trash_items(&conn).unwrap().len(), 6);
}

#[test]
fn selected_restore_skips_blank_legacy_delete_markers() {
    let mut conn = trash_fixture();
    assert_eq!(restore_trash_items(&mut conn, &[("anime".into(), 6)]).unwrap(), 0);
}

#[test]
fn selected_purge_skips_blank_legacy_delete_markers() {
    let mut conn = trash_fixture();
    assert_eq!(purge_trash_items(&mut conn, &[("anime".into(), 6)]).unwrap(), 0);
}
