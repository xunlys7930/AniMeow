package com.animeow.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.userManualDataStore by preferencesDataStore(name = "user_manual_preferences")

/** 每日手册弹窗的显示模式。 */
enum class ManualDisplayMode {
    /** 每天首次打开时弹出。 */
    DAILY,

    /** 永不弹出。 */
    NEVER,

    /** 今日不再弹出，明天恢复（按日期判断）。 */
    SKIP_TODAY,
}

data class UserManualSettings(
    val displayMode: ManualDisplayMode = ManualDisplayMode.DAILY,
    /** 上次弹窗日期（ISO 格式 yyyy-MM-dd），用于判断今天是否已弹过。 */
    val lastShownDate: String = "",
)

internal fun UserManualSettings.modeOn(date: LocalDate): ManualDisplayMode =
    if (displayMode == ManualDisplayMode.SKIP_TODAY && lastShownDate != date.toString()) {
        ManualDisplayMode.DAILY
    } else displayMode

class UserManualPreferences internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    constructor(context: Context) : this(context.applicationContext.userManualDataStore)

    private fun Preferences.readSettings(date: LocalDate): UserManualSettings {
        val stored = UserManualSettings(
            displayMode = ManualDisplayMode.entries.firstOrNull { it.name == this[Keys.DISPLAY_MODE] }
                ?: ManualDisplayMode.DAILY,
            lastShownDate = this[Keys.LAST_SHOWN_DATE].orEmpty(),
        )
        return stored.copy(displayMode = stored.modeOn(date))
    }

    val settings: Flow<UserManualSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { it.readSettings(today()) }

    suspend fun snapshot(): UserManualSettings = settings.first()

    suspend fun setDisplayMode(mode: ManualDisplayMode) {
        dataStore.edit { values ->
            values[Keys.DISPLAY_MODE] = mode.name
            if (mode == ManualDisplayMode.SKIP_TODAY) values.recordDay(today().toString())
        }
    }

    private fun MutablePreferences.recordDay(day: String) {
        val last = this[Keys.LAST_SHOWN_DATE]
        if (day == last) return
        if (last != null) this[Keys.PREVIOUS_DATE] = last
        this[Keys.LAST_SHOWN_DATE] = day
    }

    // The date check, topic rotation and date write must be one transaction across Activity instances.
    internal suspend fun claimDailyTip(restoredTopic: String? = null, topics: () -> List<String>): String? {
        var chosen: String? = null
        dataStore.edit { values ->
            val date = today()
            val day = date.toString()
            val current = values.readSettings(date)
            // Remember the previous local day as well, so a timezone round trip cannot show it twice.
            if (current.displayMode != ManualDisplayMode.DAILY) return@edit
            if (current.lastShownDate == day) {
                // A visible dialog can survive rotation, but a fresh launch cannot reopen it.
                if (restoredTopic != null && restoredTopic == values[Keys.LAST_TOPIC] && restoredTopic in topics()) {
                    chosen = restoredTopic
                }
                return@edit
            }
            if (values[Keys.PREVIOUS_DATE] == day) return@edit
            val titles = topics().filter(String::isNotBlank).distinct()
            if (titles.isEmpty()) return@edit
            val last = values[Keys.LAST_TOPIC]?.let(titles::indexOf) ?: -1
            val index = if (last >= 0) (last + 1) % titles.size
                else Math.floorMod(date.toEpochDay(), titles.size.toLong()).toInt()
            val title = titles[index]
            values[Keys.LAST_TOPIC] = title
            values[Keys.DISPLAY_MODE] = ManualDisplayMode.DAILY.name
            values.recordDay(day)
            chosen = title
        }
        return chosen
    }

    private object Keys {
        val DISPLAY_MODE = stringPreferencesKey("display_mode")
        val LAST_SHOWN_DATE = stringPreferencesKey("last_shown_date")
        val PREVIOUS_DATE = stringPreferencesKey("previous_tip_date")
        val LAST_TOPIC = stringPreferencesKey("last_tip_topic")
    }
}
