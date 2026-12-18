package io.github.zangles.logsight.parser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class LogTailTest {

    @TempDir
    lateinit var dir: Path

    private val file: Path get() = dir.resolve("laravel.log")

    private fun append(text: String) {
        Files.writeString(file, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    }

    @Test
    fun `new entries are added and the last one is read again as it grows`() {
        append("[2026-12-17 10:00:00] local.INFO: uno  \n")
        append("[2026-12-17 10:00:01] local.ERROR: dos {\"exception\":\"[object] (E(code: 0): x at /a.php:1)\n")
        val first = LogIndexer.index(file)
        assertEquals(2, first.entries.size)

        // The trace of the second entry goes on, and a third entry starts but is cut mid-line.
        append("[stacktrace]\n#0 {main}\n\"} \n[2026-12-17 10:0")
        val second = LogTail.update(file, first)!!
        assertEquals(1, second.firstChanged)
        assertEquals(2, second.index.entries.size) // the cut line is not a header yet
        assertEquals(LogIndexer.index(file), second.index)

        append("0:02] local.INFO: tres  \n")
        val third = LogTail.update(file, second.index)!!
        assertEquals(1, third.firstChanged)
        assertEquals(listOf(1, 2, 6), third.index.entries.map { it.lineNumber })
        assertEquals(LogIndexer.index(file), third.index)
        assertEquals(1, EntryParser.parse(LogReader.read(file, third.index.entries[1])).exceptions.size)
    }

    @Test
    fun `nothing added, nothing changed`() {
        append("[2026-12-17 10:00:00] local.INFO: uno  \n")
        val index = LogIndexer.index(file)
        val update = LogTail.update(file, index)!!
        assertFalse(update.changed)
        assertEquals(index, update.index)
    }

    @Test
    fun `a file that shrank or was rewritten must be read again`() {
        append("[2026-12-17 10:00:00] local.INFO: uno  \n[2026-12-17 10:00:01] local.INFO: dos  \n")
        val index = LogIndexer.index(file)

        Files.writeString(file, "[2026-12-18 00:00:00] local.INFO: nuevo  \n")
        assertNull(LogTail.update(file, index))

        Files.writeString(file, "[2026-12-17 10:00:00] local.INFO: uno  \n[2026-12-18 09:00:00] local.WARNING: otro, más largo  \n")
        assertNull(LogTail.update(file, index))
    }

    @Test
    fun `an empty file that starts to fill`() {
        append("")
        val empty = LogIndexer.index(file)
        append("[2026-12-17 10:00:00] local.INFO: uno  \n")
        val update = LogTail.update(file, empty)!!
        assertTrue(update.changed)
        assertEquals(0, update.firstChanged)
        assertEquals(1, update.index.entries.size)
    }
}
