package com.keynode.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class BackupAndImportTest {
    @Test
    fun xlsxRoundTripPreservesUnicodeAndValues() {
        val original = listOf(
            Entry(title = "Почта", site = "https://example.com/login", username = "user@example.com", password = "p@ss<&\"word", note = "Заметка\nвторая строка", totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"),
            Entry(title = "Банк", site = "com.example.bank", username = "12345", password = "секрет")
        )
        val bytes = ByteArrayOutputStream().also { ExcelWorkbook.write(original, it) }.toByteArray()
        val restored = ExcelWorkbook.read(ByteArrayInputStream(bytes))
        assertEquals(original, restored)
    }


    @Test
    fun workbookCalculatesColumnWidthsFromLongestValues() {
        val entry = Entry(
            title = "Short title",
            site = "https://example.org/a-very-long-path/that-should-expand-the-url-column",
            username = "long-user-name@example.org",
            password = "A-very-long-password-value-123456",
            note = "first line\nsecond longer note line"
        )
        val bytes = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(entry), it) }.toByteArray()
        val sheet = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var content = ""
            while (true) {
                val item = zip.nextEntry ?: break
                if (item.name == "xl/worksheets/sheet1.xml") content = zip.readBytes().toString(Charsets.UTF_8)
            }
            content
        }
        assertTrue("XLSX must include explicit per-column widths", sheet.contains("<cols>"))
        assertTrue("URL column should be wider than the minimum", Regex("<col min=\"2\" max=\"2\" width=\"[3-6][0-9]\"").containsMatchIn(sheet))
        assertTrue("Column width definitions should be persisted", sheet.contains("customWidth=\"1\""))
    }

    @Test
    fun importRemainsCompatibleWithFiveColumnPreTotpWorkbooks() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Old", site = "https://example.org", username = "u", password = "p", note = "legacy note")), it)
        }.toByteArray()
        val legacy = rewriteSheet(source) { sheet ->
            Regex("<c r=\"[FG]\\d+\"[^>]*>.*?</c>").replace(sheet, "")
        }
        val restored = ExcelWorkbook.read(ByteArrayInputStream(legacy))
        assertEquals(1, restored.size)
        assertEquals("legacy note", restored.single().note)
        assertEquals("", restored.single().totpSecret)
    }

    @Test
    fun importRejectsChangedHeadersBeforeReturningAnyRows() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Test", site = "https://example.org", username = "u", password = "p")), it)
        }.toByteArray()
        val changed = rewriteSheet(source) { it.replace(">name</t>", ">unknown_header</t>") }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(changed))
        }
    }


    @Test
    fun workbookUsesStableEnglishHeaders() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Test", site = "https://example.org", password = "p")), it)
        }.toByteArray()
        val sheet = ZipInputStream(ByteArrayInputStream(source)).use { zip ->
            var found = ""
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "xl/worksheets/sheet1.xml") found = zip.readBytes().toString(Charsets.UTF_8)
            }
            found
        }
        listOf("name", "url", "username", "password", "note", "totp_secret", "entry_type", "folder", "collection")
            .forEach { assertTrue("Missing English header: $it", sheet.contains(">$it</t>")) }
    }

    @Test
    fun importRemainsCompatibleWithLegacyRussianHeaders() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Old", site = "https://example.org", username = "u", password = "p")), it)
        }.toByteArray()
        val replacements = mapOf(
            "name" to "Название", "url" to "Сайт или приложение", "username" to "Логин",
            "password" to "Пароль", "note" to "Заметка", "totp_secret" to "Секрет TOTP",
            "entry_type" to "Тип записи", "folder" to "Папка", "collection" to "Коллекция"
        )
        val legacy = rewriteSheet(source) { sheet ->
            replacements.entries.fold(sheet) { text, (english, russian) -> text.replace(">$english</t>", ">$russian</t>") }
        }
        val restored = ExcelWorkbook.read(ByteArrayInputStream(legacy)).single()
        assertEquals("Old", restored.title)
        assertEquals("https://example.org", restored.site)
        assertEquals("p", restored.password)
    }

    @Test
    fun xlsxRejectsDoctypeWithoutDependingOnUnsupportedParserFeatures() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Test", site = "https://example.org", password = "p")), it)
        }.toByteArray()
        val malicious = rewriteSheet(source) { sheet ->
            sheet.replaceFirst("?>", "?>\n<!DOCTYPE worksheet [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(malicious))
        }
    }

    @Test
    fun importRejectsNumericCells() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Test", site = "https://example.org", username = "u", password = "p")), it)
        }.toByteArray()
        val changed = rewriteSheet(source) { sheet ->
            val firstDataRow = sheet.indexOf("<row r=\"2\">")
            val nextCell = sheet.indexOf("t=\"inlineStr\"", firstDataRow)
            sheet.replaceRange(nextCell, nextCell + "t=\"inlineStr\"".length, "t=\"n\"")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(changed))
        }
    }

    @Test
    fun importRemainsCompatibleWithSixColumnPreSecureNoteWorkbooks() {
        val source = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Old", site = "https://example.org", username = "u", password = "p", totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")), it)
        }.toByteArray()
        val legacy = rewriteSheet(source) { sheet ->
            Regex("<c r=\"G\\d+\"[^>]*>.*?</c>").replace(sheet, "")
        }
        val restored = ExcelWorkbook.read(ByteArrayInputStream(legacy)).single()
        assertEquals(EntryType.LOGIN, restored.type)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", restored.totpSecret)
    }

    @Test
    fun authenticatorEntriesRoundTripThroughWorkbookAndKeepOtpUriMetadata() {
        val uri = "otpauth://totp/Example%20Service:alice%40example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=Example%20Service&algorithm=SHA256&digits=8&period=45"
        val entry = Entry(
            title = "Example Service",
            site = "Example Service",
            username = "alice@example.com",
            totpSecret = uri,
            type = EntryType.AUTHENTICATOR
        )
        val bytes = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(entry), it) }.toByteArray()
        assertEquals(entry, ExcelWorkbook.read(ByteArrayInputStream(bytes)).single())
    }

    @Test
    fun authenticatorImportRejectsMissingTotpSecret() {
        val entry = Entry(
            title = "Example Service",
            totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
            type = EntryType.AUTHENTICATOR
        )
        val source = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(entry), it) }.toByteArray()
        val invalid = rewriteSheet(source) { sheet ->
            Regex("<c r=\"F\d+\"[^>]*>.*?</c>").replace(sheet, "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(invalid))
        }
    }

    @Test
    fun secureNotesRoundTripThroughNewSevenColumnWorkbook() {
        val note = Entry(title = "Коды восстановления", note = "Секретная строка\nвторая строка", type = EntryType.SECURE_NOTE)
        val bytes = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(note), it) }.toByteArray()
        assertEquals(note, ExcelWorkbook.read(ByteArrayInputStream(bytes)).single())
    }

    @Test
    fun secureNoteImportRejectsMissingContent() {
        val note = Entry(title = "Test", note = "Есть текст", type = EntryType.SECURE_NOTE)
        val source = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(note), it) }.toByteArray()
        val invalid = rewriteSheet(source) { it.replace("Есть текст", "") }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(invalid))
        }
    }

    @Test
    fun secureNoteImportRejectsLoginFields() {
        val login = Entry(title = "Test", site = "https://example.org", username = "u", password = "p")
        val source = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(login), it) }.toByteArray()
        val invalid = rewriteSheet(source) { it.replace("LOGIN</t>", "SECURE_NOTE</t>") }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(invalid))
        }
    }


    @Test
    fun legacyExcelTwoFactorHeaderIsRecognized() {
        val login = Entry(
            title = "Mail", site = "https://mail.example", username = "alice", password = "secret",
            totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        )
        val source = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(login), it) }.toByteArray()
        val legacy = rewriteSheet(source) { it.replace(">totp_secret</t>", ">2FA secret</t>") }
        assertEquals(login, ExcelWorkbook.read(ByteArrayInputStream(legacy)).single())
    }

    @Test
    fun legacyExcelInfersStandaloneAuthenticatorWhenEntryTypeColumnIsMissing() {
        val authenticator = Entry(
            title = "Mail — alice@example.com", site = "Mail", username = "alice@example.com",
            totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", type = EntryType.AUTHENTICATOR
        )
        val source = ByteArrayOutputStream().also { ExcelWorkbook.write(listOf(authenticator), it) }.toByteArray()
        val legacy = rewriteSheet(source) { sheet ->
            Regex("<c r=\"G\\d+\"[^>]*>.*?</c>").replace(sheet, "")
        }
        val restored = ExcelWorkbook.read(ByteArrayInputStream(legacy)).single()
        assertEquals(EntryType.AUTHENTICATOR, restored.type)
        assertEquals(authenticator.totpSecret, restored.totpSecret)
    }

    @Test
    fun csvRoundTripPreservesLoginsNotesAndStandalone2fa() {
        val uri = "otpauth://totp/Example%20Service:alice%40example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=Example%20Service&algorithm=SHA256&digits=8&period=45"
        val entries = listOf(
            Entry(title = "Почта", site = "https://mail.example", username = "alice", password = "p@ss,word", note = "строка 1\nстрока 2", totpSecret = uri),
            Entry(title = "Коды восстановления", note = "keep me", type = EntryType.SECURE_NOTE),
            Entry(title = "My 2FA", site = "Example Service", username = "alice@example.com", totpSecret = uri, type = EntryType.AUTHENTICATOR)
        )
        val csv = PasswordCsvExporter.toByteArray(entries)
        val restored = BrowserCsvImporter.read(csv).entries
        assertEquals(entries, restored)
    }

    @Test
    fun zipRoundTripPreservesStandalone2faRecords() {
        val entries = listOf(
            Entry(title = "GitHub", site = "GitHub", username = "alice", totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", type = EntryType.AUTHENTICATOR),
            Entry(title = "Mail", site = "https://mail.example", username = "alice", password = "secret", totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
        )
        val zipBytes = PasswordCsvArchiveExporter.toByteArray(entries)
        val csv = PasswordCsvArchiveImporter.extractPasswordsCsv(zipBytes) ?: error("passwords.csv not found")
        assertEquals(entries, BrowserCsvImporter.read(csv).entries)
    }

    @Test
    fun legacyImportMergesExistingTwoFactorSecretsInsteadOfDroppingThem() {
        val oldLogin = Entry(
            id = 1L, title = "Mail", site = "https://mail.example", username = "alice", password = "old-pass",
            totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        )
        val oldAuthenticator = Entry(
            id = 2L, title = "GitHub", site = "GitHub", username = "alice",
            totpSecret = "JBSWY3DPEHPK3PXP", type = EntryType.AUTHENTICATOR
        )
        val oldExport = listOf(Entry(title = "Mail", site = "https://mail.example", username = "alice", password = "new-pass"))
        val merged = EntryImportMerge.preserveTwoFactor(oldExport, listOf(oldLogin, oldAuthenticator))
        assertEquals(2, merged.size)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", merged.first().totpSecret)
        assertEquals(oldAuthenticator, merged.last())
    }


    @Test
    fun authenticatorIdentityDoesNotDependOnDisplayTitle() {
        val existing = Entry(
            title = "Old custom title", site = "Example Service", username = "alice@example.com",
            totpSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", type = EntryType.AUTHENTICATOR
        )
        val imported = Entry(
            title = "Example Service — alice@example.com", site = "Example Service", username = "alice@example.com",
            totpSecret = "JBSWY3DPEHPK3PXP", type = EntryType.AUTHENTICATOR
        )
        assertEquals(EntryImportMerge.identityKey(existing), EntryImportMerge.identityKey(imported))
        val merged = EntryImportMerge.preserveTwoFactor(listOf(imported), listOf(existing))
        assertEquals(1, merged.size)
        assertEquals(imported, merged.single())
    }

    private fun rewriteSheet(bytes: ByteArray, transform: (String) -> String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
            ZipOutputStream(output).use { zip ->
                while (true) {
                    val entry = input.nextEntry ?: break
                    val content = input.readBytes()
                    zip.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == "xl/worksheets/sheet1.xml") {
                        zip.write(transform(content.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8))
                    } else zip.write(content)
                    zip.closeEntry()
                }
            }
        }
        return output.toByteArray()
    }

    @Test
    fun encryptedBackupRoundTripAndWrongPasswordFails() {
        val source = "KeyNode test data — пароль".toByteArray()
        val encoded = EncryptedBackup.encryptXlsx(source, "Strong passphrase".toCharArray())
        assertTrue(EncryptedBackup.isEncrypted(encoded))
        assertArrayEquals(source, EncryptedBackup.decryptBackup(encoded, "Strong passphrase".toCharArray()))
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackup.decryptBackup(encoded, "incorrect passphrase".toCharArray())
        }
    }

    @Test
    fun encryptedVaultBackupVersionTwoRoundTripsFullArchive() {
        val content = byteArrayOf(0, 1, 2, 3, 4, 5, 0xff.toByte())
        val entry = Entry(
            title = "Паспортные данные", site = "", username = "", password = "",
            note = "Заметка", type = EntryType.SECURE_NOTE, folderName = "Личное", collectionName = "Документы"
        )
        val authenticator = Entry(
            title = "Example Service", site = "Example Service", username = "alice@example.com",
            totpSecret = "otpauth://totp/Example%20Service:alice%40example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=Example%20Service&algorithm=SHA256&digits=8&period=45",
            type = EntryType.AUTHENTICATOR
        )
        val snapshot = VaultBackupArchive.Snapshot(
            entries = listOf(entry, authenticator), folders = listOf("Личное"), collections = listOf("Документы"),
            passkeys = emptyList(),
            attachments = listOf(VaultBackupArchive.Attachment(0, "scan.bin", "application/octet-stream", content.clone()))
        )
        val archive = VaultBackupArchive.write(snapshot)
        val encoded = EncryptedBackup.encryptVaultArchive(archive, "Strong passphrase".toCharArray())
        assertEquals(2, EncryptedBackup.versionOf(encoded))
        val plain = EncryptedBackup.decryptBackup(encoded, "Strong passphrase".toCharArray())
        val restored = VaultBackupArchive.read(plain)
        try {
            assertEquals(listOf(entry, authenticator), restored.entries)
            assertEquals(listOf("Личное"), restored.folders)
            assertEquals(listOf("Документы"), restored.collections)
            assertEquals("scan.bin", restored.attachments.single().fileName)
            assertArrayEquals(content, restored.attachments.single().bytes)
            assertTrue(restored.passkeys.isEmpty())
        } finally {
            restored.clearSensitive()
            plain.fill(0)
            archive.fill(0)
            snapshot.clearSensitive()
            content.fill(0)
        }
    }

    @Test
    fun encryptedBackupV1RemainsReadableAndV2RejectsWrongPassword() {
        val legacy = EncryptedBackup.encryptXlsx(byteArrayOf(8, 9), "Strong passphrase".toCharArray())
        val current = EncryptedBackup.encryptVaultArchive(byteArrayOf(7, 6), "Strong passphrase".toCharArray())
        assertEquals(1, EncryptedBackup.versionOf(legacy))
        assertEquals(2, EncryptedBackup.versionOf(current))
        assertArrayEquals(byteArrayOf(8, 9), EncryptedBackup.decryptBackup(legacy, "Strong passphrase".toCharArray()))
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackup.decryptBackup(current, "incorrect passphrase".toCharArray())
        }
    }

    @Test
    fun completeBackupPreservesPasskeyKeyPairAndSignCounter() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val credential = PasskeyCredential(
            rpId = "example.com",
            credentialId = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24) { it.toByte() }),
            userHandle = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3, 4)),
            userName = "alice", displayName = "Alice",
            privateKeyPkcs8 = pair.private.encoded, publicKeySpki = pair.public.encoded,
            createdAt = 1_700_000_000_000, signCount = 19
        )
        val snapshot = VaultBackupArchive.Snapshot(emptyList(), emptyList(), emptyList(), listOf(credential), emptyList())
        val archive = VaultBackupArchive.write(snapshot)
        val restored = VaultBackupArchive.read(archive)
        try {
            val recovered = restored.passkeys.single()
            assertEquals("example.com", recovered.rpId)
            assertEquals(19L, recovered.signCount)
            assertArrayEquals(credential.privateKeyPkcs8, recovered.privateKeyPkcs8)
            assertArrayEquals(credential.publicKeySpki, recovered.publicKeySpki)
        } finally {
            restored.clearSensitive()
            archive.fill(0)
            snapshot.clearSensitive()
        }
    }

    @Test
    fun completeBackupRejectsPasskeyWithMismatchedPublicPrivateKeys() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val first = generator.generateKeyPair()
        val second = generator.generateKeyPair()
        val passkey = PasskeyCredential(
            rpId = "example.com",
            credentialId = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24) { (it + 1).toByte() }),
            userHandle = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3)),
            userName = "alice", displayName = "Alice",
            privateKeyPkcs8 = first.private.encoded, publicKeySpki = second.public.encoded
        )
        val snapshot = VaultBackupArchive.Snapshot(emptyList(), emptyList(), emptyList(), listOf(passkey), emptyList())
        assertThrows(IllegalArgumentException::class.java) { VaultBackupArchive.write(snapshot) }
        snapshot.clearSensitive()
    }

    @Test
    fun completeBackupRejectsAttachmentReferenceOutsideEntryList() {
        val snapshot = VaultBackupArchive.Snapshot(
            entries = emptyList(), folders = emptyList(), collections = emptyList(), passkeys = emptyList(),
            attachments = listOf(VaultBackupArchive.Attachment(0, "x.bin", "application/octet-stream", byteArrayOf(1)))
        )
        assertThrows(IllegalArgumentException::class.java) { VaultBackupArchive.write(snapshot) }
        snapshot.clearSensitive()
    }

    @Test
    fun encryptedHeaderIsDetectedPrecisely() {
        assertFalse(EncryptedBackup.isEncrypted(byteArrayOf(1, 2, 3, 4, 5)))
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackup.decryptBackup(byteArrayOf(1, 2), "long-enough-passphrase".toCharArray())
        }
    }
}
