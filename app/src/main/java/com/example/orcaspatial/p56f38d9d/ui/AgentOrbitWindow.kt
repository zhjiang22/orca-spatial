package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.AgentStatus
import com.example.orcaspatial.p56f38d9d.core.AgentSummary
import com.example.orcaspatial.p56f38d9d.core.AttentionAction
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.LinkStatus
import com.example.orcaspatial.p56f38d9d.core.OrbMood
import com.example.orcaspatial.p56f38d9d.core.OrbVisuals
import com.example.orcaspatial.p56f38d9d.core.OrbitLayout
import com.example.orcaspatial.p56f38d9d.core.OrbitPlan
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.core.UndoableClear
import com.example.orcaspatial.p56f38d9d.core.waitingMinutes
import com.example.orcaspatial.p56f38d9d.data.AgentHub
import com.example.orcaspatial.p56f38d9d.data.LiveLinkState
import com.example.orcaspatial.p56f38d9d.orbit.DropHint
import com.example.orcaspatial.p56f38d9d.orbit.DropResult
import com.example.orcaspatial.p56f38d9d.orbit.OrbitScene
import com.example.orcaspatial.p56f38d9d.orbit.OrbitSystem
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.input.pointer.interactionKindExtra
import com.pico.spatial.ui.platform.HandController
import com.pico.spatial.ui.platform.HandControllerHapticType
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.LocalHandControllerHaptic
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.LocalVolumeViewPointManager
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.SpatialSoundEffect
import com.pico.spatial.ui.platform.ViewPoint
import com.pico.spatial.ui.platform.VolumeViewPointListener
import com.pico.spatial.ui.platform.toHandController
import android.content.res.Resources
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.min

/** Default size of the Agent Orbit volume (dp; converted to meters at runtime for the scene). */
object OrbitVolume {
    val width: Dp = 760.dp
    val height: Dp = 620.dp
    val depth: Dp = 760.dp
}

private const val TAG = "OrcaOrbit"
/** Below this scene scale the orbit shows only the core and the agents asking for the user. */
private const val COMPACT_SCALE = 0.55f
private const val DETAILS_ID = "orbit-details"
private const val DETAILS_SEMANTIC_ID = "orbit.details"
private const val MESSAGE_SEMANTIC_ID = "orbit.message"
private const val CORE_LABEL_SEMANTIC_ID = "orbit.core.label"
private const val LABEL_SEMANTIC_SUFFIX = ".label"
private const val MESSAGE_ID = "orbit-message"
private const val CORE_LABEL_ID = "orbit-core-label"
private fun labelId(agentId: String) = "orbit-label:$agentId"

/**
 * Volumetric "Agent Orbit": every Orca agent is an orb circling the Orca core.
 * Needs-you agents park in front of the core and chime from their position; tapping an orb opens
 * its details and can focus its worktree in the Workbench.
 */
@Composable
fun AgentOrbitWindow() {
    val context = LocalContext.current
    val snapshot by AgentHub.snapshot.collectAsState()
    val link by AgentHub.link.collectAsState()
    val demo by AgentHub.demo.collectAsState()
    val waitingList by AgentHub.attention.collectAsState()
    val undo by AgentHub.undoableClear.collectAsState()
    var selectedId by remember { mutableStateOf<String?>(null) }
    var dropHint by remember { mutableStateOf<DropHint?>(null) }
    val scene = remember { OrbitScene() }
    val effects = LocalAudioEffectPlayer.current
    /** Raw drag of the current gesture (meters, SDK axes) for the gesture log. */
    val dragTotal = remember { FloatArray(3) }

    val converter = LocalPhysicalLengthConverter.current
    // Controller haptics for the hand doing the gesture (hands and eye-hand input do not vibrate).
    val haptic = LocalHandControllerHaptic.current
    var activeHand by remember { mutableStateOf(HandController.Unknown) }
    fun buzz(type: HandControllerHapticType) {
        if (activeHand != HandController.Unknown) haptic.feedback(type, activeHand)
    }

    DisposableEffect(scene) {
        AgentHub.orbitWindowOpened()
        registerSystem<OrbitSystem>()
        onDispose {
            unregisterSystem<OrbitSystem>()
            AgentHub.orbitWindowClosed()
            scene.destroy()
        }
    }
    LaunchedEffect(scene) {
        withContext(Dispatchers.IO) {
            val chimes = OrbitScene.loadChimes()
            // Not cancellable: if the window closed mid-load the scene releases the chimes
            // instead of the result being dropped (and leaked) with this coroutine.
            withContext(NonCancellable + Dispatchers.Main) { scene.adoptSounds(chimes) }
        }
    }
    LaunchedEffect(scene) {
        AgentHub.actions.collect { action ->
            when (action) {
                is AttentionAction.Flash -> scene.flash(action.cues)
                is AttentionAction.Chime -> scene.chime(action.cue, action.agentId, action.volume)
                is AttentionAction.Nudge -> Unit
            }
        }
    }
    LaunchedEffect(scene) {
        AgentHub.select.collect { id -> selectedId = id }
    }
    // Whether the user can see the orbit decides if waiting agents count as seen.
    val sighted by LocalSpatialContainerStateManager.current.isSighted
    LaunchedEffect(sighted) { AgentHub.setOrbitInView(sighted) }
    // Which side the user looks from: the arc and the details panel turn to that side, and drops
    // on the core are judged in the plane facing them. The SDK (6.3.4) only updates `viewpoint`
    // while at least one listener is registered, so register one even though the state carries
    // the value; it is applied below on the main thread.
    val viewpointManager = LocalVolumeViewPointManager.current
    DisposableEffect(viewpointManager) {
        val listener = object : VolumeViewPointListener {
            override fun onViewpointChanged(viewpoint: ViewPoint) = Unit
        }
        viewpointManager.addViewPointListener(listener)
        onDispose { viewpointManager.removeViewPointListener(listener) }
    }
    val viewpoint by viewpointManager.viewpoint
    LaunchedEffect(viewpoint) {
        Log.i(TAG, "Viewed from $viewpoint")
        scene.viewpoint = viewpoint
    }
    // Waiting clocks on the labels tick at a calm pace.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = System.currentTimeMillis()
            scene.reapFaded()
        }
    }

    val agents = snapshot.agents
    val waiting = remember(waitingList) { waitingList.associateBy { it.agentId } }
    val snoozedIds = remember(waitingList) { waitingList.filter { it.snoozed }.mapTo(HashSet()) { it.agentId } }
    val selected = agents.firstOrNull { it.id == selectedId }
    if (selectedId != null && selected == null) selectedId = null
    val message: String? = when {
        agents.isNotEmpty() -> null
        snapshot.source == SnapshotSource.LIVE -> stringResource(R.string.orbit_empty)
        link is LiveLinkState.Live -> stringResource(R.string.orbit_empty)
        else -> stringResource(R.string.orbit_waiting)
    }
    // A clear that can still be taken back rides on the message panel, with an Undo button.
    val undoText = undo?.let { stringResource(R.string.orbit_cleared, it.title) }
    val panelText = listOfNotNull(message, undoText).joinToString("\n").ifEmpty { null }
    val currentSnapshot by rememberUpdatedState(snapshot)
    val currentWaiting by rememberUpdatedState(waiting)
    val detailsSize = panelSize(540.dp, Dp.Unspecified)
    val coreLabel = stringResource(R.string.orbit_core_label)
    val asking = waitingList.count { !it.snoozed }
    val working = agents.count { OrbVisuals.moodOf(it.status).let { m -> m == OrbMood.WORKING || m == OrbMood.MONITORING } }

    // Accessibility: localized names/values/actions for the 3D owners, bound to the same
    // business functions as taps, drags and the details panel.
    val statusLabels = AgentStatus.entries.associateWith { statusLabel(it) }
    val coreSummary = stringResource(R.string.orbit_core_summary)
    val childOfFormat = stringResource(R.string.orbit_child_of)
    val titles = remember(agents) { agents.associate { it.id to it.title } }
    scene.selectActionLabel = stringResource(R.string.orbit_select)
    scene.openActionLabel = stringResource(R.string.orbit_open_in_workbench)
    scene.snoozeActionLabel = stringResource(R.string.orbit_snooze)
    scene.clearActionLabel = stringResource(R.string.orbit_clear)
    scene.describeAgent = { agent ->
        val status = statusLabels.getValue(agent.status)
        val base = agent.workspace?.let { "$status · $it" } ?: status
        // A worker says whose worker it is (it circles that coordinator's orb).
        val coordinator = agent.childOf?.takeIf { it != agent.id }?.let(titles::get)
        agent.title to (coordinator?.let { childOfFormat.format(base, it) } ?: base)
    }
    scene.describeCore = { shown -> coreLabel to coreSummary.format(shown.agents.size, shown.needsYouCount) }
    scene.onSelectAgent = { id ->
        selectedId = if (selectedId == id) null else id
        AgentHub.acknowledge(id)
        if (selectedId == id) AgentHub.markRead(id)
    }
    scene.onOpenAgent = { id -> AgentHub.open(id) }
    scene.onSnoozeAgent = { id -> AgentHub.snooze(id) }
    scene.canClearAgent = { agent -> AgentHub.canClear(agent) }
    scene.onClearAgent = { id -> AgentHub.clear(id) }
    scene.onDropHint = { hint ->
        if (hint != null && hint != dropHint) buzz(HandControllerHapticType.Step)
        dropHint = hint
    }
    val a11yText = AttachmentA11yText(
        details = stringResource(R.string.orbit_a11y_details),
        message = stringResource(R.string.orbit_a11y_message),
        coreLabel = stringResource(R.string.orbit_a11y_core_label),
        orbLabel = stringResource(R.string.orbit_a11y_orb_label),
    )
    val dropOpen = stringResource(R.string.orbit_drop_open)
    val dropSnooze = stringResource(R.string.orbit_drop_snooze)
    val dropClear = stringResource(R.string.orbit_drop_clear)
    val coreLineFormat = stringResource(R.string.orbit_core_line)
    val hiddenFormat = stringResource(R.string.orbit_hidden)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Scene scale: the constellation is designed for a ~0.30 m half-extent. It follows the
        // volume when the user resizes it (volumes resize uniformly, so depth follows width).
        val width = if (maxWidth.value.isFinite() && maxWidth > 0.dp) maxWidth else OrbitVolume.width
        val height = if (maxHeight.value.isFinite() && maxHeight > 0.dp) maxHeight else OrbitVolume.height
        val fitScale = remember(width, height, converter) {
            val halfW = converter.dpToLength(width / 2, LengthUnit.Meters)
            val halfH = converter.dpToLength(height / 2, LengthUnit.Meters)
            val halfD = halfW * (OrbitVolume.depth / OrbitVolume.width)
            min(min(halfW / 0.30f, halfD / 0.30f), halfH / 0.25f).coerceIn(0.2f, 3f)
        }
        // Too small to read a constellation: only the core and the agents asking for the user.
        val compact = fitScale < COMPACT_SCALE
        LaunchedEffect(fitScale) {
            Log.i(TAG, "Volume %.0f x %.0f dp, scale %.2f%s".format(width.value, height.value, fitScale, if (compact) ", compact" else ""))
        }
        val plan: OrbitPlan = remember(agents, snoozedIds, selectedId, compact) {
            if (compact) {
                val askingAgents = agents.filter { it.status.needsYou && it.id !in snoozedIds }
                val shown = OrbitLayout.layout(askingAgents, snoozed = snoozedIds, keep = selectedId)
                val drawn = shown.slots.mapTo(HashSet()) { it.agentId }
                shown.copy(guides = emptyList(), hidden = agents.map { it.id }.filter { it !in drawn })
            } else {
                OrbitLayout.layout(agents, snoozed = snoozedIds, keep = selectedId)
            }
        }
        val drawn = remember(plan) { plan.slots.mapTo(HashSet()) { it.agentId } }
        val labelled = remember(agents, selectedId, waiting, drawn) {
            agents.filter {
                val mood = OrbVisuals.moodOf(it.status)
                val askingNow = mood == OrbMood.NEEDS_YOU && waiting[it.id]?.snoozed != true
                it.id in drawn && (it.id == selectedId || askingNow || mood == OrbMood.FAILED)
            }
        }
        val coreLine = when (dropHint) {
            DropHint.OPEN -> dropOpen
            DropHint.SNOOZE -> dropSnooze
            DropHint.CLEAR -> dropClear
            null -> if (agents.isEmpty()) {
                null
            } else {
                val line = coreLineFormat.format(asking, working)
                if (plan.hidden.isNotEmpty()) hiddenFormat.format(line, plan.hidden.size) else line
            }
        }

        SpatialView(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = "Agent Orbit" }
                .pointerInput(Unit) {
                    // Which hand starts a gesture, for controller haptics. Observes only; never consumes.
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.firstOrNull { it.pressed && !it.previousPressed }?.let { change ->
                                activeHand = change.interactionKindExtra.toHandController()
                            }
                        }
                    }
                }
                .pointerInput(context, scene) {
                    detectSpatialTapGesture(context, targetedToEntity = TargetEntity.any { scene.isOrbHit(it) }) { tap ->
                        val id = scene.agentIdForHit(tap.targetEntity) ?: return@detectSpatialTapGesture
                        scene.onSelectAgent(id)
                    }
                }
                .pointerInput(context, scene) {
                    // Pick up an orb and drop it on the core to open it, or fling it away to be
                    // reminded later (or, finished, to clear it); grab the core to spin the constellation.
                    detectSpatialDragGesture(
                        context,
                        targetedToEntity = TargetEntity.any { scene.isDraggable(it) },
                        onDragStart = { _, value ->
                            dragTotal.fill(0f)
                            if (scene.beginDrag(value.targetEntity, SystemClock.uptimeMillis())) {
                                Log.i(TAG, "Picked up ${if (scene.isOrbHit(value.targetEntity)) "an orb" else "the core"} (${value.interactionKind})")
                                effects.playSystem(SpatialSoundEffect.OpDragBegin)
                            }
                        },
                        onDragEnd = {
                            val result = scene.endDrag(SystemClock.uptimeMillis())
                            Log.i(TAG, "Let go: ${result.javaClass.simpleName}, raw drag (m) x=%.3f y=%.3f z=%.3f".format(dragTotal[0], dragTotal[1], dragTotal[2]))
                            when (result) {
                                is DropResult.Open -> AgentHub.open(result.agentId)
                                is DropResult.Snooze -> AgentHub.snooze(result.agentId)
                                is DropResult.Clear -> AgentHub.clear(result.agentId)
                                DropResult.None -> Unit
                            }
                            if (result != DropResult.None) buzz(HandControllerHapticType.Press)
                            effects.playSystem(SpatialSoundEffect.OpDragEnd)
                        },
                        onDragCancel = { scene.cancelDrag() },
                    ) { drag ->
                        // Pixels to meters, 1:1 for every input kind as in the SDK's own samples
                        // (the runtime already maps far-field pinches to the target's depth).
                        // Screen y grows downward, scene y grows upward.
                        val amount = drag.dragAmount
                        dragTotal[0] += converter.dpToLength(amount.x.toDp(), LengthUnit.Meters)
                        dragTotal[1] += converter.dpToLength(amount.y.toDp(), LengthUnit.Meters)
                        dragTotal[2] += converter.dpToLength(amount.z.toDp(), LengthUnit.Meters)
                        scene.dragBy(
                            converter.dpToLength(amount.x.toDp(), LengthUnit.Meters),
                            -converter.dpToLength(amount.y.toDp(), LengthUnit.Meters),
                            converter.dpToLength(amount.z.toDp(), LengthUnit.Meters),
                            SystemClock.uptimeMillis(),
                        )
                    }
                },
            attachments = {
                labelled.forEach { agent ->
                    AttachmentPanel(id = labelId(agent.id), size = null) { OrbLabel(agent, waiting[agent.id], now, snapshot.source == SnapshotSource.LIVE && snapshot.hostCount > 1) }
                }
                selected?.let { agent ->
                    AttachmentPanel(id = DETAILS_ID, size = detailsSize) {
                        AgentDetails(
                            agent = agent,
                            live = snapshot.source == SnapshotSource.LIVE, showHost = snapshot.source == SnapshotSource.LIVE && snapshot.hostCount > 1,
                            canSnooze = agent.status.needsYou && waiting[agent.id]?.snoozed != true,
                            canClear = AgentHub.canClear(agent),
                            onOpen = { AgentHub.open(agent.id) },
                            onSnooze = {
                                AgentHub.snooze(agent.id)
                                selectedId = null
                            },
                            onClear = {
                                if (AgentHub.clear(agent.id)) selectedId = null
                            },
                            onClose = { selectedId = null },
                        )
                    }
                }
                if (panelText != null) {
                    AttachmentPanel(id = MESSAGE_ID, size = null) {
                        FloatingMessage(message, undo, undoText, onUndo = { id -> AgentHub.undoClear(id) })
                    }
                }
                AttachmentPanel(id = CORE_LABEL_ID, size = null) { CoreLabel(coreLabel, coreLine) }
            },
            initial = { content, attachments ->
                scene.build(content, fitScale = fitScale)
                syncScene(content, attachments, scene, currentSnapshot.agents, currentWaiting, selectedId, labelled, panelText, selected != null, coreLine, a11yText, plan)
            },
            update = { content, attachments ->
                scene.setFitScale(fitScale)
                syncScene(content, attachments, scene, snapshot.agents, waiting, selectedId, labelled, panelText, selected != null, coreLine, a11yText, plan)
            },
        )
    }

    OrbitToolbar(
        status = linkStatus(snapshot, link),
        demo = demo,
        unloadedWorktrees = snapshot.unloadedWorktrees, hostCount = if (snapshot.source == SnapshotSource.LIVE) snapshot.hostCount else 0,
        onDemoChange = { AgentHub.setDemo(it) },
    )
}

/** Localized accessibility names for the attachment owners. */
private data class AttachmentA11yText(
    val details: String,
    val message: String,
    val coreLabel: String,
    val orbLabel: String,
)

private fun syncScene(
    content: SpatialViewContent,
    attachments: SpatialViewAttachments,
    scene: OrbitScene,
    agents: List<AgentSummary>,
    waiting: Map<String, AttentionItem>,
    selectedId: String?,
    labelled: List<AgentSummary>,
    message: String?,
    showDetails: Boolean,
    coreLine: String?,
    text: AttachmentA11yText,
    plan: OrbitPlan,
) {
    scene.sync(content, agents, selectedId, waiting, plan)
    val keep = labelled.map { it.id }.toSet()
    scene.detachLabelsExcept(keep)
    labelled.forEach { agent ->
        val label = attachments.entity(labelId(agent.id))
        if (label != null) {
            // The orb itself is the interactive element; its floating label only names it.
            label.components.set(AccessibilityComponent(label = text.orbLabel, value = agent.title))
            content.setAccessibilityActions(label, OrbitScene.semanticIdFor(agent.id) + LABEL_SEMANTIC_SUFFIX) {}
        }
        scene.attachLabel(agent.id, label)
    }
    if (showDetails) {
        val details = attachments.entity(DETAILS_ID)
        if (details != null) {
            // Panel-level identity only; its buttons keep their native Compose semantics.
            details.components.set(AccessibilityComponent(label = text.details, value = agents.firstOrNull { it.id == selectedId }?.title ?: ""))
            content.setAccessibilityActions(details, DETAILS_SEMANTIC_ID) {}
        }
        scene.placeFixedPanel(OrbitScene.FixedPanel.DETAILS, details)
    } else {
        scene.clearFixedPanel(OrbitScene.FixedPanel.DETAILS)
    }
    if (message != null) {
        val messagePanel = attachments.entity(MESSAGE_ID)
        if (messagePanel != null) {
            messagePanel.components.set(AccessibilityComponent(label = text.message, value = message))
            content.setAccessibilityActions(messagePanel, MESSAGE_SEMANTIC_ID) {}
        }
        scene.placeFixedPanel(OrbitScene.FixedPanel.MESSAGE, messagePanel)
    } else {
        scene.clearFixedPanel(OrbitScene.FixedPanel.MESSAGE)
    }
    val coreLabelPanel = attachments.entity(CORE_LABEL_ID)
    if (coreLabelPanel != null) {
        coreLabelPanel.components.set(AccessibilityComponent(label = text.coreLabel, value = coreLine ?: ""))
        content.setAccessibilityActions(coreLabelPanel, CORE_LABEL_SEMANTIC_ID) {}
    }
    scene.placeFixedPanel(OrbitScene.FixedPanel.CORE_LABEL, coreLabelPanel)
}

@Composable
private fun OrbLabel(agent: AgentSummary, waiting: AttentionItem?, now: Long, showHost: Boolean = false) {
    val color = if (waiting?.snoozed == true) OrbVisuals.snoozedStyle().color else OrbVisuals.styleOf(agent.status).color
    val status = statusLabel(agent.status)
    val baseDetail = when {
        waiting == null -> status
        waiting.snoozed -> stringResource(R.string.orbit_snoozed_until, waitingMinutesLeft(waiting.snoozedUntil, now))
        else -> stringResource(R.string.orbit_status_waited, status, waitedText(waiting.since, now))
    }
    val detail = if (showHost && !agent.hostLabel.isNullOrBlank()) {
        stringResource(R.string.orbit_status_workspace, agent.hostLabel, baseDetail)
    } else {
        baseDetail
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .widthIn(max = 240.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(color.r, color.g, color.b)))
        Column {
            Text(agent.title, style = PicoTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                style = PicoTheme.typography.labelSmall,
                // Still asking after the first chime: the waiting clock turns to the alert colour.
                color = if (waiting?.escalated == true) PicoTheme.colorScheme.alert else PicoTheme.colorScheme.labelSecondary,
            )
        }
    }
}

@Composable
private fun AgentDetails(
    agent: AgentSummary,
    live: Boolean,
    showHost: Boolean = false,
    canSnooze: Boolean,
    canClear: Boolean,
    onOpen: () -> Unit,
    onSnooze: () -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(agent.title, style = PicoTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val status = statusLabel(agent.status)
        val location = listOfNotNull(
            agent.hostLabel?.takeIf { showHost && it.isNotBlank() },
            agent.workspace?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").takeIf { it.isNotEmpty() }
        Text(
            location?.let { stringResource(R.string.orbit_status_workspace, status, it) } ?: status,
            style = PicoTheme.typography.bodyMedium,
            color = if (agent.status.needsYou) PicoTheme.colorScheme.alert else PicoTheme.colorScheme.labelSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onOpen,
                enabled = live && agent.worktreeId != null,
                size = ButtonDefaults.Regular,
            ) { Text(stringResource(R.string.orbit_open_in_workbench)) }
            // Same as flinging the orb away.
            if (canSnooze) Button(onClick = onSnooze, size = ButtonDefaults.Regular) { Text(stringResource(R.string.orbit_snooze)) }
            if (canClear) Button(onClick = onClear, size = ButtonDefaults.Regular) { Text(stringResource(R.string.orbit_clear)) }
            Button(onClick = onClose, size = ButtonDefaults.Regular) { Text(stringResource(R.string.orbit_close_details)) }
        }
    }
}

/** The orbit's message panel: the empty-state text, the undo prompt of a clear, or both. */
@Composable
private fun FloatingMessage(text: String?, undo: UndoableClear?, undoText: String?, onUndo: (String) -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(horizontal = 24.dp, vertical = 16.dp)
            .widthIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (text != null) Text(text, style = PicoTheme.typography.bodyMediumMultiline)
        if (undo != null && undoText != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    undoText,
                    style = PicoTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // Same business function everywhere: AgentHub.undoClear.
                Button(onClick = { onUndo(undo.agentId) }, size = ButtonDefaults.Regular) { Text(stringResource(R.string.orbit_undo)) }
            }
        }
    }
}

@Composable
private fun CoreLabel(text: String, line: String?) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.labelPrimary)
        // The core's summary, or what letting go of a held orb will do.
        if (line != null) Text(line, style = PicoTheme.typography.labelSmall, color = PicoTheme.colorScheme.labelSecondary)
    }
}

/** "just now" / "3 min" / "2 h" for a waiting clock. */
@Composable
fun waitedText(since: Long, now: Long): String = waitedText(LocalContext.current.resources, since, now)

fun waitedText(resources: Resources, since: Long, now: Long): String {
    val seconds = ((now - since).coerceAtLeast(0L)) / 1000L
    val minutes = waitingMinutes(since, now)
    return when {
        seconds < 10 -> resources.getString(R.string.waited_just_now)
        minutes < 1 -> resources.getString(R.string.waited_seconds, seconds.toInt())
        minutes < 60 -> resources.getString(R.string.waited_minutes, minutes.toInt())
        else -> resources.getString(R.string.waited_hours, (minutes / 60).toInt())
    }
}

/** Whole minutes left in a snooze, at least 1 while it runs. */
private fun waitingMinutesLeft(until: Long, now: Long): Int = (((until - now).coerceAtLeast(0L) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)

@Composable
private fun OrbitToolbar(status: LinkStatus, demo: Boolean, unloadedWorktrees: Int, hostCount: Int = 0, onDemoChange: (Boolean) -> Unit) {
    Toolbar {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.orbit_title), style = PicoTheme.typography.titleSmall)
            // Green "Live" only while the link vouches for the live status on show (core/LinkStatus).
            val (badge, badgeColor) = when (status) {
                is LinkStatus.Sample -> stringResource(R.string.orbit_sample_badge) to PicoTheme.colorScheme.alert
                is LinkStatus.Live -> stringResource(R.string.orbit_live_badge) to PicoTheme.colorScheme.passable
                is LinkStatus.Unavailable -> stringResource(R.string.toolbar_link_degraded) to PicoTheme.colorScheme.alert
                LinkStatus.AwaitingPairing -> stringResource(R.string.toolbar_link_pairing) to PicoTheme.colorScheme.labelSecondary
                LinkStatus.Offline -> stringResource(R.string.toolbar_link_offline) to PicoTheme.colorScheme.labelSecondary
            }
            Text(badge, style = PicoTheme.typography.labelMedium, color = badgeColor)
            if (hostCount > 1) {
                Text(
                    stringResource(R.string.hosts_count_badge, hostCount),
                    style = PicoTheme.typography.labelMedium,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
            }
            if (status.needsYou > 0) {
                Text(
                    // While the status is unavailable, the count is the last known one.
                    stringResource(
                        if (status is LinkStatus.Unavailable) R.string.toolbar_needs_you_last else R.string.toolbar_needs_you,
                        status.needsYou,
                    ),
                    style = PicoTheme.typography.labelMedium,
                    color = PicoTheme.colorScheme.alert,
                )
            }
            // The host has more workspaces than the headset loads; say so instead of hiding it.
            if (unloadedWorktrees > 0) {
                Text(
                    stringResource(R.string.orbit_unloaded, unloadedWorktrees),
                    style = PicoTheme.typography.labelMedium,
                    color = PicoTheme.colorScheme.labelSecondary,
                )
            }
            Spacer(Modifier.width(8.dp))
            Legend()
            Spacer(Modifier.width(8.dp))
            val toggleLabel = stringResource(R.string.orbit_samples_toggle)
            Text(toggleLabel, style = PicoTheme.typography.labelMedium)
            // The visible text sits beside the switch; give the switch itself the accessible name.
            Switch(
                checked = demo,
                onCheckedChange = onDemoChange,
                modifier = Modifier.semantics { contentDescription = toggleLabel },
            )
        }
    }
}

@Composable
private fun Legend() {
    val entries = listOf(
        OrbMood.NEEDS_YOU to R.string.orbit_legend_needs_you,
        OrbMood.WORKING to R.string.orbit_legend_working,
        OrbMood.DONE to R.string.orbit_legend_done,
        OrbMood.FAILED to R.string.orbit_legend_failed,
        OrbMood.IDLE to R.string.orbit_legend_quiet,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        entries.forEach { (mood, label) ->
            val c = OrbVisuals.styleOf(mood).color
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(c.r, c.g, c.b)))
                Text(stringResource(label), style = PicoTheme.typography.labelSmall, color = PicoTheme.colorScheme.labelSecondary)
            }
        }
    }
}

@Composable
fun statusLabel(status: AgentStatus): String = stringResource(
    when (status) {
        AgentStatus.WAITING -> R.string.status_waiting
        AgentStatus.BLOCKED -> R.string.status_blocked
        AgentStatus.PERMISSION -> R.string.status_permission
        AgentStatus.FAILED -> R.string.status_failed
        AgentStatus.UNCONFIRMED -> R.string.status_unconfirmed
        AgentStatus.WORKING -> R.string.status_working
        AgentStatus.MONITORING -> R.string.status_monitoring
        AgentStatus.INTERRUPTED -> R.string.status_interrupted
        AgentStatus.UNVERIFIABLE -> R.string.status_unverifiable
        AgentStatus.DONE -> R.string.status_done
        AgentStatus.IDLE -> R.string.status_idle
    },
)
