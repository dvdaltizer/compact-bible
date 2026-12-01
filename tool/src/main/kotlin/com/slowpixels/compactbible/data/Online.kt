package com.slowpixels.compactbible.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The popular translations the owner may add if they want, read over the internet because their publishers don't
 * let them be shared whole: the ESV from Crossway and the NIV, CSB, NKJV and others from the American Bible Society's
 * API.Bible (each with the owner's own free code). Both are free for a free tool with no ads, and each keeps only as
 * much on the phone as its publisher allows.
 *
 * The NLT used to come from Tyndale's own service with no code. Tyndale is closing that service (public access ends on
 * January 1, 2027) and asked for it to be taken out of apps, so it was removed on 2026-11-21: [OnlineList] drops one that
 * was added before.
 *
 * Plain Kotlin with nothing from Light's kit, so the Kompakt app can share it.
 */

/**
 * How much of an online translation its reader has asked to keep on the phone, to read with no connection.
 * API.Bible's terms allow it (section 11, read 2026-11-22: content stored offline must be checked for updates at
 * least every 30 days, and none of it may stay in front of a reader more than 30 days out of date; section 12: it
 * must stay locked inside the app). Crossway's don't: no more than 500 verses of the ESV, nor half a book.
 */
@Serializable
enum class Kept(val label: String) { None(""), NewTestament("New Testament"), Whole("Whole Bible") }

/** What a translation kept offline was asked for, API.Bible's date for its text then, and when that was last asked. */
@Serializable
internal data class KeptState(val want: Kept = Kept.None, val stamp: String = "", val checked: Long = 0)

/** How a translation's keeping for offline stands: [have] of [total] chapters on the phone. */
data class Keeping(val want: Kept, val have: Int, val total: Int, val running: Boolean = false, val problem: String = "")

/** Where an online translation comes from. */
@Serializable
enum class Service(val publisher: String, val site: String) {
    ESV("Crossway", "esv.org"),
    API("API.Bible, from the American Bible Society", "api.bible"),
}

@Serializable
data class OnlineBook(val code: String, val name: String, val chapters: Int)

/** A translation the owner chose to read over the internet. */
@Serializable
data class OnlineTranslation(
    val id: String, val service: Service, val abbr: String, val name: String, val copyright: String,
    /** API.Bible's id for it. */
    val remote: String = "",
    /** Its books, when they aren't the usual 66. */
    val books: List<OnlineBook> = emptyList(),
)

/** A Bible that an API.Bible account can read; [open] when it's public domain or Creative Commons, free to all. */
data class RemoteBible(val id: String, val abbr: String, val name: String, val open: Boolean = false)

object Online {
    /** The NLT as it was added before it was taken out; only [OnlineList] still knows it, to take it off the list. */
    internal const val OLD_NLT_ID = "nlt"
    const val ESV_ID = "esv"
    private const val API_PREFIX = "api-"
    private const val API = "https://rest.api.bible/v1"

    val ESV = OnlineTranslation(ESV_ID, Service.ESV, "ESV", "English Standard Version",
        "Scripture quotations are from the ESV® Bible (The Holy Bible, English Standard Version®), © 2001 by Crossway, a " +
            "publishing ministry of Good News Publishers. Used by permission. All rights reserved. The ESV text may not be quoted " +
            "in any publication made available to the public by a Creative Commons license. The ESV may not be translated into " +
            "any other language. Users may not copy or download more than 500 verses of the ESV Bible or more than one half of " +
            "any book of the ESV Bible.")

    fun isApi(id: String) = id.startsWith(API_PREFIX)

    /** The short credit shown after a chapter, as each publisher asks for. */
    fun credit(t: OnlineTranslation) = when (t.service) {
        Service.ESV -> "(ESV) · esv.org"
        Service.API -> "(${t.abbr}) · API.Bible"
    }

    /** Asks Crossway for one verse with [code], which throws if the code isn't accepted. */
    fun checkEsv(code: String) { EsvSource { code }.chapter("JHN", 11, verses = "35") }

    /**
     * The address of Crossway's recording of [book] [chapter] in the ESV. Its audio endpoint answers with a redirect to
     * an MP3, which then plays without the code. Streamed, never kept: Crossway allows no more than 500 verses on the phone.
     */
    fun esvAudio(key: String, book: String, chapter: Int): String {
        val k = key.trim()
        if (k.isEmpty()) throw Net.Failure("The ESV needs your free code. Add it in Menu, Translation.")
        return Net.redirect("https://api.esv.org/v3/passage/audio/?q=${enc(esvReference(book, chapter))}",
            mapOf("Authorization" to "Token $k"), Service.ESV)
    }

    /**
     * How Crossway names a chapter: the Song is "Song of Solomon", and a book of one chapter goes by its name alone,
     * since "Jude 1" would be its first verse.
     */
    fun esvReference(book: String, chapter: Int, verses: String? = null): String {
        val name = if (book == "SNG") "Song of Solomon" else Canon.single(Canon.name(book), book)
        return when {
            verses != null -> "$name $chapter:$verses"
            Canon.book(book)?.chapters == 1 -> name
            else -> "$name $chapter"
        }
    }

    /**
     * The English Bibles an API.Bible [code] can read: the open ones, and the copyrighted ones (up to three on the free
     * plan) the owner picked when they signed up.
     */
    fun apiBibles(code: String): List<RemoteBible> {
        // The full details carry each Bible's copyright line, which tells the free ones from the account's own picks.
        val json = Net.get("$API/bibles?language=eng&include-full-details=true", mapOf("api-key" to code.trim()), Service.API)
        return Json.parseToJsonElement(json).jsonObject["data"]?.jsonArray?.mapNotNull { e ->
            val o = e.jsonObject
            val id = o.str("id") ?: return@mapNotNull null
            RemoteBible(id, (o.str("abbreviationLocal") ?: o.str("abbreviation")).orEmpty().trim(), (o.str("nameLocal") ?: o.str("name") ?: id).trim(),
                isOpen(o.str("copyright").orEmpty()))
        } ?: emptyList()
    }

    /** Whether a copyright line says the text is free to all: public domain, no copyright, or Creative Commons. */
    fun isOpen(copyright: String): Boolean {
        val c = copyright.lowercase()
        return listOf("public domain", "no copyright", "not copyrighted", "creative commons", "cc by", "cc0").any { it in c }
    }

    /** What reading [b] takes: its copyright, and its books with how many chapters each (two requests). */
    fun apiTranslation(code: String, b: RemoteBible): OnlineTranslation {
        val headers = mapOf("api-key" to code.trim())
        val info = Json.parseToJsonElement(Net.get("$API/bibles/${b.id}", headers, Service.API)).jsonObject["data"]?.jsonObject
        val copyright = info?.str("copyright")?.replace(Regex("<[^>]+>"), " ")?.let { Html.decode(it).collapse().trim() }.orEmpty()
        val books = Json.parseToJsonElement(Net.get("$API/bibles/${b.id}/books?include-chapters=true", headers, Service.API))
            .jsonObject["data"]?.jsonArray?.mapNotNull { e ->
                val o = e.jsonObject
                val book = o.str("id") ?: return@mapNotNull null
                val chapters = o["chapters"]?.jsonArray?.mapNotNull { it.jsonObject.str("number")?.toIntOrNull() }?.maxOrNull() ?: 0
                // The list is English, and API.Bible shortens some names ("Matt.", "Gen."): the tool's own names read better.
                if (chapters == 0 || Canon.book(book) == null) null else OnlineBook(book, Canon.name(book), chapters)
            } ?: emptyList()
        if (books.isEmpty()) throw Net.Failure("Couldn't read that Bible's list of books.")
        return OnlineTranslation(API_PREFIX + b.id, Service.API, b.abbr.ifEmpty { b.name.take(10) }, b.name,
            copyright.ifEmpty { b.name }, b.id, books.sortedBy { Canon.order(it.code) })
    }

    internal fun source(t: OnlineTranslation, esvCode: () -> String, apiCode: () -> String): Source = when (t.service) {
        Service.ESV -> EsvSource(esvCode)
        Service.API -> ApiSource(t.remote, apiCode)
    }

    /** Where the chapters are kept: API.Bible lets them stay, checked every 30 days at least; Crossway, 500 verses at most. */
    internal fun keep(t: OnlineTranslation, dir: File): Keep = when (t.service) {
        Service.API -> DiskKeep(File(dir, t.id))
        else -> SmallKeep(dir = File(dir, t.id))
    }

    internal fun JsonObject.str(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
}

/** One chapter of [code] read from its USFM, with Jesus' words marked where the translation doesn't mark them. */
internal fun parseChapter(usfm: String, code: String, n: Int): Chapter? =
    runCatching { JesusWords.mark(Usfm.parse("\\id $code\n$usfm", code)).chapters.firstOrNull { it.number == n } }.getOrNull()

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

/** Asking a service for something, with plain words for whatever goes wrong. */
internal object Net {
    class Failure(message: String, val status: Int = 0) : IOException(message)

    fun get(url: String, headers: Map<String, String>, service: Service): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "CompactBible")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            val status = c.responseCode
            if (status !in 200..299) throw Failure(problem(service, status), status)
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Failure) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw Failure("No internet connection.")
        } catch (e: java.net.SocketTimeoutException) {
            throw Failure("${service.site} didn't answer. Try again.")
        } catch (e: IOException) {
            throw Failure("Couldn't reach ${service.site}. Check the connection.")
        } finally {
            c.disconnect()
        }
    }

    /** Where [url] redirects to, without following it: how Crossway hands out a recording's address. */
    fun redirect(url: String, headers: Map<String, String>, service: Service): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "CompactBible")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            val status = c.responseCode
            if (status !in 300..399) throw Failure(if (status in 200..299) "${service.site} didn't give a recording." else problem(service, status), status)
            return c.getHeaderField("Location")?.takeIf { it.startsWith("http") } ?: throw Failure("${service.site} didn't give a recording.")
        } catch (e: Failure) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw Failure("No internet connection.")
        } catch (e: java.net.SocketTimeoutException) {
            throw Failure("${service.site} didn't answer. Try again.")
        } catch (e: IOException) {
            throw Failure("Couldn't reach ${service.site}. Check the connection.")
        } finally {
            c.disconnect()
        }
    }

    private fun problem(s: Service, status: Int) = when {
        status == 401 || (status == 403 && s == Service.ESV) -> when (s) {
            Service.ESV -> "Crossway didn't accept the ESV code. Check it in Menu, Translation."
            Service.API -> "API.Bible didn't accept the code. Check it in Menu, Translation."
        }
        // API.Bible says 403 both for a code it doesn't know and for a Bible the account doesn't have.
        status == 403 -> "API.Bible said no. Check your code in Menu, Translation, and that this Bible is still on your API.Bible account."
        status == 404 -> "That isn't in this translation."
        status == 429 -> "That's as much as the service allows for now. Try again later."
        status >= 500 -> "${s.site} is having trouble. Try again later."
        else -> "${s.site} answered $status."
    }
}

/** A service's words for a chapter (USFM, from \c on), and its search. */
internal interface Source {
    fun chapter(code: String, n: Int): String
    fun search(query: String, limit: Int): Pair<List<Bible.Hit>, Int>
    /** The service's date for when this translation's text last changed, or null when it gives none. */
    fun stamp(): String? = null
}

/** Crossway's ESV API, with the owner's own code. */
internal class EsvSource(private val key: () -> String) : Source {
    private fun headers(): Map<String, String> {
        val k = key().trim()
        if (k.isEmpty()) throw Net.Failure("The ESV needs your free code. Add it in Menu, Translation.")
        return mapOf("Authorization" to "Token $k")
    }

    override fun chapter(code: String, n: Int): String = chapter(code, n, verses = null)

    fun chapter(code: String, n: Int, verses: String?): String {
        val json = Net.get("https://api.esv.org/v3/passage/html/?q=${enc(Online.esvReference(code, n, verses))}&$OPTIONS", headers(), Service.ESV)
        val html = runCatching { Json.parseToJsonElement(json).jsonObject["passages"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull }.getOrNull()
        if (html.isNullOrBlank()) throw Net.Failure("That isn't in the ESV.")
        return "\\c $n\n" + Html.esv(html)
    }

    override fun search(query: String, limit: Int): Pair<List<Bible.Hit>, Int> {
        val o = Json.parseToJsonElement(Net.get("https://api.esv.org/v3/passage/search/?q=${enc(query.trim())}&page-size=100", headers(), Service.ESV)).jsonObject
        val hits = o["results"]?.jsonArray?.mapNotNull { r ->
            val x = r.jsonObject
            with(Online) { Canon.parse(x.str("reference").orEmpty())?.let { Bible.Hit(it, x.str("content").orEmpty().collapse().trim()) } }
        } ?: emptyList()
        return hits.take(limit) to (o["total_results"]?.jsonPrimitive?.intOrNull ?: hits.size)
    }

    private companion object {
        const val OPTIONS = "include-passage-references=false&include-verse-numbers=true&include-first-verse-numbers=true" +
            "&include-footnotes=true&include-footnote-body=true&include-headings=true&include-subheadings=true" +
            "&include-short-copyright=false&include-copyright=false&include-css-link=false&inline-styles=false&wrapping-div=false" +
            "&include-book-titles=false&include-verse-anchors=false&include-chapter-numbers=false&include-crossrefs=false" +
            "&include-surrounding-chapters=false&include-surrounding-chapters-below=false&include-audio-link=false"
    }
}

/** API.Bible, with the owner's own code. Phone apps needn't report what's read (their "FUMS" is for websites). */
internal class ApiSource(private val bible: String, private val key: () -> String) : Source {
    private fun headers(): Map<String, String> {
        val k = key().trim()
        if (k.isEmpty()) throw Net.Failure("This needs your free API.Bible code. Add it in Menu, Translation.")
        return mapOf("api-key" to k)
    }

    override fun chapter(code: String, n: Int): String {
        val json = Net.get("https://rest.api.bible/v1/bibles/$bible/chapters/$code.$n?content-type=html&include-notes=true" +
            "&include-titles=true&include-chapter-numbers=false&include-verse-numbers=true&include-verse-spans=false", headers(), Service.API)
        val html = runCatching { Json.parseToJsonElement(json).jsonObject["data"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull }.getOrNull()
        if (html.isNullOrBlank()) throw Net.Failure("That isn't in this translation.")
        return "\\c $n\n" + Html.apiBible(html)
    }

    /** One request: the Bible's own details carry the date its text was last changed. */
    override fun stamp(): String? = runCatching {
        Json.parseToJsonElement(Net.get("https://rest.api.bible/v1/bibles/$bible", headers(), Service.API)).jsonObject["data"]?.jsonObject
    }.getOrElse { if (it is Net.Failure) throw it else null }?.let { with(Online) { it.str("updatedAt") } }

    override fun search(query: String, limit: Int): Pair<List<Bible.Hit>, Int> {
        val q = query.trim()
        // Their search guesses at misspellings unless told not to (fuzziness=0), and finds every word in the query, each
        // with its other endings. A star finds a word's beginning ("forgiv*": forgive, forgiveness), but only alone:
        // with two words or more it finds nothing, so a star goes after a single word only.
        val words = q.split(' ').filter { it.isNotBlank() }
        val asked = if (!q.startsWith('"') && words.size == 1 && q.length >= 3 && q.none { it == '*' || it == '?' }) "$q*" else q
        val data = Json.parseToJsonElement(Net.get("https://rest.api.bible/v1/bibles/$bible/search?query=${enc(asked)}&limit=100&sort=canonical&fuzziness=0",
            headers(), Service.API)).jsonObject["data"]?.jsonObject
        val hits = data?.get("verses")?.jsonArray?.mapNotNull { v ->
            val o = v.jsonObject
            val id = with(Online) { o.str("id") }?.split('.') ?: return@mapNotNull null
            val chapter = id.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            val verse = id.getOrNull(2)?.toIntOrNull() ?: return@mapNotNull null
            Bible.Hit(Ref(id[0], chapter, verse), with(Online) { o.str("text") }.orEmpty().collapse().trim())
        } ?: emptyList()
        return hits.take(limit) to (data?.get("total")?.jsonPrimitive?.intOrNull ?: hits.size)
    }
}

/** Where an online translation keeps the chapters it fetched. */
internal interface Keep {
    fun get(code: String, n: Int): Chapter?
    fun put(code: String, n: Int, chapter: Chapter, usfm: String)
    fun clear()
}

/**
 * Never more than 500 verses in all nor half of any book, as Crossway asks for the ESV ("You may not locally store more
 * than 500 verses or one-half of any book of the Bible", api.esv.org, read 2026-11-22). A chapter that alone would break
 * that, like the whole of Jude, isn't kept at all: the reader holds it while it's on the screen.
 * With a [dir], what's kept is on the phone too, so the chapters read last are still there with no connection after
 * the app has been closed; each for [days] at most, as Crossway asks for its text to be fetched afresh now and then.
 * A file's name carries its verses ("PSA.23.6.usfm"), so the count is known without reading it.
 */
internal class SmallKeep(private val most: Int = 500, private val dir: File? = null, private val days: Int = 14,
                         private val now: () -> Long = { System.currentTimeMillis() }) : Keep {
    private class Held(val verses: Int, var chapter: Chapter?, val file: File?)
    private val map = LinkedHashMap<String, Held>(16, 0.75f, true)

    init {
        // Oldest first, so the ones read last are the last to go.
        dir?.listFiles { f -> f.name.endsWith(".usfm") }?.sortedBy { it.lastModified() }?.forEach { f ->
            val p = f.name.removeSuffix(".usfm").split('.')
            val verses = p.getOrNull(2)?.toIntOrNull()
            if (p.size != 3 || verses == null || now() - f.lastModified() > days * DiskKeep.DAY) f.delete()
            else map["${p[0]}.${p[1]}"] = Held(verses, null, f)
        }
        // Whatever the files say, the limits hold.
        while (map.values.sumOf { it.verses } > most) drop(map.keys.first())
    }

    private fun drop(key: String) { map.remove(key)?.file?.delete() }

    @Synchronized override fun get(code: String, n: Int): Chapter? {
        val h = map["$code.$n"] ?: return null
        h.chapter?.let { return it }
        val f = h.file ?: return null
        if (now() - f.lastModified() > days * DiskKeep.DAY) { drop("$code.$n"); return null }
        val c = runCatching { parseChapter(f.readText(), code, n) }.getOrNull()
        if (c == null) drop("$code.$n") else h.chapter = c
        return c
    }

    @Synchronized override fun put(code: String, n: Int, chapter: Chapter, usfm: String) {
        val key = "$code.$n"
        val count = chapter.verses.size
        val half = (BOOK_VERSES[code] ?: (count * 4)) / 2
        drop(key)
        if (count > most || count > half) return
        fun inBook() = map.entries.filter { it.key.startsWith("$code.") }.sumOf { it.value.verses }
        while (inBook() + count > half) drop(map.keys.firstOrNull { it.startsWith("$code.") } ?: break)
        while (map.values.sumOf { it.verses } + count > most) drop(map.keys.firstOrNull() ?: break)
        val file = dir?.let { d ->
            runCatching {
                d.mkdirs()
                val part = File(d, "$key.part")
                part.writeText(usfm)
                File(d, "$key.$count.usfm").takeIf { part.renameTo(it) } ?: run { part.delete(); null }
            }.getOrNull()
        }
        map[key] = Held(count, chapter, file)
    }

    @Synchronized override fun clear() {
        map.clear()
        dir?.deleteRecursively()
    }

    /** How many verses are held now. */
    @Synchronized fun verses(): Int = map.values.sumOf { it.verses }

    companion object {
        /** Verses in each book, to keep under half of one. */
        val BOOK_VERSES = mapOf(
            "GEN" to 1533, "EXO" to 1213, "LEV" to 859, "NUM" to 1288, "DEU" to 959, "JOS" to 658, "JDG" to 618, "RUT" to 85,
            "1SA" to 810, "2SA" to 695, "1KI" to 816, "2KI" to 719, "1CH" to 942, "2CH" to 822, "EZR" to 280, "NEH" to 406,
            "EST" to 167, "JOB" to 1070, "PSA" to 2461, "PRO" to 915, "ECC" to 222, "SNG" to 117, "ISA" to 1292, "JER" to 1364,
            "LAM" to 154, "EZK" to 1273, "DAN" to 357, "HOS" to 197, "JOL" to 73, "AMO" to 146, "OBA" to 21, "JON" to 48,
            "MIC" to 105, "NAM" to 47, "HAB" to 56, "ZEP" to 53, "HAG" to 38, "ZEC" to 211, "MAL" to 55, "MAT" to 1071,
            "MRK" to 678, "LUK" to 1151, "JHN" to 879, "ACT" to 1007, "ROM" to 433, "1CO" to 437, "2CO" to 257, "GAL" to 149,
            "EPH" to 155, "PHP" to 104, "COL" to 95, "1TH" to 89, "2TH" to 47, "1TI" to 113, "2TI" to 83, "TIT" to 46,
            "PHM" to 25, "HEB" to 303, "JAS" to 108, "1PE" to 105, "2PE" to 61, "1JN" to 105, "2JN" to 13, "3JN" to 14,
            "JUD" to 25, "REV" to 404,
        )
    }
}

/**
 * On the phone. A chapter that was only read stays 14 days, then is fetched again (API.Bible asks for no more than
 * 30). A translation kept to read offline ([KeptState]) stays as long as API.Bible has said, within the last 30 days,
 * that its text hasn't changed; where it gives no date to go by, each chapter is good for 30 days from its download.
 */
internal class DiskKeep(private val dir: File, private val days: Int = 14, private val now: () -> Long = { System.currentTimeMillis() }) : Keep {
    private val recent = object : LinkedHashMap<String, Chapter>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Chapter>?) = size > 6
    }
    private val json = Json { ignoreUnknownKeys = true }
    private val stateFile = File(dir, "kept.json")

    @Volatile var state: KeptState = runCatching { json.decodeFromString(KeptState.serializer(), stateFile.readText()) }.getOrDefault(KeptState())
        private set

    fun save(s: KeptState) {
        state = s
        runCatching {
            dir.mkdirs()
            val part = File(dir, "kept.part")
            part.writeText(json.encodeToString(KeptState.serializer(), s))
            if (!part.renameTo(stateFile)) part.delete()
        }
    }

    private fun fresh(f: File): Boolean {
        val s = state
        return if (s.want == Kept.None) now() - f.lastModified() <= days * DAY
        else now() - maxOf(s.checked, f.lastModified()) <= OFFLINE_DAYS * DAY
    }

    /** Whether the chapter is on the phone and still good to show. */
    fun has(code: String, n: Int): Boolean = File(dir, "$code.$n.usfm").let { it.exists() && fresh(it) }

    /**
     * The chapters on the phone and still good to show, as "GEN.1": one listing of the folder, and no look at each
     * file while the last check is recent (a whole Bible is 1,189 of them).
     */
    fun held(): Set<String> {
        val files = dir.listFiles { f -> f.name.endsWith(".usfm") } ?: return emptySet()
        val s = state
        val allGood = s.want != Kept.None && now() - s.checked <= OFFLINE_DAYS * DAY
        return files.filter { allGood || fresh(it) }.mapTo(HashSet()) { it.name.removeSuffix(".usfm") }
    }

    override fun get(code: String, n: Int): Chapter? {
        val key = "$code.$n"
        val f = File(dir, "$key.usfm")
        if (!f.exists()) { synchronized(recent) { recent.remove(key) }; return null }
        if (!fresh(f)) { f.delete(); synchronized(recent) { recent.remove(key) }; return null }
        synchronized(recent) { recent[key]?.let { return it } }
        val c = parseChapter(runCatching { f.readText() }.getOrNull() ?: return null, code, n) ?: return null
        synchronized(recent) { recent[key] = c }
        return c
    }

    override fun put(code: String, n: Int, chapter: Chapter, usfm: String) {
        synchronized(recent) { recent["$code.$n"] = chapter }
        runCatching {
            dir.mkdirs()
            val part = File(dir, "$code.$n.part")
            part.writeText(usfm)
            if (!part.renameTo(File(dir, "$code.$n.usfm"))) part.delete()
        }
    }

    /** Every chapter gone; what was asked to be kept is remembered. */
    fun clearChapters() {
        synchronized(recent) { recent.clear() }
        dir.listFiles { f -> f.name.endsWith(".usfm") || f.name.endsWith(".part") }?.forEach { it.delete() }
    }

    override fun clear() {
        synchronized(recent) { recent.clear() }
        state = KeptState()
        dir.deleteRecursively()
    }

    companion object {
        const val DAY = 86_400_000L
        /** No text may be shown more than this long after API.Bible last said it was current. */
        const val OFFLINE_DAYS = 30
        /** How often a kept translation is checked, when there's a connection: well inside the 30. */
        const val CHECK_DAYS = 14
    }
}

/** A translation read over the internet: what it has kept comes at once, the rest when [load] fetches it. */
class OnlineBible internal constructor(val translation: OnlineTranslation, private val source: Source, private val keep: Keep) : Bible(translation.id) {
    override val online get() = true

    override val books: List<BookInfo> = translation.books
        .ifEmpty { Canon.protestant.map { OnlineBook(it.code, it.name, it.chapters) } }
        .map { b -> (Canon.book(b.code)?.name ?: b.name).let { BookInfo(b.code, it, it, b.chapters, "") } }

    override fun chapter(code: String, n: Int): Chapter? = keep.get(code, n)

    override suspend fun load(code: String, n: Int): Chapter? {
        keep.get(code, n)?.let { return it }
        if (info(code) == null) return null
        return withContext(Dispatchers.IO) {
            val usfm = source.chapter(code, n)
            val c = parseChapter(usfm, code, n) ?: throw Net.Failure("That isn't in the ${translation.abbr}.")
            keep.put(code, n, c, usfm)
            c
        }
    }

    override fun search(query: String, limit: Int): Pair<List<Hit>, Int> = if (query.isBlank()) emptyList<Hit>() to 0 else source.search(query, limit)

    override fun copyright(): String = translation.copyright

    /** Lets go of everything kept. */
    fun forget() = keep.clear()

    /** Whether its publisher lets it be kept whole on the phone (API.Bible does; Crossway doesn't, for the ESV). */
    val canKeep: Boolean get() = keep is DiskKeep

    /** What's been asked to be kept for offline, and how many of those chapters are on the phone now. */
    fun keeping(): Keeping {
        val k = keep as? DiskKeep ?: return Keeping(Kept.None, 0, 0)
        val want = k.state.want
        if (want == Kept.None) return Keeping(want, 0, 0)
        val all = chapters(want)
        val held = k.held()
        return Keeping(want, all.count { (c, n) -> "$c.$n" in held }, all.size)
    }

    /** The chapters [want] covers, in Bible order. */
    fun chapters(want: Kept): List<Pair<String, Int>> = when (want) {
        Kept.None -> emptyList()
        else -> books.filter { want == Kept.Whole || it.testament == Canon.Testament.New }.flatMap { b -> (1..b.chapters).map { b.code to it } }
    }

    /**
     * Brings to the phone every chapter [want] covers that isn't on it yet, one request each with a short [pause]
     * between, telling [progress] how many it has of how many. First it asks the service for the date of its text
     * (one request): if that has changed since what's here was fetched, what's here is dropped and fetched anew.
     * [onlyIfDue] is for looking after it unasked: nothing is asked of the service unless a check is due or
     * chapters are missing. Throws [Net.Failure] in plain words when the service or the connection stops it; what
     * was fetched stays, and the next call carries on from there.
     */
    suspend fun keepOffline(want: Kept, onlyIfDue: Boolean = false, pause: Long = 120, now: () -> Long = { System.currentTimeMillis() },
                            progress: (have: Int, total: Int) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val k = keep as? DiskKeep ?: return@withContext
        if (want == Kept.None) { k.save(KeptState()); return@withContext }
        val all = chapters(want)
        var s = k.state.copy(want = want)
        k.save(s)
        val due = now() - s.checked > DiskKeep.CHECK_DAYS * DiskKeep.DAY
        if (onlyIfDue && !due && k.held().let { held -> all.all { (c, n) -> "$c.$n" in held } }) return@withContext
        if (due || !onlyIfDue) {
            val stamp = try { source.stamp().orEmpty() } catch (e: Net.Failure) {
                // The account no longer has this Bible: API.Bible's terms say what was kept must go.
                if (e.status == 401 || e.status == 403) { k.clearChapters(); k.save(KeptState()) }
                throw e
            }
            if (stamp.isNotEmpty()) {
                if (s.stamp.isNotEmpty() && stamp != s.stamp) k.clearChapters()
                s = s.copy(stamp = stamp, checked = now())
                k.save(s)
            }
        }
        val held = k.held()
        var have = all.count { (c, n) -> "$c.$n" in held }
        progress(have, all.size)
        for ((code, n) in all) {
            ensureActive()
            if ("$code.$n" in held) continue
            val usfm = try { source.chapter(code, n) } catch (e: Net.Failure) { if (e.status == 404) continue else throw e }
            val c = parseChapter(usfm, code, n) ?: continue
            k.put(code, n, c, usfm)
            progress(++have, all.size)
            kotlinx.coroutines.delay(pause)
        }
    }

    /** Back to reading online only: what was kept for offline goes. */
    fun dropKept() {
        val k = keep as? DiskKeep ?: return
        k.clearChapters()
        k.save(KeptState())
    }
}

/** The online translations added, in a small file in the tool's own storage, written whole and swapped in. */
internal class OnlineList(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    val all = MutableStateFlow(read())

    /**
     * Each translation is read by itself, so one this version no longer knows can't take the others with it (as a
     * whole-list read would: the ESV and API.Bible entries would vanish with it). The NLT added before it was taken out is such
     * a one: it's left out, and the file is written again without it.
     */
    private fun read(): List<OnlineTranslation> {
        val saved = runCatching { json.parseToJsonElement(file.readText()) as? kotlinx.serialization.json.JsonArray }.getOrNull() ?: return emptyList()
        val kept = saved.mapNotNull { e ->
            runCatching { json.decodeFromJsonElement(OnlineTranslation.serializer(), e) }.getOrNull()?.takeIf { it.id != Online.OLD_NLT_ID }
        }
        if (kept.size != saved.size) write(kept)
        return kept
    }

    @Synchronized fun put(t: OnlineTranslation) = save(all.value.filterNot { it.id == t.id } + t)
    @Synchronized fun remove(id: String) = save(all.value.filterNot { it.id == id })

    private fun save(list: List<OnlineTranslation>) {
        all.value = list
        write(list)
    }

    private fun write(list: List<OnlineTranslation>) {
        runCatching {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.writeText(json.encodeToString(ListSerializer(OnlineTranslation.serializer()), list))
            if (!part.renameTo(file)) part.delete()
        }
    }
}
