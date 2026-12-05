package com.animeow.app.data.agent.model

import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.local.normalizeSubjectType

internal data class EffectiveProgress(
    val current: Int,
    val total: Int,
    val unit: String,
    val totalUnknown: Boolean,
    val displayText: String,
    val isInProgress: Boolean,
)

internal fun isStatusInProgress(status: String): Boolean = when (status.trim()) {
    "在看", "在读", "在玩", "在听", "进行中" -> true
    else -> false
}

/**
 * Single canonical progress resolver shared by ReadLibraryTools, spoiler shield,
 * and UI work context, preventing anime/book dual-track unit mismatches.
 */
internal fun resolveEffectiveAnimeProgress(
    anime: AnimeEntity,
    tags: Collection<String> = emptyList(),
): EffectiveProgress {
    val inProgress = isStatusInProgress(anime.status)
    val subject = normalizeSubjectType(anime.subjectType)
    if (subject != "book") {
        val unknown = anime.totalEpisodes <= 0
        val current = anime.watchedEpisodes.coerceAtLeast(0)
        val total = anime.totalEpisodes.coerceAtLeast(0)
        val display = if (unknown) {
            "已看 $current 集（总集数未知）"
        } else {
            "已看 $current / $total 集"
        }
        return EffectiveProgress(
            current = current,
            total = total,
            unit = "集",
            totalUnknown = unknown,
            displayText = display,
            isInProgress = inProgress,
        )
    }

    val volumes = anime.bookReadVolumes?.takeIf { it > 0 }
    val chapters = anime.bookReadChapters?.takeIf { it > 0 }
    val formatLower = anime.mediaFormat.orEmpty().trim().lowercase()
    val tagsLower = tags.map { it.trim().lowercase() }

    val preferVolumeByFormat = formatLower.contains("小说") || formatLower.contains("novel")
    val preferChapterByFormat = formatLower.contains("漫画") || formatLower.contains("manga")
    val preferVolumeByTag = tagsLower.any { it.contains("轻小说") || it.contains("小说") }
    val preferChapterByTag = tagsLower.any { it.contains("漫画") }

    val unit: String
    val current: Int
    when {
        volumes != null && chapters == null -> {
            unit = "卷"
            current = volumes
        }
        chapters != null && volumes == null -> {
            unit = "话"
            current = chapters
        }
        volumes != null && chapters != null -> {
            if (preferChapterByFormat || (!preferVolumeByFormat && preferChapterByTag && !preferVolumeByTag)) {
                unit = "话"
                current = chapters
            } else {
                unit = "卷"
                current = volumes
            }
        }
        preferVolumeByFormat || (!preferChapterByFormat && preferVolumeByTag && !preferChapterByTag) -> {
            unit = "卷"
            current = anime.watchedEpisodes.coerceAtLeast(0)
        }
        else -> {
            unit = "话"
            current = anime.watchedEpisodes.coerceAtLeast(0)
        }
    }

    val total = anime.totalEpisodes.coerceAtLeast(0)
    val unknown = total <= 0
    val baseDisplay = if (unknown) {
        "已读 $current $unit（总${unit}数未知）"
    } else {
        "已读 $current / $total $unit"
    }
    val supplement = when {
        volumes != null && chapters != null && unit == "卷" -> "（第 $chapters 话）"
        volumes != null && chapters != null && unit == "话" -> "（第 $volumes 卷）"
        else -> ""
    }
    return EffectiveProgress(
        current = current,
        total = total,
        unit = unit,
        totalUnknown = unknown,
        displayText = baseDisplay + supplement,
        isInProgress = inProgress,
    )
}
