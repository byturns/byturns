package io.github.byturns.app.data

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

    @Query("SELECT * FROM rotations WHERE deleted_at IS NULL")
    suspend fun rotations(): List<Rotation>

    @Query("SELECT * FROM rotation_entries WHERE deleted_at IS NULL AND rotation_id = :rotationId ORDER BY position")
    suspend fun entries(rotationId: String): List<RotationEntry>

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

    @Query("SELECT * FROM occurrences WHERE deleted_at IS NULL AND outcome = 'OPEN' ORDER BY due_date")
    suspend fun open(): List<Occurrence>
}
