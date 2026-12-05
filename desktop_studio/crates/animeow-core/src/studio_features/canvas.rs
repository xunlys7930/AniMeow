use super::carrier_label;
use crate::Result;
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{HashMap, HashSet};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CanvasNode {
    pub node_id: String,
    pub node_type: String, // "hub" | "anime" | "book" | "game" | "audio" | "character"
    pub label: String,
    pub sublabel: String,
    pub badge: String,
    pub work_kind: Option<String>,
    pub work_id: Option<i64>,
    #[serde(default)]
    pub image_url: Option<String>,
    pub x: f64,
    pub y: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CanvasEdge {
    pub from_id: String,
    pub to_id: String,
    pub relation: String,
    #[serde(default)]
    pub relation_id: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UniverseGraph {
    pub mode: String,
    pub nodes: Vec<CanvasNode>,
    pub edges: Vec<CanvasEdge>,
}

/// 构建跨媒体 IP 宇宙谱系图 (`mode="ip"`)、声优/制作寻踪图 (`mode="seiyuu"`) 或角色关系图谱 (`mode="characters"`)，并合并 `desktop_local.db` 中保存的画布坐标
pub fn query_universe_graph(
    sync_conn: &Connection,
    local_conn: &Connection,
    mode: &str,
) -> Result<UniverseGraph> {
    let canvas_key = format!("universe:{mode}");
    let saved_coords: HashMap<String, (f64, f64)> = local_conn
        .query_row(
            "SELECT payload_json FROM canvas_layouts WHERE canvas_key = ?1",
            params![canvas_key],
            |r| r.get::<_, String>(0),
        )
        .optional()?
        .and_then(|s| serde_json::from_str::<HashMap<String, [f64; 2]>>(&s).ok())
        .map(|m| m.into_iter().map(|(k, [x, y])| (k, (x, y))).collect())
        .unwrap_or_default();

    let mut nodes = Vec::new();
    let mut edges = Vec::new();
    let mut seen_nodes = HashSet::new();

    if mode == "characters" {
        // 角色关系与作品出演图谱
        struct CharRow {
            id: i64,
            name: String,
            name_cn: String,
            image_url: String,
            gender: String,
            rating: Option<i64>,
        }
        let mut chars: Vec<CharRow> = Vec::new();
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, name, COALESCE(nameCn, ''), COALESCE(imageUrl, ''), COALESCE(gender, ''), rating
                 FROM characters
                 ORDER BY CASE WHEN rating IS NOT NULL AND rating > 0 THEN 0 ELSE 1 END,
                          COALESCE(rating, 0) DESC,
                          id ASC",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok(CharRow {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    name_cn: r.get(2)?,
                    image_url: r.get(3)?,
                    gender: r.get(4)?,
                    rating: r.get(5)?,
                })
            })?;
            for r in rows {
                chars.push(r?);
            }
        }
        let char_map: HashMap<i64, &CharRow> = chars.iter().map(|c| (c.id, c)).collect();

        // 角色 ↔ 作品关联
        let mut work_info: HashMap<i64, (String, String)> = HashMap::new(); // animeId -> (kind, title)
        let mut work_chars: HashMap<i64, Vec<(i64, String, String)>> = HashMap::new(); // animeId -> [(charId, role, va)]
        let mut char_work_count: HashMap<i64, usize> = HashMap::new();
        {
            let mut stmt = sync_conn.prepare(
                "SELECT ac.animeId, ac.characterId, COALESCE(ac.roleName, ''), COALESCE(ac.voiceActor, ''),
                        a.title, COALESCE(a.subjectType, 'anime')
                 FROM anime_characters ac
                 JOIN animes a ON a.id = ac.animeId AND a.deletedAt IS NULL
                 ORDER BY ac.animeId ASC, ac.sortOrder ASC, ac.characterId ASC",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, i64>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                    r.get::<_, String>(4)?,
                    r.get::<_, String>(5)?,
                ))
            })?;
            for r in rows {
                let (aid, cid, role, va, title, subj) = r?;
                if !char_map.contains_key(&cid) {
                    continue;
                }
                let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                    "book".to_string()
                } else {
                    "anime".to_string()
                };
                work_info.entry(aid).or_insert((kind, title));
                work_chars.entry(aid).or_default().push((cid, role, va));
                *char_work_count.entry(cid).or_insert(0) += 1;
            }
        }

        // 角色 ↔ 角色关系
        let mut char_rel_count: HashMap<i64, usize> = HashMap::new();
        let mut rel_rows: Vec<(i64, i64, i64, String, String, String)> = Vec::new();
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, sourceCharacterId, targetCharacterId, COALESCE(relationType, '关联'),
                        COALESCE(sourceRole, ''), COALESCE(targetRole, '')
                 FROM character_relations
                 ORDER BY strength DESC, id ASC",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, i64>(1)?,
                    r.get::<_, i64>(2)?,
                    r.get::<_, String>(3)?,
                    r.get::<_, String>(4)?,
                    r.get::<_, String>(5)?,
                ))
            })?;
            for r in rows {
                let (rid, src, dst, rtype, srole, trole) = r?;
                if char_map.contains_key(&src) && char_map.contains_key(&dst) {
                    *char_rel_count.entry(src).or_insert(0) += 1;
                    *char_rel_count.entry(dst).or_insert(0) += 1;
                    rel_rows.push((rid, src, dst, rtype, srole, trole));
                }
            }
        }

        let make_char_node = |c: &CharRow, x: f64, y: f64| -> CanvasNode {
            let display = if !c.name_cn.trim().is_empty() {
                c.name_cn.trim().to_string()
            } else {
                c.name.trim().to_string()
            };
            let mut parts: Vec<String> = Vec::new();
            if !c.name_cn.trim().is_empty() && !c.name.trim().is_empty() && c.name_cn.trim() != c.name.trim() {
                parts.push(c.name.trim().to_string());
            }
            if !c.gender.trim().is_empty() {
                parts.push(c.gender.trim().to_string());
            }
            let wc = char_work_count.get(&c.id).copied().unwrap_or(0);
            let rc = char_rel_count.get(&c.id).copied().unwrap_or(0);
            if wc > 0 {
                parts.push(format!("出演 {wc}"));
            }
            if rc > 0 {
                parts.push(format!("关系 {rc}"));
            }
            let sublabel = if parts.is_empty() {
                "角色档案".to_string()
            } else {
                parts.join(" · ")
            };
            let badge = match c.rating.filter(|&v| v > 0) {
                Some(r) => format!("角色 · {:.1}", (r as f64) / 10.0),
                None => "角色".to_string(),
            };
            CanvasNode {
                node_id: format!("char:{}", c.id),
                node_type: "character".into(),
                label: display,
                sublabel,
                badge,
                work_kind: None,
                work_id: Some(c.id),
                image_url: (!c.image_url.trim().is_empty()).then(|| c.image_url.trim().to_string()),
                x,
                y,
            }
        };

        // 1) 按作品分簇摆放：左侧为作品节点，右侧为其出场角色（按重要度与关系数排序，防重叠动态列宽）
        let mut work_order: Vec<(i64, usize)> = work_chars
            .iter()
            .map(|(&aid, list)| (aid, list.len()))
            .collect();
        work_order.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));

        let role_priority = |role: &str| -> u8 {
            let r = role.trim();
            if r.contains("主角") || r.contains("女主") || r.contains("男主") {
                0
            } else if r.contains("主要") {
                1
            } else if r.contains("配角") {
                2
            } else if r.contains("客串") || r.contains("暂定") {
                4
            } else {
                3
            }
        };

        // 预先估算两列中左列最大宽度，避免多角色作品向右越界撞到右列（为作品分区底框预留足够留白）
        let char_cluster_gap = 136.0_f64;
        let char_col_gap = 220.0_f64;
        let mut est_col_y = [72.0_f64, 72.0_f64];
        let mut left_col_max_width = UNIVERSE_HUB_TO_MEMBER_X + UNIVERSE_CARD_W;
        for (aid, _) in &work_order {
            if !work_info.contains_key(aid) {
                continue;
            }
            let Some(members) = work_chars.get(aid) else {
                continue;
            };
            let col = if est_col_y[0] <= est_col_y[1] { 0 } else { 1 };
            let mc = members.len();
            if col == 0 {
                let sub_cols = universe_cluster_subcols(mc) as f64;
                let w = UNIVERSE_HUB_TO_MEMBER_X + (sub_cols - 1.0).max(0.0) * UNIVERSE_SUBCOL_GAP_X + UNIVERSE_CARD_W;
                if w > left_col_max_width {
                    left_col_max_width = w;
                }
            }
            est_col_y[col] += universe_cluster_height(mc) + char_cluster_gap;
        }

        let mut col_y = [72.0_f64, 72.0_f64];
        let col_x = [72.0_f64, 72.0_f64 + left_col_max_width + char_col_gap];

        for (aid, _) in work_order {
            let Some((wkind, wtitle)) = work_info.get(&aid) else {
                continue;
            };
            let Some(raw_members) = work_chars.get(&aid) else {
                continue;
            };
            let mut members = raw_members.clone();
            members.sort_by(|a, b| {
                role_priority(&a.1)
                    .cmp(&role_priority(&b.1))
                    .then_with(|| {
                        char_rel_count
                            .get(&b.0)
                            .copied()
                            .unwrap_or(0)
                            .cmp(&char_rel_count.get(&a.0).copied().unwrap_or(0))
                    })
                    .then_with(|| a.0.cmp(&b.0))
            });
            let wn_id = format!("work:{wkind}:{aid}");
            let col = if col_y[0] <= col_y[1] { 0 } else { 1 };
            let cluster_top = col_y[col];
            let member_count = members.len();
            let cluster_h = universe_cluster_height(member_count);
            let base_x = col_x[col];
            let base_y = cluster_top + ((cluster_h - UNIVERSE_CARD_H) / 2.0).max(0.0);

            if seen_nodes.insert(wn_id.clone()) {
                let (wx, wy) = saved_coords.get(&wn_id).copied().unwrap_or((base_x, base_y));
                nodes.push(CanvasNode {
                    node_id: wn_id.clone(),
                    node_type: wkind.clone(),
                    label: wtitle.clone(),
                    sublabel: format!("关联角色 {} 位", member_count),
                    badge: carrier_label(wkind).into(),
                    work_kind: Some(wkind.clone()),
                    work_id: Some(aid),
                    image_url: None,
                    x: wx,
                    y: wy,
                });
            }

            for (idx, (cid, role, va)) in members.iter().enumerate() {
                let cn_id = format!("char:{cid}");
                if seen_nodes.insert(cn_id.clone()) {
                    if let Some(c) = char_map.get(cid) {
                        let (cx_def, cy_def) =
                            universe_member_coords(cluster_top, base_x, member_count, idx);
                        let (cx, cy) = saved_coords.get(&cn_id).copied().unwrap_or((cx_def, cy_def));
                        nodes.push(make_char_node(c, cx, cy));
                    }
                }
                let mut rel_parts = Vec::new();
                if !role.trim().is_empty() {
                    rel_parts.push(role.trim().to_string());
                }
                if !va.trim().is_empty() {
                    rel_parts.push(format!("CV: {}", va.trim()));
                }
                edges.push(CanvasEdge {
                    from_id: wn_id.clone(),
                    to_id: cn_id,
                    relation: if rel_parts.is_empty() {
                        "出场".to_string()
                    } else {
                        rel_parts.join(" · ")
                    },
                    relation_id: None,
                });
            }

            col_y[col] = cluster_top + cluster_h + char_cluster_gap;
        }

        // 2) 尚未绑定任何作品的独立角色，整齐排布在下方网格
        let mut standalone_idx = 0usize;
        let standalone_base_y = col_y[0].max(col_y[1]);
        for c in &chars {
            let cn_id = format!("char:{}", c.id);
            if seen_nodes.insert(cn_id.clone()) {
                let col_i = standalone_idx % 4;
                let row_i = standalone_idx / 4;
                let dx = 72.0 + (col_i as f64) * 256.0;
                let dy = standalone_base_y + (row_i as f64) * (UNIVERSE_CARD_H + 24.0);
                let (cx, cy) = saved_coords.get(&cn_id).copied().unwrap_or((dx, dy));
                nodes.push(make_char_node(c, cx, cy));
                standalone_idx += 1;
            }
        }

        // 3) 角色 ↔ 角色关系边
        for (rid, src, dst, rtype, srole, trole) in rel_rows {
            let mut label = if rtype.trim().is_empty() {
                "关联".to_string()
            } else {
                rtype.trim().to_string()
            };
            if !srole.trim().is_empty() && !trole.trim().is_empty() {
                label = format!("{label}（{} ↔ {}）", srole.trim(), trole.trim());
            } else if !srole.trim().is_empty() {
                label = format!("{label}（{}）", srole.trim());
            }
            edges.push(CanvasEdge {
                from_id: format!("char:{src}"),
                to_id: format!("char:{dst}"),
                relation: label,
                relation_id: Some(rid),
            });
        }
    } else if mode == "seiyuu" {
        // 汇总声优与代表制作会社连接关系
        let mut person_works: HashMap<String, Vec<(String, i64, String, String)>> = HashMap::new();

        // 1. anime_characters 里的声优
        {
            let mut stmt = sync_conn.prepare(
                "SELECT ac.voiceActor, a.id, a.title, COALESCE(a.subjectType, 'anime'), c.name
                 FROM anime_characters ac
                 JOIN animes a ON a.id = ac.animeId AND a.deletedAt IS NULL
                 JOIN characters c ON c.id = ac.characterId
                 WHERE ac.voiceActor IS NOT NULL AND TRIM(ac.voiceActor) != ''",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, i64>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                    r.get::<_, String>(4)?,
                ))
            })?;
            for r in rows {
                let (va_raw, id, title, subj, char_name) = r?;
                let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                    "book"
                } else {
                    "anime"
                };
                for va in split_people(&va_raw) {
                    person_works.entry(va).or_default().push((
                        kind.to_string(),
                        id,
                        title.clone(),
                        format!("饰 {char_name}"),
                    ));
                }
            }
        }

        // 2. animes.voiceActors 文本列
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, title, COALESCE(subjectType, 'anime'), voiceActors
                 FROM animes WHERE deletedAt IS NULL AND voiceActors IS NOT NULL AND TRIM(voiceActors) != ''",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                ))
            })?;
            for r in rows {
                let (id, title, subj, va_raw) = r?;
                let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                    "book"
                } else {
                    "anime"
                };
                for va in split_people(&va_raw) {
                    let list = person_works.entry(va).or_default();
                    if !list.iter().any(|(k, wid, _, _)| k == kind && *wid == id) {
                        list.push((kind.to_string(), id, title.clone(), "出演".into()));
                    }
                }
            }
        }

        // 3. audio_works.voiceActors 文本列
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, title, voiceActors, workCode FROM audio_works
                 WHERE deletedAt IS NULL AND TRIM(voiceActors) != ''",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                ))
            })?;
            for r in rows {
                let (id, title, va_raw, code) = r?;
                for va in split_people(&va_raw) {
                    person_works.entry(va).or_default().push((
                        "audio".into(),
                        id,
                        title.clone(),
                        if code.is_empty() { "主役音声".into() } else { code.clone() },
                    ));
                }
            }
        }

        let mut ranked: Vec<_> = person_works.into_iter().collect();
        ranked.sort_by(|a, b| b.1.len().cmp(&a.1.len()).then_with(|| a.0.cmp(&b.0)));

        let mut col_y = [56.0_f64, 56.0_f64];
        let col_x = [56.0_f64, 620.0_f64];

        for (cv_name, works) in ranked.into_iter().take(12) {
            let hub_id = format!("cv:{cv_name}");
            let total_works = works.len();
            let shown_works: Vec<_> = works.into_iter().take(6).collect();
            let col = if col_y[0] <= col_y[1] { 0 } else { 1 };
            let cluster_top = col_y[col];
            let cluster_h = universe_cluster_height(shown_works.len());
            let base_x = col_x[col];
            let base_y = cluster_top + ((cluster_h - UNIVERSE_CARD_H) / 2.0).max(0.0);
            let (hx, hy) = saved_coords.get(&hub_id).copied().unwrap_or((base_x, base_y));

            nodes.push(CanvasNode {
                node_id: hub_id.clone(),
                node_type: "hub".into(),
                label: cv_name,
                sublabel: format!("关联藏品 {} 部", total_works),
                badge: "声优中枢".into(),
                work_kind: None,
                work_id: None,
                image_url: None,
                x: hx,
                y: hy,
            });

            let member_count = shown_works.len();
            for (w_idx, (wkind, wid, wtitle, rel)) in shown_works.into_iter().enumerate() {
                let wn_id = format!("work:{wkind}:{wid}");
                if seen_nodes.insert(wn_id.clone()) {
                    let (wx_default, wy_default) =
                        universe_member_coords(cluster_top, base_x, member_count, w_idx);
                    let (wx, wy) = saved_coords
                        .get(&wn_id)
                        .copied()
                        .unwrap_or((wx_default, wy_default));
                    nodes.push(CanvasNode {
                        node_id: wn_id.clone(),
                        node_type: wkind.clone(),
                        label: wtitle,
                        sublabel: rel.clone(),
                        badge: carrier_label(&wkind).into(),
                        work_kind: Some(wkind),
                        work_id: Some(wid),
                        image_url: None,
                        x: wx,
                        y: wy,
                    });
                }
                edges.push(CanvasEdge {
                    from_id: hub_id.clone(),
                    to_id: wn_id,
                    relation: rel,
                    relation_id: None,
                });
            }
            col_y[col] = cluster_top + cluster_h + UNIVERSE_CLUSTER_GAP;
        }
    } else {
        // IP 企划谱系图：整合 series + linkedMediaJson + media_series
        let mut games_by_sync: HashMap<String, (i64, String, String)> = HashMap::new();
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, syncId, title, status FROM games WHERE deletedAt IS NULL",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                ))
            })?;
            for r in rows {
                let (id, sid, t, st) = r?;
                games_by_sync.insert(sid, (id, t, st));
            }
        }

        let mut audio_by_sync: HashMap<String, (i64, String, String)> = HashMap::new();
        {
            let mut stmt = sync_conn.prepare(
                "SELECT id, syncId, title, workCode FROM audio_works WHERE deletedAt IS NULL",
            )?;
            let rows = stmt.query_map([], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                ))
            })?;
            for r in rows {
                let (id, sid, t, code) = r?;
                audio_by_sync.insert(sid, (id, t, code));
            }
        }

        let mut stmt = sync_conn.prepare(
            "SELECT id, name, COALESCE(linkedMediaJson, '[]') FROM series ORDER BY id DESC LIMIT 64",
        )?;
        let series_rows: Vec<(i64, String, String)> = stmt
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
            .collect::<std::result::Result<Vec<_>, _>>()?;

        let mut col_y = [56.0_f64, 56.0_f64];
        let col_x = [56.0_f64, 800.0_f64];

        for (sid, sname, linked_json) in series_rows {
            let hub_id = format!("series:{sid}");

            // 查询该系列下的 animes / books
            let mut astmt = sync_conn.prepare(
                "SELECT id, title, COALESCE(subjectType, 'anime'), status, COALESCE(seriesRole, '系列成员')
                 FROM animes WHERE seriesId = ?1 AND deletedAt IS NULL ORDER BY id ASC",
            )?;
            let arows: Vec<(i64, String, String, String, String)> = astmt
                .query_map(params![sid], |r| {
                    Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?))
                })?
                .collect::<std::result::Result<Vec<_>, _>>()?;

            let linked_items: Vec<Value> = serde_json::from_str(&linked_json).unwrap_or_default();

            // 预收集实际有效成员总数，以准确计算簇高、避免上下企划卡片重叠
            let mut members: Vec<(String, String, String, String, String, i64, String)> = Vec::new();
            for (aid, atitle, subj, astatus, arole) in arows {
                let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                    "book"
                } else {
                    "anime"
                };
                members.push((
                    format!("work:{kind}:{aid}"),
                    kind.into(),
                    atitle,
                    format!("{arole} · {astatus}"),
                    carrier_label(kind).into(),
                    aid,
                    arole,
                ));
            }
            for item in linked_items {
                let kind_upper = item.get("kind").and_then(Value::as_str).unwrap_or("");
                let wsync = item.get("workSyncId").and_then(Value::as_str).unwrap_or("");
                let role = item
                    .get("role")
                    .and_then(Value::as_str)
                    .unwrap_or("跨载体衍生")
                    .to_string();
                if kind_upper == "GAME" {
                    if let Some((gid, gtitle, gstatus)) = games_by_sync.get(wsync) {
                        members.push((
                            format!("work:game:{gid}"),
                            "game".into(),
                            gtitle.clone(),
                            format!("{role} · {gstatus}"),
                            "游戏".into(),
                            *gid,
                            role,
                        ));
                    }
                } else if kind_upper == "AUDIO" {
                    if let Some((aid, atitle, code)) = audio_by_sync.get(wsync) {
                        members.push((
                            format!("work:audio:{aid}"),
                            "audio".into(),
                            atitle.clone(),
                            if code.is_empty() {
                                role.clone()
                            } else {
                                format!("{role} · {code}")
                            },
                            "音声".into(),
                            *aid,
                            role,
                        ));
                    }
                }
            }

            if members.is_empty() {
                continue;
            }

            let col = if col_y[0] <= col_y[1] { 0 } else { 1 };
            let cluster_top = col_y[col];
            let member_count = members.len();
            let cluster_h = universe_cluster_height(member_count);
            let base_x = col_x[col];
            let base_y = cluster_top + ((cluster_h - UNIVERSE_CARD_H) / 2.0).max(0.0);
            let (hx, hy) = saved_coords.get(&hub_id).copied().unwrap_or((base_x, base_y));

            nodes.push(CanvasNode {
                node_id: hub_id.clone(),
                node_type: "hub".into(),
                label: sname,
                sublabel: format!("跨媒体企划 · {} 项关联", member_count),
                badge: "企划核心".into(),
                work_kind: None,
                work_id: None,
                image_url: None,
                x: hx,
                y: hy,
            });

            for (member_idx, (wn_id, kind, label, sublabel, badge, work_id, relation)) in
                members.into_iter().enumerate()
            {
                if seen_nodes.insert(wn_id.clone()) {
                    let (wx_default, wy_default) =
                        universe_member_coords(cluster_top, base_x, member_count, member_idx);
                    let (wx, wy) = saved_coords
                        .get(&wn_id)
                        .copied()
                        .unwrap_or((wx_default, wy_default));
                    nodes.push(CanvasNode {
                        node_id: wn_id.clone(),
                        node_type: kind.clone(),
                        label,
                        sublabel,
                        badge,
                        work_kind: Some(kind),
                        work_id: Some(work_id),
                        image_url: None,
                        x: wx,
                        y: wy,
                    });
                }
                edges.push(CanvasEdge {
                    from_id: hub_id.clone(),
                    to_id: wn_id,
                    relation,
                    relation_id: None,
                });
            }

            col_y[col] = cluster_top + cluster_h + UNIVERSE_CLUSTER_GAP;
        }
    }

    Ok(UniverseGraph {
        mode: mode.to_string(),
        nodes,
        edges,
    })
}

pub fn save_canvas_layout(
    local_conn: &Connection,
    mode: &str,
    coords: &HashMap<String, [f64; 2]>,
) -> Result<()> {
    let key = format!("universe:{mode}");
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    let payload = serde_json::to_string(coords)?;
    local_conn.execute(
        "INSERT INTO canvas_layouts (canvas_key, payload_json, updated_at)
         VALUES (?1, ?2, ?3)
         ON CONFLICT(canvas_key) DO UPDATE SET payload_json = excluded.payload_json, updated_at = excluded.updated_at",
        params![key, payload, now],
    )?;
    Ok(())
}

const UNIVERSE_CARD_W: f64 = 220.0;
const UNIVERSE_CARD_H: f64 = 96.0;
const UNIVERSE_ROW_GAP: f64 = 24.0;
const UNIVERSE_STEP_Y: f64 = UNIVERSE_CARD_H + UNIVERSE_ROW_GAP;
const UNIVERSE_CLUSTER_GAP: f64 = 84.0;
const UNIVERSE_HUB_TO_MEMBER_X: f64 = 280.0;
const UNIVERSE_SUBCOL_GAP_X: f64 = 252.0;

fn universe_cluster_subcols(member_count: usize) -> usize {
    if member_count <= 5 {
        1
    } else if member_count <= 12 {
        2
    } else if member_count <= 21 {
        3
    } else {
        4
    }
}

fn universe_cluster_rows(member_count: usize) -> usize {
    let cols = universe_cluster_subcols(member_count);
    member_count.max(1).div_ceil(cols)
}

fn universe_cluster_height(member_count: usize) -> f64 {
    let rows = universe_cluster_rows(member_count) as f64;
    (rows * UNIVERSE_STEP_Y - UNIVERSE_ROW_GAP).max(UNIVERSE_CARD_H)
}

fn universe_member_coords(
    cluster_top: f64,
    hub_x: f64,
    total_members: usize,
    idx: usize,
) -> (f64, f64) {
    let rows = universe_cluster_rows(total_members).max(1);
    let sub_col = idx / rows;
    let row = idx % rows;
    let x = hub_x + UNIVERSE_HUB_TO_MEMBER_X + (sub_col as f64) * UNIVERSE_SUBCOL_GAP_X;
    let y = cluster_top + (row as f64) * UNIVERSE_STEP_Y;
    (x, y)
}

fn split_people(raw: &str) -> Vec<String> {
    raw.split(['/', '、', ',', '，', ';', '|'])
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty() && s.chars().count() <= 24)
        .collect()
}

// ============================================================================
// 画布用户自定义节点与自定义连线（仅存 desktop_local.db，零跨端污染）
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CanvasCustomNode {
    pub id: String,
    pub label: String,
    pub subtitle: String,
    pub color: String,
    pub x: f64,
    pub y: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CanvasCustomEdge {
    pub id: String,
    pub from: String,
    pub to: String,
    pub label: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CanvasCustomState {
    pub nodes: Vec<CanvasCustomNode>,
    pub edges: Vec<CanvasCustomEdge>,
}

pub fn load_canvas_custom_state(local_conn: &Connection, mode: &str) -> Result<CanvasCustomState> {
    let key = format!("custom_{mode}");
    let raw: Option<String> = local_conn
        .query_row(
            "SELECT payload_json FROM canvas_layouts WHERE canvas_key = ?1",
            [&key],
            |r| r.get(0),
        )
        .ok();
    match raw {
        Some(text) => Ok(serde_json::from_str(&text).unwrap_or_default()),
        None => Ok(CanvasCustomState::default()),
    }
}

pub fn save_canvas_custom_state(
    local_conn: &Connection,
    mode: &str,
    state: &CanvasCustomState,
) -> Result<()> {
    let key = format!("custom_{mode}");
    let text = serde_json::to_string(state)?;
    local_conn.execute(
        "INSERT INTO canvas_layouts (canvas_key, payload_json, updated_at)
         VALUES (?1, ?2, ?3)
         ON CONFLICT(canvas_key) DO UPDATE SET payload_json = excluded.payload_json, updated_at = excluded.updated_at",
        params![key, text, Utc::now().to_rfc3339()],
    )?;
    Ok(())
}
