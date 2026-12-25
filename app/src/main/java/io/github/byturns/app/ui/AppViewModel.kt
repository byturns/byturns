package io.github.byturns.app.ui

import io.github.byturns.app.data.HistoryKeeper
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.byturns.app.ByturnsApp
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
) {
    val isDone get() = occurrence?.outcome == Outcome.DONE
    val canTick get() = occurrence != null || earlyDue != null
}

data class SectionGroup(val section: Section?, val rows: List<ItemRow>)

data class ChecklistState(val checklist: Checklist, val today: LocalDate, val groups: List<SectionGroup>) {
    val rows get() = groups.flatMap { it.rows }
    private val due get() = rows.filter { it.occurrence != null && it.occurrence.outcome != Outcome.PAUSED }
    val total get() = due.size
    val done get() = due.count { it.isDone }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val store = (app as ByturnsApp).store
    private val day = MutableStateFlow<Day?>(null)

    val look: StateFlow<Look?> = store.lists.watchSettings().map { settings ->
        val byName = settings.associate { it.name to it.value }
        Look(DarkMode.entries.find { it.name == byName[DARK_MODE] } ?: DarkMode.SYSTEM, byName[WALLPAPER_COLOURS] == "true")
    }.shared()

    val checklists: StateFlow<List<Checklist>?> = store.lists.watchChecklists().shared()
    val items: StateFlow<List<Item>?> = store.lists.watchItems().shared()

    val today: StateFlow<TodayState?> = day.filterNotNull().flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchToday(day.today, day.engine.dayStart(day.today))) { lists, items, rows ->
            todayState(day, lists, items, rows)
        }
    }.flowOn(Dispatchers.Default).shared()

    /** Worked out only while This week is on screen. */
    val week: StateFlow<WeekState?> = day.filterNotNull().flatMapLatest { day ->
        combine(store.lists.watchChecklists(), store.lists.watchItems(), store.history.watchToday(day.today, day.engine.dayStart(day.today))) { lists, items, rows ->
            weekState(day, lists, items, rows, todayState(day, lists, items, rows))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** Whether every item shows all it has: for reviewing. The same on every screen. */
    val showDetails = store.lists.watchSettings().map { all -> all.any { it.name == SHOW_DETAILS && it.value == "true" } }.shared()

    fun toggleDetails() = launch { store.changeSetting(SHOW_DETAILS) { if (it == "true") "false" else "true" } }

    val collapsedToday = collapsed(COLLAPSED_TODAY)
    val collapsedWeek = collapsed(COLLAPSED_WEEK)

    private fun collapsed(setting: String): StateFlow<Set<String>?> =
        store.lists.watchSettings().map { all -> all.find { it.name == setting }?.value.asCollapsed() }.shared()

    /** @param setting [COLLAPSED_TODAY] or [COLLAPSED_WEEK]. */
    fun toggleCollapsed(setting: String, lists: Set<String>) = launch { store.changeSetting(setting) { it.toggled(lists) } }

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

    fun checklist(id: String): Flow<ChecklistState?> = day.filterNotNull().flatMapLatest { day ->
        combine(
            store.lists.watchChecklists().map { all -> all.find { it.id == id } },
            store.lists.watchSections(id),
            store.lists.watchItems().map { all -> all.filter { it.checklistId == id } },
            store.history.watchRecent(id),
        ) { list, sections, items, recent -> list?.let { checklistState(day, it, sections, items, recent) } }
    }.flowOn(Dispatchers.Default)

    fun sections(checklistId: String) = store.lists.watchSections(checklistId)

    fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private fun checklistState(day: Day, list: Checklist, sections: List<Section>, items: List<Item>, recent: List<Occurrence>): ChecklistState {
        val history = recent.groupBy { it.itemId }
        val rows = items.map { item ->
            val its = history[item.id].orEmpty()
            val current = its.firstOrNull { it.outcome == Outcome.OPEN }
                ?: its.filter { it.periodEnd > day.now }.let { live -> live.lastOrNull { it.dueDate <= day.today } ?: live.firstOrNull() }
            ItemRow(
                item, current, current != null && day.engine.isOverdue(item, current, day.now),
                nextDue = if (current == null) day.engine.nextDue(item, list, day.today) else null,
                lastTimes = its.map { it.outcome }.filter { it != Outcome.OPEN }.takeLast(7),
            )
        }
        val known = sections.map { it.id }.toSet()
        val groups = listOf(SectionGroup(null, rows.filter { it.item.sectionId !in known })) +
            sections.map { section -> SectionGroup(section, rows.filter { it.item.sectionId == section.id }) }
        return ChecklistState(list, day.today, groups)
    }

    private fun <T> Flow<T>.shared(): StateFlow<T?> = stateIn(viewModelScope, SharingStarted.Eagerly, null)

    companion object {
        const val DARK_MODE = "dark_mode"
        const val WALLPAPER_COLOURS = "wallpaper_colours"
        const val SHOW_DETAILS = "show_details"
        const val COLLAPSED_TODAY = "collapsed_today"
        const val COLLAPSED_WEEK = "collapsed_week"
    }
}

/** Items of a new kind of list follow the routine, if it is one. */
val Checklist.isRoutine get() = kind == ChecklistKind.ROUTINE
