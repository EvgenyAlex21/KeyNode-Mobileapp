package com.keynode.app

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

object PasswordCsvExporter {
    val headers = listOf("name", "url", "username", "password", "note", "totp_secret", "entry_type", "folder", "collection")
    private const val MAX_ENTRIES = 5_000
    private const val MAX_FIELD_CHARS = 32_767
    private const val MAX_OUTPUT_BYTES = 20 * 1024 * 1024

    fun write(entries: List<Entry>, output: OutputStream) {
        require(entries.size <= MAX_ENTRIES) { "Превышен лимит записей: $MAX_ENTRIES" }
        val text = StringBuilder()
        var encodedBytes = 3L // UTF-8 BOM
        fun appendRow(values: List<String>) {
            values.forEach { require(it.length <= MAX_FIELD_CHARS) { "Значение CSV превышает $MAX_FIELD_CHARS символов" } }
            val row = values.joinToString(",", transform = ::escape) + "\r\n"
            val rowBytes = row.toByteArray(StandardCharsets.UTF_8)
            try {
                encodedBytes += rowBytes.size
                require(encodedBytes <= MAX_OUTPUT_BYTES) { "CSV-файл превышает допустимый размер" }
            } finally {
                rowBytes.fill(0)
            }
            text.append(row)
        }
        text.append('\uFEFF')
        appendRow(headers)
        entries.forEach { entry ->
            appendRow(
                listOf(
                    entry.title,
                    entry.site,
                    entry.username,
                    entry.password,
                    entry.note,
                    entry.totpSecret,
                    entry.type.name,
                    entry.folderName,
                    entry.collectionName
                )
            )
        }
        val bytes = text.toString().toByteArray(StandardCharsets.UTF_8)
        try {
            require(bytes.size <= MAX_OUTPUT_BYTES) { "CSV-файл превышает допустимый размер" }
            output.write(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    fun toByteArray(entries: List<Entry>): ByteArray = ByteArrayOutputStream().also { write(entries, it) }.toByteArray()

    private fun escape(value: String): String = "\"${value.replace("\"", "\"\"")}\""
}
