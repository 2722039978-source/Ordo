package com.ordo.app.core.network

import com.ordo.app.core.database.WeatherForecastEntity
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherRefreshTest {
    private val morning = ZonedDateTime.parse("2026-12-11T09:30:00+08:00[Asia/Shanghai]")

    @Test
    fun cacheIsFreshForThirtyMinutesOnTheSameDay() {
        val fetchedAt = morning.minusMinutes(30)
        assertFalse(cache(fetchedAt).needsLiveRefresh(morning))
        assertTrue(cache(fetchedAt.minusSeconds(1)).needsLiveRefresh(morning))
    }

    @Test
    fun localMidnightInvalidatesEvenARecentFetch() {
        val afterMidnight = morning.withHour(0).withMinute(5)
        val beforeMidnight = afterMidnight.minusMinutes(10)
        assertTrue(cache(beforeMidnight, afterMidnight.toLocalDate()).needsLiveRefresh(afterMidnight))
    }

    @Test
    fun absentCacheOrAnOutdatedForecastStartNeedsRefresh() {
        val missing: WeatherForecastEntity? = null
        assertTrue(missing.needsLiveRefresh(morning))
        assertTrue(cache(morning, morning.toLocalDate().minusDays(1)).needsLiveRefresh(morning))
        assertTrue(cache(morning).copy(daysJson = "[]").needsLiveRefresh(morning))
    }

    private fun cache(fetchedAt: ZonedDateTime, start: LocalDate = fetchedAt.toLocalDate()): WeatherForecastEntity =
        WeatherPresets.all(start, fetchedAt.toInstant().toEpochMilli()).first().copy(id = LIVE_WEATHER)
}
