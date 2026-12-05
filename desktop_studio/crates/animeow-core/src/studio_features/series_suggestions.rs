use super::title_matching::{extract_season_fingerprint, normalize_loose_title, SeasonFingerprint};
use crate::Result;
use rusqlite::Connection;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{HashMap, HashSet};

// ============================================================================
// 同系列自动归类建议（跨载体识别续作、剧场版、原作轻小说/漫画、已有系列延伸）
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SeriesSuggestionMember {
    pub id: i64,
    pub kind: String,
    pub title: String,
    pub status: String,
    pub current_series_name: Option<String>,
    pub suggested_role: String,
    pub already_grouped: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SeriesSuggestionGroup {
    pub group_key: String,
    pub series_name: String,
    pub existing_series: bool,
    pub reason: String,
    pub unassigned_count: usize,
    pub members: Vec<SeriesSuggestionMember>,
}

const GENERIC_SERIES_STOPWORDS: &[&str] = &[
    "关于", "关于我", "我的", "我们的", "你的", "她的", "这个", "那个", "这样",
    "魔法", "魔法少女", "异世界", "青春", "恋爱", "少女", "少年", "世界",
    "物语", "物语系列", "剧场版", "电影版", "新世纪", "续", "真", "新",
    "the", "my", "our", "new", "re", "super", "hyper", "ultra",
];

fn is_generic_series_root(key: &str) -> bool {
    let trimmed = key.trim();
    if trimmed.is_empty() {
        return true;
    }
    let lower = trimmed.to_lowercase();
    if GENERIC_SERIES_STOPWORDS.contains(&lower.as_str()) {
        return true;
    }
    let cjk_count = trimmed
        .chars()
        .filter(|&c| ('\u{4e00}'..='\u{9fff}').contains(&c) || ('\u{3040}'..='\u{30ff}').contains(&c))
        .count();
    let alnum_count = trimmed.chars().filter(|c| c.is_alphanumeric()).count();
    if cjk_count > 0 {
        cjk_count < 2
    } else {
        alnum_count < 4
    }
}

/// 从标题提取“剥离季数/衍生标签/尾标点”后的干净系列根展示名（保留原大小写）
fn strip_series_suffixes(raw: &str) -> String {
    let mut s = raw
        .trim()
        .replace('【', " ")
        .replace('】', " ")
        .replace('「', " ")
        .replace('」', " ")
        .replace('『', " ")
        .replace('』', " ");
    // 去掉开头的“剧场版 ” / “电影版 ” / “续·”
    loop {
        let trimmed = s.trim_start();
        let next = trimmed
            .strip_prefix("剧场版")
            .or_else(|| trimmed.strip_prefix("电影版"))
            .or_else(|| trimmed.strip_prefix("OVA "))
            .or_else(|| trimmed.strip_prefix("续·"))
            .or_else(|| trimmed.strip_prefix("续 "));
        if let Some(rest) = next {
            let clean = rest.trim_start_matches([' ', '·', '：', ':', '-', '—', '　']);
            if !clean.is_empty() {
                s = clean.to_string();
                continue;
            }
        }
        break;
    }

    // 先剥离标题中段、位于副标题分隔符前的季数词（如「无职转生 第二季 ～到了异世界…」→「无职转生 ～到了异世界…」）
    static MID_SEASON_RE: std::sync::LazyLock<regex::Regex> = std::sync::LazyLock::new(|| {
        regex::Regex::new(
            r"(?i)(?:[\s　]+|^)(?:第[0-9一二三四五六七八九十两]{1,3}(?:季|部分|部|期|章|弹)|(?:2nd|3rd|4th|5th)\s+season|season\s*\d{1,2}|part\s*\d{1,2}|s[2-9])([\s　]*[～~:：\-—])",
        )
        .unwrap()
    });
    s = MID_SEASON_RE.replace_all(&s, "$1").into_owned();

    // 剥离尾部括号说明如 "(前)" "(后)" "(上)" "(下)" "（TV）" "（全12话）"
    loop {
        let t = s.trim_end().to_string();
        let mut stripped = None;
        for (open, close) in [('(', ')'), ('（', '）'), ('[', ']')] {
            if t.ends_with(close) {
                if let Some(pos) = t.rfind(open) {
                    let inner = t[pos + open.len_utf8()..t.len() - close.len_utf8()].trim();
                    if inner.chars().count() <= 10 && pos > 0 {
                        stripped = Some(t[..pos].trim_end().to_string());
                        break;
                    }
                }
            }
        }
        if let Some(next) = stripped {
            if !next.is_empty() {
                s = next;
                continue;
            }
        }
        break;
    }

    // 反复剥离末尾的季数/部分/衍生词/尾标点/罗马数字/小数字
    let tail_keywords = [
        "最终季", "最终章", "完结篇", "特别篇", "番外篇", "总集篇", "前篇", "后篇", "上篇", "下篇",
        "续篇", "新篇", "剧场版", "电影版", "外传", "前传", "广播剧", "轻小说", "漫画版", "小说版",
        "原声集", "设定集", "画集", "系列", "final season", "the final", "ova", "oad", "special",
        "movie", "recap", "ost", "sp",
    ];
    loop {
        let before = s.trim().to_string();
        let mut cur = before
            .trim_end_matches(['!', '！', '?', '？', '\'', '’', '′', '~', '～', '·', '-', '—', '/', ':', '：', ' ', '　'])
            .to_string();

        // 剥离 "第X季/部/期/部分/章/弹"
        if let Some(idx) = cur.rfind('第') {
            let tail = &cur[idx..];
            let tail_chars: Vec<char> = tail.chars().collect();
            let valid_season_tail = tail_chars.len() >= 3
                && tail_chars.len() <= 7
                && (tail.ends_with('季')
                    || tail.ends_with("部分")
                    || tail.ends_with('部')
                    || tail.ends_with('期')
                    || tail.ends_with('章')
                    || tail.ends_with('弹'));
            if valid_season_tail && idx > 0 {
                cur = cur[..idx].trim_end().to_string();
            }
        }

        // 剥离末尾衍生词与英文季数词
        let lower_cur = cur.to_lowercase();
        for kw in &tail_keywords {
            if lower_cur.ends_with(kw) && cur.len() > kw.len() {
                let cut = cur.len() - kw.len();
                if cur.is_char_boundary(cut) {
                    let prefix = cur[..cut].trim_end();
                    let is_ascii_kw = kw.is_ascii();
                    let boundary_ok = !is_ascii_kw
                        || prefix.is_empty()
                        || cur[..cut].ends_with(|c: char| !c.is_ascii_alphanumeric());
                    if boundary_ok && !prefix.is_empty() {
                        cur = prefix.to_string();
                        break;
                    }
                }
            }
        }

        // 剥离末尾 "Season N" / "Part N" / "Cour N" / "S2" / "2nd" / "3rd" / "×2" / 罗马数字 / 单数字
        let lower_cur = cur.to_lowercase();
        let mut cut_token = false;
        if let Some(last_ws) = cur.rfind(|c: char| c.is_whitespace() || c == '　') {
            let last_tok = cur[last_ws..].trim();
            let lt = last_tok.to_lowercase();
            let is_roman = matches!(last_tok, "II" | "III" | "IV" | "V" | "VI" | "Ⅱ" | "Ⅲ" | "Ⅳ");
            let is_s_num = lt.starts_with('s')
                && lt.len() >= 2
                && lt.len() <= 3
                && lt[1..].chars().all(|c| c.is_ascii_digit());
            let is_ord = matches!(lt.as_str(), "2nd" | "3rd" | "4th" | "5th");
            let is_x_num = (lt.starts_with('x') || lt.starts_with('×'))
                && lt.chars().skip(1).all(|c| c.is_ascii_digit())
                && lt.chars().count() <= 3;
            let is_small_digit = last_tok.len() == 1 && last_tok.chars().all(|c| c.is_ascii_digit());
            if (is_roman || is_s_num || is_ord || is_x_num || is_small_digit) && last_ws > 0 {
                cur = cur[..last_ws].trim_end().to_string();
                cut_token = true;
            } else if last_tok.chars().all(|c| c.is_ascii_digit()) && last_tok.len() <= 2 {
                let prev = cur[..last_ws].trim_end();
                let prev_lower = prev.to_lowercase();
                for marker in ["season", "part", "cour", "act", "vol.", "vol"] {
                    if prev_lower.ends_with(marker) && prev.len() > marker.len() {
                        cur = prev[..prev.len() - marker.len()].trim_end().to_string();
                        cut_token = true;
                        break;
                    }
                }
            }
        }
        if !cut_token {
            for rom in ["Ⅱ", "Ⅲ", "Ⅳ"] {
                if cur.ends_with(rom) && cur.len() > rom.len() {
                    cur = cur[..cur.len() - rom.len()].trim_end().to_string();
                    break;
                }
            }
            // 末尾直接紧贴的 “2nd Season” 等
            for suf in ["2nd season", "3rd season", "4th season"] {
                if lower_cur.ends_with(suf) && cur.len() > suf.len() {
                    let cut = cur.len() - suf.len();
                    if cur.is_char_boundary(cut) {
                        cur = cur[..cut].trim_end().to_string();
                    }
                    break;
                }
            }
        }

        cur = cur.trim().to_string();
        if cur == before || cur.is_empty() {
            return if cur.is_empty() { before } else { cur };
        }
        s = cur;
    }
}

/// 提取副标题分隔符之前的主系列名（如「无职转生 ～到了异世界…」「Fate/Zero」「某系列：副标题」）
fn extract_subtitle_prefix(clean_base: &str) -> Option<String> {
    let delimiters = [" ～", " ~", "～", "~", "：", ":", " - ", " — ", "——", "—", "／", "/"];
    let mut best_pos: Option<usize> = None;
    for delim in delimiters {
        if let Some(pos) = clean_base.find(delim) {
            if pos > 0 && best_pos.map_or(true, |b| pos < b) {
                best_pos = Some(pos);
            }
        }
    }
    let pos = best_pos?;
    let raw_prefix = clean_base[..pos].trim();
    let prefix = strip_series_suffixes(raw_prefix);
    let prefix = prefix.trim();
    let cjk = prefix
        .chars()
        .filter(|&c| ('\u{4e00}'..='\u{9fff}').contains(&c) || ('\u{3040}'..='\u{30ff}').contains(&c))
        .count();
    let alnum = prefix.chars().filter(|c| c.is_alphanumeric()).count();
    if ((cjk >= 3) || (cjk == 0 && alnum >= 4)) && !is_generic_series_root(prefix) {
        Some(prefix.to_string())
    } else {
        None
    }
}

/// 提取「凉宫春日的忧郁 / 凉宫春日的消失」这类「主名+的+副词」中的主名（要求 ≥ 4 个汉字且非泛词）
fn extract_possessive_prefix(clean_base: &str) -> Option<String> {
    let idx = clean_base.find('的')?;
    let prefix = clean_base[..idx].trim();
    let tail = clean_base[idx + '的'.len_utf8()..].trim();
    if tail.is_empty() {
        return None;
    }
    let cjk = prefix
        .chars()
        .filter(|&c| ('\u{4e00}'..='\u{9fff}').contains(&c))
        .count();
    if cjk >= 4 && prefix.chars().count() <= 8 && !is_generic_series_root(prefix) {
        Some(prefix.to_string())
    } else {
        None
    }
}

/// 剥离紧贴中文末尾的小数/卷号（如「安达与岛村99.9」→「安达与岛村」），仅在存在同名兄弟作品时使用
fn strip_trailing_attached_number(clean_base: &str) -> Option<String> {
    let trimmed = clean_base.trim_end();
    let num_start = trimmed
        .rfind(|c: char| !(c.is_ascii_digit() || c == '.'))
        .map(|i| {
            let ch = trimmed[i..].chars().next().unwrap();
            i + ch.len_utf8()
        })?;
    if num_start == 0 || num_start >= trimmed.len() {
        return None;
    }
    let prefix = trimmed[..num_start].trim_end();
    let suffix = &trimmed[num_start..];
    if suffix.chars().any(|c| c.is_ascii_digit()) && !is_generic_series_root(prefix) {
        Some(prefix.to_string())
    } else {
        None
    }
}

fn infer_series_role(kind: &str, title: &str) -> String {
    let fp = extract_season_fingerprint(title);
    match kind {
        "book" => "原作/书籍".into(),
        "game" => "衍生游戏".into(),
        "audio" => "音声/OST".into(),
        _ => {
            if let Some(dk) = fp.derivative_kind.as_deref() {
                match dk {
                    "movie" => "剧场版".into(),
                    "ova" => "OVA/OAD".into(),
                    "sp" => "特别篇/番外".into(),
                    "recap" => "总集篇".into(),
                    "spin" => "外传/前传".into(),
                    _ => "衍生作".into(),
                }
            } else if fp.season_marker.is_some() || fp.bang_tier >= 2 {
                "续作".into()
            } else {
                "本篇".into()
            }
        }
    }
}

struct SeriesScanWork {
    id: i64,
    kind: String,
    title: String,
    status: String,
    current_series_name: Option<String>,
    clean_base: String,
    base_key: String,
    sub_prefix: Option<(String, String)>,
    poss_prefix: Option<(String, String)>,
    num_stripped: Option<(String, String)>,
}

fn title_starts_with_series_anchor_raw(raw_title: &str, raw_anchor: &str) -> bool {
    let title_norm = normalize_loose_title(raw_title);
    let anchor_norm = normalize_loose_title(raw_anchor);
    if anchor_norm.is_empty() || title_norm.is_empty() {
        return false;
    }
    if title_norm == anchor_norm {
        return true;
    }
    if !title_norm.starts_with(&anchor_norm) {
        return false;
    }
    // 锚点若为纯 ASCII（如 fate / clannad），在原始字符串上检查词边界：
    // 放行 Fate/stay night、Fate Zero、Clannad ~After Story~，拦截 Fated 等同前缀无关英文单词
    if anchor_norm.is_ascii() {
        if anchor_norm.len() < 4 {
            return false;
        }
        let raw_t = raw_title
            .trim()
            .trim_start_matches(['【', '「', '『', '(', '（', '['])
            .to_lowercase();
        let raw_a = raw_anchor.trim().to_lowercase();
        if let Some(rest) = raw_t.strip_prefix(&raw_a) {
            if let Some(next_ch) = rest.chars().next() {
                if next_ch.is_ascii_alphabetic() {
                    return false;
                }
            }
            return true;
        }
        return false;
    }
    if anchor_norm.chars().count() < 3 {
        return false;
    }
    true
}

fn title_starts_with_series_anchor(title_norm: &str, anchor_norm: &str) -> bool {
    if title_norm == anchor_norm {
        return true;
    }
    if !title_norm.starts_with(anchor_norm) {
        return false;
    }
    let rest = &title_norm[anchor_norm.len()..];
    // 锚点若为纯 ASCII（如 fate / clannad），避免命中同前缀英文长词（如 fated）
    if anchor_norm.is_ascii() {
        if let Some(next_ch) = rest.chars().next() {
            if next_ch.is_ascii_alphabetic() {
                return false;
            }
        }
    }
    true
}

/// 扫描全库藏品，自动识别属于同一系列的作品（含加入已有系列与新聚类系列）
pub fn query_series_suggestions(sync_conn: &Connection) -> Result<Vec<SeriesSuggestionGroup>> {
    // 1. 加载已有系列与跨媒体关联
    let mut existing_series: Vec<(i64, String, String)> = Vec::new(); // (id, name, norm_key)
    let mut series_name_by_id: HashMap<i64, String> = HashMap::new();
    let mut linked_sync_to_series: HashMap<(String, String), String> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, name, COALESCE(linkedMediaJson, '[]') FROM series ORDER BY id ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?))
        })?;
        for row in rows {
            let (sid, name, linked_json) = row?;
            let clean = name.trim().to_string();
            if clean.is_empty() {
                continue;
            }
            series_name_by_id.insert(sid, clean.clone());
            let norm = normalize_loose_title(&clean);
            if !is_generic_series_root(&clean) && !norm.is_empty() {
                existing_series.push((sid, clean.clone(), norm));
            }
            if let Ok(arr) = serde_json::from_str::<Vec<Value>>(&linked_json) {
                for item in arr {
                    if let (Some(k), Some(wsid)) = (
                        item.get("kind").and_then(Value::as_str),
                        item.get("workSyncId").and_then(Value::as_str),
                    ) {
                        linked_sync_to_series
                            .insert((k.to_lowercase(), wsid.to_string()), clean.clone());
                    }
                }
            }
        }
    }
    // 更长的已有系列名优先匹配，防止短名截胡
    existing_series.sort_by(|a, b| b.2.chars().count().cmp(&a.2.chars().count()));

    // 2. 加载全库未删除藏品（动画、书籍、游戏、音声）
    let mut works: Vec<SeriesScanWork> = Vec::new();
    let build_work = |id: i64, kind: String, title: String, status: String, current_series_name: Option<String>| {
        let clean_base = strip_series_suffixes(&title);
        let base_key = normalize_loose_title(&clean_base);
        let sub_prefix = extract_subtitle_prefix(&clean_base).and_then(|p| {
            let k = normalize_loose_title(&p);
            if k.is_empty() || k == base_key { None } else { Some((p, k)) }
        });
        let poss_prefix = extract_possessive_prefix(&clean_base).and_then(|p| {
            let k = normalize_loose_title(&p);
            if k.is_empty() || k == base_key { None } else { Some((p, k)) }
        });
        let num_stripped = strip_trailing_attached_number(&clean_base).and_then(|p| {
            let k = normalize_loose_title(&p);
            if k.is_empty() || k == base_key { None } else { Some((p, k)) }
        });
        SeriesScanWork {
            id,
            kind,
            title,
            status,
            current_series_name,
            clean_base,
            base_key,
            sub_prefix,
            poss_prefix,
            num_stripped,
        }
    };

    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, COALESCE(subjectType, 'anime'), status, seriesId
             FROM animes WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, Option<i64>>(4)?,
            ))
        })?;
        for row in rows {
            let (id, title, subj, status, sid) = row?;
            let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                "book".to_string()
            } else {
                "anime".to_string()
            };
            let current_series = sid.and_then(|id| series_name_by_id.get(&id).cloned());
            works.push(build_work(id, kind, title, status, current_series));
        }
    }
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, status, COALESCE(syncId, '') FROM games WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
            ))
        })?;
        for row in rows {
            let (id, title, status, sync_id) = row?;
            let current_series = linked_sync_to_series.get(&("game".into(), sync_id)).cloned();
            works.push(build_work(id, "game".into(), title, status, current_series));
        }
    }
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, status, COALESCE(syncId, '') FROM audio_works WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, i64>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
            ))
        })?;
        for row in rows {
            let (id, title, status, sync_id) = row?;
            let current_series = linked_sync_to_series.get(&("audio".into(), sync_id)).cloned();
            works.push(build_work(id, "audio".into(), title, status, current_series));
        }
    }

    // 3. 统计各候选根词出现次数与不同作品标题数，用于判断是否构成有效系列
    let mut base_key_counts: HashMap<String, usize> = HashMap::new();
    let mut sub_key_counts: HashMap<String, usize> = HashMap::new();
    let mut sub_key_distinct_bases: HashMap<String, HashSet<String>> = HashMap::new();
    let mut poss_key_counts: HashMap<String, usize> = HashMap::new();
    let mut poss_key_distinct_bases: HashMap<String, HashSet<String>> = HashMap::new();
    let mut num_key_counts: HashMap<String, usize> = HashMap::new();
    let mut existing_member_counts: HashMap<String, usize> = HashMap::new();
    for w in &works {
        if let Some(ref cur) = w.current_series_name {
            *existing_member_counts.entry(cur.clone()).or_default() += 1;
        }
        if !w.base_key.is_empty() && !is_generic_series_root(&w.clean_base) {
            *base_key_counts.entry(w.base_key.clone()).or_default() += 1;
        }
        if let Some((_, ref k)) = w.sub_prefix {
            *sub_key_counts.entry(k.clone()).or_default() += 1;
            sub_key_distinct_bases.entry(k.clone()).or_default().insert(w.base_key.clone());
        }
        if let Some((_, ref k)) = w.poss_prefix {
            *poss_key_counts.entry(k.clone()).or_default() += 1;
            poss_key_distinct_bases.entry(k.clone()).or_default().insert(w.base_key.clone());
        }
        if let Some((_, ref k)) = w.num_stripped {
            *num_key_counts.entry(k.clone()).or_default() += 1;
        }
    }

    // 3b. 检测「已被拆成多个不同名字的同系列」并映射到最规范/人数最多的目标系列名
    //     例如：
    //     - 「无职转生 第二季 ～到了异世界就拿出真本事」→「无职转生～到了异世界就拿出真本事」
    //     - 「凉宫春日的忧郁」→「凉宫春日」
    //     - 「Fate/stay night [Unlimited Blade Works]」→「fate」
    let mut series_merge_target: HashMap<String, String> = HashMap::new();
    {
        struct SeriesMeta {
            name: String,
            clean_base: String,
            base_key: String,
            sub_key: Option<String>,
            poss_key: Option<String>,
            count: usize,
        }
        let mut metas: Vec<SeriesMeta> = existing_series
            .iter()
            .filter_map(|(_, sname, _)| {
                let cnt = existing_member_counts.get(sname).copied().unwrap_or(0);
                if cnt == 0 {
                    return None;
                }
                let cb = strip_series_suffixes(sname);
                let bk = normalize_loose_title(&cb);
                let sk = extract_subtitle_prefix(&cb)
                    .map(|p| normalize_loose_title(&p))
                    .filter(|k| !k.is_empty());
                let pk = extract_possessive_prefix(&cb)
                    .map(|p| normalize_loose_title(&p))
                    .filter(|k| !k.is_empty());
                Some(SeriesMeta {
                    name: sname.clone(),
                    clean_base: cb,
                    base_key: bk,
                    sub_key: sk,
                    poss_key: pk,
                    count: cnt,
                })
            })
            .collect();
        // 规范目标优先级：更短干净根名优先，其次成员更多
        metas.sort_by(|a, b| {
            a.clean_base
                .chars()
                .count()
                .cmp(&b.clean_base.chars().count())
                .then_with(|| b.count.cmp(&a.count))
        });

        for i in 0..metas.len() {
            for j in (i + 1)..metas.len() {
                let short_m = &metas[i];
                let long_m = &metas[j];
                if series_merge_target.contains_key(&long_m.name) {
                    continue;
                }
                let same_base = !short_m.base_key.is_empty() && short_m.base_key == long_m.base_key;
                let same_sub = short_m.sub_key.is_some() && short_m.sub_key == long_m.sub_key;
                let same_poss = short_m.poss_key.is_some() && short_m.poss_key == long_m.poss_key;
                let prefix_hit =
                    title_starts_with_series_anchor_raw(&long_m.name, &short_m.name)
                        || title_starts_with_series_anchor_raw(&long_m.clean_base, &short_m.clean_base);
                if same_base || same_sub || same_poss || prefix_hit {
                    // 若二者长度相近（如同一带副标题系列），优先保留成员数更多且不含季数词的那一个
                    let target_name = if same_base
                        && long_m.count > short_m.count
                        && !long_m.name.contains("第")
                    {
                        long_m.name.clone()
                    } else {
                        let root_target = series_merge_target
                            .get(&short_m.name)
                            .cloned()
                            .unwrap_or_else(|| short_m.name.clone());
                        root_target
                    };
                    if target_name != long_m.name {
                        series_merge_target.insert(long_m.name.clone(), target_name);
                    }
                }
            }
        }
    }

    // 规范锚点列表：排除待被合并掉的拆分系列，且按短锚点合并后较长名称优先匹配（先精后泛）
    let canonical_existing_series: Vec<(i64, String, String)> = existing_series
        .iter()
        .filter(|(_, sname, _)| !series_merge_target.contains_key(sname))
        .cloned()
        .collect();

    // 4. 为每部作品确定归属桶：(bucket_key, display_name, existing_series, reason)
    struct BucketAccum {
        series_name: String,
        existing_series: bool,
        reason: String,
        member_indices: Vec<usize>,
    }
    let mut buckets: HashMap<String, BucketAccum> = HashMap::new();

    for (idx, w) in works.iter().enumerate() {
        // 4a. 若已归入某系列：
        //     - 若该系列属于被拆分的重复系列，则归并到规范目标系列桶（在生成成员时标为待并入）
        //     - 否则作为已有系列的参照成员放入原桶
        if let Some(ref cur_series) = w.current_series_name {
            let target_series = series_merge_target
                .get(cur_series)
                .cloned()
                .unwrap_or_else(|| cur_series.clone());
            let is_merge_split = target_series != *cur_series;
            let key = format!("existing:{}", normalize_loose_title(&target_series));
            let acc = buckets.entry(key).or_insert_with(|| BucketAccum {
                series_name: target_series.clone(),
                existing_series: true,
                reason: if is_merge_split {
                    "检测到同系列被拆分为多个系列，建议一键合并".into()
                } else {
                    "匹配到已有系列企划，建议将同系列未归类作品并入".into()
                },
                member_indices: Vec::new(),
            });
            if is_merge_split {
                acc.reason = "检测到同系列被拆分为多个系列，建议一键合并".into();
            }
            acc.member_indices.push(idx);
            continue;
        }

        // 4b. 未归类作品优先尝试匹配规范已有系列锚点（支持原始词边界 + 剥离季数后的根名）
        let title_norm = normalize_loose_title(&w.title);
        let mut matched_existing: Option<String> = None;
        for (_, sname, snorm) in &canonical_existing_series {
            let s_clean = strip_series_suffixes(sname);
            let s_sub = extract_subtitle_prefix(&s_clean);
            let hit = title_starts_with_series_anchor_raw(&w.title, sname)
                || title_starts_with_series_anchor_raw(&w.clean_base, &s_clean)
                || title_starts_with_series_anchor(&w.base_key, snorm)
                || title_starts_with_series_anchor(&title_norm, snorm)
                || s_sub.as_deref().is_some_and(|sp| {
                    title_starts_with_series_anchor_raw(&w.clean_base, sp)
                        || w.sub_prefix.as_ref().is_some_and(|(_, wk)| wk == &normalize_loose_title(sp))
                });
            if hit {
                matched_existing = Some(sname.clone());
                break;
            }
        }
        if let Some(sname) = matched_existing {
            let key = format!("existing:{}", normalize_loose_title(&sname));
            buckets
                .entry(key)
                .or_insert_with(|| BucketAccum {
                    series_name: sname,
                    existing_series: true,
                    reason: "匹配到已有系列企划，建议将同系列未归类作品并入".into(),
                    member_indices: Vec::new(),
                })
                .member_indices
                .push(idx);
            continue;
        }

        // 4c. 优先归并到覆盖 ≥ 2 部不同主标题的共享父系列根（防止「凉宫春日的忧郁」与「凉宫春日」被拆成两个系列），
        //     其次再按基础系列名聚簇
        let chosen: Option<(String, String, &'static str)> = None
            .or_else(|| {
                if let Some((ref disp, ref k)) = w.sub_prefix {
                    let distinct_cnt = sub_key_distinct_bases
                        .get(k)
                        .map(HashSet::len)
                        .unwrap_or(0)
                        + usize::from(base_key_counts.get(k).copied().unwrap_or(0) > 0);
                    if distinct_cnt >= 2 {
                        return Some((k.clone(), disp.clone(), "共享同一系列主名与副标题结构"));
                    }
                }
                None
            })
            .or_else(|| {
                if let Some((ref disp, ref k)) = w.poss_prefix {
                    let distinct_cnt = poss_key_distinct_bases
                        .get(k)
                        .map(HashSet::len)
                        .unwrap_or(0)
                        + usize::from(base_key_counts.get(k).copied().unwrap_or(0) > 0);
                    if distinct_cnt >= 2 {
                        return Some((k.clone(), disp.clone(), "共享同一系列主名（如系列篇章/剧场版）"));
                    }
                }
                None
            })
            .or_else(|| {
                if let Some((ref disp, ref k)) = w.num_stripped {
                    if base_key_counts.get(k).copied().unwrap_or(0) >= 1 {
                        return Some((k.clone(), disp.clone(), "同系列主名（含续作/卷号延伸）"));
                    }
                }
                None
            })
            .or_else(|| {
                if !w.base_key.is_empty()
                    && !is_generic_series_root(&w.clean_base)
                    && (base_key_counts.get(&w.base_key).copied().unwrap_or(0) >= 2
                        || sub_key_counts.get(&w.base_key).copied().unwrap_or(0) >= 1
                        || poss_key_counts.get(&w.base_key).copied().unwrap_or(0) >= 1
                        || num_key_counts.get(&w.base_key).copied().unwrap_or(0) >= 1)
                {
                    Some((
                        w.base_key.clone(),
                        w.clean_base.clone(),
                        "同主标题的不同季数、剧场版或跨载体作品",
                    ))
                } else {
                    None
                }
            })
            .or_else(|| {
                if let Some((ref disp, ref k)) = w.sub_prefix {
                    let total = sub_key_counts.get(k).copied().unwrap_or(0)
                        + base_key_counts.get(k).copied().unwrap_or(0);
                    if total >= 2 {
                        return Some((k.clone(), disp.clone(), "共享同一系列主名与副标题结构"));
                    }
                }
                if let Some((ref disp, ref k)) = w.poss_prefix {
                    let total = poss_key_counts.get(k).copied().unwrap_or(0)
                        + base_key_counts.get(k).copied().unwrap_or(0);
                    if total >= 2 {
                        return Some((k.clone(), disp.clone(), "共享同一系列主名（如系列篇章/剧场版）"));
                    }
                }
                None
            });

        if let Some((root_key, display_name, reason)) = chosen {
            let key = format!("auto:{root_key}");
            let entry = buckets.entry(key).or_insert_with(|| BucketAccum {
                series_name: display_name.clone(),
                existing_series: false,
                reason: reason.into(),
                member_indices: Vec::new(),
            });
            // 优先使用更简洁、非全小写的系列展示名
            if display_name.chars().count() < entry.series_name.chars().count() {
                entry.series_name = display_name;
            }
            entry.member_indices.push(idx);
        }
    }

    // 5. 生成最终建议列表：至少 2 部作品，且至少包含 1 部待归入或待合并的作品
    let mut suggestions: Vec<SeriesSuggestionGroup> = Vec::new();
    for (group_key, acc) in buckets {
        if acc.member_indices.len() < 2 {
            continue;
        }
        let target_norm = normalize_loose_title(&acc.series_name);
        let mut members: Vec<SeriesSuggestionMember> = acc
            .member_indices
            .iter()
            .map(|&i| {
                let w = &works[i];
                // 只有已归属到「当前目标系列」的才算 already_grouped；来自被拆分系列或未归类的都标为待并入
                let already_grouped = w
                    .current_series_name
                    .as_deref()
                    .is_some_and(|cur| normalize_loose_title(cur) == target_norm);
                SeriesSuggestionMember {
                    id: w.id,
                    kind: w.kind.clone(),
                    title: w.title.clone(),
                    status: w.status.clone(),
                    current_series_name: w.current_series_name.clone(),
                    suggested_role: infer_series_role(&w.kind, &w.title),
                    already_grouped,
                }
            })
            .collect();
        let unassigned_count = members.iter().filter(|m| !m.already_grouped).count();
        if unassigned_count == 0 {
            continue;
        }
        // 若非已有系列，且所有成员都是同载体、同松散标题、同季数指纹，则属于“查重”而非“同系列”，不误推为系列
        if !acc.existing_series {
            let distinct_entries: std::collections::HashSet<(String, String, SeasonFingerprint)> = acc
                .member_indices
                .iter()
                .map(|&i| {
                    let w = &works[i];
                    (
                        w.kind.clone(),
                        normalize_loose_title(&w.title),
                        extract_season_fingerprint(&w.title),
                    )
                })
                .collect();
            if distinct_entries.len() < 2 {
                continue;
            }
        }
        // 未归类排前面，方便用户一眼看出本次将新增归入哪些作品
        members.sort_by(|a, b| {
            a.already_grouped
                .cmp(&b.already_grouped)
                .then_with(|| a.title.cmp(&b.title))
        });
        suggestions.push(SeriesSuggestionGroup {
            group_key,
            series_name: acc.series_name,
            existing_series: acc.existing_series,
            reason: acc.reason,
            unassigned_count,
            members,
        });
    }

    suggestions.sort_by(|a, b| {
        b.existing_series
            .cmp(&a.existing_series)
            .then_with(|| b.unassigned_count.cmp(&a.unassigned_count))
            .then_with(|| b.members.len().cmp(&a.members.len()))
            .then_with(|| a.series_name.cmp(&b.series_name))
    });
    Ok(suggestions)
}
