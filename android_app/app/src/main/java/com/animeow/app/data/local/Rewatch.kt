package com.animeow.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.withTransaction
import java.time.OffsetDateTime
import java.util.UUID

@Entity(
    tableName = "rewatch_events",
    indices = [Index(value = ["animeId", "sequence"], unique = true)],
    foreignKeys = [ForeignKey(entity = AnimeEntity::class, parentColumns = ["id"], childColumns = ["animeId"], onDelete = ForeignKey.CASCADE)],
)
data class RewatchEvent(
    @PrimaryKey val id: String,
    val animeId: Long,
    val sequence: Int,
    val roundId: String,
    val action: String,
    val episode: Int,
    val total: Int,
    val recordedAt: String,
)

internal enum class RoundAction { START, MANUAL, PLAYBACK, UNDO, PAUSE, RESUME, END, CANCEL }
internal enum class RoundState { ACTIVE, PAUSED, COMPLETED, ENDED, CANCELLED }

internal data class WatchRound(
    val number: Int, val last: RewatchEvent, val episodes: List<RewatchEvent>, val state: RoundState,
    // A pause is not a new attempt. Undo must invalidate the earlier completed coverage.
    val progressAnchor: String,
) {
    val label get() = if (number == 2) "二刷" else "第 $number 轮"
    val summary get() = "$label ${episodes.size}/${last.total}"
    val open get() = state == RoundState.ACTIVE || state == RoundState.PAUSED
    fun accepts(action: RoundAction): Boolean = when (action) {
        RoundAction.START -> !open
        RoundAction.MANUAL, RoundAction.PLAYBACK, RoundAction.PAUSE -> state == RoundState.ACTIVE
        RoundAction.RESUME -> state == RoundState.PAUSED
        RoundAction.CANCEL -> open && episodes.isEmpty()
        RoundAction.END -> open && episodes.isNotEmpty()
        RoundAction.UNDO -> episodes.isNotEmpty() && (state == RoundState.ACTIVE || state == RoundState.COMPLETED)
    }
}

internal fun watchRounds(events: List<RewatchEvent>): List<WatchRound> {
    var number = 2
    return events.groupBy { it.roundId }.values.map { history ->
        val episodes = mutableListOf<RewatchEvent>()
        var state = RoundState.ACTIVE
        for (entry in history) when (entry.action) {
            "MANUAL", "PLAYBACK" -> {
                episodes += entry
                if (episodes.size == entry.total) state = RoundState.COMPLETED
            }
            "UNDO" -> { episodes.removeLastOrNull(); state = RoundState.ACTIVE }
            "PAUSE" -> state = RoundState.PAUSED
            "RESUME" -> state = RoundState.ACTIVE
            "CANCEL" -> state = RoundState.CANCELLED
            "END" -> state = RoundState.ENDED
        }
        val anchor = history.lastOrNull { it.action != "PAUSE" && it.action != "RESUME" }?.id ?: history.first().id
        WatchRound(number, history.last(), episodes, state, anchor).also { if (state != RoundState.CANCELLED) number++ }
    }
}

internal fun AnimeEntity.canStartRewatch() = !subjectType.isBookSubjectType() && deletedAt == null &&
    totalEpisodes > 0 && watchedEpisodes >= totalEpisodes

/** A stale tap, delayed player callback or retry cannot advance the next episode or another round. */
internal suspend fun AniMeowDatabase.rewatch(
    id: Long, expectedLastId: String?, action: RoundAction, episode: Int? = null,
): RewatchEvent? = withTransaction {
    val dao = libraryDao()
    val anime = dao.getAnime(id)?.takeIf { it.deletedAt == null && !it.subjectType.isBookSubjectType() }
        ?: return@withTransaction null
    val round = watchRounds(dao.rewatchEvents(id)).lastOrNull()
    if (round?.last?.id != expectedLastId || round?.accepts(action) == false) return@withTransaction null
    val start = action == RoundAction.START
    if (start && !anime.canStartRewatch() || !start && round == null) return@withTransaction null
    val count = round?.episodes?.size ?: 0
    val next = when (action) {
        RoundAction.START -> 0
        RoundAction.MANUAL, RoundAction.PLAYBACK -> count + 1
        else -> count
    }
    if (action == RoundAction.PLAYBACK && episode != next) return@withTransaction null
    val eventId = UUID.randomUUID().toString()
    val event = RewatchEvent(
        id = eventId, animeId = id, sequence = (round?.last?.sequence ?: 0) + 1,
        roundId = if (start) eventId else requireNotNull(round).last.roundId,
        action = action.name, episode = next, total = if (start) anime.totalEpisodes else requireNotNull(round).last.total,
        recordedAt = OffsetDateTime.now().toString(),
    )
    dao.appendRewatch(event)
    event
}
