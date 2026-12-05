package com.ordo.app.core.domain

import com.ordo.app.core.network.WeatherPresets
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherPresetTest {
    @Test fun allOfflineScenesHaveCompleteHourlyAndDailyData() {
        val today = LocalDate.of(2026, 12, 5)
        val forecasts = WeatherPresets.all(today, 100)
        assertEquals(WeatherVector.entries.toSet(), forecasts.map { it.vectorValue() }.toSet())
        forecasts.forEach { scene ->
            val days = scene.days()
            assertEquals((0..6).map { today.plusDays(it.toLong()).toString() }, days.map { it.date })
            days.forEach {
                assertEquals((0..23).map { hour -> hour * 60 }, it.hours.map(HourWeather::minute))
                assertTrue(it.hours.all { hour -> hour.precipProb in 0..100 && hour.aqi != null })
                assertEquals(it.minC, it.hours.minOf(HourWeather::tempC))
                assertEquals(it.maxC, it.hours.maxOf(HourWeather::tempC))
            }
        }
    }
}
