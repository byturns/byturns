package io.github.byturns.app.ui

import io.github.byturns.app.data.Schedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.LocalDate

class RepeatsTest {
    private val thursday24 = LocalDate.of(2026, 12, 24)
    private fun make(repeat: Repeat, day: LocalDate = thursday24) = Schedule().with(repeat, setOf(FRIDAY, MONDAY), Nth.of(day))

    @Test fun everyChoiceReadsBackAsItself() {
        for (repeat in Repeat.entries - Repeat.OTHER) assertEquals(repeat, make(repeat).repeat(inRoutine = repeat == Repeat.WITH_ROUTINE))
    }

    @Test fun choicesMakeStandardRules() {
        assertEquals("FREQ=WEEKLY;BYDAY=MO,FR", make(Repeat.ON_DAYS).rule)
        assertEquals("FREQ=MONTHLY;BYDAY=4TH", make(Repeat.MONTHLY).rule)
        assertEquals("FREQ=MONTHLY;BYDAY=1MO", Schedule().with(Repeat.MONTHLY, emptySet(), Nth(1, MONDAY)).rule)
        assertEquals("FREQ=MONTHLY;BYDAY=-1TH", make(Repeat.MONTHLY, LocalDate.of(2026, 12, 31)).rule)
    }

    @Test fun savingAnotherChangeKeepsTheRule() {
        val firstMonday = Schedule("FREQ=MONTHLY;BYDAY=1MO")
        assertEquals(firstMonday, firstMonday.with(firstMonday.repeat(false), firstMonday.daysOfWeek(), firstMonday.nth()!!))
        val everyThreeDays = Schedule("FREQ=DAILY;INTERVAL=3")
        assertEquals(Repeat.OTHER, everyThreeDays.repeat(false))
        assertEquals(everyThreeDays, everyThreeDays.with(Repeat.OTHER, emptySet(), Nth.of(thursday24)))
    }
}
