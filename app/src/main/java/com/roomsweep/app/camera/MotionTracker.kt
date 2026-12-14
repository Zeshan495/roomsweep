package com.roomsweep.app.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.roomsweep.app.core.FrameMotion
import kotlin.math.sqrt

/**
 * Integrates the gyroscope so the glint detector knows how far the picture moved between two
 * analysed frames (to keep tracking a point while you pan), how fast the phone is turning (to
 * skip blurred frames) and how much the viewing angle changed (to confirm a lens from several
 * viewpoints).
 */
class MotionTracker(context: Context) : SensorEventListener {
    private val sm: SensorManager? = context.applicationContext.getSystemService(SensorManager::class.java)
    private val gyro: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    val available: Boolean get() = gyro != null

    private var yaw = 0.0      // rotation about the phone's vertical axis (radians)
    private var pitch = 0.0    // rotation about the phone's horizontal axis (radians)
    private var speed = 0f
    private var lastTs = 0L
    private var frameYaw = 0.0
    private var framePitch = 0.0

    fun start() {
        val g = gyro ?: return
        sm?.registerListener(this, g, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        sm?.unregisterListener(this)
        synchronized(this) { lastTs = 0L; speed = 0f }
    }

    override fun onSensorChanged(e: SensorEvent) {
        synchronized(this) {
            if (lastTs != 0L) {
                val dt = (e.timestamp - lastTs) * 1e-9
                if (dt in 0.0..0.2) {
                    yaw += e.values[1] * dt
                    pitch += e.values[0] * dt
                }
            }
            lastTs = e.timestamp
            val x = e.values[0]; val y = e.values[1]; val z = e.values[2]
            speed = sqrt(x * x + y * y + z * z)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /**
     * Motion since the previous call, as an image shift for a camera zoomed by [zoom].
     * Returns null when the phone has no gyroscope.
     */
    fun nextFrame(zoom: Float): FrameMotion? {
        if (!available) return null
        synchronized(this) {
            val dYaw = yaw - frameYaw
            val dPitch = pitch - framePitch
            frameYaw = yaw
            framePitch = pitch
            val z = zoom.coerceAtLeast(1f)
            return FrameMotion(
                dx = (dYaw / (H_FOV_RAD / z)).toFloat(),
                dy = (dPitch / (V_FOV_RAD / z)).toFloat(),
                speedRadS = speed,
                yawDeg = Math.toDegrees(yaw).toFloat(),
                pitchDeg = Math.toDegrees(pitch).toFloat(),
            )
        }
    }

    companion object {
        // Typical main camera in portrait: ~55° across the width, ~70° along the height.
        private const val H_FOV_RAD = 0.96
        private const val V_FOV_RAD = 1.22
    }
}
