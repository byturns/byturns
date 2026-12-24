package io.github.byturns.app.schedule

import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Outcome.DONE
import io.github.byturns.app.data.Outcome.NOT_DONE
import io.github.byturns.app.data.Outcome.OPEN
import io.github.byturns.app.data.Outcome.SKIPPED
import io.github.byturns.app.data.RotationEntry
import io.github.byturns.app.data.RowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class RotationQueueTest {
    private val live = RowState(Instant.EPOCH)
    private val rooms = listOf("bathroom", "kitchen", "landing").mapIndexed { i, room -> RotationEntry(room, "rooms", "clean-$room", i, live) }

    private fun marked(room: String, outcome: Outcome) = LocalDate.of(2026, 12, 26).let {
        Occurrence("o", "i", it, periodEnd = it.plusDays(2).atTime(3, 0), outcome = outcome, procedureId = "clean-$room", state = live)
    }
    private fun after(current: String?, room: String, outcome: Outcome, before: Outcome = OPEN) =
        RotationQueue.turnAfter(rooms, current, marked(room, outcome), before)?.id

    @Test fun aNewQueueStartsAtTheTop() = assertEquals("bathroom", RotationQueue.current(rooms, null)?.id)
    @Test fun movesOnWhenDone() = assertEquals("kitchen", after("bathroom", "bathroom", DONE))
    @Test fun staysPutWhenNotDone() = assertEquals("bathroom", after("bathroom", "bathroom", NOT_DONE))
    @Test fun movesOnWhenSkipped() = assertEquals("kitchen", after("bathroom", "bathroom", SKIPPED))
    @Test fun goesBackToTheTopAfterTheLast() = assertEquals("bathroom", after("landing", "landing", DONE))
    @Test fun undoGivesTheTurnBack() = assertEquals("bathroom", after("kitchen", "bathroom", OPEN, before = DONE))
    @Test fun changingAnOldTurnLeavesTheQueueAlone() {
        assertEquals("landing", after("landing", "bathroom", DONE, before = NOT_DONE))
        assertEquals("landing", after("landing", "bathroom", NOT_DONE, before = DONE))
    }
    @Test fun doneToSkippedMovesOnlyOnce() = assertEquals("kitchen", after("kitchen", "bathroom", SKIPPED, before = DONE))

    @Test fun removingTheRoomWhoseTurnItIsPassesTheTurnOn() {
        val without = rooms.map { if (it.id == "kitchen") it.copy(state = live.copy(deletedAt = Instant.EPOCH)) else it }
        assertEquals("landing", RotationQueue.current(without, "kitchen")?.id)
    }

    @Test fun reorderingKeepsTheTurn() {
        val reordered = rooms.map { it.copy(position = 2 - it.position) }
        assertEquals("kitchen", RotationQueue.current(reordered, "kitchen")?.id)
        assertEquals("bathroom", RotationQueue.turnAfter(reordered, "kitchen", marked("kitchen", DONE), OPEN)?.id)
    }

    @Test fun anEmptyQueueHasNoTurn() = assertNull(RotationQueue.current(emptyList(), null))
}
