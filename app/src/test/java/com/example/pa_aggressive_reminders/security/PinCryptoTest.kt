package com.example.pa_aggressive_reminders.security

import com.example.pa_aggressive_reminders.data.PinRecord
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCryptoTest {

    private val record = PinCrypto.hashPin(PIN, FAST_ITERATIONS)

    @Test
    fun acceptsOnlyTheHashedPin() {
        assertTrue(PinCrypto.verifyPin(PIN, record))
        val wrongPins = listOf(PIN.replace('×', 'x'), PIN.replace('∆', 'Δ'), PIN.dropLast(1), "${PIN}0", PIN.lowercase(), "")
        for (wrong in wrongPins) assertFalse(wrong, PinCrypto.verifyPin(wrong, record))
    }

    @Test
    fun longestPinRoundTrips() {
        val pin = "Ab1×√€".repeat(PinPolicy.MAX_LENGTH).take(PinPolicy.MAX_LENGTH)
        val longRecord = PinCrypto.hashPin(pin, FAST_ITERATIONS)

        assertEquals(256, longRecord.pinLength)
        assertTrue(PinCrypto.verifyPin(pin, longRecord))
        assertFalse(PinCrypto.verifyPin(pin.dropLast(1), longRecord))
        assertFalse(PinCrypto.verifyPin(pin.dropLast(1) + "?", longRecord))
    }

    @Test
    fun newRecordHasTheExpectedShape() {
        assertEquals(16, Base64.getDecoder().decode(record.saltBase64).size)
        assertEquals(32, Base64.getDecoder().decode(record.hashBase64).size)
        assertEquals(FAST_ITERATIONS, record.iterations)
        assertEquals(PIN.length, record.pinLength)
        assertEquals(0, record.failedAttempts)
        assertEquals(0L, record.lockedUntilEpochMillis)
    }

    @Test
    fun samePinGetsANewSaltEachTime() {
        val other = PinCrypto.hashPin(PIN, FAST_ITERATIONS)
        assertNotEquals(record.saltBase64, other.saltBase64)
        assertNotEquals(record.hashBase64, other.hashBase64)
    }

    @Test
    fun verifiesWithTheIterationsOfTheRecord() {
        assertTrue(PinCrypto.verifyPin(PIN, PinCrypto.hashPin(PIN, FAST_ITERATIONS * 2)))
        assertFalse(PinCrypto.verifyPin(PIN, record.copy(iterations = FAST_ITERATIONS + 1)))
    }

    @Test
    fun matchesAKnownPbkdf2Vector() {
        // RFC 7914, section 11: PBKDF2-HMAC-SHA-256 (P="passwd", S="salt", c=1), first 32 bytes.
        val hash = "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val encoder = Base64.getEncoder()
        val known = PinRecord(
            saltBase64 = encoder.encodeToString("salt".toByteArray()),
            hashBase64 = encoder.encodeToString(hash),
            iterations = 1,
            pinLength = "passwd".length,
        )
        assertTrue(PinCrypto.verifyPin("passwd", known))
    }

    @Test
    fun unusableRecordsNeverMatch() {
        val unusable = listOf(
            record.copy(saltBase64 = "not base64!"),
            record.copy(hashBase64 = "not base64!"),
            record.copy(saltBase64 = ""),
            record.copy(hashBase64 = ""),
            record.copy(iterations = 0),
            record.copy(iterations = -1),
        )
        for (broken in unusable) assertFalse("$broken", PinCrypto.verifyPin(PIN, broken))
    }

    @Test
    fun defaultIterations() {
        assertEquals(600_000, PinCrypto.DEFAULT_ITERATIONS)
    }

    private companion object {
        const val FAST_ITERATIONS = 10

        /** Mixes in symbols that only Gboard's second symbol page has. */
        const val PIN = "Ab1×÷√π€∆!@#"
    }
}
