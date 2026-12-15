package com.animeow.app.ui.importer

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.bangumi.*
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

internal enum class BangumiBatchDirection { UPLOAD, DOWNLOAD }
internal enum class BangumiBatchField { STATUS, RATING, PROGRESS }

internal fun BangumiUploadRow.isBatchEligible(direction: BangumiBatchDirection, field: BangumiBatchField): Boolean = when (direction) {
    BangumiBatchDirection.UPLOAD -> when (field) {
        BangumiBatchField.STATUS -> available.status
        BangumiBatchField.RATING -> available.rating && (local.rate ?: 0) > 0
        BangumiBatchField.PROGRESS -> available.progress && (local.progress ?: 0) > (remote?.progress ?: 0)
    }
    BangumiBatchDirection.DOWNLOAD -> when (field) {
        BangumiBatchField.STATUS -> downloadable.status
        BangumiBatchField.RATING -> downloadable.rating && (remote?.rate ?: 0) > 0
        BangumiBatchField.PROGRESS -> downloadable.progress && (remote?.progress ?: 0) > (local.progress ?: 0)
    }
}

internal fun BangumiUploadChoice.hasField(direction: BangumiBatchDirection, field: BangumiBatchField): Boolean = when (direction) {
    BangumiBatchDirection.UPLOAD -> when (field) {
        BangumiBatchField.STATUS -> status
        BangumiBatchField.RATING -> rating
        BangumiBatchField.PROGRESS -> progress
    }
    BangumiBatchDirection.DOWNLOAD -> when (field) {
        BangumiBatchField.STATUS -> downloadStatus
        BangumiBatchField.RATING -> downloadRating
        BangumiBatchField.PROGRESS -> downloadProgress
    }
}

internal data class BangumiUploadState(
    val kind: BangumiUploadKind = BangumiUploadKind.ANIME,
    val reading: Boolean = false,
    val uploading: Boolean = false,
    val adding: Boolean = false,
    val paused: Boolean = false,
    val stopping: Boolean = false,
    val progress: String = "",
    val preview: BangumiUploadPreview? = null,
    val choices: Map<Long, BangumiUploadChoice> = emptyMap(),
    val error: String? = null,
    val report: String? = null,
    val association: BangumiUploadAssociation? = null,
) {
    val busy get() = reading || uploading || adding
    val selectedCount get() = choices.values.count { it.selected }
}

internal class BangumiUploadViewModel @JvmOverloads constructor(
    application: Application,
    service: BangumiUploadService? = null,
) : AndroidViewModel(application) {
    private val manager: BangumiUploadSessionManager = if (service == null && application is AniMeowApplication) {
        application.bangumiUploadSessionManager
    } else {
        BangumiUploadSessionManager(
            context = application,
            service = service ?: BangumiUploadService(application, (application as AniMeowApplication).database),
            scope = viewModelScope,
            enableNotifications = false,
        )
    }

    val state: StateFlow<BangumiUploadState> = manager.state

    fun refreshSession() = manager.refreshSession()
    fun chooseKind(kind: BangumiUploadKind) = manager.chooseKind(kind)
    fun read() = manager.read(allowAuto = true)
    fun compareOnly() = manager.read(allowAuto = false)
    fun checkUncertain() = manager.checkUncertain()
    fun cancelRead() = manager.cancelRead()
    fun select(id: Long, choice: BangumiUploadChoice) = manager.select(id, choice)
    fun selectRows(ids: Set<Long>, localOnly: Boolean) = manager.selectRows(ids, localOnly)
    fun selectDownloadRows(ids: Set<Long>) = manager.selectDownloadRows(ids)
    fun toggleBatchField(ids: Set<Long>, direction: BangumiBatchDirection, field: BangumiBatchField) =
        manager.toggleBatchField(ids, direction, field)
    fun clearRows(ids: Set<Long>) = manager.clearRows(ids)
    fun clearSelection() = manager.clearSelection()
    fun saveBookProgress(id: Long, rawVolumes: String, rawChapters: String) =
        manager.saveBookProgress(id, rawVolumes, rawChapters)
    fun proposeAssociation(id: Long, rawSubjectId: String) = manager.proposeAssociation(id, rawSubjectId)
    fun dismissAssociation() = manager.dismissAssociation()
    fun confirmAssociation() = manager.confirmAssociation()
    fun importRemote(subjectIds: Set<Long>, includeProgress: Boolean) = manager.importRemote(subjectIds, includeProgress)
    fun restoreLatest() = manager.restoreLatest()
    fun selectPlan(ids: Set<Long>, mode: String) = manager.selectPlan(ids, mode)
    fun upload(privateNew: Boolean) = manager.upload(privateNew)
    fun togglePause() = manager.togglePause()
    fun stopAfterCurrent() = manager.stopAfterCurrent()
    fun export(uri: Uri) = manager.export(uri)
}
