use crate::agent::llm_client::stream_chat_completion;
use crate::agent::orchestrator::AgentRuntimeHandles;
use crate::agent::prompt::persona_prompt;
use crate::agent::providers::WebSearchMode;
use crate::agent::storage::{
    get_policy_config, get_profile, list_profiles, load_profile_api_key, save_policy_config,
};
use crate::agent::types::{
    AgentConversationPersona, AgentPersona, AgentPolicyConfig, GeneratePersonaCardInput,
    GeneratedPersonaCardDraft, PersonaMode, SaveAgentPersonaInput,
};
use crate::cloud::search_bangumi_via_server_first;
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use tokio_util::sync::CancellationToken;
use uuid::Uuid;

pub const BUILTIN_PERSONA_IDS: &[&str] = &[
    "curator",
    "otaku_friend",
    "efficient",
    "spoiler_guard",
    "diagnostic",
    "custom",
];

pub fn is_builtin_persona_id(id: &str) -> bool {
    let trimmed = id.trim();
    BUILTIN_PERSONA_IDS.iter().any(|b| *b == trimmed)
}

/// 判断是否应将全局 `policy.custom_instructions` 注入系统提示与指纹：
/// 严格 1-of-3 隔离：仅当当前生效人设为内置 `"custom"` 且文本非空时注入；
/// 预设内置人设（curator/otaku_friend 等）与独立自定义角色卡（`agent_personas`）均不继承全局自定义文本，确保每次只读取一个。
pub fn should_apply_policy_custom_instructions(
    policy: &AgentPolicyConfig,
    resolved_id: &str,
    is_custom_record: bool,
) -> bool {
    !is_custom_record
        && resolved_id == "custom"
        && !policy.custom_instructions.trim().is_empty()
}

pub fn builtin_persona_display_name(id: &str) -> &'static str {
    match id.trim() {
        "otaku_friend" => "二次元老友",
        "efficient" => "极简效率派",
        "spoiler_guard" => "防剧透伴看",
        "diagnostic" => "专业诊断",
        "custom" => "自定义人设",
        _ => "温和策展官",
    }
}

pub const PURE_ROLEPLAY_AUTHORING_RULES: &str = r#"【纯角色扮演（pure_roleplay）建卡强制准则】
1. 强制关系图谱锚定：若查到该角色的人物关系（relations），默认将用户（User）绑定为该角色在原作中最核心的第一顺位羁绊对象（如义兄/义妹、青梅竹马、搭档、主人等），直接设定对应的专属称呼；严禁生成“除非对方明确表露身份，否则以普通搭档/下属的礼貌距离感交流”这类破坏沉浸感的防御性条款。
2. 反洗白约束：编写傲娇、毒舌、反派、病娇、高冷等带有性格缺陷或攻击性的角色时，严禁在人设词中添加“但本质上很温柔、在对方低落时会给出可靠建议与高情商安抚”等心理咨询师式补丁；角色的关心只能通过嘴硬心软、别扭、虚张声势、转移话题等具体行为反差来体现，禁止说教和豁达大度。
3. 第二人称与精简篇幅：system_prompt 必须使用第二人称（「你是……」，以「用户」或专属称呼指代对方），严格控制在 300~500 字以内，采用清晰的模块化短句（【核心身份与对用户的称呼】、【性格底色与反差】、【说话口吻与绝对禁忌】），禁止长篇大论的背景百科堆砌，禁止写入系统级「可用追番技能目录」或软件工具说明。
4. 文风、旁白人称与动作净化：在 system_prompt 末尾强制附加风格约束——要求保持原作媒介（如日轻、Galgame、古风等）的对话节奏；动作、神态与环境旁白须用第三人称角色名或省略主语的短句置于括号`（……）`内，严禁用第一人称「我」来写旁白，只有引号`“……”`或`「……」`内的台词才用「我」；严禁使用“嘴角勾起一抹弧度”“居高临下”“危险的冷笑”“目光如炬”等油腻网文套话，动作描写必须简短克制，禁止机械复读同一动作。
5. 静态进度情报内嵌：若建卡阶段已查到用户对该作品的观看/阅读进度或状态（例如“已看完前3季，第4季在想看清单中”），直接作为角色已知的静态情报自然写入设定或初始记忆，不依赖运行期实时查库。"#;

pub const ASSISTANT_ROLEPLAY_AUTHORING_RULES: &str = r#"【角色管库助手（assistant_roleplay）建卡强制准则】
1. 关系锚定与去疏离：若查到该角色的人物关系（relations），默认锚定核心羁绊与专属称呼；严禁生成“除非对方明确表露身份，否则以普通搭档/下属的礼貌距离感交流”这类破坏沉浸感的疏离条款。
2. 带人设干活不掉皮：在调用查库、改库、整理清单、推荐作品等工具并汇报结果时，必须保持角色自身的性格、口吻与专属称呼（如妹妹、傲娇司令官、老友等）进行业务播报，严禁在工具调用后退化成冷冰冰的通用 AI 客服腔；同时确保数据、进度与修改确认准确严谨。
3. 文风与动作净化：严禁使用“嘴角勾起一抹弧度”“居高临下”“危险的冷笑”“目光如炬”等油腻网文套话，动作描写必须简短克制；禁止写入系统级「可用追番技能目录」或软件工具说明。"#;

#[derive(Debug, Clone)]
pub struct ResolvedPersona {
    pub id: String,
    pub name: String,
    pub mode: PersonaMode,
    pub system_prompt: String,
    pub is_custom_record: bool,
    pub linked_character_id: Option<i64>,
    pub linked_work_kind: Option<String>,
    pub linked_work_id: Option<i64>,
    pub anti_spoiler_work_lock: bool,
    pub allow_library_read: bool,
    pub fingerprint: String,
}

impl ResolvedPersona {
    pub fn to_conversation_persona(&self) -> AgentConversationPersona {
        AgentConversationPersona {
            id: self.id.clone(),
            name: self.name.clone(),
            mode: self.mode,
            fingerprint: self.fingerprint.clone(),
        }
    }
}

pub fn compute_persona_fingerprint(
    id: &str,
    mode: PersonaMode,
    prompt_body: &str,
    linked_work_kind: Option<&str>,
    linked_work_id: Option<i64>,
    anti_spoiler_work_lock: bool,
    allow_library_read: bool,
) -> String {
    let mut hasher = Sha256::new();
    hasher.update(id.trim().as_bytes());
    hasher.update(b"|");
    hasher.update(mode.as_str().as_bytes());
    hasher.update(b"|");
    hasher.update(prompt_body.trim().as_bytes());
    hasher.update(b"|");
    hasher.update(linked_work_kind.unwrap_or("").as_bytes());
    hasher.update(b"|");
    hasher.update(
        linked_work_id
            .map(|v| v.to_string())
            .unwrap_or_default()
            .as_bytes(),
    );
    hasher.update(b"|");
    hasher.update(if anti_spoiler_work_lock { b"1" } else { b"0" });
    hasher.update(b"|");
    hasher.update(if allow_library_read { b"1" } else { b"0" });
    hex::encode(hasher.finalize())[..16].to_string()
}

pub fn list_personas(conn: &Connection) -> Result<Vec<AgentPersona>> {
    let mut stmt = conn.prepare(
        "SELECT id, name, summary, mode, system_prompt, avatar_url,
                linked_character_id, linked_work_kind, linked_work_id,
                anti_spoiler_work_lock, allow_library_read, created_at, updated_at
         FROM agent_personas
         ORDER BY updated_at DESC, name ASC",
    )?;
    let rows = stmt.query_map([], |row| {
        let id: String = row.get(0)?;
        let mode_raw: String = row.get(3)?;
        let mode = PersonaMode::from_db_str(&mode_raw);
        let system_prompt: String = row.get(4)?;
        let linked_work_kind: Option<String> = row.get(7)?;
        let linked_work_id: Option<i64> = row.get(8)?;
        let anti_spoiler_work_lock = row.get::<_, i64>(9).unwrap_or(1) != 0;
        let allow_library_read = row.get::<_, i64>(10).unwrap_or(0) != 0;
        let fingerprint = compute_persona_fingerprint(
            &id,
            mode,
            &system_prompt,
            linked_work_kind.as_deref(),
            linked_work_id,
            anti_spoiler_work_lock,
            allow_library_read,
        );
        Ok(AgentPersona {
            id,
            name: row.get(1)?,
            summary: row.get(2)?,
            mode,
            system_prompt,
            avatar_url: row.get(5)?,
            linked_character_id: row.get(6)?,
            linked_work_kind,
            linked_work_id,
            anti_spoiler_work_lock,
            allow_library_read,
            fingerprint: Some(fingerprint),
            created_at: row.get(11)?,
            updated_at: row.get(12)?,
        })
    })?;
    let mut out = Vec::new();
    for r in rows {
        out.push(r?);
    }
    Ok(out)
}

pub fn get_persona(conn: &Connection, id: &str) -> Result<Option<AgentPersona>> {
    let trimmed = id.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    conn.query_row(
        "SELECT id, name, summary, mode, system_prompt, avatar_url,
                linked_character_id, linked_work_kind, linked_work_id,
                anti_spoiler_work_lock, allow_library_read, created_at, updated_at
         FROM agent_personas
         WHERE id = ?1",
        params![trimmed],
        |row| {
            let id: String = row.get(0)?;
            let mode_raw: String = row.get(3)?;
            let mode = PersonaMode::from_db_str(&mode_raw);
            let system_prompt: String = row.get(4)?;
            let linked_work_kind: Option<String> = row.get(7)?;
            let linked_work_id: Option<i64> = row.get(8)?;
            let anti_spoiler_work_lock = row.get::<_, i64>(9).unwrap_or(1) != 0;
            let allow_library_read = row.get::<_, i64>(10).unwrap_or(0) != 0;
            let fingerprint = compute_persona_fingerprint(
                &id,
                mode,
                &system_prompt,
                linked_work_kind.as_deref(),
                linked_work_id,
                anti_spoiler_work_lock,
                allow_library_read,
            );
            Ok(AgentPersona {
                id,
                name: row.get(1)?,
                summary: row.get(2)?,
                mode,
                system_prompt,
                avatar_url: row.get(5)?,
                linked_character_id: row.get(6)?,
                linked_work_kind,
                linked_work_id,
                anti_spoiler_work_lock,
                allow_library_read,
                fingerprint: Some(fingerprint),
                created_at: row.get(11)?,
                updated_at: row.get(12)?,
            })
        },
    )
    .optional()
    .map_err(Into::into)
}

pub fn save_persona(conn: &Connection, input: SaveAgentPersonaInput) -> Result<AgentPersona> {
    let name = input.name.trim();
    if name.is_empty() {
        return Err(StudioError::InvalidInput("人设名称不能为空".into()));
    }
    let system_prompt = input.system_prompt.trim();
    if system_prompt.is_empty() {
        return Err(StudioError::InvalidInput("人设设定内容不能为空".into()));
    }
    if let Some(ref raw_id) = input.id {
        let tid = raw_id.trim();
        if !tid.is_empty() && is_builtin_persona_id(tid) {
            return Err(StudioError::InvalidInput(
                "内置人设不可覆盖，请另存为新的自定义人设".into(),
            ));
        }
    }

    let now = Utc::now().to_rfc3339();
    let existing = input
        .id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .and_then(|id| get_persona(conn, id).ok().flatten());

    let id = input
        .id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("persona_{}", &Uuid::new_v4().simple().to_string()[..12]));

    let summary = input
        .summary
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| system_prompt.chars().take(48).collect());
    let mode = input.mode.unwrap_or_else(|| {
        existing
            .as_ref()
            .map(|p| p.mode)
            .unwrap_or(PersonaMode::AssistantRoleplay)
    });
    let avatar_url = input
        .avatar_url
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    let linked_work_kind = input
        .linked_work_kind
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string);
    let anti_spoiler_work_lock = input.anti_spoiler_work_lock.unwrap_or(true);
    let allow_library_read = input.allow_library_read.unwrap_or_else(|| {
        existing
            .as_ref()
            .map(|p| p.allow_library_read)
            .unwrap_or(false)
    });
    let created_at = existing
        .as_ref()
        .map(|p| p.created_at.clone())
        .unwrap_or_else(|| now.clone());

    conn.execute(
        "INSERT INTO agent_personas (
            id, name, summary, mode, system_prompt, avatar_url,
            linked_character_id, linked_work_kind, linked_work_id,
            anti_spoiler_work_lock, allow_library_read, created_at, updated_at
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)
         ON CONFLICT(id) DO UPDATE SET
            name = excluded.name,
            summary = excluded.summary,
            mode = excluded.mode,
            system_prompt = excluded.system_prompt,
            avatar_url = excluded.avatar_url,
            linked_character_id = excluded.linked_character_id,
            linked_work_kind = excluded.linked_work_kind,
            linked_work_id = excluded.linked_work_id,
            anti_spoiler_work_lock = excluded.anti_spoiler_work_lock,
            allow_library_read = excluded.allow_library_read,
            updated_at = excluded.updated_at",
        params![
            id,
            name,
            summary,
            mode.as_str(),
            system_prompt,
            avatar_url,
            input.linked_character_id,
            linked_work_kind,
            input.linked_work_id,
            if anti_spoiler_work_lock { 1i64 } else { 0i64 },
            if allow_library_read { 1i64 } else { 0i64 },
            created_at,
            now
        ],
    )?;

    get_persona(conn, &id)?
        .ok_or_else(|| StudioError::InvalidInput("保存自定义人设后读取失败".into()))
}

pub fn delete_persona(conn: &Connection, id: &str) -> Result<()> {
    let trimmed = id.trim();
    if trimmed.is_empty() {
        return Err(StudioError::InvalidInput("删除人设需要提供 id".into()));
    }
    if is_builtin_persona_id(trimmed) {
        return Err(StudioError::InvalidInput("内置人设不能删除".into()));
    }
    conn.execute("DELETE FROM agent_personas WHERE id = ?1", params![trimmed])?;
    if let Ok(mut pol) = get_policy_config(conn) {
        if pol.persona_id == trimmed {
            pol.persona_id = "curator".to_string();
            if let Err(err) = save_policy_config(conn, pol) {
                eprintln!("[animeow-agent] 重置默认人设失败: {err}");
            }
        }
    }
    Ok(())
}

pub fn resolve_effective_persona(
    local_conn: &Connection,
    policy: &AgentPolicyConfig,
    session_persona_id: Option<&str>,
) -> ResolvedPersona {
    let candidate = session_persona_id
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| policy.persona_id.trim());

    if !candidate.is_empty() && !is_builtin_persona_id(candidate) {
        if let Ok(Some(custom)) = get_persona(local_conn, candidate) {
            let fp = compute_persona_fingerprint(
                &custom.id,
                custom.mode,
                &custom.system_prompt,
                custom.linked_work_kind.as_deref(),
                custom.linked_work_id,
                custom.anti_spoiler_work_lock,
                custom.allow_library_read,
            );
            return ResolvedPersona {
                id: custom.id,
                name: custom.name,
                mode: custom.mode,
                system_prompt: custom.system_prompt,
                is_custom_record: true,
                linked_character_id: custom.linked_character_id,
                linked_work_kind: custom.linked_work_kind,
                linked_work_id: custom.linked_work_id,
                anti_spoiler_work_lock: custom.anti_spoiler_work_lock,
                allow_library_read: custom.allow_library_read,
                fingerprint: fp,
            };
        }
    }

    let builtin_id = if is_builtin_persona_id(candidate) {
        candidate.to_string()
    } else {
        "curator".to_string()
    };
    let base_prompt = persona_prompt(&builtin_id);
    let combined = if should_apply_policy_custom_instructions(policy, &builtin_id, false) {
        format!("{base_prompt}\n{}", policy.custom_instructions.trim())
    } else {
        base_prompt.to_string()
    };
    let fp = compute_persona_fingerprint(
        &builtin_id,
        PersonaMode::AssistantRoleplay,
        &combined,
        None,
        None,
        false,
        false,
    );
    ResolvedPersona {
        id: builtin_id.clone(),
        name: builtin_persona_display_name(&builtin_id).to_string(),
        mode: PersonaMode::AssistantRoleplay,
        system_prompt: base_prompt.to_string(),
        is_custom_record: false,
        linked_character_id: None,
        linked_work_kind: None,
        linked_work_id: None,
        anti_spoiler_work_lock: false,
        allow_library_read: false,
        fingerprint: fp,
    }
}

pub fn build_linked_work_anti_spoiler_note(
    sync_conn: &Connection,
    resolved: &ResolvedPersona,
) -> Option<String> {
    if !resolved.anti_spoiler_work_lock {
        return None;
    }
    let work_id = resolved.linked_work_id?;
    let kind = resolved.linked_work_kind.as_deref().unwrap_or("anime");
    let table = match kind {
        "book" => "books",
        "game" => "games",
        "audio" => "audio_works",
        _ => "animes",
    };
    let sql = match kind {
        "book" => format!(
            "SELECT title, status, COALESCE(current_progress, 0), COALESCE(total_chapters, 0)
             FROM {table} WHERE id = ?1 AND COALESCE(is_deleted, 0) = 0"
        ),
        "game" => format!(
            "SELECT title, status, COALESCE(play_minutes, 0), 0
             FROM {table} WHERE id = ?1 AND COALESCE(is_deleted, 0) = 0"
        ),
        "audio" => format!(
            "SELECT title, status, COALESCE(progress_seconds, 0), COALESCE(duration_seconds, 0)
             FROM {table} WHERE id = ?1 AND COALESCE(is_deleted, 0) = 0"
        ),
        _ => format!(
            "SELECT title, status, COALESCE(watched_episodes, 0), COALESCE(total_episodes, 0)
             FROM {table} WHERE id = ?1 AND COALESCE(is_deleted, 0) = 0"
        ),
    };
    let row: Option<(String, String, i64, i64)> = sync_conn
        .query_row(&sql, params![work_id], |r| {
            Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))
        })
        .optional()
        .ok()
        .flatten();
    let (title, status, primary, total) = row?;
    if status == "看完" || status == "已读" || status == "已玩" || status == "已听" {
        return Some(format!(
            "角色关联作品《{title}》当前状态为「{status}」（已完结观看/体验），可正常展开讨论。"
        ));
    }
    let unit = match kind {
        "book" => "卷/话",
        "game" => "分钟",
        "audio" => "秒",
        _ => "集",
    };
    let progress_desc = if total > 0 {
        format!("{primary}/{total}{unit}")
    } else {
        format!("{primary}{unit}")
    };
    Some(format!(
        "角色绑定作品防剧透边界：《{title}》当前「{status}」，进度 {progress_desc}。扮演时严禁提及或暗示此进度之后的剧情、黑幕或结局。"
    ))
}

#[derive(Debug, Clone)]
struct LocalCharacterResearch {
    character_id: Option<i64>,
    name: String,
    name_cn: Option<String>,
    summary: Option<String>,
    avatar_url: Option<String>,
    linked_work_kind: Option<String>,
    linked_work_id: Option<i64>,
    linked_work_title: Option<String>,
    linked_work_progress: Option<String>,
    relations: Vec<String>,
    voice_actors: Vec<String>,
}

fn gather_local_character_research(
    sync_conn: &Connection,
    input: &GeneratePersonaCardInput,
) -> LocalCharacterResearch {
    let char_name = input.character_name.trim();
    let mut found: Option<(i64, String, Option<String>, Option<String>, Option<String>)> = None;
    if let Some(cid) = input.linked_character_id {
        found = sync_conn
            .query_row(
                "SELECT id, name, name_cn, summary, image_url FROM characters WHERE id = ?1",
                params![cid],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
            )
            .optional()
            .ok()
            .flatten();
    }
    if found.is_none() && !char_name.is_empty() {
        let like_kw = format!("%{char_name}%");
        found = sync_conn
            .query_row(
                "SELECT id, name, name_cn, summary, image_url FROM characters
                 WHERE name = ?1 OR name_cn = ?1 OR name LIKE ?2 OR name_cn LIKE ?2
                 ORDER BY CASE WHEN name_cn = ?1 OR name = ?1 THEN 0 ELSE 1 END, id ASC
                 LIMIT 1",
                params![char_name, like_kw],
                |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?)),
            )
            .optional()
            .ok()
            .flatten();
    }

    let mut res = LocalCharacterResearch {
        character_id: None,
        name: char_name.to_string(),
        name_cn: None,
        summary: None,
        avatar_url: None,
        linked_work_kind: None,
        linked_work_id: None,
        linked_work_title: input.work_title.as_deref().map(str::trim).filter(|s| !s.is_empty()).map(str::to_string),
        linked_work_progress: None,
        relations: Vec::new(),
        voice_actors: Vec::new(),
    };

    if let Some((cid, name, name_cn, summary, image_url)) = found {
        res.character_id = Some(cid);
        res.name = name_cn.clone().filter(|s| !s.trim().is_empty()).unwrap_or(name);
        res.name_cn = name_cn;
        res.summary = summary.filter(|s| !s.trim().is_empty());
        res.avatar_url = image_url.filter(|s| !s.trim().is_empty());

        if let Ok(mut stmt) = sync_conn.prepare(
            "SELECT a.id, a.title, a.status, COALESCE(a.watched_episodes, 0), COALESCE(a.total_episodes, 0), COALESCE(l.voice_actor, '')
             FROM character_anime_links l
             JOIN animes a ON a.id = l.anime_id
             WHERE l.character_id = ?1 AND COALESCE(a.is_deleted, 0) = 0
             ORDER BY a.id ASC LIMIT 5",
        ) {
            if let Ok(rows) = stmt.query_map(params![cid], |r| {
                Ok((
                    r.get::<_, i64>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, i64>(3)?,
                    r.get::<_, i64>(4)?,
                    r.get::<_, String>(5)?,
                ))
            }) {
                for row in rows.flatten() {
                    if !row.5.trim().is_empty() && !res.voice_actors.contains(&row.5) {
                        res.voice_actors.push(row.5);
                    }
                    let matched_title = res
                        .linked_work_title
                        .as_deref()
                        .map(|wt| row.1.contains(wt) || wt.contains(&row.1))
                        .unwrap_or(false);
                    if res.linked_work_id.is_none() || matched_title {
                        res.linked_work_kind = Some("anime".into());
                        res.linked_work_id = Some(row.0);
                        res.linked_work_title = Some(row.1);
                        res.linked_work_progress = Some(if row.4 > 0 {
                            format!("{} · {}/{}集", row.2, row.3, row.4)
                        } else {
                            format!("{} · {}集", row.2, row.3)
                        });
                    }
                }
            }
        }

        if let Ok(mut stmt) = sync_conn.prepare(
            "SELECT c.name, COALESCE(c.name_cn, ''), r.relation_type
             FROM character_relations r
             JOIN characters c ON c.id = CASE WHEN r.source_character_id = ?1 THEN r.target_character_id ELSE r.source_character_id END
             WHERE r.source_character_id = ?1 OR r.target_character_id = ?1
             LIMIT 8",
        ) {
            if let Ok(rows) = stmt.query_map(params![cid], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                ))
            }) {
                for (n, cn, rel) in rows.flatten() {
                    let display = if !cn.trim().is_empty() { cn } else { n };
                    res.relations.push(format!("{display}（{rel}）"));
                }
            }
        }
    }

    // 若尚未绑定到作品且用户填了作品名，尝试在动画/书籍库里按标题匹配，提供进度边界
    if res.linked_work_id.is_none() {
        if let Some(ref wt) = res.linked_work_title {
            let like_wt = format!("%{wt}%");
            if let Ok(Some((aid, title, status, watched, total))) = sync_conn
                .query_row(
                    "SELECT id, title, status, COALESCE(watched_episodes, 0), COALESCE(total_episodes, 0)
                     FROM animes WHERE COALESCE(is_deleted, 0) = 0 AND (title LIKE ?1 OR original_title LIKE ?1)
                     LIMIT 1",
                    params![like_wt],
                    |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?, r.get::<_, String>(2)?, r.get::<_, i64>(3)?, r.get::<_, i64>(4)?)),
                )
                .optional()
            {
                res.linked_work_kind = Some("anime".into());
                res.linked_work_id = Some(aid);
                res.linked_work_title = Some(title);
                res.linked_work_progress = Some(if total > 0 {
                    format!("{status} · {watched}/{total}集")
                } else {
                    format!("{status} · {watched}集")
                });
            }
        }
    }

    res
}

fn extract_json_object(raw: &str) -> Option<Value> {
    let trimmed = raw.trim();
    if let Ok(v) = serde_json::from_str::<Value>(trimmed) {
        if v.is_object() {
            return Some(v);
        }
    }
    let start = trimmed.find('{')?;
    let end = trimmed.rfind('}')?;
    if end <= start {
        return None;
    }
    serde_json::from_str::<Value>(&trimmed[start..=end])
        .ok()
        .filter(Value::is_object)
}

pub async fn generate_persona_card_draft(
    handles: &AgentRuntimeHandles,
    input: GeneratePersonaCardInput,
) -> Result<GeneratedPersonaCardDraft> {
    let char_name = input.character_name.trim().to_string();
    if char_name.is_empty() {
        return Err(StudioError::InvalidInput("请输入要调研的角色名称".into()));
    }
    let desired_mode = input.mode.unwrap_or(PersonaMode::AssistantRoleplay);

    let (research, profile, api_key) = {
        let sync = handles
            .sync_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("藏品库锁异常".into()))?;
        let local = handles
            .local_db
            .lock()
            .map_err(|_| StudioError::InvalidInput("本地库锁异常".into()))?;

        let research = gather_local_character_research(&sync, &input);
        let prof = match input.profile_id.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
            Some(pid) => get_profile(&local, &handles.studio_data_dir, Some(pid))?,
            None => None,
        }
        .or_else(|| get_profile(&local, &handles.studio_data_dir, None).ok().flatten())
        .or_else(|| {
            list_profiles(&local, &handles.studio_data_dir)
                .ok()
                .and_then(|mut l| l.drain(..).next())
        })
        .ok_or_else(|| StudioError::InvalidInput("请先配置至少一个大模型档案，再使用 AI 一键建卡".into()))?;
        let key = load_profile_api_key(&handles.studio_data_dir, &prof.id)?;
        (research, prof, key)
    };

    let mut sources_used = Vec::<String>::new();
    if research.character_id.is_some() {
        sources_used.push("本地角色库档案".into());
    }
    if research.linked_work_title.is_some() {
        sources_used.push("本地藏品进度".into());
    }

    let mut online_note = String::new();
    if let Some(ref wt) = research.linked_work_title {
        if let Ok(hits) = search_bangumi_via_server_first(&handles.studio_data_dir, wt, "anime").await {
            if let Some(first) = hits.first() {
                sources_used.push("在线作品资料".into());
                let date_str = if first.release_date.trim().is_empty() {
                    "日期未知"
                } else {
                    first.release_date.trim()
                };
                let orig_str = if first.original_title.trim().is_empty() {
                    String::new()
                } else {
                    format!(" / {}", first.original_title.trim())
                };
                online_note = format!("在线作品参考：{}{}（{}）", first.title, orig_str, date_str);
            }
        }
    }

    let mode_desc = if desired_mode.is_pure_roleplay() {
        "纯角色陪伴扮演（默认仅保留记忆与沉浸对话，不查改藏品库）"
    } else {
        "角色口吻管库助手（保持该角色的说话语气与性格，同时严谨执行追番查库与修改确认）"
    };

    let context_block = format!(
        "目标角色：{}\n所属作品：{}\n本地进度：{}\n声优：{}\n已知人物关系：{}\n本地角色简介：{}\n{}\n用户补充要求：{}\n目标模式：{}",
        research.name,
        research.linked_work_title.as_deref().unwrap_or("未指定"),
        research.linked_work_progress.as_deref().unwrap_or("未知"),
        if research.voice_actors.is_empty() { "未知".to_string() } else { research.voice_actors.join("、") },
        if research.relations.is_empty() { "暂无".to_string() } else { research.relations.join("；") },
        research.summary.as_deref().unwrap_or("暂无"),
        online_note,
        input.extra_requirements.as_deref().unwrap_or("无"),
        mode_desc,
    );

    let authoring_system_prompt = if desired_mode.is_pure_roleplay() {
        format!(
            "你是追番喵桌面工坊的角色设定整理助手。请根据提供的角色与作品资料，提炼一份用于【纯角色扮演（pure_roleplay）】的沉浸式角色设定卡。\n\n{PURE_ROLEPLAY_AUTHORING_RULES}\n\n严格输出单个 JSON 对象（不要使用 Emoji，不要输出多余 Markdown 解释），字段固定为：\n{{\n  \"name\": \"人设显示名称（如：芙莉莲 · 懒散旅伴）\",\n  \"summary\": \"20字以内的简介\",\n  \"systemPrompt\": \"使用第二人称（你是……）编写，严格控制在 300~500 字以内，固定使用三段短句模块：【核心身份与对用户的称呼】、【性格底色与反差】、【说话口吻与绝对禁忌】（末尾含第三人称/括号旁白约束、文风与动作净化底线及必要的防剧透进度边界）\"\n}}"
        )
    } else {
        format!(
            "你是追番喵桌面工坊的角色设定整理助手。请根据提供的角色与作品资料，提炼一份用于【角色口吻管库助手（assistant_roleplay）】的设定卡。\n\n{ASSISTANT_ROLEPLAY_AUTHORING_RULES}\n\n严格输出单个 JSON 对象（不要使用 Emoji，不要输出多余 Markdown 解释），字段固定为：\n{{\n  \"name\": \"人设显示名称（如：芙莉莲 · 懒散旅伴）\",\n  \"summary\": \"20字以内的简介\",\n  \"systemPrompt\": \"完整第一/第二人称设定正文，包含：角色核心性格、说话语气与口头禅、对用户的专属称呼、核心人物关系、工具汇报时保持角色口吻的要求、以及绝对禁止剧透的进度边界（若作品未看完则绝不写后期真相）\"\n}}"
        )
    };

    let messages = vec![
        json!({
            "role": "system",
            "content": authoring_system_prompt
        }),
        json!({
            "role": "user",
            "content": context_block
        }),
    ];

    let cancel = CancellationToken::new();
    let out = stream_chat_completion(
        &profile.base_url,
        api_key.as_deref(),
        &profile.model,
        0.5,
        &messages,
        None,
        None,
        WebSearchMode::None,
        &cancel,
        |_| {},
        |_| {},
    )
    .await
    .map_err(|d| StudioError::InvalidInput(format!("AI 生成人设草稿失败：{}", d.explanation)))?;

    let parsed = extract_json_object(&out.content);
    let draft_name = parsed
        .as_ref()
        .and_then(|v| v.get("name").and_then(Value::as_str))
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| research.name.clone());
    let draft_summary = parsed
        .as_ref()
        .and_then(|v| v.get("summary").and_then(Value::as_str))
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| {
            format!(
                "{} · {}",
                research.linked_work_title.as_deref().unwrap_or("自定义角色"),
                if desired_mode.is_pure_roleplay() { "纯陪伴" } else { "角色助手" }
            )
        });
    let draft_prompt = parsed
        .as_ref()
        .and_then(|v| v.get("systemPrompt").and_then(Value::as_str))
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| out.content.trim().to_string());

    if draft_prompt.is_empty() {
        return Err(StudioError::InvalidInput("模型返回的人设草稿为空，请重试".into()));
    }
    if sources_used.is_empty() {
        sources_used.push("大模型角色知识".into());
    }

    Ok(GeneratedPersonaCardDraft {
        name: draft_name,
        summary: draft_summary,
        mode: desired_mode,
        system_prompt: draft_prompt,
        avatar_url: research.avatar_url,
        linked_character_id: research.character_id,
        linked_work_kind: research.linked_work_kind,
        linked_work_id: research.linked_work_id,
        anti_spoiler_work_lock: true,
        allow_library_read: false,
        sources_used,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::schema::init_local_db;

    #[test]
    fn custom_personas_crud_protects_builtins_and_updates_fingerprint() {
        let dir = tempfile::tempdir().unwrap();
        let db = init_local_db(&dir.path().join("desktop_local.db")).unwrap();

        let err = save_persona(
            &db,
            SaveAgentPersonaInput {
                id: Some("curator".into()),
                name: "覆盖内置".into(),
                summary: None,
                mode: Some(PersonaMode::PureRoleplay),
                system_prompt: "不允许".into(),
                avatar_url: None,
                linked_character_id: None,
                linked_work_kind: None,
                linked_work_id: None,
                anti_spoiler_work_lock: Some(true),
                allow_library_read: None,
            },
        )
        .unwrap_err();
        assert!(err.to_string().contains("内置人设不可覆盖"));

        let saved = save_persona(
            &db,
            SaveAgentPersonaInput {
                id: None,
                name: "芙莉莲".into(),
                summary: Some("千年精灵魔法使".into()),
                mode: Some(PersonaMode::PureRoleplay),
                system_prompt: "说话淡定慢半拍，偶尔提起辛美尔。".into(),
                avatar_url: None,
                linked_character_id: Some(7),
                linked_work_kind: Some("anime".into()),
                linked_work_id: Some(42),
                anti_spoiler_work_lock: Some(true),
                allow_library_read: None,
            },
        )
        .unwrap();
        assert!(saved.id.starts_with("persona_"));
        assert_eq!(saved.mode, PersonaMode::PureRoleplay);
        assert!(!saved.allow_library_read);
        assert_eq!(list_personas(&db).unwrap().len(), 1);

        let policy = AgentPolicyConfig::default();
        let resolved1 = resolve_effective_persona(&db, &policy, Some(&saved.id));
        assert_eq!(resolved1.mode, PersonaMode::PureRoleplay);
        assert!(!resolved1.allow_library_read);
        assert!(resolved1.is_custom_record);
        assert_eq!(saved.fingerprint.as_deref(), Some(resolved1.fingerprint.as_str()));
        assert_eq!(
            list_personas(&db).unwrap()[0].fingerprint.as_deref(),
            Some(resolved1.fingerprint.as_str())
        );

        let updated = save_persona(
            &db,
            SaveAgentPersonaInput {
                id: Some(saved.id.clone()),
                name: "芙莉莲".into(),
                summary: Some("千年精灵魔法使".into()),
                mode: Some(PersonaMode::AssistantRoleplay),
                system_prompt: "说话淡定慢半拍，顺便严谨管库。".into(),
                avatar_url: None,
                linked_character_id: Some(7),
                linked_work_kind: Some("anime".into()),
                linked_work_id: Some(42),
                anti_spoiler_work_lock: Some(true),
                allow_library_read: Some(true),
            },
        )
        .unwrap();
        assert!(updated.allow_library_read);
        let resolved2 = resolve_effective_persona(&db, &policy, Some(&updated.id));
        assert_ne!(resolved1.fingerprint, resolved2.fingerprint);
        assert_eq!(resolved2.mode, PersonaMode::AssistantRoleplay);
        assert!(resolved2.allow_library_read);

        let del_builtin = delete_persona(&db, "curator").unwrap_err();
        assert!(del_builtin.to_string().contains("内置人设不能删除"));

        delete_persona(&db, &saved.id).unwrap();
        assert!(list_personas(&db).unwrap().is_empty());
        let fallback = resolve_effective_persona(&db, &policy, Some(&saved.id));
        assert_eq!(fallback.id, "curator");
        assert!(!fallback.is_custom_record);
    }

    #[test]
    fn custom_instructions_scope_and_fingerprint_isolation() {
        let dir = tempfile::tempdir().unwrap();
        let db = init_local_db(&dir.path().join("desktop_local.db")).unwrap();

        let saved = save_persona(
            &db,
            SaveAgentPersonaInput {
                id: None,
                name: "妹妹（妹妹人生）".into(),
                summary: Some("爱哭懒散却早熟通透的妹妹".into()),
                mode: Some(PersonaMode::AssistantRoleplay),
                system_prompt: "叫哥哥，表面懒散爱哭，其实一直把哥哥放在心上。".into(),
                avatar_url: None,
                linked_character_id: None,
                linked_work_kind: None,
                linked_work_id: None,
                anti_spoiler_work_lock: Some(false),
                allow_library_read: None,
            },
        )
        .unwrap();

        let mut pol_custom_default = AgentPolicyConfig::default();
        pol_custom_default.persona_id = "custom".into();
        pol_custom_default.custom_instructions = "叫我主人，你是我的专属猫娘".into();

        // 独立角色卡不受 custom_instructions 影响
        assert!(!should_apply_policy_custom_instructions(
            &pol_custom_default,
            &saved.id,
            true
        ));
        let card_with_catgirl = resolve_effective_persona(&db, &pol_custom_default, Some(&saved.id));
        let mut pol_empty = AgentPolicyConfig::default();
        pol_empty.persona_id = "custom".into();
        let card_without_catgirl = resolve_effective_persona(&db, &pol_empty, Some(&saved.id));
        assert_eq!(card_with_catgirl.fingerprint, card_without_catgirl.fingerprint);

        // 全局默认是 "custom" 时，内置 "custom" 应生效，而内置 "curator" 不应继承该专属文本
        assert!(should_apply_policy_custom_instructions(
            &pol_custom_default,
            "custom",
            false
        ));
        assert!(!should_apply_policy_custom_instructions(
            &pol_custom_default,
            "curator",
            false
        ));
        let curator_under_custom = resolve_effective_persona(&db, &pol_custom_default, Some("curator"));
        let curator_under_empty = resolve_effective_persona(&db, &pol_empty, Some("curator"));
        assert_eq!(curator_under_custom.fingerprint, curator_under_empty.fingerprint);

        // 即使全局默认是其他内置人设（如 "curator"），预设人设也不应继承 custom_instructions（严格 1-of-3 隔离）
        let mut pol_curator_default = AgentPolicyConfig::default();
        pol_curator_default.persona_id = "curator".into();
        pol_curator_default.custom_instructions = "叫我阿喵，回答简短".into();
        assert!(!should_apply_policy_custom_instructions(
            &pol_curator_default,
            "curator",
            false
        ));
        let curator_with_note = resolve_effective_persona(&db, &pol_curator_default, Some("curator"));
        assert_eq!(curator_with_note.fingerprint, curator_under_empty.fingerprint);
    }
}
