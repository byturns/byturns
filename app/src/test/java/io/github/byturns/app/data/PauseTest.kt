package io.github.byturns.app.data

import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.Outcome.DONE
import io.github.byturns.app.data.Outcome.NOT_DONE
import io.github.byturns.app.data.Outcome.OPEN
import io.github.byturns.app.data.Outcome.PAUSED
import io.github.byturns.app.remind.Reminders
import io.github.byturns.app.schedule.Pauses
import io.github.byturns.app.ui.Day
import io.github.byturns.app.ui.checklistState
import io.github.byturns.app.ui.monthState
import io.github.byturns.app.ui.todayState
import io.github.byturns.app.ui.weekState
import io.github.byturns.app.ui.yearState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Pausing lists, from Monday 4 January 2027. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PauseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, ByturnsDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2027-01-04T10:00Z[Europe/London]")
    private val store = Store(db) { now }
    private val unsaved = RowState(Instant.EPOCH)

    @After fun close() = db.close()

    private fun jan(day: Int) = LocalDate.of(2027, 1, day)
    private suspend fun list(id: String, kind: ChecklistKind = ChecklistKind.RECURRING, schedule: Schedule = Schedule()) =
        store.saveChecklist(Checklist(id, id, kind, colour = "green", position = 0, schedule = schedule, state = unsaved))
    private suspend fun item(id: String, rule: String?, list: String = "home", anyDay: Boolean = false, keep: Boolean = false, reminder: Reminder = Reminder(), rotation: String? = null) =
        store.saveItem(Item(id, list, text = id, position = 0, schedule = Schedule(rule, anyDay = anyDay), keepUntilDone = keep, reminder = reminder, opensRotationId = rotation, state = unsaved))
    private suspend fun rows(id: String) = store.history.forItem(id).map { it.dueDate.dayOfMonth to it.outcome }
    private suspend fun goTo(day: Int) { now = now.withDayOfMonth(day); store.bringUpToDate() }
    private suspend fun day(): Day {
        val engine = store.keeper.engine()
        val today = engine.dayOf(now.toLocalDateTime())
        return Day(engine, today, now.toLocalDateTime(), engine.dayStart(today).atZone(now.zone).toInstant(), Pauses(store.lists.pauses()))
    }

    @Test fun pausedDaysDoNotCountAndEverythingComesBack() = runTest {
        list("home"); item("bed", "FREQ=DAILY")
        store.pause(listOf("home"), jan(5), jan(6))
        assertEquals(listOf(4 to OPEN), rows("bed"))
        goTo(7)
        assertEquals(listOf(4 to NOT_DONE, 5 to PAUSED, 6 to PAUSED, 7 to OPEN), rows("bed"))
    }

    @Test fun resumingBringsTodayBackAndKeepsThePausedDays() = runTest {
        list("home"); item("bed", "FREQ=DAILY")
        store.pause(listOf("home"), jan(4), null)
        assertEquals(listOf(4 to PAUSED), rows("bed"))
        goTo(6)
        store.resume(listOf("home"))
        assertEquals(listOf(4 to PAUSED, 5 to PAUSED, 6 to OPEN), rows("bed"))
        assertEquals(jan(5), store.lists.pauses().single().to)
    }

    @Test fun severalListsAreOneChangeToUndo() = runTest {
        list("home"); list("work"); item("bed", "FREQ=DAILY"); item("mail", "FREQ=DAILY", "work")
        store.pause(listOf("home", "work"), jan(4), jan(9))
        assertEquals(PAUSED to PAUSED, rows("bed").single().second to rows("mail").single().second)
        store.undo()
        assertEquals(OPEN to OPEN, rows("bed").single().second to rows("mail").single().second)
        assertTrue(store.lists.pauses().isEmpty())
        store.redo()
        assertEquals(2, store.lists.pauses().size)
        assertEquals(PAUSED, rows("bed").single().second)
        store.resume(listOf("home", "work"))
        store.undo()
        assertEquals(PAUSED, rows("mail").single().second)
    }

    @Test fun aNewPauseTakesTheOldOnesPlace() = runTest {
        list("home"); item("bed", "FREQ=DAILY")
        store.pause(listOf("home"), jan(4), jan(20))
        goTo(6)
        store.pause(listOf("home"), jan(6), jan(7))
        assertEquals(listOf(jan(4) to jan(5), jan(6) to jan(7)), store.lists.pauses().map { it.from to it.to }.sortedBy { it.first })
        goTo(8)
        assertEquals(OPEN, rows("bed").last().second)
        store.pause(listOf("home"), jan(12), null)
        store.resume(listOf("home"))
        assertEquals(2, store.lists.pauses().size)
    }

    @Test fun whatIsTickedStaysTicked() = runTest {
        list("home"); item("bed", "FREQ=DAILY")
        store.mark(store.history.forItem("bed").single().id, DONE)
        store.pause(listOf("home"), jan(4), jan(5))
        assertEquals(listOf(4 to DONE), rows("bed"))
    }

    /** A week off at the start of a month must not lose the month. */
    @Test fun anAnyDayItemComesBackIfThereIsTimeLeft() = runTest {
        list("home"); item("fridge", "FREQ=MONTHLY", anyDay = true); item("hoover", "FREQ=WEEKLY", anyDay = true)
        store.pause(listOf("home"), jan(4), jan(10))
        assertEquals(PAUSED, rows("fridge").single().second)
        goTo(11)
        assertEquals(listOf(1 to OPEN), rows("fridge"))
        assertEquals(listOf(4 to PAUSED, 11 to OPEN), rows("hoover"))
    }

    @Test fun whatHasToBeDoneWaitsForTheEndButOnlyOnce() = runTest {
        list("home"); item("backup", "FREQ=WEEKLY;BYDAY=TU", keep = true)
        goTo(5)
        store.pause(listOf("home"), jan(6), jan(21))
        assertEquals(listOf(5 to OPEN), rows("backup"))
        goTo(6)
        assertEquals(listOf(5 to PAUSED), rows("backup"))
        goTo(20)
        assertTrue(rows("backup").all { it.second == PAUSED })
        goTo(22)
        // Missed before the pause, so it is still overdue. Of the two due in the pause, only the later comes back.
        assertEquals(listOf(5 to OPEN, 12 to PAUSED, 19 to OPEN), rows("backup"))
    }

    /** What became of it mustn't depend on which days the app was opened. */
    @Test fun lookingDuringThePauseChangesNothing() = runTest {
        list("home"); list("work")
        for (list in listOf("home", "work")) item("bins $list", "FREQ=WEEKLY;BYDAY=TU", list)
        goTo(5)
        store.pause(listOf("home", "work"), jan(6), jan(7))
        goTo(7)
        assertEquals(listOf(5 to PAUSED), rows("bins home"))
        goTo(11)
        // The pause ended with days of the week to spare.
        assertEquals(listOf(5 to NOT_DONE), rows("bins home"))
    }

    @Test fun anItemMovedToAnotherListKeepsItsPausedDays() = runTest {
        list("home"); list("work"); item("bed", "FREQ=DAILY")
        store.pause(listOf("home"), jan(4), jan(5))
        goTo(7)
        store.saveItem(store.lists.item("bed")!!.copy(checklistId = "work"))
        goTo(8)
        assertEquals(listOf(PAUSED, PAUSED, NOT_DONE), rows("bed").take(3).map { it.second })
    }

    @Test fun aPausedRotationKeepsItsPlace() = runTest {
        for (room in listOf("kitchen", "bathroom")) { list(room, ChecklistKind.PROCEDURE); item("$room floor", null, room) }
        list("home")
        store.saveRotation(Rotation("rooms", "Rooms", state = unsaved), listOf("kitchen", "bathroom"))
        item("clean", "FREQ=DAILY", rotation = "rooms")
        store.mark(store.history.forItem("clean").single().id, DONE)
        store.pause(listOf("home"), jan(5), jan(14))
        goTo(10)
        assertEquals("bathroom", store.history.forItem("clean").last().procedureId)
        goTo(15)
        store.history.forItem("clean").last().let { assertEquals("bathroom" to OPEN, it.procedureId to it.outcome) }
    }

    @Test fun noViewShowsPausedDays() = runTest {
        list("morning", ChecklistKind.ROUTINE, Schedule("FREQ=DAILY")); item("shower", null, "morning")
        list("home"); item("bins", "FREQ=WEEKLY;BYDAY=TH"); item("rent", "FREQ=MONTHLY;BYMONTHDAY=20"); item("boiler", "FREQ=YEARLY;BYMONTH=1;BYMONTHDAY=21"); item("backup", "FREQ=WEEKLY;BYDAY=MO", keep = true)
        goTo(5)
        store.pause(listOf("home", "morning"), jan(5), jan(20))
        val day = day()
        val lists = store.lists.watchChecklists().first()
        val items = store.lists.watchItems().first()
        val rows = store.history.watchToday(jan(5), day.engine.dayStart(jan(5)), day.startedAt).first()
        val today = todayState(day, lists, items, rows)
        assertEquals(listOf("morning", "home"), today.paused.map { it.first.id })
        assertTrue(today.overdue.isEmpty() && today.due.isEmpty() && today.stillOpen.isEmpty())
        assertFalse(today.isEmpty)
        val week = weekState(day, lists, items, rows, today)
        assertTrue(week.days.isEmpty() && week.everyDay.isEmpty() && week.overdue.isEmpty())
        val month = monthState(day, lists, items, store.history.watchSince(jan(1), day.engine.dayStart(jan(1))).first())
        assertEquals(listOf("boiler"), month.coming.map { it.row.item.id })
        assertEquals(2, month.often.size)
        assertEquals(listOf("boiler"), yearState(day, lists, items, rows).months.flatMap { it.second }.map { it.row.item.id })

        store.pause(listOf("home"), jan(5), null)
        val without = day()
        assertTrue(yearState(without, lists, items, rows).let { it.months.isEmpty() && it.monthly.isEmpty() && it.often.map { (list) -> list.id } == listOf("morning") })
        val bins = checklistState(without, lists.last(), emptyList(), items.filter { it.checklistId == "home" }, rows).rows.find { it.item.id == "bins" }!!
        assertTrue(bins.isPaused)
        assertNull(bins.nextDue)
    }

    /** 1 April is a Thursday, so it is still to come in the week that starts on Monday 29 March. */
    @Test fun anAnyDayItemIsNotShownUnderAPausedDay() = runTest {
        list("home"); item("fridge", "FREQ=MONTHLY", anyDay = true)
        now = ZonedDateTime.parse("2027-03-29T10:00+01:00[Europe/London]")
        suspend fun daysShown(): List<LocalDate> {
            val (lists, items) = store.lists.checklists() to store.lists.items()
            return weekState(day(), lists, items, emptyList(), todayState(day(), lists, items, emptyList())).days.map { it.day }
        }
        assertEquals(listOf(LocalDate.of(2027, 4, 1)), daysShown())
        store.pause(listOf("home"), LocalDate.of(2027, 3, 29), LocalDate.of(2027, 4, 5))
        assertTrue(daysShown().isEmpty())
        now = now.plusDays(8); store.bringUpToDate()
        store.history.forItem("fridge").last().let { assertEquals(LocalDate.of(2027, 4, 1) to OPEN, it.dueDate to it.outcome) }
    }

    @Test fun nextDueIsAfterThePause() = runTest {
        list("home"); item("bins", "FREQ=WEEKLY;BYDAY=TH")
        store.pause(listOf("home"), jan(6), jan(15))
        val day = day()
        val row = checklistState(day, store.lists.checklists().single(), emptyList(), store.lists.items(), store.history.watchRecent("home").first()).rows.single()
        assertEquals(jan(21), row.nextDue)
        assertNull(row.earlyDue)
        assertFalse(row.isPaused)
    }

    @Test fun noRemindersForPausedDays() = runTest {
        val reminders = Reminders(context, store)
        val shown = { context.getSystemService(NotificationManager::class.java).activeNotifications.map { it.tag } }
        list("home"); item("bed", "FREQ=DAILY", reminder = Reminder(daysBefore = 0, time = LocalTime.of(20, 0)))
        reminders.refresh()
        store.pause(listOf("home"), jan(5), jan(6))
        for (day in 4..7) {
            now = now.withDayOfMonth(day).withHour(20).withMinute(1)
            reminders.refresh()
            assertEquals(if (day < 7) listOf("bed/2027-01-04") else listOf("bed/2027-01-04", "bed/2027-01-07"), shown().sortedBy { it })
        }
    }
}
