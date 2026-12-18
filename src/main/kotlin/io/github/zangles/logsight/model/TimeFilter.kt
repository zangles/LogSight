package io.github.zangles.logsight.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Which entries to show by their date. Dates are compared as the log writes them
 * (`2026-12-17 10:42:01`), the same text the Time column shows.
 */
sealed interface TimeFilter {

    /** Every entry, those without a date too. */
    data object Any : TimeFilter

    /** The entries of the last [duration], up to now as the log's clock tells it. */
    data class Last(val duration: Duration) : TimeFilter

    /** From [from] to [to], both included; either may be open. */
    data class Range(val from: LocalDateTime?, val to: LocalDateTime?) : TimeFilter
}

/**
 * Tells whether an entry passes a [TimeFilter]. [offset] is the clock of the log the entries come
 * from (see [LogClock]); it only matters for [TimeFilter.Last].
 */
class TimeBounds private constructor(
    /** Inclusive, as `yyyy-MM-dd HH:mm:ss`; null: open. */
    private val lower: String?,
    /** Inclusive. */
    private val upper: String?,
) {
    fun passes(header: LogHeader?): Boolean {
        val key = header?.let { sortable(it.datetime) } ?: return false
        return (lower == null || key >= lower) && (upper == null || key <= upper)
    }

    companion object {
        private val FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** Null for [TimeFilter.Any]: everything passes. */
        fun of(filter: TimeFilter, offset: ZoneOffset, now: Instant = Instant.now()): TimeBounds? = when (filter) {
            TimeFilter.Any -> null
            is TimeFilter.Last -> TimeBounds(LocalDateTime.ofInstant(now.minus(filter.duration), offset).format(FORMAT), null)
            is TimeFilter.Range -> TimeBounds(filter.from?.format(FORMAT), filter.to?.format(FORMAT))
        }

        /** `2026-12-17T10:42:01.123+00:00` → `2026-12-17 10:42:01`, which sorts in time order. */
        fun sortable(datetime: String): String = datetime.take(19).replace('T', ' ')
    }
}

/** The time zone a log writes its dates in. */
object LogClock {

    private const val QUARTER_HOUR = 15 * 60L
    private const val MAX_OFFSET = 14 * 3600L

    /** How far the file's last change may be from the moment its last entry was written. */
    private const val TOLERANCE = 60L

    private val OFFSET_AT_END = Regex("""(Z|[+-]\d{2}:?\d{2})$""")

    /**
     * The offset the dates of a log are in. A date with its offset (ISO 8601) says it. A date
     * without one, as Laravel writes them, is in the app's time zone, which may not be this
     * machine's (Laravel's default is UTC): it is worked out from the file's last change, which is
     * when its [lastDatetime] was written. When they are too far apart to tell (the file was
     * touched later), this machine's zone is assumed.
     */
    fun offset(lastDatetime: String?, modifiedMillis: Long, system: ZoneId = ZoneId.systemDefault()): ZoneOffset {
        val fallback = system.rules.getOffset(Instant.ofEpochMilli(modifiedMillis))
        val text = lastDatetime?.trim() ?: return fallback
        OFFSET_AT_END.find(text)?.let { match ->
            return try {
                ZoneOffset.of(match.value)
            } catch (_: Exception) {
                fallback
            }
        }
        val written = try {
            LocalDateTime.parse(TimeBounds.sortable(text), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        } catch (_: DateTimeParseException) {
            return fallback
        }
        val delta = written.toEpochSecond(ZoneOffset.UTC) - Math.floorDiv(modifiedMillis, 1000L)
        val rounded = (delta.toDouble() / QUARTER_HOUR).roundToLong() * QUARTER_HOUR
        if (abs(rounded) > MAX_OFFSET || abs(delta - rounded) > TOLERANCE) return fallback
        return ZoneOffset.ofTotalSeconds(rounded.toInt())
    }
}

/** Reads a date typed by hand: `2026-12-17`, `2026-12-17 10:30` or `2026-12-17 10:30:15`. */
object TypedDate {

    private val DATE_TIME = Regex("""^(\d{4}-\d{2}-\d{2})(?:[ T](\d{1,2}:\d{2})(:\d{2})?)?$""")

    /**
     * The moment [text] stands for; [end] takes the end of what was typed (the whole day, minute or
     * second) so a range "to 10:30" includes 10:30:59. Null when it is not a date; blank is not either.
     */
    fun parse(text: String, end: Boolean): LocalDateTime? {
        val match = DATE_TIME.find(text.trim()) ?: return null
        val (dayText, timeText, secondsText) = match.destructured
        return try {
            val day = LocalDate.parse(dayText)
            when {
                timeText.isEmpty() -> if (end) day.atTime(LocalTime.of(23, 59, 59)) else day.atStartOfDay()
                else -> {
                    val time = LocalTime.parse(timeText.padStart(5, '0') + secondsText.ifEmpty { if (end) ":59" else ":00" })
                    day.atTime(time)
                }
            }
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
