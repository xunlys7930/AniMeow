package com.animeow.app.data.agent.tools

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.runtime.AgentReportExporter
import com.animeow.app.data.games.GameEntity
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.TagEntity
import com.animeow.app.data.remote.DiscoveryRepository
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
class ProposalStabilityInvariantsTest {
    private lateinit var context: Context
    private lateinit var agentDb: AgentDatabase
    private lateinit var mainDb: AniMeowDatabase
    private lateinit var executor: ProposalExecutor
    private lateinit var ctx: ToolExecutionContext
    private var sessionId: Long = 0L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        agentDb = AgentDatabase.createInMemory(context)
        mainDb = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        executor = ProposalExecutor(mainDb, agentDb.agentDao())
        runBlocking {
            sessionId = agentDb.agentDao().insertSession(
                AgentSessionEntity(
                    title = "测试会话",
                    createdAt = Instant.now().toString(),
                    updatedAt = Instant.now().toString(),
                ),
            )
        }
        ctx = ToolExecutionContext(
            sessionId = sessionId,
            runId = "run_test",
            spoilerShieldEnabled = true,
            mainDatabase = mainDb,
            libraryRepository = LibraryRepository(mainDb),
            characterRepository = CharacterRepository(mainDb, context),
            discoveryRepository = DiscoveryRepository(context),
            agentDao = agentDb.agentDao(),
        )
    }

    @After
    fun tearDown() {
        agentDb.close()
        mainDb.close()
    }

    @Test
    fun `cross kind same id 1 does not mix anime and game`() = runBlocking {
        val dao = mainDb.libraryDao()
        val gameDao = mainDb.gameDao()
        val animeId = dao.insertAnime(AnimeEntity(id = 1L, title = "动画一号", status = "在看", watchedEpisodes = 3, totalEpisodes = 12))
        val gameId = gameDao.insert(GameEntity(id = 1L, title = "游戏一号", status = "想玩", playMinutes = 0))
        assertEquals(1L, animeId)
        assertEquals(1L, gameId)

        val propRes = ProposeUpdateWorksTool().execute(
            JSONObject().put(
                "operations",
                JSONArray().put(
                    JSONObject()
                        .put("kind", "game")
                        .put("work_id", 1L)
                        .put("status", "在玩")
                        .put("play_minutes", 90),
                ),
            ),
            ctx,
        )
        assertTrue(propRes.success)
        val pid = propRes.payload.getString("proposalId")

        val apply = executor.applyProposal(pid)
        assertTrue(apply.success)
        assertEquals("在玩", gameDao.get(1L)!!.status)
        assertEquals(90L, gameDao.get(1L)!!.playMinutes)
        assertEquals("在看", dao.getAnime(1L)!!.status)
        assertEquals(3, dao.getAnime(1L)!!.watchedEpisodes)
    }

    @Test
    fun `personal_score null clears rating for anime and game and revert restores both`() = runBlocking {
        val dao = mainDb.libraryDao()
        val gameDao = mainDb.gameDao()
        val aid = dao.insertAnime(AnimeEntity(title = "评分动画", status = "看完", rating = 85, updatedAt = 100L))
        val gid = gameDao.insert(GameEntity(title = "评分游戏", status = "已玩", rating = 9))

        val propRes = ProposeUpdateWorksTool().execute(
            JSONObject().put(
                "operations",
                JSONArray()
                    .put(JSONObject().put("kind", "anime").put("work_id", aid).put("personal_score", JSONObject.NULL))
                    .put(JSONObject().put("kind", "game").put("work_id", gid).put("personal_score", JSONObject.NULL)),
            ),
            ctx,
        )
        assertTrue(propRes.success)
        val pid = propRes.payload.getString("proposalId")

        val apply = executor.applyProposal(pid)
        assertTrue(apply.success)
        assertNull(dao.getAnime(aid)!!.rating)
        assertEquals(0, gameDao.get(gid)!!.rating)

        val revert = executor.revertProposal(pid)
        assertTrue(revert.success)
        assertEquals(85, dao.getAnime(aid)!!.rating)
        assertEquals(9, gameDao.get(gid)!!.rating)
        assertEquals(ProposalStatus.REVERTED.wireValue, agentDb.agentDao().getProposal(pid)!!.status)
    }

    @Test
    fun `partial selection records appliedIndices and reverts only applied items`() = runBlocking {
        val dao = mainDb.libraryDao()
        val a0 = dao.insertAnime(AnimeEntity(title = "A0", status = "在看", watchedEpisodes = 1, totalEpisodes = 12, updatedAt = 1L))
        val a1 = dao.insertAnime(AnimeEntity(title = "A1", status = "在看", watchedEpisodes = 1, totalEpisodes = 12, updatedAt = 1L))
        val a2 = dao.insertAnime(AnimeEntity(title = "A2", status = "在看", watchedEpisodes = 1, totalEpisodes = 12, updatedAt = 1L))

        val propRes = ProposeUpdateWorksTool().execute(
            JSONObject().put(
                "operations",
                JSONArray()
                    .put(JSONObject().put("kind", "anime").put("work_id", a0).put("watched_episodes", 5))
                    .put(JSONObject().put("kind", "anime").put("work_id", a1).put("watched_episodes", 6))
                    .put(JSONObject().put("kind", "anime").put("work_id", a2).put("watched_episodes", 7)),
            ),
            ctx,
        )
        val pid = propRes.payload.getString("proposalId")
        val apply = executor.applyProposal(pid, selectedIndices = setOf(0, 2))
        assertTrue(apply.success)
        assertEquals(ProposalStatus.PARTIALLY_APPLIED, apply.status)
        assertEquals(5, dao.getAnime(a0)!!.watchedEpisodes)
        assertEquals(1, dao.getAnime(a1)!!.watchedEpisodes)
        assertEquals(7, dao.getAnime(a2)!!.watchedEpisodes)

        val statusRes = GetProposalStatusTool().execute(JSONObject().put("proposal_id", pid), ctx)
        assertFalse(statusRes.payload.getBoolean("allItemsApplied"))
        assertEquals(2, statusRes.payload.getInt("appliedCount"))

        assertTrue(executor.revertProposal(pid).success)
        assertEquals(1, dao.getAnime(a0)!!.watchedEpisodes)
        assertEquals(1, dao.getAnime(a2)!!.watchedEpisodes)

        val secondId = ProposeUpdateWorksTool().execute(
            JSONObject().put("operations", JSONArray().put(
                JSONObject().put("kind", "anime").put("work_id", a0).put("watched_episodes", 3),
            )),
            ctx,
        ).payload.getString("proposalId")
        assertTrue(executor.rejectProposal(secondId))
        assertFalse(executor.applyProposal(secondId).success)
        val report = AgentReportExporter(agentDb.agentDao()).buildSanitizedDiagnosticReport(sessionId, "2.3.0", "测试设备")
        assertTrue(report.contains("轮次 `run_test` · 提案 `$pid` · 确认 · 成功"))
        assertTrue(report.contains("勾选 2 / 3 项，实际变更 2 项"))
        assertTrue(report.contains("提案 `$pid` · 撤销 · 成功"))
        assertTrue(report.contains("提案 `$secondId` · 拒绝 · 成功"))
        assertTrue(report.contains("提案 `$secondId` · 确认 · 当前状态不允许操作"))
        assertFalse(report.contains("A0"))
    }

    @Test
    fun `optimistic lock conflict rolls back entire batch with zero writes`() = runBlocking {
        val dao = mainDb.libraryDao()
        val a0 = dao.insertAnime(AnimeEntity(title = "Batch0", status = "在看", watchedEpisodes = 2, totalEpisodes = 12, updatedAt = 10L))
        val a1 = dao.insertAnime(AnimeEntity(title = "Batch1", status = "在看", watchedEpisodes = 2, totalEpisodes = 12, updatedAt = 10L))

        val propRes = ProposeUpdateWorksTool().execute(
            JSONObject().put(
                "operations",
                JSONArray()
                    .put(JSONObject().put("kind", "anime").put("work_id", a0).put("watched_episodes", 8))
                    .put(JSONObject().put("kind", "anime").put("work_id", a1).put("watched_episodes", 9)),
            ),
            ctx,
        )
        val pid = propRes.payload.getString("proposalId")

        // User manually edits a1 before confirming the proposal
        dao.updateAnime(dao.getAnime(a1)!!.copy(watchedEpisodes = 4, updatedAt = 999L))

        val apply = executor.applyProposal(pid)
        assertFalse(apply.success)
        assertEquals(ProposalStatus.FAILED, apply.status)
        // Batch rolled back: a0 must stay at 2!
        assertEquals(2, dao.getAnime(a0)!!.watchedEpisodes)
        assertEquals(4, dao.getAnime(a1)!!.watchedEpisodes)
    }

    @Test
    fun `tag add remove and orphan tag deletion are reversible`() = runBlocking {
        val dao = mainDb.libraryDao()
        val aid = dao.insertAnime(AnimeEntity(title = "标签测试番", status = "想看"))
        val orphanId = dao.insertTag(TagEntity(name = "无人使用的孤儿标签"))

        val tagProp = ProposeManageTagsTool().execute(
            JSONObject()
                .put("targets", JSONArray().put(JSONObject().put("kind", "anime").put("work_id", aid)))
                .put("add_tags", JSONArray(listOf("科幻", "治愈"))),
            ctx,
        )
        val tidPid = tagProp.payload.getString("proposalId")
        assertTrue(executor.applyProposal(tidPid).success)
        assertEquals(2, dao.getTagIdsForAnime(aid).size)
        assertTrue(executor.revertProposal(tidPid).success)
        assertEquals(0, dao.getTagIdsForAnime(aid).size)

        val orphanProp = ProposeManageTagsTool().execute(
            JSONObject().put("delete_orphan_tags", true),
            ctx,
        )
        val orphanPid = orphanProp.payload.getString("proposalId")
        assertTrue(executor.applyProposal(orphanPid).success)
        assertNull(dao.getTag(orphanId))
        assertTrue(executor.revertProposal(orphanPid).success)
        assertEquals("无人使用的孤儿标签", dao.getTag(orphanId)!!.name)
    }

    @Test
    fun `series assign and delete empty series enforce safety checks and revert`() = runBlocking {
        val dao = mainDb.libraryDao()
        val aid = dao.insertAnime(AnimeEntity(title = "系列作品A", status = "想看"))

        val assignRes = ProposeSeriesChangesTool().execute(
            JSONObject()
                .put("action", "assign")
                .put("series_name", "测试新系列")
                .put("create_if_missing", true)
                .put("targets", JSONArray().put(JSONObject().put("kind", "anime").put("work_id", aid).put("role", "本篇"))),
            ctx,
        )
        val assignPid = assignRes.payload.getString("proposalId")
        assertTrue(executor.applyProposal(assignPid).success)
        val sid = dao.getAnime(aid)!!.seriesId!!
        assertEquals("测试新系列", dao.getSeries(sid)!!.name)

        // Revert moves anime out and removes newly created empty series
        assertTrue(executor.revertProposal(assignPid).success)
        assertNull(dao.getAnime(aid)!!.seriesId)
        assertNull(dao.getSeries(sid))
    }

    @Test
    fun `expireAllPendingProposals expires pending but preserves applied proposals`() = runBlocking {
        val dao = mainDb.libraryDao()
        val aid = dao.insertAnime(AnimeEntity(title = "备份过期测试", status = "想看", updatedAt = 1L))
        val pPending = ProposeUpdateWorksTool().execute(
            JSONObject().put("operations", JSONArray().put(JSONObject().put("kind", "anime").put("work_id", aid).put("status", "在看"))),
            ctx,
        ).payload.getString("proposalId")
        val pApplied = ProposeUpdateWorksTool().execute(
            JSONObject().put("operations", JSONArray().put(JSONObject().put("kind", "anime").put("work_id", aid).put("status", "看完"))),
            ctx,
        ).payload.getString("proposalId")
        assertTrue(executor.applyProposal(pApplied).success)

        agentDb.agentDao().expireAllPendingProposals(Instant.now().toString())
        assertEquals(ProposalStatus.EXPIRED.wireValue, agentDb.agentDao().getProposal(pPending)!!.status)
        assertEquals(ProposalStatus.APPLIED.wireValue, agentDb.agentDao().getProposal(pApplied)!!.status)
        assertFalse(executor.applyProposal(pPending).success)
    }

    @Test
    fun `complete query snapshot pagination and diagnostics find duplicates and external usage`() = runBlocking {
        val dao = mainDb.libraryDao()
        dao.insertAnime(AnimeEntity(title = "重名番剧", status = "想看", externalSource = "bangumi", externalId = "999"))
        dao.insertAnime(AnimeEntity(title = "重名番剧", status = "在看", deletedAt = "2026-11-20T00:00:00Z"))

        val qRes = QueryLibraryTool().execute(JSONObject().put("complete", true).put("limit", 1), ctx)
        assertTrue(qRes.success)
        val snapId = qRes.payload.getString("snapshotId")
        val pageRes = ReadLibraryPageTool().execute(JSONObject().put("snapshot_id", snapId).put("offset", 0).put("limit", 10), ctx)
        assertTrue(pageRes.success)
        assertEquals(1, pageRes.payload.getInt("returnedCount"))

        val extRes = FindExternalIdUsageTool().execute(JSONObject().put("source", "bangumi").put("external_id", "999"), ctx)
        assertTrue(extRes.payload.getBoolean("used"))

        val diagRes = RunLibraryDiagnosticsTool().execute(JSONObject(), ctx)
        assertTrue(diagRes.success)
        assertEquals(1, diagRes.payload.getInt("totalActiveAnimeAndBook"))
    }
}
