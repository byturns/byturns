package io.github.byturns.app.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.LocalDate

class FolderTest {
    private open class Pretend : Folder {
        val files = mutableMapOf<String, ByteArray>()
        override fun names() = files.keys.toList()
        override fun write(name: String, from: File) { files[name] = from.readBytes() }
        override fun read(name: String) = files.getValue(name).inputStream()
        override fun delete(name: String) { files.remove(name) }
    }

    private val names = BackupNames("byturns")
    private val day = LocalDate.of(2026, 12, 25)
    private fun made(text: String) = File.createTempFile("backup", null).apply { deleteOnExit(); writeText(text) }

    @Test fun keepsTheLast14AndLeavesOtherFilesAlone() {
        val folder = Pretend()
        val others = listOf("personal.md", "byturns-notes.json", "byturns-trial-2020-01-01.json", "byturns-2020-01-01 (1).json")
        others.forEach { folder.files[it] = byteArrayOf(1) }
        for (i in 0L until 20) folder.saveBackup(names, day.plusDays(i), made("$i"))
        assertTrue(folder.names().containsAll(others))
        assertEquals((6L until 20).map { names.on(day.plusDays(it)) }, (folder.names() - others.toSet()).sorted())
    }

    @Test fun aSecondBackupOnOneDayReplacesTheFirst() {
        val folder = Pretend()
        folder.saveBackup(names, day, made("morning"))
        folder.saveBackup(names, day, made("evening"))
        assertEquals("evening", folder.files.getValue("byturns-2026-12-25.json").decodeToString())
        assertEquals(1, folder.files.size)
    }

    /** A full disk, say. The old ones are all that is left, so none may go. */
    @Test fun aBadWriteDeletesNothing() {
        val folder = object : Pretend() {
            var full = false
            override fun write(name: String, from: File) { if (full) files[name] = byteArrayOf() else super.write(name, from) }
        }
        for (i in 0L until 14) folder.saveBackup(names, day.plusDays(i), made("$i"))
        folder.full = true
        assertThrows(IOException::class.java) { folder.saveBackup(names, day.plusDays(14), made("new")) }
        assertEquals(15, folder.files.size)
    }
}
