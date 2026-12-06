package com.ordo.app.feature.importer.format

import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

internal object XiAnQiangzhiCells {
    private val titleMetadata = Regex("""^(.+?)\s*[\[［]\d+(?:\.\d+)?[\]］]\s*[\[［](?:必修|选修|限选|任选|公选|专业选修|通识选修)[\]］]""")
    private val enrollment = Regex("""^\(\s*\d+\s*\)\s*""")
    private val section = Regex("""\[\s*([0-9、,~—–至到\s-]+)\s*节\s*]""")
    private val wholeWeeks = Regex("""\((?:全(?:部|周)|每周)\)""")
    private val parity = Regex("""\(([单双])(?:周)?\)$""")
    private val compactClassCode = Regex("""[A-Za-z]\d{6}(?:-\d{6})?""")
    private val inlineWeeks = Regex(
        """^\s*((?:\(\d+\)\s*)?\d{1,2}(?:\s*(?:[-~—–至到]\d{1,2})?周?(?:\((?:全(?:部|周)|每周|[单双]周?)\))?)(?:[,、;]\s*\d{1,2}(?:[-~—–至到]\d{1,2})?周?(?:\((?:全(?:部|周)|每周|[单双]周?)\))?)*)(.*)$""",
    )

    private fun Element.named(vararg labels: String): String? =
        select("[title]").firstOrNull { it.attr("title").normalizedWidth().trim() in labels }?.text()
            ?.cleanField()?.takeIf(String::isNotEmpty)

    fun hasSchoolMarkup(body: Element, compact: Boolean): Boolean =
        body.selectFirst("[title=选课人数]") != null || titleMetadata.containsMatchIn(leadingText(body)) ||
            (compact && (body.named("周次(节次)") != null ||
                body.named("上课周次", "上课周", "周次")?.contains(wholeWeeks) == true))

    private fun leadingText(body: Element): String =
        body.childNodes().takeWhile { it is TextNode }.joinToString("") { (it as TextNode).wholeText }.trim()

    fun parse(
        body: Element,
        lines: List<String>,
        days: List<Int>,
        gridPeriods: List<IntRange>,
        compact: Boolean,
        add: (ImportedCourseItem) -> Unit,
    ) {
        val leading = leadingText(body).ifBlank { lines.first() }
        val metadata = titleMetadata.find(leading)
        val title = body.named("课程名称", "课程名") ?: metadata?.groupValues?.get(1)?.trim() ?: leading
        val titleTail = metadata?.let { leading.substring(it.range.last + 1).trim() }.orEmpty()
        val timeTag = body.named("选课人数", "上课周次", "上课周", "周次", "周次(节次)")
        val explicitSection = listOfNotNull(timeTag, body.named("节次"), titleTail)
            .firstNotNullOfOrNull { section.find(it.normalizedWidth()) }
            ?: lines.firstNotNullOfOrNull { section.find(it.normalizedWidth()) }
        val plain = listOf(titleTail) + lines.drop(1)
        val timingLineIndex = plain.indexOfFirst { weeks(it).isNotEmpty() }
        val inline = if (timeTag == null && timingLineIndex == -1) {
            inlineWeeks.matchEntire(titleTail.normalizedWidth())?.takeIf { match ->
                // Require an explicit week marker before splitting an unlabelled room from a number.
                match.groupValues[1].contains(Regex("""周|\((?:全部|全周|每周|[单双]周?)\)"""))
            }
        } else null
        val timingText = timeTag ?: plain.getOrNull(timingLineIndex) ?: inline?.groupValues?.get(1).orEmpty()
        val weeks = weeks(timingText).ifEmpty {
            if (compact && timeTag != null) {
                val normalized = timeTag.normalizedWidth()
                val lastClass = compactClassCode.findAll(normalized).lastOrNull()
                if (lastClass != null) weeks(normalized.substring(lastClass.range.last + 1)) else emptyList()
            } else emptyList()
        }
        require(weeks.isNotEmpty()) { "找不到 $title 的有效周次" }
        val periods = explicitSection?.groupValues?.get(1)?.let(::periods)
            ?: body.named("节次")?.let(::requiredNodeRuns) ?: gridPeriods
        val teacher = body.named("老师", "教师", "授课教师").orEmpty()
        val room = body.named("上课地点", "地点", "教室", "上课教室")
            ?: inline?.groupValues?.get(2)?.cleanField()?.takeIf(String::isNotEmpty)
            ?: plain.drop((timingLineIndex + 1).coerceAtLeast(1)).firstOrNull {
                it.isNotBlank() && it != teacher && section.find(it.normalizedWidth()) == null
            }.orEmpty()
        for (day in days) for (period in periods) {
            add(ImportedCourseItem(
                title = title,
                dayOfWeek = day,
                startNode = period.first,
                endNode = period.last,
                weeks = weeks,
                instructor = teacher,
                location = room,
            ))
        }
    }

    private fun weeks(raw: String): List<Int> {
        val expression = raw.normalizedWidth().trim().replaceFirst(enrollment, "")
            .replace(section, "").replace(wholeWeeks, "").trim()
        val globalParity = parity.find(expression)?.takeIf { marker ->
            expression.take(marker.range.first).contains(Regex("[,、;]")) &&
                expression.take(marker.range.first).none { it == '(' || it == '[' }
        }
        if (globalParity == null) return WeekExpressionParser.parse(expression)
        val odd = globalParity.groupValues[1] == "单"
        return WeekExpressionParser.parse(expression.take(globalParity.range.first))
            .filter { (it % 2 == 1) == odd }
    }

    private fun periods(expression: String): List<IntRange> {
        val hyphenated = expression.trim().split('-')
        if (hyphenated.size < 3 || hyphenated.any { it.trim().toIntOrNull() == null }) {
            return requiredNodeRuns(expression)
        }
        val nodes = hyphenated.map { it.trim().toInt() }
        require(nodes.all { it in 1..MAX_SECTION_NODE } && nodes.zipWithNext().all { (a, b) -> a < b }) {
            "连续课的节次列表无效"
        }
        return continuousRuns(nodes)
    }
}
