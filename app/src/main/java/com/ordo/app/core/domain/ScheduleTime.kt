package com.ordo.app.core.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
data class SectionTimeSlot(val node: Int, val startMinutes: Int, val endMinutes: Int)

fun defaultUniversitySections(): List<SectionTimeSlot> = listOf(
    SectionTimeSlot(1, 480, 530), SectionTimeSlot(2, 540, 590),
    SectionTimeSlot(3, 610, 660), SectionTimeSlot(4, 670, 720),
    SectionTimeSlot(5, 840, 890), SectionTimeSlot(6, 900, 950),
    SectionTimeSlot(7, 970, 1020), SectionTimeSlot(8, 1030, 1080),
    SectionTimeSlot(9, 1140, 1185), SectionTimeSlot(10, 1195, 1240),
    SectionTimeSlot(11, 1250, 1295), SectionTimeSlot(12, 1305, 1350)
)

const val SpectrumStart = 6 * 60
const val SpectrumEnd = 23 * 60

fun minutesLabel(minutes: Int): String = String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
fun minutesOfDay(hour: Int, minute: Int): Int = hour * 60 + minute
fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
fun weekNumber(termStart: LocalDate, date: LocalDate): Int =
    Math.floorDiv(ChronoUnit.DAYS.between(termStart.monday(), date), 7L).toInt() + 1

val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")
val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu/M/d")
val shortDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
