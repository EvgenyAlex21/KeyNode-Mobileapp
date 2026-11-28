package com.keynode.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Extracts the password CSV from browser export bundles without writing archive paths to disk. */
object PasswordCsvArchiveImporter {
    private const val MAX_ENTRIES = 128
    private const val MAX_UNCOMPRESSED_ARCHIVE_BYTES = 100 * 1024 * 1024
    private const val MAX_PASSWORD_CSV_BYTES = 20 * 1024 * 1024

    private class ArchiveByteBudget(private val maximumBytes: Long) {
        private var consumedBytes = 0L

        fun consume(count: Int) {
            require(count >= 0 && count.toLong() <= maximumBytes - consumedBytes) {
                "Распакованный ZIP-архив превышает допустимый размер"
            }
            consumedBytes += count.toLong()
        }
    }

    /**
     * Safari's export-browsing-data ZIP contains Passwords.csv beside unrelated browser data.
     * Returns null for ordinary XLSX files or ZIPs without a password CSV.
     */
    fun extractPasswordsCsv(archiveBytes: ByteArray): ByteArray? {
        require(archiveBytes.size >= 4 && archiveBytes[0] == 0x50.toByte() && archiveBytes[1] == 0x4B.toByte()) {
            "Файл не является ZIP-архивом"
        }
        val byteBudget = ArchiveByteBudget(MAX_UNCOMPRESSED_ARCHIVE_BYTES.toLong())
        var entryCount = 0
        var found: ByteArray? = null
        try {
            ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entryCount += 1
                    require(entryCount <= MAX_ENTRIES) { "В ZIP-архиве слишком много файлов" }
                    if (entry.isDirectory) continue

                    val safeName = entry.name.replace('\\', '/')
                    require(!safeName.startsWith('/') && safeName.split('/').none { it == ".." }) {
                        "В ZIP-архиве обнаружен недопустимый путь"
                    }
                    // XLSX is also a ZIP. Do not decompress its remaining parts twice.
                    if (safeName.equals("xl/workbook.xml", ignoreCase = true)) return null

                    val leafName = safeName.substringAfterLast('/').lowercase(Locale.ROOT)
                    val isPasswordCsv = leafName == "passwords.csv" || leafName == "logins.csv"
                    val csvOutput = if (isPasswordCsv) ByteArrayOutputStream() else null
                    val buffer = ByteArray(8_192)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        byteBudget.consume(count)
                        if (csvOutput != null) {
                            require(csvOutput.size() + count <= MAX_PASSWORD_CSV_BYTES) {
                                "CSV с паролями внутри архива слишком большой"
                            }
                            csvOutput.write(buffer, 0, count)
                        }
                    }
                    zip.closeEntry()
                    if (csvOutput != null) {
                        require(found == null) {
                            "В ZIP-архиве найдено несколько файлов с паролями. Импортируйте нужный CSV отдельно."
                        }
                        found = csvOutput.toByteArray()
                    }
                }
            }
        } catch (error: ZipException) {
            throw IllegalArgumentException(
                "Не удалось прочитать ZIP-архив. Пароль-защищённые архивы браузеров пока не поддерживаются; экспортируйте пароли в CSV.",
                error
            )
        }
        return found
    }
}
