package com.example.pa_aggressive_reminders.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinPolicyTest {

    @Test
    fun pinNeedsFourToEightDigits() {
        for (length in listOf(4, 6, 8)) assertTrue("length $length", PinPolicy.isValidPin("1".repeat(length)))
        for (length in listOf(0, 3, 9)) assertFalse("length $length", PinPolicy.isValidPin("1".repeat(length)))
    }

    @Test
    fun pinRejectsAnythingButAsciiDigits() {
        for (pin in listOf("12a4", "12 4", "-123", "١٢٣٤", "１２３４")) assertFalse(pin, PinPolicy.isValidPin(pin))
    }

    @Test
    fun backoffDoublesFromTheFifthFailureUpToTheCap() {
        val expectedSeconds = mapOf(
            0 to 0L, 1 to 0L, 2 to 0L, 3 to 0L, 4 to 0L,
            5 to 30L, 6 to 60L, 7 to 120L, 8 to 240L, 9 to 480L, 10 to 900L, 100 to 900L,
        )
        for ((attempts, seconds) in expectedSeconds) {
            assertEquals("attempt $attempts", seconds * 1_000L, PinPolicy.backoffDurationMillis(attempts))
        }
    }

    @Test
    fun lockedUntilIsZeroWithoutBackoff() {
        assertEquals(0L, PinPolicy.lockedUntilMillis(failedAttempts = 4, nowEpochMs = NOW))
        assertEquals(NOW + 30_000L, PinPolicy.lockedUntilMillis(failedAttempts = 5, nowEpochMs = NOW))
    }

    @Test
    fun remainingLockoutCountsDownToZero() {
        assertEquals(30_000L, PinPolicy.remainingLockoutMillis(NOW + 30_000L, NOW))
        assertEquals(0L, PinPolicy.remainingLockoutMillis(NOW, NOW))
        assertEquals(0L, PinPolicy.remainingLockoutMillis(NOW - 1L, NOW))
        assertEquals(0L, PinPolicy.remainingLockoutMillis(0L, NOW))
    }

    @Test
    fun remainingLockoutIsCappedAfterABackwardClockJump() {
        val oneYearMs = 365L * 24 * 3_600_000
        assertEquals(PinPolicy.MAX_BACKOFF_MS, PinPolicy.remainingLockoutMillis(NOW + oneYearMs, NOW))
        assertEquals(900, PinPolicy.remainingLockoutSeconds(NOW + oneYearMs, NOW))
    }

    @Test
    fun remainingSecondsRoundUp() {
        assertEquals(30, PinPolicy.remainingLockoutSeconds(NOW + 30_000L, NOW))
        assertEquals(30, PinPolicy.remainingLockoutSeconds(NOW + 29_001L, NOW))
        assertEquals(1, PinPolicy.remainingLockoutSeconds(NOW + 1L, NOW))
        assertEquals(0, PinPolicy.remainingLockoutSeconds(NOW, NOW))
    }

    @Test
    fun neverLocksWithoutAPin() {
        assertFalse(shouldLock(hasPin = false, isUnlocked = false, screenTurnedOff = true, backgroundedAt = 0L))
    }

    @Test
    fun locksAfterAColdStart() {
        assertTrue(shouldLock(isUnlocked = false))
    }

    @Test
    fun locksAfterTheScreenTurnedOff() {
        assertTrue(shouldLock(screenTurnedOff = true))
        assertTrue(shouldLock(screenTurnedOff = true, backgroundedAt = NOW - 1L))
    }

    @Test
    fun locksAfterTwoMinutesInTheBackground() {
        assertFalse(shouldLock(backgroundedAt = NOW - 119_999L))
        assertTrue(shouldLock(backgroundedAt = NOW - 120_000L))
    }

    @Test
    fun staysUnlockedIfNeverBackgrounded() {
        assertFalse(shouldLock(backgroundedAt = null))
    }

    private fun shouldLock(
        hasPin: Boolean = true,
        isUnlocked: Boolean = true,
        screenTurnedOff: Boolean = false,
        backgroundedAt: Long? = null,
    ) = PinPolicy.shouldLockOnResume(hasPin, isUnlocked, screenTurnedOff, backgroundedAt, nowElapsedMs = NOW)

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
