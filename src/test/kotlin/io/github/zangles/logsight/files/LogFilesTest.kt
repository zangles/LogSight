package io.github.zangles.logsight.files

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

class LogFilesTest {

    @TempDir
    lateinit var dir: Path

    private fun log(relative: String, minute: Long): Path {
        val file = dir.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, "x")
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_800_000_000_000 + minute * 60_000))
        return file
    }

    @Test
    fun `newest first, folders by their newest file, folders without logs left out`() {
        log("laravel.log", 5)
        log("actions_customer-2026-12-11.log", 1)
        log("action/actions_customer/actions_customer-2026-12-16.log", 3)
        log("action/actions_customer/actions_customer-2026-12-17.log", 9)
        log("action/actions_requests/actions_requests-2026-12-17.log", 7)
        Files.createDirectories(dir.resolve("empty/inner"))
        Files.writeString(dir.resolve(".gitignore"), "*")

        val root = LogFiles.scan(dir)!!
        assertEquals(listOf("action", "laravel.log", "actions_customer-2026-12-11.log"), root.children.map { it.name })

        val action = root.children[0] as LogFolder
        assertEquals(listOf("actions_customer", "actions_requests"), action.children.map { it.name })
        assertEquals(
            listOf("actions_customer-2026-12-17.log", "actions_customer-2026-12-16.log"),
            (action.children[0] as LogFolder).children.map { it.name },
        )
        assertEquals(1_800_000_000_000 + 9 * 60_000, action.modified)
        assertEquals(5, root.files().count())
    }

    @Test
    fun `a folder without logs is shown empty, a missing one is null`() {
        assertEquals(emptyList<LogNode>(), LogFiles.scan(dir)!!.children)
        assertNull(LogFiles.scan(dir.resolve("missing")))
    }
}
