package io.github.byturns.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StoreTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2026-12-21T10:00Z[Europe/London]") // a Monday
    private val store = Store(db) { now }
    private val unsaved = RowState(Instant.EPOCH)
    private val chores = Checklist(id = "chores", name = "Chores", kind = ChecklistKind.RECURRING, colour = "green", position = 0, state = unsaved)
    private fun item(id: String, rule: String?, list: String = "chores", keep: Boolean = false) =
        Item(id, list, text = id, position = 0, schedule = Schedule(rule), keepUntilDone = keep, state = unsaved)
    private suspend fun rows(id: String) = store.history.forItem(id).map { it.dueDate.dayOfMonth to it.outcome }

    @After fun close() = db.close()

    @Test fun aNewItemCountsFromTodayAndGoesLast() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY"))
        store.saveItem(item("b", "FREQ=DAILY"))
        assertEquals(listOf("a", "b"), store.lists.items().map { it.id })
        assertEquals(LocalDate.of(2026, 12, 21), store.lists.item("a")!!.schedule.start)
        assertEquals(listOf(21 to Outcome.OPEN), rows("a"))
    }

    @Test fun changingARuleDoesNotInventMissedDays() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=WEEKLY;BYDAY=MO"))
        now = now.plusDays(3)
        store.saveItem(store.lists.item("a")!!.let { it.copy(schedule = it.schedule.copy(rule = "FREQ=DAILY")) })
        assertEquals(listOf(24 to Outcome.OPEN), rows("a"))
        now = now.plusDays(1)
        store.bringUpToDate()
        assertEquals(listOf(24 to Outcome.NOT_DONE, 25 to Outcome.OPEN), rows("a"))
    }

    @Test fun changingTheTimeKeepsTheRhythmAndUpdatesToday() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY;INTERVAL=3"))
        now = now.plusDays(3)
        store.saveItem(store.lists.item("a")!!.let { it.copy(schedule = it.schedule.copy(time = LocalTime.of(18, 0))) })
        assertEquals(listOf(21 to Outcome.NOT_DONE, 24 to Outcome.OPEN), rows("a"))
        assertEquals(LocalTime.of(18, 0), store.history.forItem("a").last().dueTime)
        assertEquals(LocalDate.of(2026, 12, 21), store.lists.item("a")!!.schedule.start)
    }

    @Test fun changingAnythingElseLeavesATickAlone() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY"))
        store.mark(store.history.forItem("a").single().id, Outcome.DONE)
        store.saveItem(store.lists.item("a")!!.copy(text = "A better name", isKey = true))
        assertEquals(listOf(21 to Outcome.DONE), rows("a"))
    }

    @Test fun changingTheRuleOfAnOverdueItemDoesNotLoseIt() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("tax", "FREQ=MONTHLY;BYMONTHDAY=21", keep = true))
        now = now.plusDays(2)
        store.saveItem(store.lists.item("tax")!!.let { it.copy(schedule = it.schedule.copy(rule = "FREQ=MONTHLY;BYMONTHDAY=23")) })
        assertEquals(listOf(21 to Outcome.OPEN, 23 to Outcome.OPEN), rows("tax"))
    }

    @Test fun changingARoutinesDaysMovesTheItemsThatFollowIt() = runTest {
        store.saveChecklist(chores.copy(kind = ChecklistKind.ROUTINE, schedule = Schedule("FREQ=DAILY")))
        store.saveItem(item("shower", null))
        store.saveItem(item("weigh in", "FREQ=WEEKLY;BYDAY=MO"))
        store.saveChecklist(store.lists.checklist("chores")!!.let { it.copy(schedule = it.schedule.copy(rule = "FREQ=WEEKLY;BYDAY=TU")) })
        assertEquals(emptyList<Any>(), rows("shower"))
        assertEquals(listOf(21 to Outcome.OPEN), rows("weigh in"))
        now = now.plusDays(1)
        store.bringUpToDate()
        assertEquals(listOf(22 to Outcome.OPEN), rows("shower"))
    }

    @Test fun checklistsCanBeReorderedAndPutBack() = runTest {
        suspend fun names() = store.lists.checklists().map { it.id }
        store.saveChecklist(chores)
        store.saveChecklist(chores.copy(id = "morning"))
        store.saveChecklist(chores.copy(id = "evening"))
        store.reorderChecklists(store.lists.checklists().let { (a, b, c) -> listOf(b, a, c) })
        assertEquals(listOf("morning", "chores", "evening"), names())
        // The screen still holds the rows as they were when it opened.
        val opened = store.lists.checklists()
        store.reorderChecklists(opened.reversed())
        store.reorderChecklists(opened)
        assertEquals(listOf("morning", "chores", "evening"), names())
        store.undo(); store.undo()
        // Dropping a list back where it was isn't a change to undo.
        store.reorderChecklists(store.lists.checklists())
        store.undo()
        assertEquals(listOf("chores", "morning", "evening"), names())
    }

    @Test fun reorderingKeepsTheNewOrderAndSection() = runTest {
        store.saveChecklist(chores)
        store.saveSection(Section("kitchen", "chores", "Kitchen", position = 0, state = unsaved))
        for (id in listOf("a", "b", "c")) store.saveItem(item(id, "FREQ=DAILY"))
        val (a, b, c) = store.lists.items()
        store.reorderItems(listOf(c, a, b.copy(sectionId = "kitchen")))
        assertEquals(listOf("c" to null, "a" to null, "b" to "kitchen"), store.lists.items().map { it.id to it.sectionId })
        store.deleteSection(store.lists.sections("chores").single())
        assertEquals(3, store.lists.items().size)
        assertNull(store.lists.item("b")!!.sectionId)
    }

    @Test fun aDeletedChecklistComesBackWithItsHistory() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY"))
        store.deleteChecklist("chores")
        assertTrue(store.lists.items().isEmpty())
        store.undo()
        assertEquals(listOf(21 to Outcome.OPEN), rows("a"))
    }

    @Test fun movingTheFirstDayMovesTheItem() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY;COUNT=1"))
        assertEquals(1, rows("a").size)
        val today = store.lists.item("a")!!.schedule.start!!
        store.saveItem(store.lists.item("a")!!.let { it.copy(schedule = it.schedule.copy(start = today.plusDays(2))) })
        assertEquals(emptyList<Any>(), rows("a"))
        // Another rule keeps a first day that is still to come.
        store.saveItem(store.lists.item("a")!!.let { it.copy(schedule = it.schedule.copy(rule = "FREQ=DAILY")) })
        assertEquals(today.plusDays(2), store.lists.item("a")!!.schedule.start)
        now = now.plusDays(2)
        store.bringUpToDate()
        assertEquals(1, rows("a").size)
    }

    private suspend fun screen() = listOf(store.lists.checklists().map { it.name }, store.lists.items().map { Triple(it.text, it.sectionId, it.schedule) }, rows("a"), rows("b"))

    @Test fun everyChangeCanBeUndoneAndRedone() = runTest {
        val seen = mutableListOf(screen())
        suspend fun step(change: suspend () -> Unit) { now = now.plusMinutes(1); change(); seen += screen() }
        step { store.saveChecklist(chores) }
        step { store.saveItem(item("a", "FREQ=DAILY")) }
        step { store.saveItem(item("b", "FREQ=WEEKLY;BYDAY=MO")) }
        step { store.mark(store.history.forItem("a").single().id, Outcome.DONE) }
        step { store.mark(store.history.forItem("a").single().id, Outcome.OPEN) }
        step { store.saveItem(store.lists.item("b")!!.let { it.copy(text = "B", schedule = it.schedule.copy(rule = "FREQ=WEEKLY;BYDAY=FR")) }) }
        step { store.reorderItems(store.lists.items().reversed()) }
        step { store.deleteItem("a") }
        step { store.deleteChecklist("chores") }
        for (expected in seen.dropLast(1).reversed()) { store.undo(); assertEquals(expected, screen()) }
        assertEquals(false, store.undoState.value.canUndo)
        for (expected in seen.drop(1)) { store.redo(); assertEquals(expected, screen()) }
        assertEquals(false, store.undoState.value.canRedo)
    }

    @Test fun aNewChangeClearsRedo() = runTest {
        store.saveChecklist(chores)
        store.undo()
        assertTrue(store.undoState.value.canRedo)
        store.saveChecklist(chores.copy(id = "other"))
        assertEquals(false, store.undoState.value.canRedo)
    }

    @Test fun undoingYesterdaysTickMakesItNotDone() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY"))
        store.mark(store.history.forItem("a").single().id, Outcome.DONE)
        now = now.plusDays(1)
        store.bringUpToDate()
        store.undo()
        assertEquals(listOf(21 to Outcome.NOT_DONE, 22 to Outcome.OPEN), rows("a"))
    }

    @Test fun recentHoldsTheLatestEightOfEachItem() = runTest {
        store.saveChecklist(chores)
        store.saveItem(item("a", "FREQ=DAILY"))
        store.saveItem(item("b", "FREQ=WEEKLY;BYDAY=MO"))
        now = now.plusDays(20)
        store.bringUpToDate()
        val recent = store.history.watchRecent("chores").first().groupBy { it.itemId }
        assertEquals(8, recent.getValue("a").size)
        assertEquals(3, recent.getValue("b").size)
        assertEquals(LocalDate.of(2027, 1, 10), recent.getValue("a").last().dueDate)
    }
}
