package com.animeow.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.theme.LocalMotionLevel
import com.animeow.app.ui.theme.MotionLevel

enum class LibrarySkeletonLayout {
    LIST,
    GRID,
}

@Composable
fun LibraryLoadingSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 3,
    layout: LibrarySkeletonLayout = LibrarySkeletonLayout.LIST,
    columns: Int = 3,
    aspectRatio: Float = 0.72f,
    columnGap: Dp = 10.dp,
    rowGap: Dp = if (layout == LibrarySkeletonLayout.LIST) 16.dp else 14.dp,
    showTitleLine: Boolean = true,
    showInfoLine: Boolean = true,
) {
    val motion = LocalMotionLevel.current
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val fill = if (motion == MotionLevel.FULL) {
        val transition = rememberInfiniteTransition(label = "loading_skeleton")
        val shift = transition.animateFloat(
            initialValue = -0.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "loading_shimmer",
        )
        // Keep the brush and its shader for the lifetime of each measured shape.
        // Translate the gradient in draw only. Counter-translate the rectangle so its
        // bounds stay fixed, even on very narrow text lines and landscape covers.
        Modifier.drawWithCache {
            val radius = (size.width * 0.4f).coerceAtLeast(1f)
            val brush = Brush.horizontalGradient(
                listOf(baseColor, highlightColor, baseColor), startX = -radius, endX = radius,
            )
            onDrawBehind {
                val dx = shift.value * size.width
                translate(left = dx) { drawRect(brush, topLeft = Offset(-dx, 0f), size = size) }
            }
        }
    } else Modifier.background(baseColor)

    val semanticsModifier = modifier
        .fillMaxWidth()
        .semantics { contentDescription = "正在加载作品" }

    when (layout) {
        LibrarySkeletonLayout.LIST -> {
            Column(
                modifier = semanticsModifier,
                verticalArrangement = Arrangement.spacedBy(rowGap),
            ) {
                repeat(rows.coerceIn(1, 5)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier
                                .size(66.dp, 88.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .then(fill),
                        )
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth(0.75f)
                                    .height(17.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .then(fill),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.45f)
                                    .height(12.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .then(fill),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.9f)
                                    .height(8.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .then(fill),
                            )
                        }
                    }
                }
            }
        }
        LibrarySkeletonLayout.GRID -> {
            val safeColumns = columns.coerceIn(2, 6)
            val safeRatio = aspectRatio.takeIf { it.isFinite() }?.coerceIn(0.5f, 1.9f) ?: 0.72f
            Column(
                modifier = semanticsModifier,
                verticalArrangement = Arrangement.spacedBy(rowGap),
            ) {
                repeat(rows.coerceIn(1, 4)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(columnGap),
                    ) {
                        repeat(safeColumns) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(safeRatio)
                                        .clip(MaterialTheme.shapes.medium)
                                        .then(fill),
                                )
                                if (showTitleLine) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(0.86f)
                                            .height(13.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .then(fill),
                                    )
                                }
                                if (showInfoLine) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(0.55f)
                                            .height(10.dp)
                                            .clip(MaterialTheme.shapes.small)
                                            .then(fill),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
