package com.keynode.app

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

object BrowserCsvImporter {
    data class Result(
        val entries: List<Entry>,
        val skippedRows: Int,
        val detectedDelimiter: Char
    )

    private const val MAX_ROWS = 5_000
    private const val MAX_FIELD_CHARS = 32_767

    fun read(bytes: ByteArray): Result {
        require(bytes.isNotEmpty()) { "CSV-файл пуст" }
        val text = decode(bytes).removePrefix("\uFEFF")
        require(text.isNotBlank()) { "CSV-файл пуст" }
        val delimiter = detectDelimiter(text)
        val rows = parseRecords(text, delimiter)
        require(rows.isNotEmpty()) { "В CSV-файле нет строк" }
        require(rows.size <= MAX_ROWS + 1) { "В CSV-файле больше $MAX_ROWS записей" }

        val headers = rows.first().map(::normalizeHeader)
        val columns = linkedMapOf<String, Int>()
        headers.forEachIndexed { index, header ->
            val role = roleForHeader(header) ?: return@forEachIndexed
            require(columns.put(role, index) == null) {
                "В CSV повторяется столбец «$role». Удалите дублирующий столбец и повторите импорт."
            }
        }
        require("site" in columns || "note" in columns || "totp" in columns) {
            "Не найден столбец URL, notes или TOTP. Поддерживаются url, website, login_uri, notes и 2FA."
        }
        require("password" in columns || "note" in columns || "totp" in columns) {
            "Не найден столбец password / login_password, notes или 2FA."
        }

        var skipped = 0
        val imported = ArrayList<Entry>()
        rows.drop(1).forEachIndexed { rowIndex, row ->
            if (row.all { it.isBlank() }) return@forEachIndexed
            require(row.size <= 64) { "Строка ${rowIndex + 2}: слишком много столбцов" }
            require(row.all { it.length <= MAX_FIELD_CHARS }) {
                "Строка ${rowIndex + 2}: значение превышает допустимую длину"
            }

            fun value(role: String): String = columns[role]?.let { row.getOrNull(it).orEmpty().trim() }.orEmpty()

            val site = value("site")
            val password = value("password")
            val explicitType = value("type").uppercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
            val rawNote = value("note")
            val rawTotp = value("totp")
            val isNote = explicitType in setOf("NOTE", "SECURE_NOTE", "SECURENOTE", "SECURE_NOTES")
            val isAuthenticator = explicitType in setOf("AUTHENTICATOR", "TOTP", "2FA", "OTP", "TWO_FACTOR", "TWO_FACTOR_AUTHENTICATOR") ||
                (explicitType.isBlank() && password.isBlank() && rawTotp.isNotBlank())
            if (isNote) {
                if (rawNote.isBlank()) {
                    skipped += 1
                    return@forEachIndexed
                }
                imported += Entry(
                    title = value("title").ifBlank { "Импортированная заметка ${rowIndex + 1}" },
                    note = rawNote,
                    type = EntryType.SECURE_NOTE,
                    folderName = value("folder"),
                    collectionName = value("collection")
                )
                return@forEachIndexed
            }

            val username = value("username")
            if (isAuthenticator) {
                require(rawTotp.isNotBlank()) { "Строка ${rowIndex + 2}: у записи 2FA отсутствует секрет TOTP" }
                val normalizedTotp = try {
                    TotpGenerator.normalizeForStorage(rawTotp)
                } catch (error: Throwable) {
                    throw IllegalArgumentException("Строка ${rowIndex + 2}: некорректный секрет 2FA: ${error.message}", error)
                }
                val provisioning = TotpGenerator.parse(normalizedTotp)
                val title = value("title").ifBlank {
                    listOf(provisioning.issuer, provisioning.account).filter { it.isNotBlank() }
                        .joinToString(" — ").ifBlank { site.ifBlank { "Аутентификатор ${rowIndex + 1}" } }
                }
                imported += Entry(
                    title = title,
                    site = site.ifBlank { provisioning.issuer },
                    username = username.ifBlank { provisioning.account },
                    note = rawNote,
                    totpSecret = normalizedTotp,
                    type = EntryType.AUTHENTICATOR,
                    folderName = value("folder"),
                    collectionName = value("collection")
                )
                return@forEachIndexed
            }

            if (site.isBlank() || password.isBlank()) {
                skipped += 1
                return@forEachIndexed
            }

            val title = value("title").ifBlank { titleFromSite(site, rowIndex + 1) }
            val totp = if (rawTotp.isBlank()) "" else runCatching {
                TotpGenerator.normalizeForStorage(rawTotp)
            }.getOrDefault("")
            val note = buildString {
                append(rawNote)
                if (rawTotp.isNotBlank() && totp.isBlank()) {
                    if (isNotEmpty()) append('\n')
                    append("OTPAuth: ").append(rawTotp)
                }
            }
            imported += Entry(
                title = title,
                site = site,
                username = username,
                password = password,
                note = note,
                totpSecret = totp,
                type = EntryType.LOGIN,
                folderName = value("folder"),
                collectionName = value("collection")
            )
        }
        require(imported.isNotEmpty()) {
            if (skipped > 0) "Не найдено пригодных записей: проверьте URL и пароль в строках CSV."
            else "В CSV-файле нет записей для импорта."
        }
        require(imported.size <= MAX_ROWS) { "Превышен лимит записей: $MAX_ROWS" }
        return Result(imported, skipped, delimiter)
    }

    private fun roleForHeader(header: String): String? = when (header) {
        "name", "title", "label", "sitename", "websitename", "название", "названиесайта", "имя" -> "title"
        "url", "site", "website", "loginuri", "uri", "origin", "hostname", "domain", "address", "siteaddress", "urlorpackage", "urlсайта", "urlсайтаилипакет", "адрес", "адрессайта", "ссылка", "сайт", "сайтилиприложение", "сайтилприложение", "сайтилпакет" -> "site"
        "username", "loginusername", "login", "user", "userid", "email", "account", "user_name", "логин" -> "username"
        "password", "loginpassword", "pass", "passwd", "пароль" -> "password"
        "note", "notes", "extra", "comment", "comments", "description", "заметка" -> "note"
        "totp", "logintotp", "totpsecret", "totpsecretkey", "otp", "otpsecret", "otpkey", "otpauth", "otpauthurl", "otpauthuri", "otp_auth", "2fa", "2fasecret", "2facode", "2fatoken", "twofactor", "twofactorsecret", "twofactorcode", "twofactortoken", "authenticationcode", "2фасекрет", "2факод", "2фа", "секретtotp", "секрет2fa", "код2fa", "2faкод", "ключ2fa", "одноразовыйкод", "код2ф", "секрет2ф" -> "totp"
        "folder", "foldername", "group", "grouping", "tags", "папка" -> "folder"
        "collection", "collectionname", "коллекция" -> "collection"
        "type", "entrytype", "recordtype", "типзаписи" -> "type"
        else -> null
    }

    private fun normalizeHeader(raw: String): String = raw
        .removePrefix("\uFEFF")
        .trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9а-яё]"), "")

    private fun titleFromSite(site: String, rowNumber: Int): String {
        val value = site.trim()
        if (value.startsWith("package:", ignoreCase = true)) return value.substringAfter(':').ifBlank { "Приложение $rowNumber" }
        val withScheme = if (value.contains("://")) value else "https://$value"
        val host = runCatching { java.net.URI(withScheme).host }.getOrNull()
            ?.removePrefix("www.")
            ?.takeIf { it.isNotBlank() }
        return host ?: "Импортированная запись $rowNumber"
    }

    private fun decode(bytes: ByteArray): String {
        return when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            else -> try {
                StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                val western = Charset.forName("windows-1252").decode(ByteBuffer.wrap(bytes)).toString()
                val cyrillic = Charset.forName("windows-1251").decode(ByteBuffer.wrap(bytes)).toString()
                if (cyrillic.count { it in 'А'..'я' || it == 'Ё' || it == 'ё' } >
                    western.count { it in 'А'..'я' || it == 'Ё' || it == 'ё' }) cyrillic else western
            }
        }
    }

    private fun detectDelimiter(text: String): Char {
        val candidates = listOf(',', ';', '\t')
        val counts = candidates.associateWith { delimiter -> countDelimiterInFirstRecord(text, delimiter) }
        return candidates.maxByOrNull { counts[it] ?: 0 }?.takeIf { (counts[it] ?: 0) > 0 } ?: ','
    }

    private fun countDelimiterInFirstRecord(text: String, delimiter: Char): Int {
        var inQuotes = false
        var count = 0
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '"' && inQuotes && index + 1 < text.length && text[index + 1] == '"' -> index++
                char == '"' -> inQuotes = !inQuotes
                !inQuotes && (char == '\n' || char == '\r') -> return count
                !inQuotes && char == delimiter -> count++
            }
            index++
        }
        return count
    }

    private fun parseRecords(text: String, delimiter: Char): List<List<String>> {
        val records = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var fieldStarted = false
        var index = 0

        fun finishField() {
            row += field.toString()
            field.setLength(0)
            fieldStarted = false
        }
        fun finishRecord() {
            finishField()
            if (row.any { it.isNotEmpty() }) records += row.toList()
            row.clear()
        }

        while (index < text.length) {
            val char = text[index]
            when {
                char == '"' && inQuotes && index + 1 < text.length && text[index + 1] == '"' -> {
                    field.append('"')
                    index++
                }
                char == '"' && !inQuotes && !fieldStarted -> {
                    inQuotes = true
                    fieldStarted = true
                }
                char == '"' && inQuotes -> inQuotes = false
                char == delimiter && !inQuotes -> finishField()
                (char == '\n' || char == '\r') && !inQuotes -> {
                    finishRecord()
                    if (char == '\r' && index + 1 < text.length && text[index + 1] == '\n') index++
                }
                else -> {
                    field.append(char)
                    fieldStarted = true
                }
            }
            require(field.length <= MAX_FIELD_CHARS) { "В CSV найдено слишком длинное значение" }
            index++
        }
        require(!inQuotes) { "CSV-файл содержит незакрытое поле в кавычках" }
        if (field.isNotEmpty() || row.isNotEmpty()) finishRecord()
        return records
    }
}
