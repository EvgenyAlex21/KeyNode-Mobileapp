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
        val changed = rewriteSheet(source) { it.replace("Название", "Name") }
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(changed))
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
        // The row still contains URL/login/password, while its type now claims SECURE_NOTE.
        assertThrows(IllegalArgumentException::class.java) {
            ExcelWorkbook.read(ByteArrayInputStream(invalid))
        }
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
    fun encryptedHeaderIsDetectedPrecisely() {
        assertFalse(EncryptedBackup.isEncrypted(byteArrayOf(1, 2, 3, 4, 5)))
        assertThrows(IllegalArgumentException::class.java) {
            EncryptedBackup.decryptBackup(byteArrayOf(1, 2), "long-enough-passphrase".toCharArray())
        }
    }
}
