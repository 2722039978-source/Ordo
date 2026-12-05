package com.ordo.app.core.database

import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.CourseWeatherWindow
import com.ordo.app.core.domain.WeatherScheduleCoupler
import com.ordo.app.core.domain.minutesOfDay
import com.ordo.app.core.domain.weekNumber
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

data class CourseOccurrence(val course: CourseEntity, val date: LocalDate, val active: Boolean = false)

fun StoredSchedule.coursesOn(date: LocalDate): List<CourseEntity> {
    val week = weekNumber(term.date(), date)
    return courses.filter { date.dayOfWeek.value == it.dayOfWeek && week in it.weeks() }.sortedBy { it.startMinutes }
}

fun StoredSchedule.primaryCourse(date: LocalDate, minute: Int, preview: Boolean = false): CourseOccurrence? {
    val matches = coursesOn(date)
    matches.firstOrNull { minute in it.startMinutes until it.endMinutes }?.let { return CourseOccurrence(it, date, true) }
    matches.firstOrNull { it.startMinutes > minute }?.let { return CourseOccurrence(it, date) }
    if (preview && matches.isNotEmpty()) return CourseOccurrence(matches.last(), date)
    return courses.mapNotNull { course ->
        val nextDate = course.weeks().asSequence()
            .map { term.date().plusWeeks(it - 1L).plusDays(course.dayOfWeek - 1L) }
            .firstOrNull { it.isAfter(date) } ?: return@mapNotNull null
        CourseOccurrence(course, nextDate)
    }.minWithOrNull(compareBy({ it.date }, { it.course.startMinutes }))
}

fun StoredSchedule.nextBoundary(now: ZonedDateTime): ZonedDateTime {
    val date = now.toLocalDate()
    val rollover = date.plusDays(1).atStartOfDay(now.zone)
    return coursesOn(date).asSequence()
        .flatMap { sequenceOf(it.startMinutes, it.endMinutes) }
        .distinct()
        .flatMap { minute ->
            val local = date.atStartOfDay().plusMinutes(minute.toLong())
            val offsets = now.zone.rules.getValidOffsets(local)
            if (offsets.isEmpty()) sequenceOf(local.atZone(now.zone))
            else offsets.asSequence().map { ZonedDateTime.ofLocal(local, now.zone, it) }
        }
        .filter { it.isAfter(now) && it.isBefore(rollover) }
        .minOrNull() ?: rollover
}

fun StoredSchedule.alertsFor(course: CourseEntity, day: ForecastDay) =
    WeatherScheduleCoupler.evaluate(
        CourseWeatherWindow(
            course.startMinutes, course.endMinutes, course.isOutdoor,
            coursesOn(LocalDate.parse(day.date)).firstOrNull()?.id == course.id
        ), day.hours
    )

fun CourseOccurrence.status(now: ZonedDateTime, previewMinute: Int? = null): String {
    if (previewMinute != null) return when {
        active -> "所选时段 · 上课中"
        course.startMinutes > previewMinute -> "所选时段 · 下一节"
        else -> "所选时段 · 已结束"
    }
    if (active) return "正在上课"
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), date)
    if (days > 0) return if (days == 1L) "明日 · 下一节" else "${days}天后 · 下一节"
    val minutes = course.startMinutes - minutesOfDay(now.hour, now.minute)
    return if (minutes >= 60) "${minutes / 60}小时${minutes % 60}分后" else "${minutes.coerceAtLeast(0)}分钟后"
}
