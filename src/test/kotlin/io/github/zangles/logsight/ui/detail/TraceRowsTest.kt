package io.github.zangles.logsight.ui.detail

import io.github.zangles.logsight.json.Json
import io.github.zangles.logsight.json.JsonObject
import io.github.zangles.logsight.json.JsonString
import io.github.zangles.logsight.parser.EntryParser
import io.github.zangles.logsight.parser.ExceptionParser
import io.github.zangles.logsight.source.SourceLocator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class TraceRowsTest {

    @TempDir
    lateinit var project: Path

    private fun touch(relative: String) {
        val file = project.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, "<?php")
    }

    private val trace = listOf(
        "[object] (RuntimeException(code: 0): boom at /var/www/html/app/Services/Factura.php:10)",
        "[stacktrace]",
        "#0 /var/www/html/app/Services/Factura.php(20): App\\Services\\Factura->run()",
        "#1 /var/www/html/vendor/laravel/framework/src/Pipeline.php(180): App\\Services\\Factura->handle()",
        "#2 [internal function]: Illuminate\\Pipeline\\Pipeline->{closure}()",
        "#3 /var/www/html/vendor/laravel/framework/src/Router.php(50): call_user_func()",
        "#4 /var/www/html/app/Http/Kernel.php(12): Illuminate\\Routing\\Router->dispatch()",
        "#5 /var/www/html/vendor/laravel/framework/src/Kernel.php(1): App\\Http\\Kernel->handle()",
        "#6 {main}",
        "[previous exception] [object] (PDOException(code: 2002): refused at /var/www/html/vendor/laravel/framework/src/Connector.php:70)",
        "[stacktrace]",
        "#0 {main}",
    ).joinToString("\n")

    @Test
    fun `vendor frames in a row are folded, with the internal calls between them`() {
        listOf(
            "app/Services/Factura.php",
            "app/Http/Kernel.php",
            "vendor/laravel/framework/src/Pipeline.php",
            "vendor/laravel/framework/src/Router.php",
            "vendor/laravel/framework/src/Kernel.php",
            "vendor/laravel/framework/src/Connector.php",
        ).forEach(::touch)

        val rows = TraceRows.build(ExceptionParser.parse(trace), SourceLocator(project))
        val shape = rows.map {
            when (it) {
                is ExceptionRow -> (if (it.previous) "previous " else "") + it.exception.className
                is FrameRow -> "${it.label} ${it.location?.display ?: it.call}"
                is VendorFramesRow -> "vendor x${it.frames.size}"
            }
        }
        assertEquals(
            listOf(
                "RuntimeException",
                "at app/Services/Factura.php",
                "#0 app/Services/Factura.php",
                "vendor x3",
                "#4 app/Http/Kernel.php",
                "#5 vendor/laravel/framework/src/Kernel.php",
                "#6 {main}",
                "previous PDOException",
                "at vendor/laravel/framework/src/Connector.php",
                "#0 {main}",
            ),
            shape,
        )
        val folded = rows.filterIsInstance<VendorFramesRow>().single()
        assertEquals(listOf("#1", "#2", "#3"), folded.frames.map { it.label })
        assertTrue(rows.filterIsInstance<FrameRow>().first().location!!.path != null)
    }

    @Test
    fun `the context keeps the exception as its first line only`() {
        val entry = EntryParser.parse(
            "[2026-12-17 10:00:00] local.ERROR: boom " + Json.pretty(JsonObject(listOf("id" to JsonString("7"), "exception" to JsonString(trace))))
                .replace("\n  ", "").replace("\n}", "}") + " \n",
        )
        val view = EntryView.build(entry, 1, SourceLocator(project))
        val context = Json.parse(view.contextJson!!) as JsonObject
        assertEquals(JsonString("[object] (RuntimeException(code: 0): boom at /var/www/html/app/Services/Factura.php:10)"), context["exception"])
        assertEquals(10, view.trace.size)
    }
}
