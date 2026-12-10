package com.ordo.app.core.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.ordo.app.core.database.ForecastLocation
import com.ordo.app.core.database.OrdoDatabase
import com.ordo.app.core.database.OrdoSettings
import com.ordo.app.core.database.SettingsStore
import com.ordo.app.core.database.WeatherForecastEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class WeatherRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    database: OrdoDatabase,
    private val settings: SettingsStore,
    private val api: WeatherApi
) {
    private val dao = database.weather()
    private val refreshLock = Mutex()
    val weather = combine(dao.observe(), settings.values) { values, options -> choose(values, options) }

    suspend fun today() = selectedWeather(settings.current())

    suspend fun selectedWeather(options: OrdoSettings): WeatherForecastEntity {
        ensurePresets()
        return if (options.liveWeather) dao.get(LIVE_WEATHER) ?: checkNotNull(dao.get(options.scene.name))
        else checkNotNull(dao.get(options.scene.name))
    }

    suspend fun ensurePresets() {
        val date = LocalDate.now()
        if (dao.get("DUSK")?.days()?.firstOrNull()?.date != date.toString()) {
            dao.save(WeatherPresets.all(date, System.currentTimeMillis()))
        }
    }

    suspend fun refresh(onlyIfStale: Boolean = false): Unit = refreshLock.withLock {
        ensurePresets()
        val options = settings.current()
        val location = options.location ?: return@withLock
        if (!options.liveWeather) return@withLock
        val now = ZonedDateTime.now()
        if (onlyIfStale && !dao.get(LIVE_WEATHER).needsLiveRefresh(now)) return@withLock

        val updated = api.load(location, now.zone)
        val current = settings.current()
        if (current.liveWeather && current.location == location) dao.save(listOf(updated))
    }

    suspend fun locate() {
        require(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED) { "请授权粗略位置以获取当地预报" }
        val manager = context.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        val cached = providers.mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        val location = if (cached != null && System.currentTimeMillis() - cached.time < 30 * 60_000) cached
        else withTimeoutOrNull(12_000) {
            if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) currentLocation(manager)
            else null
        } ?: cached ?: error("暂时无法获取位置，请开启系统定位后重试")
        val lat = (location.latitude * 100).roundToInt() / 100.0
        val lon = (location.longitude * 100).roundToInt() / 100.0
        val district = resolveDistrict(lat, lon)
        val place = ForecastLocation(lat, lon, district)
        refreshLock.withLock {
            val forecast = api.load(place, ZoneId.systemDefault())
            dao.save(listOf(forecast))
            settings.useLocation(place)
        }
    }

    private suspend fun currentLocation(manager: LocationManager): Location? =
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager, LocationManager.NETWORK_PROVIDER, signal, ContextCompat.getMainExecutor(context)
                ) { if (continuation.isActive) continuation.resume(it) }
            } catch (_: SecurityException) {
                if (continuation.isActive) continuation.resume(null)
            }
        }

    @Suppress("DEPRECATION")
    private suspend fun resolveDistrict(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        runCatching {
            val address = Geocoder(context, Locale.SIMPLIFIED_CHINESE).getFromLocation(lat, lon, 1)?.firstOrNull()
            address?.subLocality ?: address?.locality ?: address?.subAdminArea ?: address?.adminArea
        }.getOrNull() ?: "当前位置"
    }

    private fun choose(values: List<WeatherForecastEntity>, settings: OrdoSettings): WeatherForecastEntity? =
        (if (settings.liveWeather) values.firstOrNull { it.id == LIVE_WEATHER } else null)
            ?: values.firstOrNull { it.id == settings.scene.name }
}

internal fun WeatherForecastEntity?.needsLiveRefresh(now: ZonedDateTime): Boolean {
    if (this == null) return true
    val fetchedAt = Instant.ofEpochMilli(updatedAt)
    val today = now.toLocalDate()
    return fetchedAt.atZone(now.zone).toLocalDate() != today ||
        fetchedAt.isBefore(now.toInstant().minusSeconds(30 * 60L)) ||
        days().firstOrNull()?.date != today.toString()
}
