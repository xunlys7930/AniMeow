package com.animeow.app.data.widget

import android.app.Application
import android.content.res.Configuration
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.room.Room
import com.animeow.app.R
import com.animeow.app.data.LibraryRepository
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.local.AnimeEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "mdpi")
class TrackerWidgetTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val work = AnimeEntity(id = 7, title = "长标题".repeat(35), status = "在看", watchedEpisodes = 3)

    @Test fun minimumSizePreservesTwoRowsAndButtonsWithLargeFonts() {
        val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { fontScale = 2f })
        val parent = FrameLayout(context)
        val root = TrackerWidget.render(context, 3, listOf(work, work.copy(id = 6, totalEpisodes = 12))).apply(context, parent)
        fun measure() {
            root.measure(View.MeasureSpec.makeMeasureSpec(180, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 180, 160)
        }
        measure()
        fun view(id: Int) = root.findViewById<View>(id)
        assertEquals("已看 3 集", root.findViewById<TextView>(R.id.widget_progress_one).text.toString())
        assertEquals("3 / 12 集", root.findViewById<TextView>(R.id.widget_progress_two).text.toString())
        for ((row, open, add) in listOf(
            Triple(R.id.widget_row_one, R.id.widget_open_one, R.id.widget_add_one),
            Triple(R.id.widget_row_two, R.id.widget_open_two, R.id.widget_add_two),
        )) {
            assertTrue(view(row).height >= 48)
            assertTrue(view(open).width >= 48 && view(open).right <= view(add).left)
            assertTrue(view(add).height >= 48 && view(add).width >= 48 && view(add).bottom <= view(row).height)
        }
        assertTrue(view(R.id.widget_row_one).bottom <= view(R.id.widget_row_two).top)
        assertTrue(view(R.id.widget_row_two).bottom <= root.height - root.paddingBottom)
        TrackerWidget.render(context, 3, emptyList()).reapply(context, root)
        measure()
        assertEquals(View.GONE, view(R.id.widget_row_one).visibility)
        assertEquals(View.GONE, view(R.id.widget_row_two).visibility)
        assertTrue(view(R.id.widget_empty).height >= 48)
    }

    @Test fun twoInstancesAndDetailDoNotReplayStaleButtons() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, AniMeowDatabase::class.java).build()
        try {
            val repo = LibraryRepository(db)
            val dao = db.libraryDao()
            val items = listOf(work, work.copy(id = 6, subjectType = "live_action", totalEpisodes = 4),
                work.copy(id = 5), work.copy(id = 8, deletedAt = "now"), work.copy(id = 9, totalEpisodes = 3),
                work.copy(id = 10, status = "看完"), work.copy(id = 11, subjectType = "book"),
                work.copy(id = 12, watchedEpisodes = Int.MAX_VALUE), work.copy(id = 13, watchedEpisodes = -1))
            items.forEach { dao.insertAnime(it) }
            val initial = repo.getWidgetAnimes()
            assertEquals(items.filter { it.widgetEligible() }.sortedByDescending { it.id }.take(2), initial)
            fun click(widgetId: Int, rows: List<AnimeEntity>, button: Int): android.content.Intent {
                val root = TrackerWidget.render(app, widgetId, rows).apply(app, FrameLayout(app))
                assertTrue(root.findViewById<View>(button).performClick())
                return shadowOf(app).broadcastIntents.last { it.hasExtra("expected_token") }
            }
            suspend fun record(intent: android.content.Intent) = repo.incrementProgress(
                intent.getLongExtra("anime_id", -1), expectedProgress = intent.getIntExtra("expected_progress", -1),
                expectedWidgetToken = requireNotNull(intent.getStringExtra("expected_token")))
            val first = click(101, initial, R.id.widget_add_one)
            val second = click(102, initial, R.id.widget_add_one)
            assertNotEquals(first.data, second.data)
            assertEquals(4, record(first)?.current)
            assertNull(record(second))
            assertEquals(5, repo.incrementProgress(7)?.current)
            assertNull(record(first))
            assertEquals(4, record(click(102, initial, R.id.widget_add_two))?.current)
            val updated = repo.getWidgetAnimes()
            assertEquals(listOf(7L, 5L), updated.map { it.id })
            for (id in listOf(101, 102)) {
                assertEquals(5, click(id, updated, R.id.widget_add_one).getIntExtra("expected_progress", -1))
                assertEquals(5L, click(id, updated, R.id.widget_add_two).getLongExtra("anime_id", -1))
            }
            assertNull(record(click(101, initial, R.id.widget_add_two)))
            assertEquals(3, dao.getWatchRecords().size)
        } finally { db.close() }
    }
}
