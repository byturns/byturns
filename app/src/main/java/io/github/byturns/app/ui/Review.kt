package io.github.byturns.app.ui

import io.github.byturns.app.data.Answer
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.timeIn
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/** How far back Review looks. Today is the last day of it. */
enum class Span {
    WEEKS_4, MONTHS_12;

    fun first(today: LocalDate): LocalDate = if (this == WEEKS_4) today.minusDays(27) else today.minusMonths(12).plusDays(1)
}

/** How often something was done, and what that rests on. Skipped times are told, not counted. */
data class Rate(val done: Int, val missed: Int, val skipped: Int) {
    val total get() = done + missed
    val percent get() = if (total == 0) 0 else (100.0 * done / total).roundToInt()

    /** Under this many times, a percentage says more than is known. */
    val isFew get() = total < 8

    companion object {
        fun of(outcomes: Iterable<Outcome>) = Rate(outcomes.count { it == Outcome.DONE }, outcomes.count { it == Outcome.NOT_DONE }, outcomes.count { it == Outcome.SKIPPED })
    }
}

data class ItemRate(val item: Item, val list: Checklist, val rate: Rate)

/** @property since the first day with an answer, if that is later than the first day looked at. */
data class ReviewState(val span: Span, val since: LocalDate?, val items: List<ItemRate>, val lists: List<Pair<Checklist, Rate>>) {
    val key get() = items.filter { it.item.isKey }
}

fun reviewState(day: Day, lists: List<Checklist>, items: List<Item>, answers: List<Answer>, span: Span): ReviewState {
    val from = span.first(day.today)
    val counted = answers.filter { it.dueDate in from..day.today }
    val byItem = counted.groupBy({ it.itemId }, { it.outcome })
    val itsItems = items.groupBy { it.checklistId }
    // A procedure isn't due by itself. Its steps are under the item that opens it.
    val shown = lists.filter { !it.isProcedure && it.id in itsItems }
    return ReviewState(
        span, counted.minOfOrNull { it.dueDate }?.takeIf { it > from },
        shown.flatMap { list -> itsItems.getValue(list.id).map { ItemRate(it, list, Rate.of(byItem[it.id].orEmpty())) } },
        shown.map { list -> list to Rate.of(itsItems.getValue(list.id).flatMap { byItem[it.id].orEmpty() }) },
    )
}

/**
 * One item in full.
 *
 * @property usual the middle one of the times it was ticked, for an item with a set time.
 * @property weekdays in the user's order. Empty for an item that isn't due on most days, as it would say nothing.
 * @property steps by procedure, the times that procedure was done.
 */
data class ItemReview(
    val item: Item, val list: Checklist, val span: Span, val rate: Rate, val setTime: LocalTime?, val usual: LocalTime?,
    val weekdays: List<Pair<DayOfWeek, Rate>>, val steps: List<Pair<Checklist, List<ItemRate>>>,
)

/** @param procedures those it opens: one, or everyone in its rotation. */
fun itemReview(day: Day, item: Item, list: Checklist, rows: List<Occurrence>, procedures: List<Checklist>, items: List<Item>, stepAnswers: List<Answer>, span: Span): ItemReview {
    val days = span.first(day.today)..day.today
    val counted = rows.filter { it.dueDate in days && (it.outcome == Outcome.DONE || it.outcome == Outcome.NOT_DONE || it.outcome == Outcome.SKIPPED) }
    val byWeekday = counted.groupBy({ it.dueDate.dayOfWeek }, { it.outcome }).mapValues { Rate.of(it.value) }.filterValues { it.total > 0 }
    val steps = stepAnswers.filter { it.dueDate in days }.groupBy({ it.itemId }, { it.outcome })
    val setTime = item.timeIn(list)
    return ItemReview(
        item, list, span, Rate.of(counted.map { it.outcome }), setTime, if (setTime == null) null else usualTime(day, counted),
        if (item.schedule.anyDay || byWeekday.size < 5) emptyList() else (0L..6L).map { day.engine.settings.weekStart.plus(it) }.mapNotNull { d -> byWeekday[d]?.let { d to it } },
        procedures.map { procedure -> procedure to items.filter { it.checklistId == procedure.id && it.id in steps }.map { ItemRate(it, procedure, Rate.of(steps.getValue(it.id))) } }.filter { it.second.isNotEmpty() },
    )
}

/** Only ticks made on the day itself say when it is done. Counted from the start of the day, so 00:30 is late, not early. */
private fun usualTime(day: Day, rows: List<Occurrence>): LocalTime? {
    val minutes = rows.filter { it.outcome == Outcome.DONE && !it.editedLater }
        .mapNotNull { row -> row.doneAt?.takeIf { day.engine.dayOf(it) == row.dueDate }?.let { Duration.between(day.engine.dayStart(row.dueDate), it).toMinutes() } }.sorted()
    if (minutes.size < 5) return null
    return day.engine.dayStart(day.today).plusMinutes(minutes[minutes.size / 2]).toLocalTime()
}

/** An item that keeps slipping. @property times in a row. */
data class Slip(val item: Item, val list: Checklist, val times: Int, val why: Why) {
    enum class Why { SKIPPED, NOT_DONE, KEY_NOT_DONE }
}

/**
 * What needs a decision: not done or skipped 4 times running, or a key item not done twice running. For those two, a skip
 * neither counts nor breaks the run.
 *
 * @param slips what each item was not done or skipped for since it was last done.
 */
fun needsReview(lists: List<Checklist>, items: List<Item>, slips: List<Answer>): List<Slip> {
    val byId = lists.filter { !it.isProcedure }.associateBy { it.id }
    val order = lists.withIndex().associate { it.value.id to it.index }
    val its = slips.groupBy { it.itemId }
    return items.mapNotNull { item ->
        val list = byId[item.checklistId] ?: return@mapNotNull null
        val since = its[item.id].orEmpty().filter { item.reviewedOn == null || it.dueDate > item.reviewedOn }.map { it.outcome }
        val missed = since.count { it == Outcome.NOT_DONE }
        when {
            since.size >= 4 -> Slip(item, list, since.size, if (missed == 0) Slip.Why.SKIPPED else Slip.Why.NOT_DONE)
            item.isKey && missed >= 2 -> Slip(item, list, missed, Slip.Why.KEY_NOT_DONE)
            else -> null
        }
    }.sortedWith(compareBy({ !it.item.isKey }, { order[it.list.id] }))
}
