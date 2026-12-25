package io.github.byturns.app.remind

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.timeIn
import io.github.byturns.app.schedule.ScheduleEngine
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** One reminder: this item, for the time it is due on [due]. */
data class DueReminder(val item: Item, val list: Checklist, val due: LocalDate, val at: Instant)

/** Works out when reminders come. It knows nothing of ticks: whether one is still wanted is checked when it comes. */
class ReminderTimes(private val engine: ScheduleEngine, private val zone: ZoneId) {

    /** Null if the item has no reminder, or has one that needs a time and there is none. */
    fun at(item: Item, list: Checklist, due: LocalDate): Instant? {
        val reminder = item.reminder
        val minutes = reminder.minutesBefore
        val local = when {
            reminder.time != null -> on(due.minusDays((reminder.daysBefore ?: 0).toLong()), reminder.time)
            minutes != null -> on(due, item.timeIn(list) ?: return null).minusMinutes(minutes.toLong())
            else -> return null
        }
        return local.atZone(zone).toInstant()
    }

    /** With a day that starts at 03:00, half past midnight belongs to the night before. */
    private fun on(day: LocalDate, time: LocalTime) = (if (time < engine.settings.dayStart) day.plusDays(1) else day).atTime(time)

    /** The latest reminder after [after] and up to [upTo]. If several were missed while the phone was off, one is enough. */
    fun passed(item: Item, list: Checklist, after: Instant, upTo: Instant): DueReminder? {
        val from = dayOf(maxOf(after, upTo.minusSeconds(31L * 24 * 3600))).minusDays(1)
        return engine.dueBetween(item, list, from, dayOf(upTo).plusDays(lead(item) + 1))
            .mapNotNull { due -> at(item, list, due)?.let { DueReminder(item, list, due, it) } }
            .lastOrNull { it.at > after && it.at <= upTo }
    }

    fun next(item: Item, list: Checklist, after: Instant): Instant? {
        var due = dayOf(after).minusDays(2)
        while (true) {
            due = engine.nextDue(item, list, due) ?: return null
            val at = at(item, list, due) ?: return null
            if (at > after) return at
        }
    }

    private fun dayOf(moment: Instant) = engine.dayOf(moment.atZone(zone).toLocalDateTime())
    private fun lead(item: Item) = (item.reminder.daysBefore ?: 0).toLong() + (item.reminder.minutesBefore ?: 0) / (24 * 60)
}
