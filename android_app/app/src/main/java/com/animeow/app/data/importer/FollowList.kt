package com.animeow.app.data.importer

import com.animeow.app.data.local.*
import com.animeow.app.data.normalizedBangumiTitle
import java.security.MessageDigest
import java.time.Instant
import androidx.room.withTransaction

internal const val FOLLOW_TEMPLATE = "标题,媒体编号,季度编号,状态,已完整看完的正片数,总集数,原进度说明,年份,类型,分季正片区间"
internal enum class FollowGroup(val label: String) {
    NEW("建议新增"), EXISTS("已有"), REVIEW("需核对"), SKIP("跳过")
}

// Each season keeps its own ss identity. A distinct parent/child link lets later
// files recognize the collection without giving siblings the same external ID.
private const val COLLECTION_LINK = "bilibili_collection"
private val collectionLinkId = Regex("""(md[1-9][0-9]{0,19}):(ss[1-9][0-9]{0,19})""")

internal data class FollowWork(
    val title: String, val media: String, val season: String, val status: String,
    val completed: Int?, val total: Int?, val hint: String, val year: String, val format: String,
    val parentMedia: String = "",
) {
    val key get() = season.ifEmpty { media }
    val name get() = normalizedBangumiTitle(title)
    fun entity(now: Long) = AnimeEntity(
        title = title, status = status, watchedEpisodes = completed ?: 0, totalEpisodes = total ?: 0,
        externalSource = "bilibili", externalId = key.ifEmpty { null },
        createdAt = Instant.ofEpochMilli(now).toString(), updatedAt = now,
        mergedSourcesJson = when {
            season.isNotEmpty() && parentMedia.isNotEmpty() -> encodeAnimeSourceReferences(
                listOf(AnimeSourceReference(title, source = COLLECTION_LINK, externalId = "$parentMedia:$season")),
            )
            season.isNotEmpty() && media.isNotEmpty() ->
                encodeAnimeSourceReferences(listOf(AnimeSourceReference(title, source = "bilibili", externalId = media)))
            else -> null
        },
    )
}

internal data class FollowLine(
    val number: Int, val work: FollowWork?, val group: FollowGroup, val reason: String,
    val canAdd: Boolean = false,
    val seasons: List<FollowWork> = emptyList(),
) {
    val targets get() = seasons.ifEmpty { listOfNotNull(work) }
}

// The free-text hint never supplies a count. Explicit warnings about non-linear
// viewing make a cumulative count unsuitable for assigning progress to seasons.
private const val episodeNumber = "[0-9０-９一二三四五六七八九十百千零〇两兩几幾]+"
private const val episodeRange = "第?$episodeNumber(?:[~～至到、,，—–-]第?$episodeNumber)*[集话話]"
private val nonLinearHint = Regex(
    listOf(
        "跳(?:集|看|着看|著看|[过過]了?$episodeRange)",
        "(?:漏看|漏掉|缺集|缺失|[漏缺]了?$episodeRange)",
        "$episodeRange(?:没|沒|未)看",
        "只看(?:了|最后|最後)?$episodeRange",
        "[从從]第?(?![1１一][集话話])$episodeNumber[集话話][开開]始看",
        "非[连連][续續]|不[连連][续續]|不按[顺順]序|[顺順]序不明|乱序|亂序",
        "重(?:看|刷|温|溫)|[二三四五六七八九十多2-9]刷",
        "特别篇|特別篇|番外|[总總]集篇|(?<![a-z])(?:sp|ova|oad|pv)(?![a-z])",
    ).joinToString("|"),
    RegexOption.IGNORE_CASE,
)

private fun hasNonLinearHint(hint: String): Boolean {
    val text = hint.filterNot(Char::isWhitespace)
    return nonLinearHint.findAll(text).any { match ->
        val prefix = text.substring(0, match.range.first)
        listOf("未", "无", "無", "没", "沒", "没有", "沒有", "不含", "不包括", "未包含").none { prefix.endsWith(it) }
    }
}

// A season split is opt-in even when the entire source row is well formed.
private fun splitSeasons(work: FollowWork, raw: String): List<FollowWork> {
    require(work.format == "连续正片合集" && work.season.isEmpty()) { "分季需标为连续正片合集，合集不能填写单季编号" }
    val total = requireNotNull(work.total) { "请先核实合集总集数" }
    val watched = requireNotNull(work.completed) { "请核实从第 1 集起连续看完的正片数" }
    require(watched in 0..total && when (work.status) {
        "想看" -> watched == 0
        "看完" -> watched == total
        else -> watched < total
    }) { "合集状态与完整看完数不一致" }
    val sections = raw.split('|')
    require(sections.size in 2..12) { "请明确填写 2 至 12 个季度区间" }
    var previous = 0
    val result = sections.map { section ->
        val fields = section.trim().split(':', limit = 3)
        require(fields.size == 3 && fields[0].matches(Regex("ss[1-9][0-9]{0,19}"))) { "请按 ss编号:起集-末集:季名 填写" }
        val range = fields[1].split('-')
        require(range.size == 2 && range.first().toIntOrNull() == previous + 1) { "正片区间须从 1 开始且无缺集和重叠" }
        val end = requireNotNull(range.last().toIntOrNull()?.takeIf { it in previous + 1..total }) { "分季末集超出范围" }
        val title = fields[2].trim()
        require(title.isNotBlank() && !title.startsWith("=") && "://" !in title && title.none(Char::isISOControl)) { "请填写有效季名" }
        val size = end - previous
        val done = (watched - previous).coerceIn(0, size)
        val status = when {
            done == size -> "看完"
            // At an exact boundary only the next season is in progress, with zero
            // complete episodes. A playback hint never advances that counter.
            work.status == "在看" && watched >= previous -> "在看"
            else -> "想看"
        }
        previous = end
        // The parent's md identifies the whole collection, never a single season.
        FollowWork(title, "", fields[0], status, done, size, "", "", "动画", parentMedia = work.media)
    }
    require(previous == total) { "分季区间未覆盖全部正片" }
    require(result.distinctBy { it.season }.size == result.size && result.distinctBy { it.name }.size == result.size) {
        "季度编号或季名重复"
    }
    return result
}

internal fun parseFollowList(sheet: SpreadsheetPreview): List<FollowLine> {
    require(sheet.rows.size in 1..5000) { "请提供 1 到 5000 行数据" }
    require(sheet.rowNumbers.size == sheet.rows.size && sheet.rowNumbers.distinct().size == sheet.rows.size) {
        "工作表行号重复或缺失，请重新导出"
    }
    val columns = FOLLOW_TEMPLATE.split(",")
    val headers = sheet.headers.map(String::trim)
    require(headers.size <= 64) { "最多支持 64 列" }
    require("标题" in headers && headers.distinct().size == headers.size) { "需要「标题」列，列名不能重复" }
    val positions = columns.map(headers::indexOf)
    return sheet.rows.mapIndexed { index, cells ->
        fun cell(i: Int) = cells.getOrNull(positions[i])?.trim().orEmpty()
        fun id(i: Int, prefix: String): String {
            val raw = cell(i).lowercase().removePrefix(prefix)
            if (cell(i).isEmpty()) return ""
            require(raw.matches(Regex("[1-9][0-9]{0,19}"))) { "编号格式错误" }
            return prefix + raw
        }
        fun count(i: Int): Int? {
            if (cell(i).isEmpty()) return null
            return requireNotNull(cell(i).toIntOrNull()?.takeIf { it in 0..100000 }) { "集数必须为非负整数" }
        }
        try {
            require(cells.size <= headers.size || cells.drop(headers.size).all(String::isBlank)) { "行数据超出表头，请核对分隔符" }
            require(positions.indices.all { cell(it).length <= 256 }) { "单元格超过 256 字" }
            val title = cell(0)
            require(title.isNotBlank() && !title.startsWith("=") && "://" !in title && title.none(Char::isISOControl)) { "请填写作品标题" }
            val status = when (cell(3)) {
                "1", "想看" -> "想看"
                "2", "在看" -> "在看"
                "3", "看完", "看过" -> "看完"
                "" -> "想看"
                else -> error("请核对状态")
            }
            val work = FollowWork(title, id(1, "md"), id(2, "ss"), status, count(4), count(5)?.takeIf { it > 0 }, cell(6), cell(7), cell(8))
            if (cell(9).isNotEmpty() || work.format == "连续正片合集") {
                require(cell(3).isNotEmpty()) { "请明确填写合集状态" }
                val seasons = splitSeasons(work, cell(9))
                if (hasNonLinearHint(work.hint)) {
                    // Retain child identities for collision checks against other rows.
                    return@mapIndexed FollowLine(sheet.rowNumbers[index], work, FollowGroup.REVIEW,
                        "原进度说明可能包含跳集、重看或非正片，无法按连续正片拆分。请按各季实际看完的正片数逐行填写。",
                        seasons = seasons.map { it.copy(completed = null, status = "") })
                }
                val link = if (work.media.isEmpty()) "未填媒体编号，其他清单无法按合集编号查重。" else "合集编号仅用于查重。"
                return@mapIndexed FollowLine(sheet.rowNumbers[index], work, FollowGroup.REVIEW,
                    "仅限从第 1 集起连续看完的正片。核对区间后手动勾选，按季度编号分别新增。$link", true, seasons)
            }
            val issue = when {
                work.format !in setOf("", "动画", "番剧", "国创", "剧场版", "TV", "OVA", "电影动画", "anime") -> "仅支持动画追番"
                work.total != null && (work.completed ?: 0) > work.total -> "完整看完数超过总集数"
                status == "想看" && (work.completed ?: 0) > 0 -> "想看与已看记录冲突"
                status == "看完" && work.total != null && work.completed != work.total -> "看完与完整集数不一致，不自动补满"
                else -> null
            }
            when {
                issue != null -> FollowLine(sheet.rowNumbers[index], work, FollowGroup.REVIEW, issue)
                cell(3).isEmpty() -> FollowLine(sheet.rowNumbers[index], work, FollowGroup.REVIEW, "未填状态，可手动选择按想看新增", true)
                work.key.isEmpty() -> FollowLine(sheet.rowNumbers[index], work, FollowGroup.REVIEW, "无编号，可手动选择独立新增", true)
                else -> FollowLine(sheet.rowNumbers[index], work, FollowGroup.NEW, "按清单新增，不绑定 Bangumi", true)
            }
        } catch (e: IllegalArgumentException) {
            FollowLine(sheet.rowNumbers[index], null, FollowGroup.SKIP, e.message ?: "格式错误")
        } catch (_: IllegalStateException) {
            FollowLine(sheet.rowNumbers[index], null, FollowGroup.SKIP, "状态仅支持想看、在看、看过")
        }
    }
}

private val ambiguousMedia = setOf("md2416", "md2496", "md3614", "md3042")

internal fun assessFollowList(lines: List<FollowLine>, library: List<AnimeEntity>, statuses: Set<String>): List<FollowLine> {
    // Ignore exact repeats in conflict counts, but keep different splits of the same parent.
    val unique = lines.distinctBy { it.work to it.seasons }
    val mediaCounts = unique.mapNotNull { it.work?.media?.ifEmpty { null } }.groupingBy { it }.eachCount()
    val seasonCounts = unique.flatMap { it.targets }.mapNotNull { it.season.ifEmpty { null } }.groupingBy { it }.eachCount()
    // A season can share its own collection's title. A different row claiming that name is ambiguous.
    val titleCounts = unique.flatMap { line ->
        (listOfNotNull(line.work?.name) + line.seasons.map { it.name }).distinct()
    }.groupingBy { it }.eachCount()
    val known = mutableMapOf<String, MutableSet<AnimeEntity>>()
    val splitCollections = mutableSetOf<String>()
    val titles = mutableMapOf<String, MutableSet<AnimeEntity>>()
    library.filter { it.subjectType == "anime" }.forEach { anime ->
        for (ref in anime.sourceReferences()) {
            if (ref.source == COLLECTION_LINK) {
                collectionLinkId.matchEntire(ref.externalId.orEmpty())?.let { link ->
                    // The primary source may have changed since import. Recover only
                    // the explicit child identity, never assign the parent to a season.
                    val (parent, child) = link.destructured
                    splitCollections += parent
                    known.getOrPut(child) { mutableSetOf() } += anime
                }
            }
            if (ref.source.equals("bilibili", true) && !ref.externalId.isNullOrBlank()) known.getOrPut(ref.externalId) { mutableSetOf() } += anime
            for (title in listOfNotNull(ref.title, ref.originalTitle)) titles.getOrPut(normalizedBangumiTitle(title)) { mutableSetOf() } += anime
        }
    }
    val seen = mutableSetOf<Pair<FollowWork, List<FollowWork>>>()
    return lines.map { line ->
        val work = line.work ?: return@map line
        fun block(reason: String, group: FollowGroup = FollowGroup.REVIEW) = line.copy(group = group, reason = reason, canAdd = false)
        val matches = known[work.key].orEmpty() + known[work.media].orEmpty() + titles[work.name].orEmpty()
        val local = matches.singleOrNull()
        when {
            !seen.add(work to line.seasons) -> block("清单内完全重复", FollowGroup.SKIP)
            !line.canAdd -> line
            work.media in splitCollections -> block("该合集已有分季记录（含回收站），请核对各季，避免重复导入")
            line.seasons.isNotEmpty() && (
                matches.isNotEmpty() || (mediaCounts[work.media] ?: 0) > 1 ||
                    (titleCounts[work.name] ?: 0) > 1 || work.media in ambiguousMedia
                ) -> block("合集与现有资料或其他版本冲突，暂不拆分")
            line.seasons.any { seasonCounts[it.season] != 1 || titleCounts[it.name] != 1 ||
                known.containsKey(it.season) || titles.containsKey(it.name) } -> block("季度与本机、回收站或清单内作品重复，整行不导入")
            line.seasons.any { it.status !in statuses } -> block("本机缺少分季所需状态，整行不导入")
            line.seasons.isNotEmpty() -> line
            work.status !in statuses -> block("本机没有「${work.status}」状态，请核对自定义状态")
            (seasonCounts[work.season] ?: 0) > 1 || (titleCounts[work.name] ?: 0) > 1 -> block("清单内同名或同编号，需核对版本")
            (mediaCounts[work.media] ?: 0) > 1 -> block("同一媒体有多个季度，暂不拆分")
            // Known ambiguous examples in entry/Bilibili.md. Never derive a Bangumi ID from these.
            work.media in ambiguousMedia && local == null ->
                line.copy(group = FollowGroup.REVIEW, reason = "可能有多季或多个版本，请先核对，暂不导入", canAdd = false)
            matches.size > 1 -> block("命中多部本机作品")
            local?.deletedAt != null -> block("已在回收站，不自动恢复")
            local != null && local in known[work.key].orEmpty() && local in titles[work.name].orEmpty() ->
                block("保留本机 ${local.status} · ${local.watchedEpisodes} 集", FollowGroup.EXISTS)
            local != null -> block("与本机《${local.title}》同名或编号重叠，不覆盖")
            else -> line
        }
    }
}

private fun AnimeEntity.followFingerprint() = MessageDigest.getInstance("SHA-256").digest(toString().toByteArray())
    .joinToString("") { "%02x".format(it) }

internal class FollowImport(private val db: AniMeowDatabase) {
    private val dao = db.libraryDao()
    suspend fun preview(lines: List<FollowLine>) = assessFollowList(lines, dao.getAllAnimesIncludingDeleted(), dao.getWatchStatuses().map { it.name }.toSet())

    suspend fun add(lines: List<FollowLine>, chosen: Set<Int>): List<AnimeEntity> = db.withTransaction {
        val accepted = preview(lines).filter { it.number in chosen && it.canAdd }
        require(chosen.isNotEmpty() && accepted.size == chosen.size) { "本机资料有变化，请重新选择清单核对" }
        val now = System.currentTimeMillis()
        val targets = accepted.flatMap { it.targets }
        require(targets.size in 1..5000) { "每批最多新增 5000 部，请减少选择" }
        val added = targets.map {
            val entity = it.entity(now)
            entity.copy(id = dao.insertAnime(entity))
        }
        dao.clearFollowReceipts()
        dao.saveFollowReceipts(added.map { FollowImportReceipt(it.id, now, it.followFingerprint()) })
        added
    }

    suspend fun recent(): List<FollowImportReceipt> = db.withTransaction {
        val rows = dao.followReceipts()
        if (rows.isNotEmpty() && System.currentTimeMillis() - rows.first().importedAt > 7 * 86400000L) {
            dao.clearFollowReceipts()
            emptyList()
        } else rows
    }

    suspend fun undo(expected: List<FollowImportReceipt>): Int = db.withTransaction {
        require(expected.isNotEmpty() && expected == recent()) { "可撤销批次已变化，请重新打开" }
        val now = Instant.now()
        val pending = dao.getBangumiPendingSyncs().map { it.animeId }.toSet()
        var moved = 0
        for (record in expected) {
            val row = dao.getAnime(record.animeId) ?: continue
            if (row.deletedAt != null || dao.rewatchEvents(row.id).isNotEmpty() || row.followFingerprint() != record.fingerprint || row.id in pending ||
                dao.getTagIdsForAnime(row.id).isNotEmpty() || dao.getWatchRecordsForAnime(row.id).isNotEmpty() ||
                dao.getEpisodeDetails(row.id).isNotEmpty() || dao.getAnimeCharactersForAnime(row.id).isNotEmpty() ||
                dao.getCharacterGroupWorksForAnime(row.id).isNotEmpty()) continue
            dao.updateAnime(row.copy(deletedAt = now.toString(), updatedAt = now.toEpochMilli()))
            moved++
        }
        dao.clearFollowReceipts()
        moved
    }
}
