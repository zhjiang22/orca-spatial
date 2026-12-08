package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.example.orcaspatial.p56f38d9d.core.OrbMood
import com.example.orcaspatial.p56f38d9d.core.OrbVisuals
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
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
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.LocalVolumeViewPointManager
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.SpatialSoundEffect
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
    var selectedId by remember { mutableStateOf<String?>(null) }
    var dropHint by remember { mutableStateOf<DropHint?>(null) }
    val scene = remember { OrbitScene() }
    val effects = LocalAudioEffectPlayer.current
    /** Raw drag of the current gesture (meters, SDK axes) for the gesture log. */
    val dragTotal = remember { FloatArray(3) }

    // Scene scale: the constellation is designed for a ~0.30 m half-extent; fit it to this volume.
    val converter = LocalPhysicalLengthConverter.current
    val fitScale = remember(converter) {
        val halfW = converter.dpToLength(OrbitVolume.width / 2, LengthUnit.Meters)
        val halfH = converter.dpToLength(OrbitVolume.height / 2, LengthUnit.Meters)
        val halfD = converter.dpToLength(OrbitVolume.depth / 2, LengthUnit.Meters)
        min(min(halfW / 0.30f, halfD / 0.30f), halfH / 0.25f).coerceIn(0.2f, 3f)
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
    // Which side the user looks from: drops on the core are judged in the plane facing them.
    val viewpoint by LocalVolumeViewPointManager.current.viewpoint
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
        }
    }

    val agents = snapshot.agents
    val waiting = remember(waitingList) { waitingList.associateBy { it.agentId } }
    val selected = agents.firstOrNull { it.id == selectedId }
    if (selectedId != null && selected == null) selectedId = null
    val labelled = remember(agents, selectedId, waiting) {
        agents.filter {
            val mood = OrbVisuals.moodOf(it.status)
            val asking = mood == OrbMood.NEEDS_YOU && waiting[it.id]?.snoozed != true
            it.id == selectedId || asking || mood == OrbMood.FAILED
        }
    }
    val message: String? = when {
        agents.isNotEmpty() -> null
        snapshot.source == SnapshotSource.LIVE -> stringResource(R.string.orbit_empty)
        link is LiveLinkState.Live -> stringResource(R.string.orbit_empty)
        else -> stringResource(R.string.orbit_waiting)
    }
    val currentSnapshot by rememberUpdatedState(snapshot)
    val currentWaiting by rememberUpdatedState(waiting)
    val detailsSize = panelSize(540.dp, Dp.Unspecified)
    val coreLabel = stringResource(R.string.orbit_core_label)
    val asking = waitingList.count { !it.snoozed }
    val working = agents.count { OrbVisuals.moodOf(it.status).let { m -> m == OrbMood.WORKING || m == OrbMood.MONITORING } }
    val coreLine = when (dropHint) {
        DropHint.OPEN -> stringResource(R.string.orbit_drop_open)
        DropHint.SNOOZE -> stringResource(R.string.orbit_drop_snooze)
        null -> if (agents.isEmpty()) null else stringResource(R.string.orbit_core_line, asking, working)
    }

    // Accessibility: localized names/values/actions for the 3D owners, bound to the same
    // business functions as taps, drags and the details panel.
    val statusLabels = AgentStatus.entries.associateWith { statusLabel(it) }
    val coreSummary = stringResource(R.string.orbit_core_summary)
    scene.selectActionLabel = stringResource(R.string.orbit_select)
    scene.openActionLabel = stringResource(R.string.orbit_open_in_workbench)
    scene.snoozeActionLabel = stringResource(R.string.orbit_snooze)
    scene.describeAgent = { agent ->
        val status = statusLabels.getValue(agent.status)
        agent.title to (agent.workspace?.let { "$status · $it" } ?: status)
    }
    scene.describeCore = { shown -> coreLabel to coreSummary.format(shown.agents.size, shown.needsYouCount) }
    scene.onSelectAgent = { id ->
        selectedId = if (selectedId == id) null else id
        AgentHub.acknowledge(id)
    }
    scene.onOpenAgent = { id -> AgentHub.open(id) }
    scene.onSnoozeAgent = { id -> AgentHub.snooze(id) }
    scene.onDropHint = { hint -> dropHint = hint }
    val a11yText = AttachmentA11yText(
        details = stringResource(R.string.orbit_a11y_details),
        message = stringResource(R.string.orbit_a11y_message),
        coreLabel = stringResource(R.string.orbit_a11y_core_label),
        orbLabel = stringResource(R.string.orbit_a11y_orb_label),
    )

    Box(Modifier.fillMaxSize()) {
        SpatialView(
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = "Agent Orbit" }
                .pointerInput(context, scene) {
                    detectSpatialTapGesture(context, targetedToEntity = TargetEntity.any { scene.isOrbHit(it) }) { tap ->
                        val id = scene.agentIdForHit(tap.targetEntity) ?: return@detectSpatialTapGesture
                        scene.onSelectAgent(id)
                    }
                }
                .pointerInput(context, scene) {
                    // Pick up an orb and drop it on the core to open it, or fling it away to be
                    // reminded later; grab the core to spin the constellation.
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
                            val result = scene.endDrag()
                            Log.i(TAG, "Let go: ${result.javaClass.simpleName}, raw drag (m) x=%.3f y=%.3f z=%.3f".format(dragTotal[0], dragTotal[1], dragTotal[2]))
                            when (result) {
                                is DropResult.Open -> AgentHub.open(result.agentId)
                                is DropResult.Snooze -> AgentHub.snooze(result.agentId)
                                DropResult.None -> Unit
                            }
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
                    AttachmentPanel(id = labelId(agent.id), size = null) { OrbLabel(agent, waiting[agent.id], now) }
                }
                selected?.let { agent ->
                    AttachmentPanel(id = DETAILS_ID, size = detailsSize) {
                        AgentDetails(
                            agent = agent,
                            live = snapshot.source == SnapshotSource.LIVE,
                            canSnooze = agent.status.needsYou && waiting[agent.id]?.snoozed != true,
                            onOpen = { AgentHub.open(agent.id) },
                            onSnooze = {
                                AgentHub.snooze(agent.id)
                                selectedId = null
                            },
                            onClose = { selectedId = null },
                        )
                    }
                }
                message?.let { text -> AttachmentPanel(id = MESSAGE_ID, size = null) { FloatingMessage(text) } }
                AttachmentPanel(id = CORE_LABEL_ID, size = null) { CoreLabel(coreLabel, coreLine) }
            },
            initial = { content, attachments ->
                scene.build(content, fitScale = fitScale)
                syncScene(content, attachments, scene, currentSnapshot.agents, currentWaiting, selectedId, labelled, message, selected != null, coreLine, a11yText)
            },
            update = { content, attachments ->
                syncScene(content, attachments, scene, snapshot.agents, waiting, selectedId, labelled, message, selected != null, coreLine, a11yText)
            },
        )
    }

    OrbitToolbar(
        source = snapshot.source,
        demo = demo,
        needsYou = snapshot.needsYouCount,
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
) {
    scene.sync(content, agents, selectedId, waiting)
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
private fun OrbLabel(agent: AgentSummary, waiting: AttentionItem?, now: Long) {
    val color = if (waiting?.snoozed == true) OrbVisuals.snoozedStyle().color else OrbVisuals.styleOf(agent.status).color
    val status = statusLabel(agent.status)
    val detail = when {
        waiting == null -> status
        waiting.snoozed -> stringResource(R.string.orbit_snoozed_until, waitingMinutesLeft(waiting.snoozedUntil, now))
        else -> stringResource(R.string.orbit_status_waited, status, waitedText(waiting.since, now))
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
    canSnooze: Boolean,
    onOpen: () -> Unit,
    onSnooze: () -> Unit,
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
        Text(
            agent.workspace?.let { stringResource(R.string.orbit_status_workspace, status, it) } ?: status,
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
            Button(onClick = onClose, size = ButtonDefaults.Regular) { Text(stringResource(R.string.orbit_close_details)) }
        }
    }
}

@Composable
private fun FloatingMessage(text: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(enable = true, style = Material.Regular)
            .padding(horizontal = 24.dp, vertical = 16.dp)
            .widthIn(max = 420.dp),
    ) {
        Text(text, style = PicoTheme.typography.bodyMediumMultiline)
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
private fun OrbitToolbar(source: SnapshotSource, demo: Boolean, needsYou: Int, onDemoChange: (Boolean) -> Unit) {
    Toolbar {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.orbit_title), style = PicoTheme.typography.titleSmall)
            Text(
                stringResource(if (source == SnapshotSource.DEMO) R.string.orbit_sample_badge else R.string.orbit_live_badge),
                style = PicoTheme.typography.labelMedium,
                color = if (source == SnapshotSource.DEMO) PicoTheme.colorScheme.alert else PicoTheme.colorScheme.passable,
            )
            if (needsYou > 0) {
                Text(
                    stringResource(R.string.toolbar_needs_you, needsYou),
                    style = PicoTheme.typography.labelMedium,
                    color = PicoTheme.colorScheme.alert,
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
