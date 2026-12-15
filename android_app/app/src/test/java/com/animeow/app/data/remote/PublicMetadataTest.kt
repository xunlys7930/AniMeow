package com.animeow.app.data.remote

import com.animeow.app.data.preferences.DiscoveryNetworkSettings
import com.animeow.app.data.preferences.DiscoveryPreferences
import com.animeow.app.data.preferences.PublicDataRoute
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [36])
class PublicMetadataTest {
    @Test fun tokusatsuCatalogAndCollectionMetadataSurviveSparseTags() {
        val ids = com.animeow.app.ui.tracker.loadTokusatsuIds(RuntimeEnvironment.getApplication().resources)
        assertTrue(ids.containsAll(listOf("6016", "11304")))
        val rows = BangumiService().parseCollectionPage("""[
            {"subject_type":6,"subject":{"id":1,"name":"甲","meta_tags":["特撮"],"platform":"日剧"}},
            {"subject_type":6,"subject":{"id":2,"name":"乙","tags":["特攝",{"name":"特摄"}]}},
            {"subject_type":2,"subject":{"id":3,"name":"丙","meta_tags":["特摄"]}}
        ]""").items
        assertEquals(listOf(listOf("特摄"), listOf("特摄"), emptyList()), rows.map { it.tags })
    }

    @Test fun liveActionSearchSkipsOtherTypesAndPreservesClassification() {
        val result = BangumiService().parseSearchResponse("""{"data":[
            {"id":1,"type":2,"name":"同名动画"},
            {"id":2,"type":6,"name":"真人剧","platform":"日剧","meta_tags":["特摄","电视剧"],"tags":[{"name":"特摄"}]}
        ]}""", "live_action").single()
        assertEquals("2", result.id)
        assertEquals("日剧", result.format)
        assertEquals(listOf("特摄", "电视剧"), result.tags)
    }

    @Test fun seriesLookupPreservesLiveActionAndRechecksTypeBeforeAdding() {
        val api = BangumiService()
        val film = """{"id":61,"type":6,"name":"特摄剧"}"""
        val byId = requireNotNull(api.parseSeriesSubject(film, null)).toSeriesSourceWork()
        val byName = api.parseSearchResponse("""{"data":[$film]}""", "live_action").single().toSeriesSourceWork()
        assertEquals(byId, byName)
        assertEquals("live_action", byId.subjectType)
        assertNull(api.parseSeriesSubject(film, "anime"))
        assertNull(api.parseSeriesSubject(film.replace(":6,", ":4,"), null))
        for ((number, key) in listOf(1 to "book", 2 to "anime", 6 to "live_action")) {
            val row = film.replace(":6,", ":$number,")
            assertEquals(key, api.parseSeriesSubject(row, key)?.subjectType)
        }
    }

    @Test fun configurationProfilesPreserveDirectChoiceAndDefaultOldProfilesToServer() {
        val codec = com.animeow.app.data.preferences.ConfigurationBundleCodec
        val bundle = com.animeow.app.data.preferences.ConfigurationBundle(
            appearance = com.animeow.app.ui.theme.AppearanceSettings(),
            discovery = DiscoveryNetworkSettings(publicDataRoute = PublicDataRoute.DIRECT),
        )
        val encoded = codec.toJson(bundle)
        assertEquals(PublicDataRoute.DIRECT, codec.fromJson(encoded).discovery!!.publicDataRoute)
        encoded.getJSONObject("discovery").remove("publicDataRoute")
        assertEquals(PublicDataRoute.SERVER, codec.fromJson(encoded).discovery!!.publicDataRoute)
    }

    @Test fun oldSettingsDefaultToServerAndDirectRequiresExplicitChoice() = runBlocking {
        assertEquals(PublicDataRoute.SERVER, DiscoveryNetworkSettings().publicDataRoute)
        assertEquals(PublicDataRoute.SERVER, PublicDataRoute.fromStorage(null))
        assertEquals(PublicDataRoute.SERVER, PublicDataRoute.fromStorage("future-value"))
        val preferences = DiscoveryPreferences(RuntimeEnvironment.getApplication())
        val original = preferences.snapshot()
        try {
            preferences.save(original.copy(publicDataRoute = PublicDataRoute.DIRECT))
            assertEquals(PublicDataRoute.DIRECT, preferences.snapshot().publicDataRoute)
            preferences.save(original.copy(publicDataRoute = PublicDataRoute.SERVER))
            assertEquals(PublicDataRoute.SERVER, preferences.snapshot().publicDataRoute)
        } finally { preferences.save(original) }
    }

    @Test fun wrappedCalendarRetainsWeekdayAndStaleTimestamp() {
        val response = """{"_animeow_data":[{"weekday":{"id":1},"items":[{"id":42,"name":"周一","air_date":"2026-10-05"}]}],"_animeow_cache":{"stale":true,"updatedAt":"2026-10-15T16:00:00Z"}}"""
        val items = BangumiService().parseCalendarResponse(response)
        assertEquals(1, items.single().broadcastDay)
        assertTrue(items.single().cacheStale)
        assertEquals("2026-10-15T16:00:00Z", items.single().cacheUpdatedAt)
        assertTrue(publicCacheNotice(items)!!.contains("更新于"))
    }

    @Test fun freshAndLegacyRepliesDoNotShowAnOutageWarning() {
        val legacy = BangumiService().parseSearchResponse("""{"data":[{"id":42,"name":"作品"}]}""")
        assertNull(publicCacheNotice(legacy))
        val fresh = legacy.withPublicCache("""{"_animeow_cache":{"stale":false,"updatedAt":"2026-10-15T16:00:00Z"}}""")
        assertFalse(fresh.single().cacheStale)
        assertNull(publicCacheNotice(fresh))
        assertEquals(1, publicArray("[{}]").length())
    }
}
