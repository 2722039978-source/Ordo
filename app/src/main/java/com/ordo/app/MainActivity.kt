package com.ordo.app

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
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
        applyEntry(intent)
        setContent { AtmosphericScaffold(model) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyEntry(intent)
    }

    private fun applyEntry(intent: Intent) {
        val mode = OrdoMode.entries.firstOrNull { it.name == intent.getStringExtra(ModeExtra) }
        if (mode != null) model.dispatch(OrdoIntent.SwitchMode(mode))
    }

    companion object { const val ModeExtra = "com.ordo.app.mode" }
}
