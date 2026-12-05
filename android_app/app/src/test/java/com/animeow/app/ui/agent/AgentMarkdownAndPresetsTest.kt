package com.animeow.app.ui.agent

import android.app.Application
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentProviderCatalog
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.AgentSettingsPreferences
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.model.AgentMessageRole
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import com.animeow.app.data.agent.runtime.AgentOrchestrator
import com.animeow.app.data.agent.runtime.ConversationCompactor
import com.animeow.app.data.agent.runtime.LlmTurnExecutor
import com.animeow.app.data.agent.tools.AgentToolRegistry
import com.animeow.app.data.agent.tools.ToolExecutionContext
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.remote.DiscoveryRepository
import androidx.room.Room
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class AgentMarkdownAndPresetsTest {
    @Test
    fun parseMarkdownBlocksCoversHeadingsListsCodeQuotesAndTables() {
        val sample = """
            # 追番报告
            ### 各载体分布
            - **动画**：12 部
            1. 第一项
            > 防剧透提示：`第 5 集` 之前
            ---
            ```json
            {"ok": true}
            ```
            | 载体 | 数量 |
            | --- | --- |
            | 动画 | 12 |
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        assertTrue(blocks[0] is AgentMdBlock.Heading)
        assertEquals(1, (blocks[0] as AgentMdBlock.Heading).level)
        assertTrue(blocks[1] is AgentMdBlock.Heading)
        assertEquals(3, (blocks[1] as AgentMdBlock.Heading).level)
        assertTrue(blocks[2] is AgentMdBlock.BulletItem)
        assertTrue(blocks[3] is AgentMdBlock.OrderedItem)
        assertTrue(blocks[4] is AgentMdBlock.Quote)
        assertTrue(blocks[5] is AgentMdBlock.Divider)
        assertTrue(blocks[6] is AgentMdBlock.CodeBlock)
        assertEquals("json", (blocks[6] as AgentMdBlock.CodeBlock).language)
        assertTrue(blocks[7] is AgentMdBlock.Table)
        val table = blocks[7] as AgentMdBlock.Table
        assertEquals(listOf("载体", "数量"), table.headers)
        assertEquals(listOf(listOf("动画", "12")), table.rows)
    }

    @Test
    fun providerPresetsMatchDesktopActiveModelsAndSortRecommendedFirst() = runBlocking {
        val deepseek = AgentProviderCatalog.presetById("deepseek")
        assertEquals("deepseek-flash", deepseek.defaultModel)
        assertTrue(deepseek.suggestedModels.contains("deepseek-v4-pro"))

        val dashscope = AgentProviderCatalog.presetById("dashscope")
        assertEquals("qwen3.8-flash", dashscope.defaultModel)

        val legacyArk = AgentProviderCatalog.presetById("ark")
        assertEquals("volcengine", legacyArk.id)
        assertEquals("doubao-seed-2-1-lite-260915", legacyArk.defaultModel)

        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val responder = thread(isDaemon = true) {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = """{"data":[{"id":"z-old"},{"id":"a-other"},{"id":"deepseek-flash"}]}"""
                        .toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body)
                        flush()
                    }
                }
            }
            val context = RuntimeEnvironment.getApplication()
            val prefs = AgentSettingsPreferences(context)
            val list = prefs.fetchModels("http://127.0.0.1:${server.localPort}/v1", "sk-test")
            responder.join(5_000)
            assertEquals(listOf("a-other", "deepseek-flash", "z-old"), list)
        }
    }

    @Test
    fun compactorHonorsCustomAutoCompactTokenThreshold() {
        val msgs = listOf(
            AgentMessageEntity(
                id = 1,
                sessionId = 1,
                role = AgentMessageRole.USER.wireValue,
                content = "a".repeat(60_000),
                createdAt = "2026-11-26T00:00:00Z",
            ),
        )
        assertFalse(ConversationCompactor.shouldAutoCompact(msgs, null, autoCompactTokens = 80_000))
        assertTrue(ConversationCompactor.shouldAutoCompact(msgs, null, autoCompactTokens = 16_000))
    }

    @Test
    fun orchestratorRespectsConfiguredMaxStepsAndTurnTokenBudget() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val agentDb = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java).allowMainThreadQueries().build()
        val mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = agentDb.agentDao()
            val sid = dao.insertSession(
                com.animeow.app.data.agent.db.AgentSessionEntity(
                    title = "测试",
                    createdAt = "2026-11-26T00:00:00Z",
                    updatedAt = "2026-11-26T00:00:00Z",
                ),
            )
            var calls = 0
            val executor = LlmTurnExecutor { _, _ ->
                calls++
                if (calls == 1) {
                    LlmStreamOutcome.Success(
                        content = "",
                        reasoningContent = "",
                        toolCalls = listOf(ToolCallRecord("call_1", "get_library_overview", "{}")),
                        finishReason = "tool_calls",
                        usage = TokenUsage(promptTokens = 25_000, completionTokens = 2_000, cachedPromptTokens = 0, totalTokens = 27_000),
                    )
                } else {
                    LlmStreamOutcome.Success(
                        content = "预算收尾完成",
                        reasoningContent = "",
                        toolCalls = emptyList(),
                        finishReason = "stop",
                        usage = TokenUsage(promptTokens = 500, completionTokens = 50, cachedPromptTokens = 0, totalTokens = 550),
                    )
                }
            }
            val orchestrator = AgentOrchestrator(
                agentDao = dao,
                toolRegistry = AgentToolRegistry.createPhase1ReadOnly(),
                turnExecutor = executor,
            )
            val libRepo = LibraryRepository(mainDb)
            val charRepo = CharacterRepository(mainDb, context)
            val discRepo = DiscoveryRepository(context)
            val result = orchestrator.runTurn(
                sessionId = sid,
                userText = "查一下",
                settings = AgentSettings(
                    initialized = true,
                    activeProfile = AgentModelProfile(model = "deepseek-flash"),
                    maxSteps = 4,
                    maxTurnTokens = 20_000,
                ),
                apiKey = "sk-test",
                spoilerShieldEnabled = true,
                attachedWork = null,
                toolContext = ToolExecutionContext(
                    sessionId = sid,
                    spoilerShieldEnabled = true,
                    mainDatabase = mainDb,
                    libraryRepository = libRepo,
                    characterRepository = charRepo,
                    discoveryRepository = discRepo,
                    agentDao = dao,
                ),
            )
            assertEquals(AgentRunStatus.GUARD_STOPPED, result.status)
            assertEquals("预算收尾完成", result.finalContent)
            assertEquals(2, calls)
        } finally {
            agentDb.close()
            mainDb.close()
        }
    }

    @Test
    fun inputDraftsAndDailyNoticePersistAcrossReads() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val prefs = AgentSettingsPreferences(context)
        prefs.saveInputDraft(101L, "想问一下第 5 集的伏笔")
        prefs.saveInputDraft(102L, "帮我整理想看清单")
        assertEquals("想问一下第 5 集的伏笔", prefs.loadInputDraft(101L))
        assertEquals("帮我整理想看清单", prefs.loadInputDraft(102L))
        prefs.saveInputDraft(101L, "")
        assertEquals("", prefs.loadInputDraft(101L))

        prefs.dismissDailyNoticeForToday("2026-11-26")
        val snap = prefs.ensureInitializedAndSnapshot()
        assertEquals("2026-11-26", snap.lastNoticeDismissedDate)
    }

    @Test
    fun proposeAddWorksNormalizesExternalSourceAndPersistsCoverUrl() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val agentDb = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java).allowMainThreadQueries().build()
        val mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = agentDb.agentDao()
            val sid = dao.insertSession(
                com.animeow.app.data.agent.db.AgentSessionEntity(
                    title = "测试",
                    createdAt = "2026-11-26T00:00:00Z",
                    updatedAt = "2026-11-26T00:00:00Z",
                ),
            )
            val tool = com.animeow.app.data.agent.tools.ProposeAddWorksTool()
            val args = org.json.JSONObject().put(
                "works",
                org.json.JSONArray().put(
                    org.json.JSONObject()
                        .put("kind", "anime")
                        .put("title", "葬送的芙莉莲")
                        .put("cover_url", "https://lain.bgm.tv/pic/cover/l/12/34/400602.jpg")
                        .put("external_source", "Bangumi")
                        .put("external_id", "400602"),
                ),
            )
            var createdId = ""
            val res = tool.execute(
                args,
                ToolExecutionContext(
                    sessionId = sid,
                    spoilerShieldEnabled = true,
                    mainDatabase = mainDb,
                    libraryRepository = LibraryRepository(mainDb),
                    characterRepository = CharacterRepository(mainDb, context),
                    discoveryRepository = DiscoveryRepository(context),
                    agentDao = dao,
                    onProposalCreated = { createdId = it },
                ),
            )
            assertTrue(res.success)
            val executor = com.animeow.app.data.agent.tools.ProposalExecutor(mainDb, dao)
            val outcome = executor.applyProposal(createdId)
            assertTrue(outcome.success)
            val inserted = mainDb.libraryDao().getAnimeByExternalId("bangumi", "400602")
            assertEquals("https://lain.bgm.tv/pic/cover/l/12/34/400602.jpg", inserted?.coverUrl)
        } finally {
            agentDb.close()
            mainDb.close()
        }
    }

    @Test
    fun extractPrimaryCharacterNameStripsFormSuffixes() {
        assertEquals(
            "五河琴里",
            com.animeow.app.data.agent.runtime.extractPrimaryCharacterName("五河琴里（白色发带）"),
        )
        assertEquals(
            "五河琴里",
            com.animeow.app.data.agent.runtime.extractPrimaryCharacterName("五河琴里 (司令官模式)"),
        )
        assertEquals(
            "芙莉莲",
            com.animeow.app.data.agent.runtime.extractPrimaryCharacterName(" 芙莉莲 "),
        )
    }

    @Test
    fun roleplayFormatterConvertsSingleAsteriskNarrationWithoutRawAsterisks() {
        val annotated = formatRoleplayAnnotatedText(
            raw = "早安呀！*轻轻扯住你的衣角，仰起头期待地看着你* 今天去吃甜点吗？",
            dialogueColor = androidx.compose.ui.graphics.Color.Black,
            narrationColor = androidx.compose.ui.graphics.Color.Gray,
            normalColor = androidx.compose.ui.graphics.Color.Black,
        )
        val rendered = annotated.text
        assertFalse(rendered.contains('*'))
        assertTrue(rendered.contains("（轻轻扯住你的衣角，仰起头期待地看着你）"))
    }

    @Test
    fun welcomeStartersSeparatePureRoleplayFromAssistantModes() {
        val pureStarters = resolveWelcomeStarters(
            personaMode = com.animeow.app.data.agent.runtime.PersonaMode.PURE_ROLEPLAY,
            hasAttachedWork = false,
        )
        assertTrue(pureStarters.isNotEmpty())
        assertTrue(pureStarters.none { it.title.contains("藏品") || it.title.contains("新番") || it.title.contains("评分") })

        val assistantStarters = resolveWelcomeStarters(
            personaMode = com.animeow.app.data.agent.runtime.PersonaMode.ASSISTANT_ROLEPLAY,
            hasAttachedWork = false,
        )
        assertTrue(assistantStarters.any { it.title.contains("藏品") })
    }

    @Test
    fun manageAssistantConfigToolInheritsLocalCharacterAvatarOnSavePersona() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val agentDb = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java).allowMainThreadQueries().build()
        val mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try {
            mainDb.libraryDao().insertCharacter(
                com.animeow.app.data.local.CharacterEntity(
                    name = "Itsuka Kotori",
                    nameCn = "五河琴里",
                    imageUrl = "https://lain.bgm.tv/pic/crt/l/11/22/kotori.jpg",
                ),
            )
            val dao = agentDb.agentDao()
            val sid = dao.insertSession(
                com.animeow.app.data.agent.db.AgentSessionEntity(
                    title = "测试",
                    createdAt = "2026-11-26T00:00:00Z",
                    updatedAt = "2026-11-26T00:00:00Z",
                ),
            )
            val tool = com.animeow.app.data.agent.tools.ManageAssistantConfigTool()
            val res = tool.execute(
                org.json.JSONObject()
                    .put("action", "save_persona")
                    .put("name", "五河琴里（白色发带）")
                    .put("mode", "pure_roleplay")
                    .put("system_prompt", "你是五河琴里。"),
                ToolExecutionContext(
                    sessionId = sid,
                    spoilerShieldEnabled = true,
                    mainDatabase = mainDb,
                    libraryRepository = LibraryRepository(mainDb),
                    characterRepository = CharacterRepository(mainDb, context),
                    discoveryRepository = DiscoveryRepository(context),
                    agentDao = dao,
                ),
            )
            assertTrue(res.success)
            val saved = dao.listPersonas().single()
            assertEquals("https://lain.bgm.tv/pic/crt/l/11/22/kotori.jpg", saved.avatarUri)
        } finally {
            agentDb.close()
            mainDb.close()
        }
    }

    @Test
    fun stripDisallowedEmojisRemovesPictographsWhilePreservingMarkdownAndCjk() {
        val raw = """
            ### 📺 今日新番放送作战表
            🌙 凌晨时段
            - **聊天卡（`五河琴里`）**：✅ 已保存 → 前往查看
            1️⃣ 第一项 *轻轻点头* 100% 日本語テスト
        """.trimIndent()
        val cleaned = com.animeow.app.data.agent.runtime.stripDisallowedEmojis(raw)
        assertFalse(cleaned.contains("📺"))
        assertFalse(cleaned.contains("🌙"))
        assertFalse(cleaned.contains("✅"))
        assertFalse(cleaned.contains("\u20E3"))
        assertTrue(cleaned.contains("### 今日新番放送作战表"))
        assertTrue(cleaned.contains("- **聊天卡（`五河琴里`）**：") && cleaned.contains("已保存 → 前往查看"))
        assertTrue(cleaned.contains("*轻轻点头* 100% 日本語テスト"))
    }

    @Test
    fun inlineMarkdownHandlesNestedCodeInsideBoldAndRoleplayStyles() {
        val annotated = buildInlineMarkdownAnnotated(
            text = "**聊天卡（`五河琴里`）** 「早安」 （轻轻点头）",
            linkColor = androidx.compose.ui.graphics.Color.Blue,
            inlineCodeBg = androidx.compose.ui.graphics.Color.LightGray,
            roleplayStyle = true,
            narrationColor = androidx.compose.ui.graphics.Color.Gray,
        )
        assertFalse(annotated.text.contains('`'))
        assertFalse(annotated.text.contains("**"))
        assertTrue(annotated.text.contains("聊天卡（五河琴里）"))
        assertTrue(annotated.text.contains("「早安」"))
        assertTrue(annotated.text.contains("（轻轻点头）"))
    }

    @Test
    fun staticSystemPromptForbidsEmojisAcrossAllModes() {
        val assistantPrompt = com.animeow.app.data.agent.runtime.PromptAssembler.buildStaticSystemPrompt(
            resolvedPersona = com.animeow.app.data.agent.runtime.ResolvedPersona(
                id = "default",
                name = "追番喵",
                mode = com.animeow.app.data.agent.runtime.PersonaMode.ASSISTANT,
                systemPrompt = "你是助手",
                openingLine = "",
            ),
            pinnedMemories = emptyList(),
            customSkills = emptyList(),
        )
        val roleplayPrompt = com.animeow.app.data.agent.runtime.PromptAssembler.buildStaticSystemPrompt(
            resolvedPersona = com.animeow.app.data.agent.runtime.ResolvedPersona(
                id = "rp",
                name = "琴里",
                mode = com.animeow.app.data.agent.runtime.PersonaMode.PURE_ROLEPLAY,
                systemPrompt = "你是琴里",
                openingLine = "",
            ),
            pinnedMemories = emptyList(),
            customSkills = emptyList(),
        )
        assertTrue(assistantPrompt.contains("严格禁止输出任何 Emoji"))
        assertTrue(roleplayPrompt.contains("严格禁止输出任何 Emoji"))
    }

    @Test
    fun editUserMessageAndRegenerateTruncatesTrailingMessagesAndUpdatesContent() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val agentDb = Room.inMemoryDatabaseBuilder(context, AgentDatabase::class.java).allowMainThreadQueries().build()
        val mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = agentDb.agentDao()
            val sid = dao.insertSession(
                com.animeow.app.data.agent.db.AgentSessionEntity(
                    title = "编辑测试",
                    createdAt = "2026-11-26T00:00:00Z",
                    updatedAt = "2026-11-26T00:00:00Z",
                ),
            )
            val u1 = dao.insertMessage(
                AgentMessageEntity(
                    sessionId = sid,
                    role = AgentMessageRole.USER.wireValue,
                    content = "原始提问",
                    createdAt = "2026-11-26T00:00:01Z",
                ),
            )
            dao.insertMessage(
                AgentMessageEntity(
                    sessionId = sid,
                    role = AgentMessageRole.ASSISTANT.wireValue,
                    content = "旧回答",
                    createdAt = "2026-11-26T00:00:02Z",
                ),
            )
            dao.insertMessage(
                AgentMessageEntity(
                    sessionId = sid,
                    role = AgentMessageRole.USER.wireValue,
                    content = "后续追问",
                    createdAt = "2026-11-26T00:00:03Z",
                ),
            )

            val runManager = com.animeow.app.data.agent.runtime.AgentRunManager(
                scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
                agentDatabase = agentDb,
                mainDatabase = mainDb,
                libraryRepository = LibraryRepository(mainDb),
                characterRepository = CharacterRepository(mainDb, context),
                discoveryRepository = DiscoveryRepository(context),
                settingsPreferences = AgentSettingsPreferences(context),
            )

            runManager.editUserMessageAndRegenerate(
                sessionId = sid,
                messageId = u1,
                newText = "修改后的提问",
                settings = AgentSettings(initialized = true, activeProfile = AgentModelProfile(endpoint = "", model = "")),
                apiKey = "",
                spoilerShieldEnabled = true,
                attachedWork = null,
            )

            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                val msgs = dao.getMessages(sid)
                if (msgs.firstOrNull { it.id == u1 }?.content == "修改后的提问" &&
                    msgs.none { it.content == "旧回答" || it.content == "后续追问" }
                ) {
                    break
                }
                Thread.sleep(20)
            }

            val updatedMsgs = dao.getMessages(sid)
            assertEquals("修改后的提问", updatedMsgs.first { it.id == u1 }.content)
            assertFalse(updatedMsgs.any { it.content == "旧回答" || it.content == "后续追问" })
        } finally {
            agentDb.close()
            mainDb.close()
        }
    }
}
