package io.github.zangles.logsight.parser

import io.github.zangles.logsight.json.Json
import io.github.zangles.logsight.json.JsonArray
import io.github.zangles.logsight.json.JsonNull
import io.github.zangles.logsight.json.JsonNumber
import io.github.zangles.logsight.json.JsonObject
import io.github.zangles.logsight.json.JsonString
import io.github.zangles.logsight.json.JsonValue
import io.github.zangles.logsight.model.LogEntry
import io.github.zangles.logsight.model.LogHeader
import io.github.zangles.logsight.model.LogLevel

/**
 * Reads the lines of Monolog's JsonFormatter, one entry per line:
 *
 * ```
 * {"message":"…","context":{…},"level":200,"level_name":"INFO","channel":"local","datetime":"2026-12-18T09:15:02.481233+00:00","extra":{}}
 * ```
 */
object JsonLineParser {

    /** The header of a JSON entry, or null if [line] is not one. Needs the whole line. */
    fun header(line: CharSequence): LogHeader? {
        val value = Json.parseAt(line, 0)?.first as? JsonObject ?: return null
        return headerOf(value)
    }

    /** The entry whose first line is a JSON entry, or null if it is not one. Lines after it are kept only in [LogEntry.raw]. */
    fun parse(text: String): LogEntry? {
        val value = Json.parseAt(text, 0)?.first as? JsonObject ?: return null
        val header = headerOf(value) ?: return null
        val message = when (val m = value["message"]) {
            null, JsonNull -> ""
            is JsonString -> m.value
            else -> Json.pretty(m)
        }
        val context = value["context"]?.takeUnless(::isEmpty)
        val extra = value["extra"]?.takeUnless(::isEmpty)
        return LogEntry(header, message, context, extra, ContextExceptions.find(context), text)
    }

    private fun headerOf(value: JsonObject): LogHeader? {
        val levelName = (value["level_name"] as? JsonString)?.value
            ?: (value["level"] as? JsonNumber)?.raw?.toIntOrNull()?.let { number -> LogLevel.entries.firstOrNull { it.severity == number }?.name }
            ?: return null
        val datetime = when (val d = value["datetime"]) {
            is JsonString -> d.value
            // Monolog 1 wrote the DateTime object: {"date":"2026-12-18 09:15:02.481233","timezone_type":3,"timezone":"UTC"}.
            is JsonObject -> (d["date"] as? JsonString)?.value
            else -> null
        }
        if (datetime == null && value["message"] == null) return null
        val channel = (value["channel"] as? JsonString)?.value ?: ""
        return LogHeader(datetime ?: "", channel, levelName.uppercase(), messageStart = 0)
    }

    private fun isEmpty(value: JsonValue): Boolean =
        (value is JsonObject && value.members.isEmpty()) || (value is JsonArray && value.items.isEmpty()) || value == JsonNull
}
