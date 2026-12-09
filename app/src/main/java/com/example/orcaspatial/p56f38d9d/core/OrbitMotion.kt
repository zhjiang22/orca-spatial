package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A position that per-frame code updates in place, so animating an orb allocates nothing. */
class MutableVec3(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {
    fun set(x: Float, y: Float, z: Float) {
        this.x = x
        this.y = y
        this.z = z
    }
}

/**
 * How an orb glides toward its slot, one frame at a time.
 *
 * Positions are in the frame of the orb's parent, whose origin is what the orb circles (the Orca
 * core, or a coordinator's orb for a worker) and whose y axis is the axis of the orbit rings. Near
 * its slot the orb moves straight there, which is all a moving orbit needs. Far from it (a
 * re-layout sent it to the other side of a ring, or it changed bands) it travels around the centre
 * instead: radius, angle and height ease separately, so it never cuts through the core.
 */
object OrbitMotion {
    /** Inside this horizontal distance of the centre the angle means little: move straight. */
    const val ARC_MIN_RADIUS = 0.03f

    /**
     * Go round once the gap to the slot is longer than this fraction of the radius (a chord of
     * about 20 degrees); shorter gaps are crossed straight.
     */
    const val ARC_MIN_CHORD = 0.35f

    /**
     * One easing step of [p] toward ([tx], [ty], [tz]), covering [follow] (0..1) of the remaining
     * way, written back into [p].
     */
    fun approach(p: MutableVec3, tx: Float, ty: Float, tz: Float, follow: Float) {
        val dx = tx - p.x
        val dz = tz - p.z
        val fromSq = p.x * p.x + p.z * p.z
        val toSq = tx * tx + tz * tz
        val nearSq = min(fromSq, toSq)
        val goesRound = nearSq >= ARC_MIN_RADIUS * ARC_MIN_RADIUS &&
            dx * dx + dz * dz > ARC_MIN_CHORD * ARC_MIN_CHORD * nearSq
        if (!goesRound) {
            p.set(p.x + dx * follow, p.y + (ty - p.y) * follow, p.z + dz * follow)
            return
        }
        val fromRadius = sqrt(fromSq)
        val toRadius = sqrt(toSq)
        val fromAngle = atan2(p.x, p.z)
        var gap = atan2(tx, tz) - fromAngle
        // The short way round.
        if (gap > PI) gap -= (2 * PI).toFloat() else if (gap < -PI) gap += (2 * PI).toFloat()
        val radius = fromRadius + (toRadius - fromRadius) * follow
        val angle = fromAngle + gap * follow
        p.set(radius * sin(angle), p.y + (ty - p.y) * follow, radius * cos(angle))
    }
}
