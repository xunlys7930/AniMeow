package com.animeow.app.data.importer

import android.app.Application
import androidx.room.Room
import com.animeow.app.data.local.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class FollowListTest {
    private val statuses = setOf("想看", "在看", "看完")
    private fun parse(vararg rows: String) = parseFollowList(SpreadsheetPreview(
        "synthetic.csv", FOLLOW_TEMPLATE.split(","), rows.map { it.split(",") }, emptyMap(),
    ))

    private val collection = "合成合集,900,,2,15,24,,,连续正片合集,ss901:1-12:合成甲|ss902:13-24:合成乙"

    @Test fun nonLinearHintsNeverGetConvertedToSeasonProgress() {
        for (hint in listOf("跳集观看", "跳过第 2 话", "二刷", "重看第 4 集", "SP01", "特别篇", "番外", "顺序不明")) {
            val line = parse(collection.replace("24,,,", "24,$hint,,")).single()
            assertEquals(hint, FollowGroup.REVIEW, line.group)
            assertFalse(hint, line.canAdd)
            assertTrue(hint, line.seasons.all { it.completed == null && it.status.isEmpty() })
            assertEquals(hint, line.work?.hint)
        }
        for (hint in listOf("第 20 话 03:00", "未跳集，不含SP", "没有重看", "Special Edition")) {
            val line = parse(collection.replace("24,,,", "24,$hint,,")).single()
            assertTrue(hint, line.canAdd)
            assertEquals(listOf(12, 3), line.seasons.map { it.completed })
        }
        val plain = parse("普通作品,8,,2,,12,重看第7话03:00").single()
        assertEquals(0, requireNotNull(plain.work).entity(1).watchedEpisodes)
        val overlap = parse(collection.replace("24,,,", "24,跳集,,"), "另一条同季度记录,,901,2")
        assertFalse(assessFollowList(overlap, emptyList(), statuses).any { it.canAdd })
    }

    @Test fun gapsAndReplaysRequirePerSeasonReviewEvenWithAnExplicitCount() {
        for (hint in listOf(
            "跳过了第 3～5 集", "跳過第三話", "漏看了第九集", "缺第4集", "第六话没看",
            "第3集未看完，第4集已看", "只看了第1、3、5集", "顺序乱了，非连续观看", "从第4集开始看",
            "未跳集，但有重刷", "无跳集，含 OAD 02", "三刷", "不按顺序看", "只看最后两集",
        )) {
            val line = assessFollowList(parse(collection.replace("24,,,", "24,$hint,,")), emptyList(), statuses).single()
            assertEquals(hint, FollowGroup.REVIEW, line.group)
            assertFalse(hint, line.canAdd)
            assertEquals(hint, listOf("ss901", "ss902"), line.seasons.map { it.season })
            assertTrue(hint, line.seasons.all { it.completed == null && it.status.isEmpty() })
        }
        for (hint in listOf("跳过片头片尾", "没有漏看，未跳过第3集", "无缺集", "从第1集开始看", "第16话 05:00", "不含 OAD")) {
            val line = parse(collection.replace("24,,,", "24,$hint,,")).single()
            assertTrue(hint, line.canAdd)
            assertEquals(hint, listOf(12, 3), line.seasons.map { it.completed })
        }
    }

    @Test fun splittingKeepsTheExactCountAtEpisodeBoundariesWithoutFabricatingPersonalData() {
        for (completed in 0..24) {
            val status = if (completed == 24) "3" else "2"
            val line = parse(collection.replace(",2,15,", ",$status,$completed,")).single()
            val seasons = line.seasons.map { it.entity(42) }
            assertEquals(2, seasons.size)
            assertEquals(completed, seasons.sumOf { it.watchedEpisodes })
            assertEquals(completed.coerceAtMost(12), seasons.first().watchedEpisodes)
            assertEquals((completed - 12).coerceAtLeast(0), seasons.last().watchedEpisodes)
            assertEquals(if (completed < 12) "在看" else "看完", seasons.first().status)
            assertEquals(when {
                completed == 24 -> "看完"
                completed >= 12 -> "在看"
                else -> "想看"
            }, seasons.last().status)
            assertTrue(seasons.all { it.rating == null && it.sourceRatingJson == null &&
                it.watchStartDate == null && it.watchFinishDate == null && it.review == null })
        }
        val planned = parse(collection.replace(",2,15,", ",1,0,")).single()
        assertEquals(listOf("想看", "想看"), planned.seasons.map { it.status })
    }

    @Test fun collectionLinkStillProtectsItsChildAfterThePrimarySourceChanges() {
        val child = parse(collection).single().seasons.first().entity(42)
            .copy(title = "改名", externalSource = "bangumi", externalId = "999")
        for (row in listOf(child, child.copy(deletedAt = "2026-01-01T00:00:00Z"))) {
            fun allowed(line: String) = assessFollowList(parse(line), listOf(row), statuses).single().canAdd
            assertFalse(allowed("另一个名字,,901,2"))
            assertFalse(allowed(collection.replace("900", "700").replace("合成", "新版")))
            assertFalse(allowed("旧合集,900,,2"))
            assertTrue(allowed("独立季度,,902,2"))
            assertTrue(allowed("同数字不同编号,901,,2"))
        }
        val broken = child.copy(mergedSourcesJson = child.mergedSourcesJson!!.replace("md900:ss901", "md900:ss901x"))
        assertTrue(assessFollowList(parse("另一个名字,,901,2"), listOf(broken), statuses).single().canAdd)
    }

    @Test fun splitCollectionIsRecognizedAcrossRenamedFilesWithoutMakingItsSeasonsAliases() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).build()
        try {
            val dao = db.libraryDao()
            statuses.forEachIndexed { i, name -> dao.insertWatchStatus(WatchStatusEntity(name = name, color = 0, sortOrder = i)) }
            val service = FollowImport(db)
            val ordinary = parse("其他文件的不同标题,900,,2,1,24")
            val stale = service.preview(ordinary)
            assertTrue(stale.single().canAdd)
            val added = service.add(parse(collection), setOf(2))
            assertEquals(listOf("ss901", "ss902"), added.map { it.externalId })
            assertTrue(added.none { it.matchesExternalReference("bilibili", "md900") })
            assertTrue(added.first().sourceReferences().toSet().intersect(added.last().sourceReferences().toSet()).isEmpty())
            val reopened = FollowImport(db)
            assertTrue(runCatching { reopened.add(stale, setOf(2)) }.isFailure)
            val changed = collection.replace("合成", "另一版").replace("ss901", "ss801").replace("ss902", "ss802")
            for (rows in listOf(ordinary, parse(changed), parse("另一季,900,999,2"))) {
                val line = reopened.preview(rows).single()
                assertEquals(FollowGroup.REVIEW, line.group)
                assertFalse(line.canAdd)
                assertTrue(line.reason.contains("分季记录"))
            }
            assertTrue(reopened.preview(parse("独立作品,901,900,2")).single().canAdd)
            assertEquals(added.toSet(), dao.getActiveAnimes().toSet())
            assertEquals(2, reopened.undo(reopened.recent()))
            assertFalse(reopened.preview(ordinary).single().canAdd)
            assertTrue(dao.getWatchRecords().isEmpty())
            assertTrue(dao.getBangumiPendingSyncs().isEmpty())
        } finally { db.close() }
    }

    @Test fun segmentsRequireExactCoverageAndExplicitSelection() {
        val line = assessFollowList(parse(collection), emptyList(), statuses).single()
        assertTrue(line.canAdd)
        assertEquals(FollowGroup.REVIEW, line.group)
        assertEquals(listOf(12, 3), line.targets.map { it.completed })
        assertEquals(listOf("看完", "在看"), line.targets.map { it.status })
        assertEquals(listOf("ss901", "ss902"), line.targets.map { it.key })
        assertTrue(line.targets.all { it.media.isBlank() })
        for (bad in listOf("12-24", "14-24", "13-23", "13-25", "SP-24")) {
            assertFalse(parse(collection.replace("13-24", bad)).single().canAdd)
        }
        for (bad in listOf(collection.replace("ss902", "ss901"), collection.replace("合成乙", "合成甲"),
            collection.replace(",15,", ",,"), collection.replace(",15,", ",25,"), collection.replace("连续正片合集", "真人"))) {
            assertFalse(parse(bad).single().canAdd)
        }
        assertFalse(assessFollowList(parse(collection), emptyList(), setOf("在看")).single().canAdd)
        assertFalse(assessFollowList(parse(collection, "另一版,,901,2"), emptyList(), statuses).any { it.canAdd })
        assertFalse(assessFollowList(parse(collection), listOf(AnimeEntity(title = "合成乙", deletedAt = "old")), statuses).single().canAdd)
    }

    @Test fun onlyIdenticalSeasonSplitsCollapseToOneSelectableRow() {
        val repeated = assessFollowList(parse(collection, collection), emptyList(), statuses)
        assertEquals(listOf(true, false), repeated.map { it.canAdd })
        assertEquals(listOf(FollowGroup.REVIEW, FollowGroup.SKIP), repeated.map { it.group })
        val alternate = "ss903:1-10:新甲|ss904:11-24:新乙"
        for (variant in listOf(
            collection.substringBefore("ss901") + alternate,
            collection.replace("1-12", "1-11").replace("13-24", "12-24"),
            collection.replace("合成甲", "更名甲"),
        )) {
            val rows = assessFollowList(parse(collection, variant), emptyList(), statuses)
            assertTrue(rows.all { it.group == FollowGroup.REVIEW && !it.canAdd })
        }
    }

    @Test fun conflictingParentsOrChildrenBlockBothRowsWithoutConflatingMediaAndSeasonIds() {
        for (other in listOf(
            "独立版本,900,998,2",
            "独立版本,905,902,2",
            "合成 甲,905,999,2",
            "另一个合集,905,,2,15,24,,,连续正片合集,ss901:1-12:新版甲|ss904:13-24:新版乙",
            "合成甲,905,,2,15,24,,,连续正片合集,ss903:1-12:新版甲|ss904:13-24:新版乙",
        )) {
            val rows = assessFollowList(parse(collection, other), emptyList(), statuses)
            assertTrue(other, rows.all { it.group == FollowGroup.REVIEW && !it.canAdd })
        }
        val distinct = parse(collection.replace("合成甲", "合成合集"), "无关作品,901,900,2")
        assertTrue(assessFollowList(distinct, emptyList(), statuses).all { it.canAdd })
    }

    @Test fun oneRowTwoSeasonsCommitRecheckAndUndoAsOneBatch() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).build()
        try {
            val dao = db.libraryDao()
            statuses.forEachIndexed { i, name -> dao.insertWatchStatus(WatchStatusEntity(name = name, color = 0, sortOrder = i)) }
            val service = FollowImport(db)
            val unsafe = parse(collection.replace("24,,,", "24,跳过了第 3～5 集,,"), "普通作品,88,,2")
            assertTrue(runCatching { service.add(unsafe, setOf(2, 3)) }.isFailure)
            assertTrue(dao.getAllAnimesIncludingDeleted().isEmpty())
            assertTrue(service.recent().isEmpty())
            val conflict = parse(collection, collection.substringBefore("ss901") + "ss903:1-10:新甲|ss904:11-24:新乙")
            assertTrue(runCatching { service.add(conflict, setOf(2)) }.isFailure)
            assertTrue(dao.getActiveAnimes().isEmpty())
            assertTrue(service.recent().isEmpty())
            val preview = service.preview(parse(collection, collection))
            assertTrue(runCatching { service.add(preview, setOf(2, 3)) }.isFailure)
            val added = service.add(preview, setOf(2))
            assertEquals(listOf(12, 3), added.map { it.watchedEpisodes })
            assertTrue(dao.getWatchRecords().isEmpty())
            assertTrue(dao.getBangumiPendingSyncs().isEmpty())
            assertTrue(runCatching { service.add(preview, setOf(2)) }.isFailure)
            assertEquals(2, dao.getActiveAnimes().size)
            dao.updateAnime(added.last().copy(review = "保留此季"))
            assertEquals(1, service.undo(service.recent()))
            assertEquals("保留此季", dao.getActiveAnimes().single().review)
        } finally { db.close() }
    }

    @Test fun sourceRecordIdsArePreservedAndCannotCollide() {
        val file = SpreadsheetPreview("sample", listOf("标题"), listOf(listOf("A"), listOf("B")), emptyMap(), listOf(3, 9))
        assertEquals(listOf(3, 9), parseFollowList(file).map { it.number })
        assertTrue(runCatching { parseFollowList(file.copy(rowNumbers = listOf(3, 3))) }.isFailure)
    }

    @Test fun sourceSignalsAreNotPlaybackOrPersonalRatings() {
        val lines = parse("作品甲,7,8,2,,12,第 7 话 03:20", "作品乙,9,,3", "作品丙,,,3,,12", "作品丁,,,2,13,12",
            "作品戊,1,,1,0,12,,,真人", "错误编号,ep23", "=A1", "作品己,10,,2,5,12")
        val first = lines.first().work!!.entity(1)
        assertEquals("在看", first.status)
        assertEquals(0, first.watchedEpisodes)
        assertNull(first.rating)
        assertNull(first.watchStartDate)
        assertNull(first.review)
        assertNull(first.coverUrl)
        assertTrue(first.matchesExternalReference("bilibili", "md7"))
        assertEquals("ss8", first.externalId)
        val second = lines[1].work!!.entity(1)
        assertEquals("看完", second.status)
        assertEquals(0, second.watchedEpisodes)
        assertTrue(lines.subList(2, 7).none { it.canAdd })
        assertEquals(5, lines.last().work!!.entity(1).watchedEpisodes)
    }

    @Test fun conflictsAndAmbiguousSeasonsNeverOverwrite() {
        val rows = parse("甲,2416,,1", "乙,2496,,2", "丙,3614,,1", "丁,3042,,1",
            "同名,333,,1", "回收,555,,1", "第一季,199,111,1", "第二季,199,222,1", "动画,66,,1", "动画,66,,1")
        val local = listOf(AnimeEntity(title = "同名"), AnimeEntity(title = "回收", deletedAt = "old"),
            AnimeEntity(title = "动画", subjectType = "book"), AnimeEntity(title = "动画", subjectType = "live_action"))
        val preview = assessFollowList(rows, local, statuses)
        assertEquals(listOf("动画"), preview.filter { it.canAdd }.map { it.work!!.title })
        assertEquals(FollowGroup.SKIP, preview.last().group)
        assertTrue(assessFollowList(rows, local, emptySet()).none { it.canAdd })
    }

    @Test fun thousandRowsReconcileAndReimportWithoutNewWorks() {
        val rows = parse(*(1..1000).map { when {
            it % 10 == 0 -> "重复,100001,,1"
            it % 10 == 1 -> "错误,-1,,2"
            else -> "合成作品$it,$it,,2,2,12"
        } }.toTypedArray())
        val preview = assessFollowList(rows, emptyList(), statuses)
        assertEquals(1000, preview.size)
        assertEquals(801, preview.count { it.canAdd })
        val stored = preview.filter { it.canAdd }.mapIndexed { i, item -> item.work!!.entity(1).copy(id = i + 1L) }
        val second = assessFollowList(rows, stored, statuses)
        assertEquals(801, second.count { it.group == FollowGroup.EXISTS })
        assertEquals(199, second.count { it.group == FollowGroup.SKIP })
        assertFalse(second.any { it.canAdd })
    }

    @Test fun offlineFilePreviewReadsOnlyWhitelistedFields() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AniMeowDatabase::class.java).build()
        val file = java.io.File.createTempFile("synthetic", ".csv", context.cacheDir)
        try {
            file.writeText("标题,状态,媒体编号,评分,封面,UID\n合成动画,2,123,10,https://example.invalid/a.png,123456")
            val sheet = SpreadsheetTransferService(context, db).inspect(android.net.Uri.fromFile(file))
            val row = parseFollowList(sheet).single().work!!.entity(123)
            assertNull(row.coverUrl)
            assertNull(row.rating)
            assertFalse(row.toString().contains("123456"))
            assertTrue(db.libraryDao().getActiveAnimes().isEmpty())
        } finally { file.delete(); db.close() }
    }

    @Test fun confirmRereadsTheLibraryAndUndoPreservesEdits() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AniMeowDatabase::class.java).build()
        try {
            val dao = db.libraryDao()
            dao.insertWatchStatus(WatchStatusEntity(name = "在看", color = 0, sortOrder = 1))
            val queued = BangumiPendingSyncEntity(123, 555, "status", "{}", "old")
            dao.upsertBangumiPendingSync(queued)
            val service = FollowImport(db)
            val rows = parse("甲,11,,2,3,12", "乙,12,,2,1,12", "丙,13,,2")
            val preview = service.preview(rows)
            assertTrue(dao.getAllAnimesIncludingDeleted().isEmpty())
            dao.insertAnime(AnimeEntity(title = "丙", rating = 80))
            assertTrue(runCatching { service.add(preview, setOf(2, 3, 4)) }.isFailure)
            assertEquals(1, dao.getActiveAnimes().size)
            val added = service.add(preview, setOf(2, 3))
            assertTrue(dao.getWatchRecords().isEmpty())
            assertEquals(listOf(queued), dao.getBangumiPendingSyncs())
            assertFalse(service.preview(rows).any { it.canAdd })
            dao.updateAnime(added.first().copy(review = "后续手改"))
            val reopened = FollowImport(db)
            assertEquals(1, reopened.undo(reopened.recent()))
            assertEquals("后续手改", dao.getAnime(added.first().id)?.review)
            assertNotNull(dao.getAnime(added.last().id)?.deletedAt)
            assertEquals(80, dao.getActiveAnimes().first { it.title == "丙" }.rating)
            assertTrue(reopened.recent().isEmpty())
        } finally { db.close() }
    }
}
