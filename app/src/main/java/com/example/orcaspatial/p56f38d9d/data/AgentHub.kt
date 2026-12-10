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

/** Where a Workbench window is and what it shows; used to route reminders and "open" requests. */
data class WorkbenchPresence(
    val primary: Boolean,
    /** Shows Orca Web rather than the connect page. */
    val connected: Boolean,
    /** Inside the user's field of view. */
    val sighted: Boolean,
    val focused: Boolean,
    /** Origin (`scheme://host:port`) of the Orca server it shows; null on the connect page. */
    val origin: String? = null,
)

/**
 * Select a worktree in Orca Web in one Workbench window (null: the primary Workbench). The hub
 * sends it only to a window showing the agent's server; that window tells the user if Orca Web
 * still cannot find the worktree.
 */
data class FocusRequest(val worktreeId: String, val windowId: String?)

/**
 * Show a reminder in one Workbench window (null: the primary Workbench). [sample]: it is about
 * sample agents (preview mode), and the Workbench must say so.
 */
data class NudgeRequest(val windowId: String?, val nudge: AttentionAction.Nudge, val sample: Boolean = false)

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
 *
 * Live agents and sample agents (preview mode) each have their own attention ladder. The live one
 * keeps following the owner even while samples show, so a preview never hides a real agent that
 * needs the user: a request or a reminder from it ends the preview ([PreviewInterruption]).
 */
object AgentHub {
    private const val TAG = "OrcaAgentHub"
    /** Statuses Orca's "Clear" accepts and "read" applies to: the turn is over. */
    private val FINISHED = setOf(AgentStatus.DONE, AgentStatus.FAILED, AgentStatus.INTERRUPTED, AgentStatus.UNCONFIRMED)
    /** Clocks, log and dispatcher: always [HubEnvironment.device] in the app; see [resetForTest]. */
    private var env = HubEnvironment.device()
    private var scope = CoroutineScope(SupervisorJob() + env.dispatcher)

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

    /**
     * The attention ladder of the live agents. It follows the owner's snapshots and the 1 s clock
     * behind a preview too, where what it asks for can end the preview ([interruptPreview]).
     */
    private val liveLadder = Ladder()
    /** The attention ladder of the sample agents: it runs during a preview and is empty otherwise. */
    private val sampleLadder = Ladder()
    private var demoJob: Job? = null

    /** Last snapshot of every Workbench bridge, keyed by its source id; [owner] feeds the UI. */
    private val sourceSnapshots = LinkedHashMap<String, AgentSnapshot>()
    private var owner: String? = null
    /** Whether each source's bridge still vouches for its last snapshot; see [checkLink]. */
    private val linkHealth = LinkHealth()
    /** Workspaces the owner's last snapshot left out at the agent cap (logged when it changes). */
    private var cappedWorktrees = 0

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
    /** Origin of the Orca Web behind each bridge source id, so "open" reaches the owner's server. */
    private val sourceOrigins = HashMap<String, String>()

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

    /**
     * Advances the ladder on show, and behind a preview the live one too: as if it were on show,
     * except that no live agent counts as seen in an orbit that shows samples. A request or a
     * reminder it comes to ends the preview ([interruptPreview]); the samples' ladder ends with it.
     */
    private fun tickLadders() {
        val now = env.wallMillis()
        val quiet = quietMode.value
        val inView = orbitInView && orbitWindows.value > 0
        if (demoEnabled.value) {
            val behind = liveLadder.policy.tick(now, quiet, orbitInView = false)
            if (!interruptPreview(behind)) dispatch(sampleLadder.policy.tick(now, quiet, inView))
        } else {
            dispatch(liveLadder.policy.tick(now, quiet, inView))
        }
        refreshAttention()
    }

    /** A message from the bridge of one Workbench WebView ([sourceId] is unique per WebView). */
    fun onBridgeMessage(sourceId: String, raw: String) {
        val mine = owner == null || owner == sourceId
        val now = env.monotonicMillis()
        when (val message = BridgeProtocol.parse(raw, env.wallMillis())) {
            null -> env.log.w(TAG, "Ignored an unrecognized bridge message")
            BridgeMessage.Hello -> if (mine && linkState.value !is LiveLinkState.Live) linkState.value = LiveLinkState.AwaitingPairing
            // A read with nothing new: the source's last snapshot is still current.
            BridgeMessage.Heartbeat -> if (sourceId in sourceSnapshots) {
                linkHealth.onAlive(sourceId, now)
                if (owner == sourceId) checkLink(now)
            }
            is BridgeMessage.Failure -> {
                if (sourceId in sourceSnapshots) linkHealth.onFailure(sourceId, message.code)
                if (mine) {
                    // The error code only: the page's error text never reaches the log.
                    env.log.w(TAG, "Bridge error: ${message.code}")
                    linkState.value = LiveLinkState.Degraded(message.code)
                }
            }
            is BridgeMessage.Command -> if (mine) {
                env.log.i(TAG, "Command ${message.method}: " + if (message.ok) "ok" else "failed (${message.code ?: "no code"})")
                if (!message.ok && message.method == "agentActivity.clear" && pendingClears.forgetCommitted()) {
                    // Orca refused: show the agents sent to it again (clears still in their undo window stay).
                    if (!demoEnabled.value) publish(liveSnapshot.value)
                }
            }
            is BridgeMessage.Snapshot -> {
                sourceSnapshots[sourceId] = message.snapshot
                linkHealth.onAlive(sourceId, now)
                when (owner) {
                    null -> adopt(sourceId)
                    sourceId -> applyLive(message.snapshot)
                    else -> Unit
                }
                if (owner == sourceId && message.cappedWorktrees != cappedWorktrees) {
                    cappedWorktrees = message.cappedWorktrees
                    // Counts only. Those workspaces show in the "not loaded" count.
                    if (cappedWorktrees > 0) {
                        env.log.w(TAG, "Agent cap reached: ${message.snapshot.agents.size} agents shown, $cappedWorktrees workspaces left out")
                    }
                }
            }
        }
    }

    /**
     * Keeps the owner's link state honest, by the rules in [LinkHealth]: degraded while its bridge
     * reports errors or has been silent too long, live again once it reads successfully. Runs on
     * the 1 s clock and whenever the owner's bridge speaks.
     */
    private fun checkLink(now: Long = env.monotonicMillis()) {
        linkHealth.retain(sourceSnapshots.keys)
        val source = owner ?: return
        val current = linkState.value
        // Offline and "waiting for pairing" say nothing about the freshness of a snapshot.
        if (current !is LiveLinkState.Live && current !is LiveLinkState.Degraded) return
        val next = when (val verdict = linkHealth.verdict(source, now)) {
            LinkHealth.Verdict.Live -> LiveLinkState.Live(liveSnapshot.value.agents.size)
            is LinkHealth.Verdict.Failed -> LiveLinkState.Degraded(verdict.code)
            LinkHealth.Verdict.Stale -> LiveLinkState.Degraded(LinkHealth.STALE)
        }
        if (next == current) return
        if (next is LiveLinkState.Live) {
            env.log.i(TAG, "Link live again")
        } else if (current is LiveLinkState.Live) {
            env.log.w(TAG, "Link degraded: ${(next as LiveLinkState.Degraded).message}")
        }
        linkState.value = next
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
            // The live ladder goes too; a preview on show carries on with its own.
            liveLadder.reset()
            pendingClears.clear()
            liveSnapshot.value = AgentSnapshot.EMPTY
            linkState.value = LiveLinkState.Offline
            if (!demoEnabled.value) publish(AgentSnapshot.EMPTY)
        }
    }

    /** A new owner (possibly another server): its first snapshot is a baseline, not news. */
    private fun adopt(sourceId: String) {
        owner = sourceId
        liveLadder.reset()
        pendingClears.clear()
        // Live data takes over from a preview (say one started on the connect page before
        // pairing): sample agents must never stand in for the real ones. The user can still turn
        // them on again from the Agent Orbit's toolbar.
        if (demoEnabled.value) {
            stopDemo()
            env.log.i(TAG, "Sample agents off: live data took over")
        }
        applyLive(sourceSnapshots.getValue(sourceId))
        // Its snapshot may be old: its bridge may have failed or gone silent since (LinkHealth).
        checkLink()
    }

    private fun applyLive(snapshot: AgentSnapshot) {
        liveSnapshot.value = snapshot
        linkState.value = LiveLinkState.Live(snapshot.agents.size)
        if (demoEnabled.value) {
            // Behind a preview the live ladder follows on, out of sight; a request ends the preview.
            interruptPreview(liveLadder.observe(snapshot, hideCleared(snapshot), env.wallMillis(), quietMode.value))
        } else {
            publish(snapshot)
        }
    }

    /** A Workbench (re)loaded Orca Web: until the bridge speaks, the runtime is unknown. */
    fun onWorkbenchLoaded() {
        if (linkState.value is LiveLinkState.Offline) linkState.value = LiveLinkState.AwaitingPairing
    }

    /**
     * Sample agents on or off, as the user chose. A live source that takes over later ends the
     * preview ([adopt]), and so does a live agent that needs the user ([interruptPreview]);
     * otherwise it stays on until the user turns it off.
     */
    fun setDemo(enabled: Boolean) {
        if (demoEnabled.value == enabled) return
        if (enabled) startDemo() else endPreview()
    }

    private fun startDemo() {
        demoEnabled.value = true
        // A new preview starts with every sample agent (some never change status by themselves),
        // and with an empty ladder of its own: its first sample snapshot is a baseline.
        demoCleared.clear()
        demoJob?.cancel()
        val started = env.monotonicMillis()
        // Sample times count from here: a wall clock read at every tick drifts against the
        // monotonic one that paces the script, and would move a waiting sample's state clock.
        val startedAt = env.wallMillis()
        demoJob = scope.launch {
            while (isActive) {
                val elapsed = (env.monotonicMillis() - started) / 1000
                publish(DemoAgents.snapshotAt(elapsed, startedAt))
                delay(1000)
            }
        }
    }

    /** Stops the sample feed and forgets its ladder; the caller shows what to show instead. */
    private fun stopDemo() {
        demoEnabled.value = false
        sampleLadder.reset()
        demoCleared.clear()
        demoJob?.cancel()
        demoJob = null
    }

    /**
     * Ends a preview: the live agents show again, with the attention the live ladder kept for them
     * behind it (level, request time, handled, snoozed). What they did meanwhile is no news now.
     */
    private fun endPreview() {
        stopDemo()
        show(liveSnapshot.value)
        refreshAttention()
    }

    /**
     * What the live ladder asked for behind a preview. Samples must never hide a real agent that
     * needs the user: a request or a reminder ([PreviewInterruption]) ends the preview, then goes
     * out as if there had been no preview. Anything else (finishes and failures) is dropped; the
     * live agents show it, without a cue, once the preview ends. Returns whether it ended.
     */
    private fun interruptPreview(actions: List<AttentionAction>): Boolean {
        val interruption = PreviewInterruption.of(actions) ?: return false
        // The reason and counts only.
        env.log.i(
            TAG,
            "Sample agents off: live agents need you " +
                "(requests x${interruption.requests}, reminders x${interruption.reminders})",
        )
        endPreview()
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
    fun registerSource(sourceId: String, origin: String) {
        sourceOrigins[sourceId] = origin
    }

    /** The WebView behind [sourceId] was destroyed (call [releaseSource] too). */
    fun unregisterSource(sourceId: String) {
        sourceOrigins.remove(sourceId)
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
        )
    }

    /** The user acted on this agent here (selected or opened it): stop asking. */
    fun acknowledge(agentId: String) {
        if (shownLadder().policy.acknowledge(agentId)) refreshAttention()
    }

    /** "Remind me later" for a waiting agent. */
    fun snooze(agentId: String): Boolean {
        val snoozed = shownLadder().policy.snooze(agentId, env.wallMillis())
        if (snoozed) refreshAttention()
        return snoozed
    }

    /**
     * Opens an agent: selects its worktree in a Workbench showing the agent's server - [fromWindow]
     * when the request came from a Workbench on that server, else the one the user most likely
     * uses. Without live Orca Web, or when no Workbench shows that server, selects it in the orbit.
     */
    fun open(agentId: String, fromWindow: String? = null): OpenResult {
        acknowledge(agentId)
        markRead(agentId)
        val shown = shownSnapshot.value
        val agent = shown.agents.firstOrNull { it.id == agentId } ?: return OpenResult.UNKNOWN
        val worktree = agent.worktreeId
        if (shown.source == SnapshotSource.LIVE && worktree != null) {
            // Live agents come from the owner's Orca: a window on another server cannot find them.
            val window = WorkbenchRouting.forSource(owner?.let { sourceOrigins[it] }, fromWindow, workbenchWindows())
            if (window != null) {
                focusRequests.tryEmit(FocusRequest(worktree, window))
                return OpenResult.FOCUSED_IN_WORKBENCH
            }
            env.log.i(TAG, "Open: no Workbench shows the agent's server, selecting it in the orbit")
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
            env.log.i(TAG, "Clear requested (${shown.source.name.lowercase()}), final in ${ClearQueue.UNDO_MILLIS / 1000} s unless undone")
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
        env.log.i(TAG, "Clear undone (${shown.source.name.lowercase()})")
        publish(shown)
        scheduleClearCheck()
        return true
    }

    /** Clears are timed on a monotonic clock, so a wall-clock change cannot stretch an undo window. */
    private fun clearClock(): Long = env.monotonicMillis()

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
        // Catch up before sending anything: live snapshots behind a preview are tracked but not
        // shown, and a final clear Orca has not confirmed in time is dropped on the clock alone.
        val cancelled = pendingClears.reconcile(live.agents, now)
        if (cancelled > 0) env.log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
        val due = pendingClears.commitDue(now)
        val source = owner
        if (due.isNotEmpty() && source != null) {
            // Pane keys only.
            due.forEach { commandFlow.tryEmit(WorkbenchCommand(source, WorkbenchCommand.Action.CLEAR, listOf(it))) }
            env.log.i(TAG, "Clear sent x${due.size}")
        }
        val kept = demoCleared.commitDue(now)
        if (kept.isNotEmpty()) env.log.i(TAG, "Sample clear final x${kept.size}")
        if (pendingClears.size != before && !demoEnabled.value) {
            publish(live)
        } else {
            refreshUndo()
        }
        scheduleClearCheck()
    }

    /** The undo prompt offers the latest clear of what is on show: sample agents in preview mode, else live ones. */
    private fun refreshUndo() {
        val latest = (if (demoEnabled.value) demoCleared else pendingClears).latestUndoable()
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
        env.log.i(TAG, "Mark read requested")
    }

    /** Shows [snapshot] and runs it through the ladder of its feed: the sample agents' or the live one. */
    private fun publish(snapshot: AgentSnapshot) {
        val visible = show(snapshot)
        val ladder = if (snapshot.source == SnapshotSource.DEMO) sampleLadder else liveLadder
        dispatch(ladder.observe(snapshot, visible, env.wallMillis(), quietMode.value))
        refreshAttention()
    }

    /** Puts [snapshot] on show, without the agents cleared here; returns what shows. */
    private fun show(snapshot: AgentSnapshot): AgentSnapshot {
        unfiltered = snapshot
        val visible = hideCleared(snapshot)
        shownSnapshot.value = visible
        return visible
    }

    /**
     * Hides agents cleared here until Orca confirms it (or, for samples, their status changes); a
     * clear whose agent changed is dropped. Keeps the undo prompt in step with what is on show.
     * Clears run on [clearClock], not on the wall clock of the attention ladders.
     */
    private fun hideCleared(snapshot: AgentSnapshot): AgentSnapshot {
        val queue = if (snapshot.source == SnapshotSource.DEMO) demoCleared else pendingClears
        val cancelled = queue.reconcile(snapshot.agents, clearClock())
        if (cancelled > 0) env.log.i(TAG, "Clear cancelled x$cancelled: the agent changed or left")
        refreshUndo()
        val hidden = queue.hidden
        return if (hidden.isEmpty()) snapshot else snapshot.copy(agents = snapshot.agents.filter { it.id !in hidden })
    }

    private fun dispatch(actions: List<AttentionAction>) {
        actions.forEach { action ->
            // Kinds and counts only: titles and ids stay out of the log.
            env.log.i(TAG, "Attention: " + when (action) {
                is AttentionAction.Flash -> "flash ${action.cues.values.groupingBy { it }.eachCount()}"
                is AttentionAction.Chime -> "chime ${action.cue} x${action.count} " +
                    (if (action.agentId == null) "from core" else "from orb") + " volume=${action.volume} reminder=${action.reminder}"
                is AttentionAction.Nudge ->
                    "nudge x${action.count} in ${if (preferredWorkbench(connectedOnly = false) == null) "primary" else "workbench in use"}"
            })
            if (action is AttentionAction.Nudge) {
                // Only the ladder on show dispatches (the live one ends a preview first), so a
                // pop-up is about sample agents exactly when they show.
                val sample = shownSnapshot.value.source == SnapshotSource.DEMO
                nudgeFlow.tryEmit(NudgeRequest(preferredWorkbench(connectedOnly = false), action, sample))
            } else {
                actionFlow.tryEmit(action)
            }
        }
    }

    private fun refreshAttention() {
        val items = shownLadder().policy.items
        if (items != attentionItems.value) attentionItems.value = items
    }

    /** The ladder of what is on show: the sample agents' in preview mode, else the live one. */
    private fun shownLadder(): Ladder = if (demoEnabled.value) sampleLadder else liveLadder

    /** One attention ladder: [AttentionTracker] finds the news in a feed, [AttentionPolicy] escalates it. */
    private class Ladder {
        private val tracker = AttentionTracker()
        val policy = AttentionPolicy()

        /**
         * Runs one snapshot of the feed through the ladder. News is judged on everything the
         * source sent ([sent]): an agent hidden for a moment (a clear in flight) is not "new" when
         * it shows again. The ladder itself follows the agents not hidden ([visible]).
         */
        fun observe(sent: AgentSnapshot, visible: AgentSnapshot, now: Long, quiet: Boolean): List<AttentionAction> =
            policy.onSnapshot(visible, tracker.observe(sent, now), now, quiet)

        fun reset() {
            tracker.reset()
            policy.reset()
        }
    }

    /**
     * Unit tests only: the hub as a new process has it, running on [environment]. Cancels every
     * timer of the old environment (the 1 s clock, the sample feed, the clear timer), forgets every
     * source, window and clear, and starts the 1 s clock again. Keep it in step with the state above.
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
        demoEnabled.value = false
        quietMode.value = false
        attentionItems.value = emptyList()
        orbitWindows.value = 0
        orbitInView = false
        liveLadder.reset()
        sampleLadder.reset()
        sourceSnapshots.clear()
        owner = null
        linkHealth.retain(emptySet())
        cappedWorktrees = 0
        unfiltered = AgentSnapshot.EMPTY
        pendingClears.clear()
        demoCleared.clear()
        undoState.value = null
        workbenches.clear()
        focusOrder.clear()
        sourceOrigins.clear()
        startClock()
    }
}
