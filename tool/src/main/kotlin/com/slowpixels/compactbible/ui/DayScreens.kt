package com.slowpixels.compactbible.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.Settings
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIconConfiguration
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.floor
import kotlinx.coroutines.delay

/** C. H. Spurgeon's Morning and Evening for today: running text set as the Bible is, with the day's verse at its head. */
class DevotionalScreen(sealed: SealedLightActivity) : Page(sealed) {
    private var evening by mutableStateOf(Hub.daily.isEvening())

    @Composable
    override fun ColumnScope.Body() {
        val today = remember { LocalDate.now() }
        val r = remember(today, evening) { Hub.daily.devotional(today, evening) }
        val s by Hub.settings.values.collectAsState()
        val family = readingFamily(s.font)
        val ink = LightThemeTokens.colors.content
        BackBar(if (evening) "Evening" else "Morning", back = { goBack() },
            right = LightBarButton.Text(if (evening) "MORNING" else "EVENING", onClick = { evening = !evening }))
        key(evening) {
            LightScrollView(Modifier.fillMaxWidth().weight(1f).padding(start = 1f.gridUnitsAsDp(), end = 0.5f.gridUnitsAsDp()), scrollState = rememberScrollState()) {
                if (r == null) { Note("No reading for today."); return@LightScrollView }
                LightText(today.format(DateTimeFormatter.ofPattern("EEEE d MMMM")).uppercase(), LightTextVariant.Detail, Modifier.fillMaxWidth(),
                    align = TextAlign.Center, lighten = true)
                val ref = remember(r) { Canon.parse(r.ref) }
                Column(Modifier.fillMaxWidth().press({ ref?.let { read(it, choose = true) } }).semantics(mergeDescendants = true) {}
                    .padding(top = 0.75f.gridUnitsAsDp(), bottom = 1.25f.gridUnitsAsDp()), horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.Text(r.key, color = ink, style = TextStyle(fontFamily = family, fontSize = (s.textSize + 2).sp,
                        lineHeight = ((s.textSize + 2) * 1.35f).sp, textAlign = TextAlign.Center))
                    LightText(r.ref.uppercase(), LightTextVariant.Detail, Modifier.padding(top = 0.5f.gridUnitsAsDp()), lighten = true)
                }
                for (para in r.text) androidx.compose.material3.Text(italics(para), color = ink,
                    style = TextStyle(fontFamily = family, fontSize = s.textSize.sp, lineHeight = (s.textSize * s.spacing.factor).sp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 0.75f.gridUnitsAsDp()))
                LightText("C. H. Spurgeon, Morning and Evening (1865)", LightTextVariant.Fine, Modifier.fillMaxWidth().padding(vertical = 1f.gridUnitsAsDp()),
                    align = TextAlign.Center, lighten = true)
            }
        }
    }
}

/**
 * The Bible read aloud: where it is, and the reading's controls along the foot. Nothing ticks: the screen changes only
 * when the verse does, and the sleep timer shows when it ends, not a countdown.
 */
class ListenScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val a by Listen.state.collectAsState()
        if (!a.active) {
            LaunchedEffect(this@ListenScreen) { goBack() }
            return
        }
        val name = remember(a.book) { Hub.bible()?.name(a.book) ?: Canon.name(a.book) }
        // The ESV's verses are placed a moment after its recording starts: asked again once a verse shows.
        val last = remember(a.book, a.chapter, a.esv, a.verse > 0) { Listen.lastVerse(a.book, a.chapter, a.esv) }
        val long = waitedLong(a)
        val s by Hub.settings.values.collectAsState()
        BackBar("Listen", back = { goBack() }, right = LightBarButton.Text("STOP", onClick = { Listen.stop(); goBack() }))
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp()), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LightText("${Canon.single(name, a.book)} ${a.chapter}", LightTextVariant.Heading, align = TextAlign.Center)
                // Where the reading is, between the arrows that take it a verse back or on.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // The ESV's recording, until its verses are placed by their words, moves by seconds.
                    val seconds = a.esv && a.verse == 0
                    if (a.error == null) VerseArrow(LightIcons.BACK, if (seconds) "15 seconds back" else "Verse before") { Listen.step(false) }
                    LightText(when {
                        a.error != null -> a.error!!
                        // The moment's wait after a jump to a verse isn't said: the verse stays.
                        a.waiting && (long || a.verse == 0) -> if (a.slow) "Still trying to reach ${a.site}…" else "Loading…"
                        a.verse > 0 && last > 0 -> "Verse ${a.verse} of $last"
                        a.verse > 0 -> "Verse ${a.verse}"
                        a.esv -> if (a.playing) "Reading" else "Paused"
                        else -> if (a.playing) "Starting" else "Paused"
                    }, LightTextVariant.Copy, Modifier.weight(1f), align = TextAlign.Center, lighten = true)
                    if (a.error == null) VerseArrow(LightIcons.ARROW_RIGHT, if (seconds) "15 seconds on" else "Verse after") { Listen.step(true) }
                }
                // How far through the chapter, by verses: tap along it to go to the verse there.
                if (a.error == null && a.verse > 0 && last > 0) VerseBar(a.verse, last)
                LightText(if (a.esv) "English Standard Version, from Crossway" else "Berean Standard Bible, read by Bob Hays",
                    LightTextVariant.Fine, Modifier.padding(top = 0.5f.gridUnitsAsDp()),
                    align = TextAlign.Center, lighten = true)
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
            Item("Speed", speedLabel(s.audioSpeed)) { open(::SpeedScreen) }
            Item("Sleep", when {
                a.sleepChapter -> "End of chapter"
                a.sleepAt != null -> "Until " + java.time.Instant.ofEpochMilli(a.sleepAt!!).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                    .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
                else -> "Off"
            }) { open(::SleepScreen) }
            Item("Read along") { read(Ref(a.book, a.chapter, maxOf(1, a.verse))) }
        }
        ListenBar(a)
    }
}

/**
 * A line as long as the chapter, drawn through to the verse being read. It moves only when the verse does. A tap goes
 * to the verse at that point: the line's width shared out equally among the verses.
 */
@Composable
private fun VerseBar(verse: Int, last: Int) {
    val colors = LightThemeTokens.colors
    Canvas(Modifier.fillMaxWidth().height(2.5f.gridUnitsAsDp()).padding(horizontal = 0.5f.gridUnitsAsDp())
        .semantics { contentDescription = "Verse $verse of $last. Tap along the line to go to another verse." }
        .pointerInput(last) {
            detectTapGestures { at ->
                val v = (floor(at.x / size.width * last).toInt() + 1).coerceIn(1, last)
                Listen.toVerse(v)
            }
        }) {
        val y = size.height / 2
        val thin = 1.dp.toPx()
        drawLine(colors.contentSecondary, Offset(0f, y), Offset(size.width, y), thin)
        drawLine(colors.content, Offset(0f, y), Offset(size.width * verse.coerceAtMost(last) / last, y), 3.dp.toPx(), cap = StrokeCap.Round)
    }
}

/** An arrow beside the verse being read. */
@Composable
private fun VerseArrow(icon: LightIconConfiguration, says: String, onClick: () -> Unit) =
    Box(Modifier.size(2.5f.gridUnitsAsDp()).press(onClick), contentAlignment = Alignment.Center) {
        LightIcon(icon, size = 1.5f, contentDescription = says)
    }

/**
 * The foot of a chapter being read aloud: back to its start (and from its first seconds to the chapter before), play
 * or pause, and on to the next chapter.
 */
@Composable
fun ListenBar(a: Listen.State) = LightBottomBar(listOf(
    LightBarButton.LightIcon(LightIcons.REWIND, onClick = { Listen.chapter(false) }, contentDescription = "Previous chapter"),
    LightBarButton.Text(when { a.error != null -> "TRY AGAIN"; a.playing || a.waiting -> "PAUSE"; else -> "PLAY" }, onClick = { Listen.toggle() }),
    LightBarButton.LightIcon(LightIcons.FAST_FORWARD, onClick = { Listen.chapter(true) }, contentDescription = "Next chapter"),
))

/**
 * True once the reading has been waited for long enough to say so. After a jump to a verse the player fetches that
 * part of the recording, which takes a moment and says nothing.
 */
@Composable
fun waitedLong(a: Listen.State): Boolean {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(a.waiting) {
        long = false
        if (a.waiting) { delay(1_500); long = true }
    }
    return a.waiting && long
}

/**
 * Spurgeon's text marks its italics _like this_, as CCEL's plain text does: they're set in italics. An underscore with
 * no partner (one, on 14 April) is left out.
 */
fun italics(text: String): AnnotatedString = buildAnnotatedString {
    val parts = text.split('_')
    // An even number of parts means one underscore had no partner: the last part then joins the one before it.
    val pieces = if (parts.size % 2 == 0) parts.dropLast(2) + (parts[parts.size - 2] + parts.last()) else parts
    for ((i, part) in pieces.withIndex()) if (i % 2 == 1) withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(part) } else append(part)
}

fun speedLabel(x: Float) = (if (x == x.toInt().toFloat()) x.toInt().toString() else x.toString()) + "×"

class SpeedScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        ListPage("Speed", back = { goBack() }) {
            for (x in Settings.SPEEDS) Choice(if (x == 1f) "1× (as read)" else speedLabel(x), s.audioSpeed == x) {
                Hub.settings.update { it.copy(audioSpeed = x) }
                Listen.speed(x)
                goBack()
            }
        }
    }
}

class SleepScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val a by Listen.state.collectAsState()
        ListPage("Sleep", back = { goBack() }) {
            Choice("Off", a.sleepAt == null && !a.sleepChapter) { Listen.sleep(null); goBack() }
            for (m in listOf(15, 30, 45, 60)) Choice("$m minutes", false) { Listen.sleep(m); goBack() }
            Choice("End of chapter", a.sleepChapter) { Listen.sleepAtChapterEnd(); goBack() }
        }
    }
}
