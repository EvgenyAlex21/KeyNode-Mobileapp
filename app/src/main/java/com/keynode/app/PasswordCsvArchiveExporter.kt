package com.keynode.app

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object PasswordCsvArchiveExporter {

    fun write(entries: List<Entry>, output: OutputStream) {
        val csv = PasswordCsvExporter.toByteArray(entries)
        try {
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("passwords.csv").apply { time = 0L })
                zip.write(csv)
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("README.txt").apply { time = 0L })
                zip.write(
                    "KeyNode ZIP export\r\nContains passwords.csv with password, note and 2FA records.\r\nThis archive is not encrypted. Store it securely.\r\n"
                        .toByteArray(StandardCharsets.UTF_8)
                )
                zip.closeEntry()
            }
        } finally {
            csv.fill(0)
        }
    }

    fun toByteArray(entries: List<Entry>): ByteArray = ByteArrayOutputStream().also { write(entries, it) }.toByteArray()
}
