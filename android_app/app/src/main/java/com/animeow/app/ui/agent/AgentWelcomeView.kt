package com.animeow.app.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.db.AgentPersonaEntity
import com.animeow.app.data.agent.model.AgentWorkContext
import com.animeow.app.data.agent.runtime.AgentSkillCatalog
import com.animeow.app.data.agent.runtime.PersonaMode
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons

internal data class AgentStarterPrompt(
    val title: String,
    val prompt: String,
)

internal fun resolveWelcomeStarters(
    personaMode: PersonaMode,
    hasAttachedWork: Boolean,
): List<AgentStarterPrompt> {
    if (personaMode == PersonaMode.PURE_ROLEPLAY) {
        return buildList {
            if (hasAttachedWork) {
                add(
                    AgentStarterPrompt(
                        title = "聊聊当前作品里印象最深的一幕（不剧透）",
                        prompt = "在不剧透后续剧情的前提下，聊聊你对这部作品里目前印象最深的一幕吧。",
                    ),
                )
            }
            add(
                AgentStarterPrompt(
                    title = "早安，今天过得怎么样？",
                    prompt = "早安，今天过得怎么样？有什么想和我分享的小事吗？",
                ),
            )
            add(
                AgentStarterPrompt(
                    title = "聊聊刚才的话题，多说点你的想法",
                    prompt = "关于刚才的话题，我还想多听听你的真实想法。",
                ),
            )
            add(
                AgentStarterPrompt(
                    title = "如果现在一起出门散步，你会想去哪？",
                    prompt = "如果现在我们一起出门散步或吃点甜点，你会想去哪里？",
                ),
            )
            add(
                AgentStarterPrompt(
                    title = "用你自己的口吻给我讲件最近的小事",
                    prompt = "用你自己的口吻，给我讲一件你最近遇到的有趣小事吧。",
                ),
            )
        }
    }
    return if (hasAttachedWork) {
        listOf(
            AgentStarterPrompt(
                title = "帮我梳理到目前进度为止的人物关系（防剧透）",
                prompt = "帮我梳理到目前进度为止的人物关系，注意别剧透",
            ),
            AgentStarterPrompt(
                title = "这部作品和我高分收藏的题材契合吗？",
                prompt = "这部作品和我平时高分收藏的题材契合吗？",
            ),
            AgentStarterPrompt(
                title = "查查这部作品的播出信息和总集数",
                prompt = "帮我查查这部作品的播出信息和总集数",
            ),
        )
    } else {
        listOf(
            AgentStarterPrompt(
                title = "汇总一下我的藏品库概况",
                prompt = "汇总一下我的藏品库概况",
            ),
            AgentStarterPrompt(
                title = "今天有哪些新番在放送？",
                prompt = "今天有哪些新番在放送？",
            ),
            AgentStarterPrompt(
                title = "根据高分收藏标签，推荐几部类似动画",
                prompt = "根据我高分收藏的标签，推荐几部类似动画",
            ),
            AgentStarterPrompt(
                title = "找出总集数未知或还没评分的动画",
                prompt = "帮我找出总集数未知或还没评分的动画",
            ),
        )
    }
}


@Composable
internal fun EmptyAgentWelcome(
    attachedWork: AgentWorkContext?,
    shieldOn: Boolean,
    roleplayThreeTrack: Boolean,
    activePersona: AgentPersonaEntity?,
    onQuickPrompt: (String) -> Unit,
    onInsertSlash: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mode = activePersona?.let { PersonaMode.fromWire(it.mode) } ?: PersonaMode.ASSISTANT
    val theatre = mode == PersonaMode.PURE_ROLEPLAY
    val suggestions = remember(mode, attachedWork != null) { resolveWelcomeStarters(mode, attachedWork != null) }
    val tokens = agentVisualTokens()
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val aura = if (theatre && tokens.glass) {
            Modifier.background(Brush.radialGradient(listOf(colors.primary.copy(alpha = 0.20f), Color.Transparent)))
        } else Modifier
        Column(
            modifier = Modifier.fillMaxWidth().then(aura).padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.background(colors.primaryContainer, CircleShape).padding(5.dp),
                contentAlignment = Alignment.Center,
            ) {
                AssistantAvatarBadge(
                    activePersona?.name ?: "追番喵助手", activePersona?.avatarUri,
                    size = if (theatre) 72.dp else 52.dp,
                )
            }
            Text(activePersona?.name ?: "追番喵 AI 伴看助手", style = MaterialTheme.typography.headlineSmall)
            Text(
                activePersona?.summary?.takeIf { it.isNotBlank() }
                    ?: if (theatre) "纯角色陪伴" else "藏品整理 · 防剧透伴看 · 口味推荐",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        attachedWork?.let { work ->
            Surface(
                color = colors.primaryContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(work.ref.kind.displayLabel, style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    Text(work.title, style = MaterialTheme.typography.titleMedium)
                    Text(listOf(work.status, work.progressText).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    if (shieldOn) Text("防剧透已开启", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        val opening = activePersona?.openingLine.orEmpty()
        if (opening.isNotBlank()) {
            Surface(
                color = colors.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                border = BorderStroke(0.75.dp, tokens.edge),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (roleplayThreeTrack) {
                    AgentMarkdownContent(
                        markdown = opening,
                        roleplayStyle = true,
                        roleplayThreeTrack = true,
                        modifier = Modifier.padding(14.dp),
                    )
                } else {
                    Text(
                        formatRoleplayAnnotatedText(opening, colors.onSurface, tokens.narrationColor, colors.onSurface),
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
        if (theatre || attachedWork != null) {
            Text(
                if (theatre) "开聊灵感" else "围绕本作快速开始",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )
            for (starter in suggestions) {
                Surface(
                    onClick = { onQuickPrompt(starter.prompt) },
                    color = if (theatre) colors.primaryContainer else colors.surfaceContainerLow,
                    shape = if (theatre) CircleShape else MaterialTheme.shapes.medium,
                    border = BorderStroke(0.75.dp, tokens.edge),
                    modifier = if (theatre) Modifier else Modifier.fillMaxWidth(),
                ) {
                    Text(starter.title, Modifier.padding(horizontal = 14.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else {
            val icons = listOf(AppIcons.Book, AppIcons.Calendar, AppIcons.Sparkles, AppIcons.CheckCircle)
            val labels = listOf("藏品库概览", "今日新番放送", "按口味推新作", "藏品库体检")
            BoxWithConstraints {
                val minimumCardWidth = 148.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = if (maxWidth >= minimumCardWidth * 2 + 8.dp) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suggestions.indices.chunked(columns).forEach { indices ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (index in indices) {
                                val starter = suggestions[index]
                                Surface(
                                    onClick = { onQuickPrompt(starter.prompt) },
                                    color = colors.surfaceContainerLow,
                                    shape = MaterialTheme.shapes.medium,
                                    border = BorderStroke(0.75.dp, tokens.edge),
                                    modifier = Modifier.weight(1f).heightIn(min = 100.dp),
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        AppIcon(icons[index], null, Modifier.size(19.dp), tint = colors.primary)
                                        Text(labels[index], style = MaterialTheme.typography.titleSmall)
                                        Text(starter.title, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!theatre) {
            Text("常用追番技能", style = MaterialTheme.typography.labelLarge)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AgentSkillCatalog.builtins.forEach { skill ->
                    AssistChip(onClick = { onInsertSlash("${skill.slashTrigger} ") }, label = { Text(skill.slashTrigger) })
                }
            }
        }
    }
}
