package com.animeow.app.ui.agent

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.llm.AgentVisualStyle
import com.animeow.app.data.agent.llm.WebSourceCitation
import com.animeow.app.data.agent.runtime.ActiveRunState
import com.animeow.app.data.agent.runtime.stripDisallowedEmojis
import com.animeow.app.ui.icons.AgentIcons
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import java.net.URI

// The pulse changes every frame. Never read it while composing the conversation.
internal fun Modifier.agentPulse(color: Color, pulse: State<Float>?): Modifier = drawBehind {
    drawRoundRect(color, alpha = pulse?.value ?: 1f, cornerRadius = CornerRadius(size.minDimension / 2f))
}

@Composable
internal fun StreamingAssistantBubble(
    active: ActiveRunState,
    assistantDisplayName: String,
    assistantAvatarUri: String?,
    isRoleplay: Boolean,
    roleplayThreeTrack: Boolean,
) {
    val tokens = agentVisualTokens()
    val colors = MaterialTheme.colorScheme
    val waiting = active.streamingContent.isBlank()
    val pulse = if (tokens.motion) {
        val transition = rememberInfiniteTransition(label = "助手生成状态")
        transition.animateFloat(
            initialValue = 0.44f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "生成光点",
        )
    } else null
    val framed = isRoleplay || tokens.style != AgentVisualStyle.INK_STUDIO
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            AssistantAvatarBadge(assistantDisplayName, assistantAvatarUri)
            Box(Modifier.size(6.dp).agentPulse(colors.primary, pulse))
            Text(
                active.statusText,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = if (framed) colors.surfaceContainerLow else Color.Transparent,
            border = if (framed) BorderStroke(0.75.dp, tokens.edge) else null,
        ) {
            Column(Modifier.padding(if (framed) 14.dp else 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active.streamingReasoning.isNotBlank()) {
                    AgentReasoningPanel(active.streamingReasoning, preview = waiting)
                }
                if (waiting) {
                    if (active.streamingReasoning.isBlank()) {
                        Text("正在组织回答…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        listOf(0.68f, 0.42f).forEach { width ->
                            Box(Modifier.fillMaxWidth(width).height(5.dp).agentPulse(colors.primary.copy(alpha = 0.18f), pulse))
                        }
                    }
                } else {
                    AgentMarkdownContent(
                        markdown = active.streamingContent,
                        roleplayStyle = isRoleplay,
                        roleplayThreeTrack = roleplayThreeTrack,
                    )
                    Box(Modifier.size(10.dp, 2.dp).agentPulse(colors.primary, pulse))
                }
            }
        }
    }
}

@Composable
internal fun AgentReasoningPanel(text: String, preview: Boolean = false) {
    var expanded by remember { mutableStateOf<Boolean?>(null) }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = { expanded = !(expanded ?: preview) },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = colors.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(painterResource(AgentIcons.Thinking), null, Modifier.size(16.dp), tint = colors.primary)
                Text("思考过程", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                AppIcon(if (expanded ?: preview) AppIcons.Collapse else AppIcons.Expand, null, Modifier.size(16.dp))
            }
            if (expanded == true || (expanded == null && preview)) {
                Text(
                    stripDisallowedEmojis(text),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = if (expanded == true) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun AgentCitationPanel(citations: List<WebSourceCitation>, onOpenUrl: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val hosts = remember(citations) { citations.map { citation -> runCatching { URI(citation.url).host }.getOrNull().orEmpty() } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Surface(onClick = { expanded = !expanded }, shape = CircleShape, color = colors.primaryContainer) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(painterResource(AgentIcons.WebSearch), null, Modifier.size(15.dp))
                    Text("参考来源 · ${citations.size} 篇", style = MaterialTheme.typography.labelMedium)
                    AppIcon(if (expanded) AppIcons.Collapse else AppIcons.Expand, if (expanded) "收起" else "展开", Modifier.size(14.dp))
                }
            }
            hosts.filter(String::isNotEmpty).distinct().forEach { host ->
                Surface(onClick = { expanded = true }, shape = CircleShape, color = colors.surfaceContainer) {
                    Text(host, Modifier.padding(horizontal = 10.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (expanded) {
            citations.forEachIndexed { index, citation ->
                Surface(
                    onClick = { onOpenUrl(citation.url) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = colors.surfaceContainer,
                ) {
                    Row(Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${index + 1}", Modifier.background(colors.primaryContainer, CircleShape).padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))
                        Column(Modifier.weight(1f)) {
                            Text(stripDisallowedEmojis(citation.title), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(hosts[index].takeIf(String::isNotBlank), citation.publishedAt).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        }
                        AppIcon(AppIcons.OpenExternal, "打开来源", Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}
