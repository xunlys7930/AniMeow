#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub(super) struct SeasonFingerprint {
    /// 0 表示无感叹号或单个尾感叹号（允许「孤独摇滚」与「孤独摇滚！」互认）；
    /// 2/3... 表示连续 2 个以上感叹号（隔离「xxx！」与「xxx！！」这类续季命名）；
    /// 10+ 表示含撇号+感叹号组合（如「WORKING'!!」）。
    pub(super) bang_tier: u8,
    pub(super) question_count: u8,
    pub(super) season_marker: Option<String>,
    pub(super) derivative_kind: Option<&'static str>,
}

fn to_halfwidth_lower(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.chars() {
        let mapped = match ch {
            '\u{3000}' => ' ',
            '\u{FF01}'..='\u{FF5E}' => char::from_u32((ch as u32) - 0xFEE0).unwrap_or(ch),
            '’' | '‘' => '\'',
            '・' | '•' | '·' => '·',
            '—' | '–' => '-',
            '〜' => '~',
            '×' => '×',
            _ => ch,
        };
        for lc in mapped.to_lowercase() {
            out.push(lc);
        }
    }
    out
}

pub(super) fn normalize_exact_title(raw: &str) -> String {
    to_halfwidth_lower(raw)
        .chars()
        .filter(|c| !c.is_whitespace())
        .collect()
}

pub(super) fn normalize_loose_title(raw: &str) -> String {
    to_halfwidth_lower(raw)
        .chars()
        .filter(|c| {
            !c.is_whitespace()
                && !matches!(
                    c,
                    '!' | '?' | '.' | ',' | ':' | ';' | '-' | '_' | '~' | '·' | '\'' | '"'
                        | '`' | '(' | ')' | '[' | ']' | '{' | '}' | '<' | '>' | '/' | '\\'
                        | '。' | '，' | '、' | '；' | '：' | '（' | '）' | '【' | '】'
                        | '「' | '」' | '『' | '』' | '《' | '》' | '…' | '☆' | '★' | '♪'
                )
        })
        .collect()
}

fn parse_cn_or_arabic_num(s: &str) -> Option<u32> {
    if let Ok(n) = s.parse::<u32>() {
        return (1..=99).contains(&n).then_some(n);
    }
    match s {
        "一" => Some(1),
        "二" | "两" | "貳" => Some(2),
        "三" => Some(3),
        "四" => Some(4),
        "五" => Some(5),
        "六" => Some(6),
        "七" => Some(7),
        "八" => Some(8),
        "九" => Some(9),
        "十" => Some(10),
        _ => None,
    }
}

fn has_ascii_word(haystack: &str, word: &str) -> bool {
    for (idx, _) in haystack.match_indices(word) {
        let before_ok = haystack[..idx]
            .chars()
            .next_back()
            .is_none_or(|c| !c.is_ascii_alphanumeric());
        let after_ok = haystack[idx + word.len()..]
            .chars()
            .next()
            .is_none_or(|c| !c.is_ascii_alphanumeric());
        if before_ok && after_ok {
            return true;
        }
    }
    false
}

pub(super) fn extract_season_fingerprint(raw: &str) -> SeasonFingerprint {
    let norm = to_halfwidth_lower(raw);
    let trimmed = norm.trim();

    // 1. 尾感叹号层级：0/1 个合并为 tier 0，2+ 个或带撇号（WORKING'!!）严格隔离
    let chars: Vec<char> = trimmed.chars().collect();
    let mut end = chars.len();
    let mut bang_count = 0usize;
    while end > 0 && chars[end - 1] == '!' {
        bang_count += 1;
        end -= 1;
    }
    let has_apostrophe_before_bang = bang_count > 0 && end > 0 && chars[end - 1] == '\'';
    let bang_tier = if has_apostrophe_before_bang {
        10u8 + (bang_count.min(9) as u8)
    } else if bang_count >= 2 {
        bang_count.min(9) as u8
    } else {
        0
    };

    // 2. 衍生形态标识（剧场版 / OVA / SP 等）
    let mut derivative_kind = if trimmed.contains("剧场版")
        || trimmed.contains("劇場版")
        || trimmed.contains("电影版")
        || has_ascii_word(trimmed, "movie")
    {
        Some("movie")
    } else if has_ascii_word(trimmed, "ova") || has_ascii_word(trimmed, "oad") {
        Some("ova")
    } else if has_ascii_word(trimmed, "ona") {
        Some("ona")
    } else if trimmed.contains("特别篇")
        || trimmed.contains("总集篇")
        || trimmed.contains("番外")
        || trimmed.contains("外传")
        || trimmed.contains("小剧场")
        || has_ascii_word(trimmed, "sp")
    {
        Some("sp")
    } else {
        None
    };

    // 3. 季数 / 续篇标识
    let mut season_marker: Option<String> = None;

    // 3a. 中文「第X季/期/部/幕/章」
    if let Some(pos) = trimmed.find('第') {
        let rest = &trimmed[pos + '第'.len_utf8()..];
        let mut num_buf = String::new();
        for ch in rest.chars() {
            if matches!(ch, '季' | '期' | '部' | '幕' | '章') {
                if let Some(n) = parse_cn_or_arabic_num(&num_buf) {
                    season_marker = Some(format!("s{n}"));
                }
                break;
            }
            if ch.is_ascii_digit()
                || matches!(ch, '一' | '二' | '三' | '四' | '五' | '六' | '七' | '八' | '九' | '十' | '两')
            {
                num_buf.push(ch);
            } else {
                break;
            }
        }
    }

    // 3b. 英文 season X / part X / cour X / s2 / 2nd / 3rd
    if season_marker.is_none() {
        for (prefix, tag) in [("season", "s"), ("part", "p"), ("cour", "c")] {
            if let Some(idx) = trimmed.find(prefix) {
                let after = trimmed[idx + prefix.len()..].trim_start_matches([' ', '-', ':']);
                let digits: String = after.chars().take_while(|c| c.is_ascii_digit()).collect();
                if let Some(n) = parse_cn_or_arabic_num(&digits) {
                    season_marker = Some(format!("{tag}{n}"));
                    break;
                }
            }
        }
    }
    if season_marker.is_none() {
        for tok in trimmed.split(|c: char| !c.is_ascii_alphanumeric()) {
            if tok.len() >= 2 && tok.starts_with('s') && tok[1..].chars().all(|c| c.is_ascii_digit()) {
                if let Some(n) = parse_cn_or_arabic_num(&tok[1..]) {
                    season_marker = Some(format!("s{n}"));
                    break;
                }
            }
            for suf in ["nd", "rd", "th"] {
                if let Some(num_part) = tok.strip_suffix(suf) {
                    if let Some(n) = parse_cn_or_arabic_num(num_part).filter(|&v| v >= 2) {
                        season_marker = Some(format!("s{n}"));
                        break;
                    }
                }
            }
            if season_marker.is_some() {
                break;
            }
        }
    }

    // 3c. 罗马数字 / 乘号 / 尾部独立数字 / 完结篇等
    if season_marker.is_none() {
        if trimmed.ends_with(" iv") || trimmed.ends_with('ⅳ') {
            season_marker = Some("s4".into());
        } else if trimmed.ends_with(" iii") || trimmed.ends_with('ⅲ') {
            season_marker = Some("s3".into());
        } else if trimmed.ends_with(" ii") || trimmed.ends_with('ⅱ') {
            season_marker = Some("s2".into());
        } else if let Some(idx) = trimmed.find('×') {
            let digits: String = trimmed[idx + '×'.len_utf8()..]
                .chars()
                .take_while(|c| c.is_ascii_digit())
                .collect();
            if !digits.is_empty() {
                season_marker = Some(format!("x{digits}"));
            }
        } else if trimmed.contains("最终季")
            || trimmed.contains("最终章")
            || trimmed.contains("完结篇")
            || trimmed.contains("final season")
        {
            season_marker = Some("final".into());
        } else if trimmed.contains("前篇") {
            season_marker = Some("part_first".into());
        } else if trimmed.contains("后篇") {
            season_marker = Some("part_second".into());
        } else if trimmed.contains("续篇") || trimmed.starts_with("续 ") || trimmed.starts_with("续·") {
            season_marker = Some("sequel".into());
        } else {
            // 末尾空格后接单个小数字（如 "某动画 2"、"某动画 3"），排除 4 位年份
            let without_bangs = trimmed.trim_end_matches(['!', '?', ' ']);
            if let Some(last_tok) = without_bangs.split_whitespace().last() {
                if without_bangs.contains(' ') && last_tok.len() == 1 {
                    if let Some(n) = parse_cn_or_arabic_num(last_tok).filter(|&v| v >= 2) {
                        season_marker = Some(format!("n{n}"));
                    }
                }
            }
        }
    }

    if season_marker.is_none() {
        let low = trimmed.to_ascii_lowercase();
        if low.contains("后半部分") || low.contains("后半") || low.contains("part 2") || low.contains("part2") || low.contains("cour 2") {
            season_marker = Some("part2".into());
        } else if low.contains("前半部分") || low.contains("前半") || low.contains("part 1") || low.contains("part1") {
            season_marker = Some("part1".into());
        } else if low.contains("终章") || low.contains("最终章") || low.contains("final") || trimmed.ends_with('完') || low.ends_with(" 完") {
            season_marker = Some("final".into());
        } else if trimmed.ends_with('续') || low.ends_with(" 续") || low.contains("after story") {
            season_marker = Some("sequel".into());
        } else if low.contains("2wei herz") || low.contains("herz") {
            season_marker = Some("2wei_herz".into());
        } else if low.contains("2wei") {
            season_marker = Some("2wei".into());
        } else if low.contains("3rei") {
            season_marker = Some("3rei".into());
        }
    }
    if derivative_kind.is_none() {
        let low = trimmed.to_ascii_lowercase();
        if low.contains("另一个世界") || low.contains("外传") || low.contains("番外") || low.contains("杏篇") || low.contains("智代篇") {
            derivative_kind = Some("spinoff");
        }
    }

    let question_count = trimmed.chars().filter(|&c| c == '?').count().min(9) as u8;

    SeasonFingerprint {
        bang_tier,
        question_count,
        season_marker,
        derivative_kind,
    }
}
