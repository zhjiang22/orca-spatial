package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.PI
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
 * the "attention arc" in front of the core, facing the user, and do not orbit. Satellite slots
 * circle their coordinator's orb, so their positions are relative to that orb.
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
    /** A worker circling its coordinator: the coordinator's agent id (positions are relative to it). */
    val parentId: String? = null,
    /** A worker waiting on the arc: its coordinator, which a dotted tether leads back to. */
    val tetherTo: String? = null,
    /** A selected background orb moves beside the core, away from the waiting labels. */
    val docked: Boolean = false,
) {
    val parked: Boolean get() = band == OrbitLayout.Band.ATTENTION
    val satellite: Boolean get() = parentId != null

    fun positionAt(timeSeconds: Double): Vec3 {
        val p = MutableVec3()
        positionAt(timeSeconds, p)
        return Vec3(p.x, p.y, p.z)
    }

    /** [positionAt] written into [out], for per-frame callers that should not allocate. */
    fun positionAt(timeSeconds: Double, out: MutableVec3) {
        val angle = baseAngle + angularSpeed * timeSeconds
        out.set(
            x = (radiusMeters * sin(angle)).toFloat(),
            y = baseHeightMeters + (tiltMeters * sin(angle + PI / 2)).toFloat(),
            z = (radiusMeters * cos(angle)).toFloat(),
        )
    }
}

/** A faint guide ring drawn under one orbit ring (scene meters, around the core). */
data class RingGuide(val radiusMeters: Float, val heightMeters: Float)

/**
 * Everything the orbit draws: one slot per shown agent, the guide rings under the orbit rings,
 * and the agents left out to keep the scene light (most urgent agents are never left out first).
 */
data class OrbitPlan(val slots: List<OrbSlot>, val guides: List<RingGuide>, val hidden: List<String>) {
    /** Only an explicitly held, currently displayed request can accumulate inspection time. */
    fun inspected(showingOrbs: Boolean, heldId: String?): Set<String> =
        if (showingOrbs && heldId != null && slots.any { it.parked && it.agentId == heldId }) setOf(heldId)
        else emptySet()
}

/**
 * Deterministic constellation layout for the Agent Orbit volume.
 *
 * Bands carry meaning: agents that need the user park on the attention arc in front of the core,
 * active agents circle closest to the core, finished/failed/stopped agents circle further out,
 * and idle or unverifiable agents drift on the outermost ring. Workers circle their coordinator.
 */
object OrbitLayout {
    enum class Band(val baseRadius: Float, val speedFactor: Double, val tilt: Float, val height: Float) {
        ATTENTION(baseRadius = 0.224f, speedFactor = 0.0, tilt = 0f, height = 0.056f),
        ACTIVE(baseRadius = 0.11f, speedFactor = 1.0, tilt = 0.015f, height = 0f),
        RESULTS(baseRadius = 0.17f, speedFactor = 0.45, tilt = -0.02f, height = -0.01f),
        QUIET(baseRadius = 0.23f, speedFactor = 0.22, tilt = 0.025f, height = -0.03f),
        /** Workers around their coordinator's orb; the radius is measured from that orb. */
        SATELLITE(baseRadius = 0.065f, speedFactor = 3.0, tilt = 0.006f, height = 0f),
    }

    /** One full revolution of the active ring every ~40 s: noticeable but calm. */
    const val BASE_ANGULAR_SPEED = 2.0 * PI / 40.0
    const val ORB_SPACING_METERS = 0.085f
    const val RING_GAP_METERS = 0.06f
    // One row only. Vertical room belongs to the labels and the physical orb, not a second row.
    const val FRONT_LIMIT = 3
    const val LABEL_TIER_STEP = 0.014f
    const val DOCK_LABEL_OFFSET = -0.082f
    const val LABEL_HALF_HEIGHT = 0.030f
    const val LABEL_WIDTH_DP = 166
    const val HALF_HEIGHT = 0.25f
    const val DETAILS_Y = -0.152f
    const val SUMMARY_Y = -0.071f
    const val PANEL_Z = 0.237f
    const val MIN_HIT_RADIUS = 0.03f
    const val HIT_GAIN = 1.6f
    const val CORE_RADIUS_METERS = 0.045f
    /**
     * Orbs drawn at most. Each orb is several entities, and a shared space has a small entity
     * budget; agents beyond this are counted on the core instead of drawn.
     */
    const val MAX_ORBS = 24
    private val ORBIT_BANDS = listOf(Band.ACTIVE, Band.RESULTS, Band.QUIET)
    private const val ATTENTION_ARC_HALF_ANGLE = 53.0 * PI / 180.0
    private const val MIN_ORB_SCALE = 0.6f
    private const val SATELLITE_SCALE = 0.55f
    private const val MIN_SATELLITE_SCALE = 0.4f
    /** This many satellites fit around one orb before they shrink. */
    private const val ROOMY_SATELLITES = 6

    /** Give the front row two or three targets only when the resized volume can support them. */
    fun frontLimit(scale: Float): Int = when {
        scale < 0.55f -> 1
        scale < 0.8f -> 2
        else -> FRONT_LIMIT
    }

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
     * Plans the visible slots without a total orb limit, retaining the single attention row. [maxHorizontalRadius] and [maxHalfHeight] are the
     * usable half-extents of the volume (meters); the constellation is scaled down uniformly if it
     * would not fit. Agents in [snoozed] leave the attention arc for the outer ring.
     */
    fun plan(
        agents: List<AgentSummary>,
        maxHorizontalRadius: Float = 0.27f,
        maxHalfHeight: Float = HALF_HEIGHT,
        snoozed: Set<String> = emptySet(),
    ): List<OrbSlot> = layout(agents, maxHorizontalRadius, maxHalfHeight, snoozed, maxOrbs = Int.MAX_VALUE).slots

    /**
     * Plans the whole constellation.
     *
     * - Budget unsnoozed requests first. Additional requests remain in the full directory and
     *   [OrbitPlan.hidden]. Selecting one brings it onto the arc without adding a second row.
     * - Compact mode only draws the arc and the explicitly selected agent.
     * - Places on an orbit ring, and around a coordinator, follow the agent id, never recency: Orca
     *   bumps an agent's recency on every tool call, so ordering by it would swap busy orbs across
     *   the ring. A ring only re-spaces its orbs when its members change.
     * - A worker whose coordinator is shown circles the coordinator's orb. If the worker needs the
     *   user it parks on the attention arc instead, tethered to its coordinator.
     * - Orbit bands never share a radius: a crowded band pushes the bands outside it further out,
     *   and the whole constellation is then scaled down to fit the volume.
     */
    fun layout(
        agents: List<AgentSummary>,
        maxHorizontalRadius: Float = 0.27f,
        maxHalfHeight: Float = HALF_HEIGHT,
        snoozed: Set<String> = emptySet(),
        maxOrbs: Int = MAX_ORBS,
        keep: String? = null,
        frontLimit: Int = FRONT_LIMIT,
        compact: Boolean = false,
    ): OrbitPlan {
        require(maxHorizontalRadius > CORE_RADIUS_METERS) { "volume too small for the core" }
        require(maxHalfHeight > Band.ATTENTION.height) { "volume too short for the attention arc" }
        require(maxOrbs > 0) { "at least one orb must fit" }
        val ordered = AgentSnapshot(agents, SnapshotSource.NONE, 0L).ordered()
        require(frontLimit in 1..FRONT_LIMIT)
        val (requests, background) = ordered.partition { bandOf(it, snoozed) == Band.ATTENTION }
        val front = budget(requests, min(frontLimit, maxOrbs), keep)
        val selectedBackground = keep?.let { id -> background.firstOrNull { it.id == id } }
        val shown = when {
            compact -> budget(front + listOfNotNull(selectedBackground), maxOrbs, keep)
            else -> budget(front + background, maxOrbs, keep)
        }
        val shownById = shown.associateBy { it.id }
        val hidden = ordered.filter { it.id !in shownById }.map { it.id }

        fun parentOf(agent: AgentSummary): String? = agent.childOf?.takeIf { it != agent.id && it in shownById }
        // One level only: a coordinator that is itself someone's worker keeps an ordinary slot.
        fun coordinatorOf(agent: AgentSummary): String? = parentOf(agent)?.takeIf { parentOf(shownById.getValue(it)) == null }

        val slots = mutableListOf<OrbSlot>()
        val guides = mutableListOf<RingGuide>()
        val asking = shown.filter { bandOf(it, snoozed) == Band.ATTENTION }
        if (asking.isNotEmpty()) slots += attentionSlots(asking, maxHalfHeight, ::coordinatorOf)

        if (compact) {
            selectedBackground?.takeIf { it.id in shownById }?.let { slots += dock(it, snoozed) }
            return fitInside(OrbitPlan(slots, emptyList(), hidden), maxHorizontalRadius)
        }
        // Ring and satellite places come from this stable order, not from recency (see above).
        // Keep other slots stable when a selection is docked by replacing its planned slot
        // only after the ordinary layout has been calculated.
        val stable = shown.sortedBy { it.id }
        val satellites = stable.filter { bandOf(it, snoozed) != Band.ATTENTION && coordinatorOf(it) != null }
        satellites.groupBy { coordinatorOf(it)!! }.forEach { (parentId, members) -> slots += satelliteSlots(parentId, members) }
        val satelliteIds = satellites.mapTo(HashSet()) { it.id }

        var outer = 0f
        for (band in ORBIT_BANDS) {
            val members = stable.filter { it.id !in satelliteIds && bandOf(it, snoozed) == band }
            val start = if (outer > 0f) max(band.baseRadius, outer + RING_GAP_METERS) else band.baseRadius
            val placed = ringSlots(band, members, start)
            slots += placed
            val radii = (placed.map { it.radiusMeters } + start).distinct().sorted()
            radii.forEach { guides += RingGuide(it, band.height) }
            outer = radii.last()
        }
        val fitted = fitInside(OrbitPlan(slots, guides, hidden), maxHorizontalRadius)
        if (selectedBackground == null) return fitted
        val selected = dock(selectedBackground, snoozed, maxHorizontalRadius)
        return fitted.copy(slots = fitted.slots.map { if (it.agentId == selected.agentId) selected else it })
    }

    private fun dock(agent: AgentSummary, snoozed: Set<String>, maxRadius: Float = .27f): OrbSlot {
        val style = if (agent.id in snoozed) OrbVisuals.snoozedStyle() else OrbVisuals.styleOf(agent.status)
        return OrbSlot(
            agentId = agent.id, band = bandOf(agent, snoozed), ring = 0,
            radiusMeters = min(.226f, maxRadius - style.radiusMeters),
            baseAngle = PI / 3, angularSpeed = 0.0, baseHeightMeters = .010f - style.liftMeters,
            tiltMeters = 0f, scale = 1f, docked = true,
        )
    }

    /** The first [maxOrbs] agents in desktop order, with [keep] swapped in if it fell outside. */
    private fun budget(ordered: List<AgentSummary>, maxOrbs: Int, keep: String?): List<AgentSummary> {
        if (ordered.size <= maxOrbs) return ordered
        val shown = ordered.take(maxOrbs).toMutableList()
        if (keep != null && shown.none { it.id == keep }) {
            ordered.firstOrNull { it.id == keep }?.let { shown[shown.lastIndex] = it }
        }
        return shown
    }

    private fun ringCapacity(radius: Float): Int =
        max(1, floor((2.0 * PI * radius) / ORB_SPACING_METERS).toInt())

    private fun ringSlots(band: Band, members: List<AgentSummary>, startRadius: Float): List<OrbSlot> {
        val result = mutableListOf<OrbSlot>()
        var remaining = members
        var ring = 0
        while (remaining.isNotEmpty()) {
            val radius = startRadius + ring * RING_GAP_METERS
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

    /** Broad, stationary arc with room for a full-sized hit shape and two label tiers. */
    private fun attentionSlots(
        members: List<AgentSummary>,
        maxHalfHeight: Float,
        coordinatorOf: (AgentSummary) -> String?,
    ): List<OrbSlot> {
        val band = Band.ATTENTION
        val style = OrbVisuals.styleOf(OrbMood.NEEDS_YOU)
        val height = min(band.height, maxHalfHeight - style.liftMeters - style.radiusMeters)
        return members.mapIndexed { index, agent ->
            val angle = when {
                members.size == 2 -> if (index == 0) -PI / 6.0 else PI / 6.0
                index == 1 -> ATTENTION_ARC_HALF_ANGLE
                index == 2 -> -ATTENTION_ARC_HALF_ANGLE
                else -> 0.0
            }
            OrbSlot(
                agentId = agent.id,
                band = band,
                ring = 0,
                radiusMeters = band.baseRadius,
                baseAngle = angle,
                angularSpeed = 0.0,
                baseHeightMeters = height,
                tiltMeters = 0f,
                scale = 1f,
                labelTier = if (index == 0) 0 else 1,
                tetherTo = coordinatorOf(agent),
            )
        }
    }

    /** Workers of one coordinator, evenly spaced on a small circle around its orb. */
    private fun satelliteSlots(parentId: String, members: List<AgentSummary>): List<OrbSlot> {
        val crowding = if (members.size > ROOMY_SATELLITES) ROOMY_SATELLITES.toFloat() / members.size else 1f
        val scale = max(MIN_SATELLITE_SCALE, SATELLITE_SCALE * crowding)
        // A per-coordinator phase (String.hashCode is stable) so neighbouring systems do not align.
        val phase = (parentId.hashCode() and 0xff) / 255.0 * 2.0 * PI
        return members.mapIndexed { index, agent ->
            OrbSlot(
                agentId = agent.id,
                band = Band.SATELLITE,
                ring = 0,
                radiusMeters = Band.SATELLITE.baseRadius,
                baseAngle = phase + 2.0 * PI * index / members.size,
                angularSpeed = BASE_ANGULAR_SPEED * Band.SATELLITE.speedFactor,
                baseHeightMeters = Band.SATELLITE.height,
                tiltMeters = Band.SATELLITE.tilt,
                scale = scale,
                parentId = parentId,
            )
        }
    }

    private fun fitInside(plan: OrbitPlan, maxHorizontalRadius: Float): OrbitPlan {
        val margin = OrbVisuals.BASE_RADIUS_METERS * 1.5f
        // Satellites hug their coordinator; the outermost coordinator ring already bounds them well
        // enough, and their own radius scales with everything else below.
        val outermost = plan.slots.filter { !it.satellite }.maxOfOrNull { it.radiusMeters }
            ?: return plan
        val available = maxHorizontalRadius - margin
        if (outermost <= available) return plan
        val factor = available / outermost
        return OrbitPlan(
            slots = plan.slots.map {
                // Changing the number of distant rings must not compress the front row.
                if (it.parked && it.radiusMeters <= available) it else it.copy(
                    radiusMeters = it.radiusMeters * factor,
                    baseHeightMeters = it.baseHeightMeters * factor,
                    tiltMeters = it.tiltMeters * factor,
                    scale = max(if (it.satellite) MIN_SATELLITE_SCALE else MIN_ORB_SCALE, it.scale * factor),
                )
            },
            guides = plan.guides.map { RingGuide(it.radiusMeters * factor, it.heightMeters * factor) },
            hidden = plan.hidden,
        )
    }
}
