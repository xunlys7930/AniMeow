pub(super) use crate::repository::external_binding::{
    find_active_bangumi_holder, has_anime_external_id, read_work_external_tuple,
    write_work_external_tuple,
};
use crate::agent::types::AgentProposal;
use crate::repository::{
    automatic_progress_status, clamp_recorded_progress, is_completed_status, normalize_tag_list,
    resolve_effective_progress, resolve_effective_progress_parts, CuratorItem, MAX_EPISODE_TOTAL,
};
use crate::studio_features::carrier_label;
use crate::{Result, StudioError};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

pub(super) fn norm_title_check(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(char::to_lowercase)
        .collect()
}

pub(super) fn check_expected_title(op: &Value, item: &CuratorItem) -> Result<()> {
    let Some(expected) = op
        .get("expected_title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
    else {
        return Ok(());
    };
    let ne = norm_title_check(expected);
    let nt = norm_title_check(&item.title);
    let no = norm_title_check(&item.original_title);
    let ok = !ne.is_empty()
        && ((!nt.is_empty() && (nt == ne || nt.contains(&ne) || ne.contains(&nt)))
            || (!no.is_empty() && (no == ne || no.contains(&ne) || ne.contains(&no))));
    if !ok {
        return Err(StudioError::InvalidInput(format!(
            "TITLE_MISMATCH: 作品 #{} 实际标题为《{}》，与传入的 expected_title「{expected}」不一致，已拦截防误写。请核对正确的作品 ID。",
            item.id, item.title
        )));
    }
    Ok(())
}

pub(super) fn find_item<'a>(items: &'a [CuratorItem], kind: Option<&str>, id: i64) -> Option<&'a CuratorItem> {
    items.iter().find(|item| item.id == id && kind.is_none_or(|kind| item.kind == kind))
}

pub(super) fn resolve_work(items: &[CuratorItem], id: i64) -> Result<&CuratorItem> {
    let mut matches = items.iter().filter(|item| item.id == id);
    let item = matches.next().ok_or_else(|| StudioError::InvalidInput(
        format!("找不到作品 #{id}，请重新查询藏品。"),
    ))?;
    if matches.next().is_some() {
        return Err(StudioError::InvalidInput(format!("作品编号 #{id} 对应多个载体，请指定 kind。")));
    }
    Ok(item)
}

/// 统一的作品目标解析：传入 kind 时按载体精确查找；省略 kind 时走多载体歧义拦截（验证 2）
pub(super) fn resolve_work_by_kind_or_unique<'a>(
    items: &'a [CuratorItem],
    kind: Option<&str>,
    id: i64,
) -> Result<&'a CuratorItem> {
    let clean_kind = kind.map(str::trim).filter(|s| !s.is_empty());
    if let Some(k) = clean_kind {
        find_item(items, Some(k), id).ok_or_else(|| {
            StudioError::InvalidInput(format!("找不到{}下的作品 #{id}，请先查库核对。", carrier_label(k)))
        })
    } else {
        resolve_work(items, id)
    }
}

/// D1/E：校验 ISO 日期格式（允许空字符串表示清空，或 YYYY / YYYY-MM / YYYY-MM-DD）；
/// 若传入带时间后缀的 UTC 串（如 `2026-10-10T16:00:00.000Z`），给出按东八区换算的建议值，避免直接截断少一天。
pub(super) fn validate_iso_release_date(raw: &str) -> Result<()> {
    let s = raw.trim();
    if s.is_empty() {
        return Ok(());
    }
    if s.len() == 4 && s.chars().all(|c| c.is_ascii_digit()) {
        let y: i32 = s.parse().unwrap_or(0);
        if (1900..=2100).contains(&y) {
            return Ok(());
        }
    }
    if s.len() == 7 && s.as_bytes()[4] == b'-' {
        let padded = format!("{s}-01");
        if chrono::NaiveDate::parse_from_str(&padded, "%Y-%m-%d").is_ok() {
            return Ok(());
        }
    }
    if s.len() == 10 && chrono::NaiveDate::parse_from_str(s, "%Y-%m-%d").is_ok() {
        return Ok(());
    }
    if let Some(suggested) = crate::agent::tools_read::suggest_normalized_release_date(s) {
        return Err(StudioError::InvalidInput(format!(
            "release_date `{s}` 包含时间后缀或非标准分隔符，请使用标准日期格式（按东八区换算建议：`{suggested}`）。"
        )));
    }
    Err(StudioError::InvalidInput(format!(
        "release_date `{s}` 格式无效，请使用 YYYY-MM-DD（如 2014-04-11）、YYYY-MM、YYYY 或空字符串清空。"
    )))
}

pub(crate) fn validate_status(conn: &Connection, kind: &str, status: &str, current: Option<&str>) -> Result<()> {
    let status = status.trim();
    let allowed = match kind {
        "game" => matches!(status, "想玩" | "未玩" | "在玩" | "已玩" | "搁置" | "弃坑" | "通关"),
        "audio" => matches!(status, "想听" | "未听" | "在听" | "已听" | "搁置" | "弃坑"),
        "anime" | "book" => {
            matches!(status, "在看" | "看完" | "想看" | "未看" | "搁置" | "弃坑" | "已看"
                | "想读" | "在读" | "未读" | "读完" | "已读" | "已完成" | "完结")
                || conn.query_row(
                    "SELECT EXISTS (SELECT 1 FROM watch_statuses WHERE name = ?1)",
                    [status], |row| row.get(0),
                )?
        }
        _ => false,
    };
    if !status.is_empty() && (allowed || current == Some(status)) {
        return Ok(());
    }
    let (label, supported) = match kind {
        "game" => ("游戏", "想玩/未玩/在玩/已玩/通关/搁置/弃坑"),
        "audio" => ("音声", "想听/未听/在听/已听/搁置/弃坑"),
        "book" => ("书籍", "想看/想读/在看/在读/看完/读完/搁置/弃坑"),
        _ => ("动画", "想看/未看/在看/看完/搁置/弃坑"),
    };
    Err(StudioError::InvalidInput(format!(
        "「{status}」不是{label}可用的状态（{label}支持：{supported}；混合清单批量改状态仅支持共同状态「搁置」「弃坑」）。"
    )))
}

pub(super) const WORK_UPDATE_SUPPORTED_FIELDS: &str =
    "status, progress_primary, progress_total, total_episodes, book_volumes, book_chapters, personal_score, memo, review, tags, release_date, cover_url, workType, mediaFormat, media_format, movieFormat, studio_or_circle, synopsis, original_title, clear_original_title, external_source, external_id, field_source";

pub(super) const WORK_CREATE_SUPPORTED_FIELDS: &str =
    "kind, title, original_title, cover_url, status, progress_primary, progress_total, total_episodes, book_volumes, book_chapters, studio_or_circle, release_date, public_score, external_source, external_id, synopsis, workType, mediaFormat, media_format, movieFormat, tags, series_name, series_role, field_source";

pub(super) fn normalize_work_format_value(raw: &str) -> String {
    let t = raw.trim();
    if t.is_empty() {
        return String::new();
    }
    match t.to_ascii_lowercase().as_str() {
        "tv" | "tv动画" => "TV".into(),
        "movie" | "剧场版" => "剧场版".into(),
        "剧场版动画" => "剧场版动画".into(),
        "ova" => "OVA".into(),
        "oad" => "OAD".into(),
        "web" | "ona" | "web动画" | "网络动画" => "WEB".into(),
        "总集篇" | "recap" => "总集篇".into(),
        "特别篇" | "sp" => "特别篇".into(),
        _ => t.to_string(),
    }
}

pub(super) fn format_is_movie_str(s: &str) -> bool {
    let low = s.trim().to_ascii_lowercase();
    low.contains("剧场版")
        || low.contains("劇場版")
        || low.contains("电影")
        || low.contains("映画")
        || low == "movie"
        || low.contains(" movie")
}

/// D3/D7：统一解析 `media_format` / `mediaFormat` / `workType` / `work_type` / `movieFormat` / `movie_format`，
/// 并校验字段间不矛盾（例如 `workType="剧场版"` 与 `movieFormat=false` 冲突）。
pub(super) fn resolve_op_media_format(op: &Value, kind: &str) -> Result<Option<String>> {
    let mf_raw = op
        .get("mediaFormat")
        .or_else(|| op.get("media_format"))
        .and_then(Value::as_str);
    let wt_raw = op
        .get("workType")
        .or_else(|| op.get("work_type"))
        .and_then(Value::as_str);
    let movie_flag = op
        .get("movieFormat")
        .or_else(|| op.get("movie_format"))
        .and_then(Value::as_bool);

    if mf_raw.is_none() && wt_raw.is_none() && movie_flag.is_none() {
        return Ok(None);
    }
    if matches!(kind, "game" | "audio") {
        return Err(StudioError::InvalidInput(format!(
            "载体 {kind} 不支持 workType / mediaFormat / movieFormat 字段。"
        )));
    }

    let mf_norm = mf_raw.map(normalize_work_format_value);
    let wt_norm = wt_raw.map(normalize_work_format_value);

    // 校验显式传入的 workType 与 mediaFormat 若同为非空时不可矛盾
    if let (Some(ref m), Some(ref w)) = (&mf_norm, &wt_norm) {
        if !m.is_empty() && !w.is_empty() && format_is_movie_str(m) != format_is_movie_str(w) {
            return Err(StudioError::InvalidInput(format!(
                "workType({w}) 与 mediaFormat({m}) 语义冲突，请统一。"
            )));
        }
    }
    let chosen = mf_norm
        .filter(|s| !s.is_empty())
        .or_else(|| wt_norm.filter(|s| !s.is_empty()))
        .or_else(|| {
            if mf_raw.is_some() || wt_raw.is_some() {
                Some(String::new())
            } else {
                None
            }
        });

    if let Some(is_movie) = movie_flag {
        if let Some(ref c) = chosen {
            if !c.is_empty() && format_is_movie_str(c) != is_movie {
                let field_name = if wt_raw.is_some() { "workType" } else { "mediaFormat" };
                return Err(StudioError::InvalidInput(format!(
                    "字段 {field_name}({c}) 与 movieFormat({is_movie}) 语义冲突：{} 对应的 movieFormat 应为 {}，请统一或只传 {field_name}。",
                    c,
                    format_is_movie_str(c)
                )));
            }
        } else {
            return Ok(Some(if is_movie { "剧场版".into() } else { "TV".into() }));
        }
    }

    Ok(chosen)
}

pub(super) fn parse_personal_score_input(value: &Value) -> Option<f64> {
    if value.is_null() {
        return Some(0.0);
    }
    value.as_f64().filter(|score| (0.0..=10.0).contains(score))
}

pub(super) fn validate_work_update(op: &Value, item: &CuratorItem, conn: &Connection) -> Result<()> {
    let fields = op.as_object().ok_or_else(|| StudioError::InvalidInput("作品变更须为对象。".into()))?;
    let mut rejected = Vec::<String>::new();
    for (name, value) in fields {
        let valid = match name.as_str() {
            "status" | "memo" | "review" | "action" | "kind" | "resolvedTitle" | "title"
            | "expected_title" | "original_title" | "external_source" | "external_id"
            | "release_date" | "cover_url" | "studio_or_circle" | "media_format" | "mediaFormat"
            | "workType" | "work_type" | "synopsis" | "field_source" | "_expectedRevision"
            | "_rehydrateSource" | "_coverStrategyReason" => value.is_string(),
            "movieFormat" | "movie_format" | "clear_original_title" | "_coverIsLocal" | "_fromResultSnapshot" => value.is_boolean(),
            "progress_primary" | "progress_total" | "total_episodes" | "book_volumes"
            | "book_chapters" => value.as_i64().is_some_and(|n| n >= 0),
            "personal_score" => parse_personal_score_input(value).is_some(),
            "tags" => value.as_array().is_some_and(|tags| tags.iter().all(Value::is_string)),
            "work_id" => value.as_i64().is_some_and(|id| id > 0),
            "_previewVersion" => value.as_u64() == Some(2),
            "_progressEffects" => value.is_array(),
            "_fieldBaselines" => value.is_object(),
            _ => false,
        };
        if !valid {
            rejected.push(name.clone());
        }
    }
    if !rejected.is_empty() {
        let score_hint = if rejected.iter().any(|k| k == "personal_score") {
            "（提示：personal_score 须为 0~10 数值或 null，传 0 或 null 可清空评分恢复为未评）"
        } else {
            ""
        };
        return Err(StudioError::InvalidInput(format!(
            "字段 [{}] 的值无效或 update 操作不支持该字段{}。update 支持字段：{WORK_UPDATE_SUPPORTED_FIELDS}。",
            rejected.join(", "),
            score_hint
        )));
    }
    let changes = [
        "status",
        "memo",
        "review",
        "progress_primary",
        "progress_total",
        "total_episodes",
        "book_volumes",
        "book_chapters",
        "book_volumes",
        "book_chapters",
        "personal_score",
        "tags",
        "external_source",
        "external_id",
        "original_title",
        "clear_original_title",
        "release_date",
        "cover_url",
        "studio_or_circle",
        "media_format",
        "mediaFormat",
        "workType",
        "work_type",
        "movieFormat",
        "movie_format",
        "synopsis",
    ];
    if !changes.iter().any(|key| fields.contains_key(*key)) {
        let passed: Vec<&str> = fields.keys().map(String::as_str).collect();
        return Err(StudioError::InvalidInput(format!(
            "请选择需要修改的字段（当前仅传入：[{}]）。update 支持字段：{WORK_UPDATE_SUPPORTED_FIELDS}。",
            passed.join(", ")
        )));
    }
    let _ = resolve_op_media_format(op, &item.kind)?;
    if let Some(rd) = op["release_date"].as_str() {
        validate_iso_release_date(rd)?;
    }
    if let Some(status) = op["status"].as_str() {
        validate_status(conn, &item.kind, status, Some(&item.status))?;
    }
    if fields.contains_key("external_source") || fields.contains_key("external_id") {
        let external_id = op["external_id"].as_str().unwrap_or_default();
        if !matches!(item.kind.as_str(), "anime" | "book") || op["external_source"] != "bangumi"
            || !external_id.parse::<u64>().is_ok_and(|id| id > 0 && id.to_string() == external_id)
        {
            return Err(StudioError::InvalidInput("绑定需要动画或书籍、Bangumi 来源及有效的数字条目 ID。".into()));
        }
        if has_anime_external_id(conn, item.id)? {
            return Err(StudioError::InvalidInput(format!(
                "作品 #{}《{}》已有外部绑定，请先在作品详情中核对。",
                item.id, item.title
            )));
        }
        if let Some((holder_id, holder_kind, holder_title)) =
            find_active_bangumi_holder(conn, external_id, item.id)?
        {
            return Err(StudioError::InvalidInput(format!(
                "该 Bangumi 条目（{external_id}）已绑定到在库作品：《{holder_title}》（{} #{holder_id}）。",
                carrier_label(&holder_kind)
            )));
        }
    }
    if op["memo"].as_str().is_some_and(|text| text.trim().chars().count() > 10_000) {
        return Err(StudioError::InvalidInput("短评最多 10000 字。".into()));
    }
    if op["tags"].as_array().is_some_and(|tags| {
        tags.iter().any(|tag| tag.as_str().is_some_and(|text| text.trim().trim_start_matches('#').trim().is_empty()))
    }) {
        return Err(StudioError::InvalidInput("标签不能是空白。清空标签时请提供空数组。".into()));
    }
    if item.kind != "book"
        && (fields.contains_key("book_volumes") || fields.contains_key("book_chapters"))
    {
        return Err(StudioError::InvalidInput(
            "仅书籍支持 book_volumes / book_chapters 字段。".into(),
        ));
    }
    if (item.kind == "game" && extract_op_progress_total(op).is_some())
        || (matches!(item.kind.as_str(), "game" | "audio") && op["memo"].is_string())
    {
        return Err(StudioError::InvalidInput("此载体不支持该进度或短评字段。".into()));
    }
    if op["progress_total"].is_number() && op["total_episodes"].is_number()
        && op["progress_total"] != op["total_episodes"]
    {
        return Err(StudioError::InvalidInput("提案中提供了两个不同的总进度。".into()));
    }
    if matches!(item.kind.as_str(), "game" | "audio")
        && op["tags"].as_array().is_some_and(|tags| {
            tags.iter().any(|tag| tag.as_str().is_some_and(|text| text.contains([',', '，', ';'])))
        })
    {
        return Err(StudioError::InvalidInput("单个游戏或音声标签不能含逗号或分号。".into()));
    }
    // 进度语义安全：修改 workType/mediaFormat 后，或同时传入当前进度与总进度时，校验 progressPrimary <= progressTotal
    let req_total_opt = extract_op_progress_total(op);
    let req_primary_opt = op.get("progress_primary").and_then(Value::as_i64);
    let touches_format = fields.contains_key("workType")
        || fields.contains_key("work_type")
        || fields.contains_key("mediaFormat")
        || fields.contains_key("media_format")
        || fields.contains_key("movieFormat")
        || fields.contains_key("movie_format");
    if matches!(item.kind.as_str(), "anime" | "book")
        && (touches_format || (req_total_opt.is_some() && req_primary_opt.is_some()))
    {
        let eff_total = req_total_opt.unwrap_or(item.progress_total);
        let eff_primary = req_primary_opt.unwrap_or_else(|| resolve_effective_progress(item).0);
        if eff_total > 0 && eff_primary > eff_total {
            return Err(StudioError::InvalidInput(format!(
                "字段 progress_primary({eff_primary}) 与 progress_total({eff_total}) 冲突：形态或进度修改后当前进度超过总进度，请先调整进度或总集数。"
            )));
        }
    }
    Ok(())
}

pub(super) fn validate_work_create(op: &Value) -> Result<()> {
    let fields = op.as_object().ok_or_else(|| StudioError::InvalidInput("新增作品须为对象。".into()))?;
    let mut rejected = Vec::<String>::new();
    for (name, value) in fields {
        let valid = match name.as_str() {
            "action" | "kind" | "title" | "original_title" | "cover_url" | "status"
            | "studio_or_circle" | "release_date" | "external_source" | "external_id"
            | "synopsis" | "media_format" | "mediaFormat" | "workType" | "work_type"
            | "series_name" | "series_role" | "role" | "field_source" => value.is_string(),
            "movieFormat" | "movie_format" => value.is_boolean(),
            "total_episodes" | "progress_total" | "progress_primary" | "book_volumes"
            | "book_chapters" => {
                value.as_i64().is_some_and(|n| n >= 0)
            }
            "public_score" => value.as_f64().is_some_and(|score| (0.0..=10.0).contains(&score)),
            "tags" => value.as_array().is_some_and(|tags| tags.iter().all(Value::is_string)),
            _ => false,
        };
        if !valid {
            rejected.push(name.clone());
        }
    }
    if !rejected.is_empty() {
        return Err(StudioError::InvalidInput(format!(
            "新增作品不支持字段 [{}] 或其值无效。create 支持字段：{WORK_CREATE_SUPPORTED_FIELDS}。",
            rejected.join(", ")
        )));
    }
    let kind = op.get("kind").and_then(Value::as_str).unwrap_or("anime");
    if kind != "book"
        && (fields.contains_key("book_volumes") || fields.contains_key("book_chapters"))
    {
        return Err(StudioError::InvalidInput(
            "仅书籍支持 book_volumes / book_chapters 字段。".into(),
        ));
    }
    let _ = resolve_op_media_format(op, kind)?;
    if let Some(rd) = op.get("release_date").and_then(Value::as_str) {
        validate_iso_release_date(rd)?;
    }
    if op.get("progress_total").is_some()
        && op.get("total_episodes").is_some()
        && op["progress_total"] != op["total_episodes"]
    {
        return Err(StudioError::InvalidInput("新增作品提供了两个不同的总进度（progress_total 与 total_episodes）。".into()));
    }
    let total = extract_op_progress_total(op).unwrap_or(0);
    if let Some(primary) = op.get("progress_primary").and_then(Value::as_i64) {
        if total > 0 && primary > total {
            return Err(StudioError::InvalidInput(format!(
                "新增作品当前进度 progress_primary({primary}) 不能超过总进度({total})。"
            )));
        }
    }
    if op["tags"].as_array().is_some_and(|tags| {
        tags.iter().any(|tag| tag.as_str().is_some_and(|text| text.trim().trim_start_matches('#').trim().is_empty()))
    }) {
        return Err(StudioError::InvalidInput("新增作品标签不能包含空白项。".into()));
    }
    Ok(())
}

pub(super) fn tag_names(values: &[Value]) -> Vec<String> {
    values.iter().filter_map(Value::as_str).map(str::to_string).collect()
}

pub(crate) fn work_tag_links(conn: &Connection, work_id: i64) -> Result<Vec<(i64, String)>> {
    let mut stmt = conn.prepare_cached(
        "SELECT t.id, t.name FROM tags t JOIN anime_tags a ON a.tagId = t.id
         WHERE a.animeId = ?1 ORDER BY t.id",
    )?;
    let rows = stmt.query_map([work_id], |row| Ok((row.get(0)?, row.get(1)?)))?;
    Ok(rows.collect::<std::result::Result<_, _>>()?)
}

pub(crate) fn restore_tag_links(conn: &Connection, work_id: i64, links: &Value, legacy_names: &Value) -> Result<()> {
    let changed = || StudioError::InvalidInput("原标签已改名或移除，无法安全撤销本次标签修改。".into());
    let ids = if links.is_array() {
        let links: Vec<(i64, String)> = serde_json::from_value(links.clone())?;
        let mut stmt = conn.prepare_cached("SELECT name FROM tags WHERE id = ?1")?;
        for (id, original_name) in &links {
            let current = stmt.query_row([id], |row| row.get::<_, String>(0)).optional()?;
            if current.as_deref() != Some(original_name) {
                return Err(changed());
            }
        }
        links.into_iter().map(|(id, _)| id).collect::<Vec<_>>()
    } else {
        let names = legacy_names.as_array().ok_or_else(changed)?;
        let mut stmt = conn.prepare_cached("SELECT id FROM tags WHERE name = ?1")?;
        let mut ids = Vec::new();
        for name in names {
            let name = name.as_str().ok_or_else(changed)?;
            ids.push(stmt.query_row([name], |row| row.get(0)).optional()?.ok_or_else(changed)?);
        }
        ids
    };
    conn.prepare_cached("DELETE FROM anime_tags WHERE animeId = ?1")?.execute([work_id])?;
    let mut insert = conn.prepare_cached("INSERT INTO anime_tags (animeId, tagId) VALUES (?1, ?2)")?;
    for tag_id in ids {
        insert.execute(params![work_id, tag_id])?;
    }
    Ok(())
}

pub(super) fn tag_definitions(conn: &Connection) -> Result<Vec<(i64, String)>> {
    let mut stmt = conn.prepare("SELECT id, json_array(name,color,blocked,sortOrder) FROM tags")?;
    let rows = stmt.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
    Ok(rows.collect::<std::result::Result<_, _>>()?)
}

pub(crate) fn score_to_raw(score: f64) -> i64 {
    (score.clamp(0.0, 10.0) * 10.0).round() as i64
}

pub(super) fn format_progress_preview(kind: &str, primary: i64, total: i64) -> String {
    if total > 0 {
        format!("{primary}/{total}")
    } else if kind == "game" {
        format!("{primary} 分钟")
    } else {
        format!("{primary}/未知")
    }
}

pub(super) struct WorkProgressPreview {
    pub(super) primary: i64,
    pub(super) total: i64,
    pub(super) show_progress: bool,
    pub(super) effects: Vec<(&'static str, String, &'static str)>,
}

pub(super) fn resolve_book_progress_fields_for_patch(
    kind: &str,
    op: &Value,
    before: Option<&CuratorItem>,
    resolved_mf: Option<&str>,
) -> (Option<i64>, Option<i64>, Option<i64>) {
    let req_prim = op.get("progress_primary").and_then(Value::as_i64);
    if kind != "book" {
        return (req_prim, None, None);
    }
    let req_vol = op.get("book_volumes").and_then(Value::as_i64);
    let req_ch = op.get("book_chapters").and_then(Value::as_i64);
    if req_vol.is_some() || req_ch.is_some() {
        return (req_prim, req_vol, req_ch);
    }
    if let Some(p) = req_prim {
        let eff_mf = resolved_mf.or_else(|| before.and_then(|b| b.media_format.as_deref()));
        let tags = before.map(|b| b.tags.as_slice()).unwrap_or(&[]);
        let (_, unit) = resolve_effective_progress_parts(
            "book",
            eff_mf,
            tags,
            p,
            before.and_then(|b| b.book_volumes),
            before.and_then(|b| b.book_chapters),
        );
        let is_novel_mf = eff_mf.is_some_and(|m| {
            let low = m.trim().to_ascii_lowercase();
            low.contains("小说") || low.contains("novel")
        });
        if unit == "卷" && (before.and_then(|b| b.book_volumes).is_some() || is_novel_mf) {
            return (None, Some(p), None);
        }
        if unit == "话" && before.and_then(|b| b.book_chapters).is_some() {
            return (Some(p), None, Some(p));
        }
        return (Some(p), None, None);
    }
    (None, None, None)
}

pub(super) fn work_progress_preview(conn: &Connection, op: &Value, item: &CuratorItem) -> Result<WorkProgressPreview> {
    let is_episode_work = matches!(item.kind.as_str(), "anime" | "book");
    let explicit_status = op["status"].as_str().map(str::trim);
    let requested_total = extract_op_progress_total(op);
    let total = requested_total
        .map(|total| if is_episode_work { total.min(MAX_EPISODE_TOTAL) } else { total })
        .unwrap_or(item.progress_total);
    let requested_primary = op["progress_primary"].as_i64();
    let resolved_mf = resolve_op_media_format(op, &item.kind).ok().flatten();
    let (routed_primary, routed_vol, routed_ch) =
        resolve_book_progress_fields_for_patch(&item.kind, op, Some(item), resolved_mf.as_deref());
    let explicit_completion = is_episode_work && explicit_status.is_some_and(is_completed_status);
    let auto_fill_progress = explicit_completion
        && requested_primary.is_none()
        && routed_vol.is_none()
        && routed_ch.is_none()
        && total > 0;
    let current_eff = resolve_effective_progress(item).0;
    let primary = if let Some(p) = routed_primary {
        clamp_recorded_progress(p, total)
    } else if let Some(v) = routed_vol {
        v.clamp(0, 10_000)
    } else if let Some(c) = routed_ch {
        c.clamp(0, 10_000)
    } else if auto_fill_progress {
        total
    } else {
        current_eff
    };
    let progress_advanced = routed_primary.is_some_and(|p| clamp_recorded_progress(p, total) > 0)
        || routed_vol.is_some_and(|v| v > 0)
        || routed_ch.is_some_and(|c| c > 0);
    let reached_end = routed_primary.is_some_and(|p| total > 0 && clamp_recorded_progress(p, total) >= total);
    let auto_status = if explicit_status.is_none() && progress_advanced {
        let current = if is_episode_work { item.status.trim() } else { item.status.trim_matches(' ') };
        automatic_progress_status(&item.kind, current, reached_end)
    } else {
        None
    };
    let mut effects = Vec::new();
    if let Some(status) = auto_status {
        effects.push(("状态", item.status.clone(), status));
    }
    if is_episode_work && (explicit_completion || auto_status.is_some()) {
        let (start, finish): (String, String) = conn.prepare_cached(
            "SELECT COALESCE(watchStartDate, ''), COALESCE(watchFinishDate, '') FROM animes WHERE id = ?1",
        )?.query_row([item.id], |row| Ok((row.get(0)?, row.get(1)?)))?;
        if auto_status.is_some() && start.is_empty() {
            effects.push(("开始日期", "未填写".into(), "执行时填写日期"));
        }
        if (explicit_completion || auto_status == Some("看完")) && finish.is_empty() {
            effects.push(("完结日期", "未填写".into(), "执行时填写日期"));
        }
    }
    Ok(WorkProgressPreview {
        primary,
        total,
        show_progress: requested_primary.is_some()
            || routed_vol.is_some()
            || routed_ch.is_some()
            || requested_total.is_some()
            || auto_fill_progress,
        effects,
    })
}

pub(super) fn extract_op_progress_total(op: &Value) -> Option<i64> {
    op.get("progress_total")
        .and_then(|v| v.as_i64())
        .or_else(|| op.get("total_episodes").and_then(|v| v.as_i64()))
        .map(|v| v.max(0))
}

pub(crate) fn work_columns(kind: &str) -> (&'static str, &'static str) {
    match kind {
        "game" => ("games", "status,playMinutes,rating,review,tags,originalTitle,releaseDate,coverUrl,developer,deletedAt"),
        "audio" => ("audio_works", "status,listenedSeconds,durationSeconds,rating,review,tags,originalTitle,releaseDate,coverUrl,circle,deletedAt"),
        _ => ("animes", "status,watchedEpisodes,totalEpisodes,rating,ratingGrade,memo,review,originalTitle,airDate,coverUrl,studio,mediaFormat,synopsis,watchStartDate,watchFinishDate,statusChangedAt,deletedAt,bookReadVolumes,bookReadChapters"),
    }
}

pub(crate) fn raw_work_fields(conn: &Connection, kind: &str, id: i64) -> Result<String> {
    let (table, columns) = work_columns(kind);
    Ok(conn.query_row(
        &format!("SELECT json_array({columns}) FROM {table} WHERE id = ?1"),
        [id],
        |row| row.get(0),
    )?)
}

fn snapshot_column_slice(kind: &str, snapshot_json: &str) -> (&'static str, Vec<&'static str>) {
    let (table, columns) = work_columns(kind);
    let all_cols: Vec<&'static str> = columns.split(',').collect();
    let count = serde_json::from_str::<Value>(snapshot_json)
        .ok()
        .and_then(|v| v.as_array().map(Vec::len))
        .filter(|&n| n > 0 && n <= all_cols.len())
        .unwrap_or(all_cols.len());
    (table, all_cols[..count].to_vec())
}

pub(crate) fn raw_work_fields_matching_snapshot(
    conn: &Connection,
    kind: &str,
    id: i64,
    snapshot_json: &str,
) -> Result<String> {
    let (table, cols) = snapshot_column_slice(kind, snapshot_json);
    let col_list = cols.join(",");
    Ok(conn.query_row(
        &format!("SELECT json_array({col_list}) FROM {table} WHERE id = ?1"),
        [id],
        |row| row.get(0),
    )?)
}

pub(crate) fn restore_work_fields_from_snapshot(
    conn: &Connection,
    kind: &str,
    id: i64,
    old_json: &str,
    updated_at_json: &str,
) -> Result<()> {
    let (table, cols) = snapshot_column_slice(kind, old_json);
    let updates = cols
        .iter()
        .enumerate()
        .map(|(i, col)| format!("{col} = json_extract(?1, '$[{i}]')"))
        .collect::<Vec<_>>()
        .join(", ");
    conn.execute(
        &format!("UPDATE {table} SET {updates}, updatedAt = json_extract(?3, '$') WHERE id = ?2"),
        params![old_json, id, updated_at_json],
    )?;
    Ok(())
}

pub(super) fn item_revision(item: &CuratorItem) -> Result<String> {
    Ok(hex::encode(Sha256::digest(serde_json::to_vec(item)?)))
}

/// 忽略 `last_modified_at`（updatedAt 时间戳）的内容哈希：
/// 用于多提案依次撤销场景（先撤 P2 会刷新 updatedAt，但内容已精准恢复到 P1 落库状态，不应误判为外部编辑）。
pub(super) fn item_content_revision(item: &CuratorItem) -> Result<String> {
    let mut normalized = item.clone();
    normalized.last_modified_at = 0;
    Ok(hex::encode(Sha256::digest(serde_json::to_vec(&normalized)?)))
}

pub(super) fn check_revision(item: Option<&CuratorItem>, expected: Option<&str>) -> Result<()> {
    if let (Some(item), Some(expected)) = (item, expected) {
        if item_revision(item)? == expected {
            return Ok(());
        }
    }
    Err(StudioError::InvalidInput("作品已变化或提案已过期，请重新生成后确认。".into()))
}

pub(super) fn check_content_revision(item: Option<&CuratorItem>, expected: Option<&str>) -> Result<()> {
    if let (Some(item), Some(expected)) = (item, expected) {
        if item_content_revision(item)? == expected {
            return Ok(());
        }
    }
    Err(StudioError::InvalidInput("作品已变化或提案已过期，请重新生成后确认。".into()))
}

pub(super) fn read_live_synopsis(conn: &Connection, kind: &str, wid: i64) -> String {
    if matches!(kind, "anime" | "book") {
        conn.query_row(
            "SELECT COALESCE(synopsis, '') FROM animes WHERE id = ?1",
            [wid],
            |r| r.get::<_, String>(0),
        )
        .unwrap_or_default()
    } else {
        String::new()
    }
}

pub(super) fn read_live_external_id(conn: &Connection, kind: &str, wid: i64) -> String {
    if matches!(kind, "anime" | "book") {
        conn.query_row(
            "SELECT COALESCE(externalId, '') FROM animes WHERE id = ?1",
            [wid],
            |r| r.get::<_, String>(0),
        )
        .unwrap_or_default()
    } else {
        String::new()
    }
}

/// 捕获一条 `update` 操作拟改动字段集合的真实 `before` 值快照，用于字段级乐观锁与 `no-op` 检测。
pub(super) fn capture_work_field_baselines(
    op: &Value,
    item: &CuratorItem,
    sync_conn: &Connection,
) -> serde_json::Map<String, Value> {
    let mut base = serde_json::Map::new();
    let Some(obj) = op.as_object() else {
        return base;
    };
    if obj.contains_key("status") {
        base.insert("status".into(), json!(item.status.trim()));
    }
    if obj.contains_key("progress_primary") {
        base.insert("progress_primary".into(), json!(resolve_effective_progress(item).0));
    }
    if obj.contains_key("book_volumes") {
        base.insert("book_volumes".into(), json!(item.book_volumes));
    }
    if obj.contains_key("book_chapters") {
        base.insert("book_chapters".into(), json!(item.book_chapters));
    }
    if obj.contains_key("progress_total") || obj.contains_key("total_episodes") {
        base.insert("progress_total".into(), json!(item.progress_total));
    }
    if obj.contains_key("personal_score") {
        base.insert(
            "personal_score".into(),
            json!(item.personal_score.map(score_to_raw).unwrap_or(0)),
        );
    }
    if obj.contains_key("memo") {
        base.insert(
            "memo".into(),
            json!(item.memo.as_deref().unwrap_or("").trim()),
        );
    }
    if obj.contains_key("review") {
        base.insert("review".into(), json!(item.review));
    }
    if obj.contains_key("tags") {
        let mut sorted = item.tags.clone();
        sorted.sort();
        base.insert("tags".into(), json!(sorted));
    }
    if obj.contains_key("original_title") {
        base.insert("original_title".into(), json!(item.original_title.trim()));
    }
    if obj.contains_key("release_date") {
        base.insert("release_date".into(), json!(item.release_date.trim()));
    }
    if obj.contains_key("cover_url") {
        base.insert("cover_url".into(), json!(item.cover_url.trim()));
    }
    if obj.contains_key("studio_or_circle") {
        base.insert("studio_or_circle".into(), json!(item.studio_or_circle.trim()));
    }
    if obj.contains_key("media_format")
        || obj.contains_key("mediaFormat")
        || obj.contains_key("workType")
        || obj.contains_key("work_type")
        || obj.contains_key("movieFormat")
        || obj.contains_key("movie_format")
    {
        base.insert(
            "media_format".into(),
            json!(item.media_format.as_deref().unwrap_or("").trim()),
        );
    }
    if obj.contains_key("synopsis") {
        base.insert(
            "synopsis".into(),
            json!(read_live_synopsis(sync_conn, &item.kind, item.id).trim()),
        );
    }
    if obj.contains_key("external_id") {
        base.insert(
            "external_id".into(),
            json!(read_live_external_id(sync_conn, &item.kind, item.id).trim()),
        );
    }
    base
}

pub(super) fn target_value_for_field(op: &Value, field: &str, kind: &str) -> Option<Value> {
    match field {
        "status" => op.get("status").and_then(Value::as_str).map(|s| json!(s.trim())),
        "progress_primary" => op.get("progress_primary").and_then(Value::as_i64).map(|v| json!(v)),
        "book_volumes" => op.get("book_volumes").and_then(Value::as_i64).map(|v| json!(v)),
        "book_chapters" => op.get("book_chapters").and_then(Value::as_i64).map(|v| json!(v)),
        "progress_total" => extract_op_progress_total(op).map(|v| json!(v)),
        "personal_score" => op
            .get("personal_score")
            .and_then(parse_personal_score_input)
            .map(|s| json!(score_to_raw(s))),
        "memo" => op.get("memo").and_then(Value::as_str).map(|s| json!(s.trim())),
        "review" => op.get("review").and_then(Value::as_str).map(|s| json!(s)),
        "tags" => op.get("tags").and_then(Value::as_array).map(|a| {
            let mut norm = normalize_tag_list(&tag_names(a));
            norm.sort();
            json!(norm)
        }),
        "original_title" => op.get("original_title").and_then(Value::as_str).map(|s| json!(s.trim())),
        "release_date" => op.get("release_date").and_then(Value::as_str).map(|s| json!(s.trim())),
        "cover_url" => op.get("cover_url").and_then(Value::as_str).map(|s| json!(s.trim())),
        "studio_or_circle" => op.get("studio_or_circle").and_then(Value::as_str).map(|s| json!(s.trim())),
        "media_format" => resolve_op_media_format(op, kind)
            .ok()
            .flatten()
            .map(|s| json!(s.trim())),
        "synopsis" => op.get("synopsis").and_then(Value::as_str).map(|s| json!(s.trim())),
        "external_id" => op.get("external_id").and_then(Value::as_str).map(|s| json!(s.trim())),
        _ => None,
    }
}

/// 检查单条 `update` 操作的所有目标字段当前真实值是否已全部等于目标 `after`（即 `no-op`）。
pub(super) fn is_work_update_already_satisfied(op: &Value, item: &CuratorItem, sync_conn: &Connection) -> bool {
    let live = capture_work_field_baselines(op, item, sync_conn);
    if live.is_empty() {
        return false;
    }
    live.iter().all(|(field, cur_val)| {
        target_value_for_field(op, field, &item.kind).is_some_and(|target| &target == cur_val)
    })
}

/// 字段级乐观锁校验：
/// - 优先比对 `_fieldBaselines` 中每个拟改字段的当前真实值：非重叠字段被其他提案修改时不误杀；
/// - 若目标字段已被其他操作修改且不等于目标值，明确指出冲突字段名、原基线与当前真实值；
/// - 兼容旧版无 `_fieldBaselines` 的历史提案（回退到整行 `check_revision`）。
pub(super) fn check_work_update_optimistic_lock(
    op: &Value,
    item_opt: Option<&CuratorItem>,
    sync_conn: &Connection,
) -> Result<()> {
    let Some(item) = item_opt else {
        return Err(StudioError::InvalidInput("作品已不存在，无法执行提案。".into()));
    };
    // 由筛选清单快照（result_id）派生的批量提案维持整行 revision 校验，防止筛选条件依赖的字段变化后误写
    if op.get("_fromResultSnapshot").and_then(Value::as_bool) == Some(true) {
        return check_revision(Some(item), op["_expectedRevision"].as_str());
    }
    if let Some(baselines) = op.get("_fieldBaselines").and_then(Value::as_object) {
        if !baselines.is_empty() {
            if let Some(expected_title) = baselines.get("_identityTitle").and_then(Value::as_str) {
                if item.title.trim() != expected_title.trim() {
                    return Err(StudioError::InvalidInput(format!(
                        "目标作品身份已变化（原《{expected_title}》，现《{}》），请重新生成提案。",
                        item.title
                    )));
                }
            }
            let live = capture_work_field_baselines(op, item, sync_conn);
            for (field, expected_val) in baselines {
                if field == "_identityTitle" {
                    continue;
                }
                let current_val = live.get(field).unwrap_or(&Value::Null);
                if current_val != expected_val {
                    // 若目标字段当前已经等于拟写入值（幂等达成），留给上层 no-op 判定而不误报冲突
                    if target_value_for_field(op, field, &item.kind)
                        .is_some_and(|target| &target == current_val)
                    {
                        continue;
                    }
                    return Err(StudioError::InvalidInput(format!(
                        "目标字段 `{field}` 已被其他操作修改（提案基线：{expected_val}，当前真实值：{current_val}），请重新生成提案。"
                    )));
                }
            }
            return Ok(());
        }
    }
    check_revision(Some(item), op["_expectedRevision"].as_str())
}

pub(super) fn op_touched_fields_for_overlap(op: &Value) -> Vec<String> {
    let mut out = Vec::new();
    let Some(obj) = op.as_object() else {
        return out;
    };
    for key in [
        "status",
        "progress_primary",
        "progress_total",
        "total_episodes",
        "book_volumes",
        "book_chapters",
        "personal_score",
        "memo",
        "review",
        "tags",
        "original_title",
        "clear_original_title",
        "release_date",
        "cover_url",
        "studio_or_circle",
        "media_format",
        "mediaFormat",
        "workType",
        "work_type",
        "movieFormat",
        "movie_format",
        "synopsis",
        "external_id",
    ] {
        if obj.contains_key(key) {
            let canonical = match key {
                "total_episodes" => "progress_total",
                "mediaFormat" | "workType" | "work_type" | "movieFormat" | "movie_format" => "media_format",
                other => other,
            };
            if !out.iter().any(|x| x == canonical) {
                out.push(canonical.to_string());
            }
        }
    }
    out
}

/// 扫描同会话其他 `pending` 提案，检测是否写同一作品同一字段并生成可读重叠提醒。
pub(super) fn detect_session_proposal_overlaps(
    local_conn: &Connection,
    session_id: &str,
    new_ops: &[Value],
) -> Vec<String> {
    let mut warnings = Vec::<String>::new();
    let Ok(existing) = crate::agent::storage::load_session_proposals(local_conn, session_id) else {
        return warnings;
    };
    let mut new_keys = Vec::<(String, i64, String, String)>::new();
    for op in new_ops {
        if op.get("action").and_then(Value::as_str) != Some("update") {
            continue;
        }
        let kind = op.get("kind").and_then(Value::as_str).unwrap_or("anime").to_string();
        let wid = op.get("work_id").and_then(Value::as_i64).unwrap_or(0);
        if wid <= 0 {
            continue;
        }
        let title = op
            .get("resolvedTitle")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();
        for f in op_touched_fields_for_overlap(op) {
            new_keys.push((kind.clone(), wid, f, title.clone()));
        }
    }
    if new_keys.is_empty() {
        return warnings;
    }
    for prev in existing.into_iter().filter(|p| p.status.is_pending() && p.kind == "work_mutations") {
        let Some(prev_ops) = prev.ops.as_array() else {
            continue;
        };
        let mut overlapped_desc = Vec::<String>::new();
        for pop in prev_ops {
            let pkind = pop.get("kind").and_then(Value::as_str).unwrap_or("anime");
            let pwid = pop.get("work_id").and_then(Value::as_i64).unwrap_or(0);
            if pwid <= 0 {
                continue;
            }
            let pfields = op_touched_fields_for_overlap(pop);
            for (nk, nwid, nf, ntitle) in &new_keys {
                if nk == pkind && *nwid == pwid && pfields.iter().any(|pf| pf == nf) {
                    let label = if ntitle.is_empty() {
                        format!("#{nwid}.{nf}")
                    } else {
                        format!("《{ntitle}》#{nwid} 的 {nf}")
                    };
                    if !overlapped_desc.contains(&label) {
                        overlapped_desc.push(label);
                    }
                }
            }
        }
        if !overlapped_desc.is_empty() {
            let short_id: String = prev.id.chars().take(8).collect();
            warnings.push(format!(
                "与待确认提案「{}」({short_id}) 存在同字段重叠：{}。建议合并或取消旧提案。",
                prev.title,
                overlapped_desc.into_iter().take(4).collect::<Vec<_>>().join("、")
            ));
        }
    }
    warnings
}

pub fn proposal_has_non_revertible_or_destructive_ops(proposal: &AgentProposal) -> bool {
    let Some(ops) = proposal.ops.as_array() else {
        return false;
    };
    for op in ops {
        let act = op
            .get("action")
            .or_else(|| op.get("op"))
            .and_then(Value::as_str)
            .unwrap_or("");
        if matches!(
            act,
            "soft_delete"
                | "merge"
                | "merge_works"
                | "merge_duplicates"
                | "merge_tag"
                | "delete_tag"
                | "delete_series"
                | "merge_series"
                | "update_member_role"
                | "remove_member"
                | "delete_character"
                | "delete_relation"
                | "unlink_work"
                | "delete"
        ) {
            return true;
        }
    }
    false
}
