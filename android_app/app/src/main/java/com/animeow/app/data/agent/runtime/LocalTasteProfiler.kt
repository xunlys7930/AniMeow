package com.animeow.app.data.agent.runtime

import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.agent.db.AgentDao
import com.animeow.app.data.agent.db.AgentMemoryEntity
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.normalizeSubjectType
import java.time.Instant
import kotlinx.coroutines.flow.first

/**
 * 0-Token local taste profiler: derives a concise taste summary directly from
 * local library ratings, tags, studios, and media counts without calling any LLM.
 */
internal object LocalTasteProfiler {
    const val TASTE_MEMORY_ID = "mem_local_taste_draft"

    suspend fun generateAndSaveDraft(
        libraryRepository: LibraryRepository,
        mainDatabase: AniMeowDatabase,
        agentDao: AgentDao,
    ): AgentMemoryEntity? {
        val animesAll = libraryRepository.getActiveAnimesSnapshot()
        val games = mainDatabase.gameDao().all()
        val audios = mainDatabase.audioWorkDao().observe().first()
        if (animesAll.isEmpty() && games.isEmpty() && audios.isEmpty()) {
            return null
        }

        val animes = animesAll.filter { normalizeSubjectType(it.subjectType) == "anime" }
        val books = animesAll.filter { normalizeSubjectType(it.subjectType) == "book" }
        val allTags = libraryRepository.observeTags().first().associate { it.id to it.name }
        val tagLinks = libraryRepository.observeAnimeTags().first().groupBy({ it.animeId }, { allTags[it.tagId] })

        val highRated = animesAll.filter { (it.rating ?: 0) >= 80 }
        val tagScoreMap = linkedMapOf<String, Int>()
        val sourceList = if (highRated.isNotEmpty()) highRated else animesAll
        for (item in sourceList) {
            val weight = if ((item.rating ?: 0) >= 80) 2 else 1
            for (tag in tagLinks[item.id].orEmpty().filterNotNull()) {
                tagScoreMap[tag] = (tagScoreMap[tag] ?: 0) + weight
            }
        }
        val topTags = tagScoreMap.entries
            .sortedByDescending { it.value }
            .take(6)
            .map { it.key }

        val topStudios = sourceList
            .mapNotNull { it.studio?.trim()?.takeIf(String::isNotEmpty) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(4)
            .map { it.key }

        val ratedCount = animesAll.count { (it.rating ?: 0) > 0 }
        val avgScore = if (ratedCount > 0) {
            animesAll.mapNotNull { it.rating?.takeIf { r -> r > 0 } }.average() / 10.0
        } else {
            null
        }

        val summary = buildString {
            append("本地藏品分布：动画 ${animes.size} 部、书籍 ${books.size} 部、游戏 ${games.size} 部、音声 ${audios.size} 部。")
            if (avgScore != null) {
                append(" 已评分作品均分约 ${String.format("%.1f", avgScore)} 分（高分样本 ${highRated.size} 部）。")
            }
            if (topTags.isNotEmpty()) {
                append(" 高频偏爱标签：${topTags.joinToString("、")}。")
            }
            if (topStudios.isNotEmpty()) {
                append(" 常见制作方：${topStudios.joinToString("、")}。")
            }
        }

        val now = Instant.now().toString()
        val existing = agentDao.getMemory(TASTE_MEMORY_ID)
        val entity = AgentMemoryEntity(
            id = TASTE_MEMORY_ID,
            tier = "pinned",
            category = "taste_profile",
            content = summary,
            source = "local_taste_draft",
            personaId = null,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        agentDao.upsertMemory(entity)
        return entity
    }
}
