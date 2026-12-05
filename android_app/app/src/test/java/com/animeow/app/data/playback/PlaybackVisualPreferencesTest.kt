package com.animeow.app.data.playback

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [36])
class PlaybackVisualPreferencesTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun oldAndUnknownStylesFallBackWithoutChangingLayout() {
        val raw = context.getSharedPreferences("playback_preferences_v1", Context.MODE_PRIVATE)
        raw.edit().putString("layout", WatchingLayout.COMPACT.name).apply()
        val preferences = PlaybackPreferences(context)
        assertEquals(PlaybackVisualStyle.AURORA, preferences.read().visualStyle)
        raw.edit().putString("visualStyle", "FUTURE").apply()
        assertEquals(PlaybackVisualStyle.AURORA, preferences.read().visualStyle)
        assertEquals(WatchingLayout.COMPACT, preferences.read().layout)
    }

    @Test
    fun everyStyleSurvivesReadingFromANewPreferencesInstance() {
        PlaybackVisualStyle.entries.forEach { style ->
            val settings = PlaybackSettings(layout = WatchingLayout.CONTINUE, visualStyle = style)
            PlaybackPreferences(context).save(settings)
            assertEquals(settings, PlaybackPreferences(context).read())
        }
    }
}
