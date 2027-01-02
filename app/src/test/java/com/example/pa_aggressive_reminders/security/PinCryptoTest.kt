package com.example.pa_aggressive_reminders.security

import com.example.pa_aggressive_reminders.data.PinRecord
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCryptoTest {

    private val record = PinCrypto.hashPin("482913", FAST_ITERATIONS)

    @Test
    fun acceptsOnlyTheHashedPin() {
        assertTrue(PinCrypto.verifyPin("482913", record))
        for (wrong in listOf("482914", "48291", "4829130", "")) assertFalse(wrong, PinCrypto.verifyPin(wrong, record))
    }

    @Test
    fun newRecordHasTheExpectedShape() {
        assertEquals(16, Base64.getDecoder().decode(record.saltBase64).size)
        assertEquals(32, Base64.getDecoder().decode(record.hashBase64).size)
        assertEquals(FAST_ITERATIONS, record.iterations)
        assertEquals(0, record.failedAttempts)
        assertEquals(0L, record.lockedUntilEpochMillis)
    }

    @Test
    fun samePinGetsANewSaltEachTime() {
        val other = PinCrypto.hashPin("482913", FAST_ITERATIONS)
        assertNotEquals(record.saltBase64, other.saltBase64)
        assertNotEquals(record.hashBase64, other.hashBase64)
    }

    @Test
    fun verifiesWithTheIterationsOfTheRecord() {
        assertTrue(PinCrypto.verifyPin("1234", PinCrypto.hashPin("1234", FAST_ITERATIONS * 2)))
        assertFalse(PinCrypto.verifyPin("482913", record.copy(iterations = FAST_ITERATIONS + 1)))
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
        for (broken in unusable) assertFalse("$broken", PinCrypto.verifyPin("482913", broken))
    }

    @Test
    fun defaultIterations() {
        assertEquals(600_000, PinCrypto.DEFAULT_ITERATIONS)
    }

    private companion object {
        const val FAST_ITERATIONS = 10
    }
}
