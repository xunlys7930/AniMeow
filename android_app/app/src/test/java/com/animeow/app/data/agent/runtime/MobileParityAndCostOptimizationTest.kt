package com.animeow.app.data.agent.runtime

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.MediaSeriesEntity
import com.animeow.app.data.MediaSeriesKind
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentModelProfileEntity
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.llm.AgentModelProfile
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.AgentSettingsPreferences
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.llm.NativeWebSearchMode
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import com.animeow.app.data.agent.model.WorkKind
import com.animeow.app.data.agent.tools.AgentTool
import com.animeow.app.data.agent.tools.AgentToolRegistry
import com.animeow.app.data.agent.tools.GetWorkDetailTool
import com.animeow.app.data.agent.tools.ProposalExecutor
import com.animeow.app.data.agent.tools.ProposeAddWorksTool
import com.animeow.app.data.agent.tools.ProposeManageTagsTool
import com.animeow.app.data.agent.tools.ProposeSeriesChangesTool
import com.animeow.app.data.agent.tools.ProposeUpdateWorksTool
import com.animeow.app.data.agent.tools.QueryAppKnowledgeTool
import com.animeow.app.data.agent.tools.QueryLibraryTool
import com.animeow.app.data.agent.tools.RunLibraryDiagnosticsTool
import com.animeow.app.data.agent.tools.ToolExecutionContext
import com.animeow.app.data.agent.tools.ToolExecutionResult
import com.animeow.app.data.audio.AudioWork
import com.animeow.app.data.games.GameEntity
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.remote.DiscoveryPreferenceProfile
import com.animeow.app.data.remote.DiscoveryRepository
import com.animeow.app.data.remote.RemoteAnime
import com.animeow.app.data.remote.RemoteCatalogSource
import com.animeow.app.data.remote.recommendedDiscoveryOutcome
import com.animeow.app.ui.agent.AgentSessionController
import com.animeow.app.ui.agent.ModelSwitchPrompt
import com.animeow.app.ui.agent.PersonaSwitchPrompt
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MobileParityAndCostOptimizationTest {
    private lateinit var context: Context
    private lateinit var agentDb: AgentDatabase
    private lateinit var mainDb: AniMeowDatabase
    private lateinit var toolCtx: ToolExecutionContext
    private lateinit var executor: ProposalExecutor

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        agentDb = AgentDatabase.createInMemory(context)
        mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        toolCtx = ToolExecutionContext(
            sessionId = 1L,
            spoilerShieldEnabled = true,
            mainDatabase = mainDb,
            libraryRepository = LibraryRepository(mainDb),
            characterRepository = CharacterRepository(mainDb, context),
            discoveryRepository = DiscoveryRepository(context),
            agentDao = agentDb.agentDao(),
        )
        executor = ProposalExecutor(mainDb, agentDb.agentDao())
    }

    @After
    fun tearDown() {
        agentDb.close()
        mainDb.close()
    }

    @Test
    fun `discovery outcome tracks skipped owned count accurately`() {
        val ownedA = RemoteAnime(RemoteCatalogSource.BANGUMI, "1", "已收藏作品A", score = 9.0, ratingCount = 5000, airDate = "2024-01-01")
        val ownedB = RemoteAnime(RemoteCatalogSource.ANILIST, "2", "Owned B", originalTitle = "已收藏原名B", score = 8.5, ratingCount = 3000, airDate = "2024-02-01")
        val fresh = RemoteAnime(RemoteCatalogSource.BANGUMI, "3", "未收藏佳作", score = 8.8, ratingCount = 4000, airDate = "2024-03-01", tags = listOf("剧情"))
        val profile = DiscoveryPreferenceProfile(
            owned = setOf("bangumi:1"),
            ownedTitles = setOf("已收藏原名b"),
        )
        val outcome = recommendedDiscoveryOutcome(listOf(ownedA, ownedB, fresh), profile, LocalDate.of(2026, 11, 27))
        assertEquals(listOf(fresh), outcome.items)
        assertEquals(2, outcome.skippedOwnedCount)
    }

    @Test
    fun `all four media kinds support full update add detail diagnostics and revert`() = runBlocking {
        val dao = mainDb.libraryDao()
        val gameDao = mainDb.gameDao()
        val audioDao = mainDb.audioWorkDao()

        val bookId = dao.insertAnime(AnimeEntity(title = "败犬轻小说", subjectType = "book", mediaFormat = "轻小说", status = "在读", bookReadVolumes = 2))
        val gameId = gameDao.insert(GameEntity(title = "测试Galgame", status = "想玩", developer = "旧社", playMinutes = 30))
        val audioId = audioDao.insert(AudioWork(title = "测试音声", status = "想听", circle = "旧社团", listenedSeconds = 60))

        // Update all 3 kinds with cross-kind status normalization and extended fields
        val updateRes = ProposeUpdateWorksTool().execute(
            JSONObject().put(
                "operations",
                JSONArray()
                    .put(JSONObject().put("kind", "book").put("work_id", bookId).put("book_read_volumes", 5).put("studio", "小学馆"))
                    .put(JSONObject().put("kind", "game").put("work_id", gameId).put("status", "已完成").put("developer", "新社").put("platforms", "PC").put("external_source", "vndb").put("external_id", "v123"))
                    .put(JSONObject().put("kind", "audio").put("work_id", audioId).put("status", "看完").put("circle", "新社团").put("voice_actors", "声优A").put("work_code", "RJ123456")),
            ),
            toolCtx,
        )
        assertTrue(updateRes.success)
        val updatePid = updateRes.payload.getString("proposalId")
        assertTrue(executor.applyProposal(updatePid).success)

        assertEquals(5, dao.getAnime(bookId)!!.bookReadVolumes)
        assertEquals("小学馆", dao.getAnime(bookId)!!.studio)
        val gAfter = gameDao.get(gameId)!!
        assertEquals("已玩", gAfter.status)
        assertEquals("新社", gAfter.developer)
        assertEquals("v123", gAfter.vndbId)
        val aAfter = audioDao.get(audioId)!!
        assertEquals("已听", aAfter.status)
        assertEquals("新社团", aAfter.circle)
        assertEquals("声优A", aAfter.voiceActors)
        assertEquals("RJ123456", aAfter.workCode)

        // Detail & diagnostics parity
        val detailRes = GetWorkDetailTool().execute(
            JSONObject().put(
                "items",
                JSONArray()
                    .put(JSONObject().put("kind", "book").put("work_id", bookId))
                    .put(JSONObject().put("kind", "game").put("work_id", gameId))
                    .put(JSONObject().put("kind", "audio").put("work_id", audioId)),
            ),
            toolCtx,
        )
        assertEquals(3, detailRes.payload.getJSONArray("items").length())

        val diagRes = RunLibraryDiagnosticsTool().execute(JSONObject(), toolCtx)
        assertEquals(1, diagRes.payload.getInt("totalActiveGames"))
        assertEquals(1, diagRes.payload.getInt("totalActiveAudios"))

        // Revert restores all extended fields cleanly
        assertTrue(executor.revertProposal(updatePid).success)
        assertEquals(2, dao.getAnime(bookId)!!.bookReadVolumes)
        assertEquals("想玩", gameDao.get(gameId)!!.status)
        assertNull(gameDao.get(gameId)!!.vndbId)
        assertEquals("想听", audioDao.get(audioId)!!.status)
        assertEquals("", audioDao.get(audioId)!!.workCode)

        // Delete empty media series (game) and revert
        val msId = mainDb.mediaSeriesDao().insert(MediaSeriesEntity(kind = MediaSeriesKind.GAME.name, name = "空游戏系列"))
        val delSeriesRes = ProposeSeriesChangesTool().execute(
            JSONObject().put("action", "delete_empty").put("series_kind", "game").put("series_id", msId),
            toolCtx,
        )
        assertTrue(delSeriesRes.success)
        val delPid = delSeriesRes.payload.getString("proposalId")
        assertTrue(executor.applyProposal(delPid).success)
        assertNotNull(mainDb.mediaSeriesDao().get(msId)!!.deletedAt)
        assertTrue(executor.revertProposal(delPid).success)
        assertNull(mainDb.mediaSeriesDao().get(msId)!!.deletedAt)

        // Add game & audio works with normalized fields
        val addRes = ProposeAddWorksTool().execute(
            JSONObject().put(
                "works",
                JSONArray()
                    .put(JSONObject().put("kind", "game").put("title", "新游戏").put("status", "想看").put("external_source", "vndb").put("external_id", "v999"))
                    .put(JSONObject().put("kind", "audio").put("title", "新音声").put("work_code", "RJ654321")),
            ),
            toolCtx,
        )
        assertTrue(addRes.success)
        assertTrue(executor.applyProposal(addRes.payload.getString("proposalId")).success)
        assertNotNull(gameDao.byVndbId("v999"))
    }

    @Test
    fun `batch limits, snapshot slicing, and BATCH_LIMIT_EXCEEDED fallback work properly`() = runBlocking {
        val dao = mainDb.libraryDao()
        repeat(250) { i ->
            dao.insertAnime(AnimeEntity(title = "批量番剧 $i", status = "想看"))
        }
        val queryRes = QueryLibraryTool().execute(JSONObject().put("kind", "anime").put("complete", true), toolCtx)
        val snapId = queryRes.payload.getString("snapshotId")

        // Batch 1 (0..199)
        val batch1 = ProposeUpdateWorksTool().execute(
            JSONObject()
                .put("snapshot_id", snapId)
                .put("batch_offset", 0)
                .put("batch_limit", 200)
                .put("patch", JSONObject().put("status", "在看")),
            toolCtx,
        )
        assertTrue(batch1.success)
        assertEquals(200, batch1.payload.getInt("itemCount"))
        val meta1 = batch1.payload.getJSONObject("batch")
        assertTrue(meta1.getBoolean("hasMoreBatches"))
        assertEquals(200, meta1.getInt("nextBatchOffset"))

        // Batch 2 (200..249)
        val batch2 = ProposeUpdateWorksTool().execute(
            JSONObject()
                .put("snapshot_id", snapId)
                .put("batch_offset", 200)
                .put("batch_limit", 200)
                .put("patch", JSONObject().put("status", "在看")),
            toolCtx,
        )
        assertTrue(batch2.success)
        assertEquals(50, batch2.payload.getInt("itemCount"))
        assertFalse(batch2.payload.getJSONObject("batch").getBoolean("hasMoreBatches"))

        // Tag snapshot batching
        val tagBatch = ProposeManageTagsTool().execute(
            JSONObject()
                .put("snapshot_id", snapId)
                .put("batch_offset", 0)
                .put("batch_limit", 200)
                .put("add_tags", JSONArray().put("补番")),
            toolCtx,
        )
        assertTrue(tagBatch.success)
        assertEquals(200, tagBatch.payload.getInt("itemCount"))

        // Explicit array over limit returns BATCH_LIMIT_EXCEEDED without tripping circuit breaker
        val oversized = JSONArray()
        repeat(205) { idx ->
            oversized.put(JSONObject().put("kind", "anime").put("work_id", idx + 1).put("status", "在看"))
        }
        val err = ProposeUpdateWorksTool().execute(JSONObject().put("operations", oversized), toolCtx)
        assertFalse(err.success)
        assertEquals("BATCH_LIMIT_EXCEEDED", err.errorCode)
        assertFalse(err.countTowardCircuitBreaker)
        assertEquals(2, err.payload.getInt("totalBatches"))
    }

    @Test
    fun `roleplay tool isolation, prefix-cache stability, parallel read-only, and compactor threshold`() = runBlocking {
        // 1. Pure roleplay with allowLibraryRead=true exposes strictly 5 safe tools
        val roleplayTools = AgentToolRegistry.createPhase4(
            personaMode = PersonaMode.PURE_ROLEPLAY,
            allowLibraryRead = true,
            enableDeepSeekWebTools = true,
        ).toOpenAiToolsJson()
        val roleplayNames = (0 until roleplayTools.length()).map {
            roleplayTools.getJSONObject(it).getJSONObject("function").getString("name")
        }.toSet()
        assertEquals(
            setOf("get_library_overview", "query_library", "get_work_detail", "list_taxonomy", "manage_memory"),
            roleplayNames,
        )

        // 2. Pure roleplay runtime context is empty on same-day follow-up without attached work
        val emptyCtx = PromptAssembler.buildRuntimeContext(
            currentDate = "2026-11-27",
            attachedWork = null,
            spoilerShieldEnabled = true,
            recentProposalsSummary = "- prop_1 | test",
            quickProgressDirectWrite = true,
            personaMode = PersonaMode.PURE_ROLEPLAY,
            previousDate = "2026-11-27",
        )
        assertEquals("", emptyCtx)

        // 3. Compactor ignores intermediate tool messages when counting visible turns
        val now = Instant.now().toString()
        val toolHeavyHistory = buildList {
            add(AgentMessageEntity(id = 1, sessionId = 1, role = "user", content = "整理一下", createdAt = now))
            repeat(30) { idx ->
                add(AgentMessageEntity(id = (idx * 2 + 2).toLong(), sessionId = 1, role = "assistant", content = "", toolCallsJson = "[]", createdAt = now))
                add(AgentMessageEntity(id = (idx * 2 + 3).toLong(), sessionId = 1, role = "tool", content = "ok", toolCallId = "c$idx", toolName = "query_library", createdAt = now))
            }
            add(AgentMessageEntity(id = 99, sessionId = 1, role = "assistant", content = "好了", createdAt = now))
        }
        assertFalse(ConversationCompactor.shouldAutoCompact(toolHeavyHistory, null))

        // 4. Parallel read-only execution preserves deterministic call order & blocks webSearch in pure roleplay
        val dao = agentDb.agentDao()
        dao.upsertPersona(
            AgentPersonaEntity(
                id = "rp_card",
                name = "测试角色",
                summary = "简介",
                mode = PersonaMode.PURE_ROLEPLAY.wireValue,
                systemPrompt = "你是测试角色。",
                allowLibraryRead = true,
                createdAt = now,
                updatedAt = now,
            ),
        )
        val sid = dao.insertSession(
            AgentSessionEntity(
                title = "新对话",
                personaId = "rp_card",
                webSearchEnabled = true,
                createdAt = now,
                updatedAt = now,
            ),
        )
        val orderLog = mutableListOf<String>()
        val slowTool = object : AgentTool {
            override val name = "slow_read"
            override val statusHint = "读1"
            override val description = "slow"
            override val parametersSchema = JSONObject().put("type", "object")
            override val isParallelSafeReadOnly = true
            override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
                delay(40)
                orderLog += "slow"
                return ToolExecutionResult.ok(JSONObject().put("v", 1))
            }
        }
        val fastTool = object : AgentTool {
            override val name = "fast_read"
            override val statusHint = "读2"
            override val description = "fast"
            override val parametersSchema = JSONObject().put("type", "object")
            override val isParallelSafeReadOnly = true
            override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
                orderLog += "fast"
                return ToolExecutionResult.ok(JSONObject().put("v", 2))
            }
        }
        var step = 0
        var capturedWebMode: NativeWebSearchMode? = null
        val orchestrator = AgentOrchestrator(dao, AgentToolRegistry(listOf(slowTool, fastTool))) { req, _ ->
            step += 1
            capturedWebMode = req.webSearchMode
            if (step == 1) {
                LlmStreamOutcome.Success(
                    content = "",
                    reasoningContent = "",
                    toolCalls = listOf(
                        ToolCallRecord("id_1", "slow_read", "{}"),
                        ToolCallRecord("id_2", "fast_read", "{}"),
                    ),
                    finishReason = "tool_calls",
                    usage = TokenUsage(50, 10, 0, 60),
                )
            } else {
                LlmStreamOutcome.Success(
                    content = "（微笑）“都看好了。”",
                    reasoningContent = "",
                    toolCalls = emptyList(),
                    finishReason = "stop",
                    usage = TokenUsage(80, 10, 50, 90),
                )
            }
        }
        val res = orchestrator.runTurn(
            sessionId = sid,
            userText = "查一下",
            settings = AgentSettings(),
            apiKey = "sk-test",
            spoilerShieldEnabled = true,
            attachedWork = null,
            toolContext = toolCtx.copy(sessionId = sid),
        )
        assertEquals(AgentRunStatus.COMPLETED, res.status)
        assertEquals(NativeWebSearchMode.NONE, capturedWebMode)
        // fastTool finished before slowTool because they ran concurrently
        assertEquals(listOf("fast", "slow"), orderLog)
        // But persisted tool messages preserve call order: id_1 then id_2
        val toolMsgs = dao.getMessages(sid).filter { it.role == "tool" }
        assertEquals(listOf("id_1", "id_2"), toolMsgs.map { it.toolCallId })
    }

    @Test
    fun `last active session persists and model or persona switch prompts never get missed`() = runBlocking {
        val prefs = AgentSettingsPreferences(context)
        prefs.saveLastActiveSessionId(42L)
        assertEquals(42L, prefs.loadLastActiveSessionId())

        val dao = agentDb.agentDao()
        val now = Instant.now().toString()
        val sid = dao.insertSession(
            AgentSessionEntity(
                title = "已有历史对话",
                lastProviderId = "deepseek",
                lastModel = "deepseek-chat",
                createdAt = now,
                updatedAt = now,
            ),
        )
        val session = dao.getSession(sid)!!
        val history = listOf(
            AgentMessageEntity(id = 1L, sessionId = sid, role = "user", content = "你好", createdAt = now),
            AgentMessageEntity(id = 2L, sessionId = sid, role = "assistant", content = "你好！", createdAt = now),
        )

        val currentSidFlow = MutableStateFlow<Long?>(sid)
        val attachedFlow = MutableStateFlow<com.animeow.app.data.agent.model.AgentWorkContext?>(null)
        val personaPromptFlow = MutableStateFlow<PersonaSwitchPrompt?>(null)
        val modelPromptFlow = MutableStateFlow<ModelSwitchPrompt?>(null)
        val noticeFlow = MutableStateFlow<String?>(null)

        val controller = AgentSessionController(
            scope = this,
            agentDao = dao,
            settingsPrefs = prefs,
            runManager = AgentRunManager(
                scope = this,
                agentDatabase = agentDb,
                mainDatabase = mainDb,
                libraryRepository = LibraryRepository(mainDb),
                characterRepository = CharacterRepository(mainDb, context),
                discoveryRepository = DiscoveryRepository(context),
                settingsPreferences = prefs,
            ),
            currentSessionId = currentSidFlow,
            attachedWorkState = attachedFlow,
            personaSwitchPrompt = personaPromptFlow,
            modelSwitchPrompt = modelPromptFlow,
            noticeMessage = noticeFlow,
            restoreWork = {},
        )

        val nextProfile = AgentModelProfileEntity(
            id = "prof_zhipu",
            name = "智谱",
            providerId = "zhipu",
            providerName = "智谱 AI",
            endpoint = "https://open.bigmodel.cn/api/paas/v4",
            model = "glm-5.3-flash",
            createdAt = now,
            updatedAt = now,
        )
        controller.requestModelProfileChange(
            session = session,
            messages = history,
            currentEffectiveProfileId = null,
            currentModelLabel = "默认模型（deepseek-chat）",
            currentProviderId = "deepseek",
            nextProfileEntity = nextProfile,
            defaultProfile = AgentModelProfile(),
        )
        assertNotNull(modelPromptFlow.value)
        assertTrue(modelPromptFlow.value!!.isCrossProvider)

        // Switching from default custom persona back to built-in assistant still triggers prompt
        controller.requestPersonaChange(
            session = session,
            messages = history,
            currentEffectivePersonaId = "custom_card_1",
            currentEffectivePersonaName = "芙莉莲",
            currentMode = PersonaMode.PURE_ROLEPLAY,
            nextPersonaId = null,
            nextPersonaName = "追番搭子",
            nextMode = PersonaMode.ASSISTANT,
        )
        assertNotNull(personaPromptFlow.value)
        assertNotNull(personaPromptFlow.value!!.modeChangedNote)
        assertNull(personaPromptFlow.value!!.nextPersonaId)
    }

    @Test
    fun `app knowledge tool finds updated 230 manual guides`() = runBlocking {
        val res = QueryAppKnowledgeTool().execute(JSONObject().put("topic", "聊天卡 分批 自动补页"), toolCtx)
        assertTrue(res.success)
        assertTrue(res.payload.getJSONArray("matchedGuides").length() > 0)
    }
}
