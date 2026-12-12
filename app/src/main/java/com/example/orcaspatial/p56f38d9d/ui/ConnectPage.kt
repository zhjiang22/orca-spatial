package com.example.orcaspatial.p56f38d9d.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.HostTab
import com.example.orcaspatial.p56f38d9d.core.PairingInterpretation
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import com.example.orcaspatial.p56f38d9d.core.WorkbenchTarget
import com.example.orcaspatial.p56f38d9d.data.HostStatus
import com.example.orcaspatial.p56f38d9d.data.LiveLinkState
import com.example.orcaspatial.p56f38d9d.data.SavedServer
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Divider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.NumberBadge
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Computer
import com.pico.spatial.ui.design.icons.outlined.Planet

/**
 * First-run connect page and multi-host manager for a Workbench window.
 *
 * When one or more hosts are already open, adding another host opens it alongside them instead of
 * replacing the current session. Pairing itself stays Orca Web's job; credentials are never stored.
 */
@Composable
fun ConnectPage(
    recent: List<SavedServer>,
    onConnect: (WorkbenchTarget, String?) -> Boolean,
    onForget: (SavedServer) -> Unit,
    onPreviewSamples: () -> Unit,
    modifier: Modifier = Modifier,
    openTabs: List<HostTab> = emptyList(),
    activeTabId: String? = null,
    hostStatuses: Map<String, HostStatus> = emptyMap(),
    onSelectTab: (String) -> Unit = {},
    onCloseTab: (String) -> Unit = {},
    onOpenInNewWindow: (String) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    // Not rememberSaveable: a pasted pairing link (a long-lived device token) must not end up in
    // the saved instance state.
    var input by remember { mutableStateOf("") }
    var hostName by remember { mutableStateOf("") }
    var showName by remember { mutableStateOf(false) }
    var showCli by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<PairingInterpretation.Reason?>(null) }

    val managing = openTabs.isNotEmpty()

    fun submit() {
        when (val result = PairingLinks.interpret(input)) {
            is PairingInterpretation.Target -> {
                val label = hostName.trim().takeIf { it.isNotEmpty() }
                error = null
                if (onConnect(result.target, label)) {
                    input = ""
                    hostName = ""
                }
            }
            is PairingInterpretation.Rejected -> error = result.reason
        }
    }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 48.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(if (managing) R.string.hosts_manage_title else R.string.connect_title),
                        style = PicoTheme.typography.displaySmall,
                    )
                    Text(
                        stringResource(if (managing) R.string.hosts_manage_subtitle else R.string.connect_subtitle),
                        style = PicoTheme.typography.bodyLargeMultiline,
                        color = PicoTheme.colorScheme.labelSecondary,
                    )
                }
                if (managing && onBack != null) {
                    Spacer(Modifier.width(16.dp))
                    Button(onClick = onBack, size = ButtonDefaults.Regular) {
                        Text(stringResource(R.string.hosts_back_to_workbench))
                    }
                }
            }

            if (managing) {
                Divider()
                Text(stringResource(R.string.hosts_open_title), style = PicoTheme.typography.titleMedium)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    openTabs.forEach { tab ->
                        OpenHostRow(
                            tab = tab,
                            active = tab.id == activeTabId,
                            status = hostStatuses[tab.origin],
                            onSwitch = { onSelectTab(tab.id) },
                            onOpenNewWindow = { onOpenInNewWindow(tab.homeUrl) },
                            onDisconnect = { onCloseTab(tab.id) },
                        )
                    }
                }
                Divider()
                Text(stringResource(R.string.hosts_add_title), style = PicoTheme.typography.titleMedium)
            } else {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.connect_steps_title), style = PicoTheme.typography.titleMedium)
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepText("1", stringResource(R.string.connect_step_desktop))
                StepText("2", stringResource(R.string.connect_step_paste))
            }

            val namePlaceholder = stringResource(R.string.hosts_name_placeholder)
            val fieldDescription = stringResource(R.string.connect_field_placeholder)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextField(
                        value = input,
                        onValueChange = {
                            input = it
                            error = null
                        },
                        modifier = Modifier.weight(1f).semantics { contentDescription = fieldDescription },
                        placeholder = { Text(fieldDescription) },
                        isError = error != null,
                        supportingText = error?.let { reason -> { Text(errorText(reason)) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submit() }),
                    )
                    Button(onClick = { submit() }, size = ButtonDefaults.Regular) {
                        Text(stringResource(if (managing) R.string.hosts_add_button else R.string.connect_button))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton(if (!showName && hostName.isNotBlank()) hostName.take(24) else namePlaceholder) { showName = !showName }
                SecondaryButton(stringResource(R.string.connect_cli_option)) { showCli = !showCli }
            }
            if (showCli) Text(stringResource(R.string.connect_step_cli), style = PicoTheme.typography.bodyMediumMultiline)
            if (showName) {
                TextField(
                    value = hostName,
                    onValueChange = { hostName = it },
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = namePlaceholder },
                    placeholder = { Text(namePlaceholder) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                )
            }

            Text(
                stringResource(R.string.connect_security_note),
                style = PicoTheme.typography.bodySmall,
                color = PicoTheme.colorScheme.labelTertiary,
            )

            val openOrigins = remember(openTabs) { openTabs.mapTo(HashSet()) { it.origin } }
            val unopenedRecent = remember(recent, openOrigins) {
                recent.filter { it.origin == null || it.origin !in openOrigins }
            }
            if (unopenedRecent.isNotEmpty()) {
                Divider()
                Text(stringResource(R.string.connect_recent_title), style = PicoTheme.typography.titleMedium)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    unopenedRecent.forEach { server ->
                        RecentServerRow(
                            server = server,
                            status = server.origin?.let { hostStatuses[it] },
                            onOpen = {
                                when (val result = PairingLinks.interpret(server.homeUrl)) {
                                    is PairingInterpretation.Target -> onConnect(result.target, server.name)
                                    is PairingInterpretation.Rejected -> error = result.reason
                                }
                            },
                            onOpenNewWindow = { onOpenInNewWindow(server.homeUrl) },
                            onForget = { onForget(server) },
                        )
                    }
                }
            }

            Divider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.connect_preview_title),
                    style = PicoTheme.typography.bodyMedium,
                    color = PicoTheme.colorScheme.labelSecondary,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onPreviewSamples,
                    size = ButtonDefaults.Regular,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PicoTheme.colorScheme.fillSecondary,
                        contentColor = PicoTheme.colorScheme.labelPrimary,
                    ),
                    leadingIcon = { Icon(PicoIcons.Outlined.Planet, contentDescription = null, modifier = Modifier.size(20.dp)) },
                ) {
                    Text(stringResource(R.string.connect_preview_button))
                }
            }
        }
    }
}

@Composable
private fun StepText(number: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(number, style = PicoTheme.typography.titleSmall, color = PicoTheme.colorScheme.interaction, modifier = Modifier.width(20.dp))
        Text(text, style = PicoTheme.typography.bodyMediumMultiline, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun OpenHostRow(
    tab: HostTab,
    active: Boolean,
    status: HostStatus?,
    onSwitch: () -> Unit,
    onOpenNewWindow: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val dotColor = hostDotColor(status)
    val detail = buildHostSubtitle(
        address = tab.target.homeUrl.removePrefix("http://").removePrefix("https://").removeSuffix("/web-index.html"),
        customName = tab.customName,
        status = status,
        active = active,
    )
    ListItem(
        modifier = Modifier.clickable(onClick = onSwitch),
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tab.label)
                if ((status?.needsYouCount ?: 0) > 0) NumberBadge(number = status!!.needsYouCount)
            }
        },
        supportingContent = { Text(detail) },
        leadingContent = {
            Box(Modifier.size(12.dp).clip(CircleShape).background(dotColor))
        },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onOpenNewWindow, size = ButtonDefaults.Small) {
                    Text(stringResource(R.string.hosts_open_in_window))
                }
                Spacer(Modifier.width(16.dp))
                Button(onClick = onDisconnect, size = ButtonDefaults.Small) {
                    Text(stringResource(R.string.hosts_disconnect))
                }
            }
        },
    )
}

@Composable
private fun RecentServerRow(
    server: SavedServer,
    status: HostStatus?,
    onOpen: () -> Unit,
    onOpenNewWindow: () -> Unit,
    onForget: () -> Unit,
) {
    val subtitle = buildHostSubtitle(
        address = server.addressLabel,
        customName = server.name,
        status = status,
        active = false,
    )
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(server.label)
                if ((status?.needsYouCount ?: 0) > 0) NumberBadge(number = status!!.needsYouCount)
            }
        },
        supportingContent = if (subtitle.isNotEmpty()) {
            { Text(subtitle) }
        } else null,
        leadingContent = {
            if (status != null) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(hostDotColor(status)))
            } else {
                Icon(PicoIcons.Outlined.Computer, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        },
        trailingContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onOpenNewWindow, size = ButtonDefaults.Small) {
                    Text(stringResource(R.string.hosts_open_in_window))
                }
                Button(onClick = onForget, size = ButtonDefaults.Small) {
                    Text(stringResource(R.string.connect_recent_forget))
                }
            }
        },
    )
}

@Composable
internal fun hostDotColor(status: HostStatus?): Color = when {
    status == null -> PicoTheme.colorScheme.labelTertiary
    status.link is LiveLinkState.Degraded -> PicoTheme.colorScheme.alert
    status.needsYouCount > 0 -> PicoTheme.colorScheme.alert
    status.link is LiveLinkState.Live -> PicoTheme.colorScheme.passable
    else -> PicoTheme.colorScheme.labelTertiary
}

@Composable
private fun buildHostSubtitle(address: String, customName: String?, status: HostStatus?, active: Boolean): String {
    val parts = mutableListOf<String>()
    if (!customName.isNullOrBlank()) parts += address
    if (active) parts += stringResource(R.string.hosts_active_badge)
    if (status != null) {
        parts += when (val link = status.link) {
            is LiveLinkState.Live -> if (status.needsYouCount > 0) {
                stringResource(R.string.toolbar_needs_you, status.needsYouCount)
            } else {
                stringResource(R.string.toolbar_link_live, link.agentCount)
            }
            is LiveLinkState.Degraded -> stringResource(R.string.toolbar_link_degraded)
            LiveLinkState.AwaitingPairing -> stringResource(R.string.toolbar_link_pairing)
            LiveLinkState.Offline -> stringResource(R.string.toolbar_link_offline)
        }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun errorText(reason: PairingInterpretation.Reason): String = stringResource(
    when (reason) {
        PairingInterpretation.Reason.EMPTY -> R.string.connect_error_empty
        PairingInterpretation.Reason.TOO_LONG -> R.string.connect_error_too_long
        PairingInterpretation.Reason.MOBILE_SCOPE -> R.string.connect_error_mobile
        PairingInterpretation.Reason.NO_ENDPOINT -> R.string.connect_error_no_endpoint
        PairingInterpretation.Reason.MALFORMED -> R.string.connect_error_malformed
    },
)
