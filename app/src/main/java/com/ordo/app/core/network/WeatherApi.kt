package com.ordo.app.core.network

import com.ordo.app.core.database.ForecastLocation
import com.ordo.app.core.database.OrdoJson
import com.ordo.app.core.database.WeatherForecastEntity
import com.ordo.app.core.domain.ForecastDay
import com.ordo.app.core.domain.HourWeather
import com.ordo.app.core.domain.WeatherVector
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class WeatherApi @Inject constructor(private val client: OkHttpClient) {
    suspend fun load(location: ForecastLocation, zone: ZoneId): WeatherForecastEntity = coroutineScope {
        val currentNames = "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,wind_direction_10m,surface_pressure,weather_code,is_day"
        val hourlyNames = "temperature_2m,apparent_temperature,relative_humidity_2m,precipitation_probability,wind_speed_10m,visibility,uv_index"
        val weather = async {
            get("https://api.open-meteo.com/v1/forecast", location, zone, mapOf(
                "current" to currentNames, "hourly" to hourlyNames, "forecast_days" to "7",
                "daily" to "weather_code,temperature_2m_min,temperature_2m_max"
            ))
        }
        val air = async {
            try {
                val points = get("https://air-quality-api.open-meteo.com/v1/air-quality", location, zone,
                    mapOf("hourly" to "us_aqi", "forecast_days" to "5")).requiredObject("hourly")
                points.strings("time").mapIndexedNotNull { index, time ->
                    points.numberAt("us_aqi", index)?.roundToInt()?.let { time to it }
                }.toMap()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyMap()
            }
        }
        val root = weather.await()
        val aqi = air.await()
        val hourly = root.requiredObject("hourly")
        val current = root.requiredObject("current")
        val daily = root.requiredObject("daily")
        val times = hourly.strings("time")
        val time = LocalDateTime.parse(current.string("time"))
        val currentHour = time.withMinute(0).toString().take(16)
        val index = times.indexOf(currentHour).coerceAtLeast(0)
        val wind = current.requiredNumber("wind_speed_10m").roundToInt()
        val code = current.requiredNumber("weather_code").roundToInt()
        val points = times.mapIndexed { i, timestamp ->
            val instant = LocalDateTime.parse(timestamp)
            instant.toLocalDate().toString() to HourWeather(
                instant.hour * 60 + instant.minute,
                hourly.requiredAt("temperature_2m", i).roundToInt(),
                hourly.requiredAt("apparent_temperature", i).roundToInt(),
                hourly.numberAt("precipitation_probability", i)?.roundToInt() ?: 0,
                aqi[timestamp], hourly.requiredAt("wind_speed_10m", i).roundToInt()
            )
        }.groupBy({ it.first }, { it.second })
        val days = daily.strings("time").mapIndexed { i, date ->
            ForecastDay(
                date, condition(daily.requiredAt("weather_code", i).roundToInt()),
                daily.requiredAt("temperature_2m_min", i).roundToInt(),
                daily.requiredAt("temperature_2m_max", i).roundToInt(), points[date].orEmpty()
            )
        }
        require(days.isNotEmpty() && points.isNotEmpty()) { "天气服务未返回逐时预报" }
        val vector = when {
            code in 51..67 || code in 80..99 -> WeatherVector.RAIN
            code in 45..48 -> WeatherVector.FOG
            wind >= 25 -> WeatherVector.WIND
            current.requiredNumber("is_day") == 0.0 -> WeatherVector.DUSK
            else -> WeatherVector.CLEAR
        }
        WeatherForecastEntity(
            LIVE_WEATHER, vector.name, location.district, condition(code),
            current.requiredNumber("apparent_temperature").roundToInt(),
            current.requiredNumber("temperature_2m").roundToInt(),
            current.requiredNumber("wind_direction_10m").toFloat(), wind, beaufort(wind),
            current.requiredNumber("relative_humidity_2m").roundToInt(),
            hourly.requiredAt("uv_index", index).roundToInt(),
            hourly.requiredAt("visibility", index).toFloat() / 1000,
            current.requiredNumber("surface_pressure").roundToInt(),
            aqi[currentHour], System.currentTimeMillis(), OrdoJson.encodeToString(days)
        )
    }

    private suspend fun get(
        address: String, location: ForecastLocation, zone: ZoneId, parameters: Map<String, String>
    ): JsonObject {
        val url = address.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("timezone", zone.id)
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(Request.Builder().url(url).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            if (!it.isSuccessful) throw IOException("天气服务返回 HTTP ${it.code}")
                            val body = it.body?.string() ?: throw IOException("天气服务未返回数据")
                            continuation.resume(OrdoJson.parseToJsonElement(body).jsonObject)
                        } catch (error: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }
                }
            })
        }
    }
}

internal const val LIVE_WEATHER = "LIVE"

private fun JsonObject.requiredObject(key: String) = this[key] as? JsonObject ?: error("天气服务缺少 $key")
private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.content ?: error("天气服务缺少 $key")
private fun JsonObject.strings(key: String) = (this[key] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
private fun JsonObject.requiredNumber(key: String) =
    (this[key] as? JsonPrimitive)?.doubleOrNull ?: error("天气服务缺少 $key")
private fun JsonObject.numberAt(key: String, index: Int) =
    ((this[key] as? JsonArray)?.getOrNull(index) as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.requiredAt(key: String, index: Int) = numberAt(key, index) ?: error("天气服务缺少 $key")

private fun condition(code: Int): String = when (code) {
    0 -> "晴"
    1, 2 -> "少云"
    3 -> "阴"
    45, 48 -> "雾"
    in 51..57 -> "毛毛雨"
    in 61..67 -> "降雨"
    in 71..77, in 85..86 -> "降雪"
    in 80..82 -> "阵雨"
    in 95..99 -> "雷雨"
    else -> "多云"
}
