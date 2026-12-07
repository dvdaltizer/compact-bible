package com.slowpixels.compactbible

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slowpixels.compactbible.audio.Listen
import com.slowpixels.compactbible.data.Assets
import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Bibles
import com.slowpixels.compactbible.data.Daily
import com.slowpixels.compactbible.data.PlanStore
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.SavedStore
import com.slowpixels.compactbible.data.Settings
import com.slowpixels.compactbible.data.Theme
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.audio.LightAudio
import com.thelightphone.sdk.ui.LightThemeController
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The Bible for the life of the process, so it outlives the screens: LightOS can drop and reopen a screen whenever it
 * likes. Everything is kept in the tool's own storage, and nothing the owner keeps leaves the phone. (A translation
 * added to read online asks its publisher for each chapter, with the owner's own code where it needs one.)
 */
object Hub {
    /** As in lighttool.toml. */
    const val VERSION = "1.0.0"

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: Settings
        private set
    lateinit var bibles: Bibles
        private set
    lateinit var saved: SavedStore
        private set
    lateinit var plans: PlanStore
        private set
    lateinit var daily: Daily
        private set

    /** The newest window's way to the tool's own files; replaced by each new window, let go when it closes. */
    @Volatile private var context: SealedLightContext? = null
    private var owner: Any? = null
    private val assets: Assets = { path -> context!!.readAsset(path) }

    /**
     * Where the reader goes next, set by whoever opens it: a passage, with its verses chosen when [choose], and the
     * plan's day it was opened from, if it was.
     */
    class Goto(val ref: Ref, val choose: Boolean, val plan: PlanVisit? = null)
    var goto: Goto? = null

    /** A day of a reading plan being read: its chapters go in the day's order, and the last one ends with a check. */
    data class PlanVisit(val id: String, val day: Int)

    /** The plan's day the reader was last opened from, until it's opened from anywhere else. */
    var planVisit by mutableStateOf<PlanVisit?>(null)

    /** How many readers are in the stack, so a passage opens in the one underneath rather than in another on top. */
    var readers = 0

    /** Set while the screens over the reader take themselves down, so a passage chosen deep in a list lands there. */
    var closeToReader = false

    /** The tool's first screen is up, in a new window. */
    fun attach(by: Any, context: SealedLightContext, audio: LightAudio) {
        this.context = context
        owner = by
        readers = 0
        closeToReader = false
        if (!::settings.isInitialized) {
            val dir = context.filesDir
            settings = Settings(File(dir, "settings.properties"))
            bibles = Bibles(File(dir, "bibles"), File(dir, "online"), assets,
                esvCode = { settings.values.value.esvCode }, apiCode = { settings.values.value.apiCode })
            // A translation that's no longer offered (the NLT, taken out 2026-11-21) can't stay the one being read.
            if (bibles.translation(settings.values.value.translation) == null) settings.update { it.copy(translation = BSB) }
            saved = SavedStore(dir)
            plans = PlanStore(dir)
            daily = Daily(assets)
            // The Bibles that come with the tool are unpacked on first launch, the one being read first; then its
            // verses are read in for search, so the first search is quick.
            scope.launch {
                val first = settings.values.value.translation.takeIf { id -> bibles.catalog.any { it.id == id } }
                for (id in listOfNotNull(first) + bibles.catalog.filter { it.bundled }.map { it.id }) runCatching { bibles.install(id) }
                // Only a head start for the first screens: a damaged Bible must not stop the tool here.
                runCatching {
                    bible()?.let { b ->
                        b.prepare(Daily.verseOfDay().book)
                        b.prepare(settings.values.value.book)
                        b.warm()
                    }
                }
                runCatching { com.slowpixels.compactbible.data.Topics.warm() }
                // What's kept to read offline is looked after: a check with API.Bible when one is due, and any chapters
                // still to fetch. Not on mobile data, where it isn't asked for: a whole Bible is some 25 MB.
                runCatching { if (!context.connectivity.currentStatus.isMetered) bibles.tendKept(scope) }
            }
        }
        applyTheme(settings.values.value.theme)
        Listen.esvUrl = { book, chapter -> com.slowpixels.compactbible.data.Online.esvAudio(settings.values.value.esvCode, book, chapter) }
        Listen.esvChapter = { book, chapter -> bibles.bible(com.slowpixels.compactbible.data.Online.ESV_ID)?.load(book, chapter) }
        Listen.attach(by, audio, assets)
    }

    /** That window is closing. The reading aloud goes on without it. */
    fun detach(by: Any) {
        Listen.detach(by)
        if (by === owner) { context = null; owner = null }
    }

    fun applyTheme(t: Theme) = if (t == Theme.Light) LightThemeController.setLightTheme() else LightThemeController.setDarkTheme()

    /** The translation being read, or else the BSB, or the first one ready. */
    fun bible(): Bible? = bibles.bible(settings.values.value.translation) ?: bibles.bible(BSB)
        ?: bibles.installed.value.firstOrNull()?.let { bibles.bible(it) }

    /** The Berean Standard Bible, which comes with the tool: what Home falls back on, and the verse counts online ones lack. */
    const val BSB = "engbsb"

    /** Takes [id] away; if it was the one being read, the BSB takes its place. */
    fun remove(id: String) {
        if (settings.values.value.translation == id) settings.update { it.copy(translation = BSB) }
        bibles.remove(id)
    }

    /** "BSB", for a translation's id. */
    fun abbr(id: String) = bibles.translation(id)?.abbr ?: id
}
