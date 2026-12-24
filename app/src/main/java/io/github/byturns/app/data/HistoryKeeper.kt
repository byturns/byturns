package io.github.byturns.app.data

import androidx.room.withTransaction
import io.github.byturns.app.schedule.DaySettings
import io.github.byturns.app.schedule.ItemHistory
import io.github.byturns.app.schedule.RotationQueue
import io.github.byturns.app.schedule.ScheduleEngine
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

/** Runs the schedule engine over the database. Each change is saved whole or not at all. */
class HistoryKeeper(private val db: ByturnsDatabase) {
    private val lists = db.checklists()
    private val history = db.occurrences()

    /** Call when the app opens, when a day ends, and after a list, rule or pause changes. */
    suspend fun bringUpToDate(now: ZonedDateTime) = db.withTransaction {
        val engine = engine()
        val checklists = lists.checklists().associateBy { it.id }
        val pauses = lists.pauses()
        val turns = lists.rotations().associate { it.id to RotationQueue.current(lists.allEntries(it.id), it.currentEntryId)?.procedureId }
        val unsettled = history.unsettled().groupBy { it.itemId }
        val latest = history.latestDueDates().associate { it.itemId to it.dueDate }

        val changed = lists.items().flatMap { item ->
            engine.bringUpToDate(
                item, checklists.getValue(item.checklistId), pauses,
                ItemHistory(unsettled[item.id].orEmpty(), latest[item.id]),
                now.toLocalDateTime(), now.toInstant(), item.opensRotationId?.let(turns::get),
            )
        }
        history.save(changed)
    }

    /** Ticks, skips, unticks or corrects one occurrence, and moves its rotation on or back. */
    suspend fun mark(occurrenceId: String, outcome: Outcome, now: ZonedDateTime) {
        db.withTransaction {
            val before = requireNotNull(history.byId(occurrenceId)) { "No occurrence $occurrenceId" }
            val item = requireNotNull(lists.item(before.itemId))
            val after = engine().mark(before, item, outcome, now.toLocalDateTime(), now.toInstant())
            history.save(listOf(after))

            val rotation = item.opensRotationId?.let { lists.rotation(it) } ?: return@withTransaction
            val turn = RotationQueue.turnAfter(lists.allEntries(rotation.id), rotation.currentEntryId, after, before.outcome)
            if (turn?.id != rotation.currentEntryId) {
                lists.save(rotation.copy(currentEntryId = turn?.id, state = rotation.state.copy(changedAt = now.toInstant())))
            }
        }
    }

    private suspend fun engine(): ScheduleEngine {
        val standard = DaySettings()
        return ScheduleEngine(
            DaySettings(
                dayStart = lists.setting(DAY_START)?.let(LocalTime::parse) ?: standard.dayStart,
                weekStart = lists.setting(WEEK_START)?.let(DayOfWeek::valueOf) ?: standard.weekStart,
            ),
        )
    }

    companion object {
        const val DAY_START = "day_start"
        const val WEEK_START = "week_start"
    }
}
