package com.ordo.app.feature.importer.format

import org.jsoup.Jsoup

internal object EamsParser {
    private const val jsString = "\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'"
    private val activity = Regex("\\bnew\\s+TaskActivity\\s*\\(((?:$jsString|[^()\"'])*)\\)")
    private val argument = Regex("$jsString|[^,]+")
    private val assignment = Regex("\\b([A-Za-z_$][\\w$]*)\\s*=\\s*($jsString)\\s*;")
    private val unitCount = Regex("\\bunitCount\\s*=\\s*([0-9]+)\\s*;")
    private val indexAssignment = Regex("\\bindex\\s*=\\s*(\\d+)(?:\\s*\\*\\s*unitCount\\s*\\+\\s*(\\d+))?\\s*;")

    private data class Lesson(
        val title: String,
        val code: String,
        val instructor: String,
        val location: String,
        val weeks: List<Int>,
    )

    fun parse(raw: String, rows: ImportRows) {
        val scripts = if (raw.contains("<script", ignoreCase = true)) {
            Jsoup.parse(raw).select("script").joinToString("\n") { it.data() }
        } else raw
        val matches = activity.findAll(scripts).toList()
        require(matches.isNotEmpty()) { "找不到树维 TaskActivity 课表" }
        val lessons = linkedMapOf<Pair<Lesson, Int>, MutableSet<Int>>()
        val literals = mutableMapOf<String, String>()
        val periodsPerDay = unitCount.find(scripts)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..MAX_SECTION_NODE }
        var previousEnd = 0
        matches.forEachIndexed { blockIndex, match ->
            assignment.findAll(scripts.substring(previousEnd, match.range.first)).forEach { value ->
                literals[value.groupValues[1]] = decodeString(value.groupValues[2])
            }
            previousEnd = match.range.last + 1
            rows.row("树维第${blockIndex + 1}条课程") {
                val args = arguments(match.groupValues[1])
                require(args.size >= 7) { "TaskActivity 参数不足" }
                fun resolve(index: Int): String? {
                    val token = args[index].trim()
                    return if (token.startsWith('"') || token.startsWith('\'')) decodeString(token) else literals[token]
                }
                val weeks = WeekExpressionParser.parseBitmap(
                    resolve(6).requiredField("周次位图"),
                    skipLeadingPlaceholder = true,
                )
                require(weeks.isNotEmpty()) { "有效上课周次为空" }
                val unresolvedTeacher = resolve(1) == null && args[1].trim() !in setOf("null", "undefined")
                if (unresolvedTeacher) {
                    rows.warnings += "树维第${blockIndex + 1}条课程的教师变量没有可读取的文本值"
                }
                val lesson = Lesson(
                    title = resolve(3).requiredField("课程名称"),
                    code = resolve(2).orEmpty(),
                    instructor = resolve(1).orEmpty(),
                    location = resolve(5).orEmpty(),
                    weeks = weeks,
                )
                val end = matches.getOrNull(blockIndex + 1)?.range?.first ?: scripts.length
                val indices = indexAssignment.findAll(scripts.substring(previousEnd, end)).toList()
                require(indices.isNotEmpty()) { "找不到课表时段索引" }
                for ((index, item) in indices.withIndex()) {
                    rows.row("树维第${blockIndex + 1}条课程的第${index + 1}个时段") {
                        val first = item.groupValues[1].requiredInt("时段索引")
                        val unit = item.groupValues[2].toIntOrNull()
                        val day = if (unit != null) first else first / (periodsPerDay ?: missingUnitCount())
                        val node = unit ?: first % (periodsPerDay ?: missingUnitCount())
                        require(day in 0..6 && node in 0 until (periodsPerDay ?: MAX_SECTION_NODE)) { "星期或节次索引超出范围" }
                        lessons.getOrPut(lesson to (day + 1), ::mutableSetOf).add(node + 1)
                    }
                }
            }
        }
        for ((meeting, nodes) in lessons) {
            val (lesson, day) = meeting
            continuousRuns(nodes).forEach { periods ->
                rows.add(
                    ImportedCourseItem(
                        title = lesson.title,
                        dayOfWeek = day,
                        startNode = periods.first,
                        endNode = periods.last,
                        weeks = lesson.weeks,
                        shortCode = lesson.code,
                        location = lesson.location,
                        instructor = lesson.instructor,
                    ),
                )
            }
        }
    }

    private fun missingUnitCount(): Nothing = throw IllegalArgumentException("数字时段索引缺少 unitCount")

    private fun arguments(raw: String): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        while (start < raw.length) {
            while (start < raw.length && raw[start].isWhitespace()) start++
            if (start == raw.length) break
            val token = argument.matchAt(raw, start) ?: throw IllegalArgumentException("TaskActivity 参数无法读取")
            result += token.value
            start = token.range.last + 1
            while (start < raw.length && raw[start].isWhitespace()) start++
            if (start == raw.length) break
            require(raw[start] == ',') { "TaskActivity 参数缺少逗号" }
            start++
        }
        return result
    }

    private fun decodeString(token: String): String = buildString {
        var index = 1
        while (index < token.lastIndex) {
            val current = token[index++]
            if (current != '\\') {
                append(current)
                continue
            }
            val escaped = token[index++]
            when (escaped) {
                'n' -> append('\n')
                'r' -> append('\r')
                't' -> append('\t')
                'u', 'x' -> {
                    val count = if (escaped == 'u') 4 else 2
                    require(index + count <= token.lastIndex) { "TaskActivity 字符串转义不完整" }
                    val code = token.substring(index, index + count).toIntOrNull(16)
                        ?: throw IllegalArgumentException("TaskActivity 字符串转义无效")
                    append(code.toChar())
                    index += count
                }
                else -> append(escaped)
            }
        }
    }
}
