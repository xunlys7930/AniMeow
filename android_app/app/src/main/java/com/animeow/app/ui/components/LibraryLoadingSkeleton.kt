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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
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
) {
    val motion = LocalMotionLevel.current
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val fillBrush: Brush = if (motion == MotionLevel.FULL) {
        val transition = rememberInfiniteTransition(label = "loading_skeleton")
        val shift by transition.animateFloat(
            initialValue = -0.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "loading_shimmer",
        )
        val start = (shift - 0.35f) * 600f
        val end = (shift + 0.35f) * 600f
        Brush.linearGradient(
            colors = listOf(baseColor, highlightColor, baseColor),
            start = Offset(start, start * 0.4f),
            end = Offset(end, end * 0.4f),
        )
    } else {
        SolidColor(baseColor)
    }

    val semanticsModifier = modifier
        .fillMaxWidth()
        .padding(12.dp)
        .semantics { contentDescription = "正在加载作品" }

    when (layout) {
        LibrarySkeletonLayout.LIST -> {
            Column(
                modifier = semanticsModifier,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(rows.coerceIn(1, 5)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier
                                .size(66.dp, 88.dp)
                                .clip(MaterialTheme.shapes.medium)
                                .background(fillBrush),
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
                                    .background(fillBrush),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.45f)
                                    .height(12.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(fillBrush),
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.9f)
                                    .height(8.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(fillBrush),
                            )
                        }
                    }
                }
            }
        }
        LibrarySkeletonLayout.GRID -> {
            val safeColumns = columns.coerceIn(2, 5)
            val safeRatio = aspectRatio.coerceIn(0.5f, 1.9f)
            Column(
                modifier = semanticsModifier,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                repeat(rows.coerceIn(1, 4)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                                        .background(fillBrush),
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.86f)
                                        .height(13.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .background(fillBrush),
                                )
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.55f)
                                        .height(10.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .background(fillBrush),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
