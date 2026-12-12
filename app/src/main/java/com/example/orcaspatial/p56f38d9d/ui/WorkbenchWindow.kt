package com.example.orcaspatial.p56f38d9d.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.AttentionAction
import com.example.orcaspatial.p56f38d9d.core.AttentionCue
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.BridgeMessage
import com.example.orcaspatial.p56f38d9d.core.BridgeProtocol
import com.example.orcaspatial.p56f38d9d.core.FilePickerTypes
import com.example.orcaspatial.p56f38d9d.core.HostTab
import com.example.orcaspatial.p56f38d9d.core.HostTabState
import com.example.orcaspatial.p56f38d9d.core.HostTabs
import com.example.orcaspatial.p56f38d9d.core.NavigationPolicy
import com.example.orcaspatial.p56f38d9d.core.NudgeTargets
import com.example.orcaspatial.p56f38d9d.core.OpenHostOutcome
import com.example.orcaspatial.p56f38d9d.core.PairingInterpretation
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.core.WorkbenchTarget
import com.example.orcaspatial.p56f38d9d.data.AgentHub
import com.example.orcaspatial.p56f38d9d.data.HostStatus
import com.example.orcaspatial.p56f38d9d.data.LaunchLinks
import com.example.orcaspatial.p56f38d9d.data.OpenResult
import com.example.orcaspatial.p56f38d9d.data.ServerStore
import com.example.orcaspatial.p56f38d9d.data.WorkbenchCommand
import com.example.orcaspatial.p56f38d9d.data.WorkbenchPresence
import com.example.orcaspatial.p56f38d9d.data.forClient
import com.example.orcaspatial.p56f38d9d.web.PageState
import com.example.orcaspatial.p56f38d9d.web.WorkbenchWebView
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.Divider
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.NumberBadge
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowOutsideUp
import com.pico.spatial.ui.design.icons.outlined.Minus
import com.pico.spatial.ui.design.icons.outlined.Plus
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.LocalSnackbarHostState
import com.pico.spatial.ui.design.windows.SnackbarDuration
import com.pico.spatial.ui.design.windows.SnackbarHostState
import com.pico.spatial.ui.design.windows.SnackbarResult
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.tooltip
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.SpatialSoundEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** IDs of the spatial containers declared in Main.kt. */
object Containers {
    /** Matches `pico.spatial.windowcontainer.id` of the launcher Activity in the manifest. */
    const val WORKBENCH_PRIMARY = "OrcaWorkbench"
    const val WORKBENCH_EXTRA = "OrcaWorkbenchExtra"
    const val AGENT_ORBIT = "OrcaAgentOrbit"
    const val ORBIT_TAG = "orbit"
    /** Bundle key for [WORKBENCH_EXTRA]: home URL of the opener's server, never a pairing link. */
    const val EXTRA_HOME_URL = "orca.homeUrl"
}

/**
 * Content of a Workbench window: keeps one or more remote Orca hosts open simultaneously as live
 * tabs (preserving every WebView and bridge in the background), plus an on-demand Hosts Manager
 * overlay to add, switch, pop out or disconnect remote hosts without replacing existing ones.
 *
 * [isPrimary] marks the launcher window; it consumes deep links, restores open multi-host sessions,
 * and owns non-spatial sound cues. [openHomeUrl] is the server of the Workbench that opened this
 * one with "New window", if any.
 */
@Composable
fun WorkbenchWindow(isPrimary: Boolean, openHomeUrl: String? = null) {
    val context = LocalContext.current
    val store = remember { ServerStore(context) }
    var recent by remember { mutableStateOf(store.recent()) }
    var tabState by remember {
        mutableStateOf(initialTabState(store, isPrimary, openHomeUrl))
    }
    var showHostsManager by remember { mutableStateOf(tabState.isEmpty) }
    var nextTabNumber by remember { mutableIntStateOf(tabState.tabs.size + 1) }

    val navigator = LocalSpatialNavigator.current
    val notices = rememberNotices()
    val openOrbit = { navigator.openWindowContainer(Containers.AGENT_ORBIT, tag = Containers.ORBIT_TAG) }
    val orbitWindows by AgentHub.orbitOpen.collectAsState()
    val waiting by AgentHub.attention.collectAsState()
    val hostStatuses by AgentHub.hostStatuses.collectAsState()
    val windowId = remember { "wb-" + UUID.randomUUID() }

    fun persistOpenHosts(state: HostTabState) {
        if (!isPrimary) return
        val pairedHomes = store.recent().mapTo(HashSet()) { it.homeUrl }
        val openPaired = state.tabs.map { it.homeUrl }.filter { it in pairedHomes }
        val activePaired = state.active?.homeUrl?.takeIf { it in pairedHomes }
        store.saveOpenHomes(openPaired, activePaired)
    }

    fun openHost(requested: WorkbenchTarget, customName: String? = null): Boolean {
        val target = requested.forClient()
        val knownName = customName ?: store.nameFor(target.homeUrl)
        return when (val outcome = HostTabs.openOrActivate(tabState, target, knownName) { "host-${nextTabNumber++}" }) {
            is OpenHostOutcome.Opened -> {
                tabState = outcome.state
                showHostsManager = false
                persistOpenHosts(outcome.state)
                true
            }
            OpenHostOutcome.LimitReached -> {
                notices.show(R.string.hosts_limit_reached, arg = HostTabs.MAX_TABS)
                false
            }
        }
    }

    fun openInExtraWindow(homeUrl: String?) {
        val data = Bundle()
        // Plain home URL only, never a pairing link.
        homeUrl?.takeIf(ServerStore::isSafeHomeUrl)?.let { data.putString(Containers.EXTRA_HOME_URL, it) }
        navigator.openWindowContainer(Containers.WORKBENCH_EXTRA, "wb-" + UUID.randomUUID(), data)
    }

    // Tell the hub where this window is and which hosts it keeps alive, so reminders and "open"
    // requests reach the right window and switch to the right host tab.
    val containerState = LocalSpatialContainerStateManager.current
    val sighted by containerState.isSighted
    val focused by containerState.isFocused
    val openOrigins = tabState.openOrigins
    val activeTab = tabState.active
    val activeOrigin = if (showHostsManager) null else activeTab?.origin
    LaunchedEffect(windowId, sighted, focused, activeOrigin, openOrigins) {
        AgentHub.updateWorkbench(
            windowId,
            WorkbenchPresence(
                primary = isPrimary,
                connected = openOrigins.isNotEmpty(),
                sighted = sighted,
                focused = focused,
                origin = activeOrigin,
                openOrigins = openOrigins,
            ),
        )
    }
    DisposableEffect(windowId) { onDispose { AgentHub.removeWorkbench(windowId) } }

    // Switch to the requested host tab (and close Hosts Manager) whenever an agent on one of this
    // window's hosts is opened from the rail, a reminder or the Agent Orbit.
    LaunchedEffect(windowId) {
        AgentHub.focus.collect { request ->
            if (request.windowId == windowId || (request.windowId == null && isPrimary)) {
                request.hostOrigin?.let { targetOrigin ->
                    val switched = HostTabs.activateOrigin(tabState, targetOrigin)
                    if (switched != tabState) {
                        tabState = switched
                        persistOpenHosts(switched)
                    }
                }
                showHostsManager = false
            }
        }
    }

    // Refresh saved servers whenever the Hosts Manager opens (another window may have paired one).
    LaunchedEffect(showHostsManager) {
        if (showHostsManager) recent = store.recent()
    }

    // Confirmation dialog when the user submits another host's pairing link inside Orca Web's UI.
    var proposedFromPage by remember { mutableStateOf<BridgeMessage.AddHost?>(null) }
    proposedFromPage?.let { candidate ->
        ConfirmAddHostDialog(
            origin = candidate.target.origin,
            name = candidate.name,
            onConfirm = {
                openHost(candidate.target, candidate.name)
                proposedFromPage = null
            },
            onCancel = { proposedFromPage = null },
        )
    }

    if (isPrimary) {
        // Links from other apps never connect silently: the user confirms the origin first.
        var proposed by remember { mutableStateOf<WorkbenchTarget?>(null) }
        val pendingLink by LaunchLinks.pending.collectAsState()
        LaunchedEffect(pendingLink) {
            val link = pendingLink ?: return@LaunchedEffect
            LaunchLinks.consume(link)
            (PairingLinks.interpret(link) as? PairingInterpretation.Target)?.let { proposed = it.target }
        }
        proposed?.let { candidate ->
            val addsAlongside = tabState.tabs.isNotEmpty() && candidate.origin !in tabState.openOrigins
            ConfirmLinkDialog(
                origin = candidate.origin,
                addsAlongside = addsAlongside,
                onOpen = {
                    openHost(candidate)
                    proposed = null
                },
                onCancel = { proposed = null },
            )
        }
        AttentionSoundCues()
    }

    val openFromHere: (AttentionItem) -> Unit = { item ->
        if (AgentHub.open(item.agentId, fromWindow = windowId) == OpenResult.SHOWN_IN_ORBIT && orbitWindows == 0) openOrbit()
    }
    AttentionNudges(windowId = windowId, isPrimary = isPrimary, onOpen = openFromHere)

    val showingManager = showHostsManager || tabState.isEmpty
    Column(Modifier.fillMaxSize()) {
        if (tabState.tabs.size > 1 && !showingManager) {
            HostTabBar(
                tabs = tabState.tabs,
                activeTabId = activeTab?.id,
                hostStatuses = hostStatuses,
                onSelect = { id ->
                    val next = HostTabs.activate(tabState, id)
                    tabState = next
                    persistOpenHosts(next)
                },
                onClose = { id ->
                    val next = HostTabs.close(tabState, id)
                    tabState = next
                    if (next.isEmpty) showHostsManager = true
                    persistOpenHosts(next)
                },
                onAddHost = {
                    recent = store.recent()
                    showHostsManager = true
                },
                onPopOutActive = { openInExtraWindow(activeTab?.homeUrl) },
            )
            Divider()
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Keep every open host tab's WebView alive so switching is instant and all hosts feed
            // AgentHub / Agent Orbit simultaneously. Inactive WebViews stay INVISIBLE (retaining
            // viewport size for terminals while taking no pointer, focus or a11y events).
            tabState.tabs.forEach { tab ->
                key(tab.id) {
                    val isActiveTab = !showingManager && tab.id == activeTab?.id
                    OrcaWebWorkbench(
                        tab = tab,
                        isActive = isActiveTab,
                        windowId = windowId,
                        isPrimary = isPrimary,
                        onPaired = { pairedConnection, homeUrl ->
                            // Only servers the user actually paired with are remembered and reopened.
                            val latestName = tabState.tabs.firstOrNull { it.id == tab.id }?.customName
                            store.remember(homeUrl, name = latestName)
                            recent = store.recent()
                            // Drop the long-lived pairing credential once Orca Web has paired.
                            val next = HostTabs.onPaired(tabState, tab.id, pairedConnection)
                            tabState = next
                            persistOpenHosts(next)
                        },
                        onAddHostFromPage = { request ->
                            proposedFromPage = request
                        },
                        onManageHosts = {
                            recent = store.recent()
                            showHostsManager = true
                        },
                        onCloseHost = {
                            val next = HostTabs.close(tabState, tab.id)
                            tabState = next
                            if (next.isEmpty) showHostsManager = true
                            persistOpenHosts(next)
                        },
                    )
                }
            }

            if (showingManager) {
                ConnectPage(
                    recent = recent,
                    openTabs = tabState.tabs,
                    activeTabId = activeTab?.id,
                    hostStatuses = hostStatuses,
                    onConnect = { target, name -> openHost(target, name) },
                    onSelectTab = { id ->
                        val next = HostTabs.activate(tabState, id)
                        tabState = next
                        showHostsManager = false
                        persistOpenHosts(next)
                    },
                    onCloseTab = { id ->
                        val next = HostTabs.close(tabState, id)
                        tabState = next
                        if (next.isEmpty) showHostsManager = true
                        persistOpenHosts(next)
                    },
                    onOpenInNewWindow = { homeUrl -> openInExtraWindow(homeUrl) },
                    onBack = if (tabState.tabs.isNotEmpty()) {
                        { showHostsManager = false }
                    } else null,
                    onForget = { server ->
                        store.forget(server.homeUrl)
                        recent = store.recent()
                    },
                    onPreviewSamples = {
                        AgentHub.setDemo(true)
                        openOrbit()
                    },
                )
            }
        }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // A newly created snooze must not count from the previous 15 s display tick.
    LaunchedEffect(waiting) { now = System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = System.currentTimeMillis()
        }
    }
    var requestsOpen by remember { mutableStateOf(false) }
    if (requestsOpen) {
        WorkbenchRequests(waiting, now, openFromHere, onDismiss = { requestsOpen = false })
    }
    LaunchedEffect(windowId) {
        AgentHub.clearFailures.collect {
            if (!AgentHub.canShowOrbitNotice && AgentHub.preferredWorkbench(false) == windowId) {
                notices.show(R.string.orbit_clear_failed)
            }
        }
    }
    NeedsYouRail(items = waiting, now = now, onOpen = openFromHere, onShowAll = { requestsOpen = true })

    WorkbenchToolbar(
        connected = tabState.tabs.isNotEmpty(),
        hostsManagerOpen = showingManager && tabState.tabs.isNotEmpty(),
        orbitOpen = orbitWindows > 0,
        onShowRequests = { requestsOpen = true },
        onOrbitOpenChange = { open ->
            if (open) openOrbit() else navigator.closeWindowContainer(Containers.AGENT_ORBIT, Containers.ORBIT_TAG)
        },
        onNewWindow = { openInExtraWindow(activeTab?.homeUrl) },
        onReload = { tabState = HostTabs.reloadActive(tabState) },
        onToggleHostsManager = {
            if (!showHostsManager) recent = store.recent()
            showHostsManager = !showHostsManager
        },
    )
}

private fun initialTabState(store: ServerStore, isPrimary: Boolean, openHomeUrl: String?): HostTabState {
    val savedByUrl = store.recent().associateBy { it.homeUrl }
    if (!isPrimary) {
        val target = openHomeUrl?.let(PairingLinks::homeTarget)
            ?: store.lastUsed()?.let { PairingLinks.homeTarget(it.homeUrl) }
            ?: return HostTabState()
        return HostTabs.initial(listOf(target to savedByUrl[target.homeUrl]?.name))
    }
    val open = store.openHomes()
    val restored = open.homeUrls.mapNotNull { url ->
        PairingLinks.homeTarget(url)?.let { it to savedByUrl[url]?.name }
    }
    val last = store.lastUsed()?.let { server -> PairingLinks.homeTarget(server.homeUrl)?.let { it to server.name } }
    return HostTabs.restore(restored.takeIf { store.hasSavedOpenHomes() }, open.activeHomeUrl, last)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HostTabBar(
    tabs: List<HostTab>,
    activeTabId: String?,
    hostStatuses: Map<String, HostStatus>,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onAddHost: () -> Unit,
    onPopOutActive: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEach { tab ->
                val selected = tab.id == activeTabId
                val bringIntoView = remember(tab.id) { BringIntoViewRequester() }
                LaunchedEffect(tab.id, selected) { if (selected) bringIntoView.bringIntoView() }
                val status = hostStatuses[tab.origin]
                val dotColor = hostDotColor(status)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected) PicoTheme.colorScheme.fillPrimary else PicoTheme.colorScheme.fillTertiary)
                        .spatialHoverEffect()
                        .bringIntoViewRequester(bringIntoView)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab.id) })
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                    Text(
                        text = tab.label,
                        style = PicoTheme.typography.labelMedium,
                        color = if (selected) PicoTheme.colorScheme.labelPrimaryLight else PicoTheme.colorScheme.labelPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp),
                    )
                    if ((status?.needsYouCount ?: 0) > 0) {
                        NumberBadge(number = status!!.needsYouCount)
                    }
                    val closeLabel = stringResource(R.string.hosts_close_tab, tab.label)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .spatialHoverEffect()
                            .clickable(role = Role.Button, onClick = { onClose(tab.id) })
                            .semantics { contentDescription = closeLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = PicoIcons.Outlined.Minus,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (selected) PicoTheme.colorScheme.labelPrimaryLight else PicoTheme.colorScheme.labelPrimary,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(4.dp))
        val addLabel = stringResource(R.string.hosts_add_tab)
        IconButton(onClick = onAddHost, modifier = Modifier.tooltip(text = addLabel)) {
            Icon(imageVector = PicoIcons.Outlined.Plus, contentDescription = addLabel, modifier = Modifier.size(20.dp))
        }
        val popOutLabel = stringResource(R.string.hosts_pop_out)
        IconButton(onClick = onPopOutActive, modifier = Modifier.tooltip(text = popOutLabel)) {
            Icon(imageVector = PicoIcons.Outlined.ArrowOutsideUp, contentDescription = popOutLabel, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ConfirmLinkDialog(origin: String, addsAlongside: Boolean, onOpen: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(stringResource(if (addsAlongside) R.string.link_confirm_add_title else R.string.link_confirm_title))
        },
        content = {
            Text(
                stringResource(if (addsAlongside) R.string.link_confirm_add_body else R.string.link_confirm_body, origin),
                style = PicoTheme.typography.bodyMediumMultiline,
                textAlign = TextAlign.Center,
            )
        },
        buttons = {
            Button(onClick = onCancel, size = ButtonDefaults.Regular) { Text(stringResource(R.string.link_confirm_cancel)) }
            Button(onClick = onOpen, size = ButtonDefaults.Regular) {
                Text(stringResource(if (addsAlongside) R.string.page_add_host_confirm else R.string.link_confirm_open))
            }
        },
    )
}

@Composable
private fun ConfirmAddHostDialog(origin: String, name: String?, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val body = if (!name.isNullOrBlank()) {
        stringResource(R.string.page_add_host_body_named, name, origin)
    } else {
        stringResource(R.string.page_add_host_body, origin)
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.page_add_host_title)) },
        content = {
            Text(
                body,
                style = PicoTheme.typography.bodyMediumMultiline,
                textAlign = TextAlign.Center,
            )
        },
        buttons = {
            Button(onClick = onCancel, size = ButtonDefaults.Regular) { Text(stringResource(R.string.link_confirm_cancel)) }
            Button(onClick = onConfirm, size = ButtonDefaults.Regular) { Text(stringResource(R.string.page_add_host_confirm)) }
        },
    )
}

@Composable
private fun OrcaWebWorkbench(
    tab: HostTab,
    isActive: Boolean,
    windowId: String,
    isPrimary: Boolean,
    onPaired: (connection: Int, homeUrl: String) -> Unit,
    onAddHostFromPage: (BridgeMessage.AddHost) -> Unit,
    onManageHosts: () -> Unit,
    onCloseHost: () -> Unit,
) {
    val target = tab.target
    val connection = tab.connection
    val reloadRequests = tab.reloadCount
    val context = LocalContext.current
    var generation by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<PageState>(PageState.Idle) }
    var everReady by remember { mutableStateOf(false) }
    val onPairedState = rememberUpdatedState(onPaired)
    val onAddHostFromPageState = rememberUpdatedState(onAddHostFromPage)
    // Read when a WebView loads; effects hold this state rather than the link itself, and once
    // paired it no longer carries the link, so a retry or crash recovery loads the home URL.
    val currentTarget = rememberUpdatedState(target)
    val bridgeScript = remember { context.assets.open("orca-bridge.js").bufferedReader().use { it.readText() } }
    val notices = rememberUpdatedState(rememberNotices())

    // Keep AgentHub's display label for this origin in sync if the tab has a custom name.
    LaunchedEffect(target.origin, tab.label) {
        AgentHub.updateHostLabel(target.origin, tab.label)
    }

    // A new WebView per connection (a new pairing link for the same server must load too) and per
    // retry or crash recovery; never reuse a dead renderer. Dropping the pairing link once paired
    // keeps the connection, so it neither recreates the WebView nor reloads the page.
    key(connection, generation) {
        val fileChooser = rememberFileChooser()
        DisposableEffect(isActive) {
            if (!isActive) fileChooser.cancelPending()
            onDispose { fileChooser.cancelPending() }
        }
        // Each WebView is its own status source; AgentHub aggregates all distinct origins.
        val sourceId = remember { "src-" + UUID.randomUUID() }
        val origin = target.origin
        val homeUrl = target.homeUrl
        val carriesPairing = target.carriesPairing
        val controller = remember {
            WorkbenchWebView(
                context = context,
                origin = origin,
                bridgeScript = bridgeScript,
                listener = object : WorkbenchWebView.Listener {
                    override fun onPageState(state: PageState) {
                        page = state
                        when {
                            state is PageState.Ready && state.url.startsWith(homeUrl) -> {
                                everReady = true
                                AgentHub.onWorkbenchLoaded(origin)
                            }
                            // A dead or failed page feeds nothing: never keep showing its last state as live.
                            state is PageState.Failed || state == PageState.Crashed -> {
                                fileChooser.cancelPending()
                                AgentHub.releaseSource(sourceId)
                            }
                        }
                    }

                    override fun onBridgeMessage(message: String, sourceOrigin: String, isMainFrame: Boolean) {
                        if (!isMainFrame || NavigationPolicy.originOf(sourceOrigin) != origin) return
                        val parsed = BridgeProtocol.parse(message, System.currentTimeMillis()) ?: return
                        when (parsed) {
                            BridgeMessage.Hello -> onPairedState.value(connection, homeUrl)
                            is BridgeMessage.AddHost -> {
                                if (parsed.target.origin != origin) onAddHostFromPageState.value(parsed)
                                return
                            }
                            else -> Unit
                        }
                        AgentHub.onBridgeMessage(sourceId, parsed)
                    }

                    override fun onShowFileChooser(
                        callback: ValueCallback<Array<Uri>>,
                        params: WebChromeClient.FileChooserParams,
                    ): Boolean = fileChooser.open(callback, params)

                    override fun onUnsupportedDownload() = notices.value.show(R.string.workbench_download_unsupported)
                },
            )
        }
        DisposableEffect(controller) {
            // Before the page loads: "open" requests reach this window and host statuses track this origin.
            AgentHub.registerSource(sourceId, origin, tab.label)
            everReady = false
            controller.load(currentTarget.value)
            onDispose {
                AgentHub.releaseSource(sourceId)
                AgentHub.unregisterSource(sourceId)
                controller.destroy()
            }
        }
        // Paired: the WebView forgets the pairing link as well (its reload falls back to the home URL).
        LaunchedEffect(controller, carriesPairing) {
            if (!carriesPairing) controller.forgetPairingLink()
        }
        // Only presses after this WebView was created: a new WebView loads fresh anyway.
        val reloadsBefore = remember { reloadRequests }
        LaunchedEffect(controller, reloadRequests) {
            if (reloadRequests != reloadsBefore) controller.reload()
        }
        LaunchedEffect(controller) {
            AgentHub.focus.collect { request ->
                val forWindow = request.windowId == windowId || (request.windowId == null && isPrimary)
                val forHost = request.hostOrigin == null || request.hostOrigin == origin
                if (forWindow && forHost) {
                    val worktree = JSONObject.quote(request.worktreeId)
                    controller.evaluate("!!(window.__orcaSpatial && window.__orcaSpatial.focusWorktree($worktree))") { result ->
                        // The outcome only: worktree ids stay out of the log.
                        val found = result == "true"
                        Log.i(WorkbenchWebView.TAG, "Focus in Workbench: " + if (found) "ok" else "not found")
                        if (!found) notices.value.show(R.string.workbench_focus_missing, R.string.workbench_focus_missing_hint)
                    }
                }
            }
        }
        LaunchedEffect(controller) {
            // Clear / mark read go to the page owning that agent's host; only pane keys cross.
            AgentHub.commands.collect { command ->
                if (command.sourceId != sourceId) return@collect
                val keys = JSONArray(command.paneKeys).toString()
                val script = when (command.action) {
                    WorkbenchCommand.Action.CLEAR ->
                        "window.__orcaSpatial && window.__orcaSpatial.clearAgents($keys, ${command.receipt})"
                    WorkbenchCommand.Action.MARK_READ ->
                        "window.__orcaSpatial && window.__orcaSpatial.markRead($keys, ${command.upToTimestamp.coerceAtLeast(0L)})"
                }
                if (command.action == WorkbenchCommand.Action.CLEAR) {
                    // A missing page bridge (e.g. a reload in progress) cannot send a reply.
                    controller.evaluate("!!($script)") { result ->
                        if (result != "true") {
                            AgentHub.onBridgeMessage(
                                sourceId,
                                BridgeMessage.Command("agentActivity.clear", false, "unavailable", command.receipt),
                            )
                        }
                    }
                } else {
                    controller.evaluate(script)
                }
            }
        }
        val broken = page is PageState.Failed || page == PageState.Crashed
        val showWebView = isActive && !broken
        AndroidView(
            factory = { controller.webView },
            // Keep background tabs laid out (INVISIBLE, not GONE) so terminals never reflow to 0x0,
            // while blocking focus, pointer events and accessibility until the tab is active.
            update = { view ->
                view.visibility = if (showWebView) View.VISIBLE else View.INVISIBLE
                view.isFocusable = showWebView
                view.isFocusableInTouchMode = showWebView
                view.importantForAccessibility = if (showWebView) {
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
                if (!showWebView && view.hasFocus()) view.clearFocus()
            },
            modifier = Modifier.fillMaxSize(),
        )
    }

    if (isActive) {
        when (page) {
            is PageState.Failed -> StatusOverlay(
                title = stringResource(R.string.workbench_failed_title),
                body = stringResource(R.string.workbench_failed_body, target.origin),
                onRetry = { generation++ },
                onManageHosts = onManageHosts,
                onCloseHost = onCloseHost,
            )
            PageState.Crashed -> StatusOverlay(
                title = stringResource(R.string.workbench_crashed_title),
                body = stringResource(R.string.workbench_crashed_body),
                onRetry = { generation++ },
                onManageHosts = onManageHosts,
                onCloseHost = onCloseHost,
            )
            is PageState.Loading -> if (!everReady) LoadingOverlay()
            else -> Unit
        }
    }
}

/** Short notices in this window's snackbar, from callbacks outside composition. */
private class Notices(
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    private val resources: Resources,
) {
    fun show(@StringRes message: Int, @StringRes description: Int? = null, arg: Any? = null) {
        scope.launch {
            val text = if (arg != null) resources.getString(message, arg) else resources.getString(message)
            snackbar.show(message = text, description = description?.let(resources::getString).orEmpty())
        }
    }
}

@Composable
private fun rememberNotices(): Notices {
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    return remember(snackbar, scope, resources) { Notices(snackbar, scope, resources) }
}


@Composable
private fun LoadingOverlay() {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(stringResource(R.string.workbench_loading), style = PicoTheme.typography.bodyLarge)
    }
}

@Composable
private fun StatusOverlay(
    title: String,
    body: String,
    onRetry: () -> Unit,
    onManageHosts: () -> Unit,
    onCloseHost: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 560.dp).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = PicoTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                body,
                style = PicoTheme.typography.bodyMediumMultiline,
                color = PicoTheme.colorScheme.labelSecondary,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onRetry, size = ButtonDefaults.Regular) { Text(stringResource(R.string.workbench_retry)) }
                Button(onClick = onManageHosts, size = ButtonDefaults.Regular) {
                    Text(stringResource(R.string.workbench_manage_hosts))
                }
                Button(onClick = onCloseHost, size = ButtonDefaults.Regular) {
                    Text(stringResource(R.string.workbench_close_host))
                }
            }
        }
    }
}

/**
 * Plays a system cue for attention chimes while no Agent Orbit window is open; an open orbit
 * plays its own positional cue at the agent's orb (or its core) instead, so the user never hears
 * both. Quiet mode is applied upstream: no chime is emitted at all.
 */
@Composable
private fun AttentionSoundCues() {
    val player = LocalAudioEffectPlayer.current
    LaunchedEffect(player) {
        AgentHub.actions.collect { action ->
            if (action !is AttentionAction.Chime || AgentHub.orbitOpen.value > 0) return@collect
            player.playSystem(
                when (action.cue) {
                    AttentionCue.NEEDS_YOU -> SpatialSoundEffect.StateOn
                    AttentionCue.FAILED -> SpatialSoundEffect.StateFailure
                    AttentionCue.FINISHED -> SpatialSoundEffect.StateSuccess
                },
            )
        }
    }
}

/**
 * Shows the attention ladder's one-off reminders ("X is waiting on you - View") in this window
 * when the hub picked it as the window the user is looking at. One reminder can stand for several
 * agents ("3 agents are waiting on you"); it gives the longest wait and "View" opens that agent.
 * Reminders about sample agents (preview mode) say so.
 */
@Composable
private fun AttentionNudges(windowId: String, isPrimary: Boolean, onOpen: (AttentionItem) -> Unit) {
    val snackbar = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val onOpenState = rememberUpdatedState(onOpen)
    LaunchedEffect(windowId, snackbar, resources) {
        AgentHub.nudges.collect { request ->
            if (request.windowId != windowId && !(request.windowId == null && isPrimary)) return@collect
            val nudge = request.nudge
            val message = if (nudge.count > 1) {
                resources.getString(R.string.nudge_message_many, nudge.count)
            } else {
                resources.getString(R.string.nudge_message, nudge.title)
            }
            val waitedDesc = resources.getString(
                R.string.nudge_description,
                waitedText(resources, nudge.since, System.currentTimeMillis()),
            )
            val snap = AgentHub.snapshot.value
            val hostLabel = if (!request.sample && snap.source == SnapshotSource.LIVE && snap.hostCount > 1) {
                AgentHub.attention.value.firstOrNull { it.agentId == nudge.agentId }?.hostLabel
            } else null
            val description = if (!hostLabel.isNullOrBlank()) {
                resources.getString(R.string.orbit_status_workspace, hostLabel, waitedDesc)
            } else {
                waitedDesc
            }
            launch {
                val result = snackbar.show(
                    message = if (request.sample) resources.getString(R.string.sample_label, message) else message,
                    description = description,
                    action = resources.getString(R.string.nudge_action),
                    duration = SnackbarDuration.custom(NUDGE_SHOW_MILLIS),
                )
                if (result == SnackbarResult.ActionPerformed) {
                    if ((AgentHub.snapshot.value.source == SnapshotSource.DEMO) == request.sample) {
                        NudgeTargets.resolve(nudge, AgentHub.attention.value)?.let { onOpenState.value(it) }
                    }
                }
            }
        }
    }
}

private const val NUDGE_SHOW_MILLIS = 8_000L

/** Bridges WebView `<input type=file>` to the system document picker. */
private class FileChooser(private val registry: ActivityResultRegistry?) {
    private var launcher: ActivityResultLauncher<Array<String>>? = null
    private var pending: ValueCallback<Array<Uri>>? = null

    private fun deliver(uris: List<Uri>) {
        val callback = pending
        pending = null
        launcher?.unregister()
        launcher = null
        callback?.onReceiveValue(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
    }

    fun open(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        val registry = registry ?: return false
        cancelPending()
        pending = callback
        val key = "orca-file-chooser-" + UUID.randomUUID()
        // A unique registration per request prevents an old picker result reaching a new input.
        try {
            launcher = if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                registry.register(key, ActivityResultContracts.OpenMultipleDocuments()) { deliver(it) }
            } else {
                registry.register(key, ActivityResultContracts.OpenDocument()) { deliver(listOfNotNull(it)) }
            }
            val types = FilePickerTypes.mimeTypes(params.acceptTypes.orEmpty().toList()) { extension ->
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            }
            launcher!!.launch(types.toTypedArray())
        } catch (_: RuntimeException) {
            cancelPending()
        }
        // We own the callback even on launch failure; WebView must not complete it again.
        return true
    }

    fun cancelPending() = deliver(emptyList())
}

private fun Context.resultRegistry(): ActivityResultRegistry? {
    var current: Context = this
    val visited = HashSet<Context>()
    while (visited.add(current)) {
        if (current is ActivityResultRegistryOwner) return current.activityResultRegistry
        current = (current as? ContextWrapper)?.baseContext ?: return null
    }
    return null
}

@Composable
private fun rememberFileChooser(): FileChooser {
    val context = LocalContext.current
    val registry = remember(context) { context.resultRegistry() }
    val chooser = remember(registry) { FileChooser(registry) }
    DisposableEffect(chooser) {
        onDispose { chooser.cancelPending() }
    }
    return chooser
}
