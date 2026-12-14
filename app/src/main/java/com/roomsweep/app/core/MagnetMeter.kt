package com.roomsweep.app.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Turns raw magnetometer vectors into "µT above the room's baseline".
 *
 * Uses the field *magnitude*, which does not change when the phone is merely rotated in the
 * Earth's field (unlike individual axes). Magnets in speakers, motors and transformers raise
 * it within a few centimetres — that is all this check can see.
 */
class MagnetMeter(private val warmupSamples: Int = 25, private val alpha: Float = 0.3f) {
    var strength = 0f
        private set
    var baseline: Float? = null
        private set
    private val warm = ArrayList<Float>()

    val delta: Float get() = baseline?.let { abs(strength - it) } ?: 0f

    val level: Level
        get() = when {
            baseline == null -> Level.LOW
            delta >= STRONG -> Level.HIGH
            delta >= ELEVATED -> Level.MEDIUM
            else -> Level.LOW
        }

    fun onSample(x: Float, y: Float, z: Float) {
        val m = sqrt(x * x + y * y + z * z)
        if (m.isNaN() || m.isInfinite()) return
        strength = if (strength == 0f) m else strength * (1 - alpha) + m * alpha
        if (baseline == null) {
            warm += strength
            if (warm.size >= warmupSamples) {
                // Median is robust to a spike while calibrating.
                baseline = warm.sorted()[warm.size / 2]
                warm.clear()
            }
        }
    }

    fun recalibrate() {
        if (strength > 0f) baseline = strength
    }

    fun reset() {
        strength = 0f
        baseline = null
        warm.clear()
    }

    companion object {
        const val ELEVATED = 15f
        const val STRONG = 40f

        /** Milliseconds between beeps: faster as the field rises; null = silent. */
        fun beepInterval(delta: Float): Long? =
            if (delta < ELEVATED) null else (700f - delta * 9f).coerceIn(70f, 700f).toLong()
    }
}
