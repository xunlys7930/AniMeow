package com.animeow.app.ui.importer

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.importer.SpreadsheetConflictStrategy
import com.animeow.app.data.importer.SpreadsheetExportSummary
import com.animeow.app.data.importer.SpreadsheetField
import com.animeow.app.data.importer.SpreadsheetImportSummary
import com.animeow.app.data.importer.SpreadsheetPreview
import com.animeow.app.data.importer.SpreadsheetTransferService
import com.animeow.app.util.runCatchingCancellable
import com.animeow.app.util.withDataTransferLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SpreadsheetTransferUiState {
    data object Idle : SpreadsheetTransferUiState
    data object Inspecting : SpreadsheetTransferUiState
    data class Ready(
        val preview: SpreadsheetPreview,
        val mapping: Map<SpreadsheetField, Int>,
        val strategy: SpreadsheetConflictStrategy = SpreadsheetConflictStrategy.MERGE,
        val message: String? = null,
    ) : SpreadsheetTransferUiState
    data class Importing(val request: Ready) : SpreadsheetTransferUiState
    data object Exporting : SpreadsheetTransferUiState
    data class ImportSuccess(
        val summary: SpreadsheetImportSummary,
        val savingFailures: Boolean = false,
        val notice: String? = null,
    ) : SpreadsheetTransferUiState
    data class ExportSuccess(val summary: SpreadsheetExportSummary) : SpreadsheetTransferUiState
    data class Error(val message: String) : SpreadsheetTransferUiState
}

class SpreadsheetTransferViewModel(application: Application) : AndroidViewModel(application) {
    private val service = SpreadsheetTransferService(
        context = application,
        database = (application as AniMeowApplication).database,
    )
    private val _state = MutableStateFlow<SpreadsheetTransferUiState>(SpreadsheetTransferUiState.Idle)
    val state: StateFlow<SpreadsheetTransferUiState> = _state.asStateFlow()

    private val busy get() = when (val current = _state.value) {
        is SpreadsheetTransferUiState.ImportSuccess -> current.savingFailures
        is SpreadsheetTransferUiState.Importing, SpreadsheetTransferUiState.Exporting, SpreadsheetTransferUiState.Inspecting -> true
        else -> false
    }

    fun inspect(uri: Uri) = viewModelScope.launch {
        if (busy) return@launch
        _state.value = SpreadsheetTransferUiState.Inspecting
        _state.value = runCatchingCancellable { service.inspect(uri) }.fold(
            onSuccess = { SpreadsheetTransferUiState.Ready(it, it.suggestedMapping) },
            onFailure = { SpreadsheetTransferUiState.Error(it.message ?: "无法读取表格") },
        )
    }

    fun setMapping(field: SpreadsheetField, column: Int?) {
        val current = _state.value as? SpreadsheetTransferUiState.Ready ?: return
        val updated = current.mapping.toMutableMap().apply {
            if (column == null) remove(field) else put(field, column)
        }
        _state.value = current.copy(mapping = updated)
    }

    fun setStrategy(strategy: SpreadsheetConflictStrategy) {
        val current = _state.value as? SpreadsheetTransferUiState.Ready ?: return
        _state.value = current.copy(strategy = strategy)
    }

    fun importData() {
        val current = _state.value as? SpreadsheetTransferUiState.Ready ?: return
        viewModelScope.launch {
            _state.value = SpreadsheetTransferUiState.Importing(current.copy(message = null))
            _state.value = runCatchingCancellable {
                withDataTransferLock {
                    service.importRows(current.preview, current.mapping, current.strategy)
                }
            }.fold(
                onSuccess = { SpreadsheetTransferUiState.ImportSuccess(it) },
                onFailure = {
                    current.copy(message = it.message ?: "导入失败，资料库未发生改变")
                },
            )
        }
    }

    fun saveFailures(uri: Uri) = viewModelScope.launch {
        val current = _state.value as? SpreadsheetTransferUiState.ImportSuccess ?: return@launch
        if (busy || current.summary.failures.isEmpty()) return@launch
        _state.value = current.copy(savingFailures = true, notice = null)
        val result = runCatchingCancellable { service.exportFailures(uri, current.summary) }
        _state.value = current.copy(notice = result.fold(
            onSuccess = { "已保存异常行。修正后选择这份表格即可补导。" },
            onFailure = { "未能保存异常行，请检查存储空间或更换位置后重试。" },
        ))
    }

    fun export(uri: Uri) = viewModelScope.launch {
        if (busy) return@launch
        _state.value = SpreadsheetTransferUiState.Exporting
        _state.value = runCatchingCancellable { withDataTransferLock { service.export(uri) } }.fold(
            onSuccess = { SpreadsheetTransferUiState.ExportSuccess(it) },
            onFailure = { SpreadsheetTransferUiState.Error(it.message ?: "导出失败") },
        )
    }

    fun reset() {
        if (busy) return
        _state.value = SpreadsheetTransferUiState.Idle
    }
}
