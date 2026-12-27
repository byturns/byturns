package io.github.byturns.app.text

import io.github.byturns.app.data.Hold
import io.github.byturns.app.data.Reminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

/** Each line of text, and what it must be read as. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TextFormatTest {
    private val today = LocalDate.of(2026, 12, 25)
    private fun read(line: String) = TextFormat.read(line, today)

    /** The line | the rule the editor makes | its time | its first day. */
    private val rules = """
        X every day | FREQ=DAILY
        X daily | FREQ=DAILY
        X every 1 day | FREQ=DAILY
        X Every Day | FREQ=DAILY
        X every day 07:00 | FREQ=DAILY | 07:00
        X every day at 7am | FREQ=DAILY | 07:00
        X every day 7:30pm | FREQ=DAILY | 19:30
        X every day 6 pm | FREQ=DAILY | 18:00
        X every day 12am | FREQ=DAILY | 00:00
        X every day 12pm | FREQ=DAILY | 12:00
        X every day 9:05 | FREQ=DAILY | 09:05
        X 18:00 every day | FREQ=DAILY | 18:00
        X at 18:00 every day | FREQ=DAILY | 18:00
        X weekdays | FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR
        X every weekday | FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR
        X every mon tue wed thu fri | FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR
        X every weekday 08:15 | FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR | 08:15
        X every mon | FREQ=WEEKLY;BYDAY=MO
        X every Monday | FREQ=WEEKLY;BYDAY=MO
        X every tues | FREQ=WEEKLY;BYDAY=TU
        X every thurs | FREQ=WEEKLY;BYDAY=TH
        X every mon, thu | FREQ=WEEKLY;BYDAY=MO,TH
        X every mon,thu | FREQ=WEEKLY;BYDAY=MO,TH
        X every mon and thu | FREQ=WEEKLY;BYDAY=MO,TH
        X every thu & mon | FREQ=WEEKLY;BYDAY=MO,TH
        X every mon, wed and fri 6pm | FREQ=WEEKLY;BYDAY=MO,WE,FR | 18:00
        X every sat sun | FREQ=WEEKLY;BYDAY=SA,SU
        X weekly on mon | FREQ=WEEKLY;BYDAY=MO
        X every week on tuesday | FREQ=WEEKLY;BYDAY=TU
        X weekly | FREQ=WEEKLY
        X every week | FREQ=WEEKLY
        X every week 10:00 | FREQ=WEEKLY | 10:00
        X monthly | FREQ=MONTHLY
        X every month | FREQ=MONTHLY
        X every 3 days | FREQ=DAILY;INTERVAL=3
        X every other day | FREQ=DAILY;INTERVAL=2
        X every 10 days 20:00 | FREQ=DAILY;INTERVAL=10 | 20:00
        X every 3 days from 2026-12-28 | FREQ=DAILY;INTERVAL=3 | | 2026-12-28
        X every 3 days from 28 Dec 2026 | FREQ=DAILY;INTERVAL=3 | | 2026-12-28
        X every 3 days from 2026-12-28 07:00 | FREQ=DAILY;INTERVAL=3 | 07:00 | 2026-12-28
        X every 3 days 07:00 from 2026-12-28 | FREQ=DAILY;INTERVAL=3 | 07:00 | 2026-12-28
        X every 2 weeks mon | FREQ=WEEKLY;INTERVAL=2;BYDAY=MO
        X every 2 weeks on mon and fri | FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,FR
        X every other week sat | FREQ=WEEKLY;INTERVAL=2;BYDAY=SA
        X every 1st mon | FREQ=MONTHLY;BYDAY=1MO
        X every 1st mon 18:00 | FREQ=MONTHLY;BYDAY=1MO | 18:00
        X every 1st monday of the month | FREQ=MONTHLY;BYDAY=1MO
        X every month on the 1st mon | FREQ=MONTHLY;BYDAY=1MO
        X monthly 1st mon | FREQ=MONTHLY;BYDAY=1MO
        X every 1st and 3rd mon | FREQ=MONTHLY;BYDAY=1MO,3MO
        X every 2nd, 4th sat, sun | FREQ=MONTHLY;BYDAY=2SA,2SU,4SA,4SU
        X every last fri | FREQ=MONTHLY;BYDAY=-1FR
        X every 1st and last fri 9am | FREQ=MONTHLY;BYDAY=1FR,-1FR | 09:00
        X every 3 months 1st sat | FREQ=MONTHLY;INTERVAL=3;BYDAY=1SA
        X every 1st | FREQ=MONTHLY;BYMONTHDAY=1
        X every 1st of the month | FREQ=MONTHLY;BYMONTHDAY=1
        X every 1st and 15th | FREQ=MONTHLY;BYMONTHDAY=1,15
        X every month on the 22nd | FREQ=MONTHLY;BYMONTHDAY=22
        X every last day | FREQ=MONTHLY;BYMONTHDAY=-1
        X every last day of the month | FREQ=MONTHLY;BYMONTHDAY=-1
        X every 15th and last day | FREQ=MONTHLY;BYMONTHDAY=15,-1
        X every 3 months 22nd | FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=22
        X every 12 mar | FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12
        X every 12th March | FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12
        X every year on 12 march | FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12
        X yearly 1 sept 08:00 | FREQ=YEARLY;BYMONTH=9;BYMONTHDAY=1 | 08:00
        X every 29 feb | FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=-1
        X once 2026-12-28 | FREQ=DAILY;COUNT=1 | | 2026-12-28
        X once on 28 december 2026 14:00 | FREQ=DAILY;COUNT=1 | 14:00 | 2026-12-28
        X once 25 dec 2026 | FREQ=DAILY;COUNT=1 | | 2026-12-25
        X 18:00 | null | 18:00
        X at 6pm | null | 18:00
        X, every mon | FREQ=WEEKLY;BYDAY=MO
        X - every mon | FREQ=WEEKLY;BYDAY=MO
        X: every mon | FREQ=WEEKLY;BYDAY=MO
        - X every mon | FREQ=WEEKLY;BYDAY=MO
        * X every mon | FREQ=WEEKLY;BYDAY=MO
        • X every mon | FREQ=WEEKLY;BYDAY=MO
        3. X every mon | FREQ=WEEKLY;BYDAY=MO
        - [ ] X every mon | FREQ=WEEKLY;BYDAY=MO
        "X" every mon | FREQ=WEEKLY;BYDAY=MO
        “X” every mon 18:00 | FREQ=WEEKLY;BYDAY=MO | 18:00
    """.trimIndent().lines()

    @Test fun repeatsMakeTheSameRulesAsTheEditor() {
        for (row in rules) {
            val cells = row.split("|").map { it.trim() }
            val read = read(cells[0])
            assertTrue("${cells[0]} -> $read", read is Line.Entry)
            read as Line.Entry
            assertEquals(cells[0], "X", read.text)
            assertEquals(cells[0], cells[1], read.schedule?.rule.toString())
            assertEquals(cells[0], cells.getOrElse(2) { "" }, read.schedule?.time?.toString().orEmpty())
            assertEquals(cells[0], cells.getOrElse(3) { "" }, read.schedule?.start?.toString().orEmpty())
            assertEquals("any day: ${cells[0]}", cells[1] == "FREQ=WEEKLY" || cells[1] == "FREQ=MONTHLY", read.schedule!!.anyDay)
        }
    }

    /** The line | why it can't be added | the part it is about. */
    private val bad = """
        Social every firts mon 18:00 | NOT_UNDERSTOOD | firts
        Social every 1st mno | NOT_UNDERSTOOD | mno
        Social every firts mon | NOT_UNDERSTOOD | firts
        Social every | NOT_UNDERSTOOD | every
        Social every mon 25:00 | NOT_UNDERSTOOD | 25:00
        Social every mon at | NOT_UNDERSTOOD | at
        Social every 0 days | NOT_UNDERSTOOD | 0
        Social every 100 days | NOT_UNDERSTOOD | 100
        Social every 3 | NOT_UNDERSTOOD | 3
        Social every 5th mon | NOT_UNDERSTOOD | 5th
        Social every 2 years 12 mar | NOT_UNDERSTOOD | years
        Social every mon until june | NOT_UNDERSTOOD | until
        Social every month 12 | NOT_UNDERSTOOD | 12
        Social every weekend | NOT_UNDERSTOOD | weekend
        Social daily at 7 | NOT_UNDERSTOOD | at
        Social weekly 7 | NOT_UNDERSTOOD | 7
        Thank every guest | NOT_UNDERSTOOD | guest
        07:00 Wake up | NOT_UNDERSTOOD | 07:00
        Social !kye | NOT_UNDERSTOOD | !kye
        Social every mon !urgent | NOT_UNDERSTOOD | !urgent
        "Social" every firts mon | NOT_UNDERSTOOD | firts
        Social 1st mon 18:00 | NEEDS_EVERY | mon
        Social monday | NEEDS_EVERY | monday
        every mon | NEEDS_NAME
        daily | NEEDS_NAME
        #social !key | NEEDS_NAME
        Social every 2 weeks | NEEDS_DAY
        Social every 2 weeks 18:00 | NEEDS_DAY
        Social every 3 months | NEEDS_DAY
        Social every last | NEEDS_DAY
        Social yearly | NEEDS_DAY
        Social every 31st | NO_SUCH_DATE
        Social every 1st and 30th | NO_SUCH_DATE
        Social every 31 apr | NO_SUCH_DATE
        Social once 2026-02-30 | NO_SUCH_DATE
        Social once 2026-12-24 | DATE_PASSED
        Social once 28 dec | NOT_UNDERSTOOD | 28
        # | NEEDS_NAME
        ## | NEEDS_NAME
        ### Deep | NOT_UNDERSTOOD | ###
        # Morning every firts mon | NOT_UNDERSTOOD | firts
        # Morning 07:00 | ROUTINE_NEEDS_DAYS
        # Morning weekly | ROUTINE_NEEDS_DAYS
        # Morning once 2026-12-28 | ROUTINE_NEEDS_DAYS
        # Morning every day !key | NOT_UNDERSTOOD | !key
        # Morning #health | NOT_UNDERSTOOD | #health
    """.trimIndent().lines()

    @Test fun aLineThatIsNotUnderstoodSaysWhichPart() {
        for (row in bad) {
            val cells = row.split("|").map { it.trim() }
            val read = read(cells[0])
            assertTrue("${cells[0]} -> $read", read is Line.Bad)
            read as Line.Bad
            assertEquals(cells[0], cells[1], read.problem.name)
            if (cells.size > 2) assertEquals(cells[0], cells[2], read.word)
            assertEquals(cells[0], cells[0].startsWith("# ") || cells[0].matches(Regex("#+.*")) && !cells[0].startsWith("#s"), read.isHeading)
        }
    }

    @Test fun namesThatOnlyLookLikeRepeatsStayNames() {
        for (name in listOf(
            "Buy milk", "Daily walk", "Weekly review", "Check the last bill", "Phone Mum once", "1st aid kit", "Read The Daily Mail", "Sunday roast", "Sunday",
            "Call room 4", "Fix issue #4", "Wow!", "Pay £20 & post it", "Read “Dune” again", "\"Dune\" by Herbert", "Everyone out", "Café – crème, 2 cups",
        )) assertEquals(name, Line.Entry(name), read(name))
        assertEquals(Line.Entry("Check every door"), read("\"Check every door\""))
        assertEquals("Check every door", (read("Check every door every mon") as Line.Entry).text)
    }

    @Test fun marksAndTags() {
        assertEquals(Line.Entry("Social", isKey = true, keep = true, tags = listOf("friends", "fun")), read("Social #Friends #fun !key !keep"))
        val social = read("Social #social every 1st mon 18:00 !key") as Line.Entry
        assertEquals(listOf("Social", listOf("social"), true, "FREQ=MONTHLY;BYDAY=1MO"), listOf(social.text, social.tags, social.isKey, social.schedule?.rule))
        assertEquals(listOf("social"), (read("\"Call every one\" every mon #social") as Line.Entry).tags)
    }

    @Test fun reminders() {
        fun reminder(mark: String) = (read("X every day 18:00 $mark") as Line.Entry).reminder
        assertEquals(Reminder(minutesBefore = 0), reminder("!remind"))
        assertEquals(Reminder(minutesBefore = 30), reminder("!remind-30m"))
        assertEquals(Reminder(minutesBefore = 120), reminder("!Remind-2h"))
        assertEquals(Reminder(daysBefore = 0, time = LocalTime.of(8, 0)), reminder("!remind-08:00 !key #tag"))
        assertEquals(Reminder(daysBefore = 1, time = LocalTime.of(19, 0)), reminder("!remind-1d-19:00"))
        for (bad in listOf("!remind-", "!remind-soon", "!remind-1d", "!remind-25:00", "!remind-31d-19:00", "!remind-1441m", "!reminder")) {
            assertEquals(bad, Line.Bad(Problem.NOT_UNDERSTOOD, bad), read("X every day 18:00 $bad"))
        }
        assertTrue(read("# Morning every day !remind") is Line.Bad)
    }

    @Test fun holds() {
        fun hold(mark: String) = (read("Calves $mark") as Line.Entry).hold
        assertEquals(Hold(60), hold("!hold-60s"))
        assertEquals(Hold(60), hold("!hold-1m #legs !key"))
        assertEquals(Hold(45, 2), hold("!Hold-2x45s"))
        assertEquals(Hold(45), hold("!hold-1x45s"))
        for (bad in listOf("!hold", "!hold-60", "!hold-0s", "!hold-61m", "!hold-21x5s", "!hold-0x5s", "!hold-2x")) {
            assertEquals(bad, Line.Bad(Problem.NOT_UNDERSTOOD, bad), read("Calves $bad"))
        }
        assertTrue(read("# Stretching !hold-60s !procedure") is Line.Bad)
    }

    @Test fun headingsNotesAndComments() {
        assertEquals(Line.ListName("Chores", null), read("# Chores"))
        assertEquals(Line.ListName("Weekly clean", null), read("# Weekly clean"))
        assertEquals(Line.ListName("Sunday", null), read("# Sunday"))
        assertEquals("FREQ=DAILY", (read("# Morning every day 07:00") as Line.ListName).schedule?.rule)
        assertEquals(Line.SectionName("Every room"), read("## Every room"))
        assertEquals(Line.Note("Under the sink"), read("> Under the sink"))
        assertEquals(Line.Blank, read("  "))
        assertEquals(Line.Blank, read("// Made by hand"))
    }

    @Test fun theTableIsLongEnough() = assertTrue(rules.size + bad.size >= 100)
}
