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
import androidx.compose.runtime.snapshotFlow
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
import kotlinx.coroutines.flow.collectLatest

/** Position in the field's local pixels and launch time from [SystemClock.elapsedRealtime]. */
data class RippleEvent(val center: Offset, val launchedMillis: Long)

@Composable
fun AtmosphericFieldCanvas(
    palette: AtmosphericPalette,
    operator: FieldOperator,
    cellDp: Int,
    weather: WeatherVector,
    timePhaseProvider: () -> Float,
    matrixScrimProvider: () -> Float,
    rippleProvider: () -> RippleEvent?,
    interactionActiveProvider: () -> Boolean,
    modifier: Modifier = Modifier,
    onTiltChanged: (Offset) -> Unit,
    onRefreshDemandChanged: (Boolean) -> Unit,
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
    val refreshDemandCallback = rememberUpdatedState(onRefreshDemandChanged)
    val currentWeather = rememberUpdatedState(weather)
    val currentRippleProvider = rememberUpdatedState(rippleProvider)
    val currentInteraction = rememberUpdatedState(interactionActiveProvider)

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
                if (reduceMotion && motion.resetTilt()) tiltCallback.value(Offset.Zero)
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

    val policy = motionPolicy.value
    LaunchedEffect(policy) {
        if (policy != MotionPolicy.RUNNING) {
            refreshDemandCallback.value(false)
            return@LaunchedEffect
        }
        var previousFrame = 0L
        snapshotFlow {
            currentInteraction.value() || currentWeather.value == WeatherVector.RAIN ||
                motion.needsTiltFrame(sensor.target) || currentRippleProvider.value() != null
        }.collectLatest { active ->
            refreshDemandCallback.value(active)
            while (true) {
                withFrameNanos { frameNanos ->
                    if (previousFrame != 0L) {
                        val deltaSeconds = ((frameNanos - previousFrame) / 1_000_000_000f).coerceIn(0f, 0.25f)
                        motion.seconds += deltaSeconds
                        if (motion.advanceTilt(sensor.target, deltaSeconds)) {
                            tiltCallback.value(Offset(motion.tiltX, motion.tiltY))
                        }
                    }
                    previousFrame = frameNanos
                    motion.frameMillis.longValue = SystemClock.elapsedRealtime()
                }
                // The next vsync lands near 30 fps. New activity cancels this idle wait.
                if (!active) delay(28L)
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
        frame.timePhase = timePhaseProvider()
        frame.scrim = matrixScrimProvider()
        val ripple = rippleProvider()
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
    private val settledTilt = mutableStateOf<Offset?>(Offset.Zero)
    var seconds = 0f
    var tiltX = 0f
        private set
    var tiltY = 0f
        private set

    fun needsTiltFrame(target: Offset): Boolean = settledTilt.value != target

    fun advanceTilt(target: Offset, delta: Float): Boolean {
        if (!needsTiltFrame(target)) return false
        val previousX = tiltX
        val previousY = tiltY
        settledTilt.value = null
        tiltX = roll.advance(target.x, delta)
        tiltY = pitch.advance(target.y, delta)
        if (roll.isSettled(target.x) && pitch.isSettled(target.y)) snapTilt(target)
        return tiltX != previousX || tiltY != previousY
    }

    fun resetTilt(): Boolean {
        val changed = tiltX != 0f || tiltY != 0f
        snapTilt(Offset.Zero)
        return changed
    }

    private fun snapTilt(target: Offset) {
        roll.snapTo(target.x)
        pitch.snapTo(target.y)
        tiltX = target.x
        tiltY = target.y
        settledTilt.value = target
    }
}
