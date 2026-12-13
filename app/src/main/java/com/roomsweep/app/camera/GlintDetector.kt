package com.roomsweep.app.camera

import androidx.camera.core.ImageProxy
import kotlin.math.hypot

/** A detected point of light, in normalized display coordinates (0..1, portrait, upright). */
data class Spot(val x: Float, val y: Float, val confidence: Float)

/**
 * Finds small, very bright, isolated points in the camera's luminance (Y) plane.
 *
 * A camera lens hit by a flashlight retro-reflects a tiny sharp glint; an IR LED shows up as a
 * small bright dot in the dark. Large bright areas (lamps, windows, glossy walls) are rejected
 * by size and by contrast with their surroundings, and a spot must persist for several frames.
 */
class GlintDetector {
    /** 0..1 — higher finds fainter, smaller points (and more false alarms). */
    @Volatile
    var sensitivity: Float = 0.5f

    private class Track(var x: Float, var y: Float, var hits: Int, var peak: Int)

    private val tracks = mutableListOf<Track>()

    fun analyze(image: ImageProxy, mirror: Boolean): List<Spot> {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pxStride = plane.pixelStride
        val limit = buf.limit()
        val w = image.width
        val h = image.height
        val step = 4
        val gw = w / step
        val gh = h / step
        if (gw < 8 || gh < 8) return emptyList()

        // 1) Max-pool luminance into a coarse grid so 1–2 px glints survive.
        val grid = IntArray(gw * gh)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                var m = 0
                for (dy in 0 until step) {
                    val row = (gy * step + dy) * rowStride
                    for (dx in 0 until step) {
                        val idx = row + (gx * step + dx) * pxStride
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
        val threshold = (252 - s * 52).toInt()          // 252 (strict) .. 200 (sensitive)
        val minContrast = (110 - s * 60).toInt()        // 110 .. 50
        val maxArea = 4 + (s * 8).toInt()               // cells

        // 2) Connected components of bright cells.
        val seen = BooleanArray(gw * gh)
        val stack = IntArray(gw * gh)
        val found = mutableListOf<Triple<Float, Float, Int>>() // cx, cy (grid), peak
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
                val nbrs = intArrayOf(c - 1, c + 1, c - gw, c + gw)
                for (n in nbrs) {
                    if (n < 0 || n >= grid.size) continue
                    if ((n == c - 1 && cx == 0) || (n == c + 1 && cx == gw - 1)) continue
                    if (!seen[n] && grid[n] >= threshold) {
                        seen[n] = true
                        stack[sp++] = n
                    }
                }
            }
            if (area > maxArea) continue

            // 3) Must stand out from a ring around it.
            val pad = 3
            var ringSum = 0L
            var ringN = 0
            for (y in (minY - pad).coerceAtLeast(0)..(maxY + pad).coerceAtMost(gh - 1)) {
                for (x in (minX - pad).coerceAtLeast(0)..(maxX + pad).coerceAtMost(gw - 1)) {
                    if (x in minX..maxX && y in minY..maxY) continue
                    ringSum += grid[y * gw + x]
                    ringN++
                }
            }
            if (ringN == 0) continue
            val ring = (ringSum / ringN).toInt()
            if (peak - ring < minContrast) continue
            found += Triple((sx / area + 0.5f) / gw, (sy / area + 0.5f) / gh, peak - ring)
        }

        // 4) Rotate from sensor orientation to upright portrait display coordinates.
        val rot = image.imageInfo.rotationDegrees
        val upright = found.take(30).map { (nx, ny, c) ->
            var (x, y) = when (rot) {
                90 -> (1f - ny) to nx
                180 -> (1f - nx) to (1f - ny)
                270 -> ny to (1f - nx)
                else -> nx to ny
            }
            if (mirror) x = 1f - x
            Triple(x, y, c)
        }

        // 5) Temporal tracking — real glints persist, sensor noise doesn't.
        synchronized(tracks) {
            val matched = HashSet<Track>()
            for ((x, y, c) in upright) {
                val t = tracks.filter { it !in matched }.minByOrNull { hypot(it.x - x, it.y - y) }
                if (t != null && hypot(t.x - x, t.y - y) < 0.05f) {
                    t.x = t.x * 0.5f + x * 0.5f
                    t.y = t.y * 0.5f + y * 0.5f
                    t.hits = (t.hits + 2).coerceAtMost(12)
                    t.peak = maxOf(t.peak, c)
                    matched += t
                } else {
                    val nt = Track(x, y, 2, c)
                    tracks += nt
                    matched += nt
                }
            }
            tracks.forEach { if (it !in matched) it.hits -= 1 }
            tracks.removeAll { it.hits <= 0 }
            if (tracks.size > 60) tracks.subList(0, tracks.size - 60).clear()
            return tracks.filter { it.hits >= 5 }.map {
                Spot(it.x, it.y, (it.peak / 150f).coerceIn(0.3f, 1f))
            }
        }
    }

    fun reset() = synchronized(tracks) { tracks.clear() }
}
