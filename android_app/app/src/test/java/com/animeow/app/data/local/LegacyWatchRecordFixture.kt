package com.animeow.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

internal fun SupportSQLiteDatabase.dropWatchDateEditColumnsForLegacyFixture() {
    execSQL("ALTER TABLE watch_records DROP COLUMN recordSyncId")
    execSQL("ALTER TABLE watch_records DROP COLUMN originalRecordDate")
    execSQL("ALTER TABLE watch_records DROP COLUMN recordDateEditedAt")
}
