package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Plain vector in meters (x right, y up, +z toward the viewer), free of SDK types for testing. */
data class Vec3(val x: Float, val y: Float, val z: Float)

/**
 * Where one agent orb lives in the Agent Orbit volume.
 *
 * Orbiting slots move along a (slightly tilted) circle around the Orca core; parked slots sit on
 * the "attention arc" in front of the core, facing the user, and do not orbit.
 */
data class OrbSlot(
    val agentId: String,
    val band: OrbitLayout.Band,
    /** Ring index inside the band; overflow rings get higher indices and larger radii. */
    val ring: Int,
    val radiusMeters: Float,
    /** Angle at t = 0, radians, measured from +z (front) toward +x (right). */
    val baseAngle: Double,
    /** Radians per second; 0 for parked slots. */
    val angularSpeed: Double,
    val baseHeightMeters: Float,
    /** Height change across the ring circle, which tilts the ring for depth. */
    val tiltMeters: Float,
    /** Orb size multiplier (crowded rings shrink their orbs). */
    val scale: Float,
    /**
     * Height tier of the orb's floating label. Neighbours on the attention arc alternate tiers so
     * their labels never overlap.
     */
    val labelTier: Int = 0,
) {
    val parked: Boolean get() = angularSpeed == 0.0

    fun positionAt(timeSeconds: Double): Vec3 {
        val angle = baseAngle + angularSpeed * timeSeconds
        return Vec3(
            x = (radiusMeters * sin(angle)).toFloat(),
            y = baseHeightMeters + (tiltMeters * sin(angle + PI / 2)).toFloat(),
            z = (radiusMeters * cos(angle)).toFloat(),
        )
    }
}

/**
 * Deterministic constellation layout for the Agent Orbit volume.
 *
 * Bands carry meaning: agents that need the user park on the attention arc in front of the core,
 * active agents circle closest to the core, finished/failed/stopped agents circle further out,
 * and idle or unverifiable agents drift on the outermost ring.
 */
object OrbitLayout {
    enum class Band(val baseRadius: Float, val speedFactor: Double, val tilt: Float, val height: Float) {
        ATTENTION(baseRadius = 0.20f, speedFactor = 0.0, tilt = 0f, height = 0.07f),
        ACTIVE(baseRadius = 0.11f, speedFactor = 1.0, tilt = 0.015f, height = 0f),
        RESULTS(baseRadius = 0.17f, speedFactor = 0.45, tilt = -0.02f, height = -0.01f),
        QUIET(baseRadius = 0.23f, speedFactor = 0.22, tilt = 0.025f, height = -0.03f),
    }

    /** One full revolution of the active ring every ~40 s: noticeable but calm. */
    const val BASE_ANGULAR_SPEED = 2.0 * PI / 40.0
    const val ORB_SPACING_METERS = 0.085f
    const val RING_GAP_METERS = 0.06f
    const val ATTENTION_ROW_GAP_METERS = 0.075f
    const val CORE_RADIUS_METERS = 0.045f
    private const val ATTENTION_ARC_HALF_ANGLE = PI / 3.0
    private const val MIN_ORB_SCALE = 0.6f

    fun bandOf(status: AgentStatus): Band = when (OrbVisuals.moodOf(status)) {
        OrbMood.NEEDS_YOU -> Band.ATTENTION
        OrbMood.WORKING, OrbMood.MONITORING -> Band.ACTIVE
        OrbMood.FAILED, OrbMood.DONE, OrbMood.INTERRUPTED -> Band.RESULTS
        OrbMood.IDLE, OrbMood.UNKNOWN -> Band.QUIET
    }

    /** A snoozed agent ("remind me later") drifts on the outer ring until its snooze ends. */
    fun bandOf(agent: AgentSummary, snoozed: Set<String>): Band =
        if (agent.id in snoozed && agent.status.needsYou) Band.QUIET else bandOf(agent.status)

    /**
     * Plans every orb slot. [maxHorizontalRadius] and [maxHalfHeight] are the usable half-extents
     * of the volume (meters); the constellation is scaled down uniformly if it would not fit.
     * Agents in [snoozed] leave the attention arc for the outer ring.
     */
    fun plan(
        agents: List<AgentSummary>,
        maxHorizontalRadius: Float = 0.27f,
        maxHalfHeight: Float = 0.2f,
        snoozed: Set<String> = emptySet(),
    ): List<OrbSlot> {
        require(maxHorizontalRadius > CORE_RADIUS_METERS) { "volume too small for the core" }
        require(maxHalfHeight > Band.ATTENTION.height) { "volume too short for the attention arc" }
        val ordered = AgentSnapshot(agents, SnapshotSource.NONE, 0L).ordered()
        val slots = mutableListOf<OrbSlot>()
        for (band in Band.entries) {
            val members = ordered.filter { bandOf(it, snoozed) == band }
            if (members.isEmpty()) continue
            slots += if (band == Band.ATTENTION) {
                attentionSlots(members, maxHalfHeight)
            } else {
                ringSlots(band, members)
            }
        }
        return fitInside(slots, maxHorizontalRadius)
    }

    private fun ringCapacity(radius: Float): Int =
        max(1, floor((2.0 * PI * radius) / ORB_SPACING_METERS).toInt())

    private fun ringSlots(band: Band, members: List<AgentSummary>): List<OrbSlot> {
        val result = mutableListOf<OrbSlot>()
        var remaining = members
        var ring = 0
        while (remaining.isNotEmpty()) {
            val radius = band.baseRadius + ring * RING_GAP_METERS
            val capacity = ringCapacity(radius)
            // The last ring of a band takes everyone left; crowding shrinks orbs instead.
            val isLast = remaining.size <= capacity || ring >= 1
            val take = if (isLast) remaining.size else capacity
            val onRing = remaining.take(take)
            val crowding = if (take > capacity) capacity.toFloat() / take else 1f
            val scale = max(MIN_ORB_SCALE, crowding)
            // Offset alternating rings so orbs of neighbouring rings do not line up radially.
            val phase = (band.ordinal * 0.7 + ring * 0.5)
            onRing.forEachIndexed { index, agent ->
                result += OrbSlot(
                    agentId = agent.id,
                    band = band,
                    ring = ring,
                    radiusMeters = radius,
                    baseAngle = phase + 2.0 * PI * index / onRing.size,
                    angularSpeed = BASE_ANGULAR_SPEED * band.speedFactor / (1 + ring),
                    baseHeightMeters = band.height,
                    tiltMeters = band.tilt,
                    scale = scale,
                )
            }
            remaining = remaining.drop(take)
            ring++
        }
        return result
    }

    /**
     * Needs-you agents park on rows of a front arc above the orbit planes, most urgent in the
     * middle of the lowest row. Rows stack upward and are compressed to stay inside
     * [maxHalfHeight] so they never cross the orbiting rings.
     */
    private fun attentionSlots(members: List<AgentSummary>, maxHalfHeight: Float): List<OrbSlot> {
        val radius = Band.ATTENTION.baseRadius
        val perRow = max(1, floor((2 * ATTENTION_ARC_HALF_ANGLE * radius) / ORB_SPACING_METERS).toInt() + 1)
        val rows = (members.size + perRow - 1) / perRow
        val ceiling = maxHalfHeight - OrbVisuals.BASE_RADIUS_METERS * 1.5f
        val rowGap = if (rows <= 1) 0f
        else min(ATTENTION_ROW_GAP_METERS, max(0f, ceiling - Band.ATTENTION.height) / (rows - 1))
        val step = ORB_SPACING_METERS / radius.toDouble()
        return members.mapIndexed { index, agent ->
            val row = index / perRow
            val column = index % perRow
            val inRow = min(perRow, members.size - row * perRow)
            // Center order: 0, +1, -1, +2, -2 ... keeps the most urgent orb straight ahead.
            val centered = if (column == 0) 0 else if (column % 2 == 1) (column + 1) / 2 else -(column / 2)
            val evenShift = if (inRow % 2 == 0) -0.5 else 0.0
            OrbSlot(
                agentId = agent.id,
                band = Band.ATTENTION,
                ring = row,
                radiusMeters = radius,
                baseAngle = (centered + evenShift) * step,
                angularSpeed = 0.0,
                baseHeightMeters = Band.ATTENTION.height + row * rowGap,
                tiltMeters = 0f,
                // Rows squeezed closer than an orb diameter shrink their orbs to avoid overlap.
                scale = if (rows > 1 && rowGap < ATTENTION_ROW_GAP_METERS) {
                    max(MIN_ORB_SCALE, rowGap / ATTENTION_ROW_GAP_METERS)
                } else 1f,
                labelTier = abs(centered) % 2,
            )
        }
    }

    private fun fitInside(slots: List<OrbSlot>, maxHorizontalRadius: Float): List<OrbSlot> {
        val margin = OrbVisuals.BASE_RADIUS_METERS * 1.5f
        val outermost = slots.maxOfOrNull { it.radiusMeters } ?: return slots
        val available = maxHorizontalRadius - margin
        if (outermost <= available) return slots
        val factor = available / outermost
        return slots.map {
            it.copy(
                radiusMeters = it.radiusMeters * factor,
                baseHeightMeters = it.baseHeightMeters * factor,
                tiltMeters = it.tiltMeters * factor,
                scale = max(MIN_ORB_SCALE, it.scale * factor),
            )
        }
    }
}
