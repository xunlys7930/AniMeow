package com.animeow.app.ui.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.animeow.app.data.local.AnimeEntity
import com.animeow.app.data.preferences.TrackerSettings
import com.animeow.app.ui.anime.HeaderCard
import com.animeow.app.ui.components.liveActionYear
import com.animeow.app.ui.theme.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36], qualifiers = "w360dp-h960dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmCardsTest {
    private val work = AnimeEntity(id = 1, title = "海岸线的最后一班列车", status = "在看",
        subjectType = "live_action", airDate = "2026-04-01", watchedEpisodes = 4, totalEpisodes = 12)

    @Test fun yearOnlyForDatedFilms() {
        assertEquals("2026", work.liveActionYear())
        assertNull(work.copy(subjectType = "anime").liveActionYear())
        for (date in listOf(null, "0000", "未知", "202")) assertNull(work.copy(airDate = date).liveActionYear())
    }

    @Test fun lightCards() = render(false, 1f)
    @Test fun largeDarkCards() = render(true, 1.4f)

    private fun render(dark: Boolean, scale: Float) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val settings = AppearanceSettings()
            val tracker = TrackerSettings()
            activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f, scale), LocalMotionLevel provides MotionLevel.REDUCED) {
                    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Row(Modifier.fillMaxWidth()) {
                                    Box(Modifier.weight(1f)) {
                                        com.animeow.app.ui.games.CollectionTypeTabs("live_action", {},
                                            setOf("anime", "book", "live_action", "game", "audio"))
                                    }
                                    Spacer(Modifier.width(48.dp))
                                }
                                StatusFilters(listOf("全部", "在看", "看完", "想看", "弃坑", "搁置"), "全部", {},
                                    mapOf("全部" to 82, "在看" to 6, "看完" to 13, "想看" to 63))
                                HeaderCard(work, DetailLayout.CLASSIC) {}
                                AnimeListCard(work, settings, tracker, false, {}, {}, {}, false, { _, _ -> })
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    listOf(work, work.copy(id = 2, title = "春日来信", totalEpisodes = 0)).forEach {
                                        Box(Modifier.weight(1f)) {
                                            PosterAnimeCard(it, settings, tracker, false, {}, {}, false, { _, _ -> })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            controller.visible()
            val main = shadowOf(Looper.getMainLooper())
            main.idle()
            val root = activity.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 720, 1920)
            main.idle()
            val bitmap = Bitmap.createBitmap(720, 1920, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val output = File("build/live-collection/film-$scale.png")
            requireNotNull(output.parentFile).mkdirs()
            output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
    }
}
