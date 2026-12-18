package io.github.zangles.logsight.parser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExceptionParserTest {

    @Test
    fun `a chain of previous exceptions, outermost first`() {
        val text = listOf(
            "[object] (App\\Exceptions\\FacturaException(code: 42): No se pudo facturar at /app/app/Services/Factura.php:10)",
            "[stacktrace]",
            "#0 /app/app/Http/Controllers/FacturaController.php(20): App\\Services\\Factura->run()",
            "#1 {main}",
            "[previous exception] [object] (PDOException(code: 23000): SQLSTATE[23000]: Integrity constraint violation: 1062",
            "Duplicate entry at /app/vendor/laravel/framework/src/Illuminate/Database/Connection.php:580)",
            "[stacktrace]",
            "#0 /app/vendor/laravel/framework/src/Illuminate/Database/Connection.php(580): PDOStatement->execute()",
            "#1 {main}",
            "",
        ).joinToString("\n")

        val chain = ExceptionParser.parse(text)
        assertEquals(listOf("App\\Exceptions\\FacturaException", "PDOException"), chain.map { it.className })
        assertEquals("42", chain[0].code)
        assertEquals("SQLSTATE[23000]: Integrity constraint violation: 1062\nDuplicate entry", chain[1].message)
        assertEquals(580, chain[1].line)
        assertEquals(2, chain[1].frames.size)
        assertEquals("{main}", chain[1].frames[1].call)
        assertNull(chain[1].frames[1].file)
    }

    @Test
    fun `frames of every shape`() {
        val frames = ExceptionParser.parseFrames(
            listOf(
                "#0 C:\\code\\app\\Foo.php(12): Foo->bar(Array)",
                "#1 /app/x.php(3) : eval()'d code(1): baz()",
                "#2 [internal function]: Closure->{closure}()",
                "#3 {main}",
                "no es un frame",
            ).joinToString("\r\n"),
        )
        assertEquals(4, frames.size)
        assertEquals("C:\\code\\app\\Foo.php", frames[0].file)
        assertEquals(12, frames[0].line)
        assertEquals("/app/x.php", frames[1].file)
        assertEquals(3, frames[1].line)
        assertEquals("Closure->{closure}()", frames[2].call)
        assertNull(frames[2].file)
    }

    @Test
    fun `windows paths in the header`() {
        val e = ExceptionParser.parse("[object] (Error(code: 0): Call to undefined function x() at C:\\code\\app\\a.php:7)").single()
        assertEquals("Call to undefined function x()", e.message)
        assertEquals("C:\\code\\app\\a.php", e.file)
        assertEquals(7, e.line)
        assertTrue(e.frames.isEmpty())
    }

    @Test
    fun `code run by eval points at the eval`() {
        val e = ExceptionParser.parse(
            listOf(
                "[object] (RuntimeException(code: 0): prueba at C:/app/vendor/psy/psysh/src/ExecutionLoopClosure.php(55) : eval()'d code:1)",
                "[stacktrace]",
                "#0 C:/app/vendor/psy/psysh/src/ExecutionLoopClosure.php(55): eval()",
                "#1 C:/app/vendor/psy/psysh/src/ExecutionClosure.php(90): {closure:Psy/ExecutionLoopClosure::__construct():30}()",
            ).joinToString("\n"),
        ).single()
        assertEquals("prueba", e.message)
        assertEquals("C:/app/vendor/psy/psysh/src/ExecutionLoopClosure.php", e.file)
        assertEquals(55, e.line)
        assertEquals("C:/app/vendor/psy/psysh/src/ExecutionClosure.php", e.frames[1].file)
        assertEquals(90, e.frames[1].line)
        assertEquals("{closure:Psy/ExecutionLoopClosure::__construct():30}()", e.frames[1].call)
    }

    @Test
    fun `not an exception`() {
        assertTrue(ExceptionParser.parse("hola").isEmpty())
    }
}
