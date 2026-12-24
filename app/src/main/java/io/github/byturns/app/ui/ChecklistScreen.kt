package io.github.byturns.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.RowState
import io.github.byturns.app.data.Section
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.time.Instant

/** A gentle hint past this many items in a section (checklist designers keep to 5 to 9). */
private const val LONG_SECTION = 9

/** The place of a new row that hasn't been saved yet: the store dates it. */
val unsaved = RowState(Instant.EPOCH)

@Composable
fun ChecklistScreen(id: String, model: AppViewModel, nav: Navigator, undo: UndoBar) {
    val state = remember(id) { model.checklist(id) }.collectAsStateWithLifecycle(null).value ?: return
    val list = state.checklist
    var reordering by rememberSaveable { mutableStateOf(false) }
    var section by remember { mutableStateOf<Section?>(null) }
    val sections = state.groups.mapNotNull { it.section }

    Scaffold(
        topBar = {
            BackBar(if (reordering) stringResource(R.string.reorder) else list.name, { if (reordering) reordering = false else nav.back() }) {
                if (!reordering) UndoButtons(model)
                if (reordering) TextButton({ reordering = false }) { Text(stringResource(R.string.done)) }
                else MoreMenu(
                    R.string.edit_checklist to { nav.open("editList/$id") },
                    R.string.add_section to { section = Section(checklistId = id, name = "", position = (sections.maxOfOrNull { it.position } ?: -1) + 1, state = unsaved) },
                    R.string.reorder to { reordering = true },
                )
            }
        },
        floatingActionButton = {
            if (!reordering) FloatingActionButton({ nav.open("newItem/$id") }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.new_item)) }
        },
        snackbarHost = { SnackbarHost(undo.host) },
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when {
            state.rows.isEmpty() && sections.isEmpty() -> EmptyScreen(R.string.checklist_empty, R.string.new_item, modifier) { nav.open("newItem/$id") }
            reordering -> Reorder(state, model, modifier)
            else -> Items(state, model, nav, modifier) { section = it }
        }
    }
    section?.let { SectionDialog(it, sections, model) { section = null } }
}

@Composable
private fun Items(state: ChecklistState, model: AppViewModel, nav: Navigator, modifier: Modifier, onSection: (Section) -> Unit) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = listPadding) {
        item("progress", "progress") { Progress(state) }
        for ((section, rows) in state.groups) {
            if (section != null) item(section.id, "header") {
                val due = rows.filter { it.occurrence != null }
                GroupHeader(section.name, stringResource(R.string.progress, due.count { it.isDone }, due.size), Modifier.clickable { onSection(section) })
            }
            if (rows.size > LONG_SECTION) item("hint" + section?.id, "hint") {
                Text(
                    stringResource(R.string.long_section, rows.size), Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(rows, { it.item.id }, { "item" }) { row ->
                ItemLine(row, checklistLine(row, state), { model.tick(row) }, { nav.open("editItem/${row.item.id}") }, showHistory = true)
            }
        }
    }
}

@Composable
private fun checklistLine(row: ItemRow, state: ChecklistState): String? {
    val schedule = row.item.schedule
    val follows = state.checklist.isRoutine && schedule.rule == null
    return when {
        row.overdue -> stringResource(R.string.overdue_since, shortDate(row.occurrence!!.dueDate))
        row.occurrence == null -> when {
            !follows && schedule.pattern(false).repeat == Repeat.ONCE -> schedule.inWords(false)
            row.nextDue == null -> stringResource(R.string.not_scheduled)
            follows -> stringResource(R.string.next_due, shortDate(row.nextDue))
            else -> stringResource(R.string.rule_and_next_due, schedule.inWords(state.checklist.isRoutine), shortDate(row.nextDue))
        }
        follows -> schedule.time?.let { clock(it) }
        else -> schedule.inWords(state.checklist.isRoutine)
    }
}

/** The bar fills, then "All done" fades in. */
@Composable
private fun Progress(state: ChecklistState) {
    val share by animateFloatAsState(if (state.total == 0) 0f else state.done.toFloat() / state.total, tween(300), label = "progress")
    Column(Modifier.fillMaxWidth().padding(horizontal = sideMargin + 6.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.checklist.isRoutine) state.checklist.schedule.inWords(false) else stringResource(R.string.kind_recurring),
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AnimatedVisibility(state.total > 0 && state.done == state.total, enter = fadeIn(tween(300, 300)), exit = fadeOut(tween(0))) {
                Text(stringResource(R.string.all_done), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            Text(stringResource(R.string.progress, state.done, state.total), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator({ share }, Modifier.fillMaxWidth().padding(top = 8.dp), drawStopIndicator = {})
    }
}

/** Drag by the handle. An item dropped under another section's name joins that section. */
@Composable
private fun Reorder(state: ChecklistState, model: AppViewModel, modifier: Modifier) {
    val rows = remember(state.checklist.id) { state.rows.associateBy { it.item.id } }
    // Section names and items in one list: a Section is a name, an Item is a row.
    val places = remember(state.checklist.id) { mutableStateListOf<Any>().apply { state.groups.forEach { g -> g.section?.let(::add); addAll(g.rows.map { it.item }) } } }
    fun key(place: Any) = if (place is Section) place.id else (place as Item).id
    fun save() {
        var section: String? = null
        val items = places.mapNotNull { if (it is Section) { section = it.id; null } else (it as Item).copy(sectionId = section) }
        model.launch { model.store.reorderItems(items) }
    }
    fun move(from: Int, to: Int): Boolean {
        if (to !in places.indices) return false
        places.add(to, places.removeAt(from)); return true
    }
    val scroll = rememberLazyListState()
    val dragging = rememberReorderableLazyListState(scroll) { from, to -> move(from.index, to.index) }
    LazyColumn(modifier.fillMaxSize(), scroll, contentPadding = listPadding) {
        items(places, ::key) { place ->
            ReorderableItem(dragging, key(place), enabled = place is Item) {
                if (place is Section) GroupHeader(place.name, "")
                else {
                    val up = stringResource(R.string.move_up)
                    val down = stringResource(R.string.move_down)
                    val row = rows[key(place)] ?: return@ReorderableItem
                    ItemLine(
                        row, null, {}, {},
                        Modifier.semantics {
                            customActions = listOf(up to -1, down to 1).map { (label, by) ->
                                CustomAccessibilityAction(label) { places.indexOf(place).let { move(it, it + by) }.also { if (it) save() } }
                            }
                        },
                        handle = {
                            IconButton({}, Modifier.draggableHandle(onDragStopped = { save() })) {
                                Icon(painterResource(R.drawable.ic_drag_indicator), stringResource(R.string.drag), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionDialog(section: Section, all: List<Section>, model: AppViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(section.name) }
    val at = all.indexOfFirst { it.id == section.id }
    fun moveBy(by: Int) {
        val moved = all.toMutableList().apply { add(at + by, removeAt(at)) }
        model.launch { model.store.reorderSections(moved) }
        onClose()
    }
    AlertDialog(
        onClose,
        title = { Text(stringResource(if (at < 0) R.string.add_section else R.string.edit_section)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.section_name)) }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
                if (at >= 0) {
                    Row {
                        TextButton({ moveBy(-1) }, enabled = at > 0) { Text(stringResource(R.string.move_up)) }
                        TextButton({ moveBy(1) }, enabled = at < all.lastIndex) { Text(stringResource(R.string.move_down)) }
                        TextButton({ model.launch { model.store.deleteSection(section) }; onClose() }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                    }
                    Text(stringResource(R.string.delete_section_note), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton({ model.launch { model.store.saveSection(section.copy(name = name.trim())) }; onClose() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
