package com.animeow.app.ui.anime

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import java.time.LocalDate

internal class EpisodeBackfillSnackbarVisuals(
    count: Int,
    val date: LocalDate,
    val onOpenDate: ((LocalDate) -> Unit)?,
) : SnackbarVisuals {
    override val message = "已补录 $count 集 · $date"
    override val actionLabel = "撤销"
    override val withDismissAction = true
    override val duration = SnackbarDuration.Indefinite
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EpisodeBackfillSnackbar(data: SnackbarData) {
    val visuals = data.visuals as? EpisodeBackfillSnackbarVisuals
    val openDate = visuals?.onOpenDate
    if (visuals == null || openDate == null) {
        Snackbar(data)
        return
    }
    Snackbar(
        actionOnNewLine = true,
        action = {
            val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.inversePrimary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    colors = colors,
                    onClick = {
                        data.dismiss()
                        openDate(visuals.date)
                    },
                ) { Text("查看当天") }
                TextButton(onClick = data::performAction, colors = colors) { Text(visuals.actionLabel) }
            }
        },
        dismissAction = {
            IconButton(onClick = data::dismiss) {
                AppIcon(AppIcons.Close, contentDescription = "关闭")
            }
        },
    ) { Text(visuals.message) }
}
