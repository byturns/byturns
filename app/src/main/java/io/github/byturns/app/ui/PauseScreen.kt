package io.github.byturns.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Pause
import java.time.LocalDate

/** One pause for one or several lists, as a holiday or an illness stops more than one. @param id the list it was opened from, or empty. */
@Composable
fun PauseScreen(id: String, model: AppViewModel, nav: Navigator) {
    val lists = (model.checklists.collectAsStateWithLifecycle().value ?: return).filter { !it.isProcedure }
    val today = (model.today.collectAsStateWithLifecycle().value ?: return).today
    val pauses = model.pauses.collectAsStateWithLifecycle().value ?: return
    val old = remember { pauses.current(id, today) }
    var chosen by rememberSaveable { mutableStateOf(listOf(id).filter { it.isNotEmpty() }) }
    var from by rememberSaveable { mutableStateOf(maxOf(old?.from ?: today, today)) }
    var last by rememberSaveable { mutableStateOf(old?.to) }
    var closed by remember { mutableStateOf(false) }
    val first = maxOf(from, today)

    Scaffold(topBar = {
        BackBar(stringResource(R.string.pause_lists), nav::back) {
            TextButton({ if (!closed) { closed = true; model.launch { model.store.pause(chosen, first, last) }; nav.back() } }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.pause)) }
        }
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 32.dp)) {
            Text(stringResource(R.string.pause_note), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DateField(R.string.first_day_off, first, today) { from = it; last = last?.let { end -> maxOf(end, it) } }
            FieldLabel(R.string.pause_until)
            RadioRow(stringResource(R.string.until_resumed), last == null) { last = null }
            RadioRow(stringResource(R.string.until_a_day), last != null) { if (last == null) last = first.plusDays(6) }
            last?.let { end ->
                DateField(R.string.last_day_off, end, first) { last = it }
                Text(stringResource(R.string.back_on, shortDate(end.plusDays(1))), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            FieldLabel(R.string.which_lists)
            if (lists.size > 1) CheckRow(stringResource(R.string.all_lists), null, chosen.size == lists.size) { on -> chosen = if (on) lists.map { it.id } else emptyList() }
            for (list in lists) CheckRow(list.name, pauses.current(list.id, today)?.inWords(today), list.id in chosen) { on -> chosen = if (on) chosen + list.id else chosen - list.id }
        }
    }
}

@Composable
private fun CheckRow(label: String, note: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(on, null, Modifier.padding(horizontal = 12.dp))
    Column {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** It names the day things come back, as "until Friday" could mean with or without the Friday. */
@Composable
fun Pause.inWords(today: LocalDate): String {
    val back = to?.let { shortDate(it.plusDays(1)) }
    return when {
        from <= today -> if (back == null) stringResource(R.string.paused_until_resumed) else stringResource(R.string.paused_back, back)
        else -> if (back == null) stringResource(R.string.pause_from, shortDate(from)) else stringResource(R.string.pause_from_back, shortDate(from), back)
    }
}

/** What a list's menus offer. A procedure has no days of its own, so there is nothing to pause. */
fun pauseChoices(list: Checklist, pause: Pause?, today: LocalDate, model: AppViewModel, nav: Navigator): List<Pair<Int, () -> Unit>> = when {
    list.isProcedure -> emptyList()
    pause == null -> listOf(R.string.pause to { nav.open("pause/${list.id}") })
    else -> listOf(pause.endLabel(today) to { model.launch { model.store.resume(listOf(list.id)) } }, R.string.change_pause to { nav.open("pause/${list.id}") })
}

@StringRes
private fun Pause.endLabel(today: LocalDate) = if (from <= today) R.string.resume else R.string.call_off_pause

/** At the top of a paused list. */
@Composable
fun PauseLine(list: Checklist, pause: Pause, today: LocalDate, model: AppViewModel) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = sideMargin + 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Text(pause.inWords(today), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    TextButton({ model.launch { model.store.resume(listOf(list.id)) } }) { Text(stringResource(pause.endLabel(today))) }
}

/** At the end of Today, Week and Month, so that a pause isn't forgotten. */
fun LazyListScope.pausedRows(paused: List<Pair<Checklist, Pause>>, today: LocalDate, nav: Navigator) {
    if (paused.isEmpty()) return
    sectionHeading("paused", R.string.paused_lists)
    items(paused, { "paused/${it.first.id}" }, { "header" }) { (list, pause) ->
        GroupHeader(list.name, pause.to?.let { stringResource(R.string.back_day, shortDate(it.plusDays(1))) }.orEmpty(), Modifier.clickable { nav.open("list/${list.id}") }, ListColour.of(list.colour).color)
    }
}
