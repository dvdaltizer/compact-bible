package com.slowpixels.compactbible.audio

import com.slowpixels.compactbible.data.Block
import com.slowpixels.compactbible.data.Chapter
import com.slowpixels.compactbible.data.HeadingKind
import com.slowpixels.compactbible.data.Span
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Where each verse starts in a recording that comes with no verse times (Crossway's ESV), found from the recording
 * itself. A reader stops for a moment between verses more often than not. So each verse is first put where its words
 * alone would have it ([estimate]), and then moved to the end of one of the reader's pauses near there ([place]): the
 * whole chapter is settled at once, so that every verse keeps a length its words could have.
 *
 * Tried on twelve ESV chapters whose verse starts had been measured from the sound: a bar placed by the words alone is
 * on the verse being read about 80% of the time, and one placed by the pauses about 97%. The same held on 238 chapters
 * of the BSB's recording that no setting here was chosen on.
 *
 * Nothing here touches Android: [Sound] does the listening, and the unit tests try all of this.
 */
object Pauses {
    /** The loudness is taken every hundredth of a second. */
    const val FRAME = 0.01

    // What a verse's marks add to its letters: a reader slows at each, and takes a breath before the next verse. Fitted
    // on the BSB's recording, whose verse starts are measured.
    private const val COMMA = 2.4392914780730504
    private const val COLON = 8.6838683661956
    private const val STOP = 7.958717164364895
    private const val DASH = 5.48006897630244
    private const val VERSE = 6.953005581106883

    /** The quiet after the last word of Crossway's recordings, in seconds: they end almost at once. */
    const val TAIL = 0.2

    /** How long [text] takes to say, in letters: its characters, and what its commas, stops and dashes add. */
    fun weight(text: String): Double {
        var commas = 0
        var colons = 0
        var stops = 0
        var dashes = 0
        for (ch in text) when (ch) {
            ',' -> commas++
            ';', ':' -> colons++
            '.', '?', '!' -> stops++
            '—', '–' -> dashes++
        }
        return text.length + COMMA * commas + COLON * colons + STOP * stops + DASH * dashes + VERSE
    }

    /**
     * A chapter as it's read aloud, in numbers only: each verse and its [weight], in order, and the letters said
     * [before] the first verse.
     */
    class Words(val verses: List<Pair<Int, Double>>, val before: Int)

    fun words(chapter: Chapter) = Words(chapter.verses.toSortedMap().map { (v, t) -> v to weight(t) }, before(chapter))

    /**
     * The letters read aloud before a chapter's first verse: a Psalm's title ("A Psalm of David"). Crossway's reader
     * announces no book or chapter, and the headings over a passage are the editors', not read.
     */
    fun before(chapter: Chapter): Int {
        var letters = 0
        for (block in chapter.blocks) {
            when (block) {
                is Block.Heading -> if (block.kind == HeadingKind.Title) letters += block.text.trim().removeSuffix(".").length
                is Block.Para -> if (block.spans.any { it is Span.Verse }) return letters
            }
        }
        return letters
    }

    /**
     * Each verse's start (ms) in a recording [length] ms long, from its words alone: the time is shared out by weight,
     * after the title's share. This shows until the recording has been listened to, and stands when it can't be.
     */
    fun estimate(words: Words, length: Long): List<Pair<Int, Long>> {
        val at = starts(DoubleArray(words.verses.size) { max(words.verses[it].second, 1.0) }, words.before.toDouble(), length / 1000.0, TAIL)
        return words.verses.mapIndexed { i, (v, _) -> v to Math.round(at[i] * 1000) }
    }

    private fun starts(weights: DoubleArray, title: Double, length: Double, tail: Double): DoubleArray {
        val pace = max(length - tail, 0.001) / (title + weights.sum())
        var at = title * pace
        return DoubleArray(weights.size) { i -> at.also { at += weights[i] * pace } }
    }

    /** A stretch of quiet in a recording: when it ends and how long it lasts, in seconds. */
    class Pause(val end: Double, val length: Double)

    /** A stretch this much quieter (dB) than the recording's loud moments is a pause. */
    private const val BELOW = 30.0
    /** The shortest quiet noticed at all, in seconds: shorter ones are the gaps inside words. */
    private const val LEAST = 0.12

    /**
     * The pauses in a recording, from its loudness every [FRAME] (dB). "Loud" is the level only a twentieth of the
     * recording is above, so it doesn't matter how loud the recording was made.
     */
    fun pauses(db: FloatArray): List<Pause> {
        if (db.isEmpty()) return emptyList()
        val sorted = db.copyOf().also { it.sort() }
        val rank = 0.95 * (sorted.size - 1)
        val lo = floor(rank).toInt()
        val hi = min(lo + 1, sorted.size - 1)
        val loud = sorted[lo].toDouble() + (sorted[hi].toDouble() - sorted[lo].toDouble()) * (rank - lo)
        val quiet = loud - BELOW
        val out = ArrayList<Pause>()
        var start = -1
        for (i in db.indices) {
            if (db[i] < quiet) {
                if (start < 0) start = i
            } else if (start >= 0) {
                if ((i - start) * FRAME >= LEAST) out += Pause(i * FRAME, (i - start) * FRAME)
                start = -1
            }
        }
        if (start >= 0 && (db.size - start) * FRAME >= LEAST) out += Pause(db.size * FRAME, (db.size - start) * FRAME)
        return out
    }

    /** What a pause is worth as a verse's start, for each second of it (up to [LONGEST]). */
    private const val WORTH = 2.0
    private const val LONGEST = 1.2
    /** The shortest pause a verse may start after, in seconds. */
    private const val SHORTEST = 0.25
    /** How far from where its words put it a verse's start is looked for, in seconds. */
    private const val REACH = 10.0
    /** What a verse costs for being longer or shorter than its words make it. */
    private const val STIFF = 1.0
    /** Two verses' starts are at least this far apart, in seconds. */
    private const val APART = 0.25
    private const val NEVER = 1e18

    /** Each verse's start (ms) in a recording [length] seconds long with these [pauses]: [estimate], moved to the pauses. */
    fun place(words: Words, length: Double, pauses: List<Pause>): List<Pair<Int, Long>> {
        val at = place(words.verses.map { it.second }, words.before.toDouble(), length, pauses, pin = words.before == 0)
        return words.verses.mapIndexed { i, (v, _) -> v to Math.round(at[i] * 1000) }
    }

    /**
     * Each verse's start, in seconds. Every verse may start at the end of a pause within [REACH] of where its words put
     * it, or stay there. Of all the ways to choose, the one is taken that costs least: a pause earns its length, and a
     * verse costs the more the further its length is from what its words make it. (Worked out a verse at a time, each
     * choice remembering the best way to have got there.)
     *
     * [title] is what's said before the first verse, in letters, and [tail] the quiet after the last word. With [pin]
     * the first verse stays where its words put it: a recording that starts straight in on verse 1.
     */
    fun place(weights: List<Double>, title: Double, length: Double, pauses: List<Pause>, pin: Boolean, tail: Double = TAIL): DoubleArray {
        val n = weights.size
        val w = DoubleArray(n) { max(weights[it], 1.0) }
        val est = starts(w, title, length, tail)
        if (n == 0) return est
        val heard = pauses.filter { it.length >= SHORTEST && it.end < length - 0.3 }
        if (heard.isEmpty()) return est

        // Each verse's choices, in order of time: the end of every pause near enough, and where its words put it.
        val times = ArrayList<DoubleArray>(n)
        val lengths = ArrayList<DoubleArray>(n)
        for (i in 0 until n) {
            val lo = est[i] - REACH
            val hi = est[i] + REACH
            val near = ArrayList<Pause>()
            if (!pin || i > 0) heard.filterTo(near) { it.end >= lo && it.end <= hi }
            near += Pause(est[i], 0.0)
            near.sortWith(compareBy<Pause> { it.end }.thenBy { it.length })
            times += DoubleArray(near.size) { near[it].end }
            lengths += DoubleArray(near.size) { near[it].length }
        }

        val first = est[0]
        val pace = (length - tail - first) / w.sum()
        val best = ArrayList<DoubleArray>(n)
        val from = ArrayList<IntArray>(n)
        best += DoubleArray(times[0].size) { j -> ((times[0][j] - first) / 3.0).let { it * it } - WORTH * min(lengths[0][j], LONGEST) }
        from += IntArray(times[0].size) { -1 }
        for (i in 1 until n) {
            val due = w[i - 1] * pace
            val before = times[i - 1]
            val cost = best[i - 1]
            val b = DoubleArray(times[i].size)
            val f = IntArray(times[i].size)
            for (j in b.indices) {
                val t = times[i][j]
                var least = NEVER
                var which = -1
                for (q in before.indices) {
                    if (before[q] >= t - APART) break
                    val off = t - before[q] - due
                    val c = cost[q] + STIFF * (off * off) / (due + 1.0)
                    if (c < least) { least = c; which = q }
                }
                b[j] = least - WORTH * min(lengths[i][j], LONGEST)
                f[j] = which
            }
            best += b
            from += f
        }

        val due = w[n - 1] * pace
        var least = NEVER
        var which = 0
        for (j in times[n - 1].indices) {
            val off = (length - tail) - times[n - 1][j] - due
            val c = best[n - 1][j] + STIFF * (off * off) / (due + 1.0)
            if (c < least) { least = c; which = j }
        }
        // No way through at all (verses too short to stand apart): they stay where their words put them.
        if (least >= NEVER) return est
        val out = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            out[i] = times[i][which]
            which = from[i][which]
        }
        return out
    }

    /**
     * Turns a recording's samples, as a decoder hands them over, into its loudness every [FRAME] (dB, with 0 the
     * loudest there can be): what [pauses] reads. [rate] samples a second, in [channels] heard as one.
     */
    class Meter(private val rate: Int, private val channels: Int) {
        private var db = FloatArray(8192)
        private var frames = 0
        /** Samples taken in all, each one all its channels together. */
        private var count = 0L
        /** Where the hundredth being filled ends, in samples: exact whatever the rate. */
        private var end = rate / 100L
        private var sum = 0.0
        private var filled = 0
        private var part = 0.0
        private var parts = 0

        /** The recording's length so far, in ms. */
        val length: Long get() = count * 1000 / rate

        fun add(samples: ShortArray, size: Int) { for (i in 0 until size) one(samples[i] / 32768.0) }

        fun add(samples: FloatArray, size: Int) { for (i in 0 until size) one(samples[i].toDouble()) }

        private fun one(x: Double) {
            part += x
            if (++parts < channels) return
            val v = part / channels
            part = 0.0
            parts = 0
            sum += v * v
            filled++
            if (++count < end) return
            if (frames == db.size) db = db.copyOf(frames * 2)
            db[frames++] = (10 * log10(sum / filled + 1e-10)).toFloat()
            sum = 0.0
            filled = 0
            end = (frames + 1L) * rate / 100
        }

        /** The loudness of every whole hundredth heard; a last part of one is left out. */
        fun loudness(): FloatArray = db.copyOf(frames)
    }
}
