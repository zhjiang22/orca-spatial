package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.OrbVisuals
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.data.AgentHub
import com.pico.spatial.ui.design.NumberBadge
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.offset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.Material

private const val MAX_ROWS = 4

/**
 * "Waiting on you": a rail that floats just off the Workbench's left edge, beside Orca's own
 * worktree list, turned slightly toward the user. It lists the agents that still ask for the user,
 * longest waiting first and nearest to the user; choosing one opens it in this Workbench.
 * Nothing shows while no agent is asking. In preview mode the title marks them as sample agents.
 */
@Composable
fun NeedsYouRail(items: List<AttentionItem>, now: Long, onOpen: (AttentionItem) -> Unit, onShowAll: () -> Unit) {
    val snap = AgentHub.snapshot.collectAsState().value
    val sample = snap.source == SnapshotSource.DEMO
    val showHost = snap.source == SnapshotSource.LIVE && snap.hostCount > 1
    val asking = items.filter { !it.snoozed }
    if (items.isEmpty()) return
    val snoozed = items.size - asking.size
    Augment(
        anchor = NormalizedPoint3D.LeftFront,
        alignment = AugmentContentAlignment.CenterRight,
        offset = DpOffset3D(x = (-24).dp, y = 0.dp, z = 24.dp),
        // Angled toward the middle of the Workbench, like a wing mirror.
        rotation3D = Rotation3D(degree = 16f, axis = RotationAxis3D.Y),
    ) {
        Column(
            modifier = Modifier
                .width(320.dp)
                .clip(RoundedCornerShape(28.dp))
                .backgroundMaterial(enable = true, style = Material.Regular)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().spatialHoverEffect().clickable(role = Role.Button, onClick = onShowAll),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val title = stringResource(R.string.rail_title)
                Text(if (sample) stringResource(R.string.sample_label, title) else title, style = PicoTheme.typography.titleSmall)
                if (asking.isNotEmpty()) NumberBadge(number = asking.size)
            }
            asking.take(MAX_ROWS).forEachIndexed { index, item ->
                // Depth encodes urgency: the longest-waiting agent floats closest to the user.
                RailRow(item, now, showHost = showHost, liftDp = (MAX_ROWS - index) * 4, onClick = { onOpen(item) })
            }
            if (asking.size > MAX_ROWS || snoozed > 0) {
                val link = listOfNotNull(
                    if (asking.size > MAX_ROWS) stringResource(R.string.rail_more, asking.size - MAX_ROWS) else null,
                    if (snoozed > 0) stringResource(R.string.rail_snoozed, snoozed) else null,
                ).joinToString(" · ")
                SecondaryButton(link, onShowAll)
            }
        }
    }
}

@Composable
private fun RailRow(item: AttentionItem, now: Long, showHost: Boolean, liftDp: Int, onClick: () -> Unit) {
    val color = OrbVisuals.styleOf(item.status).color
    val baseDetail = stringResource(R.string.orbit_status_waited, statusLabel(item.status), waitedText(item.since, now))
    val detail = if (showHost && !item.hostLabel.isNullOrBlank()) {
        stringResource(R.string.orbit_status_workspace, item.hostLabel, baseDetail)
    } else {
        baseDetail
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .offset(z = liftDp.dp)
            .clip(RoundedCornerShape(18.dp))
            .spatialHoverEffect()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(color.r, color.g, color.b)))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = PicoTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                style = PicoTheme.typography.labelSmall,
                color = PicoTheme.colorScheme.labelPrimary,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
