package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Linear RGB in 0..1, independent of any rendering API so it can be unit tested. */
data class OrbColor(val r: Float, val g: Float, val b: Float) {
    init {
        require(r in 0f..1f && g in 0f..1f && b in 0f..1f) { "OrbColor channels must be in 0..1" }
    }
}

/** The spatial attention language: every [AgentStatus] maps to exactly one mood. */
enum class OrbMood {
    /** waiting / blocked / permission: the agent is waiting on the user. */
    NEEDS_YOU,
    FAILED,
    WORKING,
    MONITORING,
    DONE,
    INTERRUPTED,
    IDLE,
    /** unverifiable / unconfirmed: Orca lacks evidence; never shown as work or completion. */
    UNKNOWN,
}

/** One-shot cue emitted when an agent enters a mood worth telling the user about. */
enum class AttentionCue { NEEDS_YOU, FAILED, FINISHED }

data class OrbStyle(
    val mood: OrbMood,
    val color: OrbColor,
    /** Base sphere radius in meters inside the Agent Orbit volume. */
    val radiusMeters: Float,
    /** Scale oscillation frequency; 0 means a steady orb. */
    val pulseHz: Float,
    /** Peak scale change as a fraction of the radius (0.1 = ±10%). */
    val pulseAmplitude: Float,
    /** Extra height so attention-worthy orbs rise above the orbit plane. */
    val liftMeters: Float,
    /** Multiplier of the constellation's base angular speed; 0 parks the orb. */
    val orbitSpeedFactor: Float,
    /** Cue to play once when an agent transitions into this mood. */
    val enterCue: AttentionCue?,
)

object OrbVisuals {
    const val BASE_RADIUS_METERS = 0.028f
    /** How far above its orb's centre a floating label sits (scene meters, lowest tier). */
    const val LABEL_RISE_METERS = 0.094f
    /** Selection outline, relative to the radius of the colored orb. */
    const val OUTLINE_RADIUS_FACTOR = 1.45f
    const val OUTLINE_SCALE = 1.12f
    /** A label centre this close to the core, as the user sees it (scene meters), sits over the core. */
    const val LABEL_CORE_HALF_WIDTH = 0.09f
    const val LABEL_CORE_HALF_HEIGHT = 0.07f

    /**
     * Whether an orb shows its floating label even where the label would sit over the Orca core
     * ([labelCoversCore]); other labels hide there until their orb moves on. Parked orbs never pass
     * the core. A selected orb holds still, so its label would stay hidden until the user deselects
     * it, although they picked that orb to read it.
     */
    fun labelAlwaysShown(parked: Boolean, selected: Boolean): Boolean = parked || selected

    /**
     * Whether the label of an orb centred [across] the user's view from the core (sideways) and at
     * [height] (scene meters, the core at the origin) would sit over the core.
     */
    fun labelCoversCore(across: Float, height: Float): Boolean =
        abs(across) < LABEL_CORE_HALF_WIDTH && abs(height + LABEL_RISE_METERS) < LABEL_CORE_HALF_HEIGHT

    fun moodOf(status: AgentStatus): OrbMood = when (status) {
        AgentStatus.WAITING, AgentStatus.BLOCKED, AgentStatus.PERMISSION -> OrbMood.NEEDS_YOU
        AgentStatus.FAILED -> OrbMood.FAILED
        AgentStatus.WORKING -> OrbMood.WORKING
        AgentStatus.MONITORING -> OrbMood.MONITORING
        AgentStatus.DONE -> OrbMood.DONE
        AgentStatus.INTERRUPTED -> OrbMood.INTERRUPTED
        AgentStatus.IDLE -> OrbMood.IDLE
        AgentStatus.UNCONFIRMED, AgentStatus.UNVERIFIABLE -> OrbMood.UNKNOWN
    }

    fun styleOf(status: AgentStatus): OrbStyle = styleOf(moodOf(status))

    fun styleOf(mood: OrbMood): OrbStyle = when (mood) {
        OrbMood.NEEDS_YOU -> OrbStyle(
            mood, OrbColor(1.00f, 0.66f, 0.16f), BASE_RADIUS_METERS * 1.25f,
            pulseHz = 1.4f, pulseAmplitude = 0.16f, liftMeters = 0.05f,
            orbitSpeedFactor = 0f, enterCue = AttentionCue.NEEDS_YOU,
        )
        OrbMood.FAILED -> OrbStyle(
            mood, OrbColor(0.96f, 0.30f, 0.32f), BASE_RADIUS_METERS * 1.1f,
            pulseHz = 0.7f, pulseAmplitude = 0.08f, liftMeters = 0.02f,
            orbitSpeedFactor = 0.25f, enterCue = AttentionCue.FAILED,
        )
        OrbMood.WORKING -> OrbStyle(
            mood, OrbColor(0.22f, 0.78f, 1.00f), BASE_RADIUS_METERS,
            pulseHz = 0.5f, pulseAmplitude = 0.06f, liftMeters = 0f,
            orbitSpeedFactor = 1f, enterCue = null,
        )
        OrbMood.MONITORING -> OrbStyle(
            mood, OrbColor(0.36f, 0.64f, 0.98f), BASE_RADIUS_METERS * 0.95f,
            pulseHz = 0.3f, pulseAmplitude = 0.04f, liftMeters = 0f,
            orbitSpeedFactor = 0.6f, enterCue = null,
        )
        OrbMood.DONE -> OrbStyle(
            mood, OrbColor(0.30f, 0.88f, 0.52f), BASE_RADIUS_METERS,
            pulseHz = 0f, pulseAmplitude = 0f, liftMeters = 0f,
            orbitSpeedFactor = 0.35f, enterCue = AttentionCue.FINISHED,
        )
        OrbMood.INTERRUPTED -> OrbStyle(
            mood, OrbColor(0.50f, 0.55f, 0.74f), BASE_RADIUS_METERS * 0.9f,
            pulseHz = 0f, pulseAmplitude = 0f, liftMeters = 0f,
            orbitSpeedFactor = 0.3f, enterCue = null,
        )
        OrbMood.IDLE -> OrbStyle(
            mood, OrbColor(0.58f, 0.60f, 0.66f), BASE_RADIUS_METERS * 0.85f,
            pulseHz = 0f, pulseAmplitude = 0f, liftMeters = 0f,
            orbitSpeedFactor = 0.2f, enterCue = null,
        )
        OrbMood.UNKNOWN -> OrbStyle(
            mood, OrbColor(0.66f, 0.52f, 0.96f), BASE_RADIUS_METERS * 0.85f,
            pulseHz = 0.25f, pulseAmplitude = 0.03f, liftMeters = 0f,
            orbitSpeedFactor = 0.3f, enterCue = null,
        )
    }

    /** A snoozed waiting agent: a dim, slow amber ember on the outer ring, no lift, no cue. */
    fun snoozedStyle(): OrbStyle = OrbStyle(
        OrbMood.NEEDS_YOU, OrbColor(0.62f, 0.44f, 0.20f), BASE_RADIUS_METERS,
        pulseHz = 0.25f, pulseAmplitude = 0.04f, liftMeters = 0f,
        orbitSpeedFactor = 0.22f, enterCue = null,
    )

    /** Colour of the one-shot ripple a cue sends out from its orb. */
    fun rippleColorOf(cue: AttentionCue): OrbColor = when (cue) {
        AttentionCue.NEEDS_YOU -> styleOf(OrbMood.NEEDS_YOU).color
        AttentionCue.FAILED -> styleOf(OrbMood.FAILED).color
        AttentionCue.FINISHED -> styleOf(OrbMood.DONE).color
    }

    /** Uniform scale factor at [timeSeconds]; phase-shifted per orb so pulses do not sync up. */
    fun pulseScale(style: OrbStyle, timeSeconds: Double, phase: Double): Float {
        if (style.pulseHz <= 0f || style.pulseAmplitude <= 0f) return 1f
        val wave = sin(2.0 * PI * style.pulseHz * timeSeconds + phase)
        return (1.0 + style.pulseAmplitude * wave).toFloat()
    }
}

/** The Orca core as an ambient light, readable from across the room. */
data class CoreGlow(
    val core: OrbColor,
    val glow: OrbColor,
    /** Slow "breathing" of the glow; 0 is steady. */
    val breathHz: Float,
    val breathAmplitude: Float,
    /** Glow size; grows with the number of agents waiting on the user. */
    val glowScale: Float,
)

object CoreAmbience {
    /**
     * [waiting] counts agents that still ask for the user (snoozed ones excluded); [failed] counts
     * failed agents. Waiting wins over failures: it is the one thing the user can act on right now.
     */
    fun of(waiting: Int, failed: Int): CoreGlow = when {
        waiting > 0 -> CoreGlow(
            core = OrbColor(1.00f, 0.88f, 0.66f),
            glow = OrbColor(1.00f, 0.60f, 0.14f),
            breathHz = 0.35f,
            breathAmplitude = 0.10f,
            glowScale = 1f + 0.12f * minOf(waiting, 4),
        )
        failed > 0 -> CoreGlow(
            core = OrbColor(1.00f, 0.84f, 0.86f),
            glow = OrbColor(0.90f, 0.22f, 0.26f),
            breathHz = 0.25f,
            breathAmplitude = 0.06f,
            glowScale = 1.05f,
        )
        else -> CoreGlow(
            core = OrbColor(0.86f, 0.93f, 1.00f),
            glow = OrbColor(0.28f, 0.55f, 1.00f),
            breathHz = 0.12f,
            breathAmplitude = 0.03f,
            glowScale = 1f,
        )
    }
}
