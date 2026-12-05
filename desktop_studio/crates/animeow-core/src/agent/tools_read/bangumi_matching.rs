mod dates;
mod titles;

pub use dates::compare_dates;
pub(crate) use titles::normalized_title;
pub(super) use titles::title_similarity;

use super::is_blank_or_null_field;
use crate::studio_features::RemoteCatalogHit;
use serde_json::{json, Value};
use titles::{
    count_trailing_primes, has_shared_ascii_anchor, is_clean_subtitle_prefix,
    strip_bracket_annotations, SeasonSignature, VariantFlags,
};

#[derive(Debug, Clone)]
pub struct LocalWorkVerifyTarget {
    pub work_id: i64,
    pub kind: String,
    pub title: String,
    pub original_title: String,
    pub release_date: String,
    pub total_episodes: i64,
    pub media_format: Option<String>,
    pub tags: Vec<String>,
    pub existing_bangumi_id: Option<String>,
}

#[derive(Debug, Clone)]
pub struct ScoredCandidate {
    pub hit: RemoteCatalogHit,
    pub confidence: f64,
    pub evidence: Value,
    pub reason: String,
    pub blocked_exact: bool,
}

pub fn score_bangumi_candidate(
    target: &LocalWorkVerifyTarget,
    hit: &RemoteCatalogHit,
) -> ScoredCandidate {
    let local_title_clean = strip_bracket_annotations(&target.title);
    let local_orig_clean = strip_bracket_annotations(&target.original_title);
    let cand_title_clean = strip_bracket_annotations(&hit.title);
    let cand_orig_clean = strip_bracket_annotations(&hit.original_title);

    let local_title_norm = normalized_title(&local_title_clean);
    let local_orig_norm = normalized_title(&local_orig_clean);
    let cand_title_norm = normalized_title(&cand_title_clean);
    let cand_orig_norm = normalized_title(&cand_orig_clean);

    let local_primes = count_trailing_primes(&local_title_clean).max(count_trailing_primes(&local_orig_clean));
    let cand_primes = count_trailing_primes(&cand_title_clean).max(count_trailing_primes(&cand_orig_clean));
    let primes_eq = local_primes == cand_primes;

    let mut local_variant_texts: Vec<&str> = vec![&target.title, &target.original_title];
    if let Some(ref mf) = target.media_format {
        local_variant_texts.push(mf);
    }
    for tg in &target.tags {
        local_variant_texts.push(tg);
    }
    let local_flags = VariantFlags::from_texts(&local_variant_texts);
    let cand_flags = VariantFlags::from_texts(&[&hit.title, &hit.original_title]);
    let variant_conflict = local_flags != cand_flags;

    let local_season = SeasonSignature::from_texts(&target.title, &target.original_title);
    let cand_season = SeasonSignature::from_texts(&hit.title, &hit.original_title);

    let has_local_orig = !local_orig_norm.is_empty();
    let has_cand_orig = !cand_orig_norm.is_empty();

    let original_eq = has_local_orig && has_cand_orig && local_orig_norm == cand_orig_norm && primes_eq;
    let title_eq = !local_title_norm.is_empty()
        && primes_eq
        && (local_title_norm == cand_title_norm || local_title_norm == cand_orig_norm);

    let date_rel = compare_dates(&target.release_date, &hit.release_date);
    let date_eq = date_rel == "exact";

    // 剧场版 / OVA / 短片 / 总集篇禁止按集数加分
    let allow_ep_scoring = !local_flags.is_non_tv_format() && !cand_flags.is_non_tv_format();
    let (episodes_eq, ep_rel) = if allow_ep_scoring && target.total_episodes > 0 && hit.total_episodes > 0 {
        if target.total_episodes == hit.total_episodes {
            (true, "exact")
        } else if (target.total_episodes - hit.total_episodes).abs() <= 1 {
            (false, "near")
        } else {
            (false, "mismatch")
        }
    } else {
        (false, "unknown")
    };

    // 检测去括号后严格前缀加短续作后缀（如「中二病也要谈恋爱」vs「中二病也要谈恋爱 恋」），
    // 排除纯数字年份后缀，且当日期+集数双精确一致或原名精确一致时不误判为季别冲突
    let strict_prefix_extra = !original_eq
        && !local_title_norm.is_empty()
        && !cand_title_norm.is_empty()
        && local_title_norm != cand_title_norm
        && !(date_eq && episodes_eq)
        && ((cand_title_norm.starts_with(&local_title_norm)
            && {
                let tail = &cand_title_norm[local_title_norm.len()..];
                let tc = tail.chars().count();
                tc <= 4 && !tail.chars().all(|c| c.is_ascii_digit())
            })
            || (local_title_norm.starts_with(&cand_title_norm)
                && {
                    let tail = &local_title_norm[cand_title_norm.len()..];
                    let tc = tail.chars().count();
                    tc <= 4 && !tail.chars().all(|c| c.is_ascii_digit())
                }));

    let (hard_season_conflict_raw, soft_season_omission) = local_season.conflict_kind(&cand_season);
    let hard_season_conflict = hard_season_conflict_raw || strict_prefix_extra;
    // 单侧省略季数（如「辉夜大小姐 第三季」vs「辉夜大小姐 -究极浪漫-」）：
    // 若原名一致或开播日+集数双中，证明就是同一季，不作冲突；否则作为轻度降权交人工确认
    let active_soft_season = soft_season_omission && !original_eq && !(date_eq && episodes_eq);
    let season_conflict = hard_season_conflict || active_soft_season;

    let is_safe_substr = |a: &str, b: &str| -> bool {
        let la = a.chars().count();
        let lb = b.chars().count();
        let min_l = la.min(lb);
        let max_l = la.max(lb);
        min_l >= 4 && (min_l as f64 / max_l as f64) >= 0.65 && (a.contains(b) || b.contains(a))
    };

    let clean_subtitle_prefix = !hard_season_conflict
        && (is_clean_subtitle_prefix(&local_title_clean, &cand_title_clean)
            || is_clean_subtitle_prefix(&cand_title_clean, &local_title_clean)
            || is_clean_subtitle_prefix(&local_title_clean, &cand_orig_clean));

    let shared_ascii_anchor = has_shared_ascii_anchor(&local_title_clean, &cand_title_clean)
        || has_shared_ascii_anchor(&local_title_clean, &cand_orig_clean)
        || (has_local_orig && has_shared_ascii_anchor(&local_orig_clean, &cand_orig_clean));

    let orig_sim = if has_local_orig && has_cand_orig {
        title_similarity(&local_orig_clean, &cand_orig_clean)
    } else {
        0.0
    };
    let title_sim = title_similarity(&local_title_clean, &cand_title_clean)
        .max(title_similarity(&local_title_clean, &cand_orig_clean));

    let mut score = 0.0f64;
    let mut reasons = Vec::<String>::new();

    if has_local_orig && has_cand_orig {
        if original_eq {
            score += 0.65;
            reasons.push("原名精确一致".into());
        } else if is_safe_substr(&local_orig_norm, &cand_orig_norm) {
            score += 0.28;
            reasons.push("原名子串包含".into());
        } else if orig_sim >= 0.78 {
            score += 0.32 * orig_sim;
            reasons.push("原名高相似".into());
        }

        if title_eq {
            score += 0.25;
            reasons.push("标题精确一致".into());
        } else if clean_subtitle_prefix {
            score += 0.22;
            reasons.push("主标题前缀匹配".into());
        } else if is_safe_substr(&local_title_norm, &cand_title_norm) {
            score += 0.15;
            reasons.push("标题子串包含".into());
        } else if title_sim >= 0.78 {
            score += 0.20 * title_sim;
            reasons.push("标题高相似".into());
        }

        match date_rel {
            "exact" => {
                score += 0.18;
                reasons.push("开播/发售日一致".into());
            }
            "month" => {
                score += 0.12;
                reasons.push("同年同月".into());
            }
            "year" => {
                score += 0.06;
                reasons.push("同年份".into());
            }
            "mismatch" => {
                score -= 0.15;
                reasons.push("日期不符".into());
            }
            _ => {}
        }

        match ep_rel {
            "exact" => {
                score += 0.14;
                reasons.push("集数一致".into());
            }
            "near" => {
                score += 0.05;
            }
            "mismatch" => {
                score -= 0.12;
                reasons.push("集数不符".into());
            }
            _ => {}
        }
    } else {
        // 原名缺失降级打分模式：避免因本地原名为空或简称/跨语种译名误判 no_match
        if title_eq {
            score += 0.55;
            reasons.push("标题精确一致(无本地原名)".into());
        } else if clean_subtitle_prefix {
            score += 0.50;
            reasons.push("主标题与副标题前缀吻合".into());
        } else if is_safe_substr(&local_title_norm, &cand_title_norm) && !strict_prefix_extra {
            score += 0.34;
            reasons.push("标题子串包含".into());
        } else if title_sim >= 0.74 {
            score += 0.46 * title_sim;
            reasons.push(format!("标题高相似({:.2})", title_sim));
        } else if shared_ascii_anchor && date_eq && episodes_eq {
            score += 0.52;
            reasons.push("英文/副标题词根与日期集数一致".into());
        }

        match date_rel {
            "exact" => {
                score += 0.26;
                reasons.push("开播/发售日一致".into());
            }
            "month" => {
                score += 0.16;
                reasons.push("同年同月".into());
            }
            "year" => {
                score += 0.08;
                reasons.push("同年份".into());
            }
            "mismatch" => {
                score -= 0.15;
                reasons.push("日期不符".into());
            }
            _ => {
                if title_eq && !variant_conflict && !season_conflict {
                    score += 0.17;
                    reasons.push("缺少发售日，仅标题命中，需人工确认".into());
                }
            }
        }

        match ep_rel {
            "exact" => {
                score += 0.16;
                reasons.push("集数一致".into());
            }
            "near" => {
                score += 0.06;
            }
            "mismatch" => {
                score -= 0.15;
                reasons.push("集数不符".into());
            }
            _ => {}
        }
    }

    // 原名精确一致独立高置信通道：日文原名为主键，无形态/显式季别/日期/集数冲突时，不受中文译名差异拖累
    if original_eq
        && !variant_conflict
        && !hard_season_conflict
        && date_rel != "mismatch"
        && ep_rel != "mismatch"
    {
        let floor = if date_eq || episodes_eq {
            0.95
        } else if date_rel == "month" || date_rel == "year" {
            0.92
        } else {
            0.91
        };
        if score < floor {
            score = floor;
        }
    }

    // 跨语种/副标题兜底：无形态与硬季别冲突且开播日+集数双精确命中时，至少给到高疑似区间，避免被误杀为 0.40 no_match
    if !variant_conflict && !hard_season_conflict && date_eq && episodes_eq {
        if (clean_subtitle_prefix || shared_ascii_anchor || title_sim >= 0.48) && score < 0.92 {
            score = 0.92;
        } else if score < 0.78 {
            score = 0.78;
            reasons.push("开播日与集数双精确一致(译名差异待复核)".into());
        }
    }

    let mut blocked_exact = false;
    if variant_conflict {
        score -= 0.25;
        blocked_exact = true;
        reasons.push("形态/版本修饰词不一致(如剧场版/OVA/Lite/Ver.β)".into());
    }
    if hard_season_conflict {
        score -= 0.25;
        blocked_exact = true;
        reasons.push("季别/分部/后缀标记不一致".into());
    } else if active_soft_season {
        score -= 0.10;
        blocked_exact = true;
        reasons.push("单侧标注季数，需结合日期/集数复核".into());
    }

    // 若本地已绑定同一外部 ID，直接认定精确匹配
    if target
        .existing_bangumi_id
        .as_deref()
        .is_some_and(|eid| eid == hit.external_id)
    {
        score = 1.0;
        blocked_exact = false;
        reasons.push("已绑定外部ID精确命中".into());
    }

    // D6：显式区分每一项校验是「一致 / 不一致 / 本地缺失 / 外部源缺失」，不再隐藏 date_eq=false 或 episodes_eq=false
    let local_date_missing = is_blank_or_null_field(&target.release_date);
    let remote_date_missing = is_blank_or_null_field(&hit.release_date);
    let date_status = if date_eq {
        "match"
    } else if date_rel == "month" || date_rel == "year" {
        date_rel
    } else if remote_date_missing && local_date_missing {
        "missing_both"
    } else if remote_date_missing {
        "missing_remote"
    } else if local_date_missing {
        "missing_local"
    } else {
        "mismatch"
    };
    let local_ep_missing = target.total_episodes <= 0;
    let remote_ep_missing = hit.total_episodes <= 0;
    let episodes_status = if !allow_ep_scoring && target.total_episodes > 0 && target.total_episodes == hit.total_episodes {
        "not_applicable"
    } else if episodes_eq {
        "match"
    } else if ep_rel == "near" {
        "near"
    } else if remote_ep_missing && local_ep_missing {
        "missing_both"
    } else if remote_ep_missing {
        "missing_remote"
    } else if local_ep_missing {
        "missing_local"
    } else {
        "mismatch"
    };

    if !date_eq {
        let note = match date_status {
            "missing_remote" => "日期未核对(外部源缺少日期)",
            "missing_local" => "日期未核对(本地缺少日期)",
            "missing_both" => "日期未核对(双侧缺少日期)",
            "month" | "year" => "日期仅部分一致(非精确同日)",
            _ => "日期不符(date_eq=false)",
        };
        if !reasons.iter().any(|r| r.contains("日期")) {
            reasons.push(note.into());
        }
        if date_status == "mismatch" {
            score = (score - 0.15).min(0.84);
        }
    }
    if !episodes_eq {
        let note = match episodes_status {
            "not_applicable" => "集数相同，但该作品形态不按集数加分",
            "missing_remote" => "集数未核对(外部源缺少集数)",
            "missing_local" => "集数未核对(本地总集数未知)",
            "missing_both" => "集数未核对(双侧缺少集数)",
            "near" => "集数接近但不完全一致",
            _ => "集数不符(episodes_eq=false)",
        };
        if !reasons.iter().any(|r| r.contains("集数")) {
            reasons.push(note.into());
        }
        if episodes_status == "mismatch" {
            score = (score - 0.12).min(0.84);
        }
    }

    let confidence = (score.clamp(0.0, 1.0) * 100.0).round() / 100.0;
    let evidence = json!({
        "title_eq": title_eq,
        "original_eq": original_eq,
        "date_eq": date_eq,
        "date_status": date_status,
        "episodes_eq": episodes_eq,
        "episodes_status": episodes_status,
        "variant_conflict": variant_conflict,
        "season_conflict": season_conflict,
    });
    let reason = if reasons.is_empty() {
        "未满足高置信匹配条件".into()
    } else {
        reasons.join("；")
    };

    ScoredCandidate {
        hit: hit.clone(),
        confidence,
        evidence,
        reason,
        blocked_exact,
    }
}

pub fn evaluate_bangumi_matches(
    target: &LocalWorkVerifyTarget,
    hits: Vec<RemoteCatalogHit>,
    max_candidates: usize,
) -> Value {
    evaluate_bangumi_matches_with_mode(target, hits, max_candidates, false)
}

pub fn evaluate_bangumi_matches_with_mode(
    target: &LocalWorkVerifyTarget,
    hits: Vec<RemoteCatalogHit>,
    max_candidates: usize,
    compact: bool,
) -> Value {
    let mut scored: Vec<ScoredCandidate> = hits
        .into_iter()
        .filter(|h| h.kind == target.kind)
        .map(|h| score_bangumi_candidate(target, &h))
        .collect();
    scored.sort_by(|a, b| {
        b.confidence
            .partial_cmp(&a.confidence)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| a.blocked_exact.cmp(&b.blocked_exact))
            .then_with(|| a.hit.external_id.cmp(&b.hit.external_id))
    });

    let cand_to_json = |s: &ScoredCandidate| {
        let cov = (!s.hit.cover_url.trim().is_empty()).then_some(s.hit.cover_url.as_str());
        json!({
            "externalId": s.hit.external_id,
            "title": s.hit.title,
            "originalTitle": s.hit.original_title,
            "releaseDate": s.hit.release_date,
            "totalEpisodes": (s.hit.total_episodes > 0).then_some(s.hit.total_episodes),
            "coverUrl": cov,
            "cover_url": cov,
            "confidence": s.confidence,
        })
    };
    let cand_to_compact = |s: &ScoredCandidate| {
        let mut obj = serde_json::Map::new();
        obj.insert("externalId".into(), json!(s.hit.external_id));
        obj.insert("title".into(), json!(s.hit.title));
        if !s.hit.original_title.trim().is_empty() {
            obj.insert("originalTitle".into(), json!(s.hit.original_title));
        }
        if !s.hit.release_date.trim().is_empty() {
            obj.insert("date".into(), json!(s.hit.release_date));
        }
        if s.hit.total_episodes > 0 {
            obj.insert("ep".into(), json!(s.hit.total_episodes));
        }
        obj.insert("c".into(), json!(s.confidence));
        Value::Object(obj)
    };

    let Some(best) = scored.first() else {
        if compact {
            return json!({
                "work_id": target.work_id,
                "matchStatus": "no_match",
                "confidence": 0.0,
                "reason": "无同载体候选",
                "top": Value::Null,
            });
        }
        return json!({
            "work_id": target.work_id,
            "kind": target.kind,
            "title": target.title,
            "matchStatus": "no_match",
            "confidence": 0.0,
            "chosen": Value::Null,
            "candidates": [],
            "evidence": {
                "title_eq": false,
                "original_eq": false,
                "date_eq": false,
                "episodes_eq": false,
            },
            "reason": "线上未返回同载体候选条目",
        });
    };

    let tied_top = scored
        .get(1)
        .is_some_and(|second| (best.confidence - second.confidence).abs() <= 0.02);

    let (match_status, chosen, reason) = if best.confidence >= 0.90 && !best.blocked_exact && !tied_top {
        ("exact_match", Some(cand_to_json(best)), best.reason.clone())
    } else if best.confidence >= 0.70 {
        let mut r = best.reason.clone();
        if tied_top {
            r.push_str("；存在同分候选，已降级为需人工点选");
        }
        (
            "probable_match",
            if tied_top { None } else { Some(cand_to_json(best)) },
            r,
        )
    } else {
        ("no_match", None, best.reason.clone())
    };

    if compact {
        return match match_status {
            "exact_match" => {
                let mut obj = serde_json::Map::new();
                obj.insert("work_id".into(), json!(target.work_id));
                obj.insert("matchStatus".into(), json!("exact_match"));
                obj.insert("externalId".into(), json!(best.hit.external_id));
                if !best.hit.original_title.trim().is_empty() {
                    obj.insert("originalTitle".into(), json!(best.hit.original_title));
                }
                obj.insert("confidence".into(), json!(best.confidence));
                Value::Object(obj)
            }
            "probable_match" => {
                let cap = max_candidates.clamp(1, 2);
                let cands: Vec<Value> = scored.iter().take(cap).map(cand_to_compact).collect();
                json!({
                    "work_id": target.work_id,
                    "matchStatus": "probable_match",
                    "confidence": best.confidence,
                    "reason": reason,
                    "candidates": cands,
                })
            }
            _ => json!({
                "work_id": target.work_id,
                "matchStatus": "no_match",
                "confidence": best.confidence,
                "reason": reason,
                "top": cand_to_compact(best),
            }),
        };
    }

    // 精确匹配时仅保留 1 条命中精简上下文；probable/no_match 最多保留 max_candidates 条供点选
    let cap = if match_status == "exact_match" {
        1
    } else {
        max_candidates.clamp(1, 5)
    };
    let candidates: Vec<Value> = scored.iter().take(cap).map(cand_to_json).collect();

    json!({
        "work_id": target.work_id,
        "kind": target.kind,
        "title": target.title,
        "matchStatus": match_status,
        "confidence": best.confidence,
        "chosen": chosen,
        "candidates": candidates,
        "evidence": best.evidence,
        "reason": reason,
    })
}
