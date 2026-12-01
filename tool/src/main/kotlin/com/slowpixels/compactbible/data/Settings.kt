package com.slowpixels.compactbible.data

import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.Properties

/** The reading type: LightOS's own face (a sans serif), or the phone's serif. */
enum class ReadingFont(val label: String) { Light("Sans"), Serif("Serif") }

/** Space between lines, as a multiple of the text size. */
enum class Spacing(val label: String, val factor: Float) { Tight("Compact", 1.3f), Normal("Normal", 1.5f), Loose("Relaxed", 1.75f), Wide("Wide", 2.0f) }

/** The page: white words on black, as LightOS starts, or black on white. */
enum class Theme(val label: String) { Dark("Dark"), Light("Light") }

/** Whether the volume keys turn the reader's pages, and which way; Off leaves them to the volume. */
enum class PageKeys(val label: String) { Off("Off"), DownForward("Down is next"), UpForward("Up is next") }

/**
 * The few choices there are, in one small file in the tool's own storage. It's written whole and then swapped in, so
 * a kill mid-write loses nothing.
 */
class Settings(private val file: File) {
    data class Values(
        val translation: String = "engbsb",
        val font: ReadingFont = ReadingFont.Light,
        // A dp on the Light Phone is a little larger than on the Kompakt, so 18 here reads as 20 did there.
        val textSize: Int = 18,
        val spacing: Spacing = Spacing.Normal,
        val theme: Theme = Theme.Dark,
        val pageKeys: PageKeys = PageKeys.Off,
        /** Where reading left off: the chapter and the first verse on the screen. */
        val book: String = "JHN",
        val chapter: Int = 1,
        val verse: Int = 1,
        val audioSpeed: Float = 1f,
        /** Jesus' words in bold, the black-and-white answer to red letters. */
        val jesusBold: Boolean = true,
        /** Today's verse as last read ("date/translation/ref" and its words), so Home has it the moment it opens. */
        val verseKey: String = "",
        val verseText: String = "",
        /**
         * The owner's own free codes for the ESV (Crossway) and API.Bible, if they added those. Never leave the phone but
         * to them, and are kept sealed in the file ([Sealed]): here they are as typed.
         */
        val esvCode: String = "",
        val apiCode: String = "",
    )

    /** The codes as last sealed, so saving a change to anything else doesn't seal them again. */
    private val sealedAs = HashMap<String, String>()

    val values = MutableStateFlow(read())

    init {
        // Codes saved plain by an earlier version are sealed now, once the sealed copy is known to read back the same.
        val p = Properties()
        runCatching { file.inputStream().use(p::load) }
        if (listOf("esvCode", "apiCode").any { Sealed.migrate(p.getProperty(it)) != null }) save(values.value)
    }

    private inline fun <reified E : Enum<E>> Properties.enumOf(key: String, default: E): E =
        runCatching { enumValueOf<E>(getProperty(key)!!) }.getOrDefault(default)

    private fun read(): Values {
        val p = Properties()
        runCatching { file.inputStream().use(p::load) }
        val d = Values()
        return Values(
            translation = p.getProperty("translation") ?: d.translation,
            font = p.enumOf("font", d.font),
            textSize = p.getProperty("textSize")?.toIntOrNull()?.takeIf { it in SIZES } ?: d.textSize,
            spacing = p.enumOf("spacing", d.spacing),
            theme = p.enumOf("theme", d.theme),
            pageKeys = p.enumOf("pageKeys", d.pageKeys),
            book = p.getProperty("book")?.takeIf { Canon.book(it) != null } ?: d.book,
            chapter = p.getProperty("chapter")?.toIntOrNull()?.coerceAtLeast(1) ?: d.chapter,
            verse = p.getProperty("verse")?.toIntOrNull()?.coerceAtLeast(1) ?: d.verse,
            audioSpeed = p.getProperty("audioSpeed")?.toFloatOrNull()?.takeIf { it in SPEEDS } ?: d.audioSpeed,
            jesusBold = p.getProperty("jesusBold")?.toBooleanStrictOrNull() ?: d.jesusBold,
            verseKey = p.getProperty("verseKey") ?: "",
            verseText = p.getProperty("verseText") ?: "",
            esvCode = Sealed.open(p.getProperty("esvCode")),
            apiCode = Sealed.open(p.getProperty("apiCode")),
        )
    }

    @Synchronized
    fun update(change: (Values) -> Values) {
        val v = change(values.value)
        if (v == values.value) return
        values.value = v
        save(v)
    }

    /** [plain] as it's written to the file: sealed, the same sealed form as last time while it hasn't changed. */
    private fun sealed(plain: String): String = if (plain.isEmpty()) "" else sealedAs.getOrPut(plain) { Sealed.seal(plain) }

    @Synchronized
    private fun save(v: Values) {
        val p = Properties()
        p.setProperty("translation", v.translation)
        p.setProperty("font", v.font.name)
        p.setProperty("textSize", v.textSize.toString())
        p.setProperty("spacing", v.spacing.name)
        p.setProperty("theme", v.theme.name)
        p.setProperty("pageKeys", v.pageKeys.name)
        p.setProperty("book", v.book)
        p.setProperty("chapter", v.chapter.toString())
        p.setProperty("verse", v.verse.toString())
        p.setProperty("audioSpeed", v.audioSpeed.toString())
        p.setProperty("jesusBold", v.jesusBold.toString())
        p.setProperty("verseKey", v.verseKey)
        p.setProperty("verseText", v.verseText)
        p.setProperty("esvCode", sealed(v.esvCode))
        p.setProperty("apiCode", sealed(v.apiCode))
        // A full phone mustn't crash the tool: the values stay in memory and the next change tries again.
        runCatching {
            val part = File(file.path + ".part")
            part.outputStream().use { p.store(it, null) }
            if (!part.renameTo(file)) part.delete()
        }
    }

    companion object {
        val SIZES = listOf(16, 18, 20, 22, 24, 27, 30, 34)
        val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    }
}
