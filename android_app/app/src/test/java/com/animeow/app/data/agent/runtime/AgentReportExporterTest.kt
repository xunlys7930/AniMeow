package com.animeow.app.data.agent.runtime

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.db.AgentMessageEntity
import com.animeow.app.data.agent.db.AgentRunLogEntity
import com.animeow.app.data.agent.db.AgentSessionEntity
import java.time.Instant
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentReportExporterTest {
    private lateinit var db: AgentDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = AgentDatabase.createInMemory(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `full and sanitized reports redact secrets and sanitized omits private titles and content`() = runBlocking {
        val dao = db.agentDao()
        val secretKey = "sk-super-secret-99887766"
        val privateBook = "秘密轻小说标题XYZ"
        val privateReview = "我的私人短评ABC"
        val sid = dao.insertSession(
            AgentSessionEntity(
                title = "关于$privateBook",
                attachedWorkKind = "book",
                attachedWorkId = 7L,
                attachedWorkTitle = privateBook,
                createdAt = Instant.now().toString(),
                updatedAt = Instant.now().toString(),
            ),
        )
        dao.insertMessage(
            AgentMessageEntity(
                sessionId = sid,
                role = "user",
                content = "请记住$privateReview",
                createdAt = Instant.now().toString(),
            ),
        )
        dao.insertMessage(
            AgentMessageEntity(
                sessionId = sid,
                role = "assistant",
                content = "收到关于${privateBook}的记录",
                createdAt = Instant.now().toString(),
            ),
        )
        dao.upsertRunLog(
            AgentRunLogEntity(
                runId = "run_123",
                sessionId = sid,
                providerId = "deepseek",
                providerName = "DeepSeek",
                endpointHost = "api.deepseek.com",
                model = "deepseek-chat",
                status = "failed",
                errorCategory = "AUTH",
                errorSummary = "invalid key $secretKey",
                stepsCount = 1,
                toolCallCount = 1,
                toolFailureCount = 0,
                promptTokens = 100,
                cachedPromptTokens = 80,
                completionTokens = 10,
                durationMs = 350,
                stepsJson = """[{"step":1,"type":"tool_call","tool":"query_library","args":"{\"keyword\":\"$privateBook\"}","durationMs":12,"success":true,"outputChars":250}]""",
                startedAt = Instant.now().toString(),
                finishedAt = Instant.now().toString(),
            ),
        )

        val exporter = AgentReportExporter(dao)
        val full = exporter.buildFullDebugReportMarkdown(sid, "2.2.5 (50)", "Pixel", listOf(secretKey))
        val sanitized = exporter.buildSanitizedDiagnosticReport(sid, "2.2.5 (50)", "Pixel", listOf(secretKey))

        assertFalse(full.contains(secretKey))
        assertTrue(full.contains(privateBook))
        assertTrue(full.contains("80.0%"))

        assertFalse(sanitized.contains(secretKey))
        assertFalse(sanitized.contains(privateBook))
        assertFalse(sanitized.contains(privateReview))
        assertTrue(sanitized.contains("query_library"))
        assertTrue(sanitized.contains("80.0%"))
    }

    @Test
    fun agentDatabaseV4UpgradeKeepsProposal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "agent-v4.db"
        val schema = requireNotNull(javaClass.getResourceAsStream("/com.animeow.app.data.agent.db.AgentDatabase/4.json"))
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        try {
            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                    .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            val entities = schema.getJSONArray("entities")
                            for (index in 0 until entities.length()) {
                                val entity = entities.getJSONObject(index)
                                val table = entity.getString("tableName")
                                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                                val indices = entity.optJSONArray("indices")
                                for (idx in 0 until (indices?.length() ?: 0)) {
                                    db.execSQL(requireNotNull(indices).getJSONObject(idx).getString("createSql").replace("\${TABLE_NAME}", table))
                                }
                            }
                            db.execSQL(
                                "INSERT INTO agent_proposals(id, sessionId, runId, category, title, summary, status, itemsJson, createdAt, updatedAt) " +
                                    "VALUES ('prop_old', 1, 'run_old', 'library', '旧提案', '旧摘要', 'pending', '[]', 'old', 'old')",
                            )
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    }).build(),
            )
            try {
                helper.writableDatabase
            } finally {
                helper.close()
            }
            val upgraded = Room.databaseBuilder(context, AgentDatabase::class.java, name)
                .addMigrations(AgentDatabase.MIGRATION_4_5).build()
            try {
                val proposal = requireNotNull(upgraded.agentDao().getProposal("prop_old"))
                assertEquals("旧提案", proposal.title)
                assertEquals("pending", proposal.status)
                assertNull(proposal.lifecycleEventsJson)
            } finally {
                upgraded.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }
}
