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
        val today = todayState(day, lists, items, store.history.watchToday(date, engine.dayStart(date)).first())
        return today to weekState(day, lists, items, today)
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
        assertEquals(setOf("morning", "chores"), week.shownLists)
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

    @Test fun onlyWhatWasDoneBeforeThisVisitIsFolded() = runTest {
        make()
        open("2027-01-04T10:00Z")
        tick("shower")
        val rows = open("2027-01-04T11:00Z").first.due.flatMap { it.rows }.associateBy { it.item.id }
        val folding = Folding(setOf(rows.getValue("shower").occurrence!!.id))
        tick("social")
        val social = open("2027-01-04T11:01Z").first.due.flatMap { it.rows }.first { it.item.id == "social" }
        assertTrue(folding.isFolded(rows.getValue("shower")))
        assertTrue(social.isDone)
        assertFalse(folding.isFolded(social))
        folding.keepOnly(emptySet())
        assertFalse(folding.isFolded(rows.getValue("shower")))
    }
}
