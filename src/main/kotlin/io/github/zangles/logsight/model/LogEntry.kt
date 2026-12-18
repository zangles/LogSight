package io.github.zangles.logsight.model

import io.github.zangles.logsight.json.JsonValue

/**
 * Where an entry is in its file, and what its first line says. The index of a file keeps only
 * this, so a log of hundreds of megabytes does not have to fit in memory: the text is read
 * again from [offset] when the entry is shown.
 */
data class LogEntryRef(
    /** Byte where the entry starts. */
    val offset: Long,
    /** Bytes up to the next entry, line break included. */
    val length: Int,
    /** 1-based line of the entry's first line. */
    val lineNumber: Int,
    val header: LogHeader?,
) {
    val level: LogLevel get() = header?.level ?: LogLevel.UNKNOWN
}

/** `[datetime] channel.LEVEL: ` at the start of an entry. */
data class LogHeader(
    /** As written in the file: `2026-12-17 10:42:01`, with microseconds or ISO 8601. */
    val datetime: String,
    /** Laravel writes the environment here by default, or the channel's name. */
    val channel: String,
    val levelName: String,
    /** Where the message starts in the entry's text. */
    val messageStart: Int,
) {
    val level: LogLevel get() = LogLevel.fromName(levelName)
}

/** An entry with its message, context and extra apart, and the exceptions found in its context. */
data class LogEntry(
    val header: LogHeader?,
    val message: String,
    val context: JsonValue?,
    val extra: JsonValue?,
    val exceptions: List<LoggedException>,
    /** The entry as it is in the file, without the final line break. */
    val raw: String,
)

/**
 * An exception as Monolog writes it: `[object] (Class(code: 0): message at file:line)` and its
 * trace. A chain of previous exceptions comes as one list, outermost first.
 */
data class LoggedException(
    val className: String,
    val code: String,
    val message: String,
    val file: String?,
    val line: Int?,
    val frames: List<StackFrame>,
)

/** A line of PHP's `getTraceAsString()`: `#3 /app/Foo.php(42): Foo->bar()`. */
data class StackFrame(
    val index: Int,
    /** Null for `[internal function]` and `{main}`. */
    val file: String?,
    val line: Int?,
    /** The call, `{main}` or the whole line when it has another shape. */
    val call: String,
)
