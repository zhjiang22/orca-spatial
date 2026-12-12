package com.example.orcaspatial.p56f38d9d.ui

import android.content.res.Resources
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.example.orcaspatial.p56f38d9d.core.OrbitOverview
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
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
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
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Default size of the Agent Orbit volume (dp; converted to meters at runtime for the scene). */
object OrbitVolume {
    val width: Dp = 760.dp
    val height: Dp = 620.dp
    val depth: Dp = 760.dp
}

private const val TAG = "OrcaOrbit"
private const val SHEET_ID = "orbit-sheet"
private const val SHEET_SEMANTIC_ID = "orbit.sheet"
private const val DETAILS_ID = "orbit-details"
private const val DETAILS_SEMANTIC_ID = "orbit.details"
private const val MESSAGE_SEMANTIC_ID = "orbit.message"
private const val CORE_LABEL_SEMANTIC_ID = "orbit.core.label"
private const val LABEL_SEMANTIC_SUFFIX = ".label"
private const val MESSAGE_ID = "orbit-message"
private const val CORE_LABEL_ID = "orbit-core-label"
private class LabelPanel(val agent: AgentSummary) {
    val semanticId = OrbitScene.semanticIdFor(agent.id) + LABEL_SEMANTIC_SUFFIX
    val attachmentId = "orbit-label:$semanticId"
}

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
    val quiet by AgentHub.quiet.collectAsState()
    val selection by AgentHub.pendingSelection.collectAsState()
    var selectedId by remember { mutableStateOf<String?>(null) }
    var heldId by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf(OrbitPage.SKY) }
    var fromList by remember { mutableStateOf(false) }
    var clearFailed by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val uiScope = rememberCoroutineScope()
    var dropHint by remember { mutableStateOf<DropHint?>(null) }
    val scene = remember { OrbitScene() }
    val effects = LocalAudioEffectPlayer.current
    scene.quiet = quiet
    scene.currentAudioAgents = { AgentHub.snapshot.value.agents }
    scene.currentAudioSuppressed = {
        AgentHub.attention.value.filter { it.snoozed || it.acknowledged || it.muted }.mapTo(hashSetOf()) { it.agentId }
    }
    fun navigate(target: OrbitPage, restoreList: Boolean = false) {
        if (target == OrbitPage.DIRECTORY && !restoreList) {
            uiScope.launch { listState.scrollToItem(0) }
        }
        scene.cancelDrag()
        page = target
        selectedId = null
        fromList = false
    }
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
                is AttentionAction.Chime -> scene.chime(
                    action.cue, action.agentId, action.volume, AgentHub.snapshot.value.agents, action.members,
                )
                is AttentionAction.Nudge -> Unit
            }
        }
    }
    LaunchedEffect(scene) {
        AgentHub.clearFailures.collectLatest {
            if (!AgentHub.canShowOrbitNotice) return@collectLatest
            clearFailed = true
            try {
                delay(5_000)
            } finally {
                clearFailed = false
            }
        }
    }
    // Keep a stable state holder for the separate ornament composition. Reset its value, not
    // the state object, on source changes so the toolbar cannot write to a disposed page.
    var renderedSource by remember { mutableStateOf(snapshot.source) }
    // Reconcile first, then deliver the pending selection. A second effect capturing an empty
    // first frame could otherwise overwrite the target just consumed by a newly opened window.
    LaunchedEffect(snapshot.source, selection, snapshot.agents) {
        if (renderedSource != snapshot.source || (page == OrbitPage.DIRECTORY && snapshot.agents.isEmpty())) {
            navigate(OrbitPage.SKY)
            renderedSource = snapshot.source
        }
        if (selectedId != null && snapshot.agents.none { it.id == selectedId }) selectedId = null
        val id = selection ?: return@LaunchedEffect
        if (AgentHub.pendingSelection.value == id && snapshot.agents.any { it.id == id }) {
            navigate(OrbitPage.SKY)
            selectedId = id
            AgentHub.consumeSelection(id)
        }
    }
    // Window signals alone cannot prove a particular request was seen. On PICO 6.3 the
    // emulator can report all three even when the orb is just outside the camera frame.
    val container = LocalSpatialContainerStateManager.current
    val onstage by container.isOnstage
    val sighted by container.isSighted
    val focused by container.isFocused
    LaunchedEffect(onstage, sighted, focused) {
        AgentHub.setOrbitInView(onstage && sighted && focused)
    }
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
    LaunchedEffect(waitingList) { now = System.currentTimeMillis() }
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
    val overview = remember(agents, snoozedIds) { OrbitOverview.of(agents, snoozedIds) }
    val status = linkStatus(snapshot, link, overview.asking)
    val selected = agents.firstOrNull { it.id == selectedId }
    val message: String? = when {
        clearFailed -> stringResource(R.string.orbit_clear_failed)
        undo != null -> null
        agents.isNotEmpty() -> null
        status is LinkStatus.Unavailable -> stringResource(R.string.orbit_disconnected_hint)
        status is LinkStatus.Live -> stringResource(R.string.orbit_empty)
        else -> stringResource(R.string.orbit_waiting)
    }
    val undoText = undo?.let { stringResource(R.string.orbit_undo_pending, it.title) }
    val sky = page == OrbitPage.SKY || page == OrbitPage.ROTATE
    val showDetails = sky && selected != null && heldId == null
    val notice = listOfNotNull(message, undoText).joinToString("\n").ifEmpty { null }
    val panelText = notice.takeIf { sky && !showDetails }
    val currentSnapshot by rememberUpdatedState(snapshot)
    val currentWaiting by rememberUpdatedState(waiting)
    val multiHost = snapshot.source == SnapshotSource.LIVE && snapshot.hostCount > 1
    val coreLabel = stringResource(R.string.orbit_core_label)
    val orbitTitle = stringResource(R.string.orbit_title)
    val asking = overview.asking
    val working = overview.working

    // Accessibility: localized names/values/actions for the 3D owners, bound to the same
    // business functions as taps, drags and the details panel.
    val statusLabels = AgentStatus.entries.associateWith { statusLabel(it) }
    val coreSummary = stringResource(R.string.orbit_core_summary)
    val childOfFormat = stringResource(R.string.orbit_child_of)
    val titles = remember(agents) { agents.associate { it.id to it.title } }
    scene.selectActionLabel = stringResource(R.string.orbit_select)
    scene.openActionLabel = stringResource(R.string.orbit_open_in_workbench)
    scene.rotateLeftLabel = stringResource(R.string.orbit_rotate_left)
    scene.rotateRightLabel = stringResource(R.string.orbit_rotate_right)
    scene.resetRotationLabel = stringResource(R.string.orbit_reset)
    scene.canOpenAgent = { snapshot.source == SnapshotSource.LIVE && !it.worktreeId.isNullOrBlank() }
    scene.currentAgent = { id -> AgentHub.snapshot.value.agents.firstOrNull { it.id == id } }
    scene.currentSnoozed = { id -> AgentHub.attention.value.any { it.agentId == id && it.snoozed } }
    val laterLabel = stringResource(R.string.orbit_snoozed_until)
    val selectedLabel = stringResource(R.string.orbit_selected)
    val laterCount = if (overview.snoozed > 0) stringResource(R.string.rail_snoozed, overview.snoozed) else null
    scene.snoozeActionLabel = stringResource(R.string.orbit_snooze)
    scene.clearActionLabel = stringResource(R.string.orbit_clear)
    scene.describeAgent = { agent ->
        val status = statusLabels.getValue(agent.status)
        val item = waiting[agent.id]
        val base = listOfNotNull(
            status, agent.hostLabel?.takeIf { multiHost }, agent.workspace,
            if (item?.snoozed == true) laterLabel.format(waitingMinutesLeft(item.snoozedUntil, now)) else null,
            selectedLabel.takeIf { agent.id == selectedId },
        ).joinToString(" · ")
        // A worker says whose worker it is (it circles that coordinator's orb).
        val coordinator = agent.childOf?.takeIf { it != agent.id }?.let(titles::get)
        agent.title to (coordinator?.let { childOfFormat.format(base, it) } ?: base)
    }
    scene.describeCore = { shown ->
        coreLabel to listOfNotNull(coreSummary.format(shown.agents.size, asking), laterCount).joinToString(" · ")
    }
    scene.onSelectAgent = { id ->
        if (page != OrbitPage.SKY) navigate(OrbitPage.SKY)
        selectedId = if (selectedId == id) null else id
        fromList = false
        AgentHub.acknowledge(id)
        if (selectedId == id) AgentHub.markRead(id)
    }
    scene.onOpenAgent = { id -> AgentHub.open(id) }
    scene.onSnoozeAgent = { id -> AgentHub.snooze(id) }
    scene.canClearAgent = { agent -> AgentHub.canClear(agent) }
    scene.onClearAgent = { id -> AgentHub.clear(id) }
    scene.onHeldAgent = { heldId = it }
    scene.onDropHint = { hint ->
        if (hint != null && hint != dropHint) buzz(HandControllerHapticType.Step)
        dropHint = hint
    }
    val a11yText = AttachmentA11yText(
        details = stringResource(R.string.orbit_a11y_details),
        message = stringResource(R.string.orbit_a11y_message),
        coreLabel = stringResource(R.string.orbit_a11y_core_label),
        orbLabel = stringResource(R.string.orbit_a11y_orb_label),
        sheet = stringResource(if (page == OrbitPage.GUIDE) R.string.orbit_guide else R.string.orbit_all_title),
    )
    val held = agents.firstOrNull { it.id == heldId }
    val dropOpen = stringResource(if (held != null && scene.canOpenAgent(held)) R.string.orbit_drop_open else R.string.orbit_show_details)
    val dragGuide = held?.let {
        stringResource(when {
            it.status.needsYou && it.id !in snoozedIds -> R.string.orbit_drop_options
            AgentHub.canClear(it) -> R.string.orbit_drop_options_clear
            else -> R.string.orbit_drop_options_open
        })
    }
    val dropSnooze = stringResource(R.string.orbit_drop_snooze)
    val dropClear = stringResource(R.string.orbit_drop_clear)
    val coreLineFormat = stringResource(R.string.orbit_core_line)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Scene scale: the constellation is designed for a ~0.30 m half-extent. It follows the
        // volume when the user resizes it (volumes resize uniformly, so depth follows width).
        val width = if (maxWidth.value.isFinite() && maxWidth > 0.dp) maxWidth else OrbitVolume.width
        val height = if (maxHeight.value.isFinite() && maxHeight > 0.dp) maxHeight else OrbitVolume.height
        val panelWidth = minOf(540.dp, width - 16.dp)
        val detailsSize = panelSize(panelWidth, Dp.Unspecified)
        val sheetSize = panelSize(minOf(550.dp, width - 16.dp), Dp.Unspecified)
        val fitScale = remember(width, height, converter) {
            val halfW = converter.dpToLength(width / 2, LengthUnit.Meters)
            val halfH = converter.dpToLength(height / 2, LengthUnit.Meters)
            val halfD = halfW * (OrbitVolume.depth / OrbitVolume.width)
            min(min(halfW / 0.30f, halfD / 0.30f), halfH / OrbitLayout.HALF_HEIGHT).coerceIn(0.2f, 3f)
        }
        // Too small to read a constellation: only the core and the agents asking for the user.
        val frontLimit = OrbitLayout.frontLimit(fitScale)
        val compact = frontLimit == 1
        LaunchedEffect(fitScale) {
            Log.i(TAG, "Volume %.0f x %.0f dp, scale %.2f%s".format(width.value, height.value, fitScale, if (compact) ", compact" else ""))
        }
        val plan = remember(agents, snoozedIds, selectedId, frontLimit) {
            OrbitLayout.layout(agents, snoozed = snoozedIds, keep = selectedId, frontLimit = frontLimit, compact = compact)
        }
        // Only deliberate, continuous inspection (holding the actual target) starts a dwell.
        // Tap/open acknowledge immediately. A hidden, covered or merely adjacent orb never counts.
        val visible = remember(plan, sky, heldId) { plan.inspected(sky, heldId) }
        LaunchedEffect(snapshot.source, visible) { AgentHub.setOrbitVisibleAgents(visible) }
        val drawn = remember(plan) { plan.slots.mapTo(HashSet()) { it.agentId } }
        val labelled = remember(agents, selectedId, waiting, drawn, sky) {
            if (!sky) emptyList() else agents.filter {
                val mood = OrbVisuals.moodOf(it.status)
                val askingNow = mood == OrbMood.NEEDS_YOU && waiting[it.id]?.snoozed != true
                it.id in drawn && (it.id == selectedId || askingNow || mood == OrbMood.FAILED)
            }.map(::LabelPanel)
        }
        val coreLine = when (dropHint) {
            DropHint.OPEN -> dropOpen
            DropHint.SNOOZE -> dropSnooze
            DropHint.CLEAR -> dropClear
            null -> if (agents.isEmpty()) {
                null
            } else {
                val more = if (plan.hidden.isNotEmpty()) stringResource(R.string.orbit_unshown, plan.hidden.size) else null
                dragGuide ?: listOfNotNull(coreLineFormat.format(asking, working), laterCount, more).joinToString(" · ")
            }
        }

        val coreDescription = if (showDetails && notice != null) notice else coreLine
        SpatialView(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = orbitTitle }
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
                labelled.forEach { panel ->
                    val agent = panel.agent
                    AttachmentPanel(id = panel.attachmentId, size = null) {
                        OrbLabel(agent, waiting[agent.id], now, multiHost, selectedId == agent.id)
                    }
                }
                if (!sky) {
                    AttachmentPanel(id = SHEET_ID, size = sheetSize) {
                        OrbitSheet(
                            page, snapshot, waitingList, now, undo, message.takeIf { clearFailed },
                            onRotate = { navigate(OrbitPage.ROTATE) }, listState = listState,
                            onChoose = { id ->
                                scene.onSelectAgent(id)
                                fromList = true
                            },
                            onDismiss = { navigate(OrbitPage.SKY) },
                        )
                    }
                }
                selected?.takeIf { showDetails }?.let { agent ->
                    AttachmentPanel(id = DETAILS_ID, size = detailsSize) {
                        AgentDetails(
                            agent = agent,
                            live = scene.canOpenAgent(agent), showHost = multiHost,
                            compact = panelWidth < 500.dp,
                            onBack = if (fromList) ({ navigate(OrbitPage.DIRECTORY, restoreList = true) }) else null,
                            canSnooze = agent.status.needsYou && waiting[agent.id]?.snoozed != true,
                            canClear = AgentHub.canClear(agent),
                            onOpen = { AgentHub.open(agent.id) },
                            onSnooze = {
                                AgentHub.snooze(agent.id)
                                selectedId = null
                            },
                            onClear = {
                                if (AgentHub.clear(agent.id, expected = agent)) selectedId = null
                            },
                            onClose = { selectedId = null },
                        )
                    }
                }
                if (panelText != null) {
                    AttachmentPanel(id = MESSAGE_ID, size = null) {
                        FloatingMessage(message, undo)
                    }
                }
                if (sky) AttachmentPanel(id = CORE_LABEL_ID, size = null) {
                    if (showDetails && notice != null) FloatingMessage(message, undo)
                    else CoreLabel(coreLabel, coreLine, if (agents.isNotEmpty()) ({ navigate(OrbitPage.DIRECTORY) }) else null)
                }
            },
            initial = { content, attachments ->
                scene.build(content, fitScale = fitScale)
                syncScene(content, attachments, scene, currentSnapshot.agents, currentWaiting, selectedId, labelled, panelText, showDetails, coreDescription, a11yText, plan, !sky)
            },
            update = { content, attachments ->
                scene.setFitScale(fitScale)
                syncScene(content, attachments, scene, snapshot.agents, waiting, selectedId, labelled, panelText, showDetails, coreDescription, a11yText, plan, !sky)
            },
        )
        OrbitToolbar(
            status, overview, demo, agents.size, snapshot.hostCount, width < 610.dp,
            page, snapshot.unloadedWorktrees, scene, onPage = { navigate(it) },
        )
    }
}

/** Localized accessibility names for the attachment owners. */
private data class AttachmentA11yText(
    val details: String,
    val message: String,
    val coreLabel: String,
    val orbLabel: String,
    val sheet: String,
)

private fun syncScene(
    content: SpatialViewContent,
    attachments: SpatialViewAttachments,
    scene: OrbitScene,
    agents: List<AgentSummary>,
    waiting: Map<String, AttentionItem>,
    selectedId: String?,
    labelled: List<LabelPanel>,
    message: String?,
    showDetails: Boolean,
    coreLine: String?,
    text: AttachmentA11yText,
    plan: OrbitPlan,
    showSheet: Boolean,
) {
    scene.sync(content, agents, selectedId, waiting, plan, showSheet)
    scene.detachLabelsExcept(labelled.mapTo(hashSetOf()) { it.agent.id })
    labelled.forEach { panel ->
        val agent = panel.agent
        val label = attachments.entity(panel.attachmentId)
        if (label != null && !label.describes(text.orbLabel, agent.title)) {
            // The orb itself is the interactive element; its floating label only names it.
            label.components.set(AccessibilityComponent(label = text.orbLabel, value = agent.title))
            content.setAccessibilityActions(label, panel.semanticId) {}
        }
        scene.attachLabel(agent.id, label)
    }
    if (showDetails) {
        val details = attachments.entity(DETAILS_ID)
        val title = agents.firstOrNull { it.id == selectedId }?.title.orEmpty()
        if (details != null && !details.describes(text.details, title)) {
            // Panel-level identity only; its buttons keep their native Compose semantics.
            details.components.set(AccessibilityComponent(label = text.details, value = title))
            content.setAccessibilityActions(details, DETAILS_SEMANTIC_ID) {}
        }
        scene.placeFixedPanel(OrbitScene.FixedPanel.DETAILS, details)
    } else {
        scene.clearFixedPanel(OrbitScene.FixedPanel.DETAILS)
    }
    if (message != null) {
        val messagePanel = attachments.entity(MESSAGE_ID)
        if (messagePanel != null && !messagePanel.describes(text.message, message)) {
            messagePanel.components.set(AccessibilityComponent(label = text.message, value = message))
            content.setAccessibilityActions(messagePanel, MESSAGE_SEMANTIC_ID) {}
        }
        scene.placeFixedPanel(OrbitScene.FixedPanel.MESSAGE, messagePanel)
    } else {
        scene.clearFixedPanel(OrbitScene.FixedPanel.MESSAGE)
    }
    if (showSheet) {
        scene.clearFixedPanel(OrbitScene.FixedPanel.CORE_LABEL)
        val sheet = attachments.entity(SHEET_ID)
        if (sheet != null && !sheet.describes(text.sheet, text.sheet)) {
            sheet.components.set(AccessibilityComponent(label = text.sheet, value = text.sheet))
            content.setAccessibilityActions(sheet, SHEET_SEMANTIC_ID) {}
        }
        scene.placeFixedPanel(OrbitScene.FixedPanel.SHEET, sheet)
        return
    }
    scene.clearFixedPanel(OrbitScene.FixedPanel.SHEET)
    val coreLabelPanel = attachments.entity(CORE_LABEL_ID)
    if (coreLabelPanel != null && !coreLabelPanel.describes(text.coreLabel, coreLine.orEmpty())) {
        coreLabelPanel.components.set(AccessibilityComponent(label = text.coreLabel, value = coreLine ?: ""))
        content.setAccessibilityActions(coreLabelPanel, CORE_LABEL_SEMANTIC_ID) {}
    }
    scene.placeFixedPanel(OrbitScene.FixedPanel.CORE_LABEL, coreLabelPanel)
}

/** Do not replace native semantics on every unrelated frame or clock tick. */
private fun Entity.describes(label: String, value: String): Boolean {
    val current = components[AccessibilityComponent::class.java] ?: return false
    return current.label == label && current.value == value
}

@Composable
private fun OrbLabel(agent: AgentSummary, waiting: AttentionItem?, now: Long, showHost: Boolean, selected: Boolean) {
    val color = if (waiting?.snoozed == true) OrbVisuals.snoozedStyle().color else OrbVisuals.styleOf(agent.status).color
    val status = when (agent.status) {
        AgentStatus.WAITING -> stringResource(R.string.orbit_reply)
        AgentStatus.PERMISSION -> stringResource(R.string.orbit_permission)
        else -> statusLabel(agent.status)
    }
    val detail = when {
        waiting == null -> status
        waiting.snoozed -> stringResource(R.string.orbit_snoozed_until, waitingMinutesLeft(waiting.snoozedUntil, now))
        else -> stringResource(R.string.orbit_status_waited, status, waitedText(waiting.since, now))
    }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .widthIn(max = OrbitLayout.LABEL_WIDTH_DP.dp)
            .clip(shape)
            .backgroundMaterial(enable = true, style = Material.Regular)
            .then(if (selected) Modifier.border(3.dp, PicoTheme.colorScheme.fillPrimary, shape) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(Color(color.r, color.g, color.b)))
        Column {
            Text(agent.title, style = PicoTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (showHost && !agent.hostLabel.isNullOrBlank()) {
                Text(agent.hostLabel, style = PicoTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            Text(
                detail,
                style = PicoTheme.typography.labelMedium,
                color = PicoTheme.colorScheme.labelPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AgentDetails(
    agent: AgentSummary,
    live: Boolean,
    showHost: Boolean,
    canSnooze: Boolean,
    canClear: Boolean,
    compact: Boolean,
    onOpen: () -> Unit,
    onSnooze: () -> Unit,
    onClear: () -> Unit,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val location = listOfNotNull(
            statusLabel(agent.status),
            agent.hostLabel?.takeIf { showHost && it.isNotBlank() },
            agent.workspace?.takeIf { it.isNotBlank() },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(PicoIcons.Outlined.ArrowLeft, contentDescription = stringResource(R.string.orbit_back_list), modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(agent.title, style = PicoTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    location.joinToString(" · "), style = PicoTheme.typography.bodyMedium,
                    color = PicoTheme.colorScheme.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            SecondaryButton(stringResource(R.string.orbit_close_details), onClose)
        }
        if (live || canSnooze || canClear) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (live) Button(onClick = onOpen, size = ButtonDefaults.Small) {
                    Text(stringResource(if (compact) R.string.orbit_compact_open else R.string.orbit_open_in_workbench), maxLines = 1)
                }
                if (canSnooze) SecondaryButton(stringResource(if (compact) R.string.orbit_compact_later else R.string.orbit_snooze), onSnooze)
                if (canClear) SecondaryButton(stringResource(if (compact) R.string.orbit_compact_clear else R.string.orbit_clear), onClear)
            }
        }
    }
}

/** The orbit's message panel: the empty-state text, the undo prompt of a clear, or both. */
@Composable
private fun FloatingMessage(text: String?, undo: UndoableClear?) {
    Column(
        Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(22.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { ClearNotice(text, undo) }
}

@Composable
private fun CoreLabel(text: String, line: String?, onClick: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .widthIn(max = 285.dp)
            .clip(RoundedCornerShape(14.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .then(
                if (onClick != null) Modifier.spatialHoverEffect().clickable(
                    role = Role.Button, onClickLabel = stringResource(R.string.orbit_list_open), onClick = onClick,
                ) else Modifier,
            )
            .padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.labelPrimary)
        // The core's summary, or what letting go of a held orb will do.
        if (line != null) Text(line, style = PicoTheme.typography.labelMedium, color = PicoTheme.colorScheme.labelPrimary)
    }
}

/** "just now" / "3 min" / "2 h" for a waiting clock. */
@Composable
fun waitedText(since: Long, now: Long): String = waitedText(LocalResources.current, since, now)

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
internal fun waitingMinutesLeft(until: Long, now: Long): Int = (((until - now).coerceAtLeast(0L) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)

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
