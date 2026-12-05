use crate::repository::{resolve_effective_progress, resolve_effective_progress_parts, CuratorItem};

pub(super) fn is_blank_or_null_field(raw: &str) -> bool {
    let t = raw.trim();
    t.is_empty() || t.eq_ignore_ascii_case("null") || t == "-" || t == "未知"
}

pub fn infer_progress_unit_from_parts(
    kind: &str,
    media_format: Option<&str>,
    tags: &[String],
    book_volumes: Option<i64>,
    book_chapters: Option<i64>,
) -> &'static str {
    resolve_effective_progress_parts(kind, media_format, tags, 0, book_volumes, book_chapters).1
}

pub fn infer_progress_unit(it: &CuratorItem) -> &'static str {
    resolve_effective_progress(it).1
}

fn explicit_anime_format_type(mf: &str) -> Option<&'static str> {
    let low = mf.trim().to_ascii_lowercase();
    if low.is_empty() {
        return None;
    }
    if low.contains("剧场版")
        || low.contains("劇場版")
        || low.contains("电影")
        || low.contains("映画")
        || low == "movie"
        || low.contains(" movie")
    {
        return Some("剧场版");
    }
    if low.contains("oad") {
        return Some("OAD");
    }
    if low.contains("ova") {
        return Some("OVA");
    }
    if low == "web" || low.contains("web动画") || low.contains("网络动画") || low == "ona" {
        return Some("WEB");
    }
    if low.contains("总集篇") || low.contains("総集編") || low.contains("recap") {
        return Some("总集篇");
    }
    if low.contains("特别篇") || low.contains("特別編") || low.contains("短片") || low == "sp" {
        return Some("特别篇/短片");
    }
    if low == "tv" || low.contains("tv动画") || low == "番剧" {
        return Some("TV");
    }
    None
}

pub fn is_movie_work(it: &CuratorItem) -> bool {
    if it.kind != "anime" {
        return false;
    }
    if let Some(explicit) = it.media_format.as_deref().and_then(explicit_anime_format_type) {
        return explicit == "剧场版";
    }
    let check = |s: &str| {
        let low = s.trim().to_ascii_lowercase();
        low.contains("剧场版")
            || low.contains("劇場版")
            || low.contains("电影")
            || low.contains("映画")
            || low == "movie"
            || low.contains(" movie")
    };
    it.tags.iter().any(|t| check(t)) || check(&it.title) || check(&it.original_title)
}

/// 明确区分 `workType` 是来自库内显式存储的 `mediaFormat`，还是读取时根据标题/标签动态推断。
pub fn work_type_source(it: &CuratorItem) -> &'static str {
    match it.kind.as_str() {
        "game" | "audio" => "explicit",
        "book" => {
            if it.media_format.as_deref().is_some_and(|s| !s.trim().is_empty()) {
                "explicit"
            } else {
                "inferred"
            }
        }
        _ => {
            if it
                .media_format
                .as_deref()
                .and_then(explicit_anime_format_type)
                .is_some()
            {
                "explicit"
            } else {
                "inferred"
            }
        }
    }
}

pub fn infer_work_type(it: &CuratorItem) -> &'static str {
    match it.kind.as_str() {
        "game" => "游戏",
        "audio" => "音声",
        "book" => {
            let mf = it
                .media_format
                .as_deref()
                .unwrap_or("")
                .to_ascii_lowercase();
            if mf.contains("漫画")
                || mf.contains("manga")
                || it.tags.iter().any(|t| t.trim() == "漫画")
            {
                "漫画"
            } else if mf.contains("小说")
                || mf.contains("novel")
                || it.tags.iter().any(|t| t.trim().contains("小说"))
            {
                "轻小说"
            } else if it.book_chapters.is_some() && it.book_volumes.is_none() {
                "漫画"
            } else {
                "书籍"
            }
        }
        _ => {
            if let Some(explicit) = it.media_format.as_deref().and_then(explicit_anime_format_type) {
                return explicit;
            }
            if is_movie_work(it) {
                return "剧场版";
            }
            let hay = format!(
                "{} {} {} {}",
                it.media_format.as_deref().unwrap_or(""),
                it.title,
                it.original_title,
                it.tags.join(" ")
            )
            .to_ascii_lowercase();
            if hay.contains("总集篇") || hay.contains("総集編") || hay.contains("recap") {
                "总集篇"
            } else if hay.contains("oad") {
                "OAD"
            } else if hay.contains("ova") {
                "OVA"
            } else if hay.contains("web") || hay.contains("网络动画") {
                "WEB"
            } else if hay.contains("特别篇")
                || hay.contains("特別編")
                || hay.contains("lite")
                || hay.contains("短片")
            {
                "特别篇/短片"
            } else {
                "TV"
            }
        }
    }
}

pub(super) fn format_progress_for_ai_with_unit(kind: &str, primary: i64, total: i64, unit: &str) -> String {
    if kind == "game" {
        format!("{primary} 分钟")
    } else if kind == "audio" {
        if total > 0 { format!("{primary}/{total} 秒") } else { format!("{primary} 秒（总时长未知）") }
    } else if total > 0 {
        format!("{primary}/{total}")
    } else if kind == "book" {
        if unit == "话" {
            format!("{primary}/未知（连载中或总话数未知）")
        } else {
            format!("{primary}/未知（连载中或总卷数未知）")
        }
    } else {
        format!("{primary}/未知（总集数未知）")
    }
}

pub(super) fn format_progress_for_ai(kind: &str, primary: i64, total: i64) -> String {
    format_progress_for_ai_with_unit(kind, primary, total, if kind == "book" { "卷" } else { "集" })
}

pub(super) fn clean_opt_str(raw: Option<String>) -> Option<String> {
    raw.map(|s| s.trim().to_string())
        .filter(|s| !is_blank_or_null_field(s))
}
