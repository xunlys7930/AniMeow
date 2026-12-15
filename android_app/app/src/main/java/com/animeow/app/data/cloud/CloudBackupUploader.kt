package com.animeow.app.data.cloud

import com.animeow.app.util.withDataTransferLock
import java.time.Instant

/** Shared by the account page and appearance configuration; uses the same complete backup API. */
internal suspend fun uploadDeviceBackup(
    session: CloudSession,
    service: CloudAccountService,
    syncPreferences: CloudSyncPreferences,
): CloudBackupInfo = withDataTransferLock {
    check(service.loadSession() == session) { "当前账号已变化，请重新确认备份账号" }
    val history = syncPreferences.forAccount(session.userId)
    val sync = history.snapshot()
    val prepared = service.prepareUpload()
    if (service.loadSession() != session) {
        service.discard(prepared)
        throw CloudAccountChangedException()
    }
    val fingerprint = prepared.summary.dataFingerprint
    val uploaded = service.uploadPrepared(session, prepared, sync.deviceId)
    if (service.loadSession() != session) throw CloudAccountChangedException()
    history.markSynced(
        fingerprint = fingerprint,
        remoteBackupId = uploaded.id,
        message = "已手动上传本机完整备份",
        syncedAt = Instant.now().toString(),
    )
    uploaded
}
