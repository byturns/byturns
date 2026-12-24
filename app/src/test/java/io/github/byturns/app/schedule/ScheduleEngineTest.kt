package io.github.byturns.app.schedule

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Outcome.DONE
import io.github.byturns.app.data.Outcome.NOT_DONE
import io.github.byturns.app.data.Outcome.OPEN
import io.github.byturns.app.data.Outcome.PAUSED
import io.github.byturns.app.data.Outcome.SKIPPED
import io.github.byturns.app.data.Pause
import io.github.byturns.app.data.RowState
import io.github.byturns.app.data.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ScheduleEngineTest {
    private val engine = ScheduleEngine()
    private val saved = Instant.EPOCH
    private val london = ZoneId.of("Europe/London")

    private fun day(text: String) = LocalDate.parse(text)
    private fun at(text: String) = LocalDateTime.parse(text)
    private fun days(vararg text: String) = text.map(LocalDate::parse)

    private val chores = Checklist(id = "c", name = "Chores", kind = ChecklistKind.RECURRING, colour = "green", position = 0, state = RowState(saved))
    private fun item(rule: String?, start: String?, time: String? = null, anyDay: Boolean = false, keep: Boolean = false) = Item(
        id = "i", checklistId = "c", text = "Item", position = 0, keepUntilDone = keep, state = RowState(saved),
        schedule = Schedule(rule, start?.let(LocalDate::parse), time?.let(LocalTime::parse), anyDay),
    )

    /** Opens the app at each time in turn, saving as the database would, and gives back the whole history. */
    private fun history(
        item: Item, vararg opened: String, list: Checklist = chores, pauses: List<Pause> = emptyList(),
        start: List<Occurrence> = emptyList(), with: ScheduleEngine = engine,
    ): List<Occurrence> {
        val rows = start.associateBy { it.id }.toMutableMap()
        for (time in opened) {
            val past = ItemHistory(rows.values.filter { it.outcome == OPEN || it.outcome == PAUSED }, rows.values.maxOfOrNull { it.dueDate })
            with.bringUpToDate(item, list, pauses, past, at(time), saved).forEach { rows[it.id] = it }
        }
        return rows.values.sortedBy { it.dueDate }
    }
    private fun List<Occurrence>.outcomes() = map { it.dueDate.toString().drop(5) to it.outcome }

    // Which days

    @Test fun firstMondayOfTheMonthAt18() {
        val schedule = Schedule("FREQ=MONTHLY;BYDAY=1MO", day("2026-12-24"), LocalTime.of(18, 0))
        assertEquals(days("2027-01-04", "2027-02-01", "2027-03-01"), engine.dueDates(schedule, day("2026-12-24"), day("2027-03-31")))
        val row = history(item("FREQ=MONTHLY;BYDAY=1MO", "2026-12-24", "18:00"), "2027-01-04T09:00").single()
        assertEquals(LocalTime.of(18, 0), row.dueTime)
    }

    @Test fun everyThreeDays() = assertEquals(
        days("2026-12-25", "2026-12-28", "2026-12-31", "2027-01-03"),
        engine.dueDates(Schedule("FREQ=DAILY;INTERVAL=3", day("2026-12-01")), day("2026-12-24"), day("2027-01-05")),
    )

    @Test fun lastFridayOfTheMonth() = assertEquals(
        days("2026-12-25", "2027-01-29", "2027-02-26"),
        engine.dueDates(Schedule("FREQ=MONTHLY;BYDAY=-1FR", day("2026-12-01")), day("2026-12-01"), day("2027-02-28")),
    )

    @Test fun yearlyOn12March() = assertEquals(
        days("2027-03-12", "2028-03-12"),
        engine.dueDates(Schedule("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12", day("2026-12-24")), day("2026-12-24"), day("2028-12-31")),
    )

    @Test fun aRuleWithACountStopsWhenItRunsOut() = assertEquals(
        days("2026-12-03"),
        engine.dueDates(Schedule("FREQ=DAILY;COUNT=3", day("2026-12-01")), day("2026-12-03"), day("2026-12-31")),
    )

    @Test fun anItemWithADateAndNoRuleIsDueOnce() = assertEquals(
        days("2026-12-24"), engine.dueDates(Schedule(null, day("2026-12-24")), day("2026-12-01"), day("2027-12-31")),
    )

    @Test fun anItemWithNoDateIsNeverDue() = assertEquals(emptyList<LocalDate>(), engine.dueDates(Schedule(), day("2026-12-01"), day("2027-12-31")))

    @Test fun anyDayThisWeekIsDueFromTheStartOfTheWeek() {
        val schedule = Schedule("FREQ=WEEKLY", day("2026-12-24"), anyDay = true)
        assertEquals(days("2026-12-21", "2026-12-28"), engine.dueDates(schedule, day("2026-12-21"), day("2027-01-03")))
        assertEquals(at("2026-12-28T03:00"), engine.periodEnd(schedule, day("2026-12-21")))
    }

    @Test fun anyDayThisMonthDoesNotSkipShortMonths() = assertEquals(
        days("2027-01-01", "2027-02-01", "2027-03-01"),
        engine.dueDates(Schedule("FREQ=MONTHLY", day("2027-01-31"), anyDay = true), day("2027-01-01"), day("2027-03-31")),
    )

    // When a period ends

    @Test fun periodsEndWithTheirDayWeekMonthOrYear() {
        fun end(rule: String, due: String) = engine.periodEnd(Schedule(rule, day("2026-01-01")), day(due))
        assertEquals(at("2026-12-25T03:00"), end("FREQ=DAILY", "2026-12-24"))
        assertEquals(at("2026-12-28T03:00"), end("FREQ=WEEKLY;BYDAY=TU", "2026-12-22"))
        assertEquals(at("2027-01-01T03:00"), end("FREQ=MONTHLY;BYDAY=1MO", "2026-12-07"))
        assertEquals(at("2027-01-01T03:00"), end("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12", "2026-03-12"))
    }

    @Test fun aPeriodEndsEarlyWhenTheNextOneIsDue() = assertEquals(
        at("2026-12-23T03:00"), engine.periodEnd(Schedule("FREQ=WEEKLY;BYDAY=MO,WE,FR", day("2026-01-01")), day("2026-12-21")),
    )

    @Test fun aRoutineItemEndsWithItsDay() = assertEquals(
        at("2026-12-22T03:00"), engine.periodEnd(Schedule("FREQ=WEEKLY;BYDAY=MO", day("2026-01-01")), day("2026-12-21"), inRoutine = true),
    )

    @Test fun aWeekStartsOnMondayUnlessChanged() {
        val weekly = Schedule("FREQ=WEEKLY;BYDAY=SA", day("2026-01-01"))
        assertEquals(at("2026-12-28T03:00"), engine.periodEnd(weekly, day("2026-12-26")))
        assertEquals(at("2026-12-27T03:00"), ScheduleEngine(DaySettings(weekStart = DayOfWeek.SUNDAY)).periodEnd(weekly, day("2026-12-26")))
    }

    // Days, clocks and time zones

    @Test fun halfPastMidnightCountsForTheDayBefore() {
        assertEquals(day("2026-12-23"), engine.dayOf(at("2026-12-24T00:30")))
        assertEquals(day("2026-12-24"), engine.dayOf(at("2026-12-24T03:00")))
        val evening = item("FREQ=DAILY", "2026-12-23", "21:00")
        val open = history(evening, "2026-12-23T22:00", "2026-12-24T00:30").single()
        assertEquals(OPEN, open.outcome)
        val ticked = engine.mark(open, evening, DONE, at("2026-12-24T00:30"), saved)
        assertEquals(day("2026-12-23"), ticked.dueDate)
        assertEquals(at("2026-12-24T00:30"), ticked.doneAt)
        assertFalse(ticked.editedLater)
    }

    /** Opens the app every 10 real minutes through both clock changes, on a phone whose day starts when the clocks move. */
    @Test fun aDayCanStartAtAnyTime() {
        val nights = ScheduleEngine(DaySettings(dayStart = LocalTime.of(14, 30)))
        assertEquals(day("2026-12-23"), nights.dayOf(at("2026-12-24T14:29")))
        assertEquals(day("2026-12-24"), nights.dayOf(at("2026-12-24T14:30")))
        assertEquals(at("2026-12-25T14:30"), nights.periodEnd(Schedule("FREQ=DAILY", day("2026-12-01")), day("2026-12-24")))
        val rows = history(item("FREQ=DAILY", "2026-12-23"), "2026-12-24T09:00", "2026-12-24T15:00", with = nights)
        assertEquals(listOf("12-23" to NOT_DONE, "12-24" to OPEN), rows.outcomes())
    }

    @Test fun periodsEndOnceWhenTheClocksChange() {
        for ((from, first) in listOf("2026-03-28T12:00:00Z" to "2026-03-28", "2026-10-24T12:00:00Z" to "2026-10-24")) {
            for (dayStart in listOf("03:00", "01:30")) {
                val here = ScheduleEngine(DaySettings(LocalTime.parse(dayStart)))
                val times = (0..240).map { Instant.parse(from).plusSeconds(600L * it).atZone(london).toLocalDateTime().toString() }
                val rows = history(item("FREQ=DAILY", first), *times.toTypedArray(), with = here)
                val dates = (0L..2L).map { day(first).plusDays(it) }.take(rows.size)
                assertEquals("day start $dayStart", dates, rows.map { it.dueDate })
                assertEquals(listOf(NOT_DONE, OPEN), rows.takeLast(2).map { it.outcome })
                assertTrue(rows.dropLast(1).all { it.outcome == NOT_DONE })
            }
        }
    }

    @Test fun timesStayTheSameInAnotherTimeZone() {
        val morning = item("FREQ=DAILY", "2026-12-22", "07:00")
        fun local(utc: String, zone: String) = Instant.parse(utc).atZone(ZoneId.of(zone)).toLocalDateTime().toString()
        val rows = history(
            morning,
            local("2026-12-22T08:00:00Z", "Europe/London"),
            local("2026-12-23T08:00:00Z", "Asia/Tokyo"),
            local("2026-12-23T20:00:00Z", "Asia/Tokyo"), // 24 Dec, 05:00
            local("2026-12-23T21:00:00Z", "America/New_York"), // back to 23 Dec, 16:00
            local("2026-12-24T13:00:00Z", "America/New_York"),
        )
        assertEquals(days("2026-12-22", "2026-12-23", "2026-12-24"), rows.map { it.dueDate })
        assertTrue(rows.all { it.dueTime == LocalTime.of(7, 0) })
        assertEquals(OPEN, rows.last().outcome)
    }

    // Filling in

    @Test fun aPhoneLeftOffForFiveDays() {
        val rows = history(item("FREQ=DAILY", "2026-12-18"), "2026-12-18T09:00", "2026-12-23T09:00")
        assertEquals(
            listOf("12-18" to NOT_DONE, "12-19" to NOT_DONE, "12-20" to NOT_DONE, "12-21" to NOT_DONE, "12-22" to NOT_DONE, "12-23" to OPEN),
            rows.outcomes(),
        )
    }

    @Test fun openingTheAppAgainChangesNothing() {
        val daily = item("FREQ=DAILY", "2026-12-18")
        val rows = history(daily, "2026-12-23T09:00")
        val again = engine.bringUpToDate(daily, chores, emptyList(), ItemHistory(rows.filter { it.outcome == OPEN }, rows.last().dueDate), at("2026-12-23T10:00"), saved)
        assertEquals(emptyList<Occurrence>(), again)
    }

    @Test fun aWeeklyItemStaysOpenUntilTheWeekEnds() {
        val tuesday = item("FREQ=WEEKLY;BYDAY=TU", "2026-12-21")
        assertEquals(listOf("12-22" to OPEN), history(tuesday, "2026-12-27T20:00").outcomes())
        assertEquals(listOf("12-22" to OPEN), history(tuesday, "2026-12-28T02:59").outcomes())
        assertEquals(listOf("12-22" to NOT_DONE), history(tuesday, "2026-12-27T20:00", "2026-12-28T03:00").outcomes())
    }

    @Test fun keepUntilDoneGoesOverdueAndStaysOpen() {
        val tax = item("FREQ=MONTHLY;BYMONTHDAY=21", "2026-12-01", keep = true)
        val today = history(tax, "2026-12-21T09:00").single()
        assertFalse(engine.isOverdue(tax, today, at("2026-12-21T23:00")))
        assertTrue(engine.isOverdue(tax, today, at("2026-12-22T09:00")))
        val nextYear = history(tax, "2026-12-21T09:00", "2027-01-15T09:00").single()
        assertEquals(OPEN, nextYear.outcome)
        val late = engine.mark(nextYear, tax, DONE, at("2027-01-15T09:00"), saved)
        assertEquals(DONE, late.outcome)
        assertFalse(late.editedLater)
        assertFalse(engine.isOverdue(tax, late, at("2027-01-15T09:00")))
    }

    @Test fun anOrdinaryItemIsNeverOverdue() {
        val tuesday = item("FREQ=WEEKLY;BYDAY=TU", "2026-12-21")
        assertFalse(engine.isOverdue(tuesday, history(tuesday, "2026-12-23T09:00").single(), at("2026-12-23T09:00")))
    }

    // Pausing

    @Test fun aTwoWeekPause() {
        val pause = Pause(checklistId = "c", from = day("2026-12-02"), to = day("2026-12-15"), state = RowState(saved))
        val rows = history(item("FREQ=DAILY", "2026-12-01"), "2026-12-01T09:00", "2026-12-17T09:00", pauses = listOf(pause))
        assertEquals(17, rows.size)
        assertEquals(NOT_DONE, rows.first().outcome)
        assertEquals(14, rows.count { it.outcome == PAUSED })
        assertEquals(listOf("12-16" to NOT_DONE, "12-17" to OPEN), rows.takeLast(2).outcomes())
    }

    @Test fun aPauseOnAnotherChecklistChangesNothing() {
        val other = Pause(checklistId = "other", from = day("2026-12-01"), state = RowState(saved))
        assertEquals(listOf("12-01" to OPEN), history(item("FREQ=DAILY", "2026-12-01"), "2026-12-01T09:00", pauses = listOf(other)).outcomes())
    }

    @Test fun resumingEarlyOpensTodayAgain() {
        val daily = item("FREQ=DAILY", "2026-12-01")
        val untilResumed = Pause(checklistId = "c", from = day("2026-12-01"), state = RowState(saved))
        val paused = history(daily, "2026-12-03T09:00", pauses = listOf(untilResumed))
        assertTrue(paused.all { it.outcome == PAUSED })
        val resumed = history(daily, "2026-12-03T10:00", pauses = listOf(untilResumed.copy(to = day("2026-12-02"))), start = paused)
        assertEquals(listOf("12-01" to PAUSED, "12-02" to PAUSED, "12-03" to OPEN), resumed.outcomes())
    }

    @Test fun aWeekThatEndsDuringAPauseIsNotHeldAgainstYou() {
        val pause = Pause(checklistId = "c", from = day("2026-12-24"), to = day("2027-01-06"), state = RowState(saved))
        val rows = history(item("FREQ=WEEKLY;BYDAY=TU", "2026-12-21"), "2026-12-22T09:00", "2026-12-28T09:00", pauses = listOf(pause))
        assertEquals(listOf("12-22" to PAUSED), rows.outcomes())
    }

    // Routines and procedures

    @Test fun routineItemsFollowTheRoutineUnlessTheyHaveTheirOwnRule() {
        val morning = chores.copy(kind = ChecklistKind.ROUTINE, schedule = Schedule("FREQ=DAILY", day("2026-12-01"), LocalTime.of(7, 0)))
        val shower = history(item(null, "2026-12-20"), "2026-12-22T09:00", list = morning)
        assertEquals(listOf("12-20" to NOT_DONE, "12-21" to NOT_DONE, "12-22" to OPEN), shower.outcomes())
        assertEquals(LocalTime.of(7, 0), shower.last().dueTime)
        val weighIn = history(item("FREQ=WEEKLY;BYDAY=MO", "2026-12-20"), "2026-12-22T09:00", list = morning)
        assertEquals(listOf("12-21" to NOT_DONE), weighIn.outcomes())
    }

    @Test fun anItemAddedLaterKeepsTheRoutinesRhythm() {
        val routine = chores.copy(kind = ChecklistKind.ROUTINE, schedule = Schedule("FREQ=DAILY;INTERVAL=2", day("2026-12-01")))
        assertEquals(listOf("12-23" to OPEN), history(item(null, "2026-12-22"), "2026-12-23T09:00", list = routine).outcomes())
    }

    @Test fun procedureItemsWaitUntilOpened() {
        val room = chores.copy(kind = ChecklistKind.PROCEDURE)
        assertEquals(emptyList<Occurrence>(), history(item("FREQ=DAILY", "2026-12-01"), "2026-12-22T09:00", list = room))
    }

    // Changing the past

    @Test fun aPastDayCanBeChanged() {
        val daily = item("FREQ=DAILY", "2026-12-22")
        val missed = history(daily, "2026-12-23T09:00").first()
        assertEquals(NOT_DONE, missed.outcome)
        val done = engine.mark(missed, daily, DONE, at("2026-12-23T09:00"), saved)
        assertEquals(DONE, done.outcome)
        assertTrue(done.editedLater)
        assertEquals(listOf("12-22" to DONE, "12-23" to OPEN), history(daily, "2026-12-23T09:00", start = listOf(done)).outcomes())
    }

    @Test fun undoingATickClearsItsTime() {
        val daily = item("FREQ=DAILY", "2026-12-23")
        val open = history(daily, "2026-12-23T09:00").single()
        val ticked = engine.mark(open, daily, DONE, at("2026-12-23T09:00"), saved)
        assertEquals(open, engine.mark(ticked, daily, OPEN, at("2026-12-23T09:01"), saved))
        assertEquals(null, engine.mark(open, daily, SKIPPED, at("2026-12-23T09:00"), saved).doneAt)
    }
}
