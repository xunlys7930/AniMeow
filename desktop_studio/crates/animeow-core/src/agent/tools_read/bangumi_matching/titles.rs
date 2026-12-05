use std::collections::{HashMap, HashSet};

fn to_halfwidth_char(ch: char) -> char {
    match ch {
        '\u{FF01}'..='\u{FF5E}' => char::from_u32(ch as u32 - 0xFEE0).unwrap_or(ch),
        '\u{3000}' => ' ',
        '’' | '′' => '\'',
        _ => ch,
    }
}

pub(crate) fn normalized_title(title: &str) -> String {
    title
        .chars()
        .map(to_halfwidth_char)
        .filter(|ch| ch.is_alphanumeric())
        .flat_map(char::to_lowercase)
        .collect()
}

fn has_ova_marker(text: &str) -> bool {
    text.split(|ch: char| !ch.is_ascii_alphanumeric())
        .any(|token| matches!(token.trim_matches(|ch: char| ch.is_ascii_digit()), "ova" | "oad"))
}

pub(super) fn strip_bracket_annotations(title: &str) -> String {
    let mut out = String::with_capacity(title.len());
    let mut depth = 0usize;
    let mut bracket_buf = String::new();
    let flush_bracket = |buf: &str, out: &mut String| {
        let low: String = buf.chars().map(|ch| to_halfwidth_char(ch).to_ascii_lowercase()).collect();
        let keep_variant = low.contains("剧场版")
            || low.contains("劇場版")
            || low.contains("映画")
            || has_ova_marker(&low)
            || low.contains("lite")
            || low.contains("总集篇")
            || low.contains("総集編")
            || low.contains("特别篇")
            || low.contains("特別編")
            || low.contains("番外")
            || low.contains("外传")
            || low.contains("外伝")
            || low.contains("ver.")
            || low.contains("β");
        if keep_variant {
            out.push(' ');
            out.push_str(buf);
            out.push(' ');
        }
    };
    for ch in title.chars() {
        let hw = to_halfwidth_char(ch);
        if matches!(hw, '(' | '[' | '{') || matches!(ch, '（' | '【' | '「' | '『') {
            if depth == 0 {
                bracket_buf.clear();
            } else {
                bracket_buf.push(ch);
            }
            depth += 1;
        } else if matches!(hw, ')' | ']' | '}') || matches!(ch, '）' | '】' | '」' | '』') {
            if depth > 0 {
                depth -= 1;
                if depth == 0 {
                    flush_bracket(&bracket_buf, &mut out);
                    bracket_buf.clear();
                } else {
                    bracket_buf.push(ch);
                }
            }
        } else if depth > 0 {
            bracket_buf.push(ch);
        } else {
            out.push(ch);
        }
    }
    if depth > 0 && !bracket_buf.is_empty() {
        out.push_str(&bracket_buf);
    }
    let trimmed = out.trim();
    if trimmed.is_empty() {
        title.to_string()
    } else {
        trimmed.to_string()
    }
}

pub(super) fn is_clean_subtitle_prefix(short_raw: &str, long_raw: &str) -> bool {
    let short_norm = normalized_title(short_raw);
    let long_norm = normalized_title(long_raw);
    let short_len = short_norm.chars().count();
    let long_len = long_norm.chars().count();
    if short_len < 3 || long_len <= short_len || !long_norm.starts_with(&short_norm) {
        return false;
    }
    // 检查原长标题在消费完 short_norm 的所有字母数字字符后，紧跟的是否是空白或副标题分隔符
    let mut matched = 0usize;
    let short_chars: Vec<char> = short_norm.chars().collect();
    let mut chars_iter = long_raw.chars().peekable();
    while let Some(ch) = chars_iter.next() {
        let hw = to_halfwidth_char(ch);
        if hw.is_alphanumeric() {
            for lc in hw.to_lowercase() {
                if matched < short_chars.len() && lc == short_chars[matched] {
                    matched += 1;
                }
            }
            if matched == short_chars.len() {
                break;
            }
        }
    }
    if matched != short_chars.len() {
        return false;
    }
    match chars_iter.peek() {
        Some(&next_ch) => {
            let hw = to_halfwidth_char(next_ch);
            hw.is_whitespace()
                || matches!(
                    next_ch,
                    '～' | '~' | '—' | '―' | '－' | '-' | ':' | '：' | '·' | '・' | '！' | '!' | '?' | '？' | '/' | '／' | '、' | '。'
                )
        }
        None => false,
    }
}

fn extract_ascii_anchor_tokens(text: &str) -> HashSet<String> {
    let mut out = HashSet::new();
    let mut cur = String::new();
    for ch in text.chars() {
        let hw = to_halfwidth_char(ch);
        if hw.is_ascii_alphanumeric() {
            cur.push(hw.to_ascii_lowercase());
        } else {
            if cur.len() >= 4 && !cur.chars().all(|c| c.is_ascii_digit()) {
                out.insert(std::mem::take(&mut cur));
            } else {
                cur.clear();
            }
        }
    }
    if cur.len() >= 4 && !cur.chars().all(|c| c.is_ascii_digit()) {
        out.insert(cur);
    }
    out
}

pub(super) fn has_shared_ascii_anchor(a: &str, b: &str) -> bool {
    let ta = extract_ascii_anchor_tokens(a);
    if ta.is_empty() {
        return false;
    }
    let tb = extract_ascii_anchor_tokens(b);
    ta.intersection(&tb).any(|tok| {
        !matches!(
            tok.as_str(),
            "season" | "part" | "movie" | "film" | "special" | "final" | "episode" | "anime" | "book" | "manga" | "novel" | "edition" | "version" | "lite" | "mini"
        )
    })
}

pub(super) fn count_trailing_primes(title: &str) -> usize {
    let trimmed = title.trim_end();
    let mut count = 0usize;
    for ch in trimmed.chars().rev() {
        let hw = to_halfwidth_char(ch);
        if hw == '\'' {
            count += 1;
        } else if ch == '″' || hw == '"' {
            count += 2;
        } else {
            break;
        }
    }
    count
}

pub(in crate::agent::tools_read) fn title_similarity(a: &str, b: &str) -> f64 {
    let na: Vec<char> = normalized_title(a).chars().collect();
    let nb: Vec<char> = normalized_title(b).chars().collect();
    if na.is_empty() || nb.is_empty() {
        return 0.0;
    }
    if na == nb {
        return 1.0;
    }
    // 字符多重集重合度（兼容单字译名差异，如「重启」vs「重来」）
    let mut ca: HashMap<char, usize> = HashMap::new();
    let mut cb: HashMap<char, usize> = HashMap::new();
    for &c in &na {
        *ca.entry(c).or_insert(0) += 1;
    }
    for &c in &nb {
        *cb.entry(c).or_insert(0) += 1;
    }
    let char_inter: usize = ca
        .iter()
        .map(|(k, &v)| v.min(cb.get(k).copied().unwrap_or(0)))
        .sum();
    let char_dice = (2.0 * char_inter as f64) / ((na.len() + nb.len()) as f64);

    if na.len() < 2 || nb.len() < 2 {
        return char_dice;
    }
    let mut ba: HashMap<(char, char), usize> = HashMap::new();
    let mut bb: HashMap<(char, char), usize> = HashMap::new();
    for w in na.windows(2) {
        *ba.entry((w[0], w[1])).or_insert(0) += 1;
    }
    for w in nb.windows(2) {
        *bb.entry((w[0], w[1])).or_insert(0) += 1;
    }
    let bi_inter: usize = ba
        .iter()
        .map(|(k, &v)| v.min(bb.get(k).copied().unwrap_or(0)))
        .sum();
    let bi_dice = (2.0 * bi_inter as f64) / ((na.len() - 1 + nb.len() - 1) as f64);
    0.55 * bi_dice + 0.45 * char_dice
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub(super) struct VariantFlags {
    movie: bool,
    ova: bool,
    lite: bool,
    recap: bool,
    special: bool,
    alt_version: bool,
}

impl VariantFlags {
    pub(super) fn from_texts(texts: &[&str]) -> Self {
        let mut hay = String::new();
        for t in texts {
            for ch in t.chars() {
                hay.push(to_halfwidth_char(ch));
            }
            hay.push(' ');
        }
        let low = hay.to_ascii_lowercase();
        let has_word = |w: &str| {
            low.split(|c: char| !c.is_alphanumeric() && c != '.')
                .any(|tok| tok == w)
        };
        Self {
            movie: low.contains("剧场版")
                || low.contains("劇場版")
                || low.contains("映画")
                || low.contains("电影")
                || has_word("movie")
                || has_word("film"),
            ova: has_ova_marker(&low),
            lite: has_word("lite")
                || has_word("mini")
                || low.contains("迷你")
                || low.contains("短片")
                || low.contains("ぷち")
                || has_word("chibi"),
            recap: low.contains("总集篇")
                || low.contains("総集編")
                || has_word("recap")
                || has_word("digest"),
            special: low.contains("特别篇")
                || low.contains("特別編")
                || low.contains("番外")
                || low.contains("外传")
                || low.contains("外伝")
                || has_word("special")
                || has_word("sp"),
            alt_version: low.contains("ver.β")
                || low.contains("ver.b")
                || low.contains("ver β")
                || low.contains("β")
                || has_word("beta")
                || has_word("remix")
                || low.contains("re:edit"),
        }
    }

    pub(super) fn is_non_tv_format(&self) -> bool {
        self.movie || self.ova || self.lite || self.recap || self.special
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub(super) struct SeasonSignature {
    season: Option<u8>,
    part: Option<u8>,
    primes: usize,
    is_final: bool,
    has_flat: bool,
    has_herz: bool,
    has_2wei: bool,
}

impl SeasonSignature {
    pub(super) fn from_texts(title: &str, orig: &str) -> Self {
        let mut raw = String::new();
        for t in [title, orig] {
            for ch in t.chars() {
                raw.push(to_halfwidth_char(ch));
            }
            raw.push(' ');
        }
        let low = raw.to_ascii_lowercase();
        let season = if low.contains("第4季") || low.contains("第四季") || low.contains("season 4") || low.contains("4th") || low.contains("ⅳ") {
            Some(4)
        } else if low.contains("第3季") || low.contains("第三季") || low.contains("season 3") || low.contains("3rd") || low.contains("ⅲ") {
            Some(3)
        } else if low.contains("第2季") || low.contains("第二季") || low.contains("season 2") || low.contains("2nd") || low.contains("ⅱ") {
            Some(2)
        } else if low.contains("第1季") || low.contains("第一季") || low.contains("season 1") || low.contains("1st") {
            Some(1)
        } else {
            None
        };
        let part = if low.contains("第2部分") || low.contains("第二部分") || low.contains("part 2") || low.contains("part2") || low.contains("后半") || low.contains("後半") || low.contains("下半") || low.contains("cour 2") {
            Some(2)
        } else if low.contains("第3部分") || low.contains("part 3") {
            Some(3)
        } else {
            None
        };
        let is_final = low.contains("终章")
            || low.contains("終章")
            || low.contains("完结篇")
            || low.contains("完結編")
            || low.contains("final season")
            || title.trim_end().ends_with('完')
            || orig.trim_end().ends_with('完');
        let primes = count_trailing_primes(title).max(count_trailing_primes(orig));
        Self {
            season,
            part,
            primes,
            is_final,
            has_flat: title.contains('♭') || orig.contains('♭'),
            has_herz: low.contains("herz"),
            has_2wei: low.contains("2wei"),
        }
    }

    /// 返回 `(hard_conflict, soft_omission_conflict)`:
    /// - `hard_conflict`: 两侧均显式标注了不同季数、分部、尾撇号、终章或 ♭/Herz/2wei 修饰词；
    /// - `soft_omission_conflict`: 仅一侧写了第 N 季（N>=2），另一侧未写季数（常见于官方用副标题命名续作，如「辉夜大小姐 第三季」vs「辉夜大小姐 -究极浪漫-」）。
    pub(super) fn conflict_kind(&self, other: &Self) -> (bool, bool) {
        if self.part != other.part
            || self.primes != other.primes
            || self.is_final != other.is_final
            || self.has_flat != other.has_flat
            || self.has_herz != other.has_herz
            || self.has_2wei != other.has_2wei
        {
            return (true, false);
        }
        let s1 = self.season.filter(|&s| s > 1);
        let s2 = other.season.filter(|&s| s > 1);
        match (s1, s2) {
            (Some(a), Some(b)) if a != b => (true, false),
            (Some(_), None) | (None, Some(_)) => (false, true),
            _ => (false, false),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::strip_bracket_annotations;

    #[test]
    fn keeps_ova_annotations_without_treating_ordinary_words_as_markers() {
        assert_eq!(strip_bracket_annotations("测试作品 (Road)"), "测试作品");
        assert_eq!(strip_bracket_annotations("测试作品 (Nova)"), "测试作品");
        assert!(strip_bracket_annotations("测试作品（ＯＶＡ２）").contains("ＯＶＡ２"));
    }
}
