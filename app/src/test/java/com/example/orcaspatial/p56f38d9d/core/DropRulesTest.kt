package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class DropRulesTest {
    private fun decide(distance: Float, speed: Float = 0f, moved: Float = 0.1f, canSnooze: Boolean = false, canClear: Boolean = false) =
        DropRules.decide(distance, speed, moved, canSnooze, canClear)

    @Test
    fun tinyDragsDoNothing() {
        assertEquals(DropAction.NONE, decide(0.02f, moved = 0.03f, canSnooze = true))
        assertEquals(DropAction.NONE, decide(0.30f, speed = 2f, moved = 0.03f, canSnooze = true, canClear = true))
    }

    @Test
    fun droppingOnTheCoreOpens() {
        assertEquals(DropAction.OPEN, decide(0.0f))
        assertEquals(DropAction.OPEN, decide(DropRules.CAPTURE_RADIUS, canSnooze = true))
        assertEquals(DropAction.NONE, decide(0.07f, canSnooze = true))
    }

    @Test
    fun beyondTheOuterRingASnoozeOrAClear() {
        assertEquals(DropAction.SNOOZE, decide(DropRules.FLING_RADIUS, canSnooze = true))
        assertEquals(DropAction.CLEAR, decide(0.26f, canClear = true))
        assertEquals(DropAction.NONE, decide(0.26f))
        assertEquals(DropAction.NONE, decide(0.24f, canSnooze = true, canClear = true))
    }

    @Test
    fun aQuickFlickPastTheMiddleRingFlings() {
        assertEquals(DropAction.SNOOZE, decide(0.16f, speed = 0.4f, canSnooze = true))
        assertEquals(DropAction.CLEAR, decide(0.16f, speed = 0.4f, canClear = true))
        assertEquals("not yet past the middle ring", DropAction.NONE, decide(0.14f, speed = 0.4f, canSnooze = true))
        assertEquals("too slow", DropAction.NONE, decide(0.20f, speed = 0.3f, canClear = true))
    }

    @Test
    fun theHintNeverPromisesSomethingTheDropDoesNotDo() {
        val flags = listOf(false to false, true to false, false to true, true to true)
        for ((canSnooze, canClear) in flags) for (moved in listOf(0.02f, 0.05f, 0.3f)) {
            var distance = 0f
            while (distance <= 0.35f) {
                val hint = DropRules.hint(distance, moved, canSnooze, canClear)
                assertEquals(hint, DropRules.decide(distance, 0f, moved, canSnooze, canClear))
                if (hint != DropAction.NONE) {
                    for (speed in listOf(0f, 0.2f, 0.5f, 2f)) {
                        assertEquals("d=$distance v=$speed", hint, DropRules.decide(distance, speed, moved, canSnooze, canClear))
                    }
                }
                distance += 0.005f
            }
        }
    }

    @Test
    fun draggingFarEnoughInAnyDirectionFlings() {
        // Straight up and down included: the vertical drag limit once stopped short of the fling distance.
        for (degrees in 0 until 360) {
            val radians = Math.toRadians(degrees.toDouble())
            val across = cos(radians).toFloat()
            val up = sin(radians).toFloat()
            // Seen from the front the plane is (x, y); from the sides it is (z, y).
            for ((a, b) in listOf(DropRules.clampX(across) to DropRules.clampY(up), DropRules.clampZ(across) to DropRules.clampY(up))) {
                val distance = hypot(a, b)
                assertEquals("$degrees°", DropAction.SNOOZE, DropRules.hint(distance, moved = 1f, canSnooze = true, canClear = false))
                assertEquals("$degrees°", DropAction.CLEAR, DropRules.hint(distance, moved = 1f, canSnooze = false, canClear = true))
            }
        }
    }

    @Test
    fun releaseWeightFadesOutAfterAPause() {
        assertEquals(1f, DropRules.releaseWeight(0), 0f)
        assertEquals(1f, DropRules.releaseWeight(DropRules.FRESH_MILLIS), 0f)
        assertEquals(0.5f, DropRules.releaseWeight(85), 1e-6f)
        assertEquals(0f, DropRules.releaseWeight(DropRules.STILL_MILLIS), 0f)
        assertEquals(0f, DropRules.releaseWeight(5_000), 0f)
    }

    /** A steady outward flick: 1 cm every 16 ms (0.625 m/s). */
    private fun flick(velocity: DragVelocity, from: Long, moves: Int = 12): Long {
        var now = from
        repeat(moves) {
            now += 16
            velocity.onMove(0.01f, 0f, 0f, now)
        }
        return now
    }

    @Test
    fun aFlickLetGoAtOnceFlings() {
        val velocity = DragVelocity().also { it.start(0) }
        val last = flick(velocity, 0)
        val speed = velocity.x * velocity.weightAt(last + 10)
        assertEquals(0.625f, velocity.x, 0.01f)
        assertEquals(DropAction.CLEAR, decide(0.2f, speed = speed, canClear = true))
    }

    @Test
    fun aPauseBeforeLettingGoIsNotAFling() {
        val velocity = DragVelocity().also { it.start(0) }
        val last = flick(velocity, 0)
        for (pause in listOf(DropRules.STILL_MILLIS, 400L, 2_000L)) {
            val speed = velocity.x * velocity.weightAt(last + pause)
            assertEquals("paused $pause ms", DropAction.NONE, decide(0.2f, speed = speed, canClear = true))
        }
        // Half faded, the flick is no longer fast enough either.
        assertEquals(DropAction.NONE, decide(0.2f, speed = velocity.x * velocity.weightAt(last + 85), canClear = true))
    }

    @Test
    fun aMoveAfterAPauseStartsFromRest() {
        val velocity = DragVelocity().also { it.start(0) }
        val last = flick(velocity, 0)
        // Held still, then a tremor of half a millimetre right before letting go.
        velocity.onMove(0.0005f, 0f, 0f, last + 300)
        val speed = velocity.x * velocity.weightAt(last + 305)
        assertEquals(DropAction.NONE, decide(0.2f, speed = speed, canClear = true))
    }
}
