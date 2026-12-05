package com.animeow.app.ui.anime

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.EpisodeBackfill
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.validEpisodeBackfill
import com.animeow.app.ui.components.WatchDatePicker
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.util.runCatchingCancellable
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class EpisodeBackfillViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as AniMeowApplication).libraryRepository

    suspend fun save(animeId: Long, date: LocalDate, first: Int, last: Int, settings: AppearanceSettings) =
        repository.backfillWatchRecords(animeId, date, first, last, settings.autoCompleteStatus, settings.completionStatus)

    suspend fun undo(change: EpisodeBackfill) = repository.undoEpisodeBackfill(change)
}

@Composable
internal fun EpisodeBackfillDialog(
    anime: AnimeEntity,
    settings: AppearanceSettings,
    snackbarHostState: SnackbarHostState,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    initialDate: LocalDate = LocalDate.now(),
    initialEpisode: Int? = null,
    onOpenDate: ((LocalDate) -> Unit)? = null,
    model: EpisodeBackfillViewModel = viewModel(),
) {
    var dateText by rememberSaveable(anime.id, initialDate) { mutableStateOf(initialDate.toString()) }
    var firstText by rememberSaveable(anime.id, initialEpisode) { mutableStateOf(initialEpisode?.toString().orEmpty()) }
    var lastText by rememberSaveable(anime.id) { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var saving by remember(anime.id) { mutableStateOf(false) }
    var saveFailed by remember(anime.id) { mutableStateOf(false) }
    val date = LocalDate.parse(dateText)
    val first = firstText.toIntOrNull() ?: 0
    val last = if (lastText.isBlank()) first else lastText.toIntOrNull() ?: 0
    val valid = validEpisodeBackfill(first, last, anime.totalEpisodes)
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("按日期补录") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(anime.title, style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { showDatePicker = true }, enabled = !saving) {
                    Text("观看日期 $date")
                }
                OutlinedTextField(
                    value = firstText,
                    onValueChange = { firstText = it.filter(Char::isDigit).take(10) },
                    label = { Text("本季起始集数") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    enabled = !saving,
                )
                OutlinedTextField(
                    value = lastText,
                    onValueChange = { lastText = it.filter(Char::isDigit).take(10) },
                    label = { Text("本季结束集数（留空只记一集）") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    enabled = !saving,
                )
                if (saveFailed) {
                    Text("补录失败，请核对集数后重试", color = MaterialTheme.colorScheme.error)
                } else if (date.isAfter(LocalDate.now())) {
                    Text("请选择今天或更早的观看日期", color = MaterialTheme.colorScheme.error)
                } else if (firstText.isNotEmpty() && !valid) {
                    Text("请核对本季集数范围，每次最多补录 500 集")
                } else if (valid && first.toLong() > anime.watchedEpisodes.toLong() + 1) {
                    Text("保存观看记录，当前进度仍是第 ${anime.watchedEpisodes} 集")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (saving) return@Button
                saving = true
                saveFailed = false
                scope.launch {
                    val result = runCatchingCancellable { model.save(anime.id, date, first, last, settings) }
                    saving = false
                    result.onSuccess { change ->
                        onDismiss()
                        if (change == null) {
                            snackbarHostState.showSnackbar("所选集数当天已有记录")
                        } else {
                            val action = snackbarHostState.showSnackbar(
                                EpisodeBackfillSnackbarVisuals(change.records.size, date, onOpenDate),
                            )
                            if (action == SnackbarResult.ActionPerformed) {
                                val undone = runCatchingCancellable { model.undo(change) }
                                snackbarHostState.showSnackbar(
                                    if (undone.getOrDefault(false)) "已撤销补录" else "无法撤销，请检查观看记录",
                                )
                            }
                        }
                    }.onFailure { saveFailed = true }
                }
            }, enabled = valid && !saving && !date.isAfter(LocalDate.now())) {
                Text(if (saving) "保存中…" else "保存")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } },
    )
    if (showDatePicker) {
        WatchDatePicker(date, onDismiss = { showDatePicker = false }) {
            dateText = it.toString()
            showDatePicker = false
        }
    }
}
