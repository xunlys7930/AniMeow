package com.animeow.app.ui.agent

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animeow.app.data.agent.runtime.AgentRunManager
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.playback.playbackMotionEnabled
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun AgentHomeEntry(
    runManager: AgentRunManager,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val running by remember(runManager) {
        runManager.activeRuns.map { it.isNotEmpty() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)

    IconButton(onClick = onClick, modifier = modifier) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            AppIcon(AppIcons.Sparkles, if (running) "AI 助手，正在回复" else "AI 助手")
            if (running) {
                val alpha = if (playbackMotionEnabled()) {
                    val transition = rememberInfiniteTransition(label = "助手入口")
                    transition.animateFloat(
                        initialValue = 0.45f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
                        label = "回复提示",
                    ).value
                } else 1f
                Box(
                    Modifier.align(Alignment.TopEnd).size(6.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha), CircleShape),
                )
            }
        }
    }
}
