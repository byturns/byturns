package io.github.byturns.app.ui

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.schedule.ScheduleEngine
import java.time.LocalDate
import java.time.LocalDateTime

/** What is due, gathered from every checklist. Worked out here, away from the screens, so it can be tested on any date. */

data class Day(val engine: ScheduleEngine, val today: LocalDate, val now: LocalDateTime)

data class ListGroup(val checklist: Checklist, val rows: List<ItemRow>) {
    val done get() = rows.count { it.isDone }
}

/**
 * @property due due on this very day.
 * @property stillOpen can be done on any day, or was due earlier this week and is still open.
 */
data class TodayState(
    val today: LocalDate, val overdue: List<ItemRow>, val due: List<ListGroup>, val stillOpen: List<ListGroup>,
    val lists: Map<String, Checklist>, val engine: ScheduleEngine,
) {
    val hasLists get() = lists.isNotEmpty()
    val isEmpty get() = overdue.isEmpty() && due.isEmpty() && stillOpen.isEmpty()
    val shownLists get() = (due + stillOpen).listIds()
}

data class DayGroup(val day: LocalDate, val groups: List<ListGroup>)

/**
 * @property days today and the rest of the week, those with something due.
 * @property everyDay how many items of each checklist are due every day. Seven copies of them would hide the rest.
 */
data class WeekState(
    val start: LocalDate, val today: LocalDate, val overdue: List<ItemRow>, val stillOpen: List<ListGroup>,
    val days: List<DayGroup>, val everyDay: List<Pair<Checklist, Int>>, val lists: Map<String, Checklist>,
) {
    val end: LocalDate get() = start.plusDays(6)
    val hasLists get() = lists.isNotEmpty()
    val isEmpty get() = overdue.isEmpty() && stillOpen.isEmpty() && days.isEmpty() && everyDay.isEmpty()
    val shownLists get() = (stillOpen + days.flatMap { it.groups }).listIds()
}

private fun List<ListGroup>.listIds() = map { it.checklist.id }.toSet()

/** The checklists collapsed on one tab, kept as a setting: their IDs with spaces between. */
fun String?.asCollapsed(): Set<String> = orEmpty().split(' ').filter { it.isNotEmpty() }.toSet()

/** Collapses [lists], or expands them if all of them are collapsed already. Leaves every other checklist as it is. */
fun String.toggled(lists: Set<String>): String {
    val collapsed = asCollapsed()
    return (if (collapsed.containsAll(lists)) collapsed - lists else collapsed + lists).joinToString(" ")
}

/** @param items in the order their checklists show them. */
fun todayState(day: Day, lists: List<Checklist>, items: List<Item>, rows: List<Occurrence>): TodayState {
    val byId = items.associateBy { it.id }
    val weekStart = day.engine.weekStart(day.today)
    val nextWeek = day.engine.dayStart(weekStart.plusDays(7))
    val live = lists.map { it.id }.toSet()
    val shown = rows.filter { it.outcome != Outcome.PAUSED }
        .mapNotNull { row -> byId[row.itemId]?.let { ItemRow(it, row, day.engine.isOverdue(it, row, day.now)) } }
        // One done ahead of its day belongs to that day, on This week.
        .filter { it.item.checklistId in live && it.occurrence!!.dueDate <= day.today }
        // A monthly item from an earlier week is still open, but only comes back here in the last week it can be done.
        .filter { it.overdue || it.isDone || it.occurrence!!.dueDate >= weekStart || it.occurrence.periodEnd <= nextWeek }
    val (overdue, open) = shown.partition { it.overdue }
    val (due, stillOpen) = open.partition { it.occurrence!!.dueDate == day.today && !it.item.schedule.anyDay }
    return TodayState(day.today, overdue, due.inLists(lists, items), stillOpen.inLists(lists, items), lists.associateBy { it.id }, day.engine)
}

/**
 * Of the days still to come, only the next can be ticked early, and only once nothing before it is open. Items in a
 * routine can't: a routine is done on its day.
 */
fun weekState(day: Day, lists: List<Checklist>, items: List<Item>, rows: List<Occurrence>, today: TodayState): WeekState {
    val saved = rows.associateBy { it.id }
    val open = rows.filter { it.outcome == Outcome.OPEN }.map { it.itemId }.toSet()
    val byList = lists.associateBy { it.id }
    val start = day.engine.weekStart(day.today)
    val daily = items.filter { item -> byList[item.checklistId]?.let { day.engine.isDaily(item, it, day.today) } == true }
    val dailyIds = daily.map { it.id }.toSet()
    val dueToday = today.due.mapNotNull { group -> group.copy(rows = group.rows.filter { it.item.id !in dailyIds }).takeIf { it.rows.isNotEmpty() } }
    val coming = items.filter { it.id !in dailyIds }.flatMap { item ->
        val list = byList[item.checklistId] ?: return@flatMap emptyList()
        day.engine.dueBetween(item, list, day.today.plusDays(1), start.plusDays(6)).let { dates ->
            val next = if (list.isRoutine || item.id in open) null else dates.firstOrNull { saved[Occurrence.idFor(item.id, it)] == null }
            dates.map { it to ItemRow(item, saved[Occurrence.idFor(item.id, it)], earlyDue = it.takeIf { it == next }) }
        }
    }.groupBy({ it.first }, { it.second }).toSortedMap()
    val days = listOf(DayGroup(day.today, dueToday)) + coming.map { (date, rows) -> DayGroup(date, rows.inLists(lists, items)) }
    val everyDay = lists.mapNotNull { list -> daily.count { it.checklistId == list.id }.takeIf { it > 0 }?.let { list to it } }
    return WeekState(start, day.today, today.overdue, today.stillOpen, days.filter { it.groups.isNotEmpty() }, everyDay, byList)
}

private fun List<ItemRow>.inLists(lists: List<Checklist>, items: List<Item>): List<ListGroup> {
    val place = items.withIndex().associate { (i, item) -> item.id to i }
    val rows = groupBy { it.item.checklistId }
    return lists.mapNotNull { list -> rows[list.id]?.let { ListGroup(list, it.sortedBy { row -> place[row.item.id] }) } }
}
