package com.animeow.app.ui.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.util.TypedValue
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.withSave
import com.animeow.app.data.reader.ReaderSettings
import java.text.Bidi
import kotlin.math.roundToInt

internal fun containsCjkText(text: String): Boolean =
    text.codePoints().anyMatch {
        when (Character.UnicodeScript.of(it)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL -> true
            else -> false
        }
    }

@Composable
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
internal fun CharacterJustifiedReaderParagraph(text: String, settings: ReaderSettings, indent: Boolean) {
    val typography = MaterialTheme.typography.bodyLarge
    val typeface by LocalFontFamilyResolver.current.resolve(
        fontFamily = LocalReaderFontFamily.current ?: typography.fontFamily,
        fontWeight = FontWeight.Normal,
    )
    val density = LocalDensity.current
    val fontPx = with(density) { settings.fontSizeSp.sp.toPx() }
    val lineHeightPx = with(density) { (settings.fontSizeSp * settings.lineHeightMultiplier).sp.roundToPx() }
    val letterSpacing = with(density) {
        when {
            typography.letterSpacing.isSp -> typography.letterSpacing.toPx() / fontPx
            typography.letterSpacing.isEm -> typography.letterSpacing.value
            else -> 0f
        }
    }
    val indentPx = if (indent) (2 * fontPx).roundToInt() else 0
    val paragraph = remember(text, indentPx) {
        if (indentPx == 0) text else SpannableString(text).apply {
            setSpan(LeadingMarginSpan.Standard(indentPx, 0), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { context ->
            ReaderParagraphTextView(context).apply {
                includeFontPadding = false
                breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
                hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
                justificationMode = LineBreaker.JUSTIFICATION_MODE_INTER_CHARACTER
            }
        },
        onReset = {},
        update = { view ->
            view.typeface = typeface as Typeface
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, fontPx)
            view.setLineHeight(lineHeightPx)
            view.letterSpacing = letterSpacing
            view.setTextColor(settings.theme.textColor.toArgb())
            if (view.text != paragraph) view.text = paragraph
        },
    )
}

/** Keep native wrapping and accessibility, then even out soft-wrapped lines that still have a spare character cell. */
private class ReaderParagraphTextView(context: Context) : TextView(context) {
    private data class SpacedLine(val text: String, val left: Float, val paint: TextPaint)

    private var measuredLayout: Layout? = null
    private var spacedLines: List<SpacedLine?> = emptyList()

    override fun onDraw(canvas: Canvas) {
        val textLayout = layout
        if (textLayout == null) {
            super.onDraw(canvas)
            return
        }
        if (textLayout !== measuredLayout) {
            measuredLayout = textLayout
            spacedLines = measureSpacedLines(textLayout)
        }
        if (spacedLines.none { it != null }) {
            super.onDraw(canvas)
            return
        }
        canvas.withSave {
            translate(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat())
            spacedLines.forEachIndexed { index, line ->
                if (line != null) {
                    line.paint.color = currentTextColor
                    drawText(line.text, line.left, textLayout.getLineBaseline(index).toFloat(), line.paint)
                } else {
                    withSave {
                        clipRect(0, textLayout.getLineTop(index), textLayout.width, textLayout.getLineBottom(index))
                        textLayout.draw(this)
                    }
                }
            }
        }
    }

    private fun measureSpacedLines(textLayout: Layout): List<SpacedLine?> {
        val chars = textLayout.text.toString()
        if (chars.contains('\t') || Bidi.requiresBidi(chars.toCharArray(), 0, chars.length)) return emptyList()
        return List(textLayout.lineCount) { line ->
            val end = textLayout.getLineEnd(line)
            if (end >= chars.length || end <= 0 || chars[end - 1] == '\n') return@List null
            val lineText = chars.substring(textLayout.getLineStart(line), textLayout.getLineVisibleEnd(line))
            val left = textLayout.getParagraphLeft(line).toFloat()
            val available = textLayout.width - left
            val drawPaint = TextPaint(textLayout.paint)
            val width = drawPaint.measureText(lineText)
            val gap = available - width
            if (gap <= 1f || gap > drawPaint.textSize * 1.5f) return@List null
            val base = drawPaint.letterSpacing
            drawPaint.letterSpacing = base + 0.1f
            val extraWidth = drawPaint.measureText(lineText) - width
            if (extraWidth < 1f) return@List null
            drawPaint.letterSpacing = base + (0.1f * gap / extraWidth).coerceAtMost(0.12f)
            SpacedLine(lineText, left, drawPaint)
        }
    }
}
