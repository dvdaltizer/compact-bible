package com.slowpixels.compactbible

import com.slowpixels.compactbible.data.Bible
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.Topics
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search by topic, on the real assets/topics.txt (OpenBible.info's topical Bible, scripts/topics.py). */
class TopicsTest {
    private val topics by lazy { Topics.parse(File("src/main/assets/topics.txt").readText()) }

    private fun find(q: String) = Topics.find(topics, q)

    @Test
    fun theFileIsWholeAndPointsOnlyAtRealPlaces() {
        assertTrue("topics: ${topics.size}", topics.size > 5000)
        for (t in topics) for (p in t.passages) {
            val book = Canon.book(p.ref.book)
            assertNotNull("${t.name}: ${p.ref.book}", book)
            assertTrue("${t.name}: ${p.ref}", p.ref.chapter in 1..book!!.chapters && p.ref.verse >= 1 && p.ref.end >= p.ref.verse)
        }
    }

    @Test
    fun formsOfAWordAreHeardAsOne() {
        for (group in listOf(
            listOf("worry", "worried", "worries", "worrying"),
            listOf("anxiety", "anxious"),
            listOf("depressed", "depression"),
            listOf("lonely", "loneliness"),
            listOf("forgive", "forgiveness", "forgiving"),
            listOf("fear", "fears", "fearful"),
            listOf("peace", "peaceful"),
        )) assertEquals(group.toString(), 1, group.map { Topics.stem(it) }.distinct().size)
        assertEquals("bless", Topics.stem("bless"))
    }

    @Test
    fun aQuestionFindsItsTopic() {
        val found = find("verses about depression")
        assertNotNull(found)
        assertTrue(found!!.topics.toString(), "depression" in found.topics)
        assertTrue(found.passages.take(3).toString(), Ref("PSA", 34, 17, 18) in found.passages.take(3))

        val anxious = find("I'm feeling anxious")!!
        assertTrue(anxious.topics.toString(), anxious.topics.any { "anxious" in it })
        assertTrue(anxious.passages.toString(), anxious.passages.any { it.book == "PHP" && it.chapter == 4 && it.verse == 6 })

        // Two topics asked together: the topic that has both.
        assertEquals(listOf("anxiety and depression"), find("bible verses on depression and anxiety")!!.topics)
        // Or each of them.
        val two = find("fear and grief")!!.topics
        assertTrue(two.toString(), "fear" in two && "grief" in two)
    }

    @Test
    fun wordsThatAreNotATopicAreLeftToTheWordSearch() {
        assertNull(find("\"the lord is my shepherd\""))
        assertTrue(find("jesus wept")?.topics?.contains("jesus") != true)
        assertNull(find("verses about"))
    }

    @Test
    fun aQuestionsFramingIsLeftOutOfTheWordSearch() {
        assertEquals("worry", Topics.wordsToFind("verses about worry"))
        assertEquals("the way", Topics.wordsToFind("the way"))
        assertEquals("verses about", Topics.wordsToFind("verses about"))
        assertTrue(Bible.forms("worry").containsAll(listOf("worry", "worri")))
        assertEquals(listOf("sad"), Bible.forms("sad"))
    }

    @Test
    fun everyTopicOfferedIsOneThatFindsPassages() {
        for (t in com.slowpixels.compactbible.ui.COMMON_TOPICS) {
            assertTrue(t, topics.any { it.name == t.lowercase() })
            assertTrue(t, (find(t.lowercase())?.passages?.size ?: 0) >= 5)
        }
    }

    @Test
    fun aPassageIsNotShownTwice() {
        for (q in listOf("depression", "anxiety", "worry", "grief", "loneliness", "love", "forgiveness", "hope", "anger", "fear")) {
            val p = find(q)!!.passages
            assertEquals(q, p.size, p.distinct().size)
            for (r in p) assertTrue("$q: $r inside another", p.none { o -> o != r && o.book == r.book && o.chapter == r.chapter && r.verse >= o.verse && r.end <= o.end })
        }
    }
}
