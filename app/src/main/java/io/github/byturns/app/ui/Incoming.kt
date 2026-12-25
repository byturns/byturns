package io.github.byturns.app.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import io.github.byturns.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** About 2,000 lines. More than that is not a checklist, and would be slow to preview. */
const val MAX_TEXT = 100_000

/** Text from outside the app, waiting for its preview. @property problem what to say if it couldn't be read. */
data class Incoming(val text: String, val problem: Int? = null)

/** The text file or the text another app sent, or null if the app was simply opened. */
suspend fun Intent.incoming(context: Context): Incoming? {
    val file = when (action) {
        Intent.ACTION_VIEW -> data
        Intent.ACTION_SEND -> getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { return checked(it.toString()) } ?: IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }
    return file?.let { readText(context.contentResolver, it) }
}

suspend fun readText(from: ContentResolver, file: Uri): Incoming = withContext(Dispatchers.IO) {
    try {
        // Only what another app hands over, never a path into this app's own files.
        if (file.scheme != ContentResolver.SCHEME_CONTENT) throw IOException("Not a content address")
        val text = from.openInputStream(file)?.reader()?.use { reader ->
            val read = CharArray(MAX_TEXT + 1)
            var length = 0
            while (length < read.size) length += reader.read(read, length, read.size - length).also { if (it < 0) return@use String(read, 0, length) }
            String(read)
        } ?: throw IOException("Nothing there")
        checked(text)
    } catch (_: IOException) {
        Incoming("", R.string.file_unreadable)
    } catch (_: SecurityException) { // The other app has taken back its permission.
        Incoming("", R.string.file_unreadable)
    }
}

private fun checked(text: String) = when {
    text.length > MAX_TEXT -> Incoming("", R.string.text_too_long)
    text.isBlank() || '\u0000' in text -> Incoming("", R.string.no_text_there)
    else -> Incoming(text)
}

fun shareText(context: Context, text: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
