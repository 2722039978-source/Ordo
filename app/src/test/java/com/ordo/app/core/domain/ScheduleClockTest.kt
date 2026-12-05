package com.ordo.app.core.domain

import com.ordo.app.core.database.CourseEntity
import com.ordo.app.core.database.DemoSchedule
import com.ordo.app.core.database.StoredSchedule
import com.ordo.app.core.database.nextBoundary
import com.ordo.app.core.database.primaryCourse
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleClockTest {
    private val monday = LocalDate.of(2026, 11, 30)
    private val course = CourseEntity(
        id = 2, title = "视觉设计", shortCode = "", location = "", instructor = "",
        dayOfWeek = 1, startNode = 1, endNode = 1, startMinutes = 480, endMinutes = 530,
        weeksJson = "[14,16]", weekLabel = "第14、16周", paletteStopIndex = 0, isOutdoor = false
    )
    private val data = StoredSchedule(DemoSchedule.term(monday), listOf(course), emptyList())

    @Test fun weekBoundaryAndExactEnd() {
        assertEquals(14, weekNumber(data.term.date(), monday))
        assertEquals(15, weekNumber(data.term.date(), monday.plusWeeks(1)))
        assertTrue(data.primaryCourse(monday, 480)?.active == true)
        assertEquals(monday.plusWeeks(2), data.primaryCourse(monday, 530)?.date)
        assertNull(data.primaryCourse(monday.plusWeeks(3), 480))
    }

    @Test fun nextBoundaryFollowsStartEndThenDateRollover() {
        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals(monday.atTime(8, 0).atZone(zone), data.nextBoundary(monday.atTime(7, 59).atZone(zone)))
        assertEquals(monday.atTime(8, 50).atZone(zone), data.nextBoundary(monday.atTime(8, 0).atZone(zone)))
        assertEquals(monday.plusDays(1).atStartOfDay(zone), data.nextBoundary(monday.atTime(8, 50).atZone(zone)))
    }

    @Test fun repeatedHourChoosesAnUpcomingInstant() {
        val sunday = LocalDate.of(2026, 11, 1)
        val zone = ZoneId.of("America/Los_Angeles")
        val nightCourse = course.copy(dayOfWeek = 7, startMinutes = 70, endMinutes = 100)
        val autumn = StoredSchedule(DemoSchedule.term(sunday), listOf(nightCourse), emptyList())
        val firstHour = sunday.atTime(1, 45).atZone(zone).withEarlierOffsetAtOverlap()
        assertEquals(sunday.atTime(1, 10).atZone(zone).withLaterOffsetAtOverlap(), autumn.nextBoundary(firstHour))
    }
}
