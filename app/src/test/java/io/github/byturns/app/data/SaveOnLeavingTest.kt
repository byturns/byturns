package io.github.byturns.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.ui.unsaved
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/** The edit screens save whenever they are left, so a save that changes nothing has to leave no trace. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SaveOnLeavingTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2026-12-21T10:00Z[Europe/London]") // a Monday
    private val store = Store(db) { now }

    @After fun close() = db.close()

    private suspend fun make() {
        store.saveChecklist(Checklist("home", name = "Home", kind = ChecklistKind.RECURRING, colour = "green", position = 0, state = unsaved))
        store.saveItem(Item("bins", "home", text = "Bins out", position = 0, schedule = Schedule("FREQ=WEEKLY;BYDAY=MO"), state = unsaved))
        now = now.plusHours(1)
    }

    private suspend fun undoAll(): Int { var n = 0; while (store.undoState.value.canUndo) { store.undo(); n++ }; return n }

    @Test fun leavingWithoutAChangeIsNothingToUndo() = runTest {
        make()
        val item = store.lists.item("bins")!!
        val list = store.lists.checklist("home")!!
        store.saveItem(item)
        store.saveChecklist(list)
        assertEquals(item, store.lists.item("bins"))
        assertEquals(list, store.lists.checklist("home"))
        assertEquals(2, undoAll())
    }

    @Test fun leavingWithoutAChangeKeepsWhatCanBeRedone() = runTest {
        make()
        store.saveItem(store.lists.item("bins")!!.copy(text = "Bins"))
        store.undo()
        store.saveItem(store.lists.item("bins")!!)
        assertTrue(store.undoState.value.canRedo)
    }

    @Test fun oneUndoReversesAWholeEdit() = runTest {
        make()
        val old = store.lists.item("bins")!!
        val due = db.occurrences().forItem("bins").map { it.dueDate }
        store.saveItem(old.copy(text = "Put bins out", note = "Blue ones", isKey = true, schedule = Schedule("FREQ=WEEKLY;BYDAY=FR")))
        assertEquals("Put bins out", store.lists.item("bins")!!.text)
        assertFalse(due == db.occurrences().forItem("bins").map { it.dueDate })
        store.undo()
        assertEquals(old, store.lists.item("bins")!!.copy(state = old.state))
        assertEquals(due, db.occurrences().forItem("bins").map { it.dueDate })
    }
}
