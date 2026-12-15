package com.animeow.app.ui.visual

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import com.animeow.app.ui.icons.IconGlyph
import com.animeow.app.ui.theme.tabularNumbers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val NUDGE_MIN_DP = -96
internal const val NUDGE_MAX_DP = 96
internal val NUDGE_STEP_OPTIONS = listOf(1, 4, 8)

internal sealed class NudgeInputValidation {
    data class Valid(val value: Int) : NudgeInputValidation()
    data class Invalid(val message: String) : NudgeInputValidation()
}

internal fun validateNudgeInput(raw: String): NudgeInputValidation {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return NudgeInputValidation.Invalid("请输入整数偏移值（范围 $NUDGE_MIN_DP ~ $NUDGE_MAX_DP dp）")
    }
    val parsed = trimmed.toIntOrNull()
        ?: return NudgeInputValidation.Invalid("请输入有效整数（可带负号）")
    if (parsed !in NUDGE_MIN_DP..NUDGE_MAX_DP) {
        return NudgeInputValidation.Invalid("偏移范围限制在 $NUDGE_MIN_DP 到 $NUDGE_MAX_DP dp 之间")
    }
    return NudgeInputValidation.Valid(parsed)
}

@Composable
internal fun VisualNudgeControl(
    styleKey: String,
    editor: VisualController,
    history: History,
    showSnapSwitch: Boolean = true,
) {
    val draft = history.current
    val scopeKey = editor.activeOffsetScope
    val (x, y) = Positions(scopeKey, draft.tracker.visualOffsets).get(styleKey)
    val stepUnit = editor.nudgeStepDp
    val currentX by rememberUpdatedState(x)
    val currentY by rememberUpdatedState(y)
    val currentDraft by rememberUpdatedState(draft)
    var editingAxis by remember(styleKey) { mutableStateOf<String?>(null) }

    fun commitMove(nextX: Int, nextY: Int) {
        history.change(
            currentDraft.moveByKey(
                key = styleKey,
                x = nextX.coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP),
                y = nextY.coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP),
                scope = scopeKey,
                all = editor.all,
            ),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 坐标读取 + 单轴输入 + 固定占位归位按钮（防按钮漂移）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AxisValueChip(
                axis = "X",
                valueDp = x,
                onClick = { editingAxis = "X" },
                modifier = Modifier.weight(1f),
            )
            AxisValueChip(
                axis = "Y",
                valueDp = y,
                onClick = { editingAxis = "Y" },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { commitMove(0, 0) },
                enabled = x != 0 || y != 0,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 56.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text("归位")
            }
        }

        // 显式步长选择（1 / 4 / 8 dp，完全独立于吸附开关）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "微调步长",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            NUDGE_STEP_OPTIONS.forEach { step ->
                FilterChip(
                    selected = stepUnit == step,
                    onClick = { editor.nudgeStepDp = step },
                    label = { Text("${step} dp") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }

        // 空间关系排列方向键（支持单击 1 步 + 长按连移，松手一次性提交单步撤销）
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            NudgeDirectionButton(
                label = "上移",
                icon = AppIcons.Up,
                stepUnit = stepUnit,
                dx = 0,
                dy = -stepUnit,
                styleKey = styleKey,
                scopeKey = scopeKey,
                all = editor.all,
                history = history,
                getXY = { currentX to currentY },
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NudgeDirectionButton(
                    label = "左移",
                    icon = AppIcons.Back,
                    stepUnit = stepUnit,
                    dx = -stepUnit,
                    dy = 0,
                    styleKey = styleKey,
                    scopeKey = scopeKey,
                    all = editor.all,
                    history = history,
                    getXY = { currentX to currentY },
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "${stepUnit}dp",
                            style = MaterialTheme.typography.labelMedium.tabularNumbers,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                NudgeDirectionButton(
                    label = "右移",
                    icon = AppIcons.Forward,
                    stepUnit = stepUnit,
                    dx = stepUnit,
                    dy = 0,
                    styleKey = styleKey,
                    scopeKey = scopeKey,
                    all = editor.all,
                    history = history,
                    getXY = { currentX to currentY },
                )
            }
            NudgeDirectionButton(
                label = "下移",
                icon = AppIcons.Down,
                stepUnit = stepUnit,
                dx = 0,
                dy = stepUnit,
                styleKey = styleKey,
                scopeKey = scopeKey,
                all = editor.all,
                history = history,
                getXY = { currentX to currentY },
            )
        }

        if (showSnapSwitch) {
            VisualSwitchRow(
                label = "拖动时吸附网格与对齐线",
                subtitle = "不影响方向微调按钮的 ${stepUnit} dp 步长",
                checked = editor.snap,
                onCheckedChange = { editor.snap = it },
            )
        }
    }

    editingAxis?.let { axis ->
        val initial = if (axis == "X") x else y
        NudgeCoordinateDialog(
            axis = axis,
            initialValue = initial,
            onDismiss = { editingAxis = null },
            onResetAxis = {
                if (axis == "X") commitMove(0, y) else commitMove(x, 0)
                editingAxis = null
            },
            onConfirm = { newVal ->
                if (axis == "X") commitMove(newVal, y) else commitMove(x, newVal)
                editingAxis = null
            },
        )
    }
}

@Composable
private fun AxisValueChip(
    axis: String,
    valueDp: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .semantics {
                contentDescription = "编辑 $axis 坐标，当前 $valueDp dp"
                stateDescription = "$valueDp dp"
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = axis,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "$valueDp dp",
                style = MaterialTheme.typography.labelLarge.tabularNumbers,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun NudgeDirectionButton(
    label: String,
    icon: IconGlyph,
    stepUnit: Int,
    dx: Int,
    dy: Int,
    styleKey: String,
    scopeKey: String,
    all: Boolean,
    history: History,
    getXY: () -> Pair<Int, Int>,
) {
    val scope = rememberCoroutineScope()
    val latestDx by rememberUpdatedState(dx)
    val latestDy by rememberUpdatedState(dy)

    OutlinedButton(
        onClick = {},
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 84.dp)
            .semantics {
                contentDescription = "$label $stepUnit dp，长按连续移动"
                onClick(label = "$label $stepUnit dp") {
                    val origin = history.current
                    val (startX, startY) = getXY()
                    val nextX = (startX + latestDx).coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP)
                    val nextY = (startY + latestDy).coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP)
                    history.change(origin.moveByKey(styleKey, nextX, nextY, scopeKey, all), origin)
                    true
                }
            }
            .pointerInput(styleKey, scopeKey, all, stepUnit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val origin = history.current
                    val (startX, startY) = getXY()
                    var curX = (startX + latestDx).coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP)
                    var curY = (startY + latestDy).coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP)
                    var active = true
                    // Apply immediate single step preview on tap/press
                    history.preview(origin.moveByKey(styleKey, curX, curY, scopeKey, all))

                    val repeatJob = scope.launch {
                        delay(350)
                        while (active) {
                            curX = (curX + latestDx).coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP)
                            curY = (curY + latestDy).coerceIn(NUDGE_MIN_DP, NUDGE_MAX_DP)
                            history.preview(origin.moveByKey(styleKey, curX, curY, scopeKey, all))
                            delay(85)
                        }
                    }

                    try {
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                        } while (true)
                        val finalDraft = history.current
                        if (finalDraft != origin) {
                            history.change(finalDraft, origin)
                        }
                    } catch (t: Throwable) {
                        history.preview(origin)
                        throw t
                    } finally {
                        active = false
                        repeatJob.cancel()
                    }
                }
            },
    ) {
        AppIcon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.roleButtonSemantics() {
    // OutlinedButton already carries Role.Button; helper keeps semantics block tidy.
}

@Composable
private fun NudgeCoordinateDialog(
    axis: String,
    initialValue: Int,
    onDismiss: () -> Unit,
    onResetAxis: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember(axis, initialValue) { mutableStateOf(initialValue.toString()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置 $axis 轴偏移（dp）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        errorMsg = null
                    },
                    singleLine = true,
                    label = { Text("偏移值（$NUDGE_MIN_DP ~ $NUDGE_MAX_DP dp）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = errorMsg != null,
                    supportingText = errorMsg?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onResetAxis) { Text("${axis} 归零") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when (val result = validateNudgeInput(text)) {
                        is NudgeInputValidation.Valid -> onConfirm(result.value)
                        is NudgeInputValidation.Invalid -> errorMsg = result.message
                    }
                },
            ) {
                Text("确定")
            }
        },
    )
}
