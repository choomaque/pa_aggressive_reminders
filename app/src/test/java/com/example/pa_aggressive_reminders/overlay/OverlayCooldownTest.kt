package com.example.pa_aggressive_reminders.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayCooldownTest {

    private val start = 100_000L
    private val deadline = OverlayCooldown.deadlineMillis(start, 5)

    @Test
    fun secondsAreClampedToValidRange() {
        val clamped = listOf(-5, 0, 5, 60, 120).map(OverlayCooldown::clampSeconds)

        assertEquals(listOf(0, 0, 5, 60, 60), clamped)
    }

    @Test
    fun deadlineUsesClampedSeconds() {
        assertEquals(start, OverlayCooldown.deadlineMillis(start, -5))
        assertEquals(start, OverlayCooldown.deadlineMillis(start, 0))
        assertEquals(start + 5_000L, OverlayCooldown.deadlineMillis(start, 5))
        assertEquals(start + 60_000L, OverlayCooldown.deadlineMillis(start, 120))
    }

    @Test
    fun remainingSecondsRoundUpUntilDeadline() {
        assertEquals(5, OverlayCooldown.remainingSeconds(start, deadline))
        assertEquals(5, OverlayCooldown.remainingSeconds(start + 1L, deadline))
        assertEquals(1, OverlayCooldown.remainingSeconds(start + 4_999L, deadline))
        assertEquals(0, OverlayCooldown.remainingSeconds(deadline, deadline))
        assertEquals(0, OverlayCooldown.remainingSeconds(deadline + 10_000L, deadline))
    }

    @Test
    fun zeroCooldownIsFinishedImmediately() {
        val zeroDeadline = OverlayCooldown.deadlineMillis(start, 0)

        assertEquals(0, OverlayCooldown.remainingSeconds(start, zeroDeadline))
        assertNull(OverlayCooldown.nextTickDelayMillis(start, zeroDeadline))
    }

    @Test
    fun nextTickLandsOnTheNextSecondBoundary() {
        assertEquals(1_000L, OverlayCooldown.nextTickDelayMillis(start, deadline))
        assertEquals(985L, OverlayCooldown.nextTickDelayMillis(start + 1_015L, deadline))
        assertEquals(1L, OverlayCooldown.nextTickDelayMillis(deadline - 1L, deadline))
    }

    @Test
    fun noTickIsScheduledOnceFinished() {
        assertNull(OverlayCooldown.nextTickDelayMillis(deadline, deadline))
        assertNull(OverlayCooldown.nextTickDelayMillis(deadline + 1L, deadline))
    }
}
