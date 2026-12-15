package com.animeow.app.ui.tracker

import com.animeow.app.ui.calendar.LocalCalendarDay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

// The clock flow emits at registration and on date, time or zone changes. A foreground
// refresh covers transitions while the system had suspended the application.
internal fun homeDateUpdates(
    refresh: Flow<Unit>,
    changes: Flow<LocalCalendarDay>,
    read: () -> LocalCalendarDay = { LocalCalendarDay() },
): Flow<LocalCalendarDay> = merge(changes, refresh.map { read() }).distinctUntilChanged()
