package com.keynode.app

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Streaming AES-256-GCM attachment container. Format: 12-byte IV || ciphertext || 16-byte tag. */
internal object AttachmentFileCrypto {
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private class WipingBuffer(initialSize: Int) : ByteArrayOutputStream(initialSize) {
        fun clearSensitive() { buf.fill(0); reset() }
    }

    fun encrypt(input: InputStream, output: OutputStream, key: SecretKey, aad: ByteArray, maxBytes: Int): Long {
        require(maxBytes > 0) { "Лимит вложения должен быть положительным" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(aad)
        }
        var written = 0L
        val buffer = ByteArray(8_192)
        try {
            output.use { raw ->
                raw.write(cipher.iv)
                CipherOutputStream(raw, cipher).use { encrypted ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        written += n
                        require(written <= maxBytes.toLong()) { "Вложение превышает допустимый размер" }
                        encrypted.write(buffer, 0, n)
                    }
                }
            }
            require(written > 0) { "Пустые вложения не поддерживаются" }
            return written
        } finally { buffer.fill(0) }
    }

    /** Returns bytes only after CipherInputStream has consumed and authenticated the GCM tag. */
    fun decrypt(
        input: InputStream,
        key: SecretKey,
        aad: ByteArray,
        maxBytes: Int,
        expectedSize: Long
    ): ByteArray {
        require(expectedSize in 1..maxBytes.toLong()) { "Некорректный размер вложения" }
        val data = DataInputStream(input)
        val iv = ByteArray(IV_BYTES)
        data.readFully(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            updateAAD(aad)
        }
        val output = WipingBuffer(expectedSize.toInt())
        val buffer = ByteArray(8_192)
        try {
            CipherInputStream(data, cipher).use { decrypted ->
                var total = 0L
                while (true) {
                    val n = decrypted.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= maxBytes.toLong() && total <= expectedSize) { "Расшифрованное вложение превышает ожидаемый размер" }
                    output.write(buffer, 0, n)
                }
            }
            require(output.size().toLong() == expectedSize) { "Размер вложения не совпадает с метаданными" }
            return output.toByteArray()
        } finally {
            buffer.fill(0)
            output.clearSensitive()
            iv.fill(0)
        }
    }
}
