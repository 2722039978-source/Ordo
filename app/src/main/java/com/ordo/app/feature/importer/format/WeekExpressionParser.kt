package com.ordo.app.feature.importer.format

object WeekExpressionParser {
    private val bits = Regex("[01]+")
    private val segment = Regex(
        "第?(\\d{1,2})周?(?:[-~—–至到]第?(\\d{1,2})周?)?(?:[|]?(?:\\(([单双])周?\\)|\\[([单双])周?]|([单双])周?))?",
    )

    fun parse(raw: String): List<Int> {
        val text = raw.normalizedWidth().trim().removeSurrounding("{", "}")
            .replace(Regex("\\s+"), "").replace("(周)", "周")
        if (text.length >= 3 && bits.matches(text)) return parseBitmap(text)
        if (text.isEmpty()) return emptyList()

        val weeks = sortedSetOf<Int>()
        for (part in text.split(',', '、', ';', '､', '/')) {
            val match = segment.matchEntire(part) ?: return emptyList()
            val first = match.groupValues[1].toInt()
            val last = match.groupValues[2].toIntOrNull() ?: first
            if (first !in 1..MAX_SCHEDULE_WEEKS || last !in first..MAX_SCHEDULE_WEEKS) return emptyList()
            val parity = match.groupValues.drop(3).firstOrNull(String::isNotEmpty)
            for (week in first..last) {
                if (parity == "单" && week % 2 == 0 || parity == "双" && week % 2 != 0) continue
                weeks += week
            }
        }
        return weeks.toList()
    }

    fun parseBitmap(raw: String, skipLeadingPlaceholder: Boolean = false): List<Int> {
        val text = raw.normalizedWidth().trim()
        val weeks = if (skipLeadingPlaceholder) text.drop(1) else text
        if (weeks.length !in 1..MAX_SCHEDULE_WEEKS || !bits.matches(text)) return emptyList()
        return weeks.mapIndexedNotNull { index, flag -> (index + 1).takeIf { flag == '1' } }
    }

    fun format(weeks: Collection<Int>): String {
        if (weeks.isEmpty()) return ""
        require(weeks.all { it in 1..MAX_SCHEDULE_WEEKS }) { "周次超出范围" }
        val sorted = weeks.distinct().sorted()
        val first = sorted.first()
        val last = sorted.last()
        if (first == last) return "第${first}周"
        if (sorted.size == last - first + 1) return "第$first-${last}周"
        if (sorted.zipWithNext().all { (a, b) -> b - a == 2 }) {
            val parity = if (first % 2 == 0) "双" else "单"
            return "第$first-${last}周($parity)"
        }
        val ranges = continuousRuns(sorted).joinToString("、") {
            if (it.first == it.last) it.first.toString() else "${it.first}-${it.last}"
        }
        return "第${ranges}周"
    }
}
