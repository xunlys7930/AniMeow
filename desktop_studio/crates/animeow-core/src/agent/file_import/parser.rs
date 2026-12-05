use super::{
    now_rfc3339, ColumnProfile, ColumnValueCount, FileHealthCard, ParsedImportRow,
};
use crate::{Result, StudioError};
use calamine::{Data, Reader};
use encoding_rs::{GB18030, UTF_16BE, UTF_16LE};
use quick_xml::events::Event;
use quick_xml::Reader as XmlReader;
use rusqlite::{params, Connection};
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::io::{Cursor, Read};
use std::path::Path;
use uuid::Uuid;
use zip::ZipArchive;

const MAX_IMPORT_FILE_BYTES: usize = 30 * 1024 * 1024;
const HEAD_SAMPLE_LIMIT: usize = 15;
const TAIL_SAMPLE_LIMIT: usize = 5;
const TOP_VALUES_LIMIT: usize = 10;

struct RawParsedTable {
    headers: Vec<String>,
    rows: Vec<BTreeMap<String, String>>,
    sheet_name: String,
    available_sheets: Vec<String>,
    encoding_note: Option<String>,
}

/// 从磁盘路径读取、解析文件并持久化到 `desktop_local.db`，返回体检卡
pub fn parse_and_store_import_file(
    local_conn: &Connection,
    session_id: &str,
    file_path: &Path,
    sheet_name: Option<&str>,
) -> Result<FileHealthCard> {
    if !file_path.exists() {
        return Err(StudioError::InvalidInput(format!(
            "文件不存在：{}",
            file_path.display()
        )));
    }
    let meta = std::fs::metadata(file_path)?;
    if meta.len() as usize > MAX_IMPORT_FILE_BYTES {
        return Err(StudioError::InvalidInput(
            "文件体积超过 30 MB 上限，请拆分后分批导入。".into(),
        ));
    }
    let bytes = std::fs::read(file_path)?;
    let file_name = file_path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("import_file")
        .to_string();
    parse_and_store_import_bytes(local_conn, session_id, &file_name, &bytes, sheet_name)
}

/// 从字节流解析文件并持久化到 `desktop_local.db`，返回体检卡
pub fn parse_and_store_import_bytes(
    local_conn: &Connection,
    session_id: &str,
    file_name: &str,
    bytes: &[u8],
    sheet_name: Option<&str>,
) -> Result<FileHealthCard> {
    if bytes.is_empty() {
        return Err(StudioError::InvalidInput("文件内容为空，无法解析。".into()));
    }
    if bytes.len() > MAX_IMPORT_FILE_BYTES {
        return Err(StudioError::InvalidInput(
            "文件体积超过 30 MB 上限，请拆分后分批导入。".into(),
        ));
    }

    let file_ext = Path::new(file_name)
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.trim().to_ascii_lowercase())
        .unwrap_or_default();

    let table = match file_ext.as_str() {
        "csv" => parse_delimited_bytes(bytes, false)?,
        "tsv" => parse_delimited_bytes(bytes, true)?,
        "json" => parse_json_bytes(bytes)?,
        "md" | "markdown" => parse_markdown_bytes(bytes)?,
        "txt" => parse_txt_bytes(bytes)?,
        "xlsx" | "xls" | "ods" => parse_spreadsheet_bytes(bytes, sheet_name)?,
        "docx" => parse_docx_bytes(bytes)?,
        "doc" | "pdf" => {
            return Err(StudioError::InvalidInput(
                "暂不支持传统二进制 .doc 或扫描版 .pdf，请先在办公软件中另存为 .xlsx、.docx 或 .csv 后再导入。".into(),
            ));
        }
        other => {
            return Err(StudioError::InvalidInput(format!(
                "暂不支持 .{other} 格式；当前支持 .xlsx / .xls / .docx / .csv / .tsv / .json / .md / .txt。"
            )));
        }
    };

    if table.rows.is_empty() {
        return Err(StudioError::InvalidInput(
            "文件解析成功，但未提取到任何有效数据行。".into(),
        ));
    }

    let file_sha256 = {
        let mut hasher = Sha256::new();
        hasher.update(bytes);
        hex::encode(hasher.finalize())
    };
    let file_id = format!("file_{}", &Uuid::new_v4().simple().to_string()[..12]);
    let parsed_rows: Vec<ParsedImportRow> = table
        .rows
        .into_iter()
        .enumerate()
        .map(|(idx, cells)| ParsedImportRow {
            row_index: (idx + 1) as i64,
            cells,
        })
        .collect();

    let card = build_health_card(
        &file_id,
        file_name,
        &file_ext,
        &table.sheet_name,
        table.available_sheets,
        table.encoding_note,
        table.headers,
        &parsed_rows,
    );

    let headers_json = serde_json::to_string(&card.headers)?;
    let profile_json = serde_json::to_string(&card)?;
    let now = now_rfc3339();

    local_conn.execute_batch("BEGIN IMMEDIATE")?;
    let write_res: Result<()> = (|| {
        local_conn.execute(
            "INSERT INTO agent_import_files (
                id, session_id, file_name, file_ext, file_sha256, sheet_name,
                total_rows, headers_json, profile_json, status, error_message, created_at
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, 'ready', NULL, ?10)",
            params![
                file_id,
                session_id,
                file_name,
                file_ext,
                file_sha256,
                card.sheet_name,
                parsed_rows.len() as i64,
                headers_json,
                profile_json,
                now,
            ],
        )?;

        let mut stmt = local_conn.prepare(
            "INSERT INTO agent_import_file_rows (file_id, row_index, raw_cells_json)
             VALUES (?1, ?2, ?3)",
        )?;
        for row in &parsed_rows {
            let cells_json = serde_json::to_string(&row.cells)?;
            stmt.execute(params![file_id, row.row_index, cells_json])?;
        }
        Ok(())
    })();

    match write_res {
        Ok(()) => {
            local_conn.execute_batch("COMMIT")?;
            Ok(card)
        }
        Err(err) => {
            let _ = local_conn.execute_batch("ROLLBACK");
            Err(err)
        }
    }
}

fn build_health_card(
    file_id: &str,
    file_name: &str,
    file_ext: &str,
    sheet_name: &str,
    available_sheets: Vec<String>,
    encoding_note: Option<String>,
    headers: Vec<String>,
    rows: &[ParsedImportRow],
) -> FileHealthCard {
    let total_rows = rows.len();
    let mut column_stats = Vec::with_capacity(headers.len());

    for header in &headers {
        let mut counts: HashMap<String, usize> = HashMap::new();
        let mut non_empty = 0usize;
        for row in rows {
            if let Some(val) = row.cells.get(header) {
                let trimmed = val.trim();
                if !trimmed.is_empty() {
                    non_empty += 1;
                    *counts.entry(trimmed.to_string()).or_insert(0) += 1;
                }
            }
        }
        let unique_count = counts.len();
        let mut sorted: Vec<(String, usize)> = counts.into_iter().collect();
        sorted.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        let top_values = sorted
            .into_iter()
            .take(TOP_VALUES_LIMIT)
            .map(|(value, count)| ColumnValueCount { value, count })
            .collect();

        let empty_rate = if total_rows == 0 {
            0.0
        } else {
            let raw = (total_rows - non_empty) as f64 / total_rows as f64;
            (raw * 100.0).round() / 100.0
        };

        column_stats.push(ColumnProfile {
            name: header.clone(),
            non_empty_count: non_empty,
            empty_rate,
            unique_count,
            top_values,
        });
    }

    let head_rows = rows.iter().take(HEAD_SAMPLE_LIMIT).cloned().collect();
    let tail_rows = if total_rows > HEAD_SAMPLE_LIMIT {
        let start = total_rows.saturating_sub(TAIL_SAMPLE_LIMIT).max(HEAD_SAMPLE_LIMIT);
        rows[start..].to_vec()
    } else {
        Vec::new()
    };

    FileHealthCard {
        file_id: file_id.to_string(),
        file_name: file_name.to_string(),
        file_ext: file_ext.to_string(),
        sheet_name: sheet_name.to_string(),
        available_sheets,
        encoding_note,
        total_rows,
        headers,
        column_stats,
        head_rows,
        tail_rows,
    }
}

fn decode_text_bytes(bytes: &[u8]) -> (String, Option<String>) {
    if bytes.starts_with(&[0xEF, 0xBB, 0xBF]) {
        let (cow, _, _) = encoding_rs::UTF_8.decode(&bytes[3..]);
        return (cow.into_owned(), None);
    }
    if bytes.starts_with(&[0xFF, 0xFE]) {
        let (cow, _, _) = UTF_16LE.decode(&bytes[2..]);
        return (cow.into_owned(), Some("已自动从 UTF-16LE 转换为 UTF-8".into()));
    }
    if bytes.starts_with(&[0xFE, 0xFF]) {
        let (cow, _, _) = UTF_16BE.decode(&bytes[2..]);
        return (cow.into_owned(), Some("已自动从 UTF-16BE 转换为 UTF-8".into()));
    }
    if let Ok(s) = std::str::from_utf8(bytes) {
        return (s.to_string(), None);
    }
    let (cow, _, had_errors) = GB18030.decode(bytes);
    let note = if had_errors {
        Some("已尝试从 GB18030/GBK 编码转换（含少量不可识别字符）".into())
    } else {
        Some("已自动从 GB18030/GBK 编码转换为 UTF-8".into())
    };
    (cow.into_owned(), note)
}

fn deduplicate_headers(raw: Vec<String>) -> Vec<String> {
    let mut used = HashSet::<String>::new();
    let mut out = Vec::with_capacity(raw.len());
    for (idx, h) in raw.into_iter().enumerate() {
        let base = {
            let t = h.trim();
            if t.is_empty() {
                format!("列{}", idx + 1)
            } else {
                t.to_string()
            }
        };
        if used.insert(base.clone()) {
            out.push(base);
        } else {
            let mut n = 2usize;
            loop {
                let candidate = format!("{base}_{n}");
                if used.insert(candidate.clone()) {
                    out.push(candidate);
                    break;
                }
                n += 1;
            }
        }
    }
    out
}

fn rows_to_table(
    raw_rows: Vec<Vec<String>>,
    sheet_name: String,
    available_sheets: Vec<String>,
    encoding_note: Option<String>,
) -> Result<RawParsedTable> {
    let mut iter = raw_rows
        .into_iter()
        .filter(|r| r.iter().any(|c| !c.trim().is_empty()));
    let header_row = iter
        .next()
        .ok_or_else(|| StudioError::InvalidInput("未检测到有效的表头或数据行。".into()))?;
    let headers = deduplicate_headers(header_row);
    let mut rows = Vec::new();

    for r in iter {
        if r.iter().all(|c| c.trim().is_empty()) {
            continue;
        }
        let mut cells = BTreeMap::new();
        for (idx, h) in headers.iter().enumerate() {
            let val = r.get(idx).map(|s| s.trim().to_string()).unwrap_or_default();
            if !val.is_empty() {
                cells.insert(h.clone(), val);
            }
        }
        if !cells.is_empty() {
            rows.push(cells);
        }
    }

    Ok(RawParsedTable {
        headers,
        rows,
        sheet_name,
        available_sheets,
        encoding_note,
    })
}

fn parse_delimited_bytes(bytes: &[u8], force_tab: bool) -> Result<RawParsedTable> {
    let (text, encoding_note) = decode_text_bytes(bytes);
    let delimiter = if force_tab {
        '\t'
    } else {
        detect_csv_delimiter(&text)
    };
    let raw_rows = parse_rfc4180(&text, delimiter);
    rows_to_table(raw_rows, String::new(), Vec::new(), encoding_note)
}

fn detect_csv_delimiter(text: &str) -> char {
    let first_line = text
        .lines()
        .find(|l| !l.trim().is_empty())
        .unwrap_or_default();
    let commas = first_line.matches(',').count();
    let tabs = first_line.matches('\t').count();
    let semis = first_line.matches(';').count();
    if tabs > commas && tabs >= semis {
        '\t'
    } else if commas == 0 && semis > 0 {
        ';'
    } else {
        ','
    }
}

fn parse_rfc4180(input: &str, delimiter: char) -> Vec<Vec<String>> {
    let mut rows = Vec::<Vec<String>>::new();
    let mut current_row = Vec::<String>::new();
    let mut current_cell = String::new();
    let mut in_quotes = false;
    let mut chars = input.chars().peekable();

    while let Some(ch) = chars.next() {
        if in_quotes {
            if ch == '"' {
                if chars.peek() == Some(&'"') {
                    chars.next();
                    current_cell.push('"');
                } else {
                    in_quotes = false;
                }
            } else {
                current_cell.push(ch);
            }
        } else if ch == '"' && current_cell.trim().is_empty() {
            current_cell.clear();
            in_quotes = true;
        } else if ch == delimiter {
            current_row.push(std::mem::take(&mut current_cell));
        } else if ch == '\r' {
            if chars.peek() == Some(&'\n') {
                chars.next();
            }
            current_row.push(std::mem::take(&mut current_cell));
            rows.push(std::mem::take(&mut current_row));
        } else if ch == '\n' {
            current_row.push(std::mem::take(&mut current_cell));
            rows.push(std::mem::take(&mut current_row));
        } else {
            current_cell.push(ch);
        }
    }

    if !current_cell.is_empty() || !current_row.is_empty() {
        current_row.push(current_cell);
        rows.push(current_row);
    }
    rows
}

fn parse_json_bytes(bytes: &[u8]) -> Result<RawParsedTable> {
    let (text, encoding_note) = decode_text_bytes(bytes);
    let val: Value = serde_json::from_str(text.trim())?;
    let arr = match &val {
        Value::Array(items) => items.as_slice(),
        Value::Object(map) => {
            let mut found = None;
            for key in ["items", "list", "data", "records", "rows", "entries"] {
                if let Some(Value::Array(items)) = map.get(key) {
                    found = Some(items.as_slice());
                    break;
                }
            }
            found.ok_or_else(|| {
                StudioError::InvalidInput(
                    "JSON 根节点需为对象数组，或包含 items / list / data / records 数组字段。".into(),
                )
            })?
        }
        _ => {
            return Err(StudioError::InvalidInput(
                "JSON 格式无效：需为对象数组。".into(),
            ));
        }
    };

    let mut headers = Vec::<String>::new();
    let mut header_set = HashSet::<String>::new();
    let mut rows = Vec::<BTreeMap<String, String>>::new();

    for item in arr {
        let Some(obj) = item.as_object() else {
            continue;
        };
        let mut cells = BTreeMap::new();
        for (k, v) in obj {
            let trimmed_k = k.trim().to_string();
            if trimmed_k.is_empty() {
                continue;
            }
            if header_set.insert(trimmed_k.clone()) {
                headers.push(trimmed_k.clone());
            }
            let s = json_value_to_cell(v);
            if !s.is_empty() {
                cells.insert(trimmed_k, s);
            }
        }
        if !cells.is_empty() {
            rows.push(cells);
        }
    }

    Ok(RawParsedTable {
        headers,
        rows,
        sheet_name: String::new(),
        available_sheets: Vec::new(),
        encoding_note,
    })
}

fn json_value_to_cell(v: &Value) -> String {
    match v {
        Value::Null => String::new(),
        Value::String(s) => s.trim().to_string(),
        Value::Number(n) => n.to_string(),
        Value::Bool(b) => b.to_string(),
        Value::Array(arr) => arr
            .iter()
            .map(json_value_to_cell)
            .filter(|s| !s.is_empty())
            .collect::<Vec<_>>()
            .join(", "),
        Value::Object(_) => serde_json::to_string(v).unwrap_or_default(),
    }
}

fn parse_markdown_bytes(bytes: &[u8]) -> Result<RawParsedTable> {
    let (text, encoding_note) = decode_text_bytes(bytes);
    let lines: Vec<&str> = text.lines().collect();

    // 1. 优先提取最大 Markdown 管道表格
    let mut best_table: Vec<Vec<String>> = Vec::new();
    let mut i = 0usize;
    while i < lines.len() {
        let line = lines[i].trim();
        if line.starts_with('|') && i + 1 < lines.len() && is_md_separator_line(lines[i + 1]) {
            let mut table = Vec::new();
            table.push(split_md_pipe_row(line));
            i += 2;
            while i < lines.len() {
                let row_line = lines[i].trim();
                if row_line.starts_with('|') && row_line.contains('|') {
                    table.push(split_md_pipe_row(row_line));
                    i += 1;
                } else {
                    break;
                }
            }
            if table.len() > best_table.len() {
                best_table = table;
            }
            continue;
        }
        i += 1;
    }

    if best_table.len() >= 2 {
        return rows_to_table(best_table, String::new(), Vec::new(), encoding_note);
    }

    // 2. 回落：解析 Markdown 无序/有序列表
    let mut list_rows = Vec::<BTreeMap<String, String>>::new();
    for line in lines {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        let cleaned = strip_list_prefix(trimmed);
        if cleaned.is_empty() {
            continue;
        }
        let mut cells = BTreeMap::new();
        cells.insert("标题".to_string(), cleaned.to_string());
        list_rows.push(cells);
    }

    Ok(RawParsedTable {
        headers: vec!["标题".to_string()],
        rows: list_rows,
        sheet_name: String::new(),
        available_sheets: Vec::new(),
        encoding_note,
    })
}

fn is_md_separator_line(line: &str) -> bool {
    let t = line.trim();
    if !t.starts_with('|') {
        return false;
    }
    let cells = split_md_pipe_row(t);
    !cells.is_empty()
        && cells
            .iter()
            .all(|c| !c.is_empty() && c.chars().all(|ch| ch == '-' || ch == ':' || ch == ' '))
}

fn split_md_pipe_row(line: &str) -> Vec<String> {
    let trimmed = line.trim().trim_start_matches('|').trim_end_matches('|');
    trimmed
        .split('|')
        .map(|s| s.trim().to_string())
        .collect()
}

fn parse_txt_bytes(bytes: &[u8]) -> Result<RawParsedTable> {
    let (text, encoding_note) = decode_text_bytes(bytes);
    let non_empty: Vec<&str> = text
        .lines()
        .map(str::trim)
        .filter(|l| !l.is_empty())
        .collect();

    if non_empty.is_empty() {
        return Err(StudioError::InvalidInput("文本内容为空，未提取到数据。".into()));
    }

    // 判断是否为制表符或管道符分隔的表格文本
    let sample_count = non_empty.len().min(10);
    let tab_cols: usize = non_empty[..sample_count]
        .iter()
        .filter(|l| l.contains('\t'))
        .count();
    let pipe_cols: usize = non_empty[..sample_count]
        .iter()
        .filter(|l| l.contains('|'))
        .count();

    if tab_cols * 2 >= sample_count {
        let raw_rows: Vec<Vec<String>> = non_empty
            .iter()
            .map(|l| l.split('\t').map(|c| c.trim().to_string()).collect())
            .collect();
        return rows_to_table(raw_rows, String::new(), Vec::new(), encoding_note);
    }
    if pipe_cols * 2 >= sample_count {
        let raw_rows: Vec<Vec<String>> = non_empty
            .iter()
            .map(|l| split_md_pipe_row(l))
            .collect();
        return rows_to_table(raw_rows, String::new(), Vec::new(), encoding_note);
    }

    let mut rows = Vec::with_capacity(non_empty.len());
    for line in non_empty {
        let cleaned = strip_list_prefix(line);
        if cleaned.is_empty() {
            continue;
        }
        let mut cells = BTreeMap::new();
        cells.insert("标题".to_string(), cleaned.to_string());
        rows.push(cells);
    }

    Ok(RawParsedTable {
        headers: vec!["标题".to_string()],
        rows,
        sheet_name: String::new(),
        available_sheets: Vec::new(),
        encoding_note,
    })
}

fn strip_list_prefix(line: &str) -> &str {
    let t = line.trim();
    for prefix in ["- [ ] ", "- [x] ", "- [X] ", "- ", "* ", "+ "] {
        if let Some(rest) = t.strip_prefix(prefix) {
            return rest.trim();
        }
    }
    // 处理 "1. " / "1、" / "1) "
    let bytes = t.as_bytes();
    let mut digits = 0usize;
    while digits < bytes.len() && bytes[digits].is_ascii_digit() {
        digits += 1;
    }
    if digits > 0 && digits < bytes.len() {
        let rest = &t[digits..];
        if let Some(after) = rest
            .strip_prefix(". ")
            .or_else(|| rest.strip_prefix("、"))
            .or_else(|| rest.strip_prefix(") "))
            .or_else(|| rest.strip_prefix("）"))
        {
            return after.trim();
        }
    }
    t
}

fn parse_spreadsheet_bytes(bytes: &[u8], requested_sheet: Option<&str>) -> Result<RawParsedTable> {
    let cursor = Cursor::new(bytes);
    let mut workbook = calamine::open_workbook_auto_from_rs(cursor).map_err(|e| {
        StudioError::InvalidInput(format!("电子表格解析失败：{e}"))
    })?;
    let available_sheets = workbook.sheet_names().to_vec();
    if available_sheets.is_empty() {
        return Err(StudioError::InvalidInput("工作簿中没有任何工作表。".into()));
    }

    let chosen_sheet = if let Some(req) = requested_sheet.map(str::trim).filter(|s| !s.is_empty()) {
        if !available_sheets.iter().any(|s| s == req) {
            return Err(StudioError::InvalidInput(format!(
                "未找到工作表「{req}」，可用工作表：{}",
                available_sheets.join("、")
            )));
        }
        req.to_string()
    } else {
        // 自动选择非空行数最多的工作表
        let mut best_name = available_sheets[0].clone();
        let mut best_rows = 0usize;
        for name in &available_sheets {
            if let Ok(range) = workbook.worksheet_range(name) {
                let non_empty_count = range
                    .rows()
                    .filter(|r| r.iter().any(|c| !matches!(c, Data::Empty)))
                    .count();
                if non_empty_count > best_rows {
                    best_rows = non_empty_count;
                    best_name = name.clone();
                }
            }
        }
        best_name
    };

    let range = workbook.worksheet_range(&chosen_sheet).map_err(|e| {
        StudioError::InvalidInput(format!("读取工作表「{chosen_sheet}」失败：{e}"))
    })?;

    let raw_rows: Vec<Vec<String>> = range
        .rows()
        .map(|row| row.iter().map(calamine_cell_to_string).collect())
        .collect();

    rows_to_table(raw_rows, chosen_sheet, available_sheets, None)
}

fn calamine_cell_to_string(cell: &Data) -> String {
    match cell {
        Data::Empty => String::new(),
        Data::String(s) => s.trim().to_string(),
        Data::Int(i) => i.to_string(),
        Data::Float(f) => {
            if (f - f.round()).abs() < 1e-9 && f.abs() < 1e15 {
                (f.round() as i64).to_string()
            } else {
                f.to_string()
            }
        }
        Data::Bool(b) => b.to_string(),
        Data::DateTime(dt) => dt.to_string(),
        Data::DateTimeIso(s) | Data::DurationIso(s) => s.trim().to_string(),
        Data::Error(e) => format!("#ERR:{e:?}"),
    }
}

fn parse_docx_bytes(bytes: &[u8]) -> Result<RawParsedTable> {
    let cursor = Cursor::new(bytes);
    let mut archive = ZipArchive::new(cursor)?;
    let mut doc_xml = String::new();
    {
        let mut entry = archive.by_name("word/document.xml").map_err(|_| {
            StudioError::InvalidInput("DOCX 文件缺少 word/document.xml，文件可能已损坏。".into())
        })?;
        entry.read_to_string(&mut doc_xml)?;
    }

    let (tables, paragraphs) = extract_docx_tables_and_paragraphs(&doc_xml)?;
    if let Some(best_table) = tables
        .into_iter()
        .filter(|t| t.len() >= 2 && t.first().map(|r| r.len()).unwrap_or(0) >= 2)
        .max_by_key(|t| t.len())
    {
        return rows_to_table(best_table, String::new(), Vec::new(), None);
    }

    if paragraphs.is_empty() {
        return Err(StudioError::InvalidInput(
            "DOCX 文档中未提取到表格或有效文本行。".into(),
        ));
    }

    let joined = paragraphs.join("\n");
    parse_txt_bytes(joined.as_bytes())
}

fn extract_docx_tables_and_paragraphs(xml: &str) -> Result<(Vec<Vec<Vec<String>>>, Vec<String>)> {
    let mut reader = XmlReader::from_str(xml);
    reader.config_mut().trim_text(false);

    let mut tables = Vec::<Vec<Vec<String>>>::new();
    let mut paragraphs = Vec::<String>::new();

    let mut tbl_depth = 0usize;
    let mut current_table: Vec<Vec<String>> = Vec::new();
    let mut current_row: Vec<String> = Vec::new();
    let mut current_cell_paragraphs: Vec<String> = Vec::new();
    let mut in_cell = false;
    let mut in_para = false;
    let mut current_para = String::new();
    let mut in_text = false;

    let mut buf = Vec::new();
    loop {
        match reader.read_event_into(&mut buf) {
            Ok(Event::Start(e)) => {
                let qname = e.name();
                let name = local_xml_name(qname.as_ref());
                match name {
                    b"tbl" => {
                        tbl_depth += 1;
                        if tbl_depth == 1 {
                            current_table.clear();
                        }
                    }
                    b"tr" if tbl_depth == 1 => {
                        current_row.clear();
                    }
                    b"tc" if tbl_depth == 1 => {
                        in_cell = true;
                        current_cell_paragraphs.clear();
                    }
                    b"p" => {
                        in_para = true;
                        current_para.clear();
                    }
                    b"t" if in_para => {
                        in_text = true;
                    }
                    _ => {}
                }
            }
            Ok(Event::Empty(e)) => {
                let qname = e.name();
                let name = local_xml_name(qname.as_ref());
                if in_para && name == b"tab" {
                    current_para.push('\t');
                } else if in_para && name == b"br" {
                    current_para.push('\n');
                }
            }
            Ok(Event::Text(e)) if in_text && in_para => {
                let txt = e.unescape().map_err(|err| {
                    StudioError::InvalidInput(format!("DOCX XML 文本解码失败：{err}"))
                })?;
                current_para.push_str(&txt);
            }
            Ok(Event::End(e)) => {
                let qname = e.name();
                let name = local_xml_name(qname.as_ref());
                match name {
                    b"t" => in_text = false,
                    b"p" => {
                        in_para = false;
                        let cleaned = current_para.trim().to_string();
                        if tbl_depth == 1 && in_cell {
                            if !cleaned.is_empty() {
                                current_cell_paragraphs.push(cleaned);
                            }
                        } else if tbl_depth == 0 && !cleaned.is_empty() {
                            paragraphs.push(cleaned);
                        }
                    }
                    b"tc" if tbl_depth == 1 => {
                        in_cell = false;
                        current_row.push(current_cell_paragraphs.join(" "));
                    }
                    b"tr" if tbl_depth == 1 => {
                        if current_row.iter().any(|c| !c.trim().is_empty()) {
                            current_table.push(std::mem::take(&mut current_row));
                        } else {
                            current_row.clear();
                        }
                    }
                    b"tbl" => {
                        if tbl_depth == 1 && !current_table.is_empty() {
                            tables.push(std::mem::take(&mut current_table));
                        }
                        tbl_depth = tbl_depth.saturating_sub(1);
                    }
                    _ => {}
                }
            }
            Ok(Event::Eof) => break,
            Err(err) => {
                return Err(StudioError::InvalidInput(format!(
                    "DOCX XML 解析失败：{err}"
                )));
            }
            _ => {}
        }
        buf.clear();
    }

    Ok((tables, paragraphs))
}

fn local_xml_name(raw: &[u8]) -> &[u8] {
    match raw.iter().position(|&b| b == b':') {
        Some(pos) => &raw[pos + 1..],
        None => raw,
    }
}
