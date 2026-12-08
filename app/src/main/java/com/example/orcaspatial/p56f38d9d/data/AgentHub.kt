package com.example.orcaspatial.p56f38d9d.data

import android.os.SystemClock
import android.util.Log
import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.AttentionAction
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.AttentionPolicy
import com.example.orcaspatial.p56f38d9d.core.AttentionTracker
import com.example.orcaspatial.p56f38d9d.core.BridgeMessage
import com.example.orcaspatial.p56f38d9d.core.BridgeProtocol
import com.example.orcaspatial.p56f38d9d.core.DemoAgents
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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

/** Where a Workbench window is and what it shows; used to route reminders and "open" requests. */
data class WorkbenchPresence(
    val primary: Boolean,
    /** Shows Orca Web rather than the connect page. */
    val connected: Boolean,
    /** Inside the user's field of view. */
    val sighted: Boolean,
    val focused: Boolean,
)

/** Select a worktree in Orca Web in one Workbench window (null: the primary Workbench). */
data class FocusRequest(val worktreeId: String, val windowId: String?)

/** Show a reminder in one Workbench window (null: the primary Workbench). */
data class NudgeRequest(val windowId: String?, val nudge: AttentionAction.Nudge)

/** What opening an agent from the spatial chrome did. */
enum class OpenResult {
    /** Its worktree was selected in a Workbench showing Orca Web. */
    FOCUSED_IN_WORKBENCH,
    /** Sample data, or no worktree: the Agent Orbit selects it instead. */
    SHOWN_IN_ORBIT,
    UNKNOWN,
}

/**
 * Process-wide agent state shared by every spatial window (each WindowContainer is its own
 * Activity in the same process). All mutations happen on the main thread.
 *
 * Several Workbench windows may each run the bridge. Only one of them - the owner - feeds the
 * shared state at a time, so two windows on two servers cannot fight over the orbit. When the
 * owner goes away (window closed, server changed, renderer crashed), the next window that has a
 * snapshot takes over, or the state goes offline instead of showing stale "live" data.
 */
object AgentHub {
    private const val TAG = "OrcaAgentHub"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val liveSnapshot = MutableStateFlow(AgentSnapshot.EMPTY)
    private val shownSnapshot = MutableStateFlow(AgentSnapshot.EMPTY)
    /** What the spatial UI shows: live data, or labelled sample data in preview mode. */
    val snapshot: StateFlow<AgentSnapshot> = shownSnapshot.asStateFlow()

    private val linkState = MutableStateFlow<LiveLinkState>(LiveLinkState.Offline)
    val link: StateFlow<LiveLinkState> = linkState.asStateFlow()

    private val demoEnabled = MutableStateFlow(false)
    val demo: StateFlow<Boolean> = demoEnabled.asStateFlow()

    private val quietMode = MutableStateFlow(false)
    /** Quiet mode: every visual stays, sounds and pop-up reminders stop. */
    val quiet: StateFlow<Boolean> = quietMode.asStateFlow()

    private val attentionItems = MutableStateFlow<List<AttentionItem>>(emptyList())
    /** Agents waiting on the user, with their attention level; still-asking ones first. */
    val attention: StateFlow<List<AttentionItem>> = attentionItems.asStateFlow()

    private val actionFlow = MutableSharedFlow<AttentionAction>(extraBufferCapacity = 64)
    /** Flashes and chimes. Never replayed to late collectors. */
    val actions: SharedFlow<AttentionAction> = actionFlow.asSharedFlow()

    private val nudgeFlow = MutableSharedFlow<NudgeRequest>(extraBufferCapacity = 8)
    val nudges: SharedFlow<NudgeRequest> = nudgeFlow.asSharedFlow()

    private val focusRequests = MutableSharedFlow<FocusRequest>(extraBufferCapacity = 8)
    val focus: SharedFlow<FocusRequest> = focusRequests.asSharedFlow()

    private val selectRequests = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Agents the Agent Orbit should select (opened from the rail or a reminder without Orca Web). */
    val select: SharedFlow<String> = selectRequests.asSharedFlow()

    /** Number of open Agent Orbit windows; when > 0 they own the (positional) sound cues. */
    private val orbitWindows = MutableStateFlow(0)
    val orbitOpen: StateFlow<Int> = orbitWindows.asStateFlow()
    private var orbitInView = false

    private val tracker = AttentionTracker()
    private val policy = AttentionPolicy()
    private var demoJob: Job? = null

    /** Last snapshot of every Workbench bridge, keyed by its source id; [owner] feeds the UI. */
    private val sourceSnapshots = LinkedHashMap<String, AgentSnapshot>()
    private var owner: String? = null

    private val workbenches = LinkedHashMap<String, WorkbenchPresence>()
    /** Workbench ids, most recently focused last. */
    private val focusOrder = ArrayList<String>()

    init {
        // The attention ladder runs on wall-clock time: escalation, "seen" and snooze expiry.
        scope.launch {
            while (isActive) {
                delay(1_000)
                dispatch(policy.tick(System.currentTimeMillis(), quietMode.value, orbitInView && orbitWindows.value > 0))
                refreshAttention()
            }
        }
    }

    /** A message from the bridge of one Workbench WebView ([sourceId] is unique per WebView). */
    fun onBridgeMessage(sourceId: String, raw: String) {
        val mine = owner == null || owner == sourceId
        when (val message = BridgeProtocol.parse(raw, System.currentTimeMillis())) {
            null -> Log.w(TAG, "Ignored an unrecognized bridge message")
            BridgeMessage.Hello -> if (mine && linkState.value !is LiveLinkState.Live) linkState.value = LiveLinkState.AwaitingPairing
            is BridgeMessage.Failure -> if (mine) {
                Log.w(TAG, "Bridge reported: ${message.message}")
                linkState.value = LiveLinkState.Degraded(message.message)
            }
            is BridgeMessage.Snapshot -> {
                sourceSnapshots[sourceId] = message.snapshot
                when (owner) {
                    null -> adopt(sourceId)
                    sourceId -> applyLive(message.snapshot)
                    else -> Unit
                }
            }
        }
    }

    /** A Workbench WebView stopped feeding status (closed, switched server, crashed or failed). */
    fun releaseSource(sourceId: String) {
        sourceSnapshots.remove(sourceId)
        if (owner != sourceId) return
        owner = null
        val next = sourceSnapshots.keys.firstOrNull()
        if (next != null) {
            adopt(next)
        } else {
            // Nothing live any more: say so instead of showing the last server's agents as live.
            tracker.reset()
            policy.reset()
            liveSnapshot.value = AgentSnapshot.EMPTY
            linkState.value = LiveLinkState.Offline
            if (!demoEnabled.value) publish(AgentSnapshot.EMPTY)
        }
    }

    /** A new owner (possibly another server): its first snapshot is a baseline, not news. */
    private fun adopt(sourceId: String) {
        owner = sourceId
        tracker.reset()
        policy.reset()
        applyLive(sourceSnapshots.getValue(sourceId))
    }

    private fun applyLive(snapshot: AgentSnapshot) {
        liveSnapshot.value = snapshot
        linkState.value = LiveLinkState.Live(snapshot.agents.size)
        if (!demoEnabled.value) publish(snapshot)
    }

    /** A Workbench (re)loaded Orca Web: until the bridge speaks, the runtime is unknown. */
    fun onWorkbenchLoaded() {
        if (linkState.value is LiveLinkState.Offline) linkState.value = LiveLinkState.AwaitingPairing
    }

    fun setDemo(enabled: Boolean) {
        if (demoEnabled.value == enabled) return
        demoEnabled.value = enabled
        demoJob?.cancel()
        if (enabled) {
            val started = SystemClock.elapsedRealtime()
            demoJob = scope.launch {
                while (isActive) {
                    val elapsed = (SystemClock.elapsedRealtime() - started) / 1000
                    publish(DemoAgents.snapshotAt(elapsed, System.currentTimeMillis()))
                    delay(1000)
                }
            }
        } else {
            demoJob = null
            publish(liveSnapshot.value)
        }
    }

    fun setQuiet(enabled: Boolean) {
        quietMode.value = enabled
    }

    /** The Agent Orbit window entered or left the user's field of view. */
    fun setOrbitInView(inView: Boolean) {
        if (orbitInView != inView) Log.i(TAG, "Agent Orbit in view: $inView")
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

    /** The Workbench the user most likely looks at: focused and in view, then in view, then recent. */
    fun preferredWorkbench(connectedOnly: Boolean): String? =
        workbenches.entries
            .filter { !connectedOnly || it.value.connected }
            .maxWithOrNull(
                compareBy<Map.Entry<String, WorkbenchPresence>>(
                    { it.value.focused && it.value.sighted },
                    { it.value.sighted },
                    { focusOrder.indexOf(it.key) },
                    { it.value.primary },
                ),
            )?.key

    /** The user acted on this agent here (selected or opened it): stop asking. */
    fun acknowledge(agentId: String) {
        if (policy.acknowledge(agentId)) refreshAttention()
    }

    /** "Remind me later" for a waiting agent. */
    fun snooze(agentId: String): Boolean {
        val snoozed = policy.snooze(agentId, System.currentTimeMillis())
        if (snoozed) refreshAttention()
        return snoozed
    }

    /**
     * Opens an agent: selects its worktree in the Workbench the user is using ([fromWindow] when
     * the request came from a Workbench), or, without live Orca Web, selects it in the orbit.
     */
    fun open(agentId: String, fromWindow: String? = null): OpenResult {
        acknowledge(agentId)
        val shown = shownSnapshot.value
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return OpenResult.UNKNOWN
        val worktree = agent.worktreeId
        if (shown.source == SnapshotSource.LIVE && worktree != null) {
            val window = fromWindow?.takeIf { workbenches[it]?.connected == true } ?: preferredWorkbench(connectedOnly = true)
            focusRequests.tryEmit(FocusRequest(worktree, window))
            return OpenResult.FOCUSED_IN_WORKBENCH
        }
        selectRequests.tryEmit(agentId)
        return OpenResult.SHOWN_IN_ORBIT
    }

    private fun publish(snapshot: AgentSnapshot) {
        shownSnapshot.value = snapshot
        val now = System.currentTimeMillis()
        dispatch(policy.onSnapshot(snapshot, tracker.observe(snapshot, now), now, quietMode.value))
        refreshAttention()
    }

    private fun dispatch(actions: List<AttentionAction>) {
        actions.forEach { action ->
            // Kinds and counts only: titles and ids stay out of the log.
            Log.i(TAG, "Attention: " + when (action) {
                is AttentionAction.Flash -> "flash ${action.cues.values.groupingBy { it }.eachCount()}"
                is AttentionAction.Chime -> "chime ${action.cue} x${action.count} " +
                    (if (action.agentId == null) "from core" else "from orb") + " volume=${action.volume} reminder=${action.reminder}"
                is AttentionAction.Nudge -> "nudge in ${if (preferredWorkbench(connectedOnly = false) == null) "primary" else "workbench in use"}"
            })
            if (action is AttentionAction.Nudge) {
                nudgeFlow.tryEmit(NudgeRequest(preferredWorkbench(connectedOnly = false), action))
            } else {
                actionFlow.tryEmit(action)
            }
        }
    }

    private fun refreshAttention() {
        val items = policy.items
        if (items != attentionItems.value) attentionItems.value = items
    }
}
