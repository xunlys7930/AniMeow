package com.animeow.app.data.bangumi

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.BangumiPendingSyncEntity
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

internal fun uploadFixtureRow(id: Long, kind: Int = 2, rate: Int = 7, type: Int = 3, progress: Int = 1): JSONObject = JSONObject()
    .put("subject_id", id).put("subject_type", kind).put("type", type).put("rate", rate).put("ep_status", progress)
    .put("vol_status", 0).put("private", true).put("comment", "合成私密短评").put("tags", JSONArray(listOf("保留")))
    .let { json -> json.put("fingerprint", MessageDigest.getInstance("SHA-256").digest(json.toString().toByteArray()).joinToString("") { "%02x".format(it) }) }

internal class FakeBangumiUploadRemote : BangumiUploadRemoteClient {
    var account = BangumiUploadAccount(1, 700, "synthetic")
    var supported = true
    val rows = java.util.Collections.synchronizedMap(linkedMapOf<Long, JSONObject>())
    val applied = java.util.Collections.synchronizedList(mutableListOf<JSONObject>())
    var pageLoader: ((Int) -> JSONObject)? = null
    var beforePrepare: suspend () -> Unit = {}
    val prepareFailures = mutableMapOf<Long, BangumiItemWriteIssue>()
    val applyFailures = mutableMapOf<Long, BangumiItemWriteIssue>()
    var onApply: suspend () -> Unit = {}
    override suspend fun captureAccount() = account
    override suspend fun verifyAccount(account: BangumiUploadAccount) { check(this.account == account) { "账号已变化，请重新读取" } }
    override suspend fun checkCapability() { check(supported) { "服务器尚未开通" } }
    override suspend fun lookup(account: BangumiUploadAccount, kind: BangumiUploadKind, subjectId: Long) =
        JSONObject().put("subject_id", subjectId).put("subject_type", kind.id).put("title", "合成关联作品$subjectId")
    val checkedIds = mutableListOf<Long>()
    var episodesChecked = true
    override suspend fun readOne(account: BangumiUploadAccount, kind: BangumiUploadKind, subjectId: Long, progress: Boolean): JSONObject {
        checkedIds += subjectId
        return JSONObject().put("collection", rows[subjectId] ?: JSONObject.NULL).put("episodes_checked", episodesChecked && progress)
    }
    override suspend fun page(account: BangumiUploadAccount, kind: BangumiUploadKind, offset: Int): JSONObject = pageLoader?.invoke(offset)
        ?: JSONObject().put("total", rows.size).put("offset", offset).put("data", JSONArray(rows.values.drop(offset).take(50)))
    override suspend fun prepare(account: BangumiUploadAccount, row: BangumiUploadRow, fields: JSONObject, privateNew: Boolean): JSONObject {
        beforePrepare()
        prepareFailures[row.local.subjectId]?.let { throw it }
        val current = rows[row.local.subjectId]
        check(current?.getString("fingerprint") == row.remote?.fingerprint) { "远端已变化" }
        return JSONObject().put("collection", current ?: JSONObject.NULL)
            .put("episode_fingerprint", if (fields.has("progress")) "a".repeat(64) else JSONObject.NULL)
            .put("episodes", if (fields.has("progress")) JSONArray((1..3).map { ep -> JSONObject().put("id", ep + 100).put("ep", ep)
                .put("type", if (ep <= (current?.optInt("ep_status") ?: 0)) 2 else 0) }) else JSONObject.NULL)
    }
    override suspend fun apply(account: BangumiUploadAccount, row: BangumiUploadRow, fields: JSONObject, privateNew: Boolean, prepared: JSONObject): JSONObject {
        applied += JSONObject(fields.toString())
        onApply()
        val issue = applyFailures[row.local.subjectId]
        if (issue?.mayHaveWritten == false) throw issue
        val previous = rows[row.local.subjectId]
        val next = uploadFixtureRow(row.local.subjectId!!, row.local.kind.id,
            fields.optInt("rate", previous?.optInt("rate") ?: 0), fields.optInt("type", previous?.optInt("type") ?: 3),
            fields.optInt("chapters", fields.optInt("progress", previous?.optInt("ep_status") ?: 0)))
        next.put("vol_status", fields.optInt("volumes", previous?.optInt("vol_status") ?: 0))
        rows[row.local.subjectId!!] = next
        if (fields.has("tags")) next.put("tags", fields.getJSONArray("tags"))
        if (fields.has("comment")) next.put("comment", fields.getString("comment"))
        if (issue != null) throw issue
        return JSONObject().put("verified", true).put("collection", next)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class BangumiUploadServiceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: AniMeowDatabase
    private lateinit var directory: File
    private lateinit var remote: FakeBangumiUploadRemote
    private lateinit var journal: BangumiUploadJournal
    private var clock = 1000L
    private fun service(lanes: Int = 4) = BangumiUploadService(context, db, remote, journal, { clock }, 0, 0, lanes)
    private suspend fun local(id: Long = 1, rate: Int? = 90, status: String = "在看", progress: Int = 3, extra: String? = "私有感想"): Long =
        db.libraryDao().insertAnime(AnimeEntity(title = "合成作品$id", externalSource = "bangumi", externalId = "$id",
            status = status, rating = rate, watchedEpisodes = progress, totalEpisodes = 12, review = extra))
    private fun chosen(preview: BangumiUploadPreview) = preview.rows.filter { it.blocked == null }.associate { it.local.id to it.available.copy(tags = false, comment = false) }

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).allowMainThreadQueries().build()
        directory = File(context.cacheDir, "upload-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        remote = FakeBangumiUploadRemote(); journal = BangumiUploadJournal(directory)
    }
    @After fun close() { db.close(); directory.deleteRecursively() }

    @Test fun publicImportCannotImpersonateMyReviewOrOverwriteRating() = runBlocking {
        val id = local()
        val service = com.animeow.app.data.importer.BangumiCollectionImporter(db, context)
        val item = com.animeow.app.data.remote.BangumiCollectionItem(
            subjectId = 1, title = "A", originalTitle = "A", collectionType = 3,
            watchedEpisodes = 3, totalEpisodes = 12, userRate = 7, comment = "对方短评")
        val candidates = com.animeow.app.data.buildBangumiImportCandidates(listOf(item), db.libraryDao().getActiveAnimes())
        val preview = com.animeow.app.data.importer.BangumiCollectionPreview("public", candidates, 1, false)
        val strategy = com.animeow.app.data.BangumiImportConflictStrategy.PREFER_MINE
        service.applyImport(preview, strategy, importPersonalRating = true)
        check(db.libraryDao().getAnime(id)?.review == "私有感想")
        check(db.libraryDao().getAnime(id)?.rating == 90)
        service.applyImport(preview.copy(viaToken = true), strategy)
        val saved = checkNotNull(db.libraryDao().getAnime(id))
        check(saved.review == "对方短评" && (saved.updatedAt ?: 0L) > 0L)
        service.applyImport(preview.copy(viaToken = true), strategy)
        check(db.libraryDao().getAnime(id) == saved)
        check(db.libraryDao().getAnime(id)?.rating == 70)
    }

    @Test fun fieldHistoryProtectsFirstConflictAndRestoresVerifiedPull() = runBlocking {
        val id = local()
        remote.rows[1] = uploadFixtureRow(1)
        val sync = service()
        val first = sync.preview(BangumiUploadKind.ANIME)
        val row = first.rows.single()
        check(!row.plan("smart").selected && !row.plan("auto", setOf("comment")).selected)
        val report = sync.execute(first, mapOf(id to row.plan("remote")), true)
        check(db.libraryDao().getAnime(id)?.review == "合成私密短评")
        check(db.libraryDao().getAnime(id)?.rating == 70)
        sync.restore(report)
        check(db.libraryDao().getAnime(id)?.review == "私有感想")
        check(db.libraryDao().getAnime(id)?.rating == 90)
        val second = sync.preview(BangumiUploadKind.ANIME).rows.single()
        check(!second.plan("smart").comment)
        check(!second.plan("auto", setOf("comment")).selected)
        val changed = second.copy(changes = List(5) { Change.LOCAL })
        check(changed.plan("smart").comment)
        check(!second.plan("auto").selected)
        check(changed.plan("auto", setOf("comment")).comment)
        remote.account = remote.account.copy(bangumiId = 701)
        check(!sync.preview(BangumiUploadKind.ANIME).rows.single().plan("smart").selected)
    }

    @Test fun fullAuthenticatedReadExceedsTheOldThousandItemLimit() = runBlocking {
        local(); repeat(1051) { remote.rows[it + 1L] = uploadFixtureRow(it + 1L) }
        val preview = service().preview(BangumiUploadKind.ANIME)
        assertEquals(1051, preview.remoteCount); assertEquals(1, preview.rows.size)
        assertEquals(1L, preview.rows.single().remote!!.subjectId)
    }

    @Test fun duplicatesMissingPagesChangedTotalsAndMissingPrivacyBlockPreview() = runBlocking {
        local()
        val invalid = listOf<(Int) -> JSONObject>(
            { offset -> JSONObject().put("total", 2).put("offset", offset).put("data", JSONArray(listOf(uploadFixtureRow(1), uploadFixtureRow(1)))) },
            { offset -> JSONObject().put("total", 2).put("offset", offset).put("data", JSONArray(if (offset == 0) listOf(uploadFixtureRow(1)) else emptyList<JSONObject>())) },
            { offset -> JSONObject().put("total", if (offset == 0) 2 else 3).put("offset", offset).put("data", JSONArray(listOf(uploadFixtureRow(offset + 1L)))) },
            { offset -> JSONObject().put("total", 1).put("offset", offset).put("data", JSONArray(listOf(uploadFixtureRow(1).apply { remove("private") }))) },
        )
        for (page in invalid) {
            remote.pageLoader = page
            assertTrue(runCatching { service().preview(BangumiUploadKind.ANIME) }.isFailure)
        }
        assertTrue(remote.applied.isEmpty())
    }

    @Test fun confirmedUploadDoesNotModifyLocalPersonalRecordsAndProducesDurableSnapshots() = runBlocking {
        local(); remote.rows[1] = uploadFixtureRow(1)
        val original = db.libraryDao().getAllAnimesIncludingDeleted()
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val report = JSONObject(service.execute(preview, chosen(preview), true))
        assertEquals("uploaded", report.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals(original, db.libraryDao().getAllAnimesIncludingDeleted())
        assertNotNull(report.getJSONArray("items").getJSONObject(0).getJSONObject("before").getJSONArray("episodes"))
        assertEquals(report.toString(), service.lastReport(1))
        assertNull(service.lastReport(2)); assertFalse(report.toString().contains("Bearer"))
        assertTrue(runCatching { service.execute(preview, chosen(preview), true) }.isFailure)
    }

    @Test fun confirmedWriteIsNotAReportedPreparationFailureWhenHistoryCannotBeSaved() = runBlocking {
        local()
        remote.rows[1] = uploadFixtureRow(1)
        val service = BangumiUploadService(context, db, remote, journal, { clock }, 0, 0, 1,
            confirmHistory = { _, _, _, _ -> error("合成写盘失败") })
        val preview = service.preview(BangumiUploadKind.ANIME)
        val report = service.execute(preview, chosen(preview), true)
        val item = JSONObject(report).getJSONArray("items").getJSONObject(0)
        assertEquals("uploaded", item.getString("state"))
        assertTrue(item.getBoolean("needs_review"))
        assertTrue(item.getString("message").contains("重新读取"))
        assertFalse(item.canCheckUpload())
        assertEquals(report, service().lastReport(1))
        assertEquals(1, remote.applied.size)
    }

    @Test fun localChangesAndPendingQueueAreNeverOverwrittenOrDiscarded() = runBlocking {
        val id = local(); remote.rows[1] = uploadFixtureRow(1)
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        db.libraryDao().updateAnime(db.libraryDao().getAnime(id)!!.copy(review = "刚修改的感想"))
        val result = JSONObject(service.execute(preview, chosen(preview), true)).getJSONArray("items").getJSONObject(0)
        assertEquals("skipped", result.getString("state")); assertTrue(remote.applied.isEmpty())
        db.libraryDao().upsertBangumiPendingSync(BangumiPendingSyncEntity(animeId = id, subjectId = 1,
            kind = BangumiSyncKind.RATING, payloadJson = "{\"rate\":9}", createdAt = "now"))
        val next = service.preview(BangumiUploadKind.ANIME)
        assertTrue(next.rows.single().blocked!!.contains("待上报"))
        assertEquals(1, db.libraryDao().getBangumiPendingSyncs().size)
    }

    @Test fun changedBindingOrExpiredPreviewCannotStartWriting() = runBlocking {
        local(); val service = service(); var preview = service.preview(BangumiUploadKind.ANIME)
        remote.account = remote.account.copy(bangumiId = 701)
        assertTrue(runCatching { service.execute(preview, chosen(preview), true) }.isFailure)
        preview = service.preview(BangumiUploadKind.ANIME); clock += 600001
        assertTrue(runCatching { service.execute(preview, chosen(preview), true) }.isFailure)
        assertTrue(remote.applied.isEmpty())
    }

    @Test fun localEditDuringPreparationSkipsBeforeApply() = runBlocking {
        val id = local(); val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        remote.beforePrepare = { db.libraryDao().updateAnime(db.libraryDao().getAnime(id)!!.copy(watchedEpisodes = 4)) }
        val report = JSONObject(service.execute(preview, chosen(preview), true))
        assertEquals("skipped", report.getJSONArray("items").getJSONObject(0).getString("state"))
        assertTrue(remote.applied.isEmpty())
    }

    @Test fun invalidEpisodeRangeSkipsOnlyThatWorkAndKeepsItsRecords() = runBlocking {
        val original = (1L..3L).associateWith { subject ->
            val id = local(subject)
            remote.rows[subject] = uploadFixtureRow(subject)
            db.libraryDao().getAnime(id)
        }
        val service = service()
        val preview = service.preview(BangumiUploadKind.ANIME)
        val rejected = preview.rows[1].local.subjectId!!
        remote.prepareFailures[rejected] = BangumiItemWriteIssue("集数超出已读取本篇范围，本次请保留进度")
        val skippedSnapshot = remote.rows.getValue(rejected).toString()
        val report = JSONObject(service.execute(preview, chosen(preview), true))
        val items = report.getJSONArray("items")
        assertEquals("finished", report.getString("state"))
        assertEquals("uploaded", items.getJSONObject(0).getString("state"))
        assertEquals("skipped", items.getJSONObject(1).getString("state"))
        assertEquals("集数超出已读取本篇范围，本次请保留进度", items.getJSONObject(1).getString("message"))
        assertEquals("uploaded", items.getJSONObject(2).getString("state"))
        assertEquals(2, remote.applied.size)
        assertEquals(skippedSnapshot, remote.rows.getValue(rejected).toString())
        assertEquals(original[rejected], db.libraryDao().getAnime(preview.rows[1].local.id))
    }

    @Test fun liveActionNeverBecomesAnimeOrChangesUnmappedEpisodeProgress() = runBlocking {
        val animeId = local(1)
        val dao = db.libraryDao()
        val live = dao.insertAnime(AnimeEntity(title = "合成作品1", subjectType = "live_action",
            externalSource = "bangumi", externalId = "2", rating = 90, status = "看完", watchedEpisodes = 9))
        val service = service()
        remote.rows[2] = uploadFixtureRow(2, kind = 6, progress = 4)
        remote.rows[3] = uploadFixtureRow(3, kind = 6, progress = 8)
        val preview = service.preview(BangumiUploadKind.LIVE_ACTION)
        val row = preview.rows.single()
        assertEquals(live, row.local.id)
        assertFalse(row.available.progress)
        assertFalse(row.downloadable.progress)
        assertEquals(3L, preview.remoteOnly.single().subjectId)
        assertTrue(remote.applied.isEmpty())
        service.execute(preview, mapOf(live to BangumiUploadChoice(status = true, downloadRating = true)), true)
        assertEquals(70, dao.getAnime(live)!!.rating)
        assertEquals(9, dao.getAnime(live)!!.watchedEpisodes)
        assertEquals(4, remote.rows.getValue(2).getInt("ep_status"))
        assertEquals(2, remote.rows.getValue(2).getInt("type"))
        service.importRemote(service.preview(BangumiUploadKind.LIVE_ACTION), 3, false)
        val imported = dao.getAllAnimesIncludingDeleted().single { it.externalId == "3" }
        assertEquals("live_action", imported.subjectType)
        assertEquals(0, imported.watchedEpisodes)
        assertTrue(service.preview(BangumiUploadKind.LIVE_ACTION).remoteOnly.isEmpty())
        remote.rows.clear()
        assertEquals(animeId, service.preview(BangumiUploadKind.ANIME).rows.single().local.id)
    }

    @Test fun batchOf73SeparatesSkippedFromLostResponseAndNeverReplaysOnRead() = runBlocking {
        for (id in 1L..73L) {
            local(id)
            remote.rows[id] = uploadFixtureRow(id)
        }
        val service = service(lanes = 1)
        val preview = service.preview(BangumiUploadKind.ANIME)
        val rejected = preview.rows.first().local.subjectId!!
        val uncertain = preview.rows.last().local.subjectId!!
        remote.prepareFailures[rejected] = BangumiItemWriteIssue("准备未完成")
        remote.applyFailures[uncertain] = BangumiItemWriteIssue("结果待核实", mayHaveWritten = true)
        val report = JSONObject(service.execute(preview, chosen(preview), true))
        val items = report.getJSONArray("items")
        val states = (0 until items.length()).map { items.getJSONObject(it).getString("state") }
        assertEquals(mapOf("skipped" to 1, "uploaded" to 71, "uncertain" to 1), states.groupingBy { it }.eachCount())
        assertEquals(1, remote.rows.getValue(rejected).getInt("ep_status"))
        assertEquals(3, remote.rows.getValue(uncertain).getInt("ep_status"))
        remote.pageLoader = { error("不应读取全部收藏") }
        val restarted = service()
        val saved = restarted.lastReport(1)!!
        val checked = restarted.checkUncertain(saved)
        assertEquals(listOf(uncertain), remote.checkedIds)
        val verified = JSONObject(checked).getJSONArray("items")
        assertEquals("matched", verified.getJSONObject(72).getString("state"))
        assertEquals("uncertain", verified.getJSONObject(72).getString("original_state"))
        assertEquals(checked, service().lastReport(1))
        assertTrue(runCatching { restarted.checkUncertain(checked) }.isFailure)
        assertEquals(72, remote.applied.size)
    }

    @Test fun incompleteReadsOnlyAffectTheirOwnRows() = runBlocking {
        for (subject in 1L..5L) {
            local(subject)
            remote.rows[subject] = uploadFixtureRow(subject)
        }
        val service = service()
        val preview = service.preview(BangumiUploadKind.ANIME)
        val before = db.libraryDao().getAllAnimesIncludingDeleted()
        val failure = JSONObject("""{"code":"bangumi_upload_incomplete","message":"收藏或剧集读取不完整，本次未能确认上传","may_have_written":false}""")
        remote.prepareFailures[preview.rows[1].local.subjectId!!] = bangumiItemWriteIssue("/prepare", 502, failure)!!
        remote.applyFailures[preview.rows[2].local.subjectId!!] = bangumiItemWriteIssue("/apply", 502, failure)!!
        failure.put("may_have_written", true)
        remote.applyFailures[preview.rows[3].local.subjectId!!] = bangumiItemWriteIssue("/apply", 502, failure)!!
        val choices = chosen(preview).toMutableMap()
        val mixedRow = preview.rows[3]
        choices[mixedRow.local.id] = BangumiUploadChoice(progress = true, downloadRating = true)

        val report = JSONObject(service.execute(preview, choices, true))
        val items = report.getJSONArray("items")
        val states = (0 until items.length()).map { items.getJSONObject(it).getString("state") }
        assertEquals("finished", report.getString("state"))
        assertEquals(listOf("uploaded", "skipped", "skipped", "uncertain", "uploaded"), states)
        assertTrue(items.getJSONObject(3).getString("message").contains("待核实"))
        assertEquals(4, remote.applied.size)
        assertEquals(1, remote.rows.getValue(preview.rows[1].local.subjectId!!).getInt("ep_status"))
        assertEquals(1, remote.rows.getValue(preview.rows[2].local.subjectId!!).getInt("ep_status"))
        assertEquals(3, remote.rows.getValue(mixedRow.local.subjectId!!).getInt("ep_status"))
        assertEquals(before, db.libraryDao().getAllAnimesIncludingDeleted())
        assertEquals(report.toString(), service.lastReport(1))
    }

    @Test fun onlyRecognizedItemErrorsWithAnExplicitWriteStateCanContinue() {
        val reason = "集数超出已读取本篇范围，本次请保留进度"
        val failure = JSONObject().put("code", "bangumi_upload_invalid").put("message", reason).put("may_have_written", false)
        assertEquals(reason, bangumiItemWriteIssue("/prepare", 400, failure)?.message)
        assertNull(bangumiItemWriteIssue("/apply", 400, failure))
        assertNull(bangumiItemWriteIssue("/prepare", 400, failure.put("message", "关联参数无效")))
        assertNull(bangumiItemWriteIssue("/apply", 409, failure.put("code", "bangumi_upload_changed")))
        assertNull(bangumiItemWriteIssue("/apply", 429, failure.put("code", "rate_limited")))
        assertNull(bangumiItemWriteIssue("/apply", 502, failure.put("code", "bangumi_upload_uncertain").put("may_have_written", true)))
        failure.put("code", "bangumi_upload_incomplete")
        assertNull(bangumiItemWriteIssue("/collections", 502, failure))
        assertNull(bangumiItemWriteIssue("/apply", 502, failure.put("may_have_written", "false")))
        failure.remove("may_have_written")
        assertNull(bangumiItemWriteIssue("/apply", 502, failure))
    }

    @Test fun pausedBatchResumesWithoutReplayingFinishedItems() = runBlocking {
        (1L..6L).forEach { local(it) }
        val service = service()
        val preview = service.preview(BangumiUploadKind.ANIME)
        val paused = java.util.concurrent.atomic.AtomicBoolean(true)
        val started = CompletableDeferred<Unit>()
        val job = launch {
            service.execute(preview, chosen(preview), true, isPaused = { started.complete(Unit); paused.get() })
        }
        withTimeout(5000) { started.await() }
        assertTrue(remote.applied.isEmpty())
        paused.set(false)
        withTimeout(10000) { job.join() }
        assertEquals(6, remote.applied.size)
        assertEquals(6, remote.rows.size)
    }

    @Test fun fourIndependentWritesFinishBeforeStopAndPersistByIndex() = runBlocking {
        (1L..7L).forEach { local(it) }
        val service = service()
        val preview = service.preview(BangumiUploadKind.ANIME)
        val entered = CompletableDeferred<Unit>()
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        remote.onApply = {
            if (remote.applied.size == 4) { stop.set(true); entered.complete(Unit) }
            withTimeout(5000) { entered.await() }
        }
        val report = JSONObject(service.execute(preview, chosen(preview), true, stop::get))
        val items = report.getJSONArray("items")
        assertEquals(4, remote.applied.size)
        assertEquals("stopped", report.getString("state"))
        for (index in 0..6) {
            val row = items.getJSONObject(index)
            assertEquals(if (index < 4) "uploaded" else "not_executed", row.getString("state"))
            if (index < 4) assertEquals(row.getLong("subject_id"), row.getJSONObject("after").getLong("subject_id"))
        }
        assertEquals(report.toString(), JSONObject(service.lastReport(1)!!).toString())
    }

    @Test fun transientItemFailuresSkipAndContinueWhileFatalOrStreakErrorsHaltBatch() = runBlocking {
        // 单条 apply 未知失败（标 uncertain）与单条 prepare 瞬时失败（标 failed）均不中断后续作品
        local(1); local(2); local(3)
        val svc = service(1)
        val preview = svc.preview(BangumiUploadKind.ANIME)
        var step = 0
        remote.onApply = {
            if (++step == 1) error("合成网络失败")
        }
        val report = JSONObject(svc.execute(preview, chosen(preview), true))
        assertEquals("finished", report.getString("state"))
        val items = report.getJSONArray("items")
        assertEquals("uncertain", items.getJSONObject(0).getString("state"))
        assertEquals("uploaded", items.getJSONObject(1).getString("state"))
        assertEquals("uploaded", items.getJSONObject(2).getString("state"))
        assertEquals(3, remote.applied.size)

        // 单条 prepare 失败跳过并继续
        remote.onApply = {}
        remote.rows.clear()
        val transientRemote = object : BangumiUploadRemoteClient by remote {
            override suspend fun prepare(account: BangumiUploadAccount, row: BangumiUploadRow, fields: JSONObject, privateNew: Boolean): JSONObject {
                if (row.local.subjectId == 1L) throw IllegalStateException("Bangumi 暂时无法访问，请稍后再试")
                return remote.prepare(account, row, fields, privateNew)
            }
        }
        val transientSvc = BangumiUploadService(context, db, transientRemote, journal, { clock }, 0, 0, 1)
        val preview2 = transientSvc.preview(BangumiUploadKind.ANIME)
        val report2 = JSONObject(transientSvc.execute(preview2, chosen(preview2), true))
        assertEquals("finished", report2.getString("state"))
        assertEquals("failed", report2.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals("uploaded", report2.getJSONArray("items").getJSONObject(1).getString("state"))
        assertEquals("uploaded", report2.getJSONArray("items").getJSONObject(2).getString("state"))

        // 全局授权/账号阻塞错误：立即停止整批
        remote.rows.clear()
        val fatalRemote = object : BangumiUploadRemoteClient by remote {
            override suspend fun prepare(account: BangumiUploadAccount, row: BangumiUploadRow, fields: JSONObject, privateNew: Boolean): JSONObject {
                throw com.animeow.app.data.cloud.BangumiApiException("bangumi_auth_expired", "Bangumi 授权已过期，请重新连接")
            }
        }
        val fatalSvc = BangumiUploadService(context, db, fatalRemote, journal, { clock }, 0, 0, 1)
        val preview3 = fatalSvc.preview(BangumiUploadKind.ANIME)
        val report3 = JSONObject(fatalSvc.execute(preview3, chosen(preview3), true))
        assertEquals("failed", report3.getString("state"))
        assertEquals("failed", report3.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals("not_executed", report3.getJSONArray("items").getJSONObject(1).getString("state"))

        // 连续失败达到 5 条上限时熔断停止剩余条目
        remote.rows.clear()
        local(4); local(5); local(6)
        val streakRemote = object : BangumiUploadRemoteClient by remote {
            override suspend fun prepare(account: BangumiUploadAccount, row: BangumiUploadRow, fields: JSONObject, privateNew: Boolean): JSONObject {
                throw IllegalStateException("Bangumi 暂时无法访问，请稍后再试")
            }
        }
        val streakSvc = BangumiUploadService(context, db, streakRemote, journal, { clock }, 0, 0, 1)
        val preview4 = streakSvc.preview(BangumiUploadKind.ANIME)
        val report4 = JSONObject(streakSvc.execute(preview4, chosen(preview4), true))
        assertEquals("failed", report4.getString("state"))
        val streakItems = report4.getJSONArray("items")
        for (i in 0..4) assertEquals("failed", streakItems.getJSONObject(i).getString("state"))
        assertEquals("not_executed", streakItems.getJSONObject(5).getString("state"))
    }

    @Test fun stopFinishesCurrentItemAndKeepsTheRestUnexecuted() = runBlocking {
        local(1); local(2); val service = service(1); val preview = service.preview(BangumiUploadKind.ANIME)
        var stop = false; remote.onApply = { stop = true }
        val report = JSONObject(service.execute(preview, chosen(preview), true, { stop }))
        assertEquals("stopped", report.getString("state")); assertEquals(1, remote.applied.size)
        assertEquals("uploaded", report.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals("not_executed", report.getJSONArray("items").getJSONObject(1).getString("state"))
    }

    @Test fun cancellationKeepsAnUncertainJournalAndReleasesTheSharedQueueGate() = runBlocking {
        local(); val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val entered = CompletableDeferred<Unit>()
        remote.onApply = { entered.complete(Unit); awaitCancellation() }
        val job = launch { service.execute(preview, chosen(preview), true) }
        entered.await(); job.cancelAndJoin()
        val saved = JSONObject(service.lastReport(1)!!)
        assertEquals("interrupted", saved.getString("state"))
        assertEquals("uncertain", saved.getJSONArray("items").getJSONObject(0).getString("state"))
        withTimeout(1000) { BangumiSyncGate.mutex.withLock { assertTrue(true) } }
    }

    @Test fun aFailedJournalCannotStartAnyNetworkWrite() = runBlocking {
        journal = BangumiUploadJournal(File(directory, "not-a-directory").apply { writeText("synthetic") })
        local(); val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        assertTrue(runCatching { service.execute(preview, chosen(preview), true) }.isFailure)
        assertTrue(remote.applied.isEmpty())
    }

    @Test fun fractionalScoresLetterGradesCustomStatusAndUnlinkedSourcesStayProtected() {
        for (anime in listOf(AnimeEntity(id = 1, title = "合成", rating = 85), AnimeEntity(id = 1, title = "合成", rating = 100, ratingGrade = "A"))) {
            assertNull(BangumiUploadLocal(anime).rate)
        }
        assertNull(BangumiUploadLocal(AnimeEntity(title = "合成", status = "自定义状态")).type)
        assertNull(BangumiUploadLocal(AnimeEntity(title = "合成", externalSource = "anilist", externalId = "1")).subjectId)
        assertNull(BangumiUploadLocal(AnimeEntity(title = "合成", subjectType = "book", watchedEpisodes = 3)).progress)
        assertEquals(1, BangumiUploadLocal(AnimeEntity(title = "合成", status = "未看")).type)
        assertEquals("上传失败", bangumiUploadFailureMessage(java.io.IOException("/private/token"), "上传失败"))
        assertEquals("上传失败", bangumiUploadFailureMessage(IllegalStateException("失败 /private/token"), "上传失败"))
    }

    @Test fun downloadOnlyReplacesSelectedPersonalFieldsWithoutEchoOrHistory() = runBlocking {
        val id = local(rate = 85)
        val old = db.libraryDao().getAnime(id)!!
        db.libraryDao().updateAnime(old.copy(ratingGrade = "A"))
        remote.rows[1] = uploadFixtureRow(1, type = 2, rate = 0, progress = 1)
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val report = JSONObject(service.execute(preview, mapOf(id to BangumiUploadChoice(downloadStatus = true, downloadRating = true, downloadProgress = true)), true))
        val saved = db.libraryDao().getAnime(id)!!
        assertEquals("看完", saved.status); assertNull(saved.rating); assertNull(saved.ratingGrade)
        assertEquals(1, saved.watchedEpisodes); assertEquals(old.review, saved.review)
        assertEquals(old.totalEpisodes, saved.totalEpisodes); assertEquals(old.watchFinishDate, saved.watchFinishDate)
        assertTrue(db.libraryDao().getBangumiPendingSyncs().isEmpty()); assertTrue(remote.applied.isEmpty())
        val item = report.getJSONArray("items").getJSONObject(0)
        assertEquals("downloaded", item.getString("state")); assertEquals(85, item.getJSONObject("local_before").getInt("rating"))
        assertEquals("downloaded", JSONObject(service.lastReport(1)!!).getJSONArray("items").getJSONObject(0).getString("state"))
    }

    @Test fun mixedDirectionsUploadOnlySelectedFieldsAndPreserveOtherLocalValues() = runBlocking {
        val id = local(rate = 90, status = "想看")
        remote.rows[1] = uploadFixtureRow(1, type = 3, rate = 7, progress = 1)
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val result = JSONObject(service.execute(preview, mapOf(id to BangumiUploadChoice(rating = true, downloadStatus = true, downloadProgress = true)), true))
        assertEquals(setOf("rate"), remote.applied.single().keys().asSequence().toSet())
        val local = db.libraryDao().getAnime(id)!!
        assertEquals("在看", local.status); assertEquals(90, local.rating); assertEquals(1, local.watchedEpisodes)
        assertEquals("merged", result.getJSONArray("items").getJSONObject(0).getString("state"))
    }

    @Test fun anEditDuringRemoteWritePreventsTheDownloadFromOverwritingNewIntent() = runBlocking {
        val id = local(status = "想看"); remote.rows[1] = uploadFixtureRow(1)
        remote.onApply = { db.libraryDao().updateAnime(db.libraryDao().getAnime(id)!!.copy(status = "自定义新状态")) }
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val report = JSONObject(service.execute(preview, mapOf(id to BangumiUploadChoice(rating = true, downloadStatus = true)), true))
        assertEquals("自定义新状态", db.libraryDao().getAnime(id)!!.status)
        assertEquals("uploaded", report.getJSONArray("items").getJSONObject(0).getString("state"))
    }

    @Test fun oppositeDirectionsAndNonexistentRemoteCannotDownload() = runBlocking {
        val id = local(); remote.rows[1] = uploadFixtureRow(1)
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        assertTrue(runCatching { service.execute(preview, mapOf(id to BangumiUploadChoice(rating = true, downloadRating = true)), true) }.isFailure)
        assertTrue(remote.applied.isEmpty())
        remote.rows.clear()
        val missing = service.preview(BangumiUploadKind.ANIME)
        assertTrue(runCatching { service.execute(missing, mapOf(id to BangumiUploadChoice(downloadRating = true)), true) }.isFailure)
        assertEquals(90, db.libraryDao().getAnime(id)!!.rating)
    }

    @Test fun downloadingGameFieldsPreservesPlayTimeTagsAndReview() = runBlocking {
        val id = db.gameDao().insert(com.animeow.app.data.games.GameEntity(title = "合成游戏", bangumiId = 1,
            status = "想玩", rating = 9, playMinutes = 321, tags = "本机标签", review = "本机感想"))
        remote.rows[1] = uploadFixtureRow(1, kind = 4, rate = 0)
        val service = service(); val preview = service.preview(BangumiUploadKind.GAME)
        service.execute(preview, mapOf(id to BangumiUploadChoice(downloadRating = true, downloadStatus = true)), true)
        val saved = db.gameDao().get(id)!!
        assertEquals("在玩", saved.status); assertEquals(0, saved.rating); assertEquals(321L, saved.playMinutes)
        assertEquals("本机标签", saved.tags); assertEquals("本机感想", saved.review); assertEquals(0, db.gameDao().pendingCount())
    }

    @Test fun confirmedAssociationPreservesForeignSourceAndRequiresFreshPreview() = runBlocking {
        val id = db.libraryDao().insertAnime(AnimeEntity(title = "异源本机标题", externalSource = "anilist", externalId = "99", rating = 85))
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val proposal = service.proposeAssociation(preview, id, 42)
        assertEquals("合成关联作品42", proposal.title)
        assertNull(BangumiUploadLocal(db.libraryDao().getAnime(id)).subjectId)
        service.confirmAssociation(proposal)
        val updated = db.libraryDao().getAnime(id)!!
        assertEquals("anilist", updated.externalSource); assertEquals("99", updated.externalId); assertEquals(85, updated.rating)
        assertEquals(42L, BangumiUploadLocal(updated).subjectId)
        assertTrue(remote.applied.isEmpty()); assertTrue(db.libraryDao().getBangumiPendingSyncs().isEmpty())
        assertTrue(runCatching { service.execute(preview, mapOf(id to BangumiUploadChoice(status = true)), true) }.isFailure)
        assertEquals(42L, service.preview(BangumiUploadKind.ANIME).rows.single().local.subjectId)
    }

    @Test fun associationRefusesDuplicateTrashedIdentityAndChangedLocalRecord() = runBlocking {
        val id = db.libraryDao().insertAnime(AnimeEntity(title = "未关联"))
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val proposal = service.proposeAssociation(preview, id, 42)
        db.libraryDao().insertAnime(AnimeEntity(title = "回收站已有", externalSource = "bangumi", externalId = "42", deletedAt = "synthetic"))
        assertTrue(runCatching { service.confirmAssociation(proposal) }.isFailure)
        assertNull(BangumiUploadLocal(db.libraryDao().getAnime(id)).subjectId)
        db.libraryDao().updateAnime(db.libraryDao().getAnime(id)!!.copy(review = "新改动"))
        assertTrue(runCatching { service.confirmAssociation(proposal) }.isFailure)
        assertEquals("新改动", db.libraryDao().getAnime(id)!!.review)
    }

    @Test fun associationRefusesAccountChangesAndExistingConflictingBangumiReferences() = runBlocking {
        val id = db.libraryDao().insertAnime(AnimeEntity(title = "未关联"))
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        val proposal = service.proposeAssociation(preview, id, 42)
        remote.account = remote.account.copy(bangumiId = 701)
        assertTrue(runCatching { service.confirmAssociation(proposal) }.isFailure)
        assertNull(BangumiUploadLocal(db.libraryDao().getAnime(id)).subjectId)
        val conflicting = com.animeow.app.data.local.encodeAnimeSourceReferences(listOf(
            com.animeow.app.data.local.AnimeSourceReference("A", source = "bangumi", externalId = "41"),
            com.animeow.app.data.local.AnimeSourceReference("B", source = "bangumi", externalId = "42")))
        db.libraryDao().updateAnime(db.libraryDao().getAnime(id)!!.copy(mergedSourcesJson = conflicting))
        val newer = service.preview(BangumiUploadKind.ANIME)
        assertNull(newer.rows.single().local.subjectId)
        assertTrue(runCatching { service.proposeAssociation(newer, id, 43) }.isFailure)
    }

    @Test fun remoteBatchAddsTwelveWithoutRefreshingOrEchoingAndInvalidatesOldPreview() = runBlocking {
        for (id in 1L..212L) {
            remote.rows[id] = uploadFixtureRow(id, rate = 9, progress = 3).put("title", "作品$id")
            if (id <= 200) local(id)
        }
        val service = service()
        val preview = service.preview(BangumiUploadKind.ANIME)
        assertEquals(12, preview.remoteOnly.size)
        remote.pageLoader = { error("添加过程中不得重新读取整库") }
        val selected = preview.remoteOnly.mapTo(mutableSetOf()) { it.subjectId }
        val result = service.importRemoteBatch(preview, selected, false)
        assertEquals(12, result.added)
        assertEquals(212, result.preview.rows.size)
        assertTrue(result.preview.remoteOnly.isEmpty())
        assertEquals(12, JSONObject(result.report).getJSONArray("items").length())
        assertTrue(runCatching { service.importRemoteBatch(preview, selected, false) }.isFailure)
        assertEquals(212, db.libraryDao().getAllAnimesIncludingDeleted().size)
        assertTrue(remote.applied.isEmpty())
        assertTrue(db.libraryDao().getBangumiPendingSyncs().isEmpty())
        remote.pageLoader = null
        assertTrue(service.preview(BangumiUploadKind.ANIME).remoteOnly.isEmpty())
    }

    @Test fun filteredRemoteBatchKeepsConflictsAndOtherRowsInSamePreview() = runBlocking {
        for (id in 1L..12L) remote.rows[id] = uploadFixtureRow(id).put("title", "作品$id")
        val service = service()
        val preview = service.preview(BangumiUploadKind.ANIME)
        val first = service.importRemoteBatch(preview, setOf(1L), false)
        assertEquals(11, first.preview.remoteOnly.size)
        val three = service.importRemoteBatch(first.preview, setOf(2L, 3L, 4L), false)
        assertEquals(3, three.added)
        assertEquals(8, three.preview.remoteOnly.size)
        db.libraryDao().insertAnime(AnimeEntity(title = "作品5"))
        remote.prepareFailures[6] = BangumiItemWriteIssue("核对失败")
        val mixed = service.importRemoteBatch(three.preview, setOf(5L, 6L, 7L), false)
        assertEquals(1, mixed.added)
        assertEquals(listOf(5L, 6L, 8L, 9L, 10L, 11L, 12L), mixed.preview.remoteOnly.map { it.subjectId })
        val rows = JSONObject(mixed.report).getJSONArray("items")
        assertEquals(listOf("skipped", "failed", "downloaded"), List(3) { rows.getJSONObject(it).getString("state") })
        assertTrue(remote.applied.isEmpty())
    }

    @Test fun importingRemoteOnlyCreatesPersonalValuesWithoutRemoteWritesOrPublicRating() = runBlocking {
        remote.rows[42] = uploadFixtureRow(42, type = 2, rate = 8, progress = 2).put("title", "远端合成作品")
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        assertTrue(preview.rows.isEmpty()); assertEquals(42L, preview.remoteOnly.single().subjectId)
        val report = JSONObject(service.importRemote(preview, 42, true))
        val saved = db.libraryDao().getAllAnimesIncludingDeleted().single()
        assertEquals("远端合成作品", saved.title); assertEquals("看完", saved.status); assertEquals(80, saved.rating)
        assertEquals(2, saved.watchedEpisodes); assertNull(saved.review)
        assertTrue(remote.applied.isEmpty()); assertTrue(db.libraryDao().getBangumiPendingSyncs().isEmpty())
        assertEquals(saved.id, report.getJSONArray("items").getJSONObject(0).getLong("local_id"))
        assertEquals("downloaded", JSONObject(service.lastReport(1)!!).getJSONArray("items").getJSONObject(0).getString("state"))
        assertTrue(runCatching { service.importRemote(preview, 42, true) }.isFailure)
    }

    @Test fun importingRemoteOnlyRechecksRemoteAndLocalIdentityBeforeCreating() = runBlocking {
        remote.rows[42] = uploadFixtureRow(42)
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        db.libraryDao().insertAnime(AnimeEntity(title = "刚加入的回收站记录", externalSource = "bangumi", externalId = "42", deletedAt = "synthetic"))
        assertTrue(runCatching { service.importRemote(preview, 42, false) }.isFailure)
        assertEquals(1, db.libraryDao().getAllAnimesIncludingDeleted().size)
        remote.rows[43] = uploadFixtureRow(43)
        val newer = service.preview(BangumiUploadKind.ANIME)
        remote.rows[43] = uploadFixtureRow(43, rate = 9)
        assertTrue(runCatching { service.importRemote(newer, 43, false) }.isFailure)
        assertEquals(1, db.libraryDao().getAllAnimesIncludingDeleted().size)
    }

    @Test fun remoteBookAndGameCreationDoNotInventProgressOrTime() = runBlocking {
        val service = service()
        remote.rows[42] = uploadFixtureRow(42, kind = 1, rate = 0, progress = 17)
        service.importRemote(service.preview(BangumiUploadKind.BOOK), 42, false)
        val book = db.libraryDao().getAllAnimesIncludingDeleted().single()
        assertEquals("book", book.subjectType); assertEquals(0, book.watchedEpisodes); assertNull(book.rating)
        remote.rows.clear(); remote.rows[43] = uploadFixtureRow(43, kind = 4, rate = 6)
        service.importRemote(service.preview(BangumiUploadKind.GAME), 43, false)
        val game = db.gameDao().all().single()
        assertEquals(6, game.rating); assertEquals(0L, game.playMinutes); assertEquals("在玩", game.status)
        assertTrue(remote.applied.isEmpty())
    }

    @Test fun tagsAndCommentsAreExplicitAndTheirLocalReplacementPreservesGlobalTags() = runBlocking {
        val id = local()
        val dao = db.libraryDao()
        val tag = dao.insertTag(com.animeow.app.data.local.TagEntity(name = "旧标签", color = 123))
        dao.insertAnimeTags(listOf(com.animeow.app.data.local.AnimeTagEntity(id, tag)))
        remote.rows[1] = uploadFixtureRow(1).put("tags", JSONArray(listOf("新标签"))).put("comment", "远端短评")
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        service.execute(preview, mapOf(id to BangumiUploadChoice(downloadTags = true, downloadComment = true)), true)
        assertEquals("远端短评", dao.getAnime(id)!!.review)
        assertEquals(listOf("新标签"), dao.getTagIdsForAnime(id).map { dao.getTag(it)!!.name })
        assertEquals(123L, dao.getTag(tag)!!.color)
        assertTrue(remote.applied.isEmpty())
        val newer = service.preview(BangumiUploadKind.ANIME)
        dao.updateAnime(dao.getAnime(id)!!.copy(review = ""))
        dao.clearAnimeTagsForAnime(id)
        val changed = service.preview(BangumiUploadKind.ANIME)
        service.execute(changed, mapOf(id to BangumiUploadChoice(tags = true, comment = true)), true)
        assertEquals(0, remote.applied.single().getJSONArray("tags").length())
        assertEquals("", remote.applied.single().getString("comment"))
    }

    @Test fun tagEditsDuringPreparationAreProtectedEvenIfAnimeEntityIsUnchanged() = runBlocking {
        val id = local(); remote.rows[1] = uploadFixtureRow(1)
        val service = service(); val preview = service.preview(BangumiUploadKind.ANIME)
        remote.beforePrepare = {
            val tag = db.libraryDao().insertTag(com.animeow.app.data.local.TagEntity(name = "新本机改动"))
            db.libraryDao().insertAnimeTags(listOf(com.animeow.app.data.local.AnimeTagEntity(id, tag)))
        }
        val report = JSONObject(service.execute(preview, mapOf(id to BangumiUploadChoice(downloadTags = true)), true))
        assertEquals("skipped", report.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals("新本机改动", db.libraryDao().getTags().single().name)
    }

    @Test fun invalidTagFormsAndLongCommentsAreNeverSilentlyTransformed() {
        assertFalse(validBangumiUploadTags(listOf("含 空格")))
        assertFalse(validBangumiUploadTags(listOf("a", "a")))
        val game = BangumiUploadLocal(game = com.animeow.app.data.games.GameEntity(title = "合成", bangumiId = 1, review = "长".repeat(5001)))
        val remote = BangumiUploadRemote.parse(uploadFixtureRow(1, kind = 4).put("tags", JSONArray(listOf("含,逗号"))), BangumiUploadKind.GAME)
        val row = BangumiUploadRow(game, remote)
        assertFalse(row.available.comment); assertFalse(row.downloadable.tags)
    }

    @Test fun bookVolumeAndChapterProgressNeverGuessTheOldGenericCounter() = runBlocking {
        val id = db.libraryDao().insertAnime(AnimeEntity(title = "书籍", subjectType = "book", watchedEpisodes = 55,
            externalSource = "bangumi", externalId = "42"))
        remote.rows[42] = uploadFixtureRow(42, kind = 1, progress = 17).put("vol_status", 3)
        val service = service(); val preview = service.preview(BangumiUploadKind.BOOK)
        val row = preview.rows.single()
        assertFalse(row.available.volumes); assertFalse(row.available.chapters)
        service.execute(preview, mapOf(id to BangumiUploadChoice(downloadVolumes = true, downloadChapters = true)), true)
        val saved = db.libraryDao().getAnime(id)!!
        assertEquals(3, saved.bookReadVolumes); assertEquals(17, saved.bookReadChapters); assertEquals(55, saved.watchedEpisodes)
        val newer = service.preview(BangumiUploadKind.BOOK)
        service.saveBookProgress(newer, id, 0, 5)
        assertEquals(55, db.libraryDao().getAnime(id)!!.watchedEpisodes)
        val latest = service.preview(BangumiUploadKind.BOOK)
        service.execute(latest, mapOf(id to BangumiUploadChoice(volumes = true, chapters = true)), true)
        assertEquals(0, remote.applied.single().getInt("volumes")); assertEquals(5, remote.applied.single().getInt("chapters"))
        assertFalse(remote.applied.single().has("progress"))
        assertTrue(runCatching { service.saveBookProgress(service.preview(BangumiUploadKind.BOOK), id, -1, 2) }.isFailure)
    }

    @Test fun abruptProcessLossReconstructsTheLastDurableItemWithoutReplayingIt() {
        val file = journal.newFile()
        val report = JSONObject().put("user_id", 1).put("state", "running").put("items", JSONArray(listOf(
            JSONObject().put("state", "not_executed"), JSONObject().put("state", "not_executed"))))
        journal.save(file, report)
        report.getJSONArray("items").getJSONObject(0).put("state", "in_flight")
        journal.save(file, report, 0)
        val reopened = JSONObject(BangumiUploadJournal(directory).latest(1)!!)
        assertEquals("in_flight", reopened.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals("not_executed", reopened.getJSONArray("items").getJSONObject(1).getString("state"))
        val unrelated = File(directory, "other-0.item").apply { writeText("synthetic") }
        assertEquals(2, directory.listFiles().orEmpty().count { it.extension == "item" })
        reopened.put("state", "interrupted")
        journal.save(file, reopened)
        assertEquals(listOf(unrelated), directory.listFiles().orEmpty().filter { it.extension == "item" })
        assertEquals(reopened.toString(), BangumiUploadJournal(directory).latest(1))
    }

    @Test fun booksAndGamesUseTheSameConfirmedUploadWithoutChangingTheirLocalProgressOrTime() = runBlocking {
        val bookId = db.libraryDao().insertAnime(AnimeEntity(title = "合成书籍", subjectType = "book", externalSource = "bangumi",
            externalId = "8", status = "想看", rating = 90, watchedEpisodes = 4, totalEpisodes = 10))
        remote.rows[8] = uploadFixtureRow(8, kind = 1)
        val service = service(); val book = service.preview(BangumiUploadKind.BOOK)
        assertFalse(book.rows.single().available.progress)
        service.execute(book, chosen(book), true)
        assertEquals(4, db.libraryDao().getAnime(bookId)!!.watchedEpisodes)
        val gameId = db.gameDao().insert(com.animeow.app.data.games.GameEntity(title = "合成游戏", bangumiId = 9,
            status = "在玩", rating = 6, playMinutes = 321))
        val original = db.gameDao().get(gameId)
        remote.rows.clear(); remote.rows[9] = uploadFixtureRow(9, kind = 4)
        val game = service.preview(BangumiUploadKind.GAME)
        assertFalse(game.rows.single().available.progress)
        val result = JSONObject(service.execute(game, chosen(game), true))
        assertEquals("uploaded", result.getJSONArray("items").getJSONObject(0).getString("state"))
        assertEquals(original, db.gameDao().get(gameId))
    }

    @Test fun snapshotsWhitelistFieldsAndNeverCopyUnexpectedUpstreamCredentials() {
        val parsed = BangumiUploadRemote.parse(uploadFixtureRow(1).put("access_token", "synthetic-secret"), BangumiUploadKind.ANIME)
        assertFalse(parsed.snapshot.contains("access_token")); assertFalse(parsed.snapshot.contains("synthetic-secret"))
        assertTrue(parsed.snapshot.contains("comment"))
    }
}
