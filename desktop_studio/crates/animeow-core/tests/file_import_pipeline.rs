use animeow_core::agent::file_import::{
    cleanup_session_import_data_on_clear, delete_session_import_data, dry_run,
    exec_inspect_import_file, exec_prepare_import_dry_run, parser,
    summarize_session_import_handles, ImportMappingRules,
};
use animeow_core::schema::{init_local_db, init_sync_db};
use encoding_rs::GB18030;
use rusqlite::{params, Connection};
use serde_json::json;
use std::collections::BTreeMap;
use std::io::{Cursor, Write};
use tempfile::TempDir;
use zip::write::SimpleFileOptions;
use zip::ZipWriter;

fn setup_dbs() -> (TempDir, Connection, Connection) {
    let dir = TempDir::new().expect("tempdir");
    let sync = init_sync_db(&dir.path().join("sync.db")).expect("init sync");
    let local = init_local_db(&dir.path().join("local.db")).expect("init local");
    (dir, sync, local)
}

fn build_minimal_docx(rows: &[&[&str]]) -> Vec<u8> {
    let mut trs = String::new();
    for row in rows {
        let mut tcs = String::new();
        for cell in *row {
            tcs.push_str(&format!(
                "<w:tc><w:p><w:r><w:t>{cell}</w:t></w:r></w:p></w:tc>"
            ));
        }
        trs.push_str(&format!("<w:tr>{tcs}</w:tr>"));
    }
    let doc_xml = format!(
        r#"<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    <w:tbl>{trs}</w:tbl>
  </w:body>
</w:document>"#
    );

    let buf = Cursor::new(Vec::new());
    let mut zip = ZipWriter::new(buf);
    let opts = SimpleFileOptions::default();
    zip.start_file("word/document.xml", opts).unwrap();
    zip.write_all(doc_xml.as_bytes()).unwrap();
    zip.finish().unwrap().into_inner()
}

fn build_minimal_xlsx(rows: &[&[&str]]) -> Vec<u8> {
    let mut sheet_rows = String::new();
    for (r_idx, row) in rows.iter().enumerate() {
        let r_num = r_idx + 1;
        let mut cells = String::new();
        for (c_idx, val) in row.iter().enumerate() {
            let col_letter = (b'A' + c_idx as u8) as char;
            cells.push_str(&format!(
                r#"<c r="{col_letter}{r_num}" t="inlineStr"><is><t>{val}</t></is></c>"#
            ));
        }
        sheet_rows.push_str(&format!(r#"<row r="{r_num}">{cells}</row>"#));
    }

    let content_types = r#"<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
</Types>"#;

    let rels = r#"<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"#;

    let workbook = r#"<?xml version="1.0" encoding="UTF-8"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="书单" sheetId="1" r:id="rId1"/></sheets>
</workbook>"#;

    let wb_rels = r#"<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
</Relationships>"#;

    let sheet1 = format!(
        r#"<?xml version="1.0" encoding="UTF-8"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>{sheet_rows}</sheetData>
</worksheet>"#
    );

    let buf = Cursor::new(Vec::new());
    let mut zip = ZipWriter::new(buf);
    let opts = SimpleFileOptions::default();
    zip.start_file("[Content_Types].xml", opts).unwrap();
    zip.write_all(content_types.as_bytes()).unwrap();
    zip.start_file("_rels/.rels", opts).unwrap();
    zip.write_all(rels.as_bytes()).unwrap();
    zip.start_file("xl/workbook.xml", opts).unwrap();
    zip.write_all(workbook.as_bytes()).unwrap();
    zip.start_file("xl/_rels/workbook.xml.rels", opts).unwrap();
    zip.write_all(wb_rels.as_bytes()).unwrap();
    zip.start_file("xl/worksheets/sheet1.xml", opts).unwrap();
    zip.write_all(sheet1.as_bytes()).unwrap();
    zip.finish().unwrap().into_inner()
}

#[test]
fn parses_batch1_and_batch2_formats_and_rejects_legacy_binary() {
    let (_dir, _sync, local) = setup_dbs();
    let sid = "sess_fmt_test";

    // 1. GBK CSV with BOM-less Chinese + quoted comma
    let csv_utf8 = "标题,状态,进度,评分\n\"狼与香辛料, 第一季\",已看,13,9\n葬送的芙莉莲,在看,18/28,10\n";
    let (gbk_bytes, _, _) = GB18030.encode(csv_utf8);
    let csv_card = parser::parse_and_store_import_bytes(&local, sid, "list.csv", &gbk_bytes, None)
        .expect("gbk csv");
    assert_eq!(csv_card.total_rows, 2);
    assert!(csv_card.encoding_note.is_some());
    assert_eq!(csv_card.head_rows[0].cells.get("标题").map(String::as_str), Some("狼与香辛料, 第一季"));

    // 2. TSV
    let tsv = "标题\t状态\n命运石之门\t已看\n";
    let tsv_card = parser::parse_and_store_import_bytes(&local, sid, "list.tsv", tsv.as_bytes(), None)
        .expect("tsv");
    assert_eq!(tsv_card.total_rows, 1);

    // 3. JSON wrapper object
    let json_data = r#"{"items":[{"标题":"凉宫春日的忧郁","状态":"已看","评分":9}]}"#;
    let json_card = parser::parse_and_store_import_bytes(&local, sid, "list.json", json_data.as_bytes(), None)
        .expect("json");
    assert_eq!(json_card.total_rows, 1);

    // 4. Markdown pipe table
    let md = "# 书单\n\n| 标题 | 状态 |\n| --- | --- |\n| 败北女角太多了！ | 在读 |\n";
    let md_card = parser::parse_and_store_import_bytes(&local, sid, "list.md", md.as_bytes(), None)
        .expect("md");
    assert_eq!(md_card.total_rows, 1);

    // 5. TXT numbered list
    let txt = "1. 轻音少女\n2. 孤独摇滚！\n";
    let txt_card = parser::parse_and_store_import_bytes(&local, sid, "list.txt", txt.as_bytes(), None)
        .expect("txt");
    assert_eq!(txt_card.total_rows, 2);
    assert_eq!(txt_card.head_rows[1].cells.get("标题").map(String::as_str), Some("孤独摇滚！"));

    // 6. DOCX table
    let docx_bytes = build_minimal_docx(&[
        &["标题", "状态", "进度"],
        &["物语系列", "已看", "15"],
        &["魔法少女小圆", "已看", "12"],
    ]);
    let docx_card = parser::parse_and_store_import_bytes(&local, sid, "list.docx", &docx_bytes, None)
        .expect("docx");
    assert_eq!(docx_card.total_rows, 2);
    assert_eq!(docx_card.headers, vec!["标题", "状态", "进度"]);

    // 7. XLSX workbook
    let xlsx_bytes = build_minimal_xlsx(&[
        &["标题", "状态", "评分"],
        &["无职转生", "在读", "8"],
        &["Overlord", "想看", ""],
    ]);
    let xlsx_card = parser::parse_and_store_import_bytes(&local, sid, "list.xlsx", &xlsx_bytes, None)
        .expect("xlsx");
    assert_eq!(xlsx_card.sheet_name, "书单");
    assert_eq!(xlsx_card.total_rows, 2);

    // 8. Legacy .doc and .pdf rejection
    let doc_err = parser::parse_and_store_import_bytes(&local, sid, "old.doc", b"dummy", None)
        .expect_err("reject .doc");
    assert!(doc_err.to_string().contains("另存为"));
    let pdf_err = parser::parse_and_store_import_bytes(&local, sid, "scan.pdf", b"%PDF", None)
        .expect_err("reject .pdf");
    assert!(pdf_err.to_string().contains("另存为"));
}

#[test]
fn thousand_row_dry_run_dedup_overrides_and_session_cleanup() {
    let (_dir, sync, local) = setup_dbs();
    let sid = "sess_1500_rows";

    // 库内预置 2 条记录：1 条动画冲突、1 条轻小说同标题跨类型冲突
    sync.execute(
        "INSERT INTO animes (id, title, originalTitle, subjectType, status, watchedEpisodes, rating, externalId)
         VALUES (101, '葬送的芙莉莲', '葬送のフリーレン', 'anime', '在看', 10, 9, '400602')",
        [],
    )
    .unwrap();
    sync.execute(
        "INSERT INTO animes (id, title, subjectType, status, bookReadVolumes)
         VALUES (102, '某科学的超电磁炮', 'book', '在读', 5)",
        [],
    )
    .unwrap();

    // 构造 1,500 行 CSV：
    // - 第 1 行：与库内 101 冲突（外部 ID + 标题命中）
    // - 第 2 行：与库内 102 跨媒介类型（导入 anime vs 库内 book）-> ambiguous
    // - 第 3 行：边缘状态 "待定补番" -> ambiguous
    // - 第 4 行：空标题 -> error
    // - 第 5 行：与第 6 行重复（第 6 行会被标为文件内重复 ambiguous）
    // - 第 6~1500 行：纯新增（共 1494 条纯新增）
    let mut csv = String::from("作品名,媒介,进度状态,进度,个人打分,BangumiID\n");
    csv.push_str("葬送的芙莉莲,动画,已看,28/28,10,400602\n");
    csv.push_str("某科学的超电磁炮,动画,已看,24,8,\n");
    csv.push_str("边缘测试番剧,动画,待定补番,第3话,8,\n");
    csv.push_str(",动画,想看,0,,\n");
    csv.push_str("测试唯一作品0005,动画,想看,0,,\n");
    csv.push_str("测试唯一作品0005,动画,想看,0,,\n");
    for i in 7..=1500 {
        csv.push_str(&format!("批量测试轻小说{i:04},轻小说,在读,第{i}卷,8,\n"));
    }

    let card = parser::parse_and_store_import_bytes(&local, sid, "bulk_1500.csv", csv.as_bytes(), None)
        .expect("parse 1500 rows");
    assert_eq!(card.total_rows, 1500);
    assert_eq!(card.head_rows.len(), 15);
    assert_eq!(card.tail_rows.len(), 5);
    assert_eq!(card.tail_rows.last().unwrap().row_index, 1500);

    // 验证分页与按行号读取工具
    let paged = exec_inspect_import_file(
        &local,
        sid,
        &json!({ "file_id": card.file_id, "row_indices": [1, 3, 1500] }),
    )
    .expect("read specific rows");
    assert_eq!(paged["returnedCount"], 3);

    // 运行 Dry-Run
    let rules = ImportMappingRules {
        kind: "auto".to_string(),
        title_column: "作品名".to_string(),
        kind_column: Some("媒介".to_string()),
        status_column: Some("进度状态".to_string()),
        progress_column: Some("进度".to_string()),
        score_column: Some("个人打分".to_string()),
        external_id_column: Some("BangumiID".to_string()),
        kind_synonyms: BTreeMap::from([("轻小说".to_string(), "book".to_string())]),
        ..Default::default()
    };

    let report = dry_run::run_import_dry_run(&sync, &local, sid, &card.file_id, &rules, &[], None)
        .expect("run 1500 dry run");

    assert_eq!(report.summary.total_rows, 1500);
    assert_eq!(report.summary.conflict_count, 1);
    assert_eq!(report.summary.ambiguous_count, 3); // 第 2、3、6 行
    assert_eq!(report.summary.error_count, 1); // 第 4 行空标题
    assert_eq!(report.summary.new_count, 1495); // 第 5 行 + 7..=1500 (1494)

    // AI 裁决边缘行（第 2 行强制作为 anime 新建，第 3 行修正状态为想看，第 6 行跳过）
    let rerun = exec_prepare_import_dry_run(
        &sync,
        &local,
        sid,
        &json!({
            "import_job_id": report.import_job_id,
            "overrides": [
                { "row_index": 2, "action": "force_new" },
                { "row_index": 3, "action": "apply", "status": "想看" },
                { "row_index": 6, "action": "skip" }
            ]
        }),
    )
    .expect("rerun with overrides");
    assert_eq!(rerun["summary"]["ambiguousCount"], 0);
    assert_eq!(rerun["summary"]["newCount"], 1497);
    assert_eq!(rerun["summary"]["errorCount"], 2);

    // 验证压缩摘要包含句柄
    let handles_summary = summarize_session_import_handles(&local, sid);
    assert_eq!(handles_summary.len(), 2);
    assert!(handles_summary[0].contains(&card.file_id));
    assert!(handles_summary[1].contains(&report.import_job_id));

    // 验证清空会话会清理未提交的导入任务与关联文件
    cleanup_session_import_data_on_clear(&local, sid).expect("cleanup on clear");
    let remaining_files: i64 = local
        .query_row(
            "SELECT COUNT(*) FROM agent_import_files WHERE session_id = ?1",
            params![sid],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(remaining_files, 0);

    // 确认 delete_session_import_data 可安全幂等执行
    delete_session_import_data(&local, sid).expect("delete session import data");
}

#[test]
fn commit_revert_rollback_and_verify_bridge_preserve_dual_db_invariants() {
    use animeow_core::agent::file_import::commit::{
        commit_import_job, revert_import_job, start_verify_from_import_job,
    };
    use animeow_core::agent::file_import::{
        list_session_import_jobs, ImportJobStatus, ImportMappingRules,
    };
    use animeow_core::agent::storage::{load_work_field_sources, record_work_field_source};

    let (_dir, mut sync, local) = setup_dbs();
    let sid = "sess_import_commit_1";

    // 预置 1 条库内番剧（含手填评分，用于验证 overwrite_non_user 保护与 fill_missing）
    sync.execute(
        "INSERT INTO animes (title, subjectType, status, watchedEpisodes, rating, updatedAt)
         VALUES ('CLANNAD', 'anime', '在看', 0, 90, 1000)",
        [],
    )
    .unwrap();
    let exist_id = sync.last_insert_rowid();
    record_work_field_source(&local, "anime", exist_id, "personal_score", "user").unwrap();

    // 准备 3 行 CSV：第 1 行新增动画，第 2 行冲突更新 CLANNAD，第 3 行新增书籍
    let dir = std::env::temp_dir().join(format!("animeow_imp_commit_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let csv_path = dir.join("batch.csv");
    std::fs::write(
        &csv_path,
        "标题,类型,状态,进度,评分\n\
         葬送的芙莉莲,anime,在看,12,9\n\
         CLANNAD,anime,看完,24,6\n\
         虫师,book,想看,0,8\n",
    )
    .unwrap();

    let card = parser::parse_and_store_import_file(&local, sid, &csv_path, None).unwrap();
    let _ = std::fs::remove_dir_all(&dir);

    let rules = ImportMappingRules {
        kind: "auto".to_string(),
        title_column: "标题".to_string(),
        kind_column: Some("类型".to_string()),
        status_column: Some("状态".to_string()),
        progress_column: Some("进度".to_string()),
        score_column: Some("评分".to_string()),
        conflict_strategy: "overwrite_non_user".to_string(),
        ..Default::default()
    };

    let report = dry_run::run_import_dry_run(&sync, &local, sid, &card.file_id, &rules, &[], None)
        .unwrap();
    assert_eq!(report.summary.new_count, 2);
    assert_eq!(report.summary.conflict_count, 1);

    // 1. 事务失败回滚测试：篡改第 3 行 status 为非法状态，验证第 1、2 行全部回滚且 local_conn 零污染
    local
        .execute(
            "UPDATE agent_import_job_items
             SET parsed_payload_json = json_set(parsed_payload_json, '$.status', '非法状态_测试')
             WHERE job_id = ?1 AND row_index = 3",
            params![report.import_job_id],
        )
        .unwrap();
    let err = commit_import_job(&mut sync, &local, sid, &report.import_job_id, &[1, 2, 3], None)
        .unwrap_err();
    assert!(err.to_string().contains("状态"));

    let anime_count_after_fail: i64 = sync
        .query_row("SELECT COUNT(*) FROM animes WHERE deletedAt IS NULL", [], |r| r.get(0))
        .unwrap();
    assert_eq!(anime_count_after_fail, 1, "批内失败时主库必须整批回滚");
    let jobs_after_fail = list_session_import_jobs(&local, sid).unwrap();
    assert_eq!(jobs_after_fail[0].status, ImportJobStatus::DryRunReady.as_str());

    // 恢复第 3 行合法状态并提交全部 3 行
    local
        .execute(
            "UPDATE agent_import_job_items
             SET parsed_payload_json = json_set(parsed_payload_json, '$.status', '想看')
             WHERE job_id = ?1 AND row_index = 3",
            params![report.import_job_id],
        )
        .unwrap();

    let committed = commit_import_job(&mut sync, &local, sid, &report.import_job_id, &[1, 2, 3], None)
        .unwrap();
    assert_eq!(committed.created_count, 2);
    assert_eq!(committed.updated_count, 1);
    assert_eq!(committed.job.status, ImportJobStatus::Committed.as_str());
    assert!(committed.job.can_revert);
    assert!(committed.job.can_start_verify);

    // 验证 overwrite_non_user 未覆盖 user 手填的 personal_score=90，但更新了进度 24 与状态 看完
    let (st, ep, rt): (String, i64, i64) = sync
        .query_row(
            "SELECT status, watchedEpisodes, rating FROM animes WHERE id = ?1",
            params![exist_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .unwrap();
    assert_eq!(st, "已看");
    assert_eq!(ep, 24);
    assert_eq!(rt, 90, "user 手填评分不得被覆盖");
    let fsrc = load_work_field_sources(&local, "anime", exist_id).unwrap();
    assert_eq!(fsrc.get("personal_score").map(|v| v.0.as_str()), Some("user"));

    // 2. 启动 verify_job_id 后台核实衔接（幂等返回同一任务）
    let vjob1 = start_verify_from_import_job(&sync, &local, sid, &report.import_job_id, None)
        .unwrap();
    assert_eq!(vjob1.total_count, 3);
    let vjob2 = start_verify_from_import_job(&sync, &local, sid, &report.import_job_id, None)
        .unwrap();
    assert_eq!(vjob1.id, vjob2.id);

    // 3. 整批撤销：新建 2 条软删，冲突条目恢复为 在看 / 0 / 90
    let reverted = revert_import_job(&mut sync, &local, sid, &report.import_job_id).unwrap();
    assert_eq!(reverted.reverted_count, 3);
    assert_eq!(reverted.job.status, ImportJobStatus::Reverted.as_str());
    assert!(!reverted.job.can_revert);

    let active_after_revert: i64 = sync
        .query_row("SELECT COUNT(*) FROM animes WHERE deletedAt IS NULL", [], |r| r.get(0))
        .unwrap();
    assert_eq!(active_after_revert, 1);
    let (st2, ep2, rt2): (String, i64, i64) = sync
        .query_row(
            "SELECT status, watchedEpisodes, rating FROM animes WHERE id = ?1",
            params![exist_id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .unwrap();
    assert_eq!(st2, "在看");
    assert_eq!(ep2, 0);
    assert_eq!(rt2, 90);
}

#[test]
fn inspect_prefers_file_id_and_commit_skips_noop_and_splits_verify_vs_rehydrate() {
    use animeow_core::agent::file_import::commit::{
        commit_import_job, start_verify_from_import_job,
    };

    let (_dir, mut sync, local) = setup_dbs();
    let sid = "sess_import_split";

    // 预置两部库内未绑定书籍（想看 / 0）
    sync.execute(
        "INSERT INTO animes (title, subjectType, status, watchedEpisodes, rating, updatedAt)
         VALUES ('有编号的新书', 'book', '想看', 0, 0, 1000)",
        [],
    )
    .unwrap();
    let book_a_id = sync.last_insert_rowid();
    sync.execute(
        "INSERT INTO animes (title, subjectType, status, watchedEpisodes, rating, updatedAt)
         VALUES ('无变化骨架书', 'book', '想看', 0, 0, 1000)",
        [],
    )
    .unwrap();

    let dir = std::env::temp_dir().join(format!("animeow_imp_split_{}", uuid::Uuid::new_v4()));
    std::fs::create_dir_all(&dir).unwrap();
    let csv_path = dir.join("books_enrich.csv");
    std::fs::write(
        &csv_path,
        "标题,状态,当前进度,Bangumi条目ID\n\
         有编号的新书,想看,0,310731\n\
         无变化骨架书,想看,0,\n\
         全新无编号书,想看,0,\n",
    )
    .unwrap();

    let card = parser::parse_and_store_import_file(&local, sid, &csv_path, None).unwrap();
    let _ = std::fs::remove_dir_all(&dir);

    // 1. 同时传入有效 file_id 与裸文件名 file_path，应优先按 file_id 成功读取而不报 NOT_FOUND_LOCAL
    let inspected = exec_inspect_import_file(
        &local,
        sid,
        &json!({
            "file_id": card.file_id,
            "file_path": "books_enrich.csv"
        }),
    )
    .expect("已有 file_id 时不应被裸文件名 file_path 阻断");
    assert_eq!(inspected["fileId"], card.file_id);
    assert_eq!(inspected["totalRows"], 3);

    // 2. Dry-Run 与落库（fill_missing）
    let rules = ImportMappingRules {
        title_column: "标题".into(),
        kind: "book".into(),
        status_column: Some("状态".into()),
        progress_column: Some("当前进度".into()),
        external_id_column: Some("Bangumi条目ID".into()),
        conflict_strategy: "fill_missing".into(),
        ..Default::default()
    };
    let report =
        dry_run::run_import_dry_run(&sync, &local, sid, &card.file_id, &rules, &[], None).unwrap();
    let committed =
        commit_import_job(&mut sync, &local, sid, &report.import_job_id, &[1, 2, 3], None)
            .unwrap();

    // 行 1 绑定了 Bangumi ID（更新 1）；行 2 无任何字段变化（跳过 1）；行 3 新增（新增 1）
    assert_eq!(committed.updated_count, 1);
    assert_eq!(committed.skipped_count, 1);
    assert_eq!(committed.created_count, 1);
    assert!(committed.job.can_rehydrate_bound);
    assert_eq!(committed.job.bound_rehydrate_count, 1);
    assert!(committed.job.can_start_verify);
    assert_eq!(committed.job.unbound_verify_count, 1);

    // 验证行 1 已绑定 Bangumi ID
    let ext_id: Option<String> = sync
        .query_row(
            "SELECT externalId FROM animes WHERE id = ?1",
            params![book_a_id],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(ext_id.as_deref(), Some("310731"));

    // 3. 启动后台核实：只应纳入未绑定的行 3（1 部），不应把已带 Bangumi ID 的行 1 塞进模糊检索
    let vjob =
        start_verify_from_import_job(&sync, &local, sid, &report.import_job_id, None).unwrap();
    assert_eq!(vjob.total_count, 1);
}

#[test]
fn import_rehydrate_leaves_local_db_available_while_waiting_for_sync_db() {
    use std::sync::{mpsc, Mutex, TryLockError};
    use std::thread;
    use std::time::{Duration, Instant};

    let dir = tempfile::tempdir().unwrap();
    let sync_db = Mutex::new(init_sync_db(&dir.path().join("sync.db")).unwrap());
    let local_db = Mutex::new(init_local_db(&dir.path().join("local.db")).unwrap());
    let sync_guard = sync_db.lock().unwrap();
    let (started, waiting) = mpsc::channel();
    let result = thread::scope(|scope| {
        let worker = scope.spawn(|| {
            let runtime = tokio::runtime::Builder::new_current_thread()
                .enable_all()
                .build()
                .unwrap();
            started.send(()).unwrap();
            runtime.block_on(
                animeow_core::agent::file_import::commit::create_rehydrate_proposal_from_import_job(
                    &sync_db,
                    &local_db,
                    dir.path(),
                    "fixture-session",
                    "fixture-missing-job",
                ),
            )
        });

        let ready = waiting.recv_timeout(Duration::from_secs(2));
        let deadline = Instant::now() + Duration::from_millis(500);
        let mut held_local = false;
        while ready.is_ok() && Instant::now() < deadline {
            if matches!(local_db.try_lock(), Err(TryLockError::WouldBlock)) {
                held_local = true;
                break;
            }
            thread::sleep(Duration::from_millis(2));
        }
        drop(sync_guard);
        let result = worker.join().unwrap();
        ready.unwrap();
        assert!(!held_local, "导入补全等待藏品库时仍占用本地库");
        result
    });
    assert!(matches!(result, Err(error) if error.to_string().contains("未找到导入预演任务")));
}
