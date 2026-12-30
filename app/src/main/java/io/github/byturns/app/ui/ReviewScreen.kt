package io.github.byturns.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Item
import kotlinx.coroutines.flow.first
import java.time.DayOfWeek
import java.time.format.TextStyle

/** How often things are done: key items, then each list. It is about the checklist, so there are no streaks and no praise. */
@Composable
fun ReviewScreen(model: AppViewModel, nav: Navigator, modifier: Modifier) {
    val state = model.review.collectAsStateWithLifecycle().value ?: return
    if (state.lists.isEmpty()) return EmptyScreen(R.string.lists_empty, R.string.new_checklist, modifier) { nav.open("editList") }
    val slips = model.needsReview.collectAsStateWithLifecycle().value.orEmpty()
    Column(modifier.fillMaxSize()) {
        SpanChoice(model)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
            if (slips.isNotEmpty()) item("needs", "note") {
                Notice(pluralStringResource(R.plurals.need_review, slips.size, slips.size), stringResource(R.string.need_review_note)) { nav.open(Navigator.NEEDS_REVIEW) }
            }
            since(state)
            if (state.key.isNotEmpty()) sectionHeading("key", R.string.key_items)
            items(state.key, { "key/${it.item.id}" }, { "rate" }) { ItemRateLine(it, withKey = false, nav) }
            sectionHeading("lists", R.string.lists)
            items(state.lists, { "list/${it.first.id}" }, { "rate" }) { (list, rate) -> RateLine(list.name, rate) { nav.open("reviewList/${list.id}") } }
        }
    }
}

/** Every item of one list. */
@Composable
fun ListReviewScreen(listId: String, model: AppViewModel, nav: Navigator) {
    val state = model.review.collectAsStateWithLifecycle().value ?: return
    val list = state.lists.find { it.first.id == listId }?.first ?: return LaunchedEffect(Unit) { nav.back() }
    Scaffold(topBar = { BackBar(list.name, nav::back) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            SpanChoice(model)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
                since(state)
                items(state.items.filter { it.list.id == listId }, { it.item.id }, { "rate" }) { ItemRateLine(it, withKey = true, nav) }
            }
        }
    }
}

@Composable
fun ItemReviewScreen(itemId: String, model: AppViewModel, nav: Navigator) {
    val items = model.items.collectAsStateWithLifecycle().value ?: return
    // Undoing can take the item away.
    if (items.none { it.id == itemId }) return LaunchedEffect(Unit) { nav.back() }
    val state = remember(itemId) { model.itemReview(itemId) }.collectAsStateWithLifecycle(null).value ?: return
    val slip = model.needsReview.collectAsStateWithLifecycle().value?.find { it.item.id == itemId }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Scaffold(topBar = { BackBar(state.item.text, nav::back) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            SpanChoice(model)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
                item("rate", "text") {
                    Column(Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 12.dp)) {
                        Text(state.rate.headline(), style = MaterialTheme.typography.displaySmall)
                        Text(state.rate.restsOn(), style = MaterialTheme.typography.bodyMedium, color = quiet)
                        Text(state.list.name + " · " + repeatOf(state.item, state.list), style = MaterialTheme.typography.bodyMedium, color = quiet)
                    }
                }
                if (slip != null) item("slip", "note") { Notice(slip.inWords(), null) { nav.open(Navigator.NEEDS_REVIEW) } }
                if (state.setTime != null && state.usual != null) {
                    sectionHeading("time", R.string.time)
                    item("usual", "text") {
                        Column(Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 8.dp)) {
                            Text(stringResource(R.string.usually_done_at, clock(state.usual)), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.set_for, clock(state.setTime)), style = MaterialTheme.typography.bodySmall, color = quiet)
                        }
                    }
                }
                if (state.weekdays.isNotEmpty()) {
                    sectionHeading("weekdays", R.string.done_by_weekday)
                    item("bars", "bars") { Weekdays(state.weekdays) }
                }
                for ((procedure, steps) in state.steps) {
                    item("steps/${procedure.id}", "section") { SectionHeading(stringResource(R.string.steps_when_done, procedure.name)) }
                    items(steps, { it.item.id }, { "rate" }) { RateLine(it.item.text, it.rate) { nav.open("history/${it.item.id}") } }
                }
                sectionHeading("more", R.string.more_about_it)
                item("history", "link") { Link(R.string.history_by_day) { nav.open("history/$itemId") } }
                item("edit", "link") { Link(R.string.edit_item) { nav.open("editItem/$itemId") } }
            }
        }
    }
}

/** What keeps slipping waits here until the user decides. Nothing pops up. */
@Composable
fun NeedsReviewScreen(model: AppViewModel, nav: Navigator, undo: UndoBar) {
    val slips = model.needsReview.collectAsStateWithLifecycle().value ?: return
    val deleted = stringResource(R.string.deleted)
    val scroll = rememberLazyListState()
    // The list keeps its place, so one that undo brings back above it would be out of sight.
    val ids = slips.map { it.item.id }
    var before by remember { mutableStateOf(ids) }
    LaunchedEffect(ids) {
        val back = ids.indexOfFirst { it !in before }
        before = ids
        if (back < 0) return@LaunchedEffect
        snapshotFlow { scroll.layoutInfo.totalItemsCount }.first { it == ids.size }
        val its = scroll.layoutInfo.visibleItemsInfo.find { it.index == back }
        if (its == null || its.offset < 0 || its.offset + its.size > scroll.layoutInfo.viewportEndOffset) scroll.animateScrollToItem(back)
    }
    Scaffold(topBar = { BackBar(stringResource(R.string.needs_review), nav::back) { UndoButtons(model) } }, snackbarHost = { SnackbarHost(undo.host) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), scroll, contentPadding = listPadding) {
            if (slips.isEmpty()) item("empty", "text") {
                Text(stringResource(R.string.needs_review_empty), Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 20.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(slips, { it.item.id }, { "slip" }) { slip ->
                SlipCard(
                    slip, onKeep = { model.launch { model.store.keep(slip.item.id) } }, onChange = { nav.open("editItem/${slip.item.id}") },
                    onRemove = { model.launch { model.store.deleteItem(slip.item.id); undo.show(deleted.format(slip.item.text), model) } }, Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun SlipCard(slip: Slip, onKeep: () -> Unit, onChange: () -> Unit, onRemove: () -> Unit, modifier: Modifier) = Column(
    modifier.fillMaxWidth().padding(horizontal = sideMargin, vertical = 5.dp).background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 6.dp, top = 12.dp),
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(slip.item.text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
        if (slip.item.isKey) KeyTag()
    }
    Text(slip.inWords(), style = MaterialTheme.typography.bodyMedium)
    Text(slip.list.name + " · " + repeatOf(slip.item, slip.list), style = MaterialTheme.typography.bodySmall, color = quiet)
    // They wrap when the phone's text is large.
    FlowRow(Modifier.fillMaxWidth(), Arrangement.End) {
        TextButton(onRemove) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
        TextButton(onChange) { Text(stringResource(R.string.change)) }
        TextButton(onKeep) { Text(stringResource(R.string.keep)) }
    }
}

/** How often it comes, also for an item that follows its routine: the figures rest on that. */
@Composable
private fun repeatOf(item: Item, list: Checklist) = if (list.isRoutine && item.schedule.rule == null) list.schedule.copy(time = null).inWords(false) else item.schedule.inWords(list.isRoutine)

@Composable
private fun Slip.inWords() = stringResource(
    when (why) {
        Slip.Why.SKIPPED -> R.string.slip_skipped
        Slip.Why.NOT_DONE -> R.string.slip_not_done
        Slip.Why.KEY_NOT_DONE -> R.string.slip_key
    },
    times,
)

@Composable
private fun SpanChoice(model: AppViewModel) {
    val span by model.span.collectAsStateWithLifecycle()
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = sideMargin + 6.dp, vertical = 4.dp)) {
        for (choice in Span.entries) SegmentedButton(choice == span, { model.span.value = choice }, SegmentedButtonDefaults.itemShape(choice.ordinal, Span.entries.size)) {
            Text(stringResource(if (choice == Span.WEEKS_4) R.string.last_4_weeks else R.string.last_12_months), maxLines = 1)
        }
    }
}

/** Early on, the figures cover less than they say. */
private fun LazyListScope.since(state: ReviewState) {
    if (state.since != null) item("since", "text") {
        Text(stringResource(R.string.counted_since, shortDate(state.since)), Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A line that stands out and leads somewhere. */
@Composable
private fun Notice(text: String, second: String?, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = sideMargin, vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
        .clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val colour = MaterialTheme.colorScheme.onSecondaryContainer
    Column(Modifier.weight(1f)) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = colour)
        if (second != null) Text(second, style = MaterialTheme.typography.bodySmall, color = colour)
    }
    Icon(painterResource(R.drawable.ic_next), null, tint = colour)
}

@Composable
private fun Link(text: Int, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = sideMargin + 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Icon(painterResource(R.drawable.ic_next), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ItemRateLine(its: ItemRate, withKey: Boolean, nav: Navigator) =
    RateLine(its.item.text, its.rate, repeatOf(its.item, its.list), withKey && its.item.isKey) { nav.open("reviewItem/${its.item.id}") }

/** A name, its rate with a bar, and what the rate rests on. With too few times for a percentage, there is no bar either. */
@Composable
private fun RateLine(name: String, rate: Rate, about: String? = null, isKey: Boolean = false, onOpen: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = sideMargin + 6.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp),
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
            if (isKey) KeyTag()
        }
        Text(rate.headline(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
    if (!rate.isFew) Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(3.dp))) {
        if (rate.done > 0) Box(Modifier.fillMaxWidth(rate.done / rate.total.toFloat()).height(6.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
    }
    Text(listOfNotNull(rate.restsOn(), about).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Rate.headline() = when {
    total == 0 -> "–"
    isFew -> stringResource(R.string.progress, done, total)
    else -> stringResource(R.string.percent, percent)
}

@Composable
private fun Rate.restsOn() = listOfNotNull(
    when {
        total == 0 -> stringResource(R.string.nothing_counted)
        isFew -> stringResource(R.string.too_few)
        else -> stringResource(R.string.progress, done, total)
    },
    if (skipped > 0) stringResource(R.string.skipped_not_counted, skipped) else null,
).joinToString(" · ")

/** The counts are written above the bars, as a weekday has few of them. */
@Composable
private fun Weekdays(days: List<Pair<DayOfWeek, Rate>>) = Row(Modifier.fillMaxWidth().padding(horizontal = sideMargin + 6.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    for ((day, rate) in days) {
        val spoken = day.label(TextStyle.FULL) + ", " + stringResource(R.string.progress, rate.done, rate.total)
        Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = spoken }, Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Text("${rate.done}/${rate.total}", style = MaterialTheme.typography.labelSmall, color = quiet, maxLines = 1)
            Box(Modifier.fillMaxWidth().height(72.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp)), Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().height((72f * rate.done / rate.total).dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
            }
            Text(day.label(TextStyle.SHORT), style = MaterialTheme.typography.labelMedium, color = quiet, maxLines = 1)
        }
    }
}
