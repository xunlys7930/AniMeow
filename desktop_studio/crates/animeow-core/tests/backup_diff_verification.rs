use animeow_core::backup::{
    export_native_backup, restore_native_backup_with_decisions, BackupPaths, RestoreSelection,
    RestoreStrategy,
};
use animeow_core::merger::MergeItemDecision;
use animeow_core::schema::init_sync_db;
use animeow_core::studio_features::preview_backup_diff;
use std::collections::HashMap;

#[test]
fn backup_preview_can_skip_a_distinct_game_with_the_same_title() {
    let tmp = tempfile::tempdir().unwrap();
    let paths = BackupPaths::from_studio_root(tmp.path());
    let mut local = init_sync_db(&tmp.path().join("local.db")).unwrap();
    let remote = init_sync_db(&tmp.path().join("remote.db")).unwrap();
    local.execute(
        "INSERT INTO games (syncId, title, playMinutes, updatedAt)
         VALUES ('local-game', 'Same title', 30, '2026-12-01')",
        [],
    ).unwrap();
    remote.execute(
        "INSERT INTO games (syncId, title, playMinutes, updatedAt)
         VALUES ('remote-game', 'Same title', 60, '2026-12-01')",
        [],
    ).unwrap();

    let zip = tmp.path().join("remote.animeow.zip");
    export_native_backup(&remote, &zip, &paths, false, false).unwrap();
    let diffs = preview_backup_diff(&local, &zip).unwrap();
    let keys: Vec<_> = diffs.iter().map(|item| (item.item_key.as_str(), item.diff_type.as_str())).collect();
    assert_eq!(keys, [("game_sync:remote-game", "only_remote"), ("game_sync:local-game", "only_local")]);

    let decisions = HashMap::from([(diffs[0].item_key.clone(), MergeItemDecision::Skip)]);
    restore_native_backup_with_decisions(
        &mut local, &zip, &paths, RestoreSelection::default(), RestoreStrategy::MergeKeepLocal, &decisions,
    ).unwrap();
    let remaining: String = local.query_row(
        "SELECT group_concat(syncId) FROM games", [], |row| row.get(0),
    ).unwrap();
    assert_eq!(remaining, "local-game");
}

#[test]
fn backup_preview_and_restore_match_games_by_the_same_identifiers() {
    let tmp = tempfile::tempdir().unwrap();
    let paths = BackupPaths::from_studio_root(tmp.path());
    let mut local = init_sync_db(&tmp.path().join("local.db")).unwrap();
    let remote = init_sync_db(&tmp.path().join("remote.db")).unwrap();
    local.execute_batch(
        "INSERT INTO games (syncId, bangumiId, vndbId, title, playMinutes, updatedAt)
         VALUES ('local-bgm', 501, NULL, 'Local Bangumi title', 11, '2026-12-01'),
                ('local-vndb', NULL, 'v17', 'Local VNDB title', 12, '2026-12-01'),
                ('Same-Sync', NULL, NULL, 'Local sync title', 13, '2026-12-01');",
    ).unwrap();
    remote.execute_batch(
        "INSERT INTO games (syncId, bangumiId, vndbId, title, playMinutes, updatedAt)
         VALUES ('remote-bgm', 501, NULL, 'Remote Bangumi title', 21, '2026-11-01'),
                ('remote-vndb', NULL, 'V17', 'Remote VNDB title', 22, '2026-11-01'),
                ('same-sync', NULL, NULL, 'Remote sync title', 23, '2026-11-01');",
    ).unwrap();

    let zip = tmp.path().join("remote.animeow.zip");
    export_native_backup(&remote, &zip, &paths, false, false).unwrap();
    let diffs = preview_backup_diff(&local, &zip).unwrap();
    let mut keys: Vec<_> = diffs.iter().map(|item| (item.item_key.as_str(), item.diff_type.as_str())).collect();
    keys.sort_unstable();
    assert_eq!(keys, [("game_sync:local-bgm", "changed"), ("game_sync:local-vndb", "changed"), ("game_sync:same-sync", "changed")]);

    let decisions = diffs.into_iter().map(|item| (item.item_key, MergeItemDecision::UseRemote)).collect();
    restore_native_backup_with_decisions(
        &mut local, &zip, &paths, RestoreSelection::default(), RestoreStrategy::MergeKeepLocal, &decisions,
    ).unwrap();
    let mut stmt = local.prepare("SELECT playMinutes FROM games ORDER BY playMinutes").unwrap();
    let minutes: Vec<i64> = stmt.query_map([], |row| row.get(0)).unwrap().collect::<rusqlite::Result<_>>().unwrap();
    assert_eq!(minutes, [21, 22, 23]);
}
