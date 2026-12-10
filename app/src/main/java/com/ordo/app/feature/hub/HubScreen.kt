package com.ordo.app.feature.hub

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ordo.app.core.database.WeatherForecastEntity
import com.ordo.app.core.database.alertsFor
import com.ordo.app.core.database.primaryCourse
import com.ordo.app.core.database.status
import com.ordo.app.core.designsystem.DdlPill
import com.ordo.app.core.designsystem.GlassPanel
import com.ordo.app.core.designsystem.IconMark
import com.ordo.app.core.designsystem.OrdoGlyph
import com.ordo.app.core.designsystem.SwissPill
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.core.designsystem.examCountdown
import com.ordo.app.core.designsystem.localInk
import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.WeatherVector
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.shortDateFormat
import com.ordo.app.core.domain.weekNumber
import com.ordo.app.core.domain.weekdays
import com.ordo.app.core.motion.OrdoSprings
import com.ordo.app.feature.shell.OrdoIntent
import com.ordo.app.feature.shell.OrdoOverlay
import com.ordo.app.feature.shell.OrdoUiState
import java.time.Instant
import java.time.LocalDate

@Composable
fun HubScreen(state: OrdoUiState, dispatch: (OrdoIntent) -> Unit, pulse: (Offset) -> Unit) {
    val palette = state.settings.palette
    val weather = state.weather
    val schedule = state.schedule
    val day = state.todayWeather
    val upcoming = remember(state.forecast, state.today) { state.forecast.upcomingFrom(state.today) }
    val courses = remember(schedule, state.today) { state.todayCourses }
    val leadingAlert = remember(schedule, day, courses) {
        if (schedule != null && day != null) {
            courses.flatMap { schedule.alertsFor(it, day) }.maxByOrNull { it.kind.priority }
        } else null
    }
    val entry = remember(schedule, state.today, state.minute) { schedule?.primaryCourse(state.today, state.minute) }
    val context = LocalContext.current
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) dispatch(OrdoIntent.Locate)
    }
    val locate = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            dispatch(OrdoIntent.Locate)
        } else location.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var completed by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "header") {
            val (ink, measure) = localInk(defaultY = .10f)
            Row(
                Modifier.fillMaxWidth().then(measure), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("天气与日程", color = ink.color, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Telemetry("第${state.actualWeek}周 · ${shortDateFormat.format(state.today)}", 12.sp,
                        color = ink.color.copy(alpha = .82f))
                }
                SwissPill("", { dispatch(OrdoIntent.Open(OrdoOverlay.Palette)) },
                    description = "色票与点阵设置", icon = OrdoGlyph.Palette, ink = ink.color)
            }
        }
        item(key = "forecast") {
            GlassPanel(palette, Modifier.fillMaxWidth(), alpha = .65f, padding = PaddingValues(13.dp)) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                IconMark(OrdoGlyph.Pin, Modifier.size(17.dp))
                                Text(weather?.district ?: "本地天气", fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                weather?.description ?: "正在加载离线预报", fontSize = 13.sp,
                                color = LocalContentColor.current.copy(alpha = .83f)
                            )
                        }
                        SwissPill(if (state.controls.locating) "定位中" else "定位更新", locate,
                            compact = true, enabled = !state.controls.locating)
                    }
                    if (leadingAlert != null) {
                        Text(leadingAlert.message, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(palette.stops[4].copy(alpha = .18f)).padding(9.dp),
                            color = LocalContentColor.current, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    val forecasts = if (expanded) upcoming else upcoming.take(2)
                    forecasts.forEach { forecast ->
                        val date = LocalDate.parse(forecast.date)
                        val faded = LocalContentColor.current.copy(alpha = .80f)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Telemetry("${shortDateFormat.format(date)} 周${weekdays[date.dayOfWeek.value - 1]}", 12.sp, Modifier.weight(1f))
                            Text(forecast.description, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = faded)
                            Telemetry("${forecast.minC}°  ${forecast.maxC}°", 13.sp, weight = FontWeight.SemiBold)
                        }
                    }
                    if (upcoming.size > 2) SwissPill(if (expanded) "收起天气" else "查看更多天气 ›", { expanded = !expanded }, compact = true)
                    Text(
                        if (weather?.id == "LIVE") "Open-Meteo 预报 · ${minutesLabel(Instant.ofEpochMilli(weather.updatedAt).atZone(state.now.zone).let { it.hour * 60 + it.minute })}更新"
                        else "离线场景 · ${weather?.district ?: "高陵区"}",
                        fontSize = 10.sp, color = LocalContentColor.current.copy(alpha = .70f)
                    )
                }
            }
        }
        item(key = "scenario") {
            val (ink, measure) = localInk(defaultY = .43f)
            Row(
                Modifier.fillMaxWidth().then(measure).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.settings.location != null) {
                    SwissPill("实况", { dispatch(OrdoIntent.UseLiveWeather) },
                        active = state.settings.liveWeather, compact = true, ink = ink.color)
                }
                WeatherVector.entries.forEach { scene ->
                    SwissPill(scene.label, { dispatch(OrdoIntent.Scene(scene)) },
                        active = !state.settings.liveWeather && state.settings.scene == scene, compact = true, ink = ink.color)
                }
            }
        }
        if (weather != null) {
            item(key = "metrics") { WeatherBento(weather, palette) }
            item(key = "aqi") { AirQuality(weather, palette) }
        }
        if (day != null) item(key = "curve") {
            WeatherCourseChart(
                day, courses, state.minute, palette,
                { course -> dispatch(OrdoIntent.Open(OrdoOverlay.Detail(course.id, state.actualWeek, state.today))) }
            )
        }
        if (entry != null && schedule != null) item(key = "next-class") {
            val week = weekNumber(schedule.term.date(), entry.date)
            GlassPanel(
                palette, Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(
                    role = Role.Button, onClickLabel = "打开课程详情",
                    onClick = { dispatch(OrdoIntent.Open(OrdoOverlay.Detail(entry.course.id, week, entry.date))) }
                ), padding = PaddingValues(13.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Telemetry(entry.status(state.now), 10.sp, color = LocalContentColor.current.copy(alpha = .78f))
                        Text(entry.course.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (entry.course.location.isNotBlank()) Text("@${entry.course.location}", fontSize = 11.sp, maxLines = 1)
                }
            }
        }
        item(key = "exams") {
            val exams = schedule?.tasks.orEmpty().filter { it.isExam && it.dueEpochMillis >= state.now.toInstant().toEpochMilli() }.take(3)
            if (exams.isNotEmpty()) GlassPanel(palette, Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("考试倒数", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    exams.forEach { exam ->
                        val course = schedule?.courses?.firstOrNull { it.id == exam.courseId }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(palette.courseFill(course?.paletteStopIndex ?: 1, false).copy(alpha = .42f))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            Telemetry(examCountdown(exam, state.now), 24.sp, weight = FontWeight.SemiBold)
                            Column(Modifier.weight(1f)) {
                                Text(exam.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                                val time = Instant.ofEpochMilli(exam.dueEpochMillis).atZone(state.now.zone)
                                Telemetry("${shortDateFormat.format(time)} · ${minutesLabel(time.hour * 60 + time.minute)}", 11.sp,
                                    color = LocalContentColor.current.copy(alpha = .77f))
                            }
                        }
                    }
                }
            }
        }
        item(key = "deadlines") {
            val tasks = schedule?.tasks.orEmpty().filter { !it.isExam }.sortedBy { it.dueEpochMillis }
            GlassPanel(palette, Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("课程待办", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        if (tasks.any { it.isCompleted }) SwissPill(
                            if (completed) "隐藏已完成" else "显示已完成", { completed = !completed }, compact = true
                        )
                    }
                    if (tasks.none { completed || !it.isCompleted }) Text("没有未完成待办", fontSize = 13.sp)
                    tasks.forEach { task ->
                        key(task.id) {
                            AnimatedVisibility(
                                completed || !task.isCompleted,
                                enter = fadeIn(OrdoSprings.MatrixRipple.spec()) + expandVertically(OrdoSprings.MatrixRipple.spec()),
                                exit = fadeOut(OrdoSprings.MorphContainer.spec()) + shrinkVertically(OrdoSprings.MatrixRipple.spec())
                            ) {
                                DdlPill(
                                    task, palette, schedule?.courses?.firstOrNull { it.id == task.courseId }?.paletteStopIndex ?: 0,
                                    state.now, pulse, { dispatch(OrdoIntent.Toggle(task.id)) }, anchored = true
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = "space") { Spacer(Modifier.height(3.dp)) }
    }
}

internal fun List<ForecastDay>.upcomingFrom(today: LocalDate): List<ForecastDay> =
    filter { !LocalDate.parse(it.date).isBefore(today) }.ifEmpty { this }

@Composable
private fun AirQuality(weather: WeatherForecastEntity, palette: com.ordo.app.core.designsystem.AtmosphericPalette) {
    val level = when (val aqi = weather.aqi) {
        null -> "暂无 AQI"
        in 0..50 -> "优 · $aqi"
        in 51..100 -> "良 · $aqi"
        in 101..150 -> "轻度污染 · $aqi"
        in 151..200 -> "中度污染 · $aqi"
        else -> "重度污染 · $aqi"
    }
    GlassPanel(palette, Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 15.dp, vertical = 11.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("空气质量 AQI", fontSize = 13.sp)
            Telemetry(level, 15.sp, weight = FontWeight.Bold)
        }
    }
}
