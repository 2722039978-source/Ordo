package com.ordo.app.widget

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.CheckboxDefaults
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.unit.ColorProvider
import com.ordo.app.core.designsystem.deadlineLabel
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.shortDateFormat
import com.ordo.app.feature.shell.OrdoMode
import java.util.Locale
import kotlinx.coroutines.CancellationException

abstract class OrdoGlanceWidget : GlanceAppWidget() {
    final override val sizeMode = SizeMode.Exact

    final override suspend fun provideGlance(context: Context, id: GlanceId) {
        val scheduler = context.widgetEntryPoint().widgetScheduler()
        val initial = scheduler.attach()
        provideContent {
            val current by scheduler.poster.collectAsState()
            Render(current ?: initial)
        }
    }

    final override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        val systemId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        context.widgetEntryPoint().widgetScheduler().onDeleted(systemId)
    }

    @Composable
    internal abstract fun Render(poster: WidgetPoster)
}

class NextClassTicketReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = NextClassTicketWidget()
}

class SpectrumTimelineReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = SpectrumTimelineWidget()
}

class MatrixDdlBoardReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = MatrixDdlBoardWidget()
}

class NextClassTicketWidget : OrdoGlanceWidget() {
    @Composable
    internal override fun Render(poster: WidgetPoster) {
        val course = poster.primary?.course
        val header = poster.bandAt(0.14f)
        val center = poster.bandAt(0.48f)
        val footer = poster.bandAt(0.85f)
        val compact = LocalSize.current.height < 135.dp
        WidgetFrame(poster, OrdoMode.STREAM) {
            Column(GlanceModifier.fillMaxSize().padding(if (compact) 7.dp else 10.dp)) {
                Row(
                    GlanceModifier.fillMaxWidth().band(header).padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WidgetLabel(poster.primaryLabel, header.ink, 9, GlanceModifier.defaultWeight(), mono = true, bold = true)
                    WidgetLabel(
                        "${poster.weatherVector.widgetSymbol()} ${poster.weather.temperatureC}°",
                        header.ink, 10,
                        GlanceModifier.semantics {
                            contentDescription = "${poster.weather.description}，${poster.weather.temperatureC} 摄氏度"
                        },
                        mono = true, bold = true,
                    )
                }
                Spacer(GlanceModifier.height(4.dp))
                Box(
                    GlanceModifier.defaultWeight().fillMaxWidth().band(center).padding(horizontal = 5.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    WidgetLabel(course?.title ?: "近期无课", center.ink, if (compact) 15 else 19, maxLines = 2, bold = true)
                }
                Spacer(GlanceModifier.height(4.dp))
                Row(
                    GlanceModifier.fillMaxWidth().band(footer).padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val location = course?.location?.ifBlank { minutesLabel(course.startMinutes) }
                    WidgetLabel(location ?: "打开光谱流", footer.ink, 10, GlanceModifier.defaultWeight(), mono = true)
                    if (poster.hasRainAlert) WidgetLabel("● 雨", footer.ink, 9, mono = true, bold = true)
                }
            }
        }
    }
}

class SpectrumTimelineWidget : OrdoGlanceWidget() {
    @Composable
    internal override fun Render(poster: WidgetPoster) {
        val head = poster.bandAt(0.30f)
        val lower = poster.bandAt(0.78f)
        val compact = LocalSize.current.height < 136.dp
        WidgetFrame(poster, OrdoMode.MATRIX) {
            Row(GlanceModifier.fillMaxSize().padding(if (compact) 7.dp else 10.dp)) {
                SpectrumRail(poster)
                Spacer(GlanceModifier.width(5.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                    Column(GlanceModifier.defaultWeight().fillMaxWidth().band(head).padding(6.dp)) {
                        WidgetLabel(poster.primaryLabel, head.ink, 10, mono = true, bold = true)
                        Spacer(GlanceModifier.height(2.dp))
                        WidgetLabel(poster.primary?.course?.title ?: "近期无课", head.ink,
                            if (compact) 15 else 18, maxLines = 2, bold = true)
                    }
                    Spacer(GlanceModifier.height(4.dp))
                    val task = poster.nearestDdl
                    WidgetLabel(
                        if (task == null) "无待办" else "DDL ${deadlineLabel(task, poster.now)} · ${task.title}",
                        lower.ink, 10, GlanceModifier.fillMaxWidth().band(lower).padding(horizontal = 5.dp, vertical = 4.dp),
                        mono = true, bold = true,
                    )
                }
                Spacer(GlanceModifier.width(5.dp))
                Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                    Column(GlanceModifier.defaultWeight().fillMaxWidth().band(head).padding(5.dp)) {
                        WidgetLabel("接下来", head.ink, 9, bold = true)
                        if (poster.followingCourses.isEmpty()) {
                            WidgetLabel("暂无课程", head.ink, 11)
                        }
                        for (occurrence in poster.followingCourses) {
                            val time = if (occurrence.date == poster.today) minutesLabel(occurrence.course.startMinutes)
                                else occurrence.date.format(shortDateFormat)
                            WidgetLabel("$time ${occurrence.course.title}", head.ink, 11)
                        }
                    }
                    Spacer(GlanceModifier.height(4.dp))
                    HourStrip(poster, lower)
                }
            }
        }
    }
}

class MatrixDdlBoardWidget : OrdoGlanceWidget() {
    @Composable
    internal override fun Render(poster: WidgetPoster) {
        val header = poster.bandAt(0.11f)
        val exam = poster.bandAt(0.22f)
        val timeline = poster.bandAt(0.41f)
        val size = LocalSize.current
        val rowHeight = if (size.height < 270.dp) 38.dp else 43.dp
        WidgetFrame(poster, OrdoMode.HUB) {
            Column(GlanceModifier.fillMaxSize().padding(10.dp)) {
                Row(GlanceModifier.fillMaxWidth().band(header).padding(horizontal = 6.dp, vertical = 3.dp)) {
                    WidgetLabel(poster.weekLabel, header.ink, 10, GlanceModifier.defaultWeight(), mono = true, bold = true)
                    WidgetLabel(poster.settings.palette.name.uppercase(Locale.ROOT), header.ink, 9, mono = true)
                }
                Spacer(GlanceModifier.height(4.dp))
                Row(
                    GlanceModifier.fillMaxWidth().band(exam).padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WidgetLabel(poster.examLabel, exam.ink, 16, mono = true, bold = true)
                    if (poster.exam != null) {
                        Spacer(GlanceModifier.width(6.dp))
                        WidgetLabel(poster.exam.title, exam.ink, 11, GlanceModifier.defaultWeight())
                    }
                }
                Spacer(GlanceModifier.height(5.dp))
                Row(GlanceModifier.fillMaxWidth().band(timeline).padding(horizontal = 6.dp, vertical = 3.dp)) {
                    Box(GlanceModifier.width(2.dp).height(if (poster.remainingToday.size > 1) 29.dp else 15.dp)
                        .background(ColorProvider(timeline.ink.copy(alpha = 0.5f)))) {}
                    Spacer(GlanceModifier.width(5.dp))
                    Column(GlanceModifier.defaultWeight()) {
                        if (poster.remainingToday.isEmpty()) {
                            WidgetLabel("今日无余课", timeline.ink, 11)
                        }
                        for (item in poster.remainingToday) {
                            WidgetLabel("${minutesLabel(item.startMinutes)} ${item.title}", timeline.ink, 11)
                        }
                    }
                }
                Spacer(GlanceModifier.height(5.dp))
                Column(GlanceModifier.fillMaxWidth()) {
                    if (poster.boardTasks.isEmpty()) {
                        val band = poster.bandAt(0.68f)
                        WidgetLabel("暂无待办", band.ink, 12, GlanceModifier.fillMaxWidth().band(band).padding(6.dp))
                    }
                    for ((index, task) in poster.boardTasks.withIndex()) {
                        val band = poster.bandAt(0.60f + 0.16f * index)
                        val label = "${task.title} · ${deadlineLabel(task, poster.now)}"
                        CheckBox(
                            checked = task.isCompleted,
                            onCheckedChange = actionRunCallback<WidgetToggleTask>(
                                actionParametersOf(WidgetTaskId to task.id),
                            ),
                            modifier = GlanceModifier.fillMaxWidth().height(rowHeight).band(band).padding(horizontal = 3.dp),
                            text = label,
                            style = labelStyle(band.ink, 12),
                            colors = CheckboxDefaults.colors(ColorProvider(band.ink), ColorProvider(band.ink)),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpectrumRail(poster: WidgetPoster) {
    Column(GlanceModifier.fillMaxHeight().width(4.dp)) {
        for (stop in poster.settings.palette.stops) {
            Box(GlanceModifier.defaultWeight().fillMaxWidth().background(ColorProvider(stop))) {}
        }
    }
}

@Composable
private fun HourStrip(poster: WidgetPoster, band: WidgetBand) {
    Row(GlanceModifier.fillMaxWidth().band(band).padding(horizontal = 2.dp, vertical = 2.dp)) {
        if (poster.weatherStrip.isEmpty()) {
            WidgetLabel("${poster.weatherVector.widgetSymbol()} ${poster.weather.temperatureC}°",
                band.ink, 10, GlanceModifier.padding(2.dp), mono = true)
        }
        for (hour in poster.weatherStrip) {
            Column(
                GlanceModifier.defaultWeight().padding(horizontal = 1.dp)
                    .semantics {
                        contentDescription = "${minutesLabel(hour.minute)}，${hour.tempC} 摄氏度，降水概率 ${hour.precipProb}%"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WidgetLabel(minutesLabel(hour.minute), band.ink, 9, mono = true)
                WidgetLabel("${hour.tempC}°·${hour.precipProb}%", band.ink, 9, mono = true, bold = true)
            }
        }
    }
}

private val WidgetTaskId = ActionParameters.Key<Long>("ordo.widget.task")

class WidgetToggleTask : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[WidgetTaskId] ?: return
        val dependencies = context.widgetEntryPoint()
        dependencies.scheduleStore().toggleTask(id)
        val scheduler = dependencies.widgetScheduler()
        try {
            scheduler.refreshNow()
        } catch (cancelled: CancellationException) {
            scheduler.requestRefresh()
            throw cancelled
        } catch (error: Exception) {
            Log.w(WidgetScheduler.LogTag, "Deferring refresh after a widget task change", error)
            scheduler.requestRefresh()
        }
    }
}
