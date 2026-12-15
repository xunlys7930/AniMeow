package com.animeow.app.data.importer

import android.content.Context
import androidx.room.withTransaction
import com.animeow.app.data.BangumiImportCandidate
import com.animeow.app.data.BangumiImportConflictStrategy
import com.animeow.app.data.BangumiImportMatchKind
import com.animeow.app.data.BangumiImportSummary
import com.animeow.app.data.buildBangumiImportCandidates
import com.animeow.app.data.bangumi.BangumiMergeRow
import com.animeow.app.data.bangumi.buildBangumiMergePreview
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.AnimeTagEntity
import com.animeow.app.data.local.normalizeSubjectType
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.TagEntity
import com.animeow.app.data.local.isBookSubjectType
import com.animeow.app.data.mergeBangumiCollection
import com.animeow.app.data.remote.BangumiCollectionFetchResult
import com.animeow.app.data.remote.BangumiService
import com.animeow.app.data.remote.normalizeBangumiUsername
import com.animeow.app.data.toAnimeEntity
import java.time.Instant
import java.util.Locale

data class VideoImportCoverage(val category: String, val read: Int, val reported: Int, val incomplete: Boolean) {
    val label: String get() = when {
        !incomplete -> "$category $read 项"
        read == 1000 && reported > read -> "$category $read / $reported 项（已达上限）"
        else -> "$category $read 项（读取不完整）"
    }
}

data class BangumiCollectionPreview(
    val username: String,
    val candidates: List<BangumiImportCandidate>,
    val reportedTotal: Int,
    val truncated: Boolean,
    /** true = token 直连读取，含私密收藏；false = 公开收藏路径。 */
    val viaToken: Boolean = false,
    val coverage: List<VideoImportCoverage> = emptyList(),
    internal val matchedAtPreview: Map<Long, AnimeEntity> = emptyMap(),
) {
    val newCount: Int get() = candidates.count { it.matchKind == BangumiImportMatchKind.NEW }
    val duplicateCount: Int get() = candidates.size - newCount
    val trashedCount: Int get() = candidates.count { it.matchKind == BangumiImportMatchKind.TRASHED }
}

/**
 * Imports a public Bangumi collection into the local-first Room database.
 *
 * Network fetching is completed before a preview is returned. The actual write is one Room
 * transaction so a failed import never leaves a partially updated library.
 */
class BangumiCollectionImporter(
    private val database: AniMeowDatabase,
    context: Context? = null,
) {
    private val service = BangumiService(context = context)

    /** 本次比较动画与真人影视；公开降级或分页截断都不能证明远端不存在某条收藏。 */
    internal suspend fun compareAnime(preview: BangumiCollectionPreview): List<BangumiMergeRow> =
        buildBangumiMergePreview(
            localItems = database.libraryDao().getAllAnimesIncludingDeleted().filterNot { it.subjectType.isBookSubjectType() },
            remoteItems = preview.candidates.map { it.item },
            remoteComplete = preview.viaToken && !preview.truncated,
        )

    suspend fun preview(username: String): BangumiCollectionPreview {
        val cleanUsername = normalizeBangumiUsername(username)
        val fetched = fetchVideoCollections { service.fetchUserAnimeCollections(cleanUsername, subjectType = it) }
        return preparePreview(cleanUsername, fetched, viaToken = false)
    }

    /** token 直连预检：免输用户名并包含私密收藏，候选构建与 [preview] 完全一致。 */
    suspend fun previewSelf(accessToken: String, username: String): BangumiCollectionPreview {
        val fetched = fetchVideoCollections { service.fetchMyAnimeCollections(accessToken, username = username, subjectType = it) }
        return preparePreview(username, fetched, viaToken = true)
    }

    /**
     * 经 AniMeow 服务器中转读取自己的收藏（含私密收藏）：手机连不上 Bangumi 时使用。
     * [pageLoader] 返回 Bangumi 收藏页 JSON；候选构建与 [previewSelf] 完全一致。
     */
    suspend fun previewSelfVia(
        username: String,
        pageLoader: suspend (subjectType: Int, offset: Int, limit: Int) -> String,
    ): BangumiCollectionPreview {
        val fetched = fetchVideoCollections { subjectType ->
            service.fetchCollectionPages(subjectType = subjectType) { offset, limit -> pageLoader(subjectType, offset, limit) }
        }
        return preparePreview(username, fetched, viaToken = true)
    }

    private suspend fun preparePreview(
        username: String,
        fetched: VideoCollections,
        viaToken: Boolean,
    ): BangumiCollectionPreview {
        val existing = database.libraryDao().getAllAnimesIncludingDeleted()
        val candidates = buildBangumiImportCandidates(fetched.items, existing)
        val matched = candidates.mapNotNullTo(hashSetOf()) { it.existingAnimeId }
        return BangumiCollectionPreview(
            username = username,
            candidates = candidates,
            reportedTotal = fetched.reportedTotal,
            truncated = fetched.truncated,
            viaToken = viaToken,
            coverage = fetched.coverage,
            matchedAtPreview = existing.filter { it.id in matched }.associateBy { it.id },
        )
    }

    private data class VideoCollections(
        val items: List<com.animeow.app.data.remote.BangumiCollectionItem>,
        val coverage: List<VideoImportCoverage>,
    ) {
        val reportedTotal = coverage.sumOf { it.reported.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val truncated = coverage.any { it.incomplete }
    }

    private suspend fun fetchVideoCollections(
        fetch: suspend (subjectType: Int) -> BangumiCollectionFetchResult,
    ): VideoCollections {
        val animation = fetch(2)
        val liveAction = fetch(6)
        val items = animation.items + liveAction.items
        require(items.distinctBy { it.subjectId }.size == items.size) {
            "动画与真人影视返回了相同的作品编号，请重新预检"
        }
        fun BangumiCollectionFetchResult.coverage(name: String) =
            VideoImportCoverage(name, this.items.size, reportedTotal, truncated)
        return VideoCollections(items, listOf(animation.coverage("动画"), liveAction.coverage("真人影视")))
    }

    suspend fun applyImport(
        preview: BangumiCollectionPreview,
        strategy: BangumiImportConflictStrategy,
        importTags: Boolean = true,
        importPersonalRating: Boolean = preview.viaToken,
    ): BangumiImportSummary = database.withTransaction {
        val dao = database.libraryDao()
        // The preview may have been left open while the library changed. Rebuild identity
        // matches inside the same transaction, before any insert, restore or tag write.
        val current = dao.getAllAnimesIncludingDeleted()
        val byId = current.associateBy { it.id }
        val matches = buildBangumiImportCandidates(preview.candidates.map { it.item }, current)
        check(matches == preview.candidates) { "本机作品匹配已变化，请重新预检" }
        val targets = mutableSetOf<Long>()
        for (candidate in matches) {
            if (strategy == BangumiImportConflictStrategy.SKIP) continue
            val id = candidate.existingAnimeId ?: continue
            val local = byId.getValue(id)
            check(targets.add(id)) { "多条收藏对应同一本机作品，请分开核对后导入" }
            check(preview.matchedAtPreview[id]?.let { it == local } != false) { "预检后作品已修改，请重新预检" }
            check(normalizeSubjectType(local.subjectType) == candidate.item.subjectType) {
                "同一编号对应不同作品类型，请核对或取消勾选"
            }
        }
        val existingTags = dao.getTags().associateBy { it.name.trim().lowercase(Locale.ROOT) }.toMutableMap()
        var added = 0
        var merged = 0
        var restored = 0
        var skipped = 0
        var createdTags = 0
        val now = Instant.now().toString()

        preview.candidates.forEach { candidate ->
            // Public lists may belong to another person. Never copy their prose into the user's own review.
            val item = if (preview.viaToken) candidate.item else candidate.item.copy(comment = null)
            val animeId = when {
                candidate.matchKind == BangumiImportMatchKind.NEW -> {
                    added += 1
                    dao.insertAnime(item.toAnimeEntity(now, importOwnRating = importPersonalRating))
                }

                strategy == BangumiImportConflictStrategy.SKIP -> {
                    skipped += 1
                    null
                }

                else -> {
                    val existing = byId.getValue(requireNotNull(candidate.existingAnimeId))
                    if (candidate.matchKind == BangumiImportMatchKind.TRASHED) restored += 1
                    else merged += 1
                    val result = mergeBangumiCollection(existing, item, now, importOwnRating = importPersonalRating,
                        preferMine = preview.viaToken && strategy == BangumiImportConflictStrategy.PREFER_MINE)
                    if (result != existing) {
                        val changedAt = System.currentTimeMillis()
                        dao.updateAnime(result.copy(
                            updatedAt = changedAt,
                            statusChangedAt = if (result.status != existing.status) changedAt else existing.statusChangedAt,
                        ))
                    }
                    existing.id
                }
            }

            if (animeId != null && importTags) {
                val tagIds = candidate.item.tags.mapNotNull { rawName ->
                    val name = rawName.trim()
                    if (name.isEmpty()) return@mapNotNull null
                    val key = name.lowercase(Locale.ROOT)
                    existingTags[key]?.id ?: dao.insertTag(TagEntity(name = name)).also { id ->
                        existingTags[key] = TagEntity(id = id, name = name)
                        createdTags += 1
                    }
                }.distinct()
                if (tagIds.isNotEmpty()) {
                    dao.insertAnimeTags(tagIds.map { tagId -> AnimeTagEntity(animeId, tagId) })
                }
            }
        }

        BangumiImportSummary(
            addedCount = added,
            mergedCount = merged,
            restoredCount = restored,
            skippedCount = skipped,
            importedTagCount = createdTags,
        )
    }
}
