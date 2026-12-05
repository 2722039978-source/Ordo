package com.ordo.app.feature.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.database.CourseEntity
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.GlassPanel
import com.ordo.app.core.designsystem.Telemetry
import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.motion.OrdoSharedKeys
import com.ordo.app.feature.shell.SceneTransition

@Composable
fun WeatherCourseChart(
    day: ForecastDay, courses: List<CourseEntity>, minute: Int, palette: AtmosphericPalette,
    transition: SceneTransition, open: (CourseEntity) -> Unit
) {
    GlassPanel(palette, Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val ink = LocalContentColor.current
            Text("24 小时天气与课程", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Telemetry("温度 ${day.minC}°–${day.maxC}°", 11.sp, color = ink.copy(alpha = .8f))
                Text("柱状 · 降水概率", fontSize = 11.sp, color = ink.copy(alpha = .8f))
            }
            Box(transition.anchor(OrdoSharedKeys.SpectrumRail, Modifier.fillMaxWidth().height(119.dp))
                .semantics { contentDescription = "全天温度最低 ${day.minC} 度，最高 ${day.maxC} 度的逐时曲线与降水概率" }
                .drawWithCache {
                    val high = day.hours.maxOfOrNull { it.tempC } ?: day.maxC
                    val low = day.hours.minOfOrNull { it.tempC } ?: day.minC
                    val range = (high - low).coerceAtLeast(1)
                    val top = 9.dp.toPx()
                    val bottom = size.height - top
                    val temperatures = day.hours.map {
                        Offset(size.width * it.minute / 1440f, bottom - (bottom - top) * (it.tempC - low) / range)
                    }
                    val points = temperatures.lastOrNull()?.let { temperatures + Offset(size.width, it.y) }.orEmpty()
                    val curve = Path()
                    if (points.isNotEmpty()) curve.moveTo(points.first().x, points.first().y)
                    for (i in 0 until points.lastIndex) {
                        val p0 = points[(i - 1).coerceAtLeast(0)]
                        val p1 = points[i]
                        val p2 = points[i + 1]
                        val p3 = points[(i + 2).coerceAtMost(points.lastIndex)]
                        val first = p1 + (p2 - p0) / 6f
                        val second = p2 - (p3 - p1) / 6f
                        curve.cubicTo(first.x, first.y.coerceIn(top, bottom), second.x, second.y.coerceIn(top, bottom), p2.x, p2.y)
                    }
                    val spectrum = Brush.horizontalGradient(palette.stops)
                    onDrawBehind {
                        for (j in 0..4) {
                            val y = size.height * j / 4
                            drawLine(ink.copy(alpha = .14f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                        }
                        day.hours.forEach { point ->
                            val h = point.precipProb.coerceIn(0, 100) / 100f * size.height
                            drawRect(palette.stops[2].copy(alpha = .31f),
                                Offset(size.width * point.minute / 1440f, size.height - h), Size(size.width / 30f, h))
                        }
                        drawPath(curve, ink.copy(alpha = .45f), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(curve, spectrum, style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
                        val x = size.width * minute / 1440f
                        drawLine(ink.copy(alpha = .44f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach {
                    Telemetry(it, 9.sp, color = ink.copy(alpha = .80f))
                }
            }
            if (courses.isEmpty()) Text("今天没有课程", fontSize = 12.sp, color = ink.copy(alpha = .8f))
            else CourseTimeline(courses, palette, open)
        }
    }
}

@Composable
private fun CourseTimeline(courses: List<CourseEntity>, palette: AtmosphericPalette, open: (CourseEntity) -> Unit) {
    val lanes = mutableListOf<Int>()
    val placed = courses.sortedBy { it.startMinutes }.map { course ->
        val free = lanes.indexOfFirst { course.startMinutes >= it }
        val index = if (free < 0) lanes.size.also { lanes.add(course.endMinutes) } else free.also { lanes[it] = course.endMinutes }
        course to index
    }
    val ink = LocalContentColor.current
    BoxWithConstraints(Modifier.fillMaxWidth().height(24.dp * lanes.size)) {
        placed.forEach { (course, lane) ->
            val x = maxWidth * (course.startMinutes / 1440f)
            val width = (maxWidth * ((course.endMinutes - course.startMinutes) / 1440f)).coerceAtLeast(6.dp)
            Box(
                Modifier.offset(x = x, y = 24.dp * lane).width(width.coerceAtMost(maxWidth - x)).height(21.dp)
                    .clip(RoundedCornerShape(50)).background(palette.courseFill(course.paletteStopIndex, false))
                    .clickable(role = Role.Button, onClick = { open(course) }).semantics {
                        contentDescription = "${course.title}，${minutesLabel(course.startMinutes)}至${minutesLabel(course.endMinutes)}"
                    }, contentAlignment = Alignment.Center
            ) {
                Text(course.title, Modifier.padding(horizontal = 2.dp), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ink)
            }
        }
    }
}
