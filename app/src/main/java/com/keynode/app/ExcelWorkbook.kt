package com.keynode.app

import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ExcelWorkbook {
    val headers = listOf("name", "url", "username", "password", "note", "totp_secret", "entry_type", "folder", "collection")
    private const val MAX_ROWS = 5_000
    private const val MAX_CELL_CHARS = 32_767
    private const val MAX_UNCOMPRESSED_BYTES = 20 * 1024 * 1024

    fun write(entries: List<Entry>, output: OutputStream) {
        require(entries.size <= MAX_ROWS) { "Превышен лимит записей: $MAX_ROWS" }
        ZipOutputStream(output).use { zip ->
            put(zip, "[Content_Types].xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                </Types>
            """.trimIndent())
            put(zip, "_rels/.rels", """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>
            """.trimIndent())
            put(zip, "xl/workbook.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="KeyNode" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent())
            put(zip, "xl/_rels/workbook.xml.rels", """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent())

            val worksheetRows = buildList {
                add(headers)
                entries.forEach { entry ->
                    add(listOf(
                        entry.title, entry.site, entry.username, entry.password,
                        entry.note, entry.totpSecret, entry.type.name, entry.folderName, entry.collectionName
                    ))
                }
            }

            val columnWidths = headers.indices.map { column ->
                val longest = worksheetRows.maxOfOrNull { row ->
                    row.getOrNull(column).orEmpty().lineSequence().maxOfOrNull { it.length } ?: 0
                } ?: headers[column].length
                (longest + 2).coerceIn(12, 64)
            }
            val rows = buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><cols>")
                columnWidths.forEachIndexed { index, width ->
                    val excelColumn = index + 1
                    append("<col min=\"").append(excelColumn)
                        .append("\" max=\"").append(excelColumn)
                        .append("\" width=\"").append(width)
                        .append("\" bestFit=\"1\" customWidth=\"1\"/>")
                }
                append("</cols><sheetData>")
                worksheetRows.forEachIndexed { index, row -> appendRow(index + 1, row) }
                append("</sheetData></worksheet>")
            }
            require(rows.toByteArray(Charsets.UTF_8).size <= MAX_UNCOMPRESSED_BYTES - 64 * 1024) {
                "Экспортируемая книга Excel превышает допустимый размер"
            }
            put(zip, "xl/worksheets/sheet1.xml", rows)
        }
    }

    fun read(input: InputStream): List<Entry> {
        val parts = HashMap<String, ByteArray>()
        var total = 0
        ZipInputStream(input).use { zip ->
            var entryCount = 0
            while (true) {
                val item = zip.nextEntry ?: break
                entryCount += 1
                require(entryCount <= 64) { "В книге Excel слишком много частей" }
                if (item.isDirectory) continue
                val name = item.name
                require(!name.startsWith("/") && !name.contains("..")) { "Недопустимый путь внутри XLSX" }
                require(!parts.containsKey(name)) { "Повторяется часть XLSX: $name" }
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8_192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_UNCOMPRESSED_BYTES) { "Файл слишком большой" }
                    bytes.write(buffer, 0, count)
                }
                parts[name] = bytes.toByteArray()
            }
        }
        require(parts.containsKey("[Content_Types].xml") && parts.containsKey("xl/workbook.xml")) {
            "Файл не является корректной книгой Excel (.xlsx)"
        }
        val sheet = parts["xl/worksheets/sheet1.xml"] ?: throw IllegalArgumentException("В книге не найден первый лист")
        val shared = parts["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val rows = parseRows(sheet, shared)
        require(rows.isNotEmpty()) { "Лист Excel пуст" }

        val headerRow = rows.first()
        require(headerRow.isNotEmpty()) { "В первой строке XLSX нет заголовков" }
        val columns = linkedMapOf<String, Int>()
        headerRow.toSortedMap().forEach { (index, rawHeader) ->
            val role = headerRole(rawHeader) ?: return@forEach
            require(columns.put(role, index) == null) { "В заголовке повторяется столбец $role" }
        }
        require("title" in columns) { "Не найден обязательный столбец name / title" }
        require(rows.size - 1 <= MAX_ROWS) { "Превышен лимит записей: $MAX_ROWS" }

        fun value(row: Map<Int, String>, role: String): String = columns[role]?.let { row[it].orEmpty() }.orEmpty()

        return rows.drop(1).mapIndexedNotNull { index, row ->
            val sheetRow = index + 2
            require(row.keys.all { it in 0..63 }) { "Строка $sheetRow: обнаружены недопустимые столбцы" }
            val values = row.values
            require(values.all { it.length <= MAX_CELL_CHARS }) { "Строка $sheetRow: превышен лимит Excel в $MAX_CELL_CHARS символов на ячейку" }
            if (row.values.all { it.isBlank() }) return@mapIndexedNotNull null
            val title = value(row, "title").trim()
            require(title.isNotBlank()) { "Строка $sheetRow: не заполнено название" }
            val typeRaw = value(row, "type").trim().uppercase()
            val site = value(row, "site")
            val username = value(row, "username")
            val password = value(row, "password")
            val note = value(row, "note")
            val rawTotp = value(row, "totp")
            val type = if (typeRaw.isBlank() && password.isBlank() && rawTotp.isNotBlank()) {
                EntryType.AUTHENTICATOR
            } else when (typeRaw.ifBlank { "LOGIN" }.replace('-', '_').replace(' ', '_')) {
                "LOGIN", "PASSWORD", "CREDENTIAL" -> EntryType.LOGIN
                "SECURE_NOTE", "SECURENOTE", "NOTE" -> EntryType.SECURE_NOTE
                "AUTHENTICATOR", "TOTP", "2FA", "OTP", "TWO_FACTOR", "TWO_FACTOR_AUTHENTICATOR" -> EntryType.AUTHENTICATOR
                else -> throw IllegalArgumentException("Строка $sheetRow: неизвестный тип записи (допустимо LOGIN, SECURE_NOTE или AUTHENTICATOR)")
            }
            val totp = rawTotp.let { raw -> if (raw.isBlank()) "" else TotpGenerator.normalizeForStorage(raw) }
            when (type) {
                EntryType.LOGIN -> {
                    require(site.isNotBlank()) { "Строка $sheetRow: не заполнен URL или пакет приложения" }
                    require(password.isNotBlank()) { "Строка $sheetRow: не заполнен пароль" }
                }
                EntryType.SECURE_NOTE -> {
                    require(note.isNotBlank()) { "Строка $sheetRow: не заполнено содержимое защищённой заметки" }
                    require(site.isBlank() && username.isBlank() && password.isBlank() && totp.isBlank()) {
                        "Строка $sheetRow: поля URL, логин, пароль и TOTP должны быть пустыми у защищённой заметки"
                    }
                }
                EntryType.AUTHENTICATOR -> {
                    require(totp.isNotBlank()) { "Строка $sheetRow: не заполнен секрет TOTP" }
                    require(password.isBlank()) { "Строка $sheetRow: у записи аутентификатора не должно быть поля пароля" }
                }
            }
            Entry(
                title = title, site = site, username = username,
                password = password, note = note, totpSecret = totp, type = type,
                folderName = value(row, "folder"), collectionName = value(row, "collection")
            )
        }
    }

    private fun headerRole(raw: String): String? {
        val key = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9а-яё]"), "")
        return when (key) {
            "name", "title", "label", "название", "названиесайта", "имя" -> "title"
            "url", "site", "website", "loginuri", "uri", "origin", "hostname", "domain", "address", "siteaddress", "urlorpackage", "urlсайта", "urlсайтаилипакет", "адрес", "адрессайта", "ссылка", "сайт", "сайтилиприложение", "сайтилприложение", "urlилипакет", "сайтилпакет" -> "site"
            "username", "loginusername", "login", "user", "userid", "email", "account", "логин" -> "username"
            "password", "loginpassword", "pass", "passwd", "пароль" -> "password"
            "note", "notes", "extra", "comment", "comments", "description", "заметка" -> "note"
            "totp", "logintotp", "totpsecret", "totpsecretkey", "otp", "otpsecret", "otpkey", "otpauth", "otpauthurl", "otpauthuri", "2fa", "2fasecret", "2facode", "2fatoken", "twofactor", "twofactorsecret", "twofactorcode", "twofactortoken", "authenticationcode", "2фасекрет", "2факод", "2фа", "секретtotp", "секрет2fa", "код2fa", "2faкод", "ключ2fa", "одноразовыйкод", "код2ф", "секрет2ф" -> "totp"
            "type", "entrytype", "recordtype", "типзаписи" -> "type"
            "folder", "foldername", "group", "grouping", "tags", "папка" -> "folder"
            "collection", "collectionname", "коллекция" -> "collection"
            else -> null
        }
    }

    private fun StringBuilder.appendRow(rowNumber: Int, values: List<String>) {
        append("<row r=\"").append(rowNumber).append("\">")
        values.forEachIndexed { column, value ->
            require(value.length <= MAX_CELL_CHARS) { "Столбец ${column + 1}, строка $rowNumber: превышен лимит $MAX_CELL_CHARS символов" }
            val ref = columnName(column) + rowNumber
            append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
            append(xmlEscape(value))
            append("</t></is></c>")
        }
        append("</row>")
    }

    private fun columnName(index: Int): String = ('A'.code + index).toChar().toString()
    private fun put(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun xmlEscape(value: String): String = buildString {
        value.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (c == '\t' || c == '\n' || c == '\r' || c.code >= 0x20) append(c)
            }
        }
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val doc = parseXml(bytes)
        val result = mutableListOf<String>()
        val items = doc.getElementsByTagName("si")
        for (i in 0 until items.length) {
            val si = items.item(i) as Element
            result += textRuns(si)
        }
        return result
    }

    private fun parseRows(bytes: ByteArray, shared: List<String>): List<Map<Int, String>> {
        val doc = parseXml(bytes)
        val rowNodes = doc.getElementsByTagName("row")
        val result = mutableListOf<Map<Int, String>>()
        for (r in 0 until rowNodes.length) {
            val rowElement = rowNodes.item(r) as Element
            val cells = linkedMapOf<Int, String>()
            val children = rowElement.childNodes
            for (c in 0 until children.length) {
                val node = children.item(c)
                if (node !is Element || node.localName != "c" && node.tagName != "c") continue
                val formula = node.getElementsByTagName("f")
                require(formula.length == 0) { "Формулы в файле импорта запрещены" }
                val ref = node.getAttribute("r")
                val index = columnIndex(ref)
                    ?: throw IllegalArgumentException("Ячейка без корректного адреса: $ref")
                val type = node.getAttribute("t")
                require(type in setOf("inlineStr", "s", "str")) {
                    "Ячейка $ref должна содержать текст, а не число или формулу"
                }
                val value = if (type == "s") {
                    val raw = node.getElementsByTagName("v").item(0)?.textContent.orEmpty()
                    val sharedIndex = raw.toIntOrNull()
                        ?: throw IllegalArgumentException("Ячейка $ref: неверный индекс shared string")
                    shared.getOrNull(sharedIndex)
                        ?: throw IllegalArgumentException("Ячейка $ref: shared string отсутствует")
                } else if (type == "inlineStr") {
                    textRuns(node)
                } else {
                    node.getElementsByTagName("v").item(0)?.textContent.orEmpty()
                }
                require(!cells.containsKey(index)) { "Строка ${r + 1}: повторяется столбец $ref" }
                cells[index] = value
            }
            result += cells
        }
        return result
    }

    private fun textRuns(element: Element): String {
        val textNodes = element.getElementsByTagName("t")
        return buildString {
            for (i in 0 until textNodes.length) append(textNodes.item(i).textContent.orEmpty())
        }
    }

    private fun parseXml(bytes: ByteArray): org.w3c.dom.Document {
        val xmlText = decodeXmlForSecurityCheck(bytes)
        require(!Regex("(?is)<!\\s*(?:DOCTYPE|ENTITY)\\b").containsMatchIn(xmlText)) {
            "DTD и XML-сущности в XLSX запрещены"
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { isXIncludeAware = false }
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    private fun decodeXmlForSecurityCheck(bytes: ByteArray): String {
        return when {
            bytes.size >= 4 && bytes[0] == 0x00.toByte() && bytes[1] == 0x00.toByte() &&
                bytes[2] == 0xFE.toByte() && bytes[3] == 0xFF.toByte() ->
                String(bytes, 4, bytes.size - 4, java.nio.charset.Charset.forName("UTF-32BE"))
            bytes.size >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() &&
                bytes[2] == 0x00.toByte() && bytes[3] == 0x00.toByte() ->
                String(bytes, 4, bytes.size - 4, java.nio.charset.Charset.forName("UTF-32LE"))
            bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
                bytes[2] == 0.toByte() && bytes[3] == '<'.code.toByte() ->
                String(bytes, java.nio.charset.Charset.forName("UTF-32BE"))
            bytes.size >= 4 && bytes[0] == '<'.code.toByte() && bytes[1] == 0.toByte() &&
                bytes[2] == 0.toByte() && bytes[3] == 0.toByte() ->
                String(bytes, java.nio.charset.Charset.forName("UTF-32LE"))
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == '<'.code.toByte() ->
                String(bytes, Charsets.UTF_16BE)
            bytes.size >= 4 && bytes[0] == '<'.code.toByte() && bytes[1] == 0.toByte() ->
                String(bytes, Charsets.UTF_16LE)
            else -> String(bytes, Charsets.UTF_8)
        }
    }

    private fun columnIndex(reference: String): Int? {
        val letters = reference.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return null
        var value = 0
        letters.forEach { value = value * 26 + (it.code - 'A'.code + 1) }
        return value - 1
    }
}
