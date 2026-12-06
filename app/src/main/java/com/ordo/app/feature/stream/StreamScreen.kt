package com.ordo.app.feature.stream

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ordo.app.core.database.CourseOccurrence
import com.ordo.app.core.database.alertsFor
import com.ordo.app.core.database.status
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.designsystem.DdlPill
import com.ordo.app.core.designsystem.GlassPanel
import com.ordo.app.core.designsystem.LocalFieldInk
import com.ordo.app.core.designsystem.OrdoGlyph
import com.ordo.app.core.designsystem.SwissPill
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.core.designsystem.feelsLabel
import com.ordo.app.core.designsystem.localInk
import com.ordo.app.core.domain.SpectrumEnd
import com.ordo.app.core.domain.SpectrumStart
import com.ordo.app.core.domain.dateFormat
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.weekNumber
import com.ordo.app.core.domain.weekdays
import com.ordo.app.core.motion.OrdoSharedKeys
import com.ordo.app.core.motion.OrdoSprings
import com.ordo.app.feature.shell.OrdoIntent
import com.ordo.app.feature.shell.OrdoMode
import com.ordo.app.feature.shell.OrdoOverlay
import com.ordo.app.feature.shell.OrdoUiState
import com.ordo.app.feature.shell.SceneTransition
import kotlin.math.roundToInt

@Composable
fun StreamScreen(
    state: OrdoUiState, transition: SceneTransition, dispatch: (OrdoIntent) -> Unit,
    pulse: (Offset) -> Unit, onScrubbing: (Boolean) -> Unit
) {
    val data = state.schedule
    val palette = state.settings.palette
    val minute = state.displayedMinute
    val selected = transition.activeHero
    val sections = remember(data?.term) { data?.term?.sections().orEmpty() }
    val edges = remember(sections) { sections.flatMap { listOf(it.startMinutes, it.endMinutes) }.distinct().sorted() }
    val weather = state.weather
    val urgentInterval = state.now.toInstant().toEpochMilli()..state.now.plusHours(72).toInstant().toEpochMilli()
    val urgent = data?.tasks.orEmpty().filter {
        !it.isExam && it.dueEpochMillis in urgentInterval
    }.sortedBy { it.dueEpochMillis }.take(3)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stretch = ((maxHeight - 600.dp) * 0.45f).coerceIn(0.dp, 75.dp)
        val compact = maxWidth < 370.dp
        Column(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 18.dp, top = 13.dp, bottom = 5.dp)
        ) {
            val (heading, headerPosition) = localInk(defaultY = .13f)
            Row(Modifier.fillMaxWidth().then(headerPosition), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Telemetry("ORDO", 21.sp, color = heading.color, weight = FontWeight.Black, tracking = (-.03).em)
                    Text("课程与天气", color = heading.color.copy(alpha = .80f), fontSize = 12.sp)
                }
                SwissPill(
                    "", { dispatch(OrdoIntent.Open(OrdoOverlay.Palette)) },
                    description = "色票与点阵设置", icon = OrdoGlyph.Palette, ink = heading.color
                )
            }
            Spacer(Modifier.height(11.dp + stretch))
            val (clockInk, clockPosition) = localInk(defaultY = .22f)
            Row(
                Modifier.fillMaxWidth().then(clockPosition), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Telemetry(
                    minutesLabel(state.minute), if (compact) 62.sp else 76.sp,
                    color = clockInk.color, weight = FontWeight.SemiBold, tracking = (-.055).em
                )
                Column(transition.anchor(OrdoSharedKeys.WeekTelemetry).padding(bottom = 9.dp), horizontalAlignment = Alignment.End) {
                    Telemetry("${state.actualWeek.coerceAtLeast(0)} / ${state.totalWeeks}", 15.sp, color = clockInk.color)
                    Text("教学周", color = clockInk.color.copy(alpha = .78f), fontSize = 11.sp)
                }
            }
            val (dateInk, datePosition) = localInk(defaultY = .31f)
            Telemetry(
                "第${state.actualWeek.coerceAtLeast(0)}周 · 周${weekdays[state.today.dayOfWeek.value - 1]} · ${dateFormat.format(state.today)}",
                12.sp, datePosition.padding(bottom = 8.dp), color = dateInk.color
            )
            val (weatherInk, weatherPosition) = localInk(defaultY = .36f)
            SwissPill(
                if (weather != null) "${weather.district} · ${weather.feelsLikeC}°C ${feelsLabel(weather.feelsLikeC)}" else "气象",
                { dispatch(OrdoIntent.SwitchMode(OrdoMode.HUB)) },
                transition.anchor(OrdoSharedKeys.WeatherPill).then(weatherPosition), compact = true, ink = weatherInk.color
            )
            Spacer(Modifier.height(15.dp + stretch))
            Box(Modifier.fillMaxWidth().heightIn(min = 248.dp)) {
                val (posterInk, posterMeasure) = localInk(defaultY = .60f)
                Telemetry(
                    palette.name, if (compact) 23.sp else 27.sp,
                    Modifier.align(Alignment.CenterEnd).then(posterMeasure).verticalPoster(),
                    color = posterInk.color, weight = FontWeight.Bold, tracking = (-.03).em
                )
                SpectrumRail(
                    palette, minute, edges, transition.anchor(OrdoSharedKeys.SpectrumRail)
                        .align(Alignment.CenterStart).height(238.dp).width(49.dp),
                    { dispatch(OrdoIntent.Scrub(it)) }, onScrubbing
                )
                Box(Modifier.align(Alignment.Center).fillMaxWidth().padding(start = 53.dp, end = 34.dp)) {
                    if (selected != null && data != null) {
                        val week = weekNumber(data.term.date(), selected.date)
                        val alert = state.forecast.firstOrNull { it.date == selected.date.toString() }
                            ?.let { data.alertsFor(selected.course, it).firstOrNull()?.message }
                        transition.course(selected.course.id, selected.date, Modifier.fillMaxWidth()) { bounds ->
                            StreamCourseCard(selected, state, week, alert, bounds) {
                                dispatch(OrdoIntent.Open(OrdoOverlay.Detail(selected.course.id, week, selected.date)))
                            }
                        }
                    } else {
                        GlassPanel(palette, Modifier.fillMaxWidth(), alpha = .72f) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(if (data == null) "正在读取本地课程" else "近期没有安排", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                                if (data != null) SwissPill("打开周课表", { dispatch(OrdoIntent.SwitchMode(OrdoMode.MATRIX)) }, compact = true)
                            }
                        }
                    }
                }
            }
            if (state.controls.previewMinute != null) {
                val (ink, measure) = localInk(defaultY = .79f)
                SwissPill(
                    "预览 ${minutesLabel(minute)}  ·  回到现在", { dispatch(OrdoIntent.Scrub(null)) },
                    measure.align(Alignment.CenterHorizontally), compact = true, ink = ink.color
                )
            }
            if (urgent.isNotEmpty()) {
                val (ink, measure) = localInk(defaultY = .83f)
                Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Telemetry("72 小时内待办", 12.sp, measure.padding(start = 2.dp), color = ink.color, weight = FontWeight.Bold)
                    urgent.forEach { task ->
                        key(task.id) {
                            val stop = data?.courses?.firstOrNull { it.id == task.courseId }?.paletteStopIndex ?: 0
                            DdlPill(task, palette, stop, state.now, pulse, { dispatch(OrdoIntent.Toggle(task.id)) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamCourseCard(
    occurrence: CourseOccurrence, state: OrdoUiState, week: Int,
    alert: String?, modifier: Modifier, open: () -> Unit
) {
    val palette = state.settings.palette
    val course = occurrence.course
    GlassPanel(
        palette, modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(onClickLabel = "打开课程详情", onClick = open),
        alpha = .84f, corner = 24, padding = PaddingValues(15.dp)
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val ink = LocalContentColor.current
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(7.dp).background(palette.stops[course.paletteStopIndex], RoundedCornerShape(4.dp)))
                Telemetry(occurrence.status(state.now, state.controls.previewMinute.takeIf { occurrence.date == state.today }), 11.sp, weight = FontWeight.Bold)
            }
            Telemetry("第${course.startNode}–${course.endNode}节 · 第${week}周", 11.sp, color = ink.copy(alpha = .78f))
            Text(course.title, fontSize = 24.sp, lineHeight = 28.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            Telemetry("${minutesLabel(course.startMinutes)} – ${minutesLabel(course.endMinutes)}", 14.sp)
            if (course.location.isNotEmpty()) Text("@${course.location}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (course.instructor.isNotEmpty()) Text(course.instructor, fontSize = 12.sp, color = ink.copy(alpha = .78f))
            if (alert != null) {
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(alpha = .19f)))
                Text(alert, fontSize = 11.sp, lineHeight = 15.sp, color = ink, maxLines = 3)
            }
        }
    }
}

@Composable
private fun SpectrumRail(
    palette: AtmosphericPalette, minute: Int, boundaries: List<Int>, modifier: Modifier,
    onTime: (Int) -> Unit, onScrubbing: (Boolean) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val timeCallback by rememberUpdatedState(onTime)
    val scrubCallback by rememberUpdatedState(onScrubbing)
    val currentMinute by rememberUpdatedState(minute)
    val field = LocalFieldInk.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    val fraction = (minute - SpectrumStart).toFloat().div(SpectrumEnd - SpectrumStart).coerceIn(0f, 1f)
    val draggedFraction by rememberUpdatedState(fraction)
    val animated = animateFloatAsState(fraction, OrdoSprings.TimeScrubber.spec(), label = "时间指针")
    Box(
        modifier.onGloballyPositioned { origin = it.positionInRoot() }.semantics {
            contentDescription = "光谱时间尺"
            stateDescription = minutesLabel(minute.coerceIn(SpectrumStart, SpectrumEnd))
            progressBarRangeInfo = ProgressBarRangeInfo(minute.coerceIn(SpectrumStart, SpectrumEnd).toFloat(), SpectrumStart.toFloat()..SpectrumEnd.toFloat())
            setProgress { timeCallback(it.roundToInt().coerceIn(SpectrumStart, SpectrumEnd)); true }
        }.pointerInput(boundaries) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var selected = currentMinute.coerceIn(SpectrumStart, SpectrumEnd)
                fun move(y: Float) {
                    val padding = 14.dp.toPx()
                    val next = (SpectrumStart + (SpectrumEnd - SpectrumStart) *
                        ((y - padding) / (size.height - padding * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)).roundToInt()
                    if (boundaries.any { it > minOf(selected, next) && it <= maxOf(selected, next) }) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    selected = next
                    timeCallback(next)
                }
                down.consume()
                dragging = true
                scrubCallback(true)
                try {
                    move(down.position.y)
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed && event.changes.size > 1) break
                        move(change.position.y)
                        change.consume()
                    } while (change.pressed)
                } finally {
                    dragging = false
                    scrubCallback(false)
                }
            }
        }
    ) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val top = 14.dp.toPx()
            val length = size.height - top * 2
            val width = 5.dp.toPx()
            val shortTick = 15.dp.toPx()
            val longTick = 19.dp.toPx()
            val tickStart = 11.dp.toPx()
            val tickWidth = 1.dp.toPx()
            val tickYs = FloatArray(17) { top + it * length / 16 }
            val gradient = Brush.verticalGradient(palette.stops, top, length + top)
            val gradientStart = Offset(3.dp.toPx(), top)
            val gradientSize = Size(width, length)
            val lightInk = ContrastPolarityEngine.fromLuminance(0f)
            val darkInk = ContrastPolarityEngine.fromLuminance(1f)
            val rail = obtainGraphicsLayer()
            var recordedMask = -1

            fun inkAt(y: Float) = ContrastPolarityEngine.on(field.colorAt(
                (origin.x + top) / field.rootSize.width.coerceAtLeast(1),
                (origin.y + y) / field.rootSize.height.coerceAtLeast(1)
            ))
            val tickMask = derivedStateOf(structuralEqualityPolicy()) {
                var mask = 0
                for (tick in tickYs.indices) {
                    if (inkAt(tickYs[tick]) == darkInk) mask = mask or (1 shl tick)
                }
                mask
            }
            onDrawBehind {
                val mask = tickMask.value
                if (recordedMask != mask) {
                    rail.record {
                        drawRect(gradient, gradientStart, gradientSize)
                        for (tick in tickYs.indices) {
                            val y = tickYs[tick]
                            val major = tick % 4 == 0
                            val ink = if (mask and (1 shl tick) != 0) darkInk else lightInk
                            drawLine(
                                ink.color.copy(alpha = ink.hairline + if (major) .25f else 0f),
                                Offset(tickStart, y), Offset(if (major) longTick else shortTick, y), tickWidth
                            )
                        }
                    }
                    recordedMask = mask
                }
                drawLayer(rail)
                val y = top + length * if (dragging) draggedFraction else animated.value.coerceIn(0f, 1f)
                val ink = inkAt(y)
                drawLine(ink.color, Offset(2.dp.toPx(), y), Offset(20.dp.toPx(), y), 2.dp.toPx(), StrokeCap.Round)
                drawCircle(ink.color, 2.dp.toPx(), Offset(20.dp.toPx(), y))
            }
        })
        val labels = listOf("06:00", "10:15", "14:30", "18:45", "23:00")
        Column(Modifier.fillMaxHeight().padding(start = 22.dp, top = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
            labels.forEach {
                val (ink, measure) = localInk(defaultY = .54f)
                Telemetry(it, 9.sp, measure, color = ink.color)
            }
        }
    }
}

private fun Modifier.verticalPoster() = layout { measurable, constraints ->
    val child = measurable.measure(Constraints(maxWidth = constraints.maxHeight, maxHeight = constraints.maxWidth))
    layout(child.height, child.width) {
        child.placeWithLayer((child.height - child.width) / 2, (child.width - child.height) / 2) {
            rotationZ = -90f
        }
    }
}
