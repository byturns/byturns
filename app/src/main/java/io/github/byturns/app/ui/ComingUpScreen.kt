package io.github.byturns.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Outcome
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ComingView(@param:StringRes val label: Int) { WEEK(R.string.week), MONTH(R.string.month), YEAR(R.string.year) }

/** The title says what the view covers, as the tab below says where the user is. */
@Composable
fun ComingView.title(): String = when (this) {
    ComingView.WEEK -> stringResource(R.string.this_week)
    ComingView.MONTH -> stringResource(R.string.this_month)
    ComingView.YEAR -> stringResource(R.string.next_12_months)
}

@Composable
fun ComingUpScreen(view: ComingView, onView: (ComingView) -> Unit, model: AppViewModel, nav: Navigator, modifier: Modifier) = Column(modifier.fillMaxSize()) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = sideMargin + 6.dp, vertical = 4.dp)) {
        for (choice in ComingView.entries) SegmentedButton(choice == view, { onView(choice) }, SegmentedButtonDefaults.itemShape(choice.ordinal, ComingView.entries.size)) {
            Text(stringResource(choice.label))
        }
    }
    when (view) {
        ComingView.WEEK -> WeekScreen(model, nav, Modifier)
        ComingView.MONTH -> MonthView(model, nav)
        ComingView.YEAR -> YearView(model, nav)
    }
}

@Composable
private fun MonthView(model: AppViewModel, nav: Navigator) {
    val state = model.month.collectAsStateWithLifecycle().value ?: return
    if (!state.hasLists) return EmptyScreen(R.string.lists_empty, R.string.new_checklist) { nav.open("editList") }
    var opened by rememberSaveable { mutableStateOf("") }
    fun toggle(key: String) { opened = opened.toggled(setOf(key)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        item("month", "dates") {
            Text(monthName(state.month, state.month), Modifier.padding(horizontal = sideMargin + 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        tickRows(state.overdue, state.today, model, nav)
        if (state.open.isNotEmpty()) sectionHeading("open", R.string.open_this_month)
        tickRows(state.open, state.today, model, nav)
        if (state.dueToday.isNotEmpty()) item("today", "section") { SectionHeading(stringResource(R.string.date_today, shortDate(state.today))) }
        tickRows(state.dueToday, state.today, model, nav)
        if (state.coming.isNotEmpty()) sectionHeading("coming", R.string.still_to_come)
        lookRows("coming", state.coming, nav) { it.whenDue() }
        if (listOf(state.overdue, state.open, state.dueToday, state.coming).all { it.isEmpty() }) nothing(R.string.month_empty)
        if (state.earlier.isNotEmpty() || state.often.isNotEmpty()) sectionHeading("rest", R.string.the_rest)
        if (state.earlier.isNotEmpty()) {
            val isOpen = "earlier" in opened.asCollapsed()
            item("earlier", "fold") { FoldLine(R.string.earlier_this_month, stringResource(R.string.progress, state.earlier.count { it.row.isDone }, state.earlier.size), isOpen) { toggle("earlier") } }
            if (isOpen) lookRows("earlier", state.earlier, nav) { it.whatBecameOfIt() }
        }
        oftenRows(state.often, "often" in opened.asCollapsed(), nav) { toggle("often") }
        pausedRows(state.paused, state.today, nav)
    }
}

@Composable
private fun YearView(model: AppViewModel, nav: Navigator) {
    val state = model.year.collectAsStateWithLifecycle().value ?: return
    if (!state.hasLists) return EmptyScreen(R.string.lists_empty, R.string.new_checklist) { nav.open("editList") }
    var opened by rememberSaveable { mutableStateOf("") }
    fun toggle(key: String) { opened = opened.toggled(setOf(key)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        for ((month, rows) in state.months) {
            item("$month", "section") { SectionHeading(monthName(month, state.now)) }
            lookRows("$month", rows, nav) { it.whenDue() }
        }
        if (state.months.isEmpty()) nothing(R.string.year_empty)
        if (state.monthly.isNotEmpty() || state.often.isNotEmpty()) sectionHeading("rest", R.string.the_rest)
        if (state.monthly.isNotEmpty()) {
            val isOpen = "monthly" in opened.asCollapsed()
            item("monthly", "fold") { FoldLine(R.string.every_month_or_so, pluralStringResource(R.plurals.item_count, state.monthly.size, state.monthly.size), isOpen) { toggle("monthly") } }
            if (isOpen) lookRows("monthly", state.monthly, nav) { it.row.item.schedule.inWords(it.list.isRoutine) }
        }
        oftenRows(state.often, "often" in opened.asCollapsed(), nav) { toggle("often") }
    }
}

/** What can be ticked now, as on Today, with its list's name as there are no list headings here. */
private fun LazyListScope.tickRows(rows: List<ComingRow>, today: LocalDate, model: AppViewModel, nav: Navigator) =
    itemsIndexed(rows, { _, it -> it.row.occurrence!!.id }, { _, _ -> "item" }) { _, it -> DueLine(it.row, it.list, today, model, nav, withList = true) }

private fun LazyListScope.lookRows(section: String, rows: List<ComingRow>, nav: Navigator, about: @Composable (ComingRow) -> String) =
    itemsIndexed(rows, { i, it -> "$section/${it.row.item.id}/${it.day}/$i" }, { _, _ -> "look" }) { _, it ->
        val text = listOfNotNull(it.list.name, about(it), it.row.procedure?.name.takeIf { _ -> it.row.item.opensRotationId != null }).joinToString(" · ")
        LookLine(AnnotatedString(it.row.item.text), AnnotatedString(text), it.list) { nav.openItem(it.row) }
    }

private fun LazyListScope.nothing(@StringRes text: Int) = item("nothing", "text") {
    Text(stringResource(text), Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 20.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What is due every day or week, as one line per list. */
private fun LazyListScope.oftenRows(often: List<Pair<Checklist, Int>>, isOpen: Boolean, nav: Navigator, onToggle: () -> Unit) {
    if (often.isEmpty()) return
    val count = often.sumOf { it.second }
    item("often", "fold") { FoldLine(R.string.every_day_or_week, pluralStringResource(R.plurals.item_count, count, count), isOpen, onToggle) }
    if (isOpen) itemsIndexed(often, { _, it -> "often/${it.first.id}" }, { _, _ -> "header" }) { _, (list, number) ->
        GroupHeader(list.name, pluralStringResource(R.plurals.item_count, number, number), Modifier.clickable { nav.open("list/${list.id}") }, ListColour.of(list.colour).color)
    }
}

@Composable
private fun ComingRow.whenDue(): String = when {
    row.overdue -> stringResource(R.string.overdue_since, shortDate(day))
    until != null -> stringResource(R.string.any_day_until, shortDate(until))
    row.occurrence != null -> stringResource(R.string.due_since, shortDate(day))
    else -> shortDate(day)
}

@Composable
private fun ComingRow.whatBecameOfIt(): String {
    val occurrence = row.occurrence!!
    return if (occurrence.outcome == Outcome.DONE) stringResource(R.string.done_on, shortDate(occurrence.doneAt?.toLocalDate() ?: day))
    else stringResource(occurrence.outcome.label()) + if (until == null) " · " + shortDate(day) else ""
}

/** "March", or "March 2028" in another year than [now]. */
private fun monthName(month: YearMonth, now: YearMonth): String =
    month.format(DateTimeFormatter.ofPattern(if (month.year == now.year) "LLLL" else "LLLL yyyy", Locale.getDefault())).replaceFirstChar { it.titlecase(Locale.getDefault()) }

/** One line that opens what was left out, below it. */
@Composable
private fun FoldLine(@StringRes text: Int, right: String, isOpen: Boolean, onToggle: () -> Unit) {
    val state = stringResource(if (isOpen) R.string.expanded else R.string.collapsed)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle).semantics { stateDescription = state }.heightIn(min = 48.dp).padding(horizontal = sideMargin + 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(right, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Icon(painterResource(if (isOpen) R.drawable.ic_collapse else R.drawable.ic_expand), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** An item to look at and open, not to tick. */
@Composable
fun LookLine(text: AnnotatedString, about: AnnotatedString, list: Checklist, onOpen: () -> Unit) = Column(Modifier.clickable(onClick = onOpen)) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = sideMargin + 6.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        ColourDot(ListColour.of(list.colour).color)
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = sideMargin), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}
