package com.ordo.app.core.network

import com.ordo.app.core.database.OrdoJson
import com.ordo.app.core.database.WeatherForecastEntity
import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.HourWeather
import com.ordo.app.core.domain.WeatherVector
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

internal object WeatherPresets {
    private data class Profile(
        val vector: WeatherVector, val text: String, val feels: Int, val air: Int,
        val deg: Float, val wind: Int, val humidity: Int, val uv: Int,
        val visibility: Float, val pressure: Int, val aqi: Int, val amplitude: Int
    )

    private val profiles = listOf(
        Profile(WeatherVector.CLEAR, "晴，午后回暖", 9, 12, 110f, 9, 44, 5, 12f, 1018, 32, 7),
        Profile(WeatherVector.RAIN, "间歇小雨，路面湿滑", 5, 8, 45f, 14, 91, 1, 3f, 1001, 49, 3),
        Profile(WeatherVector.DUSK, "多云，暮色渐浓", 6, 8, 45f, 10, 76, 1, 3f, 1005, 42, 6),
        Profile(WeatherVector.FOG, "低云有雾，能见度偏低", 3, 5, 5f, 4, 96, 1, 0.7f, 1012, 128, 4),
        Profile(WeatherVector.WIND, "西北风，午后阵风", 1, 7, 318f, 30, 49, 3, 8f, 1025, 68, 5)
    )

    fun all(today: LocalDate, updatedAt: Long): List<WeatherForecastEntity> = profiles.map { p ->
        val days = (0..6).map { day ->
            val hours = (0..23).map { hour ->
                val warm = (cos((hour - 15) * PI / 12) * p.amplitude).roundToInt()
                val shower = when {
                    p.vector == WeatherVector.RAIN && hour in 7..12 -> 76 + day % 3 * 4
                    p.vector == WeatherVector.RAIN && hour in 15..18 -> 62
                    p.vector == WeatherVector.WIND && hour in 14..16 -> 34
                    p.vector == WeatherVector.FOG -> 22
                    else -> (hour * 7 + day * 9) % 23
                }
                HourWeather(
                    hour * 60, p.air + warm - day % 3, p.feels + warm - day % 3,
                    (shower - day * 2).coerceAtLeast(0), p.aqi + day % 3 * 2,
                    p.wind + if (hour in 12..18) 3 else 0
                )
            }
            ForecastDay(
                today.plusDays(day.toLong()).toString(),
                if (day == 0) p.vector.label else when (day) {
                    2, 5 -> "多云"
                    3, 6 -> "晴"
                    else -> p.vector.label
                }, hours.minOf { it.tempC }, hours.maxOf { it.tempC }, hours
            )
        }
        WeatherForecastEntity(
            p.vector.name, p.vector.name, "高陵区", p.text, p.feels, p.air,
            p.deg, p.wind, beaufort(p.wind), p.humidity, p.uv, p.visibility, p.pressure, p.aqi,
            updatedAt, OrdoJson.encodeToString(days)
        )
    }
}

internal fun beaufort(kph: Int): Int {
    val bounds = intArrayOf(2, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118)
    return bounds.indexOfFirst { kph < it }.let { if (it < 0) 12 else it }
}
