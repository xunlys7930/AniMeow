package com.animeow.app.ui.calendar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.Flow

internal data class LocalCalendarDay(
    val zone: ZoneId = ZoneId.systemDefault(),
    val today: LocalDate = LocalDate.now(zone),
)

internal fun localCalendarDays(context: Context): Flow<LocalCalendarDay> =
    callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(LocalCalendarDay())
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(LocalCalendarDay())
        awaitClose { context.unregisterReceiver(receiver) }
    }

// Re-read the clock on every start, including changes missed in the background.
@Composable
internal fun rememberLocalCalendarDay(): LocalCalendarDay {
    val context = LocalContext.current.applicationContext
    val changes = remember(context) { localCalendarDays(context) }
    val day by changes.collectAsStateWithLifecycle(remember { LocalCalendarDay() })
    return day
}
