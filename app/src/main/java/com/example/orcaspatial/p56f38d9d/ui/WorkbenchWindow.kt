package com.example.orcaspatial.p56f38d9d.ui

import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.orcaspatial.p56f38d9d.R
import com.example.orcaspatial.p56f38d9d.core.AttentionAction
import com.example.orcaspatial.p56f38d9d.core.AttentionCue
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.BridgeMessage
import com.example.orcaspatial.p56f38d9d.core.BridgeProtocol
import com.example.orcaspatial.p56f38d9d.core.FilePickerTypes
import com.example.orcaspatial.p56f38d9d.core.PairingInterpretation
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import com.example.orcaspatial.p56f38d9d.core.WorkbenchTarget
import com.example.orcaspatial.p56f38d9d.data.AgentHub
import com.example.orcaspatial.p56f38d9d.data.LaunchLinks
import com.example.orcaspatial.p56f38d9d.data.OpenResult
import com.example.orcaspatial.p56f38d9d.data.ServerStore
import com.example.orcaspatial.p56f38d9d.data.WorkbenchCommand
import com.example.orcaspatial.p56f38d9d.data.WorkbenchPresence
import com.example.orcaspatial.p56f38d9d.web.PageState
import com.example.orcaspatial.p56f38d9d.web.WorkbenchWebView
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.LocalSnackbarHostState
import com.pico.spatial.ui.design.windows.SnackbarDuration
import com.pico.spatial.ui.design.windows.SnackbarHostState
import com.pico.spatial.ui.design.windows.SnackbarResult
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.SpatialSoundEffect
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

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
 * Content of a Workbench window: the connect page until a server is chosen, then Orca Web.
 * [isPrimary] marks the launcher window; it consumes deep links and owns non-spatial sound cues.
 * [openHomeUrl] is the server of the Workbench that opened this one with "New window", if any.
 */
@Composable
fun WorkbenchWindow(isPrimary: Boolean, openHomeUrl: String? = null) {
    val context = LocalContext.current
    val store = remember { ServerStore(context) }
    var recent by remember { mutableStateOf(store.recent()) }
    var target by remember {
        // The opener's server, else the last one paired: home URLs only, validated like stored ones.
        mutableStateOf(
            openHomeUrl?.let(PairingLinks::homeTarget) ?: store.lastUsed()?.let { PairingLinks.homeTarget(it.homeUrl) },
        )
    }
    // Bumped for every server or link the user picks, so each one loads afresh (even the same link
    // again). Dropping the pairing link once paired keeps it: the WebView and the page stay.
    var connection by remember { mutableIntStateOf(0) }
    val connect: (WorkbenchTarget?) -> Unit = { next ->
        target = next
        connection++
    }
    val navigator = LocalSpatialNavigator.current
    val openOrbit = { navigator.openWindowContainer(Containers.AGENT_ORBIT, tag = Containers.ORBIT_TAG) }
    val orbitWindows by AgentHub.orbitOpen.collectAsState()
    val waiting by AgentHub.attention.collectAsState()
    val windowId = remember { "wb-" + UUID.randomUUID() }

    // Tell the hub where this window is, so reminders and "open" requests reach the one in use.
    val containerState = LocalSpatialContainerStateManager.current
    val sighted by containerState.isSighted
    val focused by containerState.isFocused
    val connected = target != null
    // The server too: "open" requests go only to a window showing the agent's server.
    val origin = target?.origin
    LaunchedEffect(windowId, sighted, focused, origin) {
        AgentHub.updateWorkbench(windowId, WorkbenchPresence(isPrimary, origin != null, sighted, focused, origin))
    }
    DisposableEffect(windowId) { onDispose { AgentHub.removeWorkbench(windowId) } }

    if (isPrimary) {
        // Links from other apps never switch servers silently: the user confirms the origin first.
        var proposed by remember { mutableStateOf<WorkbenchTarget?>(null) }
        val pendingLink by LaunchLinks.pending.collectAsState()
        LaunchedEffect(pendingLink) {
            val link = pendingLink ?: return@LaunchedEffect
            LaunchLinks.consume(link)
            (PairingLinks.interpret(link) as? PairingInterpretation.Target)?.let { proposed = it.target }
        }
        proposed?.let { candidate ->
            ConfirmLinkDialog(
                origin = candidate.origin,
                onOpen = {
                    connect(candidate)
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

    var reloadRequests by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        val current = target
        if (current == null) {
            ConnectPage(
                recent = recent,
                onConnect = connect,
                onForget = {
                    store.forget(it.homeUrl)
                    recent = store.recent()
                },
                onPreviewSamples = {
                    AgentHub.setDemo(true)
                    openOrbit()
                },
            )
        } else {
            OrcaWebWorkbench(
                target = current,
                connection = connection,
                windowId = windowId,
                isPrimary = isPrimary,
                reloadRequests = reloadRequests,
                onPaired = { pairedConnection, homeUrl ->
                    // Only servers the user actually paired with are remembered and reopened.
                    store.remember(homeUrl)
                    recent = store.recent()
                    // Orca Web keeps the pairing now, and the link's device token is a long-lived
                    // secret: keep only the address, which retry, crash recovery and reload use.
                    // A hello from an older connection's page must not touch a newer link.
                    if (pairedConnection == connection) target = target?.withoutPairing()
                },
                onChangeServer = { connect(null) },
            )
        }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            now = System.currentTimeMillis()
        }
    }
    NeedsYouRail(items = waiting, now = now, onOpen = openFromHere)

    WorkbenchToolbar(
        connected = connected,
        orbitOpen = orbitWindows > 0,
        onOrbitOpenChange = { open ->
            if (open) openOrbit() else navigator.closeWindowContainer(Containers.AGENT_ORBIT, Containers.ORBIT_TAG)
        },
        onNewWindow = {
            // The new window opens this window's server: its home URL, never the pairing link.
            val data = Bundle()
            target?.let { data.putString(Containers.EXTRA_HOME_URL, it.homeUrl) }
            navigator.openWindowContainer(Containers.WORKBENCH_EXTRA, "wb-" + UUID.randomUUID(), data)
        },
        onReload = { reloadRequests++ },
        onServers = { connect(null) },
    )
}

@Composable
private fun ConfirmLinkDialog(origin: String, onOpen: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.link_confirm_title)) },
        content = {
            Text(
                stringResource(R.string.link_confirm_body, origin),
                style = PicoTheme.typography.bodyMediumMultiline,
                textAlign = TextAlign.Center,
            )
        },
        buttons = {
            Button(onClick = onCancel, size = ButtonDefaults.Regular) { Text(stringResource(R.string.link_confirm_cancel)) }
            Button(onClick = onOpen, size = ButtonDefaults.Regular) { Text(stringResource(R.string.link_confirm_open)) }
        },
    )
}

@Composable
private fun OrcaWebWorkbench(
    target: WorkbenchTarget,
    connection: Int,
    windowId: String,
    isPrimary: Boolean,
    reloadRequests: Int,
    onPaired: (connection: Int, homeUrl: String) -> Unit,
    onChangeServer: () -> Unit,
) {
    val context = LocalContext.current
    var generation by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<PageState>(PageState.Idle) }
    var everReady by remember { mutableStateOf(false) }
    val onPairedState = rememberUpdatedState(onPaired)
    // Read when a WebView loads; effects hold this state rather than the link itself, and once
    // paired it no longer carries the link, so a retry or crash recovery loads the home URL.
    val currentTarget = rememberUpdatedState(target)
    val bridgeScript = remember { context.assets.open("orca-bridge.js").bufferedReader().use { it.readText() } }
    val fileChooser = rememberFileChooser()
    val notices = rememberUpdatedState(rememberNotices())

    // A new WebView per connection (a new pairing link for the same server must load too) and per
    // retry or crash recovery; never reuse a dead renderer. Dropping the pairing link once paired
    // keeps the connection, so it neither recreates the WebView nor reloads the page.
    key(connection, generation) {
        // Each WebView is its own status source; the hub follows one source at a time.
        val sourceId = remember { "src-" + UUID.randomUUID() }
        val origin = target.origin
        val homeUrl = target.homeUrl
        val carriesPairing = target.carriesPairing
        val controller = remember {
            WorkbenchWebView(
                context = context,
                inAppOrigins = setOf(origin),
                bridgeScript = bridgeScript,
                listener = object : WorkbenchWebView.Listener {
                    override fun onPageState(state: PageState) {
                        page = state
                        when {
                            state is PageState.Ready && state.url.startsWith(homeUrl) -> {
                                everReady = true
                                AgentHub.onWorkbenchLoaded()
                            }
                            // A dead or failed page feeds nothing: never keep showing its last state as live.
                            state is PageState.Failed || state == PageState.Crashed -> AgentHub.releaseSource(sourceId)
                        }
                    }

                    override fun onBridgeMessage(message: String, sourceOrigin: String, isMainFrame: Boolean) {
                        if (!isMainFrame) return
                        // The bridge says hello only once Orca Web has a paired runtime.
                        if (message.length < HELLO_MAX_CHARS && BridgeProtocol.parse(message, 0L) == BridgeMessage.Hello) {
                            onPairedState.value(connection, homeUrl)
                        }
                        AgentHub.onBridgeMessage(sourceId, message)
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
            // Before the page loads: "open" requests reach the window showing the owner's server.
            AgentHub.registerSource(sourceId, origin)
            everReady = false
            controller.load(currentTarget.value.loadUrl)
            onDispose {
                AgentHub.releaseSource(sourceId)
                AgentHub.unregisterSource(sourceId)
                controller.destroy()
            }
        }
        // Paired: the WebView forgets the pairing link as well (its reload falls back to the home URL).
        LaunchedEffect(controller, carriesPairing) {
            if (!carriesPairing) controller.forgetPairingLink(homeUrl)
        }
        // Only presses after this WebView was created: a new WebView loads fresh anyway.
        val reloadsBefore = remember { reloadRequests }
        LaunchedEffect(controller, reloadRequests) {
            if (reloadRequests != reloadsBefore) controller.reload()
        }
        LaunchedEffect(controller) {
            AgentHub.focus.collect { request ->
                if (request.windowId == windowId || (request.windowId == null && isPrimary)) {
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
            // Clear / mark read go to the page whose Orca the headset follows; only pane keys cross.
            AgentHub.commands.collect { command ->
                if (command.sourceId != sourceId) return@collect
                val keys = JSONArray(command.paneKeys).toString()
                val script = when (command.action) {
                    WorkbenchCommand.Action.CLEAR -> "window.__orcaSpatial && window.__orcaSpatial.clearAgents($keys)"
                    WorkbenchCommand.Action.MARK_READ ->
                        "window.__orcaSpatial && window.__orcaSpatial.markRead($keys, ${command.upToTimestamp.coerceAtLeast(0L)})"
                }
                controller.evaluate(script)
            }
        }
        val broken = page is PageState.Failed || page == PageState.Crashed
        AndroidView(
            factory = { controller.webView },
            // Hide WebView's own error page under the status overlay.
            update = { view -> view.visibility = if (broken) View.INVISIBLE else View.VISIBLE },
            modifier = Modifier.fillMaxSize(),
        )
    }

    when (val state = page) {
        is PageState.Failed -> StatusOverlay(
            title = stringResource(R.string.workbench_failed_title),
            body = stringResource(R.string.workbench_failed_body, target.origin),
            onRetry = { generation++ },
            onChangeServer = onChangeServer,
        )
        PageState.Crashed -> StatusOverlay(
            title = stringResource(R.string.workbench_crashed_title),
            body = stringResource(R.string.workbench_crashed_body),
            onRetry = { generation++ },
            onChangeServer = onChangeServer,
        )
        is PageState.Loading -> if (!everReady) LoadingOverlay()
        else -> Unit
    }
}

/** Short notices in this window's snackbar, from callbacks outside composition. */
private class Notices(
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    private val resources: Resources,
) {
    fun show(@StringRes message: Int, @StringRes description: Int? = null) {
        scope.launch {
            snackbar.show(message = resources.getString(message), description = description?.let(resources::getString).orEmpty())
        }
    }
}

@Composable
private fun rememberNotices(): Notices {
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val resources = LocalContext.current.resources
    return remember(snackbar, scope, resources) { Notices(snackbar, scope, resources) }
}

/** Larger messages are snapshots, never the bridge's hello; skip parsing them twice. */
private const val HELLO_MAX_CHARS = 256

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
private fun StatusOverlay(title: String, body: String, onRetry: () -> Unit, onChangeServer: () -> Unit) {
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
                Button(onClick = onChangeServer, size = ButtonDefaults.Regular) {
                    Text(stringResource(R.string.workbench_change_server))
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
    val resources = LocalContext.current.resources
    val onOpenState = rememberUpdatedState(onOpen)
    LaunchedEffect(windowId, snackbar) {
        AgentHub.nudges.collect { request ->
            if (request.windowId != windowId && !(request.windowId == null && isPrimary)) return@collect
            val nudge = request.nudge
            val message = if (nudge.count > 1) {
                resources.getString(R.string.nudge_message_many, nudge.count)
            } else {
                resources.getString(R.string.nudge_message, nudge.title)
            }
            launch {
                val result = snackbar.show(
                    message = if (request.sample) resources.getString(R.string.sample_label, message) else message,
                    description = resources.getString(
                        R.string.nudge_description,
                        waitedText(resources, nudge.since, System.currentTimeMillis()),
                    ),
                    action = resources.getString(R.string.nudge_action),
                    duration = SnackbarDuration.custom(NUDGE_SHOW_MILLIS),
                )
                if (result == SnackbarResult.ActionPerformed) {
                    AgentHub.attention.value.firstOrNull { it.agentId == nudge.agentId }?.let { onOpenState.value(it) }
                }
            }
        }
    }
}

private const val NUDGE_SHOW_MILLIS = 8_000L

/** Bridges WebView `<input type=file>` to the system document picker. */
private class FileChooser {
    /** Launchers for an `<input>` without and with `multiple`. */
    var single: ActivityResultLauncher<Array<String>>? = null
    var multiple: ActivityResultLauncher<Array<String>>? = null
    private var pending: ValueCallback<Array<Uri>>? = null

    fun deliver(uris: List<Uri>) {
        pending?.onReceiveValue(uris.toTypedArray())
        pending = null
    }

    fun open(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        val many = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val target = (if (many) multiple else single) ?: return false
        // Orca Web waits for change/cancel; always answer the previous request before a new one.
        pending?.onReceiveValue(null)
        pending = callback
        // The picker takes MIME types only; `accept` may also list extensions such as ".png".
        val types = FilePickerTypes.mimeTypes(params.acceptTypes.orEmpty().toList()) { extension ->
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        }
        return runCatching { target.launch(types.toTypedArray()) }.onFailure { deliver(emptyList()) }.isSuccess
    }

    fun cancelPending() {
        pending?.onReceiveValue(null)
        pending = null
    }
}

@Composable
private fun rememberFileChooser(): FileChooser {
    val activity = LocalContext.current as? ComponentActivity
    val chooser = remember { FileChooser() }
    DisposableEffect(activity) {
        val registry = activity?.activityResultRegistry
        val key = "orca-file-chooser-" + UUID.randomUUID()
        val single = registry?.register("$key-one", ActivityResultContracts.OpenDocument()) { uri ->
            chooser.deliver(listOfNotNull(uri))
        }
        val multiple = registry?.register("$key-many", ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            chooser.deliver(uris)
        }
        chooser.single = single
        chooser.multiple = multiple
        onDispose {
            chooser.cancelPending()
            single?.unregister()
            multiple?.unregister()
            chooser.single = null
            chooser.multiple = null
        }
    }
    return chooser
}
