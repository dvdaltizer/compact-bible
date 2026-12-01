package com.slowpixels.compactbible.data

/**
 * The online services send their Bible text as HTML. This turns it into USFM, so the reader shows it exactly as it
 * shows the downloaded Bibles: headings, poetry, footnotes, the divine name and Jesus' words. Each service has its own
 * markup, read by one forgiving scanner, because their HTML isn't always well nested.
 *
 * Plain Kotlin with nothing from Light's kit, so the Kompakt app can share it.
 */
object Html {

    class Tag(val name: String, val closing: Boolean, val attrs: Map<String, String>) {
        val cls: String get() = attrs["class"].orEmpty()
        /** Whether [c] is one of the element's classes. */
        fun has(c: String) = cls.split(' ').contains(c)
    }

    private val void = setOf("br", "img", "hr", "link", "meta", "input", "wbr", "col", "source", "area", "base")

    /** Reads [html] in order: runs of text (entities decoded) and tags. Comments and the head, scripts and styles are skipped. */
    fun scan(html: String, onText: (String) -> Unit, onTag: (Tag) -> Unit) {
        val n = html.length
        val text = StringBuilder()
        fun flush() { if (text.isNotEmpty()) { onText(decode(text.toString())); text.setLength(0) } }
        var i = 0
        while (i < n) {
            val ch = html[i]
            if (ch != '<') { text.append(ch); i++; continue }
            if (html.startsWith("<!--", i)) { val e = html.indexOf("-->", i + 4); i = if (e < 0) n else e + 3; continue }
            val end = html.indexOf('>', i + 1)
            if (end < 0) { text.append(html, i, n); break }
            val inner = html.substring(i + 1, end)
            i = end + 1
            if (inner.startsWith("!") || inner.startsWith("?")) continue
            val closing = inner.startsWith("/")
            val body = inner.removePrefix("/").trim().removeSuffix("/").trim()
            var k = 0
            while (k < body.length && !body[k].isWhitespace()) k++
            val name = body.substring(0, k).lowercase()
            if (name.isEmpty() || !name[0].isLetter()) { text.append('<').append(inner).append('>'); continue }
            flush()
            if (!closing && (name == "head" || name == "script" || name == "style" || name == "title")) {
                val close = html.indexOf("</$name", i, ignoreCase = true)
                i = if (close < 0) n else html.indexOf('>', close).let { if (it < 0) n else it + 1 }
                continue
            }
            onTag(Tag(name, closing, if (closing) emptyMap() else attrs(body.substring(k))))
        }
        flush()
    }

    private fun attrs(s: String): Map<String, String> {
        val out = HashMap<String, String>()
        val n = s.length
        var i = 0
        while (i < n) {
            while (i < n && (s[i].isWhitespace() || s[i] == '/')) i++
            val start = i
            while (i < n && !s[i].isWhitespace() && s[i] != '=' && s[i] != '/') i++
            if (i == start) { i++; continue }
            val key = s.substring(start, i).lowercase()
            while (i < n && s[i].isWhitespace()) i++
            if (i < n && s[i] == '=') {
                i++
                while (i < n && s[i].isWhitespace()) i++
                val quote = if (i < n && (s[i] == '"' || s[i] == '\'')) s[i] else null
                val from = if (quote != null) i + 1 else i
                var e = from
                if (quote != null) while (e < n && s[e] != quote) e++ else while (e < n && !s[e].isWhitespace()) e++
                out[key] = decode(s.substring(from, minOf(e, n)))
                i = if (quote != null) e + 1 else e
            } else out[key] = ""
        }
        return out
    }

    private val named = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "mdash" to "—", "ndash" to "–",
        "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "hellip" to "…", "copy" to "©", "reg" to "®",
        "trade" to "™", "thinsp" to " ", "ensp" to " ", "emsp" to " ", "middot" to "·", "para" to "¶", "sect" to "§",
        "frac12" to "½", "frac14" to "¼", "frac34" to "¾", "shy" to "", "zwj" to "", "zwnj" to "",
    )

    /** HTML entities as the characters they stand for; a no-break space as a space. */
    fun decode(s: String): String {
        if (s.indexOf('&') < 0) return s.replace(' ', ' ')
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi > i + 1 && semi - i <= 10) {
                    val ent = s.substring(i + 1, semi)
                    val rep = runCatching {
                        when {
                            ent.startsWith("#x") || ent.startsWith("#X") -> String(Character.toChars(ent.substring(2).toInt(16)))
                            ent.startsWith("#") -> String(Character.toChars(ent.substring(1).toInt()))
                            else -> named[ent]
                        }
                    }.getOrNull()
                    if (rep != null) { sb.append(rep); i = semi + 1; continue }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString().replace(' ', ' ')
    }

    /**
     * What to do with an element: write [open] where it starts and [close] where it ends, drop what's inside ([skip]),
     * make it a heading with USFM marker [heading], or hand its words to [capture] and write what that gives back.
     * A [note] is dropped inside headings, where USFM can't hold one. Without [push] the element isn't followed to its
     * end (for paragraphs that don't always end where they should).
     */
    class Act(
        val open: String = "", val close: String = "", val skip: Boolean = false, val heading: String? = null,
        val capture: ((String) -> String)? = null, val note: Boolean = false, val push: Boolean = true,
    )

    private class Frame(val name: String, val act: Act, val captured: StringBuilder?, val skips: Boolean, val heads: Boolean)

    /** USFM for [html], each element treated as [decide] says (null: its words pass through as they are). */
    fun toUsfm(html: String, decide: (Tag) -> Act?): String {
        val out = StringBuilder()
        val stack = ArrayList<Frame>()
        var skipping = 0
        var heading: StringBuilder? = null
        var headingMarker = ""
        fun capture(): StringBuilder? = stack.lastOrNull { it.captured != null }?.captured
        fun put(s: String) {
            if (s.isEmpty()) return
            val c = capture()
            val h = heading
            when {
                c != null -> c.append(s)
                h != null -> h.append(s)
                else -> out.append(s)
            }
        }
        scan(html, onText = { raw -> if (skipping == 0) put(raw.collapse().replace('\\', '/')) }, onTag = { tag ->
            if (!tag.closing) {
                val act = decide(tag) ?: return@scan
                val inHeading = heading != null
                // A footnote inside a heading is dropped with its words.
                val dropped = act.note && inHeading
                val skips = act.skip || dropped
                if (skipping == 0 && !inHeading && capture() == null && !dropped) out.append(act.open)
                if (!act.push || tag.name in void) return@scan
                val heads = act.heading != null && skipping == 0 && !inHeading && !skips
                val captured = if (act.capture != null && skipping == 0 && !skips) StringBuilder() else null
                stack += Frame(tag.name, act, captured, skips, heads)
                if (skips) skipping++
                if (heads) { heading = StringBuilder(); headingMarker = act.heading!! }
            } else {
                val at = stack.indexOfLast { it.name == tag.name }
                if (at < 0) return@scan
                while (stack.size > at) {
                    val f = stack.removeAt(stack.size - 1)
                    if (f.skips) { skipping--; continue }
                    if (skipping > 0) continue
                    val h = heading
                    when {
                        f.captured != null -> put(f.act.capture!!(f.captured.toString()))
                        f.heads && h != null -> {
                            heading = null
                            val t = h.toString().collapse().trim()
                            if (t.isNotEmpty()) out.append('\n').append('\\').append(headingMarker).append(' ').append(t).append('\n')
                        }
                        h == null && capture() == null -> out.append(f.act.close)
                    }
                }
            }
        })
        heading?.let { h -> h.toString().collapse().trim().takeIf { it.isNotEmpty() }?.let { out.append('\n').append('\\').append(headingMarker).append(' ').append(it).append('\n') } }
        return out.toString()
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Crossway's ESV (api.esv.org/v3/passage/html)

    /**
     * The ESV's HTML: h3 headings, h4 subheadings (a Psalm's title, Psalm 119's letters, the Song's speakers), p
     * paragraphs, poetry as span.line inside p.block-indent (span.indent.line one step in), verse numbers in b.verse-num
     * whose id holds the verse ("v43003016-1"), the divine name in span.divine-name, Selah, and footnote marks
     * (sup.footnote) whose words come after the text in div.footnotes, in the same order.
     */
    fun esv(html: String): String {
        val split = html.indexOf("class=\"footnotes").let { if (it < 0) -1 else html.lastIndexOf('<', it) }
        val body = if (split >= 0) html.substring(0, split) else html
        val notes = if (split >= 0) esvNotes(html.substring(split)) else emptyList()
        var next = 0
        return smallCapitals(toUsfm(body) { t ->
            val c = t.cls
            when (t.name) {
                "h1", "h2" -> Act(skip = true)
                "h3" -> Act(heading = "s1")
                "h4" -> Act(heading = when { "acrostic" in c -> "qa"; "speaker" in c -> "sp"; "psalm" in c -> "d"; else -> "s2" })
                "p" -> Act(open = when { "block-indent" in c -> ""; "same-paragraph" in c -> "\n\\m "; else -> "\n\\p " }, push = false)
                "span" -> when {
                    t.has("line") -> Act(open = "\n\\" + when {
                        t.has("indent-2") || t.has("indent-3") || t.has("indent-4") -> "q3"
                        t.has("indent") -> "q2"
                        t.has("declares") -> "qr"
                        t.has("psalm-doxology") -> "qc"
                        else -> "q1"
                    } + " ")
                    t.has("divine-name") -> Act(open = "\\nd ", close = "\\nd*")
                    t.has("selah") -> Act(open = "\\qs ", close = "\\qs*")
                    t.has("woc") -> Act(open = "\\wj ", close = "\\wj*")
                    else -> Act()
                }
                "b" -> if ("verse-num" in c || "chapter-num" in c) {
                    val v = esvVerse(t.attrs["id"])
                    if (v != null) Act(open = "\\v $v ", skip = true) else Act(capture = { s -> "\\v ${s.substringAfter(':').trim().takeWhile { it.isDigit() }} " })
                } else null
                "sup" -> when {
                    t.has("footnote") -> Act(open = notes.getOrNull(next++)?.let { "\\f + \\ft $it\\f*" } ?: "", skip = true, note = true)
                    t.has("crossref") -> Act(skip = true)
                    else -> null
                }
                "small", "a" -> if ("extra_text" in c || "copyright" in c || "mp3link" in c || "audio" in c) Act(skip = true) else Act()
                else -> null
            }
        })
    }

    /**
     * The ESV sends the divine name as plain capitals ("The LORD is my shepherd", "Lord GOD"), where print sets it in
     * small capitals: marked \nd here, as other translations mark it. Not inside a line all in capitals, like the
     * inscription "KING OF KINGS AND LORD OF LORDS".
     */
    fun smallCapitals(usfm: String): String {
        val sb = StringBuilder(usfm.length + 64)
        var i = 0
        fun capsWord(from: Int, back: Boolean): Boolean {
            var k = from
            while (k in usfm.indices && !usfm[k].isLetter()) { if (usfm[k] == '\n' || usfm[k] == '\\') return false; k += if (back) -1 else 1 }
            if (k !in usfm.indices) return false
            var letters = 0
            while (k in usfm.indices && usfm[k].isLetter()) { if (!usfm[k].isUpperCase()) return false; letters++; k += if (back) -1 else 1 }
            return letters >= 2
        }
        while (i < usfm.length) {
            val word = when {
                usfm.startsWith("LORD", i) -> "LORD"
                usfm.startsWith("GOD", i) -> "GOD"
                else -> null
            }
            val end = i + (word?.length ?: 0)
            val alone = word != null && (i == 0 || !usfm[i - 1].isLetterOrDigit()) && (end >= usfm.length || !usfm[end].isLetter())
            if (alone && !capsWord(i - 1, back = true) && !capsWord(end, back = false)) {
                sb.append("\\nd ").append(word).append("\\nd*")
                i = end
                continue
            }
            sb.append(usfm[i])
            i++
        }
        return sb.toString()
    }

    /** "v43003016-1": book 43, chapter 3, verse 16. */
    private fun esvVerse(id: String?): Int? {
        if (id == null || id.length < 9 || id[0] != 'v') return null
        return id.substring(6, 9).toIntOrNull()?.takeIf { it > 0 }
    }

    /** The words of each footnote, in order: the <note> elements of div.footnotes. */
    private fun esvNotes(html: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        val sb = StringBuilder()
        scan(html, onText = { if (depth > 0) sb.append(it) }, onTag = { t ->
            if (t.name != "note") return@scan
            if (!t.closing) { if (depth++ == 0) sb.setLength(0) }
            else if (depth > 0 && --depth == 0) out += sb.toString().collapse().trim().replace('\\', '/')
        })
        return out
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The American Bible Society's API.Bible (rest.api.bible/v1/.../chapters, content-type html)

    private val apiHeadings = setOf("s", "s1", "s2", "s3", "s4", "d", "r", "sr", "mr", "ms", "ms1", "ms2", "ms3", "sp", "qa", "cd")

    /**
     * API.Bible's HTML is USFM by another name: each paragraph's class is its USFM marker (p, q1, s1, d…), each verse
     * number a span.v with data-number, each character style a span of its marker (wj, nd, add, qs…), footnotes span.f
     * and cross references span.x.
     */
    fun apiBible(html: String): String = toUsfm(html) { t ->
        val c = t.cls.substringBefore(' ')
        when (t.name) {
            "p", "div" -> when {
                c in apiHeadings -> Act(heading = c)
                c.isNotEmpty() && c.all { it.isLetterOrDigit() } -> Act(open = "\n\\$c ", push = false)
                else -> null
            }
            "span" -> when (c) {
                "v" -> { val n = t.attrs["data-number"]; if (n != null) Act(open = "\\v $n ", skip = true) else Act(capture = { "\\v ${it.trim()} " }) }
                "f", "fe" -> Act(open = "\\f + \\ft ", close = "\\f*", note = true)
                "x", "fr", "xo", "xt", "fv" -> Act(skip = true)
                "" -> Act()
                else -> if (c.all { it.isLetterOrDigit() }) Act(open = "\\$c ", close = "\\$c*") else Act()
            }
            else -> null
        }
    }
}
