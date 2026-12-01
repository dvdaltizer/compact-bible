package com.slowpixels.compactbible.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

enum class Kind { Highlight, Bookmark, Note }

/**
 * Something kept from the Bible: a highlight, a bookmark or a note, on one or more verses of a chapter. [quote] keeps
 * the words as they were read (in [translation]), so lists show them without opening the book.
 */
@Serializable
data class Saved(
    val id: Long,
    val kind: Kind,
    val book: String,
    val chapter: Int,
    val verses: List<Int>,
    val quote: String = "",
    val translation: String = "",
    val note: String = "",
    val time: Long = System.currentTimeMillis(),
) {
    fun label(name: String = Canon.name(book)) = referenceLabel(name, chapter, verses)
}

/** Highlights, bookmarks and notes, kept only on the phone (files/saved.json). */
class SavedStore(dir: File) {
    private val file = File(dir, "saved.json")
    private val json = Json { ignoreUnknownKeys = true }
    val all = MutableStateFlow(load())

    private fun load(): List<Saved> = runCatching { json.decodeFromString<List<Saved>>(file.readText()) }.getOrDefault(emptyList())

    private fun save(list: List<Saved>) {
        all.value = list
        val tmp = File(file.path + ".tmp")
        // A full phone mustn't crash the app: the list stays here, the old file stays whole, and the next change tries again.
        runCatching {
            tmp.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Saved.serializer()), list))
            tmp.renameTo(file)
        }.onFailure { tmp.delete() }
    }

    fun of(kind: Kind) = all.value.filter { it.kind == kind }.sortedByDescending { it.time }

    /** The chapter's verses with each kind, for drawing it. */
    fun marks(book: String, chapter: Int): Map<Kind, Set<Int>> =
        all.value.filter { it.book == book && it.chapter == chapter }.groupBy { it.kind }.mapValues { (_, l) -> l.flatMap { it.verses }.toSet() }

    fun notesIn(book: String, chapter: Int) = all.value.filter { it.kind == Kind.Note && it.book == book && it.chapter == chapter }

    @Synchronized
    fun add(kind: Kind, book: String, chapter: Int, verses: List<Int>, quote: String, translation: String, note: String = ""): Saved {
        // The time is the id, made one more than the newest when two come in the same millisecond, so ids never repeat.
        val now = System.currentTimeMillis()
        val id = maxOf(now, (all.value.maxOfOrNull { it.id } ?: 0L) + 1)
        val s = Saved(id, kind, book, chapter, verses.sorted(), quote, translation, note, time = now)
        save(all.value + s)
        return s
    }

    @Synchronized
    fun update(s: Saved) = save(all.value.map { if (it.id == s.id) s else it })

    @Synchronized
    fun delete(id: Long) = save(all.value.filterNot { it.id == id })

    /** Puts back something just removed, as it was. */
    @Synchronized
    fun restore(items: List<Saved>) = save(all.value + items.filter { s -> all.value.none { it.id == s.id } })

    /** Removes every [kind] in the chapter that touches [verses], whole, and returns them for Undo. */
    @Synchronized
    fun removeTouching(kind: Kind, book: String, chapter: Int, verses: Collection<Int>): List<Saved> {
        val gone = all.value.filter { it.kind == kind && it.book == book && it.chapter == chapter && it.verses.any { v -> v in verses } }
        save(all.value - gone.toSet())
        return gone
    }

    /** Takes [verses] out of every [kind] in the chapter, dropping any left empty. */
    @Synchronized
    fun clear(kind: Kind, book: String, chapter: Int, verses: Collection<Int>) {
        save(all.value.mapNotNull { s ->
            if (s.kind != kind || s.book != book || s.chapter != chapter) s
            else (s.verses - verses.toSet()).takeIf { it.isNotEmpty() }?.let { s.copy(verses = it) }
        })
    }
}
