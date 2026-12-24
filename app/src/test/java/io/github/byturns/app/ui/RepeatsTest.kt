package io.github.byturns.app.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.schedule.ScheduleEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RepeatsTest {
    private val before = Locale.getDefault()
    @Before fun british() = Locale.setDefault(Locale.UK)
    @After fun back() = Locale.setDefault(before)

    private fun check(pattern: Pattern, rule: String?, words: String, inRoutine: Boolean = false, time: String? = null) {
        val made = Schedule(start = LocalDate.of(2026, 12, 28), time = time?.let(LocalTime::parse)).with(pattern)
        assertEquals(rule, made.rule)
        assertEquals("$rule reads back as itself", pattern, made.pattern(inRoutine))
        assertEquals(words, made.inWords(ApplicationProvider.getApplicationContext<Context>().resources, inRoutine))
    }

    @Test fun everyChoiceMakesItsRuleAndReadsBack() {
        check(Pattern(Repeat.WITH_ROUTINE), null, "With the routine", inRoutine = true)
        check(Pattern(Repeat.DAILY), "FREQ=DAILY", "Every day")
        check(Pattern(Repeat.WEEKDAYS), "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", "Every weekday")
        check(Pattern(Repeat.ON_DAYS, days = setOf(FRIDAY, MONDAY)), "FREQ=WEEKLY;BYDAY=MO,FR", "Every Monday and Friday")
        check(Pattern(Repeat.ON_DAYS, 2, setOf(MONDAY)), "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO", "Every 2 weeks on Monday")
        check(Pattern(Repeat.EVERY_DAYS, 3), "FREQ=DAILY;INTERVAL=3", "Every 3 days")
        check(Pattern(Repeat.ANY_DAY), "FREQ=WEEKLY", "Once a week, any day")
        check(Pattern(Repeat.ANY_DAY_MONTH), "FREQ=MONTHLY", "Once a month, any day")
        check(Pattern(Repeat.MONTHLY, days = setOf(MONDAY), weeks = setOf(1)), "FREQ=MONTHLY;BYDAY=1MO", "Every month on the first Monday at 18:00", time = "18:00")
        check(Pattern(Repeat.MONTHLY, days = setOf(FRIDAY), weeks = setOf(LAST)), "FREQ=MONTHLY;BYDAY=-1FR", "Every month on the last Friday")
        check(Pattern(Repeat.MONTHLY, days = setOf(MONDAY), weeks = setOf(3, 1)), "FREQ=MONTHLY;BYDAY=1MO,3MO", "Every month on the first and third Monday")
        check(Pattern(Repeat.MONTHLY, days = setOf(SUNDAY, SATURDAY), weeks = setOf(2, 4)), "FREQ=MONTHLY;BYDAY=2SA,2SU,4SA,4SU", "Every month on the second and fourth Saturday and Sunday")
        check(Pattern(Repeat.MONTH_DATES, dates = setOf(LAST, 15, 1)), "FREQ=MONTHLY;BYMONTHDAY=1,15,-1", "Every month on the 1st, 15th and last day")
        check(Pattern(Repeat.MONTH_DATES, 3, dates = setOf(22)), "FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=22", "Every 3 months on the 22nd")
        check(Pattern(Repeat.YEARLY, yearly = MonthDay.of(3, 12)), "FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12", "Every year on 12 March")
        check(Pattern(Repeat.YEARLY, yearly = MonthDay.of(2, 29)), "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=-1", "Every year on 29 February")
        check(Pattern(Repeat.ONCE), "FREQ=DAILY;COUNT=1", "Once, on Mon 28 Dec")
        check(Pattern(Repeat.ONCE), "FREQ=DAILY;COUNT=1", "Once, on Mon 28 Dec", inRoutine = true)
    }

    @Test fun aRuleTheEditorCannotShowIsKept() {
        for (rule in listOf("FREQ=MONTHLY;BYDAY=1MO,2FR", "FREQ=MONTHLY;BYMONTHDAY=31", "FREQ=DAILY;COUNT=3", "FREQ=WEEKLY", "FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30")) {
            val schedule = Schedule(rule)
            assertEquals(rule, Repeat.OTHER, schedule.pattern(false).repeat)
            assertEquals(schedule, schedule.with(schedule.pattern(false)))
        }
    }

    @Test fun savingWithoutTouchingTheRepeatKeepsIt() {
        val today = LocalDate.of(2026, 12, 24)
        val old = LocalDate.of(2026, 12, 1)
        for ((schedule, inRoutine) in listOf(Schedule(null, old) to true, Schedule("FREQ=DAILY;INTERVAL=3", old) to false, Schedule("FREQ=MONTHLY;BYMONTHDAY=31", old) to false)) {
            assertEquals(schedule, ScheduleForm(schedule, inRoutine).applyTo(schedule, inRoutine, today))
        }
        // A new repeat never starts in the past.
        val changed = ScheduleForm(Schedule("FREQ=DAILY", old), false).apply { choose(Repeat.EVERY_DAYS, today) }
        assertEquals(Schedule("FREQ=DAILY;INTERVAL=2", today), changed.applyTo(Schedule("FREQ=DAILY", old), false, today))
    }

    @Test fun theEngineAgreesWithTheWords() {
        fun due(pattern: Pattern, from: String, to: String, start: String = from) =
            ScheduleEngine().dueDates(Schedule(start = LocalDate.parse(start)).with(pattern), LocalDate.parse(from), LocalDate.parse(to)).map { it.toString() }
        assertEquals(listOf("2027-01-04", "2027-01-18", "2027-02-01", "2027-02-15"), due(Pattern(Repeat.MONTHLY, days = setOf(MONDAY), weeks = setOf(1, 3)), "2026-12-24", "2027-02-28"))
        // August 2027 starts on a Sunday, so its 2nd Sunday comes before its 2nd Saturday.
        assertEquals(listOf("2027-08-08", "2027-08-14", "2027-08-22", "2027-08-28"), due(Pattern(Repeat.MONTHLY, days = setOf(SATURDAY, SUNDAY), weeks = setOf(2, 4)), "2027-08-01", "2027-08-31"))
        assertEquals(listOf("2027-01-31", "2027-02-28", "2027-03-31"), due(Pattern(Repeat.MONTH_DATES, dates = setOf(LAST)), "2027-01-01", "2027-03-31"))
        assertEquals(listOf("2027-02-28", "2028-02-29"), due(Pattern(Repeat.YEARLY, yearly = MonthDay.of(2, 29)), "2026-12-24", "2028-12-31"))
        assertEquals(listOf("2027-01-04", "2027-01-18"), due(Pattern(Repeat.ON_DAYS, 2, setOf(MONDAY)), "2027-01-01", "2027-01-31", start = "2026-12-24"))
        assertEquals(listOf("2026-12-28"), due(Pattern(Repeat.ONCE), "2026-12-24", "2027-12-31", start = "2026-12-28"))
    }
}
