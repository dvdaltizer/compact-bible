package com.slowpixels.compactbible.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime

/**
 * What Today shows: a verse for the day (from the list below, shown in the translation being read) and C. H.
 * Spurgeon's Morning and Evening for the date (1865, public domain; assets/morning_evening.json).
 */
class Daily(private val assets: Assets) {
    @Serializable
    data class Reading(val key: String, val ref: String, val text: List<String>)

    private val readings: Map<String, Map<String, Reading>> by lazy {
        runCatching {
            Json.decodeFromString<Map<String, Map<String, Reading>>>(assets("morning_evening.json").toString(Charsets.UTF_8))
        }.getOrDefault(emptyMap())
    }

    /** Morning until 4 in the afternoon, then evening. */
    fun isEvening(now: LocalTime = LocalTime.now()) = now.hour >= 16

    fun devotional(date: LocalDate = LocalDate.now(), evening: Boolean = isEvening()): Reading? {
        val key = "%02d-%02d".format(java.util.Locale.ROOT, date.monthValue, date.dayOfMonth)
        return readings[key]?.get(if (evening) "pm" else "am")
    }

    companion object {
        /**
         * The day's verse set to stand on its own. A verse taken from the middle of someone's words can close a
         * quotation it never opened, or open one it doesn't close: the missing mark goes back at the start or the end.
         * A second opening mark while one is open begins a new paragraph of the same speech, not a quote within it
         * (those take single marks, which are left alone, as one may be an apostrophe). A line of poetry ending in a
         * dash runs straight on: "forever—do", not "forever— do".
         */
        fun tidy(text: String): String {
            var open = false
            var opened = false
            var unopened = false
            for (ch in text) when (ch) {
                '“' -> { open = true; opened = true }
                '”' -> if (open) open = false else if (!opened) unopened = true
            }
            return buildString(text.length + 2) {
                if (unopened) append('“')
                for (i in text.indices) {
                    // The space a poetry line's end left after a dash, unless the dash is spaced on both sides.
                    if (text[i] == ' ' && i >= 2 && text[i - 1] == '—' && text[i - 2] != ' ') continue
                    append(text[i])
                }
                if (open) append('”')
            }
        }

        /** The verse for [date]: a different one each day of the year. */
        fun verseOfDay(date: LocalDate = LocalDate.now()): Ref {
            val list = VERSES
            val s = list[(date.dayOfYear - 1) % list.size]
            return Canon.parse(s)!!
        }

        /** Well-loved verses, one for each day of the year. */
        val VERSES = listOf(
            "Lam 3:22-23", "Jer 29:11", "Phil 4:6-7", "Prov 3:5-6", "Isa 41:10", "Rom 8:28", "Matt 11:28-30", "Ps 23:1-3",
            "John 3:16", "Josh 1:9", "2 Cor 5:17", "Rom 12:2", "Phil 4:13", "Ps 46:1", "Isa 40:31", "Heb 11:1", "Gal 5:22-23",
            "Eph 2:8-9", "1 Pet 5:7", "Ps 119:105", "Matt 6:33", "Rom 15:13", "John 14:27", "Ps 27:1", "Mic 6:8", "Col 3:23",
            "Heb 12:1-2", "Rom 5:8", "1 John 4:19", "Ps 37:4", "Prov 16:3", "Isa 26:3", "John 16:33", "Deut 31:6", "Ps 34:18",
            "2 Tim 1:7", "Jas 1:5", "Matt 5:14-16", "Ps 139:13-14", "Zeph 3:17", "1 Cor 13:4-7", "Rom 8:38-39", "Ps 16:11",
            "John 15:5", "Gal 2:20", "Heb 13:5", "Isa 43:2", "Ps 91:1-2", "Matt 6:34", "1 Thess 5:16-18", "2 Cor 12:9",
            "Ps 121:1-2", "John 10:10", "Rom 10:9", "Eph 3:20-21", "Ps 51:10", "Isa 53:5", "John 11:25-26", "Rom 6:23",
            "1 John 1:9", "Ps 103:2-4", "Matt 22:37-39", "Prov 18:10", "Ps 118:24", "Num 6:24-26", "Isa 9:6", "Luke 1:37",
            "John 1:1", "John 1:14", "Col 3:12-14", "Phil 1:6", "Ps 62:1-2", "Isa 55:8-9", "Rom 12:12", "1 Cor 10:13",
            "Heb 4:16", "Jas 1:2-4", "Ps 145:18", "Matt 7:7-8", "Luke 11:9", "John 8:12", "John 13:34-35", "Rom 3:23-24",
            "2 Cor 4:16-18", "Eph 4:32", "Phil 2:3-4", "Col 3:2", "1 Thess 5:11", "2 Tim 3:16-17", "Heb 10:23", "1 Pet 2:9",
            "1 John 3:1", "Rev 21:4", "Ps 19:14", "Ps 42:11", "Ps 56:3", "Ps 73:26", "Ps 84:11", "Ps 90:12", "Ps 100:4-5",
            "Ps 107:1", "Ps 130:5", "Ps 143:8", "Ps 147:3", "Prov 4:23", "Prov 15:1", "Prov 17:17", "Prov 27:17", "Eccl 3:1",
            "Isa 30:15", "Isa 40:8", "Isa 43:18-19", "Isa 54:10", "Isa 58:11", "Isa 61:1", "Jer 17:7-8", "Jer 31:3", "Jer 33:3",
            "Ezek 36:26", "Dan 2:20-22", "Hos 6:3", "Joel 2:13", "Hab 3:17-18", "Zech 4:6", "Mal 3:10", "Matt 5:3-6",
            "Matt 5:7-10", "Matt 5:44", "Matt 6:9-13", "Matt 9:37-38", "Matt 16:24", "Matt 18:20", "Matt 19:26", "Matt 28:19-20",
            "Mark 9:23", "Mark 10:45", "Mark 11:24", "Mark 12:30-31", "Luke 6:31", "Luke 6:38", "Luke 9:23", "Luke 12:32",
            "Luke 15:7", "Luke 19:10", "John 1:5", "John 1:12", "John 3:30", "John 4:14", "John 6:35", "John 8:31-32",
            "John 8:36", "John 10:11", "John 10:27-28", "John 11:35", "John 12:46", "John 14:1-3", "John 14:6", "John 14:15",
            "John 14:26", "John 15:12-13", "John 17:3", "John 20:29", "Acts 1:8", "Acts 2:38", "Acts 4:12", "Acts 16:31",
            "Acts 20:35", "Rom 1:16", "Rom 5:1", "Rom 5:3-5", "Rom 8:1", "Rom 8:18", "Rom 8:26", "Rom 8:31", "Rom 10:17",
            "Rom 12:1", "Rom 12:9-10", "Rom 12:18", "Rom 13:8", "Rom 14:8", "Rom 15:4", "1 Cor 2:9", "1 Cor 6:19-20",
            "1 Cor 13:13", "1 Cor 15:57-58", "1 Cor 16:13-14", "2 Cor 1:3-4", "2 Cor 3:17", "2 Cor 5:7", "2 Cor 9:7",
            "2 Cor 10:5", "Gal 5:1", "Gal 5:13", "Gal 6:2", "Gal 6:9", "Eph 1:7", "Eph 2:10", "Eph 3:16-17", "Eph 4:2-3",
            "Eph 4:29", "Eph 5:1-2", "Eph 6:10-11", "Phil 1:21", "Phil 2:5-7", "Phil 3:13-14", "Phil 4:4-5", "Phil 4:8",
            "Phil 4:11-12", "Phil 4:19", "Col 1:16-17", "Col 2:6-7", "Col 3:15", "Col 3:16", "Col 4:6", "1 Thess 4:16-17",
            "1 Thess 5:23-24", "2 Thess 3:3", "1 Tim 4:12", "1 Tim 6:6", "1 Tim 6:12", "2 Tim 2:15", "2 Tim 4:7", "Titus 2:11-12",
            "Titus 3:5", "Heb 4:12", "Heb 6:19", "Heb 10:24-25", "Heb 11:6", "Heb 12:11", "Heb 13:8", "Heb 13:16", "Jas 1:12",
            "Jas 1:17", "Jas 1:19", "Jas 1:22", "Jas 4:7-8", "Jas 4:10", "Jas 5:16", "1 Pet 1:3", "1 Pet 3:15", "1 Pet 4:8",
            "1 Pet 4:10", "1 Pet 5:6", "1 Pet 5:10", "2 Pet 1:3", "2 Pet 3:9", "1 John 1:7", "1 John 3:18", "1 John 4:7-8",
            "1 John 4:10", "1 John 4:16", "1 John 4:18", "1 John 5:14", "Jude 1:24-25", "Rev 3:20", "Rev 22:13", "Gen 1:1",
            "Gen 1:27", "Gen 28:15", "Gen 50:20", "Exod 14:14", "Exod 15:2", "Exod 33:14", "Lev 19:18", "Num 23:19", "Deut 6:5-7",
            "Deut 7:9", "Deut 30:19", "Josh 24:15", "Ruth 1:16", "1 Sam 16:7", "2 Sam 22:31", "1 Kgs 8:61", "1 Chr 16:11",
            "1 Chr 16:34", "2 Chr 7:14", "Neh 8:10", "Esth 4:14", "Job 19:25", "Job 42:2", "Ps 1:1-2", "Ps 4:8", "Ps 5:3",
            "Ps 8:3-4", "Ps 9:9-10", "Ps 18:2", "Ps 25:4-5", "Ps 28:7", "Ps 30:5", "Ps 31:24", "Ps 32:8", "Ps 33:4", "Ps 34:8",
            "Ps 36:5", "Ps 40:1-2", "Ps 46:10", "Ps 55:22", "Ps 57:10", "Ps 63:1", "Ps 63:3", "Ps 86:5", "Ps 86:11",
            "Ps 94:19", "Ps 96:1-2", "Ps 103:11-12", "Ps 116:1-2", "Ps 119:11", "Ps 119:114", "Ps 121:7-8", "Ps 126:3",
            "Ps 127:1", "Ps 136:1", "Ps 138:8", "Ps 139:23-24", "Ps 145:8-9", "Ps 150:6", "Prov 1:7", "Prov 3:9-10",
            "Prov 3:11-12", "Prov 11:25", "Prov 12:25", "Prov 14:26", "Prov 16:9", "Prov 16:24", "Prov 19:21", "Prov 22:6",
            "Prov 31:25", "Eccl 4:9-10", "Eccl 12:13", "Song 8:7", "Isa 6:8", "Isa 12:2", "Isa 25:1", "Isa 40:28-29",
            "Isa 46:4", "Isa 49:15-16", "Isa 52:7", "Isa 60:1", "Isa 64:8", "Jer 15:16", "Jer 32:17", "Lam 3:25", "Ezek 34:16",
            "Dan 12:3", "Mic 7:18", "Nah 1:7", "Hab 2:14", "Zeph 3:20", "Hag 2:4", "Mal 4:2", "Matt 4:4", "Matt 5:16",
            "Matt 6:19-21", "Matt 10:31", "Matt 11:29", "Matt 17:20", "Matt 25:40", "Mark 1:35", "Mark 6:31", "Mark 16:15",
            "Luke 2:10-11", "Luke 10:41-42", "Luke 18:27", "Luke 23:34", "Luke 24:6", "John 6:68", "John 13:7", "John 16:22",
            "Acts 17:28", "Rom 11:36", "2 Cor 13:14", "Eph 5:15-16", "Phil 1:9-10", "Col 1:13-14", "1 Thess 3:12", "Heb 12:28",
            "Rev 1:8", "Rev 4:11",
        )
    }
}
