package com.animeow.app.ui.agent

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

internal enum class RoleplayTrack { PLAIN, NARRATION, DIALOGUE, THOUGHT }

internal data class RoleplayBlock(val track: RoleplayTrack, val text: String)

private val thoughtPrefix = Regex("^(?:内心(?:独白)?|心想)\\s*[:：]\\s*")
private val narrationFirstPerson = Regex("^我(?=轻轻(?:地)?|低声|轻声|缓缓|微微|叹(?:了|气)|自己(?:走|坐|站|抬|拿|望|推|放))")
private val inlineMarkdown = Regex("""`+[^`\n]+`+|!?\[[^\]\n]+\]\([^\n)]*\)|\*\*[^\n]+?\*\*""")

internal fun parseRoleplayBlocks(raw: String): List<RoleplayBlock> = buildList {
    val plain = StringBuilder()
    fun flushPlain() {
        val content = plain.toString().trim()
        if (content.isNotEmpty()) add(RoleplayBlock(RoleplayTrack.PLAIN, content))
        plain.setLength(0)
    }

    var index = 0
    while (index < raw.length) {
        val markdown = inlineMarkdown.matchAt(raw, index)
        if (markdown != null) {
            plain.append(markdown.value)
            index += markdown.value.length
            continue
        }
        val open = raw[index]
        val close = when (open) {
            '（' -> '）'
            '(' -> ')'
            '「' -> '」'
            '“' -> '”'
            '『' -> '』'
            '【' -> '】'
            '*' -> '*'
            else -> null
        }
        if (close == null || (open == '*' &&
                (raw.getOrNull(index - 1) == '*' || raw.getOrNull(index + 1) == '*'))) {
            plain.append(open)
            index++
            continue
        }
        var end = index + 1
        var depth = 1
        while (end < raw.length) {
            val current = raw[end]
            if (current == close && --depth == 0) break
            if (current == open && open != close) depth++
            end++
        }
        val closed = end < raw.length
        val content = raw.substring(index + 1, end).trim()
        val prefix = thoughtPrefix.find(content)
        if ((open == '【' && prefix == null) || (open == '*' && '\n' in content)) {
            plain.append(raw, index, if (closed) end + 1 else end)
        } else if (content.isNotEmpty()) {
            flushPlain()
            val track = when {
                open == '『' || (prefix != null && open in "（(【") -> RoleplayTrack.THOUGHT
                open == '「' || open == '“' -> RoleplayTrack.DIALOGUE
                else -> RoleplayTrack.NARRATION
            }
            val body = when (track) {
                RoleplayTrack.NARRATION -> content.replaceFirst(narrationFirstPerson, "")
                RoleplayTrack.THOUGHT -> content.removePrefix(prefix?.value.orEmpty())
                else -> content
            }
            if (body.isNotEmpty()) add(RoleplayBlock(track, body))
        }
        index = if (closed) end + 1 else end
    }
    flushPlain()
}

/**
 * Splits roleplay responses into dialogue (quoted: “...” / 「...」 / 『...』)
 * and action/stage narration (parenthetical: （...） / (...)) with distinct styles.
 */
internal fun formatRoleplayAnnotatedText(
    raw: String,
    dialogueColor: Color,
    narrationColor: Color,
    normalColor: Color,
): AnnotatedString {
    if (raw.isEmpty()) return AnnotatedString("")
    return buildAnnotatedString {
        var i = 0
        val n = raw.length
        while (i < n) {
            val ch = raw[i]
            val closingQuote = when (ch) {
                '“' -> '”'
                '「' -> '」'
                '『' -> '』'
                else -> null
            }
            if (closingQuote != null) {
                val closeIdx = raw.indexOf(closingQuote, i + 1)
                if (closeIdx != -1) {
                    withStyle(SpanStyle(color = dialogueColor, fontWeight = FontWeight.Medium)) {
                        append(raw.substring(i, closeIdx + 1))
                    }
                    i = closeIdx + 1
                    continue
                }
            }
            val closingParen = when (ch) {
                '（' -> '）'
                '(' -> ')'
                else -> null
            }
            if (closingParen != null) {
                val closeIdx = raw.indexOf(closingParen, i + 1)
                if (closeIdx != -1) {
                    withStyle(SpanStyle(color = narrationColor, fontStyle = FontStyle.Italic)) {
                        append(raw.substring(i, closeIdx + 1))
                    }
                    i = closeIdx + 1
                    continue
                }
            }
            if (ch == '*' && (i + 1 >= raw.length || raw[i + 1] != '*')) {
                val closeIdx = raw.indexOf('*', i + 1)
                if (closeIdx > i + 1 && (closeIdx + 1 >= raw.length || raw[closeIdx + 1] != '*')) {
                    val inner = raw.substring(i + 1, closeIdx).trim()
                    if (inner.isNotEmpty() && !inner.contains('\n')) {
                        withStyle(SpanStyle(color = narrationColor, fontStyle = FontStyle.Italic)) {
                            append("（")
                            append(inner)
                            append("）")
                        }
                        i = closeIdx + 1
                        continue
                    }
                }
            }
            withStyle(SpanStyle(color = normalColor)) {
                append(ch)
            }
            i += 1
        }
    }
}
