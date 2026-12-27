package io.github.byturns.app.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.Store
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** The app is opened once in December, when everything is made, then on a Monday: 4 January 2027, the first of the month. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimeViewsTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2026-12-14T10:00Z[Europe/London]")
    private val store = Store(db) { now }

    @After fun close() = db.close()

    private suspend fun list(id: String, kind: ChecklistKind = ChecklistKind.RECURRING, schedule: Schedule = Schedule()) =
        store.saveChecklist(Checklist(id, name = id, kind = kind, colour = "green", position = 0, schedule = schedule, state = unsaved))

    private suspend fun item(id: String, rule: String?, list: String = "chores", time: String? = null, anyDay: Boolean = false, keep: Boolean = false, start: String? = null) =
        store.saveItem(Item(id, list, text = id, position = 0, schedule = Schedule(rule, start?.let(LocalDate::parse), time?.let(LocalTime::parse), anyDay), keepUntilDone = keep, state = unsaved))

    private suspend fun make() {
        list("morning", ChecklistKind.ROUTINE, Schedule("FREQ=DAILY", time = LocalTime.of(7, 0)))
        list("chores")
        item("shower", null, "morning")
        item("weigh in", "FREQ=WEEKLY;BYDAY=TH", "morning")
        item("social", "FREQ=MONTHLY;BYDAY=1MO", time = "18:00")
        item("backup", "FREQ=WEEKLY", anyDay = true)
        item("council tax", "FREQ=MONTHLY;BYMONTHDAY=1", keep = true)
        item("bins", "FREQ=WEEKLY;BYDAY=TU")
        item("fridge", "FREQ=MONTHLY", anyDay = true)
        item("birthday", "FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=12")
        item("parcel", "FREQ=DAILY;COUNT=1", start = "2027-01-10")
    }

    private suspend fun open(at: String): Pair<TodayState, WeekState> {
        now = ZonedDateTime.parse("$at[Europe/London]")
        store.bringUpToDate()
        val engine = store.keeper.engine()
        val date = engine.dayOf(now.toLocalDateTime())
        val day = Day(engine, date, now.toLocalDateTime())
        val lists = store.lists.watchChecklists().first()
        val items = store.lists.watchItems().first()
        val rows = store.history.watchToday(date, engine.dayStart(date), engine.dayStart(date).atZone(now.zone).toInstant()).first()
        val today = todayState(day, lists, items, rows)
        return today to weekState(day, lists, items, rows, today)
    }

    private fun List<ListGroup>.names() = flatMap { group -> group.rows.map { it.item.id } }
    private suspend fun tick(id: String) = store.mark(store.history.forItem(id).last { it.outcome == Outcome.OPEN }.id, Outcome.DONE)

    @Test fun todayOnTheTestMonday() = runTest {
        make()
        val (today) = open("2027-01-04T10:00Z")
        assertEquals(listOf("council tax"), today.overdue.map { it.item.id })
        assertEquals(listOf("shower", "social"), today.due.names())
        assertEquals(LocalTime.of(18, 0), today.due.last().rows.single().occurrence!!.dueTime)
        // The fridge is open all month, so it waits for This month.
        assertEquals(listOf("backup"), today.stillOpen.names())
    }

    @Test fun thisWeekOnTheTestMonday() = runTest {
        make()
        val (_, week) = open("2027-01-04T10:00Z")
        assertEquals(LocalDate.parse("2027-01-04") to LocalDate.parse("2027-01-10"), week.start to week.end)
        assertEquals(listOf("council tax"), week.overdue.map { it.item.id })
        assertEquals(listOf("backup"), week.stillOpen.names())
        assertEquals(
            listOf("2027-01-04" to listOf("social"), "2027-01-05" to listOf("bins"), "2027-01-07" to listOf("weigh in"), "2027-01-10" to listOf("parcel")),
            week.days.map { it.day.toString() to it.groups.names() },
        )
        assertEquals(listOf("morning" to 1), week.everyDay.map { it.first.id to it.second })
    }

    @Test fun whatIsLeftFromEarlierInTheWeekStaysUntilItEnds() = runTest {
        make()
        open("2027-01-04T10:00Z")
        val (friday, week) = open("2027-01-08T10:00Z")
        // The social was due on the first Monday, and stays open until the month ends.
        assertEquals(listOf("social", "backup", "bins"), friday.stillOpen.names())
        assertEquals(listOf("shower"), friday.due.names())
        assertEquals(friday.stillOpen, week.stillOpen)
        assertEquals(listOf("2027-01-10"), week.days.map { it.day.toString() })
        val (nextMonday) = open("2027-01-11T10:00Z")
        assertEquals(listOf("backup"), nextMonday.stillOpen.names())
    }

    @Test fun whatIsMarkedNotDoneStaysInGreyUntilTheDayEnds() = runTest {
        make()
        // A Wednesday. The backup was due on any day from Monday, and the council tax is overdue.
        open("2027-01-06T10:00Z")
        for (id in listOf("backup", "council tax")) store.mark(store.history.forItem(id).last().id, Outcome.NOT_DONE)
        val (today, week) = open("2027-01-06T11:00Z")
        val rows = today.stillOpen.flatMap { it.rows }.associateBy { it.item.id }
        assertEquals(setOf("social", "council tax", "backup", "bins"), rows.keys)
        assertTrue(rows.getValue("backup").isNotDone && rows.getValue("council tax").isNotDone)
        assertEquals(today.stillOpen, week.stillOpen)
        assertEquals(emptyList<ItemRow>(), today.overdue)
        assertEquals(setOf("social", "bins"), open("2027-01-07T10:00Z").first.stillOpen.names().toSet())
    }

    @Test fun whatRanOutOfTimeOvernightIsNotShown() = runTest {
        make()
        open("2027-01-08T10:00Z")
        // The bins were left blank, and their week ended this morning.
        val (monday) = open("2027-01-11T10:00Z")
        assertEquals(Outcome.NOT_DONE, store.history.forItem("bins").last().outcome)
        assertEquals(listOf("backup"), monday.stillOpen.names())
        assertEquals(listOf("shower"), monday.due.names())
    }

    @Test fun aMonthlyItemComesBackInItsLastWeek() = runTest {
        make()
        assertFalse("fridge" in open("2027-01-22T10:00Z").first.stillOpen.names())
        // January ends on a Sunday.
        assertTrue("fridge" in open("2027-01-25T10:00Z").first.stillOpen.names())
    }

    @Test fun doneItemsShowOnTheDayTheyWereDone() = runTest {
        make()
        open("2027-01-04T10:00Z")
        tick("backup"); tick("shower")
        val (monday) = open("2027-01-04T11:00Z")
        assertEquals(listOf(true), monday.stillOpen.flatMap { it.rows }.map { it.isDone })
        assertEquals(1, monday.due.first().done)
        val (tuesday, week) = open("2027-01-05T10:00Z")
        assertEquals(listOf("social"), tuesday.stillOpen.names())
        assertEquals(listOf("shower", "bins"), tuesday.due.names())
        assertEquals(listOf("2027-01-05", "2027-01-07", "2027-01-10"), week.days.map { it.day.toString() })
    }

    @Test fun collapsingIsRememberedAndNeverHidesWhatIsOverdue() = runTest {
        make()
        val (today, week) = open("2027-01-04T10:00Z")
        assertEquals(setOf("morning", "chores"), today.shownLists)
        assertEquals(
            setOf("any/chores", "2027-01-04/chores", "2027-01-05/chores", "2027-01-07/morning", "2027-01-10/chores"), week.shownLists,
        )
        suspend fun toggle(vararg ids: String) = store.changeSetting("collapsed_today") { it.toggled(ids.toSet()) }
        suspend fun collapsed() = store.lists.setting("collapsed_today").asCollapsed()
        toggle("chores")
        assertEquals(setOf("chores"), collapsed())
        // "Collapse all" with one collapsed already collapses the rest, then expands them all.
        toggle("morning", "chores")
        assertEquals(setOf("morning", "chores"), collapsed())
        toggle("morning", "chores")
        assertEquals(emptySet<String>(), collapsed())
        assertEquals(listOf("council tax"), open("2027-01-04T11:00Z").first.overdue.map { it.item.id })
    }

    private fun WeekState.row(id: String, day: String) = days.first { it.day.toString() == day }.groups.flatMap { it.rows }.first { it.item.id == id }
    private suspend fun saved(id: String) = store.history.forItem(id).map { it.dueDate.toString() to it.outcome }

    @Test fun onlyTheNextOneCanBeTickedEarly() = runTest {
        make()
        item("plants", "FREQ=WEEKLY;BYDAY=MO,WE,FR")
        suspend fun early() = open("2027-01-04T10:00Z").second.let { week -> listOf("2027-01-06", "2027-01-08").map { week.row("plants", it).earlyDue != null } }
        // Monday's comes first.
        assertEquals(listOf(false, false), early())
        tick("plants")
        assertEquals(listOf(true, false), early())
        store.markEarly("plants", LocalDate.parse("2027-01-06"))
        assertEquals(listOf(false, true), early())
        val (today, week) = open("2027-01-04T10:01Z")
        assertTrue(week.row("plants", "2027-01-06").isDone)
        // A routine is done on its day.
        assertFalse(week.row("weigh in", "2027-01-07").canTick)
        // Done today, but it belongs to Wednesday.
        assertEquals(1, today.due.names().count { it == "plants" })
        assertFalse("plants" in today.stillOpen.names())
    }

    @Test fun anEarlyTickLeavesTheScheduleAlone() = runTest {
        make()
        open("2027-01-04T10:00Z")
        store.markEarly("bins", LocalDate.parse("2027-01-05"))
        val (tuesday) = open("2027-01-05T10:00Z")
        val bins = tuesday.due.flatMap { it.rows }.first { it.item.id == "bins" }
        assertTrue(bins.isDone)
        assertEquals("2027-01-04", bins.occurrence!!.doneAt!!.toLocalDate().toString())
        open("2027-01-12T10:00Z")
        assertEquals(listOf("2027-01-05" to Outcome.DONE, "2027-01-12" to Outcome.OPEN), saved("bins").takeLast(2))
    }

    @Test fun untickingEarlyMakesItDueAgainOnItsDay() = runTest {
        make()
        open("2027-01-04T10:00Z")
        store.markEarly("bins", LocalDate.parse("2027-01-05"))
        store.mark(store.history.forItem("bins").last().id, Outcome.OPEN)
        val (monday, week) = open("2027-01-04T10:01Z")
        assertFalse("bins" in monday.stillOpen.names())
        assertEquals(LocalDate.parse("2027-01-05"), week.row("bins", "2027-01-05").earlyDue)
        open("2027-01-05T10:00Z")
        assertEquals("2027-01-05" to Outcome.OPEN, saved("bins").last())
    }

    @Test fun anEarlyTickCanBeUndoneAndRedone() = runTest {
        make()
        open("2027-01-04T10:00Z")
        val before = saved("bins")
        store.markEarly("bins", LocalDate.parse("2027-01-05"))
        store.undo()
        assertEquals(before, saved("bins"))
        store.redo()
        assertEquals(before + ("2027-01-05" to Outcome.DONE), saved("bins"))
        store.undo()
        open("2027-01-05T10:00Z")
        assertEquals("2027-01-05" to Outcome.OPEN, saved("bins").last())
    }

    @Test fun aNewRepeatAfterAnEarlyTickSkipsNoDays() = runTest {
        make()
        item("post", "FREQ=WEEKLY;BYDAY=FR")
        open("2027-01-04T10:00Z")
        store.markEarly("post", LocalDate.parse("2027-01-08"))
        store.saveItem(store.lists.item("post")!!.let { it.copy(schedule = it.schedule.copy(rule = "FREQ=DAILY")) })
        open("2027-01-09T10:00Z")
        val days = saved("post").filter { it.first >= "2027-01-04" }
        assertEquals((4..9).map { "2027-01-0$it" }, days.map { it.first })
        assertEquals(Outcome.DONE, days.first { it.first == "2027-01-08" }.second)
    }

    @Test fun thePromptIsTheFirstLineOfTheNote() = runTest {
        list("chores"); item("bins", "FREQ=DAILY")
        val bins = store.lists.item("bins")!!
        assertEquals("Use the blue bags", bins.copy(note = "\n  Use the blue bags \nThe brown ones are for the garden").prompt)
        assertEquals(null, bins.copy(note = "  ").prompt)
    }

    @Test fun aDayCollapsesOnItsOwnUntilItHasPassed() = runTest {
        val saturday = LocalDate.parse("2027-01-09")
        val collapsed = "".toggled(setOf(weekKey(saturday, "chores"))).toggled(setOf(weekKey(null, "chores")))
        assertEquals(setOf("2027-01-09/chores", "any/chores"), collapsed.withoutPastDays(saturday).asCollapsed())
        assertFalse(weekKey(saturday.plusDays(1), "chores") in collapsed.asCollapsed())
        assertEquals(setOf("any/chores"), collapsed.withoutPastDays(saturday.plusDays(1)).asCollapsed())
        // Saved by the version before this one, for the whole week.
        assertEquals("", "chores".withoutPastDays(saturday))
    }

    @Test fun anItemCanBeTickedEarlyInItsListIfItIsDueThisWeek() = runTest {
        make()
        open("2027-01-08T10:00Z")
        suspend fun rows(id: String): Map<String, ItemRow> {
            val engine = store.keeper.engine()
            val day = Day(engine, engine.dayOf(now.toLocalDateTime()), now.toLocalDateTime())
            val items = store.lists.items().filter { it.checklistId == id }
            return checklistState(day, store.lists.checklist(id)!!, emptyList(), items, store.history.watchRecent(id).first()).rows.associateBy { it.item.id }
        }
        val sunday = LocalDate.parse("2027-01-10")
        assertEquals(sunday, rows("chores").getValue("parcel").earlyDue)
        assertFalse(rows("chores").getValue("birthday").canTick)
        assertFalse(rows("morning").getValue("weigh in").let { it.occurrence == null && it.canTick })
        store.markEarly("parcel", sunday)
        assertTrue(rows("chores").getValue("parcel").isDone)
    }

    @Test fun onlyWhatWasDoneBeforeThisVisitIsFolded() = runTest {
        make()
        open("2027-01-04T10:00Z")
        tick("shower")
        val rows = open("2027-01-04T11:00Z").first.due.flatMap { it.rows }.associateBy { it.item.id }
        val folding = Folding(setOf(rows.getValue("shower").occurrence!!.id), emptySet(), false)
        tick("social")
        val social = open("2027-01-04T11:01Z").first.due.flatMap { it.rows }.first { it.item.id == "social" }
        assertTrue(folding.isFolded(rows.getValue("shower")))
        assertTrue(social.isDone)
        assertFalse(folding.isFolded(social))
        folding.keepOnly(emptySet(), emptySet())
        assertFalse(folding.isFolded(rows.getValue("shower")))
    }
}
