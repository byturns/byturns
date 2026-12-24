package io.github.byturns.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import java.time.Instant
import java.time.LocalDate

/*
 * There is no @Delete here on purpose: deleting sets the deletion marker. Anything saved must carry a new changedAt.
 */

@Dao
interface ChecklistDao {
    @Upsert suspend fun save(checklist: Checklist)
    @Upsert suspend fun save(section: Section)
    @Upsert suspend fun save(item: Item)
    @Upsert suspend fun save(rotation: Rotation)
    @Upsert suspend fun save(entry: RotationEntry)
    @Upsert suspend fun save(pause: Pause)
    @Upsert suspend fun save(setting: Setting)

    @Query("SELECT * FROM checklists WHERE deleted_at IS NULL ORDER BY position")
    suspend fun checklists(): List<Checklist>

    @Query("SELECT * FROM sections WHERE deleted_at IS NULL AND checklist_id = :checklistId ORDER BY position")
    suspend fun sections(checklistId: String): List<Section>

    /** Leaves out the items of a deleted checklist too. */
    @Query(
        "SELECT items.* FROM items JOIN checklists ON checklists.id = items.checklist_id " +
            "WHERE items.deleted_at IS NULL AND checklists.deleted_at IS NULL " +
            "ORDER BY checklists.position, items.position",
    )
    suspend fun items(): List<Item>

    /** Deleted ones too, so old history can still be corrected. */
    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: String): Item?

    @Query("SELECT * FROM rotations WHERE deleted_at IS NULL")
    suspend fun rotations(): List<Rotation>

    @Query("SELECT * FROM rotations WHERE deleted_at IS NULL AND id = :id")
    suspend fun rotation(id: String): Rotation?

    /** Deleted ones too: a deleted entry's place says who comes after it. */
    @Query("SELECT * FROM rotation_entries WHERE rotation_id = :rotationId ORDER BY position")
    suspend fun allEntries(rotationId: String): List<RotationEntry>

    @Query("SELECT * FROM pauses WHERE deleted_at IS NULL")
    suspend fun pauses(): List<Pause>

    @Query("SELECT value FROM settings WHERE deleted_at IS NULL AND name = :name")
    suspend fun setting(name: String): String?

    @Query("UPDATE checklists SET deleted_at = :now, changed_at = :now WHERE id = :id AND deleted_at IS NULL")
    suspend fun deleteChecklist(id: String, now: Instant)

    @Query("UPDATE items SET deleted_at = :now, changed_at = :now WHERE id = :id AND deleted_at IS NULL")
    suspend fun deleteItem(id: String, now: Instant)

    /** For undo. */
    @Query("UPDATE items SET deleted_at = NULL, changed_at = :now WHERE id = :id")
    suspend fun restoreItem(id: String, now: Instant)
}

@Dao
interface OccurrenceDao {
    @Upsert suspend fun save(occurrences: List<Occurrence>)

    @Query("SELECT * FROM occurrences WHERE deleted_at IS NULL AND item_id = :itemId ORDER BY due_date")
    suspend fun forItem(itemId: String): List<Occurrence>

    @Query("SELECT * FROM occurrences WHERE deleted_at IS NULL AND due_date BETWEEN :from AND :to ORDER BY due_date")
    suspend fun between(from: LocalDate, to: LocalDate): List<Occurrence>

    @Query("SELECT * FROM occurrences WHERE deleted_at IS NULL AND id = :id")
    suspend fun byId(id: String): Occurrence?

    /** The rows that can still change by themselves. */
    @Query("SELECT * FROM occurrences WHERE deleted_at IS NULL AND outcome IN ('OPEN', 'PAUSED') ORDER BY due_date")
    suspend fun unsettled(): List<Occurrence>

    /** Counts deleted rows too, so a deleted one is not filled in again. */
    @Query("SELECT item_id, MAX(due_date) AS due_date FROM occurrences GROUP BY item_id")
    suspend fun latestDueDates(): List<LatestDueDate>
}

data class LatestDueDate(
    @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "due_date") val dueDate: LocalDate,
)
