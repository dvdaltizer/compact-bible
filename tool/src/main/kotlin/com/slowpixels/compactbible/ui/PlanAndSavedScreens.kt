package com.slowpixels.compactbible.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.slowpixels.compactbible.Hub
import com.slowpixels.compactbible.data.Canon
import com.slowpixels.compactbible.data.Kind
import com.slowpixels.compactbible.data.Plan
import com.slowpixels.compactbible.data.Ref
import com.slowpixels.compactbible.data.Saved
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberKeyboardOptions
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightLazyScrollView
import com.thelightphone.sdk.ui.LightProgressBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextInputEditor
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun bookName(code: String) = Hub.bible()?.name(code) ?: Canon.name(code)

// ---- Plans -----------------------------------------------------------------------------------------------------

/** Plans under way first, each with how far it's got; then the rest. */
class PlansScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val active by Hub.plans.active.collectAsState()
        val mine = active.mapNotNull { p -> Plan.byId(p.id)?.let { p to it } }
        ListPage("Plans", back = { goBack() }) {
            for ((p, plan) in mine) Column(Modifier.fillMaxWidth().press({ open { PlanScreen(it, plan.id) } }).semantics(mergeDescendants = true) {}
                .padding(vertical = 0.6f.gridUnitsAsDp())) {
                LightText(plan.name.uppercase(), LightTextVariant.Copy)
                LightText("${p.done.size} of ${plan.days} days read", LightTextVariant.Fine, Modifier.padding(bottom = 0.4f.gridUnitsAsDp()), lighten = true)
                LightProgressBar(LightThemeTokens.colors, p.done.size.toFloat() / plan.days)
            }
            val rest = Plan.list.filter { pl -> mine.none { it.second.id == pl.id } }
            if (mine.isNotEmpty() && rest.isNotEmpty()) Heading("More plans")
            for (plan in rest) Item(plan.name, detail = "${plan.days} days · ${plan.about}") { open { PlanScreen(it, plan.id) } }
        }
    }
}

/** A plan: what it is and Start, or its days, the next one first in line. */
class PlanScreen(sealed: SealedLightActivity, private val id: String) : Page(sealed) {
    private val list = LazyListState()

    @Composable
    override fun ColumnScope.Body() {
        val plan = Plan.byId(id) ?: return ListPage("Plan", back = { goBack() }) {}
        val active by Hub.plans.active.collectAsState()
        val p = active.firstOrNull { it.id == id }
        if (p == null) {
            ListPage(plan.name, back = { goBack() }, bottom = listOf(LightBarButton.Text("START", onClick = {
                Hub.plans.start(id); open { PlanDayScreen(it, id, 1) }
            }))) {
                Fact("${plan.days} days", plan.about)
                Note("Go at your own pace. The next day is always the first one not yet read, so there's never any catching up to do.")
            }
            return
        }
        val next = p.next(plan)
        LaunchedEffect(Unit) { list.scrollToItem(maxOf(0, (next ?: 1) - 2)) }
        BackBar(plan.name, back = { goBack() })
        if (next == null) LightText("Plan finished: all ${plan.days} days read.", LightTextVariant.Paragraph, Modifier.padding(horizontal = 1f.gridUnitsAsDp()))
        val row = 4f
        LightLazyScrollView(Modifier.fillMaxWidth().weight(1f).padding(start = 1f.gridUnitsAsDp(), end = 0.5f.gridUnitsAsDp()),
            listState = list, uniformItemHeightGridUnits = row) {
            items((1..plan.days).toList(), key = { it }) { d ->
                val read = d in p.done
                Column(Modifier.fillMaxWidth().height(row.gridUnitsAsDp()).press({ open { PlanDayScreen(it, id, d) } }).semantics(mergeDescendants = true) {},
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                    LightText(if (read) "DAY $d · READ" else "DAY $d", LightTextVariant.Copy, lighten = read, underline = d == next)
                    LightText(plan.day(d).joinToString(", ") { it.label(bookName(it.book)) }, LightTextVariant.Fine, lighten = true, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Stopping forgets what was read in it: Light's trash can, and a question first (Joe's way to take something away).
        LightBottomBar(trashBar("Stop ${plan.name}") {
            open { AskScreen(it, "Stop ${plan.name}?", "What you've read in it is forgotten.", "Stop") { Hub.plans.stop(id); goBack() } }
        })
    }
}

/** One day of a plan: its chapters to open, and Mark as read, which goes on to the next day. */
class PlanDayScreen(sealed: SealedLightActivity, private val id: String, private val day: Int) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val plan = Plan.byId(id) ?: return ListPage("Plan", back = { goBack() }) {}
        val active by Hub.plans.active.collectAsState()
        val done = active.firstOrNull { it.id == id }?.done?.contains(day) == true
        ListPage("Day $day", back = { goBack() }, bottom = listOf(LightBarButton.Text(if (done) "UNDO" else "DONE",
            contentDescription = if (done) "Mark as not read" else "Mark as read", onClick = {
            Hub.plans.start(id)
            Hub.plans.mark(id, day, !done)
            if (!done) {
                // On to the next day's page, so the plan reads straight through.
                val next = Hub.plans.progress(id)?.next(plan)
                goBack()
                if (next != null) open { PlanDayScreen(it, id, next) }
            }
        }))) {
            LightText(plan.name.uppercase(), LightTextVariant.Detail, Modifier.padding(bottom = 0.5f.gridUnitsAsDp()), lighten = true)
            for (r in plan.day(day)) Item(r.label(bookName(r.book))) { read(Ref(r.book, r.from, 1), plan = Hub.PlanVisit(id, day)) }
            if (done) LightText("Read.", LightTextVariant.Fine, Modifier.padding(top = 1f.gridUnitsAsDp()), lighten = true)
        }
    }
}

// ---- Highlights, bookmarks, notes ------------------------------------------------------------------------------

/** What's been kept, by kind, then the newest few under their days. */
class SavedScreen(sealed: SealedLightActivity) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val all by Hub.saved.all.collectAsState()
        val recent = remember(all) { all.sortedByDescending { it.time }.take(6) }
        ListPage("Saved", back = { goBack() }) {
            Item("Highlights", all.count { it.kind == Kind.Highlight }.toString()) { open { SavedListScreen(it, Kind.Highlight) } }
            Item("Bookmarks", all.count { it.kind == Kind.Bookmark }.toString()) { open { SavedListScreen(it, Kind.Bookmark) } }
            Item("Notes", all.count { it.kind == Kind.Note }.toString()) { open { SavedListScreen(it, Kind.Note) } }
            var day = ""
            for (s in recent) {
                val label = dayLabel(s.time)
                if (label != day) { day = label; Heading(label) }
                SavedRow(s) { openSaved(s) }
            }
        }
    }
}

private fun Page.openSaved(s: Saved) {
    if (s.kind == Kind.Note) open { NoteScreen(it, s.id) }
    else read(Ref(s.book, s.chapter, s.verses.first(), s.verses.last()), choose = true)
}

@Composable
private fun SavedRow(s: Saved, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val abbr = Hub.bibles.translation(s.translation)?.abbr
    Item(s.label(bookName(s.book)) + if (abbr != null) " · $abbr" else "", detail = if (s.kind == Kind.Note && s.note.isNotBlank()) s.note else s.quote,
        detailLines = 2, onLongClick = onLongClick, onClick = onClick)
}

private fun dayLabel(time: Long): String {
    val d = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(DateTimeFormatter.ofPattern("d MMMM"))
    }
}

/** One kind, newest first. Tap to go there; hold to delete. */
class SavedListScreen(sealed: SealedLightActivity, private val kind: Kind) : Page(sealed) {
    @Composable
    override fun ColumnScope.Body() {
        val all by Hub.saved.all.collectAsState()
        val list = remember(all, kind) { all.filter { it.kind == kind }.sortedByDescending { it.time } }
        val title = when (kind) { Kind.Highlight -> "Highlights"; Kind.Bookmark -> "Bookmarks"; Kind.Note -> "Notes" }
        ListPage(title, back = { goBack() }) {
            if (list.isEmpty()) Note("None yet. Hold a verse while reading, then ${when (kind) {
                Kind.Highlight -> "Highlight"; Kind.Bookmark -> "the star"; Kind.Note -> "the pencil" }}.")
            for (s in list) SavedRow(s, onLongClick = {
                open { AskScreen(it, "Delete ${s.label(bookName(s.book))}?", null, "Delete") { Hub.saved.delete(s.id) } }
            }) { openSaved(s) }
            if (list.isNotEmpty()) LightText("Hold one to delete it.", LightTextVariant.Fine, Modifier.padding(vertical = 1f.gridUnitsAsDp()), lighten = true)
        }
    }
}

/**
 * A note on some verses, written on LightOS's own keyboard. Leaving keeps it, however it's left (the back swipe
 * included), and an empty note is dropped. The bin deletes it.
 */
class NoteScreen(sealed: SealedLightActivity, private val id: Long) : Page(sealed) {
    private val saved: Saved? = Hub.saved.all.value.firstOrNull { it.id == id }
    /** Kept on the screen, so what's written outlives the keyboard's page. */
    private val text = TextFieldState(saved?.note ?: "")
    private var deleted = false

    private fun save() {
        val s = Hub.saved.all.value.firstOrNull { it.id == id } ?: return
        val t = text.text.toString().trim()
        if (t.isNotEmpty() && t != s.note) Hub.saved.update(s.copy(note = t, time = System.currentTimeMillis()))
    }

    override fun willHide() {
        if (deleted) return
        if (text.text.isBlank()) Hub.saved.delete(id) else save()
    }

    override fun onAppPause() { super.onAppPause(); if (!deleted) save() }

    @Composable
    override fun ColumnScope.Body() {
        if (saved == null) { ListPage("Note", back = { goBack() }) { Note("This note was deleted.") }; return }
        val options = rememberKeyboardOptions()
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopStart) {
            LightTextInputEditor(
                title = saved.label(bookName(saved.book)), state = text, keyboardOptionsFlow = options, submitLabel = "DONE",
                onSubmit = { goBack() },
                onBack = { goBack() },
                leftBottomBarItem = LightBarButton.LightIcon(LightIcons.TRASH, contentDescription = "Delete note", onClick = {
                    deleted = true; Hub.saved.delete(id); goBack()
                }),
                modifier = Modifier.background(LightThemeTokens.colors.background),
            )
        }
    }
}
