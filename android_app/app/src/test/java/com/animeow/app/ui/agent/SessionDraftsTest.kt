package com.animeow.app.ui.agent

import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.assertEquals

class SessionDraftsTest {
    @Test fun switchingThenClearingDoesNotDropPreviousInput() = runBlocking<Unit> {
        val saved = mutableMapOf<Long?, String>()
        val drafts = SessionDrafts(this) { id, text -> saved[id] = text }
        drafts.edit(1, "助手草稿")
        drafts.edit(2, "角色对话")
        drafts.edit(2, "")
        assertEquals("助手草稿", drafts.pending(1))
        drafts.flush()
        assertEquals("助手草稿", saved[1])
        assertEquals("", saved[2])
    }
}
