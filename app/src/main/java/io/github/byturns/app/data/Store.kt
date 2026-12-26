package io.github.byturns.app.data

import androidx.room.withTransaction
import io.github.byturns.app.backup.Backup
import io.github.byturns.app.backup.BackupFile
import java.time.LocalDate
import java.time.ZonedDateTime

/** Every change the screens make goes through here, so each one is dated and today's rows are kept in step. */
class Store(private val db: ByturnsDatabase, private val clock: () -> ZonedDateTime = ZonedDateTime::now) {
    val lists = db.checklists()
    val history = db.occurrences()
    val keeper = HistoryKeeper(db)
    private val changes = UndoHistory()
    val undoState get() = changes.state

    /** In the phone's time zone as it is now, as that can change while the app is open. */
    fun now(): ZonedDateTime = clock()

    suspend fun bringUpToDate() = keeper.bringUpToDate(now())

    suspend fun replaceWith(backup: Backup) {
        BackupFile.restore(db, backup)
        changes.clear()
        bringUpToDate()
    }

    suspend fun mark(occurrenceId: String, outcome: Outcome) = change(occurrenceId) { now, _ -> keeper.mark(occurrenceId, outcome, now) }

    /** Ticks an item before the day it is due. */
    suspend fun markEarly(itemId: String, due: LocalDate) = change(Occurrence.idFor(itemId, due)) { now, _ -> keeper.markEarly(itemId, due, now) }

    suspend fun undo() { changes.undo()?.let { putBack(it.before, instead = it.after) } }
    suspend fun redo() { changes.redo()?.let { putBack(it.after, instead = it.before) } }

    suspend fun saveChecklist(checklist: Checklist) = change { now, today ->
        val old = lists.checklist(checklist.id)
        val position = old?.position ?: ((lists.checklists().maxOfOrNull { it.position } ?: -1) + 1)
        val saved = checklist.copy(position = position, schedule = checklist.schedule.countedFrom(old?.schedule, today), state = RowState(now.toInstant()))
        if (saved.copy(state = old?.state ?: saved.state) == old) return@change
        lists.save(saved)
        if (old != null && old.schedule.differsFrom(checklist.schedule)) {
            lists.items().filter { it.checklistId == checklist.id && it.schedule.rule == null }.forEach { takeBackOpen(it, now, today) }
        }
    }

    suspend fun saveItem(item: Item) = change { now, today -> save(item, lists.item(item.id), now, today) }

    private suspend fun save(item: Item, old: Item?, now: ZonedDateTime, today: LocalDate) {
        val moved = old != null && old.checklistId != item.checklistId
        val position = old?.position?.takeUnless { moved } ?: nextPosition(item.checklistId)
        val saved = item.copy(position = position, schedule = item.schedule.countedFrom(old?.schedule, today), state = RowState(now.toInstant()))
        // Nothing was changed, so there is nothing to undo.
        if (saved.copy(state = old?.state ?: saved.state) == old) return
        lists.save(saved)
        if (old != null && (moved || old.schedule.differsFrom(item.schedule))) takeBackOpen(old, now, today)
    }

    /**
     * Saves lists, sections and items together, as one change to undo. Each new one goes last in its place, in the order given.
     *
     * @param items new ones, and changed ones that are there already.
     */
    suspend fun saveAll(checklists: List<Checklist>, sections: List<Section>, items: List<Item>) = change { now, today ->
        val state = RowState(now.toInstant())
        val lastList = lists.checklists().maxOfOrNull { it.position } ?: -1
        lists.saveChecklists(checklists.mapIndexed { i, list -> list.copy(position = lastList + 1 + i, schedule = list.schedule.countedFrom(null, today), state = state) })
        for ((listId, its) in sections.groupBy { it.checklistId }) {
            val last = lists.sections(listId).maxOfOrNull { it.position } ?: -1
            lists.saveSections(its.mapIndexed { i, section -> section.copy(position = last + 1 + i, state = state) })
        }
        val there = lists.items().associateBy { it.id }
        items.forEach { item -> there[item.id]?.let { save(item, it, now, today) } }
        for ((listId, its) in items.filter { it.id !in there }.groupBy { it.checklistId }) {
            val next = nextPosition(listId)
            lists.saveItems(its.mapIndexed { i, item -> item.copy(position = next + i, schedule = item.schedule.countedFrom(null, today), state = state) })
        }
    }

    /** Saves a new order. Each item's section and place come from where it now is in the list. */
    suspend fun reorderItems(items: List<Item>) = change { now, _ ->
        val before = lists.items().associateBy { it.id }
        lists.saveItems(items.mapIndexed { i, item -> item.copy(position = i) }.filter { it != before[it.id] }.map { it.copy(state = RowState(now.toInstant())) })
    }

    suspend fun reorderChecklists(checklists: List<Checklist>) = change { now, _ ->
        val saved = lists.checklists().associateBy { it.id }
        lists.saveChecklists(checklists.mapIndexedNotNull { i, list -> saved[list.id]?.takeIf { it.position != i }?.copy(position = i, state = RowState(now.toInstant())) })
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
    suspend fun deleteChecklist(id: String) = change { now, _ -> lists.deleteChecklist(id, now.toInstant()) }

    suspend fun saveSetting(name: String, value: String) = lists.save(Setting(name, value, RowState(now().toInstant())))

    /** Reads and saves in one go, so two quick taps can't undo each other. */
    suspend fun changeSetting(name: String, change: (String) -> String) = db.withTransaction { saveSetting(name, change(lists.setting(name).orEmpty())) }

    /** Every change goes through here, so every change can be undone. */
    private suspend fun change(marking: String? = null, block: suspend (now: ZonedDateTime, today: LocalDate) -> Unit) {
        val change = db.withTransaction {
            val now = now()
            keeper.bringUpToDate(now)
            val before = snapshot(listOfNotNull(marking))
            block(now, keeper.engine().dayOf(now.toLocalDateTime()))
            keeper.bringUpToDate(now)
            val after = snapshot(before.occurrences.keys + listOfNotNull(marking))
            Change(before.minus(after), after.minus(before))
        }
        if (change.before != change.after) changes.add(change)
    }

    /** @param alsoIds history rows to include even if they are settled. The open ones always are. */
    private suspend fun snapshot(alsoIds: Collection<String>) = Snapshot(
        lists.everyChecklist().associateBy { it.id }, lists.everySection().associateBy { it.id },
        lists.everyItem().associateBy { it.id }, lists.everyRotation().associateBy { it.id },
        // Older phones allow at most 999 values in one query.
        (alsoIds.chunked(500).flatMap { history.byIds(it) } + history.unsettled()).associateBy { it.id },
    )

    /** Puts rows back as they were. A row that didn't exist then gets a deletion marker. Each is dated now, as it is a new edit. */
    private suspend fun putBack(rows: Snapshot, instead: Snapshot) = db.withTransaction {
        val now = now()
        val at = now.toInstant()
        val gone = RowState(at, deletedAt = at)
        fun RowState.dated() = copy(changedAt = at)
        fun <T> all(wanted: Map<String, T>, there: Map<String, T>, date: (T) -> T, delete: (T) -> T) =
            wanted.values.map(date) + (there - wanted.keys).values.map(delete)
        lists.saveChecklists(all(rows.checklists, instead.checklists, { it.copy(state = it.state.dated()) }, { it.copy(state = gone) }))
        lists.saveSections(all(rows.sections, instead.sections, { it.copy(state = it.state.dated()) }, { it.copy(state = gone) }))
        lists.saveRotations(all(rows.rotations, instead.rotations, { it.copy(state = it.state.dated()) }, { it.copy(state = gone) }))
        lists.saveItems(all(rows.items, instead.items, { it.copy(state = it.state.dated()) }, { it.copy(state = gone) }))
        history.save(all(rows.occurrences, instead.occurrences, { it.copy(state = it.state.dated()) }, { it.copy(state = gone) }))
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
        else -> copy(start = start?.takeIf { it > today } ?: today)
    }

    /** @param new its first day only counts if it was given one. */
    private fun Schedule.differsFrom(new: Schedule) = this != new.copy(start = new.start ?: start)
}
