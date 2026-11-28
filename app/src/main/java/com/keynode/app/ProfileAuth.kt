package com.keynode.app

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object ProfileAuth {
    const val CURRENT_ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun newSalt(): String {
        val bytes = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun hashSecret(secret: String, saltBase64: String, iterations: Int = CURRENT_ITERATIONS): String {
        val derived = deriveSecretBytes(secret, saltBase64, iterations)
        return try {
            Base64.getEncoder().encodeToString(derived)
        } finally {
            derived.fill(0)
        }
    }

    fun deriveSecretBytes(secret: String, saltBase64: String, iterations: Int = CURRENT_ITERATIONS): ByteArray {
        require(iterations in 100_000..2_000_000) { "Invalid PBKDF2 iteration count" }
        val salt = Base64.getDecoder().decode(saltBase64)
        require(salt.size >= SALT_BYTES) { "Invalid salt" }
        val secretChars = secret.toCharArray()
        val spec = PBEKeySpec(secretChars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            secretChars.fill('\u0000')
        }
    }

    fun matches(
        candidate: String,
        salt: String,
        expectedHash: String,
        iterations: Int = CURRENT_ITERATIONS
    ): Boolean {
        if (salt.isBlank() || expectedHash.isBlank()) return false
        return try {
            MessageDigest.isEqual(
                Base64.getDecoder().decode(hashSecret(candidate, salt, iterations)),
                Base64.getDecoder().decode(expectedHash)
            )
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeProfile(name: String): String = name.trim().lowercase(Locale.ROOT)
}
