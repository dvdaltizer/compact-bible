package com.slowpixels.compactbible

import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Bibles
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Daily
import com.slowpixels.compactbible.data.Kind
import com.slowpixels.compactbible.data.PageKeys
import com.slowpixels.compactbible.data.PlanStore
import com.slowpixels.compactbible.data.ReadingFont
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.SavedStore
import com.slowpixels.compactbible.data.Settings
import com.slowpixels.compactbible.data.Theme
import java.io.File
import java.time.LocalDate
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool's own storage and the files it ships with, as the phone would use them. */
class StoreTest {
    private val assets: (String) -> ByteArray = { File("src/main/assets/$it").readBytes() }
    private fun dir() = createTempDirectory("bible").toFile().apply { deleteOnExit() }

    @Test fun bundledBibleInstallsReadsAndSearches() = runBlocking {
        val d = dir()
        val bibles = Bibles(File(d, "bibles"), File(d, "online"), assets)
        assertEquals("catalog", true, bibles.catalog.size > 80)
        assertEquals(listOf("eng-kjv2006", "engbsb", "engwebp"), bibles.catalog.filter { it.bundled }.map { it.id }.sorted())
        bibles.install("engbsb")
        assertTrue(bibles.installed.value.contains("engbsb"))
        val b = bibles.bible("engbsb")!!
        assertEquals(66, b.books.size)
        assertEquals("GEN", b.books.first().code)
        assertTrue(b.text(Ref("JHN", 3, 16)).startsWith("For God so loved the world"))
        // Across books, both ways, and the ends.
        assertEquals("ACT" to 1, b.step("JHN", 21, true))
        assertEquals("MAL" to 4, b.step("MAT", 1, false))
        assertNull(b.step("REV", 22, true))
        assertNull(b.step("GEN", 1, false))
        // Words, word beginnings and a phrase.
        val (hits, count) = b.search("forgiv debtors")
        assertTrue("found $count", count >= 1)
        assertTrue(hits.map { it.ref }.toString(), hits.any { it.ref == Ref("MAT", 6, 12) })
        val (phrase, n) = b.search("\"the Lord is my shepherd\"")
        assertEquals(1, n)
        assertEquals(Ref("PSA", 23, 1), phrase.single().ref)
        // Nothing to look for finds nothing: quotes around punctuation once matched every verse.
        for (nothing in listOf("\"...\"", "\"\"", "\" \"", "\"", "...", " ")) assertEquals(nothing, 0, b.search(nothing).second)
        // Jesus' words are marked from the WEB's, as the BSB has none of its own.
        val spans = b.chapter("JHN", 3)!!.blocks.filterIsInstance<com.slowpixels.compactbible.data.Block.Para>().flatMap { it.spans }
            .filterIsInstance<com.slowpixels.compactbible.data.Span.Text>()
        assertTrue(spans.any { it.jesus && it.text.contains("born again") })
        bibles.remove("engbsb")
        assertTrue(bibles.installed.value.isEmpty())
    }

    @Test fun savedKeepsAndUndoes() {
        val d = dir()
        val s = SavedStore(d)
        s.add(Kind.Bookmark, "JAS", 5, listOf(16), "Therefore confess", "engbsb")
        s.add(Kind.Highlight, "JAS", 5, listOf(16, 17), "words", "engbsb")
        val n = s.add(Kind.Note, "JAS", 5, listOf(17), "Elijah", "engbsb", "A note")
        assertEquals(setOf(16), s.marks("JAS", 5)[Kind.Bookmark])
        assertEquals(setOf(16, 17), s.marks("JAS", 5)[Kind.Highlight])
        // Kept in the folder, and read back by a new store.
        assertEquals(3, SavedStore(d).all.value.size)
        val gone = s.removeTouching(Kind.Bookmark, "JAS", 5, listOf(16))
        assertEquals(1, gone.size)
        assertNull(s.marks("JAS", 5)[Kind.Bookmark])
        s.restore(gone)
        assertEquals(setOf(16), s.marks("JAS", 5)[Kind.Bookmark])
        s.clear(Kind.Highlight, "JAS", 5, listOf(17))
        assertEquals(setOf(16), s.marks("JAS", 5)[Kind.Highlight])
        s.update(n.copy(note = "Changed"))
        assertEquals("Changed", SavedStore(d).notesIn("JAS", 5).single().note)
        s.delete(n.id)
        assertTrue(s.notesIn("JAS", 5).isEmpty())
    }

    @Test fun plansGoAtYourOwnPace() {
        val d = dir()
        val p = PlanStore(d)
        p.start("gospels")
        p.mark("gospels", 1, true)
        p.mark("gospels", 2, true)
        val plan = com.slowpixels.compactbible.data.Plan.byId("gospels")!!
        assertEquals(3, PlanStore(d).progress("gospels")!!.next(plan))
        p.mark("gospels", 1, false)
        assertEquals(1, p.progress("gospels")!!.next(plan))
        p.stop("gospels")
        assertNull(PlanStore(d).progress("gospels"))
    }

    @Test fun settingsRoundTrip() {
        val f = File(dir(), "settings.properties")
        val s = Settings(f)
        assertEquals(Settings.Values(), s.values.value)
        s.update { it.copy(translation = "eng-kjv2006", font = ReadingFont.Serif, textSize = 24, theme = Theme.Light, pageKeys = PageKeys.UpForward,
            book = "PSA", chapter = 119, verse = 105, audioSpeed = 1.25f, jesusBold = false, verseKey = "k", verseText = "Thy word is a lamp") }
        val back = Settings(f).values.value
        assertEquals(s.values.value, back)
        // Nonsense in the file falls back to the defaults, one value at a time.
        f.writeText("textSize=13\nbook=XYZ\nfont=Comic\nchapter=7\n")
        val odd = Settings(f).values.value
        assertEquals(Settings.Values().textSize, odd.textSize)
        assertEquals("JHN", odd.book)
        assertEquals(ReadingFont.Light, odd.font)
        assertEquals(7, odd.chapter)
    }

    @Test fun everyDayHasItsReadings() {
        val daily = Daily(assets)
        var day = LocalDate.of(2028, 1, 1) // a leap year, for 29 February
        repeat(366) {
            assertNotNull("morning $day", daily.devotional(day, evening = false))
            assertNotNull("evening $day", daily.devotional(day, evening = true))
            assertNotNull("verse $day", Daily.verseOfDay(day))
            day = day.plusDays(1)
        }
        assertTrue(daily.devotional(LocalDate.of(2026, 11, 8), false)!!.text.isNotEmpty())
    }

    @Test fun everyChapterReadAloudHasItsVerseTimes() {
        val times = Listen.parseTimes(File("src/main/assets/bsb_audio_times.txt").readText())
        var chapters = 0
        var b: Pair<String, Int>? = "GEN" to 1
        while (b != null) {
            val list = times["${b.first} ${b.second}"]
            assertNotNull("times for $b", list)
            assertTrue("$b starts at verse 1", list!!.first().first == 1)
            assertTrue("$b in order", list.zipWithNext().all { (x, y) -> y.second >= x.second })
            chapters++
            b = Listen.after(b.first, b.second)
        }
        assertEquals(1189, chapters)
        assertEquals("JHN" to 21, Listen.before("ACT", 1))
        assertNull(Listen.before("GEN", 1))
        assertEquals("https://openbible.com/audio/hays/BSB_43_Jhn_003_H.mp3", Listen.url("JHN", 3))
        assertEquals("https://openbible.com/audio/hays/BSB_19_Psa_119_H.mp3", Listen.url("PSA", 119))
        assertEquals("JHN" to 3, Listen.placeOf("bsb:JHN:3"))
        assertNull(Listen.placeOf("silence-1"))
        assertTrue(Listen.hasAudio("REV"))
        assertTrue(!Listen.hasAudio("TOB"))
        assertEquals(66, Canon.books.takeWhile { Listen.hasAudio(it.code) }.size)
    }
}

class ItalicsTest {
    @Test fun spurgeonsUnderscoresBecomeItalics() {
        val a = com.slowpixels.compactbible.ui.italics("a _receiving_ b _merit_.")
        assertEquals("a receiving b merit.", a.text)
        assertEquals(listOf("receiving", "merit"), a.spanStyles.map { a.text.substring(it.start, it.end) })
        // 14 April's evening reading has one underscore too many: it's dropped, not shown.
        val odd = com.slowpixels.compactbible.ui.italics("It _is well_ ALWAYS_ so")
        assertEquals("It is well ALWAYS so", odd.text)
        assertEquals(listOf("is well"), odd.spanStyles.map { odd.text.substring(it.start, it.end) })
    }
}
