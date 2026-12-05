package com.animeow.app.data.agent.tools

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.animeow.app.data.CharacterRepository
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDatabase
import com.animeow.app.data.agent.db.AgentSessionEntity
import com.animeow.app.data.agent.llm.AgentSettings
import com.animeow.app.data.agent.llm.LlmStreamOutcome
import com.animeow.app.data.agent.model.AgentRunStatus
import com.animeow.app.data.agent.model.ProposalStatus
import com.animeow.app.data.agent.model.TokenUsage
import com.animeow.app.data.agent.model.ToolCallRecord
import com.animeow.app.data.agent.runtime.AgentOrchestrator
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.EpisodeDetailEntity
import com.animeow.app.data.local.TagEntity
import com.animeow.app.data.local.WatchRecordEntity
import com.animeow.app.data.preferences.AppearancePreferences
import com.animeow.app.data.preferences.TrackerPreferences
import com.animeow.app.data.remote.DiscoveryRepository
import com.animeow.app.ui.theme.ThemeMode
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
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
class Phase3ToolsAndInvariantsTest {
    private lateinit var context: Context
    private lateinit var agentDb: AgentDatabase
    private lateinit var mainDb: AniMeowDatabase
    private lateinit var executor: ProposalExecutor
    private lateinit var appearancePrefs: AppearancePreferences
    private lateinit var trackerPrefs: TrackerPreferences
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
        appearancePrefs = AppearancePreferences(context)
        trackerPrefs = TrackerPreferences(context)
        runBlocking {
            sessionId = agentDb.agentDao().insertSession(
                AgentSessionEntity(
                    title = "Phase3 测试会话",
                    createdAt = Instant.now().toString(),
                    updatedAt = Instant.now().toString(),
                ),
            )
        }
        ctx = ToolExecutionContext(
            sessionId = sessionId,
            runId = "run_phase3",
            spoilerShieldEnabled = true,
            mainDatabase = mainDb,
            libraryRepository = LibraryRepository(mainDb),
            characterRepository = CharacterRepository(mainDb, context),
            discoveryRepository = DiscoveryRepository(context),
            agentDao = agentDb.agentDao(),
            appearancePreferences = appearancePrefs,
            trackerPreferences = trackerPrefs,
        )
    }

    @After
    fun tearDown() {
        agentDb.close()
        mainDb.close()
    }

    @Test
    fun `character mutations support create, link without propagation, relation, tags, delete and full revert`() = runBlocking {
        val dao = mainDb.libraryDao()
        val a1 = dao.insertAnime(AnimeEntity(title = "葬送的芙莉莲", status = "在看"))
        val a2 = dao.insertAnime(AnimeEntity(title = "剧场版番外", status = "想看"))

        // Create two characters + link a1 + create relation
        val propRes = ProposeCharacterMutationsTool().execute(
            JSONObject().put(
                "operations",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("action", "upsert_character")
                            .put("name", "Frieren")
                            .put("name_cn", "芙莉莲")
                            .put("anime_id", a1)
                            .put("role_name", "主角")
                            .put("voice_actor", "种崎敦美"),
                    )
                    .put(
                        JSONObject()
                            .put("action", "upsert_character")
                            .put("name", "Fern")
                            .put("name_cn", "菲伦")
                            .put("anime_id", a1),
                    )
                    .put(
                        JSONObject()
                            .put("action", "upsert_relation")
                            .put("source_name", "芙莉莲")
                            .put("target_name", "菲伦")
                            .put("relation_type", "师徒")
                            .put("source_role", "师父")
                            .put("target_role", "徒弟"),
                    ),
            ),
            ctx,
        )
        assertTrue(propRes.success)
        val pid = propRes.payload.getString("proposalId")
        assertTrue(executor.applyProposal(pid).success)

        val chars = dao.getCharacterItems()
        assertEquals(2, chars.size)
        val frieren = chars.first { it.character.nameCn == "芙莉莲" }.character
        val fern = chars.first { it.character.nameCn == "菲伦" }.character
        assertNotNull(dao.getAnimeCharacter(a1, frieren.id))
        // No silent tentative propagation to a2
        assertNull(dao.getAnimeCharacter(a2, frieren.id))
        assertEquals(1, dao.getRelationsForCharacters(listOf(frieren.id)).size)

        // Set tags & delete character, then revert delete -> restores character + links + relations + tags
        val tagProp = ProposeCharacterMutationsTool().execute(
            JSONObject().put(
                "operations",
                JSONArray().put(
                    JSONObject()
                        .put("action", "set_tags")
                        .put("character_id", frieren.id)
                        .put("tags", JSONArray(listOf("精灵", "魔法使"))),
                ),
            ),
            ctx,
        )
        assertTrue(executor.applyProposal(tagProp.payload.getString("proposalId")).success)
        assertEquals(2, dao.getCharacterTagIdsForCharacter(frieren.id).size)

        val delProp = ProposeCharacterMutationsTool().execute(
            JSONObject().put(
                "operations",
                JSONArray().put(
                    JSONObject()
                        .put("action", "delete_character")
                        .put("character_id", frieren.id),
                ),
            ),
            ctx,
        )
        val delPid = delProp.payload.getString("proposalId")
        assertTrue(executor.applyProposal(delPid).success)
        assertNull(dao.getCharacter(frieren.id))
        assertEquals(0, dao.getRelationsForCharacters(listOf(fern.id)).size)

        assertTrue(executor.revertProposal(delPid).success)
        assertNotNull(dao.getCharacter(frieren.id))
        assertNotNull(dao.getAnimeCharacter(a1, frieren.id))
        assertEquals(1, dao.getRelationsForCharacters(listOf(frieren.id)).size)
        assertEquals(2, dao.getCharacterTagIdsForCharacter(frieren.id).size)
    }

    @Test
    fun `merge duplicates merges children, adopts external id, and reverts losslessly`() = runBlocking {
        val dao = mainDb.libraryDao()
        val keepId = dao.insertAnime(AnimeEntity(title = "命运石之门", status = "在看", watchedEpisodes = 5, totalEpisodes = 24, updatedAt = 10L))
        val dupId = dao.insertAnime(
            AnimeEntity(
                title = "Steins;Gate",
                status = "看完",
                watchedEpisodes = 24,
                totalEpisodes = 24,
                externalSource = "bangumi",
                externalId = "10380",
                updatedAt = 10L,
            ),
        )
        val tid = dao.insertTag(TagEntity(name = "科幻"))
        dao.insertAnimeTags(listOf(AnimeTagEntity(dupId, tid)))
        dao.insertWatchRecord(WatchRecordEntity(animeId = dupId, episode = 24, status = "看完", recordDate = "2026-11-01"))
        dao.upsertEpisodeDetail(EpisodeDetailEntity(animeId = dupId, episode = 1, title = "开始与结束的序章"))

        val mergeRes = ProposeMergeDuplicatesTool().execute(
            JSONObject().put(
                "merges",
                JSONArray().put(
                    JSONObject()
                        .put("kind", "anime")
                        .put("target_id", keepId)
                        .put("source_ids", JSONArray().put(dupId))
                        .put("adopt_source_external_id", true),
                ),
            ),
            ctx,
        )
        assertTrue(mergeRes.success)
        val pid = mergeRes.payload.getString("proposalId")
        assertTrue(executor.applyProposal(pid).success)

        val merged = dao.getAnime(keepId)!!
        val trashed = dao.getAnime(dupId)!!
        assertEquals(24, merged.watchedEpisodes)
        assertEquals("bangumi", merged.externalSource)
        assertEquals("10380", merged.externalId)
        assertNotNull(trashed.deletedAt)
        assertNull(trashed.externalId)
        assertEquals(1, dao.getTagIdsForAnime(keepId).size)
        assertEquals(1, dao.getEpisodeDetails(keepId).size)

        assertTrue(executor.revertProposal(pid).success)
        val restoredKeep = dao.getAnime(keepId)!!
        val restoredDup = dao.getAnime(dupId)!!
        assertEquals(5, restoredKeep.watchedEpisodes)
        assertNull(restoredKeep.externalId)
        assertNull(restoredDup.deletedAt)
        assertEquals("10380", restoredDup.externalId)
        assertEquals(0, dao.getTagIdsForAnime(keepId).size)

        // Purge trashed placeholder check: active item must be rejected
        val badPurge = ProposeMergeDuplicatesTool().execute(
            JSONObject().put("purge_trashed_ids", JSONArray().put(dupId)),
            ctx,
        )
        assertFalse(badPurge.success)
    }

    @Test
    fun `query_app_knowledge and update_app_settings validate whitelist and revert cleanly`() = runBlocking {
        val knowHit = QueryAppKnowledgeTool().execute(JSONObject().put("topic", "深色"), ctx)
        assertTrue(knowHit.success)
        assertTrue(knowHit.payload.getJSONArray("matchedSettings").length() >= 1)

        val knowMiss = QueryAppKnowledgeTool().execute(JSONObject().put("topic", "zzzzqwertynonexistent123"), ctx)
        assertTrue(knowMiss.payload.getBoolean("unmatched"))
        assertTrue(knowMiss.payload.getJSONArray("availableSettings").length() > 0)

        val badSetting = UpdateAppSettingsTool().execute(
            JSONObject().put("patch", JSONObject().put("frontendMode", "legacy")),
            ctx,
        )
        assertFalse(badSetting.success)

        val goodSetting = UpdateAppSettingsTool().execute(
            JSONObject().put("patch", JSONObject().put("themeMode", "dark").put("groupSeriesOnHome", false)),
            ctx,
        )
        assertTrue(goodSetting.success)
        val actionId = goodSetting.payload.getString("actionId")
        assertEquals(ThemeMode.DARK, appearancePrefs.snapshot().themeMode)
        assertFalse(trackerPrefs.snapshot().groupSeriesOnHome)

        val savedAction = agentDb.agentDao().getUiAction(actionId)!!
        SettingsPatchApplier.revertFromJson(savedAction.revertPayloadJson!!, appearancePrefs, trackerPrefs)
        assertEquals(ThemeMode.SYSTEM, appearancePrefs.snapshot().themeMode)
        assertTrue(trackerPrefs.snapshot().groupSeriesOnHome)
    }

    @Test
    fun `quick_record_progress enforces disabled, direct write, regenerate guard and same-run dedup`() = runBlocking {
        val dao = mainDb.libraryDao()
        val aid = dao.insertAnime(AnimeEntity(title = "快捷进度测试番", status = "在看", watchedEpisodes = 3, totalEpisodes = 12, updatedAt = 1L))

        // 1. Disabled -> pending proposal, 0 DB writes
        val disabledRes = QuickRecordProgressTool().execute(
            JSONObject().put("kind", "anime").put("work_id", aid).put("watched_episodes", 4),
            ctx.copy(quickProgressDirectWrite = false),
        )
        assertTrue(disabledRes.success)
        assertFalse(disabledRes.payload.getBoolean("appliedDirectly"))
        assertEquals(3, dao.getAnime(aid)!!.watchedEpisodes)

        // 2. Regenerate turn -> blocked even when setting is enabled
        val regenRes = QuickRecordProgressTool().execute(
            JSONObject().put("kind", "anime").put("work_id", aid).put("watched_episodes", 4),
            ctx.copy(quickProgressDirectWrite = true, isRegenerate = true),
        )
        assertTrue(regenRes.success)
        assertFalse(regenRes.payload.getBoolean("appliedDirectly"))
        assertEquals(3, dao.getAnime(aid)!!.watchedEpisodes)

        // 3. Enabled & normal turn -> direct write + reversible
        val directRes = QuickRecordProgressTool().execute(
            JSONObject().put("kind", "anime").put("work_id", aid).put("watched_episodes", 4),
            ctx.copy(quickProgressDirectWrite = true, isRegenerate = false, runId = "run_direct_1"),
        )
        assertTrue(directRes.success)
        assertTrue(directRes.payload.getBoolean("appliedDirectly"))
        assertEquals(4, dao.getAnime(aid)!!.watchedEpisodes)
        val pid = directRes.payload.getString("proposalId")

        // 4. Same run duplicate call -> degrades to pending
        val dupRunRes = QuickRecordProgressTool().execute(
            JSONObject().put("kind", "anime").put("work_id", aid).put("watched_episodes", 5),
            ctx.copy(quickProgressDirectWrite = true, isRegenerate = false, runId = "run_direct_1"),
        )
        assertTrue(dupRunRes.success)
        assertFalse(dupRunRes.payload.getBoolean("appliedDirectly"))
        assertEquals(4, dao.getAnime(aid)!!.watchedEpisodes)

        // 5. Revert direct write
        assertTrue(executor.revertProposal(pid).success)
        assertEquals(3, dao.getAnime(aid)!!.watchedEpisodes)
    }

    @Test
    fun `navigate_ui and apply_library_filter validate args and orchestrator binds uiActionIdsJson`() = runBlocking {
        val registry = AgentToolRegistry.createPhase3()
        var step = 0
        val completedActions = mutableListOf<String>()
        val orchestrator = AgentOrchestrator(agentDb.agentDao(), registry) { _, _ ->
            step += 1
            if (step == 1) {
                LlmStreamOutcome.Success(
                    content = "",
                    reasoningContent = "",
                    toolCalls = listOf(
                        ToolCallRecord(
                            id = "call_nav",
                            name = "navigate_ui",
                            argumentsJson = JSONObject().put("target", "duplicates").toString(),
                        ),
                    ),
                    finishReason = "tool_calls",
                    usage = TokenUsage(100, 10, 0, 110),
                )
            } else {
                LlmStreamOutcome.Success(
                    content = "已为你打开查重与合并页面。",
                    reasoningContent = "",
                    toolCalls = emptyList(),
                    finishReason = "stop",
                    usage = TokenUsage(120, 12, 80, 132),
                )
            }
        }

        val res = orchestrator.runTurn(
            sessionId = sessionId,
            userText = "帮我打开查重",
            settings = AgentSettings(),
            apiKey = "sk-test",
            spoilerShieldEnabled = true,
            attachedWork = null,
            toolContext = ctx,
            onCompletedUiActions = { completedActions.addAll(it) },
        )
        assertEquals(AgentRunStatus.COMPLETED, res.status)
        assertEquals(1, completedActions.size)
        val assistantMsg = agentDb.agentDao().getMessages(sessionId).last { it.role == "assistant" }
        assertNotNull(assistantMsg.uiActionIdsJson)
        assertTrue(assistantMsg.uiActionIdsJson!!.contains(completedActions.first()))

        // Verify filter validation rejects unknown tag
        val badFilter = ApplyLibraryFilterTool().execute(JSONObject().put("tag", "不存在的标签"), ctx)
        assertFalse(badFilter.success)
    }

    @Test
    fun `expanded settings apply theme colors, navigation visibility and order with full revert`() = runBlocking {
        appearancePrefs.setShowCommunity(true)
        val patch = JSONObject()
            .put("themeColor", "粉红色")
            .put("accentColor", "蓝色")
            .put("showAssistant", true)
            .put("showCommunity", false)
            .put("navigationOrder", JSONArray(listOf("追番", "助手", "我的")))

        val res = UpdateAppSettingsTool().execute(
            JSONObject().put("patch", patch).put("reason", "测试扩展设置"),
            ctx,
        )
        assertTrue(res.success)

        val updated = appearancePrefs.snapshot()
        assertEquals(0xFFEC4899L, updated.themeColor)
        assertEquals(0xFF3B82F6L, updated.accentColor)
        assertTrue(updated.showAssistant)
        assertFalse(updated.showCommunity)
        assertTrue(updated.navigationOrder.indexOf("assistant") < updated.navigationOrder.indexOf("profile"))

        val actionId = res.payload.getString("actionId")
        val actionEntity = agentDb.agentDao().getUiAction(actionId)!!
        SettingsPatchApplier.revertFromJson(actionEntity.revertPayloadJson!!, appearancePrefs, trackerPrefs)

        val reverted = appearancePrefs.snapshot()
        assertNull(reverted.themeColor)
        assertNull(reverted.accentColor)
        assertFalse(reverted.showAssistant)
        assertTrue(reverted.showCommunity)
    }

    @Test
    fun `navigate ui resolves chinese section names and clears redundant query`() {
        val nav1 = resolveNavigationRouteTarget("settings", "导航与启动", null)
        assertEquals(Triple("customization", "navigation", null), nav1)

        val nav2 = resolveNavigationRouteTarget("customization", "主题与配色", "主题与配色")
        assertEquals(Triple("customization", "visual", null), nav2)

        val control = resolveNavigationRouteTarget("settings", null, "预测性返回手势")
        assertEquals(Triple("customization", "behavior", "预测性返回手势"), control)

        val nav3 = resolveNavigationRouteTarget("settings", "操作与反馈", null)
        assertEquals(Triple("customization", "behavior", null), nav3)
    }

    @Test
    fun `list_taxonomy character returns avatar status and filters missing_avatar`() = runBlocking {
        val dao = mainDb.libraryDao()
        dao.insertCharacter(
            com.animeow.app.data.local.CharacterEntity(
                name = "Kotori",
                nameCn = "五河琴里",
                imageUrl = "https://lain.bgm.tv/pic/crt/l/a1/6e/19527_crt_88IeP.jpg",
            ),
        )
        dao.insertCharacter(
            com.animeow.app.data.local.CharacterEntity(
                name = "Tohka",
                nameCn = "夜刀神十香",
                imageUrl = null,
            ),
        )

        val allRes = ListTaxonomyTool().execute(
            JSONObject().put("entity", "character"),
            ctx,
        )
        assertTrue(allRes.success)
        assertEquals(2, allRes.payload.getInt("totalMatched"))

        val missingRes = ListTaxonomyTool().execute(
            JSONObject().put("entity", "character").put("missing_avatar", true),
            ctx,
        )
        assertTrue(missingRes.success)
        assertEquals(1, missingRes.payload.getInt("totalMatched"))
        val item = missingRes.payload.getJSONArray("items").getJSONObject(0)
        assertEquals("夜刀神十香", item.getString("name"))
        assertFalse(item.getBoolean("hasAvatar"))
        assertTrue(item.isNull("avatarUrl"))
    }
}
