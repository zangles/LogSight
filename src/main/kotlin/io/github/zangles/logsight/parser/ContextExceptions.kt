package io.github.zangles.logsight.parser

import io.github.zangles.logsight.json.JsonArray
import io.github.zangles.logsight.json.JsonNumber
import io.github.zangles.logsight.json.JsonObject
import io.github.zangles.logsight.json.JsonString
import io.github.zangles.logsight.json.JsonValue
import io.github.zangles.logsight.model.LoggedException
import io.github.zangles.logsight.model.StackFrame

/**
 * Finds the exception logged in a context. Laravel puts it under `exception`, as text with the
 * LineFormatter (`[object] (…)`) or as an object with the JsonFormatter.
 */
object ContextExceptions {

    private const val MAX_PREVIOUS = 32

    fun find(context: JsonValue?): List<LoggedException> {
        if (context !is JsonObject) return emptyList()
        // Laravel's key first; other code may log a Throwable under another one.
        val preferred = context["exception"]
        val candidates = listOfNotNull(preferred) + context.members.map { it.second }.filter { it !== preferred }
        for (value in candidates) {
            when {
                value is JsonString && ExceptionParser.looksLikeException(value.value) -> return ExceptionParser.parse(value.value)
                isExceptionObject(value) -> return fromObject(value as JsonObject)
            }
        }
        return emptyList()
    }

    /** `{"class":…,"message":…,"code":…,"file":"path:line","trace":[…],"previous":{…}}` as the JsonFormatter writes it. */
    fun isExceptionObject(value: JsonValue): Boolean =
        value is JsonObject && value["class"] is JsonString && value["message"] != null

    private fun fromObject(value: JsonObject): List<LoggedException> {
        val chain = ArrayList<LoggedException>()
        var current: JsonObject? = value
        while (current != null && chain.size < MAX_PREVIOUS) {
            chain += one(current)
            current = (current["previous"] as? JsonObject)?.takeIf(::isExceptionObject)
        }
        return chain
    }

    private fun one(value: JsonObject): LoggedException {
        val (file, line) = (value["file"] as? JsonString)?.value?.let(::splitFileLine) ?: (null to null)
        val frames = (value["trace"] as? JsonArray)?.items.orEmpty().mapIndexedNotNull { i, frame ->
            when (frame) {
                is JsonString -> splitFileLine(frame.value).let { (path, number) -> StackFrame(i, path, number, "") }
                // A trace normalized as objects, as other formatters do.
                is JsonObject -> {
                    val path = (frame["file"] as? JsonString)?.value
                    val number = (frame["line"] as? JsonNumber)?.raw?.toIntOrNull()
                    val (framePath, frameLine) = path?.let { ExceptionParser.outerFile(it, number) } ?: (null to number)
                    StackFrame(
                        i,
                        framePath,
                        frameLine,
                        listOfNotNull((frame["class"] as? JsonString)?.value, (frame["function"] as? JsonString)?.value).joinToString("->"),
                    )
                }
                else -> null
            }
        }
        return LoggedException(
            className = (value["class"] as? JsonString)?.value ?: "",
            code = when (val code = value["code"]) {
                is JsonNumber -> code.raw
                is JsonString -> code.value
                else -> ""
            },
            message = (value["message"] as? JsonString)?.value ?: "",
            file = file,
            line = line,
            frames = frames,
        )
    }

    /** `C:/app/Foo.php:12` → the path and 12; without a line number, the whole text and null. */
    internal fun splitFileLine(text: String): Pair<String, Int?> {
        val colon = text.lastIndexOf(':')
        val line = if (colon > 0) text.substring(colon + 1).toIntOrNull() else null
        return if (line != null) ExceptionParser.outerFile(text.substring(0, colon), line) else text to null
    }
}
