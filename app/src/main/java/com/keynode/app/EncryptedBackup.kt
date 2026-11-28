package com.keynode.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable encrypted backup container: KNBX | version | salt(16) | iv(12) | AES-GCM payload. */
object EncryptedBackup {
    private val magic = byteArrayOf('K'.code.toByte(), 'N'.code.toByte(), 'B'.code.toByte(), 'X'.code.toByte())
    private const val VERSION: Byte = 1
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val ITERATIONS = 310_000

    fun encryptXlsx(xlsx: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 10) { "Пароль резервной копии должен содержать не менее 10 символов" }
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_SIZE).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(magic + byteArrayOf(VERSION))
        val encrypted = cipher.doFinal(xlsx)
        return magic + byteArrayOf(VERSION) + salt + iv + encrypted
    }

    fun decryptBackup(bytes: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 10) { "Пароль резервной копии должен содержать не менее 10 символов" }
        require(isEncrypted(bytes)) { "Это не резервная копия KeyNode (.kbx)" }
        require(bytes.size > magic.size + 1 + SALT_SIZE + IV_SIZE + 16) { "Файл резервной копии повреждён" }
        val version = bytes[4]
        require(version == VERSION) { "Неподдерживаемая версия резервной копии" }
        val saltStart = 5
        val ivStart = saltStart + SALT_SIZE
        val payloadStart = ivStart + IV_SIZE
        val salt = bytes.copyOfRange(saltStart, ivStart)
        val iv = bytes.copyOfRange(ivStart, payloadStart)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(magic + byteArrayOf(VERSION))
        return try {
            cipher.doFinal(bytes.copyOfRange(payloadStart, bytes.size))
        } catch (e: Exception) {
            throw IllegalArgumentException("Не удалось открыть резервную копию: неверный пароль или повреждённый файл", e)
        }
    }

    fun isEncrypted(bytes: ByteArray): Boolean = bytes.size >= 5 && bytes.copyOfRange(0, 4).contentEquals(magic)

    fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        return try {
            SecretKeySpec(
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded,
                "AES"
            )
        } finally { spec.clearPassword() }
    }
}
