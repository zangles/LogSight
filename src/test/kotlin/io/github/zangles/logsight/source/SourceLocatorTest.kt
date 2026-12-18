package io.github.zangles.logsight.source

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SourceLocatorTest {

    @TempDir
    lateinit var project: Path

    private fun touch(relative: String): Path =
        project.resolve(relative).also {
            Files.createDirectories(it.parent)
            Files.writeString(it, "<?php")
        }

    @Test
    fun `a local path is shown relative to the project`() {
        val file = touch("app/Services/FacturaService.php")
        val location = SourceLocator(project).locate(file.toString().replace('\\', '/'), 88)
        assertEquals("app/Services/FacturaService.php", location.display)
        assertEquals(file, location.path)
        assertEquals(88, location.line)
        assertFalse(location.vendor)
    }

    @Test
    fun `a path from a container is found by its end, and the prefix is learned`() {
        val app = touch("app/Http/Kernel.php")
        val vendor = touch("vendor/laravel/framework/src/Illuminate/Log/LogManager.php")
        val locator = SourceLocator(project)

        val first = locator.locate("/var/www/html/app/Http/Kernel.php", 1)
        assertEquals(app, first.path)
        assertEquals("app/Http/Kernel.php", first.display)

        val second = locator.locate("/var/www/html/vendor/laravel/framework/src/Illuminate/Log/LogManager.php", 232)
        assertEquals(vendor, second.path)
        assertTrue(second.vendor)
    }

    @Test
    fun `a file that is nowhere keeps its path`() {
        val location = SourceLocator(project).locate("/srv/other/vendor/x/Y.php", 3)
        assertNull(location.path)
        assertEquals("/srv/other/vendor/x/Y.php", location.display)
        assertTrue(location.vendor)
    }

    @Test
    fun `without a project only existing paths are found`() {
        assertNull(SourceLocator(null).locate("/var/www/html/app/Foo.php", 1).path)
    }
}
