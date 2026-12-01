package com.slowpixels.compactbible

import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Bibles
import com.slowpixels.compactbible.data.Block
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Chapter
import com.slowpixels.compactbible.data.DiskKeep
import com.slowpixels.compactbible.data.HeadingKind
import com.slowpixels.compactbible.data.Html
import com.slowpixels.compactbible.data.Keeping
import com.slowpixels.compactbible.data.Kept
import com.slowpixels.compactbible.data.Net
import com.slowpixels.compactbible.data.Online
import com.slowpixels.compactbible.data.OnlineBible
import com.slowpixels.compactbible.data.OnlineTranslation
import com.slowpixels.compactbible.data.ParaKind
import com.slowpixels.compactbible.data.Service
import com.slowpixels.compactbible.data.SmallKeep
import com.slowpixels.compactbible.data.Source
import com.slowpixels.compactbible.data.Span
import com.slowpixels.compactbible.data.Usfm
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The online services' replies turned into chapters. The samples copy each service's markup with stand-in words (the
 * real texts are their publishers'); BIBLE_SAMPLES may name a folder of real replies to check as well.
 */
class OnlineTest {
    @Test fun esvVersesArePlacedByTheirWords() {
        // 300 letters and a title worth 20 share 32 seconds (the last 0.2 s is quiet): a tenth of a second a letter.
        val words = com.slowpixels.compactbible.audio.Pauses.Words(listOf(1 to 100.0, 2 to 50.0, 3 to 150.0), 20)
        assertEquals(listOf(1 to 2000L, 2 to 12000L, 3 to 17000L), com.slowpixels.compactbible.audio.Pauses.estimate(words, 32_200))
    }

    private fun chapter(usfm: String, code: String, n: Int): Chapter =
        Usfm.parse("\\id $code\n\\c $n\n$usfm", code).chapters.first { it.number == n }

    private fun Chapter.headings() = blocks.filterIsInstance<Block.Heading>()
    private fun Chapter.paras() = blocks.filterIsInstance<Block.Para>()

    @Test fun esvParagraphsPoetryHeadingsAndNotes() {
        // The ESV API's markup (passage/html), as its documentation shows it, with stand-in words.
        val html = """<h3 id="p40002001_01-1">The Visit</h3>
            <p id="p40002001_07-1" class="starts-chapter"><b class="verse-num" id="v40002001-1">1&nbsp;</b>Words of one, <b class="verse-num" id="v40002002-1">2&nbsp;</b>saying, “Two.<sup class="footnote"><a class="fn" href="#f1-1" id="f1-1">1</a></sup>”</p>
            <p class="block-indent"><span class="begin-line-group"></span>
            <span id="p40002006_07-1" class="line"><b class="verse-num inline" id="v40002006-1">6&nbsp;</b>&nbsp;&nbsp;“‘And you, O <span class="divine-name">Lord</span>,</span><br /><span id="p40002006_07-1" class="indent line">&nbsp;&nbsp;&nbsp;&nbsp;are by no means least.’” <span class="selah">Selah</span></span><br />
            <span class="end-line-group"></span></p>
            <p id="p40002006_07-1"><b class="verse-num" id="v40002007-1">7&nbsp;</b>Then seven.</p>
            <h4 id="p40002007_01-1" class="psalm-title">A Psalm.<sup class="footnote"><a class="fn" href="#f2-1" id="f2-1">2</a></sup></h4>
            <p><b class="verse-num" id="v40002008-1">8&nbsp;</b>Eight.<sup class="footnote"><a class="fn" href="#f3-1" id="f3-1">3</a></sup></p>
            <div class="footnotes extra_text"><h3>Footnotes</h3>
            <p><span class="footnote"><a href="#f1-1" id="f1">[1]</a></span> <span class="footnote-ref">2:2</span> <note class="footnote">Or <em>first note</em></note></p>
            <p><span class="footnote"><a href="#f2-1" id="f2">[2]</a></span> <span class="footnote-ref">2:7</span> <note class="footnote">Second note</note></p>
            <p><span class="footnote"><a href="#f3-1" id="f3">[3]</a></span> <span class="footnote-ref">2:8</span> <note class="footnote">Third note</note></p>
            </div>"""
        val c = chapter(Html.esv(html), "MAT", 2)
        assertEquals(listOf(1, 2, 6, 7, 8), c.verses.keys.toList())
        assertEquals("“‘And you, O Lord, are by no means least.’” Selah", c.verses[6])
        assertEquals(listOf("The Visit" to HeadingKind.Section, "A Psalm." to HeadingKind.Title), c.headings().map { it.text to it.kind })
        // The second note sat in a heading and goes; the others keep their order.
        assertEquals(listOf("Or first note", "Third note"), c.notes.map { it.text })
        assertEquals(listOf(ParaKind.Prose, ParaKind.Poetry1, ParaKind.Poetry2, ParaKind.Prose, ParaKind.Prose), c.paras().map { it.kind })
        assertTrue(c.paras().flatMap { it.spans }.any { it is Span.Text && it.lord && it.text == "Lord" })
        assertFalse(c.verses.values.any { "Footnotes" in it || '<' in it })
    }

    @Test fun apiBibleIsUsfmByAnotherName() {
        // API.Bible's documented markup for Genesis 1:1, then poetry, Jesus' words and a footnote.
        val html = """<p class="s1">The Beginning</p><p class="p"><span data-number="1" data-sid="GEN 1:1" class="v">1</span>In the beginning. </p>""" +
            """<p class="q1"><span data-number="2" data-sid="GEN 1:2" class="v">2</span>The <span class="nd">Lord</span> said,<span data-caller="+" id="GEN.1.2!f.1" class="f"><span class="fr">1:2 </span><span class="ft">Or a note</span></span></p>""" +
            """<p class="q2"><span class="wj">“Come.”</span><span class="x"><span class="xo">1:2 </span><span class="xt">Ps 1:1</span></span></p><p class="b"></p>""" +
            """<p class="p"><span data-number="3-4" class="v">3-4</span>Joined verses.</p>"""
        val c = chapter(Html.apiBible(html), "GEN", 1)
        assertEquals(listOf(1, 2, 3), c.verses.keys.toList())
        assertEquals("The Lord said, “Come.”", c.verses[2])
        assertEquals("Or a note", c.notes.single().text)
        assertEquals(listOf("The Beginning"), c.headings().map { it.text })
        assertEquals(listOf(ParaKind.Prose, ParaKind.Poetry1, ParaKind.Poetry2, ParaKind.Blank, ParaKind.Prose), c.paras().map { it.kind })
        assertTrue(c.paras().flatMap { it.spans }.any { it is Span.Text && it.jesus })
        assertTrue(c.paras().flatMap { it.spans }.any { it is Span.Verse && it.label == "3-4" })
    }

    @Test fun esvDivineNameInSmallCapitals() {
        assertEquals("The \\nd LORD\\nd* is my shepherd; O Lord \\nd GOD\\nd*, the \\nd LORD\\nd*’s house",
            Html.smallCapitals("The LORD is my shepherd; O Lord GOD, the LORD’s house"))
        assertEquals("KING OF KINGS AND LORD OF LORDS", Html.smallCapitals("KING OF KINGS AND LORD OF LORDS"))
        assertEquals("LORDS GODS", Html.smallCapitals("LORDS GODS"))
        val c = chapter(Html.esv("""<p class="block-indent"><span class="line"><b class="verse-num" id="v19023001-1">1&nbsp;</b>The LORD is my shepherd;</span></p>"""), "PSA", 23)
        assertEquals("The LORD is my shepherd;", c.verses[1])
        assertTrue(c.paras().flatMap { it.spans }.any { it is Span.Text && it.lord && it.text == "LORD" })
    }

    @Test fun apiBibleTellsFreeBiblesFromAccountPicks() {
        // Copyright lines as API.Bible gives them.
        for (free in listOf("PUBLIC DOMAIN", "Public Domain", "PUBLIC DOMAIN (not copyrighted)",
            "No copyright, but \"World English Bible\" is a Trademark of eBible.org",
            "Dr. Jonathan Gallagher. Released under Creative Commons Attribution-ShareAlike 4.0 Unported License."))
            assertTrue(free, Online.isOpen(free))
        for (picked in listOf("© 2017 Holman Bible Publishers", "New King James Version®, Copyright© 1982, Thomas Nelson. All rights reserved.",
            "The Holy Bible, New International Version® NIV® Copyright © 1973, 1978, 1984, 2011 by Biblica, Inc.® Used by Permission of Biblica, Inc.® All rights reserved worldwide."))
            assertFalse(picked, Online.isOpen(picked))
    }

    @Test fun esvRecordingsAndReferences() {
        assertEquals("Jude", Online.esvReference("JUD", 1))
        assertEquals("Song of Solomon 2", Online.esvReference("SNG", 2))
        assertEquals("Psalm 23", Online.esvReference("PSA", 23))
        assertEquals("John 11:35", Online.esvReference("JHN", 11, "35"))
        assertEquals("JUD" to 1, com.slowpixels.compactbible.audio.Listen.placeOf("esv:JUD:1"))
        assertEquals("JHN" to 3, com.slowpixels.compactbible.audio.Listen.placeOf("bsb:JHN:3"))
        assertNull(com.slowpixels.compactbible.audio.Listen.placeOf("other:JHN:3"))
    }

    @Test fun entities() {
        assertEquals("A & B — “c” ’d’ é x y", Html.decode("A &amp; B &mdash; &ldquo;c&rdquo; &#8217;d&#x2019; &#233; x&nbsp;y"))
        assertEquals("bad &zz; stays", Html.decode("bad &zz; stays"))
    }

    /** Never more than 500 verses at once nor half a book, as Crossway asks for the ESV. */
    @Test fun theEsvKeepsWithinItsLimits() {
        val d = createTempDirectory("online").toFile().apply { deleteOnExit() }
        val bibles = Bibles(File(d, "bibles"), File(d, "online"), { File("src/main/assets/$it").readBytes() })
        bibles.addOnline(Online.ESV)
        val esv = bibles.bible(Online.ESV_ID) as OnlineBible
        assertTrue(esv.online)
        assertEquals(66, esv.books.size)
        assertEquals("ESV", bibles.translation(Online.ESV_ID)?.abbr)
        assertEquals("(ESV) · esv.org", bibles.translation(Online.ESV_ID)?.credit)
        val keep = SmallKeep()
        fun fake(verses: Int) = chapter((1..verses).joinToString(" ") { "\\v $it word" }, "PSA", 1)
        // Jude is 25 verses: one chapter is the whole book, so it isn't kept.
        keep.put("JUD", 1, fake(25), "")
        assertNull(keep.get("JUD", 1))
        // Psalms fill to 500 verses; the oldest go first.
        for (n in 1..30) keep.put("PSA", n, fake(20), "")
        assertNull(keep.get("PSA", 1))
        assertNotNull(keep.get("PSA", 30))
        assertEquals(25, (1..30).count { keep.get("PSA", it) != null })
        // Half of John is 439 verses: a twelfth chapter of 40 pushes out the first.
        for (n in 1..11) keep.put("JHN", n, fake(40), "")
        assertNull(keep.get("JHN", 1))
        assertEquals(10, (1..11).count { keep.get("JHN", it) != null })
        bibles.remove(Online.ESV_ID)
        assertFalse(Online.ESV_ID in bibles.installed.value)
    }

    @Test fun onlineListSurvivesARestart() {
        val d = createTempDirectory("online").toFile().apply { deleteOnExit() }
        val assets: (String) -> ByteArray = { File("src/main/assets/$it").readBytes() }
        Bibles(File(d, "bibles"), File(d, "online"), assets).addOnline(Online.ESV)
        val again = Bibles(File(d, "bibles"), File(d, "online"), assets)
        assertTrue(Online.ESV_ID in again.installed.value)
        assertEquals("ESV · Read online", again.translation(Online.ESV_ID)!!.let { "${it.abbr} · Read online" })
        assertEquals("NET", again.translation("engnet")?.abbr)
    }

    /**
     * The NLT was taken out on 2026-11-21 (Tyndale is closing its service). A list saved before, with the NLT in it,
     * must come back with everything else still there: read as a whole it would fail on the NLT and lose the lot.
     */
    @Test fun theNltAddedBeforeIsDroppedAndTheOthersStay() {
        val d = createTempDirectory("online").toFile().apply { deleteOnExit() }
        val assets: (String) -> ByteArray = { File("src/main/assets/$it").readBytes() }
        File(d, "online").mkdirs()
        File(d, "online/list.json").writeText("""[
            {"id":"nlt","service":"NLT","abbr":"NLT","name":"New Living Translation","copyright":"x"},
            {"id":"esv","service":"ESV","abbr":"ESV","name":"English Standard Version","copyright":"y"},
            {"id":"api-abc123","service":"API","abbr":"CSB","name":"Christian Standard Bible","copyright":"z","remote":"abc123",
             "books":[{"code":"GEN","name":"Genesis","chapters":50}]},
            {"id":"new","service":"SOMETHING_NEW","abbr":"NEW","name":"Not known yet","copyright":""}
        ]""")
        val bibles = Bibles(File(d, "bibles"), File(d, "online"), assets)
        assertEquals(listOf("esv", "api-abc123"), bibles.online.value.map { it.id })
        assertNull(bibles.translation("nlt"))
        assertEquals("CSB", bibles.translation("api-abc123")?.abbr)
        val file = File(d, "online/list.json").readText()
        assertFalse("nlt" in file.lowercase())
        assertTrue("\"api-abc123\"" in file && "\"esv\"" in file && "Genesis" in file)
        assertEquals(listOf("esv", "api-abc123"), Bibles(File(d, "bibles"), File(d, "online"), assets).online.value.map { it.id })
    }

    /** Real replies saved from the services, if a folder of them is given: each must read as a sound chapter. */
    @Test fun realSamplesIfGiven() {
        val dir = System.getenv("BIBLE_SAMPLES")?.let(::File)?.takeIf { it.isDirectory } ?: return
        var checked = 0
        for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
            val (usfm, code) = when {
                f.name.startsWith("esv_") -> Html.esv(f.readText()) to "MAT"
                f.name.startsWith("api_") -> Html.apiBible(f.readText()) to f.name.split('_').getOrElse(2) { "GEN" }.substringBefore('.')
                else -> continue
            }
            val book = Usfm.parse("\\id $code\n\\c 1\n$usfm", code)
            val verses = book.chapters.flatMap { it.verses.entries }
            assertTrue("${f.name}: verses", verses.isNotEmpty())
            for ((v, t) in verses) assertFalse("${f.name} $v: markup left in \"$t\"", '<' in t || '>' in t || '\\' in t || "&nbsp;" in t || t.contains(Regex("\\*\\d")))
            checked++
            println("${f.name}: ${verses.size} verses, ${book.chapters.sumOf { it.notes.size }} notes, ${book.chapters.sumOf { c -> c.blocks.count { it is Block.Heading } }} headings, " +
                "${book.chapters.sumOf { c -> c.blocks.count { it is Block.Para && it.spans.any { s -> s is Span.Text && s.jesus } } }} paragraphs with Jesus' words")
            for (c in book.chapters) println("   " + c.blocks.filterIsInstance<Block.Heading>().take(6).joinToString(" | ") { "${it.kind}: ${it.text.take(40)}" })
        }
        println("checked $checked real samples")
    }

    /** A service that hands out made-up chapters and counts what it's asked. */
    private class FakeSource(var stamp: String? = "2026-01-01T00:00:00.000Z", var refuse: Int = 0) : Source {
        var chapters = 0
        var stamps = 0
        override fun chapter(code: String, n: Int): String {
            if (refuse != 0) throw Net.Failure("refused", refuse)
            chapters++
            return "\\c $n\n\\p\n\\v 1 $code $n verse one\n\\v 2 verse two"
        }
        override fun search(query: String, limit: Int) = emptyList<Bible.Hit>() to 0
        override fun stamp(): String? {
            stamps++
            if (refuse != 0) throw Net.Failure("refused", refuse)
            return stamp
        }
    }

    private val csb = OnlineTranslation("api-csb", Service.API, "CSB", "Christian Standard Bible", "© Holman", "csb")
    private val day = 86_400_000L

    /**
     * A Bible from API.Bible kept to read offline: fetched once, read with nothing asked of the service, good for 30
     * days from the last time API.Bible said it hadn't changed (its terms, section 11), and fetched anew when it has.
     */
    @Test fun aBibleFromApiBibleIsKeptToReadOffline() = kotlinx.coroutines.runBlocking {
        val d = createTempDirectory("kept").toFile().apply { deleteOnExit() }
        var now = System.currentTimeMillis()
        val source = FakeSource()
        fun open() = OnlineBible(csb, source, DiskKeep(File(d, csb.id), now = { now }))
        var bible = open()
        assertTrue(bible.canKeep)
        assertEquals(Kept.None, bible.keeping().want)
        assertEquals(260, bible.chapters(Kept.NewTestament).size)
        assertEquals(1189, bible.chapters(Kept.Whole).size)
        var last = 0 to 0
        bible.keepOffline(Kept.NewTestament, pause = 0, now = { now }) { have, total -> last = have to total }
        assertEquals(260 to 260, last)
        assertEquals(260, source.chapters)
        assertEquals(Keeping(Kept.NewTestament, 260, 260), bible.keeping())
        // After the app is closed and opened again, it's all still there, and reading asks the service nothing.
        bible = open()
        assertEquals("JHN 3 verse one", bible.chapter("JHN", 3)?.verses?.get(1))
        assertNull(bible.chapter("GEN", 1))
        // Looking after it soon after asks nothing at all; asked for again by hand, only the date.
        bible.keepOffline(Kept.NewTestament, onlyIfDue = true, pause = 0, now = { now })
        assertEquals(1, source.stamps)
        bible.keepOffline(Kept.NewTestament, pause = 0, now = { now })
        assertEquals(2, source.stamps)
        assertEquals(260, source.chapters)
        // Three weeks on, a check is due: one request, the text hasn't changed, and it's good for 30 days more.
        now += 21 * day
        bible.keepOffline(Kept.NewTestament, onlyIfDue = true, pause = 0, now = { now })
        assertEquals(3, source.stamps)
        assertEquals(260, source.chapters)
        now += 29 * day
        assertNotNull(open().chapter("JHN", 3))
        // More than 30 days with no check: it isn't shown until there's a connection again.
        now += 2 * day
        assertNull(open().chapter("JHN", 3))
        // The text changed at API.Bible: what's here is dropped and fetched anew.
        bible = open()
        bible.keepOffline(Kept.NewTestament, pause = 0, now = { now })
        val before = source.chapters
        source.stamp = "2026-06-01T00:00:00.000Z"
        now += 15 * day
        bible.keepOffline(Kept.NewTestament, onlyIfDue = true, pause = 0, now = { now })
        assertEquals(before + 260, source.chapters)
        // The whole Bible carries on from the New Testament already here.
        bible.keepOffline(Kept.Whole, pause = 0, now = { now })
        assertEquals(before + 1189, source.chapters)
        assertEquals(Keeping(Kept.Whole, 1189, 1189), bible.keeping())
        // The account no longer has this Bible: what was kept goes, as API.Bible's terms ask.
        source.refuse = 403
        now += 15 * day
        assertTrue(runCatching { bible.keepOffline(Kept.Whole, onlyIfDue = true, pause = 0, now = { now }) }.exceptionOrNull() is Net.Failure)
        assertEquals(Kept.None, open().keeping().want)
        assertNull(open().chapter("JHN", 3))
    }

    /** Stopped part way (no connection), what was fetched stays and the next go carries on from there. */
    @Test fun keepingOfflineCarriesOnWhereItStopped() = kotlinx.coroutines.runBlocking {
        val d = createTempDirectory("kept").toFile().apply { deleteOnExit() }
        val source = object : Source {
            var asked = 0
            var failAt = 100
            override fun chapter(code: String, n: Int): String {
                if (++asked == failAt) throw Net.Failure("No internet connection.")
                return "\\c $n\n\\p\n\\v 1 word"
            }
            override fun search(query: String, limit: Int) = emptyList<Bible.Hit>() to 0
            override fun stamp(): String? = "one"
        }
        val bible = OnlineBible(csb, source, DiskKeep(File(d, csb.id)))
        assertEquals("No internet connection.", runCatching { bible.keepOffline(Kept.NewTestament, pause = 0) }.exceptionOrNull()?.message)
        assertEquals(Keeping(Kept.NewTestament, 99, 260), bible.keeping())
        source.failAt = -1
        bible.keepOffline(Kept.NewTestament, pause = 0)
        assertEquals(Keeping(Kept.NewTestament, 260, 260), bible.keeping())
        assertEquals(100 + 161, source.asked)
        // Removing the offline copy leaves it added, read online.
        bible.dropKept()
        assertEquals(Kept.None, bible.keeping().want)
        assertNull(bible.chapter("JHN", 3))
    }

    /** The ESV's 500 verses are on the phone, so the chapters read last are there after the app is closed; never more. */
    @Test fun theEsvsFewChaptersSurviveARestart() {
        val d = createTempDirectory("esv").toFile().apply { deleteOnExit() }
        var now = System.currentTimeMillis()
        fun usfm(n: Int, verses: Int) = "\\c $n\n\\p\n" + (1..verses).joinToString(" ") { "\\v $it word$n" }
        var keep = SmallKeep(dir = d, now = { now })
        for (n in 1..30) keep.put("PSA", n, chapter(usfm(n, 20).substringAfter("\n"), "PSA", n), usfm(n, 20))
        assertEquals(500, keep.verses())
        keep = SmallKeep(dir = d, now = { now })
        assertEquals(500, keep.verses())
        assertNull(keep.get("PSA", 5))
        assertEquals("word30", keep.get("PSA", 30)?.verses?.get(1))
        assertEquals(25, d.listFiles()!!.size)
        // Two weeks on they're let go, as Crossway asks for its text to be fetched afresh.
        now += 15 * day
        assertEquals(0, SmallKeep(dir = d, now = { now }).verses())
        assertEquals(0, d.listFiles()!!.size)
    }
}
