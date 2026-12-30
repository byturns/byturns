package io.github.byturns.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.byturns.app.ByturnsApp
import io.github.byturns.app.R
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.HistoryKeeper
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Rotation
import io.github.byturns.app.data.Run
import io.github.byturns.app.data.Section
import io.github.byturns.app.schedule.Pauses
import io.github.byturns.app.text.ListContents
import io.github.byturns.app.text.TextFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import io.github.byturns.app.focus.FocusSettings
import io.github.byturns.app.focus.HoldClock
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate

/** One line on a screen: an item, and the occurrence a tick would change. */
data class ItemRow(
    val item: Item,
    val occurrence: Occurrence?,
    val overdue: Boolean = false,
    val nextDue: LocalDate? = null,
    val lastTimes: List<Outcome> = emptyList(),
    /** Not due yet, but can be ticked already: the day it is due. */
    val earlyDue: LocalDate? = null,
    /** The procedure it opens this time. In a rotation, the one whose turn it is. */
    val procedure: Checklist? = null,
    /** How many of its steps have an answer, out of how many. */
    val answered: Int = 0,
    val steps: Int = 0,
    /** Its list is paused, so it waits: now, or for as long as no one has said when the pause ends. */
    val isPaused: Boolean = false,
) {
    val isDone get() = occurrence?.outcome == Outcome.DONE
    val isBlank get() = occurrence?.outcome == Outcome.OPEN
    val isAnswered get() = occurrence != null && !isBlank
    val canTick get() = occurrence != null || earlyDue != null
    val isSkipped get() = occurrence?.outcome == Outcome.SKIPPED
    val isNotDone get() = occurrence?.outcome == Outcome.NOT_DONE
    /** Whether "Skip this time" and "Not done" can be chosen, or taken back. */
    val canSetAside get() = occurrence?.outcome == Outcome.OPEN || isSkipped || isNotDone
}

data class SectionGroup(val section: Section?, val rows: List<ItemRow>)

/** @property run for a procedure, the run its rows belong to. @property opener the item it was opened from. */
data class ChecklistState(
    val checklist: Checklist, val today: LocalDate, val groups: List<SectionGroup>,
    val run: Run? = null, val opener: Item? = null, val timeIsUp: Boolean = false, val next: Run? = null,
) {
    val rows get() = groups.flatMap { it.rows }
    private val due get() = rows.filter { it.occurrence != null && it.occurrence.outcome != Outcome.PAUSED && it.occurrence.outcome != Outcome.SKIPPED }
    val total get() = due.size
    val done get() = due.count { it.isDone }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val store = (app as ByturnsApp).store
    val backups = (app as ByturnsApp).backups
    val reminders = (app as ByturnsApp).reminders

    /** The timer in Focus. */
    val clock = HoldClock(app, viewModelScope)
    val focusSettings: StateFlow<FocusSettings?> = store.lists.watchSettings().map { FocusSettings.of(it) }.shared()

    override fun onCleared() = clock.close()

    /** The question about reminders now on screen. */
    val reminderQuestion = MutableStateFlow<ReminderQuestion?>(null)

    /** The checklist of a reminder that was tapped, until it is on screen. */
    val openList = MutableStateFlow<String?>(null)
    private val day = MutableStateFlow<Day?>(null)
    val pauses: StateFlow<Pauses?> = store.lists.watchPauses().map { Pauses(it) }.shared()
    private val days = combine(day.filterNotNull(), pauses.filterNotNull()) { day, pauses -> day.copy(pauses = pauses) }

    val look: StateFlow<Look?> = store.lists.watchSettings().map { settings ->
        val byName = settings.associate { it.name to it.value }
        Look(DarkMode.entries.find { it.name == byName[DARK_MODE] } ?: DarkMode.SYSTEM, byName[WALLPAPER_COLOURS] == "true")
    }.shared()

    val checklists: StateFlow<List<Checklist>?> = store.lists.watchChecklists().shared()
    val items: StateFlow<List<Item>?> = store.lists.watchItems().shared()

    val everySection: StateFlow<List<Section>?> = store.lists.watchEverySection().shared()

    /** Text from another app, a file or a paste, until the screen that previews it has opened. */
    val incoming = MutableStateFlow<Incoming?>(null)

    suspend fun readText(file: Uri) = readText(getApplication<Application>().contentResolver, file)

    /** The lists as text, without their history. */
    fun share(context: Context, lists: List<Checklist>) = launch {
        val now = day.value ?: return@launch
        val items = store.lists.items()
        val names = store.lists.checklists().associate { it.id to it.name } + store.lists.rotations().associate { it.id to it.name }
        val opens = items.mapNotNull { item -> names[item.opensProcedureId ?: item.opensRotationId]?.let { item.id to it } }.toMap()
        val contents = lists.map { list -> ListContents(list, store.lists.sections(list.id), items.filter { it.checklistId == list.id }, opens) }
        shareText(context, TextFormat.write(contents, context.getString(R.string.text_comment), now.today, now.engine))
    }

    val today: StateFlow<TodayState?> = days.flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchToday(day.today, day.engine.dayStart(day.today), day.startedAt), store.runs.watchProgress()) { lists, items, rows, progress ->
            todayState(day, lists, items, rows, progress.associate { it.runId to it.answered })
        }
    }.flowOn(Dispatchers.Default).shared()

    /** Worked out only while This week is on screen, and forgotten after, or it would open with old answers. */
    val week: StateFlow<WeekState?> = days.flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchToday(day.today, day.engine.dayStart(day.today), day.startedAt), store.runs.watchProgress()) { lists, items, rows, progress ->
            weekState(day, lists, items, rows, todayState(day, lists, items, rows, progress.associate { it.runId to it.answered }))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    /** Like [week], only worked out while it is on screen. */
    val month: StateFlow<MonthState?> = days.flatMapLatest { day ->
        val first = day.today.withDayOfMonth(1)
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchSince(first, day.engine.dayStart(first)), store.runs.watchProgress()) { lists, items, rows, progress ->
            monthState(day, lists, items, rows, progress.associate { it.runId to it.answered })
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    val year: StateFlow<YearState?> = days.flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchToday(day.today, day.engine.dayStart(day.today), day.startedAt)) { lists, items, rows ->
            yearState(day, lists, items, rows)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    /** How far back Review looks: the same on all its screens. */
    val span = MutableStateFlow(Span.WEEKS_4)

    val review: StateFlow<ReviewState?> = days.flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchAnswers(Span.MONTHS_12.first(day.today), day.today), span) { lists, items, answers, span ->
            reviewState(day, lists, items, answers, span)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, 0), null)

    val needsReview: StateFlow<List<Slip>?> = combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchSlips(), ::needsReview).flowOn(Dispatchers.Default).shared()

    val reviewMarkers = store.lists.watchSettings().map { all -> all.none { it.name == REVIEW_MARKERS && it.value == "false" } }.shared()

    /** The items to mark in lists. Empty if the user doesn't want markers. */
    val marked: StateFlow<Set<String>?> = combine(needsReview, reviewMarkers) { slips, on -> if (on == true) slips.orEmpty().map { it.item.id }.toSet() else emptySet() }.shared()

    fun itemReview(itemId: String): Flow<ItemReview?> = days.flatMapLatest { day ->
        combine(
            combine(store.lists.watchChecklists(), store.lists.watchItems(), store.lists.watchEveryEntry(), ::Triple),
            store.history.watchItem(itemId), store.runs.watchStepAnswers(Span.MONTHS_12.first(day.today), day.today), span,
        ) { (lists, items, entries), rows, steps, span ->
            val item = items.find { it.id == itemId }
            val list = lists.find { it.id == item?.checklistId }
            if (item == null || list == null) return@combine null
            val opens = item.opensProcedureId?.let(::listOf) ?: entries.filter { it.rotationId == item.opensRotationId && it.state.deletedAt == null }.map { it.procedureId }
            itemReview(day, item, list, rows, opens.mapNotNull { id -> lists.find { it.id == id } }, items, steps, span)
        }
    }.flowOn(Dispatchers.Default)

    /** Whether every item shows all it has: for reviewing. The same on every screen. */
    val showDetails = store.lists.watchSettings().map { all -> all.any { it.name == SHOW_DETAILS && it.value == "true" } }.shared()

    fun toggleDetails() = launch { store.changeSetting(SHOW_DETAILS) { if (it == "true") "false" else "true" } }

    /** On Today and This week. */
    val hideFinished = store.lists.watchSettings().map { all -> all.any { it.name == HIDE_FINISHED && it.value == "true" } }.shared()

    fun toggleFinished() = launch { store.changeSetting(HIDE_FINISHED) { if (it == "true") "false" else "true" } }

    val collapsedToday = collapsed(COLLAPSED_TODAY)
    val collapsedWeek = collapsed(COLLAPSED_WEEK)

    private fun collapsed(setting: String): StateFlow<Set<String>?> =
        store.lists.watchSettings().map { all -> all.find { it.name == setting }?.value.asCollapsed() }.shared()

    /** @param setting [COLLAPSED_TODAY] or [COLLAPSED_WEEK]. */
    fun toggleCollapsed(setting: String, lists: Set<String>) = launch {
        val today = day.value?.today ?: return@launch
        store.changeSetting(setting) { saved -> saved.toggled(lists).let { if (setting == COLLAPSED_WEEK) it.withoutPastDays(today) else it } }
    }

    /** Runs while the app is on screen. Starts again when the user changes when a day or week starts. */
    suspend fun keepUpToDate() = store.lists.watchSettings()
        .map { all -> all.filter { it.name == HistoryKeeper.DAY_START || it.name == HistoryKeeper.WEEK_START }.map { it.value } }
        .distinctUntilChanged().collectLatest { followTheDays() }

    /** Fills in what came due, and does it again when the day ends. */
    private suspend fun followTheDays() {
        while (true) {
            store.bringUpToDate()
            val now = store.now()
            val engine = store.keeper.engine()
            val today = engine.dayOf(now.toLocalDateTime())
            day.value = Day(engine, today, now.toLocalDateTime())
            val nextDay = engine.dayStart(today.plusDays(1)).atZone(now.zone)
            delay(Duration.between(now, nextDay).toMillis().coerceAtLeast(1_000) + 500)
        }
    }

    fun checklist(id: String): Flow<ChecklistState?> = days.flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchSections(id), store.lists.watchItems(), store.history.watchRecent(id), store.runs.watchProgress()) { lists, sections, items, recent, progress ->
            lists.find { it.id == id }?.let { checklistState(day, it, sections, items.filter { item -> item.checklistId == id }, recent, Opens(lists, items, progress.associate { p -> p.runId to p.answered })) }
        }
    }.flowOn(Dispatchers.Default)

    /** @param occurrenceId what it was opened from, or null if from Lists. */
    fun procedure(id: String, occurrenceId: String?): Flow<ChecklistState?> = days.flatMapLatest { day ->
        combine(
            combine(store.lists.watchChecklists(), store.lists.watchSections(id), store.lists.watchItems(), ::Triple),
            store.runs.watchRuns(id), store.runs.watchSteps(id), store.runs.watchOccurrences(id),
        ) { (lists, sections, items), runs, steps, occurrences -> lists.find { it.id == id }?.let { procedureState(day, it, sections, items, runs, steps, occurrences, occurrenceId) } }
    }.flowOn(Dispatchers.Default)

    val rotations: StateFlow<List<RotationState>?> = combine(
        store.lists.watchRotations(), store.lists.watchEveryEntry(), store.lists.watchChecklists(), store.runs.watchLastDone(),
    ) { rotations, entries, lists, last -> rotationStates(rotations, entries, lists, last) }.flowOn(Dispatchers.Default).shared()

    fun itemHistory(itemId: String): Flow<HistoryState?> = days.flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchItem(itemId), store.runs.watchStep(itemId)) { lists, items, rows, steps ->
            val item = items.find { it.id == itemId }
            val list = lists.find { it.id == item?.checklistId }
            if (item == null || list == null) null
            else HistoryState(item, list, day, (if (list.kind == ChecklistKind.PROCEDURE) steps.map { it.asOccurrence(day.engine) } else rows).associateBy { it.dueDate })
        }
    }.flowOn(Dispatchers.Default)

    fun sections(checklistId: String) = store.lists.watchSections(checklistId)

    fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private fun <T> Flow<T>.shared(): StateFlow<T?> = stateIn(viewModelScope, SharingStarted.Eagerly, null)

    companion object {
        const val DARK_MODE = "dark_mode"
        const val WALLPAPER_COLOURS = "wallpaper_colours"
        const val SHOW_DETAILS = "show_details"
        const val HIDE_FINISHED = "hide_finished"
        const val REVIEW_MARKERS = "review_markers"
        const val COLLAPSED_TODAY = "collapsed_today"
        const val COLLAPSED_WEEK = "collapsed_week"
    }
}

val Checklist.isProcedure get() = kind == ChecklistKind.PROCEDURE

/** Items of a new kind of list follow the routine, if it is one. */
val Checklist.isRoutine get() = kind == ChecklistKind.ROUTINE
