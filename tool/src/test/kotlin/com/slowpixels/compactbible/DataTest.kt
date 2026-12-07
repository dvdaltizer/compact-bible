package com.slowpixels.compactbible

import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Block
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Daily
import com.slowpixels.compactbible.data.ParaKind
import com.slowpixels.compactbible.data.Plan
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.Span
import com.slowpixels.compactbible.data.Usfm
import com.slowpixels.compactbible.data.referenceLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DataTest {
    /** The bundled Bibles, as plain-text books in assets/bibles/<id>/ (scripts/bibles_to_text.py). */
    private fun books(id: String): List<File> =
        File("src/main/assets/bibles/$id/contents.txt").readLines().filter { it.isNotBlank() }.map { File("src/main/assets/bibles/$id/$it.txt") }

    private fun book(id: String, prefix: String): String = books(id).first { it.name.contains(prefix) }.readText()

    @Test fun references() {
        assertEquals(Ref("JHN", 3, 16), Canon.parse("John 3:16"))
        assertEquals(Ref("JHN", 3, 16), Canon.parse("jn 3 16"))
        assertEquals(Ref("1CO", 13, 4, 7), Canon.parse("1 Cor 13:4-7"))
        assertEquals(Ref("PSA", 23, 0), Canon.parse("Ps 23"))
        assertEquals(Ref("SNG", 2, 1), Canon.parse("Song of Solomon 2:1"))
        assertEquals(Ref("PHP", 4, 6, 7), Canon.parse("Philippians 4:6–7"))
        assertEquals(null, Canon.parse("love one another"))
        assertEquals("Luke 11:1–4, 9", referenceLabel("Luke", 11, listOf(9, 1, 2, 3, 4)))
        assertEquals("Luke 11:2", referenceLabel("Luke", 11, listOf(2)))
    }

    @Test fun everyVerseOfTheDayIsReal() {
        for (v in Daily.VERSES) assertNotNull("can't read $v", Canon.parse(v))
        assertTrue(Daily.VERSES.size >= 366)
    }

    @Test fun theDaysVerseStandsOnItsOwn() {
        // Matthew 11:28-30 ends a speech it doesn't begin; Jeremiah 29:11 does both.
        assertEquals("“Come to Me, all you who are weary. For My yoke is easy and My burden is light.”",
            Daily.tidy("Come to Me, all you who are weary. For My yoke is easy and My burden is light.”"))
        assertEquals("“For I know the plans I have for you,” declares the LORD, “plans to prosper you.”",
            Daily.tidy("For I know the plans I have for you,” declares the LORD, “plans to prosper you."))
        assertEquals("Your loving devotion endures forever—do not abandon the works of Your hands.",
            Daily.tidy("Your loving devotion endures forever— do not abandon the works of Your hands."))
        // Left alone: a whole quotation, apostrophes, a dash spaced on both sides, a speech over two paragraphs.
        for (whole in listOf("He said, “Go,” and they went.", "the LORD’s hand", "grace — and peace", "“First this. “Then that.”"))
            assertEquals(whole, Daily.tidy(whole))
    }

    @Test fun readingAlongGivesEveryVerseItsTime() {
        // The BSB's verse start times (assets/bsb_audio_times.txt, measured from the sound by scripts/audio_times.py):
        // no verse is given so little of the time its words take that the bar beside it flashes past.
        val bsb = books("engbsb").map { Usfm.parse(it.readText()) }.associateBy { it.code }
        val times = mutableMapOf<String, List<Pair<Int, Double>>>()
        for (line in File("src/main/assets/bsb_audio_times.txt").readLines()) {
            if ('\t' !in line) continue
            val (key, rest) = line.split('\t')
            val starts = rest.split(' ').map { it.substringBefore(':').toInt() to it.substringAfter(':').toDouble() }
            times[key] = starts
            assertTrue("$key goes backwards", starts.zipWithNext().all { (a, b) -> b.second > a.second })
            val (code, number) = key.split(' ')
            val verses = bsb[code]?.chapters?.firstOrNull { it.number == number.toInt() }?.verses ?: continue
            val letters = starts.map { (v, _) -> maxOf(verses[v]?.length ?: 0, 1) }
            val known = starts.size - 1
            if (known < 3) continue
            // The chapter's usual pace, from verse 2 (verse 1's time holds the title read before it) to the last verse.
            val pace = (starts[known].second - starts[1].second) / letters.subList(1, known).sum()
            for (i in 0 until known) if (letters[i] >= 25) {
                val given = starts[i + 1].second - starts[i].second
                assertTrue("$key:${starts[i].first} is given ${"%.1f".format(given)} s for ${letters[i]} letters", given >= 0.25 * letters[i] * pace)
            }
        }
        assertEquals(1189, times.size)
        // The verse that showed it: 1 John 1:7, 145 letters, was given 0.4 seconds.
        val john = times.getValue("1JN 1").toMap()
        assertTrue(john.getValue(8) - john.getValue(7) > 8.0)
    }

    @Test fun aJumpIsWorkedOutForEveryVerseWithATime() {
        // assets/bsb_audio_seeks.txt (scripts/audio_times.py): the time to ask the player for to start on a verse, and how
        // far its clock then runs ahead of the sound. Asked for that, the sound starts a tenth of a second before the verse.
        val times = File("src/main/assets/bsb_audio_times.txt").readLines().filter { '\t' in it }
        val seeks = File("src/main/assets/bsb_audio_seeks.txt").readLines().filter { '\t' in it }
        assertEquals(times.map { it.substringBefore('\t') }, seeks.map { it.substringBefore('\t') })
        var verses = 0
        for ((t, s) in times.zip(seeks)) {
            val key = t.substringBefore('\t')
            val starts = t.substringAfter('\t').split(' ').map { it.substringBefore(':').toInt() to it.substringAfter(':').toDouble() }
            val jumps = Listen.parseSeeks(s.substringAfter('\t'))
            assertEquals("$key has a jump for every verse", starts.map { it.first }, jumps.map { it.verse })
            assertTrue("$key's jumps go backwards", jumps.zipWithNext().all { (a, b) -> b.at > a.at })
            for ((start, jump) in starts.zip(jumps)) {
                val before = Math.round(start.second * 1000) - (jump.at - jump.ahead)
                assertTrue("$key:${jump.verse} starts $before ms before the verse", before in 100..130)
            }
            verses += jumps.size
        }
        assertEquals(31_086, verses)
        assertEquals(listOf(3L to -21L, 7L to 0L), Listen.parseSeeks("1:3:-21 x 2:7:0 3:9").map { it.at to it.ahead })
    }

    @Test fun theJumpsAreForThePlayerTheKitBuildsWith() {
        // Where a jump lands is worked out for Media3 1.10.1's way of finding a time in an MP3. Before taking a kit with
        // another Media3, check it still seeks the same way (scripts/audio_times.py, "The jumps") and write the file again.
        val media3 = File("../gradle/libs.versions.toml").readLines().first { it.startsWith("media3 ") }
        assertEquals("media3 = \"1.10.1\"", media3.trim())
    }

    @Test fun everyVerseOfTheDayStandsOnItsOwnInTheBsb() {
        val books = mutableMapOf<String, com.slowpixels.compactbible.data.BookText>()
        var mended = 0
        for (v in Daily.VERSES) {
            val ref = Canon.parse(v)!!
            val c = books.getOrPut(ref.book) { Usfm.parse(book("engbsb", ref.book)) }.chapters.first { it.number == ref.chapter }
            val raw = Bible.text(c, ref)
            val t = Daily.tidy(raw)
            if (t != raw) mended++
            assertEquals("$v is whole after one tidy", t, Daily.tidy(t))
            // Every closing mark has an opening one before it, and the last one opened is closed.
            var open = false
            for (ch in t) when (ch) {
                '“' -> open = true
                '”' -> { assertTrue("$v closes a quotation it never opened: $t", open); open = false }
            }
            assertTrue("$v leaves a quotation open: $t", !open)
            assertTrue("$v keeps a space after a dash: $t", (2 until t.length).none { t[it] == ' ' && t[it - 1] == '—' && t[it - 2] != ' ' })
        }
        println("Verses of the day mended in the BSB: $mended of ${Daily.VERSES.size}")
    }

    @Test fun lukeElevenInTheBsb() {
        val b = Usfm.parse(book("engbsb", "LUK"))
        assertEquals("LUK", b.code)
        assertEquals("Luke", b.name)
        assertEquals(24, b.chapters.size)
        val c = b.chapters[10]
        assertEquals(11, c.number)
        assertEquals("One day in a place where Jesus had just finished praying, one of His disciples requested, “Lord, teach us to pray, just as John taught his disciples.”", c.verses[1])
        assertTrue(c.verses[2]!!.startsWith("So Jesus told them, “When you pray, say: ‘Father, hallowed be Your name. Your kingdom come."))
        // Headings, poetry and footnotes.
        assertTrue(c.blocks.any { it is Block.Heading && it.text == "The Lord’s Prayer" })
        assertTrue(c.blocks.any { it is Block.Para && it.kind == ParaKind.Poetry1 })
        assertTrue(c.notes.first().text.startsWith("BYZ and TR Our Father in heaven"))
        assertEquals(2, c.notes.first().verse)
        // No markup leaks into the words.
        for ((_, t) in c.verses) assertTrue(t, !t.contains('\\') && !t.contains('|'))
    }

    @Test fun kjvKeepsJesusWordsAndItalics() {
        val b = Usfm.parse(book("eng-kjv2006", "JHN"))
        val c = b.chapters[2]
        assertTrue(c.verses[16]!!.startsWith("For God so loved the world, that he gave his only begotten Son"))
        val spans = c.blocks.filterIsInstance<Block.Para>().flatMap { it.spans }.filterIsInstance<Span.Text>()
        assertTrue(spans.any { it.jesus })
        assertTrue(spans.any { it.added })
    }

    @Test fun psalmsInTheWeb() {
        val b = Usfm.parse(book("engwebp", "PSA"))
        assertEquals(150, b.chapters.size)
        assertEquals(176, b.chapters[118].lastVerse)
        assertTrue(b.chapters[22].verses[1]!!.contains("The LORD is my shepherd"))
    }

    @Test fun everyBookOfEveryBundledBibleParses() {
        for (id in listOf("engbsb", "eng-kjv2006", "engwebp")) {
            var verses = 0
            var count = 0
            for (f in books(id)) {
                val b = Usfm.parse(f.readText())
                if (b.chapters.isEmpty() || b.code in setOf("FRT", "GLO", "BAK")) continue
                count++
                assertEquals("$id ${b.code} chapters", Canon.book(b.code)!!.chapters, b.chapters.size)
                for (c in b.chapters) for ((v, t) in c.verses) {
                    verses++
                    assertTrue("$id ${b.code} ${c.number}:$v has markup: $t", !t.contains('\\') && !t.contains('|'))
                }
            }
            assertEquals(66, count)
            assertTrue("$id has $verses verses", verses in 31000..31200)
        }
    }

    @Test fun marksJesusWordsInTheBsb() {
        val marks = com.slowpixels.compactbible.data.JesusWords.parse(File("src/main/assets/jesus_words.txt").readText())
        val c = com.slowpixels.compactbible.data.JesusWords.mark(Usfm.parse(book("engbsb", "JHN")).chapters[2], marks["JHN 3"]!!)
        val texts = c.blocks.filterIsInstance<Block.Para>().flatMap { it.spans }.filterIsInstance<Span.Text>()
        val his = texts.filter { it.jesus }.joinToString("") { it.text }
        val not = texts.filter { !it.jesus }.joinToString("") { it.text }
        assertTrue(his, his.contains("For God so loved the world"))
        assertTrue(his, his.contains("Truly, truly, I tell you"))
        assertTrue(not, not.contains("Jesus replied"))
        assertTrue(not, not.contains("Nicodemus"))
        val luke = com.slowpixels.compactbible.data.JesusWords.mark(Usfm.parse(book("engbsb", "LUK")).chapters[10], marks["LUK 11"]!!)
        val lukeTexts = luke.blocks.filterIsInstance<Block.Para>().flatMap { it.spans }.filterIsInstance<Span.Text>()
        assertTrue(lukeTexts.filter { !it.jesus }.joinToString("") { it.text }.contains("So Jesus told them,"))
        assertTrue(lukeTexts.filter { it.jesus }.joinToString("") { it.text }.contains("When you pray, say:"))
    }

    @Test fun plansCoverEveryChapterOnce() {
        val year = Plan.byId("year")!!
        val all = (1..365).flatMap { d -> year.day(d).flatMap { r -> (r.from..r.to).map { r.book to it } } }
        assertEquals(1189, all.size)
        assertEquals(1189, all.toSet().size)
        assertEquals("Genesis 1–3", year.day(1).single().label())
        val psalms = Plan.byId("psalms")!!
        assertEquals(listOf("Psalms 1–5"), psalms.day(1).map { it.label() })
        val both = Plan.byId("year2")!!
        assertEquals(1189, (1..365).sumOf { d -> both.day(d).sumOf { it.to - it.from + 1 } })
        assertEquals(2, both.day(2).size)
    }

    /** A publisher's page reads as words: no web page's row of links ("^ < >") nor its markup. */
    @Test
    fun aPublishersPageReadsAsPlainWords() {
        val words = com.slowpixels.compactbible.data.plainPage(java.io.File("src/main/assets/bibles/engbsb/copr.html").readText())
        org.junit.Assert.assertFalse(words, "&lt;" in words || "&gt;" in words || "^" in words || "<" in words)
        org.junit.Assert.assertTrue(words, "Berean Standard Bible" in words)
    }

    /** A plan's day is read in its own order, so the reader can end it with a check at its last chapter. */
    @Test
    fun aPlansDayIsReadInItsOwnOrder() {
        val both = com.slowpixels.compactbible.data.Plan.byId("year2")!!
        // Old and New Together reads Genesis, then Matthew, on the days that have both (Matthew starts a day or two in).
        org.junit.Assert.assertTrue((1..both.days).any { d -> both.chapters(d).let { it.first().first == "GEN" && it.last().first == "MAT" } })
        val year = com.slowpixels.compactbible.data.Plan.byId("year")!!
        // Every chapter of the Bible once, in order, across the year.
        val all = (1..year.days).flatMap { year.chapters(it) }
        org.junit.Assert.assertEquals(1189, all.size)
        org.junit.Assert.assertEquals(all.size, all.distinct().size)
    }
}
