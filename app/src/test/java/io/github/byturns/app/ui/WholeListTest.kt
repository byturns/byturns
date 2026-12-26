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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WholeListTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private val now = ZonedDateTime.parse("2026-12-21T10:00Z[Europe/London]") // a Monday
    private val store = Store(db) { now }

    @After fun close() = db.close()

    private suspend fun add(name: String, rule: String, list: String = "chores", procedure: String? = null) =
        Item(name, list, text = name, position = 0, schedule = Schedule(rule, now.toLocalDate()), opensProcedureId = procedure, state = unsaved).also { store.saveItem(it) }
    private suspend fun fill() {
        store.saveChecklist(Checklist("chores", "Chores", ChecklistKind.RECURRING, colour = "green", position = 0, state = unsaved))
        store.saveChecklist(Checklist("stretching", "Stretching", ChecklistKind.PROCEDURE, colour = "red", position = 0, state = unsaved))
        store.saveItem(Item("calves", "stretching", text = "calves", position = 0, state = unsaved))
        for (name in listOf("sweep", "wash", "iron")) add(name, "FREQ=DAILY")
        add("stretch", "FREQ=DAILY", procedure = "stretching")
        add("friday", "FREQ=WEEKLY;BYDAY=FR")
    }
    private suspend fun today(): TodayState {
        val day = store.keeper.engine().let { Day(it, it.dayOf(now.toLocalDateTime()), now.toLocalDateTime()) }
        return todayState(day, store.lists.checklists(), store.lists.watchItems().first(), store.history.watchToday(day.today, day.engine.dayStart(day.today)).first())
    }
    private suspend fun outcome(item: String) = store.history.forItem(item).single().outcome

    @Test fun onlyWhatIsStillBlankIsMarkedAndOneUndoReversesIt() = runTest {
        fill()
        store.mark(store.history.forItem("sweep").single().id, Outcome.DONE)
        store.mark(store.history.forItem("wash").single().id, Outcome.NOT_DONE)
        val blank = today().dueIn("chores").filter { it.occurrence!!.outcome == Outcome.OPEN }.map { it.occurrence!!.id }
        assertEquals(2, blank.size)
        store.markAll(blank, Outcome.SKIPPED)
        assertEquals(listOf(Outcome.DONE, Outcome.NOT_DONE, Outcome.SKIPPED, Outcome.SKIPPED), listOf("sweep", "wash", "iron", "stretch").map { outcome(it) })
        // The steps of a procedure go with it.
        assertEquals(listOf(Outcome.SKIPPED), store.runs.watchSteps("stretching").first().map { it.outcome })
        assertEquals(0, store.history.forItem("friday").count { it.outcome != Outcome.OPEN })
        store.undo()
        assertEquals(listOf(Outcome.DONE, Outcome.NOT_DONE, Outcome.OPEN, Outcome.OPEN), listOf("sweep", "wash", "iron", "stretch").map { outcome(it) })
        store.redo()
        assertEquals(Outcome.SKIPPED, outcome("iron"))
    }

    @Test fun addingSomethingDueNowOpensItsList() = runTest {
        fill()
        suspend fun collapsed() = store.lists.setting(AppViewModel.COLLAPSED_TODAY).asCollapsed()
        store.changeSetting(AppViewModel.COLLAPSED_TODAY) { "chores other" }
        store.expandToday(listOf(add("saturday", "FREQ=WEEKLY;BYDAY=SA")))
        assertEquals(setOf("chores", "other"), collapsed())
        store.expandToday(listOf(add("dust", "FREQ=DAILY")))
        assertEquals(setOf("other"), collapsed())
    }
}
