package com.slowpixels.compactbible.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Daily
import com.slowpixels.compactbible.data.Plan
import com.slowpixels.compactbible.data.ReadingFont
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.audio.DefaultLightAudio
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The reading type the settings ask for: LightOS's own, or the phone's serif. */
@Composable
fun readingFamily(font: ReadingFont): FontFamily =
    if (font == ReadingFont.Serif) FontFamily.Serif else LightThemeTokens.typography.paragraph.fontFamily ?: FontFamily.Default

/**
 * Home: the day's verse, large and still, with the day's reading and plan under it. Read, Search and the books along
 * the foot. Nothing here changes until tomorrow.
 */
@InitialScreen
class HomeScreen(sealed: SealedLightActivity) : Page(sealed) {
    /** Counts each return, so "today" is looked at afresh: the tool can sit open overnight. */
    private val back = mutableIntStateOf(0)

    init { Hub.attach(this, lightContext, DefaultLightAudio(sealed)) }

    override fun willShow() {
        super.willShow()
        Hub.closeToReader = false
        back.intValue++
    }

    override fun onScreenDestroy() { Hub.detach(this) }

    @Composable
    override fun ColumnScope.Body() {
        val n = back.intValue
        val today = remember(n) { LocalDate.now() }
        val evening = remember(n) { Hub.daily.isEvening() }
        val night = remember(n) { isNight() }
        val settings by Hub.settings.values.collectAsState()
        val installed by Hub.bibles.installed.collectAsState()
        val active by Hub.plans.active.collectAsState()
        val audio by Listen.state.collectAsState()
        val votd = remember(today) { Daily.verseOfDay(today) }
        val bible = remember(settings.translation, installed) { Hub.bible() }
        // A translation read online fetches the day's chapter; without the internet, Home shows the BSB's words instead.
        // So it does when the translation hasn't the day's book at all (a New Testament on its own).
        var offline by remember(bible, n) { mutableStateOf(false) }
        val lacks = remember(bible, votd) { bible != null && bible.info(votd.book) == null }
        val shown = if (offline || lacks) Hub.bibles.bible(Hub.BSB) ?: bible else bible
        // Here at once, so nothing on the page moves as it opens: kept from the last visit, or read now.
        val verseText = remember(shown, votd, settings.verseKey) {
            shown?.let { b ->
                val k = "$today/${b.id}/${votd.key}"
                val s = Hub.settings.values.value
                if (s.verseKey == k) s.verseText
                else b.text(votd).also { t -> if (t.isNotEmpty()) Hub.settings.update { it.copy(verseKey = k, verseText = t) } }
            }
        }
        LaunchedEffect(shown, votd) {
            val b = shown ?: return@LaunchedEffect
            if (!b.online || !verseText.isNullOrEmpty()) return@LaunchedEffect
            val t = runCatching { b.load(votd.book, votd.chapter) }.getOrNull()?.let { Bible.text(it, votd) }.orEmpty()
            if (t.isNotEmpty()) Hub.settings.update { it.copy(verseKey = "$today/${b.id}/${votd.key}", verseText = t) } else offline = true
        }
        val plan = active.firstNotNullOfOrNull { p -> Plan.byId(p.id)?.let { pl -> p.next(pl)?.let { d -> Triple(p.id, pl, d) } } }

        LightTopBar(
            center = LightTopBarCenter.Text(today.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))),
            rightButton = LightBarButton.Text("MENU", onClick = { open(::MenuScreen) }),
        )
        TheVerse(
            Modifier.weight(1f).fillMaxWidth(),
            text = verseText?.takeIf { it.isNotEmpty() }?.let(Daily::tidy) ?: if (shown == null) "Getting the Bible ready…" else " ",
            ref = (shown?.let { votd.label(it.name(votd.book)) + " · " + Hub.abbr(it.id) } ?: votd.label()).uppercase(),
            family = readingFamily(settings.font),
            date = today, night = night,
            onClick = { if (bible != null) read(votd, choose = true) },
        )
        // Each row has its small picture, so their words line up.
        Column(Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
            if (audio.active) Item("Listening", "${Canon.single(Canon.name(audio.book), audio.book)} ${audio.chapter}",
                lead = { LightIcon(LightIcons.SPEAKER_ON, size = GLYPH, contentDescription = null) }) { open(::ListenScreen) }
            Item(if (evening) "Evening reading" else "Morning reading", lead = { DayGlyph(evening) }) { open(::DevotionalScreen) }
            if (plan != null) Item("Day ${plan.third}", plan.second.day(plan.third).joinToString(", ") { r -> r.label(bible?.name(r.book) ?: Canon.name(r.book)) },
                lead = { PlanGlyph() }) {
                open { PlanDayScreen(it, plan.first, plan.third) }
            }
        }
        LightBottomBar(listOf(
            LightBarButton.LightIcon(LightIcons.SEARCH, onClick = { open(::SearchScreen) }, contentDescription = "Search"),
            LightBarButton.Text("READ", onClick = { read(null) }),
            LightBarButton.LightIcon(LightIcons.LIST, onClick = { open(::BooksScreen) }, contentDescription = "Books"),
        ))
    }
}

/**
 * The day's drawing, then the day's verse and its reference, centred and set as large as fits the room there is. When
 * the verse is long the drawing steps aside, so the verse is never set small to make room for it.
 */
@Composable
private fun TheVerse(modifier: Modifier, text: String, ref: String, family: FontFamily, date: LocalDate, night: Boolean, onClick: () -> Unit) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        val width = constraints.maxWidth - with(density) { 4f.gridUnitsAsDp().roundToPx() }
        // The reference and the air around it take about three grid units; the drawing its own height and a little.
        val room = constraints.maxHeight - with(density) { 3.5f.gridUnitsAsDp().roundToPx() }
        val drawing = with(density) { (SCENE_HEIGHT + 0.25f).gridUnitsAsDp().roundToPx() }
        val (scene, size) = remember(text, family, width, room) {
            fun fits(sp: Int, height: Int) = measurer.measure(text, verseStyle(family, sp),
                constraints = Constraints.fixedWidth(width.coerceAtLeast(1))).size.height <= height
            (27 downTo MIN_WITH_DRAWING).firstOrNull { fits(it, room - drawing) }?.let { true to it }
                ?: (false to ((27 downTo 15).firstOrNull { fits(it, room) } ?: 15))
        }
        Column(Modifier.fillMaxSize()) {
            if (scene) Scene(date, night, Modifier.padding(start = 1f.gridUnitsAsDp(), end = 1f.gridUnitsAsDp(), top = 0.25f.gridUnitsAsDp()))
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 2f.gridUnitsAsDp()).press(onClick).semantics(mergeDescendants = true) {},
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.Text(text, color = LightThemeTokens.colors.content, style = verseStyle(family, size))
                    LightText(ref, LightTextVariant.Detail, Modifier.padding(top = 1f.gridUnitsAsDp()), align = TextAlign.Center, lighten = true)
                }
            }
        }
    }
}

/** The smallest the day's verse is set beside the drawing; a verse that needs smaller goes without it. */
private const val MIN_WITH_DRAWING = 17

private fun verseStyle(family: FontFamily, sp: Int) = TextStyle(fontFamily = family, fontSize = sp.sp, lineHeight = (sp * 1.35f).sp, textAlign = TextAlign.Center)
