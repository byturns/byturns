package io.github.byturns.app.ui

import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R

/** Room for the last row to scroll clear of the + button. */
val listPadding = PaddingValues(bottom = 96.dp)

@Composable
fun TodayScreen(model: AppViewModel, nav: Navigator, modifier: Modifier) {
    val loaded = model.today.collectAsStateWithLifecycle().value
    // Lets the opening time be measured up to the list itself, not the empty screen before it.
    val collapsed = model.collapsedToday.collectAsStateWithLifecycle().value
    ReportDrawnWhen { loaded != null && collapsed != null }
    val state = loaded ?: return
    if (collapsed == null) return
    val onCollapse = { id: String -> model.toggleCollapsed(AppViewModel.COLLAPSED_TODAY, setOf(id)) }
    if (!state.hasLists) return EmptyScreen(R.string.lists_empty, R.string.new_checklist, modifier) { nav.open("editList") }
    if (state.isEmpty) return EmptyScreen(R.string.today_empty, R.string.see_lists, modifier) { nav.tab(Navigator.LISTS) }

    val folding = rememberFolding(state.due + state.stillOpen)
    LazyColumn(modifier.fillMaxSize(), contentPadding = listPadding) {
        overdueRows(state.overdue, state.lists, state.today, model, nav)
        dueRows("today", state.due, state.today, folding, collapsed::contains, onCollapse, model, nav)
        if (state.stillOpen.isNotEmpty()) sectionHeading("open", R.string.still_open)
        dueRows("open", state.stillOpen, state.today, folding, collapsed::contains, onCollapse, model, nav)
    }
}
