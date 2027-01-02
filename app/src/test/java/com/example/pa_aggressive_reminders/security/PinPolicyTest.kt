package com.example.pa_aggressive_reminders.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinPolicyTest {

    @Test
    fun pinNeeds12To256Symbols() {
        fun issues(length: Int) = PinPolicy.validatePin("Ab1!".padEnd(length, 'x'))

        assertEquals(setOf(PinIssue.TOO_SHORT), issues(11))
        assertEquals(emptySet<PinIssue>(), issues(12))
        assertEquals(emptySet<PinIssue>(), issues(256))
        assertEquals(setOf(PinIssue.TOO_LONG), issues(257))
    }

    @Test
    fun emptyPinMissesEverything() {
        val expected = PinIssue.entries.toSet() - setOf(PinIssue.TOO_LONG, PinIssue.UNSUPPORTED_CHAR)
        assertEquals(expected, PinPolicy.validatePin(""))
    }

    @Test
    fun everyMissingCharacterClassIsReported() {
        val issues = mapOf(
            "abcdefgh123!" to PinIssue.MISSING_UPPERCASE,
            "ABCDEFGH123!" to PinIssue.MISSING_LOWERCASE,
            "ABCDefghijk!" to PinIssue.MISSING_DIGIT,
            "ABCDefgh1234" to PinIssue.MISSING_SYMBOL,
        )
        for ((pin, issue) in issues) {
            assertEquals(pin, setOf(issue), PinPolicy.validatePin(pin))
            assertFalse(pin, PinPolicy.isValidPin(pin))
        }
    }

    @Test
    fun keyboardSymbolsCountAsTheSymbol() {
        for (symbol in "!?#@_-()'«»…•+=$€£^`|~×÷±≠≈≤≥∞√∆°©®™✓") {
            assertTrue("$symbol", PinPolicy.isPunctuationOrSymbol(symbol))
            assertTrue("$symbol", PinPolicy.isValidPin("ABCDefgh123$symbol"))
        }
        // A letter, even though it sits on the symbol page.
        assertFalse(PinPolicy.isPunctuationOrSymbol('π'))
        assertTrue(PinPolicy.isValidPin("ABCDefgh12!π"))
    }

    @Test
    fun invisibleCombiningAndSurrogateCharactersAreRejected() {
        val unsupported = listOf(
            " ", "\t", "\n", "\r", "\u00A0", "\u2003", "\u2028", "\u2029", // whitespace
            "\u0000", "\u007F", // control
            "\u200B", "\u200D", "\uFEFF", // format
            "\u0301", "\u0903", "\u20DD", // combining
            "\uE000", "\uFFFF", // private use and unassigned
            "\uD83D\uDE00", "\uD83D", // emoji and half of one
        )
        for (text in unsupported) {
            val name = text.map { "U+%04X".format(it.code) }.toString()
            assertTrue(name, text.none(PinPolicy::isAllowedChar))
            assertEquals(name, setOf(PinIssue.UNSUPPORTED_CHAR), PinPolicy.validatePin("ABCDefgh123!$text"))
        }
    }

    @Test
    fun whatGboardTypesInEnglishIsAllowed() {
        val alternates = "éēœßẞÑΩμ¹⁰ⁿ½⅒¡‽·—‚„‹⟩§‡″¢₱₹∅←↓‰℅№★♠♪"
        for (ch in ('!'..'~') + alternates.toList()) {
            assertTrue("$ch", PinPolicy.isAllowedChar(ch))
            assertTrue("$ch", PinPolicy.isValidPin("ABCDefgh123!$ch"))
        }
    }

    @Test
    fun whatGboardCannotTypeInEnglishIsRejected() {
        // Includes lookalikes of what it can type: the minus sign, a Cyrillic A and a Greek Delta.
        for (ch in "−АΔЖжα١１你łřÿ₴₿≡☺❤") {
            assertFalse("$ch", PinPolicy.isAllowedChar(ch))
            assertEquals("$ch", setOf(PinIssue.UNSUPPORTED_CHAR), PinPolicy.validatePin("ABCDefgh123!$ch"))
        }
    }

    @Test
    fun superscriptsAndFractionsAreNeitherDigitNorSymbol() {
        for (ch in "¹½ⁿ") {
            val expected = setOf(PinIssue.MISSING_DIGIT, PinIssue.MISSING_SYMBOL)
            assertEquals("$ch", expected, PinPolicy.validatePin("ABCDEFabcdef$ch"))
        }
    }

    @Test
    fun existingPinIsOnlyCheckedForItsLength() {
        assertFalse(PinPolicy.hasValidLength("−".repeat(11)))
        assertTrue(PinPolicy.hasValidLength("−".repeat(12)))
        assertTrue(PinPolicy.hasValidLength("−".repeat(256)))
        assertFalse(PinPolicy.hasValidLength("−".repeat(257)))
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
