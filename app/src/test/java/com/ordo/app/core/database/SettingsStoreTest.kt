package com.ordo.app.core.database

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule val files = TemporaryFolder()

    @Test
    fun paletteSwitchKeepsAnExplicitChoiceThatMatchedTheOldDefault() {
        withSettings { settings ->
            settings.selectPalette("okinawa")
            settings.selectGrid(14)
            settings.selectOperator(FieldOperator.DIGITS)
            settings.selectPalette("sapporo")
        }
        withSettings { settings ->
            val saved = settings.current()
            assertEquals("sapporo", saved.paletteId)
            assertEquals(14, saved.cellDp)
            assertEquals(FieldOperator.DIGITS, saved.operator)
        }
    }

    @Test
    fun unsetAndResetOverridesFollowTheActivePalette() = withSettings { settings ->
        settings.selectPalette("okinawa")
        assertEquals(14, settings.current().cellDp)
        settings.selectGrid(20)
        settings.selectOperator(FieldOperator.LINES)
        settings.selectPalette("sapporo")
        settings.resetPaletteVisualDefaults()

        val saved = settings.current()
        assertNull(saved.gridDp)
        assertNull(saved.fieldOperator)
        assertEquals(12, saved.cellDp)
        assertEquals(FieldOperator.GRAIN, saved.operator)
    }

    @Test
    fun allFourGridSpacingsPersistAndAnUnknownValueDoesNotReplaceThem() = withSettings { settings ->
        for (dp in listOf(12, 14, 16, 20)) {
            settings.selectGrid(dp)
            assertEquals(dp, settings.current().cellDp)
        }
        assertTrue(runCatching { settings.selectGrid(13) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(20, settings.current().cellDp)
    }

    @Test
    fun presetKeepsTheSavedLocationWhileTurningOffLiveWeather() = withSettings { settings ->
        val place = ForecastLocation(30.0, 120.0, "示例区")
        settings.useLocation(place)
        settings.selectScene(WeatherVector.RAIN)

        val saved = settings.current()
        assertEquals(place, saved.location)
        assertEquals(WeatherVector.RAIN, saved.scene)
        assertFalse(saved.liveWeather)

        settings.useLiveWeather()
        val live = settings.current()
        assertTrue(live.liveWeather)
        assertEquals(place, live.location)
        assertEquals(WeatherVector.RAIN, live.scene)
    }

    @Test
    fun liveWeatherRequiresSavedCoordinates() = withSettings { settings ->
        settings.useLiveWeather()
        assertFalse(settings.current().liveWeather)
        assertNull(settings.current().location)
    }

    private fun withSettings(test: suspend (SettingsStore) -> Unit) = runBlocking {
        val job = SupervisorJob()
        val store = PreferenceDataStoreFactory.create(
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                files.root.resolve("ordo-settings.preferences_pb").toOkioPath()
            },
            scope = CoroutineScope(Dispatchers.IO + job)
        )
        try {
            test(SettingsStore(store))
        } finally {
            job.cancelAndJoin()
        }
    }
}
