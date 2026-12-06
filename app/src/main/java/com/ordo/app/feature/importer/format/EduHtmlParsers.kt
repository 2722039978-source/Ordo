package com.ordo.app.feature.importer.format

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

internal object EduHtmlParsers {
    private val courseBreak = Regex("(?is)<br\\b[^>]*>(?:\\s|&nbsp;|&#160;)*<br\\b[^>]*>|<hr\\b[^>]*>|[-－]{5,}")
    private val spaces = Regex("[\\s\\u00a0]+")
    private val hiddenStyle = Regex("(?:^|;)\\s*(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)\\b", RegexOption.IGNORE_CASE)
    private val remarksLabel = Regex("^备注\\s*[:：]?$")
    private const val qiangzhiContent = ".kbcontent, .kbcontent1"
    private val annotatedPeriods = Regex("\\[([0-9第、,\\-~—–至到\\s]+节)\\]|第([0-9、,\\-~—–至到\\s]+)节")
    private val weekdayPrefix = Regex("^(?:星期|周|礼拜)([一二三四五六日天1-7])")
    private val bracedWeeks = Regex("\\{([^{}]+)\\}")
    private val bracketWeeks = Regex("\\[([^\\[\\]]+周[^\\[\\]]*)]")
    private val fieldLabel = Regex("^(?:老师|教师|授课教师|教室|地点|上课地点|上课教室|周数|周次|上课周|节次):")
    private val unlabelledRoom = Regex("(?:.*(?:教室|实验室|机房|操场|(?:楼|馆|室)\\s*[A-Za-z0-9-]*)|(?:[A-Za-z0-9]+-)*[A-Za-z]?[0-9]{2,}[A-Za-z0-9-]*)")
    private val unlabelledTeacher = Regex(".*(?:老师|教师|教授|讲师)$")

    private enum class UrpField(vararg val names: String) {
        TITLE("课程名", "课程名称"),
        TEACHER("教师", "老师", "任课教师"),
        WEEKS("周次", "周数", "上课周次"),
        DAY("星期", "星期几"),
        PERIOD("节次", "开始节次"),
        COUNT("节数", "连续节数"),
        BUILDING("教学楼"),
        ROOM("教室", "上课地点"),
        CODE("课程号", "课程代码"),
    }

    private val urpRequiredFields = setOf(UrpField.TITLE, UrpField.WEEKS, UrpField.DAY, UrpField.PERIOD)
    private data class UrpListHeader(val row: Int, val columns: Map<UrpField, Int>)

    fun parse(raw: String, source: ImportSourceFormat, rows: ImportRows) {
        val doc = Jsoup.parse(raw)
        val tables = doc.select("table")
        if (source == ImportSourceFormat.URP) {
            val lists = tables.mapNotNull { table -> urpHeader(table)?.let { table to it } }
            if (lists.isNotEmpty()) {
                for ((table, header) in lists) parseUrpList(ScheduleGrid(table), header, rows)
                return
            }
        }
        val table = when (source) {
            ImportSourceFormat.ZHENGFANG_LEGACY -> tables.firstOrNull { it.id().equals("Table1", true) }
            ImportSourceFormat.QIANGZHI -> tables.firstOrNull { it.id().equals("kbtable", true) }
                ?: doc.selectFirst(qiangzhiContent)?.closest("table")
            ImportSourceFormat.KINGOSOFT -> tables.firstOrNull { it.id().equals("kcb", true) }
                ?: tables.filter { it.hasClass("datagrid") }.maxByOrNull(::headerDayCount)
            ImportSourceFormat.URP -> tables.maxByOrNull(::headerDayCount)?.takeIf { headerDayCount(it) >= 1 }
            else -> null
        } ?: throw IllegalArgumentException("找不到对应的教务课表")
        val defaultRowSpan = if (source == ImportSourceFormat.QIANGZHI ||
            source == ImportSourceFormat.URP && (table.id().equals("cwTable", true) || table.hasClass("displayTag"))
        ) 2 else 1
        val qiangzhi = source == ImportSourceFormat.QIANGZHI
        val qiangzhiRows = if (qiangzhi) tableRows(table) else emptyList()
        val remarks = qiangzhiRows.filter { row ->
            remarksLabel.matches(row.children().firstOrNull()?.text().orEmpty())
        }.toSet()
        if (qiangzhi && qiangzhiRows.size <= 2) {
            val blocked = QiangzhiBlock.fromScripts(doc.select("script:not([src])").map(Element::data))
            if (blocked != null) {
                rows.warnings += blocked.message
                return
            }
            if (remarks.isNotEmpty()) rows.warnings += QiangzhiBlock.Empty.message
        }
        val grid = ScheduleGrid(table, defaultRowSpan)
        for (cell in grid.cells) {
            if (cell.element.parent() in remarks) continue
            val periods = grid.periodsFor(cell)
            val days = grid.daysFor(cell)
            if (periods.isEmpty() || days.isEmpty() || cell.element.normalName() == "th") continue
            val divs: List<Element> = if (qiangzhi) cell.element.select(qiangzhiContent) else emptyList()
            val visible = divs.filterNot {
                it.hasAttr("hidden") || it.attr("aria-hidden") == "true" || hiddenStyle.containsMatchIn(it.attr("style"))
            }
            val expanded = visible.filter { it.hasClass("kbcontent") }
            val roots = expanded.ifEmpty { visible }.ifEmpty {
                if (divs.isEmpty()) listOf(cell.element) else emptyList()
            }
            val courses = roots.flatMap { root ->
                courseBreak.split(root.html()).map { fragment -> fragment to root.hasClass("kbcontent1") }
            }
            courses.forEachIndexed { index, (html, compact) ->
                val body = Jsoup.parseBodyFragment(html).body()
                val lines = linesOf(body)
                if (lines.isEmpty() || lines.joinToString("") in setOf("无", "未排课", "--", "—")) return@forEachIndexed
                rows.row("课表第${cell.row + 1}行第${cell.column + 1}格第${index + 1}门课") {
                    if (qiangzhi && XiAnQiangzhiCells.hasSchoolMarkup(body, compact)) {
                        XiAnQiangzhiCells.parse(body, lines, days, periods, compact, rows::add)
                    } else {
                        parseCell(body, lines, source, days, periods, rows)
                    }
                }
            }
        }
        for (row in remarks) {
            val note = row.children().drop(1).joinToString(" ") { it.text() }.trim()
            if (note.isNotEmpty()) rows.warnings += "未排入网格的课表备注：$note"
        }
    }

    private fun parseCell(
        body: Element,
        lines: List<String>,
        source: ImportSourceFormat,
        columnDays: List<Int>,
        gridPeriods: List<IntRange>,
        rows: ImportRows,
    ) {
        val title = markedValue(body, lines, "课程名称", "课程名") ?: lines.first()
        val details = lines.drop(1)
        val weekTag = markedValue(body, details, "周次", "上课周", "周数")
        val explicitTimings = (listOfNotNull(weekTag) + details).map(String::normalizedWidth)
        val timing = explicitTimings.firstOrNull { timingText ->
            bracedWeeks.containsMatchIn(timingText) || bracketWeeks.containsMatchIn(timingText) ||
                timingText.contains("周") && WeekExpressionParser.parse(weekText(timingText)).isNotEmpty()
        } ?: weekTag?.normalizedWidth()
            ?: explicitTimings.firstOrNull { WeekExpressionParser.parse(weekText(it)).isNotEmpty() }
            ?: throw IllegalArgumentException("找不到 $title 的周次")

        val weeks = weeksOrThrow(weekText(timing))
        val match = explicitTimings.firstNotNullOfOrNull(annotatedPeriods::find)
        val periodTag = markedValue(body, details, "节次")
        val periods = when {
            match != null -> requiredNodeRuns(match.groupValues[1].ifEmpty { match.groupValues[2] })
            !periodTag.isNullOrBlank() -> requiredNodeRuns(periodTag)
            else -> gridPeriods
        }
        val day = explicitTimings.firstNotNullOfOrNull { weekdayPrefix.find(it.trim())?.groupValues?.get(1)?.let(::parseWeekday) }
        val days = day?.let(::listOf) ?: columnDays
        val namedTeacher = markedValue(body, details, "老师", "教师", "授课教师")
        val namedRoom = markedValue(body, details, "教室", "地点", "上课地点", "上课教室")
        val remaining = details.filter {
            it.normalizedWidth() != timing && it != title && it != namedTeacher && it != namedRoom &&
                it != weekTag && it != periodTag && !annotatedPeriods.containsMatchIn(it.normalizedWidth()) &&
                !fieldLabel.containsMatchIn(it.normalizedWidth())
        }
        val roomCandidate = remaining.firstOrNull(unlabelledRoom::matches)
        val teacherCandidates = remaining.filter { it != roomCandidate }
        val teacher = namedTeacher ?: teacherCandidates.firstOrNull(unlabelledTeacher::matches)
            ?: if (source == ImportSourceFormat.URP && details.firstOrNull()?.normalizedWidth() == timing) {
                teacherCandidates.lastOrNull().orEmpty()
            } else teacherCandidates.firstOrNull().orEmpty()
        val room = namedRoom ?: roomCandidate ?: remaining.firstOrNull { it != teacher }.orEmpty()
        for (meetingDay in days) {
            for (period in periods) {
                rows.add(
                    ImportedCourseItem(
                        title = title,
                        dayOfWeek = meetingDay,
                        startNode = period.first,
                        endNode = period.last,
                        weeks = weeks,
                        instructor = teacher,
                        location = room,
                    ),
                )
            }
        }
    }

    private fun weekText(raw: String): String {
        val value = raw.normalizedWidth()
        val braced = bracedWeeks.find(value)?.groupValues?.get(1)
            ?: bracketWeeks.find(value)?.groupValues?.get(1)
            ?: value.replace(annotatedPeriods, "").replace(weekdayPrefix, "")
        return braced.trim().removeSuffix("周上").removePrefix("周次:").removePrefix("周数:").trim()
    }

    private fun markedValue(body: Element, lines: List<String>, vararg labels: String): String? {
        val tagged = body.select("[title]").firstOrNull { element ->
            val title = element.attr("title").trim()
            labels.any { title.startsWith(it) } && element.text().isNotBlank()
        }?.text()
        if (tagged != null) return tagged.takeUnless { it == "无" }
        return lines.firstNotNullOfOrNull { line ->
            val colon = line.indexOfFirst { it == '：' || it == ':' }
            if (colon >= 0 && line.take(colon).trim() in labels) line.drop(colon + 1).cleanField() else null
        }
    }

    private fun linesOf(element: Element): List<String> {
        val lines = mutableListOf<String>()
        val current = StringBuilder()
        fun commit() {
            val text = current.toString().replace(spaces, " ").trim()
            if (text.isNotEmpty()) lines += text
            current.setLength(0)
        }
        fun visit(node: Node) {
            when (node) {
                is TextNode -> current.append(node.wholeText)
                is Element -> {
                    val tag = node.normalName()
                    if (tag == "script" || tag == "style" || node.hasAttr("hidden") ||
                        node.attr("style").contains(Regex("display\\s*:\\s*none", RegexOption.IGNORE_CASE))
                    ) return
                    val newline = tag in setOf("br", "hr", "div", "p", "li", "tr")
                    if (newline) commit()
                    node.childNodes().forEach(::visit)
                    if (newline) commit()
                }
            }
        }
        visit(element)
        commit()
        return lines
    }

    private fun tableRows(table: Element): List<Element> = table.select("tr").filter { it.closest("table") === table }

    private fun urpHeader(table: Element): UrpListHeader? {
        return tableRows(table).withIndex().firstNotNullOfOrNull { (row, element) ->
            var column = 0
            val fields = buildMap {
                for (cell in element.children()) {
                    val label = cell.text().trim()
                    val field = UrpField.entries.firstOrNull { label in it.names }
                    if (field != null && field !in this) put(field, column)
                    column += columnSpan(cell)
                }
            }
            UrpListHeader(row, fields).takeIf { fields.keys.containsAll(urpRequiredFields) }
        }
    }

    private fun parseUrpList(grid: ScheduleGrid, header: UrpListHeader, rows: ImportRows) {
        for (index in header.row + 1 until grid.rowCount) {
            fun value(field: UrpField): String? = header.columns[field]?.let { grid.at(index, it)?.element?.text() }
            if (header.columns.keys.all { value(it).isNullOrBlank() }) continue
            rows.row("URP 第${index + 1}行") {
                val title = value(UrpField.TITLE).requiredField("课程名称")
                val day = requiredWeekday(value(UrpField.DAY))
                val weeks = weeksOrThrow(value(UrpField.WEEKS))
                val nodes = labelledNodes(value(UrpField.PERIOD).orEmpty().replace("小节", "节"))
                require(nodes.isNotEmpty()) { "缺少有效节次" }
                val count = value(UrpField.COUNT).cleanField().takeIf(String::isNotEmpty)?.requiredInt("节数")
                val slots = if (count == null) nodes else {
                    require(nodes.size == 1) { "不连续的节次不能使用同一个节数" }
                    val first = nodes.single().first
                    val last = endNode(first, count)
                    require(nodes.single().last == first || nodes.single().last == last) { "节次区间与节数不一致" }
                    listOf(first..last)
                }
                for (slot in slots) {
                    rows.add(
                        ImportedCourseItem(
                            title = title,
                            dayOfWeek = day,
                            startNode = slot.first,
                            endNode = slot.last,
                            weeks = weeks,
                            shortCode = value(UrpField.CODE).orEmpty(),
                            instructor = value(UrpField.TEACHER).orEmpty(),
                            location = value(UrpField.BUILDING).cleanField() + value(UrpField.ROOM).cleanField(),
                        ),
                    )
                }
            }
        }
    }

    private fun headerDayCount(table: Element): Int = tableRows(table)
        .maxOfOrNull { row -> row.children().count { headerWeekday(it.text()) != null } } ?: 0

    private fun headerWeekday(text: String): Int? {
        val label = text.normalizedWidth().trim().substringBefore(' ').substringBefore('(')
        return label.takeUnless { it.all(Char::isDigit) }?.let(::parseWeekday)
    }

    private val nodeLabel = Regex("^第?([一二三四五六七八九十0-9]+)(大)?节$")

    private fun labelledNodes(text: String): List<IntRange> {
        val label = text.normalizedWidth().trim()
        val match = nodeLabel.matchEntire(label) ?: return parseNodeRuns(label)
        val number = match.groupValues[1]
        val position = number.toIntOrNull() ?: number.split("十").let {
            val digits = "零一二三四五六七八九"
            if (it.size == 1) digits.indexOf(number.singleOrNull() ?: '?')
            else if (it.size == 2 && it.all { section -> section.length <= 1 }) {
                val tens = it[0].singleOrNull()?.let(digits::indexOf) ?: 1
                val units = it[1].singleOrNull()?.let(digits::indexOf) ?: 0
                tens * 10 + units
            } else -1
        }
        if (position !in 1..MAX_SECTION_NODE) return emptyList()
        return if (match.groupValues[2].isEmpty()) listOf(position..position)
        else if (position <= MAX_SECTION_NODE / 2) listOf((position * 2 - 1)..(position * 2))
        else emptyList()
    }

    private data class GridCell(val element: Element, val row: Int, val column: Int, val columnSpan: Int, val rowSpan: Int)

    private fun columnSpan(element: Element): Int = element.attr("colspan").toIntOrNull()?.coerceIn(1, 96) ?: 1

    private class ScheduleGrid(table: Element, defaultRowSpan: Int = 1) {
        private val sourceRows = tableRows(table)
        val rowCount: Int get() = sourceRows.size
        private val occupants = List(sourceRows.size) { mutableMapOf<Int, GridCell>() }
        fun at(row: Int, column: Int): GridCell? = occupants[row][column]

        val cells = buildList {
            sourceRows.forEachIndexed { row, element ->
                var column = 0
                for (tag in element.children().filter { it.normalName() == "td" || it.normalName() == "th" }) {
                    val columnSpan = columnSpan(tag)
                    val span = tag.attr("rowspan").toIntOrNull()
                    val remaining = sourceRows.size - row
                    val rowSpan = if (span == 0) remaining else span?.coerceIn(1, remaining) ?: 1
                    while ((column until column + columnSpan).any { it in occupants[row] }) column++
                    val cell = GridCell(tag, row, column, columnSpan, rowSpan)
                    for (coveredRow in row until row + rowSpan) {
                        for (coveredCol in column until column + columnSpan) {
                            occupants[coveredRow].putIfAbsent(coveredCol, cell)
                        }
                    }
                    add(cell)
                    column += columnSpan
                }
            }
        }
        private val headerRow = sourceRows.indices.maxByOrNull { index ->
            cells.count { it.row == index && headerWeekday(it.element.text()) != null }
        }?.takeIf { index -> cells.any { it.row == index && headerWeekday(it.element.text()) != null } } ?: -1
        private val knownDays = cells.filter { it.row == headerRow }.flatMap { cell ->
            val day = headerWeekday(cell.element.text()) ?: return@flatMap emptyList()
            (cell.column until cell.column + cell.columnSpan).map { it to day }
        }.toMap()
        private val dayByColumn = knownDays.ifEmpty {
            val cols = occupants.maxOfOrNull { map -> (map.keys.maxOrNull() ?: -1) + 1 } ?: 0
            if (cols >= 7) (1..7).associateBy { cols - 8 + it } else emptyMap()
        }
        private val firstDayColumn = dayByColumn.keys.minOrNull() ?: 0
        private val rowPeriods = buildList {
            var next = 1
            occupants.forEachIndexed { row, occupied ->
                if (row <= headerRow) {
                    add(emptyList())
                    return@forEachIndexed
                }
                val period = (0 until firstDayColumn).reversed().firstNotNullOfOrNull { col ->
                    val label = occupied[col] ?: return@firstNotNullOfOrNull null
                    val named = labelledNodes(label.element.text()).takeIf { it.isNotEmpty() }
                        ?: return@firstNotNullOfOrNull null
                    val numbers = named.flatMap(IntRange::toList)
                    if (label.rowSpan > 1 && label.rowSpan == numbers.size) {
                        val node = numbers[row - label.row]
                        listOf(node..node)
                    } else named.takeIf { label.row == row }
                } ?: if (next + defaultRowSpan - 1 <= MAX_SECTION_NODE) {
                    listOf(next..(next + defaultRowSpan - 1))
                } else emptyList()
                add(period)
                if (period.isNotEmpty()) next = period.last().last + 1
            }
        }

        fun daysFor(cell: GridCell): List<Int> =
            (cell.column until cell.column + cell.columnSpan).mapNotNull(dayByColumn::get).distinct()

        fun periodsFor(cell: GridCell): List<IntRange> = if (cell.row <= headerRow) emptyList() else {
            continuousRuns((cell.row until cell.row + cell.rowSpan).flatMap { rowPeriods[it].flatMap(IntRange::toList) })
        }
    }
}
