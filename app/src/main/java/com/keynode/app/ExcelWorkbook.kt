package com.keynode.app

import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Minimal OOXML .xlsx reader/writer. Uses inline strings, so there is no sharedStrings part. */
object ExcelWorkbook {
    val headers = listOf("Название", "URL или пакет", "Логин", "Пароль", "Заметка", "Секрет TOTP", "Тип записи", "Папка", "Коллекция")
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

            val rows = buildString {
                append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>")
                appendRow(1, headers)
                entries.forEachIndexed { index, entry ->
                    appendRow(index + 2, listOf(
                        entry.title, entry.site, entry.username, entry.password,
                        entry.note, entry.totpSecret, entry.type.name, entry.folderName, entry.collectionName
                    ))
                }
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
        val columnCount = when (headerRow.keys.maxOrNull()?.plus(1)) {
            5 -> 5 // legacy 1.0–1.4 workbooks
            6 -> 6 // legacy 1.5–1.6 workbooks
            7 -> 7 // legacy 1.7.0 format with secure notes
            9 -> 9 // current format with folders and collections
            else -> throw IllegalArgumentException("Ожидается 5, 6, 7 или 9 столбцов фиксированного формата KeyNode")
        }
        require(headerRow.keys.all { it in 0 until columnCount }) { "В заголовке обнаружены лишние столбцы" }
        val actualHeaders = (0 until columnCount).map { headerRow[it].orEmpty() }
        require(actualHeaders == headers.take(columnCount)) {
            "Неверные заголовки первой строки. Ожидаются: ${headers.take(columnCount).joinToString("; ")}"
        }
        require(rows.size - 1 <= MAX_ROWS) { "Превышен лимит записей: $MAX_ROWS" }

        return rows.drop(1).mapIndexed { index, row ->
            val sheetRow = index + 2
            require(row.keys.all { it in 0 until columnCount }) { "Строка $sheetRow: обнаружены лишние столбцы" }
            val values = (0 until columnCount).map { row[it].orEmpty() }
            require(values.all { it.length <= MAX_CELL_CHARS }) { "Строка $sheetRow: превышен лимит Excel в $MAX_CELL_CHARS символов на ячейку" }
            require(values[0].isNotBlank()) { "Строка $sheetRow: не заполнено название" }
            val type = when (values.getOrElse(6) { "LOGIN" }.ifBlank { "LOGIN" }) {
                "LOGIN" -> EntryType.LOGIN
                "SECURE_NOTE" -> EntryType.SECURE_NOTE
                else -> throw IllegalArgumentException("Строка $sheetRow: неизвестный тип записи (допустимо LOGIN или SECURE_NOTE)")
            }
            val totp = values.getOrElse(5) { "" }.let { raw ->
                if (raw.isBlank()) "" else TotpGenerator.extractSecret(raw)
            }
            when (type) {
                EntryType.LOGIN -> {
                    require(values[1].isNotBlank()) { "Строка $sheetRow: не заполнен URL или пакет приложения" }
                    require(values[2].isNotBlank()) { "Строка $sheetRow: не заполнен логин" }
                    require(values[3].isNotBlank()) { "Строка $sheetRow: не заполнен пароль" }
                }
                EntryType.SECURE_NOTE -> {
                    require(values[4].isNotBlank()) { "Строка $sheetRow: не заполнено содержимое защищённой заметки" }
                    require(values[1].isBlank() && values[2].isBlank() && values[3].isBlank() && totp.isBlank()) {
                        "Строка $sheetRow: поля URL, логин, пароль и TOTP должны быть пустыми у защищённой заметки"
                    }
                }
            }
            Entry(
                title = values[0], site = values[1], username = values[2],
                password = values[3], note = values[4], totpSecret = totp, type = type,
                folderName = values.getOrElse(7) { "" }, collectionName = values.getOrElse(8) { "" }
            )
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
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun columnIndex(reference: String): Int? {
        val letters = reference.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return null
        var value = 0
        letters.forEach { value = value * 26 + (it.code - 'A'.code + 1) }
        return value - 1
    }
}
