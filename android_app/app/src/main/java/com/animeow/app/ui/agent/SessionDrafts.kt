package com.animeow.app.ui.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Main-thread editor. Different sessions must never cancel each other's pending writes. */
internal class SessionDrafts(
    private val scope: CoroutineScope,
    private val save: suspend (Long?, String) -> Unit,
) {
    private val jobs = mutableMapOf<Long?, Job>()
    private val changes = mutableMapOf<Long?, String>()

    fun pending(id: Long?) = changes[id]

    fun edit(id: Long?, text: String) {
        jobs.remove(id)?.cancel()
        changes[id] = text
        jobs[id] = scope.launch {
            delay(220)
            persist(id, text)
        }
    }

    fun flush() {
        changes.toMap().forEach { (id, text) ->
            jobs.remove(id)?.cancel()
            jobs[id] = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) { persist(id, text) }
            }
        }
    }

    private suspend fun persist(id: Long?, text: String) {
        try {
            save(id, text)
        } catch (_: java.io.IOException) {
            return // Keep pending text for the next flush.
        }
        if (changes[id] == text) {
            changes.remove(id)
            jobs.remove(id)
        }
    }
}
