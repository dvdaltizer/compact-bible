package com.slowpixels.compactbible.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.isSpecified
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.Topics
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightLazyScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.designVerticalPxToSp
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The books of the translation being read, Old and New Testament and any others, opening at the one being read. */
class BooksScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val installed by Hub.bibles.installed.collectAsState()
        val settings by Hub.settings.values.collectAsState()
        val bible = remember(installed, settings.translation) { Hub.bible() }
        val scroll = rememberScrollState()
        var currentAt by remember { mutableFloatStateOf(-1f) }
        LaunchedEffect(currentAt) { if (currentAt > 0) scroll.scrollTo((currentAt - scroll.viewportSize / 3f).toInt().coerceAtLeast(0)) }
        ListPage("Books", back = { goBack() }, scroll = scroll) {
            if (bible == null) { Note("Getting the Bible ready…"); return@ListPage }
            for ((testament, label) in listOf(Canon.Testament.Old to "Old Testament", Canon.Testament.New to "New Testament", Canon.Testament.Deutero to "Other books")) {
                val books = bible.books.filter { it.testament == testament }
                if (books.isEmpty()) continue
                Heading(label)
                for (b in books) {
                    val here = b.code == settings.book
                    Column(if (here) Modifier.onGloballyPositioned { if (currentAt < 0) currentAt = it.positionInParent().y } else Modifier) {
                        Choice(b.name, here) {
                            if (b.chapters == 1) read(Ref(b.code, 1, 1)) else open { ChaptersScreen(it, b.code) }
                        }
                    }
                }
            }
        }
    }
}

/** A book's chapters as a keypad. Hold one to choose a verse in it. */
class ChaptersScreen(sealed: SealedLightActivity, private val book: String) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val settings by Hub.settings.values.collectAsState()
        val bible = remember { Hub.bible() }
        val info = bible?.info(book)
        ListPage(info?.name ?: Canon.name(book), back = { goBack() }) {
            if (info == null) { Note("This book isn't in this translation."); return@ListPage }
            NumberGrid(info.chapters, if (settings.book == book) settings.chapter else 0, onLong = { c -> open { VersesScreen(it, book, c) } }) { c ->
                read(Ref(book, c, 1))
            }
            LightText("Hold a chapter to choose a verse.", LightTextVariant.Fine, Modifier.padding(vertical = 1f.gridUnitsAsDp()), lighten = true)
        }
    }
}

class VersesScreen(sealed: SealedLightActivity, private val book: String, private val chapter: Int) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val bible = remember { Hub.bible() }
        // A translation read online may not have the chapter at hand: the BSB's count stands in.
        val count = remember { bible?.verseCount(book, chapter)?.takeIf { it > 0 } ?: Hub.bibles.bible(Hub.BSB)?.verseCount(book, chapter) ?: 0 }
        ListPage("${bible?.name(book)?.let { Canon.single(it, book) } ?: Canon.name(book)} $chapter", back = { goBack() }) {
            NumberGrid(count, 0) { v -> read(Ref(book, chapter, v), choose = true) }
        }
    }
}

/**
 * Search: a reference ("John 3:16", "ps 23") goes straight there; words find every verse that has them all ("forgiv"
 * finds forgive and forgiveness; "in quotes" finds a phrase); a topic ("worry", "verses about anxiety") brings the
 * passages people chose for it first. It opens on a row to type in and a list of everyday topics to start from, as the
 * Kompakt's does. Typing is LightOS's own keyboard, on a page of its own.
 */
class SearchScreen(sealed: SealedLightActivity) : Page(sealed) {
    private var query by mutableStateOf("")
    private var typing by mutableStateOf(false)
    private var results by mutableStateOf<Pair<List<Bible.Hit>, Int>?>(null)
    /** The topics the search asks about ("verses about anxiety") and their passages, found before the words. */
    private var topics by mutableStateOf<Pair<List<String>, List<Bible.Hit>>?>(null)
    private var problem by mutableStateOf<String?>(null)
    private var asked by mutableIntStateOf(0)
    /** Kept on the screen, so coming back from a passage finds the list where it was. */
    private val list = LazyListState()

    @Composable
    override fun ColumnScope.Body() {
        if (typing) {
            val options = rememberKeyboardOptions()
            val text = rememberTextFieldState(query)
            LightTextInputEditor(
                title = "Search", state = text, keyboardOptionsFlow = options, submitLabel = "SEARCH", singleLine = true, autoCapitalize = false,
                onSubmit = { q ->
                    val t = q.toString().trim()
                    if (t.isNotEmpty()) find(t)
                    typing = false
                },
                onBack = { typing = false },
                modifier = Modifier.background(LightThemeTokens.colors.background),
            )
            return
        }
        if (query.isEmpty()) { Start(); return }
        val bible = remember { Hub.bible() }
        LaunchedEffect(query, asked) {
            if (results != null || bible == null) return@LaunchedEffect
            problem = null
            // First what the search is about, if it names a topic; the words come from the translation being read, or,
            // for one read online that hasn't kept the chapter, from the BSB (it isn't fetched a passage at a time).
            // A reference typed ("psalm 23", "John 3:16") is a place to go, not a topic: OpenBible names some topics after
            // passages, and their lists only crowd the Go to row. A book's name alone ("job") may still be a topic.
            val reference = query.any { it.isDigit() } && Canon.parse(query) != null
            topics = if (reference) null else withContext(Dispatchers.IO) {
                runCatching {
                    Topics.find(query)?.let { found ->
                        val bsb = if (bible.online) Hub.bibles.bible(Hub.BSB) else null
                        found.topics to found.passages.mapNotNull { r ->
                            bible.text(r).takeIf { it.isNotBlank() }?.let { Bible.Hit(r, it) }
                                ?: bsb?.text(r)?.takeIf { it.isNotBlank() }?.let { Bible.Hit(r, it, Hub.abbr(Hub.BSB)) }
                        }
                    }?.takeIf { it.second.isNotEmpty() }
                }.getOrNull()
            }
            // Then the words: a question's framing words ("verses about") are left out. A translation read online asks
            // its service, which can fail.
            val words = Topics.wordsToFind(query)
            results = withContext(Dispatchers.IO) {
                runCatching { bible.search(words) }.getOrElse { e -> problem = e.message ?: "Couldn't search."; emptyList<Bible.Hit>() to 0 }
            }
            list.scrollToItem(0)
        }
        // A reference is offered only where this translation has the place: "pray" also names the Prayer of
        // Manasseh, which most translations leave out.
        val ref = remember(query, bible) {
            Canon.parse(query)?.takeIf { r -> query.length >= 2 && bible?.info(r.book)?.let { r.chapter <= it.chapters } == true }
        }
        val terms = remember(query) {
            Bible.fold(Topics.wordsToFind(query).trim('"')).split(' ').filter { it.isNotBlank() }.flatMap { Bible.forms(it) }.distinct()
        }
        BackBar("“$query”", back = { query = ""; results = null; topics = null; problem = null },
            right = LightBarButton.LightIcon(LightIcons.SEARCH, onClick = { typing = true }, contentDescription = "Search again"))
        val r = results
        val p = problem
        val t = topics
        val about = t?.let { (names, hits) -> "${hits.size} ${if (hits.size == 1) "passage" else "passages"} about ${names.joinToString(", ")}" }
        val found = when {
            bible == null -> "Getting the Bible ready…"
            p != null -> p
            r == null -> if (bible.online) "Asking ${Hub.abbr(bible.id)}…" else "Searching…"
            r.second == 0 -> if (ref != null || about != null) "" else "No verses found"
            r.second > r.first.size -> "${r.second} verses with these words, the first ${r.first.size} shown"
            about != null -> "${r.second} ${if (r.second == 1) "verse" else "verses"} with these words"
            r.second == 1 -> "1 verse"
            else -> "${r.second} verses"
        }
        LightText(listOfNotNull(about, found.ifEmpty { null }).joinToString(", then "), LightTextVariant.Detail, Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp()), lighten = true)
        val row = 7f
        LightLazyScrollView(Modifier.fillMaxWidth().weight(1f).padding(start = 1f.gridUnitsAsDp(), end = 0.5f.gridUnitsAsDp()),
            listState = list, uniformItemHeightGridUnits = row) {
            if (ref != null && bible != null) item("go") {
                Column(Modifier.fillMaxWidth().height(row.gridUnitsAsDp()).press({ read(ref, choose = ref.verse > 0) }).semantics(mergeDescendants = true) {}
                    .padding(vertical = 0.5f.gridUnitsAsDp())) {
                    LightText("GO TO", LightTextVariant.Detail, lighten = true)
                    LightText(ref.label(bible.name(ref.book)).uppercase(), LightTextVariant.Copy, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            // What it's about first, best first, as people voted on OpenBible.info; then the verses with the words.
            if (t != null && bible != null) items(t.second, key = { "t.${it.ref.key}.${it.ref.end}" }) { hit ->
                Column(Modifier.fillMaxWidth().height(row.gridUnitsAsDp()).press({ read(hit.ref, choose = true) }).semantics(mergeDescendants = true) {}
                    .padding(vertical = 0.5f.gridUnitsAsDp())) {
                    LightText(hit.ref.label(bible.name(hit.ref.book)).uppercase() + (hit.from?.let { " · $it" } ?: ""),
                        LightTextVariant.Detail, lighten = true, maxLines = 1)
                    androidx.compose.material3.Text(hit.text, style = lightStyle(LightThemeTokens.typography.paragraph),
                        color = LightThemeTokens.colors.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (r != null && bible != null) items(r.first, key = { it.ref.key }) { hit ->
                Column(Modifier.fillMaxWidth().height(row.gridUnitsAsDp()).press({ read(hit.ref, choose = true) }).semantics(mergeDescendants = true) {}
                    .padding(vertical = 0.5f.gridUnitsAsDp())) {
                    LightText(hit.ref.label(bible.name(hit.ref.book)).uppercase(), LightTextVariant.Detail, lighten = true, maxLines = 1)
                    androidx.compose.material3.Text(bolden(hit.text, terms), style = lightStyle(LightThemeTokens.typography.paragraph),
                        color = LightThemeTokens.colors.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    /** Searches for [t], afresh even when it's what was searched for last, if that one went wrong. */
    private fun find(t: String) {
        if (t != query || problem != null) { query = t; results = null; topics = null; problem = null; asked++ }
    }

    /** Before anything is typed: the row to type in, and the topics to start from, two to a row. */
    @Composable
    private fun ColumnScope.Start() {
        ListPage("Search", back = { goBack() }) {
            Row(Modifier.fillMaxWidth().press({ typing = true }).semantics(mergeDescendants = true) {}.padding(vertical = 0.8f.gridUnitsAsDp()),
                verticalAlignment = Alignment.CenterVertically) {
                LightIcon(LightIcons.SEARCH, size = 1.5f, contentDescription = null)
                LightText("A topic, word or verse", LightTextVariant.Copy, Modifier.padding(start = 0.6f.gridUnitsAsDp()), lighten = true)
            }
            Heading("Topics")
            for (pair in COMMON_TOPICS.chunked(2)) Row(Modifier.fillMaxWidth()) {
                for (topic in pair) Box(Modifier.weight(1f)) { Choice(topic) { find(topic.lowercase()) } }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * Topics to start from, for what someone is going through: each one searches for itself, and the passages people chose
 * for it on OpenBible.info come first. The Kompakt's list; all of them are topics in assets/topics.txt (TopicsTest checks).
 */
val COMMON_TOPICS: List<String> = listOf(
    "Addiction", "Anger", "Anxiety", "Comfort", "Contentment", "Courage", "Death", "Depression", "Doubt", "Encouragement",
    "Faith", "Family", "Fear", "Forgiveness", "Friendship", "Gratitude", "Grief", "Guidance", "Guilt", "Healing", "Hope",
    "Jealousy", "Joy", "Loneliness", "Love", "Marriage", "Money", "Parenting", "Patience", "Peace", "Prayer", "Purpose",
    "Rest", "Shame", "Sickness", "Strength", "Stress", "Suffering", "Temptation", "Trust", "Wisdom", "Work", "Worry",
)

/** A text style of LightOS's, at the size LightText would give it on this screen. */
@Composable
fun lightStyle(style: TextStyle): TextStyle = style.copy(
    fontSize = style.fontSize.value.designVerticalPxToSp(),
    lineHeight = style.lineHeight.value.designVerticalPxToSp(),
    letterSpacing = if (style.letterSpacing.isSpecified) style.letterSpacing.value.designVerticalPxToSp() else style.letterSpacing,
)

/** [text] with the words that begin with any of [terms] in bold. */
private fun bolden(text: String, terms: List<String>): AnnotatedString = buildAnnotatedString {
    val words = Regex("[\\p{L}\\p{N}’']+").findAll(text).toList()
    var at = 0
    for (w in words) {
        val folded = Bible.fold(w.value)
        if (terms.any { folded.startsWith(it.substringBefore(' ')) }) {
            append(text.substring(at, w.range.first))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(w.value) }
            at = w.range.last + 1
        }
    }
    append(text.substring(at))
}
