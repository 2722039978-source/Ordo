package com.ordo.app.widget

import com.ordo.app.core.database.CourseOccurrence
import com.ordo.app.core.database.OrdoSettings
import com.ordo.app.core.database.StoredSchedule
import com.ordo.app.core.database.WeatherForecastEntity
import com.ordo.app.core.database.alertsFor
import com.ordo.app.core.database.coursesOn
import com.ordo.app.core.database.primaryCourse
import com.ordo.app.core.designsystem.examCountdown
import com.ordo.app.core.domain.SpectrumEnd
import com.ordo.app.core.domain.SpectrumStart
import com.ordo.app.core.domain.WeatherVector
import com.ordo.app.core.domain.minutesLabel
import com.ordo.app.core.domain.minutesOfDay
import com.ordo.app.core.domain.shortDateFormat
import com.ordo.app.core.domain.weekNumber
import java.time.ZonedDateTime
import java.util.Locale

internal data class WidgetPoster(
    val schedule: StoredSchedule,
    val settings: OrdoSettings,
    val weather: WeatherForecastEntity,
    val now: ZonedDateTime,
) {
    val today = now.toLocalDate()
    val minute = minutesOfDay(now.hour, now.minute)
    val phase = ((minute - SpectrumStart).toFloat() / (SpectrumEnd - SpectrumStart)).coerceIn(0f, 1f)
    val weatherVector = weather.vectorValue()
    val primary = schedule.primaryCourse(today, minute)
    val remainingToday = schedule.coursesOn(today).filter { it.endMinutes > minute }.take(2)
    val followingCourses = followingCourses()

    private val epoch = now.toInstant().toEpochMilli()
    private val forecasts = weather.days()
    private val due = schedule.tasks.filterNot { it.isExam }.sortedWith(
        compareBy({ it.dueEpochMillis }, { -it.priority }, { it.id }),
    )
    val boardTasks = due.sortedBy { it.isCompleted && it.dueEpochMillis < now.minusDays(1).toInstant().toEpochMilli() }
        .take(3)
    val nearestDdl = due.firstOrNull { !it.isCompleted }
    val exam = schedule.tasks.filter {
        it.isExam && !it.isCompleted && (it.endEpochMillis ?: it.dueEpochMillis) >= epoch
    }.minByOrNull { it.dueEpochMillis }

    val weatherStrip = forecasts.firstOrNull { it.date == today.toString() }?.hours.orEmpty()
        .sortedBy { it.minute }.dropWhile { it.minute < now.hour * 60 }.take(3)
    val hasRainAlert = primary?.let { occurrence ->
        forecasts.firstOrNull { it.date == occurrence.date.toString() }
            ?.let { schedule.alertsFor(occurrence.course, it).any { alert -> alert.kind.isRain } }
    } == true

    val weekLabel: String
        get() {
            val weeks = schedule.term.totalWeeks
            val week = weekNumber(schedule.term.date(), today)
            return when {
                week < 1 -> "尚未开学"
                week > weeks -> "学期已结束"
                else -> String.format(Locale.ROOT, "WK %02d / %02d", week, weeks)
            }
        }

    val primaryLabel: String
        get() {
            val occurrence = primary ?: return "课表"
            if (occurrence.active) return "上课中"
            if (occurrence.date == today.plusDays(1)) return "明日"
            if (occurrence.date != today) return occurrence.date.format(shortDateFormat)
            val until = occurrence.course.startMinutes - minute
            return if (until in 1..99) "NEXT ${until}m" else minutesLabel(occurrence.course.startMinutes)
        }

    val examLabel: String
        get() = exam?.let { "EXAM " + examCountdown(it, now) } ?: "近期无考试"

    private fun followingCourses(): List<CourseOccurrence> {
        val termStart = schedule.term.date()
        return schedule.courses.asSequence().flatMap { course ->
            course.weeks().asSequence().map { week ->
                CourseOccurrence(course, termStart.plusWeeks(week - 1L).plusDays(course.dayOfWeek - 1L))
            }
        }.filter { it.date.isAfter(today) || (it.date == today && it.course.startMinutes > minute) }
            .filterNot { it.date == primary?.date && it.course.id == primary?.course?.id }
            .sortedWith(compareBy({ it.date }, { it.course.startMinutes }, { it.course.id }))
            .take(2).toList()
    }
}

internal fun WeatherVector.widgetSymbol(): String = when (this) {
    WeatherVector.CLEAR -> "☀"
    WeatherVector.RAIN -> "☂"
    WeatherVector.DUSK -> "☾"
    WeatherVector.FOG -> "≋"
    WeatherVector.WIND -> "↝"
}
