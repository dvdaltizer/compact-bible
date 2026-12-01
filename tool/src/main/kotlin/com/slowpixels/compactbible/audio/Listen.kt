package com.slowpixels.compactbible.audio

import com.slowpixels.compactbible.data.Assets
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Chapter
import com.thelightphone.sdk.audio.LightAudio
import com.thelightphone.sdk.audio.LightAudioErrorKind
import com.thelightphone.sdk.audio.LightAudioItem
import com.thelightphone.sdk.audio.LightAudioPlayback
import com.thelightphone.sdk.audio.LightAudioPlayer
import com.thelightphone.sdk.audio.LightAudioSource
import com.thelightphone.sdk.audio.LightAudioUsage
import com.thelightphone.sdk.audio.LightMediaMetadata
import com.thelightphone.sdk.audio.LightPlayerSpec
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The Bible read aloud: Bob Hays' reading of the Berean Standard Bible (public domain), streamed a chapter at a time
 * from openbible.com through LightOS's own player, so it goes on with the screen off and shows on the lock screen.
 * Each verse's start time comes with the tool (assets/bsb_audio_times.txt, measured from the sound itself by
 * scripts/audio_times.py), so the reader can follow along verse by verse; while it plays, the page shows the BSB, the
 * words being heard. A jump to a verse is asked for by assets/bsb_audio_seeks.txt ([jump]): the player finds a time in
 * these recordings only roughly, and that file says where each jump lands and how far out its clock is afterwards.
 *
 * Someone reading the ESV hears Crossway's own recording instead ([State.esv]), through the ESV API with their code.
 * It comes with no verse times. So each verse is first placed by its words, and then, while the tool is on the screen,
 * the recording is listened to for the reader's pauses and each verse moved to one ([Pauses], [Sound]): the bar
 * follows those. Nothing is kept on the phone (the times are held while the tool runs, never the words or the sound):
 * Crossway allows no more than 500 verses there, so the player streams without a cache (one player setup serves both).
 */
object Listen {
    data class State(
        val book: String = "",
        val chapter: Int = 0,
        val playing: Boolean = false,
        /** Asked to play and not playing yet: loading or buffering. */
        val waiting: Boolean = false,
        /** The verse being read now, or 0. */
        val verse: Int = 0,
        val error: String? = null,
        /** When the sleep timer stops the reading (wall clock), or null. */
        val sleepAt: Long? = null,
        /** Stop at the end of this chapter. */
        val sleepChapter: Boolean = false,
        /** Crossway's ESV recording, not the BSB: its verses are placed by their words, and then by the reader's pauses ([Pauses]). */
        val esv: Boolean = false,
        /** Still loading after a while: the recording's site may be slow or down (the player takes about 40 s to give up). */
        val slow: Boolean = false,
    ) {
        /** Where the recording comes from, in a message. */
        val site get() = if (esv) "Crossway" else "openbible.com"
        val active get() = book.isNotEmpty()
    }

    val state = MutableStateFlow(State())

    /** Goes up each time a press sends the reading back to the start of its chapter: the page showing it goes back to the top too. */
    val restarts = MutableStateFlow(0)

    // Made when first needed: the reading's helpers below are used where there's no main thread (the unit tests).
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private var audio: LightAudio? = null
    private var owner: Any? = null
    private var player: LightAudioPlayer? = null
    private var watching: Job? = null
    private var sleeper: Job? = null
    /** Play was asked for and hasn't been answered by the player yet. */
    private var wanted = false
    /**
     * The player has been emptied for an ESV chapter whose address is still being asked for. Its last word about the
     * reading before ("playing", then "nothing here") is about that one, and mustn't be taken for this one's.
     */
    private var emptied = false
    private var assets: Assets? = null
    /** The address of the ESV's recording of a chapter (the owner's code, Crossway's service); set by whoever has the code. */
    var esvUrl: ((String, Int) -> String)? = null
    /** The ESV chapter as it's read, so its verses can be placed in Crossway's recording; set by whoever has the ESV. */
    var esvChapter: (suspend (String, Int) -> Chapter?)? = null
    /**
     * The tool is on the screen (its screens say so). Only then is an ESV recording fetched to be listened to: that's
     * for the bar, and a second fetch of every chapter isn't spent on a bar nobody can see.
     */
    var onScreen = true
    /**
     * The ESV chapters heard, by "JHN 3", and their verses' start times: placed by their words at first, and by the
     * reader's pauses once the recording has been listened to ([esvHeard]). Times only, never the text.
     */
    private val esvTimes = mutableMapOf<String, List<Pair<Int, Long>>>()
    /** Where each ESV recording queued is fetched from, by its id ("esv:JHN:3"): the player's queue doesn't give it back. */
    private val esvAddress = mutableMapOf<String, String>()
    /** An ESV chapter placed by its words and not yet by its pauses: what listening to it needs. Numbers only. */
    private class Placed(val words: Pauses.Words, val length: Long)
    private val esvWords = mutableMapOf<String, Placed>()
    /** The ESV chapters whose recordings have been listened to. */
    private val esvHeard = mutableSetOf<String>()
    /** How many times a chapter's recording couldn't be listened to, and when it may next be tried (on [now]'s clock). */
    private val esvFailed = mutableMapOf<String, Int>()
    private val esvRetryAt = mutableMapOf<String, Long>()
    /** How many recordings the phone couldn't open at all. */
    private var esvDeaf = 0
    private var placing: Job? = null
    private var placingKey: String? = null
    private var starting: Job? = null
    private var slowJob: Job? = null
    private var esvTopping: Job? = null

    /** The recording [follow] last saw playing ("bsb:JHN:3"). */
    private var heardId: String? = null
    /** The last recording's place, which the player goes on giving for a moment after a change; -1 once it has moved on. */
    private var stale = -1L
    /** The place last seen in this recording, to tell when something else (the lock screen) moved it; -1 for none. */
    private var last = -1L
    /** How far the player's clock is ahead of the sound, in ms: set by a jump, and nothing in a recording played from its start. */
    private var ahead = 0L
    /** The verse just jumped to, shown until the player's place says so itself. */
    private var hold: Hold? = null
    /** Until then (on [now]'s clock) not playing means waiting: a jump stops the sound for a moment while more is fetched. */
    private var busyUntil = 0L
    private var settling: Job? = null
    /** Until then the length the player gives may still be the last recording's. */
    private var lengthFreshAt = 0L

    /** A jump to [verse]: the player was sent to [far] and then back to [at], and shows the verse from there. */
    private class Hold(val verse: Int, val far: Long, val at: Long)

    /** How to jump to a verse: ask the player for [at] ms, and its clock then runs [ahead] ms ahead of the sound. */
    class Seek(val verse: Int, val at: Long, val ahead: Long)

    private fun now() = System.nanoTime() / 1_000_000

    /**
     * Chapters queued after the one playing, so the reading goes straight on as a reader would: about two hours, as it
     * can only be topped up while the tool is open.
     */
    private const val AHEAD = 30
    /** The ESV's chapters are fetched ahead only a little: each address is one of the day's 5,000 requests. */
    private const val AHEAD_ESV = 2
    private const val ID = "bsb:"
    private const val ESV_ID = "esv:"
    // No cache: the ESV may not be kept on the phone, and a live reading's player setup can't change, so the BSB streams too.
    private val SPEC = LightPlayerSpec(
        usage = LightAudioUsage.Speech,
        playback = LightAudioPlayback.Detached,
    )

    /** Each chapter's verse start times in milliseconds, by "GEN 1". */
    private val times: Map<String, List<Pair<Int, Long>>> by lazy {
        runCatching { parseTimes(assets!!("bsb_audio_times.txt").toString(Charsets.UTF_8)) }.getOrDefault(emptyMap())
    }

    fun parseTimes(text: String): Map<String, List<Pair<Int, Long>>> = text.lineSequence().mapNotNull { line ->
        val (key, rest) = line.split('\t').takeIf { it.size == 2 } ?: return@mapNotNull null
        key to rest.split(' ').mapNotNull { p ->
            val (v, s) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            v.toInt() to Math.round(s.toDouble() * 1000)
        }
    }.toMap()

    /** Each chapter's line of bsb_audio_seeks.txt, by "GEN 1": taken apart only when a jump in that chapter is asked for. */
    private val seekLines: Map<String, String> by lazy {
        runCatching {
            assets!!("bsb_audio_seeks.txt").toString(Charsets.UTF_8).lineSequence().mapNotNull { line ->
                line.indexOf('\t').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) }
            }.toMap()
        }.getOrDefault(emptyMap())
    }
    private var seeksKey: String? = null
    private var seeksNow: List<Seek> = emptyList()

    /** "1:4100:0 2:8210:120 3:18580:-40" → how to jump to each verse. */
    fun parseSeeks(line: String): List<Seek> = line.split(' ').mapNotNull { p ->
        val n = p.split(':').takeIf { it.size == 3 }?.map { it.toLongOrNull() ?: return@mapNotNull null } ?: return@mapNotNull null
        Seek(n[0].toInt(), n[1], n[2])
    }

    private fun seeksFor(book: String, chapter: Int): List<Seek> {
        val key = "$book $chapter"
        if (seeksKey != key) { seeksNow = seekLines[key]?.let(::parseSeeks).orEmpty(); seeksKey = key }
        return seeksNow
    }

    fun hasAudio(book: String) = Canon.order(book) < 66

    /**
     * A screen is up in a new window. The player's connection lives with the window that made it, so a reading still
     * going from before (the tool was closed with it playing) is joined again here.
     */
    fun attach(by: Any, audio: LightAudio, assets: Assets) {
        // A window that went without saying so (LightOS can drop one) leaves its connection behind: let it go first, as
        // only one may exist at a time.
        if (owner !== by) { watching?.cancel(); placing?.cancel(); player?.release(); player = null }
        this.assets = assets
        this.audio = audio
        owner = by
        if (state.value.active) connect()
    }

    /** That window is going: let go of its connection. The reading itself goes on, and the lock screen has it. */
    fun detach(by: Any) {
        if (by !== owner) return
        watching?.cancel()
        placing?.cancel()
        player?.release()
        player = null
        audio = null
        owner = null
    }

    private fun connect(): LightAudioPlayer? {
        player?.let { return it }
        val a = audio ?: return null
        val p = runCatching { a.newPlayer(SPEC) }.getOrNull() ?: return null
        player = p
        // What was last seen is from a connection now gone, perhaps long ago.
        last = -1
        watching?.cancel()
        watching = scope.launch {
            if (!p.awaitReady()) { state.value = state.value.copy(playing = false, waiting = false, error = "Couldn't play"); return@launch }
            launch {
                combine(p.isPlaying, p.currentMediaItemIndex, p.positionMs) { playing, index, ms -> Triple(playing, index, ms) }
                    .collect { (playing, index, ms) -> follow(p, playing, index, ms) }
            }
            launch {
                p.error.collect { e ->
                    if (e == null) return@collect
                    wanted = false
                    busyUntil = 0
                    slowJob?.cancel()
                    state.value = state.value.copy(playing = false, waiting = false, slow = false,
                        error = if (e.kind == LightAudioErrorKind.Source) "Couldn't reach ${state.value.site}. " +
                            "Check the internet, or try again later." else "Couldn't play")
                }
            }
        }
        return p
    }

    /** Where the player is: which chapter, which verse. The verse changes only every few seconds, and only then does anything redraw. */
    private fun follow(p: LightAudioPlayer, playing: Boolean, index: Int, ms: Long) {
        if (playing && !emptied) wanted = false
        val item = p.queue.value.getOrNull(index)
        val place = item?.id?.let(::placeOf)
        val s = state.value
        val waiting = !playing && (wanted || now() < busyUntil)
        if (place == null) {
            if (emptied) state.value = s.copy(playing = false, waiting = true)
            else if (!wanted && s.active && index < 0) state.value = State(sleepAt = s.sleepAt)
            else state.value = s.copy(playing = playing, waiting = waiting)
            return
        }
        val (book, chapter) = place
        val esv = item.id.startsWith(ESV_ID)
        val moved = book != s.book || chapter != s.chapter
        if (item.id != heardId) {
            // Another recording has begun. Until the player next looks (four times a second) it goes on giving the last
            // one's place and length. A recording played from its start keeps exact time.
            heardId = item.id
            stale = ms
            last = -1
            ahead = 0
            hold = null
            if (p.durationMs.value > 0) lengthFreshAt = now() + 600
        }
        if (ms != stale) stale = -1
        val at = if (stale >= 0) 0L else ms
        if (ms != hold?.far) {
            // Moved by something else (the lock screen's buttons): back, or a long way on, the player looked the place up
            // afresh and its clock is out by an amount nobody worked out. The chapter's usual amount is the best guess.
            if (!esv && last >= 0 && (at < last - 1_000 || at > last + 50_000)) { ahead = usualAhead(book, chapter); hold = null }
            last = at
        }
        val found = if (esv) esvVerseAt(p, book, chapter, at) else verseAt(book, chapter, at - ahead)
        val h = hold
        val verse = when {
            h == null -> found
            ms == h.far || (found < h.verse && at in h.at..h.at + HOLD) -> h.verse
            else -> { hold = null; found }
        }
        state.value = s.copy(book = book, chapter = chapter, playing = playing, waiting = waiting, esv = esv, verse = verse,
            error = if (playing) null else s.error, slow = s.slow && !playing)
        if (moved) topUp(p, index)
    }

    /** How far out the clock usually is after a jump in this chapter: the middle one of its verses' amounts. */
    private fun usualAhead(book: String, chapter: Int): Long =
        seeksFor(book, chapter).map { it.ahead }.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }

    /** A verse jumped to is shown this long (ms of the recording) though the player's place is still a moment short of it. */
    private const val HOLD = 400L
    /** After a jump while it plays, not playing is taken for waiting this long (ms). */
    private const val BUSY = 6_000L

    /** A jump while it plays stops the sound for a moment while more is fetched: that's waiting, not a pause. */
    private fun busy() {
        val s = state.value
        if (!s.playing && !s.waiting) return
        busyUntil = now() + BUSY
        settling?.cancel()
        settling = scope.launch {
            delay(BUSY + 50)
            player?.let { follow(it, it.isPlaying.value, it.currentMediaItemIndex.value, it.positionMs.value) }
        }
    }

    /**
     * Keeps [AHEAD] chapters queued after the one playing, so the reading never runs out. Only ever added to at the end:
     * an item's place in the queue never changes, so the chapter playing is always read right.
     */
    private fun topUp(p: LightAudioPlayer, index: Int) {
        val q = p.queue.value
        if (state.value.sleepChapter) return
        if (state.value.esv) { topUpEsv(p); return }
        var last = q.lastOrNull()?.id?.let(::placeOf) ?: return
        for (i in q.size - 1 - index until AHEAD) {
            val next = after(last.first, last.second) ?: break
            p.addMediaItem(item(next.first, next.second))
            last = next
        }
    }

    /** The ESV's next chapters, a few ahead: each address is asked of Crossway, off the main thread. */
    private fun topUpEsv(p: LightAudioPlayer) {
        if (esvTopping?.isActive == true) return
        val resolve = esvUrl ?: return
        esvTopping = scope.launch {
            while (state.value.esv && !state.value.sleepChapter) {
                val q = p.queue.value
                if (q.size - 1 - p.currentMediaItemIndex.value.coerceAtLeast(0) >= AHEAD_ESV) break
                val last = q.lastOrNull()?.id?.let(::placeOf) ?: break
                val next = after(last.first, last.second) ?: break
                val url = runCatching { withContext(Dispatchers.IO) { resolve(next.first, next.second) } }.getOrNull() ?: break
                if (!state.value.esv) break
                p.addMediaItem(esvItem(next.first, next.second, url))
                // The queue the player reports catches up a moment after each change.
                withTimeoutOrNull(5_000) { p.queue.first { it.size > q.size } } ?: break
            }
        }
    }

    private fun verseAt(book: String, chapter: Int, ms: Long): Int = at(times["$book $chapter"], ms)

    /**
     * The verse in [list] being read at [ms]; 0 before the first. The player says where it is four times a second, so
     * a verse is shown from 150 ms before its start: the bar then moves between that much early and a tenth late.
     */
    private fun at(list: List<Pair<Int, Long>>?, ms: Long): Int = list?.lastOrNull { it.second <= ms + 150 }?.first ?: 0

    /**
     * The ESV verse being read, once its chapter's verses are placed; until then 0. They're placed meanwhile, and the
     * recording is listened to after that, if it hasn't been.
     */
    private fun esvVerseAt(p: LightAudioPlayer, book: String, chapter: Int, ms: Long): Int {
        val key = "$book $chapter"
        val list = esvTimes[key]
        if (list == null || mayListen(key)) place(p, book, chapter)
        return at(list, ms)
    }

    /** A chapter whose words couldn't be had is asked for again after this long (ms), not at the player's every look. */
    private const val ASK_AGAIN = 20_000L
    /** A recording that couldn't be fetched is tried again after this long (ms): [TRIES] times in all, and then left. */
    private const val FETCH_AGAIN = 60_000L
    private const val TRIES = 2
    /** How long a recording may take to fetch (ms), and then to be listened to. */
    private const val FETCH = 60_000L
    private const val HEAR = 90_000L
    /** After this many recordings the phone couldn't open, no more are fetched for it to try. */
    private const val DEAF = 2

    /** Whether the recording of the ESV chapter [key] ("JHN 3") is still to be listened to, and may be now. */
    private fun mayListen(key: String) =
        onScreen && esvDeaf < DEAF && key !in esvHeard && (esvFailed[key] ?: 0) < TRIES && now() >= (esvRetryAt[key] ?: 0L)

    /**
     * Places an ESV chapter's verses, off the main thread: by their words first, and the bar shows as soon as they are;
     * then by the reader's pauses, and the bar goes by those. One chapter at a time, the one playing: asked for another,
     * it leaves the one it was on.
     */
    private fun place(p: LightAudioPlayer, book: String, chapter: Int) {
        val key = "$book $chapter"
        if (placing?.isActive == true) {
            if (placingKey == key) return
            placing?.cancel()
        }
        if (now() < (esvRetryAt[key] ?: 0L)) return
        placingKey = key
        placing = scope.launch {
            if (esvTimesFor(p, book, chapter) == null) { esvRetryAt[key] = now() + ASK_AGAIN; return@launch }
            show(p, book, chapter)
            if (!mayListen(key)) return@launch
            val heard = listen(book, chapter) ?: return@launch
            esvTimes[key] = heard
            esvHeard += key
            esvWords.remove(key)
            show(p, book, chapter)
        }
    }

    /** The times of an ESV chapter have just been worked out: if it's the one playing, the bar goes to the verse being read. */
    private fun show(p: LightAudioPlayer, book: String, chapter: Int) {
        // While a reading is being started its place isn't known yet, and a verse jumped to is shown until the player is
        // there: the player's next look puts the bar right in both.
        if (starting?.isActive == true || hold != null) return
        val s = state.value
        if (s.esv && s.book == book && s.chapter == chapter) state.value = s.copy(verse = at(esvTimes["$book $chapter"], where(p)))
    }

    /**
     * An ESV chapter's verse start times: those already worked out, or else placed by its words ([Pauses.estimate]).
     * That needs the recording's length, so it waits while that chapter is the one playing, and the chapter itself, which
     * the reader has usually fetched already.
     */
    private suspend fun esvTimesFor(p: LightAudioPlayer, book: String, chapter: Int): List<Pair<Int, Long>>? {
        val key = "$book $chapter"
        esvTimes[key]?.let { return it }
        val length = lengthOf(p, "$ESV_ID$book:$chapter", 30_000) ?: return null
        val get = esvChapter ?: return null
        val words = try {
            withContext(Dispatchers.IO) { get(book, chapter)?.let { Pauses.words(it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (words == null || words.verses.isEmpty()) return null
        // Someone else asking may have got there meanwhile, and the recording may even have been listened to since.
        esvTimes[key]?.let { return it }
        esvWords[key] = Placed(words, length)
        return Pauses.estimate(words, length).also { esvTimes[key] = it }
    }

    /**
     * An ESV chapter's verse start times by the reader's pauses: its recording is fetched once more and listened to
     * ([Sound]), and nothing of it is kept. Null when that can't be done: the times its words gave then stand.
     */
    private suspend fun listen(book: String, chapter: Int): List<Pair<Int, Long>>? {
        val key = "$book $chapter"
        val placed = esvWords[key]
        val url = esvAddress["$ESV_ID$book:$chapter"]
        if (placed == null || url == null) return failed(key)
        val bytes = try {
            withTimeoutOrNull(FETCH) { Sound.fetch(url) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Too big to hold, too: this is only for the bar, and the reading goes on.
            null
        } ?: return failed(key)
        val loud = withTimeoutOrNull(HEAR) { Sound.loudness(bytes) }
        // The phone couldn't open it, or took too long: not a thing that trying again mends.
        if (loud == null) { esvDeaf++; esvFailed[key] = TRIES; return null }
        // What was listened to and what the player plays must be the same recording, start to end.
        if (abs(loud.length - placed.length) > maxOf(2_000L, placed.length / 50)) { esvFailed[key] = TRIES; return null }
        return withContext(Dispatchers.Default) { Pauses.place(placed.words, loud.length / 1000.0, Pauses.pauses(loud.db)) }
    }

    /** A recording couldn't be fetched: counted, and not tried again for a while. */
    private fun failed(key: String): List<Pair<Int, Long>>? {
        esvFailed[key] = (esvFailed[key] ?: 0) + 1
        esvRetryAt[key] = now() + FETCH_AGAIN
        return null
    }

    /**
     * How long the recording [id] is, in ms, once it's the one playing; null if that doesn't come within [wait] ms. The
     * player won't jump before it knows this, and at a change of chapter it goes on giving the last one's for a moment.
     */
    private suspend fun lengthOf(p: LightAudioPlayer, id: String, wait: Long): Long? = withTimeoutOrNull(wait) {
        combine(p.queue, p.currentMediaItemIndex) { q, i -> q.getOrNull(i)?.id == id }.first { it }
        (lengthFreshAt - now()).takeIf { it > 0 }?.let { delay(it) }
        combine(p.queue, p.currentMediaItemIndex, p.durationMs) { q, i, d -> if (q.getOrNull(i)?.id == id) d else 0L }.first { it > 0 }
    }

    /**
     * Plays [book] [chapter] from [verse] (0: the start, with its title): the BSB, or with [esv] Crossway's ESV recording,
     * from where the verse is placed in it then (by its words, or by the reader's pauses if that chapter has been
     * listened to since the tool was opened). With [only] it stops at the chapter's end. Needs a screen up, as LightOS's
     * player does.
     */
    fun play(book: String, chapter: Int, verse: Int = 0, speed: Float = 1f, esv: Boolean = false, only: Boolean = false) {
        if (!hasAudio(book)) return
        val p = connect() ?: run { state.value = state.value.copy(error = "Couldn't play"); return }
        // From a verse on, nothing is heard until the player is there. A reading still going would go straight on into
        // the new chapter and give its first words before the jump, so it stops first.
        if (verse > 1) p.pause()
        wanted = true
        emptied = false
        busyUntil = 0
        starting?.cancel()
        esvTopping?.cancel()
        // A recording being listened to for another chapter's bar isn't wanted now; this chapter's own goes on.
        if (!esv || placingKey != "$book $chapter") placing?.cancel()
        state.value = State(book, chapter, playing = false, waiting = true, sleepAt = state.value.sleepAt, sleepChapter = only, esv = esv)
        watchForSlow()
        if (esv) {
            val resolve = esvUrl ?: run { state.value = state.value.copy(waiting = false, error = "Couldn't play"); return }
            // Whatever played before goes at once, so its last events can't be taken for the new reading.
            emptied = true
            p.setMediaQueue(emptyList())
            starting = scope.launch {
                val url = try {
                    withContext(Dispatchers.IO) { resolve(book, chapter) }
                } catch (e: CancellationException) {
                    // Another reading was asked for meanwhile: this one mustn't write its trouble over that one.
                    throw e
                } catch (e: Exception) {
                    wanted = false
                    emptied = false
                    state.value = state.value.copy(waiting = false, error = e.message ?: "Couldn't play")
                    return@launch
                }
                fun still() = state.value.let { it.esv && it.book == book && it.chapter == chapter }
                if (!still()) return@launch
                emptied = false
                begin(p, "$ESV_ID$book:$chapter")
                p.setMediaQueue(listOf(esvItem(book, chapter, url)))
                p.speed = speed
                if (verse > 1) {
                    val start = esvTimesFor(p, book, chapter)?.firstOrNull { it.first >= verse }
                    if (!still()) return@launch
                    if (start != null && start.second > 0) {
                        hold = Hold(start.first, -1, start.second)
                        last = start.second
                        p.seekTo(start.second)
                    }
                }
                if (wanted) p.play()
                topUpEsv(p)
            }
            return
        }
        val chapters = mutableListOf(book to chapter)
        while (!only && chapters.size <= AHEAD) chapters += after(chapters.last().first, chapters.last().second) ?: break
        begin(p, "$ID$book:$chapter")
        p.setMediaQueue(chapters.map { (b, c) -> item(b, c) })
        p.speed = speed
        val start = if (verse > 1) times["$book $chapter"]?.firstOrNull { it.first >= verse } else null
        if (start == null) { p.play(); return }
        // The player can't find a place before it knows how long the chapter is.
        starting = scope.launch {
            val known = lengthOf(p, "$ID$book:$chapter", 20_000) != null
            val now = state.value
            if (now.esv || now.book != book || now.chapter != chapter) return@launch
            if (known) jump(p, book, chapter, start.first, start.second)
            if (wanted) p.play()
        }
    }

    /**
     * The recording [id] is about to play from its start: no jump has been made in it, and until the player's place
     * moves it is still the last recording's. [follow] does the same when the player goes on to the next chapter by
     * itself; it is done here too because the same chapter played again looks no different to it.
     */
    private fun begin(p: LightAudioPlayer, id: String) {
        heardId = id
        stale = p.positionMs.value
        last = -1
        ahead = 0
        hold = null
        if (p.durationMs.value > 0) lengthFreshAt = now() + 600
    }

    /**
     * Sends the player to [verse] of the BSB chapter playing. Asked for a time, the player finds it in a table of a
     * hundred points in the recording and lands near it, its clock then out by a fixed amount: both were worked out
     * for every verse (assets/bsb_audio_seeks.txt). That holds only when the player looks the time up, not when it
     * already has that part loaded and steps to it; so it is sent a second further on first, which drops what it had
     * before there, and then back. Without the table (or at the very end) it is simply sent to [fallback] ms.
     */
    private fun jump(p: LightAudioPlayer, book: String, chapter: Int, verse: Int, fallback: Long) {
        val seek = seeksFor(book, chapter).firstOrNull { it.verse == verse }
        val far = seek?.let { minOf(it.at + 1_000, p.durationMs.value - 500) }?.takeIf { it > seek.at + 100 }
        val at = seek?.at ?: fallback
        busy()
        if (far != null) ahead = seek.ahead
        hold = Hold(verse, far ?: -1, at)
        last = at
        state.value = state.value.copy(verse = verse)
        if (far != null) p.seekTo(far)
        p.seekTo(at)
    }

    fun toggle() {
        val s = state.value
        if (!s.active) return
        val p = player ?: connect() ?: return
        if (s.error != null) { play(s.book, s.chapter, s.verse, p.speed, s.esv, s.sleepChapter); return }
        // Stopped at a chapter's end (the sleep timer): play goes on to the next, not round again.
        val ended = !s.playing && !s.waiting && stale < 0 && p.durationMs.value > 0 && p.positionMs.value >= p.durationMs.value - 1_000
        if (ended) {
            state.value = s.copy(sleepChapter = false)
            after(s.book, s.chapter)?.let { (b, c) -> play(b, c, 0, p.speed, s.esv) }
            return
        }
        // The player can answer inside pause() or play(), and the state it reports then is newer than [s]: write over
        // the state as it is now, never the copy from before, or the button stays on PAUSE for good.
        if (s.playing || s.waiting || wanted) {
            wanted = false
            busyUntil = 0
            p.pause()
            state.value = state.value.copy(playing = false, waiting = false)
        } else {
            wanted = true
            p.play()
            state.value = state.value.let { it.copy(waiting = !it.playing) }
            watchForSlow()
        }
    }

    /** After this long still loading (ms), the page says so. */
    private const val SLOW = 12_000L
    /**
     * After this long (ms) with no sound and no word of trouble, the wait is over. A site the player can't reach it
     * gives up on in about 40 seconds, and says so. Silence beyond that means something the tool can't see told it to
     * hold: a headset's or the lock screen's pause while it loaded, or a call that has the speaker. The kit tells
     * whether sound is moving, not whether the player means to play.
     */
    private const val UNANSWERED = 60_000L

    /**
     * Watches a play that was asked for. After [SLOW] still loading, the page says so. After [UNANSWERED] the waiting
     * ends: the reading is paused for real, so PLAY is there to start it and nothing starts by itself later.
     */
    private fun watchForSlow() {
        slowJob?.cancel()
        state.value = state.value.copy(slow = false)
        slowJob = scope.launch {
            delay(SLOW)
            val s = state.value
            if (s.waiting && s.error == null) state.value = s.copy(slow = true)
            delay(UNANSWERED - SLOW)
            if (!wanted) return@launch
            wanted = false
            busyUntil = 0
            player?.pause()
            state.value = state.value.copy(playing = false, waiting = false, slow = false)
        }
    }

    /**
     * The verse before or after the one being read (before the first: the chapter's start, with its title; after the
     * last: the next chapter). For the ESV before its verses are placed, 15 seconds back or on.
     */
    fun step(forward: Boolean) {
        val s = state.value
        val p = player ?: return
        // The player can't find a place in a recording before it knows how long it is.
        if (!s.active || p.durationMs.value <= 0 || now() < lengthFreshAt) return
        val list = (if (s.esv) esvTimes else times)["${s.book} ${s.chapter}"]
        if (list == null) {
            if (!s.esv) return
            val at = p.positionMs.value + if (forward) 15_000 else -15_000
            if (forward && at >= p.durationMs.value) chapter(true) else { busy(); p.seekTo(at.coerceAtLeast(0)) }
            return
        }
        val target = if (forward) list.firstOrNull { it.first > s.verse } else list.lastOrNull { it.first < s.verse }
        if (target == null) { if (forward) chapter(true) else restart(p); return }
        land(p, s, target)
    }

    /** The reading sent to [verse] of the chapter being read, playing or paused: a tap along the Listen page's bar. */
    fun toVerse(verse: Int) {
        val s = state.value
        val p = player ?: return
        if (!s.active || p.durationMs.value <= 0 || now() < lengthFreshAt) return
        val list = (if (s.esv) esvTimes else times)["${s.book} ${s.chapter}"] ?: return
        val target = list.firstOrNull { it.first >= verse } ?: list.lastOrNull() ?: return
        land(p, s, target)
    }

    /** To a verse's start, from the verse times: the ESV's placed ones, or the BSB's with its exact seek. */
    private fun land(p: LightAudioPlayer, s: State, target: Pair<Int, Long>) {
        if (s.esv) {
            busy()
            hold = Hold(target.first, -1, target.second)
            state.value = state.value.copy(verse = target.first)
            p.seekTo(target.second)
        } else jump(p, s.book, s.chapter, target.first, target.second)
    }

    /** Back to the start of the recording playing, which keeps exact time from there. */
    private fun restart(p: LightAudioPlayer) {
        busy()
        ahead = 0
        hold = null
        last = 0
        state.value = state.value.copy(verse = 0)
        restarts.value++
        p.seekTo(0)
    }

    /** The player's place in the recording playing, in ms: nothing yet just after a change, while it still gives the last one's. */
    private fun where(p: LightAudioPlayer) = if (stale >= 0) 0L else p.positionMs.value

    /** A chapter's first seconds (ms): back from within them goes to the chapter before, and from later to this one's start. */
    private const val OPENING = 3_000L

    /** The next chapter; or back to the start of this one, and from its first seconds to the chapter before. */
    fun chapter(forward: Boolean) {
        val s = state.value
        if (!s.active) return
        val p = player ?: connect() ?: return
        val to = if (forward) after(s.book, s.chapter) ?: return
        else before(s.book, s.chapter).takeIf { s.error != null || where(p) <= OPENING }
        if (to == null) { restart(p); return }
        val queued = p.queue.value.getOrNull(p.currentMediaItemIndex.value + 1)?.id?.let(::placeOf)
        // The one after is usually waiting in the queue already, and starts without a gap.
        if (forward && queued == to && s.error == null) { busy(); p.skipToNext(); return }
        val go = s.playing || s.waiting || s.error != null
        play(to.first, to.second, 0, p.speed, s.esv, s.sleepChapter)
        if (!go) { wanted = false; p.pause(); state.value = state.value.copy(waiting = false) }
    }

    fun speed(x: Float) { player?.speed = x }

    /** The verses timed in this chapter: how far along the reading is, without a clock ticking on the screen. */
    fun lastVerse(book: String, chapter: Int, esv: Boolean = false) =
        (if (esv) esvTimes else times)["$book $chapter"]?.lastOrNull()?.first ?: 0

    /** Stops the reading in [minutes]; null turns the timer off. */
    fun sleep(minutes: Int?) {
        sleeper?.cancel()
        state.value = state.value.copy(sleepChapter = false, sleepAt = minutes?.let { System.currentTimeMillis() + it * 60_000L })
        if (minutes != null) sleeper = scope.launch {
            delay(minutes * 60_000L)
            wanted = false
            player?.pause()
            state.value = state.value.copy(sleepAt = null)
        }
        topUpNow()
    }

    /** Stops when this chapter ends: the chapters queued after it are taken off, so the reading simply ends there. */
    fun sleepAtChapterEnd() {
        sleeper?.cancel()
        state.value = state.value.copy(sleepAt = null, sleepChapter = true)
        val p = player ?: return
        val i = p.currentMediaItemIndex.value
        if (i < 0) return
        // Counted once: the queue the player reports catches up a moment after each change.
        repeat(p.queue.value.size - (i + 1)) { p.removeMediaItem(i + 1) }
    }

    private fun topUpNow() { player?.let { topUp(it, it.currentMediaItemIndex.value.coerceAtLeast(0)) } }

    fun stop() {
        sleeper?.cancel()
        slowJob?.cancel()
        starting?.cancel()
        esvTopping?.cancel()
        settling?.cancel()
        placing?.cancel()
        esvAddress.clear()
        wanted = false
        emptied = false
        busyUntil = 0
        hold = null
        player?.let { it.stop(); it.setMediaQueue(emptyList()) }
        state.value = State()
    }

    /** The chapter after this one, through the 66 books read aloud; null after Revelation 22. */
    fun after(book: String, chapter: Int): Pair<String, Int>? {
        val b = Canon.book(book) ?: return null
        return when {
            chapter < b.chapters -> book to chapter + 1
            Canon.order(book) < 65 -> Canon.books[Canon.order(book) + 1].code to 1
            else -> null
        }
    }

    /** The chapter before this one, across books. */
    fun before(book: String, chapter: Int): Pair<String, Int>? {
        val at = Canon.order(book)
        return when {
            chapter > 1 -> book to chapter - 1
            at in 1..65 -> Canon.books[at - 1].let { it.code to it.chapters }
            else -> null
        }
    }

    private fun item(book: String, chapter: Int) = LightAudioItem(
        source = LightAudioSource.UrlSource(url(book, chapter)),
        metadata = LightMediaMetadata(title = "${Canon.single(Canon.name(book), book)} $chapter", artist = "Berean Standard Bible, read by Bob Hays"),
        id = "$ID$book:$chapter",
        usage = LightAudioUsage.Speech,
    )

    /**
     * An ESV recording for the player's queue. Every one queued is made here, and where it's fetched from is remembered
     * until the reading is stopped ([esvAddress]), for listening to it.
     */
    private fun esvItem(book: String, chapter: Int, url: String): LightAudioItem {
        val id = "$ESV_ID$book:$chapter"
        esvAddress[id] = url
        return LightAudioItem(
            source = LightAudioSource.UrlSource(url),
            metadata = LightMediaMetadata(title = "${Canon.single(Canon.name(book), book)} $chapter", artist = "English Standard Version, from Crossway"),
            id = id,
            usage = LightAudioUsage.Speech,
        )
    }

    /** "bsb:JHN:3" or "esv:JHN:3" → JHN 3. */
    fun placeOf(id: String): Pair<String, Int>? {
        val rest = when {
            id.startsWith(ID) -> id.removePrefix(ID)
            id.startsWith(ESV_ID) -> id.removePrefix(ESV_ID)
            else -> return null
        }
        val (b, c) = rest.split(':').takeIf { it.size == 2 } ?: return null
        return c.toIntOrNull()?.let { b to it }
    }

    /** openbible.com's names for the books, in its files: BSB_01_Gen_001_H.mp3. */
    private val NAMES = listOf("Gen", "Exo", "Lev", "Num", "Deu", "Jos", "Jdg", "Rut", "1Sa", "2Sa", "1Ki", "2Ki", "1Ch", "2Ch",
        "Ezr", "Neh", "Est", "Job", "Psa", "Pro", "Ecc", "Sng", "Isa", "Jer", "Lam", "Ezk", "Dan", "Hos", "Jol", "Amo", "Oba",
        "Jon", "Mic", "Nam", "Hab", "Zep", "Hag", "Zec", "Mal", "Mat", "Mrk", "Luk", "Jhn", "Act", "Rom", "1Co", "2Co", "Gal",
        "Eph", "Php", "Col", "1Th", "2Th", "1Ti", "2Ti", "Tts", "Phm", "Heb", "Jas", "1Pe", "2Pe", "1Jn", "2Jn", "3Jn", "Jud", "Rev")

    fun url(book: String, chapter: Int): String {
        val i = Canon.order(book)
        return "https://openbible.com/audio/hays/BSB_%02d_%s_%03d_H.mp3".format(java.util.Locale.ROOT, i + 1, NAMES[i], chapter)
    }
}
