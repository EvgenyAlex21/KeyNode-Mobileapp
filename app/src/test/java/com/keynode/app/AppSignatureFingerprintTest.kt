package com.keynode.app

import org.junit.Assert.*
import org.junit.Test

class AppSignatureFingerprintTest {
    @Test fun certificateOrderDoesNotChangeFingerprint() {
        val a = byteArrayOf(1, 2, 3)
        val b = byteArrayOf(4, 5, 6)
        assertEquals(
            AppSignatureFingerprint.digest(listOf(a, b)),
            AppSignatureFingerprint.digest(listOf(b, a))
        )
    }

    @Test fun changingSignerChangesFingerprint() {
        assertNotEquals(
            AppSignatureFingerprint.digest(listOf(byteArrayOf(1, 2, 3))),
            AppSignatureFingerprint.digest(listOf(byteArrayOf(1, 2, 4)))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptySignerSetIsRejected() {
        AppSignatureFingerprint.digest(emptyList())
    }
}
