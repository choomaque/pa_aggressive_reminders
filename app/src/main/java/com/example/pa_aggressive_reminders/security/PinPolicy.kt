package com.example.pa_aggressive_reminders.security

/** Rules for valid PINs, the wait after failed attempts, and when the app locks itself. */
object PinPolicy {

    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 8

    /** The failed attempt with this number is the first one followed by a wait. */
    const val FREE_ATTEMPTS = 5
    const val INITIAL_BACKOFF_MS = 30_000L
    const val MAX_BACKOFF_MS = 900_000L

    /** Long enough to copy an address or a Maps link from another app. */
    const val BACKGROUND_LOCK_TIMEOUT_MS = 120_000L

    /** Enough to pass [MAX_BACKOFF_MS] without overflowing. */
    private const val MAX_DOUBLINGS = 5

    fun isValidPin(pin: String): Boolean = pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    fun backoffDurationMillis(failedAttempts: Int): Long {
        if (failedAttempts < FREE_ATTEMPTS) return 0L
        val doublings = (failedAttempts - FREE_ATTEMPTS).coerceAtMost(MAX_DOUBLINGS)
        return (INITIAL_BACKOFF_MS shl doublings).coerceAtMost(MAX_BACKOFF_MS)
    }

    /** When the next attempt is allowed, or 0 if that is right away. */
    fun lockedUntilMillis(failedAttempts: Int, nowEpochMs: Long): Long {
        val backoff = backoffDurationMillis(failedAttempts)
        return if (backoff == 0L) 0L else nowEpochMs + backoff
    }

    /** Never more than [MAX_BACKOFF_MS], even if the clock was set back after the lockout started. */
    fun remainingLockoutMillis(lockedUntilEpochMs: Long, nowEpochMs: Long): Long =
        (lockedUntilEpochMs - nowEpochMs).coerceIn(0L, MAX_BACKOFF_MS)

    /** Rounded up, so it only reaches 0 once the lockout is over. */
    fun remainingLockoutSeconds(lockedUntilEpochMs: Long, nowEpochMs: Long): Int =
        ((remainingLockoutMillis(lockedUntilEpochMs, nowEpochMs) + 999L) / 1_000L).toInt()

    /** [isUnlocked] is false after a cold start. [backgroundedAtElapsedMs] is null if the app never left the screen. */
    fun shouldLockOnResume(
        hasPin: Boolean,
        isUnlocked: Boolean,
        screenTurnedOff: Boolean,
        backgroundedAtElapsedMs: Long?,
        nowElapsedMs: Long,
    ): Boolean {
        if (!hasPin) return false
        val timedOut = backgroundedAtElapsedMs != null &&
            nowElapsedMs - backgroundedAtElapsedMs >= BACKGROUND_LOCK_TIMEOUT_MS
        return !isUnlocked || screenTurnedOff || timedOut
    }
}
