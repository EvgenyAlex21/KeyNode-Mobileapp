package com.keynode.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultKeyCryptoTest {
    private val profileAad = "KeyNode:test-profile:pin:v1".toByteArray()

    @Test
    fun passcodeWrapRoundTripsRandomVaultKey() {
        val dataKey = VaultKeyCrypto.randomDataKey()
        val salt = VaultKeyCrypto.randomSalt()
        val wrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, "2580".toCharArray(), salt, 100_000, profileAad)
        val unwrapped = VaultKeyCrypto.unwrapWithPasscode(wrapped, "2580".toCharArray(), salt, 100_000, profileAad)
        assertArrayEquals(dataKey, unwrapped)
    }

    @Test
    fun wrongPasscodeDoesNotUnwrap() {
        val dataKey = VaultKeyCrypto.randomDataKey()
        val salt = VaultKeyCrypto.randomSalt()
        val wrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, "2580".toCharArray(), salt, 100_000, profileAad)
        assertThrows(Exception::class.java) {
            VaultKeyCrypto.unwrapWithPasscode(wrapped, "2581".toCharArray(), salt, 100_000, profileAad)
        }
    }

    @Test
    fun associatedDataPreventsProfileOrPurposeSwap() {
        val dataKey = VaultKeyCrypto.randomDataKey()
        val salt = VaultKeyCrypto.randomSalt()
        val wrapped = VaultKeyCrypto.wrapWithPasscode(dataKey, "recovery phrase".toCharArray(), salt, 100_000, profileAad)
        assertThrows(Exception::class.java) {
            VaultKeyCrypto.unwrapWithPasscode(wrapped, "recovery phrase".toCharArray(), salt, 100_000, "KeyNode:other-profile:pin:v1".toByteArray())
        }
    }

    @Test
    fun eachWrapUsesRandomIvAndSalt() {
        val dataKey = VaultKeyCrypto.randomDataKey()
        val salt1 = VaultKeyCrypto.randomSalt()
        val salt2 = VaultKeyCrypto.randomSalt()
        val wrap1 = VaultKeyCrypto.wrapWithPasscode(dataKey, "2580".toCharArray(), salt1, 100_000, profileAad)
        val wrap2 = VaultKeyCrypto.wrapWithPasscode(dataKey, "2580".toCharArray(), salt2, 100_000, profileAad)
        assertFalse(salt1.contentEquals(salt2))
        assertNotEquals(wrap1.toList(), wrap2.toList())
    }
}
