package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentSkillEntity

internal data class BuiltinSkillDefinition(
    val slug: String,
    val slashTrigger: String,
    val name: String,
    val description: String,
    val promptBody: String,
)

internal data class ResolvedSkillInvocation(
    val slug: String,
    val name: String,
    val promptBody: String,
    val remainingInput: String,
)

internal object AgentSkillCatalog {
    val builtins: List<BuiltinSkillDefinition> = listOf(
        BuiltinSkillDefinition(
            slug = "organize",
            slashTrigger = "/整理",
            name = "整理藏品库",
            description = "排查总集数未知、未评分、无标签或重复条目并生成可确认提案",
            promptBody = """
                【技能指南：/整理 藏品库体检与归档】
                1. 先调用 `run_library_diagnostics` 或 `query_library(complete=true)` 摸清当前缺项与重复项，切勿只看第一页就下结论。
                2. 发现未绑定外部编号或缺少封面的条目时，可调用 `search_remote_catalog` 核对后再用 `propose_update_works` 生成待确认提案。
                3. 发现疑似重复条目时使用 `propose_merge_duplicates` 生成合并提案；整理标签与系列使用 `propose_manage_tags` / `propose_series_changes`。
                4. 全部修改必须通过提案卡片等待用户确认，不得在确认前宣称已修改完成。
            """.trimIndent(),
        ),
        BuiltinSkillDefinition(
            slug = "recommend",
            slashTrigger = "/推番",
            name = "口味推番",
            description = "结合高分收藏、常驻记忆与今日放送/发现榜单推荐作品",
            promptBody = """
                【技能指南：/推番 口味匹配推荐】
                1. 先结合用户高分作品（`query_library(min_score=8, limit=20)`）与已保存的口味记忆，提炼 2-3 个核心偏好维度。
                2. 调用 `get_discovery_feed` 或 `get_broadcast_calendar` 获取近期或高口碑候选，并排除用户已在库中的作品。
                3. 推荐 3-5 部具体作品，每部说明匹配理由与题材特色，方便用户直接决定是否加入想看清单。
            """.trimIndent(),
        ),
        BuiltinSkillDefinition(
            slug = "spoiler_guard",
            slashTrigger = "/防剧透",
            name = "防剧透伴看",
            description = "严格按当前已看/已读集数或卷数梳理前情、人物与伏笔",
            promptBody = """
                【技能指南：/防剧透 安全伴看模式】
                1. 优先确认当前关注作品的 `effectiveProgress` 与 `effectiveUnit`。
                2. 所有剧情回顾、人物动机分析与世界观解释严格限定在当前进度及之前，绝不提前透露后续反转、结局或后期新角色身份。
                3. 若用户提问可能涉及后续集数，先提示剧透风险，仅在确认范围内谨慎作答。
            """.trimIndent(),
        ),
        BuiltinSkillDefinition(
            slug = "relations",
            slashTrigger = "/建关系",
            name = "角色与关系建档",
            description = "查重核对现有角色库，补全角色资料、作品关联与人物关系网",
            promptBody = """
                【技能指南：/建关系 角色关系网维护】
                1. 先调用 `list_taxonomy(entity="character")` 检索现有角色，排查缺图角色可传 `missing_avatar=true`。
                2. 补全角色头像时可调用 `search_character_avatars`（支持按角色名或本地动画/书籍 `work_id` 读取官图列表）获取可靠头像链接。
                3. 严格区分正式角色与未确认条目，禁止用“暂定”等占位名串染扩散。
                4. 通过 `propose_character_mutations` 一次性提交结构化建档、头像更新、作品关联与关系连接提案。
            """.trimIndent(),
        ),
        BuiltinSkillDefinition(
            slug = "settings",
            slashTrigger = "/调设置",
            name = "界面与偏好调整",
            description = "先查同源知识库核对设置键名与取值范围，再安全调整应用设置",
            promptBody = """
                【技能指南：/调设置 手机端设置操控】
                1. 修改任何设置前必须先调用 `query_app_knowledge` 核对设置键名、当前实时值与合法取值。
                2. 使用 `update_app_settings` 执行调整，并告知用户气泡内的撤销按钮可一键还原。
                3. 需要跳转页面或筛选收藏时使用 `navigate_ui` / `apply_library_filter`。
            """.trimIndent(),
        ),
    )

    fun findBySlugOrTrigger(
        key: String,
        customSkills: List<AgentSkillEntity> = emptyList(),
    ): BuiltinSkillDefinition? {
        val clean = key.trim().removePrefix("/").lowercase()
        if (clean.isEmpty()) return null
        builtins.firstOrNull {
            it.slug.lowercase() == clean ||
                it.slashTrigger.removePrefix("/").lowercase() == clean ||
                it.name.lowercase() == clean
        }?.let { return it }

        return customSkills.firstOrNull { skill ->
            skill.enabled && (
                skill.slug.lowercase() == clean ||
                    skill.name.lowercase() == clean
                )
        }?.let { custom ->
            BuiltinSkillDefinition(
                slug = custom.slug,
                slashTrigger = "/${custom.slug}",
                name = custom.name,
                description = custom.description,
                promptBody = custom.promptBody,
            )
        }
    }

    fun resolveSlashCommand(
        userText: String,
        customSkills: List<AgentSkillEntity>,
    ): ResolvedSkillInvocation? {
        val trimmed = userText.trim()
        if (!trimmed.startsWith("/")) return null
        val firstSpace = trimmed.indexOfAny(charArrayOf(' ', '\n', '\t'))
        val token = if (firstSpace == -1) trimmed else trimmed.substring(0, firstSpace)
        val rest = if (firstSpace == -1) "" else trimmed.substring(firstSpace + 1).trim()
        val matched = findBySlugOrTrigger(token, customSkills) ?: return null
        return ResolvedSkillInvocation(
            slug = matched.slug,
            name = matched.name,
            promptBody = matched.promptBody,
            remainingInput = rest.ifEmpty { "请按「${matched.name}」技能开始处理。" },
        )
    }

    fun buildDirectorySummary(customSkills: List<AgentSkillEntity>): String = buildString {
        appendLine("可用追番技能（可通过 `load_skill` 按需加载）：")
        builtins.forEach { b ->
            appendLine("- `${b.slug}`（${b.slashTrigger}）：${b.description}")
        }
        customSkills.filter { it.enabled }.forEach { c ->
            appendLine("- `${c.slug}`（/${c.slug}）：${c.description}")
        }
    }.trimEnd()
}
