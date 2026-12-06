package com.ordo.app.feature.importer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.monday
import com.ordo.app.core.domain.weekNumber
import com.ordo.app.core.domain.weekdays
import com.ordo.app.feature.importer.format.ConflictResolver
import com.ordo.app.feature.importer.format.ImportedCourseItem
import com.ordo.app.feature.importer.format.ImportedSchedulePayload
import com.ordo.app.feature.importer.format.MAX_SCHEDULE_WEEKS
import com.ordo.app.feature.importer.format.MAX_SECTION_NODE
import com.ordo.app.feature.importer.format.WeekExpressionParser
import com.ordo.app.feature.importer.format.parseClockMinutes
import com.ordo.app.feature.importer.format.parseDateOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

private data class ReviewCourse(val id: Int, val course: ImportedCourseItem, val selected: Boolean = true)

@Composable
internal fun ImportReview(
    payload: ImportedSchedulePayload,
    existing: List<ImportedCourseItem>,
    currentTerm: LocalDate,
    sections: List<SectionTimeSlot>,
    alertColor: Color,
    writing: Boolean,
    onBack: () -> Unit,
    onSubmit: (ImportedSchedulePayload) -> Unit,
    modifier: Modifier = Modifier,
) {
    var rows by remember(payload) { mutableStateOf(payload.courses.mapIndexed { index, course -> ReviewCourse(index, course) }) }
    var examsOff by remember(payload) { mutableStateOf(emptySet<Int>()) }
    var acknowledged by remember(payload) { mutableStateOf(emptyMap<Int, Set<String>>()) }
    var editing by remember(payload) { mutableStateOf<Int?>(null) }
    var expandedWarnings by remember(payload) { mutableStateOf(false) }
    var editingSchoolTiming by remember(payload) { mutableStateOf(false) }
    var importedMonday by remember(payload) { mutableStateOf(parseDateOrNull(payload.termStartDate)) }
    var sectionOverrides by remember(payload) { mutableStateOf(payload.sectionTimes) }
    val targetTerm = importedMonday ?: currentTerm
    val reviewSections = remember(sections, sectionOverrides) { mergeReviewSections(sections, sectionOverrides) }
    val validSections = remember(reviewSections) { validReviewSections(reviewSections) }
    val fixedExisting = remember(existing, targetTerm, currentTerm, sections, reviewSections) {
        val updated = existing.map { it.followReviewSections(sections, reviewSections) }
        existingForImportTerm(updated, currentTerm, targetTerm, reviewSections)
    }
    val selected = rows.filter { it.selected }
    val alerts = remember(selected, fixedExisting, reviewSections) {
        val conflicts = ConflictResolver.conflicts(selected.map { it.course }, fixedExisting, reviewSections)
        selected.mapIndexedNotNull { index, entry -> conflicts[index]?.toSet()?.let { entry.id to it } }.toMap()
    }
    val pending = selected.count { row ->
        row.course.confidence < 0.85f || alerts[row.id]?.let { it != acknowledged[row.id] } == true
    }
    val examCount = payload.exams.size - examsOff.size

    fun update(id: Int, course: ImportedCourseItem) {
        rows = rows.map { if (it.id == id) it.copy(course = course) else it }
        acknowledged = acknowledged - id
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, enabled = !writing) { Text("返回") }
            Column(Modifier.weight(1f)) {
                if (payload.tableName.isNotBlank()) {
                    Text(payload.tableName, color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                }
                ImportMessage("已选 ${selected.size} 项课程${if (examCount > 0) " · $examCount 项考试" else ""}")
            }
            if (pending > 0) ImportMessage("$pending 项待核对", alertColor)
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (payload.xiAnCampus) item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    ImportMessage(listOfNotNull(payload.campusTermCode, importedMonday?.let { "第 1 周周一 · $it" })
                        .joinToString(" · ").ifBlank { "西安工商学院教务" })
                    if (importedMonday == null) ImportMessage("请填写本学期第 1 周的周一日期", alertColor)
                    if (sectionOverrides.isEmpty()) ImportMessage("当前使用应用中的作息时间，可按校方时间表调整。")
                    TextButton(onClick = { editingSchoolTiming = true }, enabled = !writing) { Text("学期与作息") }
                }
            }
            if (!validSections) item { ImportMessage("作息表有重叠或无效时间", alertColor) }
            if (payload.warnings.isNotEmpty() || importedMonday != null || sectionOverrides.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val details = listOfNotNull(
                        importedMonday?.takeUnless { payload.xiAnCampus }?.let { "开学周 · $it" },
                        payload.totalWeeks?.let { "$it 周" },
                        sectionOverrides.takeIf { it.isNotEmpty() }?.let { "${it.size} 节作息时间" },
                    )
                    if (details.isNotEmpty()) ImportMessage(details.joinToString("  ·  "))
                    payload.warnings.take(if (expandedWarnings) 80 else 3).forEach { ImportMessage(it, alertColor) }
                    if (payload.warnings.size > 3) TextButton(onClick = { expandedWarnings = !expandedWarnings }) {
                        Text(if (expandedWarnings) "收起解析提示" else "查看 ${payload.warnings.size} 条解析提示")
                    }
                }
            }
            items(rows, key = { "course-${it.id}" }) { row ->
                val overlap = alerts[row.id].orEmpty()
                val lowConfidence = row.course.confidence < 0.85f
                val unresolved = overlap.isNotEmpty() && acknowledged[row.id] != overlap
                val alternative = remember(row, overlap, selected, fixedExisting, reviewSections) {
                    if (row.selected && unresolved) nextFreeSlot(row.course, reviewSections,
                        fixedExisting + selected.filter { it.id != row.id }.map { it.course }) else null
                }
                val color = if (row.selected && (lowConfidence || overlap.isNotEmpty())) alertColor else MaterialTheme.colorScheme.outlineVariant
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, importCardShape)
                        .border(1.dp, color, importCardShape).padding(end = 12.dp, bottom = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = row.selected, enabled = !writing,
                            modifier = Modifier.semantics { contentDescription = "选择${row.course.title}" },
                            onCheckedChange = { checked ->
                                rows = rows.map { if (it.id == row.id) it.copy(selected = checked) else it }
                                acknowledged = acknowledged - row.id
                            },
                        )
                        Column(Modifier.weight(1f).padding(top = 9.dp, bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(row.course.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            ImportMessage(formatMeeting(row.course, reviewSections))
                            val place = listOf(row.course.location, row.course.instructor).filter(String::isNotBlank)
                            if (place.isNotEmpty()) ImportMessage(place.joinToString(" · "))
                        }
                        TextButton(onClick = { editing = row.id }, enabled = !writing) {
                            Text(if (row.selected && (lowConfidence || unresolved)) "修正" else "编辑")
                        }
                    }
                    if (row.selected && (lowConfidence || overlap.isNotEmpty())) {
                        Column(Modifier.padding(start = 48.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            if (lowConfidence) ImportMessage("识别置信度 ${(row.course.confidence * 100f).roundToInt()}%", alertColor)
                            if (overlap.isNotEmpty()) ImportMessage(
                                (if (unresolved) "时间重叠 · " else "已确认重叠 · ") + overlap.take(4).joinToString("、"), alertColor,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (alternative != null) TextButton(
                                    onClick = { update(row.id, alternative) }, enabled = !writing,
                                ) { Text("移到 ${nodeLabel(alternative.startNode, alternative.endNode)}") }
                                if (lowConfidence || unresolved) TextButton(
                                    onClick = {
                                        if (lowConfidence) update(row.id, row.course.copy(confidence = 1f))
                                        if (unresolved) acknowledged = acknowledged + (row.id to overlap)
                                    }, enabled = !writing,
                                ) { Text(if (unresolved) "保留此时段" else "确认识别") }
                            }
                        }
                    }
                }
            }
            items(payload.exams.withIndex().toList(), key = { "exam-${it.index}" }) { (index, exam) ->
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, importCardShape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, importCardShape).padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(index !in examsOff, enabled = !writing,
                        modifier = Modifier.semantics { contentDescription = "选择考试${exam.title}" },
                        onCheckedChange = { checked -> examsOff = if (checked) examsOff - index else examsOff + index })
                    Column(Modifier.padding(vertical = 12.dp)) {
                        Text(exam.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                        val start = Instant.ofEpochMilli(exam.startEpochMillis).atZone(ZoneId.systemDefault())
                        ImportMessage(listOf("考试", start.format(examTime), exam.location).filter(String::isNotBlank).joinToString(" · "))
                    }
                }
            }
        }
        Button(
            onClick = {
                onSubmit(payload.copy(
                    courses = selected.map { it.course },
                    exams = payload.exams.filterIndexed { index, _ -> index !in examsOff },
                    termStartDate = importedMonday?.toString(),
                    sectionTimes = sectionOverrides,
                ))
            },
            enabled = pending == 0 && selected.size + examCount > 0 && !writing && validSections &&
                (!payload.xiAnCampus || importedMonday != null),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (writing) "正在写入课表" else "写入课表 · ${selected.size + examCount} 项") }
    }
    if (editingSchoolTiming) XiAnImportTiming(importedMonday, reviewSections, onDismiss = { editingSchoolTiming = false }) { monday, table ->
        val previousByNode = reviewSections.associateBy(SectionTimeSlot::node)
        val changes = table.filter { previousByNode[it.node] != it }
        if (changes.isNotEmpty()) {
            rows = rows.map { it.copy(course = it.course.followReviewSections(reviewSections, table)) }
            sectionOverrides = mergeReviewSections(sectionOverrides, changes)
        }
        if (changes.isNotEmpty() || importedMonday != monday) acknowledged = emptyMap()
        importedMonday = monday
        editingSchoolTiming = false
    }
    val editCourse = rows.firstOrNull { it.id == editing }
    if (editCourse != null) Dialog(onDismissRequest = { editing = null }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 680.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(24.dp))
                .padding(17.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("修正课程", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { editing = null }) { Text("取消") }
            }
            CourseEntryForm(editCourse.course, reviewSections, weekNumber(targetTerm, LocalDate.now()), "保存修改",
                Modifier.verticalScroll(rememberScrollState())) { course ->
                update(editCourse.id, course)
                editing = null
            }
        }
    }
}

private val examTime: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm")

internal fun existingForImportTerm(
    existing: List<ImportedCourseItem>, currentTerm: LocalDate, targetTerm: LocalDate, sections: List<SectionTimeSlot>,
): List<ImportedCourseItem> {
    val offset = ChronoUnit.WEEKS.between(targetTerm.monday(), currentTerm.monday()).toInt()
    val lookup = sections.associateBy { it.node }
    return existing.mapNotNull { course ->
        val weeks = course.weeks.mapNotNull { (it + offset).takeIf { week -> week in 1..MAX_SCHEDULE_WEEKS } }
        if (weeks.isEmpty()) null else course.copy(
            weeks = weeks,
            startMinutes = course.startMinutes ?: lookup[course.startNode]?.startMinutes,
            endMinutes = course.endMinutes ?: lookup[course.endNode]?.endMinutes,
        )
    }
}

private fun nextFreeSlot(
    course: ImportedCourseItem,
    sections: List<SectionTimeSlot>,
    against: List<ImportedCourseItem>,
): ImportedCourseItem? {
    val lookup = sections.associateBy { it.node }
    if (course.startMinutes != null && course.startMinutes != lookup[course.startNode]?.startMinutes ||
        course.endMinutes != null && course.endMinutes != lookup[course.endNode]?.endMinutes) return null
    val length = course.endNode - course.startNode
    return sections.sortedWith(compareBy({ abs(it.node - course.startNode) }, { it.node < course.startNode }, { it.node }))
        .firstNotNullOfOrNull { start ->
            val end = lookup[start.node + length] ?: return@firstNotNullOfOrNull null
            if (start.node == course.startNode || end.endMinutes <= start.startMinutes ||
                (start.node..end.node).any { it !in lookup }) return@firstNotNullOfOrNull null
            val candidate = course.copy(startNode = start.node, endNode = end.node,
                startMinutes = start.startMinutes, endMinutes = end.endMinutes)
            candidate.takeIf { ConflictResolver.conflicts(listOf(it), against, sections).isEmpty() }
        }
}

private fun nodeLabel(first: Int, last: Int): String = if (first == last) "第${first}节" else "第${first}–${last}节"

private fun formatMeeting(course: ImportedCourseItem, sections: List<SectionTimeSlot>): String {
    val start = course.startMinutes ?: sections.firstOrNull { it.node == course.startNode }?.startMinutes
    val end = course.endMinutes ?: sections.firstOrNull { it.node == course.endNode }?.endMinutes
    val hours = if (start != null && end != null) "${minutesLabel(start)}–${minutesLabel(end)}" else ""
    return listOf("周${weekdays.getOrNull(course.dayOfWeek - 1).orEmpty()}", nodeLabel(course.startNode, course.endNode),
        hours, WeekExpressionParser.format(course.weeks)).filter(String::isNotBlank).joinToString(" · ")
}

@Composable
internal fun CourseEntryForm(
    initial: ImportedCourseItem,
    fixedSections: List<SectionTimeSlot>,
    todayWeek: Int,
    submitLabel: String,
    modifier: Modifier = Modifier,
    onSubmit: (ImportedCourseItem) -> Unit,
) {
    val lookup = remember(fixedSections) { fixedSections.associateBy { it.node } }
    var title by remember(initial) { mutableStateOf(initial.title) }
    var shortCode by remember(initial) { mutableStateOf(initial.shortCode) }
    var location by remember(initial) { mutableStateOf(initial.location) }
    var instructor by remember(initial) { mutableStateOf(initial.instructor) }
    var day by remember(initial) { mutableStateOf(initial.dayOfWeek) }
    var from by remember(initial) { mutableStateOf(initial.startNode.toString()) }
    var until by remember(initial) { mutableStateOf(initial.endNode.toString()) }
    var weeks by remember(initial) { mutableStateOf(WeekExpressionParser.format(initial.weeks)) }
    var custom by remember(initial, lookup) { mutableStateOf(
        initial.startMinutes?.let { it != lookup[initial.startNode]?.startMinutes } == true ||
            initial.endMinutes?.let { it != lookup[initial.endNode]?.endMinutes } == true,
    ) }
    var clockStart by remember(initial) { mutableStateOf(initial.startMinutes?.let(::minutesLabel).orEmpty()) }
    var clockEnd by remember(initial) { mutableStateOf(initial.endMinutes?.let(::minutesLabel).orEmpty()) }
    var note by remember(initial) { mutableStateOf(initial.note) }
    var noteWeek by remember(initial) { mutableStateOf(initial.noteWeek) }
    var error by remember(initial) { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EntryField(title, { title = it }, "课程名称", limit = 200)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EntryField(location, { location = it }, "教室", Modifier.weight(1f))
            EntryField(instructor, { instructor = it }, "教师", Modifier.weight(1f))
        }
        EntryField(shortCode, { shortCode = it }, "课程代码（选填）", limit = 80)
        Text("上课星期", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            weekdays.forEachIndexed { index, label ->
                FilterChip(selected = day == index + 1, onClick = { day = index + 1 }, label = { Text("周$label") })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EntryField(from, {
                if (it.all(Char::isDigit)) { from = it; clockStart = ""; clockEnd = ""; custom = false }
            }, "开始节次", Modifier.weight(1f), limit = 2, keyboard = KeyboardType.Number)
            EntryField(until, {
                if (it.all(Char::isDigit)) { until = it; clockStart = ""; clockEnd = ""; custom = false }
            }, "结束节次", Modifier.weight(1f), limit = 2, keyboard = KeyboardType.Number)
        }
        val sectionStart = lookup[from.toIntOrNull()]?.startMinutes
        val sectionEnd = lookup[until.toIntOrNull()]?.endMinutes
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (sectionStart != null && sectionEnd != null) ImportMessage("作息时间 ${minutesLabel(sectionStart)}–${minutesLabel(sectionEnd)}")
            }
            FilterChip(
                selected = custom,
                onClick = {
                    custom = !custom
                    if (custom) {
                        if (clockStart.isBlank()) clockStart = sectionStart?.let(::minutesLabel).orEmpty()
                        if (clockEnd.isBlank()) clockEnd = sectionEnd?.let(::minutesLabel).orEmpty()
                    }
                },
                label = { Text("自定义时间") },
            )
        }
        if (custom) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EntryField(clockStart, { clockStart = it }, "开始 HH:mm", Modifier.weight(1f), limit = 8)
            EntryField(clockEnd, { clockEnd = it }, "结束 HH:mm", Modifier.weight(1f), limit = 8)
        }
        OutlinedTextField(
            value = weeks, onValueChange = { if (it.length <= 120) weeks = it }, label = { Text("上课周次") },
            placeholder = { Text("1-5、7-15单") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        if (todayWeek in 1..MAX_SCHEDULE_WEEKS) TextButton(onClick = { weeks = "第${todayWeek}周" }) {
            Text("只安排本周")
        }
        EntryField(note, { note = it }, "备注（选填）", limit = 1000, singleLine = false)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ImportMessage("备注范围")
            FilterChip(selected = noteWeek == null, onClick = { noteWeek = null }, label = { Text("所有周") })
            val validToday = todayWeek in 1..MAX_SCHEDULE_WEEKS
            FilterChip(selected = noteWeek != null, enabled = validToday || noteWeek != null,
                onClick = { if (validToday) noteWeek = todayWeek },
                label = { Text(noteWeek?.takeIf { it != todayWeek }?.let { "第${it}周" } ?: "仅本周") })
        }
        error?.let { ImportMessage(it, MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                val first = from.toIntOrNull()
                val last = until.toIntOrNull()
                val parsedWeeks = WeekExpressionParser.parse(weeks)
                val start = if (custom) parseClockMinutes(clockStart) else sectionStart
                val end = if (custom) parseClockMinutes(clockEnd) else sectionEnd
                error = when {
                    title.isBlank() -> "请填写课程名称"
                    first == null || last == null || first !in 1..MAX_SECTION_NODE || last !in first..MAX_SECTION_NODE -> "请填写有效的开始与结束节次"
                    parsedWeeks.isEmpty() -> "请填写有效的周次，例如 1-5、7-15单"
                    start == null || end == null || start >= end -> "请填写有效的上课时间，结束时间须晚于开始时间"
                    else -> null
                }
                if (error == null && first != null && last != null) {
                    onSubmit(initial.copy(
                        title = title.trim(), shortCode = shortCode.trim(), location = location.trim(), instructor = instructor.trim(),
                        dayOfWeek = day, startNode = first, endNode = last, weeks = parsedWeeks,
                        startMinutes = start, endMinutes = end, note = note.trim(), noteWeek = noteWeek,
                        confidence = 1f,
                    ))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(submitLabel) }
    }
}

@Composable
private fun EntryField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    limit: Int = 200,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
) {
    OutlinedTextField(value, { if (it.length <= limit) onChange(it) }, label = { Text(label) },
        modifier = modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        singleLine = singleLine, maxLines = if (singleLine) 1 else 4)
}
