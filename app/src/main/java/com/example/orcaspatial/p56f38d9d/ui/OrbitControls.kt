package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.AgentSummary
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.LinkStatus
import com.example.orcaspatial.p56f38d9d.core.OrbMood
import com.example.orcaspatial.p56f38d9d.core.OrbVisuals
import com.example.orcaspatial.p56f38d9d.core.OrbitOverview
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.core.UndoableClear
import com.example.orcaspatial.p56f38d9d.data.AgentHub
import com.example.orcaspatial.p56f38d9d.data.LiveLinkState
import com.example.orcaspatial.p56f38d9d.orbit.OrbitScene
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowEllipse
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.design.icons.outlined.ArrowRight
import com.pico.spatial.ui.design.icons.outlined.Info
import com.pico.spatial.ui.design.icons.outlined.List
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.tooltip
import com.pico.spatial.ui.platform.Material

internal enum class OrbitPage { SKY, DIRECTORY, GUIDE, ROTATE }

@Composable
internal fun SecondaryButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        size = ButtonDefaults.Small,
        colors = ButtonDefaults.buttonColors(
            containerColor = PicoTheme.colorScheme.fillSecondary,
            contentColor = PicoTheme.colorScheme.labelPrimary,
        ),
    ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Keep the three controls reachable. Only the status area may contract, never the switch. */
@Composable
internal fun OrbitToolbar(
    status: LinkStatus,
    overview: OrbitOverview,
    demo: Boolean,
    count: Int,
    hostCount: Int,
    narrow: Boolean,
    page: OrbitPage,
    unloaded: Int,
    scene: OrbitScene,
    onPage: (OrbitPage) -> Unit,
) {
    val toggleLabel = stringResource(R.string.orbit_samples_toggle)
    val showList = stringResource(R.string.orbit_list_open)
    val guide = stringResource(R.string.orbit_guide)
    val badge = stringResource(
        when (status) {
            is LinkStatus.Sample -> R.string.orbit_sample_badge
            is LinkStatus.Live -> R.string.orbit_live_badge
            is LinkStatus.Unavailable -> R.string.toolbar_link_degraded
            LinkStatus.AwaitingPairing -> R.string.toolbar_link_pairing
            LinkStatus.Offline -> R.string.toolbar_link_offline
        },
    )
    val summary = listOfNotNull(
        if (status.needsYou > 0) stringResource(
            if (status is LinkStatus.Unavailable) R.string.orbit_earlier else R.string.orbit_current,
            status.needsYou,
        ) else null,
        if (overview.snoozed > 0) stringResource(R.string.rail_snoozed, overview.snoozed) else null,
        if (unloaded > 0) stringResource(R.string.orbit_unloaded, unloaded) else null,
        if (hostCount > 1 && !narrow) stringResource(R.string.hosts_count_badge, hostCount) else null,
    ).joinToString(" · ")
    Toolbar {
        if (page == OrbitPage.ROTATE) {
            // The guide no longer obscures the result while the user repeats these operations.
            IconButton(onClick = { scene.rotateStep(-30f) }, modifier = Modifier.tooltip(text = scene.rotateLeftLabel)) {
                Icon(PicoIcons.Outlined.ArrowLeft, contentDescription = scene.rotateLeftLabel, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = { scene.rotateStep(30f) }, modifier = Modifier.tooltip(text = scene.rotateRightLabel)) {
                Icon(PicoIcons.Outlined.ArrowRight, contentDescription = scene.rotateRightLabel, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = scene::resetRotation, modifier = Modifier.tooltip(text = scene.resetRotationLabel)) {
                Icon(PicoIcons.Outlined.ArrowEllipse, contentDescription = scene.resetRotationLabel, modifier = Modifier.size(22.dp))
            }
            SecondaryButton(stringResource(R.string.orbit_rotate_done)) { onPage(OrbitPage.SKY) }
            return@Toolbar
        }
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 4.dp else 12.dp),
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (!narrow) Text(stringResource(R.string.orbit_title), style = PicoTheme.typography.titleSmall)
                    if (status is LinkStatus.Live || status is LinkStatus.Sample || status is LinkStatus.Unavailable) {
                        val dot = if (status is LinkStatus.Live) PicoTheme.colorScheme.passable else PicoTheme.colorScheme.alert
                        Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
                    }
                    Text(badge, style = PicoTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (summary.isNotEmpty()) {
                    Text(summary, style = PicoTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val listClick = { onPage(if (page == OrbitPage.DIRECTORY) OrbitPage.SKY else OrbitPage.DIRECTORY) }
            if (count > 0) {
                if (narrow) {
                    IconButton(onClick = listClick, modifier = Modifier.tooltip(text = showList)) {
                        Icon(PicoIcons.Outlined.List, contentDescription = showList, modifier = Modifier.size(22.dp))
                    }
                } else {
                    Button(onClick = listClick, size = ButtonDefaults.Small) {
                        Text(stringResource(R.string.orbit_all_count, count), maxLines = 1)
                    }
                }
            }
            IconButton(
                onClick = { onPage(if (page == OrbitPage.GUIDE) OrbitPage.SKY else OrbitPage.GUIDE) },
                modifier = Modifier.tooltip(text = guide),
            ) { Icon(PicoIcons.Outlined.Info, contentDescription = guide, modifier = Modifier.size(22.dp)) }
            if (!narrow) Text(stringResource(R.string.orbit_samples_short), style = PicoTheme.typography.labelMedium, maxLines = 1)
            Switch(
                checked = demo,
                onCheckedChange = { onPage(OrbitPage.SKY); AgentHub.setDemo(it) },
                modifier = Modifier.semantics { contentDescription = toggleLabel },
            )
        }
    }
}

@Composable
internal fun OrbitSheet(
    page: OrbitPage,
    snapshot: AgentSnapshot,
    items: List<AttentionItem>,
    now: Long,
    undo: UndoableClear?,
    notice: String?,
    onRotate: () -> Unit,
    listState: LazyListState,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val guide = page == OrbitPage.GUIDE
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .backgroundMaterial(enable = true, style = Material.Regular).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val title = stringResource(if (guide) R.string.orbit_guide else R.string.orbit_all_title)
            Text(
                if (snapshot.source == SnapshotSource.DEMO) stringResource(R.string.sample_label, title) else title,
                style = PicoTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SecondaryButton(stringResource(R.string.orbit_close_details), onDismiss)
        }
        val hasNotice = notice != null || undo != null
        if (hasNotice) ClearNotice(notice, undo)
        if (guide) {
            OrbitGuide(snapshot.source == SnapshotSource.DEMO, hasNotice, onRotate)
        } else {
            val hosts by AgentHub.hostStatuses.collectAsState()
            val unavailable = if (snapshot.source == SnapshotSource.LIVE) {
                hosts.values.filter { it.link is LiveLinkState.Degraded }.joinToString(", ") { it.label }
            } else ""
            if (unavailable.isNotEmpty()) {
                Text(
                    stringResource(R.string.orbit_status_workspace, stringResource(R.string.toolbar_link_degraded), unavailable),
                    style = PicoTheme.typography.labelMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (snapshot.unloadedWorktrees > 0) {
                Text(stringResource(R.string.orbit_unloaded, snapshot.unloadedWorktrees), style = PicoTheme.typography.labelMedium)
            }
            val rows = remember(snapshot.agents, items) { OrbitOverview.directory(snapshot, items) }
            AgentRows(rows, items, snapshot.hostCount > 1, now, listState, compact = hasNotice, onChoose = onChoose)
        }
    }
}

@Composable
internal fun WorkbenchRequests(
    items: List<AttentionItem>,
    now: Long,
    onOpen: (AttentionItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val snapshot by AgentHub.snapshot.collectAsState()
    val rows = remember(snapshot.agents, items) {
        val agents = snapshot.agents.associateBy { it.id }
        items.mapNotNull { agents[it.agentId] }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val title = stringResource(R.string.orbit_workbench_waiting)
            Text(if (snapshot.source == SnapshotSource.DEMO) stringResource(R.string.sample_label, title) else title)
        },
        content = {
            if (rows.isEmpty()) Text(stringResource(R.string.orbit_empty_requests))
            else AgentRows(rows, items, snapshot.hostCount > 1, now, rememberLazyListState()) { id ->
                items.firstOrNull { it.agentId == id }?.let(onOpen)
                onDismiss()
            }
        },
        buttons = { SecondaryButton(stringResource(R.string.orbit_close_details), onDismiss) },
    )
}

/** Bounded even for hosts with thousands of agents. Use opaque keys for list restoration. */
@Composable
private fun AgentRows(
    rows: List<AgentSummary>,
    waiting: List<AttentionItem>,
    multiHost: Boolean,
    now: Long,
    listState: LazyListState,
    compact: Boolean = false,
    onChoose: (String) -> Unit,
) {
    val attention = remember(waiting) { waiting.associateBy { it.agentId } }
    // Resolve each visible row's opaque key once per list, independent of display clock ticks.
    val keys = remember(rows) { rows.map { lazy { OrbitScene.semanticIdFor(it.id) } } }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = if (compact) 204.dp else 304.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(count = rows.size, key = { keys[it].value }) { index ->
            val agent = rows[index]
            val item = attention[agent.id]
            val snoozed = item?.snoozed == true
            val color = if (snoozed) OrbVisuals.snoozedStyle().color else OrbVisuals.styleOf(agent.status).color
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(PicoTheme.colorScheme.fillTertiary).spatialHoverEffect()
                    .clickable(role = Role.Button) { onChoose(agent.id) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(color.r, color.g, color.b)))
                Column(Modifier.weight(1f)) {
                    Text(agent.title, style = PicoTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val location = listOfNotNull(agent.hostLabel?.takeIf { multiHost }, agent.workspace)
                    Text(
                        (listOf(statusLabel(agent.status)) + location).joinToString(" · "),
                        style = PicoTheme.typography.labelMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item != null) {
                    Text(
                        if (snoozed) stringResource(R.string.orbit_snoozed_until, waitingMinutesLeft(item.snoozedUntil, now))
                        else waitedText(item.since, now),
                        style = PicoTheme.typography.labelMedium,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                }
                Icon(PicoIcons.Outlined.ArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun ClearNotice(message: String?, undo: UndoableClear?) {
    if (message != null) Text(message, style = PicoTheme.typography.bodyMediumMultiline, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (undo != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.orbit_undo_pending, undo.title), style = PicoTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Button(onClick = { AgentHub.undoClear(undo.agentId) }, size = ButtonDefaults.Small) {
                Text(stringResource(R.string.orbit_undo))
            }
        }
    }
}

@Composable
private fun OrbitGuide(sample: Boolean, compact: Boolean, onRotate: () -> Unit) {
    Column(
        Modifier.heightIn(max = if (compact) 240.dp else 335.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val guide = if (sample) R.string.orbit_guide_sample else R.string.orbit_guide_1
        for (line in listOf(guide, R.string.orbit_guide_2, R.string.orbit_guide_3)) {
            Text(stringResource(line), style = PicoTheme.typography.bodyMediumMultiline)
        }
        SecondaryButton(stringResource(R.string.orbit_rotate_mode), onRotate)
        val entries = listOf(
            OrbMood.NEEDS_YOU to R.string.orbit_legend_needs_you,
            OrbMood.WORKING to R.string.orbit_legend_working,
            OrbMood.DONE to R.string.orbit_legend_done,
            OrbMood.FAILED to R.string.orbit_legend_failed,
            OrbMood.IDLE to R.string.orbit_legend_quiet,
            OrbMood.UNKNOWN to R.string.status_unverifiable,
        )
        entries.chunked(3).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                group.forEach { (mood, label) ->
                    val c = OrbVisuals.styleOf(mood).color
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(c.r, c.g, c.b)))
                        Text(stringResource(label), style = PicoTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
