package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class GlintDetectorTest {
    private val w = 640
    private val h = 480

    /** A dark, slightly noisy frame with optional bright squares (x, y, size, value). */
    private fun frame(vararg squares: IntArray, bg: Int = 30, rotation: Int = 90, rowPad: Int = 32): LumaFrame {
        val stride = w + rowPad
        val data = ByteArray(stride * h)
        val rnd = java.util.Random(1)
        for (y in 0 until h) for (x in 0 until w) data[y * stride + x] = (bg + rnd.nextInt(10)).toByte()
        for (s in squares) for (y in s[1] until s[1] + s[2]) for (x in s[0] until s[0] + s[2]) data[y * stride + x] = s[3].toByte()
        return LumaFrame(ByteBuffer.wrap(data), w, h, stride, 1, rotation)
    }

    @Test fun findsSmallGlintAndMapsRotation() {
        val d = GlintDetector()
        val blobs = d.findBlobs(frame(intArrayOf(160, 120, 3, 255)), mirror = false)
        assertEquals(1, blobs.size)
        val b = blobs[0]
        // Sensor point (~0.25, ~0.25) rotated 90° clockwise -> upright (~0.75, ~0.25).
        assertEquals(0.75f, b.x, 0.03f)
        assertEquals(0.25f, b.y, 0.03f)
        val mirrored = d.findBlobs(frame(intArrayOf(160, 120, 3, 255)), mirror = true)[0]
        assertEquals(0.25f, mirrored.x, 0.03f)
    }

    @Test fun rotationMapping() {
        assertEquals(1f to 0f, GlintDetector.toUpright(0f, 0f, 90, false))
        assertEquals(0f to 1f, GlintDetector.toUpright(0f, 0f, 270, false))
        assertEquals(1f to 1f, GlintDetector.toUpright(0f, 0f, 180, false))
        assertEquals(0f to 0f, GlintDetector.toUpright(0f, 0f, 0, false))
        assertEquals(0f to 0f, GlintDetector.toUpright(0f, 0f, 90, true))
    }

    @Test fun rejectsLargeAreasStreaksAndLowContrast() {
        val d = GlintDetector()
        assertTrue(d.findBlobs(frame(intArrayOf(200, 200, 60, 255)), false).isEmpty())          // lamp / window
        assertTrue(d.findBlobs(frame(intArrayOf(300, 300, 4, 255), bg = 215), false).isEmpty())  // bright wall
        val streak = frame()
        for (x in 100 until 140) for (y in 50 until 52) streak.buffer.put(y * streak.rowStride + x, 255.toByte())
        assertTrue(d.findBlobs(streak, false).isEmpty())                                           // specular edge
        assertTrue(d.findBlobs(frame(), false).isEmpty())                                          // nothing
    }

    @Test fun edgeOfFrameDoesNotCrash() {
        val d = GlintDetector()
        d.findBlobs(frame(intArrayOf(0, 0, 3, 255), intArrayOf(637, 477, 3, 255)), false)
    }

    @Test fun steadyModeNeedsPersistence() {
        val d = GlintDetector()
        val f = frame(intArrayOf(320, 240, 2, 255))
        assertTrue(d.analyze(f, false).isEmpty())
        assertTrue(d.analyze(f, false).isEmpty())
        val spots = d.analyze(f, false)
        assertEquals(1, spots.size)
        assertEquals(SpotKind.POINT, spots[0].kind)
        // Disappears after a while.
        repeat(12) { d.analyze(frame(), false) }
        assertTrue(d.analyze(frame(), false).isEmpty())
    }

    @Test fun blinkingSeparatesReflectionsFromLights() {
        val d = GlintDetector()
        val lens = intArrayOf(320, 240, 2, 255)
        val led = intArrayOf(100, 400, 2, 255)
        var result: List<Spot> = emptyList()
        for (phase in 0 until 5) {
            val on = phase % 2 == 0
            d.analyze(frame(), false, LightPhase(phase, on), settling = true)
            repeat(6) {
                val f = if (on) frame(lens, led) else frame(led)
                result = d.analyze(f, false, LightPhase(phase, on))
            }
        }
        val reflection = result.filter { it.kind == SpotKind.REFLECTION }
        val light = result.filter { it.kind == SpotKind.LIGHT }
        assertEquals(1, reflection.size)
        assertEquals(1, light.size)
        // lens at sensor (0.5, 0.5) -> upright (0.5, 0.5); LED at sensor (~0.16, ~0.83) -> upright (~0.17, ~0.16)
        assertEquals(0.5f, reflection[0].x, 0.03f)
        assertEquals(0.17f, light[0].x, 0.03f)
    }

    @Test fun sensitivityChangesThreshold() {
        val d = GlintDetector()
        val dim = frame(intArrayOf(320, 240, 2, 215))
        d.sensitivity = 0f
        assertTrue(d.findBlobs(dim, false).isEmpty())
        d.sensitivity = 1f
        assertEquals(1, d.findBlobs(dim, false).size)
    }
}
