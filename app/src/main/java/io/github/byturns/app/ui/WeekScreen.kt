package io.github.byturns.app.ui

import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.TimeZone
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import java.time.LocalDate
import java.util.Locale

/** What is left of this week: any day, then each day with something due. Past days show only what can still be done. */
@Composable
fun WeekScreen(model: AppViewModel, nav: Navigator, modifier: Modifier) {
    val state = model.week.collectAsStateWithLifecycle().value ?: return
    val collapsed = model.collapsedWeek.collectAsStateWithLifecycle().value ?: return
    val hideFinished = model.hideFinished.collectAsStateWithLifecycle().value ?: return
    fun isCollapsed(day: LocalDate?) = { id: String -> weekKey(day, id) in collapsed }
    fun onCollapse(day: LocalDate?) = { id: String -> model.toggleCollapsed(AppViewModel.COLLAPSED_WEEK, setOf(weekKey(day, id))) }
    if (!state.hasLists) return EmptyScreen(R.string.lists_empty, R.string.new_checklist, modifier) { nav.open("editList") }
    if (state.isEmpty) return EmptyScreen(R.string.week_empty, R.string.see_lists, modifier) { nav.tab(Navigator.LISTS) }

    val all = state.stillOpen + state.days.flatMap { it.groups }
    val folding = rememberFolding(all, hideFinished, nav.current == Navigator.WEEK)
    val (hiddenOpen, stillOpen) = state.stillOpen.partition(folding::hides)
    fun daysWith(hidden: Boolean) = state.days.map { day -> day.copy(groups = day.groups.filter { folding.hides(it) == hidden }) }.filter { it.groups.isNotEmpty() }
    val hiddenDays = daysWith(true)
    LazyColumn(modifier.fillMaxSize(), contentPadding = listPadding) {
        item("dates", "dates") {
            Text(dates(state.start, state.end), Modifier.padding(horizontal = sideMargin + 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        overdueRows(state.overdue, state.lists, state.today, model, nav)
        if (stillOpen.isNotEmpty()) sectionHeading("any", R.string.any_day)
        dueRows("any", stillOpen, state.today, folding, isCollapsed(null), onCollapse(null), model, nav)
        for ((day, groups) in daysWith(false)) {
            item("day/$day", "section") { SectionHeading(if (day == state.today) stringResource(R.string.date_today, shortDate(day)) else shortDate(day)) }
            dueRows("day/$day", groups, day, folding, isCollapsed(day), onCollapse(day), model, nav)
        }
        if (state.everyDay.isNotEmpty()) sectionHeading("every", R.string.repeat_daily)
        items(state.everyDay, { "every/${it.first.id}" }, { "header" }) { (list, count) ->
            GroupHeader(list.name, pluralStringResource(R.plurals.item_count, count, count), Modifier.clickable { nav.open("list/${list.id}") }, ListColour.of(list.colour).color)
        }
        hiddenRow(hiddenOpen.size + hiddenDays.sumOf { it.groups.size }, folding)
        if (folding.showsHidden) {
            if (hiddenOpen.isNotEmpty()) sectionHeading("hidden/any", R.string.any_day)
            dueRows("hidden/any", hiddenOpen, state.today, unfolded, isCollapsed(null), onCollapse(null), model, nav)
            for ((day, groups) in hiddenDays) {
                item("hidden/day/$day", "section") { SectionHeading(if (day == state.today) stringResource(R.string.date_today, shortDate(day)) else shortDate(day)) }
                dueRows("hidden/day/$day", groups, day, unfolded, isCollapsed(day), onCollapse(day), model, nav)
            }
        }
        pausedRows(state.paused, state.today, nav)
    }
}

/** "21–27 Dec", in the way the phone's language writes it. */
private fun dates(from: LocalDate, to: LocalDate): String {
    val format = DateIntervalFormat.getInstance("dMMM", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return format.format(DateInterval(from.toEpochDay() * DAY_MILLIS, to.toEpochDay() * DAY_MILLIS))
}
