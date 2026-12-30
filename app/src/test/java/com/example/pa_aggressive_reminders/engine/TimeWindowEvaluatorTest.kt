package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.Trigger
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SUNDAY
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dates without a DST transition are in the week of Monday 2026-01-05. */
class TimeWindowEvaluatorTest {

    private val madrid = ZoneId.of("Europe/Madrid")
    private val havana = ZoneId.of("America/Havana")

    @Test
    fun neverOpensWithoutDaysOrDuration() {
        val noDays = window("09:00", "17:00")
        val noDuration = window("09:00", "09:00", *DayOfWeek.entries.toTypedArray())

        for (trigger in listOf(noDays, noDuration)) {
            assertFalse(isActive(trigger, "2026-01-05T09:00+01:00"))
            assertNull(nextStart(trigger, "2026-01-05T08:00+01:00"))
        }
    }

    @Test
    fun sameDayWindowIncludesStartAndExcludesEnd() {
        val trigger = window("09:00", "17:00", MONDAY)

        assertFalse(isActive(trigger, "2026-01-05T08:59:59.999+01:00"))
        assertTrue(isActive(trigger, "2026-01-05T09:00+01:00"))
        assertTrue(isActive(trigger, "2026-01-05T16:59:59.999+01:00"))
        assertFalse(isActive(trigger, "2026-01-05T17:00+01:00"))
        assertFalse(isActive(trigger, "2026-01-06T12:00+01:00"))
    }

    @Test
    fun overnightWindowStaysOnItsCalendarDay() {
        val trigger = window("22:00", "07:00", FRIDAY)

        for (active in listOf("09T00:00", "09T06:59:59.999", "09T22:00", "09T23:59:59.999")) {
            assertTrue(active, isActive(trigger, "2026-01-$active+01:00"))
        }
        for (inactive in listOf("08T23:00", "09T07:00", "09T21:59:59.999", "10T00:00", "10T03:00")) {
            assertFalse(inactive, isActive(trigger, "2026-01-$inactive+01:00"))
        }
    }

    @Test
    fun overnightWindowOpensAtMidnightAndAtStart() {
        val trigger = window("22:00", "07:00", FRIDAY)

        assertNextStart("2026-01-09T00:00+01:00", trigger, "2026-01-08T23:00+01:00")
        assertNextStart("2026-01-09T22:00+01:00", trigger, "2026-01-09T00:00+01:00")
        assertNextStart("2026-01-16T00:00+01:00", trigger, "2026-01-09T22:00+01:00")
    }

    @Test
    fun overnightWindowEndingAtMidnightOpensOnlyAtStart() {
        val trigger = window("22:00", "00:00", FRIDAY)

        assertFalse(isActive(trigger, "2026-01-09T00:00+01:00"))
        assertTrue(isActive(trigger, "2026-01-09T22:00+01:00"))
        assertFalse(isActive(trigger, "2026-01-10T00:00+01:00"))
        assertNextStart("2026-01-09T22:00+01:00", trigger, "2026-01-08T23:00+01:00")
    }

    @Test
    fun nextStartIsStrictlyLaterAndWrapsTheWeek() {
        val trigger = window("09:00", "17:00", FRIDAY)

        assertNextStart("2026-01-09T09:00+01:00", trigger, "2026-01-09T08:59:59.999+01:00")
        assertNextStart("2026-01-16T09:00+01:00", trigger, "2026-01-09T09:00+01:00")
        assertNextStart("2026-01-16T09:00+01:00", trigger, "2026-01-09T23:00+01:00")
    }

    @Test
    fun startSkippedBySpringForwardMovesToTheJump() {
        val beforeJump = "2026-03-29T01:59+01:00"

        assertNextStart("2026-03-29T03:00+02:00", window("02:30", "05:00", SUNDAY), beforeJump)
        assertNextStart("2026-03-29T03:00+02:00", window("02:30", "03:15", SUNDAY), beforeJump)
    }

    @Test
    fun windowSkippedBySpringForwardWaitsForTheNextCheckedDay() {
        val beforeJump = "2026-03-29T01:59+01:00"

        assertNextStart("2026-04-05T02:30+02:00", window("02:30", "02:45", SUNDAY), beforeJump)
        assertNextStart("2026-03-30T02:30+02:00", window("02:30", "02:45", SUNDAY, MONDAY), beforeJump)
    }

    @Test
    fun startRepeatedByFallBackOpensTwice() {
        val trigger = window("02:30", "04:00", SUNDAY)

        assertNextStart("2026-10-25T02:30+02:00", trigger, "2026-10-25T01:59+02:00")
        assertFalse(isActive(trigger, "2026-10-25T02:00+01:00"))
        assertNextStart("2026-10-25T02:30+01:00", trigger, "2026-10-25T02:00+01:00")
    }

    @Test
    fun midnightSkippedBySpringForwardMovesToTheJump() {
        val beforeJump = "2026-03-07T23:30-05:00"

        assertNextStart("2026-03-08T01:00-04:00", window("22:00", "07:00", SUNDAY), beforeJump, havana)
        assertNextStart("2026-03-08T22:00-04:00", window("22:00", "00:30", SUNDAY), beforeJump, havana)
    }

    private fun window(start: String, end: String, vararg days: DayOfWeek) =
        Trigger.TimeWindow("t", days.toSet(), LocalTime.parse(start), LocalTime.parse(end))

    private fun at(time: String, zone: ZoneId): ZonedDateTime = ZonedDateTime.parse(time).withZoneSameInstant(zone)

    private fun isActive(trigger: Trigger.TimeWindow, now: String, zone: ZoneId = madrid) =
        TimeWindowEvaluator.isActive(trigger, at(now, zone))

    private fun nextStart(trigger: Trigger.TimeWindow, now: String, zone: ZoneId = madrid) =
        TimeWindowEvaluator.nextStartMillis(trigger, at(now, zone))

    /** Also checks that the window really is active at [expected]. */
    private fun assertNextStart(expected: String, trigger: Trigger.TimeWindow, now: String, zone: ZoneId = madrid) {
        assertEquals(at(expected, zone).toInstant().toEpochMilli(), nextStart(trigger, now, zone))
        assertTrue(isActive(trigger, expected, zone))
    }
}
