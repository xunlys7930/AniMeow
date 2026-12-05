package com.animeow.app.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.animeow.app.data.agent.llm.AgentAppearance
import com.animeow.app.data.agent.llm.AgentVisualStyle
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons

@Composable
internal fun AgentAppearanceCard(
    appearance: AgentAppearance,
    appColors: ColorScheme,
    onChange: ((AgentAppearance) -> AgentAppearance) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(0.75.dp, agentVisualTokens().edge),
        color = colors.surfaceContainerLow,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("外观与阅读风格", style = MaterialTheme.typography.titleMedium)
            val columns = if (LocalDensity.current.fontScale >= 1.35f) 1 else 2
            AgentVisualStyle.entries.chunked(columns).forEach { styles ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (style in styles) {
                        val preview = rememberAgentVisualTokens(style, appColors)
                        val selected = style == appearance.visualStyle
                        Surface(
                            modifier = Modifier.weight(1f).selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onChange { it.copy(visualStyle = style) } },
                            ),
                            shape = MaterialTheme.shapes.small,
                            color = preview.colors.background,
                            contentColor = preview.colors.onBackground,
                            border = BorderStroke(
                                if (selected) 1.5.dp else 0.75.dp,
                                if (selected) preview.colors.primary else preview.edge,
                            ),
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.fillMaxWidth().height(28.dp)) {
                                    Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(0.58f).height(9.dp).background(preview.userBubble, CircleShape))
                                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(0.69f).height(9.dp).background(preview.colors.primaryContainer, CircleShape))
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(style.label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                    if (selected) AppIcon(AppIcons.Check, null, Modifier.size(15.dp), tint = preview.colors.primary)
                                }
                            }
                        }
                    }
                }
            }
            AppearanceSwitch(
                label = "角色扮演三轨分排",
                description = "动作旁白、台词与内心独白独立成行",
                checked = appearance.roleplayThreeTrackLayout,
                onCheckedChange = { checked -> onChange { it.copy(roleplayThreeTrackLayout = checked) } },
            )
            AppearanceSwitch(
                label = "显示每轮消耗",
                description = "在助手回复旁显示 Token 和缓存用量",
                checked = appearance.showTurnUsageChip,
                onCheckedChange = { checked -> onChange { it.copy(showTurnUsageChip = checked) } },
            )
        }
    }
}

@Composable
private fun AppearanceSwitch(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange)
    }
}
