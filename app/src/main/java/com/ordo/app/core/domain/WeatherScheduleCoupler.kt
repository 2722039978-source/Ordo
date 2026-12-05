package com.ordo.app.core.domain

import kotlinx.serialization.Serializable

enum class WeatherVector(val label: String) {
    CLEAR("晴朗"), RAIN("降雨"), DUSK("薄暮"), FOG("雾"), WIND("大风")
}

@Serializable
data class HourWeather(
    val minute: Int,
    val tempC: Int,
    val feelsLikeC: Int,
    val precipProb: Int,
    val aqi: Int?,
    val windKph: Int
)

@Serializable
data class ForecastDay(
    val date: String,
    val description: String,
    val minC: Int,
    val maxC: Int,
    val hours: List<HourWeather> = emptyList()
)

data class CourseWeatherWindow(
    val startMinutes: Int,
    val endMinutes: Int,
    val outdoor: Boolean,
    val firstToday: Boolean = false
)

enum class WeatherWarning(val priority: Int, val isRain: Boolean = false) {
    CommuteRain(4, true), OutdoorRain(5, true), OutdoorAir(6), OutdoorWind(7), LayerUp(2)
}

data class ScheduleWeatherAlert(val kind: WeatherWarning, val message: String)

object WeatherScheduleCoupler {
    private val outdoorWords = Regex("体育|户外|操场|写生|测绘|\\bPE\\b|field", RegexOption.IGNORE_CASE)

    fun isOutdoor(title: String, location: String): Boolean = outdoorWords.containsMatchIn("$title $location")

    fun evaluate(course: CourseWeatherWindow, hours: List<HourWeather>): List<ScheduleWeatherAlert> {
        if (hours.isEmpty()) return emptyList()
        val commuteStart = course.startMinutes - 30
        val commuteEnd = course.endMinutes + 20
        val commute = hours.filter { it.minute in commuteStart..commuteEnd }
        val inClass = hours.filter { it.minute in course.startMinutes..course.endMinutes }
        return buildList {
            val rain = commute.maxOfOrNull { it.precipProb } ?: 0
            if (rain >= 50) {
                add(ScheduleWeatherAlert(WeatherWarning.CommuteRain, "通勤降雨 $rain%，出门带伞"))
            }
            if (course.outdoor) {
                val outdoorRain = inClass.maxOfOrNull { it.precipProb } ?: 0
                val outdoorAir = inClass.mapNotNull { it.aqi }.maxOrNull() ?: 0
                val outdoorWind = inClass.maxOfOrNull { it.windKph } ?: 0
                if (outdoorRain >= 30) {
                    add(ScheduleWeatherAlert(WeatherWarning.OutdoorRain, "户外课降雨 $outdoorRain%，准备雨具"))
                }
                if (outdoorAir >= 120) {
                    add(ScheduleWeatherAlert(WeatherWarning.OutdoorAir, "户外课 AQI $outdoorAir，留意运动强度"))
                }
                if (outdoorWind >= 25) {
                    add(ScheduleWeatherAlert(WeatherWarning.OutdoorWind, "户外课阵风 $outdoorWind km/h，留意器材"))
                }
            }
            val first = hours.lastOrNull { it.minute <= course.startMinutes } ?: hours.first()
            val delta = hours.maxOf { it.feelsLikeC } - first.feelsLikeC
            if (course.firstToday && delta >= 7) {
                add(ScheduleWeatherAlert(WeatherWarning.LayerUp, "首节与全天峰值体感相差 ${delta}°C，建议分层穿搭"))
            }
        }.sortedByDescending { it.kind.priority }
    }

}
