package com.example.orcaspatial.p56f38d9d.orbit

import android.util.Log
import androidx.compose.ui.semantics.CustomAccessibilityAction
import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.AgentSummary
import com.example.orcaspatial.p56f38d9d.core.AttentionCue
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.CoreAmbience
import com.example.orcaspatial.p56f38d9d.core.CoreGlow
import com.example.orcaspatial.p56f38d9d.core.OrbColor
import com.example.orcaspatial.p56f38d9d.core.OrbMood
import com.example.orcaspatial.p56f38d9d.core.OrbSlot
import com.example.orcaspatial.p56f38d9d.core.OrbStyle
import com.example.orcaspatial.p56f38d9d.core.OrbVisuals
import com.example.orcaspatial.p56f38d9d.core.OrbitLayout
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Component
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.EntityQueryCondition
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.LookAtComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.Resource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.clearAccessibilityActions
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.platform.ViewPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-orb data read by [OrbitSystem]. Written on the main thread; the scene update runs there too. */
class OrbComponent : Component() {
    @Volatile var agentId: String = ""
    @Volatile var slot: OrbSlot? = null
    @Volatile var style: OrbStyle = OrbVisuals.styleOf(OrbMood.UNKNOWN)
    /** Desynchronizes pulses so a ring of orbs does not breathe in lockstep. */
    @Volatile var phase: Double = 0.0
    /** While selected the orb holds still so the user can read and act on it. */
    @Volatile var selected: Boolean = false
    /** Scene time until which an attention flash enlarges the halo. */
    @Volatile var flashUntil: Double = 0.0
    @Volatile var halo: Entity? = null
    @Volatile var frozenAngleTime: Double = -1.0
    /** Held in the user's hand: the system leaves its position alone. */
    @Volatile var dragging: Boolean = false
    /** Start of the current ripple wave (scene seconds), or -1 when none is running. */
    @Volatile var rippleStart: Double = -1.0
    /** Seconds between waves while the agent keeps asking; 0 means one-shot waves only. */
    @Volatile var ripplePeriod: Double = 0.0
    @Volatile var rippleColor: OrbColor = OrbVisuals.styleOf(OrbMood.NEEDS_YOU).color
    @Volatile var ripple: Entity? = null
    @Volatile var rippleMaterial: UnlitMaterial? = null

    override fun clone(): Component = OrbComponent().also {
        it.agentId = agentId
        it.slot = slot
        it.style = style
        it.phase = phase
        it.selected = selected
        it.flashUntil = flashUntil
        it.halo = halo
        it.frozenAngleTime = frozenAngleTime
        it.dragging = dragging
        it.rippleStart = rippleStart
        it.ripplePeriod = ripplePeriod
        it.rippleColor = rippleColor
        it.ripple = ripple
        it.rippleMaterial = rippleMaterial
    }
}

/** The Orca core as an ambient light; read by [OrbitSystem]. */
class CoreComponent : Component() {
    @Volatile var glow: Entity? = null
    @Volatile var coreMaterial: UnlitMaterial? = null
    @Volatile var glowMaterial: UnlitMaterial? = null
    @Volatile var target: CoreGlow = CoreAmbience.of(0, 0)
    /** Colours on screen, eased toward [target] so mood changes cross-fade. */
    @Volatile var shownCore: OrbColor = target.core
    @Volatile var shownGlow: OrbColor = target.glow
    /** Swells while a held orb is close enough to be opened. */
    @Volatile var hot: Boolean = false
    /** Scene time until which the core flashes after swallowing an orb. */
    @Volatile var flashUntil: Double = 0.0

    override fun clone(): Component = CoreComponent().also {
        it.glow = glow
        it.coreMaterial = coreMaterial
        it.glowMaterial = glowMaterial
        it.target = target
        it.shownCore = shownCore
        it.shownGlow = shownGlow
        it.hot = hot
        it.flashUntil = flashUntil
    }
}

/** The spinnable constellation frame: its angle, and the speed it coasts at after a flick. */
class SpinComponent : Component() {
    @Volatile var degrees: Float = 0f
    /** Degrees per second; decays after the user lets go. */
    @Volatile var velocity: Float = 0f
    @Volatile var dragging: Boolean = false

    override fun clone(): Component = SpinComponent().also {
        it.degrees = degrees
        it.velocity = velocity
        it.dragging = dragging
    }
}

/** Accessibility identity of the Orca core (file-local so the static A11Y index can read it). */
private const val ORBIT_CORE_SEMANTIC_ID = "orbit.core"

/** Returns the entity's transform, creating it when an entity type does not provide one. */
internal fun Entity.transform(): TransformComponent =
    components[TransformComponent::class.java] ?: TransformComponent().also { components.set(it) }

/** Shared scene clock, advanced by [OrbitSystem] so flashes can be scheduled from the UI. */
object OrbitClock {
    @Volatile var seconds: Double = 0.0
}

/**
 * Moves every orb along its planned slot, smooths re-layouts, and animates halos, ripples, the
 * core's ambient light and the constellation's coasting spin. Registered by the Agent Orbit
 * window for as long as it is open.
 */
class OrbitSystem : System() {
    override fun update(context: SceneUpdateContext) {
        val dt = context.deltaTime.toDouble().coerceIn(0.0, 0.1)
        OrbitClock.seconds += dt
        val t = OrbitClock.seconds
        // Exponential approach: new slots glide in over ~0.4 s instead of teleporting.
        val follow = (1.0 - exp(-dt * 7.0)).toFloat()
        val scene = context.scene
        scene.queryEntity(EntityQueryCondition.hasComponent(OrbComponent::class.java)).forEach { updateOrb(it, t, follow) }
        scene.queryEntity(EntityQueryCondition.hasComponent(CoreComponent::class.java)).forEach { updateCore(it, t, follow) }
        scene.queryEntity(EntityQueryCondition.hasComponent(SpinComponent::class.java)).forEach { updateSpin(it, dt) }
    }

    private fun updateOrb(entity: Entity, t: Double, follow: Float) {
        val orb = entity.components[OrbComponent::class.java] ?: return
        val slot = orb.slot ?: return
        val style = orb.style
        if (orb.selected && orb.frozenAngleTime < 0) orb.frozenAngleTime = t
        if (!orb.selected) orb.frozenAngleTime = -1.0
        if (!orb.dragging) {
            val at = if (orb.frozenAngleTime >= 0) orb.frozenAngleTime else t
            val target = slot.positionAt(at)
            val transform = entity.transform()
            val current = transform.position
            transform.setPosition(
                Vector3(
                    current.x + (target.x - current.x) * follow,
                    current.y + (target.y + style.liftMeters - current.y) * follow,
                    current.z + (target.z - current.z) * follow,
                ),
            )
        }
        orb.halo?.transform()?.let { halo ->
            val pulse = OrbVisuals.pulseScale(style, t, orb.phase)
            val flash = if (t < orb.flashUntil) 1f + 0.9f * sin(((orb.flashUntil - t) / 1.2) * PI).toFloat() else 1f
            val held = if (orb.selected || orb.dragging) 1.25f else 1f
            halo.setScaleVector(Vector3(pulse * flash * held))
        }
        animateRipple(orb, t)
    }

    /** One ring per wave: it grows out of the halo and fades; waiting agents send one every few seconds. */
    private fun animateRipple(orb: OrbComponent, t: Double) {
        val ring = orb.ripple ?: return
        val material = orb.rippleMaterial ?: return
        if (orb.rippleStart < 0) {
            if (orb.ripplePeriod > 0) {
                orb.rippleStart = t
            } else {
                if (ring.selfEnabled) ring.enabled = false
                return
            }
        }
        val age = t - orb.rippleStart
        if (age < RIPPLE_SECONDS) {
            val p = (age / RIPPLE_SECONDS).toFloat()
            val grown = 1f - (1f - p) * (1f - p)
            if (!ring.selfEnabled) ring.enabled = true
            ring.transform().setScaleVector(Vector3(1f + (RIPPLE_MAX_SCALE - 1f) * grown))
            val fade = (1f - p) * (1f - p) * RIPPLE_GAIN
            val c = orb.rippleColor
            material.setBaseColor(Color4(c.r * fade, c.g * fade, c.b * fade, 1f))
        } else {
            if (ring.selfEnabled) ring.enabled = false
            if (orb.ripplePeriod > 0) {
                if (age >= orb.ripplePeriod) orb.rippleStart = t
            } else {
                orb.rippleStart = -1.0
            }
        }
    }

    private fun updateCore(entity: Entity, t: Double, follow: Float) {
        val core = entity.components[CoreComponent::class.java] ?: return
        val target = core.target
        if (core.shownCore != target.core || core.shownGlow != target.glow) {
            core.shownCore = ease(core.shownCore, target.core, follow * 0.5f)
            core.shownGlow = ease(core.shownGlow, target.glow, follow * 0.5f)
            core.coreMaterial?.setBaseColor(core.shownCore.toColor4(1f))
            core.glowMaterial?.setBaseColor(core.shownGlow.toColor4(1f))
        }
        val breath = 1f + target.breathAmplitude * sin(2.0 * PI * target.breathHz * t).toFloat()
        val flash = if (t < core.flashUntil) 1f + 0.6f * sin(((core.flashUntil - t) / 0.8) * PI).toFloat() else 1f
        val hot = if (core.hot) 1.35f else 1f
        core.glow?.transform()?.setScaleVector(Vector3(target.glowScale * breath * flash * hot))
    }

    private fun updateSpin(entity: Entity, dt: Double) {
        val spin = entity.components[SpinComponent::class.java] ?: return
        if (!spin.dragging && spin.velocity != 0f) {
            spin.degrees = (spin.degrees + spin.velocity * dt.toFloat()) % 360f
            spin.velocity *= exp(-dt * SPIN_DAMPING).toFloat()
            if (abs(spin.velocity) < 0.5f) spin.velocity = 0f
        }
        entity.transform().setEulerAngles(EulerAngles(0f, spin.degrees, 0f))
    }

    private fun ease(from: OrbColor, to: OrbColor, k: Float): OrbColor {
        fun step(a: Float, b: Float) = if (abs(b - a) < 0.004f) b else (a + (b - a) * k).coerceIn(0f, 1f)
        return OrbColor(step(from.r, to.r), step(from.g, to.g), step(from.b, to.b))
    }

    companion object {
        const val RIPPLE_SECONDS = 1.4
        const val RIPPLE_MAX_SCALE = 2.6f
        const val RIPPLE_GAIN = 0.85f
        const val SPIN_DAMPING = 1.6
    }
}

internal fun OrbColor.toColor4(alpha: Float) = Color4(r, g, b, alpha)

/** What letting go of a held orb would do; shown next to the core while dragging. */
enum class DropHint { OPEN, SNOOZE }

/** What letting go of a held orb did. */
sealed interface DropResult {
    data object None : DropResult
    data class Open(val agentId: String) : DropResult
    data class Snooze(val agentId: String) : DropResult
}

/**
 * Owns the Agent Orbit entities (Orca core, orbit rings, agent orbs, ripples) inside one
 * SpatialView. All methods run on the main thread; [destroy] releases every entity this scene
 * created.
 */
class OrbitScene {
    private class Orb(
        val root: Entity,
        val core: ModelEntity,
        val coreMaterial: UnlitMaterial,
        val haloMaterial: UnlitMaterial,
        val component: OrbComponent,
        var color: OrbColor,
        var label: Entity? = null,
        /** Whether the published accessibility actions include "remind me later". */
        var offersSnooze: Boolean = false,
    )

    /** One cue that arrived before its orb existed (the snapshot and the cue race). */
    private class PendingCue(val agentId: String, val flash: AttentionCue?, val chime: AttentionCue?, val volume: Float, val at: Double)

    private sealed interface Drag {
        class OrbDrag(val agentId: String, val start: Vector3) : Drag {
            var lastAt = 0L
            var vx = 0f
            var vy = 0f
            var vz = 0f
            var hint: DropHint? = null
        }
        class SpinDrag : Drag {
            var lastAt = 0L
        }
    }

    private var root: Entity? = null
    /** Tilted, user-spinnable frame for the orbit rings and orbiting orbs. */
    private var spin: Entity? = null
    private var spinState: SpinComponent? = null
    /** Untilted, unspun frame: needs-you orbs park here so they always face the user. */
    private var attention: Entity? = null
    private val orbs = LinkedHashMap<String, Orb>()
    private val hitIds = HashMap<Long, String>()
    private var detailsPanel: Entity? = null
    private var messagePanel: Entity? = null
    private var coreLabel: Entity? = null
    private var fitScale = 1f
    private var drag: Drag? = null
    private val pending = ArrayList<PendingCue>()
    private val players = ArrayList<AudioPlayerController>()

    /*
     * Resource ownership: destroying an entity releases the resources it owns, so anything shared
     * by several orbs (sphere and ripple meshes, chimes) is made global and released only in
     * [destroy], after every entity that used it is gone. Per-orb materials and shapes die with
     * their orb.
     */
    private var orbMesh: MeshResource? = null
    private var haloMesh: MeshResource? = null
    private var rippleMesh: MeshResource? = null
    private var sounds: Map<AttentionCue, AudioResource> = emptyMap()
    /** Set by [destroy]; resources handed over afterwards are released instead of adopted. */
    private var disposed = false

    /** Localized accessibility text for one agent: (label, value). Set by the owning composable. */
    var describeAgent: (AgentSummary) -> Pair<String, String> = { it.title to it.status.wire }
    /** Localized (label, value) for the Orca core summary. */
    var describeCore: (AgentSnapshot) -> Pair<String, String> = { "Orca" to "${it.agents.size}" }
    /** Localized labels of the orb's actions. */
    var openActionLabel: String = "Open in Workbench"
    var selectActionLabel: String = "Select"
    var snoozeActionLabel: String = "Remind me later"
    /** Same business functions as the tap and drag gestures and the details panel buttons. */
    var onSelectAgent: (String) -> Unit = {}
    var onOpenAgent: (String) -> Unit = {}
    var onSnoozeAgent: (String) -> Boolean = { false }
    /** Called when what letting go would do changes while an orb is held. */
    var onDropHint: (DropHint?) -> Unit = {}
    /**
     * Which side of the volume the user looks from. Drops are judged the way the user sees them:
     * in the plane facing them, so pushing an orb "into" the core needs no precise depth.
     */
    var viewpoint: ViewPoint = ViewPoint.Front

    private var viewContent: SpatialViewContent? = null
    private var coreEntity: Entity? = null
    private var coreState: CoreComponent? = null
    private val agentsById = HashMap<String, AgentSummary>()
    private var attentionById: Map<String, AttentionItem> = emptyMap()

    /** Returns [existing] while it is still usable, else a new global sphere the scene owns. */
    private fun sharedSphere(existing: MeshResource?, radius: Float): MeshResource =
        existing?.takeIf { it.valid } ?: MeshResource.createSphere(radius).also { it.toGlobal() }

    fun build(content: SpatialViewContent, fitScale: Float) {
        if (root != null) return
        viewContent = content
        this.fitScale = fitScale
        val sceneRoot = Entity().apply { transform().setScaleVector(Vector3(fitScale)) }
        // Tilt the orbit planes toward the viewer so rings read as ellipses, not lines, at eye level.
        val tiltRoot = Entity().apply { transform().setEulerAngles(EulerAngles(ORBIT_TILT_DEGREES, 0f, 0f)) }
        val spinState = SpinComponent()
        val spinRoot = Entity().apply {
            transform()
            components.set(spinState)
        }
        val attentionRoot = Entity().apply { transform() }
        sceneRoot.addChild(tiltRoot)
        tiltRoot.addChild(spinRoot)
        sceneRoot.addChild(attentionRoot)
        buildCore(content, sceneRoot)
        buildRings(spinRoot)
        content.addEntity(sceneRoot)
        root = sceneRoot
        spin = spinRoot
        this.spinState = spinState
        attention = attentionRoot
    }

    private fun buildCore(content: SpatialViewContent, parent: Entity) {
        val calm = CoreAmbience.of(0, 0)
        val coreMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply { setBaseColor(calm.core.toColor4(1f)) }
        val core = ModelEntity(MeshResource.createSphere(OrbitLayout.CORE_RADIUS_METERS), coreMaterial)
        val glowMaterial = UnlitMaterial.create(BlendingMode.ADD).apply {
            setBaseColor(calm.glow.toColor4(1f))
            setDepthWrite(false)
        }
        val glow = ModelEntity(MeshResource.createSphere(OrbitLayout.CORE_RADIUS_METERS * 1.7f), glowMaterial).apply { transform() }
        core.components.set(AccessibilityComponent(label = "Orca", value = "").apply { isAccessibilityElement = true })
        // A turntable handle: drag the core to spin the constellation.
        core.components.set(InteractableComponent())
        core.components.set(HoverEffectComponent())
        core.components.set(
            CollisionComponent(
                collisionShape = listOf(ShapeResource.createSphere(radius = OrbitLayout.CORE_RADIUS_METERS * 1.5f)),
                physicsMaterial = PhysicsMaterialResource(),
            ),
        )
        val state = CoreComponent().also {
            it.glow = glow
            it.coreMaterial = coreMaterial
            it.glowMaterial = glowMaterial
            it.target = calm
        }
        core.components.set(state)
        parent.addChild(core)
        parent.addChild(glow)
        coreEntity = core
        coreState = state
        // The core summarizes the constellation; it publishes no actions of its own.
        content.setAccessibilityActions(core, ORBIT_CORE_SEMANTIC_ID) {}
    }

    /** Faint rings make the bands legible: active (inner), results (middle), quiet (outer). */
    private fun buildRings(parent: Entity) {
        val bands = listOf(OrbitLayout.Band.ACTIVE, OrbitLayout.Band.RESULTS, OrbitLayout.Band.QUIET)
        bands.forEach { band ->
            val material = UnlitMaterial.create(BlendingMode.ADD).apply {
                setBaseColor(Color4(0.20f, 0.30f, 0.48f, 1f))
                setDepthWrite(false)
            }
            // createTorus(outerRingRadius, innerRingRadius): a thin band around the orbit radius.
            val ring = ModelEntity(
                MeshResource.createTorus(band.baseRadius + RING_HALF_WIDTH, band.baseRadius - RING_HALF_WIDTH),
                material,
            )
            ring.transform().setPosition(Vector3(0f, band.height, 0f))
            parent.addChild(ring)
        }
    }

    /**
     * Reconciles orbs with [agents] and the attention state: snoozed agents drift on the outer
     * ring, agents that keep asking send ripples, and the core shows the overall mood.
     */
    fun sync(content: SpatialViewContent, agents: List<AgentSummary>, selectedId: String?, waiting: Map<String, AttentionItem>) {
        val spinRoot = spin ?: return
        val attentionRoot = attention ?: return
        attentionById = waiting
        val snoozed = waiting.values.filter { it.snoozed }.mapTo(HashSet()) { it.agentId }
        val slots = OrbitLayout.plan(agents, snoozed = snoozed).associateBy { it.agentId }
        val present = agents.associateBy { it.id }

        val gone = orbs.keys.filter { it !in present }
        gone.forEach { id -> orbs.remove(id)?.let { removeOrb(it) } }
        agentsById.clear()
        agentsById.putAll(present)
        val shown = AgentSnapshot(agents, SnapshotSource.NONE, 0L)
        coreEntity?.components?.get(AccessibilityComponent::class.java)?.let { a11y ->
            val (label, value) = describeCore(shown)
            a11y.label = label
            a11y.value = value
        }
        val asking = agents.count { it.status.needsYou && it.id !in snoozed }
        val failed = agents.count { OrbVisuals.moodOf(it.status) == OrbMood.FAILED }
        coreState?.target = CoreAmbience.of(asking, failed)

        agents.forEach { agent ->
            val slot = slots[agent.id] ?: return@forEach
            val isSnoozed = agent.id in snoozed
            val style = if (isSnoozed) OrbVisuals.snoozedStyle() else OrbVisuals.styleOf(agent.status)
            val frame = if (slot.band == OrbitLayout.Band.ATTENTION) attentionRoot else spinRoot
            val orb = orbs.getOrPut(agent.id) { createOrb(content, agent, slot, frame) }
            if (!orb.component.dragging && orb.root.getParent() !== frame) {
                // Changing frames (orbit <-> attention arc): keep the orb where it is on screen and
                // let it fly to its new slot instead of jumping.
                moveToFrame(orb, frame)
            }
            orb.component.slot = slot
            orb.label?.transform()?.setPosition(labelOffset(slot))
            orb.component.style = style
            orb.component.selected = agent.id == selectedId
            if (orb.color != style.color) {
                orb.color = style.color
                applyColor(orb, style.color)
            }
            orb.core.transform().setScaleVector(Vector3(slot.scale * style.radiusMeters / OrbVisuals.BASE_RADIUS_METERS))
            orb.core.components[AccessibilityComponent::class.java]?.let { a11y ->
                val (label, value) = describeAgent(agent)
                if (a11y.label != label) a11y.label = label
                if (a11y.value != value) a11y.value = value
            }
            val offersSnooze = agent.status.needsYou && !isSnoozed
            if (orb.offersSnooze != offersSnooze) {
                orb.offersSnooze = offersSnooze
                publishOrbSemantics(content, orb.core, agent, offersSnooze)
            }
            val keepsAsking = waiting[agent.id]?.escalated == true
            if (keepsAsking) {
                ensureRipple(orb)
                orb.component.rippleColor = OrbVisuals.styleOf(OrbMood.NEEDS_YOU).color
            }
            orb.component.ripplePeriod = if (keepsAsking) RIPPLE_PERIOD_SECONDS else 0.0
        }
        replayPending()
    }

    private fun createOrb(content: SpatialViewContent, agent: AgentSummary, slot: OrbSlot, parent: Entity): Orb {
        val style = OrbVisuals.styleOf(agent.status)
        val coreMaterial = UnlitMaterial.create(BlendingMode.OPAQUE)
        val haloMaterial = UnlitMaterial.create(BlendingMode.ADD).apply { setDepthWrite(false) }
        val coreMesh = sharedSphere(orbMesh, OrbVisuals.BASE_RADIUS_METERS).also { orbMesh = it }
        val glowMesh = sharedSphere(haloMesh, OrbVisuals.BASE_RADIUS_METERS * 1.9f).also { haloMesh = it }
        val core = ModelEntity(coreMesh, coreMaterial).apply {
            setName(HIT_PREFIX + agent.id)
            components.set(InteractableComponent())
            components.set(HoverEffectComponent())
            // A generous hit sphere: small orbs at arm's length are hard to target precisely.
            components.set(
                CollisionComponent(
                    collisionShape = listOf(ShapeResource.createSphere(radius = OrbVisuals.BASE_RADIUS_METERS * 1.6f)),
                    physicsMaterial = PhysicsMaterialResource(),
                ),
            )
        }
        val halo = ModelEntity(glowMesh, haloMaterial).apply { transform() }
        val component = OrbComponent().also {
            it.agentId = agent.id
            it.slot = slot
            it.style = style
            it.phase = (agent.id.hashCode() and 0xffff) / 65535.0 * Math.PI * 2
            it.halo = halo
        }
        val root = Entity().apply {
            // Born in the core: the orb flies out to its slot.
            transform().setPosition(Vector3(0f, 0f, 0f))
            components.set(component)
            addChild(core)
            addChild(halo)
        }
        parent.addChild(root)
        hitIds[core.id] = agent.id
        val offersSnooze = agent.status.needsYou && attentionById[agent.id]?.snoozed != true
        publishOrbSemantics(content, core, agent, offersSnooze)
        val orb = Orb(root, core, coreMaterial, haloMaterial, component, style.color, offersSnooze = offersSnooze)
        applyColor(orb, style.color)
        return orb
    }

    /**
     * Each orb is an Accessibility element: label = agent title, value = status (and workspace).
     * Click selects it (same as a tap); "Open in Workbench" focuses its worktree (same as dropping
     * it on the core); "Remind me later" snoozes a waiting agent (same as flinging it away).
     */
    private fun publishOrbSemantics(content: SpatialViewContent, core: Entity, agent: AgentSummary, offersSnooze: Boolean) {
        val (label, value) = describeAgent(agent)
        core.components.set(AccessibilityComponent(label = label, value = value).apply { isAccessibilityElement = true })
        val agentId = agent.id
        content.setAccessibilityActions(core, semanticIdFor(agentId)) {
            onClick(label = selectActionLabel) {
                onSelectAgent(agentId)
                true
            }
            customActions = listOfNotNull(
                CustomAccessibilityAction(openActionLabel) {
                    val known = agentsById[agentId]
                    if (known?.worktreeId != null) {
                        onOpenAgent(agentId)
                        true
                    } else {
                        false
                    }
                },
                if (offersSnooze) CustomAccessibilityAction(snoozeActionLabel) { onSnoozeAgent(agentId) } else null,
            )
        }
    }

    private fun applyColor(orb: Orb, color: OrbColor) {
        orb.coreMaterial.setBaseColor(Color4(color.r, color.g, color.b, 1f))
        // Additive halo: a dimmed copy of the colour reads as glow without washing out the core.
        orb.haloMaterial.setBaseColor(Color4(color.r * HALO_GAIN, color.g * HALO_GAIN, color.b * HALO_GAIN, 1f))
    }

    /** The ripple ring of an orb, created on first use; it faces the viewer and starts hidden. */
    private fun ensureRipple(orb: Orb): Entity {
        orb.component.ripple?.let { return it }
        val mesh = rippleMesh?.takeIf { it.valid }
            ?: MeshResource.createTorus(RIPPLE_RADIUS + RIPPLE_HALF_WIDTH, RIPPLE_RADIUS - RIPPLE_HALF_WIDTH)
                .also { it.toGlobal() }
                .also { rippleMesh = it }
        val material = UnlitMaterial.create(BlendingMode.ADD).apply {
            setBaseColor(Color4(0f, 0f, 0f, 1f))
            setDepthWrite(false)
        }
        // The torus lies flat; stand it up so the facing holder turns its face to the user.
        val ring = ModelEntity(mesh, material).apply { transform().setEulerAngles(EulerAngles(90f, 0f, 0f)) }
        val holder = Entity().apply {
            transform()
            addChild(ring)
            enabled = false
        }
        faceViewer(holder)
        orb.root.addChild(holder)
        orb.component.ripple = holder
        orb.component.rippleMaterial = material
        return holder
    }

    private fun moveToFrame(orb: Orb, frame: Entity) {
        val here = runCatching { orb.root.convertPositionTo(Vector3(0f, 0f, 0f), frame) }.getOrNull()
        orb.root.removeFromParent()
        if (here != null) orb.root.transform().setPosition(here)
        frame.addChild(orb.root)
    }

    private fun removeOrb(orb: Orb) {
        hitIds.remove(orb.core.id)
        viewContent?.clearAccessibilityActions(orb.core)
        orb.label?.let { label ->
            label.removeFromParent()
            orb.label = null
        }
        if ((drag as? Drag.OrbDrag)?.agentId == orb.component.agentId) {
            drag = null
            coreState?.hot = false
            onDropHint(null)
        }
        // Players are bound to the entity; release them before it goes.
        players.removeAll { player ->
            (player.entity === orb.root).also { if (it) closePlayer(player) }
        }
        orb.root.destroy(true)
    }

    /** Parents an attachment label to its orb (or re-parents after a re-layout). */
    fun attachLabel(agentId: String, label: Entity?) {
        val orb = orbs[agentId] ?: return
        if (label == null) return
        if (orb.label === label && label.getParent() === orb.root) return
        label.removeFromParent()
        label.transform().setPosition(labelOffset(orb.component.slot))
        faceViewer(label)
        orb.root.addChild(label)
        orb.label = label
    }

    /** Above the orb; neighbours on the attention arc stagger so their labels never overlap. */
    private fun labelOffset(slot: OrbSlot?): Vector3 =
        Vector3(0f, OrbVisuals.BASE_RADIUS_METERS * 2.6f + (slot?.labelTier ?: 0) * LABEL_TIER_STEP, 0f)

    /** Detaches labels of orbs that should no longer show one (the panel is about to be disposed). */
    fun detachLabelsExcept(keep: Set<String>) {
        orbs.forEach { (id, orb) ->
            if (id !in keep) {
                orb.label?.removeFromParent()
                orb.label = null
            }
        }
    }

    fun placeFixedPanel(kind: FixedPanel, panel: Entity?) {
        val sceneRoot = root ?: return
        if (panel == null) return
        val current = when (kind) {
            FixedPanel.DETAILS -> detailsPanel
            FixedPanel.MESSAGE -> messagePanel
            FixedPanel.CORE_LABEL -> coreLabel
        }
        if (current === panel && panel.getParent() === sceneRoot) return
        panel.removeFromParent()
        val position = when (kind) {
            // Above the attention arc and in front of its labels, so it never hides an orb.
            FixedPanel.DETAILS -> Vector3(0f, 0.2f, 0.27f)
            FixedPanel.MESSAGE -> Vector3(0f, -0.13f, 0.16f)
            FixedPanel.CORE_LABEL -> Vector3(0f, -OrbitLayout.CORE_RADIUS_METERS * 2.1f, 0f)
        }
        panel.transform().setPosition(position)
        faceViewer(panel)
        sceneRoot.addChild(panel)
        when (kind) {
            FixedPanel.DETAILS -> detailsPanel = panel
            FixedPanel.MESSAGE -> messagePanel = panel
            FixedPanel.CORE_LABEL -> coreLabel = panel
        }
    }

    fun clearFixedPanel(kind: FixedPanel) {
        when (kind) {
            FixedPanel.DETAILS -> detailsPanel?.removeFromParent().also { detailsPanel = null }
            FixedPanel.MESSAGE -> messagePanel?.removeFromParent().also { messagePanel = null }
            FixedPanel.CORE_LABEL -> coreLabel?.removeFromParent().also { coreLabel = null }
        }
    }

    private fun faceViewer(entity: Entity) {
        val lookAt = entity.components[LookAtComponent::class.java] ?: LookAtComponent().also { entity.components.set(it) }
        lookAt.alignLocalUpToWorldUp = true
        lookAt.setViewerAsTarget()
    }

    fun agentIdForHit(entity: Entity?): String? {
        var candidate = entity
        while (candidate != null) {
            hitIds[candidate.id]?.let { return it }
            candidate = candidate.getParent()
        }
        return null
    }

    fun isOrbHit(entity: Entity?): Boolean = agentIdForHit(entity) != null

    private fun isCoreHit(entity: Entity?): Boolean = entity != null && entity === coreEntity

    /** Orbs can be picked up; the core is a turntable handle. */
    fun isDraggable(entity: Entity?): Boolean = isOrbHit(entity) || isCoreHit(entity)

    // --- Direct manipulation -------------------------------------------------------------

    /** Picks up an orb (it leaves its orbit and follows the hand) or grabs the core to spin. */
    fun beginDrag(entity: Entity?, nowMillis: Long): Boolean {
        val sceneRoot = root ?: return false
        if (drag != null) return false
        if (isCoreHit(entity)) {
            spinState?.let {
                it.dragging = true
                it.velocity = 0f
            }
            drag = Drag.SpinDrag().also { it.lastAt = nowMillis }
            return true
        }
        val id = agentIdForHit(entity) ?: return false
        val orb = orbs[id] ?: return false
        moveToFrame(orb, sceneRoot)
        orb.component.dragging = true
        drag = Drag.OrbDrag(id, orb.root.transform().position).also { it.lastAt = nowMillis }
        return true
    }

    /**
     * Moves the held orb by a world-space delta in meters (x right, y up, z toward the user), or
     * spins the constellation when the core is held.
     */
    fun dragBy(dx: Float, dy: Float, dz: Float, nowMillis: Long) {
        when (val held = drag) {
            is Drag.OrbDrag -> {
                val orb = orbs[held.agentId] ?: return
                val lx = dx / fitScale
                val ly = dy / fitScale
                val lz = dz / fitScale
                val p = orb.root.transform().position
                val next = Vector3(
                    (p.x + lx).coerceIn(-DRAG_LIMIT_XZ, DRAG_LIMIT_XZ),
                    (p.y + ly).coerceIn(-DRAG_LIMIT_Y, DRAG_LIMIT_Y),
                    (p.z + lz).coerceIn(-DRAG_LIMIT_XZ, DRAG_LIMIT_XZ),
                )
                orb.root.transform().setPosition(next)
                val dt = ((nowMillis - held.lastAt).coerceIn(4L, 100L)) / 1000f
                held.vx = held.vx * 0.6f + (lx / dt) * 0.4f
                held.vy = held.vy * 0.6f + (ly / dt) * 0.4f
                held.vz = held.vz * 0.6f + (lz / dt) * 0.4f
                held.lastAt = nowMillis
                val hint = hintFor(held, next)
                if (hint != held.hint) {
                    held.hint = hint
                    coreState?.hot = hint == DropHint.OPEN
                    onDropHint(hint)
                }
            }
            is Drag.SpinDrag -> {
                val state = spinState ?: return
                val degrees = dx / fitScale * SPIN_DEGREES_PER_METER
                state.degrees = (state.degrees + degrees) % 360f
                val dt = ((nowMillis - held.lastAt).coerceIn(4L, 100L)) / 1000f
                state.velocity = (state.velocity * 0.6f + (degrees / dt) * 0.4f).coerceIn(-MAX_SPIN_SPEED, MAX_SPIN_SPEED)
                held.lastAt = nowMillis
            }
            null -> Unit
        }
    }

    /** Lets go: into the core opens the agent, flung away snoozes it, anywhere else it flies home. */
    fun endDrag(): DropResult {
        val held = drag ?: return DropResult.None
        drag = null
        return when (held) {
            is Drag.SpinDrag -> {
                // Keep the measured speed: the constellation coasts and slows down.
                spinState?.dragging = false
                DropResult.None
            }
            is Drag.OrbDrag -> {
                coreState?.hot = false
                if (held.hint != null) onDropHint(null)
                val orb = orbs[held.agentId] ?: return DropResult.None
                val p = orb.root.transform().position
                val (a, b) = inViewPlane(p.x, p.y, p.z)
                val (va, vb) = inViewPlane(held.vx, held.vy, held.vz)
                val distance = length(a, b, 0f)
                val outward = if (distance > 1e-4f) (va * a + vb * b) / distance else 0f
                val moved = moved(held, p)
                Log.i(TAG, "Let go %.3f m from the core as seen from %s, moved %.3f m, outward %.2f m/s".format(distance, viewpoint, moved, outward))
                val result = when {
                    moved < MIN_TRAVEL -> DropResult.None
                    distance <= CAPTURE_RADIUS -> DropResult.Open(held.agentId)
                    canSnooze(held.agentId) &&
                        (distance >= FLING_RADIUS || (outward >= FLING_SPEED && distance >= FLING_MIN_RADIUS)) ->
                        DropResult.Snooze(held.agentId)
                    else -> DropResult.None
                }
                settle(orb, swallowed = result is DropResult.Open)
                result
            }
        }
    }

    /** The gesture was interrupted: put the orb back on its way home. */
    fun cancelDrag() {
        val held = drag ?: return
        drag = null
        when (held) {
            is Drag.SpinDrag -> spinState?.dragging = false
            is Drag.OrbDrag -> {
                coreState?.hot = false
                if (held.hint != null) onDropHint(null)
                orbs[held.agentId]?.let { settle(it, swallowed = false) }
            }
        }
    }

    private fun settle(orb: Orb, swallowed: Boolean) {
        val frame = (if (orb.component.slot?.band == OrbitLayout.Band.ATTENTION) attention else spin) ?: return
        moveToFrame(orb, frame)
        if (swallowed) {
            // Into the core and back out: the drop "took", and the orb returns to its slot.
            orb.root.transform().setPosition(Vector3(0f, 0f, 0f))
            coreState?.flashUntil = OrbitClock.seconds + 0.8
        }
        orb.component.dragging = false
    }

    private fun hintFor(held: Drag.OrbDrag, p: Vector3): DropHint? {
        if (moved(held, p) < MIN_TRAVEL) return null
        val (a, b) = inViewPlane(p.x, p.y, p.z)
        val distance = length(a, b, 0f)
        return when {
            distance <= CAPTURE_RADIUS -> DropHint.OPEN
            canSnooze(held.agentId) && distance >= FLING_RADIUS -> DropHint.SNOOZE
            else -> null
        }
    }

    /** The two coordinates the user sees from [viewpoint] (horizontal across the view, vertical). */
    private fun inViewPlane(x: Float, y: Float, z: Float): Pair<Float, Float> = when (viewpoint) {
        ViewPoint.Right, ViewPoint.Left -> z to y
        else -> x to y
    }

    /** How far the held orb has travelled since it was picked up; tiny drags are not drops. */
    private fun moved(held: Drag.OrbDrag, p: Vector3): Float =
        length(p.x - held.start.x, p.y - held.start.y, p.z - held.start.z)

    private fun canSnooze(agentId: String): Boolean =
        agentsById[agentId]?.status?.needsYou == true && attentionById[agentId]?.snoozed != true

    private fun length(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)

    // --- Cues -----------------------------------------------------------------------------

    /**
     * Takes ownership of chimes produced by [loadChimes]. Main thread only. Every orb plays the same
     * chime, so they are made global; after [destroy] they are released instead of adopted.
     */
    fun adoptSounds(loaded: Map<AttentionCue, AudioResource>) {
        if (disposed) {
            loaded.values.forEach(::closeQuietly)
            return
        }
        sounds.values.filter { old -> loaded.values.none { it === old } }.forEach(::closeQuietly)
        loaded.values.forEach { it.toGlobal() }
        sounds = loaded
    }

    /** Flashes each orb's halo and sends one ripple in the cue's colour. */
    fun flash(cues: Map<String, AttentionCue>) {
        cues.forEach { (agentId, cue) ->
            val orb = orbs[agentId]
            if (orb == null) {
                pending += PendingCue(agentId, flash = cue, chime = null, volume = 0f, at = OrbitClock.seconds)
                return@forEach
            }
            orb.component.flashUntil = OrbitClock.seconds + 1.2
            ensureRipple(orb)
            orb.component.rippleColor = OrbVisuals.rippleColorOf(cue)
            orb.component.rippleStart = OrbitClock.seconds
        }
    }

    /**
     * Plays a cue from the agent's orb, or from the core when [agentId] is null (several agents at
     * once). Returns false when there is nothing to play it on yet; it is retried after the next
     * [sync] if the orb appears shortly.
     */
    fun chime(cue: AttentionCue, agentId: String?, volume: Float): Boolean {
        val emitter = if (agentId == null) coreEntity else orbs[agentId]?.root
        if (emitter == null) {
            if (agentId != null) pending += PendingCue(agentId, flash = null, chime = cue, volume = volume, at = OrbitClock.seconds)
            return false
        }
        val sound = sounds[cue] ?: return false
        reapPlayers()
        return runCatching {
            if (!emitter.components.has(ObjectAudioComponent::class.java)) {
                emitter.components.set(ObjectAudioComponent())
            }
            val player = emitter.prepareAudio(sound)
            if (!player.valid) return@runCatching false
            player.setVolume(volume.coerceIn(0f, 1f))
            player.play()
            players += player
            true
        }.onFailure { Log.w(TAG, "Positional cue failed", it) }.getOrDefault(false)
    }

    /** Replays cues whose orb has just been created; drops ones too old to still make sense. */
    private fun replayPending() {
        if (pending.isEmpty()) return
        val now = OrbitClock.seconds
        val due = pending.filter { orbs.containsKey(it.agentId) && now - it.at <= PENDING_SECONDS }
        pending.removeAll { orbs.containsKey(it.agentId) || now - it.at > PENDING_SECONDS }
        due.forEach { cue ->
            cue.flash?.let { flash(mapOf(cue.agentId to it)) }
            cue.chime?.let { chime(it, cue.agentId, cue.volume) }
        }
    }

    private fun reapPlayers() {
        players.removeAll { player ->
            val finished = !player.valid || player.isCompleted()
            if (finished) closePlayer(player)
            finished
        }
    }

    private fun closePlayer(player: AudioPlayerController) {
        runCatching { player.close() }.onFailure { Log.w(TAG, "Could not release an audio player", it) }
    }

    private fun closeQuietly(resource: Resource) {
        runCatching { resource.close() }.onFailure { Log.w(TAG, "Could not release ${resource.javaClass.simpleName}", it) }
    }

    fun destroy() {
        disposed = true
        drag = null
        players.forEach(::closePlayer)
        players.clear()
        pending.clear()
        orbs.values.forEach { removeOrb(it) }
        orbs.clear()
        hitIds.clear()
        listOf(detailsPanel, messagePanel, coreLabel).forEach { it?.removeFromParent() }
        detailsPanel = null
        messagePanel = null
        coreLabel = null
        root?.destroy(true)
        root = null
        spin = null
        spinState = null
        attention = null
        coreEntity = null
        coreState = null
        viewContent = null
        agentsById.clear()
        // Shared resources go last, once no entity references them any more.
        listOfNotNull(orbMesh, haloMesh, rippleMesh).forEach(::closeQuietly)
        orbMesh = null
        haloMesh = null
        rippleMesh = null
        sounds.values.forEach(::closeQuietly)
        sounds = emptyMap()
    }

    enum class FixedPanel { DETAILS, MESSAGE, CORE_LABEL }

    companion object {
        private const val TAG = "OrcaOrbitScene"
        const val HIT_PREFIX = "orb:"
        const val ORBIT_TILT_DEGREES = 24f
        const val AGENT_SEMANTIC_PREFIX = "orbit.agent."

        /** Stable, non-sensitive automation id for an agent orb (derived from its pane key). */
        fun semanticIdFor(agentId: String): String =
            AGENT_SEMANTIC_PREFIX + agentId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        private const val RING_HALF_WIDTH = 0.002f
        /** Height between label tiers (scene meters): a label is about this tall. */
        private const val LABEL_TIER_STEP = 0.042f
        private const val HALO_GAIN = 0.5f

        private const val RIPPLE_RADIUS = OrbVisuals.BASE_RADIUS_METERS * 1.9f
        private const val RIPPLE_HALF_WIDTH = 0.0022f
        /** A waiting agent that keeps asking sends one ring every few seconds. */
        private const val RIPPLE_PERIOD_SECONDS = 4.0
        /** A cue that raced ahead of its orb is still worth playing this long after it arrived. */
        private const val PENDING_SECONDS = 3.0

        /** Drop an orb this close to the core, as the user sees it (scene meters), to open it. */
        private const val CAPTURE_RADIUS = 0.06f
        /** A held orb must travel at least this far before letting go means anything. */
        private const val MIN_TRAVEL = 0.04f
        /** Beyond the outer ring, letting go snoozes a waiting agent... */
        private const val FLING_RADIUS = 0.25f
        /** ...as does a quick outward flick past the middle ring. */
        private const val FLING_MIN_RADIUS = 0.15f
        private const val FLING_SPEED = 0.35f
        private const val DRAG_LIMIT_XZ = 0.28f
        private const val DRAG_LIMIT_Y = 0.23f
        private const val SPIN_DEGREES_PER_METER = 600f
        private const val MAX_SPIN_SPEED = 360f

        /** Loads the attention chimes on a background dispatcher; hand the result to [adoptSounds]. */
        fun loadChimes(): Map<AttentionCue, AudioResource> {
            val files = mapOf(
                AttentionCue.NEEDS_YOU to "chime_needs_you.wav",
                AttentionCue.FINISHED to "chime_finished.wav",
                AttentionCue.FAILED to "chime_failed.wav",
            )
            val loaded = HashMap<AttentionCue, AudioResource>()
            files.forEach { (cue, file) ->
                runCatching { AudioResource.load("orca-$file", "asset://audio/$file", LoadType.FROM_ASSETS) }
                    .onSuccess { loaded[cue] = it }
                    .onFailure { Log.w(TAG, "Could not load $file", it) }
            }
            return loaded
        }
    }
}
