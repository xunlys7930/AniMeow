use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::{HashMap, HashSet};

// ============================================================================
// 角色管理（角色档案、角色 ↔ 动画/书籍关联、角色 ↔ 角色关系）
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CharacterWorkLink {
    pub anime_id: i64,
    pub kind: String,
    pub title: String,
    pub role_name: String,
    pub voice_actor: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CharacterRelationItem {
    pub id: i64,
    pub source_character_id: i64,
    pub target_character_id: i64,
    pub source_name: String,
    pub target_name: String,
    pub relation_type: String,
    pub source_role: String,
    pub target_role: String,
    pub note: String,
    pub strength: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CharacterManageItem {
    pub id: i64,
    pub bgm_id: Option<i64>,
    pub name: String,
    pub name_cn: String,
    pub image_url: String,
    pub summary: String,
    pub gender: String,
    pub birth_month: Option<i64>,
    pub birth_day: Option<i64>,
    pub blood_type: String,
    pub rating: Option<i64>,
    pub review: String,
    #[serde(default)]
    pub tags: Vec<String>,
    pub works: Vec<CharacterWorkLink>,
    pub relations: Vec<CharacterRelationItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WorkCharacterBrief {
    pub id: i64,
    pub name: String,
    pub name_cn: String,
    pub image_url: String,
    pub role_name: String,
    pub voice_actor: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpsertCharacterInput {
    pub id: Option<i64>,
    #[serde(default)]
    pub bgm_id: Option<i64>,
    #[serde(default)]
    pub anilist_id: Option<i64>,
    pub name: String,
    pub name_cn: Option<String>,
    pub image_url: Option<String>,
    pub summary: Option<String>,
    pub gender: Option<String>,
    pub birth_month: Option<i64>,
    pub birth_day: Option<i64>,
    pub blood_type: Option<String>,
    pub rating: Option<i64>,
    pub review: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpsertCharacterRelationInput {
    pub id: Option<i64>,
    pub source_character_id: i64,
    pub target_character_id: i64,
    pub relation_type: String,
    pub source_role: Option<String>,
    pub target_role: Option<String>,
    pub note: Option<String>,
    pub strength: Option<i64>,
}

pub fn list_characters_manage(sync_conn: &Connection) -> Result<Vec<CharacterManageItem>> {
    let mut items: Vec<CharacterManageItem> = Vec::new();
    let mut display_name_map: HashMap<i64, String> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, bgmId, name, COALESCE(nameCn, ''), COALESCE(imageUrl, ''),
                    COALESCE(summary, ''), COALESCE(gender, ''), birthMonth, birthDay,
                    COALESCE(bloodType, ''), rating, COALESCE(review, '')
             FROM characters
             ORDER BY CASE WHEN rating IS NOT NULL AND rating > 0 THEN 0 ELSE 1 END,
                      COALESCE(rating, 0) DESC,
                      id DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            let id: i64 = r.get(0)?;
            let name: String = r.get(2)?;
            let name_cn: String = r.get(3)?;
            Ok(CharacterManageItem {
                id,
                bgm_id: r.get(1)?,
                name,
                name_cn,
                image_url: r.get(4)?,
                summary: r.get(5)?,
                gender: r.get(6)?,
                birth_month: r.get(7)?,
                birth_day: r.get(8)?,
                blood_type: r.get(9)?,
                rating: r.get::<_, Option<i64>>(10)?.filter(|&v| v > 0),
                review: r.get(11)?,
                tags: Vec::new(),
                works: Vec::new(),
                relations: Vec::new(),
            })
        })?;
        for r in rows {
            let it = r?;
            let disp = if !it.name_cn.trim().is_empty() {
                it.name_cn.trim().to_string()
            } else {
                it.name.trim().to_string()
            };
            display_name_map.insert(it.id, disp);
            items.push(it);
        }
    }

    let mut works_by_char: HashMap<i64, Vec<CharacterWorkLink>> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT ac.characterId, ac.animeId, COALESCE(a.subjectType, 'anime'), a.title,
                    COALESCE(ac.roleName, ''), COALESCE(ac.voiceActor, '')
             FROM anime_characters ac
             JOIN animes a ON a.id = ac.animeId AND a.deletedAt IS NULL
             ORDER BY ac.sortOrder ASC, ac.animeId ASC",
        )?;
        let rows = stmt.query_map([], |r| {
            let subj: String = r.get(2)?;
            let kind = if matches!(subj.as_str(), "book" | "manga" | "novel") {
                "book".to_string()
            } else {
                "anime".to_string()
            };
            Ok((
                r.get::<_, i64>(0)?,
                CharacterWorkLink {
                    anime_id: r.get(1)?,
                    kind,
                    title: r.get(3)?,
                    role_name: r.get(4)?,
                    voice_actor: r.get(5)?,
                },
            ))
        })?;
        for r in rows {
            let (cid, link) = r?;
            works_by_char.entry(cid).or_default().push(link);
        }
    }

    let mut rels_by_char: HashMap<i64, Vec<CharacterRelationItem>> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT id, sourceCharacterId, targetCharacterId, COALESCE(relationType, '关联'),
                    COALESCE(sourceRole, ''), COALESCE(targetRole, ''), COALESCE(note, ''),
                    COALESCE(strength, 3)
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
                r.get::<_, String>(6)?,
                r.get::<_, i64>(7)?,
            ))
        })?;
        for r in rows {
            let (id, src, dst, rtype, srole, trole, note, strength) = r?;
            let src_name = display_name_map
                .get(&src)
                .cloned()
                .unwrap_or_else(|| format!("#{src}"));
            let dst_name = display_name_map
                .get(&dst)
                .cloned()
                .unwrap_or_else(|| format!("#{dst}"));
            let rel = CharacterRelationItem {
                id,
                source_character_id: src,
                target_character_id: dst,
                source_name: src_name,
                target_name: dst_name,
                relation_type: rtype,
                source_role: srole,
                target_role: trole,
                note,
                strength,
            };
            rels_by_char.entry(src).or_default().push(rel.clone());
            if dst != src {
                rels_by_char.entry(dst).or_default().push(rel);
            }
        }
    }

    let mut tags_by_char: HashMap<i64, Vec<String>> = HashMap::new();
    {
        let mut stmt = sync_conn.prepare(
            "SELECT ctl.characterId, ct.name
             FROM character_tag_links ctl
             JOIN character_tags ct ON ct.id = ctl.tagId
             ORDER BY ct.name COLLATE NOCASE ASC",
        )?;
        let rows = stmt.query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))?;
        for r in rows {
            let (cid, tname) = r?;
            let clean = tname.trim();
            if !clean.is_empty() {
                tags_by_char.entry(cid).or_default().push(clean.to_string());
            }
        }
    }

    for it in &mut items {
        if let Some(ts) = tags_by_char.remove(&it.id) {
            it.tags = ts;
        }
        if let Some(ws) = works_by_char.remove(&it.id) {
            it.works = ws;
        }
        if let Some(rs) = rels_by_char.remove(&it.id) {
            it.relations = rs;
        }
    }
    Ok(items)
}

pub(crate) fn work_character_counts(sync_conn: &Connection) -> Result<HashMap<i64, usize>> {
    let mut stmt = sync_conn.prepare(
        "SELECT ac.animeId, COUNT(*) FROM anime_characters ac
         JOIN characters c ON c.id = ac.characterId GROUP BY ac.animeId",
    )?;
    let rows = stmt.query_map([], |row| Ok((row.get(0)?, row.get(1)?)))?;
    Ok(rows.collect::<std::result::Result<_, _>>()?)
}

pub fn list_work_characters(sync_conn: &Connection, anime_id: i64) -> Result<Vec<WorkCharacterBrief>> {
    let mut stmt = sync_conn.prepare(
        "SELECT c.id, c.name, COALESCE(c.nameCn, ''), COALESCE(c.imageUrl, ''),
                COALESCE(ac.roleName, ''), COALESCE(ac.voiceActor, '')
         FROM anime_characters ac
         JOIN characters c ON c.id = ac.characterId
         WHERE ac.animeId = ?1
         ORDER BY ac.sortOrder ASC,
                  CASE COALESCE(ac.roleName, '') WHEN '主角' THEN 0 WHEN '主要角色' THEN 1 WHEN '女主' THEN 1 WHEN '男主' THEN 1 WHEN '配角' THEN 2 WHEN '暂定' THEN 4 ELSE 3 END,
                  c.id ASC",
    )?;
    let rows = stmt.query_map(params![anime_id], |r| {
        Ok(WorkCharacterBrief {
            id: r.get(0)?,
            name: r.get(1)?,
            name_cn: r.get(2)?,
            image_url: r.get(3)?,
            role_name: r.get(4)?,
            voice_actor: r.get(5)?,
        })
    })?;
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

pub fn set_character_tags(
    sync_conn: &mut Connection,
    character_id: i64,
    tags: &[String],
) -> Result<()> {
    let tx = sync_conn.savepoint()?;
    tx.execute(
        "DELETE FROM character_tag_links WHERE characterId = ?1",
        params![character_id],
    )?;
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);
    let mut seen = HashSet::new();
    for raw in tags {
        let clean = raw.trim().trim_start_matches('#').trim();
        if clean.is_empty() || !seen.insert(clean.to_lowercase()) {
            continue;
        }
        tx.execute(
            "INSERT OR IGNORE INTO character_tags (name, createdAt) VALUES (?1, ?2)",
            params![clean, now],
        )?;
        if let Some(tag_id) = tx
            .query_row(
                "SELECT id FROM character_tags WHERE name = ?1 LIMIT 1",
                params![clean],
                |r| r.get::<_, i64>(0),
            )
            .optional()?
        {
            tx.execute(
                "INSERT OR IGNORE INTO character_tag_links (characterId, tagId) VALUES (?1, ?2)",
                params![character_id, tag_id],
            )?;
        }
    }
    tx.commit()?;
    Ok(())
}

pub fn batch_delete_characters(sync_conn: &mut Connection, ids: &[i64]) -> Result<usize> {
    if ids.is_empty() {
        return Ok(0);
    }
    let tx = sync_conn.transaction()?;
    let mut deleted = 0usize;
    for &cid in ids {
        tx.execute("DELETE FROM anime_characters WHERE characterId = ?1", params![cid])?;
        tx.execute(
            "DELETE FROM character_relations WHERE sourceCharacterId = ?1 OR targetCharacterId = ?1",
            params![cid],
        )?;
        tx.execute("DELETE FROM character_tag_links WHERE characterId = ?1", params![cid])?;
        tx.execute("DELETE FROM character_group_characters WHERE characterId = ?1", params![cid])?;
        deleted += tx.execute("DELETE FROM characters WHERE id = ?1", params![cid])?;
    }
    tx.commit()?;
    Ok(deleted)
}

const CHARACTER_PROFILE_FIELDS: &[(&str, &str)] = &[
    ("name", "name"), ("name_cn", "nameCn"), ("image_url", "imageUrl"), ("summary", "summary"),
    ("gender", "gender"), ("birth_month", "birthMonth"), ("birth_day", "birthDay"),
    ("blood_type", "bloodType"), ("rating", "rating"), ("review", "review"),
    ("bgm_id", "bgmId"), ("anilist_id", "anilistId"),
];

pub(crate) fn character_id_by_bangumi(conn: &Connection, id: i64) -> Result<Option<i64>> {
    Ok(conn.query_row("SELECT id FROM characters WHERE bgmId = ?1", [id], |r| r.get(0)).optional()?)
}

pub(crate) fn read_character_fields(conn: &Connection, id: i64) -> Result<Value> {
    let columns = CHARACTER_PROFILE_FIELDS.iter().map(|(field, column)| format!("'{field}', {column}"))
        .collect::<Vec<_>>().join(", ");
    let json: String = conn.query_row(
        &format!("SELECT json_object({columns}) FROM characters WHERE id = ?1"), [id], |row| row.get(0),
    ).optional()?.ok_or_else(|| StudioError::InvalidInput(format!("找不到角色 #{id}")))?;
    Ok(serde_json::from_str(&json)?)
}

pub(crate) fn write_character_fields(conn: &Connection, id: i64, fields: &Value) -> Result<()> {
    let assignments = CHARACTER_PROFILE_FIELDS.iter().filter(|(field, _)| fields.get(*field).is_some())
        .map(|(field, column)| format!("{column} = json_extract(?1, '$.{field}')"))
        .collect::<Vec<_>>().join(", ");
    if assignments.is_empty() {
        return Ok(());
    }
    let count = conn.execute(
        &format!("UPDATE characters SET {assignments}, updatedAt = ?2 WHERE id = ?3"),
        params![fields.to_string(), Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true), id],
    )?;
    if count != 1 {
        return Err(StudioError::InvalidInput(format!("找不到角色 #{id}")));
    }
    Ok(())
}

pub fn upsert_character(sync_conn: &Connection, input: &UpsertCharacterInput) -> Result<i64> {
    save_character_profile(sync_conn, input, None)
}

pub(crate) fn save_character_profile(
    sync_conn: &Connection,
    input: &UpsertCharacterInput,
    submitted: Option<&Value>,
) -> Result<i64> {
    let raw_name = input.name.trim();
    let raw_name_cn = input.name_cn.as_deref().unwrap_or("").trim();
    let final_name = if !raw_name.is_empty() {
        raw_name
    } else if !raw_name_cn.is_empty() {
        raw_name_cn
    } else if input.id.is_some() && submitted.is_some_and(|fields| fields.get("name").is_none()) {
        ""
    } else {
        return Err(StudioError::InvalidInput("角色名称不能为空".into()));
    };
    let name_cn_opt = (!raw_name_cn.is_empty()).then_some(raw_name_cn);
    let image_opt = input
        .image_url
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let summary_opt = input
        .summary
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let gender_opt = input
        .gender
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let blood_opt = input
        .blood_type
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let review_opt = input
        .review
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let rating_opt = input.rating.filter(|&v| v > 0).map(|v| v.clamp(1, 100));
    let birth_month = input.birth_month.filter(|&m| (1..=12).contains(&m));
    let birth_day = input.birth_day.filter(|&d| (1..=31).contains(&d));
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);

    let bgm_id_opt = input.bgm_id.filter(|&v| v > 0);
    let anilist_id_opt = input.anilist_id.filter(|&v| v > 0);

    // 若未指定本地 id 但带 bgmId，先查找库中是否已有同 bgmId 角色，避免唯一索引冲突并自动补全缺失字段
    let resolved_id = if let Some(id) = input.id.filter(|&v| v > 0) {
        Some(id)
    } else if let Some(bid) = bgm_id_opt {
        character_id_by_bangumi(sync_conn, bid)?
    } else {
        None
    };

    if let Some(id) = resolved_id {
        if input.id.filter(|&v| v > 0).is_some() {
            let mut fields = serde_json::json!({
                "name": final_name, "name_cn": name_cn_opt, "image_url": image_opt,
                "summary": summary_opt, "gender": gender_opt, "birth_month": birth_month,
                "birth_day": birth_day, "blood_type": blood_opt, "rating": rating_opt,
                "review": review_opt, "bgm_id": bgm_id_opt, "anilist_id": anilist_id_opt,
            });
            let values = fields.as_object_mut().expect("角色字段使用 JSON 对象");
            values.retain(|key, value| {
                submitted.map_or(
                    !matches!(key.as_str(), "bgm_id" | "anilist_id") || !value.is_null(),
                    |input| input.get(key).is_some(),
                )
            });
            write_character_fields(sync_conn, id, &fields)?;
        } else {
            // 按 bgmId 幂等导入：仅补全空白字段，保留用户已有评分/评价/自定义信息
            sync_conn.execute(
                "UPDATE characters
                 SET name = CASE WHEN COALESCE(TRIM(name), '') = '' THEN ?1 ELSE name END,
                     nameCn = COALESCE(NULLIF(TRIM(nameCn), ''), ?2),
                     imageUrl = COALESCE(NULLIF(TRIM(imageUrl), ''), ?3),
                     summary = COALESCE(NULLIF(TRIM(summary), ''), ?4),
                     gender = COALESCE(NULLIF(TRIM(gender), ''), ?5),
                     birthMonth = COALESCE(birthMonth, ?6),
                     birthDay = COALESCE(birthDay, ?7),
                     bloodType = COALESCE(NULLIF(TRIM(bloodType), ''), ?8),
                     anilistId = COALESCE(anilistId, ?9),
                     updatedAt = ?10
                 WHERE id = ?11",
                params![
                    final_name,
                    name_cn_opt,
                    image_opt,
                    summary_opt,
                    gender_opt,
                    birth_month,
                    birth_day,
                    blood_opt,
                    anilist_id_opt,
                    now,
                    id
                ],
            )?;
        }
        Ok(id)
    } else {
        sync_conn.execute(
            "INSERT INTO characters
             (bgmId, anilistId, name, nameCn, imageUrl, summary, gender, birthMonth, birthDay, bloodType, rating, review, updatedAt)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
            params![
                bgm_id_opt,
                anilist_id_opt,
                final_name,
                name_cn_opt,
                image_opt,
                summary_opt,
                gender_opt,
                birth_month,
                birth_day,
                blood_opt,
                rating_opt,
                review_opt,
                now
            ],
        )?;
        Ok(sync_conn.last_insert_rowid())
    }
}

pub fn delete_character(sync_conn: &mut Connection, character_id: i64) -> Result<()> {
    let tx = sync_conn.savepoint()?;
    tx.execute(
        "DELETE FROM anime_characters WHERE characterId = ?1",
        params![character_id],
    )?;
    tx.execute(
        "DELETE FROM character_relations WHERE sourceCharacterId = ?1 OR targetCharacterId = ?1",
        params![character_id],
    )?;
    tx.execute(
        "DELETE FROM character_tag_links WHERE characterId = ?1",
        params![character_id],
    )?;
    tx.execute(
        "DELETE FROM character_group_characters WHERE characterId = ?1",
        params![character_id],
    )?;
    tx.execute("DELETE FROM characters WHERE id = ?1", params![character_id])?;
    tx.commit()?;
    Ok(())
}

pub fn link_character_work(
    sync_conn: &Connection,
    character_id: i64,
    anime_id: i64,
    role_name: Option<&str>,
    voice_actor: Option<&str>,
) -> Result<()> {
    link_character_work_with_propagation(sync_conn, character_id, anime_id, role_name, voice_actor, true)
}

pub fn link_character_work_with_propagation(
    sync_conn: &Connection,
    character_id: i64,
    anime_id: i64,
    role_name: Option<&str>,
    voice_actor: Option<&str>,
    propagate_provisional: bool,
) -> Result<()> {
    save_character_work_link(sync_conn, character_id, anime_id, role_name, voice_actor, propagate_provisional, false)
}

pub fn link_character_work_from_catalog(
    sync_conn: &Connection,
    character_id: i64,
    anime_id: i64,
    role_name: Option<&str>,
    voice_actor: Option<&str>,
) -> Result<()> {
    save_character_work_link(sync_conn, character_id, anime_id, role_name, voice_actor, true, true)
}

fn save_character_work_link(
    sync_conn: &Connection,
    character_id: i64,
    anime_id: i64,
    role_name: Option<&str>,
    voice_actor: Option<&str>,
    propagate_provisional: bool,
    preserve_empty_voice_actor: bool,
) -> Result<()> {
    let role = role_name
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let va = voice_actor
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let propagation_tx = if propagate_provisional && sync_conn.is_autocommit() {
        Some(sync_conn.unchecked_transaction()?)
    } else {
        None
    };
    sync_conn.execute(
        "INSERT INTO anime_characters (animeId, characterId, roleName, voiceActor, sortOrder)
         VALUES (?1, ?2, ?3, ?4, 0)
         ON CONFLICT(animeId, characterId) DO UPDATE SET
           roleName = excluded.roleName,
           voiceActor = CASE WHEN ?5 THEN COALESCE(excluded.voiceActor, anime_characters.voiceActor) ELSE excluded.voiceActor END",
        params![anime_id, character_id, role, va, preserve_empty_voice_actor],
    )?;
    if propagate_provisional {
        // 联动：将该角色的直接关联角色也自动关联到同一作品（仅补充未关联的，定位标记为「暂定」，绝不覆盖已有定位）
        sync_conn.execute(
            "INSERT OR IGNORE INTO anime_characters (animeId, characterId, roleName, voiceActor, sortOrder)
             SELECT ?1,
                    CASE WHEN cr.sourceCharacterId = ?2 THEN cr.targetCharacterId ELSE cr.sourceCharacterId END AS rel_cid,
                    '暂定',
                    NULL,
                    0
             FROM character_relations cr
             JOIN characters c ON c.id = (CASE WHEN cr.sourceCharacterId = ?2 THEN cr.targetCharacterId ELSE cr.sourceCharacterId END)
             WHERE (cr.sourceCharacterId = ?2 OR cr.targetCharacterId = ?2)
               AND (CASE WHEN cr.sourceCharacterId = ?2 THEN cr.targetCharacterId ELSE cr.sourceCharacterId END) != ?2",
            params![anime_id, character_id],
        )?;
    }
    if let Some(tx) = propagation_tx {
        tx.commit()?;
    }
    Ok(())
}

pub fn unlink_character_work(
    sync_conn: &Connection,
    character_id: i64,
    anime_id: i64,
) -> Result<()> {
    sync_conn.execute(
        "DELETE FROM anime_characters WHERE animeId = ?1 AND characterId = ?2",
        params![anime_id, character_id],
    )?;
    Ok(())
}

pub fn upsert_character_relation(
    sync_conn: &Connection,
    input: &UpsertCharacterRelationInput,
) -> Result<i64> {
    upsert_character_relation_with_propagation(sync_conn, input, true)
}

pub fn upsert_character_relation_with_propagation(
    sync_conn: &Connection,
    input: &UpsertCharacterRelationInput,
    propagate_provisional: bool,
) -> Result<i64> {
    if input.source_character_id == input.target_character_id {
        return Err(StudioError::InvalidInput("不能为同一个角色建立自我关系".into()));
    }
    let rel_type = input.relation_type.trim();
    let final_type = if rel_type.is_empty() { "关联" } else { rel_type };
    let src_role = input
        .source_role
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let dst_role = input
        .target_role
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let note = input
        .note
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let strength = input.strength.unwrap_or(3).clamp(1, 5);
    let now = Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Millis, true);

    let propagation_tx = if propagate_provisional && sync_conn.is_autocommit() {
        Some(sync_conn.unchecked_transaction()?)
    } else {
        None
    };
    let rel_id = if let Some(id) = input.id.filter(|&v| v > 0) {
        sync_conn.execute(
            "UPDATE character_relations
             SET sourceCharacterId = ?1, targetCharacterId = ?2, relationType = ?3,
                 sourceRole = ?4, targetRole = ?5, note = ?6, strength = ?7, updatedAt = ?8
             WHERE id = ?9",
            params![
                input.source_character_id,
                input.target_character_id,
                final_type,
                src_role,
                dst_role,
                note,
                strength,
                now,
                id
            ],
        )?;
        id
    } else {
        sync_conn.execute(
            "INSERT INTO character_relations
             (sourceCharacterId, targetCharacterId, relationType, sourceRole, targetRole, note, strength, createdAt, updatedAt)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![
                input.source_character_id,
                input.target_character_id,
                final_type,
                src_role,
                dst_role,
                note,
                strength,
                now,
                now
            ],
        )?;
        sync_conn.last_insert_rowid()
    };

    if propagate_provisional {
        // 双向联动：建立角色关系时，若一方已绑定作品，自动将另一方以「暂定」定位补充关联到该作品（不覆盖已有绑定）
        for (from_cid, to_cid) in [
            (input.source_character_id, input.target_character_id),
            (input.target_character_id, input.source_character_id),
        ] {
            sync_conn.execute(
                "INSERT OR IGNORE INTO anime_characters (animeId, characterId, roleName, voiceActor, sortOrder)
                 SELECT ac.animeId, ?2, '暂定', NULL, 0
                 FROM anime_characters ac
                 JOIN animes a ON a.id = ac.animeId AND a.deletedAt IS NULL
                 WHERE ac.characterId = ?1",
                params![from_cid, to_cid],
            )?;
        }
    }

    if let Some(tx) = propagation_tx {
        tx.commit()?;
    }
    Ok(rel_id)
}

pub fn delete_character_relation(sync_conn: &Connection, relation_id: i64) -> Result<()> {
    sync_conn.execute(
        "DELETE FROM character_relations WHERE id = ?1",
        params![relation_id],
    )?;
    Ok(())
}
