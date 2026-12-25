package io.github.byturns.app.backup

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Pause
import io.github.byturns.app.data.Rotation
import io.github.byturns.app.data.RotationEntry
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.Section
import io.github.byturns.app.data.Store
import io.github.byturns.app.ui.unsaved
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader
import java.io.StringWriter
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupFileTest {
    private fun newDb() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private val db = newDb()
    private val other = newDb()
    private var now = ZonedDateTime.parse("2026-12-19T10:00Z[Europe/London]") // a Saturday
    private val store = Store(db) { now }

    @After fun close() { db.close(); other.close() }

    /** A bit of everything: history, a rotation part-way round, a pause, a setting, something deleted, and awkward text. */
    private suspend fun fill() {
        fun list(id: String, kind: ChecklistKind) = Checklist(id, name = id, kind = kind, colour = "green", position = 0, state = unsaved)
        store.saveChecklist(list("chores", ChecklistKind.RECURRING))
        for (room in listOf("bathroom", "kitchen", "landing")) store.saveChecklist(list(room, ChecklistKind.PROCEDURE))
        store.lists.save(Rotation("rooms", "Rooms", "e1", unsaved))
        listOf("bathroom", "kitchen", "landing").forEachIndexed { i, room -> store.lists.save(RotationEntry("e$i", "rooms", room, i, unsaved)) }
        store.saveSection(Section("s", "chores", "Upstairs", position = 0, state = unsaved))
        store.saveItem(Item("clean", "chores", "s", "Clean, \"properly\"", "Línea 1\nzwei 🧽", 0, Schedule("FREQ=WEEKLY;BYDAY=SA"), opensRotationId = "rooms", state = unsaved))
        store.saveItem(Item("gone", "chores", text = "Gone", position = 1, schedule = Schedule("FREQ=DAILY"), state = unsaved))
        store.deleteItem("gone")
        store.lists.save(Pause("p", "chores", LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 7), unsaved))
        store.saveSetting("day_start", "04:30")
        store.mark(store.history.forItem("clean").last().id, Outcome.DONE)
        now = now.plusWeeks(2)
        store.bringUpToDate()
    }

    private suspend fun backup(from: ByturnsDatabase = db) = StringWriter().also { BackupFile.write(from, now, it) }.toString()
    private fun String.tables() = substringAfter("\"tables\"")

    /** The plan's check for step 12. */
    @Test fun everythingComesBackInAnEmptyApp() = runTest {
        fill()
        val file = backup()
        val read = BackupFile.read(StringReader(file))
        assertEquals(listOf(4, 1), listOf(read.lists, read.items))
        BackupFile.restore(other, read)
        assertEquals(file.tables(), backup(other).tables())
        assertEquals("e2", other.checklists().rotation("rooms")!!.currentEntryId)
        assertEquals(db.occurrences().forItem("clean"), other.occurrences().forItem("clean"))
        assertEquals(3, other.occurrences().forItem("clean").size)
        assertEquals("Línea 1\nzwei 🧽", other.checklists().item("clean")!!.note)
        assertNotNull(other.checklists().item("gone")!!.state.deletedAt)
    }

    @Test fun restoringReplacesWhatIsThere() = runTest {
        fill()
        val file = backup()
        store.saveItem(Item("later", "chores", text = "Added later", position = 2, state = unsaved))
        store.deleteChecklist("chores")
        BackupFile.restore(db, BackupFile.read(StringReader(file)))
        assertEquals(file.tables(), backup().tables())
    }

    @Test fun aBadFileIsRefused() = runTest {
        fill()
        val file = backup()
        fun why(text: String) = assertThrows(BadBackupException::class.java) { BackupFile.read(StringReader(text)) }.why
        for (bad in listOf("", "hello", "[]", "{}", "{\"app\":\"other\",\"tables\":{}}", file.dropLast(200), file.replace("\"pauses\"", "\"x\""))) {
            assertEquals(bad.take(40), BadBackup.NOT_A_BACKUP, why(bad))
        }
        assertEquals(BadBackup.FROM_A_NEWER_VERSION, why(file.replace("\"schema\":${ByturnsDatabase.VERSION}", "\"schema\":99")))
    }

    @Test fun aRowThatDoesNotFitChangesNothing() = runTest {
        fill()
        val before = backup()
        val broken = BackupFile.read(StringReader(before.replace("\"item_id\":\"clean\"", "\"item_id\":\"nobody\"")))
        var failed = false
        try { BackupFile.restore(db, broken) } catch (e: android.database.sqlite.SQLiteException) { failed = true }
        assertTrue(failed)
        assertEquals(before.tables(), backup().tables())
    }

    @Test fun theCsvIsTheSameInEveryLanguage() = runTest {
        fill()
        fun csv() = StringWriter().also { HistoryCsv.write(db, it) }.toString()
        val usual = Locale.getDefault()
        val english = csv()
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        val arabic = csv()
        Locale.setDefault(usual)
        assertEquals(english, arabic)
        val lines = english.split("\r\n")
        assertEquals("checklist,section,item,due_date,due_time,outcome,value,done_at,edited_later,item_id", lines[0])
        assertEquals("chores,Upstairs,\"Clean, \"\"properly\"\"\",2026-12-19,,done,,2026-12-19T10:00,false,clean", lines[1])
        assertEquals("not_done", lines[2].substringAfter("2026-12-26,,").substringBefore(","))
        // Three times due, the header, and the end of the last line. The deleted item is left out.
        assertEquals(5, lines.size)
    }

    @Test fun aBackupFromBeforeTagsStillRestores() = runTest {
        fill()
        val old = StringWriter().also { BackupFile.write(db, now, it) }.toString().replace("\"schema\":${ByturnsDatabase.VERSION}", "\"schema\":1").replace(",\"tags\":\"\"", "")
        assertTrue("\"tags\"" !in old && "\"schema\":1" in old)
        BackupFile.restore(other, BackupFile.read(StringReader(old)))
        assertEquals(db.checklists().everyItem(), other.checklists().everyItem())
    }
}
