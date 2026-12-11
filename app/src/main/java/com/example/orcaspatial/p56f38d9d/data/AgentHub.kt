package com.example.orcaspatial.p56f38d9d.data

import androidx.annotation.VisibleForTesting
import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.AgentStatus
import com.example.orcaspatial.p56f38d9d.core.AgentSummary
import com.example.orcaspatial.p56f38d9d.core.AttentionAction
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.AttentionPolicy
import com.example.orcaspatial.p56f38d9d.core.AttentionTracker
import com.example.orcaspatial.p56f38d9d.core.BridgeMessage
import com.example.orcaspatial.p56f38d9d.core.BridgeProtocol
import com.example.orcaspatial.p56f38d9d.core.ClearQueue
import com.example.orcaspatial.p56f38d9d.core.DemoAgents
import com.example.orcaspatial.p56f38d9d.core.HostIds
import com.example.orcaspatial.p56f38d9d.core.LinkHealth
import com.example.orcaspatial.p56f38d9d.core.PreviewInterruption
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.core.UndoableClear
import com.example.orcaspatial.p56f38d9d.core.WorkbenchRouting
import com.example.orcaspatial.p56f38d9d.core.WorkbenchWindowInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How the live link to Orca is doing, as the headset chrome reports it. */
sealed interface LiveLinkState {
    /** No Workbench shows Orca Web. */
    data object Offline : LiveLinkState
    /** Orca Web is loaded but the user has not finished pairing (no runtime API yet). */
    data object AwaitingPairing : LiveLinkState
    data class Live(val agentCount: Int) : LiveLinkState
    data class Degraded(val message: String) : LiveLinkState
}

/** Per-host live summary for Workbench host tabs and the Hosts manager. */
data class HostStatus(
    val origin: String,
    val label: String,
    val link: LiveLinkState,
    val agentCount: Int,
    val needsYouCount: Int,
)

/** Where a Workbench window is and what hosts it holds; used to route reminders and "open" requests. */
data class WorkbenchPresence(
    val primary: Boolean,
    /** Shows Orca Web rather than only the connect page. */
    val connected: Boolean,
    /** Inside the user's field of view. */
    val sighted: Boolean,
    val focused: Boolean,
    /** Origin (`scheme://host:port`) of the active host tab it shows; null on the connect page. */
    val origin: String? = null,
    /** Every host origin currently kept alive as a tab in this window (active and background). */
    val openOrigins: Set<String> = origin?.let(::setOf) ?: emptySet(),
)

/**
 * Select a worktree in Orca Web in one Workbench window (null: the primary Workbench). The hub
 * sends it only to a window holding the agent's server; [hostOrigin] tells a multi-tab window
 * which host tab to activate before focusing the worktree.
 */
data class FocusRequest(val worktreeId: String, val windowId: String?, val hostOrigin: String? = null)

/**
 * Show a reminder in one Workbench window (null: the primary Workbench). [sample]: it is about
 * sample agents (preview mode), and the Workbench must say so.
 */
data class NudgeRequest(val windowId: String?, val nudge: AttentionAction.Nudge, val sample: Boolean = false)

/**
 * A command for the Orca Web page of one Workbench: the owning bridge of that agent's server.
 * Only raw host pane keys (and a host timestamp) cross into the page.
 */
data class WorkbenchCommand(
    val sourceId: String,
    val action: Action,
    val paneKeys: List<String>,
    /** For [Action.MARK_READ]: mark read up to this host time (0: up to now). */
    val upToTimestamp: Long = 0L,
) {
    enum class Action { CLEAR, MARK_READ }
}

/** What opening an agent from the spatial chrome did. */
enum class OpenResult {
    /** Its worktree was selected in a Workbench holding its server. */
    FOCUSED_IN_WORKBENCH,
    /** Sample data, or no worktree / no window for its server: the Agent Orbit selects it instead. */
    SHOWN_IN_ORBIT,
    UNKNOWN,
}

/**
 * Process-wide agent state shared by every spatial window (each WindowContainer is its own
 * Activity in the same process). All mutations happen on the main thread.
 *
 * Multiple remote Orca hosts (distinct origins) feed the shared state simultaneously — whether
 * kept as live tabs inside one Workbench window or spread across multiple Workbench windows.
 * Multiple WebViews showing the *same* host (same origin) share one owner for that host so agents
 * are never duplicated, with automatic failover if the owning WebView closes or crashes.
 *
 * Each host establishes its own baseline ([AttentionTracker]) and keeps its own pending clears
 * ([ClearQueue]) and [LinkHealth], while a single shared [AttentionPolicy] merges chimes and
 * nudges across all connected hosts.
 *
 * Live agents and sample agents (preview mode) each have their own attention ladder. The live one
 * keeps following every connected host behind a preview too, so a preview never hides a real agent
 * that needs the user ([PreviewInterruption]).
 */
object AgentHub {
    private const val TAG = "OrcaAgentHub"
    private const val UNREGISTERED_HOST = ""
    /** Statuses Orca's "Clear" accepts and "read" applies to: the turn is over. */
    private val FINISHED = setOf(AgentStatus.DONE, AgentStatus.FAILED, AgentStatus.INTERRUPTED, AgentStatus.UNCONFIRMED)
    /** Clocks, log and dispatcher: always [HubEnvironment.device] in the app; see [resetForTest]. */
    private var env = HubEnvironment.device()
    private var scope = CoroutineScope(SupervisorJob() + env.dispatcher)

    private val liveSnapshot = MutableStateFlow(AgentSnapshot.EMPTY)
    private val shownSnapshot = MutableStateFlow(AgentSnapshot.EMPTY)
    /** What the spatial UI shows: aggregated live data from all connected hosts, or sample data. */
    val snapshot: StateFlow<AgentSnapshot> = shownSnapshot.asStateFlow()

    private val linkState = MutableStateFlow<LiveLinkState>(LiveLinkState.Offline)
    val link: StateFlow<LiveLinkState> = linkState.asStateFlow()

    private val hostStatusMap = MutableStateFlow<Map<String, HostStatus>>(emptyMap())
    /** Per-host link state and counts, keyed by origin (`scheme://host:port`). */
    val hostStatuses: StateFlow<Map<String, HostStatus>> = hostStatusMap.asStateFlow()

    private val demoEnabled = MutableStateFlow(false)
    val demo: StateFlow<Boolean> = demoEnabled.asStateFlow()

    private val quietMode = MutableStateFlow(false)
    /** Quiet mode: every visual stays, sounds and pop-up reminders stop. */
    val quiet: StateFlow<Boolean> = quietMode.asStateFlow()

    private val attentionItems = MutableStateFlow<List<AttentionItem>>(emptyList())
    /** Agents waiting on the user across all active hosts; still-asking ones first. */
    val attention: StateFlow<List<AttentionItem>> = attentionItems.asStateFlow()

    private val actionFlow = MutableSharedFlow<AttentionAction>(extraBufferCapacity = 64)
    /** Flashes and chimes. Never replayed to late collectors. */
    val actions: SharedFlow<AttentionAction> = actionFlow.asSharedFlow()

    private val nudgeFlow = MutableSharedFlow<NudgeRequest>(extraBufferCapacity = 8)
    val nudges: SharedFlow<NudgeRequest> = nudgeFlow.asSharedFlow()

    private val focusRequests = MutableSharedFlow<FocusRequest>(extraBufferCapacity = 8)
    val focus: SharedFlow<FocusRequest> = focusRequests.asSharedFlow()

    private val commandFlow = MutableSharedFlow<WorkbenchCommand>(extraBufferCapacity = 8)
    /**
     * Clear / mark-read commands for the owning Workbench of the target agent's server.
     * Sent only for explicit user actions (gesture, button, accessibility action).
     */
    val commands: SharedFlow<WorkbenchCommand> = commandFlow.asSharedFlow()

    private val selectRequests = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Agents the Agent Orbit should select (opened without a matching Orca Web host). */
    val select: SharedFlow<String> = selectRequests.asSharedFlow()

    /** Number of open Agent Orbit windows; when > 0 they own the (positional) sound cues. */
    private val orbitWindows = MutableStateFlow(0)
    val orbitOpen: StateFlow<Int> = orbitWindows.asStateFlow()
    private var orbitInView = false

    /**
     * Shared attention escalation policy for all live hosts. Each live host runs its own
     * [AttentionTracker] so connecting or disconnecting one host never replays alerts or resets
     * the ladder of another host.
     */
    private val livePolicy = AttentionPolicy()
    /** Sample agents run their own isolated tracker + policy while preview mode is active. */
    private val sampleTracker = AttentionTracker()
    private val samplePolicy = AttentionPolicy()
    private var demoJob: Job? = null

    /** State of one live host (keyed by origin, or [UNREGISTERED_HOST] for unscoped tests). */
    private class HostState(
        val hostKey: String,
        val origin: String?,
        var owner: String,
    ) {
        val tracker = AttentionTracker()
        val pendingClears = ClearQueue()
        var rawSnapshot: AgentSnapshot = AgentSnapshot.EMPTY
        var cappedWorktrees: Int = 0
    }

    /** Active hosts currently feeding snapshots, keyed by [HostState.hostKey]. */
    private val hosts = LinkedHashMap<String, HostState>()
    /** Last raw snapshot of every Workbench bridge, keyed by source id (owners and backups). */
    private val sourceSnapshots = LinkedHashMap<String, AgentSnapshot>()
    /** Pre-snapshot status per hostKey (AwaitingPairing or Degraded before first snapshot). */
    private val preSnapshotLink = HashMap<String, LiveLinkState>()
    /** Whether each source's bridge still vouches for its last snapshot; see [checkLink]. */
    private val linkHealth = LinkHealth()

    /** What is currently on show before locally-cleared agents were hidden. */
    private var unfiltered: AgentSnapshot = AgentSnapshot.EMPTY
    /** Monotonic clear sequence per scoped agent id, so the undo prompt offers the newest clear across hosts. */
    private val clearSeq = HashMap<String, Long>()
    /** Raw pane key saved for each queued clear, so commitDue can emit commands even if the agent changed. */
    private val clearPaneKeys = HashMap<String, String>()
    private var nextClearSeq = 0L
    /** Sample agents cleared in preview mode: undoable the same way, then hidden until their scripted status changes. */
    private val demoCleared = ClearQueue(confirmMillis = null, newTurnCancels = false)
    /** Wakes the hub when the next undo window or confirmation wait ends. */
    private var clearTimer: Job? = null

    private val undoState = MutableStateFlow<UndoableClear?>(null)
    /** The latest clear the user can still take back; the Agent Orbit offers Undo for it. */
    val undoableClear: StateFlow<UndoableClear?> = undoState.asStateFlow()

    private val workbenches = LinkedHashMap<String, WorkbenchPresence>()
    /** Workbench ids, most recently focused last. */
    private val focusOrder = ArrayList<String>()
    /** Origin of the Orca Web behind each bridge source id. */
    private val sourceOrigins = HashMap<String, String>()
    /** Display label per origin (custom name or host:port fallback). */
    private val hostLabels = HashMap<String, String>()

    init {
        startClock()
    }

    private fun startClock() {
        // The attention ladders run on wall-clock time: escalation, "seen" and snooze expiry.
        scope.launch {
            while (isActive) {
                delay(1_000)
                tickLadders()
                checkLink()
            }
        }
    }

    private fun tickLadders() {
        val now = env.wallMillis()
        val quiet = quietMode.value
        val inView = orbitInView && orbitWindows.value > 0
        if (demoEnabled.value) {
            val behind = livePolicy.tick(now, quiet, orbitInView = false)
            if (!interruptPreview(behind)) dispatch(samplePolicy.tick(now, quiet, inView))
        } else {
            dispatch(livePolicy.tick(now, quiet, inView))
        }
        refreshAttention()
    }

    /** A message from the bridge of one Workbench WebView ([sourceId] is unique per WebView). */
    fun onBridgeMessage(sourceId: String, raw: String) {
        val hostKey = hostKeyOf(sourceId)
        val existingHost = hosts[hostKey]
        val ownsHost = existingHost == null || existingHost.owner == sourceId
        val now = env.monotonicMillis()
        when (val message = BridgeProtocol.parse(raw, env.wallMillis())) {
            null -> env.log.w(TAG, "Ignored an unrecognized bridge message")
            is BridgeMessage.AddHost -> Unit // Handled by the Workbench window with user confirmation.
            BridgeMessage.Hello -> {
                if (existingHost == null) {
                    preSnapshotLink[hostKey] = LiveLinkState.AwaitingPairing
                    if (hosts.isEmpty() && linkState.value !is LiveLinkState.Live) {
                        linkState.value = LiveLinkState.AwaitingPairing
                    }
                    refreshHostStatuses(now)
                }
            }
            BridgeMessage.Heartbeat -> if (sourceId in sourceSnapshots) {
                linkHealth.onAlive(sourceId, now)
                if (existingHost?.owner == sourceId) checkLink(now)
            }
            is BridgeMessage.Failure -> {
                if (sourceId in sourceSnapshots) linkHealth.onFailure(sourceId, message.code)
                if (ownsHost) {
                    // The error code only: the page's error text never reaches the log.
                    env.log.w(TAG, "Bridge error: ${message.code}")
                    if (existingHost == null) {
                        preSnapshotLink[hostKey] = LiveLinkState.Degraded(message.code)
                        if (hosts.isEmpty()) linkState.value = LiveLinkState.Degraded(message.code)
                        refreshHostStatuses(now)
                    } else {
                        checkLink(now)
                    }
                }
            }
            is BridgeMessage.Command -> if (existingHost?.owner == sourceId) {
                env.log.i(TAG, "Command ${message.method}: " + if (message.ok) "ok" else "failed (${message.code ?: "no code"})")
                if (!message.ok && message.method == "agentActivity.clear" && existingHost.pendingClears.forgetCommitted()) {
                    pruneClearMetadata()
                    if (!demoEnabled.value) republishLiveWithoutNews()
                }
            }
            is BridgeMessage.Snapshot -> {
                sourceSnapshots[sourceId] = message.snapshot
                linkHealth.onAlive(sourceId, now)
                when {
                    existingHost == null -> adoptHost(hostKey, sourceId)
                    existingHost.owner == sourceId -> applyHostSnapshot(existingHost, message.snapshot, now)
                    else -> Unit
                }
                val host = hosts[hostKey]
                if (host != null && host.owner == sourceId && message.cappedWorktrees != host.cappedWorktrees) {
                    host.cappedWorktrees = message.cappedWorktrees
                    // Counts only. Those workspaces show in the "not loaded" count.
                    if (host.cappedWorktrees > 0) {
                        env.log.w(TAG, "Agent cap reached: ${message.snapshot.agents.size} agents shown, ${host.cappedWorktrees} workspaces left out")
                    }
                }
            }
        }
    }

    /**
     * Keeps global and per-host link states honest by the rules in [LinkHealth]: degraded while any
     * live host's bridge reports errors or has been silent too long, live again once all live hosts
     * read successfully.
     */
    private fun checkLink(now: Long = env.monotonicMillis()) {
        linkHealth.retain(sourceSnapshots.keys)
        if (hosts.isNotEmpty()) {
            val verdicts = hosts.values.associateWith { linkHealth.verdict(it.owner, now) }
            val failed = verdicts.values.filterIsInstance<LinkHealth.Verdict.Failed>().firstOrNull()
            val stale = verdicts.values.any { it == LinkHealth.Verdict.Stale }
            val next = when {
                failed != null -> LiveLinkState.Degraded(failed.code)
                stale -> LiveLinkState.Degraded(LinkHealth.STALE)
                else -> LiveLinkState.Live(liveSnapshot.value.agents.size)
            }
            val current = linkState.value
            if (next != current) {
                if (next is LiveLinkState.Live && current is LiveLinkState.Degraded) {
                    env.log.i(TAG, "Link live again")
                } else if (next is LiveLinkState.Degraded && current is LiveLinkState.Live) {
                    env.log.w(TAG, "Link degraded: ${next.message}")
                }
                linkState.value = next
            }
        }
        refreshHostStatuses(now)
    }

    private fun refreshHostStatuses(now: Long = env.monotonicMillis()) {
        val origins = LinkedHashSet<String>()
        sourceOrigins.values.forEach { origins += it }
        hosts.values.mapNotNull { it.origin }.forEach { origins += it }
        if (origins.isEmpty()) {
            if (hostStatusMap.value.isNotEmpty()) hostStatusMap.value = emptyMap()
            return
        }
        val next = LinkedHashMap<String, HostStatus>(origins.size)
        origins.forEach { origin ->
            val label = hostLabels[origin] ?: HostIds.labelFor(origin)
            val host = hosts[origin]
            if (host != null) {
                val link = when (val verdict = linkHealth.verdict(host.owner, now)) {
                    LinkHealth.Verdict.Live -> LiveLinkState.Live(host.rawSnapshot.agents.size)
                    is LinkHealth.Verdict.Failed -> LiveLinkState.Degraded(verdict.code)
                    LinkHealth.Verdict.Stale -> LiveLinkState.Degraded(LinkHealth.STALE)
                }
                val scoped = scopeSnapshot(host, host.rawSnapshot)
                val hidden = host.pendingClears.hidden
                val visible = if (hidden.isEmpty()) scoped.agents else scoped.agents.filter { it.id !in hidden }
                next[origin] = HostStatus(
                    origin = origin,
                    label = label,
                    link = link,
                    agentCount = visible.size,
                    needsYouCount = visible.count { it.status.needsYou },
                )
            } else {
                next[origin] = HostStatus(
                    origin = origin,
                    label = label,
                    link = preSnapshotLink[origin] ?: LiveLinkState.AwaitingPairing,
                    agentCount = 0,
                    needsYouCount = 0,
                )
            }
        }
        if (next != hostStatusMap.value) hostStatusMap.value = next
    }

    /** A Workbench WebView stopped feeding status (closed, switched server, crashed or failed). */
    fun releaseSource(sourceId: String) {
        val hostKey = hostKeyOf(sourceId)
        sourceSnapshots.remove(sourceId)
        val host = hosts[hostKey]
        if (host == null) {
            // No snapshot had arrived for this host yet; clear its pre-snapshot status if no other source holds it.
            val hasOtherForHost = sourceOrigins.entries.any { (id, origin) -> id != sourceId && origin == hostKey }
            if (!hasOtherForHost && preSnapshotLink.remove(hostKey) != null && hosts.isEmpty() && preSnapshotLink.isEmpty()) {
                linkState.value = LiveLinkState.Offline
            }
            refreshHostStatuses()
            return
        }
        if (host.owner != sourceId) return

        // Fail over to another open WebView for the SAME host if one already has a snapshot.
        val replacement = sourceSnapshots.keys.firstOrNull { hostKeyOf(it) == hostKey }
        if (replacement != null) {
            hosts.remove(hostKey)
            pruneClearMetadata()
            adoptHost(hostKey, replacement)
            return
        }

        // This host is gone.
        hosts.remove(hostKey)
        preSnapshotLink.remove(hostKey)
        pruneClearMetadata()
        if (hosts.isEmpty()) {
            // Nothing live any more: say so instead of showing stale agents as live.
            // A preview on show carries on with its own ladder.
            livePolicy.reset()
            liveSnapshot.value = AgentSnapshot.EMPTY
            linkState.value = LiveLinkState.Offline
            if (!demoEnabled.value) {
                unfiltered = AgentSnapshot.EMPTY
                shownSnapshot.value = AgentSnapshot.EMPTY
                refreshAttention()
                refreshUndo()
            }
            refreshHostStatuses()
        } else {
            // Other remote hosts remain live: keep their ladders and pending clears untouched.
            republishLiveWithoutNews()
            checkLink()
        }
        scheduleClearCheck()
    }

    /**
     * Adopts [sourceId] as the owner of [hostKey]. Its first snapshot is always a baseline for
     * that host, so connecting a new host (or failing over to another window) never replays old
     * alerts and never disturbs other already-connected hosts.
     */
    private fun adoptHost(hostKey: String, sourceId: String) {
        val origin = hostKey.takeIf { it.isNotEmpty() }
        val host = HostState(hostKey = hostKey, origin = origin, owner = sourceId)
        hosts[hostKey] = host
        preSnapshotLink.remove(hostKey)
        if (hosts.size == 1) {
            // First live host (or failover of the sole host): start its escalation policy clean.
            livePolicy.reset()
        }
        // Live data takes over from a preview: sample agents must never stand in for real ones.
        if (demoEnabled.value) {
            stopDemo()
            env.log.i(TAG, "Sample agents off: live data took over")
        }
        applyHostSnapshot(host, sourceSnapshots.getValue(sourceId), env.monotonicMillis())
        // Its snapshot may be old (e.g. a backup source taking over): check its own health at once.
        checkLink()
    }

    private fun applyHostSnapshot(host: HostState, raw: AgentSnapshot, monotonicNow: Long) {
        host.rawSnapshot = raw
        val wallNow = env.wallMillis()
        val scoped = scopeSnapshot(host, raw)
        val events = host.tracker.observe(scoped, wallNow)
        val (full, visible) = buildAggregatedLiveSnapshot()
        liveSnapshot.value = full
        if (demoEnabled.value) {
            // Behind a preview the live policy follows every host out of sight; a request ends preview.
            val actions = livePolicy.onSnapshot(visible, events, wallNow, quietMode.value)
            interruptPreview(actions, visibleSnapshot = visible, fullSnapshot = full)
        } else {
            unfiltered = full
            shownSnapshot.value = visible
            dispatch(livePolicy.onSnapshot(visible, events, wallNow, quietMode.value))
            refreshAttention()
            refreshUndo()
        }
        checkLink(monotonicNow)
    }

    private fun republishLiveWithoutNews() {
        val (full, visible) = buildAggregatedLiveSnapshot()
        liveSnapshot.value = full
        livePolicy.onSnapshot(visible, emptyList(), env.wallMillis(), quietMode.value)
        if (!demoEnabled.value) {
            unfiltered = full
            shownSnapshot.value = visible
            refreshAttention()
            refreshUndo()
        }
    }

    private fun buildAggregatedLiveSnapshot(): Pair<AgentSnapshot, AgentSnapshot> {
        if (hosts.isEmpty()) return AgentSnapshot.EMPTY to AgentSnapshot.EMPTY
        val allUnfiltered = ArrayList<AgentSummary>()
        val allVisible = ArrayList<AgentSummary>()
        var totalUnloaded = 0
        var latestPublishedAt = 0L
        val clearNow = clearClock()
        hosts.values.forEach { host ->
            val scoped = scopeSnapshot(host, host.rawSnapshot)
            allUnfiltered += scoped.agents
            totalUnloaded += scoped.unloadedWorktrees
            if (scoped.publishedAt > latestPublishedAt) latestPublishedAt = scoped.publishedAt
            val cancelled = host.pendingClears.reconcile(scoped.agents, clearNow)
            if (cancelled > 0) env.log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
            val hidden = host.pendingClears.hidden
            allVisible += if (hidden.isEmpty()) scoped.agents else scoped.agents.filter { it.id !in hidden }
        }
        pruneClearMetadata()
        val hostCount = hosts.size
        val full = AgentSnapshot(allUnfiltered, SnapshotSource.LIVE, latestPublishedAt, totalUnloaded, hostCount)
        val visible = AgentSnapshot(allVisible, SnapshotSource.LIVE, latestPublishedAt, totalUnloaded, hostCount)
        return full to visible
    }

    private fun scopeSnapshot(host: HostState, raw: AgentSnapshot): AgentSnapshot {
        val origin = host.origin ?: return raw
        val label = hostLabels[origin] ?: HostIds.labelFor(origin)
        return raw.copy(
            agents = raw.agents.map { agent ->
                agent.copy(
                    id = HostIds.scope(origin, agent.paneKey),
                    childOf = agent.childOf?.let { HostIds.scope(origin, it) },
                    hostOrigin = origin,
                    hostLabel = label,
                )
            },
        )
    }

    /** A Workbench (re)loaded Orca Web: until the bridge speaks, the runtime is unknown. */
    fun onWorkbenchLoaded(origin: String? = null) {
        if (origin != null && origin !in hosts && origin !in preSnapshotLink) {
            preSnapshotLink[origin] = LiveLinkState.AwaitingPairing
            refreshHostStatuses()
        }
        if (hosts.isEmpty() && linkState.value is LiveLinkState.Offline) {
            linkState.value = LiveLinkState.AwaitingPairing
        }
    }

    /**
     * Sample agents on or off, as the user chose. A live host taking over later ends the preview
     * ([adoptHost]), and so does a live agent that needs the user ([interruptPreview]); otherwise
     * it stays on until the user turns it off.
     */
    fun setDemo(enabled: Boolean) {
        if (demoEnabled.value == enabled) return
        if (enabled) startDemo() else endPreview()
    }

    private fun startDemo() {
        demoEnabled.value = true
        demoCleared.clear()
        demoJob?.cancel()
        val started = env.monotonicMillis()
        // Sample times count from here: wall-clock drift must not move a waiting sample's state clock.
        val startedAt = env.wallMillis()
        demoJob = scope.launch {
            while (isActive) {
                val elapsed = (env.monotonicMillis() - started) / 1000
                publishDemo(DemoAgents.snapshotAt(elapsed, startedAt))
                delay(1000)
            }
        }
    }

    private fun publishDemo(snapshot: AgentSnapshot) {
        unfiltered = snapshot
        val cancelled = demoCleared.reconcile(snapshot.agents, clearClock())
        if (cancelled > 0) env.log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
        val hidden = demoCleared.hidden
        val visible = if (hidden.isEmpty()) snapshot else snapshot.copy(agents = snapshot.agents.filter { it.id !in hidden })
        shownSnapshot.value = visible
        dispatch(samplePolicy.onSnapshot(visible, sampleTracker.observe(snapshot, env.wallMillis()), env.wallMillis(), quietMode.value))
        refreshAttention()
        refreshUndo()
    }

    private fun stopDemo() {
        demoEnabled.value = false
        sampleTracker.reset()
        samplePolicy.reset()
        demoCleared.clear()
        demoJob?.cancel()
        demoJob = null
    }

    /**
     * Ends a preview: all live hosts show again with the attention the live policy kept behind it
     * (level, request time, handled, snoozed). What they did meanwhile is no news now.
     */
    private fun endPreview(visibleSnapshot: AgentSnapshot? = null, fullSnapshot: AgentSnapshot? = null) {
        stopDemo()
        val (full, visible) = if (fullSnapshot != null && visibleSnapshot != null) {
            fullSnapshot to visibleSnapshot
        } else {
            buildAggregatedLiveSnapshot()
        }
        unfiltered = full
        shownSnapshot.value = visible
        refreshAttention()
        refreshUndo()
    }

    /**
     * What the live policy asked for behind a preview. Samples must never hide a real agent that
     * needs the user: a request or a reminder ([PreviewInterruption]) ends the preview, then goes
     * out as if there had been no preview. Returns whether it ended.
     */
    private fun interruptPreview(
        actions: List<AttentionAction>,
        visibleSnapshot: AgentSnapshot? = null,
        fullSnapshot: AgentSnapshot? = null,
    ): Boolean {
        val interruption = PreviewInterruption.of(actions) ?: return false
        env.log.i(
            TAG,
            "Sample agents off: live agents need you " +
                "(requests x${interruption.requests}, reminders x${interruption.reminders})",
        )
        endPreview(visibleSnapshot, fullSnapshot)
        dispatch(actions)
        return true
    }

    fun setQuiet(enabled: Boolean) {
        quietMode.value = enabled
    }

    /** The Agent Orbit window entered or left the user's field of view. */
    fun setOrbitInView(inView: Boolean) {
        if (orbitInView != inView) env.log.i(TAG, "Agent Orbit in view: $inView")
        orbitInView = inView
    }

    fun orbitWindowOpened() {
        orbitWindows.value += 1
    }

    fun orbitWindowClosed() {
        orbitWindows.value = (orbitWindows.value - 1).coerceAtLeast(0)
        if (orbitWindows.value == 0) orbitInView = false
    }

    fun updateWorkbench(windowId: String, presence: WorkbenchPresence) {
        workbenches[windowId] = presence
        if (presence.focused) {
            focusOrder.remove(windowId)
            focusOrder += windowId
        }
    }

    fun removeWorkbench(windowId: String) {
        workbenches.remove(windowId)
        focusOrder.remove(windowId)
    }

    /**
     * A Workbench WebView ([sourceId], as passed to [onBridgeMessage]) shows Orca Web from
     * [origin]. Register it before the page loads; [unregisterSource] once the WebView is gone.
     */
    fun registerSource(sourceId: String, origin: String, label: String? = null) {
        sourceOrigins[sourceId] = origin
        val cleaned = label?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned != null) hostLabels[origin] = cleaned
        refreshHostStatuses()
    }

    /** Updates the display label shown for [origin] across the spatial UI. */
    fun updateHostLabel(origin: String, label: String?) {
        val cleaned = label?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned != null) hostLabels[origin] = cleaned else hostLabels.remove(origin)
        if (origin in hosts) {
            republishLiveWithoutNews()
        }
        refreshHostStatuses()
    }

    /** The WebView behind [sourceId] was destroyed (call [releaseSource] too). */
    fun unregisterSource(sourceId: String) {
        val origin = sourceOrigins.remove(sourceId)
        if (origin != null && origin !in hosts && sourceOrigins.values.none { it == origin }) {
            preSnapshotLink.remove(origin)
        }
        refreshHostStatuses()
    }

    /** The Workbench the user most likely looks at: focused and in view, then in view, then recent. */
    fun preferredWorkbench(connectedOnly: Boolean): String? =
        WorkbenchRouting.preferred(workbenchWindows().filter { !connectedOnly || it.connected })

    private fun workbenchWindows(): List<WorkbenchWindowInfo> = workbenches.map { (id, presence) ->
        WorkbenchWindowInfo(
            id = id,
            primary = presence.primary,
            connected = presence.connected,
            origin = presence.origin,
            sighted = presence.sighted,
            focused = presence.focused,
            focusRank = focusOrder.indexOf(id),
            openOrigins = presence.openOrigins,
        )
    }

    /** The user acted on this agent here (selected or opened it): stop asking. */
    fun acknowledge(agentId: String) {
        if (shownPolicy().acknowledge(agentId)) refreshAttention()
    }

    /** "Remind me later" for a waiting agent. */
    fun snooze(agentId: String): Boolean {
        val snoozed = shownPolicy().snooze(agentId, env.wallMillis())
        if (snoozed) refreshAttention()
        return snoozed
    }

    /**
     * Opens an agent: selects its worktree in a Workbench holding the agent's server (preferring a
     * window currently displaying that server, else one that keeps it alive in a background tab).
     * Without live Orca Web, or when no Workbench holds that server, selects it in the orbit.
     */
    fun open(agentId: String, fromWindow: String? = null): OpenResult {
        acknowledge(agentId)
        markRead(agentId)
        val shown = shownSnapshot.value
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return OpenResult.UNKNOWN
        val worktree = agent.worktreeId
        if (shown.source == SnapshotSource.LIVE && worktree != null) {
            val targetOrigin = agent.hostOrigin
            val window = WorkbenchRouting.forSource(targetOrigin, fromWindow, workbenchWindows())
            if (window != null) {
                focusRequests.tryEmit(FocusRequest(worktree, window, hostOrigin = targetOrigin))
                return OpenResult.FOCUSED_IN_WORKBENCH
            }
            env.log.i(TAG, "Open: no Workbench shows the agent's server, selecting it in the orbit")
        }
        selectRequests.tryEmit(agentId)
        return OpenResult.SHOWN_IN_ORBIT
    }

    /** Whether an agent can be cleared from Orca's list here: finished, and live (or sample data). */
    fun canClear(agent: AgentSummary): Boolean = when (shownSnapshot.value.source) {
        SnapshotSource.LIVE -> agent.clearable && hostFor(agent) != null
        SnapshotSource.DEMO -> agent.status in FINISHED
        SnapshotSource.NONE -> false
    }

    /**
     * Clears a finished agent from its host's Agents list. The orb leaves at once, but the command
     * waits out an undo window ([undoClear]) and is then sent to that agent's owning Workbench
     * using its raw [AgentSummary.paneKey].
     */
    fun clear(agentId: String): Boolean {
        val shown = unfiltered
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return false
        if (!canClear(agent)) return false
        return when (shown.source) {
            SnapshotSource.LIVE -> {
                val host = hostFor(agent) ?: return false
                if (host.pendingClears.request(agent, clearClock())) {
                    clearSeq[agent.id] = ++nextClearSeq
                    clearPaneKeys[agent.id] = agent.paneKey
                    env.log.i(TAG, "Clear requested (live), final in ${ClearQueue.UNDO_MILLIS / 1000} s unless undone")
                    republishLiveWithoutNews()
                    refreshHostStatuses()
                    scheduleClearCheck()
                }
                true
            }
            SnapshotSource.DEMO -> {
                if (demoCleared.request(agent, clearClock())) {
                    env.log.i(TAG, "Clear requested (demo), final in ${ClearQueue.UNDO_MILLIS / 1000} s unless undone")
                    publishDemo(shown)
                    scheduleClearCheck()
                }
                true
            }
            SnapshotSource.NONE -> false
        }
    }

    /** Takes back a clear whose undo window is still open: the agent shows again and Orca is never told. */
    fun undoClear(agentId: String): Boolean {
        val shown = unfiltered
        if (shown.source == SnapshotSource.DEMO) {
            if (!demoCleared.undo(agentId)) return false
            env.log.i(TAG, "Clear undone (demo)")
            publishDemo(shown)
            scheduleClearCheck()
            return true
        }
        val host = hosts.values.firstOrNull { it.pendingClears.undo(agentId) } ?: return false
        clearSeq.remove(agentId)
        clearPaneKeys.remove(agentId)
        env.log.i(TAG, "Clear undone (live)")
        republishLiveWithoutNews()
        refreshHostStatuses()
        scheduleClearCheck()
        // Suppress unused-variable warning cleanly while ensuring host lookup succeeded.
        check(host.owner.isNotEmpty())
        return true
    }

    private fun hostFor(agent: AgentSummary): HostState? = hosts[agent.hostOrigin ?: UNREGISTERED_HOST]

    private fun hostKeyOf(sourceId: String): String = sourceOrigins[sourceId] ?: UNREGISTERED_HOST

    /** Clears are timed on a monotonic clock, so a wall-clock change cannot stretch an undo window. */
    private fun clearClock(): Long = env.monotonicMillis()

    private fun scheduleClearCheck() {
        clearTimer?.cancel()
        clearTimer = null
        val deadlines = hosts.values.mapNotNull { it.pendingClears.nextDeadline() } + listOfNotNull(demoCleared.nextDeadline())
        val next = deadlines.minOrNull() ?: return
        clearTimer = scope.launch {
            delay((next - clearClock()).coerceAtLeast(0L))
            clearTimer = null
            onClearDeadline()
        }
    }

    /**
     * An undo window or confirmation wait ended: send final clears to each host's owning Workbench
     * (raw pane keys only), and show again agents whose clear Orca never confirmed.
     */
    private fun onClearDeadline() {
        val now = clearClock()
        var liveChanged = false
        hosts.values.forEach { host ->
            val before = host.pendingClears.size
            val scoped = scopeSnapshot(host, host.rawSnapshot)
            val cancelled = host.pendingClears.reconcile(scoped.agents, now)
            if (cancelled > 0) env.log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
            val due = host.pendingClears.commitDue(now)
            if (due.isNotEmpty()) {
                // Raw host pane keys only, routed to this host's owning WebView.
                due.forEach { scopedId ->
                    val paneKey = clearPaneKeys[scopedId]
                        ?: scoped.agents.firstOrNull { it.id == scopedId }?.paneKey
                        ?: scopedId
                    commandFlow.tryEmit(WorkbenchCommand(host.owner, WorkbenchCommand.Action.CLEAR, listOf(paneKey)))
                }
                env.log.i(TAG, "Clear sent x${due.size}")
            }
            if (host.pendingClears.size != before) liveChanged = true
        }
        pruneClearMetadata()
        val kept = demoCleared.commitDue(now)
        if (kept.isNotEmpty()) env.log.i(TAG, "Sample clear final x${kept.size}")
        if (liveChanged && !demoEnabled.value) {
            republishLiveWithoutNews()
            refreshHostStatuses()
        } else {
            refreshUndo()
        }
        scheduleClearCheck()
    }

    private fun pruneClearMetadata() {
        val stillHidden = hosts.values.flatMapTo(HashSet()) { it.pendingClears.hidden }
        clearSeq.keys.retainAll(stillHidden)
        clearPaneKeys.keys.retainAll(stillHidden)
    }

    /** The undo prompt offers the latest clear of what is on show: sample agents in preview mode, else live ones. */
    private fun refreshUndo() {
        val latest = if (demoEnabled.value) {
            demoCleared.latestUndoable()
        } else {
            hosts.values
                .mapNotNull { it.pendingClears.latestUndoable() }
                .maxByOrNull { clearSeq[it.agentId] ?: 0L }
        }
        if (undoState.value != latest) undoState.value = latest
    }

    /**
     * The user looked at a finished agent here (selected or opened it): mark that turn read on its
     * host Orca too, so the desktop stops showing it as new. Live data only.
     */
    fun markRead(agentId: String) {
        val shown = shownSnapshot.value
        if (shown.source != SnapshotSource.LIVE) return
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return
        if (!agent.unread || agent.status !in FINISHED) return
        val host = hostFor(agent) ?: return
        // Raw pane key, routed to this agent's host.
        commandFlow.tryEmit(WorkbenchCommand(host.owner, WorkbenchCommand.Action.MARK_READ, listOf(agent.paneKey), agent.stateSince))
        env.log.i(TAG, "Mark read requested")
    }

    private fun dispatch(actions: List<AttentionAction>) {
        actions.forEach { action ->
            // Kinds and counts only: titles and ids stay out of the log.
            env.log.i(
                TAG,
                "Attention: " + when (action) {
                    is AttentionAction.Flash -> "flash ${action.cues.values.groupingBy { it }.eachCount()}"
                    is AttentionAction.Chime -> "chime ${action.cue} x${action.count} " +
                        (if (action.agentId == null) "from core" else "from orb") + " volume=${action.volume} reminder=${action.reminder}"
                    is AttentionAction.Nudge ->
                        "nudge x${action.count} in ${if (preferredWorkbench(connectedOnly = false) == null) "primary" else "workbench in use"}"
                },
            )
            if (action is AttentionAction.Nudge) {
                val sample = shownSnapshot.value.source == SnapshotSource.DEMO
                nudgeFlow.tryEmit(NudgeRequest(preferredWorkbench(connectedOnly = false), action, sample))
            } else {
                actionFlow.tryEmit(action)
            }
        }
    }

    private fun refreshAttention() {
        val items = shownPolicy().items
        if (items != attentionItems.value) attentionItems.value = items
    }

    private fun shownPolicy(): AttentionPolicy = if (demoEnabled.value) samplePolicy else livePolicy

    /**
     * Unit tests only: the hub as a new process has it, running on [environment]. Cancels every
     * timer of the old environment (the 1 s clock, the sample feed, the clear timer), forgets every
     * source, host, window and clear, and starts the 1 s clock again.
     */
    @VisibleForTesting
    internal fun resetForTest(environment: HubEnvironment) {
        scope.cancel()
        env = environment
        scope = CoroutineScope(SupervisorJob() + env.dispatcher)
        demoJob = null
        clearTimer = null
        liveSnapshot.value = AgentSnapshot.EMPTY
        shownSnapshot.value = AgentSnapshot.EMPTY
        linkState.value = LiveLinkState.Offline
        hostStatusMap.value = emptyMap()
        demoEnabled.value = false
        quietMode.value = false
        attentionItems.value = emptyList()
        orbitWindows.value = 0
        orbitInView = false
        livePolicy.reset()
        sampleTracker.reset()
        samplePolicy.reset()
        hosts.clear()
        sourceSnapshots.clear()
        preSnapshotLink.clear()
        linkHealth.retain(emptySet())
        unfiltered = AgentSnapshot.EMPTY
        clearSeq.clear()
        clearPaneKeys.clear()
        nextClearSeq = 0L
        demoCleared.clear()
        undoState.value = null
        workbenches.clear()
        focusOrder.clear()
        sourceOrigins.clear()
        hostLabels.clear()
        startClock()
    }
}
