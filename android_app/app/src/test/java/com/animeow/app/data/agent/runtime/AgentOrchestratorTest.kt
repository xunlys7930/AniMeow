package com.animeow.app.data.agent.runtime

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import com.animeow.app.data.agent.tools.AgentTool
import com.animeow.app.data.agent.tools.AgentToolRegistry
import com.animeow.app.data.agent.tools.ReadToolArtifactTool
import com.animeow.app.data.agent.tools.ToolExecutionContext
import com.animeow.app.data.agent.tools.ToolExecutionResult
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.remote.DiscoveryRepository
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentOrchestratorTest {
    private lateinit var context: Context
    private lateinit var agentDb: AgentDatabase
    private lateinit var mainDb: AniMeowDatabase
    private lateinit var toolContext: ToolExecutionContext

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        agentDb = AgentDatabase.createInMemory(context)
        mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val libRepo = LibraryRepository(mainDb)
        val charRepo = CharacterRepository(mainDb, context)
        val discRepo = DiscoveryRepository(context)
        toolContext = ToolExecutionContext(
            sessionId = 1L,
            spoilerShieldEnabled = true,
            mainDatabase = mainDb,
            libraryRepository = libRepo,
            characterRepository = charRepo,
            discoveryRepository = discRepo,
            agentDao = agentDb.agentDao(),
        )
    }

    @After
    fun tearDown() {
        agentDb.close()
        mainDb.close()
    }

    private suspend fun createSession(): Long = agentDb.agentDao().insertSession(
        AgentSessionEntity(
            title = "新对话",
            createdAt = Instant.now().toString(),
            updatedAt = Instant.now().toString(),
        ),
    )

    @Test
    fun `spills large tool output to artifact and supports read_tool_artifact`() = runBlocking {
        val sid = createSession()
        val hugePayload = "A".repeat(AgentOrchestrator.ARTIFACT_SPILL_THRESHOLD_CHARS + 500)
        val fakeTool = object : AgentTool {
            override val name = "huge_tool"
            override val statusHint = "测试"
            override val description = "huge"
            override val parametersSchema = JSONObject().put("type", "object")
            override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext) =
                ToolExecutionResult.ok(JSONObject().put("big", hugePayload))
        }
        val registry = AgentToolRegistry(listOf(fakeTool, ReadToolArtifactTool()))
        var step = 0
        var capturedArtifactId = ""
        val orchestrator = AgentOrchestrator(agentDb.agentDao(), registry) { req, _ ->
            step += 1
            when (step) {
                1 -> LlmStreamOutcome.Success(
                    content = "",
                    reasoningContent = "",
                    toolCalls = listOf(ToolCallRecord("c1", "huge_tool", "{}")),
                    finishReason = "tool_calls",
                    usage = TokenUsage(100, 10, 0, 110),
                )
                2 -> {
                    val toolMsg = req.messages.getJSONObject(req.messages.length() - 1).getString("content")
                    val obj = JSONObject(toolMsg)
                    assertTrue(obj.optBoolean("spilled"))
                    capturedArtifactId = obj.getString("artifactId")
                    LlmStreamOutcome.Success(
                        content = "",
                        reasoningContent = "",
                        toolCalls = listOf(
                            ToolCallRecord("c2", "read_tool_artifact", JSONObject().put("artifact_id", capturedArtifactId).put("limit", 1000).toString()),
                        ),
                        finishReason = "tool_calls",
                        usage = TokenUsage(200, 10, 100, 210),
                    )
                }
                else -> LlmStreamOutcome.Success(
                    content = "已读取完毕",
                    reasoningContent = "",
                    toolCalls = emptyList(),
                    finishReason = "stop",
                    usage = TokenUsage(300, 20, 200, 320),
                )
            }
        }

        val res = orchestrator.runTurn(
            sessionId = sid,
            userText = "查大数据",
            settings = AgentSettings(),
            apiKey = "sk-test-key",
            spoilerShieldEnabled = true,
            attachedWork = null,
            toolContext = toolContext.copy(sessionId = sid),
        )
        assertEquals(AgentRunStatus.COMPLETED, res.status)
        assertNotNull(agentDb.agentDao().getArtifact(capturedArtifactId))
        val logs = agentDb.agentDao().getRunLogs(sid)
        assertEquals(1, logs.size)
        assertEquals(600, logs.first().promptTokens)
        assertEquals(300, logs.first().cachedPromptTokens)
    }

    @Test
    fun `wrap up step keeps tools non-empty and intercepts extra tool calls`() = runBlocking {
        val sid = createSession()
        val dummyTool = object : AgentTool {
            override val name = "step_tool"
            override val statusHint = "测试"
            override val description = "step"
            override val parametersSchema = JSONObject().put("type", "object")
            override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext) =
                ToolExecutionResult.ok(JSONObject().put("n", args.optInt("n")))
        }
        val registry = AgentToolRegistry(listOf(dummyTool))
        var step = 0
        val orchestrator = AgentOrchestrator(agentDb.agentDao(), registry) { req, _ ->
            step += 1
            assertTrue(req.tools.length() > 0)
            LlmStreamOutcome.Success(
                content = if (step > AgentSettings().maxSteps) "已整理" else "",
                reasoningContent = "",
                toolCalls = listOf(ToolCallRecord("c_$step", "step_tool", """{"n":$step}""")),
                finishReason = "tool_calls",
                usage = null,
            )
        }

        val res = orchestrator.runTurn(
            sessionId = sid,
            userText = "循环查",
            settings = AgentSettings(),
            apiKey = "sk-test-key",
            spoilerShieldEnabled = true,
            attachedWork = null,
            toolContext = toolContext.copy(sessionId = sid),
        )
        assertEquals(AgentRunStatus.GUARD_STOPPED, res.status)
        assertEquals(AgentSettings().maxSteps, agentDb.agentDao().getRunLogs(sid).first().toolCallCount)
    }

    @Test
    fun `soft deadline keeps tool results and stops further tool execution`() = runBlocking {
        val sid = createSession()
        var now = 0L
        var calls = 0
        val tool = object : AgentTool {
            override val name = "clock_tool"
            override val statusHint = "查询"
            override val description = "查询"
            override val parametersSchema = JSONObject().put("type", "object")
            override suspend fun execute(args: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult {
                calls++
                now = AgentOrchestrator.RUN_TIMEOUT_MS - AgentOrchestrator.WRAP_UP_RESERVE_MS
                return ToolExecutionResult.ok(JSONObject().put("found", "保留的结果"))
            }
        }
        var step = 0
        val orchestrator = AgentOrchestrator(agentDb.agentDao(), AgentToolRegistry(listOf(tool)), monotonicMillis = { now }) { request, _ ->
            step++
            if (step == 2) {
                assertTrue(request.messages.toString().contains("保留的结果"))
                assertTrue(request.messages.toString().contains("时间即将用完"))
            }
            LlmStreamOutcome.Success(
                content = if (step == 2) "已汇总" else "",
                reasoningContent = "",
                toolCalls = listOf(ToolCallRecord("clock_$step", tool.name, "{}")),
                finishReason = "tool_calls",
                usage = null,
            )
        }
        val result = orchestrator.runTurn(sid, "查资料", AgentSettings(), "sk-test-key", true, null, toolContext.copy(sessionId = sid))
        assertEquals(1, calls)
        assertEquals(2, step)
        assertEquals(AgentRunStatus.GUARD_STOPPED, result.status)
        assertEquals("已汇总", result.finalContent)
    }

    @Test
    fun `compaction archives exact tool output and links older archives without splitting a turn`() = runBlocking {
        val sid = createSession()
        val dao = agentDb.agentDao()
        val settings = AgentSettings()
        suspend fun addTurns(from: Int, through: Int) {
            for (index in from..through) {
                val time = Instant.now().toString()
                dao.insertMessage(AgentMessageEntity(sessionId = sid, role = "user", content = "查询$index", createdAt = time))
                dao.insertMessage(AgentMessageEntity(sessionId = sid, role = "assistant", content = "", toolCallsJson = "[]", createdAt = time))
                dao.insertMessage(
                    AgentMessageEntity(sessionId = sid, role = "tool", content = "精确结果$index", toolName = "test", toolCallId = "tool_$index", createdAt = time),
                )
                dao.insertMessage(AgentMessageEntity(sessionId = sid, role = "assistant", content = "完成$index", createdAt = time))
            }
        }
        addTurns(1, 8)
        assertNotNull(ConversationCompactor.compactNow(sid, settings.activeProfile, "", dao))
        val firstCutoff = requireNotNull(dao.getSession(sid)?.summaryThroughMessageId)
        val firstId = ConversationCompactor.archiveId(sid, firstCutoff)
        assertEquals("user", dao.getMessages(sid).first { it.id > firstCutoff }.role)

        addTurns(9, 16)
        assertNotNull(ConversationCompactor.compactNow(sid, settings.activeProfile, "", dao))
        val latestId = ConversationCompactor.archiveId(sid, requireNotNull(dao.getSession(sid)?.summaryThroughMessageId))
        val artifactTool = ReadToolArtifactTool()
        val latest = artifactTool.execute(JSONObject().put("artifact_id", latestId), toolContext.copy(sessionId = sid))
        val latestArchive = JSONObject(latest.payload.getString("content"))
        assertEquals(firstId, latestArchive.getString("previousArtifactId"))
        val original = artifactTool.execute(JSONObject().put("artifact_id", firstId), toolContext.copy(sessionId = sid))
        assertTrue(original.payload.getString("content").contains("精确结果1"))
        assertFalse(artifactTool.execute(JSONObject().put("artifact_id", firstId), toolContext.copy(sessionId = sid + 1)).success)

        val orchestrator = AgentOrchestrator(dao, AgentToolRegistry(listOf(artifactTool))) { request, _ ->
            assertTrue(request.messages.toString().contains(latestId))
            LlmStreamOutcome.Success("已读", "", emptyList(), "stop", null)
        }
        val result = orchestrator.runTurn(sid, "哪条记录", settings, "sk-test-key", true, null, toolContext.copy(sessionId = sid))
        assertEquals(AgentRunStatus.COMPLETED, result.status)
    }

    @Test
    fun `cancelling turn persists partial stopped message and STOPPED run log`() = runBlocking {
        val sid = createSession()
        val registry = AgentToolRegistry(emptyList())
        val started = CompletableDeferred<Unit>()
        val orchestrator = AgentOrchestrator(agentDb.agentDao(), registry) { _, onDelta ->
            onDelta("已经输出的前半句", "")
            started.complete(Unit)
            CompletableDeferred<LlmStreamOutcome>().await()
        }

        val job = launch {
            try {
                orchestrator.runTurn(
                    sessionId = sid,
                    userText = "讲讲设定",
                    settings = AgentSettings(),
                    apiKey = "sk-test-key",
                    spoilerShieldEnabled = true,
                    attachedWork = null,
                    toolContext = toolContext.copy(sessionId = sid),
                )
            } catch (_: CancellationException) {
            }
        }
        started.await()
        job.cancel()
        job.join()

        val msgs = agentDb.agentDao().getMessages(sid)
        assertTrue(msgs.any { it.role == "assistant" && it.stopped && it.content == "已经输出的前半句" })
        val logs = agentDb.agentDao().getRunLogs(sid)
        assertEquals(AgentRunStatus.STOPPED.wireValue, logs.first().status)
    }
}
