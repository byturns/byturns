package io.github.byturns.app.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** An update must never lose data: a database made by any past version opens in this one with its rows intact. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ByturnsDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun everyPastVersionOpensWithItsDataIntact() = runTest {
        for (version in 1..ByturnsDatabase.VERSION) {
            val name = "from-$version.db"
            helper.createDatabase(name, version).use { db ->
                // Version 1 columns only. If a later version changes them, give that version its own rows here.
                db.execSQL("INSERT INTO checklists (id, name, kind, mode, colour, position, any_day, changed_at) VALUES ('c1', 'Chores', 'RECURRING', 'DO_CONFIRM', 'green', 0, 0, 1000)")
                db.execSQL("INSERT INTO items (id, checklist_id, text, note, position, rule, start_date, time, any_day, is_key, keep_until_done, changed_at) VALUES ('i1', 'c1', 'Water the plants', '', 0, 'FREQ=DAILY;INTERVAL=3', '2026-12-01', '18:00', 0, 1, 0, 1000)")
                db.execSQL("INSERT INTO occurrences (id, item_id, due_date, due_time, period_end, outcome, done_at, edited_later, changed_at) VALUES ('o1', 'i1', '2026-12-01', '18:00', '2026-12-02T03:00', 'DONE', '2026-12-01T18:05', 0, 2000)")
            }
            helper.runMigrationsAndValidate(name, ByturnsDatabase.VERSION, true, *ByturnsDatabase.MIGRATIONS).close()

            val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java, name)
                .addMigrations(*ByturnsDatabase.MIGRATIONS).build()
            val item = db.checklists().items().single()
            assertEquals("Water the plants", item.text)
            assertEquals("FREQ=DAILY;INTERVAL=3", item.schedule.rule)
            assertEquals("", item.tags)
            assertEquals(Hold(), item.hold)
            val occurrence = db.occurrences().forItem("i1").single()
            assertEquals(LocalDate.of(2026, 12, 1), occurrence.dueDate)
            assertEquals(Outcome.DONE, occurrence.outcome)
            db.close()
        }
    }
}
