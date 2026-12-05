package com.animeow.app.data.agent.runtime

/**
 * Strips disallowed Unicode Emoji characters and sequences while preserving
 * CJK text, Japanese kana, Markdown syntax, and ordinary punctuation/arrows.
 */
internal object AgentTextSanitizer {
    private val keycapRegex = Regex("""[0-9#*]\uFE0F?\u20E3""")
    private val tagSeqRegex = Regex("""[\uD800-\uDBFF][\uDC00-\uDFFF][\uDB40][\uDC20-\uDC7F]+""")
    private val extraSpacesInLineRegex = Regex("""(?<=[^\n ]) {2,}(?=[^\n ])""")
    private val leadingSpaceAfterMdPrefixRegex = Regex("""^(#{1,6}|[-*+]|\d+[.)]|>) {2,}""", RegexOption.MULTILINE)

    fun stripDisallowedEmojis(raw: String): String {
        if (raw.isEmpty()) return raw
        var text = keycapRegex.replace(raw, "")
        text = tagSeqRegex.replace(text, "")

        val sb = StringBuilder(text.length)
        var i = 0
        val n = text.length
        while (i < n) {
            val cp = Character.codePointAt(text, i)
            val charCount = Character.charCount(cp)

            // Strip variation selector-16, zero-width joiner, combining enclosing keycap, skin tone modifiers.
            if (cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 || cp in 0x1F3FB..0x1F3FF) {
                i += charCount
                continue
            }

            // Look ahead for FE0F on BMP symbols (so plain arrows like → ← ↑ ↓ stay intact,
            // while emoji-presented symbols like ➡️ ☑️ ✂️ are stripped cleanly).
            val nextIdx = i + charCount
            val hasEmojiVariation = nextIdx < n && text[nextIdx] == '\uFE0F'

            if (isDisallowedEmojiCodePoint(cp, hasEmojiVariation)) {
                i += charCount
                if (hasEmojiVariation) i += 1
                continue
            }

            sb.appendCodePoint(cp)
            i += charCount
        }

        val cleaned = sb.toString()
        // Normalize accidental double spaces left where an inline/heading emoji was removed,
        // without touching leading indentation.
        return leadingSpaceAfterMdPrefixRegex.replace(
            extraSpacesInLineRegex.replace(cleaned, " "),
        ) { match -> "${match.groupValues[1]} " }
    }

    private fun isDisallowedEmojiCodePoint(cp: Int, hasEmojiVariation: Boolean): Boolean {
        // Supplementary planes: all pictographs, emoticons, flags, transport, symbols.
        if (cp in 0x1F000..0x1FAFF) return true
        if (cp in 0x1F1E6..0x1F1FF) return true
        if (cp in 0xE0020..0xE007F) return true

        // BMP emoji blocks (always disallowed regardless of FE0F).
        if (cp in 0x2600..0x27BF) return true
        if (cp in 0x231A..0x231B) return true
        if (cp in 0x23E9..0x23FA) return true
        if (cp in 0x25FD..0x25FE) return true
        if (cp in 0x2B05..0x2B07) return true
        if (cp in 0x2B1B..0x2B1C) return true
        if (cp == 0x2B50 || cp == 0x2B55) return true
        if (cp == 0x2934 || cp == 0x2935) return true
        if (cp == 0x203C || cp == 0x2049) return true
        if (cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299) return true

        // Text-default symbols that become Emoji only when paired with FE0F.
        if (hasEmojiVariation && (
                cp == 0x00A9 || cp == 0x00AE || cp == 0x2122 || cp == 0x2139 ||
                    cp in 0x2194..0x21AA || cp in 0x2300..0x23FF || cp in 0x25A0..0x25FF
                )
        ) {
            return true
        }
        return false
    }
}

internal fun stripDisallowedEmojis(text: String): String =
    AgentTextSanitizer.stripDisallowedEmojis(text)
