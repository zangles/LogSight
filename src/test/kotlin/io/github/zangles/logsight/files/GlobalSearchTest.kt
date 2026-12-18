package io.github.zangles.logsight.files

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GlobalSearchTest {

    @TempDir
    lateinit var dir: Path

    private fun log(name: String, vararg lines: String): LogFile {
        val path = dir.resolve(name)
        Files.writeString(path, lines.joinToString("\n", postfix = "\n"))
        return LogFile(path, name, Files.size(path), 0)
    }

    @Test
    fun `hits of every file, newest first, ignoring case and with their message`() {
        val a = log(
            "a.log",
            "[2026-12-17 10:00:00] local.INFO: Factura 1 {\"cliente\":\"ACME\"} ",
            "[2026-12-17 12:00:00] local.INFO: Otra cosa  ",
        )
        val b = log(
            "b.log",
            """{"message":"Factura 2","context":{"cliente":"acme"},"level_name":"ERROR","channel":"x","datetime":"2026-12-17T11:00:00+00:00"}""",
            """{"message":"Nada","context":{},"level_name":"INFO","channel":"x","datetime":"2026-12-17T13:00:00+00:00"}""",
        )
        val c = log("c.log", "[2026-12-17 09:00:00] local.INFO: sin coincidencias  ")

        val result = GlobalSearch.search(listOf(a, b, c), "Acme")
        assertEquals(listOf("Factura 2", "Factura 1"), result.hits.map { it.summary })
        assertEquals(listOf(b, a), result.hits.map { it.file })
        assertEquals(2, result.filesWithHits)
        assertEquals(mapOf(a.path to "2026-12-17 12:00:00", b.path to "2026-12-17T13:00:00+00:00"), result.lastDates)
        assertFalse(result.truncated)
    }

    @Test
    fun `stops at the limit and says so`() {
        val lines = (1..20).map { "[2026-12-17 10:00:${"%02d".format(it)}] local.INFO: hola $it  " }.toTypedArray()
        val result = GlobalSearch.search(listOf(log("a.log", *lines), log("b.log", *lines)), "hola", limit = 5)
        assertEquals(5, result.hits.size)
        assertTrue(result.truncated)
    }

    @Test
    fun `a cancelled search stops and a missing file is skipped`() {
        val a = log("a.log", "[2026-12-17 10:00:00] local.INFO: hola  ")
        val missing = LogFile(dir.resolve("gone.log"), "gone.log", 10, 0)
        assertEquals(1, GlobalSearch.search(listOf(missing, a), "hola").hits.size)
        assertEquals(0, GlobalSearch.search(listOf(a), "hola", isCancelled = { true }).hits.size)
    }
}
