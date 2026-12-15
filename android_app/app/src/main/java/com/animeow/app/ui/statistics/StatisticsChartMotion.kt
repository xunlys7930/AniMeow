package com.animeow.app.ui.statistics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.animeow.app.ui.components.AniMeowEnterEasing
import com.animeow.app.ui.components.motionAnimationSpec
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

/** Read these values only when drawing. Each chart shares one entrance across all of its marks. */
internal class StatisticsChartMotion(
    private val motion: MotionLevel,
    private val entrance: State<Float>,
    private val weights: List<State<Float>>,
) {
    val reveal: Float get() = if (motion == MotionLevel.FULL) entrance.value else 1f
    val alpha: Float get() = if (motion == MotionLevel.REDUCED) entrance.value else 1f
    fun weight(index: Int) = weights[index].value
    fun totalWeight(): Float = weights.fold(0f) { sum, weight -> sum + weight.value }
    fun fraction(index: Int): Float = (weight(index) * reveal).coerceIn(0f, 1f)
}

@Composable
internal fun rememberStatisticsChart(
    items: List<NamedCount>,
    durationMillis: Int,
    donut: Boolean = false,
): StatisticsChartMotion {
    val motion = LocalMotionLevel.current
    val entrance = if (motion == MotionLevel.NONE) rememberUpdatedState(1f) else {
        val reduced = motion == MotionLevel.REDUCED
        val progress = remember(motion, if (reduced) items else null) { Animatable(if (reduced) 0.45f else 0f) }
        val spec = motionAnimationSpec<Float>(if (reduced) 220 else durationMillis, AniMeowEnterEasing)
        LaunchedEffect(progress) { progress.animateTo(1f, spec) }
        progress.asState()
    }
    // Only real data changes retarget a mark. Reordered tags keep their own animated value.
    val divisor = if (donut) 1 else items.maxOfOrNull(NamedCount::count)?.coerceAtLeast(1) ?: 1
    val weights = items.map { item ->
        key(item.id ?: item.filterValue ?: item.name) {
            val target = item.count.coerceAtLeast(0).toFloat() / divisor
            if (motion == MotionLevel.FULL) {
                animateFloatAsState(target, motionAnimationSpec(260, AniMeowEnterEasing), label = "statistics_value")
            } else rememberUpdatedState(target)
        }
    }
    return StatisticsChartMotion(motion, entrance, weights)
}
