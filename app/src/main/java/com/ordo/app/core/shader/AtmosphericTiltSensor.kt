package com.ordo.app.core.shader

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.ordo.app.core.motion.OrdoSprings
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

internal class AtmosphericTiltSensor(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val matrix = FloatArray(9)
    private var rotation = Surface.ROTATION_0
    private var listening = false
    var target by mutableStateOf(Offset.Zero)
        private set

    fun start(screenRotation: Int) {
        rotation = screenRotation
        if (listening || sensor == null) return
        listening = sensors?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME) == true
    }

    fun stop() {
        if (!listening) return
        sensors?.unregisterListener(this)
        listening = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rawX: Float
        val rawY: Float
        if (event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR ||
            event.sensor.type == Sensor.TYPE_ROTATION_VECTOR
        ) {
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            rawX = matrix[6]
            rawY = -matrix[7]
        } else {
            rawX = event.values[0] / SensorManager.GRAVITY_EARTH
            rawY = -event.values[1] / SensorManager.GRAVITY_EARTH
        }
        val next = when (rotation) {
            Surface.ROTATION_90 -> Offset(normalized(rawY), normalized(-rawX))
            Surface.ROTATION_180 -> Offset(normalized(-rawX), normalized(-rawY))
            Surface.ROTATION_270 -> Offset(normalized(-rawY), normalized(rawX))
            else -> Offset(normalized(rawX), normalized(rawY))
        }
        // Filter sensor jitter at the input, so every rendered spring step remains visible.
        if ((next - target).getDistanceSquared() >= 0.012f * 0.012f) target = next
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun normalized(value: Float): Float = (value * 1.25f).coerceIn(-1f, 1f)
}

/** Exact critically damped spring solution for a target held over the frame interval. */
internal class TiltSpring {
    private var position = 0f
    private var velocity = 0f

    fun advance(target: Float, dt: Float): Float {
        val displacement = position - target
        val slope = velocity + TiltOmega * displacement
        val decay = exp(-TiltOmega * dt)
        position = target + (displacement + slope * dt) * decay
        velocity = (velocity - TiltOmega * slope * dt) * decay
        return position.coerceIn(-1f, 1f)
    }

    fun isSettled(target: Float): Boolean =
        abs(position - target) < 0.001f && abs(velocity) < 0.01f

    fun snapTo(target: Float) {
        position = target
        velocity = 0f
    }

    private companion object {
        val TiltOmega = sqrt(OrdoSprings.ParallaxTilt.stiffness)
    }
}
