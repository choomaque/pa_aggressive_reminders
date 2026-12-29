package com.example.pa_aggressive_reminders.overlay

/** Countdown math for the overlay's Close button. All times are monotonic milliseconds. */
object OverlayCooldown {
    const val MIN_SECONDS = 0
    const val MAX_SECONDS = 60
    const val DEFAULT_SECONDS = 5

    fun clampSeconds(seconds: Int): Int = seconds.coerceIn(MIN_SECONDS, MAX_SECONDS)

    fun deadlineMillis(nowElapsedMs: Long, seconds: Int): Long = nowElapsedMs + clampSeconds(seconds) * 1_000L

    /** Rounds up, so the last second still shows as 1 until the deadline passes. */
    fun remainingSeconds(nowElapsedMs: Long, deadlineElapsedMs: Long): Int {
        val remainingMs = deadlineElapsedMs - nowElapsedMs
        return if (remainingMs <= 0L) 0 else ((remainingMs + 999L) / 1_000L).toInt()
    }

    /** Delay until [remainingSeconds] next changes, correcting for late ticks. Null once finished. */
    fun nextTickDelayMillis(nowElapsedMs: Long, deadlineElapsedMs: Long): Long? {
        val remainingMs = deadlineElapsedMs - nowElapsedMs
        if (remainingMs <= 0L) return null
        val mod = remainingMs % 1_000L
        return if (mod == 0L) 1_000L else mod
    }
}
