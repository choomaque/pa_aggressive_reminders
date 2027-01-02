package com.example.pa_aggressive_reminders.security

import com.example.pa_aggressive_reminders.data.PinRecord
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Salted PIN hashing. Slow by design, so call it off the main thread. */
object PinCrypto {

    const val DEFAULT_ITERATIONS = 600_000
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val SALT_BYTES = 16
    private const val KEY_LENGTH_BITS = 256

    /** A record with a new random salt and no failed attempts. */
    fun hashPin(pin: String, iterations: Int = DEFAULT_ITERATIONS): PinRecord {
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val encoder = Base64.getEncoder()
        return PinRecord(
            saltBase64 = encoder.encodeToString(salt),
            hashBase64 = encoder.encodeToString(derive(pin, salt, iterations)),
            iterations = iterations,
            pinLength = pin.length,
        )
    }

    /** False if [pin] is wrong or [record] is unusable. */
    fun verifyPin(pin: String, record: PinRecord): Boolean = try {
        val decoder = Base64.getDecoder()
        val expected = decoder.decode(record.hashBase64)
        val actual = derive(pin, decoder.decode(record.saltBase64), record.iterations)
        MessageDigest.isEqual(expected, actual)
    } catch (_: IllegalArgumentException) { // Malformed Base64, an empty salt or a non-positive iteration count.
        false
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val password = pin.toCharArray()
        var spec: PBEKeySpec? = null
        try {
            spec = PBEKeySpec(password, salt, iterations, KEY_LENGTH_BITS)
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            password.fill('\u0000')
            spec?.clearPassword()
        }
    }
}
