package com.keynode.app

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable encrypted backup: KNBX | version | salt(16) | iv(12) | AES-GCM payload. */
object EncryptedBackup {
    private val magic = byteArrayOf('K'.code.toByte(), 'N'.code.toByte(), 'B'.code.toByte(), 'X'.code.toByte())
    private const val XLSX_VERSION: Byte = 1
    private const val VAULT_VERSION: Byte = 2
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val ITERATIONS = 310_000

    /** Legacy encrypted XLSX format, retained for backwards compatibility. */
    fun encryptXlsx(xlsx: ByteArray, passphrase: CharArray): ByteArray = encryptPayload(xlsx, passphrase, XLSX_VERSION)

    /** Complete KeyNode backup, including passkeys, folders, collections and encrypted-file contents. */
    fun encryptVaultArchive(archive: ByteArray, passphrase: CharArray): ByteArray = encryptPayload(archive, passphrase, VAULT_VERSION)

    private fun encryptPayload(payload: ByteArray, passphrase: CharArray, version: Byte): ByteArray {
        require(passphrase.size >= 10) { "Пароль резервной копии должен содержать не менее 10 символов" }
        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_SIZE).also(SecureRandom()::nextBytes)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(magic + byteArrayOf(version))
        val encrypted = cipher.doFinal(payload)
        val result = magic + byteArrayOf(version) + salt + iv + encrypted
        salt.fill(0)
        iv.fill(0)
        return result
    }

    fun decryptBackup(bytes: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= 10) { "Пароль резервной копии должен содержать не менее 10 символов" }
        require(isEncrypted(bytes)) { "Это не резервная копия KeyNode (.kbx)" }
        require(bytes.size > magic.size + 1 + SALT_SIZE + IV_SIZE + 16) { "Файл резервной копии повреждён" }
        val version = bytes[4]
        require(version == XLSX_VERSION || version == VAULT_VERSION) { "Неподдерживаемая версия резервной копии" }
        val saltStart = 5
        val ivStart = saltStart + SALT_SIZE
        val payloadStart = ivStart + IV_SIZE
        val salt = bytes.copyOfRange(saltStart, ivStart)
        val iv = bytes.copyOfRange(ivStart, payloadStart)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(magic + byteArrayOf(version))
        return try {
            cipher.doFinal(bytes.copyOfRange(payloadStart, bytes.size))
        } catch (e: Exception) {
            throw IllegalArgumentException("Не удалось открыть резервную копию: неверный пароль или повреждённый файл", e)
        } finally {
            key.encoded?.fill(0)
            salt.fill(0)
            iv.fill(0)
        }
    }

    fun versionOf(bytes: ByteArray): Int {
        require(isEncrypted(bytes) && bytes.size > 4) { "Это не резервная копия KeyNode (.kbx)" }
        return bytes[4].toInt() and 0xff
    }

    fun isEncrypted(bytes: ByteArray): Boolean = bytes.size >= 5 && bytes.copyOfRange(0, 4).contentEquals(magic)

    fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { SecretKeySpec(raw, "AES") } finally { raw.fill(0) }
        } finally { spec.clearPassword() }
    }
}
