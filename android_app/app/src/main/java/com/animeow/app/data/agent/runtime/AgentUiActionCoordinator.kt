package com.animeow.app.data.agent.runtime

import com.animeow.app.data.agent.db.AgentUiActionEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class AgentLibraryFilterRequest(
    val id: String,
    val clear: Boolean = false,
    val keyword: String? = null,
    val status: String? = null,
    val kind: String? = null,
    val tagId: Long? = null,
    val year: String? = null,
    val sort: String? = null,
    val ascending: Boolean? = null,
)

data class AgentNavigationCommand(
    val id: String,
    val target: String,
    val workKind: String? = null,
    val workId: Long? = null,
    val seriesId: Long? = null,
    val characterId: Long? = null,
    val tagId: Long? = null,
    val section: String? = null,
    val query: String? = null,
)

internal class AgentUiActionCoordinator {
    private val _pendingNavigation = MutableStateFlow<AgentNavigationCommand?>(null)
    val pendingNavigation: StateFlow<AgentNavigationCommand?> = _pendingNavigation.asStateFlow()

    private val _pendingFilter = MutableStateFlow<AgentLibraryFilterRequest?>(null)
    val pendingFilter: StateFlow<AgentLibraryFilterRequest?> = _pendingFilter.asStateFlow()

    fun dispatchFromAction(entity: AgentUiActionEntity) {
        val payload = runCatching { JSONObject(entity.payloadJson) }.getOrNull() ?: return
        when (entity.actionType) {
            "navigate" -> {
                val target = payload.optString("target").trim()
                if (target.isEmpty()) return
                _pendingNavigation.value = AgentNavigationCommand(
                    id = entity.id,
                    target = target,
                    workKind = payload.optString("workKind").takeIf { it.isNotBlank() },
                    workId = if (payload.has("workId") && !payload.isNull("workId")) payload.optLong("workId") else null,
                    seriesId = if (payload.has("seriesId") && !payload.isNull("seriesId")) payload.optLong("seriesId") else null,
                    characterId = if (payload.has("characterId") && !payload.isNull("characterId")) payload.optLong("characterId") else null,
                    tagId = if (payload.has("tagId") && !payload.isNull("tagId")) payload.optLong("tagId") else null,
                    section = payload.optString("section").takeIf { it.isNotBlank() },
                    query = payload.optString("query").takeIf { it.isNotBlank() },
                )
            }
            "apply_filter" -> {
                val filterReq = AgentLibraryFilterRequest(
                    id = entity.id,
                    clear = payload.optBoolean("clear", false),
                    keyword = payload.optString("keyword").takeIf { payload.has("keyword") && !payload.isNull("keyword") },
                    status = payload.optString("status").takeIf { payload.has("status") && !payload.isNull("status") },
                    kind = payload.optString("kind").takeIf { payload.has("kind") && !payload.isNull("kind") },
                    tagId = if (payload.has("tagId") && !payload.isNull("tagId")) payload.optLong("tagId") else null,
                    year = payload.optString("year").takeIf { payload.has("year") && !payload.isNull("year") },
                    sort = payload.optString("sort").takeIf { payload.has("sort") && !payload.isNull("sort") },
                    ascending = if (payload.has("ascending") && !payload.isNull("ascending")) payload.optBoolean("ascending") else null,
                )
                _pendingFilter.value = filterReq
                // Also ensure main screen switches to tracker tab so the filter is visible immediately.
                _pendingNavigation.value = AgentNavigationCommand(
                    id = "${entity.id}_nav",
                    target = "tracker",
                    workKind = filterReq.kind?.takeIf { it != "all" },
                )
            }
        }
    }

    fun consumeNavigation(id: String) {
        if (_pendingNavigation.value?.id == id) {
            _pendingNavigation.value = null
        }
    }

    fun consumeFilter(id: String) {
        if (_pendingFilter.value?.id == id) {
            _pendingFilter.value = null
        }
    }
}
