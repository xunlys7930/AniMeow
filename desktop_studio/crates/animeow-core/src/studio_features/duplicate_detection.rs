use super::title_matching::{extract_season_fingerprint, normalize_exact_title, normalize_loose_title, SeasonFingerprint};
use crate::Result;
use rusqlite::Connection;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

// ============================================================================
// 重复藏品检测
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateCandidate {
    pub id: i64,
    pub kind: String,
    pub title: String,
    pub original_title: String,
    pub status: String,
    pub progress_primary: i64,
    pub progress_total: i64,
    pub rating: Option<f64>,
    pub review_len: usize,
    pub external_id: String,
    pub created_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DuplicateGroup {
    pub group_key: String,
    pub kind: String,
    pub confidence: String, // "exact" | "suspected"
    pub reason: String,
    pub title: String,
    pub recommended_keep_id: i64,
    pub candidates: Vec<DuplicateCandidate>,
}

fn parse_release_year_opt(raw: &str) -> Option<i32> {
    let s = raw.trim();
    if s.len() >= 4 {
        let prefix = &s[..4];
        if prefix.chars().all(|c| c.is_ascii_digit()) {
            let y: i32 = prefix.parse().ok()?;
            if (1900..=2100).contains(&y) {
                return Some(y);
            }
        }
    }
    None
}

fn bigram_dice(a: &str, b: &str) -> f64 {
    let ca: Vec<char> = a.chars().collect();
    let cb: Vec<char> = b.chars().collect();
    if ca.len() < 2 || cb.len() < 2 {
        return 0.0;
    }
    let mut counts: HashMap<(char, char), usize> = HashMap::new();
    for w in ca.windows(2) {
        *counts.entry((w[0], w[1])).or_default() += 1;
    }
    let mut inter = 0usize;
    for w in cb.windows(2) {
        if let Some(cnt) = counts.get_mut(&(w[0], w[1])) {
            if *cnt > 0 {
                *cnt -= 1;
                inter += 1;
            }
        }
    }
    (2.0 * inter as f64) / ((ca.len() - 1 + cb.len() - 1) as f64)
}

struct PreparedDupCandidate {
    cand: DuplicateCandidate,
    ext_source: Option<String>,
    exact_title: String,
    loose_title: String,
    loose_orig: String,
    fp: SeasonFingerprint,
    release_year: Option<i32>,
    series_id: Option<i64>,
    series_role: String,
}

impl PreparedDupCandidate {
    fn from_candidate_with_meta(
        cand: DuplicateCandidate,
        release_date: &str,
        series_id: Option<i64>,
        series_role: Option<String>,
    ) -> Self {
        let ext_source = cand
            .external_id
            .split_once(':')
            .map(|(s, _)| s.trim().to_lowercase())
            .filter(|s| !s.is_empty());
        let exact_title = normalize_exact_title(&cand.title);
        let loose_title = normalize_loose_title(&cand.title);
        let loose_orig = normalize_loose_title(&cand.original_title);
        let fp = extract_season_fingerprint(&cand.title);
        let release_year = parse_release_year_opt(release_date);
        let series_role = series_role.unwrap_or_default().trim().to_string();
        Self {
            cand,
            ext_source,
            exact_title,
            loose_title,
            loose_orig,
            fp,
            release_year,
            series_id,
            series_role,
        }
    }
}

/// 比较两条同载体条目，返回 `(confidence, reason)`；
/// 严格守卫：不同外部 ID、同系列不同角色、跨年发行（>=1 年）、不同总集数或不同季/篇/外传一律不误报重复。
fn match_duplicate_pair(
    a: &PreparedDupCandidate,
    b: &PreparedDupCandidate,
) -> Option<(&'static str, &'static str)> {
    // 1. 相同外部 ID → 精确重复
    if !a.cand.external_id.is_empty()
        && a.cand.external_id.eq_ignore_ascii_case(&b.cand.external_id)
    {
        return Some(("exact", "相同外部条目 ID"));
    }

    // 双方均已绑定外部 ID 且不同 → 直接判为非重复（同源不同 ID 100% 排除；跨源若年份或集数不同也排除）
    if !a.cand.external_id.is_empty() && !b.cand.external_id.is_empty() {
        if a.ext_source == b.ext_source {
            return None;
        }
        if let (Some(ya), Some(yb)) = (a.release_year, b.release_year) {
            if (ya - yb).abs() >= 1 {
                return None;
            }
        }
        if a.cand.progress_total > 0 && b.cand.progress_total > 0 && a.cand.progress_total != b.cand.progress_total {
            return None;
        }
    }

    // 同系列内不同 role（如本篇 vs 续作/剧场版/外传）→ 一律不判重
    if let (Some(sa), Some(sb)) = (a.series_id, b.series_id) {
        if sa == sb && !a.series_role.is_empty() && !b.series_role.is_empty() && a.series_role != b.series_role {
            return None;
        }
    }

    // 2. 严格同名（仅忽略大小写与空白）→ 仅在无跨年冲突时判精确重复
    if !a.exact_title.is_empty() && a.exact_title == b.exact_title {
        if let (Some(ya), Some(yb)) = (a.release_year, b.release_year) {
            if (ya - yb).abs() >= 2 {
                return None;
            }
        }
        return Some(("exact", "同载体同名重复"));
    }

    // 3. 季数与衍生作防误判守卫（如 xxx! vs xxx!!、第1季 vs 第2季、续/完/终章/后半/外传、TV vs 剧场版/OVA）
    if a.fp != b.fp {
        return None;
    }

    // 跨年发行（差 >= 1 年）或总集数明确不同 → 排除模糊标题误判
    if let (Some(ya), Some(yb)) = (a.release_year, b.release_year) {
        if (ya - yb).abs() >= 1 {
            return None;
        }
    }
    if a.cand.progress_total > 0
        && b.cand.progress_total > 0
        && a.cand.progress_total != b.cand.progress_total
    {
        return None;
    }

    // 4. 忽略标点/全半角/单尾感叹号后完全一致（如「孤独摇滚」vs「孤独摇滚！」）
    if !a.loose_title.is_empty() && a.loose_title == b.loose_title {
        return Some(("suspected", "标点/符号差异（如尾感叹号、全半角、空格）"));
    }

    // 5. 原名与中文名交叉匹配，或原名相同
    if (!a.loose_orig.is_empty() && a.loose_orig == b.loose_title)
        || (!b.loose_orig.is_empty() && b.loose_orig == a.loose_title)
        || (!a.loose_orig.is_empty() && a.loose_orig == b.loose_orig)
    {
        return Some(("suspected", "原名或别名一致"));
    }

    // 6. 名称高度相似：必须存在年份一致或总集数一致作为辅助证据，避免不同季/续篇误判
    let has_corroboration = match (a.release_year, b.release_year) {
        (Some(ya), Some(yb)) if ya == yb => true,
        _ => a.cand.progress_total > 0 && a.cand.progress_total == b.cand.progress_total,
    };
    let la = a.loose_title.chars().count();
    let lb = b.loose_title.chars().count();
    if has_corroboration && la >= 4 && lb >= 4 {
        let ratio = (la.min(lb) as f64) / (la.max(lb) as f64);
        if ratio >= 0.78 && (a.loose_title.contains(&b.loose_title) || b.loose_title.contains(&a.loose_title)) {
            return Some(("suspected", "名称高度相似且年份/集数一致"));
        }
        if bigram_dice(&a.loose_title, &b.loose_title) >= 0.86 {
            return Some(("suspected", "名称高度相似且年份/集数一致"));
        }
    }

    None
}

fn uf_find(parent: &mut [usize], mut x: usize) -> usize {
    while parent[x] != x {
        parent[x] = parent[parent[x]];
        x = parent[x];
    }
    x
}

fn uf_union(parent: &mut [usize], a: usize, b: usize) {
    let ra = uf_find(parent, a);
    let rb = uf_find(parent, b);
    if ra != rb {
        parent[rb] = ra;
    }
}

fn candidate_completeness_score(c: &DuplicateCandidate) -> (i64, i64, usize, i64) {
    let has_rating = i64::from(c.rating.is_some());
    let has_ext = i64::from(!c.external_id.is_empty());
    (c.progress_primary + has_rating * 5 + has_ext * 3, has_rating, c.review_len, -c.id)
}

pub fn query_duplicate_groups(sync_conn: &Connection) -> Result<Vec<DuplicateGroup>> {
    let mut by_kind: HashMap<String, Vec<PreparedDupCandidate>> = HashMap::new();

    // 1. 动画 / 书籍
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, COALESCE(originalTitle, ''), COALESCE(subjectType, 'anime'), status,
                    watchedEpisodes, totalEpisodes, rating, COALESCE(review, ''),
                    COALESCE(externalSource, ''), COALESCE(externalId, ''), COALESCE(createdAt, ''),
                    COALESCE(airDate, ''), seriesId, seriesRole
             FROM animes WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            let subj: String = r.get(3)?;
            let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                "book".to_string()
            } else {
                "anime".to_string()
            };
            let ext_src: String = r.get(9)?;
            let ext_id: String = r.get(10)?;
            let review: String = r.get(8)?;
            let rating = r
                .get::<_, Option<i64>>(7)?
                .filter(|&v| v > 0)
                .map(|v| (v as f64) / 10.0);
            let ext_tag = if !ext_src.trim().is_empty() && !ext_id.trim().is_empty() {
                format!("{}:{}", ext_src.trim(), ext_id.trim())
            } else {
                String::new()
            };
            let air_date: String = r.get(12)?;
            let series_id: Option<i64> = r.get(13)?;
            let series_role: Option<String> = r.get(14)?;
            Ok((
                DuplicateCandidate {
                    id: r.get(0)?,
                    kind,
                    title: r.get(1)?,
                    original_title: r.get(2)?,
                    status: r.get(4)?,
                    progress_primary: r.get(5)?,
                    progress_total: r.get(6)?,
                    rating,
                    review_len: review.chars().count(),
                    external_id: ext_tag,
                    created_at: r.get(11)?,
                },
                air_date,
                series_id,
                series_role,
            ))
        })?;
        for row in rows {
            let (cand, air_date, series_id, series_role) = row?;
            by_kind
                .entry(cand.kind.clone())
                .or_default()
                .push(PreparedDupCandidate::from_candidate_with_meta(
                    cand,
                    &air_date,
                    series_id,
                    series_role,
                ));
        }
    }

    // 2. 游戏
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, COALESCE(originalTitle, ''), status, playMinutes, rating,
                    COALESCE(review, ''), bangumiId, COALESCE(vndbId, ''), COALESCE(updatedAt, ''),
                    COALESCE(releaseDate, '')
             FROM games WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            let bgm_id: Option<i64> = r.get(7)?;
            let vndb_id: String = r.get(8)?;
            let review: String = r.get(6)?;
            let rating = r
                .get::<_, Option<i64>>(5)?
                .filter(|&v| v > 0)
                .map(|v| (v as f64) / 10.0);
            let ext_tag = if let Some(bid) = bgm_id.filter(|&v| v > 0) {
                format!("bangumi:{bid}")
            } else if !vndb_id.trim().is_empty() {
                format!("vndb:{}", vndb_id.trim())
            } else {
                String::new()
            };
            let rel_date: String = r.get(10)?;
            Ok((
                DuplicateCandidate {
                    id: r.get(0)?,
                    kind: "game".into(),
                    title: r.get(1)?,
                    original_title: r.get(2)?,
                    status: r.get(3)?,
                    progress_primary: r.get(4)?,
                    progress_total: 0,
                    rating,
                    review_len: review.chars().count(),
                    external_id: ext_tag,
                    created_at: r.get(9)?,
                },
                rel_date,
            ))
        })?;
        for row in rows {
            let (cand, rel_date) = row?;
            by_kind
                .entry("game".into())
                .or_default()
                .push(PreparedDupCandidate::from_candidate_with_meta(
                    cand,
                    &rel_date,
                    None,
                    None,
                ));
        }
    }

    // 3. 音声
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, title, COALESCE(workCode, ''), status, listenedSeconds, durationSeconds, rating,
                    COALESCE(review, ''), COALESCE(updatedAt, ''), COALESCE(releaseDate, '')
             FROM audio_works WHERE deletedAt IS NULL",
        )?;
        let rows = stmt.query_map([], |r| {
            let work_code: String = r.get(2)?;
            let listened_sec: i64 = r.get(4)?;
            let duration_sec: i64 = r.get(5)?;
            let review: String = r.get(7)?;
            let rating = r
                .get::<_, Option<i64>>(6)?
                .filter(|&v| v > 0)
                .map(|v| (v as f64) / 10.0);
            let ext_tag = if !work_code.trim().is_empty() {
                format!("audio_code:{}", work_code.trim().to_uppercase())
            } else {
                String::new()
            };
            let rel_date: String = r.get(9)?;
            Ok((
                DuplicateCandidate {
                    id: r.get(0)?,
                    kind: "audio".into(),
                    title: r.get(1)?,
                    original_title: String::new(),
                    status: r.get(3)?,
                    progress_primary: listened_sec / 60,
                    progress_total: duration_sec / 60,
                    rating,
                    review_len: review.chars().count(),
                    external_id: ext_tag,
                    created_at: r.get(8)?,
                },
                rel_date,
            ))
        })?;
        for row in rows {
            let (cand, rel_date) = row?;
            by_kind
                .entry("audio".into())
                .or_default()
                .push(PreparedDupCandidate::from_candidate_with_meta(
                    cand,
                    &rel_date,
                    None,
                    None,
                ));
        }
    }

    let mut groups: Vec<DuplicateGroup> = Vec::new();
    for (kind, items) in by_kind {
        let n = items.len();
        if n < 2 {
            continue;
        }
        let mut parent: Vec<usize> = (0..n).collect();
        let mut edges: Vec<(usize, usize, &'static str, &'static str)> = Vec::new();

        for i in 0..n {
            for j in (i + 1)..n {
                if let Some((conf, reason)) = match_duplicate_pair(&items[i], &items[j]) {
                    uf_union(&mut parent, i, j);
                    edges.push((i, j, conf, reason));
                }
            }
        }

        let mut clusters: HashMap<usize, Vec<usize>> = HashMap::new();
        for i in 0..n {
            let r = uf_find(&mut parent, i);
            clusters.entry(r).or_default().push(i);
        }

        for (root, indices) in clusters {
            if indices.len() < 2 {
                continue;
            }
            let mut is_exact = false;
            let mut chosen_reason = "疑似重复";
            for &(u, _, conf, reason) in &edges {
                if uf_find(&mut parent, u) == root {
                    if conf == "exact" {
                        is_exact = true;
                        chosen_reason = reason;
                        break;
                    } else if chosen_reason == "疑似重复" {
                        chosen_reason = reason;
                    }
                }
            }

            let mut list: Vec<DuplicateCandidate> = indices.into_iter().map(|i| items[i].cand.clone()).collect();
            list.sort_by(|a, b| candidate_completeness_score(b).cmp(&candidate_completeness_score(a)));

            let mut sorted_ids: Vec<i64> = list.iter().map(|c| c.id).collect();
            sorted_ids.sort_unstable();
            let id_sig = sorted_ids
                .iter()
                .map(|id| id.to_string())
                .collect::<Vec<_>>()
                .join("-");
            let confidence = if is_exact { "exact" } else { "suspected" };
            let group_key = format!("{confidence}:{kind}:{id_sig}");

            groups.push(DuplicateGroup {
                group_key,
                kind: kind.clone(),
                confidence: confidence.to_string(),
                reason: chosen_reason.to_string(),
                title: list[0].title.clone(),
                recommended_keep_id: list[0].id,
                candidates: list,
            });
        }
    }

    groups.sort_by(|a, b| {
        let ord_a = if a.confidence == "exact" { 0 } else { 1 };
        let ord_b = if b.confidence == "exact" { 0 } else { 1 };
        ord_a
            .cmp(&ord_b)
            .then(b.candidates.len().cmp(&a.candidates.len()))
            .then(a.title.cmp(&b.title))
    });
    Ok(groups)
}
