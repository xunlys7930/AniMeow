package com.animeow.app.ui.visual

import android.app.Application
import com.animeow.app.data.preferences.TrackerSettingsCodec
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.theme.AppearanceSettings
import com.animeow.app.ui.theme.ContentDensity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class VisualPersistenceAndRecoveryTest {

    @Test
    fun exitingFocusModeKeepsDraftInMemoryWithoutClearingRecoveryAndUndoRedoWorksAcrossParts() {
        val context = RuntimeEnvironment.getApplication()
        val recovery = DraftRecovery(context)
        recovery.clear()
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        val editor = VisualController(recovery)
        editor.begin(base)
        val history = requireNotNull(editor.history)

        // Edit title offset, then cover corner, then title size
        val step1 = base.moveByKey("title", 3, -2, "bento", false)
        history.change(step1)
        val step2 = step1.copy(tracker = step1.tracker.copy(coverCornerDp = 20f))
        history.change(step2)
        val step3 = step2.copy(tracker = step2.tracker.copy(cardTitleSizeSp = 18))
        history.change(step3)

        // Exit focus mode keeps draft & recovery intact
        editor.focusMode = true
        editor.exitFocusMode()
        assertEquals(step3, history.current)
        assertEquals(step3, recovery.read(base))

        // Full undo/redo order across multiple elements
        history.undo()
        assertEquals(20f, history.current.tracker.coverCornerDp, 0.01f)
        assertEquals(0, history.current.tracker.cardTitleSizeSp)
        history.undo()
        assertEquals(12f, history.current.tracker.coverCornerDp, 0.01f)
        assertEquals(3 to -2, Positions("bento", history.current.tracker.visualOffsets).get("title"))
        history.undo()
        assertEquals(base, history.current)
        assertNull(recovery.read(base))

        history.redo()
        history.redo()
        history.redo()
        assertEquals(step3, history.current)
    }

    @Test
    fun openingNewSessionDoesNotOverwriteExistingPendingDraftBeforeUserResolves() {
        val context = RuntimeEnvironment.getApplication()
        val recovery = DraftRecovery(context)
        recovery.clear()
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())

        // Session 1 writes a draft and "crashes" (no close())
        val session1 = VisualController(recovery)
        session1.begin(base)
        val savedDraft = base.moveByKey("title", 5, -4, "bento", false)
        session1.history!!.change(savedDraft)

        // Session 2 begins: pending must be non-null and checkpoint must be suppressed until resolved
        val session2 = VisualController(recovery)
        session2.begin(base)
        assertNotNull(session2.pending)
        // Even if a transient change happens before resolve, disk draft is not overwritten
        session2.history!!.change(base.moveByKey("cover", 1, 1, "bento", false))
        assertEquals(savedDraft, recovery.read(base))

        // Resolving restore applies the previous draft
        session2.resolveDraft(restore = true)
        assertEquals(5 to -4, Positions("bento", session2.history!!.current.tracker.visualOffsets).get("title"))
    }

    @Test
    fun trackerSubjectDefaultsToLocalAndOffsetSurvivesSaveWithoutChangingOtherCards() {
        val editor = VisualController(DraftRecovery(RuntimeEnvironment.getApplication()))
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        editor.begin(base)
        editor.subject = "anime"
        val scope = editor.activeOffsetScope
        val layout = base.appearance.homeLayout.storageKey
        val saved = base.moveByKey("title", 0, -1, scope, editor.all).onto(base)
        val raw = saved.tracker.normalized().visualOffsets
        editor.subject = "book"
        assertEquals(0 to 0, Positions(editor.activeOffsetScope, raw).get("title"))
        assertEquals(0 to 0, Positions(layout, raw).get("title"))
        assertEquals(0 to -1, Positions(scope, raw).get("title"))
        assertEquals("book", editor.styleScope)
    }

    @Test
    fun discardedDraftIsClearedAndSavedSettingsReloadOnlyTheSelectedCategory() {
        val context = RuntimeEnvironment.getApplication()
        val recovery = DraftRecovery(context)
        recovery.clear()
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        val editor = VisualController(recovery)
        editor.begin(base)
        editor.subject = "anime"
        val scope = editor.activeOffsetScope
        val changed = base.moveByKey("title", 0, -1, scope, false).titleTypography("anime", size = 22)
        val history = requireNotNull(editor.history)
        history.change(changed)
        editor.focusMode = true
        editor.exitFocusMode()
        assertEquals(changed, recovery.read(base))
        history.undo()
        assertEquals(base, history.current)
        history.redo()
        assertEquals(changed, history.current)
        editor.close()
        assertNull(DraftRecovery(context).read(base))

        editor.begin(base)
        assertEquals(base, editor.draft)
        val merged = changed.onto(base)
        val saved = TrackerSettingsCodec.fromJson(TrackerSettingsCodec.toJson(merged.tracker))
        assertEquals(0 to -1, Positions(scope, saved.visualOffsets).get("title"))
        editor.subject = "book"
        assertEquals(0 to 0, Positions(editor.activeOffsetScope, saved.visualOffsets).get("title"))
        assertEquals(22, VisualDraft(base.appearance, saved).styleByKey("title", "anime").titleSizeSp)
        assertNull(VisualDraft(base.appearance, saved).styleByKey("title", "book").titleSizeSp)
    }

    @Test
    fun allTwelveVisualPagesPersistDensityInAppearanceBundle() {
        val base = VisualDraft(AppearanceSettings(), TrackerSettings())
        val densities = EDITABLE_DENSITY_PAGES.associateWith { ContentDensity.COMPACT }
        val edited = base.copy(appearance = base.appearance.copy(pageDensities = densities))
        val json = com.animeow.app.data.preferences.AppearanceSettingsCodec.toJson(edited.appearance)
        val restored = com.animeow.app.data.preferences.AppearanceSettingsCodec.fromJson(json)
        for (key in EDITABLE_DENSITY_PAGES) {
            assertEquals("Density lost for $key", ContentDensity.COMPACT, restored.pageDensities[key])
        }
    }
}
