package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.defaultUniversitySections
import com.ordo.app.core.domain.monday
import com.ordo.app.core.domain.weekNumber
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

object IcsCalendarCodec {
    private val teacherLine = Regex("^\\s*(?:教师|老师|授课教师|TEACHER|INSTRUCTOR)\\s*[:：]\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val examTitle = Regex("(?:期中考试|期末考试|补考|考试)$|\\b(?:exam|examination)\\b", RegexOption.IGNORE_CASE)

    internal fun parse(raw: String, rows: ImportRows, targetZone: ZoneId) {
        val calendar = readIcs(raw)
        rows.tableName = calendar.properties.field("X-WR-CALNAME").orEmpty()
        calendar.properties.field("X-ORDO-TERM-START")?.let { date ->
            rows.row("日历学期设置") {
                rows.termStartDate = parseDateOrNull(date) ?: throw IllegalArgumentException("开学日期应为 YYYY-MM-DD")
            }
        }
        val zones = calendar.fixedZones
        var floatingZone = targetZone
        calendar.properties.field("X-WR-TIMEZONE")?.let { zone ->
            rows.row("日历时区") { floatingZone = resolveIcsZone(zone, zones) }
        }
        val term = rows.effectiveTerm
        val windowStart = term.monday().atStartOfDay(targetZone).toInstant()
        val windowEnd = term.monday().plusWeeks(MAX_SCHEDULE_WEEKS.toLong()).atStartOfDay(targetZone).toInstant()
        val unboundedEnd = term.monday().plusWeeks(20).atStartOfDay(targetZone).toInstant()
        val sections = rows.effectiveSections.ifEmpty(::defaultUniversitySections).sortedBy(SectionTimeSlot::node)
        val courses = linkedMapOf<ImportedCourseItem, MutableSet<Int>>()

        val masters = calendar.events.filter { it.firstProperty("RECURRENCE-ID") == null }
            .mapNotNull { event -> event.field("UID")?.let { it to event } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, versions) -> versions.maxByOrNull(::sequence)!! }
        val exceptions = linkedMapOf<Pair<String, Instant>, List<IcsProperty>>()
        calendar.events.forEachIndexed { index, event ->
            val recurrence = event.firstProperty("RECURRENCE-ID") ?: return@forEachIndexed
            rows.row("日历第${index + 1}条改期") {
                val uid = event.field("UID").requiredField("事件 UID")
                require(recurrence.parameters["RANGE"] == null) { "无法处理影响后续全部日期的改期规则" }
                val master = masters[uid]
                val masterZone = master?.firstProperty("DTSTART")?.let { readIcsTime(it, floatingZone, zones).value.zone }
                    ?: floatingZone
                val original = readIcsTime(recurrence, masterZone, zones).value.toInstant()
                val key = uid to original
                val current = exceptions[key]
                if (current == null || sequence(event) >= sequence(current)) exceptions[key] = event
            }
        }
        val excludedByUid = exceptions.keys.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        calendar.events.forEachIndexed { index, properties ->
            if (properties.firstProperty("RECURRENCE-ID") != null || isCancelled(properties)) return@forEachIndexed
            val uid = properties.field("UID")
            if (uid != null && masters[uid] !== properties) return@forEachIndexed
            val label = "日历第${index + 1}条事件"
            rows.row(label) {
                val event = eventData(properties, floatingZone, zones)
                val rule = properties.firstProperty("RRULE")
                if (rule != null && !rule.value.contains(Regex("(?:^|;)(?:COUNT|UNTIL)=", RegexOption.IGNORE_CASE))) {
                    rows.warnings += "$label：重复事件没有结束日期，已按开学后 20 周截取"
                }
                val excluded = excludedByUid[uid].orEmpty()
                val occurrences = IcsRecurrence.expand(event.start, properties, zones, windowStart, windowEnd, unboundedEnd)
                    .filter { it.from.value.toInstant() !in excluded }
                addOccurrences(event, occurrences, rows, courses, targetZone, term, sections, label)
            }
        }
        for ((key, change) in exceptions) {
            if (isCancelled(change)) continue
            val label = "日历改期事件"
            rows.row(label) {
                val master = masters[key.first]?.let { eventData(it, floatingZone, zones) }
                val event = eventData(change, floatingZone, zones, master)
                addOccurrences(event, listOf(IcsOccurrence(event.start)), rows, courses, targetZone, term, sections, label)
            }
        }
        courses.forEach { (course, weeks) ->
            rows.row(course.title) { rows.add(course.copy(weeks = weeks.sorted())) }
        }
    }

    private data class EventData(
        val properties: List<IcsProperty>,
        val start: IcsTime,
        val duration: IcsDuration?,
        val exam: Boolean,
        val title: String,
        val location: String,
    )

    private fun sequence(properties: List<IcsProperty>): Int = properties.field("SEQUENCE")?.toIntOrNull() ?: 0
    private fun isCancelled(properties: List<IcsProperty>): Boolean = properties.field("STATUS").equals("CANCELLED", true)

    private fun eventData(
        input: List<IcsProperty>,
        floatingZone: ZoneId,
        zones: Map<String, ZoneOffset>,
        parent: EventData? = null,
    ): EventData {
        val properties = input + parent?.properties.orEmpty()
        val title = properties.field("SUMMARY").requiredField("日历事件名称")
        val start = input.firstProperty("DTSTART")?.let { readIcsTime(it, floatingZone, zones) }
            ?: throw IllegalArgumentException("缺少 DTSTART")
        val end = input.firstProperty("DTEND")
        val duration = input.field("DURATION")
        require(end == null || duration == null) { "DTEND 与 DURATION 不能同时存在" }
        val length = when {
            end != null -> {
                val endTime = readIcsTime(end, start.value.zone, zones)
                require(start.isDate == endTime.isDate) { "DTSTART 与 DTEND 类型不一致" }
                exactDuration(start, endTime)
            }
            duration != null -> readIcsDuration(duration)
            parent?.duration != null -> parent.duration
            start.isDate -> IcsDuration(days = 1)
            else -> null
        }
        val kind = properties.field("X-ORDO-KIND")?.uppercase(Locale.ROOT)
        val categories = properties.filter { it.name == "CATEGORIES" }.flatMap { it.value.split(',') }
            .map { it.trim().uppercase(Locale.ROOT) }
        val exam = kind == "EXAM" || kind != "COURSE" && (
            categories.any { it in setOf("EXAM", "EXAMINATION", "考试") } || examTitle.containsMatchIn(title)
        )
        return EventData(properties, start, length, exam, title, properties.field("LOCATION").orEmpty())
    }

    private fun exactDuration(start: IcsTime, end: IcsTime): IcsDuration {
        require(end.value.toInstant() > start.value.toInstant()) { "日历结束时间应晚于开始时间" }
        return if (start.isDate) IcsDuration(days = ChronoUnit.DAYS.between(start.value.toLocalDate(), end.value.toLocalDate()))
        else IcsDuration(exact = Duration.between(start.value, end.value))
    }

    private fun addOccurrences(
        event: EventData,
        occurrences: List<IcsOccurrence>,
        rows: ImportRows,
        courses: MutableMap<ImportedCourseItem, MutableSet<Int>>,
        zone: ZoneId,
        term: LocalDate,
        sections: List<SectionTimeSlot>,
        label: String,
    ) {
        if (occurrences.isEmpty()) return
        if (event.exam) {
            for (occurrence in occurrences) {
                val from = occurrence.from.value
                val to = (occurrence.duration ?: event.duration)?.end(from)
                rows.add(
                    ImportedCalendarExam(
                        title = event.title,
                        startEpochMillis = from.toInstant().toEpochMilli(),
                        endEpochMillis = to?.toInstant()?.toEpochMilli(),
                        courseTitle = event.properties.field("X-ORDO-COURSE"),
                        location = event.location,
                    ),
                )
            }
            return
        }
        require(!event.start.isDate) { "全天日历事件缺少课程节次所需的时间" }
        val properties = event.properties
        val description = properties.field("DESCRIPTION").orEmpty()
        val teacher = teacherLine.matchEntire(description.substringBefore('\n'))
        val instructor = properties.field("X-ORDO-INSTRUCTOR") ?: teacher?.groupValues?.get(1).orEmpty()
        val note = properties.field("X-ORDO-NOTE") ?: if (teacher == null) description else description.substringAfter('\n', "")
        val noteWeek = properties.field("X-ORDO-NOTE-WEEK")?.requiredInt("备注周次")
        val startNode = properties.field("X-ORDO-START-NODE")?.requiredInt("开始节次")
        val endNode = properties.field("X-ORDO-END-NODE")?.requiredInt("结束节次")
        val confidence = properties.field("X-ORDO-CONFIDENCE")?.let {
            it.toFloatOrNull() ?: throw IllegalArgumentException("置信度应为数字")
        } ?: 1f
        var withinTerm = false
        for (instance in occurrences) {
            val from = instance.from.value.withZoneSameInstant(zone)
            val date = from.toLocalDate()
            val week = weekNumber(term, date)
            if (week !in 1..MAX_SCHEDULE_WEEKS) continue
            withinTerm = true
            rows.row(label) {
                val to = (instance.duration ?: event.duration)?.end(instance.from.value)?.withZoneSameInstant(zone)
                    ?: throw IllegalArgumentException("课程缺少 DTEND 或 DURATION")
                val startMinute = from.hour * 60 + from.minute
                val endMinute = when {
                    to.toLocalDate() == date -> to.hour * 60 + to.minute
                    to.toLocalDate() == date.plusDays(1) && to.toLocalTime() == java.time.LocalTime.MIDNIGHT -> 1440
                    else -> throw IllegalArgumentException("跨天事件不能对应单日课程")
                }
                require(endMinute > startMinute) { "上课结束时间应晚于开始时间" }
                val first = startNode ?: sections.minBy { abs(it.startMinutes - startMinute) }.node
                val last = endNode ?: sections.filter { it.node >= first }.minByOrNull { abs(it.endMinutes - endMinute) }?.node
                    ?: first
                val item = ImportedCourseItem(
                    title = event.title,
                    dayOfWeek = date.dayOfWeek.value,
                    startNode = first,
                    endNode = last,
                    weeks = emptyList(),
                    shortCode = properties.field("X-ORDO-CODE").orEmpty(),
                    location = event.location,
                    instructor = instructor,
                    note = note,
                    startMinutes = startMinute,
                    endMinutes = endMinute,
                    confidence = confidence,
                    noteWeek = noteWeek,
                )
                courses.getOrPut(item, ::mutableSetOf).add(week)
            }
        }
        require(withinTerm) { "课程日期超出当前导入学期范围" }
    }

    fun export(
        courses: List<ImportedCourseItem>,
        exams: List<ImportedCalendarExam>,
        termStartDate: LocalDate,
        sectionTimes: List<SectionTimeSlot>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val sections = sectionTimes.ifEmpty(::defaultUniversitySections).associateBy(SectionTimeSlot::node)
        val monday = termStartDate.monday()
        val generated = utc(Instant.now())
        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//ORDO//University Schedule//EN",
            "CALSCALE:GREGORIAN",
            "X-WR-CALNAME:ORDO",
            "X-WR-TIMEZONE:${escapeIcsText(zoneId.id)}",
            "X-ORDO-TERM-START:$termStartDate",
        )
        for ((index, course) in courses.withIndex()) {
            val title = course.title.requiredField("课程名称")
            require(course.dayOfWeek in 1..7 && course.weeks.isNotEmpty() && course.weeks.all { it in 1..MAX_SCHEDULE_WEEKS }) {
                "$title 的星期或周次无效"
            }
            val start = course.startMinutes ?: sections[course.startNode]?.startMinutes
                ?: throw IllegalArgumentException("$title 缺少开始时间")
            val end = course.endMinutes ?: sections[course.endNode]?.endMinutes
                ?: throw IllegalArgumentException("$title 缺少结束时间")
            require(start in 0..1439 && end in start + 1..1440) { "$title 的上课时间无效" }
            val occurrences = course.weeks.distinct().sorted().map { week ->
                val day = monday.plusWeeks((week - 1).toLong()).plusDays((course.dayOfWeek - 1).toLong())
                val from = localMinute(day, start, zoneId).withZoneSameInstant(ZoneOffset.UTC)
                val to = localMinute(day, end, zoneId).withZoneSameInstant(ZoneOffset.UTC)
                require(to > from) { "$title 在 $day 的上课时间无效" }
                from to to
            }
            val groups = occurrences.groupBy { (from, to) ->
                Triple(from.dayOfWeek, from.toLocalTime(), Duration.between(from, to))
            }
            for ((groupIndex, instances) in groups.values.withIndex()) {
                val (from, to) = instances.first()
                lines += "BEGIN:VEVENT"
                lines += "UID:${uid("course|$termStartDate|$index|$groupIndex|$title|$from")}"
                lines += "DTSTAMP:$generated"
                lines += "DTSTART:${utc(from.toInstant())}"
                lines += "DTEND:${utc(to.toInstant())}"
                lines += "SUMMARY:${escapeIcsText(title)}"
                lines += "X-ORDO-KIND:COURSE"
                lines += "X-ORDO-START-NODE:${course.startNode}"
                lines += "X-ORDO-END-NODE:${course.endNode}"
                course.noteWeek?.let { lines += "X-ORDO-NOTE-WEEK:$it" }
                if (course.confidence != 1f) lines += "X-ORDO-CONFIDENCE:${course.confidence}"
                lines.textProperty("X-ORDO-CODE", course.shortCode)
                lines.textProperty("X-ORDO-INSTRUCTOR", course.instructor, includeEmpty = true)
                lines.textProperty("X-ORDO-NOTE", course.note, includeEmpty = true)
                lines.textProperty("LOCATION", course.location)
                val description = listOfNotNull(
                    course.instructor.takeIf(String::isNotBlank)?.let { "教师：$it" },
                    course.note.takeIf(String::isNotBlank),
                ).joinToString("\n")
                lines.textProperty("DESCRIPTION", description)
                if (instances.size > 1) {
                    val interval = instances.zipWithNext { a, b ->
                        ChronoUnit.WEEKS.between(a.first.toLocalDate(), b.first.toLocalDate())
                    }.distinct().singleOrNull()
                    if (interval == 1L || interval == 2L) {
                        lines += "RRULE:FREQ=WEEKLY;INTERVAL=$interval;COUNT=${instances.size}"
                    } else {
                        lines += instances.drop(1).joinToString(",", "RDATE:") { utc(it.first.toInstant()) }
                    }
                }
                lines += "END:VEVENT"
            }
        }
        for ((index, exam) in exams.withIndex()) {
            val title = exam.title.requiredField("考试名称")
            require(exam.endEpochMillis == null || exam.endEpochMillis > exam.startEpochMillis) { "$title 的结束时间无效" }
            lines += "BEGIN:VEVENT"
            lines += "UID:${uid("exam|$index|$title|${exam.startEpochMillis}")}"
            lines += "DTSTAMP:$generated"
            lines += "DTSTART:${utc(Instant.ofEpochMilli(exam.startEpochMillis))}"
            exam.endEpochMillis?.let { lines += "DTEND:${utc(Instant.ofEpochMilli(it))}" }
            lines += "SUMMARY:${escapeIcsText(title)}"
            lines += "CATEGORIES:EXAM"
            lines += "X-ORDO-KIND:EXAM"
            lines.textProperty("LOCATION", exam.location)
            lines.textProperty("X-ORDO-COURSE", exam.courseTitle.orEmpty())
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        return lines.joinToString("\r\n", postfix = "\r\n", transform = ::foldIcsLine)
    }

    private fun localMinute(day: LocalDate, minute: Int, zone: ZoneId): ZonedDateTime =
        day.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone)

    private fun utc(instant: Instant): String = icsClockFormat.format(instant.atZone(ZoneOffset.UTC)) + "Z"

    private fun uid(key: String): String = "${UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8))}@ordo"

    private fun MutableList<String>.textProperty(name: String, value: String, includeEmpty: Boolean = false) {
        if (includeEmpty || value.isNotEmpty()) add("$name:${escapeIcsText(value)}")
    }
}
