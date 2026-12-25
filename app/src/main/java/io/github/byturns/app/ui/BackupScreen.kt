package io.github.byturns.app.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.backup.BadBackup
import io.github.byturns.app.backup.BadBackupException
import io.github.byturns.app.backup.Backup
import io.github.byturns.app.backup.BackupNames
import io.github.byturns.app.backup.BackupState
import io.github.byturns.app.backup.Every
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

@Composable
fun BackupScreen(model: AppViewModel, nav: Navigator) {
    val state by model.backups.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val messages = remember { SnackbarHostState() }
    var chosen by remember { mutableStateOf<Backup?>(null) }
    fun say(message: Int) { scope.launch { messages.currentSnackbarData?.dismiss(); messages.showSnackbar(res.getString(message)) } }

    val pickFolder = rememberLauncherForActivityResult(OpenDocumentTree()) { folder: Uri? ->
        if (folder != null) model.launch { model.backups.useFolder(folder); say(if (model.backups.state.value.failed) R.string.backup_failed else R.string.backed_up) }
    }
    val pickFile = rememberLauncherForActivityResult(OpenDocument()) { file: Uri? ->
        if (file != null) model.launch {
            try { chosen = model.backups.read(file) }
            catch (e: BadBackupException) { say(if (e.why == BadBackup.FROM_A_NEWER_VERSION) R.string.backup_too_new else R.string.not_a_backup) }
            catch (_: IOException) { say(R.string.file_unreadable) }
        }
    }
    val saveCsv = rememberLauncherForActivityResult(CreateDocument("text/csv")) { file: Uri? ->
        if (file != null) model.launch { try { model.backups.saveCsv(file); say(R.string.csv_saved) } catch (_: IOException) { say(R.string.file_unwritable) } }
    }

    Scaffold(topBar = { BackBar(stringResource(R.string.backups), nav::back) }, snackbarHost = { SnackbarHost(messages) }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            FieldLabel(R.string.automatic_backup)
            ValueRow(R.string.backup_folder, state.folder ?: stringResource(R.string.backup_no_folder)) { pickFolder.launch(null) }
            if (state.folder != null) {
                Text(stringResource(R.string.backup_only_here), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val often = mapOf(Every.DAY to stringResource(R.string.every_day), Every.WEEK to stringResource(R.string.every_week))
                Choice(R.string.backup_how_often, often.getValue(state.every), often.toList(), stringResource(R.string.backup_keeps, often.getValue(state.every), BackupNames.KEEP)) { model.backups.setEvery(it) }
                ValueRow(R.string.back_up_now, lastBackup(state)) { model.launch { say(if (model.backups.backUp()) R.string.backed_up else R.string.backup_failed) } }
                if (state.failed) Text(stringResource(R.string.backup_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            FieldLabel(R.string.files)
            ValueRow(R.string.send_backup, stringResource(R.string.send_backup_note)) {
                model.launch {
                    val file = model.backups.fileToSend()
                    val send = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(null, file)
                    context.startActivity(Intent.createChooser(send, null))
                }
            }
            ValueRow(R.string.save_csv, stringResource(R.string.save_csv_note)) { saveCsv.launch("byturns-history.csv") }
            // Any kind of file, as many apps don't know that this one is JSON.
            ValueRow(R.string.restore_backup, stringResource(R.string.restore_backup_note)) { pickFile.launch(arrayOf("*/*")) }
            if (state.canUndoRestore) ValueRow(R.string.undo_restore, stringResource(R.string.undo_restore_note)) { model.launch { model.backups.undoRestore(); say(R.string.restore_undone) } }
        }
    }
    chosen?.let { backup ->
        AlertDialog(
            { chosen = null },
            title = { Text(stringResource(R.string.restore_question)) },
            text = {
                Text(stringResource(
                    R.string.restore_about, dayAndTime(backup.savedAt), pluralStringResource(R.plurals.list_count, backup.lists, backup.lists),
                    pluralStringResource(R.plurals.item_count, backup.items, backup.items), pluralStringResource(R.plurals.history_count, backup.history, backup.history),
                ))
            },
            confirmButton = { TextButton({ chosen = null; model.launch { model.backups.restore(backup); say(R.string.restored) } }) { Text(stringResource(R.string.restore)) } },
            dismissButton = { TextButton({ chosen = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun lastBackup(state: BackupState) = state.lastAt?.let { stringResource(R.string.last_backup, dayAndTime(it)) } ?: stringResource(R.string.no_backup_yet)

@Composable
private fun dayAndTime(at: Instant) = at.atZone(ZoneId.systemDefault()).let { stringResource(R.string.day_at_time, shortDate(it.toLocalDate()), clock(it.toLocalTime())) }
