package com.ordo.app.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherScheduleCouplerTest {
    private val lesson = CourseWeatherWindow(490, 530, outdoor = false)

    @Test fun rainThresholdAndLeadLagAreInclusive() {
        fun kinds(minute: Int, chance: Int) = WeatherScheduleCoupler.evaluate(
            lesson, listOf(HourWeather(minute, 8, 8, chance, 40, 5))
        ).map { it.kind }
        assertTrue(WeatherWarning.CommuteRain in kinds(460, 50))
        assertTrue(WeatherWarning.CommuteRain in kinds(550, 50))
        assertFalse(WeatherWarning.CommuteRain in kinds(459, 100))
        assertFalse(WeatherWarning.CommuteRain in kinds(551, 100))
        assertFalse(WeatherWarning.CommuteRain in kinds(490, 49))
    }

    @Test fun firstCourseNeedsSevenDegreesDifference() {
        val hours = listOf(HourWeather(480, 6, 4, 0, 40, 5), HourWeather(840, 13, 11, 0, 40, 5))
        assertEquals(
            listOf(WeatherWarning.LayerUp),
            WeatherScheduleCoupler.evaluate(lesson.copy(firstToday = true), hours).map { it.kind }
        )
        assertTrue(WeatherScheduleCoupler.evaluate(lesson, hours).isEmpty())
        assertTrue(WeatherScheduleCoupler.evaluate(
            lesson.copy(firstToday = true), hours.mapIndexed { index, hour ->
                if (index == 1) hour.copy(feelsLikeC = 10) else hour
            }
        ).isEmpty())
    }

    @Test fun outdoorThresholdsAndKeywordBoundaries() {
        val edge = HourWeather(490, 6, 4, 30, 120, 25)
        val alerts = WeatherScheduleCoupler.evaluate(lesson.copy(outdoor = true), listOf(edge))
        assertEquals(
            setOf(WeatherWarning.OutdoorRain, WeatherWarning.OutdoorAir, WeatherWarning.OutdoorWind),
            alerts.map { it.kind }.toSet()
        )
        assertTrue(WeatherScheduleCoupler.evaluate(lesson, listOf(edge)).isEmpty())
        assertTrue(WeatherScheduleCoupler.evaluate(
            lesson.copy(outdoor = true), listOf(edge.copy(precipProb = 29, aqi = 119, windKph = 24))
        ).isEmpty())
        assertTrue(WeatherScheduleCoupler.isOutdoor("体育Ⅲ", "风雨操场"))
        assertTrue(WeatherScheduleCoupler.isOutdoor("Field Survey", ""))
        assertFalse(WeatherScheduleCoupler.isOutdoor("Open Design", "教室"))
    }
}
