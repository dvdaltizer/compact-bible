package com.slowpixels.compactbible.data

/**
 * Search by what a passage is about: "verses about anxiety", "feeling depressed", "grief". The topics and their
 * passages are OpenBible.info's topical Bible (assets/topics.txt, CC BY 4.0, made by scripts/topics.py): passages people
 * found when they searched for a topic, ranked by people's votes. Only references are kept; the words come from the
 * translation being read. Nothing here goes online.
 */
object Topics {
    /** A passage and its votes' score. */
    class Passage(val ref: Ref, val score: Int)

    class Topic(val name: String, val passages: List<Passage>) {
        /** The topic's own words, filler left out and each cut to its stem. */
        val stems: List<String> = words(name)
    }

    /** What a search found: the topics it matched, and their passages, best first. */
    class Found(val topics: List<String>, val passages: List<Ref>)

    var assets: Assets? = null
    private val all: List<Topic> by lazy {
        runCatching { parse(assets!!("topics.txt").toString(Charsets.UTF_8)) }.getOrDefault(emptyList())
    }

    /** Reads the topics ahead of time, so the first search is quick. */
    fun warm() { all }

    fun parse(text: String): List<Topic> = text.lineSequence().filter { '\t' in it && !it.startsWith("#") }.mapNotNull { line ->
        val name = line.substringBefore('\t')
        val passages = line.substringAfter('\t').split(' ').mapNotNull { passage(it) }
        if (passages.isEmpty()) null else Topic(name, passages)
    }.toList()

    /** "PSA.34.17-18:7" */
    private fun passage(s: String): Passage? {
        val (place, score) = s.split(':').takeIf { it.size == 2 } ?: return null
        val parts = place.split('.')
        if (parts.size != 3) return null
        val chapter = parts[1].toIntOrNull() ?: return null
        val verse = parts[2].substringBefore('-').toIntOrNull() ?: return null
        val end = parts[2].substringAfter('-', "").toIntOrNull() ?: verse
        return Passage(Ref(parts[0], chapter, verse, end), score.toIntOrNull() ?: 1)
    }

    /**
     * Words that only frame a question ("verses about", "what does the Bible say on", "I'm feeling"): left out when the
     * question is matched to a topic, and, when the search reads as a question, from the word search too.
     */
    private val FILLER = setOf(
        "a", "about", "abt", "an", "and", "any", "are", "as", "be", "being", "bible", "by", "can", "cant", "dealing", "deal", "do",
        "does", "feel", "feeling", "feelings", "find", "for", "from", "help", "helps", "helping", "how", "i",
        "im", "in", "is", "it", "me", "my", "of", "on", "or", "passage", "passages", "regarding", "say", "says", "scripture",
        "scriptures", "show", "some", "tell", "that", "the", "there", "things", "to", "verse", "verses", "versus", "what",
        "when", "where", "with", "you",
    )

    /** Words that make a search a question rather than words to find: "verses about worry". */
    private val ASKING = setOf("verse", "verses", "versus", "scripture", "scriptures", "passage", "passages", "about", "regarding", "bible",
        "feel", "feeling", "im")

    /** [query]'s words for the word search: as typed, or, when it reads as a question, without the framing words. */
    fun wordsToFind(query: String): String {
        val words = Bible.fold(query).split(' ').filter { it.isNotBlank() }
        if (words.none { it in ASKING }) return query
        val kept = words.filter { it !in FILLER }
        return if (kept.isEmpty()) query else kept.joinToString(" ")
    }

    /** The stems of [text]'s words, filler left out. */
    fun words(text: String): List<String> =
        Bible.fold(text).split(' ').filter { it.isNotBlank() && it !in FILLER }.map { stem(it) }.distinct()

    /**
     * A word's stem, enough to hear "worried", "worries" and "worry" as one, "anxious" and "anxiety", "lonely" and
     * "loneliness", "depressed" and "depression". Not a real stemmer: only what topics need.
     */
    fun stem(word: String): String {
        var w = word
        for (end in listOf("fulness", "ness", "ment", "ing", "ion", "ful", "ous", "ety", "ity", "ied", "ies", "ed", "es", "s")) {
            if (w.length - end.length < 3 || !w.endsWith(end) || (end == "s" && w.endsWith("ss"))) continue
            // "worried" and "worries" keep their i, as "worry" becomes "worri" below.
            w = w.dropLast(if (end == "ied" || end == "ies") 2 else end.length)
            break
        }
        if (w.endsWith('y') && w.length >= 4) w = w.dropLast(1) + "i"
        if (w.endsWith('e') && w.length >= 5) w = w.dropLast(1)
        return w
    }

    /** At most this many passages are shown for a search. */
    private const val SHOWN = 30

    /**
     * The topics [query] asks about, and their passages. A topic matches when all its words are in the search (the one
     * with the most words wins: "depression and anxiety" is a topic of its own) or, failing that, when the search's
     * words are all in it (the shortest wins). Null when nothing matches.
     */
    fun find(query: String): Found? = find(all, query)

    fun find(topics: List<Topic>, query: String): Found? {
        if (query.trim().let { it.length > 2 && it.startsWith('"') && it.endsWith('"') }) return null
        val asked = words(query)
        if (asked.isEmpty()) return null
        val set = asked.toSet()
        val asking = Bible.fold(query).split(' ').any { it in ASKING }
        // The topic named just as typed ("love") counts for more than others with the same stems ("in love", "loves").
        val typed = Bible.fold(query).split(' ').filter { it.isNotBlank() && it !in FILLER }.joinToString(" ")
        val order = compareBy<Topic> { it.name != typed }.thenBy { it.name.length }.thenBy { it.name }
        // All of the topic's words were asked for: the more of them, the closer.
        var best = 0
        val chosen = ArrayList<Topic>()
        for (t in topics) {
            if (t.stems.isEmpty() || !set.containsAll(t.stems)) continue
            val n = t.stems.size
            if (n > best) { best = n; chosen.clear() }
            if (n == best) chosen += t
        }
        // A topic for only some of the words is taken when the search is a question, or when the topics together cover it
        // ("fear and grief"); "jesus wept" isn't the topic "jesus".
        if (!asking && !chosen.flatMap { it.stems }.toSet().containsAll(set)) chosen.clear()
        chosen.sortWith(order)
        if (chosen.size > 4) chosen.subList(4, chosen.size).clear()
        // Else, every word asked for is in the topic: the shortest such topics.
        if (chosen.isEmpty()) {
            var least = Int.MAX_VALUE
            for (t in topics) {
                if (!t.stems.containsAll(asked)) continue
                val n = t.stems.size
                if (n < least) { least = n; chosen.clear() }
                if (n == least) chosen += t
            }
            chosen.sortWith(order)
            if (chosen.size > 3) chosen.subList(3, chosen.size).clear()
        }
        if (chosen.isEmpty()) return null
        // The topic just as typed, when there is one with enough passages, stands alone: its own votes are the surest.
        chosen.firstOrNull { it.name == typed }?.takeIf { it.passages.size >= 10 }?.let { chosen.retainAll(listOf(it)) }
        // Topics that say the same thing ("worry", "worries", "worrying") are one.
        val picked = chosen
        val scores = LinkedHashMap<String, Pair<Ref, Int>>()
        for (t in picked) for (p in t.passages) {
            val key = "${p.ref.book}.${p.ref.chapter}.${p.ref.verse}.${p.ref.end}"
            val had = scores[key]
            scores[key] = p.ref to (had?.second ?: 0) + p.score * (if (t.name == typed) 2 else 1)
        }
        // A passage and a verse inside it aren't both shown: the one with more votes stays.
        val ranked = scores.values.sortedWith(compareByDescending<Pair<Ref, Int>> { it.second }.thenBy { Canon.order(it.first.book) }
            .thenBy { it.first.chapter }.thenBy { it.first.verse }).map { it.first }
        val out = ArrayList<Ref>()
        for (r in ranked) {
            if (out.any { o -> o.book == r.book && o.chapter == r.chapter && ((r.verse >= o.verse && r.end <= o.end) || (o.verse >= r.verse && o.end <= r.end)) }) continue
            out += r
            if (out.size == SHOWN) break
        }
        // Named as typed, where a topic is ("depression", not "depress").
        val names = picked.map { it.name }.distinctBy { words(it) }.take(3)
        return Found(names, out)
    }
}
