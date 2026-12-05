package com.ordo.app.core.shader

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ordo.app.core.designsystem.AtmosphericPalette
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

/** Position in the field's local pixels and launch time from [SystemClock.elapsedRealtime]. */
data class RippleEvent(val center: Offset, val launchedMillis: Long)

@Composable
fun AtmosphericFieldCanvas(
    palette: AtmosphericPalette,
    operator: FieldOperator,
    cellDp: Int,
    weather: WeatherVector,
    timePhase: Float,
    matrixScrim: Float,
    ripple: RippleEvent?,
    interacting: Boolean,
    modifier: Modifier = Modifier,
    onTiltChanged: ((Offset) -> Unit)? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val inspection = LocalInspectionMode.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val rotation = LocalView.current.display?.rotation ?: Surface.ROTATION_0
    val atlas = remember(density) { DigitAtlas.forDensity(density) }
    val fallback = remember(atlas) { CanvasFieldRenderer(atlas) }
    val native: FieldRenderer? = remember(context, atlas, inspection) {
        if (Build.VERSION.SDK_INT >= 33 && !inspection) {
            try {
                RuntimeFieldRenderer(context, atlas)
            } catch (problem: IllegalArgumentException) {
                Log.w("OrdoAtmosphere", "Using Canvas because the atmospheric shader could not compile", problem)
                null
            } catch (problem: IOException) {
                Log.w("OrdoAtmosphere", "Using Canvas because the atmospheric shader could not be loaded", problem)
                null
            }
        } else {
            null
        }
    }
    val colors = remember(palette) { IntArray(5) { palette.stops[it].toArgb() } }
    val frame = remember { FieldFrame() }
    val motion = remember { FieldMotion() }
    val sensor = remember(context) { AtmosphericTiltSensor(context) }
    val motionPolicy = remember { mutableStateOf(MotionPolicy.FROZEN) }
    val tiltCallback = rememberUpdatedState(onTiltChanged)

    DisposableEffect(context, lifecycle, rotation, inspection) {
        if (!inspection) {
            val power = context.getSystemService(PowerManager::class.java)
            val resolver = context.contentResolver
            fun refreshPolicy() {
                val animatorScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                val reduceMotion = power?.isPowerSaveMode == true || animatorScale <= 0f ||
                    !ValueAnimator.areAnimatorsEnabled()
                val started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                motionPolicy.value = when {
                    reduceMotion -> MotionPolicy.FROZEN
                    started -> MotionPolicy.RUNNING
                    else -> MotionPolicy.PAUSED
                }
                if (started && !reduceMotion) sensor.start(rotation) else sensor.stop()
                if (reduceMotion && motion.resetTilt()) tiltCallback.value?.invoke(Offset.Zero)
            }

            val lifecycleObserver = LifecycleEventObserver { _, _ -> refreshPolicy() }
            val powerObserver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = refreshPolicy()
            }
            val animatorObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refreshPolicy()
            }
            lifecycle.addObserver(lifecycleObserver)
            ContextCompat.registerReceiver(
                context, powerObserver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, animatorObserver,
            )
            refreshPolicy()
            onDispose {
                lifecycle.removeObserver(lifecycleObserver)
                context.unregisterReceiver(powerObserver)
                resolver.unregisterContentObserver(animatorObserver)
                sensor.stop()
            }
        } else {
            onDispose { }
        }
    }

    LaunchedEffect(motionPolicy.value, weather, ripple, interacting) {
        if (motionPolicy.value != MotionPolicy.RUNNING) return@LaunchedEffect
        var previousFrame = 0L
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (previousFrame != 0L) {
                    val deltaSeconds = ((frameNanos - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.25f)
                    motion.seconds += deltaSeconds
                    if (motion.advanceTilt(sensor, deltaSeconds)) {
                        tiltCallback.value?.invoke(Offset(motion.tiltX, motion.tiltY))
                    }
                }
                previousFrame = frameNanos
                motion.frameMillis.longValue = SystemClock.elapsedRealtime()
            }
            val rippleActive = ripple != null &&
                AtmosphericOptics.rippleAge(ripple.launchedMillis, motion.frameMillis.longValue) >= 0f
            if (!interacting && weather != WeatherVector.RAIN && !rippleActive) {
                delay(150L)
            }
        }
    }

    Canvas(modifier.semantics { hideFromAccessibility() }) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val policy = motionPolicy.value
        frame.colors = colors
        frame.width = size.width
        frame.height = size.height
        frame.cellPx = (cellDp * density).coerceAtLeast(1f)
        frame.operator = operator
        frame.weather = weather
        frame.timePhase = timePhase
        frame.scrim = matrixScrim
        if (ripple != null) {
            frame.rippleX = ripple.center.x
            frame.rippleY = ripple.center.y
        }
        val frameMillis = motion.frameMillis.longValue
        frame.timeSeconds = if (policy == MotionPolicy.FROZEN) 0f else motion.seconds
        frame.tiltX = motion.tiltX
        frame.tiltY = motion.tiltY
        frame.rippleAge = if (policy == MotionPolicy.RUNNING && ripple != null) {
            AtmosphericOptics.rippleAge(ripple.launchedMillis, frameMillis)
        } else {
            -1f
        }
        drawIntoCanvas { target ->
            val canvas = target.nativeCanvas
            val renderer = if (canvas.isHardwareAccelerated) native ?: fallback else fallback
            renderer.draw(canvas, frame)
        }
    }
}

private enum class MotionPolicy { RUNNING, PAUSED, FROZEN }

private class FieldMotion {
    val frameMillis = mutableLongStateOf(SystemClock.elapsedRealtime())
    private val roll = TiltSpring()
    private val pitch = TiltSpring()
    var seconds = 0f
    var tiltX = 0f
        private set
    var tiltY = 0f
        private set

    fun advanceTilt(sensor: AtmosphericTiltSensor, delta: Float): Boolean {
        val nextX = roll.advance(sensor.x, delta)
        val nextY = pitch.advance(sensor.y, delta)
        if (abs(tiltX - nextX) < 0.015f && abs(tiltY - nextY) < 0.015f) return false
        tiltX = nextX
        tiltY = nextY
        return true
    }

    fun resetTilt(): Boolean {
        val changed = tiltX != 0f || tiltY != 0f
        roll.reset()
        pitch.reset()
        tiltX = 0f
        tiltY = 0f
        return changed
    }
}
