package com.example.orcaspatial.p56f38d9d.core

/** What letting go of a held orb does. */
enum class DropAction { NONE, OPEN, SNOOZE, CLEAR }

/**
 * What letting go of a held orb does (design §4.2). Distances are scene meters from the Orca core,
 * measured in the plane facing the user, so pushing an orb "into" the core needs no precise depth.
 * The hint shown while dragging and the drop itself use the same rule.
 */
object DropRules {
    /** Drop an orb this close to the core to open it. */
    const val CAPTURE_RADIUS = 0.06f
    /** A held orb must travel at least this far before letting go means anything. */
    const val MIN_TRAVEL = 0.04f
    /** Beyond the outer ring, letting go snoozes a waiting agent or clears a finished one... */
    const val FLING_RADIUS = 0.25f
    /** ...as does a quick outward flick past the middle ring. */
    const val FLING_MIN_RADIUS = 0.15f
    /** Outward speed of a flick, meters per second. */
    const val FLING_SPEED = 0.35f

    /**
     * How far a held orb can be pulled from the core along each axis. Both limits lie beyond
     * [FLING_RADIUS], so dragging in any direction, straight up and down included, can reach it.
     * (Vertically the held orb then pokes out of the default volume a little while it is held.)
     */
    const val DRAG_LIMIT_XZ = 0.28f
    const val DRAG_LIMIT_Y = 0.27f

    /** A flick keeps its full speed if the hand let go within this long of its last move... */
    const val FRESH_MILLIS = 50L
    /** ...and none once the hand has held still this long: a pause before letting go is not a fling. */
    const val STILL_MILLIS = 120L

    /**
     * What letting go does.
     *
     * @param distance from the core, in the view plane
     * @param outwardSpeed speed away from the core in the view plane as the hand lets go (already
     *   faded with [releaseWeight]); 0 while dragging
     * @param moved how far the orb travelled since it was picked up
     */
    fun decide(distance: Float, outwardSpeed: Float, moved: Float, canSnooze: Boolean, canClear: Boolean): DropAction {
        if (moved < MIN_TRAVEL) return DropAction.NONE
        if (distance <= CAPTURE_RADIUS) return DropAction.OPEN
        val flung = distance >= FLING_RADIUS || (outwardSpeed >= FLING_SPEED && distance >= FLING_MIN_RADIUS)
        return when {
            flung && canSnooze -> DropAction.SNOOZE
            flung && canClear -> DropAction.CLEAR
            else -> DropAction.NONE
        }
    }

    /**
     * The hint shown while an orb is held: what letting go here would do without a flick. Letting
     * go where a hint shows always does what it says; a flick can only add a fling.
     */
    fun hint(distance: Float, moved: Float, canSnooze: Boolean, canClear: Boolean): DropAction =
        decide(distance, 0f, moved, canSnooze, canClear)

    /** How much of the measured velocity still counts when the hand lets go [idleMillis] after its last move. */
    fun releaseWeight(idleMillis: Long): Float = when {
        idleMillis <= FRESH_MILLIS -> 1f
        idleMillis >= STILL_MILLIS -> 0f
        else -> (STILL_MILLIS - idleMillis).toFloat() / (STILL_MILLIS - FRESH_MILLIS)
    }

    /** Clamps a held orb's position to the drag limits. */
    fun clampX(x: Float): Float = x.coerceIn(-DRAG_LIMIT_XZ, DRAG_LIMIT_XZ)
    fun clampY(y: Float): Float = y.coerceIn(-DRAG_LIMIT_Y, DRAG_LIMIT_Y)
    fun clampZ(z: Float): Float = z.coerceIn(-DRAG_LIMIT_XZ, DRAG_LIMIT_XZ)
}

/**
 * Velocity of a held orb (scene meters per second), smoothed over its drag events. Moves after a
 * pause start from rest, and [weightAt] fades it out when the hand holds still before letting go.
 */
class DragVelocity {
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set
    /** Time of the last move (or of the pick-up), milliseconds. */
    var lastAt = 0L
        private set

    fun start(nowMillis: Long) {
        x = 0f
        y = 0f
        z = 0f
        lastAt = nowMillis
    }

    fun onMove(dx: Float, dy: Float, dz: Float, nowMillis: Long) {
        val gap = nowMillis - lastAt
        val seconds = gap.coerceIn(4L, 100L) / 1000f
        // After the hand held still, the speed measured before the pause no longer counts.
        val keep = if (gap >= DropRules.STILL_MILLIS) 0f else 0.6f
        x = x * keep + (dx / seconds) * 0.4f
        y = y * keep + (dy / seconds) * 0.4f
        z = z * keep + (dz / seconds) * 0.4f
        lastAt = nowMillis
    }

    /** Share of the velocity that counts for a release at [nowMillis]. */
    fun weightAt(nowMillis: Long): Float = DropRules.releaseWeight(nowMillis - lastAt)
}
