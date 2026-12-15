package com.animeow.app.ui.cloud

import com.animeow.app.data.backup.BackupDiffEntry
import com.animeow.app.data.backup.BackupDiffType
import com.animeow.app.data.cloud.*
import org.junit.Assert.*
import org.junit.Test

class CloudAccountIsolationTest {
    @Test fun logoutAndSwitchDiscardAccountUiButKeepDeviceChoices() {
        val backup = CloudBackupInfo(7, "previous", 42, "today", "today")
        val previous = CloudAccountUiState(
            configured = true, session = CloudSession(1, "first", "session-a"),
            backups = listOf(backup), conflictBackup = backup,
            feedbackError = "previous error", viewerIsAdmin = true, viewerIsDeveloper = true,
            bangumi = BangumiBinding(42, "previous", null, null, true, null),
            bangumiAuthorizeUrl = "previous login", hasPassword = false,
            passwordSetupRequested = true, bangumiMeteredPrompt = true, message = "previous message",
            preparedRestoreDiffs = listOf(BackupDiffEntry("key", "kind", "previous title", BackupDiffType.CHANGED, "a", "b")),
            syncSettings = CloudSyncSettings(
                autoSyncEnabled = true, intervalHours = 12, deviceId = "same-device",
                lastSyncAt = "today", lastSyncMessage = "previous", lastRemoteBackupId = 7,
                lastSyncedFingerprint = "old", pendingConflictBackupId = 7, backgroundAccountConfirmed = true,
            ),
        )
        for (next in listOf(null, CloudSession(2, "second", "session-b"))) {
            val expected = CloudAccountUiState(
                configured = true, session = next,
                syncSettings = CloudSyncSettings(autoSyncEnabled = true, intervalHours = 12, deviceId = "same-device"),
            )
            assertEquals(expected, previous.switchAccount(next))
        }
    }
}
