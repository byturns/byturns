package io.github.byturns.app.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Where automatic backups go. */
interface Folder {
    fun names(): List<String>
    /** Replaces a file with the same name. */
    fun write(name: String, from: File)
    fun read(name: String): InputStream
    fun delete(name: String)
}

/** A folder the user picked. The app can reach only that one. */
class PickedFolder(context: Context, private val tree: Uri) : Folder {
    private val files = context.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(tree)

    private fun all(): Map<String, Uri> {
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID)
        val rows = files.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root), columns, null, null, null) ?: throw IOException("No answer from the folder")
        return rows.use { buildMap { while (it.moveToNext()) put(it.getString(0), DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(1))) } }
    }

    private fun find(name: String) = all()[name] ?: throw FileNotFoundException(name)

    override fun names() = all().keys.toList()

    override fun write(name: String, from: File) {
        val file = all()[name]
            ?: DocumentsContract.createDocument(files, DocumentsContract.buildDocumentUriUsingTree(tree, root), "application/json", name)
            ?: throw IOException("Can't make $name")
        val out = files.openOutputStream(file, "wt") ?: throw IOException("Can't write $name")
        out.use { to -> from.inputStream().use { it.copyTo(to) } }
    }

    override fun read(name: String) = files.openInputStream(find(name)) ?: throw IOException("Can't read $name")

    override fun delete(name: String) { DocumentsContract.deleteDocument(files, find(name)) }
}

/** The app's own files are the only ones ever deleted: a name it wouldn't have given is left alone. */
class BackupNames(private val prefix: String) {
    private val ours = Regex(Regex.escape(prefix) + """-\d{4}-\d{2}-\d{2}\.json""")

    fun on(day: java.time.LocalDate) = "$prefix-$day.json"
    fun tooOld(names: List<String>) = names.filter(ours::matches).sortedDescending().drop(KEEP)

    companion object { const val KEEP = 14 }
}

/** Writes today's backup, reads it back to be sure, and only then deletes the oldest. */
fun Folder.saveBackup(names: BackupNames, day: java.time.LocalDate, backup: File) {
    val name = names.on(day)
    write(name, backup)
    val same = read(name).use { saved -> backup.inputStream().use { made -> saved.readBytes().contentEquals(made.readBytes()) } }
    if (!same) throw IOException("$name isn't what was written")
    names.tooOld(names()).forEach(::delete)
}
