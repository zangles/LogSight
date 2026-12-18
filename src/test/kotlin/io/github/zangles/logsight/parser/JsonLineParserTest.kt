package io.github.zangles.logsight.parser

import io.github.zangles.logsight.json.JsonNumber
import io.github.zangles.logsight.json.JsonObject
import io.github.zangles.logsight.json.JsonString
import io.github.zangles.logsight.model.LogLevel
import io.github.zangles.logsight.source.SourceLocator
import io.github.zangles.logsight.ui.detail.EntryView
import io.github.zangles.logsight.ui.detail.VendorFramesRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class JsonLineParserTest {

    @TempDir
    lateinit var dir: Path

    /** Lines as Monolog's JsonFormatter writes them, from samples/laravel-json.log. */
    private val sample: Path = Path.of("samples", "laravel-json.log")

    @Test
    fun `every line of the sample is an entry`() {
        val index = LogIndexer.index(sample)
        assertEquals(11, index.entries.size)
        assertEquals((1..11).toList(), index.entries.map { it.lineNumber })
        assertEquals(
            listOf("INFO", "INFO", "DEBUG", "NOTICE", "WARNING", "WARNING", "ERROR", "ERROR", "CRITICAL", "EMERGENCY", "INFO"),
            index.entries.map { it.level.name },
        )
        assertEquals("facturacion", index.entries[1].header!!.channel)
        assertEquals("2026-12-18T09:15:02.481233+00:00", index.entries[0].header!!.datetime)
    }

    @Test
    fun `message, context and extra, the empty ones left out`() {
        val index = LogIndexer.index(sample)
        LogReader(sample).use { reader ->
            val second = EntryParser.parse(reader.read(index.entries[1]))
            assertEquals("Cambio de estado", second.message)
            assertEquals(JsonString("pagada"), (second.context as JsonObject)["estado"])
            assertEquals(JsonString("a1b2c3d"), (second.extra as JsonObject)["uid"])

            val multiline = EntryParser.parse(reader.read(index.entries[5]))
            assertEquals("Respuesta del proveedor:\nstatus=503\nretry-after=30", multiline.message)
            assertNull(multiline.extra)

            val last = EntryParser.parse(reader.read(index.entries[10]))
            assertNull(last.context)
            assertNull(last.extra)
        }
    }

    @Test
    fun `an exception object with its trace and the previous one`() {
        val index = LogIndexer.index(sample)
        val entry = LogReader(sample).use { EntryParser.parse(it.read(index.entries[7])) }

        assertEquals(LogLevel.ERROR, entry.header!!.level)
        assertEquals(JsonNumber("4521"), (entry.context as JsonObject)["pedido_id"])
        val (thrown, previous) = entry.exceptions
        assertEquals("App\\Exceptions\\FacturaException", thrown.className)
        assertEquals("42", thrown.code)
        assertEquals("C:/code/shop/app/Services/FacturaService.php", thrown.file)
        assertEquals(88, thrown.line)
        assertEquals(10, thrown.frames.size)
        assertEquals("C:/code/shop/app/Http/Controllers/FacturaController.php", thrown.frames[0].file)
        assertEquals(41, thrown.frames[0].line)
        assertEquals("", thrown.frames[0].call)

        assertEquals("PDOException", previous.className)
        assertEquals("23000", previous.code)
        assertEquals(3, previous.frames.size)

        // The context tab shows the exception without its trace, which has a tab of its own.
        val view = EntryView.build(entry, 8, SourceLocator(null))
        assertTrue("\"class\": \"PDOException\"" in view.contextJson!!)
        assertTrue("\"trace\"" !in view.contextJson)
        assertEquals(1 + 1 + 10 + 1 + 1 + 3, view.trace.count { it !is VendorFramesRow } + view.trace.filterIsInstance<VendorFramesRow>().sumOf { it.frames.size })
    }

    @Test
    fun `an exception object without trace`() {
        val index = LogIndexer.index(sample)
        val entry = LogReader(sample).use { EntryParser.parse(it.read(index.entries[6])) }
        val exception = entry.exceptions.single()
        assertEquals("InvalidArgumentException", exception.className)
        assertEquals(232, exception.line)
        assertTrue(exception.frames.isEmpty())
    }

    @Test
    fun `numeric level, Monolog 1 date and lines that are not entries`() {
        val text = listOf(
            """{"message":"uno","context":[],"level":400,"channel":"app","datetime":{"date":"2026-12-18 09:00:00.000000","timezone_type":3,"timezone":"UTC"},"extra":[]}""",
            "PHP Warning: algo",
            """{"no":"es una entrada"}""",
            """{"message":"dos","level_name":"debug","datetime":"2026-12-18T09:01:00+00:00"}""",
        ).joinToString("\n", postfix = "\n")
        val file = dir.resolve("app.log").also { Files.writeString(it, text) }
        val index = LogIndexer.index(file)

        assertEquals(listOf(1, 4), index.entries.map { it.lineNumber })
        assertEquals(listOf(LogLevel.ERROR, LogLevel.DEBUG), index.entries.map { it.level })
        assertEquals("2026-12-18 09:00:00.000000", index.entries[0].header!!.datetime)

        val first = EntryParser.parse(LogReader.read(file, index.entries[0]))
        assertEquals("uno", first.message)
        assertNull(first.context)
        assertTrue(first.raw.endsWith("es una entrada\"}"))
    }

    @Test
    fun `a line entry whose message goes on with a brace stays one entry`() {
        val text = "[2026-11-30 20:59:43] local.INFO: Respuesta:\n{\n  \"a\": 1\n}  \n[2026-11-30 21:00:00] local.INFO: otra  \n"
        val file = dir.resolve("laravel.log").also { Files.writeString(it, text) }
        assertEquals(listOf(1, 5), LogIndexer.index(file).entries.map { it.lineNumber })
    }

    @Test
    fun `file and line are split at the last colon`() {
        assertEquals("C:/app/Foo.php" to 12, ContextExceptions.splitFileLine("C:/app/Foo.php:12"))
        assertEquals("C:/app/Foo.php" to null, ContextExceptions.splitFileLine("C:/app/Foo.php"))
        assertEquals("C:/app/Foo.php" to 55, ContextExceptions.splitFileLine("C:/app/Foo.php(55) : eval()'d code:1"))
    }
}
