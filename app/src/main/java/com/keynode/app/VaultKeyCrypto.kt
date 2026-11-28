package com.keynode.app

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** JVM-only primitives for wrapping the random vault data-encryption key (DEK). */
internal object VaultKeyCrypto {
    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val IV_BYTES = 12
    const val DEFAULT_ITERATIONS = 310_000

    data class WrappedKey(val salt: ByteArray, val encrypted: ByteArray)

    fun wrapWithPasscode(
        dataKey: ByteArray,
        passcode: CharArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_ITERATIONS,
        aad: ByteArray
    ): ByteArray {
        require(dataKey.size == 32) { "Vault data key must be 256 bits" }
        val wrappingKey = derive(passcode, salt, iterations)
        try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrappingKey, "AES"))
            cipher.updateAAD(aad)
            val encrypted = cipher.doFinal(dataKey)
            return cipher.iv + encrypted
        } finally {
            wrappingKey.fill(0)
            passcode.fill('\u0000')
        }
    }

    fun unwrapWithPasscode(
        wrapped: ByteArray,
        passcode: CharArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_ITERATIONS,
        aad: ByteArray
    ): ByteArray {
        require(wrapped.size >= IV_BYTES + 32 + TAG_BITS / 8) { "Wrapped key is truncated" }
        val wrappingKey = derive(passcode, salt, iterations)
        try {
            val iv = wrapped.copyOfRange(0, IV_BYTES)
            val encrypted = wrapped.copyOfRange(IV_BYTES, wrapped.size)
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(wrappingKey, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            val result = cipher.doFinal(encrypted)
            require(result.size == 32) { "Invalid vault key length" }
            return result
        } finally {
            wrappingKey.fill(0)
            passcode.fill('\u0000')
        }
    }

    fun randomSalt(): ByteArray = ByteArray(16).also(SecureRandom()::nextBytes)

    fun randomDataKey(): ByteArray = ByteArray(32).also(SecureRandom()::nextBytes)

    private fun derive(passcode: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        require(salt.size >= 16) { "Salt must be at least 128 bits" }
        require(iterations in 100_000..2_000_000) { "Invalid PBKDF2 iteration count" }
        val spec = PBEKeySpec(passcode, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
