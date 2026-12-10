package com.ordo.app.core.database

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ordo.app.core.designsystem.AtmosphericPalettes
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.ordoSettings by preferencesDataStore("ordo-settings")
internal val GridSpacingOptions = listOf(12, 14, 16, 20)

data class ForecastLocation(val latitude: Double, val longitude: Double, val district: String)

data class OrdoSettings(
    val paletteId: String = AtmosphericPalettes.KyotoDusk.id,
    val fieldOperator: FieldOperator? = null,
    val gridDp: Int? = null,
    val sevenDays: Boolean = false,
    val mockVision: Boolean = true,
    val scene: WeatherVector = WeatherVector.DUSK,
    val liveWeather: Boolean = false,
    val location: ForecastLocation? = null
) {
    val palette get() = AtmosphericPalettes.get(paletteId)
    val operator get() = fieldOperator ?: palette.defaultOperator
    val cellDp get() = gridDp ?: palette.defaultCellDp
}

@Singleton
class SettingsStore internal constructor(private val store: DataStore<Preferences>) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.ordoSettings)

    private val palette = stringPreferencesKey("palette")
    private val field = stringPreferencesKey("operator")
    private val grid = intPreferencesKey("grid")
    private val weekends = booleanPreferencesKey("seven-days")
    private val vision = booleanPreferencesKey("mock-vision")
    private val scene = stringPreferencesKey("scene")
    private val live = booleanPreferencesKey("live-weather")
    private val latitude = doublePreferencesKey("latitude")
    private val longitude = doublePreferencesKey("longitude")
    private val district = stringPreferencesKey("district")

    val values = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { values ->
            val lat = values[latitude]
            val lon = values[longitude]
            OrdoSettings(
                paletteId = values[palette] ?: AtmosphericPalettes.KyotoDusk.id,
                fieldOperator = FieldOperator.entries.firstOrNull { it.name == values[field] },
                gridDp = values[grid]?.takeIf { it in GridSpacingOptions },
                sevenDays = values[weekends] ?: false,
                mockVision = values[vision] ?: true,
                scene = WeatherVector.entries.firstOrNull { it.name == values[scene] } ?: WeatherVector.DUSK,
                liveWeather = values[live] ?: false,
                location = if (lat != null && lon != null) ForecastLocation(lat, lon, values[district] ?: "当前位置") else null
            )
        }

    suspend fun current() = values.first()

    suspend fun selectPalette(id: String) {
        store.edit { it[palette] = AtmosphericPalettes.get(id).id }
    }

    suspend fun resetPaletteVisualDefaults() {
        store.edit {
            it.remove(field)
            it.remove(grid)
        }
    }
    suspend fun selectOperator(operator: FieldOperator) { store.edit { it[field] = operator.name } }
    suspend fun selectGrid(dp: Int) {
        require(dp in GridSpacingOptions)
        store.edit { it[grid] = dp }
    }
    suspend fun sevenDays(enabled: Boolean) { store.edit { it[weekends] = enabled } }
    suspend fun mockVision(enabled: Boolean) { store.edit { it[vision] = enabled } }
    suspend fun selectScene(value: WeatherVector) {
        store.edit {
            it[scene] = value.name
            it[live] = false
        }
    }

    suspend fun useLiveWeather() {
        store.edit {
            if (it[latitude] != null && it[longitude] != null) it[live] = true
        }
    }

    suspend fun useLocation(value: ForecastLocation) {
        store.edit {
            it[latitude] = value.latitude
            it[longitude] = value.longitude
            it[district] = value.district
            it[live] = true
        }
    }
}
