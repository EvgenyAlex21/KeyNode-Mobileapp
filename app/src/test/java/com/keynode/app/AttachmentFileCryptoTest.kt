package com.keynode.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.crypto.KeyGenerator

class AttachmentFileCryptoTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun encryptedAttachmentRoundTripsWithAad() {
        val key = key()
        val plain = ByteArray(48_123) { (it * 31).toByte() }
        val encrypted = ByteArrayOutputStream()
        val size = AttachmentFileCrypto.encrypt(ByteArrayInputStream(plain), encrypted, key, "profile:file".toByteArray(), 100_000)
        assertTrue(size == plain.size.toLong())
        val restored = AttachmentFileCrypto.decrypt(ByteArrayInputStream(encrypted.toByteArray()), key, "profile:file".toByteArray(), 100_000, size)
        assertArrayEquals(plain, restored)
    }

    @Test fun wrongProfileAadRejectsAttachment() {
        val key = key()
        val encrypted = ByteArrayOutputStream()
        val size = AttachmentFileCrypto.encrypt(ByteArrayInputStream("secret".toByteArray()), encrypted, key, "profile-A:file".toByteArray(), 100)
        assertThrows(Exception::class.java) {
            AttachmentFileCrypto.decrypt(ByteArrayInputStream(encrypted.toByteArray()), key, "profile-B:file".toByteArray(), 100, size)
        }
    }

    @Test fun tamperedGcmTagIsRejected() {
        val key = key()
        val encrypted = ByteArrayOutputStream()
        val size = AttachmentFileCrypto.encrypt(ByteArrayInputStream("secret".toByteArray()), encrypted, key, "aad".toByteArray(), 100)
        val bytes = encrypted.toByteArray()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) {
            AttachmentFileCrypto.decrypt(ByteArrayInputStream(bytes), key, "aad".toByteArray(), 100, size)
        }
    }

    @Test fun encryptedWriteEnforcesSizeLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            AttachmentFileCrypto.encrypt(ByteArrayInputStream(ByteArray(101)), ByteArrayOutputStream(), key(), byteArrayOf(1), 100)
        }
    }
}
