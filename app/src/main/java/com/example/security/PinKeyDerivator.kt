package com.example.security

import android.util.Base64
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class PinVerifierRecord(
    val algorithm: String,
    val iterations: Int,
    val keyLengthBits: Int,
    val saltB64: String,
    val verifierB64: String
) {
    fun toJson(): String = JSONObject().apply {
        put("algorithm", algorithm)
        put("iterations", iterations)
        put("keyLengthBits", keyLengthBits)
        put("saltB64", saltB64)
        put("verifierB64", verifierB64)
    }.toString()

    companion object {
        fun fromJson(raw: String): PinVerifierRecord? = try {
            val obj = JSONObject(raw)
            val algo = obj.getString("algorithm")
            val iterations = obj.getInt("iterations")
            val keyLen = obj.getInt("keyLengthBits")
            val salt = obj.getString("saltB64")
            val verifier = obj.getString("verifierB64")
            if (algo.isBlank() || salt.isBlank() || verifier.isBlank() || iterations <= 0 || keyLen <= 0) {
                null
            } else {
                PinVerifierRecord(algo, iterations, keyLen, salt, verifier)
            }
        } catch (_: Exception) {
            null
        }
    }
}

object PinKeyDerivator {
    const val ALGO_PBKDF2_V2 = "PBKDF2-HMAC-SHA256-v2"
    const val DEFAULT_ITERATIONS = 120_000
    const val DEFAULT_KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val JCE_ALGO = "PBKDF2WithHmacSHA256"

    fun createVerifier(
        pin: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        keyLengthBits: Int = DEFAULT_KEY_LENGTH_BITS
    ): PinVerifierRecord {
        require(iterations >= 10_000) { "PBKDF2 iteration count too low." }
        require(keyLengthBits >= 256) { "PBKDF2 key length must be at least 256 bits." }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val derived = derive(pin, salt, iterations, keyLengthBits)
        return try {
            PinVerifierRecord(
                algorithm = ALGO_PBKDF2_V2,
                iterations = iterations,
                keyLengthBits = keyLengthBits,
                saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP),
                verifierB64 = Base64.encodeToString(derived, Base64.NO_WRAP)
            )
        } finally {
            derived.fill(0)
        }
    }

    fun verifyPbkdf2(pin: CharArray, record: PinVerifierRecord): Boolean {
        if (record.algorithm != ALGO_PBKDF2_V2) return false
        val salt = try {
            Base64.decode(record.saltB64, Base64.NO_WRAP)
        } catch (_: Exception) {
            return false
        }
        val expected = try {
            Base64.decode(record.verifierB64, Base64.NO_WRAP)
        } catch (_: Exception) {
            return false
        }
        val actual = derive(pin, salt, record.iterations, record.keyLengthBits)
        return try {
            MessageDigest.isEqual(expected, actual)
        } finally {
            actual.fill(0)
            expected.fill(0)
        }
    }

    /**
     * Backward-compatible verifier for legacy v1 salted SHA-256 vaults so existing owners
     * are never locked out and are transparently migrated to PBKDF2-HMAC-SHA256 on login.
     */
    fun verifyLegacySha256(pin: CharArray, saltB64: String, expectedHashB64: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(saltB64.toByteArray(Charsets.UTF_8))
        val pinStr = String(pin).trim()
        val actualBytes = digest.digest(pinStr.toByteArray(Charsets.UTF_8))
        val actualB64 = Base64.encodeToString(actualBytes, Base64.NO_WRAP)
        return MessageDigest.isEqual(
            expectedHashB64.toByteArray(Charsets.UTF_8),
            actualB64.toByteArray(Charsets.UTF_8)
        )
    }

    private fun derive(pin: CharArray, salt: ByteArray, iterations: Int, keyLengthBits: Int): ByteArray {
        val spec = PBEKeySpec(pin, salt, iterations, keyLengthBits)
        return try {
            val factory = SecretKeyFactory.getInstance(JCE_ALGO)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
