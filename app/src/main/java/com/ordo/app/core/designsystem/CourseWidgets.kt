package com.ordo.app.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ordo.app.core.database.DdlTaskEntity
import com.ordo.app.core.motion.OrdoSprings
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

fun taskDayCount(task: DdlTaskEntity, now: ZonedDateTime): Long =
    ChronoUnit.DAYS.between(now.toLocalDate(), Instant.ofEpochMilli(task.dueEpochMillis).atZone(now.zone).toLocalDate())

fun examCountdown(task: DdlTaskEntity, now: ZonedDateTime): String {
    val days = taskDayCount(task, now)
    return if (days < 0) "已结束" else String.format(Locale.ROOT, "D-%02d", days)
}

fun deadlineLabel(task: DdlTaskEntity, now: ZonedDateTime): String =
    when (val days = taskDayCount(task, now)) {
        0L -> if (task.dueEpochMillis < now.toInstant().toEpochMilli()) "已逾期" else "今天"
        1L -> "明天"
        in Long.MIN_VALUE..-1L -> "已逾期"
        else -> "${days}天"
    }

fun feelsLabel(temp: Int) = when {
    temp <= 0 -> "寒冷"
    temp < 10 -> "微凉"
    temp < 19 -> "凉爽"
    temp < 27 -> "舒适"
    temp < 34 -> "炎热"
    else -> "酷热"
}

@Composable
fun DdlPill(
    task: DdlTaskEntity, palette: AtmosphericPalette, stop: Int, now: ZonedDateTime,
    onPulse: (Offset) -> Unit, toggle: () -> Unit, modifier: Modifier = Modifier,
    anchored: Boolean = false
) {
    val fill = palette.courseFill(stop, active = false).copy(alpha = if (anchored) 0.54f else 0.74f)
    val (sampled, measure) = localInk(fill, 0.82f)
    val ink = if (anchored) LocalContentColor.current else sampled.color
    var point by remember { mutableStateOf(Offset.Zero) }
    val haptics = LocalHapticFeedback.current
    val progress by animateFloatAsState(if (task.isCompleted) 1f else 0f, OrdoSprings.MatrixRipple.spec(), label = "待办删除线")
    val shape = RoundedCornerShape(50)
    Row(
        modifier.fillMaxWidth().then(measure).heightIn(min = 44.dp)
            .background(fill, shape).border(1.dp, ink.copy(alpha = .19f), shape)
            .toggleable(value = task.isCompleted, role = Role.Checkbox, onValueChange = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPulse(point)
                toggle()
            }).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val highlight = if (ContrastPolarityEngine.on(palette.stops[4]).color == ink) palette.stops[4] else ink
        Box(
            Modifier.size(19.dp).onGloballyPositioned { point = it.centerInRoot() }
                .background(highlight.copy(alpha = progress.coerceIn(0f, 1f) * .25f), CircleShape)
                .border(1.dp, ink.copy(alpha = .65f), CircleShape), contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(11.dp)) {
                val mark = ink.copy(alpha = progress.coerceIn(0f, 1f))
                drawLine(mark, Offset(1f, size.height * .52f), Offset(size.width * .4f, size.height * .8f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(mark, Offset(size.width * .4f, size.height * .8f), Offset(size.width - 1f, size.height * .21f), 1.8.dp.toPx(), StrokeCap.Round)
            }
        }
        Text(
            task.title,
            Modifier.weight(1f, fill = false).drawWithContent {
                drawContent()
                if (progress > 0f) drawLine(
                    ink.copy(alpha = .75f), Offset(0f, center.y),
                    Offset(size.width * progress.coerceIn(0f, 1f), center.y), 1.dp.toPx()
                )
            },
            color = ink.copy(alpha = 1f - progress.coerceIn(0f, 1f) * 0.27f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp
        )
        Spacer(Modifier.width(1.dp))
        Telemetry(deadlineLabel(task, now), 11.sp, color = ink.copy(alpha = .80f))
    }
}
