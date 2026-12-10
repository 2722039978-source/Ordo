package com.ordo.app.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.database.CourseEntity
import com.ordo.app.core.database.alertsFor
import com.ordo.app.core.designsystem.DdlPill
import com.ordo.app.core.designsystem.IconMark
import com.ordo.app.core.designsystem.OrdoGlyph
import com.ordo.app.core.designsystem.SwissPill
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.core.designsystem.examCountdown
import com.ordo.app.core.designsystem.spectrumLerp
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.weekdays
import com.ordo.app.feature.importer.format.ConflictResolver
import com.ordo.app.feature.importer.format.WeekExpressionParser
import com.ordo.app.feature.shell.OrdoIntent
import com.ordo.app.feature.shell.OrdoOverlay
import com.ordo.app.feature.shell.OrdoUiState

@Composable
fun CourseDetailContent(
    course: CourseEntity, detail: OrdoOverlay.Detail, state: OrdoUiState,
    dispatch: (OrdoIntent) -> Unit, pulse: (Offset) -> Unit
) {
    val palette = state.settings.palette
    val ink = LocalContentColor.current
    var editing by rememberSaveable(course.id) { mutableStateOf(false) }
    var allWeeks by rememberSaveable(course.id) { mutableStateOf(false) }
    var weekNote by rememberSaveable(course.id, detail.week) { mutableStateOf(course.weekNotes()[detail.week].orEmpty()) }
    var allNote by rememberSaveable(course.id) { mutableStateOf(course.noteAllWeeks) }
    val data = state.schedule ?: return
    val alerts = remember(data, state.forecast, course, detail.date) {
        state.forecast.firstOrNull { it.date == detail.date.toString() }?.let { data.alertsFor(course, it) }.orEmpty()
    }
    val tasks = data.tasks.filter { it.courseId == course.id }.sortedBy { it.dueEpochMillis }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 19.dp, end = 19.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp))
                .background(palette.stops[course.paletteStopIndex]))
            Text(course.title, Modifier.weight(1f), fontSize = 25.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold)
            SwissPill("", { dispatch(OrdoIntent.Back) }, compact = true, description = "关闭课程详情", icon = OrdoGlyph.Close)
        }
        InfoRow(OrdoGlyph.Calendar, course.weekLabel)
        InfoRow(OrdoGlyph.Clock, "第${course.startNode}–${course.endNode}节  ${minutesLabel(course.startMinutes)}–${minutesLabel(course.endMinutes)}")
        InfoRow(OrdoGlyph.Pin, course.location.ifBlank { "未设置教室" })
        InfoRow(OrdoGlyph.Person, course.instructor.ifBlank { "未设置教师" })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconMark(OrdoGlyph.Note, Modifier.size(18.dp), ink.copy(alpha = .78f))
            Text("备注", Modifier.weight(1f), fontSize = 13.sp)
            SwissPill("仅本周", { allWeeks = false }, compact = true, active = !allWeeks)
            SwissPill("所有周", { allWeeks = true }, compact = true, active = allWeeks)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            OutlinedTextField(
                value = if (allWeeks) allNote else weekNote,
                onValueChange = { if (allWeeks) allNote = it.take(1200) else weekNote = it.take(1200) },
                modifier = Modifier.weight(1f), maxLines = 4,
                label = { Text(if (allWeeks) "备注（可不填）" else "第${detail.week}周备注（可不填）") }
            )
            val changed = if (allWeeks) allNote != course.noteAllWeeks else weekNote != course.weekNotes()[detail.week].orEmpty()
            SwissPill("保存", {
                dispatch(OrdoIntent.Note(course.id, if (allWeeks) null else detail.week, if (allWeeks) allNote else weekNote))
            }, compact = true, description = "保存备注", enabled = changed)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("课程色标", fontSize = 13.sp)
            palette.stops.forEachIndexed { index, color ->
                val active = index == course.paletteStopIndex
                val swatch = if (index == 0) spectrumLerp(color, Color.White, 0.10f) else color
                Box(
                    Modifier.size(38.dp).clip(CircleShape).clickable(role = Role.Button) {
                        dispatch(OrdoIntent.SetStop(course.id, index))
                    }.semantics { selected = active; contentDescription = "色标 $index" },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(30.dp)
                            .border(if (active) 2.dp else 1.dp, ink.copy(alpha = if (active) 1f else .23f), CircleShape)
                            .padding(4.dp).background(swatch, CircleShape)
                            .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                    )
                }
            }
        }
        if (alerts.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().background(palette.stops[4].copy(alpha = .14f), RoundedCornerShape(12.dp)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) { alerts.forEach { Text(it.message, fontSize = 12.sp, lineHeight = 17.sp) } }
        }
        if (tasks.isNotEmpty()) {
            Text("关联待办与考试", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            tasks.forEach { task ->
                key(task.id) {
                    if (task.isExam) Telemetry("${examCountdown(task, state.now)} · ${task.title}", 13.sp, Modifier.padding(start = 8.dp))
                    else DdlPill(task, palette, course.paletteStopIndex, state.now, pulse,
                        { dispatch(OrdoIntent.Toggle(task.id)) }, anchored = true)
                }
            }
        }
        if (editing) EditCourseForm(course, state, { editing = false }, dispatch)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            SwissPill(if (editing) "收起编辑" else "编辑", { editing = !editing }, Modifier.weight(1f), active = !editing)
            SwissPill("复制", { dispatch(OrdoIntent.Copy(course.id)) })
            SwissPill("删除", { dispatch(OrdoIntent.Delete(course.id)) }, ink = Color(0xFFFF7A7A))
        }
    }
}

@Composable
private fun InfoRow(glyph: OrdoGlyph, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconMark(glyph, color = LocalContentColor.current.copy(alpha = .78f))
        Telemetry(value, 13.sp, maxLines = 2)
    }
}

@Composable
private fun EditCourseForm(course: CourseEntity, state: OrdoUiState, onSaved: () -> Unit, dispatch: (OrdoIntent) -> Unit) {
    val data = state.schedule ?: return
    val slots = remember(data.term) { data.term.sections() }
    var title by rememberSaveable(course.id) { mutableStateOf(course.title) }
    var location by rememberSaveable(course.id) { mutableStateOf(course.location) }
    var teacher by rememberSaveable(course.id) { mutableStateOf(course.instructor) }
    var weekText by rememberSaveable(course.id) { mutableStateOf(course.weekLabel) }
    var day by rememberSaveable(course.id) { mutableStateOf(course.dayOfWeek) }
    var start by rememberSaveable(course.id) { mutableStateOf(course.startNode.toString()) }
    var end by rememberSaveable(course.id) { mutableStateOf(course.endNode.toString()) }
    var message by rememberSaveable(course.id) { mutableStateOf<String?>(null) }
    var overrideConflict by rememberSaveable(course.id) { mutableStateOf(false) }
    fun changed() { message = null; overrideConflict = false }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        OutlinedTextField(title, { title = it.take(180); changed() }, Modifier.fillMaxWidth(), label = { Text("课程名") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(location, { location = it.take(140); changed() }, Modifier.weight(1f), label = { Text("教室") }, singleLine = true)
            OutlinedTextField(teacher, { teacher = it.take(80); changed() }, Modifier.weight(1f), label = { Text("教师") }, singleLine = true)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            weekdays.forEachIndexed { index, label ->
                SwissPill("周$label", { day = index + 1; changed() }, compact = true, active = day == index + 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(start, { start = it.filter(Char::isDigit).take(2); changed() }, Modifier.weight(1f),
                label = { Text("起始节") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(end, { end = it.filter(Char::isDigit).take(2); changed() }, Modifier.weight(1f),
                label = { Text("结束节") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        OutlinedTextField(weekText, { weekText = it.take(180); changed() }, Modifier.fillMaxWidth(),
            label = { Text("周次表达式") }, singleLine = true)
        if (message != null) Text(message.orEmpty(), color = state.settings.palette.stops[3], fontSize = 12.sp)
        SwissPill(if (overrideConflict) "保留冲突并保存" else "保存课程", {
            val first = start.toIntOrNull()
            val last = end.toIntOrNull()
            val weeks = WeekExpressionParser.parse(weekText)
            if (title.isBlank() || weeks.isEmpty() || first == null || last == null ||
                first > last || slots.none { it.node == first } || slots.none { it.node == last }
            ) {
                message = "请填写课程名、有效节次和周次"
            } else {
                val item = course.importItem().copy(
                    title = title, location = location, instructor = teacher, dayOfWeek = day, weeks = weeks,
                    startNode = first, endNode = last,
                    startMinutes = course.startMinutes.takeIf { first == course.startNode },
                    endMinutes = course.endMinutes.takeIf { last == course.endNode }
                )
                val conflict = ConflictResolver.conflicts(listOf(item), data.courses.filter { it.id != course.id }.map { it.importItem() }, slots)[0]
                if (!conflict.isNullOrEmpty() && !overrideConflict) {
                    message = conflict.joinToString(" · ")
                    overrideConflict = true
                } else {
                    dispatch(OrdoIntent.Edit(course.id, item))
                    onSaved()
                }
            }
        }, active = true)
    }
}
