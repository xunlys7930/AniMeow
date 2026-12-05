package com.animeow.app.data.agent.runtime

import androidx.compose.ui.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.llm.NativeWebSearchMode
import com.animeow.app.data.agent.llm.SseAssembleOutcome
import com.animeow.app.data.agent.llm.SseFrameAssembler
import com.animeow.app.data.agent.llm.resolveNativeWebSearchMode
import com.animeow.app.data.agent.llm.validatePublicFetchUrl
import com.animeow.app.data.agent.model.MessageVariant
import com.animeow.app.data.agent.tools.AgentToolRegistry
import com.animeow.app.data.agent.tools.ManageAssistantConfigTool
import com.animeow.app.data.agent.tools.ToolExecutionContext
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.remote.DiscoveryRepository
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.ui.agent.formatRoleplayAnnotatedText
import java.time.Instant
import kotlinx.coroutines.runBlocking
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
class Phase4AgentFeaturesTest {
    private lateinit var agentDb: AgentDatabase
    private lateinit var mainDb: AniMeowDatabase

    @Before
    fun setup() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        agentDb = AgentDatabase.createInMemory(ctx)
        mainDb = Room.inMemoryDatabaseBuilder(ctx, AniMeowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        agentDb.close()
        mainDb.close()
    }

    @Test
    fun titleCleanerStripsPrefixesQuotesAndShortOrLongOutput() {
        assertEquals("十月新番推荐", SessionTitleSummarizer.cleanGeneratedTitle("标题：「十月新番推荐」！\n多余说明"))
        assertEquals("Title: 芙莉莲".take(22).let { SessionTitleSummarizer.cleanGeneratedTitle("Title: \"芙莉莲\"") }, "芙莉莲")
        assertNull(SessionTitleSummarizer.cleanGeneratedTitle("啊"))
        val longTitle = "一二三四五六七八九十一二三四五六七八九十一二三四五"
        assertEquals(22, SessionTitleSummarizer.cleanGeneratedTitle(longTitle)?.length)
    }

    @Test
    fun atomicTitleUpdateRespectsCustomizedAndChangedTitle() = runBlocking {
        val dao = agentDb.agentDao()
        val now = Instant.now().toString()
        val sid = dao.insertSession(
            AgentSessionEntity(title = "新对话", titleCustomized = false, createdAt = now, updatedAt = now),
        )
        // Simulate user renaming before summarizer returns
        val current = dao.getSession(sid)!!
        dao.updateSession(current.copy(title = "我的自定义标题", titleCustomized = true))

        val rowsUpdated = dao.updateSessionTitleIfMatches(sid, "新对话", "AI总结标题", now)
        assertEquals(0, rowsUpdated)
        assertEquals("我的自定义标题", dao.getSession(sid)?.title)
    }

    @Test
    fun toolRegistrySortsDeterministicallyAndIsolatesPureRoleplay() {
        val assistantTools = AgentToolRegistry.createPhase4(
            personaMode = PersonaMode.ASSISTANT,
            allowLibraryRead = true,
            enableDeepSeekWebTools = true,
        ).toOpenAiToolsJson()
        val names = (0 until assistantTools.length()).map {
            assistantTools.getJSONObject(it).getJSONObject("function").getString("name")
        }
        assertEquals(names.sorted(), names)
        assertTrue("web_search" in names)
        assertTrue("propose_update_works" in names)

        val roleplayTools = AgentToolRegistry.createPhase4(
            personaMode = PersonaMode.PURE_ROLEPLAY,
            allowLibraryRead = false,
            enableDeepSeekWebTools = true,
        ).toOpenAiToolsJson()
        assertEquals(1, roleplayTools.length())
        assertEquals("manage_memory", roleplayTools.getJSONObject(0).getJSONObject("function").getString("name"))
    }

    @Test
    fun promptAssemblerInjectsAnchorIntoLastUserWithoutConsecutiveUserTurns() {
        val now = Instant.now().toString()
        val history = listOf(
            AgentMessageEntity(id = 1, sessionId = 1, role = "user", content = "第一句", createdAt = now),
            AgentMessageEntity(id = 2, sessionId = 1, role = "assistant", content = "第一答", createdAt = now),
            AgentMessageEntity(id = 3, sessionId = 1, role = "user", content = "第二句", createdAt = now),
        )
        val arr = PromptAssembler.assembleRequestMessages(
            systemPrompt = "SYS",
            history = history,
            rollingSummary = "前情摘要内容",
            lastUserEphemeralAnchor = "[防OOC近因锚点]",
        )
        assertEquals("system", arr.getJSONObject(0).getString("role"))
        assertEquals("user", arr.getJSONObject(1).getString("role"))
        assertTrue(arr.getJSONObject(1).getString("content").contains("前情摘要内容"))
        assertEquals("assistant", arr.getJSONObject(2).getString("role"))
        assertEquals("user", arr.getJSONObject(3).getString("role"))
        assertTrue(arr.getJSONObject(3).getString("content").contains("[防OOC近因锚点]"))
        assertEquals(4, arr.length())
    }

    @Test
    fun editingPersonaRequiresFullReadBeforeOverwrite() = runBlocking {
        val dao = agentDb.agentDao()
        val now = Instant.now().toString()
        dao.upsertPersona(
            AgentPersonaEntity(
                id = "p1",
                name = "测试角色",
                summary = "简介",
                mode = PersonaMode.PURE_ROLEPLAY.wireValue,
                systemPrompt = "很长的完整人设原文" + "A".repeat(200),
                createdAt = now,
                updatedAt = now,
            ),
        )
        val appCtx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tool = ManageAssistantConfigTool()
        val toolCtx = ToolExecutionContext(
            sessionId = 1L,
            spoilerShieldEnabled = true,
            mainDatabase = mainDb,
            libraryRepository = LibraryRepository(mainDb),
            characterRepository = CharacterRepository(mainDb, appCtx),
            discoveryRepository = DiscoveryRepository(appCtx),
            agentDao = dao,
        )

        val blocked = tool.execute(
            JSONObject().put("action", "save_persona").put("persona_id", "p1").put("system_prompt", "被截断覆盖"),
            toolCtx,
        )
        assertFalse(blocked.success)
        assertEquals("REQUIRE_FULL_PERSONA_READ", blocked.errorCode)

        val read = tool.execute(
            JSONObject().put("action", "get_persona_full").put("persona_id", "p1"),
            toolCtx,
        )
        assertTrue(read.success)

        val allowed = tool.execute(
            JSONObject().put("action", "save_persona").put("persona_id", "p1").put("system_prompt", "完整更新后的人设"),
            toolCtx,
        )
        assertTrue(allowed.success)
        assertEquals("完整更新后的人设", dao.getPersona("p1")?.systemPrompt)
    }

    @Test
    fun explicitNewPersonaTypeRejectsMismatchedSaveBeforeWriting() = runBlocking {
        val dao = agentDb.agentDao()
        val appCtx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tool = ManageAssistantConfigTool()
        val toolCtx = ToolExecutionContext(
            sessionId = 1L,
            spoilerShieldEnabled = true,
            mainDatabase = mainDb,
            libraryRepository = LibraryRepository(mainDb),
            characterRepository = CharacterRepository(mainDb, appCtx),
            discoveryRepository = DiscoveryRepository(appCtx),
            agentDao = dao,
        )
        val cases = listOf(
            "帮我建一张艾莉莎的聊天卡" to PersonaMode.PURE_ROLEPLAY,
            "帮我新建一张角色卡，类型是助手卡" to PersonaMode.ASSISTANT_ROLEPLAY,
        )
        for ((request, expected) in cases) {
            val requestedMode = PersonaMode.explicitCreationMode(request)
            assertEquals(expected, requestedMode)
            val ctx = toolCtx.copy(requestedNewPersonaMode = requestedMode)
            val wrongMode = cases.first { it.second != expected }.second
            val id = "test_${expected.wireValue}"
            val args = JSONObject()
                .put("action", "save_persona")
                .put("persona_id", id)
                .put("name", "艾莉莎")
                .put("system_prompt", "你是艾莉莎。")
                .put("avatar_url", "https://example.test/avatar.png")

            assertEquals("PERSONA_MODE_MISMATCH", tool.execute(args, ctx).errorCode)
            assertEquals("PERSONA_MODE_MISMATCH", tool.execute(args.put("mode", wrongMode.wireValue), ctx).errorCode)
            assertNull(dao.getPersona(id))

            val saved = tool.execute(args.put("mode", expected.wireValue), ctx)
            assertTrue(saved.success)
            assertEquals(expected.wireValue, saved.payload.getString("mode"))
            assertEquals(expected.wireValue, dao.getPersona(id)?.mode)
        }
        assertEquals(PersonaMode.PURE_ROLEPLAY, PersonaMode.explicitCreationMode("「纯角色陪伴」"))
        assertEquals(PersonaMode.PURE_ROLEPLAY, PersonaMode.explicitCreationMode("我要聊天卡"))
        assertEquals(PersonaMode.PURE_ROLEPLAY, PersonaMode.explicitCreationMode("能给我建一张聊天卡吗？"))
        assertNull(PersonaMode.explicitCreationMode("不要建聊天卡"))
        assertNull(PersonaMode.explicitCreationMode("怎么生成聊天卡？"))
        assertNull(PersonaMode.explicitCreationMode("聊天卡和助手卡各建一张"))
    }

    @Test
    fun webSearchStrategyAndUrlValidationBlockPrivateHosts() {
        assertEquals(NativeWebSearchMode.DEEPSEEK_TOOLS, resolveNativeWebSearchMode("deepseek", "https://api.deepseek.com"))
        assertEquals(NativeWebSearchMode.DASHSCOPE_ENABLE_SEARCH, resolveNativeWebSearchMode("dashscope", "https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertEquals(NativeWebSearchMode.ZHIPU_WEB_SEARCH, resolveNativeWebSearchMode("zhipu", "https://open.bigmodel.cn/api/paas/v4"))
        assertEquals(NativeWebSearchMode.MOONSHOT_BUILTIN, resolveNativeWebSearchMode("moonshot", "https://api.moonshot.cn/v1"))
        assertEquals(NativeWebSearchMode.OPENROUTER_ONLINE, resolveNativeWebSearchMode("openrouter", "https://openrouter.ai/api/v1"))
        assertEquals(NativeWebSearchMode.NONE, resolveNativeWebSearchMode("openai", "https://api.openai.com/v1"))

        assertEquals("https://bgm.tv/subject/1", validatePublicFetchUrl("https://bgm.tv/subject/1"))
        listOf(
            "http://localhost:8080",
            "http://127.0.0.1/admin",
            "http://192.168.1.1/status",
            "http://10.0.0.1/",
            "http://[::1]/",
            "file:///etc/passwd",
        ).forEach { bad ->
            val failed = runCatching { validatePublicFetchUrl(bad) }.isFailure
            assertTrue("Should block $bad", failed)
        }
    }

    @Test
    fun sseAssemblerCollectsAndDeduplicatesCitations() {
        val assembler = SseFrameAssembler()
        assembler.ingestDataLine(
            """{"choices":[{"delta":{"content":"答案"},"annotations":[{"url_citation":{"url":"https://bgm.tv/1","title":"Bangumi"}}]}],"citations":["https://bgm.tv/1",{"url":"https://anilist.co/2","title":"AniList"}]}""",
        )
        assembler.ingestDataLine("[DONE]")
        val outcome = assembler.finalize() as SseAssembleOutcome.Complete
        assertEquals(2, outcome.webCitations.size)
        assertEquals("Bangumi", outcome.webCitations[0].title)
        assertEquals("AniList", outcome.webCitations[1].title)
    }

    @Test
    fun slashSkillResolutionAndRoleplayDualColorFormatting() {
        val resolved = AgentSkillCatalog.resolveSlashCommand("/整理 帮我看看缺封面的", emptyList())
        assertNotNull(resolved)
        assertEquals("organize", resolved?.slug)
        assertEquals("帮我看看缺封面的", resolved?.remainingInput)

        val annotated = formatRoleplayAnnotatedText(
            raw = "（轻轻叹气）“我才没有担心你呢。”",
            dialogueColor = Color.Red,
            narrationColor = Color.Gray,
            normalColor = Color.Black,
        )
        assertEquals("（轻轻叹气）“我才没有担心你呢。”", annotated.text)
        assertTrue(annotated.spanStyles.any { it.item.color == Color.Gray })
        assertTrue(annotated.spanStyles.any { it.item.color == Color.Red })
    }

    @Test
    fun messageVariantsRoundTripAndCompactorThreshold() {
        val v1 = MessageVariant(content = "第一版", createdAt = "2026-11-26T10:00:00Z")
        val v2 = MessageVariant(content = "第二版", createdAt = "2026-11-26T10:01:00Z")
        val encoded = MessageVariant.listToJsonString(listOf(v1, v2))
        val decoded = MessageVariant.listFromJsonString(encoded)
        assertEquals(2, decoded.size)
        assertEquals("第二版", decoded[1].content)

        val now = Instant.now().toString()
        val msgs = (1..30).map { idx ->
            AgentMessageEntity(id = idx.toLong(), sessionId = 1L, role = "user", content = "msg $idx", createdAt = now)
        }
        assertTrue(ConversationCompactor.shouldAutoCompact(msgs, null))
        assertFalse(ConversationCompactor.shouldAutoCompact(msgs, 25L))
    }
}
