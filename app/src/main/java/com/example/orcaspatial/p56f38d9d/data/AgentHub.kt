package com.example.orcaspatial.p56f38d9d.data

import android.os.SystemClock
import android.util.Log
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
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.core.UndoableClear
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

/**
 * A command for the Orca Web page of one Workbench: the one whose server the headset follows.
 * Only pane keys (and a host timestamp) cross into the page.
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
    /** Statuses Orca's "Clear" accepts and "read" applies to: the turn is over. */
    private val FINISHED = setOf(AgentStatus.DONE, AgentStatus.FAILED, AgentStatus.INTERRUPTED, AgentStatus.UNCONFIRMED)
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

    private val commandFlow = MutableSharedFlow<WorkbenchCommand>(extraBufferCapacity = 8)
    /**
     * Clear / mark-read commands for the owning Workbench's Orca Web. Sent only for something the
     * user did (a gesture, a button, an accessibility action): they change the user's Orca.
     */
    val commands: SharedFlow<WorkbenchCommand> = commandFlow.asSharedFlow()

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

    /** What [publish] last received, before agents cleared here were hidden. */
    private var unfiltered: AgentSnapshot = AgentSnapshot.EMPTY
    /**
     * Live agents cleared here, as they looked then. Each is hidden at once, but its command goes
     * to Orca only when its undo window ends; it then stays hidden until Orca confirms the clear
     * (the agent leaves its list), the agent changes (a new turn), or the confirmation wait ends.
     */
    private val pendingClears = ClearQueue()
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
            is BridgeMessage.Command -> if (mine) {
                Log.i(TAG, "Command ${message.method}: " + if (message.ok) "ok" else "failed (${message.code ?: "no code"})")
                if (!message.ok && message.method == "agentActivity.clear" && pendingClears.forgetCommitted()) {
                    // Orca refused: show the agents sent to it again (clears still in their undo window stay).
                    if (!demoEnabled.value) publish(liveSnapshot.value)
                }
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
            pendingClears.clear()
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
        pendingClears.clear()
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
        // A new preview starts with every sample agent (some never change status by themselves).
        demoCleared.clear()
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
        markRead(agentId)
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

    /** Whether an agent can be cleared from Orca's list here: finished, and live (or sample data). */
    fun canClear(agent: AgentSummary): Boolean = when (shownSnapshot.value.source) {
        SnapshotSource.LIVE -> agent.clearable && owner != null
        SnapshotSource.DEMO -> agent.status in FINISHED
        SnapshotSource.NONE -> false
    }

    /**
     * Clears a finished agent from Orca's Agents list, like Orca's own "Clear". It changes the
     * user's Orca on every device, so only a gesture, button or accessibility action calls it.
     * The orb leaves at once, but the command waits out an undo window ([undoClear]). The hub's
     * own timer sends it, so closing the Agent Orbit meanwhile does not drop it. In preview mode
     * the sample agent is hidden locally instead.
     */
    fun clear(agentId: String): Boolean {
        val shown = unfiltered
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return false
        if (!canClear(agent)) return false
        val queue = when (shown.source) {
            SnapshotSource.LIVE -> if (owner != null) pendingClears else return false
            SnapshotSource.DEMO -> demoCleared
            SnapshotSource.NONE -> return false
        }
        if (queue.request(agent, clearClock())) {
            Log.i(TAG, "Clear requested (${shown.source.name.lowercase()}), final in ${ClearQueue.UNDO_MILLIS / 1000} s unless undone")
            publish(shown)
            scheduleClearCheck()
        }
        return true
    }

    /** Takes back a clear whose undo window is still open: the agent shows again and Orca is never told. */
    fun undoClear(agentId: String): Boolean {
        val shown = unfiltered
        val queue = if (shown.source == SnapshotSource.DEMO) demoCleared else pendingClears
        if (!queue.undo(agentId)) return false
        Log.i(TAG, "Clear undone (${shown.source.name.lowercase()})")
        publish(shown)
        scheduleClearCheck()
        return true
    }

    /** Clears are timed on a monotonic clock, so a wall-clock change cannot stretch an undo window. */
    private fun clearClock(): Long = SystemClock.elapsedRealtime()

    private fun scheduleClearCheck() {
        clearTimer?.cancel()
        clearTimer = null
        val next = listOfNotNull(pendingClears.nextDeadline(), demoCleared.nextDeadline()).minOrNull() ?: return
        clearTimer = scope.launch {
            delay((next - clearClock()).coerceAtLeast(0L))
            clearTimer = null
            onClearDeadline()
        }
    }

    /**
     * An undo window or a confirmation wait ended: send the clears that are now final, and show
     * again the agents whose clear Orca never confirmed.
     */
    private fun onClearDeadline() {
        val now = clearClock()
        val live = liveSnapshot.value
        val before = pendingClears.size
        // Live snapshots are not published in preview mode: catch up before sending anything.
        val cancelled = pendingClears.reconcile(live.agents, now)
        if (cancelled > 0) Log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
        val due = pendingClears.commitDue(now)
        val source = owner
        if (due.isNotEmpty() && source != null) {
            // Pane keys only.
            due.forEach { commandFlow.tryEmit(WorkbenchCommand(source, WorkbenchCommand.Action.CLEAR, listOf(it))) }
            Log.i(TAG, "Clear sent x${due.size}")
        }
        val kept = demoCleared.commitDue(now)
        if (kept.isNotEmpty()) Log.i(TAG, "Sample clear final x${kept.size}")
        if (pendingClears.size != before && !demoEnabled.value) {
            publish(live)
        } else {
            refreshUndo(shownSnapshot.value.source)
        }
        scheduleClearCheck()
    }

    private fun refreshUndo(source: SnapshotSource) {
        val latest = (if (source == SnapshotSource.DEMO) demoCleared else pendingClears).latestUndoable()
        if (undoState.value != latest) undoState.value = latest
    }

    /**
     * The user looked at a finished agent here (selected or opened it): mark that turn read in
     * Orca too, so the desktop stops showing it as new. Live data only.
     */
    fun markRead(agentId: String) {
        val shown = shownSnapshot.value
        if (shown.source != SnapshotSource.LIVE) return
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return
        if (!agent.unread || agent.status !in FINISHED) return
        val source = owner ?: return
        // Up to the turn the headset showed: a newer turn that arrived meanwhile stays unread.
        commandFlow.tryEmit(WorkbenchCommand(source, WorkbenchCommand.Action.MARK_READ, listOf(agentId), agent.stateSince))
        Log.i(TAG, "Mark read requested")
    }

    private fun publish(snapshot: AgentSnapshot) {
        unfiltered = snapshot
        val now = System.currentTimeMillis()
        val visible = hideCleared(snapshot, now)
        shownSnapshot.value = visible
        // News is judged on everything the source sent: an agent hidden for a moment (a clear in
        // flight) is not "new" when it shows again.
        dispatch(policy.onSnapshot(visible, tracker.observe(snapshot, now), now, quietMode.value))
        refreshAttention()
    }

    /**
     * Hides agents cleared here until Orca confirms it (or, for samples, their status changes); a
     * clear whose agent changed is dropped. Keeps the undo prompt in step. Clears run on
     * [clearClock], not on the wall-clock [now] the rest of [publish] uses.
     */
    private fun hideCleared(snapshot: AgentSnapshot, @Suppress("UNUSED_PARAMETER") now: Long): AgentSnapshot {
        val queue = if (snapshot.source == SnapshotSource.DEMO) demoCleared else pendingClears
        val cancelled = queue.reconcile(snapshot.agents, clearClock())
        if (cancelled > 0) Log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
        refreshUndo(snapshot.source)
        val hidden = queue.hidden
        return if (hidden.isEmpty()) snapshot else snapshot.copy(agents = snapshot.agents.filter { it.id !in hidden })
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
