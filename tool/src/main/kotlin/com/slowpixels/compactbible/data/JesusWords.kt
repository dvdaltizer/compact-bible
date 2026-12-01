package com.slowpixels.compactbible.data


/**
 * Where Jesus speaks, for translations that don't mark it themselves (the BSB doesn't; the KJV and WEB do). Taken from
 * the WEB's marks (assets/jesus_words.txt, see scripts/prepare_assets.py): whole verses, or which quotations of a verse.
 * Verse numbers line up across translations; where a translation has no quotation marks, only whole verses show.
 */
object JesusWords {
    /** [quotes] null is the whole verse; else which quotations, of [count] in the WEB. */
    class Mark(val quotes: Set<Int>?, val count: Int)

    var assets: Assets? = null
    private val all: Map<String, Map<Int, Mark>> by lazy {
        runCatching { parse(assets!!("jesus_words.txt").toString(Charsets.UTF_8)) }.getOrDefault(emptyMap())
    }

    fun parse(text: String): Map<String, Map<Int, Mark>> = text.lineSequence().filter { '\t' in it }.associate { line ->
        val (key, rest) = line.split('\t')
        key to rest.split(' ').associate { item ->
            if (':' !in item) item.toInt() to Mark(null, 0)
            else {
                val (v, q) = item.split(':')
                val (list, count) = q.split('/')
                v.toInt() to Mark(list.split(',').map { it.toInt() }.toSet(), count.toInt())
            }
        }
    }

    /** [book] with Jesus' words marked, unless it marks them itself. */
    fun mark(book: BookText): BookText {
        if (Canon.book(book.code)?.testament != Canon.Testament.New) return book
        if (book.chapters.any { c -> c.blocks.any { b -> b is Block.Para && b.spans.any { it is Span.Text && it.jesus } } }) return book
        return BookText(book.code, book.name, book.longName, book.chapters.map { c ->
            all["${book.code} ${c.number}"]?.let { mark(c, it) } ?: c
        })
    }

    fun mark(c: Chapter, marks: Map<Int, Mark>): Chapter {
        // First, how many quotations each verse has here.
        val counts = HashMap<Int, Int>()
        walk(c) { verse, _, _, opened -> if (opened) counts[verse] = (counts[verse] ?: 0) + 1 }
        // Then each character: is it his?
        val blocks = ArrayList<Block>(c.blocks.size)
        var verse = 0
        var inQuote = false
        var seg = -1
        var next = 0
        for (b in c.blocks) {
            if (b !is Block.Para) { blocks += b; continue }
            val spans = ArrayList<Span>(b.spans.size)
            for (s in b.spans) when (s) {
                is Span.Verse -> { verse = s.number; next = 0; seg = -1; if (inQuote) { seg = 0; next = 1 }; spans += s }
                is Span.Text -> {
                    val run = StringBuilder()
                    var runMine = false
                    fun flush() { if (run.isNotEmpty()) { spans += s.copy(text = run.toString(), jesus = runMine); run.setLength(0) } }
                    for (ch in s.text) {
                        if (ch == '“' && !inQuote) { inQuote = true; seg = next++ }
                        val m = marks[verse]
                        // A whole verse in the WEB may have narration here ("So Jesus told them,"): where this translation
                        // has quotation marks, only the quotation counts.
                        val mine = m != null && (if (m.quotes == null) inQuote || (counts[verse] ?: 0) == 0
                            else inQuote && (m.count != counts[verse] || seg in m.quotes))
                        if (mine != runMine) { flush(); runMine = mine }
                        run.append(ch)
                        if (ch == '”') inQuote = false
                    }
                    flush()
                }
                else -> spans += s
            }
            blocks += Block.Para(b.kind, spans)
        }
        return Chapter(c.number, blocks, c.notes)
    }

    /** Goes through the chapter's quotation marks; a quotation carried into a verse counts as opening there. */
    private fun walk(c: Chapter, on: (verse: Int, seg: Int, ch: Char, opened: Boolean) -> Unit) {
        var verse = 0
        var inQuote = false
        for (b in c.blocks) if (b is Block.Para) for (s in b.spans) when (s) {
            is Span.Verse -> { verse = s.number; if (inQuote) on(verse, 0, ' ', true) }
            is Span.Text -> for (ch in s.text) {
                if (ch == '“' && !inQuote) { inQuote = true; on(verse, 0, ch, true) }
                if (ch == '”') inQuote = false
            }
            else -> Unit
        }
    }
}
