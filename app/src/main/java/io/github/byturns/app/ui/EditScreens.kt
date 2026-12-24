package io.github.byturns.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringArrayResource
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
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.newId
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle

/** The parts of a schedule being edited, in a form that survives the phone being turned. */
private class ScheduleForm(repeat: Repeat, days: Set<DayOfWeek>, nth: Nth, time: LocalTime?) {
    constructor(schedule: Schedule, inRoutine: Boolean, today: LocalDate) :
        this(schedule.repeat(inRoutine), schedule.daysOfWeek(), schedule.nth() ?: Nth.of(today), schedule.time)

    var repeat by mutableStateOf(repeat)
    var days by mutableStateOf(days)
    var nth by mutableStateOf(nth)
    var time by mutableStateOf(time)

    fun applyTo(schedule: Schedule) = schedule.with(repeat, days, nth).copy(time = time)

    companion object {
        val Saver = listSaver<ScheduleForm, String>(
            { listOf(it.repeat.name, it.days.joinToString(","), it.nth.number.toString(), it.nth.day.name, it.time?.toString().orEmpty()) },
            { (repeat, days, number, day, time) ->
                ScheduleForm(
                    Repeat.valueOf(repeat), days.split(",").filter { it.isNotEmpty() }.map(DayOfWeek::valueOf).toSet(),
                    Nth(number.toInt(), DayOfWeek.valueOf(day)),
                    time.takeIf { it.isNotEmpty() }?.let(LocalTime::parse),
                )
            },
        )
    }
}

@Composable
fun EditItemScreen(itemId: String?, listId: String?, model: AppViewModel, nav: Navigator, undo: UndoBar) {
    val lists = model.checklists.collectAsStateWithLifecycle().value ?: return
    val items = model.items.collectAsStateWithLifecycle().value ?: return
    val today = model.today.collectAsStateWithLifecycle().value?.today ?: return
    val old = remember { items.find { it.id == itemId } }
    if (itemId != null && old == null) return LaunchedEffect(Unit) { nav.back() }

    val newItemId = rememberSaveable { newId() }
    var chosenList by rememberSaveable { mutableStateOf(old?.checklistId ?: listId ?: lists.firstOrNull()?.id) }
    val list = lists.find { it.id == chosenList } ?: return
    var text by rememberSaveable { mutableStateOf(old?.text.orEmpty()) }
    var sectionId by rememberSaveable { mutableStateOf(old?.sectionId) }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
    var isKey by rememberSaveable { mutableStateOf(old?.isKey ?: false) }
    var keep by rememberSaveable { mutableStateOf(old?.keepUntilDone ?: false) }
    val schedule = rememberSaveable(list.isRoutine, saver = ScheduleForm.Saver) {
        ScheduleForm(old?.schedule ?: if (list.isRoutine) Schedule() else Schedule("FREQ=DAILY"), list.isRoutine, today)
    }
    val sections by remember(list.id) { model.sections(list.id) }.collectAsStateWithLifecycle(emptyList())
    val deleted = stringResource(R.string.deleted)

    fun save() {
        val base = old ?: Item(newItemId, list.id, text = "", position = 0, state = unsaved)
        val item = base.copy(
            checklistId = list.id, sectionId = sectionId?.takeIf { id -> sections.any { it.id == id } }, text = text.trim(), note = note.trim(),
            isKey = isKey, keepUntilDone = keep, schedule = schedule.applyTo(base.schedule),
        )
        model.launch { model.store.saveItem(item) }
        nav.back()
    }

    EditScreen(if (old == null) R.string.new_item else R.string.edit_item, text.isNotBlank(), nav, ::save,
        onDelete = old?.let { item -> {
            model.launch { model.store.deleteItem(item.id); undo.show(deleted.format(item.text), model) }
            nav.back()
        } },
    ) {
        NameField(R.string.item_text, text, isNew = old == null) { text = it }
        Choice(R.string.list, list.name, lists.filter { it.kind != ChecklistKind.PROCEDURE }.map { it.id to it.name }) { chosenList = it; sectionId = null }
        if (sections.isNotEmpty()) {
            val none = stringResource(R.string.no_section)
            Choice(R.string.section, sections.find { it.id == sectionId }?.name ?: none, listOf(null to none) + sections.map { it.id to it.name }) { sectionId = it }
        }
        RepeatFields(schedule, list.isRoutine, today)
        TimeField(schedule)
        SwitchRow(R.string.key_item_title, R.string.key_item_note, isKey) { isKey = it }
        SwitchRow(R.string.keep_title, R.string.keep_note, keep) { keep = it }
        OutlinedTextField(
            note, { note = it }, Modifier.fillMaxWidth().padding(top = 8.dp), minLines = 2, label = { Text(stringResource(R.string.note)) },
            placeholder = { Text(stringResource(R.string.note_hint)) }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditChecklistScreen(id: String, model: AppViewModel, nav: Navigator, undo: UndoBar) {
    val lists = model.checklists.collectAsStateWithLifecycle().value ?: return
    val today = model.today.collectAsStateWithLifecycle().value?.today ?: return
    val old = remember { lists.find { it.id == id } }
    if (id.isNotEmpty() && old == null) return LaunchedEffect(Unit) { nav.back() }

    val newListId = rememberSaveable { newId() }
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var kind by rememberSaveable { mutableStateOf(old?.kind ?: ChecklistKind.ROUTINE) }
    var colour by rememberSaveable { mutableStateOf(old?.colour ?: ListColour.entries.let { it[(lists.size * 3 + 1) % it.size] }.id) }
    val schedule = rememberSaveable(saver = ScheduleForm.Saver) { ScheduleForm(old?.schedule?.takeIf { it.rule != null } ?: Schedule("FREQ=DAILY"), false, today) }
    val deleted = stringResource(R.string.deleted)

    fun save() {
        val base = old ?: Checklist(newListId, name = "", kind = kind, colour = colour, position = 0, state = unsaved)
        val its = if (kind == ChecklistKind.ROUTINE) schedule.applyTo(base.schedule) else base.schedule
        model.launch { model.store.saveChecklist(base.copy(name = name.trim(), kind = kind, colour = colour, schedule = its)) }
        nav.back()
        if (old == null) nav.open("list/$newListId")
    }

    EditScreen(if (old == null) R.string.new_checklist else R.string.edit_checklist, name.isNotBlank(), nav, ::save,
        onDelete = old?.let { list -> {
            model.launch { model.store.deleteChecklist(list.id); undo.show(deleted.format(list.name), model) }
            nav.tab(Navigator.LISTS)
        } },
    ) {
        NameField(R.string.checklist_name, name, isNew = old == null) { name = it }
        // The kind is chosen once: changing it later would change what every item's history means.
        if (old == null) {
            FieldLabel(R.string.kind)
            RadioRow(stringResource(R.string.kind_routine), kind == ChecklistKind.ROUTINE, stringResource(R.string.kind_routine_note)) { kind = ChecklistKind.ROUTINE }
            RadioRow(stringResource(R.string.kind_recurring), kind == ChecklistKind.RECURRING, stringResource(R.string.kind_recurring_note)) { kind = ChecklistKind.RECURRING }
        }
        if (kind == ChecklistKind.ROUTINE) {
            RepeatFields(schedule, null, today)
            TimeField(schedule)
        }
        FieldLabel(R.string.colour)
        FlowRow {
            for (choice in ListColour.entries) {
                val label = stringResource(choice.label)
                Box(
                    Modifier.size(48.dp).selectable(choice.id == colour, role = Role.RadioButton) { colour = choice.id }.semantics { contentDescription = label }
                        .then(if (choice.id == colour) Modifier.padding(4.dp).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                    Alignment.Center,
                ) { ColourDot(choice.color, 26) }
            }
        }
    }
}

@Composable
fun SettingsScreen(look: Look, model: AppViewModel, nav: Navigator) = Scaffold(topBar = { BackBar(stringResource(R.string.settings), nav::back) }) { padding ->
    Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        fun save(name: String, value: String) = model.launch { model.store.saveSetting(name, value) }
        FieldLabel(R.string.dark_mode)
        val labels = mapOf(DarkMode.SYSTEM to R.string.theme_system, DarkMode.LIGHT to R.string.theme_light, DarkMode.DARK to R.string.theme_dark)
        for ((mode, label) in labels) RadioRow(stringResource(label), look.darkMode == mode) { save(AppViewModel.DARK_MODE, mode.name) }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            SwitchRow(R.string.wallpaper_colours, R.string.wallpaper_colours_note, look.wallpaperColours) { save(AppViewModel.WALLPAPER_COLOURS, it.toString()) }
        }
    }
}

@Composable
private fun EditScreen(
    @StringRes title: Int, canSave: Boolean, nav: Navigator, onSave: () -> Unit, onDelete: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit,
) = Scaffold(
    topBar = {
        BackBar(stringResource(title), nav::back) {
            if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            TextButton(onSave, enabled = canSave) { Text(stringResource(R.string.save)) }
        }
    },
) { padding ->
    Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp), content = content)
}

/** A new item or list starts with the keyboard open, ready to type. */
@Composable
private fun NameField(@StringRes label: Int, value: String, isNew: Boolean, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
    )
    LaunchedEffect(Unit) { if (isNew && value.isEmpty()) focus.requestFocus() }
}

@Composable
private fun FieldLabel(@StringRes label: Int) =
    Text(stringResource(label), Modifier.padding(top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun RadioRow(label: String, selected: Boolean, note: String? = null, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect), verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, null, Modifier.padding(horizontal = 12.dp))
    Column {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(@StringRes title: Int, @StringRes note: Int, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, null)
}

/** A row that shows its value, and opens a list of choices. */
@Composable
private fun <T> Choice(@StringRes label: Int, value: String, choices: List<Pair<T, String>>, inWords: String? = null, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ValueRow(label, inWords ?: value) { open = true }
    if (open) AlertDialog(
        { open = false },
        title = { Text(stringResource(label)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { for ((id, name) in choices) RadioRow(name, name == value) { onChoose(id); open = false } } },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ValueRow(@StringRes label: Int, value: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp), Arrangement.Center,
) {
    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** @param inRoutine null when editing the routine itself, which can't follow another one or happen just once. */
@Composable
private fun RepeatFields(form: ScheduleForm, inRoutine: Boolean?, today: LocalDate) {
    val choices = buildList {
        if (inRoutine == true) add(Repeat.WITH_ROUTINE to stringResource(R.string.repeat_routine))
        add(Repeat.DAILY to stringResource(R.string.repeat_daily))
        add(Repeat.WEEKDAYS to stringResource(R.string.repeat_weekdays))
        add(Repeat.ON_DAYS to stringResource(R.string.repeat_weekly))
        if (inRoutine == false) {
            add(Repeat.ANY_DAY to stringResource(R.string.repeat_any_day))
            add(Repeat.MONTHLY to stringResource(R.string.repeat_monthly_choice))
            add(Repeat.NONE to stringResource(R.string.repeat_none))
        }
        // A rule made elsewhere that these choices can't show. It stays as it is unless another is chosen.
        if (none { it.first == form.repeat }) add(form.repeat to stringResource(R.string.repeat_other))
    }
    val inWords = if (form.repeat == Repeat.MONTHLY) monthlyInWords(form.nth) else null
    Choice(R.string.repeats, choices.first { it.first == form.repeat }.second, choices, inWords) {
        form.repeat = it
        if (it == Repeat.ON_DAYS && form.days.isEmpty()) form.days = setOf(today.dayOfWeek)
    }
    val days = DayOfWeek.entries.map { it to it.label(TextStyle.SHORT) }
    if (form.repeat == Repeat.ON_DAYS) PickRow(days, form.days, Role.Checkbox) { day ->
        // At least one day stays chosen.
        (if (day in form.days) form.days - day else form.days + day).let { if (it.isNotEmpty()) form.days = it }
    }
    if (form.repeat == Repeat.MONTHLY) {
        val numbers = listOf(1, 2, 3, 4, -1).zip(stringArrayResource(R.array.ordinals_short))
        PickRow(numbers, setOf(form.nth.number), Role.RadioButton) { form.nth = form.nth.copy(number = it) }
        PickRow(days, setOf(form.nth.day), Role.RadioButton) { form.nth = form.nth.copy(day = it) }
    }
}

/** Equal boxes in a row, to pick one or several from. */
@Composable
private fun <T> PickRow(choices: List<Pair<T, String>>, chosen: Set<T>, role: Role, onPick: (T) -> Unit) = Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), Arrangement.spacedBy(4.dp)) {
    val colours = MaterialTheme.colorScheme
    for ((choice, label) in choices) {
        val on = choice in chosen
        Box(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (on) colours.primary else colours.surfaceContainer)
                .toggleable(on, role = role) { onPick(choice) },
            Alignment.Center,
        ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) colours.onPrimary else colours.onSurface) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeField(form: ScheduleForm) {
    var open by remember { mutableStateOf(false) }
    ValueRow(R.string.time, form.time?.let { clock(it) } ?: stringResource(R.string.no_time)) { open = true }
    if (!open) return
    val picker = rememberTimePickerState(form.time?.hour ?: 9, form.time?.minute ?: 0)
    AlertDialog(
        { open = false },
        title = { Text(stringResource(R.string.time)) },
        text = { TimePicker(picker) },
        confirmButton = { TextButton({ form.time = LocalTime.of(picker.hour, picker.minute); open = false }) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                if (form.time != null) TextButton({ form.time = null; open = false }) { Text(stringResource(R.string.clear_time)) }
                TextButton({ open = false }) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
