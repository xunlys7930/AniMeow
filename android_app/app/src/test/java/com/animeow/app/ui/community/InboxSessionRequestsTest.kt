package com.animeow.app.ui.community

import com.animeow.app.data.cloud.CloudSession
import com.animeow.app.data.cloud.CloudSessionExpiredException
import com.animeow.app.data.community.CommunityInboxFilter
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class InboxSessionRequestsTest {
    private val first = CloudSession(1, "synthetic-one", "one")
    private val second = CloudSession(2, "synthetic-two", "two")
    private val versions = MutableStateFlow(0L)
    private val state = MutableStateFlow(CommunityInboxUiState(filter = CommunityInboxFilter.LIKES))
    private val session = AtomicReference<CloudSession?>(first)

    @Test fun constructionDoesNotReadAndBothSessionChecksRunOffTheCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        val reads = mutableListOf<Thread>()
        val requests = InboxSessionRequests(state, versions) {
            reads.add(Thread.currentThread())
            session.get()
        }
        assertTrue(reads.isEmpty())
        var published = false
        requests.execute(requests.version, request = { owner ->
            assertEquals(first, owner)
            assertNotSame(caller, Thread.currentThread())
            12
        }) {
            assertSame(caller, Thread.currentThread())
            assertEquals(12, it.getOrThrow())
            published = true
        }
        assertTrue(published)
        assertEquals(2, reads.size)
        assertTrue(reads.none { it === caller })
    }

    @Test fun changingLoginInvalidatesLateSummaryAndQueuedWritesWithoutBlockingTheNextLogin() = runBlocking {
        val requests = InboxSessionRequests(state, versions, session::get)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val owner = requests.version
        val old = launch {
            requests.execute(owner, request = {
                started.complete(Unit)
                release.await()
                91
            }) { fail("The previous account published a response") }
        }
        try {
            withTimeout(5_000) { started.await() }
            state.value = state.value.copy(unreadCount = 7, latestId = 9, nextBeforeId = 5, loaded = true)
            val queued = launch(start = CoroutineStart.UNDISPATCHED) {
                requests.execute(owner, expected = first, markingRead = true,
                    request = { fail("A queued mark-read crossed accounts") }) { fail() }
            }
            session.set(second)
            versions.value++
            assertTrue(requests.syncVersion())
            assertEquals(CommunityInboxUiState(filter = CommunityInboxFilter.LIKES), state.value)
            withTimeout(5_000) {
                requests.execute(requests.version, request = { assertEquals(second, it); 3 }) {
                    state.value = state.value.copy(unreadCount = it.getOrThrow())
                }
            }
            release.complete(Unit)
            old.join()
            queued.join()
            assertEquals(second, state.value.session)
            assertEquals(3, state.value.unreadCount)
            assertFalse(state.value.markingRead)
        } finally { release.complete(Unit) }
    }

    @Test fun cancelledReadActionReleasesBusyStateWithoutPublishingAnError() = runBlocking {
        val requests = InboxSessionRequests(state, versions, session::get)
        val started = CompletableDeferred<Unit>()
        val action = launch {
            requests.execute<Unit>(requests.version, expected = first, markingRead = true, request = {
                started.complete(Unit)
                awaitCancellation()
            }) { fail("Cancellation must not publish") }
        }
        withTimeout(5_000) { started.await() }
        assertTrue(state.value.markingRead)
        action.cancelAndJoin()
        assertFalse(state.value.markingRead)
        assertEquals(first, state.value.session)
        assertNull(state.value.message)
    }

    @Test fun logoutDuringFirstReadOrReloginWithTheSameAccountRejectsOldWork() = runBlocking {
        var reads = 0
        val requests = InboxSessionRequests(state, versions) {
            if (++reads == 1) versions.value++
            first
        }
        requests.execute(requests.version, request = { fail("Logout raced with reading credentials") }) { fail() }
        requests.syncVersion()
        assertNull(state.value.session)
        requests.execute(requests.version, request = {
            versions.value += 2
            error("Old login failed")
        }) { fail("A failure from the previous login must not affect the new login") }
        requests.syncVersion()
        assertNull(state.value.session)
        assertNull(state.value.error)
    }

    @Test fun revalidationRejectsUnexpectedOwnersAndExpiredSessionsButPublishesOrdinaryFailures() = runBlocking {
        val requests = InboxSessionRequests(state, versions, session::get)
        requests.execute(requests.version, expected = first, markingRead = true, request = {
            assertTrue(state.value.markingRead)
            session.set(second)
        }) { fail("The session changed during the write") }
        assertNull(state.value.session)
        assertFalse(state.value.markingRead)
        requests.execute(requests.version, expected = first, request = { fail("Incorrect token") }) { fail() }
        requests.execute(requests.version, request = { throw CloudSessionExpiredException(rejectedToken = second.token) }) { fail() }
        assertNull(state.value.session)
        var failure: Throwable? = null
        requests.execute(requests.version, expected = second, markingRead = true, request = { error("offline") }) {
            failure = it.exceptionOrNull()
        }
        assertEquals("offline", failure?.message)
        assertEquals(second, state.value.session)
        assertFalse(state.value.markingRead)
    }
}
