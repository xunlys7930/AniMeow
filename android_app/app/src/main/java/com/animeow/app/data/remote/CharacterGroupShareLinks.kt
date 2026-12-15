package com.animeow.app.data.remote

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

private const val SHARE_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private val shareCodeRegex = Regex("^[$SHARE_CODE_ALPHABET]{8}$")
private val prefixedShareCodeRegex = Regex(
    pattern = "(?i)(?:cg\\s*#\\s*|分享码\\s*[:：]?\\s*)([$SHARE_CODE_ALPHABET]{8})(?![A-Z0-9])",
)
private val communityIdRegex = Regex("(?i)^cg_[0-9a-f]{16}$")

data class CommunityLaunchRequest(
    val shareCode: String? = null,
    val communityId: String? = null,
) {
    val key: String
        get() = shareCode?.let { "share:$it" } ?: "group:${communityId.orEmpty()}"

    val displayToken: String
        get() = shareCode ?: communityId.orEmpty()
}

/**
 * Bangumi OAuth 回跳载荷。S1 直跳携带 code+state，后端中转回退路径携带一次性 ticket，
 * 取消授权或凭证失效时携带 error。三种形态互斥，任一非空即视为一次有效回跳。
 */
data class BangumiOAuthCallback(
    val code: String? = null,
    val state: String? = null,
    val ticket: String? = null,
    val error: String? = null,
) {
    /** 防止配置重建时重复消费同一次回跳。 */
    val key: String
        get() = when {
            error != null -> "error:$error"
            !ticket.isNullOrBlank() -> "ticket:$ticket"
            else -> "code:${code.orEmpty()}|state:${state.orEmpty()}"
        }
}

data class AniMeowDeepLink(
    val animeId: Long? = null,
    val community: CommunityLaunchRequest? = null,
    val bangumiOAuth: BangumiOAuthCallback? = null,
)

fun normalizeCharacterGroupShareCode(value: String?): String? {
    val normalized = value.orEmpty()
        .trim()
        .removePrefixIgnoreCase("cg#")
        .replace(" ", "")
        .uppercase(Locale.ROOT)
    return normalized.takeIf(shareCodeRegex::matches)
}

fun extractCharacterGroupShareCode(value: CharSequence?): String? {
    val text = value?.toString()?.trim().orEmpty()
    if (text.isEmpty() || text.length > 8192) return null
    val candidates = prefixedShareCodeRegex.findAll(text).map { it.groupValues[1].uppercase(Locale.ROOT) }.distinct().take(2).toList()
    if (candidates.isNotEmpty()) return candidates.singleOrNull()?.let(::normalizeCharacterGroupShareCode)
    return normalizeCharacterGroupShareCode(text)
}

fun parseAniMeowDeepLink(value: String?): AniMeowDeepLink? {
    if (value == null || value.length > 8192) return null
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
    if (uri.rawUserInfo != null || uri.port != -1 || uri.rawFragment != null || uri.isOpaque ||
        (uri.rawAuthority != null && uri.host == null)) return null
    val names = uri.rawQuery.orEmpty().split('&').map { it.substringBefore('=').lowercase(Locale.ROOT) }
    if (names.distinct().size != names.size) return null
    if (!uri.scheme.equals("animeow", ignoreCase = true)) return null

    val rawSegments = uri.path.orEmpty().split('/').filter(String::isNotBlank)
    val host = uri.host?.lowercase(Locale.ROOT)
    val route = host ?: rawSegments.firstOrNull()?.lowercase(Locale.ROOT) ?: return null
    val segments = if (host == null) rawSegments.drop(1) else rawSegments

    if (route == "anime" || route == "work") {
        val queryId = uri.queryParameter("id")
        if (segments.size > 1 || (segments.isNotEmpty() && queryId != null)) return null
        val animeId = (queryId ?: segments.firstOrNull())?.toLongOrNull()
        return animeId?.takeIf { it > 0 }?.let { AniMeowDeepLink(animeId = it) }
    }

    if (route == "oauth" && segments.size == 1 && segments.firstOrNull().equals("bangumi", ignoreCase = true)) {
        val error = uri.queryParameter("error")?.takeIf(String::isNotBlank)
        val ticket = uri.queryParameter("ticket")?.takeIf(String::isNotBlank)
        val code = uri.queryParameter("code")?.takeIf(String::isNotBlank)
        val state = uri.queryParameter("state")?.takeIf(String::isNotBlank)
        if (error == null && ticket == null && (code == null || state == null)) return null
        return AniMeowDeepLink(
            bangumiOAuth = BangumiOAuthCallback(code = code, state = state, ticket = ticket, error = error),
        )
    }

    if (route !in setOf("community", "character-group", "character_group")) return null
    if (segments.size > 2 || names.count { it in setOf("sharecode", "code", "communityid", "id") } > 1) return null
    if (segments.size == 2 && segments.first().lowercase(Locale.ROOT) !in setOf("share", "group", "code", "detail")) return null
    val queryCode = uri.queryParameter("shareCode") ?: uri.queryParameter("code")
    normalizeCharacterGroupShareCode(queryCode)?.let { code ->
        return AniMeowDeepLink(community = CommunityLaunchRequest(shareCode = code))
    }
    val queryId = uri.queryParameter("communityId") ?: uri.queryParameter("id")
    normalizeCommunityId(queryId)?.let { id ->
        return AniMeowDeepLink(community = CommunityLaunchRequest(communityId = id))
    }

    val first = segments.firstOrNull()
    val second = segments.getOrNull(1)
    if (first.equals("share", true) || first.equals("code", true)) {
        return normalizeCharacterGroupShareCode(second)?.let { code ->
            AniMeowDeepLink(community = CommunityLaunchRequest(shareCode = code))
        }
    }
    if (first.equals("group", true) || first.equals("detail", true)) {
        return normalizeCommunityId(second)?.let { id ->
            AniMeowDeepLink(community = CommunityLaunchRequest(communityId = id))
        }
    }
    normalizeCharacterGroupShareCode(first)?.let { code ->
        return AniMeowDeepLink(community = CommunityLaunchRequest(shareCode = code))
    }
    return normalizeCommunityId(first)?.let { id ->
        AniMeowDeepLink(community = CommunityLaunchRequest(communityId = id))
    }
}

private fun normalizeCommunityId(value: String?): String? = value.orEmpty()
    .trim()
    .lowercase(Locale.ROOT)
    .takeIf(communityIdRegex::matches)

private fun String.removePrefixIgnoreCase(prefix: String): String =
    if (startsWith(prefix, ignoreCase = true)) drop(prefix.length) else this

private fun URI.queryParameter(name: String): String? = rawQuery.orEmpty()
    .split('&')
    .asSequence()
    .mapNotNull { pair ->
        val separator = pair.indexOf('=')
        val rawName = if (separator >= 0) pair.substring(0, separator) else pair
        if (!rawName.equals(name, ignoreCase = true)) return@mapNotNull null
        val rawValue = if (separator >= 0) pair.substring(separator + 1) else ""
        runCatching { URLDecoder.decode(rawValue, Charsets.UTF_8.name()) }.getOrNull()
    }
    .firstOrNull()
