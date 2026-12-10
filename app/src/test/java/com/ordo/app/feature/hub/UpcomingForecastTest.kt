package com.ordo.app.feature.hub

import com.ordo.app.core.domain.ForecastDay
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class UpcomingForecastTest {
    private val today = LocalDate.of(2026, 12, 11)
    private val yesterday = ForecastDay("2026-12-10", "晴", 4, 14)
    private val current = ForecastDay("2026-12-11", "多云", 5, 13)
    private val tomorrow = ForecastDay("2026-12-12", "阵雨", 6, 12)

    @Test
    fun collapsedForecastStartsWithTodayAfterMidnight() {
        val forecasts = listOf(yesterday, current, tomorrow)
        assertEquals(listOf(current, tomorrow), forecasts.upcomingFrom(today).take(2))
        assertEquals(listOf(tomorrow), forecasts.upcomingFrom(today.plusDays(1)))
    }

    @Test
    fun keepsOldForecastsOnlyWhenThereAreNoUpcomingDates() {
        assertEquals(listOf(yesterday), listOf(yesterday).upcomingFrom(today))
        assertEquals(emptyList<ForecastDay>(), emptyList<ForecastDay>().upcomingFrom(today))
    }
}
