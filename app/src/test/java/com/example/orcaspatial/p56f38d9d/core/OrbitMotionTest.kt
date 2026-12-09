package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class OrbitMotionTest {
    /** One 60 Hz frame of the orbit's easing (OrbitSystem follows at 7 per second). */
    private val follow = (1.0 - exp(-7.0 / 60.0)).toFloat()

    @Test
    fun swappingSidesOfARingGoesAroundTheCore() {
        val radius = 0.11f
        val p = MutableVec3(0f, 0f, radius)
        var closest = Float.MAX_VALUE
        repeat(240) {
            OrbitMotion.approach(p, 0f, 0f, -radius, follow)
            closest = min(closest, hypot(p.x, p.z))
        }
        assertTrue("stays out on the ring instead of crossing the core (closest $closest m)", closest > radius * 0.9f)
        assertEquals(0f, p.x, 1e-3f)
        assertEquals(-radius, p.z, 1e-3f)
    }

    @Test
    fun itTakesTheShortWayRound() {
        val radius = 0.17f
        val from = Math.toRadians(150.0)
        val to = Math.toRadians(-150.0)
        val p = MutableVec3((radius * sin(from)).toFloat(), 0f, (radius * cos(from)).toFloat())
        OrbitMotion.approach(p, (radius * sin(to)).toFloat(), 0f, (radius * cos(to)).toFloat(), 0.5f)
        // Half of the 60 degrees through 180, not half of 300 degrees back through 0.
        val angle = Math.toDegrees(atan2(p.x, p.z).toDouble())
        assertEquals(180.0, kotlin.math.abs(angle), 1e-3)
        assertEquals(radius, hypot(p.x, p.z), 1e-5f)
    }

    @Test
    fun goingRoundAlsoSettlesRadiusAndHeight() {
        val p = MutableVec3(0f, 0.12f, 0.2f)
        OrbitMotion.approach(p, 0f, 0f, -0.11f, 0.5f)
        assertEquals("height eases like a straight move", 0.06f, p.y, 1e-6f)
        assertEquals("radius halfway between 0.20 and 0.11", 0.155f, hypot(p.x, p.z), 1e-5f)
    }

    @Test
    fun nearItsSlotItMovesStraight() {
        val p = MutableVec3(0.10f, 0.01f, 0.05f)
        OrbitMotion.approach(p, 0.102f, 0.012f, 0.049f, 0.25f)
        assertEquals(0.1005f, p.x, 1e-6f)
        assertEquals(0.0105f, p.y, 1e-6f)
        assertEquals(0.04975f, p.z, 1e-6f)
    }

    @Test
    fun fromTheCoreItFliesStraightOut() {
        val p = MutableVec3(0f, 0f, 0f)
        OrbitMotion.approach(p, 0.11f, 0.02f, 0f, 0.5f)
        assertEquals(0.055f, p.x, 1e-6f)
        assertEquals(0.01f, p.y, 1e-6f)
        assertEquals(0f, p.z, 1e-6f)
    }

    @Test
    fun anOrbitingSlotIsFollowedClosely() {
        val slot = OrbitLayout.layout(listOf(AgentSummary("a", "A", AgentStatus.WORKING))).slots.single()
        val start = slot.positionAt(0.0)
        val p = MutableVec3(start.x, start.y, start.z)
        var t = 0.0
        var worst = 0f
        while (t < 30.0) {
            t += 1.0 / 60.0
            val target = slot.positionAt(t)
            OrbitMotion.approach(p, target.x, target.y, target.z, follow)
            worst = maxOf(worst, hypot(hypot(p.x - target.x, p.y - target.y), p.z - target.z))
        }
        assertTrue("lags its slot by at most a few millimetres (worst $worst m)", worst < 0.005f)
        assertTrue("a full orbit takes ~40 s, so 30 s covers most of it", slot.angularSpeed * t > PI)
    }
}
