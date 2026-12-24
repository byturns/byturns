package io.github.byturns.app.data

import androidx.room.withTransaction
import java.time.LocalDate
import java.time.ZonedDateTime

/** Every change the screens make goes through here, so each one is dated and today's rows are kept in step. */
class Store(private val db: ByturnsDatabase, private val clock: () -> ZonedDateTime = ZonedDateTime::now) {
    val lists = db.checklists()
    val history = db.occurrences()
    val keeper = HistoryKeeper(db)

    /** In the phone's time zone as it is now, as that can change while the app is open. */
    fun now(): ZonedDateTime = clock()

    suspend fun bringUpToDate() = keeper.bringUpToDate(now())

    suspend fun mark(occurrenceId: String, outcome: Outcome) = keeper.mark(occurrenceId, outcome, now())

    suspend fun saveChecklist(checklist: Checklist) = change { now, today ->
        val old = lists.checklist(checklist.id)
        val position = old?.position ?: ((lists.checklists().maxOfOrNull { it.position } ?: -1) + 1)
        lists.save(checklist.copy(position = position, schedule = checklist.schedule.countedFrom(old?.schedule, today), state = RowState(now.toInstant())))
        if (old != null && old.schedule.differsFrom(checklist.schedule)) {
            lists.items().filter { it.checklistId == checklist.id && it.schedule.rule == null }.forEach { takeBackOpen(it, now, today) }
        }
    }

    suspend fun saveItem(item: Item) = change { now, today ->
        val old = lists.item(item.id)
        val moved = old != null && old.checklistId != item.checklistId
        val position = old?.position?.takeUnless { moved } ?: nextPosition(item.checklistId)
        lists.save(item.copy(position = position, schedule = item.schedule.countedFrom(old?.schedule, today), state = RowState(now.toInstant())))
        if (old != null && (moved || old.schedule.differsFrom(item.schedule))) takeBackOpen(old, now, today)
    }

    /** Saves a new order. Each item's section and place come from where it now is in the list. */
    suspend fun reorderItems(items: List<Item>) = change { now, _ ->
        val before = lists.items().associateBy { it.id }
        lists.saveItems(items.mapIndexed { i, item -> item.copy(position = i) }.filter { it != before[it.id] }.map { it.copy(state = RowState(now.toInstant())) })
    }

    suspend fun reorderChecklists(checklists: List<Checklist>) = change { now, _ ->
        lists.saveChecklists(checklists.mapIndexed { i, list -> list.copy(position = i, state = RowState(now.toInstant())) })
    }

    suspend fun saveSection(section: Section) = change { now, _ ->
        lists.saveSections(listOf(section.copy(state = RowState(now.toInstant()))))
    }

    suspend fun reorderSections(sections: List<Section>) = change { now, _ ->
        lists.saveSections(sections.mapIndexed { i, section -> section.copy(position = i, state = RowState(now.toInstant())) })
    }

    /** The section's items stay in the checklist, above the other sections. */
    suspend fun deleteSection(section: Section) = change { now, _ ->
        val state = RowState(now.toInstant())
        lists.saveItems(lists.items().filter { it.sectionId == section.id }.map { it.copy(sectionId = null, state = state) })
        lists.saveSections(listOf(section.copy(state = state.copy(deletedAt = now.toInstant()))))
    }

    suspend fun deleteItem(id: String) = change { now, _ -> lists.deleteItem(id, now.toInstant()) }
    suspend fun restoreItem(id: String) = change { now, _ -> lists.restoreItem(id, now.toInstant()) }
    suspend fun deleteChecklist(id: String) = change { now, _ -> lists.deleteChecklist(id, now.toInstant()) }
    suspend fun restoreChecklist(id: String) = change { now, _ -> lists.restoreChecklist(id, now.toInstant()) }

    suspend fun saveSetting(name: String, value: String) = lists.save(Setting(name, value, RowState(now().toInstant())))

    private suspend fun change(block: suspend (now: ZonedDateTime, today: LocalDate) -> Unit) = db.withTransaction {
        val now = now()
        block(now, keeper.engine().dayOf(now.toLocalDateTime()))
        keeper.bringUpToDate(now)
    }

    private suspend fun nextPosition(checklistId: String) =
        (lists.items().filter { it.checklistId == checklistId }.maxOfOrNull { it.position } ?: -1) + 1

    private suspend fun takeBackOpen(item: Item, now: ZonedDateTime, today: LocalDate) =
        history.takeBackOpen(item.id, item.keepUntilDone, today, now.toLocalDateTime(), now.toInstant())

    /** A new rule counts from today, unless it was given a first day. Changing only the time keeps the old count. */
    private fun Schedule.countedFrom(old: Schedule?, today: LocalDate): Schedule = when {
        old != null && old.rule == rule && old.anyDay == anyDay -> copy(start = start ?: old.start ?: today)
        old == null -> copy(start = start ?: today)
        else -> copy(start = start?.takeIf { it != old.start && it > today } ?: today)
    }

    private fun Schedule.differsFrom(other: Schedule) = copy(start = null) != other.copy(start = null)
}
