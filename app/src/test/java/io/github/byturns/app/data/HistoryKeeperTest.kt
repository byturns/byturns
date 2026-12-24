package io.github.byturns.app.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.system.measureTimeMillis

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HistoryKeeperTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private val keeper = HistoryKeeper(db)
    private val made = RowState(Instant.EPOCH)
    private val chores = Checklist(id = "chores", name = "Chores", kind = ChecklistKind.RECURRING, colour = "green", position = 0, state = made)

    @After fun close() = db.close()

    private fun on(date: String) = ZonedDateTime.parse("${date}T10:00Z[Europe/London]")
    private fun daily(id: String, start: String) =
        Item(id = id, checklistId = "chores", text = id, position = 0, schedule = Schedule("FREQ=DAILY", LocalDate.parse(start)), state = made)

    @Test
    fun aRoomEachWeekend() = runTest {
        val lists = db.checklists()
        lists.save(chores)
        lists.save(Rotation("rooms", "Rooms", state = made))
        for ((i, room) in listOf("bathroom", "kitchen", "landing").withIndex()) {
            lists.save(Checklist(id = room, name = room, kind = ChecklistKind.PROCEDURE, colour = "green", position = i, state = made))
            lists.save(RotationEntry("turn-$room", "rooms", room, i, made))
        }
        lists.save(Item("clean", "chores", text = "Clean a room", position = 0, opensRotationId = "rooms", state = made,
            schedule = Schedule("FREQ=WEEKLY;BYDAY=SA", LocalDate.of(2026, 12, 1))))
        suspend fun latest() = db.occurrences().forItem("clean").last()

        keeper.bringUpToDate(on("2026-12-05"))
        assertEquals("bathroom", latest().procedureId)
        keeper.mark(latest().id, Outcome.DONE, on("2026-12-05"))

        keeper.bringUpToDate(on("2026-12-12")) // the kitchen's turn, left undone
        assertEquals("kitchen", latest().procedureId)
        keeper.bringUpToDate(on("2026-12-19"))
        assertEquals("kitchen", latest().procedureId)
        keeper.mark(latest().id, Outcome.SKIPPED, on("2026-12-19"))

        keeper.bringUpToDate(on("2026-12-26"))
        assertEquals("landing", latest().procedureId)
        assertEquals(
            listOf("bathroom" to Outcome.DONE, "kitchen" to Outcome.NOT_DONE, "kitchen" to Outcome.SKIPPED, "landing" to Outcome.OPEN),
            db.occurrences().forItem("clean").map { it.procedureId to it.outcome },
        )
    }

    @Test
    fun openingTheAppTwiceAddsNothing() = runTest {
        db.checklists().save(chores)
        db.checklists().save(daily("water", "2026-12-18"))
        keeper.bringUpToDate(on("2026-12-23"))
        val first = db.occurrences().forItem("water")
        keeper.bringUpToDate(on("2026-12-23").plusHours(1))
        assertEquals(first, db.occurrences().forItem("water"))
        assertEquals(6, first.size)
    }

    @Test
    fun theDayStartSettingIsUsed() = runTest {
        db.checklists().save(chores)
        db.checklists().save(daily("water", "2026-12-22"))
        db.checklists().save(Setting(HistoryKeeper.DAY_START, "11:00", made))
        keeper.bringUpToDate(on("2026-12-23"))
        assertEquals(listOf(LocalDate.of(2026, 12, 22)), db.occurrences().forItem("water").map { it.dueDate })
    }

    /** 200 items with a year behind them. A phone is slower than this computer, so the real check is on the phone in step 8. */
    @Test
    fun aBigListIsQuick() = runTest {
        db.checklists().save(chores)
        repeat(200) { db.checklists().save(daily("item-$it", "2025-12-24")) }
        keeper.bringUpToDate(on("2026-12-23"))
        val nextDay = measureTimeMillis { keeper.bringUpToDate(on("2026-12-24")) }
        println("NEXT_DAY_MS=$nextDay")
        assertTrue("took $nextDay ms", nextDay < 1_000)
    }
}
