package com.animeow.app.ui.importer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.animeow.app.AniMeowApplication
import com.animeow.app.data.BangumiImportConflictStrategy
import com.animeow.app.data.BangumiImportSummary
import com.animeow.app.data.bangumi.BangumiImportSessionManager
import com.animeow.app.data.bangumi.BangumiRelayService
import com.animeow.app.data.bangumi.BangumiRelayUnavailableException
import com.animeow.app.data.bangumi.BangumiSyncFailureKind
import com.animeow.app.data.bangumi.classifyBangumiSyncFailure
import com.animeow.app.data.cloud.BangumiAccountService
import com.animeow.app.data.importer.BangumiCollectionImporter
import com.animeow.app.data.importer.BangumiCollectionPreview
import com.animeow.app.data.bangumi.BangumiMergeRow
import kotlinx.coroutines.flow.StateFlow

sealed interface BangumiImportUiState {
    data object Idle : BangumiImportUiState
    data class Loading(val username: String, val ownCollection: Boolean = false) : BangumiImportUiState
    data class Ready(
        val preview: BangumiCollectionPreview,
        val strategy: BangumiImportConflictStrategy = BangumiImportConflictStrategy.MERGE,
        val selectedSubjectIds: Set<Long> = preview.candidates.mapTo(linkedSetOf()) { it.item.subjectId },
        val importTags: Boolean = true,
        val importPersonalRating: Boolean = preview.viaToken,
        val message: String? = null,
        /** 非阻塞黄标（如 token 失败降级公开路径），导入照常可继续。 */
        val warning: String? = null,
        val comparison: List<BangumiMergeRow>? = null,
        val showingComparison: Boolean = false,
    ) : BangumiImportUiState
    data class Importing(val request: Ready) : BangumiImportUiState {
        val preview: BangumiCollectionPreview get() = request.preview
    }
    data class Success(val summary: BangumiImportSummary) : BangumiImportUiState
    data class Error(val message: String) : BangumiImportUiState
}

class BangumiImportViewModel(application: Application) : AndroidViewModel(application) {
    private val manager: BangumiImportSessionManager = if (application is AniMeowApplication) {
        application.bangumiImportSessionManager
    } else {
        BangumiImportSessionManager(
            context = application,
            importer = BangumiCollectionImporter((application as AniMeowApplication).database, application),
            accountService = BangumiAccountService(context = application),
            relayService = BangumiRelayService(application),
            scope = viewModelScope,
            enableNotifications = false,
        )
    }

    val state: StateFlow<BangumiImportUiState> = manager.state
    val boundAccount: StateFlow<String?> = manager.boundAccount

    fun inspect(username: String) = manager.inspect(username)
    fun inspectMine() = manager.inspectMine()
    fun selectStrategy(strategy: BangumiImportConflictStrategy) = manager.selectStrategy(strategy)
    fun toggleComparison() = manager.toggleComparison()
    fun toggleSubject(subjectId: Long) = manager.toggleSubject(subjectId)
    fun toggleAll() = manager.toggleAll()
    fun setImportTags(enabled: Boolean) = manager.setImportTags(enabled)
    fun setImportPersonalRating(enabled: Boolean) = manager.setImportPersonalRating(enabled)
    fun confirmImport() = manager.confirmImport()
    fun reset() = manager.reset()
}

/** 私密收藏读不到、已改用公开收藏时的黄标：按最能说明问题的原因给下一步。 */
internal fun privateImportFallbackWarning(directError: Throwable?, relayError: Throwable?): String {
    val errors = listOfNotNull(relayError, directError)
    val kinds = errors.map { classifyBangumiSyncFailure(it).kind }
    return when {
        BangumiSyncFailureKind.AUTH_BLOCKED in kinds ->
            "Bangumi 授权不可用，已按公开收藏导入（不含私密收藏）；可在「账号与同步」重新连接后重试"
        BangumiSyncFailureKind.SESSION_BLOCKED in kinds ->
            "AniMeow 登录状态不可用，已按公开收藏导入（不含私密收藏）；重新登录后可读取私密收藏"
        errors.any { it is BangumiRelayUnavailableException } ->
            "直连 Bangumi 失败，服务器暂未开通 Bangumi 中转，已按公开收藏导入（不含私密收藏）"
        else -> "暂时读不到私密收藏，已按公开收藏导入（不含私密收藏）；可稍后重试"
    }
}
