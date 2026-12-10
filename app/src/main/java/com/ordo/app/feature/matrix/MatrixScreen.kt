package com.ordo.app.feature.matrix

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.database.CourseEntity
import com.ordo.app.core.database.StoredSchedule
import com.ordo.app.core.database.alertsFor
import com.ordo.app.core.database.coursesOn
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.designsystem.OrdoGlyph
import com.ordo.app.core.designsystem.SwissPill
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.core.designsystem.localInk
import com.ordo.app.core.domain.SectionTimeSlot
import com.ordo.app.core.domain.dateFormat
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.monday
import com.ordo.app.core.domain.shortDateFormat
import com.ordo.app.core.domain.weekdays
import com.ordo.app.feature.shell.OrdoIntent
import com.ordo.app.feature.shell.OrdoMode
import com.ordo.app.feature.shell.OrdoOverlay
import com.ordo.app.feature.shell.OrdoUiState
import java.time.LocalDate

private val SlotHeight = 58.dp
private val Gutter = 38.dp
private val GridPadding = 6.dp
private val ToolbarPadding = 12.dp

@Composable
fun MatrixScreen(state: OrdoUiState, dispatch: (OrdoIntent) -> Unit, export: () -> Unit) {
    val schedule = state.schedule
    val week = state.week
    val currentWeek = week == state.actualWeek
    val count = if (state.settings.sevenDays) 7 else 5
    val dates = remember(schedule?.term, week, count) {
        schedule?.term?.date()?.monday()?.plusWeeks(week - 1L)?.let { first ->
            List(count) { first.plusDays(it.toLong()) }
        }.orEmpty()
    }
    val title = if (currentWeek) "第${week}周 周${weekdays[state.today.dayOfWeek.value - 1]}" else "第${week}周 · 非本周"
    val subtitle = when {
        currentWeek -> "${dateFormat.format(state.today)} · ${state.weather?.district ?: "本地课表"}"
        dates.isNotEmpty() -> "${shortDateFormat.format(dates.first())}–${shortDateFormat.format(dates.last())} · 当前第${state.actualWeek}周"
        else -> "当前第${state.actualWeek}周"
    }
    val mostUrgent = remember(schedule, state.todayWeather, state.today) {
        val today = state.todayWeather
        if (schedule != null && today != null) schedule.coursesOn(state.today)
            .flatMap { schedule.alertsFor(it, today) }.maxByOrNull { it.kind.priority } else null
    }
    Column(Modifier.fillMaxSize().padding(top = 12.dp)) {
        val (top, position) = localInk(defaultY = .09f)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ToolbarPadding).then(position),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Telemetry(title, 18.sp, color = top.color, weight = FontWeight.Bold)
                Telemetry(subtitle, 10.sp, color = top.color.copy(alpha = .82f))
            }
            SwissPill("${count}天", { dispatch(OrdoIntent.Weekends(count == 5)) }, compact = true, ink = top.color)
            SwissPill("", { dispatch(OrdoIntent.Open(OrdoOverlay.Importer(0))) }, compact = true,
                description = "导入课表", icon = OrdoGlyph.Import, ink = top.color, enabled = schedule != null)
            SwissPill("", export, compact = true, description = "导出 .ics", icon = OrdoGlyph.Export, ink = top.color, enabled = schedule != null)
            SwissPill("", { dispatch(OrdoIntent.Open(OrdoOverlay.Importer(3))) }, compact = true,
                description = "添加课程", icon = OrdoGlyph.Plus, ink = top.color, enabled = schedule != null)
        }
        Spacer(Modifier.height(7.dp))
        val weather = state.weather
        val banner = weather?.let {
            "${it.feelsLikeC}°C · ${it.windLevel}级风 · ${mostUrgent?.message ?: it.description}"
        } ?: "气象"
        val (bannerInk, bannerPosition) = localInk(defaultY = .17f)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = ToolbarPadding).then(bannerPosition)
                .clip(RoundedCornerShape(12.dp)).background(bannerInk.color.copy(alpha = .09f))
                .clickable(role = Role.Button, onClickLabel = "打开气象", onClick = { dispatch(OrdoIntent.SwitchMode(OrdoMode.HUB)) })
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (mostUrgent != null) Box(Modifier.size(5.dp).background(state.settings.palette.stops[4], RoundedCornerShape(4.dp)))
            Telemetry(banner, 11.sp, color = bannerInk.color)
        }
        if (schedule == null) {
            Text("正在读取本地课表", Modifier.padding(horizontal = ToolbarPadding).padding(14.dp), color = top.color)
            return
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = ToolbarPadding, vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            SwissPill("‹ 上一周", { dispatch(OrdoIntent.SetWeek(week - 1)) }, compact = true, ink = top.color, enabled = week > 1)
            SwissPill("本周", { dispatch(OrdoIntent.SetWeek(null)) }, compact = true, active = currentWeek, ink = top.color)
            SwissPill("下一周 ›", { dispatch(OrdoIntent.SetWeek(week + 1)) }, compact = true, ink = top.color, enabled = week < state.totalWeeks)
        }
        DateHeader(dates, state.today)
        WeekGrid(state, schedule, dates, dispatch, Modifier.weight(1f).padding(horizontal = GridPadding))
    }
}

@Composable
private fun DateHeader(dates: List<LocalDate>, today: LocalDate) {
    val (ink, measure) = localInk(defaultY = .28f)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = GridPadding).then(measure).height(43.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(Gutter), contentAlignment = Alignment.Center) {
            Telemetry("${dates.first().monthValue}月", 12.sp, color = ink.color, weight = FontWeight.Bold)
        }
        dates.forEachIndexed { index, date ->
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                val selected = date == today
                val text = if (selected) ContrastPolarityEngine.on(ink.color).color else ink.color
                val day = if (index > 0 && date.dayOfMonth == 1) "${date.monthValue}/1" else date.dayOfMonth.toString()
                Column(
                    Modifier.clip(RoundedCornerShape(9.dp)).background(if (selected) ink.color else Color.Transparent)
                        .semantics { contentDescription = if (selected) "今天 ${dateFormat.format(date)}" else dateFormat.format(date) }
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Telemetry(weekdays[date.dayOfWeek.value - 1], 10.sp, color = text)
                    Telemetry(day, 12.sp, color = text, weight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun WeekGrid(
    state: OrdoUiState, schedule: StoredSchedule, dates: List<LocalDate>,
    dispatch: (OrdoIntent) -> Unit, modifier: Modifier
) {
    val sections = remember(schedule.term) { schedule.term.sections() }
    val palette = state.settings.palette
    val byDate = remember(schedule, dates) { dates.associateWith { schedule.coursesOn(it) } }
    val unfinished = remember(schedule.tasks) { schedule.tasks.filter { !it.isCompleted && !it.isExam }.map { it.courseId }.toSet() }
    val todayColumn = dates.indexOf(state.today)
    val minute = if (state.controls.previewMinute != null) state.displayedMinute else state.minute
    val beamVisible = todayColumn >= 0 && minute in sections.first().startMinutes..sections.last().endMinutes
    BoxWithConstraints(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        val columnWidth = (maxWidth - Gutter) / dates.size
        val contentHeight = SlotHeight * sections.size
        Box(Modifier.fillMaxWidth().padding(bottom = 12.dp).height(contentHeight)) {
            Column(Modifier.fillMaxWidth()) {
                sections.forEach { section ->
                    val (ink, measure) = localInk(defaultY = .42f)
                    Row(
                        Modifier.fillMaxWidth().height(SlotHeight).then(measure).drawBehind {
                            drawLine(ink.color.copy(alpha = .12f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                            for (i in 0..dates.size) {
                                val x = Gutter.toPx() + i * columnWidth.toPx()
                                drawLine(ink.color.copy(alpha = .10f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                            }
                        }
                    ) {
                        Column(
                            Modifier.fillMaxHeight().width(Gutter).padding(top = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Telemetry(section.node.toString(), 11.sp, color = ink.color, weight = FontWeight.Bold)
                            Telemetry(minutesLabel(section.startMinutes), 8.5.sp, color = ink.color.copy(alpha = .84f))
                            Telemetry(minutesLabel(section.endMinutes), 8.5.sp, color = ink.color.copy(alpha = .74f))
                        }
                    }
                }
            }
            dates.forEachIndexed { dayIndex, date ->
                val courses = byDate.getValue(date)
                val forecast = state.forecast.firstOrNull { it.date == date.toString() }
                val lanes = remember(courses) { overlapLanes(courses) }
                lanes.forEach { placement ->
                    val course = placement.course
                    val alert = forecast?.let { schedule.alertsFor(course, it) }.orEmpty()
                    val laneWidth = (columnWidth - 4.dp) / placement.lanes
                    val top = SlotHeight * slotCoordinate(sections, course.startMinutes)
                    val end = SlotHeight * slotCoordinate(sections, course.endMinutes)
                    val active = date == state.today && state.minute in course.startMinutes until course.endMinutes
                    val card = Modifier.offset(x = Gutter + columnWidth * dayIndex + 2.dp + laneWidth * placement.lane, y = top + 1.dp)
                        .width((laneWidth - 1.dp).coerceAtLeast(1.dp)).height((end - top - 3.dp).coerceAtLeast(17.dp))
                    key(course.id, date) {
                        CourseBlock(
                            course, palette, active, course.id in unfinished,
                            alert.any { it.kind.isRain }, dates.size, card
                        ) {
                            dispatch(OrdoIntent.Open(OrdoOverlay.Detail(course.id, state.week, date)))
                        }
                    }
                }
            }
            if (beamVisible) {
                val x = Gutter + columnWidth * todayColumn
                val y = SlotHeight * slotCoordinate(sections, minute)
                Canvas(
                    Modifier.offset(x = x, y = y - 2.dp).width(columnWidth).height(4.dp)
                        .semantics { contentDescription = "当前时间 ${minutesLabel(minute)}" }
                ) {
                    drawLine(palette.stops[4].copy(alpha = .36f), Offset(0f, center.y), Offset(size.width, center.y), 4.dp.toPx(), StrokeCap.Round)
                    drawLine(palette.stops[4], Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(), StrokeCap.Round)
                    drawCircle(palette.stops[4], 2.dp.toPx(), Offset(2.dp.toPx(), center.y))
                }
            }
        }
    }
}

@Composable
private fun CourseBlock(
    course: CourseEntity, palette: AtmosphericPalette, active: Boolean, hasDdl: Boolean,
    rain: Boolean, dayCount: Int, modifier: Modifier, open: () -> Unit
) {
    val fill = palette.courseFill(course.paletteStopIndex, active)
    val (ink, position) = localInk(fill, .52f)
    val shape = RoundedCornerShape(8.dp)
    val sevenDay = dayCount == 7
    val textPadding = if (sevenDay) Modifier.padding(horizontal = 3.dp, vertical = 4.dp)
    else Modifier.padding(start = 4.dp, end = 3.dp, top = 5.dp)
    Box(
        modifier.fillMaxSize().then(position).clip(shape).background(fill).drawBehind {
            drawLine(Color.White.copy(alpha = .18f), Offset(0f, .5.dp.toPx()), Offset(size.width, .5.dp.toPx()), 1.dp.toPx())
            if (rain) {
                val step = 7.dp.toPx()
                for (line in 0..((size.width + size.height) / step).toInt()) {
                    val x = line * step - size.height
                    drawLine(ink.color.copy(alpha = .15f), Offset(x, 0f), Offset(x + size.height, size.height), 1.dp.toPx())
                }
            }
        }.then(if (active) Modifier.border(1.5.dp, palette.stops[4], shape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = "打开课程详情", onClick = open)
            .semantics {
                contentDescription = "${course.title}，${course.location}，${minutesLabel(course.startMinutes)}至${minutesLabel(course.endMinutes)}" +
                    (if (hasDdl) "，有待办" else "") + if (rain) "，降雨提醒" else ""
            }
    ) {
        Column(textPadding, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                course.title, color = ink.color, fontWeight = FontWeight.SemiBold,
                fontSize = if (sevenDay) 10.sp else 11.sp, lineHeight = if (sevenDay) 12.sp else 13.sp,
                maxLines = if (sevenDay && course.endNode > course.startNode) 4 else 3, overflow = TextOverflow.Ellipsis
            )
            if (course.location.isNotBlank()) Text("@${course.location}", color = ink.color.copy(alpha = .86f),
                fontSize = 9.sp, lineHeight = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (hasDdl) Canvas(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(8.dp)) {
            drawCircle(palette.stops[4].copy(alpha = .38f))
            drawCircle(palette.stops[4], radius = 2.dp.toPx())
        }
    }
}

private fun slotCoordinate(slots: List<SectionTimeSlot>, minute: Int): Float {
    if (minute <= slots.first().startMinutes) return 0f
    slots.forEachIndexed { index, slot ->
        if (minute <= slot.endMinutes) return index + (minute - slot.startMinutes).coerceAtLeast(0).toFloat() /
            (slot.endMinutes - slot.startMinutes).coerceAtLeast(1)
        val next = slots.getOrNull(index + 1)
        if (next != null && minute < next.startMinutes) return index + 1f
    }
    return slots.size.toFloat()
}

private data class CourseLane(val course: CourseEntity, val lane: Int, val lanes: Int)

private fun overlapLanes(courses: List<CourseEntity>): List<CourseLane> = buildList {
    val group = mutableListOf<Pair<CourseEntity, Int>>()
    val ends = mutableListOf<Int>()
    var until = -1
    fun flush() {
        group.forEach { (course, index) -> add(CourseLane(course, index, ends.size)) }
        group.clear()
        ends.clear()
    }
    courses.sortedBy { it.startMinutes }.forEach { course ->
        if (course.startMinutes >= until) { flush(); until = -1 }
        val available = ends.indexOfFirst { it <= course.startMinutes }
        val lane = if (available < 0) ends.size.also { ends.add(course.endMinutes) }
        else available.also { ends[it] = course.endMinutes }
        group.add(course to lane)
        until = maxOf(until, course.endMinutes)
    }
    flush()
}
