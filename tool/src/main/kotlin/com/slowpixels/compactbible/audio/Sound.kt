package com.slowpixels.compactbible.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Listens to a recording without playing it: fetches it, and works out how loud it is every hundredth of a second,
 * which is what [Pauses] finds the reader's pauses in. LightOS's player gives no way to hear what it plays, so the
 * recording is fetched a second time for this. It is held in memory only while it is measured: nothing of it is kept.
 */
internal object Sound {
    /** A recording's loudness every [Pauses.FRAME] (dB), and its length in ms. */
    class Loudness(val db: FloatArray, val length: Long)

    /** The longest recording taken, in bytes: Psalm 119, the longest chapter there is, comes to about 15 MB. */
    private const val MOST = 24L * 1024 * 1024

    /** The recording at [url], whole. Throws when it can't be had; stops between reads when cancelled. */
    suspend fun fetch(url: String): ByteArray = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.useCaches = false
            c.setRequestProperty("User-Agent", "CompactBible")
            // As it is: a recording gains nothing from being packed again, and its length is then known beforehand.
            c.setRequestProperty("Accept-Encoding", "identity")
            val status = c.responseCode
            if (status !in 200..299) throw IOException("HTTP $status")
            val size = c.contentLengthLong
            if (size > MOST) throw IOException("Too long")
            c.inputStream.use { stream ->
                if (size > 0) {
                    val all = ByteArray(size.toInt())
                    var have = 0
                    while (have < all.size) {
                        ensureActive()
                        val n = stream.read(all, have, minOf(CHUNK, all.size - have))
                        if (n < 0) throw IOException("Cut short")
                        have += n
                    }
                    all
                } else {
                    val chunk = ByteArray(CHUNK)
                    val out = ByteArrayOutputStream()
                    while (true) {
                        ensureActive()
                        val n = stream.read(chunk)
                        if (n < 0) break
                        out.write(chunk, 0, n)
                        if (out.size() > MOST) throw IOException("Too long")
                    }
                    out.toByteArray()
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private const val CHUNK = 64 * 1024

    /**
     * How loud the recording in [bytes] is, every hundredth of a second: the phone's own decoder turns it into sound,
     * faster than it would play, and none of it is heard. Null when the phone can't open it.
     */
    suspend fun loudness(bytes: ByteArray): Loudness? = withContext(Dispatchers.Default) {
        try {
            decode(bytes) { ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Whatever the decoder makes of it (out of memory too): this is only for the bar, and the reading goes on.
            null
        }
    }

    /** How long the decoder is waited for at each turn, in microseconds. */
    private const val WAIT = 10_000L
    /** After this many turns with nothing going in or coming out (about ten seconds), the decoder is given up on. */
    private const val IDLE = 500

    /** How a decoder hands its sound over. */
    private class Shape(val rate: Int, val channels: Int, val real: Boolean)

    private fun shape(format: MediaFormat): Shape? {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            else AudioFormat.ENCODING_PCM_16BIT
        if (rate < 8_000 || channels !in 1..8) return null
        return when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> Shape(rate, channels, false)
            AudioFormat.ENCODING_PCM_FLOAT -> Shape(rate, channels, true)
            else -> null
        }
    }

    /** [alive] is called at every turn, and throws when the work is no longer wanted. */
    private fun decode(bytes: ByteArray, alive: () -> Unit): Loudness? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(Held(bytes))
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    extractor.selectTrack(i)
                    format = f
                    break
                }
            }
            val mime = format?.getString(MediaFormat.KEY_MIME) ?: return null
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            val info = MediaCodec.BufferInfo()
            var shape: Shape? = null
            var meter: Pauses.Meter? = null
            var shorts = ShortArray(0)
            var reals = FloatArray(0)
            var fed = false
            var idle = 0
            while (true) {
                alive()
                var moved = false
                if (!fed) {
                    val i = c.dequeueInputBuffer(WAIT)
                    if (i >= 0) {
                        val buffer = c.getInputBuffer(i) ?: return null
                        val n = extractor.readSampleData(buffer, 0)
                        if (n < 0) {
                            c.queueInputBuffer(i, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        moved = true
                    }
                }
                val o = c.dequeueOutputBuffer(info, WAIT)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val next = shape(c.outputFormat) ?: return null
                    val was = shape
                    // A recording that changes its rate part way isn't one this can measure.
                    if (meter != null && was != null && (next.rate != was.rate || next.channels != was.channels || next.real != was.real)) return null
                    shape = next
                    moved = true
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val s = shape ?: shape(c.outputFormat)?.also { shape = it } ?: return null
                        val m = meter ?: Pauses.Meter(s.rate, s.channels).also { meter = it }
                        val out = c.getOutputBuffer(o) ?: return null
                        out.clear()
                        out.position(info.offset)
                        out.limit(info.offset + info.size)
                        out.order(ByteOrder.nativeOrder())
                        if (s.real) {
                            val n = info.size / 4
                            if (reals.size < n) reals = FloatArray(n)
                            out.asFloatBuffer().get(reals, 0, n)
                            m.add(reals, n)
                        } else {
                            val n = info.size / 2
                            if (shorts.size < n) shorts = ShortArray(n)
                            out.asShortBuffer().get(shorts, 0, n)
                            m.add(shorts, n)
                        }
                    }
                    c.releaseOutputBuffer(o, false)
                    moved = true
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                if (moved) idle = 0 else if (++idle > IDLE) return null
            }
            val m = meter ?: return null
            return Loudness(m.loudness(), m.length)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** A recording held in memory, for the phone's decoder to read from. */
    private class Held(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0 || position >= bytes.size) return -1
            val from = position.toInt()
            val n = minOf(size, bytes.size - from)
            bytes.copyInto(buffer, offset, from, from + n)
            return n
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() {}
    }
}
