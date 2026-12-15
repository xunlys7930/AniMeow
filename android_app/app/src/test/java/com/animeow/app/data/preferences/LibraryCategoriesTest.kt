package com.animeow.app.data.preferences

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class LibraryCategoriesTest {
    @Test fun upgradeAddsLiveActionOnceAndKeepsExistingChoices() {
        val context = RuntimeEnvironment.getApplication()
        val preferences = context.getSharedPreferences("library_categories", 0)
        preferences.edit().clear().putStringSet("visible", setOf("book", "audio")).commit()

        LibraryCategories.init(context)
        assertEquals(setOf("book", "audio", "live_action"), LibraryCategories.visible.value)

        LibraryCategories.setVisible(setOf("book", "audio"))
        LibraryCategories.init(context)
        assertEquals(setOf("book", "audio"), LibraryCategories.visible.value)
    }

    @Test fun audioIsHiddenByDefaultAndSelectionPersists() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("library_categories", 0).edit().clear().commit()
        LibraryCategories.init(context)
        assertEquals(setOf("anime", "book", "live_action", "game"), LibraryCategories.visible.value)

        LibraryCategories.setVisible(setOf("anime", "audio", "unknown"))
        assertEquals(setOf("anime", "audio"), LibraryCategories.visible.value)

        LibraryCategories.init(context)
        assertEquals(setOf("anime", "audio"), LibraryCategories.visible.value)
    }
}
