package com.slowpixels.compactbible.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Ref
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.designVerticalPxToDp
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

/** LightOS's theme on a full screen. */
@Composable
fun Themed(content: @Composable ColumnScope.() -> Unit) {
    val colors by LightThemeController.colors.collectAsState()
    LightTheme(colors = colors) {
        Column(Modifier.fillMaxSize().background(LightThemeTokens.colors.background), content = content)
    }
}

/**
 * Every screen of the tool. A screen that isn't the reader takes itself down when a passage has been chosen higher up
 * ([read]), so the passage lands in the reader underneath instead of in another one on top.
 */
abstract class Page(sealed: SealedLightActivity) : SimpleLightScreen<Unit>(sealed) {
    private val shown = mutableIntStateOf(0)
    protected open val isReader: Boolean get() = false

    override fun willShow() { Listen.onScreen = true; shown.intValue++ }

    /** The tool has left the screen (the kit tells the screen on top): no recording is fetched for the bar meanwhile. */
    override fun onAppPause() { Listen.onScreen = false }

    /**
     * The kit draws every screen from the same spot, so what's remembered here is keyed on the screen itself: an effect
     * from the screen before would otherwise be taken as this one's and never run again.
     */
    @Composable
    override fun Content() {
        val n = shown.intValue
        LaunchedEffect(this, n) { if (Hub.closeToReader && !isReader && Hub.readers > 0) goBack() }
        key(this) { Themed { Body() } }
    }

    @Composable
    abstract fun ColumnScope.Body()

    /** Opens [ref] in the reader: the one under this screen if there is one, else a new one over it. Null: where reading left off. */
    fun read(ref: Ref?, choose: Boolean = false, plan: Hub.PlanVisit? = null) {
        Hub.goto = ref?.let { Hub.Goto(it, choose, plan) }
        if (Hub.readers > 0) { Hub.closeToReader = true; goBack() }
        else navigateTo(::ReaderScreen)
    }

    fun open(screen: (SealedLightActivity) -> SimpleLightScreen<Unit>) = navigateTo(screen)
}

/** A sub-screen's top: a back arrow, the title, and maybe one button on the right. */
@Composable
fun BackBar(title: String, back: () -> Unit, right: LightBarButton? = null, onTitle: (() -> Unit)? = null) = LightTopBar(
    leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = back, contentDescription = "Back"),
    center = LightTopBarCenter.Text(title, onClick = onTitle),
    rightButton = right,
    modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
)

/** A sub-screen: a back arrow and title over a scrolling list, and maybe a bar of actions at the foot. */
@Composable
fun ColumnScope.ListPage(
    title: String, back: () -> Unit, right: LightBarButton? = null, bottom: List<LightBarButton?>? = null,
    scroll: ScrollState = rememberScrollState(), rows: @Composable ColumnScope.() -> Unit,
) {
    BackBar(title, back, right)
    LightScrollView(Modifier.fillMaxWidth().weight(1f).padding(start = 1f.gridUnitsAsDp(), end = 0.5f.gridUnitsAsDp()), scrollState = scroll, content = rows)
    if (bottom != null) LightBottomBar(bottom)
}

/** One choice in a list; the one in use is underlined, as LightOS's own settings lists do. */
@Composable
fun Choice(label: String, selected: Boolean = false, detail: String? = null, audio: Boolean = false, onLongClick: (() -> Unit)? = null,
           onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().press(onClick, onLongClick).semantics(mergeDescendants = true) { this.selected = selected }
            .padding(vertical = 0.6f.gridUnitsAsDp()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LightText(label.uppercase(), LightTextVariant.Copy, underline = selected)
            if (audio) Speaker()
        }
        if (detail != null) LightText(detail, LightTextVariant.Fine, lighten = true)
    }
}

/**
 * A row: what it is on the left and, if given, what it's set to on the right. Tappable when [onClick] is given. [lead]
 * is a small picture before the words.
 */
@Composable
fun Item(label: String, value: String? = null, detail: String? = null, caps: Boolean = true, lighten: Boolean = false,
         detailLines: Int = Int.MAX_VALUE, audio: Boolean = false, lead: (@Composable () -> Unit)? = null,
         onLongClick: (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick, onLongClick) else Modifier)
            .semantics(mergeDescendants = true) {}.padding(vertical = 0.55f.gridUnitsAsDp()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (lead != null) Box(Modifier.padding(end = 0.5f.gridUnitsAsDp())) { lead() }
            val text = if (caps) label.uppercase() else label
            if (value == null) {
                LightText(text, LightTextVariant.Copy, Modifier.weight(1f, fill = false), lighten = lighten, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (audio) Speaker()
            } else {
                // The name gives way to the value, a word or two that must be read whole ("GET", "ADDED", "BSB"): a long
                // name takes a second line rather than cut the value short.
                Row(Modifier.weight(1f).padding(end = 1f.gridUnitsAsDp()), verticalAlignment = Alignment.CenterVertically) {
                    LightText(text, LightTextVariant.Copy, Modifier.weight(1f, fill = false), lighten = lighten, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (audio) Speaker()
                }
                LightText(value, LightTextVariant.Copy, align = TextAlign.End, lighten = true, maxLines = 1)
            }
        }
        if (!detail.isNullOrEmpty()) LightText(detail, LightTextVariant.Fine, lighten = true, maxLines = detailLines, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Something of the owner's that can be changed, shown as a field (Joe's note on Memo, 2026-11-09): its value in Heading
 * type over a line, a small label under it; a tap changes it.
 */
@Composable
fun Field(value: String, label: String, onClick: () -> Unit) {
    val colors = LightThemeTokens.colors
    Column(Modifier.fillMaxWidth().padding(top = 0.75f.gridUnitsAsDp(), bottom = 1f.gridUnitsAsDp()).lightClickable(onClick = onClick)
        .semantics(mergeDescendants = true) { role = Role.Button }) {
        LightText(value, LightTextVariant.Heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(0.5f.gridUnitsAsDp()))
        Box(Modifier.fillMaxWidth().height(3f.designVerticalPxToDp()).background(colors.content))
        LightText(label, LightTextVariant.Detail, Modifier.padding(top = 0.4f.gridUnitsAsDp()), lighten = true)
    }
}

/** A code shown in a field without giving it away: dots, then its last four. */
fun hidden(code: String) = "•••• " + code.takeLast(4)

/** Light's way to take something away (Joe): the trash can at the left of the foot, leading to a question. */
fun trashBar(what: String, onClick: () -> Unit): List<LightBarButton?> =
    listOf(LightBarButton.LightIcon(LightIcons.TRASH, onClick = onClick, contentDescription = what), null)

/** The space between two groups of rows, where a heading would say less than the gap. */
@Composable
fun Gap() = Spacer(Modifier.height(1.25f.gridUnitsAsDp()))

/** A small speaker after a translation's name: it can be read aloud in its own words. */
@Composable
fun Speaker(modifier: Modifier = Modifier) =
    LightIcon(LightIcons.SPEAKER, modifier.padding(start = 0.5f.gridUnitsAsDp()), size = 1.1f, contentDescription = "Read aloud")

/** A few sentences of explanation. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, center: Boolean = false) =
    LightText(text, LightTextVariant.Paragraph, modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()),
        align = if (center) TextAlign.Center else null)

/** A short line that heads a few rows. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = LightText(text.uppercase(), LightTextVariant.Detail,
    modifier.fillMaxWidth().padding(top = 1.25f.gridUnitsAsDp(), bottom = 0.25f.gridUnitsAsDp()).semantics { heading() }, lighten = true)

/** A fact shown, as LightOS's About does: a small label over its value. */
@Composable
fun Fact(label: String, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 0.5f.gridUnitsAsDp())) {
        LightText(label.uppercase(), LightTextVariant.Detail, lighten = true)
        LightText(value, LightTextVariant.Paragraph)
    }
}

/** Tap, and hold when there's something to hold for. No press shading, as LightOS has none. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.press(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier =
    if (onLongClick == null) lightClickable(onClick = onClick)
    else combinedClickable(interactionSource = null, indication = null, onLongClick = onLongClick, onClick = onClick)

/** A screen that asks before doing something that can't be undone. */
class AskScreen(
    sealed: SealedLightActivity,
    private val question: String,
    private val detail: String?,
    private val yes: String,
    private val onYes: () -> Unit,
) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        BackBar("", back = { goBack() })
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 2f.gridUnitsAsDp()), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LightText(question, LightTextVariant.Copy, align = TextAlign.Center)
                if (detail != null) LightText(detail, LightTextVariant.Paragraph, Modifier.padding(top = 1f.gridUnitsAsDp()), align = TextAlign.Center, lighten = true)
            }
        }
        LightBottomBar(listOf(
            LightBarButton.Text("CANCEL", onClick = { goBack() }),
            LightBarButton.Text(yes.uppercase(), onClick = { goBack(); onYes() }),
        ))
    }
}

/** A grid of numbers, five to a row, as a keypad: the one you're on is underlined. */
@Composable
fun NumberGrid(count: Int, current: Int, onLong: ((Int) -> Unit)? = null, onPick: (Int) -> Unit) {
    val perRow = 5
    for (r in 0 until (count + perRow - 1) / perRow) Row(Modifier.fillMaxWidth().height(3f.gridUnitsAsDp())) {
        for (c in 0 until perRow) {
            val n = r * perRow + c + 1
            Box(Modifier.weight(1f).fillMaxHeight().then(if (n <= count) Modifier.press({ onPick(n) }, onLong?.let { { it(n) } })
                .semantics { selected = n == current } else Modifier), contentAlignment = Alignment.Center) {
                if (n <= count) LightText(n.toString(), LightTextVariant.Copy, underline = n == current)
            }
        }
    }
}
