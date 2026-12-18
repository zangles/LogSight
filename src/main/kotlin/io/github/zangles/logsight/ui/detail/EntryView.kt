package io.github.zangles.logsight.ui.detail

import io.github.zangles.logsight.json.Json
import io.github.zangles.logsight.json.JsonObject
import io.github.zangles.logsight.json.JsonString
import io.github.zangles.logsight.json.JsonValue
import io.github.zangles.logsight.model.LogEntry
import io.github.zangles.logsight.model.LoggedException
import io.github.zangles.logsight.parser.ContextExceptions
import io.github.zangles.logsight.parser.ExceptionParser
import io.github.zangles.logsight.source.SourceLocation
import io.github.zangles.logsight.source.SourceLocator

/** What the detail shows of an entry, prepared off the EDT. */
data class EntryView(
    val entry: LogEntry,
    /** 1-based line of the entry in its file. */
    val lineNumber: Int,
    /** The context as indented JSON, with the exception without its trace (the trace has its own tab). */
    val contextJson: String?,
    val extraJson: String?,
    val trace: List<TraceRow>,
) {
    companion object {
        fun build(entry: LogEntry, lineNumber: Int, locator: SourceLocator): EntryView = EntryView(
            entry = entry,
            lineNumber = lineNumber,
            contextJson = entry.context?.let { Json.pretty(shortenExceptions(it)) },
            extraJson = entry.extra?.let { Json.pretty(it) },
            trace = TraceRows.build(entry.exceptions, locator),
        )

        private fun shortenExceptions(context: JsonValue): JsonValue {
            if (context !is JsonObject) return context
            return JsonObject(context.members.map { (key, value) -> key to shortenException(value) })
        }

        /** The text of an exception without its trace, or the exception object without `trace`. */
        private fun shortenException(value: JsonValue): JsonValue = when {
            value is JsonString && ExceptionParser.looksLikeException(value.value) -> JsonString(value.value.lineSequence().first())
            value is JsonObject && ContextExceptions.isExceptionObject(value) -> JsonObject(
                value.members.filter { it.first != "trace" }.map { (key, member) ->
                    if (key == "previous") key to shortenException(member) else key to member
                },
            )
            else -> value
        }
    }
}

/** A row of the trace list. */
sealed interface TraceRow

/** `Class: message`; [previous] for the exceptions that caused the one before. */
data class ExceptionRow(val exception: LoggedException, val previous: Boolean) : TraceRow

/** A frame (`#3`) or where the exception was thrown (label `at`). */
data class FrameRow(val label: String, val call: String, val location: SourceLocation?) : TraceRow {
    val vendor: Boolean get() = location?.vendor == true
}

/** Frames of dependencies in a row, folded into one line until it is clicked. */
data class VendorFramesRow(val frames: List<FrameRow>) : TraceRow

object TraceRows {

    /** Fewer vendor frames in a row than this are shown as they are. */
    private const val MIN_FOLDED = 2

    fun build(exceptions: List<LoggedException>, locator: SourceLocator): List<TraceRow> {
        val rows = ArrayList<TraceRow>()
        exceptions.forEachIndexed { i, exception ->
            rows += ExceptionRow(exception, previous = i > 0)
            exception.file?.let { rows += FrameRow("at", "", locator.locate(it, exception.line)) }

            val pending = ArrayList<FrameRow>()
            fun flush() {
                if (pending.size >= MIN_FOLDED) rows += VendorFramesRow(pending.toList()) else rows += pending
                pending.clear()
            }
            for (frame in exception.frames) {
                val row = FrameRow("#${frame.index}", frame.call, frame.file?.let { locator.locate(it, frame.line) })
                // An [internal function] between framework frames (a closure of the pipeline) goes with them.
                val internal = row.location == null && row.call != "{main}"
                if (row.vendor || (internal && pending.isNotEmpty())) {
                    pending += row
                } else {
                    flush()
                    rows += row
                }
            }
            flush()
        }
        return rows
    }
}
