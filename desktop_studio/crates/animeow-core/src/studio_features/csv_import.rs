use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use uuid::Uuid;

// ============================================================================
// CSV 表格批量导入（兼容桌面端导出 CSV 与常见通用表格列）
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CsvImportReport {
    pub imported: usize,
    pub skipped_duplicates: usize,
    pub failed_rows: usize,
}

fn parse_csv_rows(raw: &str) -> Vec<Vec<String>> {
    let text = raw.strip_prefix('\u{feff}').unwrap_or(raw);
    let mut rows = Vec::new();
    let mut row = Vec::new();
    let mut field = String::new();
    let mut in_quotes = false;
    let mut chars = text.chars().peekable();
    while let Some(c) = chars.next() {
        if in_quotes {
            if c == '"' {
                if chars.peek() == Some(&'"') {
                    chars.next();
                    field.push('"');
                } else {
                    in_quotes = false;
                }
            } else {
                field.push(c);
            }
        } else {
            match c {
                '"' => in_quotes = true,
                ',' => {
                    row.push(std::mem::take(&mut field));
                }
                '\r' => {
                    if chars.peek() == Some(&'\n') {
                        chars.next();
                    }
                    row.push(std::mem::take(&mut field));
                    rows.push(std::mem::take(&mut row));
                }
                '\n' => {
                    row.push(std::mem::take(&mut field));
                    rows.push(std::mem::take(&mut row));
                }
                _ => field.push(c),
            }
        }
    }
    if !field.is_empty() || !row.is_empty() {
        row.push(field);
        rows.push(row);
    }
    rows
}

pub fn import_works_from_csv(sync_conn: &mut Connection, csv_text: &str) -> Result<CsvImportReport> {
    let rows = parse_csv_rows(csv_text);
    if rows.len() < 2 {
        return Err(StudioError::InvalidInput("CSV 文件缺少表头或数据行".into()));
    }
    let headers: Vec<String> = rows[0].iter().map(|h| h.trim().to_lowercase()).collect();
    let find_col = |names: &[&str]| -> Option<usize> {
        headers
            .iter()
            .position(|h| names.iter().any(|n| h == n || h.contains(n)))
    };

    let idx_title = find_col(&["标题", "名称", "作品", "title", "name"])
        .ok_or_else(|| StudioError::InvalidInput("CSV 表头缺少「标题 / title」列".into()))?;
    let idx_kind = find_col(&["载体", "类型", "分类", "kind", "type"]);
    let idx_orig = find_col(&["原名", "original"]);
    let idx_status = find_col(&["状态", "status"]);
    let idx_prog = find_col(&["主进度", "已看", "进度", "watched", "progress"]);
    let idx_total = find_col(&["总进度", "总集", "total"]);
    let idx_score = find_col(&["个人评分", "评分", "score", "rating"]);
    let idx_studio = find_col(&["社团", "制作", "studio", "circle"]);
    let idx_date = find_col(&["发售", "开播", "日期", "date"]);

    let mut existing = HashSet::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT COALESCE(subjectType, 'anime'), title FROM animes WHERE deletedAt IS NULL",
        )?;
        let iter = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        for r in iter {
            let (subj, t) = r?;
            let bucket = if matches!(subj.as_str(), "book" | "manga" | "novel") { "book" } else { "anime" };
            existing.insert(format!("{bucket}:{}", t.trim().to_lowercase()));
        }
    }
    for (kind, sql) in [
        ("game", "SELECT title FROM games WHERE deletedAt IS NULL"),
        ("audio", "SELECT title FROM audio_works WHERE deletedAt IS NULL"),
    ] {
        let mut stmt = sync_conn.prepare(sql)?;
        let iter = stmt.query_map([], |r| r.get::<_, String>(0))?;
        for r in iter {
            existing.insert(format!("{kind}:{}", r?.trim().to_lowercase()));
        }
    }

    let get_cell = |r: &[String], idx: Option<usize>| -> String {
        idx.and_then(|i| r.get(i)).map(|s| s.trim().to_string()).unwrap_or_default()
    };

    let mut imported = 0usize;
    let mut skipped_duplicates = 0usize;
    let mut failed_rows = 0usize;
    let now = Utc::now().to_rfc3339();
    let tx = sync_conn.transaction()?;

    for r in rows.iter().skip(1) {
        let title = get_cell(r, Some(idx_title));
        if title.is_empty() {
            continue;
        }
        let raw_kind = get_cell(r, idx_kind).to_lowercase();
        let kind = if raw_kind.contains("书") || raw_kind.contains("小说") || raw_kind.contains("漫") || raw_kind == "book" {
            "book"
        } else if raw_kind.contains("游") || raw_kind.contains("gal") || raw_kind == "game" {
            "game"
        } else if raw_kind.contains("音") || raw_kind.contains("asmr") || raw_kind == "audio" {
            "audio"
        } else {
            "anime"
        };
        let dup_key = format!("{kind}:{}", title.to_lowercase());
        if existing.contains(&dup_key) {
            skipped_duplicates += 1;
            continue;
        }

        let orig = get_cell(r, idx_orig);
        let status = get_cell(r, idx_status);
        let prog = get_cell(r, idx_prog).parse::<i64>().unwrap_or(0).max(0);
        let total = get_cell(r, idx_total).parse::<i64>().unwrap_or(0).max(0);
        let rating = get_cell(r, idx_score)
            .parse::<f64>()
            .ok()
            .filter(|&v| v > 0.0 && v <= 10.0)
            .map(|v| (v * 10.0).round() as i64);
        let studio = get_cell(r, idx_studio);
        let date = get_cell(r, idx_date);

        let res = match kind {
            "game" => {
                let st = if status.is_empty() { "想玩".to_string() } else { status };
                let rating_val = rating.unwrap_or(0);
                tx.execute(
                    "INSERT INTO games (syncId, title, originalTitle, status, playMinutes, rating, developer, releaseDate, updatedAt)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                    params![Uuid::new_v4().to_string(), title, orig, st, prog, rating_val, studio, date, now],
                )
            }
            "audio" => {
                let st = if status.is_empty() { "想听".to_string() } else { status };
                let rating_val = rating.unwrap_or(0);
                tx.execute(
                    "INSERT INTO audio_works (syncId, title, originalTitle, status, listenedSeconds, rating, circle, releaseDate, updatedAt)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                    params![Uuid::new_v4().to_string(), title, orig, st, prog * 60, rating_val, studio, date, now],
                )
            }
            _ => {
                let st = if status.is_empty() { "想看".to_string() } else { status };
                let subj = if kind == "book" { "book" } else { "anime" };
                tx.execute(
                    "INSERT INTO animes (title, originalTitle, status, watchedEpisodes, totalEpisodes, rating, studio, airDate, subjectType, createdAt)
                     VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                    params![title, orig, st, prog, total, rating, studio, date, subj, now],
                )
            }
        };
        match res {
            Ok(_) => {
                existing.insert(dup_key);
                imported += 1;
            }
            Err(_) => failed_rows += 1,
        }
    }
    tx.commit()?;
    Ok(CsvImportReport {
        imported,
        skipped_duplicates,
        failed_rows,
    })
}
