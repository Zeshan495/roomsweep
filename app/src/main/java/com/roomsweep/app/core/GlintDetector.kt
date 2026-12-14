package com.roomsweep.app.core

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot

/** Optional chroma (U/V) planes of a YUV_420 frame, used to spot the purple tint of infrared LEDs. */
class ChromaPlanes(
    val u: ByteBuffer,
    val v: ByteBuffer,
    val rowStride: Int,
    val pixelStride: Int,
)

/** The luminance (Y) plane of a camera frame. Wraps the buffer without copying. */
class LumaFrame(
    val buffer: ByteBuffer,
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val pixelStride: Int = 1,
    /** Clockwise rotation that makes the image upright (CameraX `rotationDegrees`). */
    val rotationDegrees: Int = 0,
    val chroma: ChromaPlanes? = null,
)

/**
 * How the phone moved since the previous analysed frame (from the gyroscope).
 * [dx]/[dy] are the expected image shift in normalized upright coordinates; the sign may be
 * wrong on some phones, so matching tries both directions. [yawDeg]/[pitchDeg] are the
 * cumulative viewing angles, used to check that a glint survives a change of viewpoint.
 */
data class FrameMotion(
    val dx: Float,
    val dy: Float,
    val speedRadS: Float,
    val yawDeg: Float,
    val pitchDeg: Float,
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
data class Spot(
    val x: Float,
    val y: Float,
    val confidence: Float,
    val kind: SpotKind,
    /** Reflection that blinked with the flash in several cycles AND kept reflecting from different angles. */
    val confirmed: Boolean = false,
    /** Purple-tinted or part of a ring of dots — typical of night-vision infrared LEDs. */
    val infrared: Boolean = false,
)

/** Flashlight state for the frame being analysed when the flashlight is blinking. */
data class LightPhase(val id: Int, val on: Boolean)

/** Live hints for the user about scanning conditions. */
data class DetectorStatus(
    val tooBright: Boolean = false,
    val moving: Boolean = false,
    val meanLuma: Int = 0,
)

/**
 * Finds small, very bright, isolated points in the camera image and follows them over time.
 *
 * Lens finder (flashlight blinking):
 *  1. Flash difference — every "on" frame is compared with the most recent "off" frame of the
 *     same scene. A camera lens retro-reflects the flash, so it is bright only while the flash is
 *     on. Lamps, LEDs and windows are bright in both and are classed as [SpotKind.LIGHT].
 *  2. Motion compensation — the gyroscope tells us how far the scene moved between frames, so a
 *     point keeps its identity while the user pans; frames taken while moving fast (blurred) are
 *     skipped.
 *  3. Viewpoint check — a lens keeps reflecting over a range of angles, while a shiny screw or
 *     a glossy surface only glints at one exact angle. A reflection seen across ≥ 4° of viewing
 *     angle in ≥ 3 flash cycles is marked [Spot.confirmed].
 *
 * Infrared finder (steady): a small persistent dot in the dark; purple tint or several dots in a
 * ring (typical night-vision LED arrays) set [Spot.infrared].
 *
 * Large bright areas are rejected by size, elongated streaks by shape, and anything that does
 * not stand out from the ring around it by contrast.
 */
class GlintDetector {
    /** 0..1 — higher finds fainter, smaller points (and more false alarms). */
    @Volatile
    var sensitivity: Float = 0.5f

    @Volatile
    var status: DetectorStatus = DetectorStatus()
        private set

    data class Blob(
        val x: Float,
        val y: Float,
        val contrast: Int,
        val area: Int,
        val peak: Int = 0,
        /** Bounding box in the max-pooled grid (sensor orientation). */
        val gx0: Int = 0, val gy0: Int = 0, val gx1: Int = 0, val gy1: Int = 0,
        val purple: Boolean = false,
    )

    private class Grid(val cells: IntArray, val w: Int, val h: Int)

    private class Track(var x: Float, var y: Float, var score: Int, var peak: Int, var lastSeen: Long, yaw: Float, pitch: Float) {
        var onPhases = 0
        var offPhases = 0
        var lastOnPhase = -1
        var lastOffPhase = -1
        /** On-frames where the point was bright with the flash and dark in the matching off-frame. */
        var diffHits = 0
        var lastDiffPhase = -1
        /** On-frames where the same spot was already bright with the flash off. */
        var litBothHits = 0
        var purpleHits = 0
        var yawMin = yaw; var yawMax = yaw
        var pitchMin = pitch; var pitchMax = pitch
        /** Camera motion since this point was last seen (where it should have moved to). */
        var sx = 0f
        var sy = 0f
        val angleSpan: Float get() = hypot(yawMax - yawMin, pitchMax - pitchMin)
    }

    private val tracks = mutableListOf<Track>()
    private var frameNo = 0L

    // Most recent flash-off frame, for the flash-difference test.
    private var offRef: Grid? = null
    private var offRefFrame = -1000L
    private var motionSinceOff = 0f
    private var offShiftX = 0f
    private var offShiftY = 0f
    private var lastRotation = 0
    private var lastYaw = 0f
    private var lastPitch = 0f
    private var lastMirror = false

    // Motion not yet applied to matching (accumulated over skipped frames).
    private var pendingDx = 0f
    private var pendingDy = 0f

    /** Detection on a single frame, in upright normalized coordinates. */
    fun findBlobs(f: LumaFrame, mirror: Boolean): List<Blob> = scan(f, mirror).second

    private fun scan(f: LumaFrame, mirror: Boolean): Pair<Grid?, List<Blob>> {
        val step = STEP
        val gw = f.width / step
        val gh = f.height / step
        if (gw < 8 || gh < 8) return null to emptyList()
        val buf = f.buffer
        val limit = buf.limit()

        // 1) Max-pool luminance into a coarse grid so 1–2 px glints survive.
        val grid = IntArray(gw * gh)
        var sum = 0L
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
                sum += m
            }
        }
        val mean = (sum / grid.size).toInt()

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
            val cxN = (sx / area + 0.5f) / gw
            val cyN = (sy / area + 0.5f) / gh
            val (ux, uy) = toUpright(cxN, cyN, f.rotationDegrees, mirror)
            found += Blob(
                ux, uy, peak - ring, area, peak, minX, minY, maxX, maxY,
                purple = isPurple(f, cxN, cyN),
            )
            if (found.size >= 40) break
        }
        status = status.copy(meanLuma = mean)
        return Grid(grid, gw, gh) to found
    }

    /** Purple/magenta tint (blue and red both above neutral) at a normalized sensor position. */
    private fun isPurple(f: LumaFrame, nx: Float, ny: Float): Boolean {
        val c = f.chroma ?: return false
        val px = (nx * f.width).toInt().coerceIn(0, f.width - 1) / 2
        val py = (ny * f.height).toInt().coerceIn(0, f.height - 1) / 2
        val idx = py * c.rowStride + px * c.pixelStride
        if (idx >= c.u.limit() || idx >= c.v.limit()) return false
        val u = (c.u.get(idx).toInt() and 0xFF) - 128
        val v = (c.v.get(idx).toInt() and 0xFF) - 128
        return u > 10 && v > 10
    }

    private fun push(n: Int, grid: IntArray, seen: BooleanArray, stack: IntArray, sp: Int, threshold: Int): Int {
        if (seen[n] || grid[n] < threshold) return sp
        seen[n] = true
        stack[sp] = n
        return sp + 1
    }

    /**
     * Brightest value in the off-reference where the blob was (±2 cells tolerates hand shake).
     * The scene may have moved by (sx, sy) cells since then; the gyroscope's sign is not certain,
     * so we look at the unshifted and both shifted places and take the brightest. That is
     * conservative: a lamp is bright at its true old position, so it can never pass as a lens.
     */
    private fun offPeak(ref: Grid, b: Blob, sx: Int, sy: Int): Int {
        var m = 0
        val offsets = if (sx == 0 && sy == 0) listOf(0 to 0) else listOf(0 to 0, -sx to -sy, sx to sy)
        for ((ox, oy) in offsets) {
            for (y in (b.gy0 + oy - 2).coerceAtLeast(0)..(b.gy1 + oy + 2).coerceAtMost(ref.h - 1)) {
                for (x in (b.gx0 + ox - 2).coerceAtLeast(0)..(b.gx1 + ox + 2).coerceAtMost(ref.w - 1)) {
                    val v = ref.cells[y * ref.w + x]
                    if (v > m) m = v
                }
            }
        }
        return m
    }

    /**
     * Analyses one frame and returns the points worth showing.
     * @param phase flashlight state when blinking; null = steady mode.
     * @param settling true right after a flashlight toggle, when the frame may show either state.
     * @param motion how the phone moved since the previous frame (null = unknown / no gyroscope).
     */
    fun analyze(
        f: LumaFrame,
        mirror: Boolean,
        phase: LightPhase? = null,
        settling: Boolean = false,
        motion: FrameMotion? = null,
    ): List<Spot> {
        val blinking = phase != null
        if (motion != null) {
            pendingDx += motion.dx
            pendingDy += motion.dy
            motionSinceOff += abs(motion.dx) + abs(motion.dy)
            offShiftX += motion.dx
            offShiftY += motion.dy
            lastYaw = motion.yawDeg
            lastPitch = motion.pitchDeg
        }
        val movingFast = motion != null && motion.speedRadS > MAX_SPEED_RAD_S
        if (settling || movingFast) {
            status = status.copy(moving = movingFast)
            return current(blinking)
        }

        val (grid, blobs) = scan(f, mirror)
        lastRotation = f.rotationDegrees
        lastMirror = mirror
        status = status.copy(moving = false, tooBright = blinking && status.meanLuma > 170)
        val yaw = lastYaw
        val pitch = lastPitch

        synchronized(tracks) {
            frameNo++
            // Flash-off frames become the reference for the next flash-on frames.
            if (phase != null && !phase.on && grid != null) {
                offRef = grid
                offRefFrame = frameNo
                motionSinceOff = 0f
                offShiftX = 0f
                offShiftY = 0f
            }
            val ref = offRef?.takeIf { phase?.on == true && frameNo - offRefFrame <= 40 && motionSinceOff < 0.25f }
            // Where the scene was in the off-frame, in grid cells (sensor orientation).
            val (refDx, refDy) = uprightDeltaToSensor(offShiftX, offShiftY, lastRotation, lastMirror)
            val cellsX = ref?.let { Math.round(refDx * it.w) } ?: 0
            val cellsY = ref?.let { Math.round(refDy * it.h) } ?: 0

            val shiftX = pendingDx
            val shiftY = pendingDy
            pendingDx = 0f
            pendingDy = 0f

            for (t in tracks) { t.sx += shiftX; t.sy += shiftY }
            val matched = HashSet<Track>()
            for (b in blobs) {
                val t = tracks.filter { it !in matched }.minByOrNull { distance(it, b) }
                val track = if (t != null && distance(t, b) < MATCH_RADIUS) {
                    t.x = b.x
                    t.y = b.y
                    t.sx = 0f
                    t.sy = 0f
                    t.score = (t.score + 2).coerceAtMost(12)
                    t.peak = maxOf(t.peak, b.contrast)
                    t.lastSeen = frameNo
                    t
                } else {
                    Track(b.x, b.y, 2, b.contrast, frameNo, yaw, pitch).also { tracks += it }
                }
                matched += track
                if (b.purple) track.purpleHits++
                track.yawMin = minOf(track.yawMin, yaw); track.yawMax = maxOf(track.yawMax, yaw)
                track.pitchMin = minOf(track.pitchMin, pitch); track.pitchMax = maxOf(track.pitchMax, pitch)

                if (phase != null) {
                    if (phase.on && track.lastOnPhase != phase.id) { track.onPhases++; track.lastOnPhase = phase.id }
                    if (!phase.on && track.lastOffPhase != phase.id) { track.offPhases++; track.lastOffPhase = phase.id }
                    if (phase.on && ref != null) {
                        val off = offPeak(ref, b, cellsX, cellsY)
                        if (b.peak - off >= FLASH_DIFF && track.lastDiffPhase != phase.id) {
                            track.diffHits++
                            track.lastDiffPhase = phase.id
                        } else if (off >= b.peak - 25) {
                            track.litBothHits++
                        }
                    }
                }
            }
            for (t in tracks) {
                if (t in matched) continue
                // While the flash is off a reflection is *supposed* to vanish: don't penalise it.
                if (phase == null || phase.on) t.score -= 1
            }
            tracks.removeAll { it.score <= 0 || frameNo - it.lastSeen > 90 }
            if (tracks.size > 80) tracks.subList(0, tracks.size - 80).clear()
            return current(blinking)
        }
    }

    /** Distance from a track to a blob, trying no shift and the gyroscope shift in both directions. */
    private fun distance(t: Track, b: Blob): Float {
        val sx = t.sx
        val sy = t.sy
        val d0 = hypot(t.x - b.x, t.y - b.y)
        if (sx == 0f && sy == 0f) return d0
        val d1 = hypot(t.x + sx - b.x, t.y + sy - b.y)
        val d2 = hypot(t.x - sx - b.x, t.y - sy - b.y)
        return minOf(d0, d1, d2)
    }

    private fun current(blinking: Boolean): List<Spot> = synchronized(tracks) {
        val spots = tracks.mapNotNull { t ->
            val conf = (t.peak / 150f).coerceIn(0.3f, 1f)
            if (blinking) {
                val looksLikeLight = t.offPhases >= 2 || t.litBothHits >= 2
                val reflection = !looksLikeLight && t.offPhases == 0 &&
                    (t.diffHits >= 2 || (t.onPhases >= 2 && t.litBothHits == 0))
                when {
                    reflection && frameNo - t.lastSeen < 45 -> {
                        val confirmed = t.diffHits >= 3 && t.angleSpan >= CONFIRM_ANGLE_DEG
                        val c = (conf + 0.1f * t.diffHits + if (confirmed) 0.3f else 0f).coerceAtMost(1f)
                        Spot(t.x, t.y, c, SpotKind.REFLECTION, confirmed = confirmed)
                    }
                    looksLikeLight && t.onPhases >= 1 && frameNo - t.lastSeen < 15 ->
                        Spot(t.x, t.y, conf * 0.6f, SpotKind.LIGHT, infrared = t.purpleHits >= 2)
                    else -> null
                }
            } else if (t.score >= 5) {
                Spot(t.x, t.y, conf, SpotKind.POINT, infrared = t.purpleHits >= 2)
            } else {
                null
            }
        }
        if (blinking) spots else markClusters(spots)
    }

    /** Night-vision cameras light the room with a ring of several IR LEDs: flag groups of ≥ 3 dots. */
    private fun markClusters(spots: List<Spot>): List<Spot> {
        if (spots.size < 3) return spots
        return spots.map { s ->
            val near = spots.count { o -> o !== s && hypot(o.x - s.x, o.y - s.y) < CLUSTER_RADIUS }
            if (near >= 2) s.copy(infrared = true, confidence = (s.confidence + 0.2f).coerceAtMost(1f)) else s
        }
    }

    fun reset() = synchronized(tracks) {
        tracks.clear(); frameNo = 0
        offRef = null; offRefFrame = -1000; motionSinceOff = 0f; offShiftX = 0f; offShiftY = 0f
        pendingDx = 0f; pendingDy = 0f
        lastYaw = 0f; lastPitch = 0f
        status = DetectorStatus()
    }

    companion object {
        private const val STEP = 4
        private const val MATCH_RADIUS = 0.05f
        /** Brightness jump (0–255) between flash-off and flash-on that counts as a reflection. */
        private const val FLASH_DIFF = 60
        /** Above this the image is blurred by hand motion (about 70°/s). */
        private const val MAX_SPEED_RAD_S = 1.2f
        private const val CONFIRM_ANGLE_DEG = 4f
        private const val CLUSTER_RADIUS = 0.08f

        /** Converts a shift in upright display coordinates back to sensor coordinates. */
        fun uprightDeltaToSensor(dx: Float, dy: Float, rotation: Int, mirror: Boolean): Pair<Float, Float> {
            val mx = if (mirror) -dx else dx
            return when (((rotation % 360) + 360) % 360) {
                90 -> dy to -mx
                180 -> -mx to -dy
                270 -> -dy to mx
                else -> mx to dy
            }
        }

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
