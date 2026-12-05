    use super::*;
    use super::common::*;
    use super::rehydrate_ops::apply_direct_rehydrate_patch;
    use crate::agent::storage::load_proposal;
    use crate::agent::types::ProposalStatus;
    use crate::repository::{query_curator_items, CellPatch};
    use crate::studio_features::list_series_manage;
    use rusqlite::{params, Connection};
    use serde_json::json;
    use crate::schema::{init_local_db, init_sync_db};
    use tempfile::tempdir;

    #[test]
    fn external_binding_uses_confirmation_and_reports_partial_application() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch("INSERT INTO animes(id,title) VALUES (1,'作品甲'),(2,'作品乙');").unwrap();
        let args = json!({"operations":[
            {"work_id":1,"kind":"anime","title":"作品甲","external_source":"bangumi","external_id":"621073"},
            {"work_id":2,"kind":"anime","status":"搁置"}
        ]});
        let link = |db: &Connection| db.query_row(
            "SELECT externalId FROM animes WHERE id = 1", [], |row| row.get::<_, Option<String>>(0)
        ).unwrap();
        let (proposal, quick) = create_work_mutations_proposal(&sync, &local, "fixture", &args).unwrap();
        assert!(!quick);
        assert!(proposal.diffs[0].after.contains("621073"));
        assert_eq!(link(&sync), None);
        let (repeat, _) = create_work_mutations_proposal(&sync, &local, "fixture", &args).unwrap();
        assert_eq!(repeat.id, proposal.id);
        commit_proposal(&mut sync, &local, &proposal.id, Some(&[0])).unwrap();
        assert_eq!(link(&sync).as_deref(), Some("621073"));
        let state = |session| super::super::storage::read_proposal_statuses(&local, session, Some(&proposal.id)).unwrap();
        assert_eq!(state("fixture")[0]["status"], "partially_applied");
        assert_eq!(state("fixture")[0]["appliedCount"], 1);
        assert!(state("other").is_empty());
        let duplicate = json!({"operations":[{"work_id":2,"kind":"anime","external_source":"bangumi","external_id":"621073"}]});
        assert!(create_work_mutations_proposal(&sync, &local, "fixture", &duplicate).is_err());
        revert_proposal(&mut sync, &local, &proposal.id).unwrap();
        assert_eq!(link(&sync), None);
        let status = state("fixture");
        let receipt = &status[0];
        assert_eq!(receipt["status"], "reverted");
        assert_eq!(receipt["appliedIndices"], json!([0]));
        assert_eq!(receipt["items"][0]["index"], 0);
        assert_eq!(receipt["items"][0]["executionStatus"], "reverted");
        assert_eq!(receipt["items"][1]["index"], 1);
        assert_eq!(receipt["items"][1]["executionStatus"], "unselected");
    }

    #[test]
    fn deletion_rechecks_the_empty_series_and_keeps_works() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO series (id,name) VALUES (1,'空系列');
             INSERT INTO animes (id,title,watchedEpisodes,subjectType) VALUES (1,'继续保留的小说',1,'book');"
        ).unwrap();
        let args = json!({"operations":[{"action":"delete_empty_series","series_id":1}]});
        let proposal = create_series_mutations_proposal(&sync, &local, "fixture", &args).unwrap();
        sync.execute("UPDATE animes SET seriesId = 1 WHERE id = 1", []).unwrap();
        assert!(commit_proposal(&mut sync, &local, &proposal.id, None).is_err());
        assert!(create_series_mutations_proposal(&sync, &local, "fixture", &args).is_err());
        sync.execute("UPDATE animes SET seriesId = NULL WHERE id = 1", []).unwrap();
        commit_proposal(&mut sync, &local, &proposal.id, None).unwrap();
        assert!(list_series_manage(&sync).unwrap().is_empty());
        assert_eq!(sync.query_row("SELECT watchedEpisodes FROM animes WHERE id = 1", [], |row| row.get::<_, i64>(0)).unwrap(), 1);
    }

    #[test]
    fn progress_preview_and_write_agree_on_status_dates_and_limits() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes(id,title,status,watchedEpisodes,totalEpisodes,watchStartDate,watchFinishDate)
             VALUES (1,'待完结','在看',11,12,'2026-11-10',NULL),
                    (2,'未知总集数','想看',0,0,NULL,NULL),
                    (3,'已有日期','在看',10,12,'2026-10-10','2026-10-12'),
                    (4,'只改总集数','在看',4,12,NULL,NULL);
             INSERT INTO games(id,syncId,title,status,updatedAt) VALUES (1,'g1','游戏','想玩','2026-11-21');
             INSERT INTO audio_works(id,syncId,title,status,updatedAt,durationSeconds,listenedSeconds)
             VALUES (1,'a1','音声','在听','2026-11-21',100,90);",
        ).unwrap();
        let (proposal, _) = create_work_mutations_proposal(&sync, &local, "fixture", &json!({
            "operations": [
                {"work_id":1,"kind":"anime","progress_primary":12},
                {"work_id":2,"kind":"anime","progress_primary":1},
                {"work_id":3,"kind":"anime","status":"看完"},
                {"work_id":4,"kind":"anime","progress_total":2},
                {"work_id":1,"kind":"game","progress_primary":1},
                {"work_id":1,"kind":"audio","progress_primary":105}
            ]
        })).unwrap();
        let after: Vec<_> = proposal.diffs.iter().map(|diff| diff.after.as_str()).collect();
        assert_eq!(after, [
            "进度:12/12 · 状态:看完 · 完结日期:执行时填写日期",
            "进度:1/未知 · 状态:在看 · 开始日期:执行时填写日期",
            "状态:看完 · 进度:12/12",
            "进度:4/2",
            "进度:1 分钟 · 状态:在玩",
            "进度:100/100 · 状态:已听",
        ]);
        assert_eq!(commit_proposal(&mut sync, &local, &proposal.id, None).unwrap().applied_count, 6);
        let rows: i64 = sync.query_row(
            "SELECT COUNT(*) FROM animes WHERE
             (id=1 AND status='看完' AND watchedEpisodes=12 AND watchStartDate='2026-11-10' AND watchFinishDate IS NOT NULL)
             OR (id=2 AND status='在看' AND watchedEpisodes=1 AND watchStartDate IS NOT NULL AND watchFinishDate IS NULL)
             OR (id=3 AND status='看完' AND watchedEpisodes=12 AND watchFinishDate='2026-10-12')
             OR (id=4 AND status='在看' AND watchedEpisodes=4 AND totalEpisodes=2)",
            [], |row| row.get(0),
        ).unwrap();
        assert_eq!(rows, 4);
        let game: String = sync.query_row("SELECT status FROM games WHERE id=1", [], |row| row.get(0)).unwrap();
        let audio: String = sync.query_row("SELECT status FROM audio_works WHERE id=1", [], |row| row.get(0)).unwrap();
        assert_eq!((game.as_str(), audio.as_str()), ("在玩", "已听"));
        assert_eq!(revert_proposal(&mut sync, &local, &proposal.id).unwrap().applied_count, 6);
        let restored: (String, i64, Option<String>) = sync.query_row(
            "SELECT status,watchedEpisodes,watchFinishDate FROM animes WHERE id=1",
            [], |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        ).unwrap();
        assert_eq!(restored, ("在看".into(), 11, None));
    }

    #[test]
    fn progress_approval_rejects_legacy_and_changed_date_previews() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute(
            "INSERT INTO animes(id,title,status,watchedEpisodes,totalEpisodes) VALUES (1,'待完结','在看',11,12)",
            [],
        ).unwrap();
        let args = json!({"operations":[{"work_id":1,"kind":"anime","progress_primary":12}]});
        let (old, _) = create_work_mutations_proposal(&sync, &local, "fixture", &args).unwrap();
        local.execute(
            "UPDATE agent_proposals SET ops_json = json_remove(ops_json, '$[0]._progressEffects') WHERE id=?1",
            [&old.id],
        ).unwrap();
        assert!(commit_proposal(&mut sync, &local, &old.id, None).unwrap_err().to_string().contains("预览"));
        let (fresh, _) = create_work_mutations_proposal(&sync, &local, "fixture", &args).unwrap();
        sync.execute("UPDATE animes SET watchFinishDate='2026-11-20' WHERE id=1", []).unwrap();
        assert!(commit_proposal(&mut sync, &local, &fresh.id, None).unwrap_err().to_string().contains("预览"));
        let current: i64 = sync.query_row("SELECT watchedEpisodes FROM animes WHERE id=1", [], |row| row.get(0)).unwrap();
        assert_eq!(current, 11);
    }

    #[test]
    fn work_proposal_checks_all_fields_and_resolves_colliding_ids() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes(id,title,status) VALUES (1,'动画','在看');
             INSERT INTO games(id,syncId,title,updatedAt,status) VALUES (1,'g1','游戏','2026-11-21','在玩');",
        ).unwrap();
        let create = |operations| create_work_mutations_proposal(
            &sync, &local, "fixture", &json!({"operations":operations}),
        );
        assert!(create(json!([{"work_id":1,"personal_score":8}])).is_err());
        assert!(create(json!([{"work_id":1,"action":"soft_delete"}])).is_err());
        assert!(create(json!([{"work_id":1,"kind":"anime","status":"看完","personal_score":"8.5"}])).is_err());
        assert!(create(json!([{"work_id":1,"kind":"game","status":"看完"}])).is_err());
        assert!(create(json!([{"work_id":1,"kind":"game","tags":["a,b"]}])).is_err());
        assert!(create(json!([{"work_id":1,"kind":"game","tags":["#"]}])).is_err());
        assert!(create(json!([{"work_id":1,"kind":"game","status":"已玩"}])).is_ok());
        assert!(create(json!([{"work_id":1,"kind":"anime","status":"看完","personal_score":8.5}])).is_ok());
    }

    #[test]
    fn work_undo_preserves_historic_links_and_protects_tags_now_in_use() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute_batch(
            "INSERT INTO animes(id,title,review) VALUES (1,'动画','旧的长评'),(2,'另一部','');
             INSERT INTO tags(id,name,color,blocked,sortOrder) VALUES (1,'#旧标签',123,1,8);
             INSERT INTO anime_tags(animeId,tagId) VALUES (1,1);",
        ).unwrap();
        let (proposal, _) = create_work_mutations_proposal(&sync,&local,"fixture",&json!({
            "operations":[{"work_id":1,"kind":"anime","review":"新的评价","tags":["临时标签","复用标签"]}]
        })).unwrap();
        assert!(proposal.diffs[0].before.contains("旧的长评"));
        assert!(proposal.diffs[0].after.contains("新的评价"));
        commit_proposal(&mut sync, &local, &proposal.id, None).unwrap();
        sync.execute(
            "INSERT INTO anime_tags(animeId,tagId) SELECT 2,id FROM tags WHERE name='复用标签'",
            [],
        ).unwrap();
        revert_proposal(&mut sync, &local, &proposal.id).unwrap();
        assert_eq!(work_tag_links(&sync, 1).unwrap(), vec![(1, "#旧标签".into())]);
        assert_eq!(work_tag_links(&sync, 2).unwrap()[0].1, "复用标签");
        let unused: i64 = sync.query_row("SELECT count(*) FROM tags WHERE name='临时标签'", [], |row| row.get(0)).unwrap();
        assert_eq!(unused, 0);
    }

    #[test]
    fn ai_create_rejects_an_existing_external_binding_without_touching_it() {
        let dir = tempdir().unwrap();
        let mut sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync.execute(
            "INSERT INTO animes(id,title,status,watchedEpisodes,externalSource,externalId)
             VALUES (1,'已收藏','在看',3,'bangumi','123')",
            [],
        ).unwrap();
        let (proposal, _) = create_work_mutations_proposal(&sync,&local,"fixture",&json!({
            "operations":[{"action":"create","kind":"anime","title":"同一来源","status":"看完",
                "external_source":"bangumi","external_id":"123"}]
        })).unwrap();
        assert!(commit_proposal(&mut sync, &local, &proposal.id, None).is_err());
        let current: (String,i64,Option<String>) = sync.query_row(
            "SELECT status,watchedEpisodes,deletedAt FROM animes WHERE id=1",[],
            |row| Ok((row.get(0)?,row.get(1)?,row.get(2)?)),
        ).unwrap();
        assert_eq!(current,("在看".into(),3,None));
        assert_eq!(load_proposal(&local,&proposal.id).unwrap().unwrap().0.status,ProposalStatus::Pending);
    }

    #[test]
    fn recovery_publishes_only_committed_transitions() {
        let dir = tempdir().unwrap();
        let sync = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        for committed in [false, true] {
            let (proposal, _) = create_work_mutations_proposal(&sync,&local,"fixture",&json!({
                "operations":[{"action":"create","title":"恢复测试"}],
            })).unwrap();
            let transition_id = format!("transition-{committed}");
            local.execute(
                "INSERT INTO agent_proposal_transitions(id,proposal_id,status,rollback_snapshot_json)
                 VALUES (?1,?2,'applied','[]')",
                params![transition_id,proposal.id],
            ).unwrap();
            if committed {
                sync.execute("INSERT INTO agent_proposal_commits(id) VALUES (?1)", [&transition_id]).unwrap();
            }
            recover_proposal_writes(&sync,&local).unwrap();
            recover_proposal_writes(&sync,&local).unwrap();
            assert_eq!(
                load_proposal(&local,&proposal.id).unwrap().unwrap().0.status,
                if committed { ProposalStatus::Applied } else { ProposalStatus::Pending },
            );
            for (db, table) in [(&sync,"agent_proposal_commits"),(&local,"agent_proposal_transitions")] {
                let rows: i64 = db.query_row(&format!("SELECT count(*) FROM {table}"),[],|row| row.get(0)).unwrap();
                assert_eq!(rows,0);
            }
        }
    }

    #[test]
    fn concurrent_confirmations_only_create_one_item() {
        let dir = tempdir().unwrap();
        let sync_path = dir.path().join("animeow.db");
        let local_path = dir.path().join("desktop_local.db");
        let sync = init_sync_db(&sync_path).unwrap();
        let local = init_local_db(&local_path).unwrap();
        let (proposal, _) = create_work_mutations_proposal(&sync,&local,"fixture",&json!({
            "operations":[{"action":"create","title":"仅创建一次"}],
        })).unwrap();
        let barrier = std::sync::Barrier::new(2);
        let applied = std::thread::scope(|thread| {
            let confirm = || {
                let mut sync = Connection::open(&sync_path).unwrap();
                sync.busy_timeout(std::time::Duration::from_secs(5)).unwrap();
                let local = Connection::open(&local_path).unwrap();
                local.busy_timeout(std::time::Duration::from_secs(5)).unwrap();
                barrier.wait();
                commit_proposal(&mut sync,&local,&proposal.id,None)
            };
            let first = thread.spawn(confirm);
            let second = thread.spawn(confirm);
            [first.join().unwrap(), second.join().unwrap()].iter().filter(|result| result.is_ok()).count()
        });
        assert_eq!(applied,1);
        let inserted: i64 = sync.query_row("SELECT count(*) FROM animes",[],|row| row.get(0)).unwrap();
        assert_eq!(inserted,1);
    }

    #[test]
    fn proposal_preview_shows_unknown_and_updates_progress_total_and_total_episodes() {
        let dir = tempdir().unwrap();
        let mut sync_conn = init_sync_db(&dir.path().join("animeow.db")).unwrap();
        let local_conn = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        sync_conn
            .execute(
                "INSERT INTO animes (id, title, status, watchedEpisodes, totalEpisodes, subjectType)
                 VALUES (101, '测试新番A', '想看', 0, 0, 'anime'),
                        (102, '测试新番B', '在看', 3, 0, 'anime')",
                [],
            )
            .unwrap();

        let args = json!({
            "title": "补全总集数",
            "reason": "核实总集数",
            "operations": [
                {
                    "action": "update",
                    "kind": "anime",
                    "work_id": 101,
                    "progress_primary": 0,
                    "progress_total": 12
                },
                {
                    "action": "update",
                    "kind": "anime",
                    "work_id": 102,
                    "total_episodes": 24
                }
            ]
        });

        let (proposal, is_quick) =
            create_work_mutations_proposal(&sync_conn, &local_conn, "sess-1", &args).unwrap();
        assert!(!is_quick);
        assert_eq!(proposal.diffs.len(), 2);
        assert_eq!(proposal.diffs[0].before, "进度:0/未知");
        assert_eq!(proposal.diffs[0].after, "进度:0/12");
        assert_eq!(proposal.diffs[1].before, "进度:3/未知");
        assert_eq!(proposal.diffs[1].after, "进度:3/24");

        let applied = commit_proposal(&mut sync_conn, &local_conn, &proposal.id, None).unwrap();
        assert_eq!(applied.applied_count, 2);
        let t1: i64 = sync_conn
            .query_row("SELECT totalEpisodes FROM animes WHERE id = 101", [], |r| r.get(0))
            .unwrap();
        let t2: i64 = sync_conn
            .query_row("SELECT totalEpisodes FROM animes WHERE id = 102", [], |r| r.get(0))
            .unwrap();
        assert_eq!(t1, 12);
        assert_eq!(t2, 24);
    }
    #[test]
    fn direct_rehydrate_rejects_changes_during_remote_lookup() {
        let dir = tempfile::tempdir().unwrap();
        let mut sync = crate::schema::init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();
        sync.execute("INSERT INTO animes (id,title) VALUES (1,'作品')", []).unwrap();
        let original = query_curator_items(&sync, &local).unwrap().pop().unwrap();
        let revision = item_revision(&original).unwrap();
        let fields = raw_work_fields(&sync, "anime", 1).unwrap();
        let patch = CellPatch { id: 1, kind: "anime".into(), synopsis: Some("外部简介".into()), ..CellPatch::default() };

        sync.execute("UPDATE animes SET synopsis='用户填的简介' WHERE id=1", []).unwrap();
        assert!(apply_direct_rehydrate_patch(&mut sync, &local, &patch, &revision, &fields).is_err());
        let synopsis = |conn: &Connection| conn.query_row("SELECT synopsis FROM animes WHERE id=1", [], |row| row.get::<_, String>(0)).unwrap();
        assert_eq!(synopsis(&sync), "用户填的简介");

        sync.execute("UPDATE animes SET synopsis=NULL WHERE id=1", []).unwrap();
        apply_direct_rehydrate_patch(&mut sync, &local, &patch, &revision, &fields).unwrap();
        assert_eq!(synopsis(&sync), "外部简介");
    }

