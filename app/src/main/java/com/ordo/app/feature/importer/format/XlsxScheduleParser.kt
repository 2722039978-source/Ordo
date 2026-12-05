package com.ordo.app.feature.importer.format

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

internal object XlsxScheduleParser {
    private const val maxUncompressedBytes = 32 * 1024 * 1024
    private const val maxEntries = 4096
    private const val maxColumns = 16_384
    private const val maxGridSize = 1_000_000
    private val cellAddress = Regex("([A-Z]{1,3})[1-9][0-9]*")
    private val declaration = Regex("<!\\s*(?:DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE)
    private val worksheetPath = Regex("xl/worksheets/[^/]+\\.xml")

    fun parse(bytes: ByteArray, rows: ImportRows) {
        val parts = readArchive(bytes)
        val workbook = parts["xl/workbook.xml"]?.let(::readXml)
            ?: throw IllegalArgumentException("文件中没有 XLSX 工作簿")
        val strings = parts["xl/sharedStrings.xml"]?.let(::readXml)?.descendants("si")?.map(::richText).orEmpty()
        val relations = parts["xl/_rels/workbook.xml.rels"]?.let(::readXml)?.descendants("Relationship").orEmpty()
            .filter { it.getAttribute("Type").endsWith("/worksheet") && it.getAttribute("TargetMode") != "External" }
            .associate { it.getAttribute("Id") to it.getAttribute("Target") }

        val namedSheets = workbook.descendants("sheet").mapNotNull { sheet ->
            val id = sheet.getAttribute("r:id").ifEmpty {
                val attributes = sheet.attributes
                (0 until attributes.length).map { attributes.item(it) }
                    .firstOrNull { it.localName == "id" && it.namespaceURI?.endsWith("/relationships") == true }
                    ?.nodeValue.orEmpty()
            }
            val target = relations[id] ?: return@mapNotNull null
            val path = if (target.startsWith('/')) target.removePrefix("/") else "xl/$target"
            if (!worksheetPath.matches(path)) return@mapNotNull null
            path to sheet.getAttribute("name")
        }
        val sheets = namedSheets.ifEmpty {
            parts.keys.filter(worksheetPath::matches).sorted().map { it to "" }
        }
        var found = false
        for ((path, name) in sheets) {
            val xml = parts[path] ?: continue
            val cells = readWorksheet(readXml(xml), strings)
            if (cells.none(TabularScheduleParser::hasHeader)) continue
            if (!found) rows.tableName = name
            found = true
            TabularScheduleParser.parse(cells, rows)
        }
        require(found) { "XLSX 中找不到课表工作表" }
    }

    private fun readArchive(bytes: ByteArray): Map<String, ByteArray> {
        val parts = mutableMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var uncompressed = 0L
                var files = 0
                val buffer = ByteArray(8192)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++files <= maxEntries) { "XLSX 工作簿包含过多文件" }
                    val path = entry.name
                    val needed = !entry.isDirectory && (path == "xl/workbook.xml" ||
                        path == "xl/sharedStrings.xml" || path == "xl/_rels/workbook.xml.rels" || worksheetPath.matches(path))
                    val content = if (needed) ByteArrayOutputStream() else null
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        uncompressed += count
                        require(uncompressed <= maxUncompressedBytes) { "XLSX 解压后内容过大" }
                        content?.write(buffer, 0, count)
                    }
                    if (content != null) {
                        require(path !in parts) { "XLSX 包含重复的内部条目" }
                        parts[path] = content.toByteArray()
                    }
                }
            }
        } catch (error: IOException) {
            throw IllegalArgumentException("无法读取 XLSX 工作簿", error)
        }
        return parts
    }

    private fun readWorksheet(sheet: Element, sharedStrings: List<String>): List<List<String>> {
        var gridSize = 0
        val sheetData = sheet.descendants("sheetData").firstOrNull() ?: return emptyList()
        return sheetData.descendants("row").map { row ->
            val cells = mutableMapOf<Int, String>()
            var nextColumn = 0
            row.descendants("c").forEach { cell ->
                val address = cell.getAttribute("r")
                val column = if (address.isBlank()) nextColumn else columnFromAddress(address)
                require(column in 0 until maxColumns && column !in cells) { "XLSX 单元格位置无效" }
                nextColumn = column + 1
                val value = cell.descendants("v").firstOrNull()?.textContent.orEmpty()
                cells[column] = when (cell.getAttribute("t")) {
                    "s" -> value.trim().toIntOrNull()?.let(sharedStrings::getOrNull)
                        ?: throw IllegalArgumentException("XLSX 共享字符串索引无效")
                    "inlineStr" -> richText(cell)
                    else -> value
                }
            }
            val width = (cells.keys.maxOrNull() ?: -1) + 1
            gridSize += width
            require(gridSize <= maxGridSize) { "XLSX 单元格过多" }
            List(width) { cells[it].orEmpty() }
        }
    }

    private fun columnFromAddress(address: String): Int {
        val column = cellAddress.matchEntire(address)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("XLSX 单元格引用无效")
        return column.fold(0) { number, letter -> number * 26 + (letter - 'A' + 1) } - 1
    }

    private fun richText(parent: Element): String = parent.descendants("t")
        .filter { (it.parentNode as? Element)?.localName != "rPh" }
        .joinToString("") { it.textContent }

    private fun Element.descendants(localName: String): List<Element> {
        val nodes = getElementsByTagNameNS("*", localName)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private fun readXml(bytes: ByteArray): Element {
        val first = bytes.getOrNull(0)?.toInt()?.and(0xff)
        val second = bytes.getOrNull(1)?.toInt()?.and(0xff)
        val charset = when {
            first == 0xff && second == 0xfe || first == 0xfe && second == 0xff -> Charsets.UTF_16
            first == 0 && second == '<'.code -> Charsets.UTF_16BE
            first == '<'.code && second == 0 -> Charsets.UTF_16LE
            else -> Charsets.UTF_8
        }
        val text = bytes.toString(charset).removePrefix("\uFEFF")
        require(!declaration.containsMatchIn(text)) { "XLSX XML 包含外部或自定义实体声明" }
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newDocumentBuilder()
        parser.setEntityResolver { _, _ -> throw SAXException("XLSX 不允许引用外部资源") }
        parser.setErrorHandler(object : DefaultHandler() {
            override fun error(error: SAXParseException) = throw error
            override fun fatalError(error: SAXParseException) = throw error
        })
        return try {
            parser.parse(InputSource(StringReader(text))).documentElement
        } catch (error: SAXException) {
            throw IllegalArgumentException("XLSX XML 无效", error)
        }
    }
}
