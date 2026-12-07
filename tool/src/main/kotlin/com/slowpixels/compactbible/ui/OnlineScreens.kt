package com.slowpixels.compactbible.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.data.Online
import com.slowpixels.compactbible.data.RemoteBible
import com.slowpixels.compactbible.data.Service
import com.slowpixels.compactbible.data.SetupCode
import com.thelightphone.sdk.LightQrCodeScanner
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One step of getting a code: its number, then what to do. */
@Composable
private fun Step(n: Int, text: String) = Row(Modifier.fillMaxWidth().padding(vertical = 0.4f.gridUnitsAsDp())) {
    LightText("$n", LightTextVariant.Paragraph, Modifier.width(1.5f.gridUnitsAsDp()), lighten = true)
    LightText(text, LightTextVariant.Paragraph, Modifier.weight(1f))
}

/** A line of small print at a list's foot. */
@Composable
private fun SmallPrint(text: String) =
    LightText(text, LightTextVariant.Fine, Modifier.padding(vertical = 1f.gridUnitsAsDp()), lighten = true)

/**
 * The ESV, if the owner wants it. Crossway lets a free tool read it over the internet with a free code of the reader's
 * own (its terms forbid sharing one), and no more than 500 verses kept on the phone.
 */
class EsvScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        val installed by Hub.bibles.installed.collectAsState()
        ListPage("ESV", back = { goBack() }, bottom = if (s.esvCode.isEmpty()) null else trashBar("Remove the ESV") {
            open { AskScreen(it, "Remove the ESV?", "Your code goes too. Your highlights and notes stay.", "Remove") {
                Hub.remove(Online.ESV_ID)
                Hub.settings.update { v -> v.copy(esvCode = "") }
            } }
        }) {
            Note("The English Standard Version is free to read here, over the internet, if you'd like it. Crossway asks each reader for a free code of their own.")
            if (s.esvCode.isEmpty()) {
                Heading("The easy way")
                Note("On a computer, go to ${SetupCode.PAGE}. It shows you how to get your free code, then makes a QR code to scan here.")
                Item("Scan the setup code", "SCAN") { open { CodeScreen(it, Service.ESV, scan = true) } }
                Heading("Or by hand")
                Step(1, "On a computer, go to api.esv.org/account/create-application. It opens Sign In: choose Create an account, make a free one, then open that address again.")
                Step(2, "The form is for your own reading. Name it CompactBible, choose Personal study, and describe it as your own Bible reading on your Light Phone.")
                Step(3, "Answer Yes to the guidelines question, and No to the AI question: CompactBible has none.")
                Step(4, "Type the code it gives you (it calls it an API key) here.")
                Item("Type your code", "ADD") { open { CodeScreen(it, Service.ESV) } }
            } else {
                if (Online.ESV_ID in installed) Choice("Read in the ESV", s.translation == Online.ESV_ID) {
                    Hub.settings.update { it.copy(translation = Online.ESV_ID) }
                    read(null)
                } else Item("Add the ESV", "ADD", "Your code is saved") { Hub.bibles.addOnline(Online.ESV) }
                Field(hidden(s.esvCode), "Your ESV code") { open { CodeScreen(it, Service.ESV) } }
            }
            SmallPrint("Your code stays on this phone. As Crossway asks, no more than 500 verses of the ESV are kept on it at a time.")
        }
    }
}

/** What an API.Bible code can read, kept while the tool runs so the list isn't asked for each time. */
private object ApiBibles {
    val list = MutableStateFlow<List<RemoteBible>?>(null)

    /** The ones people look for most: first, under Your Bibles; any others go below. */
    private val popular = listOf("niv", "csb", "nkjv", "nasb", "nlt", "amp", "msg", "nirv", "nrsv", "lsb", "cev", "gnt", "gnb", "ncv",
        "icb", "erv", "gw", "ceb", "tpt", "leb", "net")

    fun popular(b: RemoteBible) = popular.any { norm(b.abbr).startsWith(it) }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * The account's own Bibles (its three picks on the free plan): [all] less the public-domain and Creative Commons
     * ones every account gets, many of them free to download here already. The popular ones first.
     */
    fun offer(all: List<RemoteBible>): List<RemoteBible> {
        val ours = Hub.bibles.catalog.flatMap { listOf(norm(it.abbr), norm(it.name)) }.toSet()
        return all.filterNot { it.open || norm(it.abbr) in ours || norm(it.name) in ours }.distinctBy { norm(it.name) }
            .sortedWith(compareBy({ b -> popular.indexOfFirst { norm(b.abbr).startsWith(it) }.let { i -> if (i < 0) 99 else i } }, { it.name }))
    }
}

/**
 * The NIV, CSB, NKJV, NASB and others, if the owner wants them: free through the American Bible Society's API.Bible with
 * a free account of their own, which comes with three copyrighted Bibles. They're read over the internet; API.Bible
 * lets the chapters read stay on the phone for a while (14 days here).
 */
class ApiBibleScreen(sealed: SealedLightActivity) : Page(sealed) {
    private var problem by mutableStateOf<String?>(null)
    private var asked by mutableIntStateOf(0)

    @Composable
    override fun ColumnScope.Body() {
        val s by Hub.settings.values.collectAsState()
        val online by Hub.bibles.online.collectAsState()
        val busy by Hub.bibles.busy.collectAsState()
        val list by ApiBibles.list.collectAsState()
        LaunchedEffect(this, s.apiCode, asked) {
            if (s.apiCode.isEmpty() || ApiBibles.list.value != null) return@LaunchedEffect
            problem = null
            runCatching { withContext(Dispatchers.IO) { Online.apiBibles(s.apiCode) } }
                .onSuccess { ApiBibles.list.value = it }
                .onFailure { problem = it.message ?: "Couldn't get your list." }
        }
        ListPage("API.Bible", back = { goBack() }, bottom = if (s.apiCode.isEmpty()) null else trashBar("Remove your API.Bible Bibles") {
            open { AskScreen(it, "Remove your API.Bible Bibles?", "Your code goes too. Your highlights and notes stay.", "Remove") {
                for (t in Hub.bibles.online.value.filter { t -> Online.isApi(t.id) }) Hub.remove(t.id)
                Hub.settings.update { v -> v.copy(apiCode = "") }
                ApiBibles.list.value = null
            } }
        }) {
            Note("The NIV, CSB, NKJV, NLT, NASB, Amplified Bible, The Message and others are free to read here over the internet, if you'd like them. " +
                "They come through API.Bible, from the American Bible Society, where each reader needs a free account. It comes with three of these Bibles.")
            if (s.apiCode.isEmpty()) {
                Heading("Get your free code")
                // The steps follow API.Bible's own form, page by page, as it was on 2026-11-21 (its first two pages were
                // read; the pages after Create Account weren't, so step 5 only says what to leave empty).
                Heading("The easy way")
                Note("On a computer, go to ${SetupCode.PAGE}. It shows you how to get your free account and code, then makes a QR code to scan here.")
                Item("Scan the setup code", "SCAN") { open { CodeScreen(it, Service.API, scan = true) } }
                Heading("Or by hand")
                Note("API.Bible's form is written for people who make apps. These answers are for one reader: you.")
                Step(1, "On a computer, go to api.bible/sign-up. Under Starter Plan, $0, press Get Started Now.")
                Step(2, "App Name: CompactBible. Ads or revenue: No. End Users: 0-1K.")
                Step(3, "Choose your country. Press + beside up to three Bibles, such as the NIV, CSB or NLT, then Continue.")
                Step(4, "Create Your Account: your name, Individual, your email and a password. Press Create Account.")
                Step(5, "Finish the pages that follow. If one asks for a web address, a DBL key or a logo, leave it empty.")
                Step(6, "Sign in at api.bible. Your API key is at the top right of your dashboard: type it here.")
                Note("The free plan gives three Bibles and 5,000 requests a month: a chapter opened or a search is one.")
                Item("Type your code", "ADD") { open { CodeScreen(it, Service.API) } }
            } else {
                Heading("Your Bibles")
                val l = list
                val p = problem
                when {
                    p != null -> { Note(p); Item("Try again") { problem = null; ApiBibles.list.value = null; asked++ } }
                    l == null -> Note("Getting your list from API.Bible…")
                    else -> {
                        val have = online.filter { Online.isApi(it.id) }.map { it.remote }.toSet()
                        val (mine, others) = ApiBibles.offer(l).partition { ApiBibles.popular(it) }
                        if (mine.isEmpty()) Note("Your account doesn't have any of these Bibles yet. Add up to three on your API.Bible dashboard, then come back.")
                        @Composable fun Offer(b: RemoteBible) {
                            val id = "api-${b.id}"
                            if (b.id in have) Choice(b.name, s.translation == id, "${b.abbr} · Added") {
                                Hub.settings.update { it.copy(translation = id) }
                                read(null)
                            } else Item(b.name, busy[id] ?: "ADD", b.abbr) { add(b, s.apiCode) }
                        }
                        for (b in mine) Offer(b)
                        if (others.isNotEmpty()) {
                            Heading("Others on your account")
                            for (b in others) Offer(b)
                        }
                    }
                }
                Field(hidden(s.apiCode), "Your API.Bible code") { open { CodeScreen(it, Service.API) } }
            }
            SmallPrint("Your code stays on this phone. To change which three Bibles you have, change them on your API.Bible dashboard.")
        }
    }

    private fun add(b: RemoteBible, code: String) {
        val id = "api-${b.id}"
        if (Hub.bibles.busy.value.containsKey(id)) return
        problem = null
        Hub.bibles.busy.update { it + (id to "ADDING") }
        Hub.scope.launch(Dispatchers.IO) {
            runCatching { Online.apiTranslation(code, b) }
                .onSuccess { Hub.bibles.addOnline(it) }
                .onFailure { e -> withContext(Dispatchers.Main) { problem = "${b.abbr}: ${e.message ?: "Couldn't add it."}" } }
            Hub.bibles.busy.update { it - id }
        }
    }
}

/** "NIV", "NIV and CSB", "NIV, CSB and NKJV". */
fun andList(items: List<String>): String = when (items.size) {
    0 -> ""
    1 -> items[0]
    else -> items.dropLast(1).joinToString(", ") + " and " + items.last()
}

/**
 * Typing a code (the ESV's or API.Bible's) on LightOS's keyboard, checking it with the service, then saying plainly that
 * it worked and what it brought: the ESV, ready to read; or the Bibles an API.Bible account has, offered to add at once.
 */
class CodeScreen(sealed: SealedLightActivity, first: Service, scan: Boolean = false) : Page(sealed) {
    private enum class Phase { Scanning, Typing, Checking, Problem, Confirmed, Adding, Added }

    /** Which code this is: a scanned setup code holding only the other one switches it. */
    private var service = first
    private var phase by mutableStateOf(if (scan) Phase.Scanning else Phase.Typing)
    /** Where TRY AGAIN goes: back to the camera after a scan, else to the keyboard. */
    private val retry = if (scan) Phase.Scanning else Phase.Typing
    /** What became of the other code in a scanned setup code, said under this one's result. */
    private var also by mutableStateOf("")
    private var code by mutableStateOf(Hub.settings.values.value.let { if (service == Service.ESV) it.esvCode else it.apiCode })
    private var problem by mutableStateOf("")
    /** The account's popular Bibles not added yet, and those already added. */
    private var picks by mutableStateOf<List<RemoteBible>>(emptyList())
    private var already by mutableStateOf<List<RemoteBible>>(emptyList())
    private var progress by mutableStateOf("")
    private var added by mutableStateOf<List<RemoteBible>>(emptyList())
    private var missed by mutableStateOf("")

    @Composable
    override fun ColumnScope.Body() {
        if (phase == Phase.Scanning) {
            LightQrCodeScanner(
                onScanned = { t -> Hub.scope.launch(Dispatchers.Main) { scanned(t) } },
                onBack = { goBack() },
                title = "Scan setup code",
                modifier = Modifier.background(LightThemeTokens.colors.background),
            )
            return
        }
        val label = if (service == Service.ESV) "ESV code" else "API.Bible code"
        if (phase == Phase.Typing) {
            val options = rememberKeyboardOptions()
            val text = rememberTextFieldState(code)
            LightTextInputEditor(
                title = label, state = text, keyboardOptionsFlow = options, submitLabel = "CHECK", singleLine = true, autoCapitalize = false,
                onSubmit = { q ->
                    // A code pasted with the word Crossway puts before it, or with spaces, still counts.
                    val c = q.toString().filterNot { it.isWhitespace() }.removePrefix("Token").removePrefix("token")
                    if (c.isEmpty()) goBack() else { code = c; phase = Phase.Checking; check() }
                },
                onBack = { goBack() },
                modifier = Modifier.background(LightThemeTokens.colors.background),
            )
            return
        }
        BackBar(label, back = { goBack() })
        val (title, detail) = when (phase) {
            Phase.Checking -> "" to "Checking your code with ${service.site}…"
            Phase.Problem -> "" to problem
            Phase.Confirmed -> "Code confirmed" to when {
                service == Service.ESV -> "The ESV is added to your translations."
                picks.isNotEmpty() -> "Your account has the ${andList(picks.map { it.abbr })}. Add ${if (picks.size == 1) "it" else "them"} to your translations?"
                already.isNotEmpty() -> "The ${andList(already.map { it.abbr })} ${if (already.size == 1) "is" else "are"} already added."
                else -> "There are no Bibles on your account yet. Pick up to three at api.bible, then type your code again."
            }
            Phase.Adding -> "" to progress
            Phase.Added -> (if (added.size == 1) "1 Bible added" else "${added.size} Bibles added") to
                (if (added.isEmpty()) "" else "The ${andList(added.map { it.abbr })} ${if (added.size == 1) "is" else "are"} now in your translations.") +
                (if (missed.isNotEmpty()) " $missed" else "")
            Phase.Typing, Phase.Scanning -> "" to ""
        }.let { (t, d) -> t to (if (also.isEmpty() || phase == Phase.Checking || phase == Phase.Adding) d else "$d $also".trim()) }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 2f.gridUnitsAsDp()), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (title.isNotEmpty()) LightText(title, LightTextVariant.Copy, align = androidx.compose.ui.text.style.TextAlign.Center)
                if (detail.isNotEmpty()) LightText(detail, LightTextVariant.Paragraph, Modifier.padding(top = 1f.gridUnitsAsDp()),
                    align = androidx.compose.ui.text.style.TextAlign.Center, lighten = title.isNotEmpty())
            }
        }
        val bar = when (phase) {
            Phase.Problem -> listOf(LightBarButton.Text("TRY AGAIN", onClick = { phase = retry }))
            Phase.Confirmed -> when {
                service == Service.ESV -> listOf(
                    LightBarButton.Text("DONE", onClick = { goBack() }),
                    LightBarButton.Text("READ", onClick = { readIn(Online.ESV_ID) }),
                )
                picks.isNotEmpty() -> listOf(
                    LightBarButton.Text("CHOOSE", onClick = { goBack() }),
                    LightBarButton.Text(if (picks.size == 1) "ADD" else "ADD ALL", onClick = { addAll() }),
                )
                else -> listOf(LightBarButton.Text("DONE", onClick = { goBack() }))
            }
            Phase.Added -> listOfNotNull(
                LightBarButton.Text("DONE", onClick = { goBack() }),
                added.firstOrNull()?.let { b -> LightBarButton.Text("READ", onClick = { readIn("api-${b.id}") }) },
            )
            else -> null
        }
        if (bar != null) LightBottomBar(bar)
    }

    /** A code read by the camera: this page's code is checked as if typed; the other one, if there, is checked and kept too. */
    private fun scanned(text: String) {
        if (phase != Phase.Scanning) return
        val setup = SetupCode.read(text)
        if (setup == null) {
            problem = "That isn't a code from ${SetupCode.PAGE}. Make one there, then scan it again."
            phase = Phase.Problem
            return
        }
        if (!setup.has(service)) service = if (service == Service.ESV) Service.API else Service.ESV
        code = setup.code(service)
        val other = if (service == Service.ESV) Service.API else Service.ESV
        if (setup.has(other)) keepOther(other, setup.code(other))
        phase = Phase.Checking
        check()
    }

    /** Checks and keeps the second code from a setup code, quietly, then says how it went. */
    private fun keepOther(other: Service, c: String) {
        Hub.scope.launch(Dispatchers.IO) {
            val result = runCatching { if (other == Service.ESV) { Online.checkEsv(c); null } else Online.apiBibles(c) }
            withContext(Dispatchers.Main) {
                result.onSuccess { list ->
                    if (other == Service.ESV) {
                        Hub.settings.update { it.copy(esvCode = c) }
                        Hub.bibles.addOnline(Online.ESV)
                        also = "The ESV is added too."
                    } else {
                        Hub.settings.update { it.copy(apiCode = c) }
                        ApiBibles.list.value = list
                        also = "Your API.Bible code is saved too: choose its Bibles under Menu › Translation › API.Bible."
                    }
                }.onFailure { also = "The ${if (other == Service.ESV) "ESV" else "API.Bible"} code in it didn't work." }
            }
        }
    }

    /** Reads in [id] from here: it becomes the translation, and the reader opens. */
    private fun readIn(id: String) {
        Hub.settings.update { it.copy(translation = id) }
        read(null)
    }

    private fun check() {
        val c = code
        Hub.scope.launch(Dispatchers.IO) {
            val result = runCatching { if (service == Service.ESV) { Online.checkEsv(c); null } else Online.apiBibles(c) }
            withContext(Dispatchers.Main) {
                result.onSuccess { list ->
                    if (service == Service.ESV) {
                        Hub.settings.update { it.copy(esvCode = c) }
                        Hub.bibles.addOnline(Online.ESV)
                    } else {
                        Hub.settings.update { it.copy(apiCode = c) }
                        ApiBibles.list.value = list
                        // Only the popular ones are offered here; anything else waits on the list, to add by choice.
                        val have = Hub.bibles.online.value.filter { Online.isApi(it.id) }.map { it.remote }.toSet()
                        val mine = ApiBibles.offer(list.orEmpty()).filter { ApiBibles.popular(it) }
                        picks = mine.filterNot { it.id in have }
                        already = mine.filter { it.id in have }
                    }
                    phase = Phase.Confirmed
                }.onFailure { e ->
                    val status = (e as? com.slowpixels.compactbible.data.Net.Failure)?.status ?: 0
                    problem = if (status == 401 || status == 403) "${if (service == Service.ESV) "Crossway" else "API.Bible"} didn't accept that code. " +
                        "Check each letter and number, and try again." else e.message ?: "That code didn't work."
                    phase = Phase.Problem
                }
            }
        }
    }

    /** Adds the account's popular Bibles one after another, saying which as it goes. */
    private fun addAll() {
        val c = code
        val todo = picks
        phase = Phase.Adding
        Hub.scope.launch(Dispatchers.Main) {
            val done = mutableListOf<RemoteBible>()
            val failed = mutableListOf<String>()
            for ((i, b) in todo.withIndex()) {
                progress = "Adding the ${b.abbr} (${i + 1} of ${todo.size})…"
                runCatching { withContext(Dispatchers.IO) { Online.apiTranslation(c, b) } }
                    .onSuccess { Hub.bibles.addOnline(it); done += b }
                    .onFailure { failed += b.abbr }
            }
            added = done
            missed = if (failed.isEmpty()) "" else "Couldn't add the ${andList(failed)}: try again from the list."
            phase = Phase.Added
        }
    }
}
