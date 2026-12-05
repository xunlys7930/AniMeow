use crate::agent::personas::{get_persona, is_builtin_persona_id, list_personas};
use crate::agent::storage::{
    delete_slash_command, get_policy_config, get_session, list_memories, list_slash_commands,
    load_proposal, record_proposal_lifecycle_event, save_policy_config, save_proposal_record,
    save_slash_command, update_session_meta, PROPOSAL_EVENT_APPLIED, PROPOSAL_EVENT_APPLY_FAILED,
    PROPOSAL_EVENT_REVERTED,
};
use crate::agent::types::{
    AgentMemory, AgentPersona, AgentProposal, AgentSlashCommand, PersonaMode, ProposalApplyResult,
    ProposalItemDiff, ProposalStatus,
};
use crate::{Result, StudioError};
use chrono::Utc;
use rusqlite::{params, Connection};
use serde_json::{json, Value};
use std::collections::HashSet;
use uuid::Uuid;

pub fn is_local_only_proposal_kind(kind: &str) -> bool {
    matches!(
        kind,
        "persona_mutations" | "memory_optimization" | "command_mutations"
    )
}

fn normalize_command_slash(raw: &str) -> String {
    let t = raw.trim();
    if t.starts_with('/') {
        t.to_string()
    } else {
        format!("/{t}")
    }
}

/// 创建角色卡时自动继承本地角色头像（无角色图且有关联作品时，回落该作品封面）
fn resolve_inherited_persona_avatar(
    sync_conn: &Connection,
    local_conn: &Connection,
    linked_character_id: Option<i64>,
    linked_work_kind: Option<&str>,
    linked_work_id: Option<i64>,
) -> Option<String> {
    let mut fallback_work: Option<(Option<String>, i64)> =
        linked_work_id.map(|wid| (linked_work_kind.map(str::to_string), wid));

    if let Some(cid) = linked_character_id {
        if let Ok(chars) = crate::studio_features::list_characters_manage(sync_conn) {
            if let Some(ch) = chars.into_iter().find(|c| c.id == cid) {
                let img = ch.image_url.trim();
                if !img.is_empty() {
                    return Some(img.to_string());
                }
                if fallback_work.is_none() {
                    if let Some(w) = ch.works.first() {
                        fallback_work = Some((Some("anime".to_string()), w.anime_id));
                    }
                }
            }
        }
    }

    if let Some((wk_kind, wk_id)) = fallback_work {
        if let Ok(items) = crate::repository::query_curator_items(sync_conn, local_conn) {
            if let Some(found) = items.into_iter().find(|it| {
                it.id == wk_id
                    && wk_kind
                        .as_deref()
                        .map(|k| it.kind == k)
                        .unwrap_or(true)
            }) {
                let cov = found.cover_url.trim();
                if !cov.is_empty() {
                    return Some(cov.to_string());
                }
            }
        }
    }

    None
}

/// 生成「自定义人设创建/修改/删除」待确认提案（支持一键应用到当前对话与完整撤销）
pub fn create_persona_mutations_proposal(
    local_conn: &Connection,
    sync_conn: Option<&Connection>,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let ops = args
        .get("operations")
        .and_then(Value::as_array)
        .filter(|a| !a.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("operations 不能为空".into()))?;
    if ops.len() > 30 {
        return Err(StudioError::InvalidInput("单次最多变更 30 条人设".into()));
    }

    let mut diffs = Vec::new();
    let mut normalized_ops = Vec::new();

    for op in ops {
        let action = op
            .get("action")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("");
        match action {
            "create" => {
                let name = op
                    .get("name")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("新建人设必须填写 name".into()))?;
                let prompt = op
                    .get("system_prompt")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| {
                        StudioError::InvalidInput("新建人设必须填写 system_prompt".into())
                    })?;
                let mode = op
                    .get("mode")
                    .and_then(Value::as_str)
                    .and_then(PersonaMode::parse)
                    .unwrap_or(PersonaMode::AssistantRoleplay);
                let allow_library_read = op
                    .get("allow_library_read")
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
                let mode_label = if mode.is_pure_roleplay() {
                    if allow_library_read {
                        "纯角色陪伴（只读藏品库）"
                    } else {
                        "纯角色陪伴（仅记忆）"
                    }
                } else {
                    "角色口吻管库助手"
                };
                let summary = op
                    .get("summary")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .map(str::to_string)
                    .unwrap_or_else(|| prompt.chars().take(36).collect());
                let apply_now = op
                    .get("apply_to_current_session")
                    .and_then(Value::as_bool)
                    .unwrap_or(false);
                let mut normalized = op.clone();
                let explicit_avatar = op
                    .get("avatar_url")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty());
                if explicit_avatar.is_none() {
                    if let Some(sync) = sync_conn {
                        let linked_cid = op.get("linked_character_id").and_then(Value::as_i64);
                        let linked_wk_kind = op
                            .get("linked_work_kind")
                            .and_then(Value::as_str)
                            .map(str::trim)
                            .filter(|s| !s.is_empty());
                        let linked_wk_id = op.get("linked_work_id").and_then(Value::as_i64);
                        if let Some(inherited) = resolve_inherited_persona_avatar(
                            sync,
                            local_conn,
                            linked_cid,
                            linked_wk_kind,
                            linked_wk_id,
                        ) {
                            if let Some(obj) = normalized.as_object_mut() {
                                obj.insert("avatar_url".into(), Value::String(inherited));
                            }
                        }
                    }
                }
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("自定义人设「{name}」"),
                    action_label: if apply_now {
                        "新建人设并应用到当前对话".into()
                    } else {
                        "新建自定义人设".into()
                    },
                    before: "尚未创建".into(),
                    after: format!(
                        "{mode_label} · {summary}（设定 {} 字）",
                        prompt.chars().count()
                    ),
                });
                normalized_ops.push(normalized);
            }
            "update" => {
                let id = op
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("修改人设必须提供 id".into()))?;
                if is_builtin_persona_id(id) {
                    return Err(StudioError::InvalidInput(
                        "内置人设不可修改，请新建自定义人设".into(),
                    ));
                }
                let existing = get_persona(local_conn, id)?
                    .ok_or_else(|| StudioError::InvalidInput(format!("未找到人设 `{id}`")))?;
                let next_name = op
                    .get("name")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .unwrap_or(&existing.name);
                let next_mode = op
                    .get("mode")
                    .and_then(Value::as_str)
                    .and_then(PersonaMode::parse)
                    .unwrap_or(existing.mode);
                let next_prompt = op
                    .get("system_prompt")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .unwrap_or(&existing.system_prompt);
                let old_mode = if existing.mode.is_pure_roleplay() {
                    "纯陪伴"
                } else {
                    "角色助手"
                };
                let new_mode = if next_mode.is_pure_roleplay() {
                    "纯陪伴"
                } else {
                    "角色助手"
                };
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("自定义人设「{}」", existing.name),
                    action_label: "修改人设".into(),
                    before: format!(
                        "{}（{old_mode} · 设定 {} 字）",
                        existing.name,
                        existing.system_prompt.chars().count()
                    ),
                    after: format!(
                        "{next_name}（{new_mode} · 设定 {} 字）",
                        next_prompt.chars().count()
                    ),
                });
                let mut normalized = op.clone();
                if let Some(obj) = normalized.as_object_mut() {
                    obj.insert(
                        "preview_before".into(),
                        json!({
                            "name": existing.name,
                            "summary": existing.summary,
                            "mode": existing.mode.as_str(),
                            "system_prompt": existing.system_prompt,
                            "anti_spoiler_work_lock": existing.anti_spoiler_work_lock,
                            "allow_library_read": existing.allow_library_read,
                        }),
                    );
                }
                normalized_ops.push(normalized);
            }
            "delete" => {
                let id = op
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("删除人设必须提供 id".into()))?;
                if is_builtin_persona_id(id) {
                    return Err(StudioError::InvalidInput("内置人设不能删除".into()));
                }
                let existing = get_persona(local_conn, id)?
                    .ok_or_else(|| StudioError::InvalidInput(format!("未找到人设 `{id}`")))?;
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("自定义人设「{}」", existing.name),
                    action_label: "删除人设".into(),
                    before: existing.summary.clone(),
                    after: "删除（可一键撤销恢复）".into(),
                });
                let mut normalized = op.clone();
                if let Some(obj) = normalized.as_object_mut() {
                    obj.insert(
                        "preview_before".into(),
                        json!({
                            "name": existing.name,
                            "summary": existing.summary,
                            "mode": existing.mode.as_str(),
                            "system_prompt": existing.system_prompt,
                            "anti_spoiler_work_lock": existing.anti_spoiler_work_lock,
                            "allow_library_read": existing.allow_library_read,
                        }),
                    );
                }
                normalized_ops.push(normalized);
            }
            other => {
                return Err(StudioError::InvalidInput(format!(
                    "不支持的人设操作类型 `{other}`"
                )));
            }
        }
    }

    let title = args
        .get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("自定义人设整理方案（{} 项）", normalized_ops.len()));
    let summary = args
        .get("reason")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| "确认后更新你的自定义人设，全程支持一键撤销。".into());

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "persona_mutations".into(),
        title,
        summary,
        status: ProposalStatus::Pending,
        ops: Value::Array(normalized_ops),
        diffs,
        can_revert: true,
        applied_count: None,
        applied_indices: None,
        last_attempt_failed: false,
        last_error: None,
        batch_group_id: None,
        overlap_warnings: Vec::new(),
        created_at: Utc::now().to_rfc3339(),
        applied_at: None,
    };
    save_proposal_record(local_conn, &proposal, None)?;
    Ok(proposal)
}

/// 生成「记忆整理优化（合并/改写/切换层级/删重）」待确认提案
pub fn create_memory_optimization_proposal(
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let ops = args
        .get("operations")
        .and_then(Value::as_array)
        .filter(|a| !a.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("operations 不能为空".into()))?;
    if ops.len() > 80 {
        return Err(StudioError::InvalidInput("单次最多整理 80 项记忆".into()));
    }

    let existing_list = list_memories(local_conn)?;
    let mut diffs = Vec::new();
    let mut normalized_ops = Vec::new();

    for op in ops {
        let action = op
            .get("action")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("");
        match action {
            "add" => {
                let content = op
                    .get("content")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("新增记忆需要提供 content".into()))?;
                let tier = op.get("tier").and_then(Value::as_str).unwrap_or("core");
                let tier_lbl = if tier == "archive" { "备忘归档" } else { "始终记住" };
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("新记忆（{tier_lbl}）"),
                    action_label: "新增记忆".into(),
                    before: "无".into(),
                    after: content.to_string(),
                });
                normalized_ops.push(op.clone());
            }
            "update" => {
                let id = op
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("更新记忆需要提供 id".into()))?;
                let cur = existing_list
                    .iter()
                    .find(|m| m.id == id)
                    .ok_or_else(|| StudioError::InvalidInput(format!("未找到记忆 `{id}`")))?;
                let next_content = op
                    .get("content")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .unwrap_or(&cur.content);
                let next_tier = op
                    .get("tier")
                    .and_then(Value::as_str)
                    .unwrap_or(&cur.tier);
                let next_enabled = op
                    .get("enabled")
                    .and_then(Value::as_bool)
                    .unwrap_or(cur.enabled);
                let old_tier = if cur.tier == "archive" { "归档" } else { "常驻" };
                let new_tier = if next_tier == "archive" { "归档" } else { "常驻" };
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("记忆 · {}", cur.content.chars().take(18).collect::<String>()),
                    action_label: "优化记忆".into(),
                    before: format!("[{old_tier}{}] {}", if cur.enabled { "" } else { "/停用" }, cur.content),
                    after: format!("[{new_tier}{}] {next_content}", if next_enabled { "" } else { "/停用" }),
                });
                normalized_ops.push(op.clone());
            }
            "delete" => {
                let id = op
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("删除记忆需要提供 id".into()))?;
                let cur = existing_list
                    .iter()
                    .find(|m| m.id == id)
                    .ok_or_else(|| StudioError::InvalidInput(format!("未找到记忆 `{id}`")))?;
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("记忆 · {}", cur.content.chars().take(18).collect::<String>()),
                    action_label: "移除冗余记忆".into(),
                    before: cur.content.clone(),
                    after: "移除（可一键撤销恢复）".into(),
                });
                normalized_ops.push(op.clone());
            }
            "merge" => {
                let source_ids: Vec<String> = op
                    .get("source_ids")
                    .and_then(Value::as_array)
                    .map(|arr| {
                        arr.iter()
                            .filter_map(Value::as_str)
                            .map(str::trim)
                            .filter(|s| !s.is_empty())
                            .map(str::to_string)
                            .collect()
                    })
                    .unwrap_or_default();
                if source_ids.len() < 2 {
                    return Err(StudioError::InvalidInput(
                        "合并记忆需要提供至少 2 个 source_ids".into(),
                    ));
                }
                let content = op
                    .get("content")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("合并记忆需要提供合并后的 content".into()))?;
                let mut before_parts = Vec::new();
                for sid in &source_ids {
                    let cur = existing_list
                        .iter()
                        .find(|m| m.id == *sid)
                        .ok_or_else(|| StudioError::InvalidInput(format!("未找到待合并记忆 `{sid}`")))?;
                    before_parts.push(cur.content.clone());
                }
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("合并 {} 条记忆", source_ids.len()),
                    action_label: "合并精简".into(),
                    before: before_parts.join("；"),
                    after: content.to_string(),
                });
                normalized_ops.push(op.clone());
            }
            other => {
                return Err(StudioError::InvalidInput(format!(
                    "不支持的记忆整理动作 `{other}`"
                )));
            }
        }
    }

    let title = args
        .get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("记忆整理与精简方案（{} 项）", normalized_ops.len()));
    let summary = args
        .get("reason")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| "确认后整理你的长期记忆（支持逐条勾选与一键撤销）。".into());

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "memory_optimization".into(),
        title,
        summary,
        status: ProposalStatus::Pending,
        ops: Value::Array(normalized_ops),
        diffs,
        can_revert: true,
        applied_count: None,
        applied_indices: None,
        last_attempt_failed: false,
        last_error: None,
        batch_group_id: None,
        overlap_warnings: Vec::new(),
        created_at: Utc::now().to_rfc3339(),
        applied_at: None,
    };
    save_proposal_record(local_conn, &proposal, None)?;
    Ok(proposal)
}

/// 生成「自定义快捷指令创建/修改/删除」待确认提案（严禁修改或删除内置指令）
pub fn create_command_mutations_proposal(
    local_conn: &Connection,
    session_id: &str,
    args: &Value,
) -> Result<AgentProposal> {
    let ops = args
        .get("operations")
        .and_then(Value::as_array)
        .filter(|a| !a.is_empty())
        .ok_or_else(|| StudioError::InvalidInput("operations 不能为空".into()))?;
    if ops.len() > 30 {
        return Err(StudioError::InvalidInput("单次最多变更 30 条快捷指令".into()));
    }

    let existing_cmds = list_slash_commands(local_conn)?;
    let mut diffs = Vec::new();
    let mut normalized_ops = Vec::new();

    for op in ops {
        let action = op
            .get("action")
            .and_then(Value::as_str)
            .map(str::trim)
            .unwrap_or("");
        match action {
            "create" => {
                let raw_cmd = op
                    .get("command")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("新建快捷指令必须填写 command".into()))?;
                let cmd_name = normalize_command_slash(raw_cmd);
                if existing_cmds
                    .iter()
                    .any(|c| c.command.eq_ignore_ascii_case(&cmd_name))
                {
                    return Err(StudioError::InvalidInput(format!(
                        "快捷指令 `{cmd_name}` 已存在，如需调整请使用 update"
                    )));
                }
                let label = op
                    .get("label")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("新建快捷指令必须填写 label".into()))?;
                let prompt_tpl = op
                    .get("prompt_template")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| {
                        StudioError::InvalidInput("新建快捷指令必须填写 prompt_template".into())
                    })?;
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("{cmd_name} · {label}"),
                    action_label: "新建快捷指令".into(),
                    before: "尚未创建".into(),
                    after: format!("模板：{}", prompt_tpl.chars().take(60).collect::<String>()),
                });
                normalized_ops.push(op.clone());
            }
            "update" => {
                let id = op
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("修改快捷指令需要提供 id".into()))?;
                let cur = existing_cmds
                    .iter()
                    .find(|c| c.id == id)
                    .ok_or_else(|| StudioError::InvalidInput(format!("未找到快捷指令 `{id}`")))?;
                if cur.is_builtin {
                    return Err(StudioError::InvalidInput(format!(
                        "内置快捷指令 `{}` 不可修改，请新建自定义指令",
                        cur.command
                    )));
                }
                let next_cmd = op
                    .get("command")
                    .and_then(Value::as_str)
                    .map(normalize_command_slash)
                    .filter(|s| s.len() > 1)
                    .unwrap_or_else(|| cur.command.clone());
                let next_label = op
                    .get("label")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .unwrap_or(&cur.label);
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("{} · {}", cur.command, cur.label),
                    action_label: "修改快捷指令".into(),
                    before: format!("{} · {}", cur.command, cur.label),
                    after: format!("{next_cmd} · {next_label}"),
                });
                let mut normalized = op.clone();
                if let Some(obj) = normalized.as_object_mut() {
                    obj.insert(
                        "preview_before".into(),
                        json!({
                            "command": cur.command,
                            "label": cur.label,
                            "description": cur.description,
                            "prompt_template": cur.prompt_template,
                        }),
                    );
                }
                normalized_ops.push(normalized);
            }
            "delete" => {
                let id = op
                    .get("id")
                    .and_then(Value::as_str)
                    .map(str::trim)
                    .filter(|s| !s.is_empty())
                    .ok_or_else(|| StudioError::InvalidInput("删除快捷指令需要提供 id".into()))?;
                let cur = existing_cmds
                    .iter()
                    .find(|c| c.id == id)
                    .ok_or_else(|| StudioError::InvalidInput(format!("未找到快捷指令 `{id}`")))?;
                if cur.is_builtin {
                    return Err(StudioError::InvalidInput(format!(
                        "内置快捷指令 `{}` 不能删除",
                        cur.command
                    )));
                }
                diffs.push(ProposalItemDiff {
                    index: diffs.len(),
                    target_label: format!("{} · {}", cur.command, cur.label),
                    action_label: "删除快捷指令".into(),
                    before: cur.description.clone(),
                    after: "删除（可一键撤销恢复）".into(),
                });
                let mut normalized = op.clone();
                if let Some(obj) = normalized.as_object_mut() {
                    obj.insert(
                        "preview_before".into(),
                        json!({
                            "command": cur.command,
                            "label": cur.label,
                            "description": cur.description,
                            "prompt_template": cur.prompt_template,
                        }),
                    );
                }
                normalized_ops.push(normalized);
            }
            other => {
                return Err(StudioError::InvalidInput(format!(
                    "不支持的快捷指令操作 `{other}`"
                )));
            }
        }
    }

    let title = args
        .get("title")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("快捷指令整理方案（{} 项）", normalized_ops.len()));
    let summary = args
        .get("reason")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| "确认后保存你的快捷指令，支持逐项勾选与一键撤销。".into());

    let proposal = AgentProposal {
        id: Uuid::new_v4().to_string(),
        session_id: session_id.to_string(),
        kind: "command_mutations".into(),
        title,
        summary,
        status: ProposalStatus::Pending,
        ops: Value::Array(normalized_ops),
        diffs,
        can_revert: true,
        applied_count: None,
        applied_indices: None,
        last_attempt_failed: false,
        last_error: None,
        batch_group_id: None,
        overlap_warnings: Vec::new(),
        created_at: Utc::now().to_rfc3339(),
        applied_at: None,
    };
    save_proposal_record(local_conn, &proposal, None)?;
    Ok(proposal)
}

fn restore_persona_row(conn: &Connection, p: &AgentPersona) -> Result<()> {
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
            p.id,
            p.name,
            p.summary,
            p.mode.as_str(),
            p.system_prompt,
            p.avatar_url,
            p.linked_character_id,
            p.linked_work_kind,
            p.linked_work_id,
            if p.anti_spoiler_work_lock { 1i64 } else { 0i64 },
            if p.allow_library_read { 1i64 } else { 0i64 },
            p.created_at,
            p.updated_at
        ],
    )?;
    Ok(())
}

fn restore_memory_row(conn: &Connection, m: &AgentMemory) -> Result<()> {
    conn.execute(
        "INSERT INTO agent_user_memories (id, category, tier, content, enabled, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
         ON CONFLICT(id) DO UPDATE SET
            category = excluded.category,
            tier = excluded.tier,
            content = excluded.content,
            enabled = excluded.enabled,
            updated_at = excluded.updated_at",
        params![
            m.id,
            m.category,
            m.tier,
            m.content,
            if m.enabled { 1i64 } else { 0i64 },
            m.created_at,
            m.updated_at
        ],
    )?;
    Ok(())
}

fn restore_command_row(conn: &Connection, c: &AgentSlashCommand) -> Result<()> {
    let scope_json = c
        .tool_scope
        .as_ref()
        .and_then(|v| serde_json::to_string(v).ok());
    conn.execute(
        "INSERT INTO agent_slash_commands
         (id, command, label, description, prompt_template, skill_guide, tool_scope_json, is_builtin, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
         ON CONFLICT(id) DO UPDATE SET
            command = excluded.command,
            label = excluded.label,
            description = excluded.description,
            prompt_template = excluded.prompt_template,
            skill_guide = excluded.skill_guide,
            tool_scope_json = excluded.tool_scope_json,
            updated_at = excluded.updated_at",
        params![
            c.id,
            c.command,
            c.label,
            c.description,
            c.prompt_template,
            c.skill_guide,
            scope_json,
            if c.is_builtin { 1i64 } else { 0i64 },
            c.updated_at
        ],
    )?;
    Ok(())
}

/// 在单次 `local_conn` 事务内原子提交助手自管理提案（绝不触碰主库 `sync_conn`）
pub fn commit_assistant_proposal(
    local_conn: &Connection,
    proposal_id: &str,
    selected_indices: Option<&[usize]>,
    target_status: ProposalStatus,
) -> Result<ProposalApplyResult> {
    if !local_conn.is_autocommit() {
        return Err(StudioError::InvalidInput("助手配置正忙，请稍后重试。".into()));
    }
    local_conn.execute_batch("BEGIN IMMEDIATE")?;
    let res: Result<ProposalApplyResult> = (|| {
        let (mut proposal, _) = load_proposal(local_conn, proposal_id)?
            .ok_or_else(|| StudioError::InvalidInput("提案不存在".into()))?;
        if !proposal.status.is_pending() {
            return Err(StudioError::InvalidInput(format!(
                "该方案当前状态为「{}」，无法重复执行",
                proposal.status
            )));
        }
        let ops = proposal
            .ops
            .as_array()
            .cloned()
            .ok_or_else(|| StudioError::InvalidInput("提案格式无效".into()))?;
        let selected_set: Option<HashSet<usize>> =
            selected_indices.map(|s| s.iter().copied().collect());

        let mut applied_indices = Vec::new();
        let mut rollback_ops = Vec::new();
        let mut changed_domains = HashSet::<String>::new();

        for (idx, op) in ops.iter().enumerate() {
            if let Some(ref set) = selected_set {
                if !set.contains(&idx) {
                    continue;
                }
            }
            let action = op.get("action").and_then(Value::as_str).unwrap_or("");
            match proposal.kind.as_str() {
                "persona_mutations" => {
                    changed_domains.insert("agent_personas".into());
                    match action {
                        "create" => {
                            let new_id = format!(
                                "persona_{}",
                                &Uuid::new_v4().simple().to_string()[..12]
                            );
                            let name = op["name"].as_str().unwrap_or("").trim();
                            let prompt = op["system_prompt"].as_str().unwrap_or("").trim();
                            let summary = op
                                .get("summary")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .filter(|s| !s.is_empty())
                                .map(str::to_string)
                                .unwrap_or_else(|| prompt.chars().take(48).collect());
                            let mode = op
                                .get("mode")
                                .and_then(Value::as_str)
                                .and_then(PersonaMode::parse)
                                .unwrap_or(PersonaMode::AssistantRoleplay);
                            let now = Utc::now().to_rfc3339();
                            let p = AgentPersona {
                                id: new_id.clone(),
                                name: name.to_string(),
                                summary,
                                mode,
                                system_prompt: prompt.to_string(),
                                avatar_url: op
                                    .get("avatar_url")
                                    .and_then(Value::as_str)
                                    .map(str::trim)
                                    .filter(|s| !s.is_empty())
                                    .map(str::to_string),
                                linked_character_id: op
                                    .get("linked_character_id")
                                    .and_then(Value::as_i64),
                                linked_work_kind: op
                                    .get("linked_work_kind")
                                    .and_then(Value::as_str)
                                    .map(str::to_string),
                                linked_work_id: op.get("linked_work_id").and_then(Value::as_i64),
                                anti_spoiler_work_lock: op
                                    .get("anti_spoiler_work_lock")
                                    .and_then(Value::as_bool)
                                    .unwrap_or(true),
                                allow_library_read: op
                                    .get("allow_library_read")
                                    .and_then(Value::as_bool)
                                    .unwrap_or(false),
                                fingerprint: None,
                                created_at: now.clone(),
                                updated_at: now,
                            };
                            restore_persona_row(local_conn, &p)?;
                            rollback_ops.push(json!({ "kind": "delete_persona", "id": new_id }));
                            if op
                                .get("apply_to_current_session")
                                .and_then(Value::as_bool)
                                .unwrap_or(false)
                            {
                                if let Some(sess) = get_session(local_conn, &proposal.session_id)? {
                                    rollback_ops.push(json!({
                                        "kind": "restore_session_persona",
                                        "sessionId": sess.id,
                                        "personaId": sess.persona_id,
                                    }));
                                    update_session_meta(
                                        local_conn,
                                        &proposal.session_id,
                                        None,
                                        None,
                                        None,
                                        Some(&new_id),
                                        None,
                                        None,
                                    )?;
                                    changed_domains.insert("agent_sessions".into());
                                }
                            }
                        }
                        "update" => {
                            let id = op["id"].as_str().unwrap_or("").trim();
                            if is_builtin_persona_id(id) {
                                return Err(StudioError::InvalidInput("内置人设不可修改".into()));
                            }
                            let existing = get_persona(local_conn, id)?.ok_or_else(|| {
                                StudioError::InvalidInput(format!("人设 `{id}` 不存在"))
                            })?;
                            rollback_ops.push(json!({
                                "kind": "restore_persona",
                                "persona": existing,
                            }));
                            let mut next = existing.clone();
                            if let Some(n) = op.get("name").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                                next.name = n.to_string();
                            }
                            if let Some(s) = op.get("summary").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                                next.summary = s.to_string();
                            }
                            if let Some(m) = op.get("mode").and_then(Value::as_str).and_then(PersonaMode::parse) {
                                next.mode = m;
                            }
                            if let Some(sp) = op.get("system_prompt").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                                next.system_prompt = sp.to_string();
                            }
                            if let Some(av) = op.get("avatar_url").and_then(Value::as_str) {
                                next.avatar_url = if av.trim().is_empty() { None } else { Some(av.trim().to_string()) };
                            }
                            if let Some(lock) = op.get("anti_spoiler_work_lock").and_then(Value::as_bool) {
                                next.anti_spoiler_work_lock = lock;
                            }
                            if let Some(allow_read) = op.get("allow_library_read").and_then(Value::as_bool) {
                                next.allow_library_read = allow_read;
                            }
                            next.updated_at = Utc::now().to_rfc3339();
                            restore_persona_row(local_conn, &next)?;
                        }
                        "delete" => {
                            let id = op["id"].as_str().unwrap_or("").trim();
                            if is_builtin_persona_id(id) {
                                return Err(StudioError::InvalidInput("内置人设不能删除".into()));
                            }
                            let existing = get_persona(local_conn, id)?.ok_or_else(|| {
                                StudioError::InvalidInput(format!("人设 `{id}` 不存在"))
                            })?;
                            rollback_ops.push(json!({
                                "kind": "restore_persona",
                                "persona": existing,
                            }));
                            if let Ok(mut pol) = get_policy_config(local_conn) {
                                if pol.persona_id == id {
                                    rollback_ops.push(json!({
                                        "kind": "restore_policy_persona",
                                        "personaId": pol.persona_id,
                                    }));
                                    pol.persona_id = "curator".into();
                                    save_policy_config(local_conn, pol)?;
                                }
                            }
                            local_conn.execute(
                                "DELETE FROM agent_personas WHERE id = ?1",
                                params![id],
                            )?;
                        }
                        other => {
                            return Err(StudioError::InvalidInput(format!("未知人设操作 `{other}`")));
                        }
                    }
                }
                "memory_optimization" => {
                    changed_domains.insert("agent_memories".into());
                    match action {
                        "add" => {
                            let now = Utc::now().to_rfc3339();
                            let new_id = Uuid::new_v4().to_string();
                            let mem = AgentMemory {
                                id: new_id.clone(),
                                category: op
                                    .get("category")
                                    .and_then(Value::as_str)
                                    .unwrap_or("preference")
                                    .to_string(),
                                tier: op
                                    .get("tier")
                                    .and_then(Value::as_str)
                                    .map(|t| if t == "archive" { "archive" } else { "core" })
                                    .unwrap_or("core")
                                    .to_string(),
                                content: op["content"].as_str().unwrap_or("").trim().to_string(),
                                enabled: true,
                                created_at: now.clone(),
                                updated_at: now,
                            };
                            restore_memory_row(local_conn, &mem)?;
                            rollback_ops.push(json!({ "kind": "delete_memory", "id": new_id }));
                        }
                        "update" => {
                            let id = op["id"].as_str().unwrap_or("").trim();
                            let cur = list_memories(local_conn)?
                                .into_iter()
                                .find(|m| m.id == id)
                                .ok_or_else(|| StudioError::InvalidInput(format!("记忆 `{id}` 不存在")))?;
                            rollback_ops.push(json!({ "kind": "restore_memory", "memory": cur }));
                            let mut next = cur.clone();
                            if let Some(c) = op.get("content").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                                next.content = c.to_string();
                            }
                            if let Some(cat) = op.get("category").and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty()) {
                                next.category = cat.to_string();
                            }
                            if let Some(t) = op.get("tier").and_then(Value::as_str) {
                                next.tier = if t == "archive" { "archive".into() } else { "core".into() };
                            }
                            if let Some(en) = op.get("enabled").and_then(Value::as_bool) {
                                next.enabled = en;
                            }
                            next.updated_at = Utc::now().to_rfc3339();
                            restore_memory_row(local_conn, &next)?;
                        }
                        "delete" => {
                            let id = op["id"].as_str().unwrap_or("").trim();
                            let cur = list_memories(local_conn)?
                                .into_iter()
                                .find(|m| m.id == id)
                                .ok_or_else(|| StudioError::InvalidInput(format!("记忆 `{id}` 不存在")))?;
                            rollback_ops.push(json!({ "kind": "restore_memory", "memory": cur }));
                            local_conn.execute("DELETE FROM agent_user_memories WHERE id = ?1", params![id])?;
                        }
                        "merge" => {
                            let source_ids: Vec<String> = op["source_ids"]
                                .as_array()
                                .map(|a| a.iter().filter_map(Value::as_str).map(str::to_string).collect())
                                .unwrap_or_default();
                            let all_mems = list_memories(local_conn)?;
                            let mut removed = Vec::new();
                            for sid in &source_ids {
                                let cur = all_mems
                                    .iter()
                                    .find(|m| m.id == *sid)
                                    .cloned()
                                    .ok_or_else(|| StudioError::InvalidInput(format!("待合并记忆 `{sid}` 不存在")))?;
                                removed.push(cur);
                            }
                            let now = Utc::now().to_rfc3339();
                            let merged_id = Uuid::new_v4().to_string();
                            let merged = AgentMemory {
                                id: merged_id.clone(),
                                category: op
                                    .get("category")
                                    .and_then(Value::as_str)
                                    .unwrap_or_else(|| removed[0].category.as_str())
                                    .to_string(),
                                tier: op
                                    .get("tier")
                                    .and_then(Value::as_str)
                                    .map(|t| if t == "archive" { "archive" } else { "core" })
                                    .unwrap_or("core")
                                    .to_string(),
                                content: op["content"].as_str().unwrap_or("").trim().to_string(),
                                enabled: true,
                                created_at: now.clone(),
                                updated_at: now,
                            };
                            for sid in &source_ids {
                                local_conn.execute("DELETE FROM agent_user_memories WHERE id = ?1", params![sid])?;
                            }
                            restore_memory_row(local_conn, &merged)?;
                            rollback_ops.push(json!({
                                "kind": "unmerge_memories",
                                "mergedId": merged_id,
                                "originals": removed,
                            }));
                        }
                        other => {
                            return Err(StudioError::InvalidInput(format!("未知记忆操作 `{other}`")));
                        }
                    }
                }
                "command_mutations" => {
                    changed_domains.insert("agent_commands".into());
                    match action {
                        "create" => {
                            let cmd_name = normalize_command_slash(op["command"].as_str().unwrap_or(""));
                            let label = op["label"].as_str().unwrap_or("").trim();
                            let description = op.get("description").and_then(Value::as_str).unwrap_or("").trim();
                            let prompt_template = op["prompt_template"].as_str().unwrap_or("").trim();
                            let skill_guide = op
                                .get("skill_guide")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .filter(|s| !s.is_empty());
                            let scope: Option<Vec<String>> = op
                                .get("tool_scope")
                                .and_then(Value::as_array)
                                .map(|a| a.iter().filter_map(Value::as_str).map(str::to_string).collect());
                            let saved = save_slash_command(
                                local_conn,
                                None,
                                &cmd_name,
                                label,
                                description,
                                prompt_template,
                                skill_guide,
                                scope,
                            )?;
                            rollback_ops.push(json!({ "kind": "delete_command", "id": saved.id }));
                        }
                        "update" => {
                            let id = op["id"].as_str().unwrap_or("").trim();
                            let cur = list_slash_commands(local_conn)?
                                .into_iter()
                                .find(|c| c.id == id)
                                .ok_or_else(|| StudioError::InvalidInput(format!("快捷指令 `{id}` 不存在")))?;
                            if cur.is_builtin {
                                return Err(StudioError::InvalidInput("内置快捷指令不可修改".into()));
                            }
                            rollback_ops.push(json!({ "kind": "restore_command", "command": cur }));
                            let next_cmd = op
                                .get("command")
                                .and_then(Value::as_str)
                                .map(normalize_command_slash)
                                .filter(|s| s.len() > 1)
                                .unwrap_or_else(|| cur.command.clone());
                            let next_label = op
                                .get("label")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .filter(|s| !s.is_empty())
                                .unwrap_or(&cur.label);
                            let next_desc = op
                                .get("description")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .unwrap_or(&cur.description);
                            let next_tpl = op
                                .get("prompt_template")
                                .and_then(Value::as_str)
                                .map(str::trim)
                                .filter(|s| !s.is_empty())
                                .unwrap_or(&cur.prompt_template);
                            let next_guide = match op.get("skill_guide").and_then(Value::as_str) {
                                Some(g) => {
                                    let t = g.trim();
                                    if t.is_empty() { None } else { Some(t.to_string()) }
                                }
                                None => cur.skill_guide.clone(),
                            };
                            let next_scope = op
                                .get("tool_scope")
                                .and_then(Value::as_array)
                                .map(|a| a.iter().filter_map(Value::as_str).map(str::to_string).collect())
                                .or_else(|| cur.tool_scope.clone());
                            save_slash_command(
                                local_conn,
                                Some(id),
                                &next_cmd,
                                next_label,
                                next_desc,
                                next_tpl,
                                next_guide.as_deref(),
                                next_scope,
                            )?;
                        }
                        "delete" => {
                            let id = op["id"].as_str().unwrap_or("").trim();
                            let cur = list_slash_commands(local_conn)?
                                .into_iter()
                                .find(|c| c.id == id)
                                .ok_or_else(|| StudioError::InvalidInput(format!("快捷指令 `{id}` 不存在")))?;
                            if cur.is_builtin {
                                return Err(StudioError::InvalidInput("内置快捷指令不能删除".into()));
                            }
                            rollback_ops.push(json!({ "kind": "restore_command", "command": cur }));
                            delete_slash_command(local_conn, id)?;
                        }
                        other => {
                            return Err(StudioError::InvalidInput(format!("未知指令操作 `{other}`")));
                        }
                    }
                }
                other => {
                    return Err(StudioError::InvalidInput(format!("不支持的提案类型 `{other}`")));
                }
            }
            applied_indices.push(idx);
        }

        let applied_count = applied_indices.len();
        let now = Utc::now().to_rfc3339();
        let final_status = if applied_count == 0 {
            ProposalStatus::Noop
        } else {
            target_status
        };
        let snapshot = Value::Array(rollback_ops);
        let indices_json = (!applied_indices.is_empty())
            .then(|| serde_json::to_string(&applied_indices).ok())
            .flatten();

        local_conn.execute(
            "UPDATE agent_proposals
             SET status = ?2, applied_at = ?3, rollback_snapshot_json = ?4,
                 applied_count = ?5, applied_indices_json = ?6,
                 last_attempt_failed = 0, last_error = NULL
             WHERE id = ?1",
            params![
                proposal.id,
                final_status.as_str(),
                now,
                snapshot.to_string(),
                applied_count as i64,
                indices_json
            ],
        )?;

        proposal.status = final_status;
        proposal.applied_at = Some(now);
        proposal.applied_count = Some(applied_count);
        proposal.applied_indices = (!applied_indices.is_empty()).then_some(applied_indices.clone());
        proposal.last_attempt_failed = false;
        proposal.last_error = None;

        let domains_vec: Vec<String> = changed_domains.into_iter().collect();
        Ok(ProposalApplyResult {
            proposal,
            applied_count,
            applied_indices,
            changed_domains: domains_vec,
            message: format!("已成功应用 {applied_count} 项助手配置变更"),
        })
    })();

    match res {
        Ok(ok_res) => {
            local_conn.execute_batch("COMMIT")?;
            if let Err(err) = record_proposal_lifecycle_event(
                local_conn,
                &ok_res.proposal.session_id,
                &ok_res.proposal.id,
                PROPOSAL_EVENT_APPLIED,
                &format!("确认执行提案：{}", ok_res.proposal.title),
                "ok",
                &json!({
                    "proposalId": ok_res.proposal.id,
                    "kind": ok_res.proposal.kind,
                    "proposalStatus": ok_res.proposal.status,
                    "appliedCount": ok_res.applied_count,
                    "appliedIndices": ok_res.applied_indices,
                    "changedDomains": ok_res.changed_domains,
                }),
            ) {
                eprintln!("[animeow-agent] 记录助手提案生命周期事件失败: {err}");
            }
            Ok(ok_res)
        }
        Err(err) => {
            if !local_conn.is_autocommit() {
                if let Err(rb_err) = local_conn.execute_batch("ROLLBACK") {
                    eprintln!("[animeow-agent] 回滚助手提案事务失败: {rb_err}");
                }
            }
            let err_text = err.to_string();
            if let Err(u_err) = local_conn.execute(
                "UPDATE agent_proposals SET last_attempt_failed = 1, last_error = ?2 WHERE id = ?1 AND status = 'pending'",
                params![proposal_id, err_text],
            ) {
                eprintln!("[animeow-agent] 记录助手提案失败状态异常: {u_err}");
            }
            if let Ok(Some((prop, _))) = load_proposal(local_conn, proposal_id) {
                let _ = record_proposal_lifecycle_event(
                    local_conn,
                    &prop.session_id,
                    &prop.id,
                    PROPOSAL_EVENT_APPLY_FAILED,
                    &format!("提案执行失败：{}", prop.title),
                    "error",
                    &json!({
                        "proposalId": prop.id,
                        "kind": prop.kind,
                        "error": err_text,
                    }),
                );
            }
            Err(err)
        }
    }
}

/// 一键撤销已执行的助手自管理提案（在单次 `local_conn` 事务内完整逆序还原）
pub fn revert_assistant_proposal(
    local_conn: &Connection,
    proposal_id: &str,
) -> Result<ProposalApplyResult> {
    if !local_conn.is_autocommit() {
        return Err(StudioError::InvalidInput("助手配置正忙，请稍后重试。".into()));
    }
    local_conn.execute_batch("BEGIN IMMEDIATE")?;
    let res: Result<ProposalApplyResult> = (|| {
        let (mut proposal, snapshot_opt) = load_proposal(local_conn, proposal_id)?
            .ok_or_else(|| StudioError::InvalidInput("提案不存在".into()))?;
        if !proposal.status.is_applied() {
            return Err(StudioError::InvalidInput("仅支持撤销已生效的方案".into()));
        }
        let snapshot_arr = snapshot_opt
            .and_then(|v| v.as_array().cloned())
            .ok_or_else(|| StudioError::InvalidInput("缺少撤销快照，无法回滚".into()))?;

        let mut changed_domains = HashSet::<String>::new();
        for item in snapshot_arr.iter().rev() {
            let kind = item.get("kind").and_then(Value::as_str).unwrap_or("");
            match kind {
                "delete_persona" => {
                    let id = item["id"].as_str().unwrap_or("");
                    local_conn.execute("DELETE FROM agent_personas WHERE id = ?1", params![id])?;
                    changed_domains.insert("agent_personas".into());
                }
                "restore_persona" => {
                    let p: AgentPersona = serde_json::from_value(item["persona"].clone())?;
                    restore_persona_row(local_conn, &p)?;
                    changed_domains.insert("agent_personas".into());
                }
                "restore_session_persona" => {
                    let sid = item["sessionId"].as_str().unwrap_or("");
                    let pid = item["personaId"].as_str().unwrap_or("curator");
                    update_session_meta(local_conn, sid, None, None, None, Some(pid), None, None)?;
                    changed_domains.insert("agent_sessions".into());
                }
                "restore_policy_persona" => {
                    let pid = item["personaId"].as_str().unwrap_or("curator");
                    if let Ok(mut pol) = get_policy_config(local_conn) {
                        pol.persona_id = pid.to_string();
                        save_policy_config(local_conn, pol)?;
                    }
                    changed_domains.insert("agent_personas".into());
                }
                "delete_memory" => {
                    let id = item["id"].as_str().unwrap_or("");
                    local_conn.execute("DELETE FROM agent_user_memories WHERE id = ?1", params![id])?;
                    changed_domains.insert("agent_memories".into());
                }
                "restore_memory" => {
                    let m: AgentMemory = serde_json::from_value(item["memory"].clone())?;
                    restore_memory_row(local_conn, &m)?;
                    changed_domains.insert("agent_memories".into());
                }
                "unmerge_memories" => {
                    let merged_id = item["mergedId"].as_str().unwrap_or("");
                    local_conn.execute("DELETE FROM agent_user_memories WHERE id = ?1", params![merged_id])?;
                    let originals: Vec<AgentMemory> =
                        serde_json::from_value(item["originals"].clone())?;
                    for m in originals {
                        restore_memory_row(local_conn, &m)?;
                    }
                    changed_domains.insert("agent_memories".into());
                }
                "delete_command" => {
                    let id = item["id"].as_str().unwrap_or("");
                    delete_slash_command(local_conn, id)?;
                    changed_domains.insert("agent_commands".into());
                }
                "restore_command" => {
                    let c: AgentSlashCommand = serde_json::from_value(item["command"].clone())?;
                    restore_command_row(local_conn, &c)?;
                    changed_domains.insert("agent_commands".into());
                }
                other => {
                    return Err(StudioError::InvalidInput(format!("未知撤销快照动作 `{other}`")));
                }
            }
        }

        let reverted_count = snapshot_arr.len();
        local_conn.execute(
            "UPDATE agent_proposals SET status = 'reverted' WHERE id = ?1",
            params![proposal.id],
        )?;
        proposal.status = ProposalStatus::Reverted;
        let domains_vec: Vec<String> = changed_domains.into_iter().collect();
        Ok(ProposalApplyResult {
            proposal,
            applied_count: reverted_count,
            applied_indices: Vec::new(),
            changed_domains: domains_vec,
            message: "已撤销本次助手配置修改并还原".into(),
        })
    })();

    match res {
        Ok(ok_res) => {
            local_conn.execute_batch("COMMIT")?;
            let _ = record_proposal_lifecycle_event(
                local_conn,
                &ok_res.proposal.session_id,
                &ok_res.proposal.id,
                PROPOSAL_EVENT_REVERTED,
                &format!("已撤销提案：{}", ok_res.proposal.title),
                "ok",
                &json!({
                    "proposalId": ok_res.proposal.id,
                    "kind": ok_res.proposal.kind,
                    "changedDomains": ok_res.changed_domains,
                }),
            );
            Ok(ok_res)
        }
        Err(err) => {
            if !local_conn.is_autocommit() {
                if let Err(rb_err) = local_conn.execute_batch("ROLLBACK") {
                    eprintln!("[animeow-agent] 回滚撤销助手提案事务失败: {rb_err}");
                }
            }
            Err(err)
        }
    }
}

pub fn summarize_assistant_configs_json(
    local_conn: &Connection,
    scope: &str,
    persona_id: Option<&str>,
    include_full_prompt: bool,
) -> Result<Value> {
    let target_persona_id = persona_id.map(str::trim).filter(|s| !s.is_empty());
    let want_personas = target_persona_id.is_some() || matches!(scope, "all" | "personas");
    let want_commands = target_persona_id.is_none() && matches!(scope, "all" | "commands");
    let want_memories = target_persona_id.is_none() && matches!(scope, "all" | "memories");
    if !want_personas && !want_commands && !want_memories {
        return Err(StudioError::InvalidInput(
            "scope 仅支持 all / personas / commands / memories".into(),
        ));
    }

    let mut out = serde_json::Map::new();
    if want_personas {
        let source_personas = if let Some(pid) = target_persona_id {
            let found = get_persona(local_conn, pid)?
                .ok_or_else(|| StudioError::InvalidInput(format!("未找到人设 `{pid}`")))?;
            vec![found]
        } else {
            list_personas(local_conn)?
        };
        let personas: Vec<Value> = source_personas
            .into_iter()
            .map(|p| {
                let mut obj = serde_json::Map::new();
                obj.insert("id".into(), json!(p.id));
                obj.insert("name".into(), json!(p.name));
                obj.insert("mode".into(), json!(p.mode.as_str()));
                obj.insert("summary".into(), json!(p.summary));
                obj.insert("avatarUrl".into(), json!(p.avatar_url));
                obj.insert(
                    "systemPromptChars".into(),
                    json!(p.system_prompt.chars().count()),
                );
                obj.insert(
                    "systemPromptPreview".into(),
                    json!(p.system_prompt.chars().take(160).collect::<String>()),
                );
                if target_persona_id.is_some() || include_full_prompt {
                    obj.insert("systemPrompt".into(), json!(p.system_prompt));
                }
                obj.insert("linkedCharacterId".into(), json!(p.linked_character_id));
                obj.insert("linkedWorkKind".into(), json!(p.linked_work_kind));
                obj.insert("linkedWorkId".into(), json!(p.linked_work_id));
                obj.insert("antiSpoilerWorkLock".into(), json!(p.anti_spoiler_work_lock));
                obj.insert("allowLibraryRead".into(), json!(p.allow_library_read));
                Value::Object(obj)
            })
            .collect();
        out.insert("personas".into(), Value::Array(personas));
    }
    if want_commands {
        let commands: Vec<Value> = list_slash_commands(local_conn)?
            .into_iter()
            .map(|c| {
                let mut obj = serde_json::Map::new();
                obj.insert("id".into(), json!(c.id));
                obj.insert("command".into(), json!(c.command));
                obj.insert("label".into(), json!(c.label));
                obj.insert("description".into(), json!(c.description));
                obj.insert("isBuiltin".into(), json!(c.is_builtin));
                obj.insert(
                    "promptTemplatePreview".into(),
                    json!(c.prompt_template.chars().take(120).collect::<String>()),
                );
                if include_full_prompt {
                    obj.insert("promptTemplate".into(), json!(c.prompt_template));
                }
                obj.insert(
                    "hasSkillGuide".into(),
                    json!(c.skill_guide.as_deref().map(|s| !s.trim().is_empty()).unwrap_or(false)),
                );
                obj.insert("toolScope".into(), json!(c.tool_scope));
                Value::Object(obj)
            })
            .collect();
        out.insert("commands".into(), Value::Array(commands));
    }
    if want_memories {
        let memories: Vec<Value> = list_memories(local_conn)?
            .into_iter()
            .map(|m| {
                json!({
                    "id": m.id,
                    "category": m.category,
                    "tier": m.tier,
                    "enabled": m.enabled,
                    "content": m.content,
                })
            })
            .collect();
        out.insert("memories".into(), Value::Array(memories));
    }
    Ok(Value::Object(out))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::agent::storage::{create_session, ensure_builtin_slash_commands, upsert_memory_checked};
    use crate::schema::init_local_db;

    #[test]
    fn persona_memory_and_command_proposals_commit_partial_and_revert_cleanly() {
        let dir = tempfile::tempdir().unwrap();
        let db = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        ensure_builtin_slash_commands(&db).unwrap();
        let sess = create_session(&db, Some("自管理测试"), None, Some("curator")).unwrap();

        // 1. 人设创建并应用到当前对话 -> 撤销还原
        let p_prop = create_persona_mutations_proposal(
            &db,
            None,
            &sess.id,
            &json!({
                "operations": [{
                    "action": "create",
                    "name": "测试角色助手",
                    "summary": "温柔可靠",
                    "mode": "assistant_roleplay",
                    "system_prompt": "你是一个温柔可靠的测试角色助手。",
                    "apply_to_current_session": true
                }]
            }),
        )
        .unwrap();
        let p_res = commit_assistant_proposal(&db, &p_prop.id, None, ProposalStatus::Applied).unwrap();
        assert_eq!(p_res.applied_count, 1);
        assert_eq!(list_personas(&db).unwrap().len(), 1);
        assert_ne!(get_session(&db, &sess.id).unwrap().unwrap().persona_id, "curator");

        revert_assistant_proposal(&db, &p_prop.id).unwrap();
        assert!(list_personas(&db).unwrap().is_empty());
        assert_eq!(get_session(&db, &sess.id).unwrap().unwrap().persona_id, "curator");

        // 2. 记忆合并与优化 -> 撤销还原原两条记忆
        let (m1, _) = upsert_memory_checked(&db, None, "preference", Some("core"), "喜欢悬疑推理番", true).unwrap();
        let (m2, _) = upsert_memory_checked(&db, None, "preference", Some("core"), "偏好烧脑悬疑作品", true).unwrap();
        let m_prop = create_memory_optimization_proposal(
            &db,
            &sess.id,
            &json!({
                "operations": [{
                    "action": "merge",
                    "source_ids": [m1.id, m2.id],
                    "category": "preference",
                    "tier": "core",
                    "content": "偏爱悬疑推理与烧脑题材作品"
                }]
            }),
        )
        .unwrap();
        commit_assistant_proposal(&db, &m_prop.id, None, ProposalStatus::Applied).unwrap();
        let after_merge = list_memories(&db).unwrap();
        assert_eq!(after_merge.len(), 1);
        assert_eq!(after_merge[0].content, "偏爱悬疑推理与烧脑题材作品");

        revert_assistant_proposal(&db, &m_prop.id).unwrap();
        let after_revert = list_memories(&db).unwrap();
        assert_eq!(after_revert.len(), 2);

        // 3. 快捷指令：拒绝改内置指令；新建指令并撤销
        let builtin = list_slash_commands(&db).unwrap().into_iter().find(|c| c.is_builtin).unwrap();
        let err = create_command_mutations_proposal(
            &db,
            &sess.id,
            &json!({
                "operations": [{ "action": "delete", "id": builtin.id }]
            }),
        )
        .unwrap_err();
        assert!(err.to_string().contains("不能删除"));

        let c_prop = create_command_mutations_proposal(
            &db,
            &sess.id,
            &json!({
                "operations": [{
                    "action": "create",
                    "command": "季度盘点",
                    "label": "季度追番盘点",
                    "description": "汇总本季在看与已看",
                    "prompt_template": "请帮我盘点本季度追番情况"
                }]
            }),
        )
        .unwrap();
        commit_assistant_proposal(&db, &c_prop.id, None, ProposalStatus::Applied).unwrap();
        assert!(list_slash_commands(&db).unwrap().iter().any(|c| c.command == "/季度盘点"));
        revert_assistant_proposal(&db, &c_prop.id).unwrap();
        assert!(!list_slash_commands(&db).unwrap().iter().any(|c| c.command == "/季度盘点"));

        // 4. 修改人设提案应自动附带 preview_before 快照，并支持提交与撤销
        let created_card = crate::agent::personas::save_persona(
            &db,
            crate::agent::types::SaveAgentPersonaInput {
                id: None,
                name: "妹妹（妹妹人生）".into(),
                summary: Some("原简介".into()),
                mode: Some(PersonaMode::AssistantRoleplay),
                system_prompt: "原设定：叫哥哥。".into(),
                avatar_url: None,
                linked_character_id: None,
                linked_work_kind: None,
                linked_work_id: None,
                anti_spoiler_work_lock: Some(true),
                allow_library_read: None,
            },
        )
        .unwrap();
        let upd_prop = create_persona_mutations_proposal(
            &db,
            None,
            &sess.id,
            &json!({
                "operations": [{
                    "action": "update",
                    "id": created_card.id,
                    "system_prompt": "新设定：叫哥哥——，可带颜文字。"
                }]
            }),
        )
        .unwrap();
        assert_eq!(
            upd_prop.ops[0]["preview_before"]["system_prompt"].as_str(),
            Some("原设定：叫哥哥。")
        );
        commit_assistant_proposal(&db, &upd_prop.id, None, ProposalStatus::Applied).unwrap();
        assert_eq!(
            get_persona(&db, &created_card.id).unwrap().unwrap().system_prompt,
            "新设定：叫哥哥——，可带颜文字。"
        );
        revert_assistant_proposal(&db, &upd_prop.id).unwrap();
        assert_eq!(
            get_persona(&db, &created_card.id).unwrap().unwrap().system_prompt,
            "原设定：叫哥哥。"
        );
    }

    #[test]
    fn list_assistant_configs_full_prompt_and_persona_avatar_inheritance() {
        let dir = tempfile::tempdir().unwrap();
        let sync = crate::schema::init_sync_db(&dir.path().join("sync.db")).unwrap();
        let local = crate::schema::init_local_db(&dir.path().join("local.db")).unwrap();
        let sess = crate::agent::storage::create_session(&local, Some("角色头像与全量配置测试"), None, None).unwrap();

        sync.execute(
            "INSERT INTO animes (id, title, status, coverUrl) VALUES (101, '妹妹人生', '在看', 'https://example.com/work_cover.jpg')",
            [],
        )
        .unwrap();
        sync.execute(
            "INSERT INTO characters (id, name, nameCn, imageUrl) VALUES (201, '长谷川', '妹妹', 'https://example.com/char_avatar.jpg')",
            [],
        )
        .unwrap();
        sync.execute(
            "INSERT INTO characters (id, name, nameCn, imageUrl) VALUES (202, '无图角色', '无图角色', '')",
            [],
        )
        .unwrap();
        sync.execute(
            "INSERT INTO anime_characters (animeId, characterId, roleName, sortOrder) VALUES (101, 202, '主角', 0)",
            [],
        )
        .unwrap();

        // 1. 传入 linked_character_id 且未传 avatar_url 时自动继承角色头像
        let p1 = create_persona_mutations_proposal(
            &local,
            Some(&sync),
            &sess.id,
            &json!({
                "operations": [{
                    "action": "create",
                    "name": "妹妹",
                    "system_prompt": "长设定内容：".repeat(30),
                    "linked_character_id": 201
                }]
            }),
        )
        .unwrap();
        assert_eq!(p1.ops[0]["avatar_url"].as_str(), Some("https://example.com/char_avatar.jpg"));
        commit_assistant_proposal(&local, &p1.id, None, ProposalStatus::Applied).unwrap();
        let saved = list_personas(&local).unwrap().into_iter().find(|p| p.name == "妹妹").unwrap();
        assert_eq!(saved.avatar_url.as_deref(), Some("https://example.com/char_avatar.jpg"));

        // 2. 角色无图时自动回退关联作品封面
        let p2 = create_persona_mutations_proposal(
            &local,
            Some(&sync),
            &sess.id,
            &json!({
                "operations": [{
                    "action": "create",
                    "name": "无图角色卡",
                    "system_prompt": "设定正文",
                    "linked_character_id": 202
                }]
            }),
        )
        .unwrap();
        assert_eq!(p2.ops[0]["avatar_url"].as_str(), Some("https://example.com/work_cover.jpg"));

        // 3. list_assistant_configs 传入 persona_id 或 include_full_prompt 时返回未截断全文
        let full_single = summarize_assistant_configs_json(&local, "all", Some(&saved.id), false).unwrap();
        assert_eq!(full_single["personas"].as_array().unwrap().len(), 1);
        assert_eq!(full_single["personas"][0]["systemPrompt"].as_str(), Some(saved.system_prompt.as_str()));
        assert_eq!(full_single["personas"][0]["avatarUrl"].as_str(), Some("https://example.com/char_avatar.jpg"));

        let summary_only = summarize_assistant_configs_json(&local, "personas", None, false).unwrap();
        assert!(summary_only["personas"][0].get("systemPrompt").is_none());

        let full_all = summarize_assistant_configs_json(&local, "personas", None, true).unwrap();
        assert_eq!(full_all["personas"][0]["systemPrompt"].as_str(), Some(saved.system_prompt.as_str()));
        assert_eq!(full_all["personas"][0]["allowLibraryRead"].as_bool(), Some(false));
    }

    #[test]
    fn pure_roleplay_persona_proposal_defaults_allow_library_read_false_and_reverts() {
        let dir = tempfile::tempdir().unwrap();
        let db = init_local_db(&dir.path().join("desktop_local.db")).unwrap();
        let sess = create_session(&db, Some("纯扮演权限测试"), None, Some("curator")).unwrap();

        let p_create = create_persona_mutations_proposal(
            &db,
            None,
            &sess.id,
            &json!({
                "operations": [{
                    "action": "create",
                    "name": "高坂桐乃",
                    "mode": "pure_roleplay",
                    "system_prompt": "【核心身份与对用户的称呼】叫老哥。"
                }]
            }),
        )
        .unwrap();
        commit_assistant_proposal(&db, &p_create.id, None, ProposalStatus::Applied).unwrap();
        let created = list_personas(&db).unwrap().into_iter().next().unwrap();
        assert_eq!(created.mode, PersonaMode::PureRoleplay);
        assert!(!created.allow_library_read);

        let p_update = create_persona_mutations_proposal(
            &db,
            None,
            &sess.id,
            &json!({
                "operations": [{
                    "action": "update",
                    "id": created.id,
                    "allow_library_read": true
                }]
            }),
        )
        .unwrap();
        assert_eq!(
            p_update.ops[0]["preview_before"]["allow_library_read"].as_bool(),
            Some(false)
        );
        commit_assistant_proposal(&db, &p_update.id, None, ProposalStatus::Applied).unwrap();
        assert!(get_persona(&db, &created.id).unwrap().unwrap().allow_library_read);

        revert_assistant_proposal(&db, &p_update.id).unwrap();
        assert!(!get_persona(&db, &created.id).unwrap().unwrap().allow_library_read);
    }
}
