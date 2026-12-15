package com.animeow.app.data.branding

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherIconManagerTest {
    @Test
    fun debugApplicationIdStillTargetsNamespaceAlias() {
        assertEquals(
            "com.animeow.app.icon_02",
            launcherAliasClassName("com.animeow.app", "icon_02"),
        )
    }

    @Test
    fun aliasNormalizationAvoidsDuplicateSeparators() {
        assertEquals(
            "com.animeow.app.icon_default",
            launcherAliasClassName("com.animeow.app.", ".icon_default"),
        )
    }

    @Test
    fun removedPresetsFallBackToDefault() {
        listOf("mint", "icon_02", "icon_04", "icon_06", "icon_07", "icon_08", "icon_09",
            "icon_12", "icon_13", "icon_14", "icon_15", "icon_16", "icon_18").forEach { key ->
            assertEquals(key, LauncherIcon.DEFAULT, LauncherIcon.fromStorage(key))
        }
        assertEquals(LauncherIcon.DEFAULT, LauncherIcon.fromLegacyAlias("icon_mint"))
    }

    @Test
    fun whiteAndOriginalKeepTheirStorageKeysAndAliases() {
        assertEquals(LauncherIcon.ORIGINAL, LauncherIcon.fromLegacyAlias("icon_original"))
        assertEquals(LauncherIcon.ORIGINAL, LauncherIcon.fromStorage("original"))
        assertEquals(LauncherIcon.DEFAULT, LauncherIcon.fromLegacyAlias("icon_default"))
        assertEquals(LauncherIcon.DEFAULT, LauncherIcon.fromStorage("default"))
    }

    @Test
    fun coloredPresetsHaveStableStorageKeysAndDistinctAliases() {
        val presets = listOf(LauncherIcon.MINT_GREEN, LauncherIcon.MIST_BLUE, LauncherIcon.LAVENDER)
        assertEquals(presets, listOf("mint_green", "mist_blue", "lavender").map(LauncherIcon::fromStorage))
        assertEquals(presets, listOf("icon_mint_green", "icon_mist_blue", "icon_lavender").map(LauncherIcon::fromLegacyAlias))
        assertEquals(listOf(LauncherIcon.DEFAULT) + presets + LauncherIcon.ORIGINAL, LauncherIcon.entries.toList())
    }
}
