package com.ordo.app.feature.importer.format

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

internal object WakeUpScheduleParser {
    fun parse(raw: String, rows: ImportRows) {
        val lines = raw.lines().let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        require(lines.size == 5 && lines.none(String::isBlank)) { "WakeUp 备份应包含 5 行独立 JSON" }
        val records = lines.mapIndexed { index, line ->
            readJson(line) ?: throw IllegalArgumentException("WakeUp 备份第${index + 1}行 JSON 无效")
        }
        val timeTable = records[0].asArray("节次设置")
        val meta = records[1].asRecord("课表设置")
        val base = records[2].asArray("课程定义")
        val details = records[3].asArray("排课明细")
        rows.readMetadata(meta)
        val tableId = meta.text("timeTable", "timeTableId")
        val definedIds = timeTable.mapNotNull { (it as? kotlinx.serialization.json.JsonObject)?.text("timeTable") }.distinct()
        val chosenTable = tableId ?: definedIds.singleOrNull()
        require(chosenTable != null || definedIds.isEmpty()) { "WakeUp 备份包含多个作息表，缺少选用的作息表编号" }
        val activeSlots = timeTable.filter {
            val id = (it as? kotlinx.serialization.json.JsonObject)?.text("timeTable")
            id == null || id == chosenTable
        }
        require(timeTable.isEmpty() || activeSlots.isNotEmpty()) { "找不到选用的作息表" }
        rows.readSections(activeSlots)

        val courses = mutableMapOf<String, Pair<String, String>>()
        base.forEachIndexed { index, value ->
            rows.row("WakeUp 第${index + 1}条课程定义") {
                val item = value.asRecord("课程定义")
                val id = item.text("id").requiredField("课程 ID")
                require(id !in courses) { "重复的课程 ID $id" }
                courses[id] = item.text("courseName").requiredField("课程名称") to item.text("note").orEmpty()
            }
        }
        details.forEachIndexed { index, value ->
            rows.row("WakeUp 第${index + 1}条排课") {
                val item = value.asRecord("排课")
                val id = item.text("id").requiredField("课程 ID")
                val (title, note) = courses[id] ?: throw IllegalArgumentException("找不到课程 ID $id")
                val start = item.number("开始节次", "startNode")
                val firstWeek = item.number("开始周次", "startWeek")
                val lastWeek = item.number("结束周次", "endWeek")
                val parity = item.number("周次类型", "type")
                require(firstWeek in 1..MAX_SCHEDULE_WEEKS && lastWeek in firstWeek..MAX_SCHEDULE_WEEKS && parity in 0..2) {
                    "周次起止或单双周类型无效"
                }
                val ownTime = item.text("ownTime").let { it == "true" || it == "1" }
                rows.add(
                    ImportedCourseItem(
                        title = title,
                        dayOfWeek = requiredWeekday(item.text("day")),
                        startNode = start,
                        endNode = endNode(start, item.number("连续节数", "step")),
                        weeks = (firstWeek..lastWeek).filter { parity == 0 || it % 2 == parity % 2 },
                        location = item.text("room").orEmpty(),
                        instructor = item.text("teacher").orEmpty(),
                        note = note,
                        startMinutes = if (ownTime) wakeUpTime(item.text("startTime"), "开始") else null,
                        endMinutes = if (ownTime) wakeUpTime(item.text("endTime"), "结束") else null,
                    ),
                )
            }
        }
    }

    private fun wakeUpTime(raw: String?, label: String): Int =
        parseClockMinutes(raw) ?: throw IllegalArgumentException("${label}时间应为 HH:mm")

    private fun JsonElement.asArray(label: String): JsonArray =
        this as? JsonArray ?: throw IllegalArgumentException("WakeUp ${label}应为 JSON 数组")
}

internal object TabularScheduleParser {
    private enum class Column(vararg val names: String) {
        TITLE("课程名称", "课程名", "课程"),
        DAY("星期", "星期几", "周几"),
        START("开始节数", "开始节次", "起始节次"),
        END("结束节数", "结束节次"),
        WEEKS("周数", "周次", "上课周次"),
        TEACHER("老师", "教师", "任课教师"),
        LOCATION("地点", "教室", "上课地点"),
        NOTE("备注"),
        CODE("课程编号", "课程代码"),
    }

    private val requiredColumns = setOf(Column.TITLE, Column.DAY, Column.START, Column.END, Column.WEEKS)

    fun hasHeader(cells: List<String>): Boolean = header(cells).keys.containsAll(requiredColumns)

    fun looksLikeCsv(raw: String): Boolean {
        val first = raw.lineSequence().firstOrNull().orEmpty()
        return first.contains(',') && hasHeader(first.split(',').map { it.trim().removeSurrounding("\"") })
    }

    fun csv(raw: String, rows: ImportRows) = parse(readCsv(raw), rows)

    fun parse(records: List<List<String>>, rows: ImportRows) {
        val headerIndex = records.indexOfFirst(::hasHeader)
        require(headerIndex >= 0) { "表头缺少课程名称、星期、开始节数、结束节数或周数" }
        val header = header(records[headerIndex])
        requiredColumns.forEach { column ->
            require(records[headerIndex].count { it.trim().normalizedWidth() in column.names } == 1) {
                "重复的表头字段 ${column.names.first()}"
            }
        }
        records.drop(headerIndex + 1).forEachIndexed { offset, cells ->
            if (cells.all(String::isBlank)) return@forEachIndexed
            rows.row("表格第${headerIndex + offset + 2}行") {
                val headerColumns = records[headerIndex].size
                require(cells.drop(headerColumns).all(String::isBlank)) { "字段数量超过表头，含逗号的单元格需要引号" }
                fun cell(column: Column): String? = header[column]?.let(cells::getOrNull)?.cleanField()
                rows.add(
                    ImportedCourseItem(
                        title = cell(Column.TITLE).requiredField("课程名称"),
                        dayOfWeek = requiredWeekday(cell(Column.DAY)),
                        startNode = cell(Column.START).requiredInt("开始节数"),
                        endNode = cell(Column.END).requiredInt("结束节数"),
                        weeks = weeksOrThrow(cell(Column.WEEKS)),
                        shortCode = cell(Column.CODE).orEmpty(),
                        location = cell(Column.LOCATION).orEmpty(),
                        instructor = cell(Column.TEACHER).orEmpty(),
                        note = cell(Column.NOTE).orEmpty(),
                    ),
                )
            }
        }
    }

    private fun header(cells: List<String>): Map<Column, Int> = buildMap {
        cells.forEachIndexed { index, title ->
            val normalized = title.removePrefix("\uFEFF").trim().normalizedWidth()
            val column = Column.entries.find { normalized in it.names }
            if (column != null && column !in this) put(column, index)
        }
    }

    private fun readCsv(raw: String): List<List<String>> {
        val result = mutableListOf<List<String>>()
        val cells = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var closedQuote = false
        var index = 0

        fun finishField() {
            cells += field.toString()
            field.setLength(0)
            closedQuote = false
        }

        fun finishRow() {
            finishField()
            result += cells.toList()
            cells.clear()
        }

        while (index < raw.length) {
            val char = raw[index++]
            if (inQuotes && char == '"') {
                if (raw.getOrNull(index) == '"') {
                    field.append('"')
                    index++
                } else {
                    inQuotes = false
                    closedQuote = true
                }
                continue
            }
            if (inQuotes) {
                if (char == '\r') {
                    field.append('\n')
                    if (raw.getOrNull(index) == '\n') index++
                } else field.append(char)
                continue
            }
            when (char) {
                ',' -> finishField()
                '\r', '\n' -> {
                    if (char == '\r' && raw.getOrNull(index) == '\n') index++
                    finishRow()
                }
                '"' -> {
                    require(!closedQuote && field.all(Char::isWhitespace)) { "CSV 第${result.size + 1}行的引号无效" }
                    field.setLength(0)
                    inQuotes = true
                }
                else -> {
                    require(!closedQuote || char.isWhitespace()) { "CSV 第${result.size + 1}行的引号后存在多余字符" }
                    if (!closedQuote) field.append(char)
                }
            }
        }
        require(!inQuotes) { "CSV 第${result.size + 1}行的引号未闭合" }
        if (cells.isNotEmpty() || field.isNotEmpty() || closedQuote) finishRow()
        return result
    }
}
