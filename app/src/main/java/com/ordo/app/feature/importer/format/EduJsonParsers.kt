package com.ordo.app.feature.importer.format

import com.ordo.app.core.domain.SectionTimeSlot
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun readJson(raw: String): JsonElement? =
    runCatching { Json.parseToJsonElement(raw) }.getOrNull()

internal fun JsonElement?.asRecord(label: String): JsonObject =
    this as? JsonObject ?: throw IllegalArgumentException("${label}应为 JSON 对象")

internal fun JsonObject.text(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.cleanField()?.takeIf(String::isNotEmpty) }

internal fun JsonObject.number(label: String, vararg keys: String): Int = text(*keys).requiredInt(label)
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.requiredArray(key: String): JsonArray =
    array(key) ?: throw IllegalArgumentException("缺少有效的 $key 数组")

internal fun jsonWeeks(value: JsonElement?): List<Int> {
    if (value is JsonArray) {
        val weeks = value.map { (it as? JsonPrimitive)?.contentOrNull.requiredInt("周次") }
        require(weeks.isNotEmpty() && weeks.all { it in 1..MAX_SCHEDULE_WEEKS }) { "缺少有效的周次" }
        return weeks.distinct().sorted()
    }
    return weeksOrThrow((value as? JsonPrimitive)?.contentOrNull)
}

internal fun ImportRows.readMetadata(
    metadata: JsonObject,
    sectionArray: JsonArray? = null,
) {
    tableName = metadata.text("tableName", "scheduleName", "name").orEmpty()
    val date = metadata.text("termStartDate", "startSemester", "startDate")
    if (date != null) row("学期设置") {
        termStartDate = parseDateOrNull(date) ?: throw IllegalArgumentException("开学日期应为 YYYY-MM-DD")
    }
    val weeks = metadata.text("totalWeeks", "totalWeek", "maxWeek")
    if (weeks != null) row("学期设置") {
        totalWeeks = weeks.toIntOrNull()?.takeIf { it in 1..MAX_SCHEDULE_WEEKS }
            ?: throw IllegalArgumentException("总周数超出范围")
    }
    if (sectionArray != null) readSections(sectionArray)
}

internal fun ImportRows.readSections(records: List<JsonElement>) {
    val slots = mutableMapOf<Int, SectionTimeSlot>()
    records.forEachIndexed { index, element ->
        row("第${index + 1}条节次设置") {
            val record = element.asRecord("节次")
            val start = record["startMinutes"]?.let { record.number("开始分钟", "startMinutes") }
                ?: parseClockMinutes(record.text("startTime", "start"))
                ?: throw IllegalArgumentException("开始时间应为 HH:mm")
            val end = record["endMinutes"]?.let { record.number("结束分钟", "endMinutes") }
                ?: parseClockMinutes(record.text("endTime", "end"))
                ?: throw IllegalArgumentException("结束时间应为 HH:mm")
            val node = record.number("节次", "node", "section")
            val slot = SectionTimeSlot(node, start, end)
            require(validSection(slot)) { "节次或起止时间无效" }
            require(node !in slots) { "重复的第 $node 节" }
            slots[node] = slot
        }
    }
    sections = slots.values.sortedBy(SectionTimeSlot::node)
}

internal object EduJsonParsers {
    private val packedQiangZhiTime = Regex("([1-7])([0-9]{2})([0-9]{2})")
    private val packedQiangZhiClock = Regex("[0-9]{3,4}")
    private val bitmap = Regex("[01]+")

    fun zhengFang(value: JsonElement, rows: ImportRows) {
        val root = value.asRecord("正方课表")
        rows.readMetadata(root, root.array("sectionTimes"))
        rows.parse(root.requiredArray("kbList")) { item ->
            val day = requiredWeekday(item.text("xqj"))
            val weeks = weeksOrThrow(item.text("zcd"))
            requiredNodeRuns(item.text("jcs", "jc")).forEach { section ->
                rows.add(
                    ImportedCourseItem(
                        title = item.text("kcmc").requiredField("课程名称"),
                        dayOfWeek = day,
                        startNode = section.first,
                        endNode = section.last,
                        weeks = weeks,
                        shortCode = item.text("kch", "kch_id", "kcdm").orEmpty(),
                        location = item.text("cdmc", "jsmc").orEmpty(),
                        instructor = item.text("xm", "xm_js", "jsxm").orEmpty(),
                    ),
                )
            }
        }
    }

    fun wisedu(value: JsonElement, rows: ImportRows) {
        val root = value.asRecord("金智课表")
        rows.readMetadata(root, root.array("sectionTimes"))
        val records = wiseduRows(root) ?: throw IllegalArgumentException("缺少金智课表 rows 数组")
        rows.parse(records) { item ->
            val bitmapWeeks = item.text("SKZC")
            rows.add(
                ImportedCourseItem(
                    title = item.text("KCM", "KCMC").requiredField("课程名称"),
                    dayOfWeek = requiredWeekday(item.text("SKXQ")),
                    startNode = item.number("开始节数", "KSJC"),
                    endNode = item.number("结束节数", "JSJC"),
                    weeks = if (bitmapWeeks != null) weeksOrThrow(bitmapWeeks, bitmap.matches(bitmapWeeks))
                    else weeksOrThrow(item.text("ZCMC")),
                    shortCode = item.text("KCH").orEmpty(),
                    location = item.text("JASMC", "JASDM").orEmpty(),
                    instructor = item.text("SKJS", "SKJSXM").orEmpty(),
                ),
            )
        }
    }

    fun wiseduRows(root: JsonObject): JsonArray? {
        val datas = root.obj("datas")
        return datas?.obj("xskcb")?.array("rows") ?: datas?.obj("xsllsykb")?.array("rows") ?: root.array("rows")
    }

    fun qiangZhi(value: JsonElement, rows: ImportRows) {
        val records = qiangZhiRows(value) ?: throw IllegalArgumentException("缺少强智课表数组")
        (value as? JsonObject)?.let { rows.readMetadata(it, it.array("sectionTimes")) }
        rows.parse(records) { item ->
            val packed = item.text("kcsj")?.let(packedQiangZhiTime::matchEntire)
            val day = packed?.groupValues?.get(1)?.toInt() ?: requiredWeekday(item.text("xq", "xqj", "day"))
            val start = packed?.groupValues?.get(2)?.toInt() ?: item.number("开始节数", "ksjc", "startNode")
            val end = packed?.groupValues?.get(3)?.toInt() ?: item.number("结束节数", "jsjc", "endNode")
            val startClock = item.text("kssj")?.let { qiangZhiClock(it) ?: throw IllegalArgumentException("开始时间无效") }
            val endClock = item.text("jssj")?.let { qiangZhiClock(it) ?: throw IllegalArgumentException("结束时间无效") }
            rows.add(
                ImportedCourseItem(
                    title = item.text("kcmc", "kcxsmc").requiredField("课程名称"),
                    dayOfWeek = day,
                    startNode = start,
                    endNode = end,
                    weeks = weeksOrThrow(item.text("kkzc", "zc", "zcd", "week")),
                    shortCode = item.text("kch", "kcdm").orEmpty(),
                    location = item.text("jsmc", "jxcdmc", "room").orEmpty(),
                    instructor = item.text("jsxm", "xm", "teacher").orEmpty(),
                    startMinutes = startClock,
                    endMinutes = endClock,
                ),
            )
        }
    }

    fun qiangZhiRows(value: JsonElement): JsonArray? = value as? JsonArray ?: (value as? JsonObject)?.let {
        it.array("data") ?: it.array("result") ?: it.array("kbList") ?: it.array("rows") ?: it.array("list")
    }

    private fun qiangZhiClock(raw: String): Int? {
        val clock = raw.normalizedWidth()
        return if (packedQiangZhiClock.matches(clock)) {
            parseClockMinutes(clock.dropLast(2) + ":" + clock.takeLast(2))
        } else parseClockMinutes(clock)
    }

    fun urp(value: JsonElement, rows: ImportRows) {
        val root = value.asRecord("URP 课表")
        rows.readMetadata(root, root.array("sectionTimes"))
        val dates = root.array("dateList") ?: root.obj("data")?.array("dateList")
            ?: throw IllegalArgumentException("缺少 URP dateList 数组")
        dates.forEachIndexed { dateIndex, date ->
            rows.row("URP 第${dateIndex + 1}项") {
                val record = date.asRecord("日期")
                record.requiredArray("selectCourseList").forEachIndexed { courseIndex, course ->
                    rows.row("URP 第${dateIndex + 1}项第${courseIndex + 1}门课") {
                        val item = course.asRecord("课程")
                        val title = item.text("courseName").requiredField("课程名称")
                        item.requiredArray("timeAndPlaceList").forEachIndexed { timeIndex, time ->
                            rows.row("$title 第${timeIndex + 1}个时段") {
                                val slot = time.asRecord("上课时段")
                                val start = slot.number("开始节次", "classSessions")
                                val bits = slot.text("classWeek")
                                rows.add(
                                    ImportedCourseItem(
                                        title = title,
                                        dayOfWeek = requiredWeekday(slot.text("classDay") ?: record.text("classDay")),
                                        startNode = start,
                                        endNode = endNode(start, slot.number("连续节数", "continuingSession")),
                                        weeks = if (bits != null) weeksOrThrow(bits, bitmap.matches(bits))
                                        else weeksOrThrow(slot.text("weekDescription")),
                                        shortCode = item.text("courseNumber", "courseCode").orEmpty(),
                                        location = slot.text("teachingBuildingName").orEmpty() + slot.text("classroomName").orEmpty(),
                                        instructor = slot.text("attendClassTeacher") ?: item.text("attendClassTeacher").orEmpty(),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun normalized(value: JsonElement, rows: ImportRows) {
        val root = value as? JsonObject
        if (root != null) {
            val timer = root.obj("timer") ?: root.obj("scheduleTimer")
            val metadata = if (timer == null) root else JsonObject(timer + root)
            rows.readMetadata(metadata, metadata.array("sectionTimes") ?: metadata.array("sections"))
        }
        val records = value as? JsonArray ?: root?.array("courses") ?: root?.array("courseInfos")
            ?: JsonArray(emptyList()).takeIf { root?.array("exams") != null && !root.containsKey("courses") && !root.containsKey("courseInfos") }
            ?: throw IllegalArgumentException("缺少标准课程数组")
        rows.parse(records) { item ->
            val sections = normalizedSections(item)
            val weeks = jsonWeeks(item["weeks"] ?: item["weekExpr"])
            val annotationWeek = item.text("noteWeek")?.requiredInt("备注周次")
            val confidence = item["confidence"]?.takeUnless { it == JsonNull }?.let {
                item.text("confidence")?.toFloatOrNull() ?: throw IllegalArgumentException("置信度应为数字")
            } ?: 1f
            val customStart = item.text("startMinutes")?.requiredInt("开始分钟")
            val customEnd = item.text("endMinutes")?.requiredInt("结束分钟")
            require(sections.size == 1 || customStart == null && customEnd == null) {
                "非连续节次需要分别提供各时段的时间"
            }
            for (slot in sections) {
                rows.add(
                    ImportedCourseItem(
                        title = item.text("title", "name", "courseName").requiredField("课程名称"),
                        dayOfWeek = requiredWeekday(item.text("dayOfWeek", "day")),
                        startNode = slot.first,
                        endNode = slot.last,
                        weeks = weeks,
                        shortCode = item.text("shortCode", "courseCode").orEmpty(),
                        location = item.text("location", "position", "room").orEmpty(),
                        instructor = item.text("instructor", "teacher").orEmpty(),
                        note = item.text("note").orEmpty(),
                        confidence = confidence,
                        startMinutes = customStart,
                        endMinutes = customEnd,
                        noteWeek = annotationWeek,
                    ),
                )
            }
        }
        root?.array("exams")?.forEachIndexed { index, value ->
            rows.row("第${index + 1}条考试") {
                val item = value.asRecord("考试")
                val from = item.text("startEpochMillis")?.toLongOrNull() ?: throw IllegalArgumentException("考试开始时间无效")
                val to = item.text("endEpochMillis")?.let {
                    it.toLongOrNull() ?: throw IllegalArgumentException("考试结束时间无效")
                }
                rows.add(
                    ImportedCalendarExam(
                        title = item.text("title").requiredField("考试名称"),
                        startEpochMillis = from,
                        endEpochMillis = to,
                        courseTitle = item.text("courseTitle"),
                        location = item.text("location").orEmpty(),
                    ),
                )
            }
        }
    }

    private fun normalizedSections(item: JsonObject): List<IntRange> {
        val sectionList = item.array("sections")
        if (sectionList != null) {
            val nodes = sectionList.map {
                if (it is JsonObject) it.number("节次", "section", "node")
                else (it as? JsonPrimitive)?.contentOrNull.requiredInt("节次")
            }
            require(nodes.isNotEmpty() && nodes.all { it in 1..MAX_SECTION_NODE }) { "缺少有效节次" }
            return continuousRuns(nodes)
        }
        val start = item.number("开始节次", "startNode")
        return listOf(start..item.number("结束节次", "endNode"))
    }

    private fun ImportRows.parse(records: JsonArray, add: (JsonObject) -> Unit) {
        records.forEachIndexed { index, record ->
            row("第${index + 1}条课程") { add(record.asRecord("课程")) }
        }
    }
}
