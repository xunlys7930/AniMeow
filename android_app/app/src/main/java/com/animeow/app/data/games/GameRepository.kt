package com.animeow.app.data.games

import android.content.Context
import androidx.room.withTransaction
import com.animeow.app.data.local.AniMeowDatabase
import com.animeow.app.data.bangumi.BangumiRelayService
import com.animeow.app.data.bangumi.BangumiSyncScheduler
import com.animeow.app.data.cloud.BangumiAccountService
import com.animeow.app.data.cloud.CloudSyncPreferences
import com.animeow.app.data.cloud.CloudSessionSignals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import com.animeow.app.data.cloud.SecureCloudSessionStore
import com.animeow.app.data.cloud.SecureBangumiTokenStore
import com.animeow.app.util.withDataTransferLock
import java.time.Instant
import kotlinx.coroutines.CancellationException
import com.animeow.app.data.bangumi.BangumiSyncGate
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class GameRepository(private val context: Context, private val database: AniMeowDatabase) {
    private val dao = database.gameDao()
    val games = dao.observe()
    val pendingCount = dao.gamePendingCounts(CloudSessionSignals.sessionVersion) { localBinding() }

    private fun localBinding(): GamePendingOwner? {
        val session = SecureCloudSessionStore(context).load() ?: return null
        val binding = SecureBangumiTokenStore(context).load()?.takeIf { it.userId == session.userId } ?: return null
        return GamePendingOwner(session.userId, binding.bangumiId)
    }

    suspend fun updateTags(ids: Set<Long>?, selected: String, remove: Boolean, rename: String? = null) = withDataTransferLock {
        require(gameTagNames(selected).isNotEmpty()) { "请先选择标签" }
        require(rename == null || rename.isNotBlank() && gameTagNames(rename).size == 1) { "请输入有效标签名称" }
        database.withTransaction {
            val now = Instant.now().toString()
            dao.all().filter { it.deletedAt == null && (ids == null || it.id in ids) }.forEach { row ->
                val next = if (rename != null) gameTagNames(row.tags).map { if (it == selected) rename else it }.distinct().joinToString("，")
                    else updatedGameTags(row.tags, selected, remove)
                require(next.length <= 1024) { "游戏标签请控制在 1024 字以内" }
                if (next != row.tags) {
                    dao.update(row.copy(tags = next, updatedAt = now))
                    dao.rebasePending(row.id, row.syncId, row.updatedAt, now)
                }
            }
        }
    }

    suspend fun enrich(id: Long, metadata: GameEntity): GameEntity? = withDataTransferLock {
        val old = dao.get(id)?.takeIf { it.deletedAt == null && it.catalogKey == metadata.catalogKey } ?: return@withDataTransferLock null
        old.copy(originalTitle = old.originalTitle.ifBlank { metadata.originalTitle }, coverUrl = old.coverUrl.ifBlank { metadata.coverUrl },
            synopsis = old.synopsis.ifBlank { metadata.synopsis }, platforms = old.platforms.ifBlank { metadata.platforms },
            developer = old.developer.ifBlank { metadata.developer }, publisher = old.publisher.ifBlank { metadata.publisher },
            genre = old.genre.ifBlank { metadata.genre }, releaseDate = old.releaseDate.ifBlank { metadata.releaseDate },
            score = old.score.takeIf { it > 0 } ?: metadata.score).also { dao.update(it) }
    }

    private suspend fun currentGame(snapshot: GameEntity): GameEntity {
        val current = dao.get(snapshot.id)
        check(current != null && current.deletedAt == null && current.syncId == snapshot.syncId) {
            "这款游戏已移除或被替换，请重新打开游戏库"
        }
        return current
    }

    // Increment the live row, not the copy captured when the dialog opened.
    internal suspend fun recordPlay(snapshot: GameEntity, minutes: Long): Unit = withDataTransferLock {
        require(minutes in 1..1440) { "本次游玩时长应为 1–1440 分钟" }
        val reportStatus = database.withTransaction {
            val previous = currentGame(snapshot)
            require(previous.playMinutes in 0..(60_000_000L - minutes)) { "累计游玩时长不能超过 100 万小时" }
            val next = previous.copy(
                playMinutes = previous.playMinutes + minutes,
                status = if (previous.status.trim() in setOf("想玩", "未玩")) "在玩" else previous.status,
                startedOn = previous.startedOn.ifBlank { java.time.LocalDate.now().toString() },
                updatedAt = nextGameVersion(previous.updatedAt),
            )
            dao.update(next)
            queue(next, previous)
            next.bangumiId != null && previous.status != next.status
        }
        if (reportStatus) scheduleAfterCommit()
    }

    suspend fun save(game: GameEntity): Long = withDataTransferLock {
        require(game.title.isNotBlank() && game.title.length <= 200) { "请填写 1–200 字的游戏名称" }
        val tags = game.tags.split(',', '，').map(String::trim).filter(String::isNotBlank).distinct().joinToString("，")
        require(tags.length <= 1024) { "游戏标签请控制在 1024 字以内" }
        require(game.vndbId == null || (game.bangumiId == null && game.vndbId.matches(Regex("v[1-9]\\d{0,8}")))) { "游戏来源编号无效" }
        require(game.status in gameStatuses && game.playMinutes in 0..60_000_000L && game.rating in 0..10) { "记录数值无效" }
        val id = database.withTransaction {
            val previous = if (game.id == 0L) null else currentGame(game)
            check(previous == null || previous.updatedAt == game.updatedAt && previous.catalogKey == game.catalogKey) {
                "游戏记录已变化，请重新打开后再修改"
            }
            val saved = game.copy(title = game.title.trim(), tags = tags, updatedAt = nextGameVersion(previous?.updatedAt))
            val existing = game.bangumiId?.let { dao.byBangumiId(it) } ?: game.vndbId?.let { dao.byVndbId(it) }
                ?: if (game.id == 0L && (game.bangumiId != null || game.vndbId != null))
                    dao.all().filter { sameCatalogGame(it, game) }.singleOrNull() else null
            if (game.id == 0L && existing != null && existing.deletedAt == null) return@withTransaction existing.id
            val row = if (game.id == 0L && existing != null) saved.copy(id = existing.id, syncId = existing.syncId, deletedAt = null) else saved
            val id = if (row.id == 0L) dao.insert(row) else { dao.update(row); row.id }
            queue(row.copy(id = id), previous)
            id
        }
        if (game.bangumiId != null) scheduleAfterCommit()
        id
    }

    suspend fun delete(game: GameEntity) = withDataTransferLock {
        database.withTransaction {
            val current = currentGame(game)
            check(current.updatedAt == game.updatedAt) { "游戏记录已变化，请重新打开后再移除" }
            val now = nextGameVersion(current.updatedAt)
            val deleted = current.copy(deletedAt = now, updatedAt = now)
            dao.update(deleted)
            queue(deleted, current)
        }
    }

    suspend fun updateSelection(ids: Set<Long>, status: String? = null, delete: Boolean = false): Int = withDataTransferLock {
        require(ids.isNotEmpty() && ids.all { it > 0 }) { "请先选择游戏" }
        require((delete && status == null) || (!delete && status in gameStatuses)) { "请选择有效的批量操作" }
        val count = database.withTransaction {
            ids.mapNotNull { dao.get(it)?.takeIf { row -> row.deletedAt == null } }.count { previous ->
                if (!delete && previous.status == status) false else {
                    val now = nextGameVersion(previous.updatedAt)
                    val next = if (delete) previous.copy(deletedAt = now, updatedAt = now)
                        else previous.copy(status = status!!, updatedAt = now)
                    dao.update(next)
                    queue(next, previous)
                    true
                }
            }
        }
        if (!delete && count > 0) scheduleAfterCommit()
        count
    }

    private suspend fun scheduleAfterCommit() {
        try {
            BangumiSyncScheduler.schedule(context)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The local change is durable. Reporting a save failure could invite a second increment.
            android.util.Log.w("GameRepository", "游玩记录已保存，待上报任务将在下次启动时重试", error)
        }
    }

    private suspend fun queue(game: GameEntity, previous: GameEntity?) {
        val subject = game.bangumiId ?: return
        // Keep an offline intent only while its identity and field values still match. This also
        // runs when automatic upload is off or no credential is currently available.
        val retained = dao.pendingForGame(game.id).mapNotNull { pending ->
            val next = if (previous != null && pending.matches(previous)) pending.forCurrentGame(game) else null
            replacePending(pending, next)
            next
        }
        if (game.deletedAt != null || previous != null && previous.status == game.status && previous.rating == game.rating) return
        val settings = CloudSyncPreferences(context).snapshot()
        if (!settings.bangumiProgressSync && !settings.bangumiRatingSync) return
        val session = SecureCloudSessionStore(context).load() ?: return
        val binding = SecureBangumiTokenStore(context).load()?.takeIf { it.userId == session.userId } ?: return
        val pending = retained.firstOrNull { it.ownerUserId == session.userId && it.bangumiUserId == binding.bangumiId }
        val (type, rate) = gameSyncChanges(previous, game, pending, settings.bangumiProgressSync, settings.bangumiRatingSync)
        if (type == null && rate == null) return
        dao.enqueue(GamePendingSync(game.id, game.syncId, subject, session.userId, binding.bangumiId,
            type, rate, game.updatedAt))
    }

    // This preview only reads device-local data. Never enqueue the entire library for a retry.
    internal suspend fun previewPending(version: Long): List<GamePendingSync>? =
        dao.gamePendingPreview(version, CloudSessionSignals.sessionVersion) { localBinding() }

    internal suspend fun retryPending(rows: List<GamePendingSync>): Int = withContext(Dispatchers.IO) {
        val first = rows.firstOrNull() ?: return@withContext 0
        drain(true, first.ownerUserId, first.bangumiUserId, rows.toSet())
    }

    /** Explicit upload is also available when automatic reporting is disabled. */
    suspend fun uploadCollections(): Int {
        val session = SecureCloudSessionStore(context).load() ?: error("请先登录云账号")
        val profile = BangumiAccountService(context).fetchProfile().bangumi ?: error("请先在同步设置中连接 Bangumi")
        check(SecureCloudSessionStore(context).load()?.userId == session.userId) { "账号已变化，请重新同步" }
        withDataTransferLock {
            dao.all().filter { it.bangumiId != null }.forEach { game ->
                dao.enqueue(GamePendingSync(game.id, game.syncId, game.bangumiId!!, session.userId, profile.id, gameCollectionType(game.status), game.rating, game.updatedAt))
            }
        }
        return drain(force = true, expectedOwner = session.userId, expectedBinding = profile.id)
    }

    suspend fun drain(force: Boolean = false, expectedOwner: Long? = null, expectedBinding: Long? = null, reviewed: Set<GamePendingSync>? = null): Int = BangumiSyncGate.mutex.withLock {
        val session = SecureCloudSessionStore(context).load() ?: return@withLock 0
        check(expectedOwner == null || expectedOwner == session.userId) { "账号已变化，请重新同步" }
        if (dao.pendingCount() == 0) return@withLock 0
        val settings = CloudSyncPreferences(context).snapshot()
        if (!force && !settings.bangumiProgressSync && !settings.bangumiRatingSync) return@withLock 0
        val binding = BangumiAccountService(context).fetchProfile().bangumi ?: return@withLock 0
        check(expectedBinding == null || expectedBinding == binding.id) { "Bangumi 账号已变化，请重新同步" }
        val relay = BangumiRelayService(context, expectedUserId = session.userId, expectedBangumiId = binding.id)
        var count = 0
        for (pending in dao.pending(session.userId, binding.id)) {
            if (reviewed != null && pending !in reviewed) continue
            val sent = sendPending(pending, force || settings.bangumiProgressSync, force || settings.bangumiRatingSync) { type, rate ->
                check(SecureCloudSessionStore(context).load()?.userId == session.userId) { "账号已变化，请重新同步" }
                relay.writeCollection(pending.subjectId, type, rate)
            }
            if (sent) count++
        }
        count
    }

    /** Never hold the database while waiting for the network. A late reply cannot clear a newer intent. */
    internal suspend fun sendPending(
        pending: GamePendingSync, statusEnabled: Boolean, ratingEnabled: Boolean,
        send: suspend (Int?, Int?) -> Unit,
    ): Boolean {
        val valid = database.withTransaction {
            if (pending !in dao.pendingForGame(pending.gameId)) return@withTransaction null
            val game = dao.get(pending.gameId)?.takeIf(pending::matches)
            val fields = game?.let { pending.forCurrentGame(it) }
            if (fields == null) replacePending(pending, null)
            fields
        } ?: return false
        val type = valid.collectionType.takeIf { statusEnabled }
        val rate = valid.rate.takeIf { ratingEnabled }
        val sent = type != null || rate != null
        if (sent) send(type, rate)
        val remaining = valid.copy(
            collectionType = valid.collectionType.takeUnless { statusEnabled },
            rate = valid.rate.takeUnless { ratingEnabled },
        ).takeIf { it.collectionType != null || it.rate != null }
        if (remaining != pending) database.withTransaction {
            if (pending in dao.pendingForGame(pending.gameId)) replacePending(pending, remaining)
        }
        return sent
    }

    private suspend fun replacePending(previous: GamePendingSync, next: GamePendingSync?) {
        if (next == null) dao.acknowledge(previous.gameId, previous.ownerUserId, previous.bangumiUserId, previous.updatedAt)
        else dao.enqueue(next)
    }

    /** Import only collection fields; never replace local play time, dates or review. */
    suspend fun importCollections(): Int = BangumiSyncGate.mutex.withLock {
        val session = SecureCloudSessionStore(context).load() ?: error("请先登录云账号")
        val before = dao.importVersions().associateBy { it.bangumiId }
        val binding = BangumiAccountService(context).fetchProfile().bangumi ?: error("请先连接 Bangumi")
        val relay = BangumiRelayService(context, expectedUserId = session.userId, expectedBangumiId = binding.id)
        val rows = loadGameCollectionRows { offset -> JSONObject(relay.fetchMyGameCollectionsPage(offset)) }
        withDataTransferLock {
            check(SecureCloudSessionStore(context).load()?.userId == session.userId) { "账号已变化，请重新导入" }
            applyGameCollections(rows, before, session.userId, binding.id)
        }
    }

    internal suspend fun applyGameCollections(
        rows: List<JSONObject>, before: Map<Long, GameImportVersion>, owner: Long, binding: Long,
    ): Int = database.withTransaction {
        val pending = dao.pending(owner, binding).mapTo(hashSetOf()) { it.gameId }
        var count = 0
        for (row in rows) {
            val subject = row.optJSONObject("subject") ?: continue
            if (subject.opt("type")?.toString()?.toIntOrNull() != 4) continue
            val id = (row.opt("subject_id") ?: subject.opt("id"))?.toString()?.toLongOrNull() ?: continue
            if (id <= 0 || subject.has("id") && subject.opt("id")?.toString()?.toLongOrNull() != id) continue
            val type = row.opt("type")?.toString()?.toIntOrNull()?.takeIf { it in 1..5 } ?: continue
            val old = dao.byBangumiId(id)
            val original = before[id]
            if (old?.deletedAt != null || old?.id in pending || old?.syncId != original?.syncId ||
                old?.updatedAt != original?.updatedAt) continue
            // An explicit zero clears a rating. An absent, null or malformed value cannot do so.
            val rating = row.opt("rate")?.toString()?.toIntOrNull()?.takeIf { it in 0..10 } ?: old?.rating ?: 0
            val title = subject.optString("name_cn").takeUnless { subject.isNull("name_cn") || it.isBlank() }
                ?: subject.optString("name").takeUnless { subject.isNull("name") || it.isBlank() } ?: continue
            val cover = subject.optJSONObject("images")?.optString("large").orEmpty()
                .replace("https://lain.bgm.tv/", "https://img-bgm.xunlys.top/")
                .replace("https://lain.bangumi.tv/", "https://img-bgm.xunlys.top/")
            val game = (old ?: GameEntity(bangumiId = id, title = title, originalTitle = subject.optString("name"), coverUrl = cover,
                releaseDate = subject.optString("date"))).copy(status = gameStatusFromCollection(type),
                rating = rating, updatedAt = nextGameVersion(old?.updatedAt))
            if (old == null) dao.insert(game) else dao.update(game)
            count++
        }
        count
    }
}

internal data class GamePendingOwner(val user: Long, val binding: Long)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun GameDao.gamePendingCounts(versions: StateFlow<Long>, readOwner: () -> GamePendingOwner?) =
    versions.flatMapLatest { version ->
        val owner = withContext(Dispatchers.IO) { readOwner() }
        if (owner == null) flowOf(version to 0)
        else observePendingCount(owner.user, owner.binding).map { version to it }
    }.combine(versions) { (source, count), current ->
        // Clear the old badge even if reading the new credentials is still blocked.
        if (source == current && current == versions.value) count else 0
    }.distinctUntilChanged()

internal suspend fun GameDao.gamePendingPreview(
    version: Long, versions: StateFlow<Long>, readOwner: () -> GamePendingOwner?,
): List<GamePendingSync>? = withContext(Dispatchers.IO) {
    if (version != versions.value) return@withContext null
    val owner = readOwner() ?: error("请先登录云账号并连接当前账号的 Bangumi")
    val rows = pending(owner.user, owner.binding)
    rows.takeIf { version == versions.value && owner == readOwner() && version == versions.value }
}

// Do not apply the first page if a later response is truncated or repeats an earlier offset.
internal suspend fun loadGameCollectionRows(load: suspend (Int) -> JSONObject): List<JSONObject> {
    val rows = mutableListOf<JSONObject>()
    var expectedTotal: Int? = null
    val incomplete = "游戏收藏分页不完整，本机记录未修改，请重新导入"
    while (true) {
        val page = load(rows.size)
        val data = page.optJSONArray("data") ?: error(incomplete)
        val total = page.opt("total")?.toString()?.toIntOrNull() ?: error(incomplete)
        check(total <= 10_000) { "游戏收藏较多，请分批整理后重试" }
        check(total >= 0 && (expectedTotal == null || total == expectedTotal)) { incomplete }
        check(!page.has("offset") || page.opt("offset")?.toString()?.toIntOrNull() == rows.size) { incomplete }
        check(data.length() <= total - rows.size && (data.length() > 0 || rows.size == total)) { incomplete }
        for (i in 0 until data.length()) rows += data.optJSONObject(i) ?: error(incomplete)
        if (rows.size == total) return rows
        expectedTotal = total
    }
}

private fun GamePendingSync.forCurrentGame(game: GameEntity): GamePendingSync? {
    if (game.deletedAt != null || game.syncId != gameSyncId || game.bangumiId != subjectId) return null
    val status = collectionType?.takeIf { it == gameCollectionType(game.status) }
    val rating = rate?.takeIf { it == game.rating }
    if (status == null && rating == null) return null
    return copy(collectionType = status, rate = rating, updatedAt = game.updatedAt)
}

// Several writes can share one clock tick. Keep successive versions distinct for stale editors.
private fun nextGameVersion(previous: String?): String {
    val now = Instant.now()
    val prior = previous?.let { runCatching { Instant.parse(it) }.getOrNull() }
    return (if (prior != null && !now.isAfter(prior) && prior < Instant.MAX) prior.plusNanos(1) else now).toString()
}
