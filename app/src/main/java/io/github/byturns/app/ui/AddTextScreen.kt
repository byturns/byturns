package io.github.byturns.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.isSet
import io.github.byturns.app.data.timeIn
import io.github.byturns.app.text.AddPlan
import io.github.byturns.app.text.BadLine
import io.github.byturns.app.text.Existing
import io.github.byturns.app.text.Line
import io.github.byturns.app.text.PlannedItem
import io.github.byturns.app.text.Problem
import io.github.byturns.app.text.TextFormat

/**
 * Adds many items at once: first the text, then a preview of what it makes. Nothing is saved before "Add".
 *
 * @param listId the list for lines that don't name one. Empty if none was open.
 */
@Composable
fun AddTextScreen(listId: String, model: AppViewModel, nav: Navigator) {
    // Text shared from another app, opened from a file or pasted into a new item goes straight to the preview.
    val incoming = remember { model.incoming.value.also { model.incoming.value = null } }
    var text by rememberSaveable { mutableStateOf(incoming?.text.orEmpty()) }
    var previewing by rememberSaveable { mutableStateOf(text.isNotBlank()) }
    var problem by rememberSaveable { mutableStateOf(incoming?.problem) }
    if (previewing) Preview(text, { text = it }, listId, model, nav) { previewing = false }
    else WriteText(text, { text = it }, problem, { problem = it.problem; if (it.problem == null) { text = it.text; previewing = true } }, model, nav) { problem = null; previewing = true }
}

@Composable
private fun WriteText(text: String, onChange: (String) -> Unit, problem: Int?, onFile: (Incoming) -> Unit, model: AppViewModel, nav: Navigator, onPreview: () -> Unit) {
    val pickFile = rememberLauncherForActivityResult(OpenDocument()) { file -> if (file != null) model.launch { onFile(model.readText(file)) } }
    Scaffold(topBar = {
        BackBar(stringResource(R.string.add_several), nav::back) { TextButton(onPreview, enabled = text.isNotBlank()) { Text(stringResource(R.string.preview)) } }
    }) { padding ->
        Column(Modifier.padding(padding).imePadding().fillMaxSize().padding(horizontal = 18.dp).padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
            if (problem != null) Text(stringResource(problem), color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.add_several_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                text, { onChange(it.take(MAX_TEXT)) }, Modifier.fillMaxWidth().weight(1f), label = { Text(stringResource(R.string.one_item_a_line)) },
                // The phone's corrections would change words such as "thu".
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
            )
            TextButton({ pickFile.launch(arrayOf("text/*", "application/octet-stream")) }) { Text(stringResource(R.string.open_text_file)) }
        }
    }
}

@Composable
private fun Preview(text: String, onChange: (String) -> Unit, listId: String, model: AppViewModel, nav: Navigator, onBack: () -> Unit) {
    val lists = model.checklists.collectAsStateWithLifecycle().value ?: return
    val items = model.items.collectAsStateWithLifecycle().value ?: return
    val sections = model.everySection.collectAsStateWithLifecycle().value ?: return
    val state = model.today.collectAsStateWithLifecycle().value ?: return
    val newName = stringResource(R.string.new_checklist)
    var target by rememberSaveable { mutableStateOf(listId.ifEmpty { null }) }
    // The ticks the user changed. An item that is there already starts unticked.
    var changed by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    // It can still be tapped while it fades out.
    var added by remember { mutableStateOf<AddPlan?>(null) }

    fun plan(lines: List<String>) = AddPlan.of(lines, Existing(lists, sections, items), target, newName, state.today, state.engine, ListColour::next)
    val lines = remember(text) { TextFormat.lines(text) }
    val latest = remember(lines, target, lists, sections, items, state.today) { plan(lines) }
    // Once added, the items are there already: the preview stays as it was while it fades out.
    val plan = added ?: latest
    val chosen = plan.items.filter { it.isThere == (it.line in changed) }.map { it.line }.toSet()

    fun add() {
        if (added != null) return
        added = plan
        val new = plan.toSave(chosen)
        val into = plan.lists.filter { list -> new.lists.any { it.id == list.checklist.id } || list.items.any { it.line in chosen } }
        model.launch { model.store.addAll(new.lists, new.sections, new.items) }
        if (new.items.any { it.reminder.isSet }) model.reminderQuestion.value = ReminderQuestion.NOTIFICATIONS
        nav.back()
        into.singleOrNull()?.let { nav.open("list/${it.checklist.id}") } ?: nav.tab(Navigator.LISTS)
    }

    BackHandler(onBack = onBack)
    Scaffold(
        topBar = { BackBar(stringResource(R.string.preview), onBack) },
        bottomBar = {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp, Alignment.End)) {
                val canAdd = !plan.badHeading && (chosen.isNotEmpty() || plan.lists.any { it.isNew && it.items.isEmpty() })
                val label = if (chosen.isEmpty()) stringResource(R.string.add) else stringResource(R.string.add_count, chosen.size)
                if (plan.bad.isEmpty()) Button(::add, enabled = canAdd) { Text(label) }
                else {
                    OutlinedButton(::add, enabled = canAdd) { Text(label) }
                    Button({ editing = plan.bad.first().line }) { Text(stringResource(R.string.fix_first, plan.bad.size)) }
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = listPadding) {
            item("summary") {
                Column(Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 8.dp)) {
                    val parts = listOfNotNull(
                        pluralStringResource(R.plurals.list_count, plan.lists.size, plan.lists.size), pluralStringResource(R.plurals.item_count, plan.items.size, plan.items.size),
                        if (plan.bad.isEmpty()) null else pluralStringResource(R.plurals.need_fixing, plan.bad.size, plan.bad.size),
                    )
                    Text(parts.joinToString(" · "), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.preview_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (plan.hasLoose) Choice(
                        R.string.add_to, lists.find { it.id == target }?.name ?: newName,
                        lists.filter { it.kind != ChecklistKind.PROCEDURE }.map { it.id to it.name } + (null to newName),
                    ) { target = it }
                }
            }
            if (plan.bad.isNotEmpty()) item("bad") { GroupHeader(stringResource(R.string.needs_fixing), "") }
            items(plan.bad, { "bad${it.line}" }) { bad -> BadRow(bad) { editing = bad.line } }
            for (list in plan.lists) {
                item("list${list.checklist.id}") {
                    GroupHeader(list.checklist.name, stringResource(if (list.isNew) R.string.new_list else R.string.list_there), colour = ListColour.of(list.checklist.colour).color)
                    Text(
                        list.checklist.kindInWords(), Modifier.padding(horizontal = sideMargin + 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (section in list.sections) {
                    if (section.section != null) item("section${section.section.id}") { GroupHeader(section.section.name, "") }
                    items(section.items, { it.line }) { planned ->
                        PlannedRow(planned, list.checklist, planned.line in chosen, { changed = if (planned.line in changed) changed - planned.line else changed + planned.line }) { editing = planned.line }
                    }
                }
            }
        }
    }
    editing?.let { at ->
        LineDialog(lines[at], { plan(lines.toMutableList().apply { set(at, it) }) }, at, { editing = null }) { new ->
            editing = null
            onChange(lines.toMutableList().apply { set(at, new) }.joinToString("\n"))
        }
    }
}

/** What an item will be: its repeat, its tags, and whether the list has it already. */
@Composable
private fun PlannedItem.about(list: Checklist): String { val inRoutine = list.isRoutine; return listOfNotNull(
    if (isThere) stringResource(R.string.already_there) else null,
    item.schedule.inWords(inRoutine), item.tagList.joinToString(" ") { "#$it" }.ifEmpty { null },
    if (item.keepUntilDone && item.schedule.pattern(inRoutine).repeat != Repeat.ONCE) stringResource(R.string.keep_title) else null,
    if (item.reminder.isSet) stringResource(R.string.reminder_line, item.reminder.inWords(item.timeIn(list) != null)) else null,
).joinToString(" · ") }

@Composable
private fun PlannedRow(planned: PlannedItem, list: Checklist, chosen: Boolean, onChoose: () -> Unit, onEdit: () -> Unit) = Column {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(chosen, { onChoose() }, Modifier.semantics { contentDescription = planned.item.text })
        Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = onEdit).padding(vertical = 6.dp)) {
            Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(planned.item.text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, color = if (chosen) MaterialTheme.colorScheme.onSurface else quiet)
                if (planned.item.isKey) KeyTag()
            }
            Text(planned.about(list), style = MaterialTheme.typography.bodySmall, color = quiet)
            if (planned.item.note.isNotEmpty()) Text(planned.item.note.lines().first(), style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1)
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = sideMargin), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

@Composable
private fun BadRow(bad: BadLine, onEdit: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onEdit).padding(horizontal = sideMargin + 6.dp, vertical = 8.dp)) {
    Text(bad.text.trim(), style = MaterialTheme.typography.bodyLarge)
    Text(bad.bad.inWords(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** Changes one line, and says how it is read while it is typed. */
@Composable
private fun LineDialog(line: String, planWith: (String) -> AddPlan, at: Int, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable(at) { mutableStateOf(line.trim()) }
    val plan = remember(text) { planWith(text) }
    val bad = plan.bad.find { it.line == at }
    val list = plan.lists.find { list -> list.items.any { it.line == at } }
    AlertDialog(
        onClose,
        title = { Text(stringResource(R.string.edit_line)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it.replace('\n', ' ') }, Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                val item = list?.items?.find { it.line == at }
                when {
                    bad != null -> Text(bad.bad.inWords(), color = MaterialTheme.colorScheme.error)
                    item != null -> Text("${item.item.text}\n${item.about(list.checklist)}")
                }
                if (bad != null && bad.bad.canBePlain) TextButton({ onSave(plain(text)) }) { Text(stringResource(R.string.use_as_name)) }
            }
        },
        confirmButton = { TextButton({ onSave(text) }, enabled = bad == null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

private val Line.Bad.canBePlain get() = problem != Problem.NEEDS_NAME && problem != Problem.NOTE_ALONE

/** The whole line as a name, whatever words are in it. */
private fun plain(line: String): String {
    val hashes = line.takeWhile { it == '#' }.take(1)
    return (if (hashes.isEmpty()) "" else "$hashes ") + "\"" + line.trimStart('#').trim() + "\""
}

@Composable
private fun Line.Bad.inWords(): String = when (problem) {
    Problem.NOT_UNDERSTOOD -> stringResource(R.string.bad_not_understood, word)
    Problem.NEEDS_EVERY -> stringResource(R.string.bad_needs_every, word)
    Problem.NEEDS_NAME -> stringResource(R.string.bad_needs_name)
    Problem.NEEDS_DAY -> stringResource(R.string.bad_needs_day)
    Problem.NO_SUCH_DATE -> stringResource(R.string.bad_no_such_date)
    Problem.DATE_PASSED -> stringResource(R.string.bad_date_passed)
    Problem.NEEDS_TIME -> stringResource(R.string.bad_needs_time)
    Problem.NOTE_ALONE -> stringResource(R.string.bad_note_alone)
    Problem.ROUTINE_NEEDS_DAYS -> stringResource(R.string.bad_routine_days)
}
