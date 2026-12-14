package com.roomsweep.app.core

import java.nio.ByteBuffer
import kotlin.math.hypot

/** The luminance (Y) plane of a camera frame. Wraps the buffer without copying. */
class LumaFrame(
    val buffer: ByteBuffer,
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val pixelStride: Int = 1,
    /** Clockwise rotation that makes the image upright (CameraX `rotationDegrees`). */
    val rotationDegrees: Int = 0,
)

enum class SpotKind {
    /** Appears only while the flashlight is on: light bounced straight back, like a lens does. */
    REFLECTION,

    /** Also visible with the flashlight off: a light source (LED, lamp, IR illuminator). */
    LIGHT,

    /** Steady mode (no blinking): a small, persistent bright point. */
    POINT,
}

/** A detected point, in normalized upright display coordinates (0..1). */
data class Spot(val x: Float, val y: Float, val confidence: Float, val kind: SpotKind)

/** Flashlight state for the frame being analysed when the flashlight is blinking. */
data class LightPhase(val id: Int, val on: Boolean)

/**
 * Finds small, very bright, isolated points in the camera's luminance plane, and follows them
 * over time.
 *
 * Lens finder: the flashlight sits next to the phone's camera, so a hidden lens (and the sensor
 * behind it) bounces the flash straight back as a tiny sharp glint. With [LightPhase] the
 * flashlight blinks; a point that appears with the flash and vanishes without it is a
 * reflection, while lamps and LEDs (on in both phases) are classed as [SpotKind.LIGHT].
 * Infrared finder: in a dark room, a small steady dot is an IR LED or other light.
 *
 * Large bright areas (lamps, windows, glossy walls) are rejected by size and by contrast with
 * a ring around them.
 */
class GlintDetector {
    /** 0..1 — higher finds fainter, smaller points (and more false alarms). */
    @Volatile
    var sensitivity: Float = 0.5f

    data class Blob(val x: Float, val y: Float, val contrast: Int, val area: Int)

    private class Track(var x: Float, var y: Float, var score: Int, var peak: Int, var lastSeen: Long) {
        var onPhases = 0
        var offPhases = 0
        var lastOnPhase = -1
        var lastOffPhase = -1
    }

    private val tracks = mutableListOf<Track>()
    private var frameNo = 0L

    /** Detection on a single frame, in upright normalized coordinates. */
    fun findBlobs(f: LumaFrame, mirror: Boolean): List<Blob> {
        val step = 4
        val gw = f.width / step
        val gh = f.height / step
        if (gw < 8 || gh < 8) return emptyList()
        val buf = f.buffer
        val limit = buf.limit()

        // 1) Max-pool luminance into a coarse grid so 1–2 px glints survive.
        val grid = IntArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                var m = 0
                for (dy in 0 until step) {
                    val row = (gy * step + dy) * f.rowStride
                    for (dx in 0 until step) {
                        val idx = row + (gx * step + dx) * f.pixelStride
                        if (idx < limit) {
                            val v = buf.get(idx).toInt() and 0xFF
                            if (v > m) m = v
                        }
                    }
                }
                grid[gy * gw + gx] = m
            }
        }

        val s = sensitivity.coerceIn(0f, 1f)
        val threshold = (250 - s * 50).toInt()          // 250 (strict) .. 200 (sensitive)
        val minContrast = (110 - s * 60).toInt()        // 110 .. 50
        val maxArea = 4 + (s * 8).toInt()               // grid cells (each 4x4 px)

        // 2) Connected components of bright cells.
        val seen = BooleanArray(gw * gh)
        val stack = IntArray(gw * gh)
        val found = mutableListOf<Blob>()
        for (start in grid.indices) {
            if (seen[start] || grid[start] < threshold) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var area = 0
            var sx = 0f
            var sy = 0f
            var peak = 0
            var minX = gw; var maxX = 0; var minY = gh; var maxY = 0
            while (sp > 0) {
                val c = stack[--sp]
                val cx = c % gw
                val cy = c / gw
                area++
                sx += cx; sy += cy
                if (grid[c] > peak) peak = grid[c]
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                // 4-neighbours, without wrapping around row ends.
                if (cx > 0) sp = push(c - 1, grid, seen, stack, sp, threshold)
                if (cx < gw - 1) sp = push(c + 1, grid, seen, stack, sp, threshold)
                if (cy > 0) sp = push(c - gw, grid, seen, stack, sp, threshold)
                if (cy < gh - 1) sp = push(c + gw, grid, seen, stack, sp, threshold)
            }
            if (area > maxArea) continue
            // Elongated streaks (edges of shiny objects) are not lens glints.
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            if (maxOf(bw, bh) > 3 * minOf(bw, bh) + 1) continue

            // 3) Must stand out from a ring around it.
            val pad = 3
            var ringSum = 0L
            var ringN = 0
            for (y in (minY - pad).coerceAtLeast(0)..(maxY + pad).coerceAtMost(gh - 1)) {
                for (x in (minX - pad).coerceAtLeast(0)..(maxX + pad).coerceAtMost(gw - 1)) {
                    if (x in (minX - 1)..(maxX + 1) && y in (minY - 1)..(maxY + 1)) continue
                    ringSum += grid[y * gw + x]
                    ringN++
                }
            }
            if (ringN < 8) continue // touching the frame edge on two sides
            val ring = (ringSum / ringN).toInt()
            if (peak - ring < minContrast) continue
            val (ux, uy) = toUpright((sx / area + 0.5f) / gw, (sy / area + 0.5f) / gh, f.rotationDegrees, mirror)
            found += Blob(ux, uy, peak - ring, area)
            if (found.size >= 40) break
        }
        return found
    }

    private fun push(n: Int, grid: IntArray, seen: BooleanArray, stack: IntArray, sp: Int, threshold: Int): Int {
        if (seen[n] || grid[n] < threshold) return sp
        seen[n] = true
        stack[sp] = n
        return sp + 1
    }

    /**
     * Analyses one frame and returns the points worth showing.
     * @param phase flashlight state when blinking; null = steady mode.
     * @param settling true right after a flashlight toggle, when the frame may show either state.
     */
    fun analyze(f: LumaFrame, mirror: Boolean, phase: LightPhase? = null, settling: Boolean = false): List<Spot> {
        if (settling) return current(phase != null)
        val blobs = findBlobs(f, mirror)
        synchronized(tracks) {
            frameNo++
            val matched = HashSet<Track>()
            for (b in blobs) {
                val t = tracks.filter { it !in matched }.minByOrNull { hypot(it.x - b.x, it.y - b.y) }
                val track = if (t != null && hypot(t.x - b.x, t.y - b.y) < 0.05f) {
                    t.x = t.x * 0.5f + b.x * 0.5f
                    t.y = t.y * 0.5f + b.y * 0.5f
                    t.score = (t.score + 2).coerceAtMost(12)
                    t.peak = maxOf(t.peak, b.contrast)
                    t.lastSeen = frameNo
                    t
                } else {
                    Track(b.x, b.y, 2, b.contrast, frameNo).also { tracks += it }
                }
                matched += track
                if (phase != null) {
                    if (phase.on && track.lastOnPhase != phase.id) { track.onPhases++; track.lastOnPhase = phase.id }
                    if (!phase.on && track.lastOffPhase != phase.id) { track.offPhases++; track.lastOffPhase = phase.id }
                }
            }
            for (t in tracks) {
                if (t in matched) continue
                // While the flash is off a reflection is *supposed* to vanish: don't penalise it.
                if (phase == null || phase.on) t.score -= 1
            }
            tracks.removeAll { it.score <= 0 || frameNo - it.lastSeen > 90 }
            if (tracks.size > 80) tracks.subList(0, tracks.size - 80).clear()
            return current(phase != null)
        }
    }

    private fun current(blinking: Boolean): List<Spot> = synchronized(tracks) {
        tracks.mapNotNull { t ->
            val conf = (t.peak / 150f).coerceIn(0.3f, 1f)
            if (blinking) {
                when {
                    t.onPhases >= 2 && t.offPhases == 0 && frameNo - t.lastSeen < 45 -> Spot(t.x, t.y, conf, SpotKind.REFLECTION)
                    t.offPhases >= 2 && t.onPhases >= 1 && frameNo - t.lastSeen < 15 -> Spot(t.x, t.y, conf * 0.6f, SpotKind.LIGHT)
                    else -> null
                }
            } else if (t.score >= 5) {
                Spot(t.x, t.y, conf, SpotKind.POINT)
            } else {
                null
            }
        }
    }

    fun reset() = synchronized(tracks) { tracks.clear(); frameNo = 0 }

    companion object {
        /** Maps a point of the sensor image to upright display coordinates. */
        fun toUpright(nx: Float, ny: Float, rotation: Int, mirror: Boolean): Pair<Float, Float> {
            var (x, y) = when (((rotation % 360) + 360) % 360) {
                90 -> (1f - ny) to nx
                180 -> (1f - nx) to (1f - ny)
                270 -> ny to (1f - nx)
                else -> nx to ny
            }
            if (mirror) x = 1f - x
            return x to y
        }
    }
}
