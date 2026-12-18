package io.github.zangles.logsight.parser

import io.github.zangles.logsight.model.LoggedException
import io.github.zangles.logsight.model.StackFrame

/**
 * Reads the text Monolog's LineFormatter writes for a Throwable:
 *
 * ```
 * [object] (App\Foo(code: 0): Message at /app/Foo.php:12)
 * [stacktrace]
 * #0 /app/Bar.php(34): App\Foo->run()
 * #1 {main}
 * [previous exception] [object] (...)
 * ```
 */
object ExceptionParser {

    private const val PREFIX = "[object] ("
    private const val PREVIOUS = "\n[previous exception] "
    private const val STACKTRACE = "\n[stacktrace]\n"

    private val HEADER = Regex("""^\[object] \(([^\s(]+)\(code: ([^)]*)\): (.*) at (.+?):(\d+)\)$""", RegexOption.DOT_MATCHES_ALL)
    private val FRAME = Regex("""^#(\d+) (.*)$""")
    private val FILE_CALL = Regex("""^(.+?)\((\d+)\): (.*)$""")
    private const val INTERNAL = "[internal function]: "
    private val EVAL = Regex("""^(.+)\((\d+)\) : eval\(\)'d code$""")

    fun looksLikeException(text: String): Boolean = text.startsWith(PREFIX)

    /** The exception and its previous ones, outermost first; empty if [text] is not one. */
    fun parse(text: String): List<LoggedException> {
        if (!looksLikeException(text)) return emptyList()
        val normalized = text.replace("\r\n", "\n")
        return normalized.split(PREVIOUS).mapNotNull { parseOne(it) }
    }

    private fun parseOne(part: String): LoggedException? {
        val traceAt = part.indexOf(STACKTRACE)
        val head = (if (traceAt >= 0) part.substring(0, traceAt) else part).trimEnd()
        val trace = if (traceAt >= 0) part.substring(traceAt + STACKTRACE.length) else ""

        val match = HEADER.find(head)
        val frames = parseFrames(trace)
        if (match == null) {
            // "Over N levels deep, aborting normalization" or a shape we do not know: keep it readable.
            if (head.isBlank()) return null
            return LoggedException(className = "", code = "", message = head.removePrefix(PREFIX), file = null, line = null, frames = frames)
        }
        val (className, code, message, file, line) = match.destructured
        val (path, number) = outerFile(file, line.toIntOrNull())
        return LoggedException(className, code, message, path, number, frames)
    }

    fun parseFrames(trace: String): List<StackFrame> =
        trace.lineSequence()
            .map { it.trimEnd() }
            .mapNotNull { line -> FRAME.find(line)?.let { frame(it.groupValues[1].toInt(), it.groupValues[2]) } }
            .toList()

    private fun frame(index: Int, rest: String): StackFrame {
        if (rest == "{main}") return StackFrame(index, null, null, rest)
        if (rest.startsWith(INTERNAL)) return StackFrame(index, null, null, rest.removePrefix(INTERNAL))
        val match = FILE_CALL.find(rest) ?: return StackFrame(index, null, null, rest)
        val (file, line, call) = match.destructured
        val (path, number) = outerFile(file, line.toInt())
        return StackFrame(index, path, number, call)
    }

    /**
     * `Foo.php(55) : eval()'d code`, line 1 → `Foo.php`, line 55: the evaluated code has no file of its own,
     * so the place to open is the eval() that ran it.
     */
    fun outerFile(file: String, line: Int?): Pair<String, Int?> =
        EVAL.find(file)?.let { it.groupValues[1] to it.groupValues[2].toInt() } ?: (file to line)
}
