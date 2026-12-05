use animeow_core::schema::init_sync_db;
use animeow_core::studio_features::{
    list_tags_manage, merge_tags, purge_unused_tag_by_id, purge_unused_tags, rename_tag,
};
use rusqlite::Connection;

fn tag_fixture() -> Connection {
    let conn = init_sync_db(std::path::Path::new(":memory:")).unwrap();
    conn.execute_batch(
        "INSERT INTO tags (id, name, sortOrder) VALUES (1, 'Fantasy', 0), (2, 'Adventure', 1);
         INSERT INTO animes (id, title) VALUES (1, 'Anime');
         INSERT INTO anime_tags (animeId, tagId) VALUES (1, 1);
         INSERT INTO games (id, syncId, tags, updatedAt)
         VALUES (1, 'game-1', 'Fantasy; Adventure，Strategy', '2026-12-01');
         INSERT INTO audio_works (id, syncId, tags, updatedAt)
         VALUES (1, 'audio-1', 'Fantasy', '2026-12-01');",
    )
    .unwrap();
    conn
}

#[test]
fn tag_rewrites_roll_back_across_media_and_can_retry() {
    let mut conn = tag_fixture();
    conn.execute_batch(
        "CREATE TRIGGER reject_audio_tags BEFORE UPDATE OF tags ON audio_works
         BEGIN SELECT RAISE(ABORT, 'forced tag rewrite failure'); END;",
    )
    .unwrap();

    let error = rename_tag(&mut conn, 1, "Magic").unwrap_err();
    assert!(error.to_string().contains("forced tag rewrite failure"));
    assert_eq!(list_tags_manage(&conn).unwrap()[0].name, "Fantasy");
    let game_tags = |conn: &Connection| -> String {
        conn.query_row("SELECT tags FROM games WHERE id = 1", [], |row| row.get(0))
            .unwrap()
    };
    assert_eq!(game_tags(&conn), "Fantasy; Adventure，Strategy");

    conn.execute_batch("DROP TRIGGER reject_audio_tags;").unwrap();
    rename_tag(&mut conn, 1, "Magic").unwrap();
    assert_eq!(game_tags(&conn), "Magic, Adventure, Strategy");
    assert_eq!(merge_tags(&mut conn, 1, 2).unwrap(), 1);
    assert_eq!(game_tags(&conn), "Adventure, Strategy");
    let audio_tags: String = conn
        .query_row("SELECT tags FROM audio_works WHERE id = 1", [], |row| row.get(0))
        .unwrap();
    assert_eq!(audio_tags, "Adventure");
    let tags = list_tags_manage(&conn).unwrap();
    assert_eq!(tags.len(), 1);
    assert_eq!(tags[0].name, "Adventure");
}

#[test]
fn usage_counts_each_active_work_once_across_carriers() {
    let conn = tag_fixture();
    conn.execute_batch(
        "UPDATE games SET tags = ' FANTASY; fantasy，Adventure' WHERE id = 1;
         INSERT INTO audio_works (syncId, tags, updatedAt, deletedAt)
         VALUES ('deleted-audio', 'Adventure', '2026-12-01', '2026-12-01');
         INSERT INTO tags (id, name) VALUES (3, 'Fan'), (4, 'Zeta'), (5, 'Alpha');",
    )
    .unwrap();
    let tags = list_tags_manage(&conn).unwrap();
    let counts: Vec<_> = tags.iter().map(|tag| (tag.name.as_str(), tag.usage_count)).collect();
    assert_eq!(counts, [("Fantasy", 3), ("Adventure", 1), ("Alpha", 0), ("Fan", 0), ("Zeta", 0)]);
}

#[test]
fn single_and_bulk_purge_protect_tags_used_only_by_games_or_audio() {
    let mut conn = tag_fixture();
    conn.execute_batch(
        "UPDATE audio_works SET tags = '音声专用' WHERE id = 1;
         INSERT INTO tags (id, name) VALUES (3, '音声专用'), (4, '闲置');",
    )
    .unwrap();
    for id in [2, 3] {
        assert!(matches!(
            purge_unused_tag_by_id(&conn, id),
            Err(animeow_core::StudioError::InvalidInput(_))
        ));
    }
    assert_eq!(purge_unused_tags(&mut conn).unwrap(), 1);
    let remaining: Vec<_> = list_tags_manage(&conn).unwrap().into_iter().map(|tag| tag.id).collect();
    assert_eq!(remaining, [1, 2, 3]);
}

#[test]
fn desktop_bulk_purge_rolls_back_earlier_deletions_and_can_retry() {
    let mut conn = init_sync_db(std::path::Path::new(":memory:")).unwrap();
    conn.execute_batch(
        "INSERT INTO tags (id, name) VALUES (1, 'Earlier'), (2, 'Later');
         INSERT INTO animes (id, title, deletedAt) VALUES (1, 'Trashed', '2026-12-01');
         INSERT INTO anime_tags (animeId, tagId) VALUES (1, 1);
         CREATE TRIGGER reject_later_tag BEFORE DELETE ON tags WHEN OLD.id = 2
         BEGIN SELECT RAISE(ABORT, 'forced tag purge failure'); END;",
    )
    .unwrap();

    let error = purge_unused_tags(&mut conn).unwrap_err();
    assert!(error.to_string().contains("forced tag purge failure"));
    assert_eq!(list_tags_manage(&conn).unwrap().len(), 2);
    let link_count: i64 = conn
        .query_row("SELECT COUNT(*) FROM anime_tags WHERE animeId = 1 AND tagId = 1", [], |row| row.get(0))
        .unwrap();
    assert_eq!(link_count, 1);

    conn.execute_batch("DROP TRIGGER reject_later_tag;").unwrap();
    assert_eq!(purge_unused_tags(&mut conn).unwrap(), 2);
    assert_eq!(purge_unused_tags(&mut conn).unwrap(), 0);
}
