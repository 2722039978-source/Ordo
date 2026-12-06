package com.ordo.app

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.ordo.app.feature.shell.AtmosphericScaffold
import com.ordo.app.feature.shell.OrdoIntent
import com.ordo.app.feature.shell.OrdoMode
import com.ordo.app.feature.shell.OrdoViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model: OrdoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        requestHighRefreshRate()
        applyEntry(intent)
        setContent { AtmosphericScaffold(model) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyEntry(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) requestHighRefreshRate()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        requestHighRefreshRate()
    }

    @Suppress("DEPRECATION")
    private fun requestHighRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        if (currentDisplay != null) {
            val preferred = preferredDisplayRefreshMode(
                currentDisplay.mode.toRefreshMode(),
                currentDisplay.supportedModes.map { it.toRefreshMode() }
            )
            val attributes = window.attributes
            if (attributes.preferredDisplayModeId != preferred.id ||
                attributes.preferredRefreshRate != preferred.refreshRate
            ) {
                attributes.preferredDisplayModeId = preferred.id
                attributes.preferredRefreshRate = preferred.refreshRate
                window.attributes = attributes
            }
        }
        if (Build.VERSION.SDK_INT >= 35) {
            if (window.isFrameRatePowerSavingsBalanced) window.isFrameRatePowerSavingsBalanced = false
            if (!window.frameRateBoostOnTouchEnabled) window.frameRateBoostOnTouchEnabled = true
        }
    }

    private fun applyEntry(intent: Intent) {
        val mode = OrdoMode.entries.firstOrNull { it.name == intent.getStringExtra(ModeExtra) }
        if (mode != null) model.dispatch(OrdoIntent.SwitchMode(mode))
    }

    companion object { const val ModeExtra = "com.ordo.app.mode" }
}

private fun Display.Mode.toRefreshMode() = DisplayRefreshMode(modeId, physicalWidth, physicalHeight, refreshRate)

internal data class DisplayRefreshMode(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

internal fun preferredDisplayRefreshMode(
    active: DisplayRefreshMode,
    supported: List<DisplayRefreshMode>
): DisplayRefreshMode {
    val matching = listOf(active) + supported.filter { it.width == active.width && it.height == active.height }
    // Some drivers report their nominal 144 Hz mode with a small floating-point difference.
    return matching.filter { it.refreshRate <= 144.01f }.maxByOrNull { it.refreshRate }
        ?: matching.maxBy { it.refreshRate }
}
