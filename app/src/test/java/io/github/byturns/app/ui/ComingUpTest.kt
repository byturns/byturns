package io.github.byturns.app.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.Store
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

/** Month, Year and search, on Saturday 13 March 2027. Everything was made on 1 March. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ComingUpTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2027-03-01T08:00Z[Europe/London]")
    private val store = Store(db) { now }

    @After fun close() = db.close()

    private suspend fun list(id: String, kind: ChecklistKind = ChecklistKind.RECURRING, schedule: Schedule = Schedule()) =
        store.saveChecklist(Checklist(id, name = id, kind = kind, colour = "green", position = 0, schedule = schedule, state = unsaved))

    private suspend fun item(id: String, rule: String?, list: String = "home", anyDay: Boolean = false, keep: Boolean = false, start: String? = null, note: String = "") =
        store.saveItem(Item(id, list, text = id, note = note, position = 0, schedule = Schedule(rule, start?.let(LocalDate::parse), anyDay = anyDay), keepUntilDone = keep, state = unsaved))

    private suspend fun make() {
        list("morning", ChecklistKind.ROUTINE, Schedule("FREQ=DAILY"))
        list("home")
        list("steps", ChecklistKind.PROCEDURE)
        item("shower", null, "morning")
        item("bins", "FREQ=WEEKLY;BYDAY=TU")
        item("hoover", "FREQ=WEEKLY", anyDay = true)
        item("windows", "FREQ=WEEKLY;INTERVAL=2;BYDAY=SA", start = "2027-03-13")
        item("fridge", "FREQ=MONTHLY", anyDay = true)
        item("goals", "FREQ=MONTHLY;BYDAY=1MO")
        item("rent", "FREQ=MONTHLY;BYMONTHDAY=28")
        item("filter", "FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=22", start = "2027-03-22")
        item("birthday", "FREQ=YEARLY;BYMONTH=6;BYMONTHDAY=12")
        item("passport", "FREQ=DAILY;COUNT=1", start = "2027-05-20", keep = true)
        item("wipe", null, "steps")
    }

    private suspend fun <T> on(at: String, state: (Day, List<Checklist>, List<Item>, List<Occurrence>) -> T): T {
        now = ZonedDateTime.parse("$at[Europe/London]")
        store.bringUpToDate()
        val engine = store.keeper.engine()
        val date = engine.dayOf(now.toLocalDateTime())
        val first = date.withDayOfMonth(1)
        return state(Day(engine, date, now.toLocalDateTime()), store.lists.watchChecklists().first(), store.lists.watchItems().first(), store.history.watchSince(first, engine.dayStart(first)).first())
    }
    private suspend fun month(at: String) = on(at) { day, lists, items, rows -> monthState(day, lists, items, rows) }
    private suspend fun year(at: String) = on(at) { day, lists, items, rows -> yearState(day, lists, items, rows) }

    private fun List<ComingRow>.names() = map { it.row.item.id }
    private fun List<ComingRow>.days() = map { it.row.item.id to it.day.toString() }
    private suspend fun mark(id: String, outcome: Outcome) = store.mark(store.history.forItem(id).last { it.outcome == Outcome.OPEN }.id, outcome)

    @Test fun monthLeavesOutWhatIsDueEveryDayOrWeek() = runTest {
        make()
        val month = month("2027-03-13T10:00Z")
        // The goals were due on the 1st, and stay open until the month ends.
        assertEquals(setOf("fridge", "goals"), month.open.names().toSet())
        assertEquals("2027-03-31", month.open.first { it.row.item.id == "fridge" }.until.toString())
        assertEquals(listOf("windows"), month.dueToday.names())
        assertEquals(listOf("filter" to "2027-03-22", "windows" to "2027-03-27", "rent" to "2027-03-28"), month.coming.days())
        assertEquals(emptyList<String>(), month.overdue.names() + month.earlier.names())
        assertEquals(listOf("morning" to 1, "home" to 2), month.often.map { it.first.id to it.second })
    }

    @Test fun whatIsTickedStaysPutUntilTheNextDay() = runTest {
        make()
        month("2027-03-12T10:00Z")
        mark("fridge", Outcome.DONE)
        assertEquals(setOf("fridge", "goals"), month("2027-03-12T11:00Z").open.names().toSet())
        val next = month("2027-03-13T10:00Z")
        assertEquals(listOf("goals"), next.open.names())
        assertEquals(listOf("fridge"), next.earlier.names())
        mark("goals", Outcome.SKIPPED)
        assertEquals(setOf("fridge", "goals"), month("2027-03-13T11:00Z").earlier.names().toSet())
        // A new month starts afresh.
        val april = month("2027-04-01T10:00Z")
        assertEquals(listOf("fridge"), april.open.names())
        assertEquals(emptyList<String>(), april.earlier.names())
    }

    @Test fun oneMarkedNotDoneStaysPutUntilTheNextDay() = runTest {
        make()
        month("2027-03-13T10:00Z")
        mark("fridge", Outcome.NOT_DONE)
        assertEquals(setOf("fridge", "goals"), month("2027-03-13T11:00Z").open.names().toSet())
        val next = month("2027-03-14T10:00Z")
        assertEquals(listOf("goals"), next.open.names() - "windows")
        assertEquals(listOf("fridge"), next.earlier.names())
    }

    @Test fun whatIsOverdueFromAnEarlierMonthComesFirst() = runTest {
        make()
        val june = month("2027-06-02T10:00Z")
        assertEquals(listOf("passport"), june.overdue.names())
        mark("passport", Outcome.DONE)
        // Due in May, but done this month.
        assertEquals(listOf("passport"), month("2027-06-02T11:00Z").open.names() - "fridge")
        assertEquals(listOf("passport"), month("2027-06-03T10:00Z").earlier.names())
    }

    @Test fun oneDoneAheadOfItsDayIsNotStillToCome() = runTest {
        make()
        month("2027-03-22T10:00Z")
        store.markEarly("rent", LocalDate.parse("2027-03-28"))
        val month = month("2027-03-22T11:00Z")
        assertEquals(listOf("windows"), month.coming.names())
        assertEquals("rent" in month.earlier.names(), true)
    }

    @Test fun yearShowsOnlyRareThingsByMonth() = runTest {
        make()
        val year = year("2027-03-13T10:00Z")
        assertEquals(
            listOf("2027-03" to listOf("filter"), "2027-05" to listOf("passport"), "2027-06" to listOf("birthday", "filter"), "2027-09" to listOf("filter"), "2027-12" to listOf("filter")),
            year.months.map { it.first.toString() to it.second.names() },
        )
        assertEquals(setOf("windows", "fridge", "goals", "rent"), year.monthly.names().toSet())
        assertEquals(listOf("morning" to 1, "home" to 2), year.often.map { it.first.id to it.second })
    }

    @Test fun inDecemberTheYearReachesIntoTheNext() = runTest {
        make()
        val months = year("2027-12-27T10:00Z").months
        assertEquals(YearMonth.of(2028, 3) to listOf("filter"), months.first { it.first == YearMonth.of(2028, 3) }.let { it.first to it.second.names() })
        assertEquals(YearMonth.of(2028, 9), months.last().first)
        // Still not done since May, so it is in this month.
        assertEquals(true, months.first { it.first == YearMonth.of(2027, 12) }.second.first { it.row.item.id == "passport" }.row.overdue)
    }

    @Test fun aYearlyOneOpenToTheEndComesBackInItsLastMonth() = runTest {
        make()
        assertEquals(false, "birthday" in month("2027-08-10T10:00Z").open.names())
        assertEquals(true, "birthday" in month("2027-12-02T10:00Z").open.names())
        assertEquals(true, "birthday" in year("2027-08-10T10:00Z").months.first().second.names())
    }

    @Test fun searchLooksInNamesAndNotesOfEveryList() = runTest {
        make()
        item("Café visit", "FREQ=MONTHLY", note = "Bring the book\nStart a 1-hour timer")
        item("Plan tomorrow’s meals", null, "steps")
        val lists = store.lists.watchChecklists().first()
        val items = store.lists.watchItems().first()
        fun find(query: String) = search(query, lists, items).map { it.item.id }
        assertEquals(listOf("Café visit"), find("cafe"))
        assertEquals("Start a 1-hour timer", search("TIMER", lists, items).single().line)
        assertEquals(listOf("Café visit"), find(" timer  visit "))
        assertEquals(emptyList<String>(), find("timer fridge"))
        assertEquals(listOf("Plan tomorrow’s meals"), find("tomorrow's"))
        assertEquals(emptyList<String>(), find("  "))
        assertEquals(listOf(0..3, 11..14), matches("Café visit cafe", searchWords("CAFE")))
    }
}
