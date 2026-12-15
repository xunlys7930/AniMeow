package com.animeow.app.data.local

val COMPLETED_WATCH_STATUSES = setOf(
    "看完",
    "看过",
    "已看",
    "已完成",
    "完成",
    "已读",
    "读完",
    "已玩",
    "通关",
    "已通关",
    "已听",
    "听完",
)

val DROPPED_WATCH_STATUSES = setOf("抛弃", "弃番", "弃坑", "已弃")

val ACTIVE_WATCH_STATUSES = setOf("在看", "在读", "在玩", "在听")

fun isCompletedWatchStatus(status: String): Boolean = status.trim() in COMPLETED_WATCH_STATUSES

fun AnimeEntity.isCompletedForPinFilter(): Boolean {
    val cleanStatus = status.trim()
    if (isCompletedWatchStatus(cleanStatus)) return true
    if (cleanStatus.isEmpty()) {
        return totalEpisodes > 0 && watchedEpisodes >= totalEpisodes
    }
    return false
}

fun AnimeEntity.isDroppedForPinFilter(): Boolean = status.trim() in DROPPED_WATCH_STATUSES

fun AnimeEntity.isActiveForPinFilter(): Boolean = status.trim() in ACTIVE_WATCH_STATUSES

fun AnimeEntity.isUnfinishedForPinFilter(): Boolean =
    !isCompletedForPinFilter() && !isDroppedForPinFilter()

// Only the original seeded IDs with their original storage names have a reading alias.
internal fun readingStatusLabels(statuses: List<WatchStatusEntity>): Map<String, String> {
    val existing = statuses.mapTo(hashSetOf()) { it.name }
    return buildMap {
        statuses.forEach { status ->
            val alias = when (status.id to status.name) {
                1L to "在看" -> "在读"
                2L to "看完" -> "读完"
                3L to "想看" -> "想读"
                else -> return@forEach
            }
            if (alias !in existing) put(status.name, alias)
        }
    }
}
