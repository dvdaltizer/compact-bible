package com.slowpixels.compactbible.ui

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Chapter
import com.slowpixels.compactbible.data.Kind
import com.slowpixels.compactbible.data.Online
import com.slowpixels.compactbible.data.PageKeys
import com.slowpixels.compactbible.data.Plan
import com.slowpixels.compactbible.data.Saved
import com.slowpixels.compactbible.data.referenceLabel
import com.slowpixels.compactbible.read.ChapterLayout
import com.slowpixels.compactbible.read.TextLook
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIconConfiguration
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The chapter laid out last, so coming back to the reader shows it at once. */
private object LastLayout {
    var key: Any? = null
    var laid: ChapterLayout? = null
}

/**
 * The Bible, a chapter at a time, scrolling under the finger. Swipe sideways for the chapter before or after, or use
 * the two at the chapter's end. Hold a verse to choose it, tap more to add them, then bookmark, highlight or note them.
 * Tap a small letter for its footnote. The speaker reads the chapter aloud, and a bar beside the verse follows along.
 */
class ReaderScreen(sealed: SealedLightActivity) : Page(sealed) {
    override val isReader get() = true

    private val start = Hub.settings.values.value
    private var book by mutableStateOf(start.book)
    private var chapterNo by mutableIntStateOf(start.chapter)
    private var wantVerse by mutableIntStateOf(start.verse)
    /** Bumped on every jump, so the list is placed afresh even when the chapter stays the same. */
    private var jump by mutableIntStateOf(0)
    private var landLast = false
    private val chosen = mutableStateListOf<Int>()
    private var footnote by mutableStateOf<Int?>(null)
    private var status by mutableStateOf("")
    /** Said for a moment when Listen is pressed on a translation that has no recording, so the BSB is heard instead. */
    private var instead by mutableStateOf("")
    /**
     * Whether the page keeps up with the reading. A hand that scrolls the chapter being read, or goes to another chapter
     * while it's read, wins: the page stays put, and a line at the foot offers to follow again. It follows again by
     * itself when the verse being read comes onto the screen, and when the speaker is turned on.
     */
    private var following by mutableStateOf(true)
    /** What Undo puts back. */
    private var undo by mutableStateOf<List<Saved>>(emptyList())
    /** The volume keys' page turn, while the page is up. */
    private var turn: ((Boolean) -> Unit)? = null
    /** The chapter last known to be read aloud: kept here, so a change made while another screen was up is seen on the way back. */
    private var heard = Listen.state.value.let { it.book to it.chapter }
    /** How often the reading had been sent back to its chapter's start, when last looked: kept here for the same reason. */
    private var restarts = Listen.restarts.value

    init { Hub.readers++ }

    override fun onScreenDestroy() { Hub.readers-- }

    override fun willShow() {
        super.willShow()
        Hub.closeToReader = false
        Hub.goto?.let { g ->
            Hub.goto = null
            Hub.planVisit = g.plan
            go(g.ref.book, g.ref.chapter, maxOf(1, g.ref.verse))
            if (Listen.state.value.active) following = false
            if (g.choose && g.ref.verse > 0) chosen.addAll(g.ref.verse..maxOf(g.ref.verse, g.ref.end))
        }
    }

    private fun go(b: String, c: Int, verse: Int = 1, last: Boolean = false) {
        chosen.clear(); footnote = null
        book = b; chapterNo = c; wantVerse = verse; landLast = last
        jump++
    }

    private fun step(bible: Bible, forward: Boolean, last: Boolean = false) {
        val (b, n) = bible.step(book, chapterNo, forward) ?: return
        val a = Listen.state.value
        // While this chapter is being read aloud, the reading comes along to the next page, from its start.
        if (a.active && a.book == book && a.chapter == chapterNo && (a.playing || a.waiting) && Listen.hasAudio(b)) {
            go(b, n)
            following = true
            Listen.play(b, n, 0, Hub.settings.values.value.audioSpeed, a.esv, a.sleepChapter)
        } else {
            go(b, n, last = last)
            if (a.active) following = false
        }
    }

    /** With the volume keys turning pages (Menu, Volume keys), they're the reader's, except while it's read aloud. */
    private fun pageKey(keyCode: Int): Boolean {
        val keys = Hub.settings.values.value.pageKeys
        if (keys == PageKeys.Off || Listen.state.value.playing) return false
        return keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!pageKey(keyCode)) return false
        if (event.repeatCount == 0) {
            val down = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            turn?.invoke(if (Hub.settings.values.value.pageKeys == PageKeys.DownForward) down else !down)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = pageKey(keyCode)

    @Composable
    override fun ColumnScope.Body() {
        val settings by Hub.settings.values.collectAsState()
        val installed by Hub.bibles.installed.collectAsState()
        val picked = remember(settings.translation, installed) { Hub.bible() }
        val audio by Listen.state.collectAsState()
        val listenHere = audio.active && audio.book == book && audio.chapter == chapterNo
        // While a chapter is read aloud, the page shows the words being heard: the BSB, or the ESV when it's the ESV's
        // own recording. When the reading stops, it's the translation chosen again; the setting never changes.
        val aloud = if (audio.esv) Online.ESV_ID else Hub.BSB
        val bible = if (listenHere && picked != null && picked.id != aloud) Hub.bibles.bible(aloud) ?: picked else picked
        if (bible == null) {
            BackBar("Bible", back = { goBack() })
            Note("Getting the Bible ready. This takes a moment, once.", Modifier.padding(horizontal = 2f.gridUnitsAsDp()), center = true)
            return
        }
        val saved by Hub.saved.all.collectAsState()
        val marks = remember(saved, book, chapterNo) { Hub.saved.marks(book, chapterNo) }
        val noteVerses = remember(saved, book, chapterNo) { Hub.saved.notesIn(book, chapterNo) }
        val name = bible.name(book)
        val title = "${Canon.single(name, book)} $chapterNo"
        // The top says so when the page is showing the translation read aloud rather than the one chosen.
        val heading = if (bible.id != picked?.id) "$title · ${Hub.abbr(bible.id)}" else title

        // Read here, not in the background, so the page comes up whole in one go. The tool warms the book up at launch.
        // A translation read online fetches what it hasn't kept, and the page waits for it.
        val key = "${bible.id}/$book/$chapterNo"
        val here: Chapter? = remember(key) { bible.chapter(book, chapterNo) }
        var fetched by remember(key) { mutableStateOf<Chapter?>(null) }
        var problem by remember(key) { mutableStateOf<String?>(null) }
        var tries by remember(key) { mutableIntStateOf(0) }
        val chapter = here ?: fetched
        val fetching = here == null && bible.online && bible.info(book) != null
        if (fetching) LaunchedEffect(key, tries) {
            problem = null
            runCatching { bible.load(book, chapterNo) }
                .onSuccess { c -> if (c == null) problem = "$title isn't in ${Hub.abbr(bible.id)}." else fetched = c }
                .onFailure { e ->
                    val why = e.message ?: "Couldn't get $title."
                    // Without the internet, say why this one needs it when the others don't.
                    problem = if (why.startsWith("No internet")) "No internet connection. ${Hub.abbr(bible.id)} is read online; the translations on this phone work without it."
                        else why
                }
        }

        // Reading along: when the reading goes from the chapter on screen to another (by itself at the chapter's end, or
        // by the chapter buttons here, on the Listen screen or the lock screen), the page goes with it; once any verses
        // being chosen or a footnote being read are done with.
        val free = chosen.isEmpty() && footnote == null
        LaunchedEffect(audio.active) { if (!audio.active) following = true }
        LaunchedEffect(audio.book, audio.chapter, free) {
            if (!free) return@LaunchedEffect
            val was = heard
            heard = audio.book to audio.chapter
            if (audio.active && following && was == (book to chapterNo) && heard != was) go(audio.book, audio.chapter)
        }
        // And when a press starts the chapter on screen again, the page goes back to its top: unless the reading has
        // gone on past the first verse by the time this page is up again.
        val again by Listen.restarts.collectAsState()
        LaunchedEffect(again, free) {
            if (!free || again == restarts) return@LaunchedEffect
            restarts = again
            val a = Listen.state.value
            if (a.active && a.book == book && a.chapter == chapterNo && a.verse <= 1) { following = true; go(book, chapterNo) }
        }

        if (chosen.isEmpty()) BackBar(heading, back = { goBack() }, onTitle = { open { BooksScreen(it) } },
            right = if (listenHere) LightBarButton.LightIcon(LightIcons.ELLIPSES, onClick = { open(::ListenScreen) }, contentDescription = "Listening: speed and sleep")
                else null)
        else LightTopBar(
            leftButton = LightBarButton.LightIcon(LightIcons.CLOSE, onClick = { chosen.clear() }, contentDescription = "Stop choosing"),
            center = LightTopBarCenter.Text(referenceLabel(Canon.single(name, book), chapterNo, chosen.toList())),
            modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
        )

        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (chapter == null) {
                val p = problem
                Column(Modifier.align(Alignment.Center).padding(horizontal = 2f.gridUnitsAsDp()), horizontalAlignment = Alignment.CenterHorizontally) {
                    Note(when { !fetching -> "$title isn't in ${Hub.abbr(bible.id)}."; p != null -> p; else -> "Getting $title…" }, center = true)
                    if (fetching && p != null) LightText("TRY AGAIN", LightTextVariant.Copy,
                        Modifier.padding(top = 1f.gridUnitsAsDp()).lightClickable { tries++ }.padding(0.5f.gridUnitsAsDp()))
                }
            } else Words(bible, chapter, title, name, marks, noteVerses, if (listenHere) audio.verse else 0)
        }

        // Along the foot: what to do with the chosen verses; Undo after a bookmark comes off; or the reading's controls.
        // The line along the foot goes away by itself. A second bookmark taken off while the first's Undo still shows gets its own full time.
        LaunchedEffect(status, undo) { if (status.isNotEmpty()) { delay(if (undo.isNotEmpty()) 6_000 else 3_000); status = ""; undo = emptyList() } }
        when {
            chosen.isNotEmpty() && chapter != null -> {
                val starred = chosen.any { it in (marks[Kind.Bookmark] ?: emptySet()) }
                val lit = chosen.all { it in (marks[Kind.Highlight] ?: emptySet()) }
                fun act(what: Kind) {
                    val verses = chosen.sorted()
                    val quote = verses.mapNotNull { chapter.verses[it] }.joinToString(" ")
                    when (what) {
                        Kind.Bookmark -> if (starred) {
                            undo = Hub.saved.removeTouching(Kind.Bookmark, book, chapterNo, verses)
                            status = "Bookmark removed"
                        } else Hub.saved.add(Kind.Bookmark, book, chapterNo, verses, quote, bible.id)
                        Kind.Highlight -> if (lit) Hub.saved.clear(Kind.Highlight, book, chapterNo, verses)
                            else Hub.saved.add(Kind.Highlight, book, chapterNo, verses.filterNot { it in (marks[Kind.Highlight] ?: emptySet()) }, quote, bible.id)
                        Kind.Note -> {
                            val n = Hub.saved.add(Kind.Note, book, chapterNo, verses, quote, bible.id)
                            open { NoteScreen(it, n.id) }
                        }
                    }
                    chosen.clear()
                }
                LightBottomBar(listOf(
                    LightBarButton.LightIcon(if (starred) LightIcons.STAR else LightIcons.STAR_OUTLINE, onClick = { act(Kind.Bookmark) },
                        contentDescription = if (starred) "Remove bookmark" else "Bookmark"),
                    LightBarButton.Text(if (lit) "CLEAR" else "HIGHLIGHT", contentDescription = if (lit) "Remove highlight" else "Highlight",
                        onClick = { act(Kind.Highlight) }),
                    LightBarButton.LightIcon(LightIcons.PENCIL, onClick = { act(Kind.Note) }, contentDescription = "Note"),
                ))
            }
            undo.isNotEmpty() && status.isNotEmpty() -> Column(Modifier.fillMaxWidth()) {
                LightText(status, LightTextVariant.Detail, Modifier.fillMaxWidth(), align = TextAlign.Center, lighten = true)
                LightBottomBar(listOf(LightBarButton.Text("UNDO", onClick = { Hub.saved.restore(undo); undo = emptyList(); status = "" })))
            }
            status.isNotEmpty() && !listenHere -> LightText(status, LightTextVariant.Detail, Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()),
                align = TextAlign.Center, lighten = true)
            // The same three always: the speaker, the translation (tap for another), the books, as Home has them. The
            // speaker is a switch: on, the chapter is read aloud and the page shows the words heard; off, the reading
            // stops and the translation chosen is back, at the verse it had reached. On again carries on from there.
            else -> Column(Modifier.fillMaxWidth()) {
                if (audio.active && !following) {
                    // The page was moved by hand: where the reading is, and the way back to it.
                    val here = audio.book == book && audio.chapter == chapterNo
                    val where = when {
                        !here -> "${Canon.single(Canon.name(audio.book), audio.book)} ${audio.chapter}" + (if (audio.verse > 0) ":${audio.verse}" else "")
                        audio.verse > 0 -> "verse ${audio.verse}"
                        else -> "aloud"
                    }
                    Row(Modifier.fillMaxWidth().lightClickable {
                        following = true
                        go(audio.book, audio.chapter, maxOf(1, audio.verse))
                    }.padding(vertical = 0.25f.gridUnitsAsDp()).semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        LightText("Reading $where", LightTextVariant.Detail, lighten = true)
                        LightText("FOLLOW", LightTextVariant.Detail, Modifier.padding(start = 1f.gridUnitsAsDp()))
                    }
                } else if (listenHere) {
                    LaunchedEffect(instead) { if (instead.isNotEmpty()) { delay(6_000); instead = "" } }
                    // Why nothing is heard yet, once that has lasted: still loading, or the recording can't be reached.
                    // Before that, for a few seconds, why it's the BSB being heard.
                    (audio.error ?: if (waitedLong(audio)) (if (audio.slow) "Still trying to reach ${audio.site}…" else "Loading the reading…")
                        else instead.ifEmpty { null })?.let {
                        LightText(it, LightTextVariant.Detail, Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp()), align = TextAlign.Center, lighten = true)
                    }
                }
                LightBottomBar(listOfNotNull(
                    if (listenHere) LightBarButton.LightIcon(LightIcons.SPEAKER_ON, contentDescription = "Stop listening", onClick = {
                        // Back in the translation chosen: where the reading had got to, or, when the page was moved by
                        // hand, where it is now.
                        val at = if (following) maxOf(1, audio.verse) else wantVerse
                        following = true
                        Listen.stop()
                        instead = ""
                        go(book, chapterNo, at)
                    }) else if (Listen.hasAudio(book)) LightBarButton.Icon(speakerOff(), contentDescription = "Listen", onClick = {
                        // Someone reading the ESV hears the ESV's own recording; everyone else, the BSB with the page following.
                        following = true
                        Listen.play(book, chapterNo, wantVerse, settings.audioSpeed, esv = bible.id == Online.ESV_ID)
                        instead = if (bible.id == Hub.BSB || bible.id == Online.ESV_ID) ""
                            else "The ${Hub.abbr(bible.id)} has no recording, so you're hearing the BSB."
                    }) else null,
                    LightBarButton.Text(Hub.abbr(bible.id), contentDescription = "Translation: ${Hub.abbr(bible.id)}", onClick = { open(::TranslationsScreen) }),
                    LightBarButton.LightIcon(LightIcons.LIST, contentDescription = "Books", onClick = { open(::BooksScreen) }),
                ))
            }
        }
    }

    /** The chapter itself: a list of laid-out blocks drawn by hand, with LightOS's scroll rail beside it. */
    @Composable
    private fun Words(
        bible: Bible, chapter: Chapter, title: String, name: String, marks: Map<Kind, Set<Int>>, noteVerses: List<Saved>, reading: Int,
    ) {
        val settings by Hub.settings.values.collectAsState()
        // The touch handler lives across changes, so it reads these rather than the values from when it began. (They are
        // made here, beside it: handed in as plain values they would be the ones from when it began after all.)
        val marksNow by rememberUpdatedState(marks)
        val notesNow by rememberUpdatedState(noteVerses)
        val readingNow by rememberUpdatedState(reading)
        val colors = LightThemeTokens.colors
        val scope = rememberCoroutineScope()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val unit = with(density) { 1f.gridUnitsAsDp().toPx() }
            val margin = unit
            val rail = 2f.gridUnitsAsDp()
            val listWidth = constraints.maxWidth - with(density) { (rail + 0.25f.gridUnitsAsDp()).toPx() }
            // Beside the words, a narrow column for the bookmarks' stars and the notes' dots.
            val marksCol = unit * 0.85f
            val width = (listWidth - margin - marksCol).toInt()
            val measurer = rememberTextMeasurer(cacheSize = 0)
            val look = TextLook(readingFamily(settings.font), settings.textSize.toFloat(), settings.spacing.factor, settings.jesusBold,
                colors.content, colors.contentSecondary)
            val key = "${bible.id}/$book/$chapterNo"
            val laid = remember(chapter, look, width) {
                val k = listOf(key, look, width)
                if (LastLayout.key == k) LastLayout.laid!!
                else ChapterLayout.make(measurer, density, chapter, chapterNo.toString(), name, look, width).also { LastLayout.key = k; LastLayout.laid = it }
            }
            val state = remember(laid, jump) {
                if (landLast) LazyListState(laid.blocks.size, 0)
                else if (wantVerse <= 1) LazyListState(0, 0)
                else laid.place(wantVerse).let { (b, y) -> LazyListState(b, y) }
            }
            // Where reading has got to, once the page has come to rest.
            LaunchedEffect(state) {
                landLast = false
                snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }.collectLatest { (i, o) ->
                    delay(600)
                    val b = laid.blocks.getOrNull(i) ?: return@collectLatest
                    wantVerse = laid.verseAt(b.top + o)
                    Hub.settings.update { it.copy(book = book, chapter = chapterNo, verse = wantVerse) }
                }
            }
            // A volume key moves most of a screen at once, and at the end of a chapter on to the next.
            DisposableEffect(state) {
                turn = { forward ->
                    chosen.clear(); footnote = null
                    val move = state.layoutInfo.viewportSize.height * 0.85f
                    when {
                        forward && state.canScrollForward -> scope.launch { state.scrollBy(move) }
                        !forward && state.canScrollBackward -> scope.launch { state.scrollBy(-move) }
                        else -> step(bible, forward, last = !forward)
                    }
                }
                onDispose { turn = null }
            }
            // Reading along: when the verse being read leaves the screen, it comes back in one jump, not a scroll.
            // Not while the page has been moved by hand; until the verse being read comes onto the screen by itself.
            LaunchedEffect(reading, state) {
                if (reading <= 0 || chosen.isNotEmpty() || state.isScrollInProgress) return@LaunchedEffect
                val lines = laid.lines(reading)
                val first = laid.blocks.getOrNull(state.firstVisibleItemIndex) ?: return@LaunchedEffect
                val top = first.top + state.firstVisibleItemScrollOffset
                val bottom = top + state.layoutInfo.viewportSize.height
                val shown = (lines.firstOrNull()?.top ?: top) >= top && (lines.lastOrNull()?.bottom ?: top) <= bottom
                if (!following) { if (shown) following = true; return@LaunchedEffect }
                if (!shown) {
                    val (b, y) = laid.place(reading)
                    state.scrollToItem(b, y)
                }
            }
            val swipe = with(density) { 70.dp.toPx() }
            val ink = colors.content
            val band = colors.content.copy(alpha = 0.2f)
            // Padding outside the list, not inside it: a list draws into its own padding, and a sliver of the line above showed there.
            LazyColumn(Modifier.width(with(density) { listWidth.toDp() }).fillMaxHeight().padding(top = 0.5f.gridUnitsAsDp())
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("Chapter after") { step(bible, true); true },
                        CustomAccessibilityAction("Chapter before") { step(bible, false); true },
                    )
                }
                .pointerInput(laid, state) {
                    // Watches every touch without taking it, so the list scrolls itself: a sideways swipe changes chapter,
                    // a hold chooses a verse, and a tap opens a footnote or adds to the verses chosen. It begins again
                    // with the list's state: a jump within the chapter makes a new one, and the old one's rows stay as they were.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val gliding = state.isScrollInProgress
                        var total = Offset.Zero
                        var moved = false
                        var lifted = false
                        suspend fun AwaitPointerEventScope.follow(untilMoved: Boolean) {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: run { lifted = true; return }
                                total += ch.positionChange()
                                if (total.getDistance() > viewConfiguration.touchSlop) moved = true
                                // A sideways swipe is the page's: taken, so the chapter button it may start on isn't pressed
                                // as well. Up and down is left to the list, to scroll.
                                if (moved && abs(total.x) > abs(total.y) * 1.5f) ch.consume()
                                if (!ch.pressed) { lifted = true; return }
                                if (untilMoved && moved) return
                            }
                        }
                        val held = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { follow(true); false } ?: true
                        val at = down.position
                        // The touch, as a place in the chapter.
                        fun point(): Offset? {
                            val info = state.layoutInfo
                            val y = at.y + info.viewportStartOffset
                            val item = info.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size && it.key is Int } ?: return null
                            return Offset(at.x - margin, laid.blocks[item.key as Int].top + (y - item.offset))
                        }
                        if (held && !moved) {
                            point()?.let { laid.hit(it) as? ChapterLayout.Hit.Verse }?.let { h ->
                                footnote = null
                                if (h.number !in chosen) chosen.add(h.number)
                            }
                            follow(false)
                            return@awaitEachGesture
                        }
                        if (!lifted) follow(false)
                        if (moved) {
                            if (abs(total.x) > abs(total.y) * 1.5f && abs(total.x) > swipe) step(bible, total.x < 0)
                            // Scrolled by hand while it's read: the page stays where it's put.
                            else if (readingNow > 0) following = false
                            return@awaitEachGesture
                        }
                        if (gliding) return@awaitEachGesture
                        val p = point() ?: return@awaitEachGesture
                        // In the narrow column by the words: a bookmark's star takes it off (with Undo), a note's dot opens it.
                        if (chosen.isEmpty() && p.x > width - unit * 0.2f) {
                            val v = (marksNow[Kind.Bookmark] ?: emptySet()).firstOrNull { b -> laid.lines(b).firstOrNull()?.let { p.y >= it.top && p.y < it.bottom } == true }
                            if (v != null) {
                                undo = Hub.saved.removeTouching(Kind.Bookmark, book, chapterNo, listOf(v))
                                status = "Bookmark removed"
                                return@awaitEachGesture
                            }
                            notesNow.firstOrNull { n -> laid.lines(n.verses.last()).any { p.y >= it.top && p.y < it.bottom } }?.let {
                                open { s -> NoteScreen(s, it.id) }
                                return@awaitEachGesture
                            }
                        }
                        val h = laid.hit(p)
                        when {
                            footnote != null -> footnote = null
                            h is ChapterLayout.Hit.Note -> footnote = h.index
                            // While choosing, a tap adds a verse or takes it away.
                            chosen.isNotEmpty() -> if (h is ChapterLayout.Hit.Verse) { if (h.number in chosen) chosen.remove(h.number) else chosen.add(h.number) }
                        }
                    }
                },
                state = state, contentPadding = PaddingValues(bottom = 2f.gridUnitsAsDp())) {
                items(laid.blocks.size, key = { it }) { i ->
                    val h = with(density) { laid.height(i).toDp() }
                    Canvas(Modifier.fillMaxWidth().height(h)) {
                        val b = laid.blocks[i]
                        val em = settings.textSize.sp.toPx()
                        val under = 3.dp.toPx()
                        translate(margin, -b.top) {
                            // A highlighter's band, under the words.
                            for (v in marks[Kind.Highlight] ?: emptySet()) for (l in laid.lines(v)) if (l.block == i)
                                drawRoundRect(band, Offset(l.left - 2.dp.toPx(), l.baseline - em * 0.92f),
                                    Size(l.right - l.left + 4.dp.toPx(), em * 1.22f), CornerRadius(2.dp.toPx()))
                            drawText(b.layout, topLeft = Offset(0f, b.top))
                            for (v in chosen) for (l in laid.lines(v)) if (l.block == i)
                                drawLine(ink, Offset(l.left, l.baseline + under), Offset(l.right, l.baseline + under), 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                            val edge = width.toFloat()
                            // Bookmarks: a small star beside the verse's first line.
                            for (v in marks[Kind.Bookmark] ?: emptySet()) laid.lines(v).firstOrNull()?.takeIf { it.block == i }?.let { l ->
                                drawPath(star(edge + marksCol / 2, (l.top + l.bottom) / 2, 4.5.dp.toPx()), ink)
                            }
                            // Notes: a dot beside the verse's last line.
                            for (n in noteVerses) laid.lines(n.verses.last()).lastOrNull()?.takeIf { it.block == i }?.let { l ->
                                drawCircle(ink, 2.5.dp.toPx(), Offset(edge + marksCol / 2, l.baseline - 4.dp.toPx()))
                            }
                            // The verse being read aloud: a thin bar in the left margin beside its lines.
                            if (reading > 0) laid.lines(reading).filter { it.block == i }.let { ls ->
                                if (ls.isNotEmpty()) drawLine(ink, Offset(-margin / 2, ls.first().top + 4.dp.toPx()),
                                    Offset(-margin / 2, ls.last().bottom - 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                            }
                        }
                    }
                }
                item("end") { ChapterEnd(bible) }
            }
            ScrollRail(state, laid, Modifier.align(Alignment.CenterEnd).padding(end = 0.25f.gridUnitsAsDp()).width(rail).fillMaxHeight())
            footnote?.let { i -> chapter.notes.getOrNull(i)?.let { n ->
                Footnote(Modifier.align(Alignment.BottomCenter), "${ChapterLayout.noteMark(i)} · $title:${n.verse}", n.text) { footnote = null }
            } }
        }
    }

    /**
     * The chapter's end: the translation's credit where its publisher asks for one, then on to the next chapter or back
     * to the one before, as a book's last line turns the page.
     */
    @Composable
    private fun ChapterEnd(bible: Bible) {
        // Opened from a reading plan's day, its chapters go in the day's order (Old and New Together goes from Genesis
        // to Matthew), and the day's last chapter ends with a check to finish the day rather than the next chapter.
        val visit = Hub.planVisit
        val plan = remember(visit) { visit?.let { Plan.byId(it.id) } }
        val days = remember(visit, plan) { if (visit != null && plan != null) plan.chapters(visit.day) else emptyList() }
        val at = days.indexOf(book to chapterNo)
        val inPlan = at >= 0 && visit != null && plan != null
        val active by Hub.plans.active.collectAsState()
        val before = if (inPlan && at > 0) days[at - 1] else bible.step(book, chapterNo, false)
        val next = if (inPlan) days.getOrNull(at + 1) else bible.step(book, chapterNo, true)
        val credit = remember(bible.id) { Hub.bibles.translation(bible.id)?.credit }
        if (credit != null) LightText(credit, LightTextVariant.Fine, Modifier.fillMaxWidth().padding(top = 1f.gridUnitsAsDp(), end = 0.5f.gridUnitsAsDp()),
            align = TextAlign.End, lighten = true)
        Row(Modifier.fillMaxWidth().padding(start = 1f.gridUnitsAsDp(), top = 1.5f.gridUnitsAsDp()), verticalAlignment = Alignment.CenterVertically) {
            if (before != null) Row(Modifier.weight(1f).lightClickable { go(before.first, before.second) }.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically) {
                LightIcon(LightIcons.BACK, size = 1.5f, contentDescription = null)
                LightText(chapterName(bible, before).uppercase(), LightTextVariant.Fine, Modifier.padding(start = 0.4f.gridUnitsAsDp()), maxLines = 2)
            } else Box(Modifier.weight(1f))
            when {
                next != null -> EndLink(chapterName(bible, next).uppercase(), LightIcons.ARROW_RIGHT) { go(next.first, next.second) }
                inPlan -> {
                    val v = visit!!
                    val done = active.firstOrNull { it.id == v.id }?.done?.contains(v.day) == true
                    val following = remember(active) { Hub.plans.progress(v.id)?.next(plan!!) }
                    when {
                        !done -> EndLink("FINISH DAY ${v.day}", picture = checkMark(), says = "Finish day ${v.day} of ${plan!!.name}") {
                            Hub.plans.start(v.id)
                            Hub.plans.mark(v.id, v.day, true)
                            status = "Day ${v.day} of ${plan.name} is read."
                        }
                        following != null -> EndLink("DAY $following", LightIcons.ARROW_RIGHT, says = "Start day $following") {
                            val first = plan!!.chapters(following).firstOrNull() ?: return@EndLink
                            Hub.planVisit = Hub.PlanVisit(v.id, following)
                            go(first.first, first.second)
                        }
                        else -> LightText("PLAN FINISHED", LightTextVariant.Fine, Modifier.weight(1f).padding(end = 0.5f.gridUnitsAsDp()),
                            align = TextAlign.End, lighten = true)
                    }
                }
                else -> Box(Modifier.weight(1f))
            }
        }
    }

    /** The right-hand way on at a chapter's end: words, then a small picture, the whole of it to tap. */
    @Composable
    private fun RowScope.EndLink(words: String, icon: LightIconConfiguration? = null, picture: Painter? = null, says: String? = null,
                                 onClick: () -> Unit) =
        Row(Modifier.weight(1f).lightClickable(onClick = onClick).semantics(mergeDescendants = true) { if (says != null) contentDescription = says },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            LightText(words, LightTextVariant.Fine, Modifier.padding(end = 0.4f.gridUnitsAsDp()), align = TextAlign.End, maxLines = 2)
            if (icon != null) LightIcon(icon, size = 1.5f, contentDescription = null)
            if (picture != null) androidx.compose.foundation.Image(picture, contentDescription = null, modifier = Modifier.size(1.5f.gridUnitsAsDp()))
        }
}

private fun chapterName(bible: Bible, at: Pair<String, Int>) = "${Canon.single(bible.name(at.first), at.first)} ${at.second}"

/** A five-pointed star centred on ([cx], [cy]), [r] to its points. */
private fun star(cx: Float, cy: Float, r: Float): Path = Path().apply {
    for (k in 0 until 10) {
        val radius = if (k % 2 == 0) r else r * 0.45f
        val a = kotlin.math.PI / 2 + k * kotlin.math.PI / 5
        val x = cx + (radius * kotlin.math.cos(a)).toFloat()
        val y = cy - (radius * kotlin.math.sin(a)).toFloat()
        if (k == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/**
 * LightOS's scroll rail, as its lists draw it (a hairline with a short thick bar for where you are), for the chapter's
 * own list: the bar can be dragged to go anywhere in the chapter.
 */
@Composable
private fun ScrollRail(state: LazyListState, laid: ChapterLayout, modifier: Modifier) {
    val ink = LightThemeTokens.colors.content
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val density = LocalDensity.current
        val track = constraints.maxHeight.toFloat()
        val seen by remember(state) { derivedStateOf { state.layoutInfo.viewportSize.height } }
        val viewport = seen.toFloat().takeIf { it > 0 } ?: track
        // The chapter's words and its last row (the buttons), give or take.
        val content = laid.total + viewport * 0.35f
        if (content <= viewport || track <= 0f) return@BoxWithConstraints
        val most = content - viewport
        val thumb = track * (viewport / content).coerceIn(0.1f, 0.85f)
        // Where the bar's top is, asked for afresh each time: by the drawing as the page moves, and by a touch when it
        // comes. (Worked out once, a touch would get the place the bar had when the chapter was opened.)
        val at = {
            val y = (laid.blocks.getOrNull(state.firstVisibleItemIndex)?.top ?: content) + state.firstVisibleItemScrollOffset
            (y / most).coerceIn(0f, 1f) * (track - thumb)
        }
        fun scrollToFraction(f: Float) {
            val target = f.coerceIn(0f, 1f) * most
            val i = laid.blocks.indexOfLast { it.top <= target }.coerceAtLeast(0)
            scope.launch { state.scrollToItem(i, (target - laid.blocks[i].top).toInt()) }
        }
        // Begun again with the list's state and the sizes it works by: a jump within the chapter makes a new state.
        Box(Modifier.fillMaxSize().semantics { contentDescription = "Scroll" }.pointerInput(laid, state, track, viewport) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val grab = down.position.y - at()
                // A touch on the rail off the bar moves the bar there; on the bar, the bar follows the finger.
                if (grab < 0 || grab > thumb) scrollToFraction((down.position.y - thumb / 2) / (track - thumb))
                val offset = if (grab in 0f..thumb) grab else thumb / 2
                drag(down.id) { change ->
                    change.consume()
                    scrollToFraction((change.position.y - offset) / (track - thumb))
                }
            }
        }) {
            Box(Modifier.width(1.dp).fillMaxHeight().align(Alignment.Center).background(ink))
            Box(Modifier.align(Alignment.TopCenter).offset { IntOffset(0, at().roundToInt()) }.width(5.dp).height(with(density) { thumb.toDp() }).background(ink))
        }
    }
}

/** A footnote, over the foot of the page: tap anywhere on it to put it away. */
@Composable
private fun Footnote(modifier: Modifier, title: String, text: String, onClose: () -> Unit) {
    val colors = LightThemeTokens.colors
    Column(modifier.fillMaxWidth().background(colors.background).lightClickable(onClick = onClose)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.content))
        LightText(title, LightTextVariant.Detail, Modifier.padding(start = 1f.gridUnitsAsDp(), end = 1f.gridUnitsAsDp(), top = 0.75f.gridUnitsAsDp()), lighten = true)
        LightText(text, LightTextVariant.Paragraph, Modifier.padding(start = 1f.gridUnitsAsDp(), end = 1f.gridUnitsAsDp(), top = 0.25f.gridUnitsAsDp(),
            bottom = 1f.gridUnitsAsDp()), maxLines = 8)
    }
}

/**
 * Light's speaker without its sound waves: the reader's speaker while nothing is read aloud. LightOS's own "speaker" and
 * "speaker on" are one picture, and the switch has to look off. Drawn as Light draws it, in the theme's colour.
 */
@Composable
private fun speakerOff(): Painter {
    val color = LightThemeTokens.colors.content
    val icon = remember(color) {
        ImageVector.Builder("speaker off", 80.dp, 80.dp, 80f, 80f).addPath(
            pathData = addPathNodes("M17.8004 26.1998H2.40039V52.9998H17.8004L38.1004 70.3998V9.2998L17.8004 26.1998Z"),
            stroke = SolidColor(color), strokeLineWidth = 4f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()
    }
    return rememberVectorPainter(icon)
}

/**
 * A check mark, for finishing a plan's day: LightOS has none (its "accept" is a triangle). Drawn on Light's 30-point
 * sheet at the weight of its arrows, in the theme's colour.
 */
@Composable
private fun checkMark(): Painter {
    val color = LightThemeTokens.colors.content
    val icon = remember(color) {
        ImageVector.Builder("check", 30.dp, 30.dp, 30f, 30f).addPath(
            pathData = addPathNodes("M5.5 15.5 L12 22 L24.5 8.5"),
            stroke = SolidColor(color), strokeLineWidth = 2.9f, strokeLineCap = StrokeCap.Square, strokeLineJoin = StrokeJoin.Miter,
        ).build()
    }
    return rememberVectorPainter(icon)
}
