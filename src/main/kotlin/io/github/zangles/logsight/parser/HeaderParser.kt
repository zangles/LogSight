package io.github.zangles.logsight.parser

import io.github.zangles.logsight.model.LogHeader

/** Reads `[datetime] channel.LEVEL: ` at the start of a line. */
object HeaderParser {

    // Date as Laravel writes it (`Y-m-d H:i:s`, with or without microseconds) or Monolog's ISO 8601.
    // The channel has no spaces but may have dots or slashes; the level is the word after its last dot.
    private val HEADER = Regex(
        """^\[(\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?(?:Z|[+-]\d{2}:?\d{2})?)] (\S*?)\.([A-Za-z]+): ?""",
    )

    fun parse(line: CharSequence): LogHeader? {
        if (!mightStartEntry(line)) return null
        val match = HEADER.find(line) ?: return null
        val (datetime, channel, level) = match.destructured
        return LogHeader(datetime, channel, level.uppercase(), match.range.last + 1)
    }

    /** A cheap check before the regex: `[` and a digit. */
    fun mightStartEntry(line: CharSequence): Boolean = line.length > 2 && line[0] == '[' && line[1] in '0'..'9'
}
