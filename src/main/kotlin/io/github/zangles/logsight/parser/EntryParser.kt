package io.github.zangles.logsight.parser

import io.github.zangles.logsight.json.Json
import io.github.zangles.logsight.json.JsonValue
import io.github.zangles.logsight.model.LogEntry

/**
 * Splits an entry into message, context and extra. A line of JSON goes to [JsonLineParser]; the rest
 * is read as Laravel's line format.
 *
 * Laravel's format is `[%datetime%] %channel%.%level_name%: %message% %context% %extra%`, and an
 * empty context or extra is replaced with nothing, so the spaces at the end say what is there:
 *
 * - `msg {ctx} ` (one space): context, no extra.
 * - `msg {ctx} {extra}` (none): both.
 * - `msg  {extra}` (two spaces before it): extra, no context.
 * - `msg  ` (two spaces): neither.
 *
 * That also tells a message that ends in JSON from a context.
 */
object EntryParser {

    fun parse(raw: String): LogEntry {
        val text = raw.trimEnd('\n', '\r')
        if (text.startsWith('{')) JsonLineParser.parse(text)?.let { return it }
        val header = HeaderParser.parse(text)
        val body = if (header == null) text else text.substring(header.messageStart)
        val (message, context, extra) = splitBody(body)
        return LogEntry(header, message, context, extra, ContextExceptions.find(context), text)
    }

    /** The first line of the message, for the list. */
    fun summary(raw: String, maxLength: Int = 500): String {
        val entry = parse(raw)
        val firstLine = entry.message.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            ?: entry.exceptions.firstOrNull()?.let { "${it.className}: ${it.message}" }
            ?: ""
        return if (firstLine.length > maxLength) firstLine.take(maxLength) + "…" else firstLine
    }

    internal data class Body(val message: String, val context: JsonValue?, val extra: JsonValue?)

    internal fun splitBody(body: String): Body {
        val trimmed = body.trimEnd(' ')
        val trailingSpaces = body.length - trimmed.length
        if (trailingSpaces >= 2) return Body(trimmed, null, null)

        val last = jsonEndingAt(trimmed, trimmed.length) ?: return Body(trimmed, null, null)
        val (lastValue, lastStart) = last
        val gap = spacesBefore(trimmed, lastStart)

        if (trailingSpaces == 1) {
            return Body(messageBefore(trimmed, lastStart, 1), lastValue, null)
        }
        if (gap >= 2) {
            return Body(messageBefore(trimmed, lastStart, 2), null, lastValue)
        }
        // No space at the end: the last value is the extra, and the context comes right before it.
        // A format without %extra% ends in the context instead, with nothing before it.
        val previous = if (gap == 1) jsonEndingAt(trimmed, lastStart - 1) else null
        if (previous == null) {
            return Body(messageBefore(trimmed, lastStart, 1), lastValue, null)
        }
        val (contextValue, contextStart) = previous
        return Body(messageBefore(trimmed, contextStart, 1), contextValue, lastValue)
    }

    /**
     * The JSON object or array that ends exactly at [end] and starts after a space (or at the start),
     * with its start. The shortest one wins, so a context is not mistaken for the message's JSON.
     */
    private fun jsonEndingAt(text: String, end: Int): Pair<JsonValue, Int>? {
        if (end <= 0) return null
        val closing = text[end - 1]
        if (closing != '}' && closing != ']') return null
        var start = end - 1
        while (start >= 0) {
            val c = text[start]
            if ((c == '{' || c == '[') && (start == 0 || text[start - 1] == ' ' || text[start - 1] == '\n')) {
                val parsed = Json.parseAt(text, start)
                if (parsed != null && parsed.second == end) return parsed.first to start
            }
            start--
        }
        return null
    }

    private fun spacesBefore(text: String, index: Int): Int {
        var i = index
        while (i > 0 && text[i - 1] == ' ') i--
        return index - i
    }

    /** The text before [start], without the [separator] spaces that Monolog put before the value. */
    private fun messageBefore(text: String, start: Int, separator: Int): String {
        var end = start
        repeat(separator) { if (end > 0 && text[end - 1] == ' ') end-- }
        return text.substring(0, end)
    }
}
