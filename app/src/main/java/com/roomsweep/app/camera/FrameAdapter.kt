package com.roomsweep.app.camera

import androidx.camera.core.ImageProxy
import com.roomsweep.app.core.LumaFrame

/** Wraps the Y plane of a CameraX YUV_420_888 frame without copying it. */
fun ImageProxy.toLumaFrame(): LumaFrame {
    val y = planes[0]
    return LumaFrame(
        buffer = y.buffer,
        width = width,
        height = height,
        rowStride = y.rowStride,
        pixelStride = y.pixelStride,
        rotationDegrees = imageInfo.rotationDegrees,
    )
}

/**
 * Shared between the UI thread (which blinks the flashlight) and the analysis thread.
 * Frames captured within [SETTLE_NS] of a toggle may show either state and are not used as evidence.
 */
class BlinkClock {
    @Volatile var phaseId: Int = 0
        private set
    @Volatile var on: Boolean = true
        private set
    @Volatile private var changedAt: Long = System.nanoTime()

    fun set(on: Boolean) {
        this.on = on
        phaseId++
        changedAt = System.nanoTime()
    }

    fun settling(now: Long = System.nanoTime()): Boolean = now - changedAt < SETTLE_NS

    companion object {
        const val SETTLE_NS = 300_000_000L
        const val ON_MS = 750L
        const val OFF_MS = 500L
    }
}
