package com.example.orcaspatial.p56f38d9d.orbit

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.CustomAccessibilityAction
import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.AgentStatus
import com.example.orcaspatial.p56f38d9d.core.AgentSummary
import com.example.orcaspatial.p56f38d9d.core.AttentionCue
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.CoreAmbience
import com.example.orcaspatial.p56f38d9d.core.CoreGlow
import com.example.orcaspatial.p56f38d9d.core.DragVelocity
import com.example.orcaspatial.p56f38d9d.core.DropAction
import com.example.orcaspatial.p56f38d9d.core.DropRules
import com.example.orcaspatial.p56f38d9d.core.MutableVec3
import com.example.orcaspatial.p56f38d9d.core.OrbColor
import com.example.orcaspatial.p56f38d9d.core.OrbMood
import com.example.orcaspatial.p56f38d9d.core.OrbSlot
import com.example.orcaspatial.p56f38d9d.core.OrbStyle
import com.example.orcaspatial.p56f38d9d.core.OrbVisuals
import com.example.orcaspatial.p56f38d9d.core.OrbitChimeBuffer
import com.example.orcaspatial.p56f38d9d.core.OrbitDragIntent
import com.example.orcaspatial.p56f38d9d.core.OrbitLayout
import com.example.orcaspatial.p56f38d9d.core.OrbitMotion
import com.example.orcaspatial.p56f38d9d.core.OrbitPlan
import com.example.orcaspatial.p56f38d9d.core.OrbitPublicIds
import com.example.orcaspatial.p56f38d9d.core.OrbitRotation
import com.example.orcaspatial.p56f38d9d.core.OrbitTurn
import com.example.orcaspatial.p56f38d9d.core.RingGuide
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
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.Scene
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.audio.DistanceAttenuationMode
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
import java.util.IdentityHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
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
    /** The ripple ring's transform, kept so a running wave needs no lookup per frame. */
    @Volatile var rippleTransform: TransformComponent? = null
    /** Whether the ripple ring shows (tracked here, not read back from the entity every frame). */
    @Volatile var rippleShown: Boolean = false
    /** The floating label; hidden while an orbiting orb would put it over the Orca core. */
    @Volatile var label: Entity? = null
    /** Whether [label] is hidden because it would sit over the core. */
    @Volatile var labelHidden: Boolean = false
    /** The scene root the core sits at the origin of (labels are judged in its frame). */
    @Volatile var frameRef: Entity? = null
    /** Which side of the volume the user looks from. */
    @Volatile var view: ViewPoint = ViewPoint.Front
    /** Scene time its agent left and the orb began to fade out, or -1. */
    @Volatile var fadeStart: Double = -1.0
    /** Fully faded; the scene may destroy it. */
    @Volatile var faded: Boolean = false
    /** Fades the orb out; attached to the orb when its agent leaves. */
    @Volatile var opacity: OpacityControllerComponent? = null
    /**
     * Where the orb sits in its parent's frame, as last placed. [OrbitSystem] eases this toward the
     * slot and writes it to the transform, so it never reads the transform back; the scene keeps it
     * up to date whenever it moves the orb itself.
     */
    val shown = MutableVec3()
    /** Settled on a slot that holds still (parked, or selected): nothing to write until it moves. */
    @Volatile var atRest: Boolean = false
    /** Halo scale last written; steady halos are not rewritten. */
    @Volatile var haloScale: Float = Float.NaN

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
        it.rippleTransform = rippleTransform
        it.rippleShown = rippleShown
        it.label = label
        it.labelHidden = labelHidden
        it.frameRef = frameRef
        it.view = view
        it.fadeStart = fadeStart
        it.faded = faded
        it.opacity = opacity
        it.shown.set(shown.x, shown.y, shown.z)
        it.atRest = atRest
        it.haloScale = haloScale
    }
}

/** The attention frame (arc, details, hints) turns to the side of the volume the user looks from. */
class FacingComponent : Component() {
    @Volatile var targetYaw: Float = 0f
    @Volatile var shownYaw: Float = 0f

    override fun clone(): Component = FacingComponent().also {
        it.targetYaw = targetYaw
        it.shownYaw = shownYaw
    }
}

/** A dotted tether from a waiting worker on the arc back to its coordinator's orb. */
class TetherComponent : Component() {
    @Volatile var from: Entity? = null
    @Volatile var to: Entity? = null
    /** Frame the dots are positioned in (the scene root). */
    @Volatile var frame: Entity? = null
    @Volatile var dots: List<Entity> = emptyList()

    override fun clone(): Component = TetherComponent().also {
        it.from = from
        it.to = to
        it.frame = frame
        it.dots = dots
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
    /** Angle last written to the frame; a turntable at rest is not rewritten. */
    @Volatile var shownDegrees: Float = Float.NaN

    override fun clone(): Component = SpinComponent().also {
        it.degrees = degrees
        it.velocity = velocity
        it.dragging = dragging
        it.shownDegrees = shownDegrees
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
 * Changes whenever [OrbitScene] creates, destroys or re-parents an entity [OrbitSystem] animates.
 * The system keeps the entities and components it animates between frames and drops them all as
 * soon as this moves, so it never touches an entity after it was destroyed. Both run on the main
 * thread.
 */
object OrbitEntities {
    @Volatile var revision: Int = 0
        private set

    fun changed() {
        revision++
    }
}

/**
 * Moves every orb along its planned slot, smooths re-layouts, and animates halos, ripples, the
 * core's ambient light and the constellation's coasting spin. Registered by the Agent Orbit
 * window for as long as it is open.
 *
 * Per frame it only does what changes something: what it animates is looked up once per
 * [OrbitEntities.revision] instead of queried every frame, orbs settled on a still slot and
 * steady halos are not rewritten, and the turntable is only turned while it moves.
 */
class OrbitSystem : System() {
    private class OrbView(val entity: Entity, val orb: OrbComponent, val transform: TransformComponent, val halo: TransformComponent?)
    private class CoreView(val core: CoreComponent, val glow: TransformComponent?)
    private class SpinView(val spin: SpinComponent, val transform: TransformComponent)
    private class FacingView(val facing: FacingComponent, val transform: TransformComponent)
    private class TetherView(val tether: TetherComponent, val dots: List<TransformComponent>)

    /** What one scene holds for this system, valid for one [OrbitEntities.revision]. */
    private class Animated(
        val orbs: List<OrbView>,
        val cores: List<CoreView>,
        val spins: List<SpinView>,
        val facings: List<FacingView>,
        val tethers: List<TetherView>,
    ) {
        val isEmpty: Boolean
            get() = orbs.isEmpty() && cores.isEmpty() && spins.isEmpty() && facings.isEmpty() && tethers.isEmpty()
    }

    /** Updates arrive per container scene; only the Agent Orbit volume's holds anything of ours. */
    private val animated = IdentityHashMap<Scene, Animated>()
    private var revision = -1
    /** Scratch target position, reused every frame. */
    private val target = MutableVec3()

    override fun update(context: SceneUpdateContext) {
        if (revision != OrbitEntities.revision) {
            // Something was created, destroyed or moved between frames: forget every handle first.
            animated.clear()
            revision = OrbitEntities.revision
        }
        val here = animated.getOrPut(context.scene) { collect(context.scene) }
        if (here.isEmpty) return
        val dt = context.deltaTime.toDouble().coerceIn(0.0, 0.1)
        OrbitClock.seconds += dt
        val t = OrbitClock.seconds
        // Exponential approach: new slots glide in over ~0.4 s instead of teleporting.
        val follow = (1.0 - exp(-dt * 7.0)).toFloat()
        for (i in here.orbs.indices) updateOrb(here.orbs[i], t, follow)
        for (i in here.cores.indices) updateCore(here.cores[i], t, follow)
        for (i in here.spins.indices) updateSpin(here.spins[i], dt)
        for (i in here.facings.indices) updateFacing(here.facings[i], follow)
        for (i in here.tethers.indices) updateTether(here.tethers[i])
    }

    private fun collect(scene: Scene): Animated {
        fun withComponent(type: Class<out Component>) = scene.queryEntity(EntityQueryCondition.hasComponent(type))
        return Animated(
            orbs = withComponent(OrbComponent::class.java).mapNotNull { entity ->
                entity.components[OrbComponent::class.java]?.let { OrbView(entity, it, entity.transform(), it.halo?.transform()) }
            },
            cores = withComponent(CoreComponent::class.java).mapNotNull { entity ->
                entity.components[CoreComponent::class.java]?.let { CoreView(it, it.glow?.transform()) }
            },
            spins = withComponent(SpinComponent::class.java).mapNotNull { entity ->
                entity.components[SpinComponent::class.java]?.let { SpinView(it, entity.transform()) }
            },
            facings = withComponent(FacingComponent::class.java).mapNotNull { entity ->
                entity.components[FacingComponent::class.java]?.let { FacingView(it, entity.transform()) }
            },
            tethers = withComponent(TetherComponent::class.java).mapNotNull { entity ->
                entity.components[TetherComponent::class.java]?.let { tether -> TetherView(tether, tether.dots.map { it.transform() }) }
            },
        )
    }

    private fun updateOrb(view: OrbView, t: Double, follow: Float) {
        val orb = view.orb
        if (orb.fadeStart >= 0) {
            // Its agent left: fade out (label included) while shrinking a little; the scene
            // destroys it once it is invisible. Once faded there is nothing left to write.
            if (orb.faded) return
            val left = (1.0 - (t - orb.fadeStart) / FADE_SECONDS).coerceIn(0.0, 1.0).toFloat()
            orb.opacity?.opacity = left
            view.transform.setScaleVector(Vector3(0.7f + 0.3f * left))
            if (left <= 0f) orb.faded = true
            return
        }
        val slot = orb.slot ?: return
        val style = orb.style
        orb.label?.let { label ->
            val hide = !OrbVisuals.labelAlwaysShown(slot.parked, orb.selected) && labelCoversCore(view.entity, orb)
            if (hide != orb.labelHidden) {
                label.enabled = !hide
                orb.labelHidden = hide
            }
        }
        if (orb.selected && orb.frozenAngleTime < 0) orb.frozenAngleTime = t
        if (!orb.selected) orb.frozenAngleTime = -1.0
        if (!orb.dragging) {
            slot.positionAt(if (orb.frozenAngleTime >= 0) orb.frozenAngleTime else t, target)
            moveToward(view, target.x, target.y + style.liftMeters, target.z, follow)
        }
        view.halo?.let { halo ->
            val pulse = OrbVisuals.pulseScale(style, t, orb.phase)
            val flash = if (t < orb.flashUntil) 1f + 0.9f * sin(((orb.flashUntil - t) / 1.2) * PI).toFloat() else 1f
            val held = if (orb.selected || orb.dragging) 1.25f else 1f
            val scale = pulse * flash * held
            if (scale != orb.haloScale) {
                orb.haloScale = scale
                halo.setScaleVector(Vector3(scale))
            }
        }
        animateRipple(orb, t)
    }

    /**
     * Eases the orb toward its slot (around the core when the slot is far round the ring, see
     * [OrbitMotion]). An orb that has settled on a slot that holds still is left alone.
     */
    private fun moveToward(view: OrbView, tx: Float, ty: Float, tz: Float, follow: Float) {
        val orb = view.orb
        val p = orb.shown
        if (abs(tx - p.x) < REST_METERS && abs(ty - p.y) < REST_METERS && abs(tz - p.z) < REST_METERS) {
            if (orb.atRest) return
            p.set(tx, ty, tz)
            orb.atRest = true
        } else {
            orb.atRest = false
            OrbitMotion.approach(p, tx, ty, tz, follow)
        }
        view.transform.setPosition(Vector3(p.x, p.y, p.z))
    }

    /**
     * Whether an orbiting orb's label would sit over the Orca core as the user sees it (a failed
     * orb passing in front of the core, say). Such labels hide until the orb moves on; a selected
     * orb keeps its label (see [OrbVisuals.labelAlwaysShown]).
     */
    private fun labelCoversCore(entity: Entity, orb: OrbComponent): Boolean {
        val frame = orb.frameRef ?: return false
        val local = orb.shown
        val p = positionIn(Vector3(local.x, local.y, local.z), entity.getParent(), frame) ?: return false
        val across = when (orb.view) {
            ViewPoint.Right, ViewPoint.Left -> p.z
            else -> p.x
        }
        return OrbVisuals.labelCoversCore(across, p.y)
    }

    /**
     * Where [entity]'s origin is in [frame] (one of its ancestors), composed from the local
     * transforms on the way up. Per-frame callers use this instead of `convertPositionTo`, which
     * the SDK logs on every call. Frames between them are unscaled (only the scene root scales).
     */
    private fun positionIn(entity: Entity, frame: Entity): Vector3? = positionIn(entity.transform().position, entity.getParent(), frame)

    /** [local], a position in [parent]'s frame, expressed in [frame] (an ancestor of [parent]). */
    private fun positionIn(local: Vector3, parent: Entity?, frame: Entity): Vector3? {
        var p = local
        var at = parent
        while (at != null && at !== frame) {
            val t = at.transform()
            p = t.quaternion.rotateVector(p) + t.position
            at = at.getParent()
        }
        return if (at === frame) p else null
    }

    private fun updateFacing(view: FacingView, follow: Float) {
        val facing = view.facing
        // Shortest way round, eased like the orbs so a change of side reads as a turn.
        val delta = ((facing.targetYaw - facing.shownYaw) % 360f + 540f) % 360f - 180f
        if (abs(delta) < 0.05f) {
            if (facing.shownYaw == facing.targetYaw) return
            facing.shownYaw = facing.targetYaw
        } else {
            facing.shownYaw += delta * follow * 0.6f
        }
        view.transform.setEulerAngles(EulerAngles(0f, facing.shownYaw, 0f))
    }

    private fun updateTether(view: TetherView) {
        val tether = view.tether
        val frame = tether.frame ?: return
        val a = tether.from?.let { positionIn(it, frame) } ?: return
        val b = tether.to?.let { positionIn(it, frame) } ?: return
        val n = view.dots.size
        for (i in 0 until n) {
            val f = (i + 1f) / (n + 1f)
            view.dots[i].setPosition(Vector3(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, a.z + (b.z - a.z) * f))
        }
    }

    /** One ring per wave: it grows out of the halo and fades; waiting agents send one every few seconds. */
    private fun animateRipple(orb: OrbComponent, t: Double) {
        val ring = orb.ripple ?: return
        val material = orb.rippleMaterial ?: return
        if (orb.rippleStart < 0) {
            if (orb.ripplePeriod > 0) {
                orb.rippleStart = t
            } else {
                showRipple(orb, ring, false)
                return
            }
        }
        val age = t - orb.rippleStart
        if (age < RIPPLE_SECONDS) {
            val p = (age / RIPPLE_SECONDS).toFloat()
            val grown = 1f - (1f - p) * (1f - p)
            showRipple(orb, ring, true)
            orb.rippleTransform?.setScaleVector(Vector3(1f + (RIPPLE_MAX_SCALE - 1f) * grown))
            val fade = (1f - p) * (1f - p) * RIPPLE_GAIN
            val c = orb.rippleColor
            material.setBaseColor(Color4(c.r * fade, c.g * fade, c.b * fade, 1f))
        } else {
            showRipple(orb, ring, false)
            if (orb.ripplePeriod > 0) {
                if (age >= orb.ripplePeriod) orb.rippleStart = t
            } else {
                orb.rippleStart = -1.0
            }
        }
    }

    private fun showRipple(orb: OrbComponent, ring: Entity, show: Boolean) {
        if (orb.rippleShown == show) return
        ring.enabled = show
        orb.rippleShown = show
    }

    private fun updateCore(view: CoreView, t: Double, follow: Float) {
        val core = view.core
        val target = core.target
        if (core.shownCore != target.core || core.shownGlow != target.glow) {
            core.shownCore = ease(core.shownCore, target.core, follow * 0.5f)
            core.shownGlow = ease(core.shownGlow, target.glow, follow * 0.5f)
            core.coreMaterial?.setBaseColor(core.shownCore.toColor4(1f))
            core.glowMaterial?.setBaseColor(core.shownGlow.toColor4(1f))
        }
        // The glow always breathes, so it is written every frame.
        val breath = 1f + target.breathAmplitude * sin(2.0 * PI * target.breathHz * t).toFloat()
        val flash = if (t < core.flashUntil) 1f + 0.6f * sin(((core.flashUntil - t) / 0.8) * PI).toFloat() else 1f
        val hot = if (core.hot) 1.35f else 1f
        view.glow?.setScaleVector(Vector3(target.glowScale * breath * flash * hot))
    }

    private fun updateSpin(view: SpinView, dt: Double) {
        val spin = view.spin
        if (!spin.dragging && spin.velocity != 0f) {
            spin.degrees = (spin.degrees + spin.velocity * dt.toFloat()) % 360f
            spin.velocity *= exp(-dt * SPIN_DAMPING).toFloat()
            if (abs(spin.velocity) < 0.5f) spin.velocity = 0f
        }
        // Turned only while held or coasting.
        if (spin.degrees == spin.shownDegrees) return
        spin.shownDegrees = spin.degrees
        view.transform.setEulerAngles(EulerAngles(0f, spin.degrees, 0f))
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
        /** A departing agent's orb fades out over this long. */
        const val FADE_SECONDS = 0.45
        /** An orb this close to a slot that holds still has arrived (scene meters). */
        const val REST_METERS = 1e-4f
    }
}

internal fun OrbColor.toColor4(alpha: Float) = Color4(r, g, b, alpha)

/** What letting go of a held orb would do; shown next to the core while dragging. */
enum class DropHint { OPEN, SNOOZE, CLEAR }

/** What letting go of a held orb did. */
sealed interface DropResult {
    data object None : DropResult
    data class Open(val agentId: String) : DropResult
    data class Snooze(val agentId: String) : DropResult
    /** A finished agent flung away: clear it from Orca's list. */
    data class Clear(val agentId: String) : DropResult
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
        /** Whether the published accessibility actions include "clear from the list". */
        var offersClear: Boolean = false,
        var offersOpen: Boolean = false,
        /** Tilted red ring a failed agent wears (shape, not only colour, says "failed"). */
        var failRing: Entity? = null,
        var selectionRing: Entity? = null,
        /** Core scale the hit sphere was sized for. */
        var hitScale: Float = 1f,
        /** Halo brightness: finished turns nobody has read yet glow a little brighter. */
        var haloGain: Float = HALO_GAIN,
        /** When the orb started fading out (elapsed realtime), 0 while it is alive. */
        var retiredAtMillis: Long = 0L,
    )

    /** One cue that arrived before its orb existed (the snapshot and the cue race). */
    private class PendingCue(val agentId: String, val flash: AttentionCue, val at: Double)

    private sealed interface Drag {
        class OrbDrag(val agentId: String, val start: Vector3, val velocity: DragVelocity, val intent: OrbitDragIntent) : Drag {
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
    private var sheetPanel: Entity? = null
    private var detailsPanel: Entity? = null
    private var messagePanel: Entity? = null
    private var coreLabel: Entity? = null
    private var fitScale = 1f
    private var drag: Drag? = null
    private val pending = ArrayList<PendingCue>()
    private val chimeBuffer = OrbitChimeBuffer()
    /** Current authority, supplied by the window; scene snapshots are only render state. */
    var currentAudioAgents: () -> List<AgentSummary> = { emptyList() }
    var currentAudioSuppressed: () -> Set<String> = { emptySet() }
    /** Agents the current plan does not draw (orb budget, compact volume): their cues use the core. */
    private var undrawn: Set<String> = emptySet()
    private val players = ArrayList<AudioPlayerController>()
    /** Orbs whose agent left, fading out; destroyed once invisible. */
    private val dying = ArrayList<Orb>()
    /** Guide rings under the orbit rings, rebuilt when the planned radii change. */
    private var guides: List<RingGuide> = emptyList()
    private val guideRings = ArrayList<Entity>()
    /** Waiting worker id -> (coordinator id, dotted tether entity). */
    private val tethers = HashMap<String, Pair<String, Entity>>()
    /** Turns of the attention frame and of the orbit planes, both toward the user's side. */
    private var facings: List<FacingComponent> = emptyList()

    /*
     * Resource ownership: destroying an entity releases the resources it owns, so anything shared
     * by several orbs (sphere and ripple meshes, chimes) is made global and released only in
     * [destroy], after every entity that used it is gone. Per-orb materials and shapes die with
     * their orb. [OrbitSystem] keeps handles to what it animates between frames, so every place
     * that creates, destroys or re-parents such an entity calls [OrbitEntities.changed] before
     * the next frame.
     */
    private var orbMesh: MeshResource? = null
    private var haloMesh: MeshResource? = null
    private var rippleMesh: MeshResource? = null
    private var tetherDotMesh: MeshResource? = null
    private var failRingMesh: MeshResource? = null
    private var sounds: Map<AttentionCue, AudioResource> = emptyMap()
    /** Set by [destroy]; resources handed over afterwards are released instead of adopted. */
    private var disposed = false

    /** Localized accessibility text for one agent: (label, value). Set by the owning composable. */
    var describeAgent: (AgentSummary) -> Pair<String, String> = { it.title to it.status.wire }
    /** Localized (label, value) for the Orca core summary. */
    var describeCore: (AgentSnapshot) -> Pair<String, String> = { "Orca" to "${it.agents.size}" }
    /** Localized labels of the orb's actions. */
    var canOpenAgent: (AgentSummary) -> Boolean = { false }
    /** The hub may already have a newer snapshot than the last frame of the scene. */
    var currentAgent: (String) -> AgentSummary? = { agentsById[it] }
    var currentSnoozed: (String) -> Boolean = { attentionById[it]?.snoozed == true }
    private var browsing = false
    var quiet: Boolean = false
        set(value) {
            field = value
            if (value) chimeBuffer.clear()
        }
    var rotateLeftLabel: String = "Rotate left"
    var rotateRightLabel: String = "Rotate right"
    var resetRotationLabel: String = "Reset rotation"
    var openActionLabel: String = "Open in Workbench"
    var selectActionLabel: String = "Select"
    var snoozeActionLabel: String = "Remind me later"
    /** Same business functions as the tap and drag gestures and the details panel buttons. */
    var onSelectAgent: (String) -> Unit = {}
    var onOpenAgent: (String) -> Unit = {}
    var onSnoozeAgent: (String) -> Boolean = { false }
    /** Called when what letting go would do changes while an orb is held. */
    var onDropHint: (DropHint?) -> Unit = {}
    var onHeldAgent: (String?) -> Unit = {}
    /**
     * Which side of the volume the user looks from. Drops are judged the way the user sees them:
     * in the plane facing them, so pushing an orb "into" the core needs no precise depth.
     */
    var viewpoint: ViewPoint = ViewPoint.Front
        set(value) {
            if (field != value) cancelDrag()
            field = value
            // The arc, the details panel and the hints turn to the user's side of the volume.
            val yaw = yawFor(value)
            facings.forEach { it.targetYaw = yaw }
            orbs.values.forEach { it.component.view = value }
        }

    /** Whether a finished agent can be cleared from Orca's list (live data only). Set by the window. */
    var canClearAgent: (AgentSummary) -> Boolean = { false }
    var clearActionLabel: String = "Clear from list"
    var onClearAgent: (String) -> Boolean = { false }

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
        // The tilt turns with the user's side, so from the side the rings do not stand on edge and
        // the labels riding them stay upright.
        val orbitFacing = FacingComponent().also {
            it.targetYaw = yawFor(viewpoint)
            it.shownYaw = it.targetYaw
        }
        val orbitTurn = Entity().apply {
            transform().setEulerAngles(EulerAngles(0f, orbitFacing.shownYaw, 0f))
            components.set(orbitFacing)
        }
        val tiltRoot = Entity().apply { transform().setEulerAngles(EulerAngles(ORBIT_TILT_DEGREES, 0f, 0f)) }
        val spinState = SpinComponent()
        val spinRoot = Entity().apply {
            transform()
            components.set(spinState)
        }
        val facing = FacingComponent().also {
            it.targetYaw = yawFor(viewpoint)
            it.shownYaw = it.targetYaw
        }
        val attentionRoot = Entity().apply {
            transform().setEulerAngles(EulerAngles(0f, facing.shownYaw, 0f))
            components.set(facing)
        }
        sceneRoot.addChild(orbitTurn)
        orbitTurn.addChild(tiltRoot)
        tiltRoot.addChild(spinRoot)
        sceneRoot.addChild(attentionRoot)
        buildCore(content, sceneRoot)
        content.addEntity(sceneRoot)
        OrbitEntities.changed()
        root = sceneRoot
        spin = spinRoot
        this.spinState = spinState
        attention = attentionRoot
        facings = listOf(facing, orbitFacing)
    }

    /** Scale of the whole constellation; follows the volume when the user resizes it. */
    fun setFitScale(scale: Float) {
        if (scale == fitScale) return
        cancelDrag()
        fitScale = scale
        root?.transform()?.setScaleVector(Vector3(scale))
    }

    /**
     * Turn of the attention frame toward the user. The system names the side of the volume the
     * user sees: [ViewPoint.Left] means they stand at the volume's own left, which is +x in the
     * scene (their right when they faced its front), and a positive yaw turns +z toward +x.
     */
    private fun yawFor(view: ViewPoint): Float = when (view) {
        ViewPoint.Left -> 90f
        ViewPoint.Back -> 180f
        ViewPoint.Right -> -90f
        else -> 0f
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
        publishCoreSemantics(content, core)
    }

    private fun publishCoreSemantics(content: SpatialViewContent, core: Entity) {
        core.components.set(AccessibilityComponent(label = "Orca", value = "").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(core, ORBIT_CORE_SEMANTIC_ID) {
            customActions = listOf(
                CustomAccessibilityAction(rotateLeftLabel) { rotateStep(-30f); true },
                CustomAccessibilityAction(rotateRightLabel) { rotateStep(30f); true },
                CustomAccessibilityAction(resetRotationLabel) { resetRotation(); true },
            )
        }
    }

    fun rotateStep(degrees: Float) {
        cancelDrag()
        spinState?.velocity = 0f
        rotateBy(degrees)
    }

    private fun rotateBy(degrees: Float) {
        spinState?.let { it.degrees = (it.degrees + degrees) % 360f }
    }

    fun resetRotation() {
        cancelDrag()
        spinState?.let { it.degrees = 0f; it.velocity = 0f }
    }

    /**
     * Faint guide rings make the bands legible: active (inner), results (middle), quiet (outer),
     * plus any overflow ring. Rebuilt only when the planned radii change.
     */
    private fun updateGuides(wanted: List<RingGuide>) {
        if (wanted == guides) return
        val spinRoot = spin ?: return
        // Each ring owns its mesh and material, so destroying it releases both.
        guideRings.forEach { it.destroy(true) }
        guideRings.clear()
        wanted.forEach { guide ->
            val material = UnlitMaterial.create(BlendingMode.ADD).apply {
                setBaseColor(Color4(0.20f, 0.30f, 0.48f, 1f))
                setDepthWrite(false)
            }
            // createTorus(outerRingRadius, innerRingRadius): a thin band around the orbit radius.
            val ring = ModelEntity(
                MeshResource.createTorus(guide.radiusMeters + RING_HALF_WIDTH, guide.radiusMeters - RING_HALF_WIDTH),
                material,
            )
            ring.transform().setPosition(Vector3(0f, guide.heightMeters, 0f))
            spinRoot.addChild(ring)
            guideRings += ring
        }
        guides = wanted
    }

    /**
     * Reconciles orbs with the [plan] and the attention state: snoozed agents drift on the outer
     * ring, agents that keep asking send ripples, workers circle their coordinator (or, waiting,
     * keep a tether to it), failed agents wear a red ring, and the core shows the overall mood.
     * Agents the plan leaves out get no orb; agents that left fade out.
     */
    fun sync(
        content: SpatialViewContent,
        agents: List<AgentSummary>,
        selectedId: String?,
        waiting: Map<String, AttentionItem>,
        plan: OrbitPlan,
        showSheet: Boolean,
    ) {
        val pageChanged = browsing != showSheet
        browsing = showSheet
        undrawn = plan.hidden.toHashSet()
        val sceneRoot = root ?: return
        val spinRoot = spin ?: return
        reapFaded()
        attentionById = waiting
        val snoozed = waiting.values.filter { it.snoozed }.mapTo(HashSet()) { it.agentId }
        val slots = plan.slots.associateBy { it.agentId }
        val present = agents.associateBy { it.id }

        val gone = orbs.keys.filter { it !in slots || it !in present }
        gone.forEach { id -> orbs.remove(id)?.let { retireOrb(it) } }
        agentsById.clear()
        agentsById.putAll(present)
        (drag as? Drag.OrbDrag)?.let { if (!validDrag(it)) cancelDrag() }
        updateGuides(plan.guides)
        if (pageChanged) {
            coreEntity?.let { core ->
                core.enabled = !browsing
                if (browsing) {
                    content.clearAccessibilityActions(core)
                    core.components.remove(AccessibilityComponent::class.java)
                } else publishCoreSemantics(content, core)
            }
            coreState?.glow?.enabled = !browsing
            spinRoot.enabled = !browsing
            OrbitEntities.changed()
        }
        coreEntity?.components?.get(AccessibilityComponent::class.java)?.let { a11y ->
            val (label, value) = describeCore(AgentSnapshot(agents, SnapshotSource.NONE, 0L))
            if (a11y.label != label) a11y.label = label
            if (a11y.value != value) a11y.value = value
        }
        val asking = agents.count { it.status.needsYou && it.id !in snoozed }
        val failed = agents.count { OrbVisuals.moodOf(it.status) == OrbMood.FAILED }
        coreState?.target = CoreAmbience.of(asking, failed)

        // Coordinators first, so their workers have an orb to circle.
        plan.slots.sortedBy { if (it.satellite) 1 else 0 }.forEach { slot ->
            val agent = present[slot.agentId] ?: return@forEach
            val isSnoozed = agent.id in snoozed
            val style = if (isSnoozed) OrbVisuals.snoozedStyle() else OrbVisuals.styleOf(agent.status)
            val frame = frameFor(slot) ?: spinRoot
            val orb = orbs.getOrPut(agent.id) { createOrb(content, agent, slot, frame) }
            if (!orb.component.dragging && orb.root.getParent() !== frame) {
                // Changing frames (orbit <-> attention arc <-> coordinator): keep the orb where it
                // is on screen and let it fly to its new slot instead of jumping.
                moveToFrame(orb, frame)
            }
            if (orb.root.selfEnabled == browsing) orb.root.enabled = !browsing
            orb.component.slot = slot
            orb.label?.transform()?.setPosition(labelOffset(slot))
            orb.component.style = style
            orb.component.selected = agent.id == selectedId
            val haloGain = if (agent.unread && agent.status in FINISHED_STATUSES) UNREAD_HALO_GAIN else HALO_GAIN
            if (orb.color != style.color || orb.haloGain != haloGain) {
                orb.color = style.color
                orb.haloGain = haloGain
                applyColor(orb, style.color)
            }
            val coreScale = slot.scale * style.radiusMeters / OrbVisuals.BASE_RADIUS_METERS
            orb.core.transform().setScaleVector(Vector3(coreScale))
            updateHitRadius(orb, coreScale)
            orb.core.components[AccessibilityComponent::class.java]?.let { a11y ->
                val (label, value) = describeAgent(agent)
                if (a11y.label != label) a11y.label = label
                if (a11y.value != value) a11y.value = value
            }
            val offersSnooze = agent.status.needsYou && !isSnoozed
            val offersClear = canClearAgent(agent)
            if (browsing && orb.core.components.has(AccessibilityComponent::class.java)) {
                // The foreground sheet owns interaction. Keep models alive, without invisible
                // duplicate actions in the accessibility tree or input hitting the scene behind it.
                content.clearAccessibilityActions(orb.core)
                orb.core.components.remove(AccessibilityComponent::class.java)
            } else if (!browsing && (pageChanged || orb.offersSnooze != offersSnooze ||
                    orb.offersClear != offersClear || orb.offersOpen != canOpen(agent))) {
                orb.offersSnooze = offersSnooze
                orb.offersClear = offersClear
                orb.offersOpen = canOpen(agent)
                publishOrbSemantics(content, orb.core, agent, offersSnooze, offersClear)
            }
            val keepsAsking = waiting[agent.id]?.escalated == true
            if (keepsAsking) {
                ensureRipple(orb)
                orb.component.rippleColor = OrbVisuals.styleOf(OrbMood.NEEDS_YOU).color
            }
            orb.component.ripplePeriod = if (keepsAsking) RIPPLE_PERIOD_SECONDS else 0.0
            if (orb.component.selected) {
                ensureSelectionRing(orb).let { if (!it.selfEnabled) it.enabled = true }
            } else {
                orb.selectionRing?.let { if (it.selfEnabled) it.enabled = false }
            }
            val showsFailure = !isSnoozed && OrbVisuals.moodOf(agent.status) == OrbMood.FAILED
            if (showsFailure) {
                ensureFailRing(orb).let { if (!it.selfEnabled) it.enabled = true }
            } else {
                orb.failRing?.let { if (it.selfEnabled) it.enabled = false }
            }
        }
        updateTethers(plan.slots, sceneRoot)
        // Tethers live directly under the scene root, outside the disabled orbit subtrees.
        for ((_, tether) in tethers.values) {
            if (tether.selfEnabled == browsing) tether.enabled = !browsing
        }
        replayPending()
    }

    /** The frame an orb belongs in: its coordinator's orb, the attention arc, or the orbit. */
    private fun frameFor(slot: OrbSlot?): Entity? = when {
        slot == null -> spin
        slot.parentId != null -> orbs[slot.parentId]?.root ?: spin
        slot.parked || slot.docked -> attention
        else -> spin
    }

    private fun createOrb(content: SpatialViewContent, agent: AgentSummary, slot: OrbSlot, parent: Entity): Orb {
        val style = OrbVisuals.styleOf(agent.status)
        val initialScale = slot.scale * style.radiusMeters / OrbVisuals.BASE_RADIUS_METERS
        val coreMaterial = UnlitMaterial.create(BlendingMode.OPAQUE)
        val haloMaterial = UnlitMaterial.create(BlendingMode.ADD).apply { setDepthWrite(false) }
        val coreMesh = sharedSphere(orbMesh, OrbVisuals.BASE_RADIUS_METERS).also { orbMesh = it }
        val glowMesh = sharedSphere(haloMesh, OrbVisuals.BASE_RADIUS_METERS * 1.9f).also { haloMesh = it }
        val core = ModelEntity(coreMesh, coreMaterial).apply {
            setName(HIT_PREFIX + OrbitPublicIds.forAgent(agent.id))
            components.set(InteractableComponent())
            components.set(HoverEffectComponent())
            // A generous hit sphere: small orbs at arm's length are hard to target precisely.
            components.set(
                CollisionComponent(
                    collisionShape = listOf(ShapeResource.createSphere(radius = hitRadius(initialScale))),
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
            it.frameRef = root
            it.view = viewpoint
        }
        val root = Entity().apply {
            // Born in the core: the orb flies out to its slot.
            transform().setPosition(Vector3(0f, 0f, 0f))
            components.set(component)
            addChild(core)
            addChild(halo)
        }
        parent.addChild(root)
        OrbitEntities.changed()
        hitIds[core.id] = agent.id
        val offersSnooze = agent.status.needsYou && attentionById[agent.id]?.snoozed != true
        val offersClear = canClearAgent(agent)
        if (!browsing) publishOrbSemantics(content, core, agent, offersSnooze, offersClear)
        val orb = Orb(
            root, core, coreMaterial, haloMaterial, component, style.color,
            offersSnooze = offersSnooze, offersClear = offersClear, offersOpen = canOpen(agent), hitScale = initialScale,
        )
        applyColor(orb, style.color)
        return orb
    }

    /** Hit sphere radius in the orb's own units, never below [OrbitLayout.MIN_HIT_RADIUS] in the scene. */
    private fun hitRadius(coreScale: Float): Float =
        max(OrbVisuals.BASE_RADIUS_METERS * OrbitLayout.HIT_GAIN, OrbitLayout.MIN_HIT_RADIUS / coreScale.coerceAtLeast(0.1f))

    /** Re-sizes the hit sphere when the orb's scale changed a lot (crowding, becoming a satellite). */
    private fun updateHitRadius(orb: Orb, coreScale: Float) {
        if (abs(coreScale - orb.hitScale) < orb.hitScale * 0.4f) return
        orb.core.components[CollisionComponent::class.java]?.collisionShape =
            listOf(ShapeResource.createSphere(radius = hitRadius(coreScale)))
        orb.hitScale = coreScale
    }

    /**
     * Each orb is an Accessibility element: label = agent title, value = status (and workspace).
     * Click selects it (same as a tap); "Open in Workbench" focuses its worktree (same as dropping
     * it on the core); "Remind me later" snoozes a waiting agent and "Clear from list" clears a
     * finished one (same as flinging it away).
     */
    private fun publishOrbSemantics(
        content: SpatialViewContent,
        core: Entity,
        agent: AgentSummary,
        offersSnooze: Boolean,
        offersClear: Boolean,
    ) {
        val (label, value) = describeAgent(agent)
        core.components.set(AccessibilityComponent(label = label, value = value).apply { isAccessibilityElement = true })
        val agentId = agent.id
        content.setAccessibilityActions(core, semanticIdFor(agentId)) {
            onClick(label = selectActionLabel) {
                onSelectAgent(agentId)
                true
            }
            customActions = listOfNotNull(
                if (canOpen(agent)) CustomAccessibilityAction(openActionLabel) {
                    val known = agentsById[agentId]
                    if (known != null && canOpen(known)) {
                        onOpenAgent(agentId)
                        true
                    } else {
                        false
                    }
                } else null,
                if (offersSnooze) CustomAccessibilityAction(snoozeActionLabel) { onSnoozeAgent(agentId) } else null,
                if (offersClear) CustomAccessibilityAction(clearActionLabel) {
                    val current = currentAgent(agentId)
                    val shown = agentsById[agentId]
                    !browsing && current != null && shown != null && OrbitTurn.of(current) == OrbitTurn.of(shown) &&
                        canClearAgent(current) && onClearAgent(agentId)
                } else null,
            )
        }
    }

    private fun applyColor(orb: Orb, color: OrbColor) {
        orb.coreMaterial.setBaseColor(Color4(color.r, color.g, color.b, 1f))
        // Additive halo: a dimmed copy of the colour reads as glow without washing out the core.
        val gain = orb.haloGain
        orb.haloMaterial.setBaseColor(Color4(color.r * gain, color.g * gain, color.b * gain, 1f))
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
        orb.component.rippleTransform = holder.transform()
        orb.component.rippleShown = false
        orb.component.rippleMaterial = material
        orb.component.ripple = holder
        return holder
    }

    /** Shared geometry only. Materials and look-at transforms belong to their own orb. */
    private fun indicatorMesh(): MeshResource =
        failRingMesh?.takeIf { it.valid }
            ?: MeshResource.createTorus(FAIL_RING_RADIUS + FAIL_RING_HALF_WIDTH, FAIL_RING_RADIUS - FAIL_RING_HALF_WIDTH)
                .also { it.toGlobal(); failRingMesh = it }

    /** Decorative outline of the existing accessible target, without its own input or actions. */
    private fun ensureSelectionRing(orb: Orb): Entity {
        orb.selectionRing?.let { return it }
        val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply { setBaseColor(Color4(.92f, .98f, 1f, 1f)) }
        val ring = ModelEntity(indicatorMesh(), material).apply {
            transform().setEulerAngles(EulerAngles(90f, 0f, 0f))
        }
        val holder = Entity().apply {
            transform().setScaleVector(Vector3(OrbVisuals.OUTLINE_SCALE))
            addChild(ring)
        }
        faceViewer(holder)
        orb.core.addChild(holder)
        orb.selectionRing = holder
        return holder
    }

    /** The tilted red ring of a failed agent, created on first use. */
    private fun ensureFailRing(orb: Orb): Entity {
        orb.failRing?.let { return it }
        val mesh = indicatorMesh()
        // Its own material, owned (and released) by the ring.
        val material = UnlitMaterial.create(BlendingMode.OPAQUE).apply { setBaseColor(FAIL_RING_COLOR) }
        // Tilted like a small planet's ring; a child of the core so it scales with the orb.
        val ring = ModelEntity(mesh, material).apply { transform().setEulerAngles(EulerAngles(FAIL_RING_TILT, 0f, 18f)) }
        orb.core.addChild(ring)
        orb.failRing = ring
        return ring
    }

    /** Dotted tethers from waiting workers on the arc back to their coordinators. */
    private fun updateTethers(slots: List<OrbSlot>, sceneRoot: Entity) {
        val wanted = slots.mapNotNull { slot -> slot.tetherTo?.let { slot.agentId to it } }.toMap()
        val removed = tethers.entries.removeAll { (worker, link) ->
            val stale = wanted[worker] != link.first || worker !in orbs || link.first !in orbs
            if (stale) link.second.destroy(true)
            stale
        }
        if (removed) OrbitEntities.changed()
        wanted.forEach { (worker, coordinator) ->
            if (worker in tethers) return@forEach
            val from = orbs[worker]?.root ?: return@forEach
            val to = orbs[coordinator]?.root ?: return@forEach
            tethers[worker] = coordinator to createTether(sceneRoot, from, to)
        }
    }

    private fun createTether(sceneRoot: Entity, from: Entity, to: Entity): Entity {
        val mesh = tetherDotMesh?.takeIf { it.valid }
            ?: MeshResource.createSphere(TETHER_DOT_RADIUS).also { it.toGlobal() }.also { tetherDotMesh = it }
        val c = OrbVisuals.styleOf(OrbMood.NEEDS_YOU).color
        val dots = (0 until TETHER_DOTS).map {
            // One material per dot: each dot owns (and on destroy releases) its own.
            val material = UnlitMaterial.create(BlendingMode.ADD).apply {
                setBaseColor(Color4(c.r * TETHER_GAIN, c.g * TETHER_GAIN, c.b * TETHER_GAIN, 1f))
                setDepthWrite(false)
            }
            ModelEntity(mesh, material).apply { transform() }
        }
        val holder = Entity().apply {
            transform()
            components.set(TetherComponent().also {
                it.from = from
                it.to = to
                it.frame = sceneRoot
                it.dots = dots
            })
        }
        dots.forEach { holder.addChild(it) }
        sceneRoot.addChild(holder)
        OrbitEntities.changed()
        return holder
    }

    private fun removeTethersOf(agentId: String) {
        val removed = tethers.entries.removeAll { (worker, link) ->
            val involved = worker == agentId || link.first == agentId
            if (involved) link.second.destroy(true)
            involved
        }
        if (removed) OrbitEntities.changed()
    }

    private fun moveToFrame(orb: Orb, frame: Entity) {
        val here = runCatching { orb.root.convertPositionTo(Vector3(0f, 0f, 0f), frame) }.getOrNull()
        orb.root.removeFromParent()
        if (here != null) place(orb, here.x, here.y, here.z)
        frame.addChild(orb.root)
        OrbitEntities.changed()
    }

    /**
     * Puts the orb at a position in its parent's frame. Every move the scene makes goes through
     * here, so the system's copy of the position ([OrbComponent.shown]) stays true.
     */
    private fun place(orb: Orb, x: Float, y: Float, z: Float) {
        orb.root.transform().setPosition(Vector3(x, y, z))
        orb.component.shown.set(x, y, z)
        orb.component.atRest = false
    }

    /**
     * Its agent left (or is no longer drawn): it stops being interactive at once, hands any
     * workers riding on it back to the orbit, and fades out where it is.
     */
    private fun retireOrb(orb: Orb) {
        releaseOrb(orb)
        removeTethersOf(orb.component.agentId)
        val spinRoot = spin
        if (spinRoot != null) {
            (orbs.values + dying).filter { it.root.getParent() === orb.root }.forEach { moveToFrame(it, spinRoot) }
        }
        orb.root.components.set(OpacityControllerComponent(1f))
        orb.component.opacity = orb.root.components[OpacityControllerComponent::class.java]
        orb.component.fadeStart = OrbitClock.seconds
        orb.retiredAtMillis = SystemClock.elapsedRealtime()
        dying += orb
    }

    /** Detaches everything that refers to the orb from outside (input, semantics, label, sound). */
    private fun releaseOrb(orb: Orb) {
        hitIds.remove(orb.core.id)
        viewContent?.clearAccessibilityActions(orb.core)
        // The agent is gone now, not when the fade ends: a screen reader must not find it, and a
        // pinch must not land on it, while it fades.
        orb.core.components.remove(AccessibilityComponent::class.java)
        orb.core.components.remove(CollisionComponent::class.java)
        orb.label?.let { label ->
            label.removeFromParent()
            orb.label = null
        }
        orb.component.label = null
        if ((drag as? Drag.OrbDrag)?.agentId == orb.component.agentId) {
            drag = null
            onHeldAgent(null)
            coreState?.hot = false
            onDropHint(null)
        }
        // Players are bound to the entity; release them before it goes.
        players.removeAll { player ->
            (player.entity === orb.root).also { if (it) closePlayer(player) }
        }
    }

    /**
     * Destroys orbs that have finished fading out. The fade advances only while the volume runs
     * its systems, so orbs also go once the fade's time has passed. Called on every sync and on
     * the window's slow clock (live data may not change for a long time).
     */
    fun reapFaded() {
        val now = SystemClock.elapsedRealtime()
        val reaped = dying.removeAll { orb ->
            (orb.component.faded || now - orb.retiredAtMillis > FADE_DEADLINE_MILLIS).also { if (it) orb.root.destroy(true) }
        }
        if (reaped) OrbitEntities.changed()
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
        orb.component.labelHidden = !label.selfEnabled
        orb.component.label = label
    }

    /** Stagger neighbors above the arc. A selected background agent docks to the side, label below. */
    private fun labelOffset(slot: OrbSlot?): Vector3 =
        if (slot?.docked == true) Vector3(0f, OrbitLayout.DOCK_LABEL_OFFSET, 0f)
        else Vector3(0f, OrbVisuals.LABEL_RISE_METERS + (slot?.labelTier ?: 0) * OrbitLayout.LABEL_TIER_STEP, 0f)

    /** Detaches labels of orbs that should no longer show one (the panel is about to be disposed). */
    fun detachLabelsExcept(keep: Set<String>) {
        orbs.forEach { (id, orb) ->
            if (id !in keep) {
                orb.label?.removeFromParent()
                orb.label = null
                orb.component.label = null
            }
        }
    }

    fun placeFixedPanel(kind: FixedPanel, panel: Entity?) {
        val sceneRoot = root ?: return
        if (panel == null) return
        val current = when (kind) {
            FixedPanel.SHEET -> sheetPanel
            FixedPanel.DETAILS -> detailsPanel
            FixedPanel.MESSAGE -> messagePanel
            FixedPanel.CORE_LABEL -> coreLabel
        }
        // The details panel and the hints turn with the attention frame to the user's side.
        val parent = attention ?: sceneRoot
        if (current === panel && panel.getParent() === parent) return
        panel.removeFromParent()
        val position = when (kind) {
            // Details share a reserved lower shelf with Undo. The summary stays in front of the
            // inclined rings, which otherwise pass through it and obscure the current drop target.
            FixedPanel.SHEET -> Vector3(0f, 0f, 0.265f)
            FixedPanel.DETAILS, FixedPanel.MESSAGE -> Vector3(0f, OrbitLayout.DETAILS_Y, OrbitLayout.PANEL_Z)
            FixedPanel.CORE_LABEL -> Vector3(0f, OrbitLayout.SUMMARY_Y, OrbitLayout.PANEL_Z)
        }
        panel.transform().setPosition(position)
        faceViewer(panel)
        parent.addChild(panel)
        when (kind) {
            FixedPanel.SHEET -> sheetPanel = panel
            FixedPanel.DETAILS -> detailsPanel = panel
            FixedPanel.MESSAGE -> messagePanel = panel
            FixedPanel.CORE_LABEL -> coreLabel = panel
        }
    }

    fun clearFixedPanel(kind: FixedPanel) {
        when (kind) {
            FixedPanel.SHEET -> sheetPanel?.removeFromParent().also { sheetPanel = null }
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

    fun isOrbHit(entity: Entity?): Boolean = !browsing && sheetPanel == null && agentIdForHit(entity) != null

    private fun isCoreHit(entity: Entity?): Boolean = entity != null && entity === coreEntity

    /** Orbs can be picked up; the core is a turntable handle. */
    fun isDraggable(entity: Entity?): Boolean = !browsing && sheetPanel == null && (isOrbHit(entity) || isCoreHit(entity))

    // --- Direct manipulation -------------------------------------------------------------

    /** Picks up an orb (it leaves its orbit and follows the hand) or grabs the core to spin. */
    fun beginDrag(entity: Entity?, nowMillis: Long): Boolean {
        val sceneRoot = root ?: return false
        if (drag != null || browsing) return false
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
        val shown = agentsById[id] ?: return false
        val current = currentAgent(id) ?: return false
        val intent = OrbitDragIntent(shown, orb.offersSnooze, orb.offersClear, orb.offersOpen)
        // Do not move the orb if the scene has not caught up with a new turn or permission.
        if (!matchesCurrent(intent, current)) return false
        moveToFrame(orb, sceneRoot)
        orb.component.dragging = true
        onHeldAgent(id)
        val at = orb.component.shown
        drag = Drag.OrbDrag(id, Vector3(at.x, at.y, at.z), DragVelocity().also { it.start(nowMillis) }, intent)
        return true
    }

    /**
     * Moves the held orb by a world-space delta in meters (x right, y up, z toward the user), or
     * spins the constellation when the core is held.
     */
    fun dragBy(dx: Float, dy: Float, dz: Float, nowMillis: Long) {
        when (val held = drag) {
            is Drag.OrbDrag -> {
                if (!validDrag(held)) { cancelDrag(); return }
                val orb = orbs[held.agentId] ?: return
                val lx = dx / fitScale
                val ly = dy / fitScale
                val lz = dz / fitScale
                val from = orb.component.shown
                place(orb, DropRules.clampX(from.x + lx), DropRules.clampY(from.y + ly), DropRules.clampZ(from.z + lz))
                held.velocity.onMove(lx, ly, lz, nowMillis)
                val hint = hintFor(held, orb.component.shown)
                if (hint != held.hint) {
                    held.hint = hint
                    coreState?.hot = hint == DropHint.OPEN
                    onDropHint(hint)
                }
            }
            is Drag.SpinDrag -> {
                val state = spinState ?: return
                val degrees = OrbitRotation.horizontal(dx, dz, yawFor(viewpoint)) / fitScale * SPIN_DEGREES_PER_METER
                rotateBy(degrees)
                val dt = ((nowMillis - held.lastAt).coerceIn(4L, 100L)) / 1000f
                state.velocity = (OrbitRotation.releaseVelocity(state.velocity, nowMillis - held.lastAt) * 0.6f + (degrees / dt) * 0.4f).coerceIn(-MAX_SPIN_SPEED, MAX_SPIN_SPEED)
                held.lastAt = nowMillis
            }
            null -> Unit
        }
    }

    /**
     * Lets go at [nowMillis] (the clock of [dragBy]): into the core opens the agent; flung away it
     * snoozes a waiting agent or clears a finished one; anywhere else it flies home. A hand that
     * held still before letting go has no fling speed left (see [DropRules.releaseWeight]).
     */
    fun endDrag(nowMillis: Long): DropResult {
        val held = drag ?: return DropResult.None
        drag = null
        onHeldAgent(null)
        return when (held) {
            is Drag.SpinDrag -> {
                spinState?.let {
                    it.dragging = false
                    it.velocity = OrbitRotation.releaseVelocity(it.velocity, nowMillis - held.lastAt)
                }
                DropResult.None
            }
            is Drag.OrbDrag -> {
                coreState?.hot = false
                if (held.hint != null) onDropHint(null)
                val orb = orbs[held.agentId] ?: return DropResult.None
                if (!validDrag(held)) { settle(orb, swallowed = false); return DropResult.None }
                val p = orb.component.shown
                val (a, b) = inViewPlane(p.x, p.y, p.z)
                val velocity = held.velocity
                val weight = velocity.weightAt(nowMillis)
                val (va, vb) = inViewPlane(velocity.x * weight, velocity.y * weight, velocity.z * weight)
                val distance = length(a, b, 0f)
                val outward = if (distance > 1e-4f) (va * a + vb * b) / distance else 0f
                val moved = moved(held, p)
                Log.i(
                    TAG,
                    "Let go %.3f m from the core as seen from %s, moved %.3f m, outward %.2f m/s, %d ms after the last move"
                        .format(distance, viewpoint, moved, outward, nowMillis - velocity.lastAt),
                )
                val id = held.agentId
                val result = when (held.intent.decide(distance, outward, moved)) {
                    DropAction.OPEN -> DropResult.Open(id)
                    DropAction.SNOOZE -> DropResult.Snooze(id)
                    DropAction.CLEAR -> DropResult.Clear(id)
                    DropAction.NONE -> DropResult.None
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
        onHeldAgent(null)
        when (held) {
            is Drag.SpinDrag -> spinState?.let { it.dragging = false; it.velocity = 0f }
            is Drag.OrbDrag -> {
                coreState?.hot = false
                if (held.hint != null) onDropHint(null)
                orbs[held.agentId]?.let { settle(it, swallowed = false) }
            }
        }
    }

    private fun settle(orb: Orb, swallowed: Boolean) {
        val frame = frameFor(orb.component.slot) ?: return
        moveToFrame(orb, frame)
        if (swallowed) {
            // Into the core and back out: the drop "took", and the orb returns to its slot from
            // the core (a worker's frame is its coordinator, so measure where the core is in it).
            val core = coreEntity?.let { runCatching { it.convertPositionTo(Vector3(0f, 0f, 0f), frame) }.getOrNull() }
            place(orb, core?.x ?: 0f, core?.y ?: 0f, core?.z ?: 0f)
            coreState?.flashUntil = OrbitClock.seconds + 0.8
        }
        orb.component.dragging = false
    }

    /** What letting go here would do without a flick; the same rule as [endDrag] (see [DropRules.hint]). */
    private fun hintFor(held: Drag.OrbDrag, p: MutableVec3): DropHint? {
        val (a, b) = inViewPlane(p.x, p.y, p.z)
        return when (held.intent.decide(length(a, b, 0f), 0f, moved(held, p))) {
            DropAction.OPEN -> DropHint.OPEN
            DropAction.SNOOZE -> DropHint.SNOOZE
            DropAction.CLEAR -> DropHint.CLEAR
            DropAction.NONE -> null
        }
    }

    /** The two coordinates the user sees from [viewpoint] (horizontal across the view, vertical). */
    private fun inViewPlane(x: Float, y: Float, z: Float): Pair<Float, Float> = when (viewpoint) {
        ViewPoint.Right, ViewPoint.Left -> z to y
        else -> x to y
    }

    /** How far the held orb has travelled since it was picked up; tiny drags are not drops. */
    private fun moved(held: Drag.OrbDrag, p: MutableVec3): Float =
        length(p.x - held.start.x, p.y - held.start.y, p.z - held.start.z)

    private fun validDrag(held: Drag.OrbDrag): Boolean =
        !browsing && currentAgent(held.agentId)?.let { matchesCurrent(held.intent, it) } == true

    private fun matchesCurrent(intent: OrbitDragIntent, current: AgentSummary): Boolean =
        intent.valid(current, current.status.needsYou && !currentSnoozed(current.id), canClearAgent(current), canOpen(current))

    private fun canOpen(agent: AgentSummary): Boolean = canOpenAgent(agent)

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
        replayChimes()
    }

    /** Flashes each orb's halo and sends one ripple in the cue's colour. */
    fun flash(cues: Map<String, AttentionCue>) {
        cues.forEach { (agentId, cue) ->
            val orb = orbs[agentId]
            if (orb == null) {
                // No orb coming for an undrawn agent; the core's light already tells its mood.
                if (agentId !in undrawn) pending += PendingCue(agentId, flash = cue, at = OrbitClock.seconds)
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
     * once) or the agent has no orb in this plan. Returns false when there is nothing to play it
     * on yet; it is retried after [sync] or sound loading. [agents] must be the authoritative
     * snapshot at receipt: the rendered scene may still describe the previous turn.
     */
    fun chime(cue: AttentionCue, agentId: String?, volume: Float, agents: List<AgentSummary>, members: Set<String>): Boolean {
        if (quiet || disposed) return false
        chimeBuffer.offer(cue, agentId, volume, SystemClock.elapsedRealtime() / 1000.0, agents, members)
        return replayChimes()
    }

    private fun replayChimes(): Boolean {
        if (!chimeBuffer.hasPending || disposed) return false
        val suppressed = currentAudioSuppressed()
        val ready = chimeBuffer.drain(SystemClock.elapsedRealtime() / 1000.0, quiet, currentAudioAgents(), suppressed) {
            sounds[it.cue] != null && chimeBuffer.hasEmitter(it.agentId, it.agentId in orbs, it.agentId in undrawn, coreEntity != null)
        }
        var played = false
        ready.forEach { if (playChime(it.cue, it.agentId, it.volume)) played = true }
        return played
    }

    private fun playChime(cue: AttentionCue, agentId: String?, volume: Float): Boolean {
        val emitter = when {
            agentId == null -> coreEntity
            else -> orbs[agentId]?.root ?: coreEntity.takeIf { agentId in undrawn }
        }
        if (emitter == null) return false
        val sound = sounds[cue] ?: return false
        reapPlayers()
        return runCatching {
            if (!emitter.components.has(ObjectAudioComponent::class.java)) {
                // Fixed level: a chime stays audible when the orbit sits across the room, while
                // its direction still says which orb it came from.
                emitter.components.set(ObjectAudioComponent(distanceAttenuationMode = DistanceAttenuationMode.FIXED))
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
        replayChimes()
        if (pending.isEmpty()) return
        val now = OrbitClock.seconds
        // Ready once the orb exists, or once the plan says the agent is not drawn (core plays it).
        val ready = { cue: PendingCue -> orbs.containsKey(cue.agentId) || cue.agentId in undrawn }
        val due = pending.filter { ready(it) && now - it.at <= PENDING_SECONDS }
        pending.removeAll { ready(it) || now - it.at > PENDING_SECONDS }
        due.forEach { cue ->
            flash(mapOf(cue.agentId to cue.flash))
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
        chimeBuffer.clear()
        undrawn = emptySet()
        // Release what refers to the orbs; destroying the root below destroys every entity once.
        (orbs.values + dying).forEach { releaseOrb(it) }
        orbs.clear()
        dying.clear()
        tethers.clear()
        guideRings.clear()
        guides = emptyList()
        facings = emptyList()
        hitIds.clear()
        listOf(detailsPanel, messagePanel, coreLabel, sheetPanel).forEach { it?.removeFromParent() }
        sheetPanel = null
        detailsPanel = null
        messagePanel = null
        coreLabel = null
        root?.destroy(true)
        OrbitEntities.changed()
        root = null
        spin = null
        spinState = null
        attention = null
        coreEntity = null
        coreState = null
        viewContent = null
        agentsById.clear()
        // Shared resources go last, once no entity references them any more.
        listOfNotNull(orbMesh, haloMesh, rippleMesh, tetherDotMesh, failRingMesh).forEach(::closeQuietly)
        orbMesh = null
        haloMesh = null
        rippleMesh = null
        tetherDotMesh = null
        failRingMesh = null
        sounds.values.forEach(::closeQuietly)
        sounds = emptyMap()
    }

    enum class FixedPanel { DETAILS, MESSAGE, CORE_LABEL, SHEET }

    companion object {
        private const val TAG = "OrcaOrbitScene"
        const val HIT_PREFIX = "orb:"
        const val ORBIT_TILT_DEGREES = 24f
        /** Wall-clock limit for a fade, for volumes whose systems are not running. */
        const val FADE_DEADLINE_MILLIS = 2_000L
        const val AGENT_SEMANTIC_PREFIX = "orbit.agent."

        /** Process-local opaque automation id; built-in demo IDs remain stable. */
        fun semanticIdFor(agentId: String): String =
            AGENT_SEMANTIC_PREFIX + OrbitPublicIds.forAgent(agentId)
        private const val RING_HALF_WIDTH = 0.002f
        private const val HALO_GAIN = 0.5f
        private const val UNREAD_HALO_GAIN = 0.85f
        private val FINISHED_STATUSES = setOf(AgentStatus.DONE, AgentStatus.FAILED, AgentStatus.INTERRUPTED, AgentStatus.UNCONFIRMED)

        private const val FAIL_RING_RADIUS = OrbVisuals.BASE_RADIUS_METERS * OrbVisuals.OUTLINE_RADIUS_FACTOR
        private const val FAIL_RING_HALF_WIDTH = 0.0024f
        private const val FAIL_RING_TILT = 68f
        private val FAIL_RING_COLOR = Color4(1f, 0.52f, 0.52f, 1f)
        private const val TETHER_DOTS = 5
        private const val TETHER_DOT_RADIUS = 0.0035f
        private const val TETHER_GAIN = 0.7f

        private const val RIPPLE_RADIUS = OrbVisuals.BASE_RADIUS_METERS * 1.9f
        private const val RIPPLE_HALF_WIDTH = 0.0022f
        /** A waiting agent that keeps asking sends one ring every few seconds. */
        private const val RIPPLE_PERIOD_SECONDS = 4.0
        /** A cue that raced ahead of its orb is still worth playing this long after it arrived. */
        private const val PENDING_SECONDS = 3.0

        // Drop and drag thresholds live in core/DropRules.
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
