package com.animeow.app.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon as VectorIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.animeow.app.data.agent.llm.AgentVisualStyle
import com.animeow.app.data.agent.runtime.AgentSkillCatalog
import com.animeow.app.ui.icons.AgentIcons
import com.animeow.app.ui.icons.AppIcon as Icon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.navigation.LocalFloatingNavigationInset
import com.animeow.app.ui.theme.LocalAccentPaint
import com.animeow.app.ui.theme.accentBackground

@Composable
internal fun AgentComposerBar(
    state: AgentChatUiState,
    input: String,
    isPureRoleplay: Boolean,
    isMainTab: Boolean,
    onDetach: () -> Unit,
    onInput: (String) -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
) {
    var showSlashMenu by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(isPureRoleplay) { if (isPureRoleplay) showSlashMenu = false }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val floatingInset = LocalFloatingNavigationInset.current
    val bottomModifier = if (isMainTab) {
        if (imeVisible) Modifier.imePadding() else Modifier.padding(bottom = floatingInset)
    } else {
        Modifier.navigationBarsPadding().imePadding()
    }
    val canvas = MaterialTheme.colorScheme.surface
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, canvas), endY = 38f))
            .then(bottomModifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(
                if (focused) 1.25.dp else 0.75.dp,
                if (focused) MaterialTheme.colorScheme.primary else agentVisualTokens().edge,
            ),
        ) {
            Column {
                state.attachedWork?.let { work ->
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(work.ref.kind.displayLabel, Modifier.padding(horizontal = 7.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                        }
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(work.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                work.progressText,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = onDetach,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(AppIcons.Close, contentDescription = "移除作品关联", modifier = Modifier.size(16.dp))
                        }
                    }
                    HorizontalDivider(color = agentVisualTokens().edge)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (isPureRoleplay) 14.dp else 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!isPureRoleplay) {
                        Box {
                            FilledTonalIconButton(
                                onClick = { showSlashMenu = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                VectorIcon(painterResource(AgentIcons.SlashCommand), "追番技能", Modifier.size(21.dp))
                            }
                            DropdownMenu(expanded = showSlashMenu, onDismissRequest = { showSlashMenu = false }) {
                                AgentSkillCatalog.builtins.forEach { skill ->
                                    DropdownMenuItem(
                                        text = {
                                                Column {
                                                    Text("${skill.slashTrigger} · ${skill.name}")
                                                    Text(skill.description, style = MaterialTheme.typography.bodySmall)
                                                }
                                            },
                                        onClick = {
                                            showSlashMenu = false
                                            onInput("${skill.slashTrigger} " + input)
                                        },
                                    )
                                }
                                state.customSkills.filter { it.enabled }.forEach { skill ->
                                    DropdownMenuItem(
                                        text = { Text("/${skill.slug} · ${skill.name}") },
                                        onClick = {
                                            showSlashMenu = false
                                            onInput("/${skill.slug} " + input)
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp, max = 120.dp)
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (input.isEmpty()) {
                            Text(
                                text = if (isPureRoleplay) {
                                    "和「${state.activeCustomPersona?.name}」聊点什么…"
                                } else {
                                    "问问藏品、剧情或输入 / 使用技能…"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = onInput,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                lineHeight = 20.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                        )
                    }

                    if (state.activeRun != null) {
                        FilledTonalIconButton(
                            onClick = onStop,
                            modifier = Modifier.size(48.dp),
                        ) {
                            VectorIcon(painterResource(AgentIcons.Stop), "停止生成", Modifier.size(23.dp))
                        }
                    } else {
                        FilledIconButton(
                            enabled = input.isNotBlank(),
                            onClick = {
                                val text = input
                                onSend(text)
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            val tokens = agentVisualTokens()
                            val paint = LocalAccentPaint.current
                            val accent = if (input.isNotBlank() && tokens.style == AgentVisualStyle.FOLLOW_APP) {
                                Modifier.accentBackground(paint, alpha = 0.16f)
                            } else if (input.isNotBlank() && tokens.glass) {
                                Modifier.background(Brush.horizontalGradient(listOf(Color.Transparent, tokens.colors.primary.copy(alpha = 0.25f))))
                            } else Modifier
                            Box(Modifier.size(38.dp).clip(CircleShape).then(accent), contentAlignment = Alignment.Center) {
                                VectorIcon(painterResource(AgentIcons.SendUp), "发送", Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
