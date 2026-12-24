package io.github.byturns.app.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java)
        .allowMainThreadQueries().build()
    private val before = Instant.ofEpochMilli(1_000)
    private val later = Instant.ofEpochMilli(5_000)
    private val list = Checklist(name = "Chores", kind = ChecklistKind.RECURRING, colour = "green", position = 0, state = RowState(before))
    private val item = Item(
        checklistId = list.id, text = "Bins out", position = 0, state = RowState(before),
        schedule = Schedule("FREQ=WEEKLY;BYDAY=TU", LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)),
    )

    @After fun close() = db.close()

    @Test
    fun rowsComeBackAsSaved() = runTest {
        db.checklists().save(list)
        db.checklists().save(item)
        assertEquals(listOf(list), db.checklists().checklists())
        assertEquals(listOf(item), db.checklists().items())
    }

    @Test
    fun aDeletedItemIsHiddenButItsRecordStays() = runTest {
        db.checklists().save(list)
        db.checklists().save(item)
        db.checklists().deleteItem(item.id, later)
        assertTrue(db.checklists().items().isEmpty())
        db.query("SELECT deleted_at, changed_at FROM items", null).use {
            assertTrue(it.moveToFirst())
            assertEquals(5_000, it.getLong(0))
            assertEquals(5_000, it.getLong(1))
        }
        db.checklists().restoreItem(item.id, later)
        assertEquals(item.text, db.checklists().items().single().text)
    }

    @Test
    fun deletingAChecklistHidesItsItems() = runTest {
        db.checklists().save(list)
        db.checklists().save(item)
        db.checklists().deleteChecklist(list.id, later)
        assertTrue(db.checklists().checklists().isEmpty())
        assertTrue(db.checklists().items().isEmpty())
    }

    @Test
    fun anItemMustBelongToAChecklist() {
        assertThrows(SQLiteConstraintException::class.java) { runTest { db.checklists().save(item) } }
    }

    @Test
    fun theSameItemAndDayMakeOneOccurrence() = runTest {
        db.checklists().save(list)
        db.checklists().save(item)
        val day = LocalDate.of(2026, 12, 1)
        val open = Occurrence(Occurrence.idFor(item.id, day), item.id, day, periodEnd = LocalDateTime.of(2026, 12, 7, 3, 0), state = RowState(before))
        db.occurrences().save(listOf(open))
        db.occurrences().save(listOf(open.copy(outcome = Outcome.DONE, doneAt = LocalDateTime.of(2026, 12, 1, 18, 5), state = RowState(later))))
        val saved = db.occurrences().forItem(item.id).single()
        assertEquals(Outcome.DONE, saved.outcome)
        assertEquals(LocalDateTime.of(2026, 12, 1, 18, 5), saved.doneAt)
        assertNotEquals(open.id, Occurrence.idFor(item.id, day.plusDays(7)))
    }
}
