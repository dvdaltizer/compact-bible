package com.slowpixels.compactbible.read

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.slowpixels.compactbible.data.Block
import com.slowpixels.compactbible.data.Chapter
import com.slowpixels.compactbible.data.HeadingKind
import com.slowpixels.compactbible.data.ParaKind
import com.slowpixels.compactbible.data.Span

/**
 * How the text is set: the reader's font, size and line spacing, and LightOS's two inks: [ink] for the words, [faint]
 * for verse numbers, footnote letters and the small headings.
 */
data class TextLook(
    val family: FontFamily, val size: Float, val spacing: Float, val jesusBold: Boolean,
    val ink: Color, val faint: Color,
)

/**
 * A chapter laid out at one width, block by block, for the reader's scrolling list: where each heading and paragraph
 * sits, and where each verse's words are, for tapping, marks and reading along.
 */
class ChapterLayout(
    val blocks: List<Laid>,
    /** Each verse's pieces: (block, start, end) in that block's text. A verse of poetry runs over several blocks. */
    val verses: Map<Int, List<Piece>>,
) {
    class Laid(val layout: TextLayoutResult, val top: Float, val heading: Boolean) {
        val bottom get() = top + layout.size.height
    }
    data class Piece(val block: Int, val start: Int, val end: Int)
    /** A line of text: where it sits, and how far down the chapter. */
    class Line(val block: Int, val line: Int, val top: Float, val bottom: Float, val left: Float, val right: Float, val baseline: Float)

    /** How tall block [i] is in the list: down to where the next one starts, gap included. */
    fun height(i: Int): Float = if (i + 1 < blocks.size) blocks[i + 1].top - blocks[i].top else blocks[i].layout.size.height.toFloat()

    /** The whole chapter's height, for the scroll bar. */
    val total: Float get() = blocks.lastOrNull()?.bottom ?: 0f

    /** Where [verse] starts: its block, and how far down that block. */
    fun place(verse: Int): Pair<Int, Int> {
        val p = verses[verse]?.firstOrNull() ?: return 0 to 0
        val b = blocks[p.block]
        return p.block to b.layout.getLineTop(b.layout.getLineForOffset(p.start)).toInt()
    }

    /** The verse at the top of the screen, [y] down the chapter: the first that starts there or below. */
    fun verseAt(y: Float): Int {
        val starts = verses.keys.map { it to yOf(it) }
        return starts.filter { it.second >= y - 1f }.minByOrNull { it.first }?.first ?: verses.keys.maxOrNull() ?: 1
    }

    private fun yOf(v: Int): Float {
        val p = verses[v]!!.first()
        val b = blocks[p.block]
        return b.top + b.layout.getLineTop(b.layout.getLineForOffset(p.start))
    }

    private val lineCache = HashMap<Int, List<Line>>()

    /**
     * The lines of [verse], each from its first letter to its last. Measured from the letters themselves: a line's own
     * edges include indents and the space a wrapped line ends in, which left marks running on past the words.
     */
    fun lines(verse: Int): List<Line> = synchronized(lineCache) {
        lineCache.getOrPut(verse) {
            val out = mutableListOf<Line>()
            for (p in verses[verse] ?: emptyList()) {
                val b = blocks[p.block]
                val l = b.layout
                val text = l.layoutInput.text.text
                for (i in l.getLineForOffset(p.start)..l.getLineForOffset(maxOf(p.start, p.end - 1))) {
                    var from = maxOf(p.start, l.getLineStart(i))
                    var to = minOf(p.end, l.getLineEnd(i), text.length)
                    while (from < to && text[from].isWhitespace()) from++
                    while (to > from && text[to - 1].isWhitespace()) to--
                    if (from >= to) continue
                    out += Line(p.block, i, b.top + l.getLineTop(i), b.top + l.getLineBottom(i), l.getBoundingBox(from).left,
                        l.getBoundingBox(to - 1).right, b.top + l.getLineBaseline(i))
                }
            }
            out
        }
    }

    /** What's at [at] (x in the text column, y down the chapter): a footnote's index, or a verse. */
    sealed interface Hit { data class Note(val index: Int) : Hit; data class Verse(val number: Int) : Hit }

    fun hit(at: Offset): Hit? {
        val i = blocks.indexOfFirst { at.y >= it.top && at.y < it.bottom }
        if (i < 0) return null
        val b = blocks[i]
        val local = Offset(at.x, at.y - b.top)
        val off = b.layout.getOffsetForPosition(local)
        b.layout.layoutInput.text.getStringAnnotations(NOTE, maxOf(0, off - 2), off + 2).firstOrNull()?.let {
            return Hit.Note(it.item.toInt())
        }
        for ((v, pieces) in verses) for (p in pieces) if (p.block == i && off >= p.start && off <= p.end) return Hit.Verse(v)
        return null
    }

    companion object {
        const val NOTE = "note"

        fun noteMark(i: Int): String {
            var n = i
            val sb = StringBuilder()
            do { sb.insert(0, 'a' + n % 26); n = n / 26 - 1 } while (n >= 0)
            return sb.toString()
        }

        /**
         * Lays [chapter] out [width] px wide (the text column). [number] is shown big and thin at the top, as LightOS
         * sets its clock, and [title] (the book's name) small above it.
         */
        fun make(measurer: TextMeasurer, density: Density, chapter: Chapter, number: String, title: String, look: TextLook, width: Int): ChapterLayout {
            val size = look.size
            val lineH = size * look.spacing
            val base = TextStyle(fontFamily = look.family, fontSize = size.sp, lineHeight = lineH.sp, color = look.ink,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
            val linePx = with(density) { lineH.sp.toPx() }
            // Small headings in spaced capitals, as LightOS heads its lists.
            val caps = base.copy(fontSize = (size * 0.78f).sp, letterSpacing = 0.08.em, fontWeight = FontWeight.Medium)

            class Pending(val text: AnnotatedString, val style: TextStyle, val gap: Float, val heading: Boolean, val ranges: List<Triple<Int, Int, Int>>)
            val pending = mutableListOf<Pending>()
            pending += Pending(AnnotatedString(title.uppercase()), caps.copy(color = look.faint), 0f, true, emptyList())
            // The chapter's number, big and thin.
            pending += Pending(AnnotatedString(number), base.copy(fontSize = (size * 3f).sp, lineHeight = (size * 3.3f).sp,
                fontWeight = FontWeight.Light), linePx * 0.1f, true, emptyList())

            var verse = 0
            var gapNext = linePx * 0.3f
            var lastKind: ParaKind? = null
            for (block in chapter.blocks) when (block) {
                is Block.Heading -> {
                    val (style, gap) = when (block.kind) {
                        HeadingKind.Section -> caps to linePx * 0.9f
                        HeadingKind.Major -> caps.copy(textAlign = TextAlign.Center) to linePx
                        HeadingKind.Title -> base.copy(fontStyle = FontStyle.Italic, fontSize = (size * 0.9f).sp, color = look.faint) to linePx * 0.3f
                        HeadingKind.Parallel -> base.copy(fontStyle = FontStyle.Italic, fontSize = (size * 0.8f).sp, color = look.faint) to 0f
                        HeadingKind.Speaker -> caps.copy(color = look.faint) to linePx * 0.4f
                    }
                    val text = if (block.kind == HeadingKind.Section || block.kind == HeadingKind.Major || block.kind == HeadingKind.Speaker)
                        block.text.uppercase() else block.text
                    pending += Pending(AnnotatedString(text), style, maxOf(gap, gapNext), true, emptyList())
                    gapNext = 0f
                    lastKind = null
                }
                is Block.Para -> {
                    if (block.kind == ParaKind.Blank) { gapNext = linePx * 0.5f; continue }
                    val ranges = mutableListOf<Triple<Int, Int, Int>>()
                    var segStart = 0
                    // Whether the text so far ends in a space (cheaper than reading the whole text back each verse).
                    var endsSpace = false
                    val text = buildAnnotatedString {
                        for (s in block.spans) when (s) {
                            is Span.Verse -> {
                                if (verse > 0 && length > segStart) ranges += Triple(verse, segStart, length)
                                verse = s.number
                                segStart = length
                                // A space before the number, unless it starts the line.
                                if (length > 0 && !endsSpace) append(' ')
                                withStyle(SpanStyle(fontSize = 0.6.em, color = look.faint, baselineShift = BaselineShift(0.4f))) { append(s.label) }
                                // A narrow space that doesn't break, so a number never ends a line apart from its verse.
                                append(' ')
                                endsSpace = false
                            }
                            is Span.Text -> {
                                val t = if (s.lord) s.text.uppercase() else s.text
                                var style = when {
                                    s.lord -> SpanStyle(fontSize = 0.82.em, letterSpacing = 0.04.em)
                                    s.added || s.selah -> SpanStyle(fontStyle = FontStyle.Italic)
                                    else -> null
                                }
                                if (s.jesus && look.jesusBold) style = (style ?: SpanStyle()).merge(SpanStyle(fontWeight = FontWeight.Bold))
                                if (style != null) withStyle(style) { append(t) } else append(t)
                                if (t.isNotEmpty()) endsSpace = t.last() == ' '
                            }
                            is Span.Note -> {
                                pushStringAnnotation(NOTE, s.index.toString())
                                withStyle(SpanStyle(fontSize = 0.6.em, fontStyle = FontStyle.Italic, color = look.faint, baselineShift = BaselineShift(0.4f))) {
                                    append(noteMark(s.index))
                                }
                                pop()
                                endsSpace = false
                            }
                        }
                    }
                    if (verse > 0 && text.length > segStart) ranges += Triple(verse, segStart, text.length)
                    val poetry = block.kind in POETRY
                    val (first, rest) = when (block.kind) {
                        ParaKind.Prose -> 1.2f to 0f
                        ParaKind.Poetry1, ParaKind.List1 -> 0.6f to 2f
                        ParaKind.Poetry2, ParaKind.List2 -> 1.8f to 3f
                        ParaKind.Poetry3 -> 2.6f to 3.6f
                        ParaKind.Indent -> 1.2f to 1.2f
                        else -> 0f to 0f
                    }
                    val align = when (block.kind) { ParaKind.Center -> TextAlign.Center; ParaKind.Right -> TextAlign.End; else -> TextAlign.Start }
                    val lastPoetry = lastKind?.let { it in POETRY } == true
                    val gap = when {
                        lastKind == null -> gapNext
                        poetry && lastPoetry -> gapNext
                        else -> maxOf(gapNext, linePx * 0.35f)
                    }
                    pending += Pending(text, base.copy(textIndent = TextIndent(first.em, rest.em), textAlign = align), gap, false, ranges)
                    gapNext = 0f
                    lastKind = block.kind
                }
            }

            // Measure, stacking each block under the last.
            val laid = mutableListOf<Laid>()
            val verses = sortedMapOf<Int, MutableList<Piece>>()
            var y = 0f
            for ((i, p) in pending.withIndex()) {
                if (laid.isNotEmpty()) y += p.gap
                val layout = measurer.measure(p.text, p.style, constraints = Constraints.fixedWidth(width.coerceAtLeast(1)))
                laid += Laid(layout, y, p.heading)
                for ((v, s, e) in p.ranges) verses.getOrPut(v) { mutableListOf() } += Piece(i, s, e)
                y += layout.size.height
            }

            return ChapterLayout(laid, verses)
        }

        private val POETRY = setOf(ParaKind.Poetry1, ParaKind.Poetry2, ParaKind.Poetry3, ParaKind.List1, ParaKind.List2)
    }
}
