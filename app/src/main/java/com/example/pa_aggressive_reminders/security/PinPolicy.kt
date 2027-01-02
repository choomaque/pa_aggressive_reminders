package com.example.pa_aggressive_reminders.security

/** A rule that a new PIN breaks. */
enum class PinIssue {
    TOO_SHORT,
    TOO_LONG,
    UNSUPPORTED_CHAR,
    MISSING_UPPERCASE,
    MISSING_LOWERCASE,
    MISSING_DIGIT,
    MISSING_SYMBOL,
}

/** Rules for valid PINs, the wait after failed attempts, and when the app locks itself. */
object PinPolicy {

    const val MIN_LENGTH = 12
    const val MAX_LENGTH = 256

    /** What a PIN field holds at most. Above [MAX_LENGTH], so a PIN that is too long is reported and not cut off. */
    const val MAX_INPUT_LENGTH = 1_024

    /** The failed attempt with this number is the first one followed by a wait. */
    const val FREE_ATTEMPTS = 5
    const val INITIAL_BACKOFF_MS = 30_000L
    const val MAX_BACKOFF_MS = 900_000L

    /** Long enough to copy an address or a Maps link from another app. */
    const val BACKGROUND_LOCK_TIMEOUT_MS = 120_000L

    /** Enough to pass [MAX_BACKOFF_MS] without overflowing. */
    private const val MAX_DOUBLINGS = 5

    /** What stock English Gboard can type into a password field besides ASCII, mostly with a long press. */
    private const val GBOARD_EXTRAS =
        "ÀÁÂÃÄÅÆÇÈÉÊËÌÍÎÏÑÒÓÔÕÖØÙÚÛÜĀĒĪŌŒŪẞ" +
            "àáâãäåæçèéêëìíîïñòóôõöøùúûüāēīōœūßΠΩμπ" +
            "¹²³⁴⁵⁶⁷⁸⁹⁰ⁿ½⅓⅔¼¾⅕⅖⅗⅘⅙⅚⅐⅛⅜⅝⅞⅑⅒" +
            "¡¿‽…·•–—‘’‚“”„‹›«»⟨⟩§¶†‡′″" +
            "¢£¥€₱₹±×÷√∞∅∆≈≠≤≥←↑→↓°‰℅№©®™★♠♣♥♦♪✓"

    /** What Unicode calls a mandatory line break. */
    private const val LINE_BREAKS = "\n\r\u000B\u000C\u0085\u2028\u2029"

    /** Unicode counts characters like + = $ ^ | ~ as symbols, not as punctuation. */
    private val PUNCTUATION_AND_SYMBOLS = setOf(
        CharCategory.CONNECTOR_PUNCTUATION,
        CharCategory.DASH_PUNCTUATION,
        CharCategory.START_PUNCTUATION,
        CharCategory.END_PUNCTUATION,
        CharCategory.INITIAL_QUOTE_PUNCTUATION,
        CharCategory.FINAL_QUOTE_PUNCTUATION,
        CharCategory.OTHER_PUNCTUATION,
        CharCategory.MATH_SYMBOL,
        CharCategory.CURRENCY_SYMBOL,
        CharCategory.MODIFIER_SYMBOL,
        CharCategory.OTHER_SYMBOL,
    )

    /**
     * What stock English Gboard can type into a PIN field, except the space. Unlocking takes typing, so a new PIN with
     * anything else would lock the user out. All of it is visible and fits into one [Char], so a PIN's length is the
     * number of symbols the user sees.
     */
    fun isAllowedChar(ch: Char): Boolean = ch in '!'..'~' || ch in GBOARD_EXTRAS

    fun isPunctuationOrSymbol(ch: Char): Boolean = ch.category in PUNCTUATION_AND_SYMBOLS

    /** Every rule that [pin] breaks, or an empty set if it's valid. */
    fun validatePin(pin: String): Set<PinIssue> = buildSet {
        if (pin.length < MIN_LENGTH) add(PinIssue.TOO_SHORT)
        if (pin.length > MAX_LENGTH) add(PinIssue.TOO_LONG)
        if (!pin.all(::isAllowedChar)) add(PinIssue.UNSUPPORTED_CHAR)
        if (pin.none { it.isUpperCase() }) add(PinIssue.MISSING_UPPERCASE)
        if (pin.none { it.isLowerCase() }) add(PinIssue.MISSING_LOWERCASE)
        if (pin.none { it in '0'..'9' }) add(PinIssue.MISSING_DIGIT)
        if (pin.none(::isPunctuationOrSymbol)) add(PinIssue.MISSING_SYMBOL)
    }

    fun isValidPin(pin: String): Boolean = validatePin(pin).isEmpty()

    /** All that is checked about an existing PIN, so that stricter rules for new ones lock nobody out. */
    fun hasValidLength(pin: String): Boolean = pin.length in MIN_LENGTH..MAX_LENGTH

    fun isLineBreak(ch: Char): Boolean = ch in LINE_BREAKS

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
