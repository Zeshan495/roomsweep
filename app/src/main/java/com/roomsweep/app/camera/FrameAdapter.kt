package com.roomsweep.app.camera

import androidx.camera.core.ImageProxy
import com.roomsweep.app.core.ChromaPlanes
import com.roomsweep.app.core.LumaFrame

/** Wraps the planes of a CameraX YUV_420_888 frame without copying them. */
fun ImageProxy.toLumaFrame(): LumaFrame {
    val y = planes[0]
    val chroma = if (planes.size >= 3) {
        ChromaPlanes(
            u = planes[1].buffer,
            v = planes[2].buffer,
            rowStride = planes[1].rowStride,
            pixelStride = planes[1].pixelStride,
        )
    } else {
        null
    }
    return LumaFrame(
        buffer = y.buffer,
        width = width,
        height = height,
        rowStride = y.rowStride,
        pixelStride = y.pixelStride,
        rotationDegrees = imageInfo.rotationDegrees,
        chroma = chroma,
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
