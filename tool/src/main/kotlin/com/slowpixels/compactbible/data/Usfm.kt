package com.slowpixels.compactbible.data

/**
 * One book of a translation, read from USFM (the format eBible.org and most Bible societies publish in): its names,
 * and its chapters as headings and paragraphs of verses, with footnotes.
 */
class BookText(val code: String, val name: String, val longName: String, val chapters: List<Chapter>)

class Chapter(val number: Int, val blocks: List<Block>, val notes: List<Footnote>) {
    /** Each verse's words alone, for search, sharing and the verse of the day. */
    val verses: Map<Int, String> by lazy {
        val out = sortedMapOf<Int, StringBuilder>()
        var v = 0
        for (b in blocks) if (b is Block.Para) {
            for (s in b.spans) when (s) {
                is Span.Verse -> v = s.number
                is Span.Text -> if (v > 0) out.getOrPut(v) { StringBuilder() }.append(s.text)
                else -> Unit
            }
            // A verse running on into the next line of poetry.
            if (v > 0) out[v]?.append(' ')
        }
        out.mapValues { (_, sb) -> sb.toString().collapse().trim() }.filterValues { it.isNotEmpty() }
    }
    val lastVerse get() = verses.keys.maxOrNull() ?: 0
}

class Footnote(val verse: Int, val text: String)

sealed interface Block {
    /** [kind]: a section heading, a major one, a Psalm's title, a parallel passage, a speaker or an acrostic letter. */
    data class Heading(val text: String, val kind: HeadingKind) : Block
    data class Para(val kind: ParaKind, val spans: List<Span>) : Block
}

enum class HeadingKind { Section, Major, Title, Parallel, Speaker }

/** How a paragraph sits: prose, a continuation with no indent, poetry at three depths, a list, centred, a blank. */
enum class ParaKind { Prose, Flush, Poetry1, Poetry2, Poetry3, List1, List2, Indent, Center, Right, Blank }

sealed interface Span {
    data class Verse(val number: Int, val label: String) : Span
    /** [jesus] marks Jesus' words; [added] words the translators supplied (KJV's italics); [lord] the divine name. */
    data class Text(val text: String, val jesus: Boolean = false, val added: Boolean = false, val lord: Boolean = false,
                    val selah: Boolean = false) : Span
    /** The [index]th footnote of the chapter. */
    data class Note(val index: Int) : Span
}

/** Runs of spaces, tabs and line breaks as one space (by hand: a Regex makes a native copy of the text on Android). */
fun String.collapse(): String {
    val sb = StringBuilder(length)
    var space = false
    for (ch in this) {
        if (ch == ' ' || ch == '\n' || ch == '\t' || ch == '\r') { if (!space) sb.append(' '); space = true }
        else { sb.append(ch); space = false }
    }
    return sb.toString()
}

object Usfm {

    private val paraKinds = mapOf(
        "p" to ParaKind.Prose, "pmo" to ParaKind.Prose, "pm" to ParaKind.Prose, "pmc" to ParaKind.Prose, "po" to ParaKind.Prose,
        "m" to ParaKind.Flush, "nb" to ParaKind.Flush, "mi" to ParaKind.Indent, "cls" to ParaKind.Flush,
        "pi" to ParaKind.Indent, "pi1" to ParaKind.Indent, "pi2" to ParaKind.Indent, "pi3" to ParaKind.Indent, "ph" to ParaKind.Indent,
        "q" to ParaKind.Poetry1, "q1" to ParaKind.Poetry1, "q2" to ParaKind.Poetry2, "q3" to ParaKind.Poetry3, "q4" to ParaKind.Poetry3,
        "qm" to ParaKind.Poetry1, "qm1" to ParaKind.Poetry1, "qm2" to ParaKind.Poetry2, "qc" to ParaKind.Center, "qr" to ParaKind.Right,
        "li" to ParaKind.List1, "li1" to ParaKind.List1, "li2" to ParaKind.List2, "li3" to ParaKind.List2, "li4" to ParaKind.List2,
        "pc" to ParaKind.Center, "pr" to ParaKind.Right, "pmr" to ParaKind.Right, "b" to ParaKind.Blank, "ib" to ParaKind.Blank,
    )
    private val headingKinds = mapOf(
        "s" to HeadingKind.Section, "s1" to HeadingKind.Section, "s2" to HeadingKind.Section, "s3" to HeadingKind.Section,
        "s4" to HeadingKind.Section, "sr" to HeadingKind.Parallel, "r" to HeadingKind.Parallel, "mr" to HeadingKind.Parallel,
        "ms" to HeadingKind.Major, "ms1" to HeadingKind.Major, "ms2" to HeadingKind.Major, "ms3" to HeadingKind.Major,
        "d" to HeadingKind.Title, "sp" to HeadingKind.Speaker, "qa" to HeadingKind.Speaker, "cd" to HeadingKind.Title,
    )
    /** Whole lines that aren't Bible text: book titles, introductions, comments. */
    private val skipLines = setOf("id", "ide", "rem", "sts", "usfm", "toc3", "mt", "mt1", "mt2", "mt3", "mt4", "mte", "mte1", "mte2",
        "imt", "imt1", "imt2", "is", "is1", "is2", "ip", "ipi", "im", "imi", "ipq", "imq", "ipr", "iq", "iq1", "iq2", "ili", "ili1", "ili2",
        "iot", "io", "io1", "io2", "io3", "ior", "iex", "imte", "ie", "cl", "cp", "ca", "periph", "toc1", "toc2", "h", "restore")

    fun parse(text: String, fallbackCode: String = ""): BookText {
        var code = fallbackCode
        var name = ""
        var longName = ""
        var toc2 = ""
        val chapters = mutableListOf<Chapter>()

        // The chapter being read.
        var number = 0
        var blocks = mutableListOf<Block>()
        var notes = mutableListOf<Footnote>()
        var verse = 0
        var spans: MutableList<Span>? = null
        var kind = ParaKind.Prose
        // A heading or a skipped line being read, until the next line marker.
        var heading: Pair<HeadingKind, StringBuilder>? = null
        var skipping: String? = null
        val skipText = StringBuilder()
        // Inside a footnote (collecting it) or a cross reference (dropping it).
        var note: StringBuilder? = null
        var inNoteRef = false
        var inCross = false
        // Character styles open now.
        var jesus = false; var added = false; var lord = false; var selah = false
        // Waiting for the number after \c or \v.
        var wantChapter = false
        var wantVerse = false

        // The words being read in the current style, kept in one buffer until the style changes or a verse number or
        // note comes: each word is its own piece of markup, and joining strings word by word copied whole paragraphs.
        val run = StringBuilder()
        var runStyle = 0
        fun style() = (if (jesus) 1 else 0) or (if (added) 2 else 0) or (if (lord) 4 else 0) or (if (selah) 8 else 0)
        fun flush() {
            if (run.isEmpty()) return
            val st = runStyle
            spans?.add(Span.Text(run.toString(), st and 1 != 0, st and 2 != 0, st and 4 != 0, st and 8 != 0))
            run.setLength(0)
        }
        fun endPara() {
            flush()
            spans?.let { s ->
                trimEnds(s)
                if (s.isNotEmpty() || kind == ParaKind.Blank) blocks += Block.Para(kind, s.toList())
            }
            spans = null
        }
        fun endHeading() {
            heading?.let { (k, sb) ->
                val t = sb.toString().collapse().trim()
                if (t.isNotEmpty() && number > 0) blocks += Block.Heading(t, k)
            }
            heading = null
        }
        fun endSkip() {
            val t = skipText.toString().collapse().trim()
            when (skipping) {
                "h" -> name = t
                "toc1" -> longName = t
                "toc2" -> toc2 = t
                "id" -> if (t.length >= 3) code = t.substring(0, 3).uppercase()
            }
            skipping = null
            skipText.clear()
        }
        fun endChapter() {
            endPara(); endHeading()
            if (number > 0) chapters += Chapter(number, blocks.toList(), notes.toList())
            blocks = mutableListOf(); notes = mutableListOf()
            verse = 0
        }
        fun paraSpans(): MutableList<Span> = spans ?: mutableListOf<Span>().also { spans = it; kind = ParaKind.Prose }
        fun addSpan(x: Span) { val s = paraSpans(); flush(); s += x }
        fun addText(raw: String) {
            if (raw.isEmpty()) return
            // Word attributes: "word|strong=\"G1234\"" keeps only "word". The KJV's ¶ paragraph signs aren't shown.
            val t = raw.substringBefore('|').replace("¶ ", "").replace("¶", "")
            when {
                inCross -> Unit
                note != null -> if (!inNoteRef) note!!.append(t)
                skipping != null -> skipText.append(t)
                heading != null -> heading!!.second.append(t)
                number == 0 -> Unit
                else -> {
                    val s = paraSpans()
                    if (style() != runStyle) { flush(); runStyle = style() }
                    // One space between words, however the markup around them was spaced.
                    val afterSpace = if (run.isNotEmpty()) run[run.length - 1] == ' '
                        else s.lastOrNull().let { last -> last == null || last is Span.Verse || (last is Span.Text && last.text.endsWith(' ')) }
                    val t = if (afterSpace) t.trimStart(' ', '\n', '\t') else t
                    if (t.isEmpty()) return
                    run.append(t)
                }
            }
        }

        // Read by hand, not with Regex.findAll: on Android each match of findAll makes a new native (ICU) matcher
        // holding its own copy of the whole book, and a book has tens of thousands of markers.
        var pos = 0
        val n = text.length
        var i = 0
        while (i <= n) {
            // The next marker (\tag, \tag*, \+tag) or line break, or the end.
            var at = i
            while (at < n && text[at] != '\\' && text[at] != '\n') at++
            if (at < n && text[at] == '\\') {
                var e = at + 1
                if (e < n && text[e] == '+') e++
                val nameStart = e
                while (e < n && text[e] in 'a'..'z') e++
                while (e < n && text[e] in '0'..'9') e++
                if (e == nameStart) { i = at + 1; continue } // a lone backslash: just text
            }
            var chunk = text.substring(pos, at)
            if (wantChapter) {
                val d = digits(chunk)
                if (d != null) { number = d.first; chunk = chunk.substring(d.second) }
                wantChapter = false
            }
            if (wantVerse) {
                val d = digits(chunk)
                if (d != null) {
                    verse = d.first
                    // A verse that's two joined ("1-2") shows as one.
                    var e = d.second
                    var label = verse.toString()
                    while (e < chunk.length && chunk[e] in 'a'..'z') e++
                    if (e < chunk.length && (chunk[e] == '-' || chunk[e] == '–')) {
                        val d2 = digits(chunk.substring(e + 1))
                        if (d2 != null) { label = "$verse-${d2.first}"; e += 1 + d2.second }
                        while (e < chunk.length && chunk[e] in 'a'..'z') e++
                    }
                    if (e < chunk.length && chunk[e] == ' ') e++
                    addSpan(Span.Verse(verse, label))
                    chunk = chunk.substring(e)
                }
                wantVerse = false
            }
            addText(chunk)
            if (at >= n) break
            if (text[at] == '\n') {
                pos = at + 1; i = pos
                // A line break is a space inside running text; a skipped line or heading ends with its line.
                if (skipping != null) endSkip()
                if (heading != null) endHeading()
                addText(" ")
                continue
            }
            var e = at + 1
            if (text[e] == '+') e++
            while (e < n && (text[e] in 'a'..'z' || text[e] in '0'..'9')) e++
            val tag = text.substring(at + 1, e)
            val closing = e < n && text[e] == '*'
            if (closing) e++
            // An opening marker takes the one space after it; a closing one leaves it, as it belongs to the text.
            else if (e < n && (text[e] == ' ' || text[e] == '\t')) e++
            pos = e; i = e
            val bare = tag.removePrefix("+")
            when {
                bare == "c" -> { endChapter(); wantChapter = true }
                bare == "v" -> { endHeading(); wantVerse = true }
                bare == "f" || bare == "fe" -> if (closing) {
                    note?.let { n ->
                        val t = n.toString().collapse().trim().removePrefix("+").removePrefix("-").trim()
                        if (t.isNotEmpty() && number > 0) { notes += Footnote(verse, t); addSpan(Span.Note(notes.size - 1)) }
                    }
                    note = null; inNoteRef = false
                } else { note = StringBuilder(); inNoteRef = true }
                bare == "x" || bare == "ef" || bare == "ex" -> inCross = !closing
                note != null -> when (bare) {
                    // Inside a footnote: \fr is its own reference (dropped), the rest is the note.
                    "fr", "xo" -> inNoteRef = !closing
                    else -> inNoteRef = false
                }
                bare == "wj" -> jesus = !closing
                bare == "add" -> added = !closing
                bare == "nd" -> lord = !closing
                bare == "qs" -> selah = !closing
                closing -> Unit // the end of any other character style
                paraKinds.containsKey(bare) -> {
                    if (skipping != null) endSkip()
                    endPara(); endHeading()
                    if (number > 0) { spans = mutableListOf(); kind = paraKinds.getValue(bare) }
                }
                headingKinds.containsKey(bare) -> {
                    if (skipping != null) endSkip()
                    endPara(); endHeading()
                    heading = headingKinds.getValue(bare) to StringBuilder()
                }
                skipLines.contains(bare) || bare.startsWith("toc") || bare.startsWith("mt") || bare.startsWith("i") && bare.length <= 4 && number == 0 -> {
                    if (skipping != null) endSkip()
                    endHeading()
                    skipping = bare
                }
                else -> Unit // \w, \k, \bk, \tl, \it, \bd, \em, \sc, \pn… are plain words here
            }
        }
        if (skipping != null) endSkip()
        endChapter()
        val short = name.ifEmpty { toc2 }.ifEmpty { longName }.ifEmpty { Canon.name(code) }
        return BookText(code, short, longName.ifEmpty { short }, chapters)
    }

    /** The number at the start of [s] (after spaces) and where it ends, or null. */
    private fun digits(s: String): Pair<Int, Int>? {
        var i = 0
        while (i < s.length && s[i].isWhitespace()) i++
        val start = i
        while (i < s.length && s[i] in '0'..'9') i++
        if (i == start) return null
        return s.substring(start, i).toIntOrNull()?.let { it to i }
    }

    /** Spaces at a paragraph's start and end don't show. */
    private fun trimEnds(s: MutableList<Span>) {
        while (true) {
            val i = s.indexOfFirst { it is Span.Text }
            if (i < 0) break
            val t = s[i] as Span.Text
            val trimmed = t.text.trimStart()
            if (trimmed.isEmpty() && s.subList(0, i).none { it is Span.Text }) { s.removeAt(i); continue }
            if (s.subList(0, i).none { it is Span.Text }) s[i] = t.copy(text = trimmed)
            break
        }
        while (true) {
            val i = s.indexOfLast { it is Span.Text }
            if (i < 0) break
            val t = s[i] as Span.Text
            val trimmed = t.text.trimEnd()
            if (trimmed.isEmpty()) { s.removeAt(i); continue }
            s[i] = t.copy(text = trimmed)
            break
        }
        // Runs of spaces inside become one.
        for (i in s.indices) (s[i] as? Span.Text)?.let { t -> s[i] = t.copy(text = t.text.collapse()) }
    }
}
