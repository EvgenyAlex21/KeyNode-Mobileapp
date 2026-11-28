package com.keynode.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PasswordCsvArchiveImporterTest {
    @Test
    fun extractsSafariPasswordsCsvFromNestedZipArchive() {
        val csv = """Title,URL,Username,Password,Notes,OTPAuth
Mail,https://mail.example,alice,secret,mail note,otpauth://totp/Mail?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
""".toByteArray()
        val zipBytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("Safari/Bookmarks.html"))
                zip.write("<html></html>".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("Safari/Passwords.csv"))
                zip.write(csv)
                zip.closeEntry()
            }
        }.toByteArray()

        val extracted = PasswordCsvArchiveImporter.extractPasswordsCsv(zipBytes)
            ?: throw AssertionError("Passwords.csv not found in Safari archive")
        assertArrayEquals(csv, extracted)
        val imported = BrowserCsvImporter.read(extracted).entries.single()
        assertEquals("alice", imported.username)
        assertEquals("secret", imported.password)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", imported.totpSecret)
    }

    @Test
    fun doesNotMistakeXlsxForBrowserPasswordArchive() {
        val xlsx = ByteArrayOutputStream().also {
            ExcelWorkbook.write(listOf(Entry(title = "Mail", site = "https://mail.example", password = "secret")), it)
        }.toByteArray()
        assertNull(PasswordCsvArchiveImporter.extractPasswordsCsv(xlsx))
    }
}
