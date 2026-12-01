package com.slowpixels.compactbible

import com.slowpixels.compactbible.audio.Pauses
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Usfm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The pause finder, tried on the BSB's recording, whose verse starts are measured (bsb_audio_times.txt). The fixtures
 * hold numbers only, made on a computer the way the phone makes them: the loudness at the recording's own rate, the
 * pauses in it, and what the trial's own matcher made of them.
 */
class PausesTest {
    private class Sample(val key: String, val length: Long, val title: Double, val weights: List<Double>, val pauses: List<Pauses.Pause>, val starts: List<Double>)

    private fun pauses(text: String) = text.split(" ").filter { it.isNotBlank() }.map {
        val (end, length) = it.split(":").map(String::toInt)
        Pauses.Pause(end * Pauses.FRAME, length * Pauses.FRAME)
    }

    private val samples: List<Sample> = File("src/test/resources/bsb_pauses.txt").readLines().filter { '\t' in it }.map { line ->
        val p = line.split("\t")
        Sample(p[0], p[1].toLong(), p[2].toDouble(), p[3].split(" ").map(String::toDouble), pauses(p[4]), p[5].split(" ").map(String::toDouble))
    }

    @Test fun marksAddToAVersesLetters() {
        assertEquals(3 + 6.953005581106883, Pauses.weight("abc"), 1e-9)
        assertEquals(13 + 2.4392914780730504 + 8.6838683661956 + 2 * 7.958717164364895 + 5.48006897630244 + 6.953005581106883,
            Pauses.weight("a, b; c. d—e?"), 1e-9)
    }

    @Test fun onlyAPsalmsTitleIsSaidBeforeTheFirstVerse() {
        val psalm = Usfm.parse("\\id PSA\n\\c 23\n\\s The Lord Is My Shepherd\n\\d A Psalm of David.\n\\q1\n\\v 1 The Lord is my shepherd;\n\\q1\n\\v 2 He makes me lie down.").chapters.first()
        assertEquals("A Psalm of David".length, Pauses.before(psalm))
        val words = Pauses.words(psalm)
        assertEquals(listOf(1, 2), words.verses.map { it.first })
        assertEquals(16, words.before)
        val plain = Usfm.parse("\\id JHN\n\\c 3\n\\s You Must Be Born Again\n\\p\n\\v 1 Now there was a man.\n\\s For God So Loved\n\\p\n\\v 2 This man came.").chapters.first()
        assertEquals(0, Pauses.before(plain))
    }

    @Test fun theMeterTakesTheLoudnessEveryHundredth() {
        // Half of full loudness is 6 dB under it; silence is the floor.
        val m = Pauses.Meter(44_100, 1)
        m.add(ShortArray(441) { 16384 }, 441)
        m.add(ShortArray(441), 441)
        m.add(ShortArray(440) { 16384 }, 440)
        val db = m.loudness()
        assertEquals(2, db.size)
        assertEquals(-6.0206f, db[0], 1e-3f)
        assertEquals(-100f, db[1], 1e-3f)
        assertEquals(1322L * 1000 / 44_100, m.length)

        // Two channels are heard as one, and real numbers as they are.
        val two = Pauses.Meter(8_000, 2)
        two.add(FloatArray(160) { if (it % 2 == 0) 1f else 0f }, 160)
        assertEquals(-6.0206f, two.loudness().single(), 1e-3f)

        // A rate that a hundredth doesn't divide: the hundredths still end where they should, however the sound comes.
        val odd = Pauses.Meter(22_050, 1)
        val one = ShortArray(1) { 1000 }
        repeat(22_050) { odd.add(one, 1) }
        assertEquals(100, odd.loudness().size)
        assertEquals(1000L, odd.length)
    }

    @Test fun pausesAreFoundAsTheTrialFoundThem() {
        val lines = File("src/test/resources/bsb_loudness.txt").readLines().filter { !it.startsWith("#") && it.isNotBlank() }
        val db = lines[0].split(" ").map { it.toInt() / 100f }.toFloatArray()
        val want = pauses(lines[1])
        val got = Pauses.pauses(db)
        assertEquals(want.size, got.size)
        for (i in want.indices) {
            assertEquals(want[i].end, got[i].end, 1e-9)
            assertEquals(want[i].length, got[i].length, 1e-9)
        }
        assertTrue(Pauses.pauses(FloatArray(0)).isEmpty())
        // A recording that ends in quiet: that quiet counts, to its end.
        val tail = Pauses.pauses(FloatArray(100) { if (it < 80) -10f else -80f })
        assertEquals(1, tail.size)
        assertEquals(1.0, tail[0].end, 1e-9)
        assertEquals(0.2, tail[0].length, 1e-9)
    }

    @Test fun versesArePlacedAsTheTrialPlacedThem() {
        assertEquals(16, samples.size)
        for (s in samples) {
            val got = Pauses.place(s.weights, s.title, s.length / 1000.0, s.pauses, pin = false, tail = 0.8)
            assertEquals(s.key, s.starts.size, got.size)
            for (i in got.indices) assertEquals("${s.key} verse ${i + 1}", s.starts[i], got[i], 0.001)
        }
    }

    /** The share of the listening during which the bar is on the verse being read. */
    private fun right(real: List<Double>, got: List<Double>, length: Double): Pair<Double, Double> {
        val r = real + length
        val g = got + length
        var right = 0.0
        for (i in real.indices) right += max(0.0, min(r[i + 1], g[i + 1]) - max(r[i], g[i]))
        return right to (length - real[0])
    }

    @Test fun theBarIsOnTheVerseBeingRead() {
        val times = File("src/main/assets/bsb_audio_times.txt").readLines().filter { '\t' in it }.associate { line ->
            line.substringBefore('\t') to line.substringAfter('\t').split(" ").map { it.substringBefore(':').toInt() to it.substringAfter(':').toDouble() }
        }
        val contents = File("src/main/assets/bibles/engbsb/contents.txt").readLines().filter { it.isNotBlank() }
        var byPauses = 0.0
        var byWords = 0.0
        var all = 0.0
        for (s in samples) {
            val code = s.key.substringBefore(' ')
            val book = Usfm.parse(File("src/main/assets/bibles/engbsb/${contents.first { code in it }}.txt").readText())
            val words = Pauses.words(book.chapters.first { it.number == s.key.substringAfter(' ').toInt() })
            val real = times.getValue(s.key)
            assertEquals(s.key, real.map { it.first }, words.verses.map { it.first })
            // The tool's own reading of the words comes to what the trial's did, near enough (the trial left a space before some marks).
            assertEquals(s.key, s.weights.size, words.verses.size)
            assertEquals(s.key, 1.0, words.verses.sumOf { it.second } / s.weights.sum(), 0.05)
            // The BSB's reader says the book and the chapter first, and a title if there is one, and leaves a quiet end.
            val title = Canon.name(code).length + 14.0
            val length = s.length / 1000.0
            val weights = words.verses.map { it.second }
            val placed = Pauses.place(weights, title, length, s.pauses, pin = false, tail = 0.8).toList()
            val guessed = Pauses.place(weights, title, length, emptyList(), pin = false, tail = 0.8).toList()
            for (i in 1 until placed.size) assertTrue("${s.key} in order", placed[i] > placed[i - 1])
            val truth = real.map { it.second }
            byPauses += right(truth, placed, length).first
            byWords += right(truth, guessed, length).first
            all += right(truth, placed, length).second
        }
        assertTrue("by the pauses ${byPauses / all}", byPauses / all > 0.95)
        assertTrue("by the words ${byWords / all}", byWords / all < byPauses / all - 0.05)
    }

    @Test fun aRecordingWithNoPausesKeepsTheWordsPlaces() {
        val words = Pauses.Words(listOf(1 to 100.0, 2 to 50.0, 3 to 150.0), 20)
        assertEquals(Pauses.estimate(words, 32_200), Pauses.place(words, 32.2, emptyList()))
        // With nothing said before it, the first verse stays at the start whatever pauses there are.
        val straight = Pauses.Words(listOf(1 to 100.0, 2 to 100.0), 0)
        val got = Pauses.place(straight, 20.2, listOf(Pauses.Pause(1.0, 0.5), Pauses.Pause(10.6, 0.6)))
        assertEquals(listOf(1 to 0L, 2 to 10_600L), got)
        assertTrue(abs(Pauses.place(emptyList(), 0.0, 10.0, emptyList(), pin = true).size) == 0)
    }
}
