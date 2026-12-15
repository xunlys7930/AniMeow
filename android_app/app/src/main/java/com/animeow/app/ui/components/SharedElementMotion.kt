@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.animeow.app.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }
val LocalAnimeSharedTransitionState = compositionLocalOf<AnimeSharedTransitionState?> { null }

object AnimeSharedOrigin {
    const val MAIN = "main"
    const val PINNED = "pinned"
    const val WATCHING = "watching"
    const val BOOKS = "books"
    const val SEARCH = "search"
    const val PLAYBACK = "playback"
    const val HOME_CONTINUE = "home_continue"
    const val HOME_RECENT = "home_recent"
    const val HOME_INCOMPLETE = "home_incomplete"
    const val HOME_CALENDAR = "home_calendar"
    const val SERIES_DETAIL = "series_detail"
    const val SERIES_SHELF = "series_shelf"
}

object SeriesSharedOrigin {
    const val TRACKER = "tracker"
    const val SHELF = "shelf"
}

@Immutable
data class SeriesSharedSnapshot(
    val name: String = "",
    val coverUrl: String? = null,
)

@Stable
class AnimeSharedTransitionState {
    private val originsByAnimeId = mutableStateMapOf<Long, String>()
    private val seriesOriginsById = mutableStateMapOf<Long, String>()
    private val seriesSnapshotsById = mutableStateMapOf<Long, SeriesSharedSnapshot>()

    fun markOpening(animeId: Long, origin: String) {
        if (animeId > 0L && origin.isNotBlank()) {
            originsByAnimeId[animeId] = origin
        }
    }

    fun clearOrigin(animeId: Long) {
        if (animeId > 0L) {
            originsByAnimeId.remove(animeId)
        }
    }

    fun originFor(animeId: Long): String? =
        if (animeId > 0L) originsByAnimeId[animeId] else null

    fun hasActiveOrigin(animeId: Long?): Boolean =
        animeId != null && animeId > 0L && originsByAnimeId.containsKey(animeId)

    fun markSeriesOpening(
        seriesId: Long,
        origin: String,
        name: String = "",
        coverUrl: String? = null,
    ) {
        if (seriesId > 0L && origin.isNotBlank()) {
            seriesOriginsById[seriesId] = origin
            if (name.isNotBlank() || !coverUrl.isNullOrBlank()) {
                seriesSnapshotsById[seriesId] = SeriesSharedSnapshot(name = name, coverUrl = coverUrl)
            }
        }
    }

    fun clearSeriesOrigin(seriesId: Long) {
        if (seriesId > 0L) {
            seriesOriginsById.remove(seriesId)
            seriesSnapshotsById.remove(seriesId)
        }
    }

    fun seriesOriginFor(seriesId: Long): String? =
        if (seriesId > 0L) seriesOriginsById[seriesId] else null

    fun seriesSnapshotFor(seriesId: Long): SeriesSharedSnapshot? =
        if (seriesId > 0L) seriesSnapshotsById[seriesId] else null

    fun hasActiveSeriesOrigin(seriesId: Long?): Boolean =
        seriesId != null && seriesId > 0L && seriesOriginsById.containsKey(seriesId)
}

internal fun animeSharedCoverKey(origin: String, animeId: Long): String =
    "anime-cover:$origin:$animeId"

internal fun animeSharedTitleKey(origin: String, animeId: Long): String =
    "anime-title:$origin:$animeId"

internal fun seriesSharedCoverKey(origin: String, seriesId: Long): String =
    "series-cover:$origin:$seriesId"

internal fun seriesSharedTitleKey(origin: String, seriesId: Long): String =
    "series-title:$origin:$seriesId"

private val AnimeSharedBoundsTransform = BoundsTransform { _, _ ->
    tween(durationMillis = 360, easing = AniMeowContinuityEasing)
}

@Composable
fun Modifier.animeSharedCover(
    animeId: Long,
    origin: String?,
    shape: Shape,
): Modifier {
    if (animeId <= 0L || origin.isNullOrBlank()) return this
    if (LocalMotionLevel.current != MotionLevel.FULL) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        sharedElement(
            rememberSharedContentState(key = animeSharedCoverKey(origin, animeId)),
            animatedVisibilityScope = animatedScope,
            boundsTransform = AnimeSharedBoundsTransform,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}

@Composable
fun Modifier.animeSharedTitle(
    animeId: Long,
    origin: String?,
): Modifier {
    if (animeId <= 0L || origin.isNullOrBlank()) return this
    if (LocalMotionLevel.current != MotionLevel.FULL) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        sharedBounds(
            rememberSharedContentState(key = animeSharedTitleKey(origin, animeId)),
            animatedVisibilityScope = animatedScope,
            enter = fadeIn(tween(durationMillis = 220, easing = AniMeowEnterEasing)),
            exit = fadeOut(tween(durationMillis = 140, easing = AniMeowExitEasing)),
            boundsTransform = AnimeSharedBoundsTransform,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.CenterStart),
        )
    }
}

@Composable
fun Modifier.seriesSharedCover(
    seriesId: Long,
    origin: String?,
    shape: Shape,
): Modifier {
    if (seriesId <= 0L || origin.isNullOrBlank()) return this
    if (LocalMotionLevel.current != MotionLevel.FULL) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        sharedElement(
            rememberSharedContentState(key = seriesSharedCoverKey(origin, seriesId)),
            animatedVisibilityScope = animatedScope,
            boundsTransform = AnimeSharedBoundsTransform,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}

@Composable
fun Modifier.seriesSharedTitle(
    seriesId: Long,
    origin: String?,
): Modifier {
    if (seriesId <= 0L || origin.isNullOrBlank()) return this
    if (LocalMotionLevel.current != MotionLevel.FULL) return this
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        sharedBounds(
            rememberSharedContentState(key = seriesSharedTitleKey(origin, seriesId)),
            animatedVisibilityScope = animatedScope,
            enter = fadeIn(tween(durationMillis = 220, easing = AniMeowEnterEasing)),
            exit = fadeOut(tween(durationMillis = 140, easing = AniMeowExitEasing)),
            boundsTransform = AnimeSharedBoundsTransform,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit, Alignment.CenterStart),
        )
    }
}
