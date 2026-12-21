package com.keynode.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class EntryImportMergeTest {
    @Test
    fun exactCredentialIsDuplicateButDifferentPasswordIsDistinct() {
        val chrome = Entry(title = "Example", site = "https://example.com", username = "alice", password = "old")
        val app = chrome.copy(title = "Example login", password = "new")
        val sameFromAnotherExport = chrome.copy(title = "Chrome entry")

        assertEquals(EntryImportMerge.identityKey(chrome), EntryImportMerge.identityKey(sameFromAnotherExport))
        assertNotEquals(EntryImportMerge.identityKey(chrome), EntryImportMerge.identityKey(app))
    }

    @Test
    fun credentialsWithoutLoginAreComparedBySiteAndPassword() {
        val first = Entry(title = "Wi-Fi", site = "router.local", username = "", password = "first")
        val duplicate = first.copy(title = "Router")
        val secondPassword = first.copy(password = "second")

        assertEquals(EntryImportMerge.identityKey(first), EntryImportMerge.identityKey(duplicate))
        assertNotEquals(EntryImportMerge.identityKey(first), EntryImportMerge.identityKey(secondPassword))
    }

    @Test
    fun sameLoginAndPasswordOnDifferentSitesAreDistinct() {
        val first = Entry(title = "A", site = "https://a.example", username = "alice", password = "same")
        val second = Entry(title = "B", site = "https://b.example", username = "alice", password = "same")
        assertNotEquals(EntryImportMerge.identityKey(first), EntryImportMerge.identityKey(second))
    }
}
