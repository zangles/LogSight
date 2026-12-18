package io.github.zangles.logsight.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class TimeFilterTest {

    private val argentina = ZoneId.of("America/Argentina/Buenos_Aires")

    private fun millis(utc: String) = Instant.parse(utc).toEpochMilli()

    private fun header(datetime: String) = LogHeader(datetime, "local", "INFO", 0)

    @Test
    fun `a date with its offset says the zone`() {
        assertEquals(ZoneOffset.ofHours(2), LogClock.offset("2026-12-17T10:00:00.123456+02:00", millis("2026-12-17T08:00:00Z"), argentina))
        assertEquals(ZoneOffset.UTC, LogClock.offset("2026-12-17T10:00:00Z", 0, argentina))
    }

    @Test
    fun `a date without offset gets the zone from when the file changed`() {
        // A Laravel app in UTC on a machine in Argentina: written 14:00, the file changed at 14:00:01 UTC.
        assertEquals(ZoneOffset.UTC, LogClock.offset("2026-12-17 14:00:00", millis("2026-12-17T14:00:01Z"), argentina))
        // An app in Argentina's time zone: written 11:00 local, the file changed at 14:00 UTC.
        assertEquals(ZoneOffset.ofHours(-3), LogClock.offset("2026-12-17 11:00:00", millis("2026-12-17T14:00:00.500Z"), argentina))
        // India, half an hour off.
        assertEquals(ZoneOffset.ofHoursMinutes(5, 30), LogClock.offset("2026-12-17 19:30:00", millis("2026-12-17T14:00:00Z"), argentina))
    }

    @Test
    fun `this machine's zone when the file changed long after its last entry`() {
        val machine = ZoneOffset.ofHours(-3)
        // Touched 37 minutes later: no whole quarter of an hour apart.
        assertEquals(machine, LogClock.offset("2026-12-17 11:00:00", millis("2026-12-17T11:37:00Z"), argentina))
        // Days later.
        assertEquals(machine, LogClock.offset("2026-12-17 11:00:00", millis("2026-12-20T11:00:00Z"), argentina))
        assertEquals(machine, LogClock.offset(null, millis("2026-12-20T11:00:00Z"), argentina))
        assertEquals(machine, LogClock.offset("no es una fecha", millis("2026-12-20T11:00:00Z"), argentina))
    }

    @Test
    fun `the last span counts back from now on the log's clock`() {
        val now = Instant.parse("2026-12-17T14:00:00Z")
        val bounds = TimeBounds.of(TimeFilter.Last(Duration.ofMinutes(15)), ZoneOffset.ofHours(-3), now)!!
        assertTrue(bounds.passes(header("2026-12-17 10:45:00")))
        assertTrue(bounds.passes(header("2026-12-17T10:59:59.999999-03:00")))
        assertFalse(bounds.passes(header("2026-12-17 10:44:59")))
        assertFalse(bounds.passes(null))
        assertNull(TimeBounds.of(TimeFilter.Any, ZoneOffset.UTC, now))
    }

    @Test
    fun `a range includes both ends and may be open`() {
        val from = TypedDate.parse("2026-12-17 10:30", end = false)
        val to = TypedDate.parse("2026-12-17 10:45", end = true)
        assertEquals(LocalDateTime.of(2026, 12, 17, 10, 30, 0), from)
        assertEquals(LocalDateTime.of(2026, 12, 17, 10, 45, 59), to)

        val closed = TimeBounds.of(TimeFilter.Range(from, to), ZoneOffset.UTC)!!
        assertTrue(closed.passes(header("2026-12-17 10:30:00")))
        assertTrue(closed.passes(header("2026-12-17 10:45:59")))
        assertFalse(closed.passes(header("2026-12-17 10:46:00")))
        assertFalse(closed.passes(header("2026-12-17 10:29:59")))

        val since = TimeBounds.of(TimeFilter.Range(from, null), ZoneOffset.UTC)!!
        assertTrue(since.passes(header("2027-01-01 00:00:00")))
    }

    @Test
    fun `typed dates`() {
        assertEquals(LocalDateTime.of(2026, 12, 17, 0, 0), TypedDate.parse("2026-12-17", end = false))
        assertEquals(LocalDateTime.of(2026, 12, 17, 23, 59, 59), TypedDate.parse(" 2026-12-17 ", end = true))
        assertEquals(LocalDateTime.of(2026, 12, 17, 9, 5, 7), TypedDate.parse("2026-12-17T9:05:07", end = true))
        assertNull(TypedDate.parse("2026-13-01", end = false))
        assertNull(TypedDate.parse("2026-12-17 25:00", end = false))
        assertNull(TypedDate.parse("ayer", end = false))
        assertNull(TypedDate.parse("", end = false))
    }
}
