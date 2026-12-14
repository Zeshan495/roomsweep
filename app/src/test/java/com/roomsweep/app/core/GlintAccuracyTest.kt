package com.roomsweep.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** Accuracy features: flash difference, motion compensation, viewpoint confirmation, IR hints. */
class GlintAccuracyTest {
    private val w = 640
    private val h = 480

    private fun frame(
        vararg squares: IntArray,
        bg: Int = 30,
        rotation: Int = 0,
        uv: Int? = null,
    ): LumaFrame {
        val stride = w
        val data = ByteArray(stride * h)
        val rnd = java.util.Random(7)
        for (i in data.indices) data[i] = (bg + rnd.nextInt(10)).toByte()
        for (s in squares) for (y in s[1] until s[1] + s[2]) for (x in s[0] until s[0] + s[2]) {
            if (x in 0 until w && y in 0 until h) data[y * stride + x] = s[3].toByte()
        }
        val chroma = uv?.let {
            val cw = w / 2
            val ch = h / 2
            val u = ByteArray(cw * ch) { _ -> it.toByte() }
            val v = ByteArray(cw * ch) { _ -> it.toByte() }
            ChromaPlanes(ByteBuffer.wrap(u), ByteBuffer.wrap(v), cw, 1)
        }
        return LumaFrame(ByteBuffer.wrap(data), w, h, stride, 1, rotation, chroma)
    }

    /** Runs blink cycles; [scene] gives the squares for (phaseIndex, flashOn). */
    private fun blink(
        d: GlintDetector,
        phases: Int,
        motionPerPhase: (Int) -> FrameMotion? = { null },
        scene: (Int, Boolean) -> Array<IntArray>,
    ): List<Spot> {
        var out: List<Spot> = emptyList()
        for (p in 0 until phases) {
            val on = p % 2 == 0
            d.analyze(frame(), false, LightPhase(p, on), settling = true, motion = motionPerPhase(p))
            repeat(5) { out = d.analyze(frame(*scene(p, on)), false, LightPhase(p, on)) }
        }
        return out
    }

    @Test fun glossySurfaceBrightInBothPhasesIsNotALens() {
        val d = GlintDetector()
        // Brighter with the flash (255) but already bright without it (235): a shiny object lit by a lamp.
        val spots = blink(d, 7) { _, on -> arrayOf(intArrayOf(320, 240, 3, if (on) 255 else 235)) }
        assertTrue(spots.none { it.kind == SpotKind.REFLECTION })
    }

    @Test fun reflectionIsNotConfirmedWithoutChangingViewpoint() {
        val d = GlintDetector()
        val spots = blink(d, 7) { _, on -> if (on) arrayOf(intArrayOf(320, 240, 3, 255)) else emptyArray() }
        val r = spots.single { it.kind == SpotKind.REFLECTION }
        assertFalse(r.confirmed)
    }

    @Test fun panningKeepsTrackingAndConfirmsAcrossAngles() {
        val d = GlintDetector()
        // The phone turns 2.5° per phase; the glint moves 40 px (0.0625 of the width) — more than
        // the matching radius, so without the gyroscope it would look like a new point each time.
        val stepPx = 40
        val spots = blink(
            d, 9,
            motionPerPhase = { p -> if (p == 0) null else FrameMotion(stepPx / w.toFloat(), 0f, 0.3f, 2.5f * p, 0f) },
        ) { p, on -> if (on) arrayOf(intArrayOf(120 + p * stepPx, 240, 3, 255)) else emptyArray() }
        val r = spots.filter { it.kind == SpotKind.REFLECTION }
        assertEquals(1, r.size)
        assertTrue("should be confirmed after several cycles over > 4°", r[0].confirmed)
        assertEquals((120 + 8 * stepPx + 1.5f) / w, r[0].x, 0.02f)
    }

    @Test fun lampStaysALightEvenWhilePanning() {
        val d = GlintDetector()
        val stepPx = 24
        val spots = blink(
            d, 9,
            motionPerPhase = { p -> if (p == 0) null else FrameMotion(stepPx / w.toFloat(), 0f, 0.3f, 2f * p, 0f) },
        ) { p, _ -> arrayOf(intArrayOf(100 + p * stepPx, 300, 3, 255)) }
        assertTrue(spots.none { it.kind == SpotKind.REFLECTION })
    }

    @Test fun framesTakenWhileMovingFastAreIgnored() {
        val d = GlintDetector()
        val f = frame(intArrayOf(320, 240, 2, 255))
        repeat(10) { d.analyze(f, false, motion = FrameMotion(0f, 0f, 3f, 0f, 0f)) }
        assertTrue(d.analyze(f, false, motion = FrameMotion(0f, 0f, 3f, 0f, 0f)).isEmpty())
        assertTrue(d.status.moving)
        repeat(3) { d.analyze(f, false, motion = FrameMotion(0f, 0f, 0.1f, 0f, 0f)) }
        assertFalse(d.status.moving)
        assertEquals(1, d.analyze(f, false).size)
    }

    @Test fun ringOfDotsIsFlaggedAsInfrared() {
        val d = GlintDetector()
        val ring = frame(
            intArrayOf(300, 220, 2, 255), intArrayOf(320, 215, 2, 255), intArrayOf(340, 222, 2, 255),
            intArrayOf(320, 245, 2, 255),
        )
        repeat(4) { d.analyze(ring, false) }
        val spots = d.analyze(ring, false)
        assertEquals(4, spots.size)
        assertTrue(spots.all { it.infrared })

        val single = GlintDetector()
        val one = frame(intArrayOf(100, 100, 2, 255))
        repeat(4) { single.analyze(one, false) }
        assertFalse(single.analyze(one, false).single().infrared)
    }

    @Test fun purpleTintIsFlaggedAsInfrared() {
        val d = GlintDetector()
        val f = frame(intArrayOf(320, 240, 2, 255), uv = 175)
        repeat(4) { d.analyze(f, false) }
        assertTrue(d.analyze(f, false).single().infrared)
        val n = GlintDetector()
        val neutral = frame(intArrayOf(320, 240, 2, 255), uv = 128)
        repeat(4) { n.analyze(neutral, false) }
        assertFalse(n.analyze(neutral, false).single().infrared)
    }

    @Test fun brightRoomIsReported() {
        val d = GlintDetector()
        d.analyze(frame(bg = 200), false, LightPhase(0, true))
        assertTrue(d.status.tooBright)
        d.analyze(frame(bg = 20), false, LightPhase(1, false))
        assertFalse(d.status.tooBright)
    }

    @Test fun shiftConversionIsInverseOfRotation() {
        for (rot in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            val (ax, ay) = GlintDetector.toUpright(0.3f, 0.4f, rot, mirror)
            val (bx, by) = GlintDetector.toUpright(0.35f, 0.42f, rot, mirror)
            val (sx, sy) = GlintDetector.uprightDeltaToSensor(bx - ax, by - ay, rot, mirror)
            assertEquals("rot=$rot mirror=$mirror", 0.05f, sx, 1e-4f)
            assertEquals("rot=$rot mirror=$mirror", 0.02f, sy, 1e-4f)
        }
    }
}
