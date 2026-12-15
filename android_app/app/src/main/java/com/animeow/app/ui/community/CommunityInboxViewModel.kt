package com.animeow.app.ui.community

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.animeow.app.data.cloud.CloudSession
import com.animeow.app.data.cloud.CloudSessionExpiredException
import com.animeow.app.data.cloud.CloudSessionSignals
import com.animeow.app.data.community.CommunityInboxFilter
import com.animeow.app.data.community.CommunityInboxUnavailableException
import com.animeow.app.data.community.CommunityNotification
import com.animeow.app.data.community.CommunityService
import com.animeow.app.data.community.mergeCommunityInbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CommunityInboxUiState(
    val session: CloudSession? = null,
    val filter: CommunityInboxFilter = CommunityInboxFilter.ALL,
    val items: List<CommunityNotification> = emptyList(),
    val unreadCount: Int = 0,
    val latestId: Long? = null,
    val nextBeforeId: Long? = null,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val markingRead: Boolean = false,
    val available: Boolean = true,
    val error: String? = null,
    val message: String? = null,
)

/** Called from the UI dispatcher. Never move a pending write or a page cursor to a different login. */
internal class InboxSessionRequests(
    private val state: MutableStateFlow<CommunityInboxUiState>,
    private val versions: StateFlow<Long>,
    private val readSession: () -> CloudSession?,
) {
    var version = versions.value
        private set
    private var requests = Mutex()

    fun syncVersion(): Boolean {
        val latest = versions.value
        if (version == latest) return false
        version = latest
        // An old account's uncooperative request must not delay the next account.
        requests = Mutex()
        state.value = CommunityInboxUiState(filter = state.value.filter)
        return true
    }

    suspend fun <T> execute(
        owner: Long,
        expected: CloudSession? = null,
        markingRead: Boolean = false,
        request: suspend (CloudSession) -> T,
        publish: (Result<T>) -> Unit,
    ) {
        requests.withLock {
            if (owner != versions.value) return
            val session = withContext(Dispatchers.IO) { readSession() }
            if (owner != versions.value) return
            if (session == null || expected != null && expected != session) {
                state.value = CommunityInboxUiState(filter = state.value.filter)
                return
            }
            if (state.value.session != session) {
                state.value = CommunityInboxUiState(session = session, filter = state.value.filter, loading = state.value.loading)
            }
            if (markingRead) state.update { it.copy(markingRead = true) }
            val result: Result<T>? = try {
                withContext(Dispatchers.IO) {
                    if (owner != versions.value) return@withContext null
                    val response: Result<T> = try {
                        Result.success(request(session))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    if (owner != versions.value || readSession() != session ||
                        (response.exceptionOrNull() as? CloudSessionExpiredException)?.isFor(session) == true) null
                    else response
                }
            } finally {
                if (markingRead && owner == versions.value) state.update { it.copy(markingRead = false) }
            }
            if (owner != versions.value) return
            if (result == null) state.value = CommunityInboxUiState(filter = state.value.filter)
            else publish(result)
        }
    }
}

class CommunityInboxViewModel(application: Application, private val savedStateHandle: SavedStateHandle) : AndroidViewModel(application) {
    // Service construction opens preferences. First access is inside the IO session read.
    private val service by lazy { CommunityService(application) }
    private val mutableState = MutableStateFlow(CommunityInboxUiState(
        filter = CommunityInboxFilter.entries.firstOrNull { it.key == savedStateHandle.get<String>("inbox_filter") } ?: CommunityInboxFilter.ALL,
    ))
    val state = mutableState.asStateFlow()
    private val versions = CloudSessionSignals.sessionVersion
    private val requests = InboxSessionRequests(mutableState, versions) { service.loadSession() }
    private var pageJob: Job? = null
    private var summaryJob: Job? = null
    private var lastSummaryAt = 0L

    init {
        viewModelScope.launch { versions.collect { syncAccount() } }
    }

    private fun syncAccount(): Long {
        if (requests.syncVersion()) {
            pageJob?.cancel()
            summaryJob?.cancel()
            lastSummaryAt = 0
        }
        return requests.version
    }

    fun refreshSummary() {
        val owner = syncAccount()
        if (summaryJob?.isActive == true) return
        val cooldown = if (mutableState.value.available) 30_000 else 10 * 60_000
        if (System.currentTimeMillis() - lastSummaryAt < cooldown) return
        summaryJob = viewModelScope.launch {
            requests.execute(owner, request = { session ->
                if (service.isConfigured) service.inboxSummary(session) else null
            }) { result ->
                lastSummaryAt = System.currentTimeMillis()
                result.onSuccess { summary ->
                    if (summary != null) mutableState.update { it.copy(unreadCount = summary.unreadCount, latestId = summary.latestId, available = true) }
                }.onFailure { error ->
                    if (error is CommunityInboxUnavailableException) mutableState.update { it.copy(available = false, unreadCount = 0) }
                }
            }
        }
    }

    fun selectFilter(filter: CommunityInboxFilter) {
        if (filter == mutableState.value.filter) return
        savedStateHandle["inbox_filter"] = filter.key
        mutableState.update { it.copy(filter = filter, items = emptyList(), loaded = false, nextBeforeId = null) }
        refresh()
    }

    fun refresh() = loadPage(reset = true)
    fun loadMore() = loadPage(reset = false)
    private fun loadPage(reset: Boolean) {
        val owner = syncAccount()
        val previous = mutableState.value
        if (!reset && (previous.loading || previous.nextBeforeId == null || previous.session == null)) return
        pageJob?.cancel()
        mutableState.update { it.copy(loading = true, error = null) }
        pageJob = viewModelScope.launch {
            requests.execute(owner, expected = if (reset) null else previous.session, request = { session ->
                if (!service.isConfigured) throw CommunityInboxUnavailableException()
                val page = service.listNotifications(session, previous.filter, if (reset) null else previous.nextBeforeId)
                check(page.nextBeforeId == null || reset || page.nextBeforeId < checkNotNull(previous.nextBeforeId)) { "消息分页暂时不可用，请刷新后重试" }
                page
            }) { result ->
                result.onSuccess { page ->
                    mutableState.update { it.copy(
                        items = if (reset) page.items else mergeCommunityInbox(it.items, page.items),
                        nextBeforeId = page.nextBeforeId, unreadCount = page.summary.unreadCount, latestId = page.summary.latestId,
                        loaded = true, loading = false, available = true, error = null,
                    ) }
                }.onFailure { error ->
                    mutableState.update { it.copy(loading = false, error = error.message ?: "消息加载失败，请重试", available = error !is CommunityInboxUnavailableException) }
                }
            }
        }
    }

    fun markRead(notification: CommunityNotification) {
        if (!notification.isRead && mutableState.value.items.any { it === notification }) markRead(ids = listOf(notification.id))
    }
    fun markAllRead() {
        mutableState.value.latestId?.let { markRead(throughId = it) }
    }
    private fun markRead(ids: List<Long> = emptyList(), throughId: Long? = null) {
        val owner = syncAccount()
        val expected = mutableState.value.session ?: return
        viewModelScope.launch {
            requests.execute(owner, expected = expected, markingRead = true, request = { session ->
                service.markNotificationsRead(session, ids, throughId)
            }) { result ->
                result.onSuccess { summary ->
                    mutableState.update { it.copy(
                        items = it.items.map { item -> if (item.id in ids || (throughId != null && item.id <= throughId)) item.copy(isRead = true) else item },
                        unreadCount = summary.unreadCount, latestId = summary.latestId,
                    ) }
                }.onFailure {
                    mutableState.update { it.copy(message = "标记已读失败，请稍后重试") }
                }
            }
        }
    }
    fun clearMessage() { mutableState.update { it.copy(message = null) } }
}
