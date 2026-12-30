package io.github.byturns.app.ui

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Pause
import java.time.LocalDate
import java.time.YearMonth

/** What Month and Year show. Worked out here, away from the screens, so it can be tested on any date. */

/** How often an item comes round. Month leaves out what is [OFTEN], and Year what is [MONTHLY] too, so that rare things stand out. */
enum class HowOften { OFTEN, MONTHLY, RARE }

/** One line to look at. @property until for an item that can be done on any day, the last one. */
data class ComingRow(val row: ItemRow, val list: Checklist, val day: LocalDate, val until: LocalDate? = null)

/**
 * @property open can be done now: on any day, or due earlier and still open. What was ticked today stays here.
 * @property coming due later this month.
 * @property earlier this month's that have an answer, those done ahead of their day too.
 * @property often how many items of each checklist are due every day or week.
 */
data class MonthState(
    val month: YearMonth, val today: LocalDate, val overdue: List<ComingRow>, val open: List<ComingRow>, val dueToday: List<ComingRow>,
    val coming: List<ComingRow>, val earlier: List<ComingRow>, val often: List<Pair<Checklist, Int>>, val hasLists: Boolean,
    val paused: List<Pair<Checklist, Pause>> = emptyList(),
)

/** @property months this one and the next 11, those with something in them. @property monthly what comes round every month or so. */
data class YearState(
    val now: YearMonth, val months: List<Pair<YearMonth, List<ComingRow>>>, val monthly: List<ComingRow>, val often: List<Pair<Checklist, Int>>, val hasLists: Boolean,
)

fun howOften(day: Day, item: Item, list: Checklist): HowOften {
    val gap = day.engine.daysBetween(item, list) ?: return HowOften.RARE
    return if (gap <= 7) HowOften.OFTEN else if (gap <= 31) HowOften.MONTHLY else HowOften.RARE
}

/** Items that can come up, each with its checklist. Steps only come up through the item that opens them. */
private fun scheduled(lists: List<Checklist>, items: List<Item>): List<Pair<Item, Checklist>> {
    val byId = lists.filter { !it.isProcedure }.associateBy { it.id }
    val order = lists.withIndex().associate { (i, list) -> list.id to i }
    return items.mapNotNull { item -> byId[item.checklistId]?.let { item to it } }.sortedBy { order[it.second.id] }
}

/** @param end the last day the view covers. A list paused until after it has nothing to show. */
private fun oftenIn(day: Day, end: LocalDate, lists: List<Checklist>, all: List<Pair<Item, Checklist>>): List<Pair<Checklist, Int>> {
    val counts = all.filter { (item, list) -> howOften(day, item, list) == HowOften.OFTEN }.groupingBy { it.second.id }.eachCount()
    return lists.filter { !day.pauses.covers(it.id, day.today, end) }.mapNotNull { list -> counts[list.id]?.let { list to it } }
}

private fun coming(day: Day, item: Item, list: Checklist, due: LocalDate, opens: Opens) = ComingRow(
    opens.with(ItemRow(item, null)), list, due, if (item.schedule.anyDay) day.engine.periodEnd(item.schedule, due, list.isRoutine).toLocalDate().minusDays(1) else null,
)

/** @param rows what is open, and everything due or done since this month began. */
fun monthState(day: Day, lists: List<Checklist>, items: List<Item>, rows: List<Occurrence>, progress: Map<String, Int> = emptyMap()): MonthState {
    val month = YearMonth.from(day.today)
    val nextMonth = day.engine.dayStart(month.plusMonths(1).atDay(1))
    val dayStart = day.engine.dayStart(day.today)
    val opens = Opens(lists, items, progress)
    val byItem = rows.groupBy { it.itemId }
    val all = scheduled(lists, items)
    val overdue = mutableListOf<ComingRow>()
    val open = mutableListOf<ComingRow>()
    val dueToday = mutableListOf<ComingRow>()
    val coming = mutableListOf<ComingRow>()
    val earlier = mutableListOf<ComingRow>()
    for ((item, list) in all) {
        if (howOften(day, item, list) == HowOften.OFTEN) continue
        val its = byItem[item.id].orEmpty()
        for (row in its) {
            val late = day.engine.isOverdue(item, row, day.now)
            val until = row.periodEnd.toLocalDate().minusDays(1).takeIf { item.schedule.anyDay }
            val line = ComingRow(opens.with(ItemRow(item, row, late)), list, row.dueDate, until)
            when {
                row.outcome == Outcome.PAUSED -> {}
                late -> overdue += line
                row.dueDate == day.today && !item.schedule.anyDay && row.outcome != Outcome.SKIPPED -> dueToday += line
                // One that stays open for longer, such as a yearly one, comes back in the last month it can be done.
                row.outcome == Outcome.OPEN -> if (row.dueDate >= month.atDay(1) || row.periodEnd <= nextMonth) open += line
                // Ticked or marked not done today, it stays where it was.
                row.dueDate <= day.today && row.doneAt != null && row.doneAt >= dayStart -> open += line
                row.outcome == Outcome.NOT_DONE && row.state.changedAt >= day.startedAt && (row.periodEnd > dayStart || item.keepUntilDone) -> open += line
                else -> earlier += line
            }
        }
        val saved = its.map { it.dueDate }.toSet()
        for (due in day.dueBetween(item, list, day.today.plusDays(1), month.atEndOfMonth())) if (due !in saved) coming += coming(day, item, list, due, opens)
    }
    return MonthState(
        month, day.today, overdue.sortedBy { it.day }, open, dueToday, coming.sortedBy { it.day },
        earlier.sortedBy { it.row.occurrence!!.doneAt?.toLocalDate() ?: it.day }, oftenIn(day, month.atEndOfMonth(), lists, all), lists.isNotEmpty(), day.paused(lists),
    )
}

/**
 * The 12 months from now, rather than what is left of this year, which in December would be next to nothing.
 *
 * @param rows what is open, and what was done ahead of its day.
 */
fun yearState(day: Day, lists: List<Checklist>, items: List<Item>, rows: List<Occurrence>): YearState {
    val month = YearMonth.from(day.today)
    val end = month.plusMonths(11).atEndOfMonth()
    val opens = Opens(lists, items)
    val byItem = rows.groupBy { it.itemId }
    val all = scheduled(lists, items)
    val rare = all.filter { (item, list) -> howOften(day, item, list) == HowOften.RARE }.flatMap { (item, list) ->
        val its = byItem[item.id].orEmpty()
        val saved = its.map { it.dueDate }.toSet()
        // Something open can be done now, whenever it was due.
        val now = its.filter { it.outcome == Outcome.OPEN }.map { row ->
            month to ComingRow(opens.with(ItemRow(item, row, day.engine.isOverdue(item, row, day.now))), list, row.dueDate, row.periodEnd.toLocalDate().minusDays(1).takeIf { item.schedule.anyDay })
        }
        now + day.dueBetween(item, list, day.today.plusDays(1), end).filter { it !in saved }
            .map { YearMonth.from(it) to coming(day, item, list, it, opens) }
    }
    val monthly = all.filter { (item, list) -> howOften(day, item, list) == HowOften.MONTHLY && !day.pauses.covers(list.id, day.today, end) }.map { (item, list) -> ComingRow(opens.with(ItemRow(item, null)), list, day.today) }
    return YearState(
        month,
        rare.groupBy({ it.first }, { it.second }).toSortedMap().map { (month, its) -> month to its.sortedBy { it.day } },
        monthly, oftenIn(day, end, lists, all), lists.isNotEmpty(),
    )
}
