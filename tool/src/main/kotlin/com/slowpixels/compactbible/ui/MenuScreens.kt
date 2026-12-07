package com.slowpixels.compactbible.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Keeping
import com.slowpixels.compactbible.data.Kept
import com.slowpixels.compactbible.data.Online
import com.slowpixels.compactbible.data.OnlineBible
import com.slowpixels.compactbible.data.PageKeys
import com.slowpixels.compactbible.data.Plan
import com.slowpixels.compactbible.data.ReadingFont
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.Settings
import com.slowpixels.compactbible.data.Spacing
import com.slowpixels.compactbible.data.Theme
import com.slowpixels.compactbible.data.Translation
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.launch

class MenuScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        val saved by Hub.saved.all.collectAsState()
        val active by Hub.plans.active.collectAsState()
        val audio by Listen.state.collectAsState()
        // In three groups, by what they're for: what's yours, how it reads, and the tool itself. The day's reading
        // isn't here: Home has it.
        ListPage("Menu", back = { goBack() }) {
            if (audio.active) Item("Listening", "${Canon.single(Canon.name(audio.book), audio.book)} ${audio.chapter}") { open(::ListenScreen) }
            Item("Plans", active.mapNotNull { p -> Plan.byId(p.id)?.let { p.next(it) } }.firstOrNull()?.let { "Day $it" }) { open(::PlansScreen) }
            Item("Saved", saved.size.takeIf { it > 0 }?.toString()) { open(::SavedScreen) }
            Gap()
            Item("Translation", Hub.abbr(s.translation)) { open(::TranslationsScreen) }
            Item("Text", "${s.font.label}, ${s.textSize}") { open(::TextScreen) }
            Item("Volume keys", s.pageKeys.label) { open(::VolumeKeysScreen) }
            Gap()
            Item("Help") { open(::HelpScreen) }
            Item("About") { open(::AboutScreen) }
        }
    }
}

/** How the words are set: size, type, line spacing, the page, and Jesus' words. A sample shows each change at once. */
class TextScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        val sample = remember(s.translation) {
            Hub.bible()?.let { b -> b.text(Ref("JHN", 1, 1, 2)).takeIf { it.isNotEmpty() } }
                ?: "In the beginning was the Word, and the Word was with God, and the Word was God."
        }
        ListPage("Text", back = { goBack() }) {
            androidx.compose.material3.Text(sample, color = LightThemeTokens.colors.content, maxLines = 6,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = readingFamily(s.font), fontSize = s.textSize.sp, lineHeight = (s.textSize * s.spacing.factor).sp),
                modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp(), bottom = 0.5f.gridUnitsAsDp()))
            Heading("Size")
            Picks(Settings.SIZES.map { it.toString() }, Settings.SIZES.indexOf(s.textSize)) { i -> Hub.settings.update { it.copy(textSize = Settings.SIZES[i]) } }
            Heading("Type")
            for (f in ReadingFont.entries) Choice(f.label, s.font == f) { Hub.settings.update { it.copy(font = f) } }
            Heading("Line spacing")
            for (sp in Spacing.entries) Choice(sp.label, s.spacing == sp) { Hub.settings.update { it.copy(spacing = sp) } }
            Heading("Page")
            for (t in Theme.entries) Choice(t.label, s.theme == t) { Hub.settings.update { it.copy(theme = t) }; Hub.applyTheme(t) }
            Heading("Words of Jesus")
            Choice("In bold", s.jesusBold) { Hub.settings.update { it.copy(jesusBold = true) } }
            Choice("Plain", !s.jesusBold) { Hub.settings.update { it.copy(jesusBold = false) } }
        }
    }
}

/** A row of short choices, four across; the one in use is underlined. */
@Composable
private fun Picks(options: List<String>, chosen: Int, perRow: Int = 4, onPick: (Int) -> Unit) {
    for (row in options.indices.chunked(perRow)) Row(Modifier.fillMaxWidth().height(3f.gridUnitsAsDp())) {
        for (i in row) Box(Modifier.weight(1f).fillMaxHeight().press({ onPick(i) }).semantics { selected = i == chosen }, contentAlignment = Alignment.CenterStart) {
            LightText(options[i], LightTextVariant.Copy, underline = i == chosen)
        }
        repeat(perRow - row.size) { Box(Modifier.weight(1f)) }
    }
}

class VolumeKeysScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        ListPage("Volume keys", back = { goBack() }) {
            for (k in PageKeys.entries) Choice(k.label, s.pageKeys == k) { Hub.settings.update { it.copy(pageKeys = k) } }
            Note("In the reader, the volume keys can turn the page instead of setting the volume. While the Bible is read aloud they set the volume.",
                Modifier.padding(top = 1f.gridUnitsAsDp()))
        }
    }
}

/**
 * The translations: those ready to read (tap to read in it, hold for its details); popular ones to add if the owner
 * wants them, read online (the ESV and NIV, CSB, NKJV… with a free code of their own); the other
 * English ones free to download from eBible.org (2–4 MB); then other languages.
 */
/**
 * Which translation to read: the ones ready, to choose from. Adding more (online with a code, or a download) is a page
 * of its own, so this one stays short.
 */
class TranslationsScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        val installed by Hub.bibles.installed.collectAsState()
        val online by Hub.bibles.online.collectAsState()
        val fetching by Hub.bibles.keeping.collectAsState()
        val catalog = Hub.bibles.catalog
        ListPage("Translation", back = { goBack() }) {
            val ready = catalog.filter { it.id in installed } + online.mapNotNull { Hub.bibles.translation(it.id) }
            val keptNow = remember(installed, fetching) { ready.mapNotNull { t -> Hub.bibles.kept(t.id)?.let { t.id to it } }.toMap() }
            for (t in ready) Choice(t.name, t.id == s.translation, when {
                t.online == null -> "${t.abbr} · ${t.language}"
                keptNow[t.id]?.let { it.want != Kept.None && it.have >= it.total } == true -> "${t.abbr} · Kept offline"
                else -> "${t.abbr} · Read online"
            },
                audio = t.id == Hub.BSB || t.id == Online.ESV_ID, onLongClick = { open { TranslationInfoScreen(it, t.id) } }) {
                Hub.settings.update { it.copy(translation = t.id) }
                goBack()
            }
            Gap()
            Item("Add a translation", detail = "The NIV, ESV and more, or free to download") { open(::AddTranslationScreen) }
            LightText("The speaker marks those read aloud in their own words; the others are read aloud in the BSB. " +
                "Hold a translation for its details.", LightTextVariant.Fine,
                Modifier.padding(vertical = 1f.gridUnitsAsDp()), lighten = true)
        }
    }
}

/** More translations: the popular ones read online with a free code of the reader's own, then those free to download. */
class AddTranslationScreen(sealed: SealedLightActivity) : Page(sealed) {
    private var error by mutableStateOf("")

    @Composable
    override fun ColumnScope.Body() {
        val installed by Hub.bibles.installed.collectAsState()
        val busy by Hub.bibles.busy.collectAsState()
        val online by Hub.bibles.online.collectAsState()
        val catalog = Hub.bibles.catalog
        ListPage("Add a translation", back = { goBack() }) {
            if (error.isNotEmpty()) Note(error)
            Heading("Read online")
            LightText("Popular translations, free to read over the internet. Each needs a free code from its publisher.",
                LightTextVariant.Fine, Modifier.padding(bottom = 0.25f.gridUnitsAsDp()), lighten = true)
            // The ESV stays listed once added, as the way to its code.
            Item("English Standard Version", if (Online.ESV_ID in installed) "ADDED" else "ADD", "ESV · Needs a free code from esv.org", audio = true) { open(::EsvScreen) }
            val picked = online.count { Online.isApi(it.id) }
            Item("NIV, CSB, NLT and more", if (picked > 0) "$picked ADDED" else "ADD", "Up to three · Needs a free code from api.bible") { open(::ApiBibleScreen) }
            val english = catalog.filter { it.language == "English" && it.id !in installed }
            if (english.isNotEmpty()) Heading("Free to download")
            for (t in english) Item(t.name, busy[t.id] ?: "GET", "${t.abbr} · ${t.contents}") { get(t, busy) }
            Heading("Other languages")
            Item("Languages", catalog.count { it.language != "English" }.toString()) { open(::LanguagesScreen) }
        }
    }

    private fun get(t: Translation, busy: Map<String, String>) {
        if (busy.containsKey(t.id)) return
        error = ""
        Hub.scope.launch { runCatching { Hub.bibles.install(t.id) }.onFailure { error = "${t.abbr}: ${it.message ?: "Couldn't download it."}" } }
    }
}

class LanguagesScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val langs = remember { Hub.bibles.catalog.filter { it.language != "English" }.groupBy { it.language }.toSortedMap() }
        ListPage("Languages", back = { goBack() }) {
            for ((lang, list) in langs) Item(lang, list.size.toString()) { open { LanguageScreen(it, lang) } }
        }
    }
}

class LanguageScreen(sealed: SealedLightActivity, private val name: String) : Page(sealed) {
    private var error by mutableStateOf("")

    @Composable
    override fun ColumnScope.Body() {
        val installed by Hub.bibles.installed.collectAsState()
        val busy by Hub.bibles.busy.collectAsState()
        val s by Hub.settings.values.collectAsState()
        val list = remember(name) { Hub.bibles.catalog.filter { it.language == name } }
        ListPage(name, back = { goBack() }) {
            if (error.isNotEmpty()) Note(error)
            for (t in list) {
                val detail = listOfNotNull(t.native?.takeIf { it != name }, t.contents).joinToString(" · ")
                if (t.id in installed) Choice(t.name, t.id == s.translation, detail, onLongClick = { open { TranslationInfoScreen(it, t.id) } }) {
                    Hub.settings.update { it.copy(translation = t.id) }
                    read(null)
                } else Item(t.name, busy[t.id] ?: "GET", detail) {
                    if (!busy.containsKey(t.id)) {
                        error = ""
                        Hub.scope.launch { runCatching { Hub.bibles.install(t.id) }.onFailure { error = it.message ?: "Couldn't download it." } }
                    }
                }
            }
        }
    }
}

/**
 * A translation's details and licence, keeping it to read offline where its publisher allows that (API.Bible does;
 * Crossway doesn't, for the ESV), and Remove (not for the one being read).
 */
class TranslationInfoScreen(sealed: SealedLightActivity, private val id: String) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val t = Hub.bibles.translation(id)
        val s by Hub.settings.values.collectAsState()
        val copyright = remember(id) { if (t?.online != null) "" else Hub.bibles.bible(id)?.copyright().orEmpty() }
        if (t == null) { ListPage("Translation", back = { goBack() }) {}; return }
        val service = t.online
        val fetching by Hub.bibles.keeping.collectAsState()
        // Counted on the phone when the page opens, and again whenever fetching starts, gets further or stops.
        val kept = remember(id, fetching[id]) { Hub.bibles.kept(id) }
        val online = remember(id) { Hub.bibles.bible(id) as? OnlineBible }
        ListPage(t.abbr, back = { goBack() }, bottom = if (id != s.translation) trashBar("Remove ${t.abbr}") {
            val detail = if (service != null) "You can add it again any time. Your highlights and notes stay." else "Your highlights and notes stay."
            open { AskScreen(it, "Remove ${t.abbr}?", detail, "Remove") { Hub.remove(id); goBack() } }
        } else null) {
            Fact("Name", t.name)
            if (service != null) {
                Fact("Read", "Online, from ${service.publisher} (${service.site}).")
                Fact("Copyright", t.license)
                if (kept == null || online == null) Fact("Offline", "Crossway lets a phone keep 500 verses of the ESV at most, so it can't be " +
                    "kept whole. The chapters you read last stay on this phone for two weeks.")
                else KeepOffline(t.abbr, kept, online)
            } else {
                Fact("Contains", t.contents)
                Fact("License", t.license)
                if (copyright.isNotEmpty()) Fact("From the publisher", copyright.take(1200))
            }
        }
    }
}

/**
 * Keeping a translation read online on the phone, to read with no connection: how it stands, and what can be done.
 * The fetching goes on in the tool while it's open, whatever screen is up.
 */
@Composable
private fun Page.KeepOffline(abbr: String, kept: Keeping, online: OnlineBible) {
    val nt = kept.want == Kept.NewTestament
    val hasOld = remember(online) { online.chapters(Kept.Whole).size > online.chapters(Kept.NewTestament).size }
    val what = if (nt) "the New Testament" else "the whole Bible"
    Fact("Offline", when {
        kept.running -> "Fetching $what: ${kept.have} of ${kept.total} chapters. Keep CompactBible open."
        kept.want == Kept.None -> "It can be kept on this phone to read with no connection: API.Bible allows that while CompactBible " +
            "checks with it at least every 30 days."
        kept.problem.isNotEmpty() -> "${kept.have} of ${kept.total} chapters are on this phone. ${kept.problem}"
        kept.have >= kept.total -> "${what.replaceFirstChar { it.uppercase() }} is on this phone. It's checked with API.Bible every two weeks " +
            "when there's a connection; after 30 days without one, it waits for the next. Search still needs a connection."
        else -> "${kept.have} of ${kept.total} chapters of $what are on this phone."
    })
    fun ask(want: Kept) {
        val n = online.chapters(want).size
        open { AskScreen(it, if (want == Kept.Whole) "Keep the whole Bible?" else "Keep the New Testament?",
            "%,d chapters, one request each, of the 5,000 a month on API.Bible's free plan. It takes a while: keep CompactBible open.".format(n),
            "Keep it") { Hub.bibles.keepOffline(Hub.scope, online.id, want) } }
    }
    when {
        kept.running -> Item("Stop") { Hub.bibles.stopKeeping(online.id) }
        kept.want == Kept.None -> {
            if (hasOld) Item("Keep the New Testament") { ask(Kept.NewTestament) }
            Item("Keep the whole Bible") { ask(Kept.Whole) }
        }
        else -> {
            if (kept.have < kept.total) Item("Carry on") { Hub.bibles.keepOffline(Hub.scope, online.id, kept.want) }
            else if (nt && hasOld) Item("Keep the whole Bible") { ask(Kept.Whole) }
            Item("Remove the offline copy") {
                open { AskScreen(it, "Remove the offline copy?", "$abbr stays in your translations, read online.", "Remove") { Hub.bibles.dropKept(online.id) } }
            }
        }
    }
}

class HelpScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        ListPage("Help", back = { goBack() }) {
            // David's own plain words, as the Kompakt's Help has them since 1.0.13, told for the Light Phone's buttons.
            for ((what, how) in listOf(
                "Read on" to "Scroll, or press the volume keys if you turned that on in Menu > Volume keys.",
                "Next chapter" to "Swipe sideways, or use the arrows at the end of the chapter.",
                "Books and chapters" to "Tap the title at the top, or the list icon on Home, to pick a book and chapter.",
                "Change translation" to "Tap the translation name at the bottom of the page to switch. You stay in the same chapter.",
                "Read offline" to "Every free translation downloads in full to your phone. To save an API.Bible translation offline too, " +
                    "press and hold it in Menu > Translation, then tap Keep the whole Bible.",
                "Search" to "Tap the search icon on Home.",
                "Search by topic" to "Type what you're facing, like \"depression\", \"feeling lonely\", or \"verses about worry\". " +
                    "Passages readers picked for that topic appear first, or tap a topic in Search to browse ideas.",
                "Jump to a verse" to "Press and hold a chapter number, or search a reference like \"John 3:16\".",
                "Select verses" to "Press and hold a verse, then tap others to select more. Tap the X at the top or go back to clear your selection.",
                "Footnotes" to "Tap any small footnote letter in the text to read it.",
                "Highlight" to "Select a verse, then tap Highlight. It marks the verse in gray.",
                "Bookmark" to "Select a verse, then tap the star. A star shows in the margin. Tap the star to remove it.",
                "Note" to "Select a verse, then tap the pencil and type it. A dot shows in the margin. Tap the dot to read it.",
                "Listen" to "Tap the speaker icon to start or stop audio. Audio reads the BSB while tracking each verse on screen, " +
                    "and returns to your chosen translation when you stop. ESV plays in its own audio.",
                "While listening" to "The page scrolls along as it reads. If you scroll away, it stays put until you tap Follow at the " +
                    "bottom. Swiping to another chapter moves the audio with you. Tap the dots at the top for speed, sleep timer, and " +
                    "verse-by-verse controls, or tap along the line there to jump to a verse.",
                "Reading plans" to "Open the day's reading from Home or Menu > Plans and read. At the end of the day's last chapter, " +
                    "tap the check to finish the day, then go on to the next.",
                "Words of Jesus" to "Shown in bold by default. Turn this off in Menu > Text.",
                "Search tips" to "Search finds verses with all of your words. Put a phrase \"in quotes\" to match it exactly.",
                "More translations" to "Menu > Translation: add the ESV, NIV and more if you want.",
            )) Item(what, detail = how)
        }
    }
}

class AboutScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        ListPage("About", back = { goBack() }) {
            val gap = Modifier.padding(bottom = 1f.gridUnitsAsDp())
            LightText("CompactBible", LightTextVariant.Heading, gap)
            LightText("The Bible to read and to listen to: three translations on the phone, many more free to download, and the NIV, ESV " +
                "and others to add if you want; the Berean Standard Bible read aloud, Spurgeon's Morning and Evening, reading plans, and " +
                "your own highlights, bookmarks and notes.", LightTextVariant.Paragraph, gap)
            LightText("No ads or tracking, and no account needed. What you keep stays on this phone.", LightTextVariant.Paragraph, gap)
            Item("Sources and licenses") { open(::SourcesScreen) }
            LightText("Version ${Hub.VERSION}", LightTextVariant.Paragraph, Modifier.padding(top = 1f.gridUnitsAsDp()), lighten = true)
            LightText("Made by Slow Pixels", LightTextVariant.Paragraph, lighten = true)
        }
    }
}

class SourcesScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        ListPage("Sources", back = { goBack() }) {
            Fact("Bible texts", "Public domain and Creative Commons translations from eBible.org, and the NET Bible by permission of " +
                "Biblical Studies Press (netbible.com). Hold a translation for its license.")
            Fact("Read online, if you add them", "The English Standard Version " +
                "from Crossway (api.esv.org), with your own free code. The NIV, CSB, NKJV and others through API.Bible from the American " +
                "Bible Society (api.bible), with your own free code. Each is free for a free tool like this one, and only as much as its " +
                "publisher allows is kept on the phone.")
            Fact("Words of Jesus", "From the World English Bible's marks where a translation has none of its own, so a few may be slightly off.")
            Fact("Audio", "The Berean Standard Bible read by Bob Hays, public domain, streamed from openbible.com. Where each verse starts is measured from the recording itself. " +
                "Reading the ESV, Crossway's own recording, through the ESV API with your code. Crossway gives no verse times, so with the tool open each ESV chapter is fetched a second time " +
                "to find the reader's pauses, which place its bar. Both are streamed, and none of it is kept on the phone.")
            Fact("Devotional", "Morning and Evening by C. H. Spurgeon (1865), public domain, from CCEL.")
            Fact("Topics", "Search by topic uses the OpenBible.info topical Bible (openbible.info/topics, CC BY 4.0): passages ranked by " +
                "people's votes. It's on the phone; nothing is sent. Read each one in its chapter.")
            Fact("Privacy", "Highlights, bookmarks, notes and plans stay on this phone. The tool reaches the internet only to download a translation " +
                "you ask for (eBible.org), to read a translation you added online (Crossway or API.Bible, which see the chapters " +
                "asked for), and to stream the reading aloud (openbible.com, or Crossway for the ESV's). Your codes stay on this phone, sealed.")
            Fact("Code", "Free and open source, MIT license. Built on Light's own kit.")
        }
    }
}
