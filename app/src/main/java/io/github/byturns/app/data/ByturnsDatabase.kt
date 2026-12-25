package io.github.byturns.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration

@Database(
    entities = [
        Checklist::class, Section::class, Item::class, Rotation::class, RotationEntry::class,
        Occurrence::class, Pause::class, Setting::class,
    ],
    version = ByturnsDatabase.VERSION,
)
@TypeConverters(Converters::class)
abstract class ByturnsDatabase : RoomDatabase() {
    abstract fun checklists(): ChecklistDao
    abstract fun occurrences(): OccurrenceDao

    companion object {
        const val VERSION = 3
        const val FILE_NAME = "byturns.db"

        /**
         * One entry for each change of [VERSION]. There is no fallback that wipes the data: if a migration is
         * missing, the app stops with an error and the data stays as it was.
         */
        val MIGRATIONS: Array<Migration> = arrayOf(
            Migration(1, 2) { it.execSQL("ALTER TABLE items ADD COLUMN tags TEXT NOT NULL DEFAULT ''") },
            Migration(2, 3) {
                it.execSQL("ALTER TABLE items ADD COLUMN reminder_days_before INTEGER")
                it.execSQL("ALTER TABLE items ADD COLUMN reminder_time TEXT")
            },
        )

        fun open(context: Context): ByturnsDatabase =
            Room.databaseBuilder(context, ByturnsDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
