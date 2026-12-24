package io.github.byturns.app.ui

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import java.time.LocalDate

/** Room for the last row to scroll clear of the + button. */
val listPadding = PaddingValues(bottom = 96.dp)

@Composable
fun TodayScreen(model: AppViewModel, nav: Navigator, undo: UndoBar, modifier: Modifier) {
    val loaded = model.today.collectAsStateWithLifecycle().value
    // Lets the opening time be measured up to the list itself, not the empty screen before it.
    ReportDrawnWhen { loaded != null }
    val state = loaded ?: return
    val tick = rememberTicker(model, undo)
    if (!state.hasLists) return EmptyScreen(R.string.lists_empty, R.string.new_checklist, modifier) { nav.open("editList") }
    if (state.overdue.isEmpty() && state.groups.isEmpty()) return EmptyScreen(R.string.today_empty, R.string.see_lists, modifier) { nav.tab(Navigator.LISTS) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = listPadding) {
        items(state.overdue, { it.occurrence!!.id }, { "item" }) { row ->
            ItemLine(row, stringResource(R.string.overdue_since, shortDate(row.occurrence!!.dueDate)), { tick(row) }, { nav.open("editItem/${row.item.id}") }, Modifier.animateItem())
        }
        for (group in state.groups) {
            item(group.checklist.id, "header") {
                val progress = stringResource(R.string.progress, group.done, group.rows.size)
                val time = group.checklist.schedule.time
                GroupHeader(
                    group.checklist.name, if (time == null) progress else stringResource(R.string.time_and_progress, clock(time), progress),
                    Modifier.clickable { nav.open("list/${group.checklist.id}") }, ListColour.of(group.checklist.colour).color,
                )
            }
            items(group.rows, { it.occurrence!!.id }, { "item" }) { row ->
                ItemLine(row, todayLine(row, group, state.today), { tick(row) }, { nav.open("editItem/${row.item.id}") })
            }
        }
    }
}

@Composable
private fun todayLine(row: ItemRow, group: ListGroup, today: LocalDate): String? {
    val occurrence = row.occurrence!!
    return when {
        row.item.schedule.anyDay -> stringResource(R.string.repeat_any_day)
        occurrence.dueDate < today -> stringResource(R.string.due_since, shortDate(occurrence.dueDate))
        occurrence.dueTime != null && occurrence.dueTime != group.checklist.schedule.time -> clock(occurrence.dueTime)
        else -> null
    }
}
