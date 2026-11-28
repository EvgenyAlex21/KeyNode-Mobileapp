package com.keynode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordToolsTest {
    @Test
    fun generatorUsesRequestedLengthAndAllSelectedGroups() {
        val password = PasswordGenerator.generate(24, true, true, true, true)
        assertEquals(24, password.length)
        assertTrue(password.any(Char::isLowerCase))
        assertTrue(password.any(Char::isUpperCase))
        assertTrue(password.any(Char::isDigit))
        assertTrue(password.any { !it.isLetterOrDigit() })
    }

    @Test
    fun generatorRejectsTooShortOrEmptyAlphabet() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { PasswordGenerator.generate(8) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { PasswordGenerator.generate(16, false, false, false, false) }
    }

    @Test
    fun generatorProducesDifferentValues() {
        assertNotEquals(PasswordGenerator.generate(), PasswordGenerator.generate())
    }

    @Test
    fun auditorIgnoresStandaloneSecureNotes() {
        val report = PasswordAuditor.audit(listOf(
            Entry(id = 9, title = "Private note", note = "secret text", type = EntryType.SECURE_NOTE)
        ))
        assertEquals(0, report.totalEntries)
        assertEquals(0, report.weakCount)
        assertEquals(0, report.reusedCount)
    }

    @Test
    fun auditorFindsShortCommonAndReusedPasswords() {
        val entries = listOf(
            Entry(id = 1, title = "A", site = "https://a.example", username = "a", password = "123456"),
            Entry(id = 2, title = "B", site = "https://b.example", username = "b", password = "123456"),
            Entry(id = 3, title = "C", site = "https://c.example", username = "c", password = "VeryLongPassphrase!2026")
        )
        val report = PasswordAuditor.audit(entries)
        assertEquals(3, report.totalEntries)
        assertEquals(2, report.reusedCount)
        assertEquals(2, report.weakCount)
        assertTrue(report.findings.first { it.entryId == 1L }.reasons.contains(PasswordFindingReason.COMMON_PATTERN))
        assertTrue(report.findings.first { it.entryId == 1L }.reasons.contains(PasswordFindingReason.REUSED))
    }
}
