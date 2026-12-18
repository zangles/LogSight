package io.github.zangles.logsight.parser

import io.github.zangles.logsight.model.LogLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class LogIndexerTest {

    @TempDir
    lateinit var dir: Path

    private fun write(text: String): Path = dir.resolve("laravel.log").also { Files.writeString(it, text) }

    @Test
    fun `finds every entry with its header and first line`() {
        val file = write(SampleLog.text())
        val index = LogIndexer.index(file)

        assertEquals(listOf(1, 2, 3, 4, 5, 12), index.entries.map { it.lineNumber })
        assertNull(index.entries[0].header)
        assertEquals(
            listOf("facturacion", "action/actions_customer", "clientes", "laravel", "app.dotted.channel"),
            index.entries.drop(1).map { it.header!!.channel },
        )
        assertEquals(
            listOf(LogLevel.UNKNOWN, LogLevel.INFO, LogLevel.INFO, LogLevel.WARNING, LogLevel.ERROR, LogLevel.DEBUG),
            index.entries.map { it.level },
        )
        assertEquals("2026-12-17 10:41:58.123456", index.entries[2].header!!.datetime)
        assertEquals("2026-12-17T10:43:00.000000+00:00", index.entries[5].header!!.datetime)
        assertEquals(Files.size(file), index.indexedBytes)
    }

    @Test
    fun `entries read back are exactly the file, accents included`() {
        val text = SampleLog.text()
        val file = write(text)
        val index = LogIndexer.index(file)

        val joined = index.entries.joinToString("") { LogReader.read(file, it) }
        assertEquals(text, joined)
        assertEquals(SampleLog.lines.subList(5, 7).joinToString("\n", postfix = "\n"), LogReader.read(file, index.entries[5]))
    }

    @Test
    fun `windows line breaks and a last line without one`() {
        val text = SampleLog.text("\r\n").removeSuffix("\r\n")
        val file = write(text)
        val index = LogIndexer.index(file)

        assertEquals(6, index.entries.size)
        assertEquals(text, index.entries.joinToString("") { LogReader.read(file, it) })
        assertEquals("Mensaje\r\nen dos líneas", EntryParser.parse(LogReader.read(file, index.entries[5])).message)
    }

    @Test
    fun `an empty file has no entries`() {
        assertEquals(0, LogIndexer.index(write("")).entries.size)
    }

    @Test
    fun `a line that only looks like a date is not an entry`() {
        val file = write("[2026-12-17 10:00:00] local.INFO: uno  \n[stacktrace]\n[2026-12-17] no es cabecera\n")
        assertEquals(1, LogIndexer.index(file).entries.size)
    }
}
