package io.github.zangles.logsight.parser

import io.github.zangles.logsight.json.JsonNumber
import io.github.zangles.logsight.json.JsonObject
import io.github.zangles.logsight.json.JsonString
import io.github.zangles.logsight.model.LogLevel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryParserTest {

    private val head = "[2026-12-17 10:00:00] local.INFO: "

    private fun parse(body: String) = EntryParser.parse(head + body + "\n")

    @Test
    fun `one space at the end - context without extra`() {
        val entry = parse("""Factura generada {"id":7,"monto":1500.50} """)
        assertEquals("Factura generada", entry.message)
        assertEquals(JsonNumber("1500.50"), (entry.context as JsonObject)["monto"])
        assertNull(entry.extra)
        assertEquals(LogLevel.INFO, entry.header!!.level)
    }

    @Test
    fun `no space at the end - context and extra`() {
        val entry = parse("""Cambio {"id":5} {"uid":"a1"}""")
        assertEquals("Cambio", entry.message)
        assertEquals(JsonNumber("5"), (entry.context as JsonObject)["id"])
        assertEquals(JsonString("a1"), (entry.extra as JsonObject)["uid"])
    }

    @Test
    fun `two spaces before the last value - extra without context`() {
        val entry = parse("""Cambio  {"uid":"a1"}""")
        assertEquals("Cambio", entry.message)
        assertNull(entry.context)
        assertEquals(JsonString("a1"), (entry.extra as JsonObject)["uid"])
    }

    @Test
    fun `two spaces at the end - only a message, even if it ends in JSON`() {
        val entry = parse("""Respuesta {"ok":true}  """)
        assertEquals("""Respuesta {"ok":true}""", entry.message)
        assertNull(entry.context)
        assertNull(entry.extra)
    }

    @Test
    fun `a message that ends in JSON keeps it, and the context is the last value`() {
        val entry = parse("""Respuesta {"ok":true} {"id":1} """)
        assertEquals("""Respuesta {"ok":true}""", entry.message)
        assertEquals(JsonNumber("1"), (entry.context as JsonObject)["id"])
    }

    @Test
    fun `an array context and an empty message`() {
        val entry = parse(""" ["a","b"] """)
        assertEquals("", entry.message)
        assertEquals(io.github.zangles.logsight.json.JsonArray(listOf(JsonString("a"), JsonString("b"))), entry.context)
    }

    @Test
    fun `a format without extra ends in the context`() {
        val entry = parse("""Algo {"id":1}""")
        assertEquals("Algo", entry.message)
        assertEquals(JsonNumber("1"), (entry.context as JsonObject)["id"])
        assertNull(entry.extra)
    }

    @Test
    fun `braces inside strings do not split the context`() {
        val entry = parse("""Texto {"q":"a {\"x\":1}","r":"b [1]","s":"{main}"} """)
        assertEquals("Texto", entry.message)
        assertEquals(JsonString("""a {"x":1}"""), (entry.context as JsonObject)["q"])
    }

    @Test
    fun `invalid JSON at the end stays in the message`() {
        val entry = parse("""Roto {"id": } """)
        assertEquals("""Roto {"id": }""", entry.message)
        assertNull(entry.context)
    }

    @Test
    fun `an exception in the context becomes a readable trace`() {
        val entry = EntryParser.parse(SampleLog.lines[4] + "\n")
        assertEquals("Log [missing] is not defined.", entry.message)
        assertEquals(LogLevel.ERROR, entry.header!!.level)

        val exception = entry.exceptions.single()
        assertEquals("InvalidArgumentException", exception.className)
        assertEquals("/var/www/html/vendor/laravel/framework/src/Illuminate/Log/LogManager.php", exception.file)
        assertEquals(232, exception.line)
        assertEquals(4, exception.frames.size)
        assertEquals("/var/www/html/app/Services/FacturaService.php", exception.frames[1].file)
        assertEquals(88, exception.frames[1].line)
        assertEquals("""Illuminate\Log\LogManager->channel('missing')""", exception.frames[1].call)
    }

    @Test
    fun `an entry without header is all message`() {
        val entry = EntryParser.parse("PHP Warning:  algo {\"a\":1} \n")
        assertNull(entry.header)
        assertEquals("PHP Warning:  algo", entry.message)
    }

    @Test
    fun `summary is the first line of the message, or the exception when there is none`() {
        assertEquals("Mensaje", EntryParser.summary(SampleLog.lines.subList(5, 7).joinToString("\n")))
        assertEquals(
            "RuntimeException: boom",
            EntryParser.summary(head + """ {"exception":"[object] (RuntimeException(code: 0): boom at /a.php:1)"} """),
        )
        assertTrue(EntryParser.summary(head + "x".repeat(600) + "  ", maxLength = 10).endsWith("…"))
    }
}
