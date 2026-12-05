package com.animeow.app.ui.agent

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.animeow.app.data.agent.runtime.stripDisallowedEmojis
import com.animeow.app.ui.icons.AgentIcons
import com.animeow.app.ui.icons.AppIcon
import com.animeow.app.ui.icons.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal sealed interface AgentMdBlock {
    data class Heading(val level: Int, val text: String) : AgentMdBlock
    data class Paragraph(val text: String) : AgentMdBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : AgentMdBlock
    data class OrderedItem(val number: String, val text: String, val indentLevel: Int = 0) : AgentMdBlock
    data class Quote(val text: String) : AgentMdBlock
    data class CodeBlock(val language: String, val code: String) : AgentMdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : AgentMdBlock
    data object Divider : AgentMdBlock
}

private val ORDERED_ITEM_REGEX = Regex("^(\\d+)[.)]\\s+(.+)$")
private val ORDERED_ITEM_LOOKAHEAD_REGEX = Regex("^(\\d+)[.)]\\s+")
private val HEADING_LINE_REGEX = Regex("^(#{1,6})\\s+(.+)$")

private fun leadingIndentLevel(rawLine: String): Int {
    var spaces = 0
    for (ch in rawLine) {
        when (ch) {
            ' ' -> spaces += 1
            '\t' -> spaces += 2
            else -> break
        }
    }
    return (spaces / 2).coerceIn(0, 3)
}

internal fun parseMarkdownBlocks(markdown: String): List<AgentMdBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val blocks = mutableListOf<AgentMdBlock>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        // Fenced code block
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeBuf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(lines[i])
                i++
            }
            if (i < lines.size) i++
            blocks += AgentMdBlock.CodeBlock(lang, codeBuf.toString())
            continue
        }
        // Horizontal rule
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            blocks += AgentMdBlock.Divider
            i++
            continue
        }
        // Headings (# to ######)
        val headingMatch = HEADING_LINE_REGEX.find(trimmed)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length
            blocks += AgentMdBlock.Heading(level, headingMatch.groupValues[2].trim())
            i++
            continue
        }
        // Table detection (header + separator row)
        if (trimmed.contains('|') && i + 1 < lines.size && isMarkdownTableSeparator(lines[i + 1])) {
            val headers = splitMarkdownTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size) {
                val rowTrim = lines[i].trim()
                if (rowTrim.isEmpty() || !rowTrim.contains('|')) break
                rows += splitMarkdownTableRow(rowTrim)
                i++
            }
            blocks += AgentMdBlock.Table(headers, rows)
            continue
        }
        // Quote block
        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines += lines[i].trim().removePrefix(">").trimStart()
                i++
            }
            blocks += AgentMdBlock.Quote(quoteLines.joinToString("\n"))
            continue
        }
        // Bullet list (supports indented nested items)
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
            blocks += AgentMdBlock.BulletItem(trimmed.drop(2).trim(), indentLevel = leadingIndentLevel(raw))
            i++
            continue
        }
        // Ordered list (supports indented nested items)
        val orderedMatch = ORDERED_ITEM_REGEX.find(trimmed)
        if (orderedMatch != null) {
            blocks += AgentMdBlock.OrderedItem(
                number = orderedMatch.groupValues[1],
                text = orderedMatch.groupValues[2].trim(),
                indentLevel = leadingIndentLevel(raw),
            )
            i++
            continue
        }
        // Paragraph (merge consecutive plain lines)
        val paraLines = mutableListOf(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i].trim()
            if (next.isEmpty() ||
                HEADING_LINE_REGEX.matches(next) ||
                next.startsWith("```") ||
                next.startsWith(">") ||
                next.startsWith("- ") ||
                next.startsWith("* ") ||
                next.startsWith("+ ") ||
                next == "---" ||
                next == "***" ||
                next == "___" ||
                ORDERED_ITEM_LOOKAHEAD_REGEX.containsMatchIn(next) ||
                (next.contains('|') && i + 1 < lines.size && isMarkdownTableSeparator(lines[i + 1]))
            ) {
                break
            }
            paraLines += next
            i++
        }
        blocks += AgentMdBlock.Paragraph(paraLines.joinToString("\n"))
    }
    return blocks
}

private fun isMarkdownTableSeparator(line: String): Boolean {
    val t = line.trim().trim('|').trim()
    if (t.isEmpty()) return false
    return t.split('|').all { cell ->
        val c = cell.trim()
        c.isNotEmpty() && c.all { it == '-' || it == ':' } && c.contains('-')
    }
}

private fun splitMarkdownTableRow(line: String): List<String> =
    line.trim().trim('|').split('|').map { it.trim() }

@Composable
internal fun AgentMarkdownContent(
    markdown: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    roleplayStyle: Boolean = false,
    modifier: Modifier = Modifier,
    roleplayThreeTrack: Boolean = false,
) {
    val cleanMarkdown = remember(markdown) { stripDisallowedEmojis(markdown) }
    val blocks = remember(cleanMarkdown) { parseMarkdownBlocks(cleanMarkdown) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                AgentMdBlock.Divider -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    )
                }

                is AgentMdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        2 -> MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        3 -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, color = primaryColor)
                        else -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold, color = primaryColor)
                    }
                    Text(
                        text = buildInlineMarkdownAnnotated(
                            text = block.text,
                            linkColor = primaryColor,
                            inlineCodeBg = codeBg,
                            roleplayStyle = roleplayStyle,
                            narrationColor = mutedColor,
                        ),
                        style = style,
                        color = if (block.level >= 3) primaryColor else textColor,
                        modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 2.dp),
                    )
                }

                is AgentMdBlock.Paragraph -> {
                    if (roleplayStyle && roleplayThreeTrack) {
                        RoleplayTranscript(block.text, textColor, codeBg)
                    } else {
                        Text(
                            text = buildInlineMarkdownAnnotated(
                                text = block.text,
                                linkColor = primaryColor,
                                inlineCodeBg = codeBg,
                                roleplayStyle = roleplayStyle,
                                narrationColor = mutedColor,
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 23.5.sp),
                            color = textColor,
                        )
                    }
                }

                is AgentMdBlock.BulletItem -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 14).dp),
                    ) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = primaryColor,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                        Text(
                            text = buildInlineMarkdownAnnotated(
                                text = block.text,
                                linkColor = primaryColor,
                                inlineCodeBg = codeBg,
                                roleplayStyle = roleplayStyle,
                                narrationColor = mutedColor,
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is AgentMdBlock.OrderedItem -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 14).dp),
                    ) {
                        Text(
                            text = "${block.number}.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor,
                        )
                        Text(
                            text = buildInlineMarkdownAnnotated(
                                text = block.text,
                                linkColor = primaryColor,
                                inlineCodeBg = codeBg,
                                roleplayStyle = roleplayStyle,
                                narrationColor = mutedColor,
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is AgentMdBlock.Quote -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(primaryColor.copy(alpha = 0.75f)),
                            )
                            Text(
                                text = buildInlineMarkdownAnnotated(
                                    text = block.text,
                                    linkColor = primaryColor,
                                    inlineCodeBg = codeBg,
                                    roleplayStyle = roleplayStyle,
                                    narrationColor = mutedColor,
                                ),
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                color = mutedColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }

                is AgentMdBlock.CodeBlock -> {
                    var copied by remember(block.code) { mutableStateOf(false) }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.8f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                0.5.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                RoundedCornerShape(12.dp),
                            ),
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(horizontal = 12.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = block.language.ifBlank { "代码" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = mutedColor,
                                )
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", block.code)))
                                            copied = true
                                            delay(1500)
                                            copied = false
                                        }
                                    },
                                ) {
                                    AppIcon(if (copied) AppIcons.Check else AppIcons.Copy, null, Modifier.padding(end = 4.dp).size(15.dp))
                                    Text(if (copied) "已复制" else "复制代码", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Text(
                                text = block.code,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                ),
                                color = textColor,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp),
                            )
                        }
                    }
                }

                is AgentMdBlock.Table -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                0.5.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                RoundedCornerShape(10.dp),
                            ),
                    ) {
                        BoxWithConstraints {
                            val colors = MaterialTheme.colorScheme
                            val columns = block.headers.size
                            val spacing = 20.dp + 14.dp * (columns - 1)
                            val minColumn = ((maxWidth - spacing) / columns).coerceIn(84.dp, 180.dp)
                            val widths = remember(block, minColumn) {
                                block.headers.mapIndexed { index, title ->
                                    val longest = block.rows.maxOfOrNull { it.getOrNull(index).orEmpty().length } ?: 0
                                    (maxOf(title.length, longest) * 12).dp.coerceIn(minColumn, 180.dp)
                                }
                            }
                            val tableWidth = widths.fold(spacing) { total, width -> total + width }.coerceAtLeast(maxWidth)
                            val scroll = rememberScrollState()
                            Column(Modifier.horizontalScroll(scroll).width(tableWidth)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surfaceContainerHigh)
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    block.headers.forEachIndexed { index, header ->
                                        Text(
                                            text = buildInlineMarkdownAnnotated(
                                                text = header,
                                                linkColor = primaryColor,
                                                inlineCodeBg = codeBg,
                                                roleplayStyle = roleplayStyle,
                                                narrationColor = mutedColor,
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = textColor,
                                            modifier = Modifier.width(widths[index]),
                                        )
                                    }
                                }
                                block.rows.forEachIndexed { index, row ->
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    Row(
                                        modifier = Modifier.fillMaxWidth()
                                            .background(if (index % 2 != 0) colors.surfaceContainerHigh.copy(alpha = 0.36f) else Color.Transparent)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        block.headers.indices.forEach { colIdx ->
                                            val cell = row.getOrElse(colIdx) { "" }
                                            Text(
                                                text = buildInlineMarkdownAnnotated(
                                                    text = cell,
                                                    linkColor = primaryColor,
                                                    inlineCodeBg = codeBg,
                                                    roleplayStyle = roleplayStyle,
                                                    narrationColor = mutedColor,
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = textColor,
                                                modifier = Modifier.width(widths[colIdx]),
                                            )
                                        }
                                    }
                                }
                            }
                            Box(Modifier.matchParentSize().drawWithContent {
                                drawContent()
                                val fade = 12.dp.toPx()
                                if (scroll.canScrollBackward) {
                                    drawRect(
                                        Brush.horizontalGradient(listOf(colors.surfaceContainerHigh, Color.Transparent), endX = fade),
                                        size = Size(fade, size.height),
                                    )
                                }
                                if (scroll.canScrollForward) {
                                    drawRect(
                                        Brush.horizontalGradient(listOf(Color.Transparent, colors.surfaceContainerHigh), startX = size.width - fade, endX = size.width),
                                        topLeft = Offset(size.width - fade, 0f),
                                        size = Size(fade, size.height),
                                    )
                                }
                            })
                        }
                    }
                }
            }
        }
    }
}

private val INLINE_TOKEN_REGEX = Regex(
    """(`[^`\n]+?`|\*\*[^*\n]+?\*\*|~~[^~\n]+?~~|\[[^\]\n]+?\]\([^)\s\n]+?\)|https?://[^\s<>)\]]+|\*[^*\n]+?\*)""",
)

@Composable
private fun RoleplayTranscript(raw: String, textColor: Color, codeBg: Color) {
    val tokens = agentVisualTokens()
    val blocks = remember(raw) { parseRoleplayBlocks(raw) }
    val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 23.5.sp)
    for (block in blocks) {
        val text = buildInlineMarkdownAnnotated(block.text, tokens.colors.primary, codeBg)
        when (block.track) {
            RoleplayTrack.PLAIN -> Text(text, color = textColor, style = style)
            RoleplayTrack.NARRATION -> Text(
                text,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                color = tokens.narrationColor,
                style = style.copy(fontStyle = FontStyle.Italic),
            )
            RoleplayTrack.DIALOGUE -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(Modifier.fillMaxHeight().width(3.dp).background(tokens.dialogueStripeColor))
                Text(
                    text, Modifier.padding(start = 10.dp), color = textColor,
                    style = style.copy(fontWeight = FontWeight.Medium),
                )
            }
            RoleplayTrack.THOUGHT -> Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = tokens.thoughtSurfaceColor,
                border = BorderStroke(0.75.dp, tokens.thoughtBorderColor),
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(painterResource(AgentIcons.InnerThought), "内心", Modifier.padding(top = 4.dp).size(14.dp))
                    Text(text, Modifier.weight(1f), color = textColor, style = style)
                }
            }
        }
    }
}

internal fun buildInlineMarkdownAnnotated(
    text: String,
    linkColor: Color,
    inlineCodeBg: Color,
    roleplayStyle: Boolean = false,
    narrationColor: Color = Color.Unspecified,
): AnnotatedString = buildAnnotatedString {
    appendInlineMarkdown(
        text = text,
        linkColor = linkColor,
        inlineCodeBg = inlineCodeBg,
        roleplayStyle = roleplayStyle,
        narrationColor = narrationColor,
        depth = 0,
    )
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    linkColor: Color,
    inlineCodeBg: Color,
    roleplayStyle: Boolean,
    narrationColor: Color,
    depth: Int,
) {
    if (text.isEmpty()) return
    if (depth >= 4) {
        appendPlainSegment(text, roleplayStyle, narrationColor)
        return
    }
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            appendPlainSegment(text.substring(cursor, match.range.first), roleplayStyle, narrationColor)
        }
        val token = match.value
        when {
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = inlineCodeBg,
                        fontSize = 13.sp,
                    ),
                )
                append(token.substring(1, token.length - 1))
                pop()
            }
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                appendInlineMarkdown(
                    text = token.substring(2, token.length - 2),
                    linkColor = linkColor,
                    inlineCodeBg = inlineCodeBg,
                    roleplayStyle = roleplayStyle,
                    narrationColor = narrationColor,
                    depth = depth + 1,
                )
                pop()
            }
            token.startsWith("~~") && token.endsWith("~~") && token.length > 4 -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                appendInlineMarkdown(
                    text = token.substring(2, token.length - 2),
                    linkColor = linkColor,
                    inlineCodeBg = inlineCodeBg,
                    roleplayStyle = roleplayStyle,
                    narrationColor = narrationColor,
                    depth = depth + 1,
                )
                pop()
            }
            token.startsWith("[") -> {
                val closeBracket = token.indexOf("](")
                if (closeBracket > 0) {
                    val label = token.substring(1, closeBracket)
                    val url = token.substring(closeBracket + 2, token.length - 1)
                    if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
                        pushLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = linkColor,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                ),
                            ),
                        )
                        appendInlineMarkdown(
                            text = label,
                            linkColor = linkColor,
                            inlineCodeBg = inlineCodeBg,
                            roleplayStyle = false,
                            narrationColor = narrationColor,
                            depth = depth + 1,
                        )
                        pop()
                    } else {
                        append(label)
                    }
                } else {
                    appendPlainSegment(token, roleplayStyle, narrationColor)
                }
            }
            token.startsWith("http://", ignoreCase = true) || token.startsWith("https://", ignoreCase = true) -> {
                pushLink(
                    LinkAnnotation.Url(
                        url = token,
                        styles = TextLinkStyles(
                            style = SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline,
                            ),
                        ),
                    ),
                )
                append(token)
                pop()
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                val inner = token.substring(1, token.length - 1)
                val style = if (roleplayStyle && narrationColor != Color.Unspecified) {
                    SpanStyle(color = narrationColor, fontStyle = FontStyle.Italic)
                } else {
                    SpanStyle(fontStyle = FontStyle.Italic)
                }
                pushStyle(style)
                if (roleplayStyle) {
                    append("（")
                    append(inner.trim())
                    append("）")
                } else {
                    appendInlineMarkdown(
                        text = inner,
                        linkColor = linkColor,
                        inlineCodeBg = inlineCodeBg,
                        roleplayStyle = false,
                        narrationColor = narrationColor,
                        depth = depth + 1,
                    )
                }
                pop()
            }
            else -> appendPlainSegment(token, roleplayStyle, narrationColor)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        appendPlainSegment(text.substring(cursor), roleplayStyle, narrationColor)
    }
}

private fun AnnotatedString.Builder.appendPlainSegment(
    segment: String,
    roleplayStyle: Boolean,
    narrationColor: Color,
) {
    if (!roleplayStyle || segment.isEmpty()) {
        append(segment)
        return
    }
    var i = 0
    val n = segment.length
    while (i < n) {
        val ch = segment[i]
        val closingQuote = when (ch) {
            '“' -> '”'
            '「' -> '」'
            '『' -> '』'
            else -> null
        }
        if (closingQuote != null) {
            val closeIdx = segment.indexOf(closingQuote, i + 1)
            if (closeIdx != -1) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Medium))
                append(segment.substring(i, closeIdx + 1))
                pop()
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
            val closeIdx = segment.indexOf(closingParen, i + 1)
            if (closeIdx != -1) {
                val style = if (narrationColor != Color.Unspecified) {
                    SpanStyle(color = narrationColor, fontStyle = FontStyle.Italic)
                } else {
                    SpanStyle(fontStyle = FontStyle.Italic)
                }
                pushStyle(style)
                append(segment.substring(i, closeIdx + 1))
                pop()
                i = closeIdx + 1
                continue
            }
        }
        append(ch)
        i += 1
    }
}
