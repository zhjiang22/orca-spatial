package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.LinkStatus
import com.example.orcaspatial.p56f38d9d.core.OrbitOverview
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.data.AgentHub
import com.example.orcaspatial.p56f38d9d.data.LiveLinkState
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.NumberBadge
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleIconButton
import com.pico.spatial.ui.design.ToggleIconButtonDefaults
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowEllipse
import com.pico.spatial.ui.design.icons.outlined.Bell
import com.pico.spatial.ui.design.icons.outlined.Computer
import com.pico.spatial.ui.design.icons.outlined.Planet
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.tooltip

/**
 * Window ornament under every Workbench: the spatial counterpart of the desktop title bar.
 * The Agent Orbit toggle shows or hides the Workbench's companion volume and carries a live
 * "needs you" count across all connected hosts. The Hosts toggle opens the multi-host manager
 * overlay without closing any running host.
 */
@Composable
fun WorkbenchToolbar(
    connected: Boolean,
    hostsManagerOpen: Boolean,
    orbitOpen: Boolean,
    onOrbitOpenChange: (Boolean) -> Unit,
    onNewWindow: () -> Unit,
    onReload: () -> Unit,
    onToggleHostsManager: () -> Unit,
    onShowRequests: () -> Unit,
) {
    val snapshot by AgentHub.snapshot.collectAsState()
    val link by AgentHub.link.collectAsState()
    val quiet by AgentHub.quiet.collectAsState()
    val waiting by AgentHub.attention.collectAsState()
    val overview = remember(snapshot.agents, waiting) {
        OrbitOverview.of(snapshot.agents, waiting.filter { it.snoozed }.mapTo(hashSetOf()) { it.agentId })
    }
    val status = linkStatus(snapshot, link, overview.asking)
    val needsYou = status.needsYou
    val liveHostCount = if (snapshot.source == SnapshotSource.LIVE) snapshot.hostCount else 0

    Toolbar {
        Box(contentAlignment = Alignment.TopEnd) {
            val label = stringResource(R.string.toolbar_orbit)
            ToggleIconButton(
                checked = orbitOpen,
                onCheckedChange = onOrbitOpenChange,
                size = ToggleIconButtonDefaults.Regular,
                modifier = Modifier.tooltip(text = label),
            ) {
                Icon(imageVector = PicoIcons.Outlined.Planet, contentDescription = label, modifier = Modifier.size(24.dp))
            }
            if (needsYou > 0) NumberBadge(number = needsYou)
        }
        // On: chimes and pop-up reminders. Off (quiet): visuals only - orbs, ripples, rail, badge.
        val alertsLabel = stringResource(R.string.toolbar_alerts)
        ToggleIconButton(
            checked = !quiet,
            onCheckedChange = { on -> AgentHub.setQuiet(!on) },
            size = ToggleIconButtonDefaults.Regular,
            modifier = Modifier.tooltip(text = alertsLabel),
        ) {
            Icon(imageVector = PicoIcons.Outlined.Bell, contentDescription = alertsLabel, modifier = Modifier.size(24.dp))
        }
        if (connected) {
            ToolbarAction(PicoIcons.Outlined.Plus, stringResource(R.string.toolbar_new_window), onNewWindow)
            if (!hostsManagerOpen) {
                ToolbarAction(PicoIcons.Outlined.ArrowEllipse, stringResource(R.string.toolbar_reload), onReload)
            }
            val hostsLabel = stringResource(R.string.toolbar_servers)
            ToggleIconButton(
                checked = hostsManagerOpen,
                onCheckedChange = { onToggleHostsManager() },
                size = ToggleIconButtonDefaults.Regular,
                modifier = Modifier.tooltip(text = hostsLabel),
            ) {
                Icon(imageVector = PicoIcons.Outlined.Computer, contentDescription = hostsLabel, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        val baseText = listOfNotNull(
            statusText(status),
            if (overview.snoozed > 0) stringResource(R.string.rail_snoozed, overview.snoozed) else null,
        ).joinToString(" · ")
        val withHosts = if (liveHostCount > 1) {
            stringResource(R.string.orbit_status_workspace, baseText, stringResource(R.string.hosts_count_badge, liveHostCount))
        } else {
            baseText
        }
        Text(
            text = if (quiet) stringResource(R.string.orbit_status_workspace, withHosts, stringResource(R.string.toolbar_quiet)) else withHosts,
            style = PicoTheme.typography.labelMedium,
            // The red badge carries the urgency; the text stays readable on light materials.
            color = if (needsYou > 0) PicoTheme.colorScheme.labelPrimary else PicoTheme.colorScheme.labelSecondary,
            modifier = Modifier.align(Alignment.CenterVertically).widthIn(max = 440.dp)
                .then(if (waiting.isNotEmpty()) Modifier.spatialHoverEffect().clickable(
                    role = Role.Button, onClickLabel = stringResource(R.string.orbit_workbench_waiting), onClick = onShowRequests,
                ) else Modifier)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ToolbarAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.tooltip(text = label)) {
        Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(24.dp))
    }
}

/**
 * What both toolbars say about the status on show (this status text, the Agent Orbit's badge), by
 * the rules in [LinkStatus]. The one place AgentHub's link state is converted for them.
 */
internal fun linkStatus(snapshot: AgentSnapshot, link: LiveLinkState, asking: Int): LinkStatus = LinkStatus.of(
    source = snapshot.source,
    link = when (link) {
        LiveLinkState.Offline -> LinkStatus.Link.OFFLINE
        LiveLinkState.AwaitingPairing -> LinkStatus.Link.AWAITING_PAIRING
        is LiveLinkState.Live -> LinkStatus.Link.LIVE
        is LiveLinkState.Degraded -> LinkStatus.Link.DEGRADED
    },
    needsYou = asking,
    liveAgents = (link as? LiveLinkState.Live)?.agentCount ?: 0,
)

@Composable
private fun statusText(status: LinkStatus): String = when (status) {
    // Sample agents stand in for the live view: label what they show as a sample.
    is LinkStatus.Sample -> if (status.needsYou > 0) {
        stringResource(R.string.sample_label, stringResource(R.string.toolbar_needs_you, status.needsYou))
    } else {
        stringResource(R.string.orbit_sample_badge)
    }
    is LinkStatus.Live -> if (status.needsYou > 0) {
        stringResource(R.string.toolbar_needs_you, status.needsYou)
    } else {
        stringResource(R.string.toolbar_link_live, status.agents)
    }
    // The last live status may be out of date: say so first, then its count as last known.
    is LinkStatus.Unavailable -> if (status.needsYou > 0) {
        stringResource(
            R.string.orbit_status_workspace,
            stringResource(R.string.toolbar_link_degraded),
            stringResource(R.string.toolbar_needs_you_last, status.needsYou),
        )
    } else {
        stringResource(R.string.toolbar_link_degraded)
    }
    LinkStatus.AwaitingPairing -> stringResource(R.string.toolbar_link_pairing)
    LinkStatus.Offline -> stringResource(R.string.toolbar_link_offline)
}
