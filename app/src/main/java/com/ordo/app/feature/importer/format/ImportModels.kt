package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
enum class ImportSourceFormat {
    ZHENGFANG_V9,
    ZHENGFANG_LEGACY,
    QIANGZHI,
    WISEDU,
    SHUWEI,
    URP,
    KINGOSOFT,
    WAKEUP_FILE,
    CSV,
    XLSX,
    ICS,
    AISCHEDULE_JS,
    SHIGUANG_JS,
    AI_VISION,
    MANUAL,
}

@Serializable
data class ImportedCourseItem(
    val title: String,
    val dayOfWeek: Int,
    val startNode: Int,
    val endNode: Int,
    val weeks: List<Int>,
    val shortCode: String = "",
    val location: String = "",
    val instructor: String = "",
    val note: String = "",
    val confidence: Float = 1f,
    val startMinutes: Int? = null,
    val endMinutes: Int? = null,
    val noteWeek: Int? = null,
)

@Serializable
data class ImportedCalendarExam(
    val title: String,
    val startEpochMillis: Long,
    val endEpochMillis: Long? = null,
    val courseTitle: String? = null,
    val location: String = "",
)

@Serializable
data class ImportedSchedulePayload(
    val sourceFormat: ImportSourceFormat,
    val courses: List<ImportedCourseItem>,
    val tableName: String = "",
    val termStartDate: String? = null,
    val totalWeeks: Int? = null,
    val sectionTimes: List<SectionTimeSlot> = emptyList(),
    val exams: List<ImportedCalendarExam> = emptyList(),
    val warnings: List<String> = emptyList(),
    val campusTermCode: String? = null,
    val xiAnCampus: Boolean = false,
)

internal const val MAX_SCHEDULE_WEEKS = 53
internal const val MAX_SECTION_NODE = 48

internal fun String.normalizedWidth(): String = Normalizer.normalize(this, Normalizer.Form.NFKC)

internal fun String?.cleanField(): String = this.orEmpty().trim().let { value ->
    value.takeUnless { it.lowercase(Locale.ROOT) in setOf("无", "null", "undefined") }.orEmpty()
}

internal fun String?.requiredField(label: String): String = cleanField().also {
    require(it.isNotEmpty()) { "缺少${label}" }
}

internal fun String?.requiredInt(label: String): Int = this?.trim()?.normalizedWidth()?.toIntOrNull()
    ?: throw IllegalArgumentException("${label}应为整数")

internal val weekdays = mapOf(
    '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '日' to 7, '天' to 7,
)
private val weekdayPattern = Regex("^(?:星期|礼拜|周)?([一二三四五六日天1-7])$")

internal fun parseWeekday(raw: String?): Int? {
    val group = weekdayPattern.matchEntire(raw.orEmpty().normalizedWidth().trim())?.groupValues?.get(1)
        ?: return null
    return group.toIntOrNull() ?: weekdays[group.single()]
}

internal fun requiredWeekday(raw: String?): Int =
    parseWeekday(raw) ?: throw IllegalArgumentException("星期应为周一至周日或 1–7")

private val timePattern = Regex("([01]?[0-9]|2[0-3]):([0-5][0-9])(?::00)?")

internal fun parseClockMinutes(raw: String?): Int? {
    val value = raw.orEmpty().normalizedWidth().trim()
    if (value == "24:00" || value == "24:00:00") return 1440
    val result = timePattern.matchEntire(value) ?: return null
    return result.groupValues[1].toInt() * 60 + result.groupValues[2].toInt()
}

internal fun validSection(slot: SectionTimeSlot): Boolean =
    slot.node in 1..MAX_SECTION_NODE && slot.startMinutes in 0..1439 &&
        slot.endMinutes in 1..1440 && slot.startMinutes < slot.endMinutes

internal fun parseDateOrNull(raw: String?): LocalDate? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { LocalDate.parse(value) }.getOrNull()
}

internal fun weeksOrThrow(raw: String?, bitmap: Boolean = false): List<Int> {
    val weeks = if (bitmap) WeekExpressionParser.parseBitmap(raw.orEmpty()) else WeekExpressionParser.parse(raw.orEmpty())
    require(weeks.isNotEmpty()) { "周次为空或格式有误" }
    return weeks
}

internal fun continuousRuns(values: Collection<Int>): List<IntRange> {
    val sorted = values.distinct().sorted()
    if (sorted.isEmpty()) return emptyList()
    val ranges = mutableListOf<IntRange>()
    var start = sorted[0]
    var end = start
    sorted.drop(1).forEach {
        if (it != end + 1) {
            ranges.add(start..end)
            start = it
        }
        end = it
    }
    ranges.add(start..end)
    return ranges
}

private val sectionRange = Regex("(\\d{1,2})(?:[-~—–至到](\\d{1,2}))?")

internal fun parseNodeRuns(raw: String?): List<IntRange> {
    val values = raw.orEmpty().normalizedWidth().replace(Regex("[第节\\s]"), "")
        .split(',', '、', ';')
        .flatMap { segment ->
            val match = sectionRange.matchEntire(segment) ?: return emptyList()
            val first = match.groupValues[1].toInt()
            val last = match.groupValues[2].toIntOrNull() ?: first
            if (first !in 1..MAX_SECTION_NODE || last !in first..MAX_SECTION_NODE) return emptyList()
            (first..last).toList()
        }
    return continuousRuns(values)
}

internal fun requiredNodeRuns(raw: String?): List<IntRange> = parseNodeRuns(raw).also {
    require(it.isNotEmpty()) { "缺少有效节次" }
}

internal fun endNode(start: Int, length: Int): Int {
    require(start in 1..MAX_SECTION_NODE && length in 1..MAX_SECTION_NODE && start + length - 1 <= MAX_SECTION_NODE) {
        "起始节次或连续节数无效"
    }
    return start + length - 1
}

internal class ImportRows(
    private val source: ImportSourceFormat,
    private val fallbackSections: List<SectionTimeSlot>,
    private val fallbackTerm: LocalDate,
) {
    var tableName = ""
    var termStartDate: LocalDate? = null
    var totalWeeks: Int? = null
    var sections: List<SectionTimeSlot> = emptyList()
    val effectiveSections: List<SectionTimeSlot> get() = sections.ifEmpty { fallbackSections }
    val effectiveTerm: LocalDate get() = termStartDate ?: fallbackTerm
    val warnings = mutableListOf<String>()
    private val courses = mutableListOf<ImportedCourseItem>()
    private val exams = mutableListOf<ImportedCalendarExam>()
    private var sectionByNode: Map<Int, SectionTimeSlot>? = null

    fun row(label: String, block: () -> Unit) {
        try {
            block()
        } catch (error: IllegalArgumentException) {
            warnings += "$label：${error.message ?: "格式有误"}"
        }
    }

    fun add(course: ImportedCourseItem) {
        val safeTitle = course.title.requiredField("课程名称")
        require(course.dayOfWeek in 1..7) { "星期应为 1–7" }
        require(course.startNode in 1..MAX_SECTION_NODE && course.endNode in course.startNode..MAX_SECTION_NODE) {
            "开始或结束节次无效"
        }
        require(course.weeks.isNotEmpty() && course.weeks.all { it in 1..MAX_SCHEDULE_WEEKS }) {
            "缺少有效的上课周次"
        }
        require(course.noteWeek == null || course.noteWeek in 1..MAX_SCHEDULE_WEEKS) { "备注周次无效" }
        require(course.confidence in 0f..1f) { "置信度应为 0–1" }
        val lookup = sectionByNode ?: effectiveSections.associateBy(SectionTimeSlot::node).also { sectionByNode = it }
        val start = course.startMinutes ?: lookup[course.startNode]?.startMinutes
        val end = course.endMinutes ?: lookup[course.endNode]?.endMinutes
        require((start == null || start in 0..1439) && (end == null || end in 1..1440) &&
            (start == null || end == null || end > start)
        ) { "上课时间应在同一天内，且结束时间晚于开始时间" }
        courses += course.copy(
            title = safeTitle,
            shortCode = course.shortCode.cleanField(),
            location = course.location.cleanField(),
            instructor = course.instructor.cleanField(),
            note = course.note.trim(),
            weeks = course.weeks.distinct().sorted(),
            startMinutes = start,
            endMinutes = end,
        )
    }

    fun add(exam: ImportedCalendarExam) {
        val title = exam.title.requiredField("考试名称")
        require(exam.endEpochMillis == null || exam.endEpochMillis > exam.startEpochMillis) { "考试结束时间无效" }
        exams += exam.copy(title = title, location = exam.location.cleanField(), courseTitle = exam.courseTitle.cleanField().ifEmpty { null })
    }

    fun result(): ImportedSchedulePayload {
        if (courses.isEmpty() && exams.isEmpty() && warnings.isEmpty()) {
            warnings += "没有找到课程或考试"
        }
        val lastCourseWeek = courses.maxOfOrNull { it.weeks.last() }
        if (totalWeeks != null && lastCourseWeek != null && lastCourseWeek > totalWeeks!!) {
            warnings += "课程包含第${lastCourseWeek}周，超出来源配置的总周数"
        }
        return ImportedSchedulePayload(
            sourceFormat = source,
            courses = courses.distinct(),
            tableName = tableName,
            termStartDate = termStartDate?.toString(),
            totalWeeks = listOfNotNull(totalWeeks, lastCourseWeek).maxOrNull().takeIf { totalWeeks != null },
            sectionTimes = sections,
            exams = exams.distinct(),
            warnings = warnings.toList(),
        )
    }
}
