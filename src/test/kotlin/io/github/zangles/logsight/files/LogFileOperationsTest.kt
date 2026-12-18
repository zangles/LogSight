package io.github.zangles.logsight.files

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class LogFileOperationsTest {

    @TempDir
    lateinit var dir: Path

    private fun log(name: String): Path = dir.resolve(name).also { Files.writeString(it, "[2026-12-17 10:00:00] local.INFO: hola  \n") }

    @Test
    fun `clear leaves the files empty, and says which could not be`() {
        val a = log("a.log")
        val b = log("b.log")
        val missing = dir.resolve("missing.log")

        val failures = LogFileOperations.clear(listOf(a, missing, b))

        assertEquals(0, Files.size(a))
        assertEquals(0, Files.size(b))
        assertEquals(listOf(missing), failures.map { it.path })
        assertFalse(Files.exists(missing))
    }

    @Test
    fun `delete removes the files`() {
        val a = log("a.log")
        val b = log("b.log")

        assertTrue(LogFileOperations.delete(listOf(a, b, dir.resolve("missing.log"))).isEmpty())

        assertFalse(Files.exists(a))
        assertFalse(Files.exists(b))
    }
}
