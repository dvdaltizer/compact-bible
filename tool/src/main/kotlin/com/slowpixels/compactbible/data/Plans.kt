package com.slowpixels.compactbible.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Chapters [from]..[to] of one book: "Genesis 1–3". */
data class Reading(val book: String, val from: Int, val to: Int) {
    fun label(name: String = Canon.name(book)) = if (to > from) "$name $from–$to" else "${Canon.single(name, book)} $from"
}

/**
 * A reading plan: [days] days of chapters, made from the books in order so every plan is complete and even. Plans go
 * at your own pace: the next day is the first one not yet read, with no catching up to do.
 */
class Plan(val id: String, val name: String, val about: String, val days: Int, private val tracks: List<List<String>>) {
    private val schedule: List<List<Reading>> by lazy {
        val perTrack = tracks.map { books -> split(books.flatMap { code -> (1..Canon.book(code)!!.chapters).map { code to it } }, days) }
        List(days) { d -> perTrack.flatMap { it[d] } }
    }

    fun day(n: Int): List<Reading> = schedule.getOrElse(n - 1) { emptyList() }

    /** Day [n]'s chapters in the order they're read: "Genesis 1–2, Matthew 1" is Genesis 1, Genesis 2, Matthew 1. */
    fun chapters(n: Int): List<Pair<String, Int>> = day(n).flatMap { r -> (r.from..r.to).map { r.book to it } }

    companion object {
        private val all = Canon.protestant.map { it.code }
        private val ot = all.take(39)
        private val nt = all.drop(39)

        val list = listOf(
            Plan("year", "Bible in a Year", "Genesis to Revelation in order, about 3 chapters a day.", 365, listOf(all)),
            Plan("year2", "Old and New Together", "A little of each Testament every day for a year.", 365, listOf(ot, nt)),
            Plan("nt90", "New Testament in 90 Days", "Matthew to Revelation, about 3 chapters a day.", 90, listOf(nt)),
            Plan("gospels", "The Gospels in 30 Days", "Matthew, Mark, Luke and John, 3 chapters a day.", 30, listOf(listOf("MAT", "MRK", "LUK", "JHN"))),
            Plan("psalms", "Psalms in 30 Days", "All 150 Psalms, 5 a day.", 30, listOf(listOf("PSA"))),
            Plan("proverbs", "Proverbs in a Month", "One chapter of wisdom a day.", 31, listOf(listOf("PRO"))),
            Plan("paul", "Paul's Letters in 30 Days", "Romans to Philemon, about 3 chapters a day.", 30,
                listOf(listOf("ROM", "1CO", "2CO", "GAL", "EPH", "PHP", "COL", "1TH", "2TH", "1TI", "2TI", "TIT", "PHM"))),
        )

        fun byId(id: String) = list.firstOrNull { it.id == id }

        /** [items] into [days] even parts, each joined into readings by book. */
        internal fun split(items: List<Pair<String, Int>>, days: Int): List<List<Reading>> = List(days) { d ->
            val part = items.subList(d * items.size / days, (d + 1) * items.size / days)
            val out = mutableListOf<Reading>()
            for ((book, ch) in part) {
                val last = out.lastOrNull()
                if (last != null && last.book == book && last.to == ch - 1) out[out.lastIndex] = last.copy(to = ch) else out += Reading(book, ch, ch)
            }
            out
        }
    }
}

@Serializable
data class PlanProgress(val id: String, val started: Long = System.currentTimeMillis(), val done: Set<Int> = emptySet()) {
    /** The first day not yet read, or null when the plan is finished. */
    fun next(plan: Plan): Int? = (1..plan.days).firstOrNull { it !in done }
}

/** The plans being followed, kept on the phone (files/plans.json). */
class PlanStore(dir: File) {
    private val file = File(dir, "plans.json")
    private val json = Json { ignoreUnknownKeys = true }
    val active = MutableStateFlow(runCatching { json.decodeFromString<List<PlanProgress>>(file.readText()) }.getOrDefault(emptyList()))

    private fun save(list: List<PlanProgress>) {
        active.value = list
        // To one side first, as saved.json is: a crash halfway through must not lose every plan.
        val tmp = File(file.path + ".tmp")
        runCatching {
            tmp.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(PlanProgress.serializer()), list))
            tmp.renameTo(file)
        }.onFailure { tmp.delete() }
    }

    fun progress(id: String) = active.value.firstOrNull { it.id == id }
    fun start(id: String) { if (progress(id) == null) save(active.value + PlanProgress(id)) }
    fun stop(id: String) = save(active.value.filterNot { it.id == id })
    fun mark(id: String, day: Int, read: Boolean) = save(active.value.map {
        if (it.id != id) it else it.copy(done = if (read) it.done + day else it.done - day)
    })
}
