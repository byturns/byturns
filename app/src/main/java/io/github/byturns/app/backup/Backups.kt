package io.github.byturns.app.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.byturns.app.BuildConfig
import io.github.byturns.app.ByturnsApp
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

enum class Every(val days: Long) { DAY(1), WEEK(7) }

/** @property folder its path as the user would know it. Null until one is picked. */
data class BackupState(val folder: String?, val every: Every, val lastAt: Instant?, val failed: Boolean, val canUndoRestore: Boolean)

/**
 * Backing up, sending and restoring.
 *
 * What is kept here, such as the folder, belongs to this phone, so it isn't in the database or in a backup.
 */
class Backups(private val context: Context, private val db: ByturnsDatabase, private val store: Store) {
    private val saved = context.getSharedPreferences("backups", Context.MODE_PRIVATE)
    private val names = BackupNames(if (BuildConfig.TRIAL) "byturns-trial" else "byturns")
    private val beforeRestore = File(context.filesDir, "before-restore.json")
    private val oneAtATime = Mutex()
    private val _state = MutableStateFlow(readState())
    val state = _state.asStateFlow()

    private fun tree() = saved.getString(FOLDER, null)?.let(Uri::parse)

    private fun readState() = BackupState(
        tree()?.let { DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifEmpty { "/" } },
        saved.getString(EVERY, null)?.let(Every::valueOf) ?: Every.DAY,
        saved.getLong(LAST_AT, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli), saved.getBoolean(FAILED, false), beforeRestore.exists(),
    )

    /** Starts automatic backups, the first one straight away. */
    suspend fun useFolder(folder: Uri) {
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val old = tree()
        context.contentResolver.takePersistableUriPermission(folder, both)
        saved.edit { putString(FOLDER, folder.toString()); remove(LAST_AT); remove(FAILED) }
        if (old != null && old != folder && context.contentResolver.persistedUriPermissions.any { it.uri == old }) context.contentResolver.releasePersistableUriPermission(old, both)
        backUp()
        schedule()
    }

    fun setEvery(every: Every) {
        saved.edit { putString(EVERY, every.name) }
        _state.value = readState()
        schedule()
    }

    private fun schedule() {
        val every = readState().every.days
        val work = PeriodicWorkRequestBuilder<BackupWorker>(every, TimeUnit.DAYS).setInitialDelay(every, TimeUnit.DAYS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, work)
    }

    /** @return false if it failed. The state says so until one works, so the user finds out. */
    suspend fun backUp(): Boolean = oneAtATime.withLock {
        withContext(Dispatchers.IO) {
            val tree = tree() ?: return@withContext true
            val made = File(context.cacheDir, "automatic.json")
            val ok = try {
                make(made)
                PickedFolder(context, tree).saveBackup(names, store.now().toLocalDate(), made)
                true
            } catch (e: IOException) {
                false.also { Log.w("Byturns", "Backup failed", e) }
            } catch (e: SecurityException) { // The app may no longer use the folder.
                false.also { Log.w("Byturns", "Backup failed", e) }
            } catch (e: IllegalArgumentException) { // The folder is gone.
                false.also { Log.w("Byturns", "Backup failed", e) }
            } finally {
                made.delete()
            }
            saved.edit { putBoolean(FAILED, !ok); if (ok) putLong(LAST_AT, store.now().toInstant().toEpochMilli()) }
            _state.value = readState()
            ok
        }
    }

    private suspend fun make(file: File) = file.bufferedWriter().use { BackupFile.write(db, store.now(), it) }

    /** A backup for the Share menu. The app that receives it can read this file and no other. */
    suspend fun fileToSend(): Uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
        val file = File(folder, names.on(store.now().toLocalDate()))
        make(file)
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    suspend fun saveCsv(to: Uri) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(to, "wt") ?: throw IOException("Can't write the file")
        out.bufferedWriter().use { HistoryCsv.write(db, it) }
    }

    suspend fun read(from: Uri): Backup = withContext(Dispatchers.IO) {
        val file = context.contentResolver.openInputStream(from) ?: throw BadBackupException(BadBackup.NOT_A_BACKUP)
        file.bufferedReader().use(BackupFile::read)
    }

    /** Keeps what was there, in case it was the wrong file. */
    suspend fun restore(backup: Backup) = withContext(Dispatchers.IO) {
        val copy = File(context.filesDir, "before-restore.new")
        make(copy)
        store.replaceWith(backup)
        if (!copy.renameTo(beforeRestore)) throw IOException("Can't keep the copy")
        _state.value = readState()
    }

    suspend fun undoRestore() = withContext(Dispatchers.IO) {
        store.replaceWith(beforeRestore.bufferedReader().use(BackupFile::read))
        beforeRestore.delete()
        _state.value = readState()
    }

    private companion object {
        const val FOLDER = "folder"
        const val EVERY = "every"
        const val LAST_AT = "last_at"
        const val FAILED = "failed"
    }
}

class BackupWorker(context: Context, work: WorkerParameters) : CoroutineWorker(context, work) {
    override suspend fun doWork(): Result = when {
        (applicationContext as ByturnsApp).backups.backUp() -> Result.success()
        runAttemptCount < 3 -> Result.retry()
        else -> Result.failure()
    }
}
