package com.keynode.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAuthTest {
    @Test
    fun pbkdf2VerifierMatchesOnlyCorrectSecret() {
        val salt = ProfileAuth.newSalt()
        val hash = ProfileAuth.hashSecret("246810", salt)
        assertTrue(ProfileAuth.matches("246810", salt, hash))
        assertFalse(ProfileAuth.matches("246811", salt, hash))
    }

    @Test
    fun profileNormalizationIsIndependentOfDeviceLocale() {
        assertTrue(ProfileAuth.normalizeProfile("IUser") == "iuser")
    }

    @Test
    fun legacyVerifierRemainsReadableAndCanBeUpgraded() {
        val salt = ProfileAuth.newSalt()
        val legacyHash = ProfileAuth.hashSecret("1357", salt, iterations = 210_000)
        assertTrue(ProfileAuth.matches("1357", salt, legacyHash, iterations = 210_000))
        assertFalse(ProfileAuth.matches("1358", salt, legacyHash, iterations = 210_000))
        val newSalt = ProfileAuth.newSalt()
        val upgradedHash = ProfileAuth.hashSecret("1357", newSalt)
        assertTrue(ProfileAuth.matches("1357", newSalt, upgradedHash))
    }
}
