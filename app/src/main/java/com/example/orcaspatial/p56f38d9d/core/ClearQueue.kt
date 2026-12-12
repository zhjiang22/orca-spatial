package com.example.orcaspatial.p56f38d9d.core

/** A clear the user can still take back; the Agent Orbit offers an Undo button for it. */
data class UndoableClear(val agentId: String, val title: String)

/**
 * Clears the user asked for here, from the gesture until Orca confirms them (design §4.2).
 *
 * Clearing changes the user's Orca on every device, and a fling is easy to get wrong. So a clear
 * hides its agent at once but only becomes final after [undoMillis]; until then [undo] takes it
 * back. Final ("committed") is the moment the caller sends the command to Orca, or for sample data
 * simply keeps the agent hidden. A committed clear hides its agent for at most [confirmMillis]
 * while Orca confirms it (the agent then leaves Orca's list); null keeps it hidden until the agent
 * changes. Any clear is dropped, and its agent shows again, when the agent changes meanwhile
 * (another status or, with [newTurnCancels], a new turn) or leaves the list.
 *
 * Times are milliseconds on a clock the caller injects; the app uses a monotonic one.
 */
class ClearQueue(
    private val undoMillis: Long = UNDO_MILLIS,
    private val confirmMillis: Long? = CONFIRM_MILLIS,
    private val newTurnCancels: Boolean = true,
    private val requireClearable: Boolean = false,
) {
    private class Entry(
        val agentId: String,
        val title: String,
        val status: AgentStatus,
        val since: Long,
        val worktree: String?,
        val requestedAt: Long,
    ) {
        /** When the clear became final; -1 while it can still be undone. */
        var committedAt = -1L
        val undoable: Boolean get() = committedAt < 0
    }

    /** In request order, so the most recent clear is last. */
    private val entries = LinkedHashMap<String, Entry>()

    /** Agents to hide: every clear in the queue, whether it can still be undone or not. */
    val hidden: Set<String> get() = entries.keys

    val size: Int get() = entries.size

    fun isNotEmpty(): Boolean = entries.isNotEmpty()

    /** Starts clearing [agent]: hidden from now on, final after the undo window. False if already queued. */
    fun request(agent: AgentSummary, now: Long): Boolean {
        if (agent.id in entries || (requireClearable && !agent.clearable)) return false
        entries[agent.id] = Entry(agent.id, agent.title, agent.status, agent.stateSince, agent.worktreeId, now)
        return true
    }

    /** Takes back a clear that is not final yet; its agent shows again. */
    fun undo(agentId: String): Boolean {
        val entry = entries[agentId]?.takeIf { it.undoable } ?: return false
        entries.remove(entry.agentId)
        return true
    }

    /**
     * Makes final every clear whose undo window has ended by [now] and returns their agent ids,
     * oldest first: for live data, the commands to send now. The confirmation wait starts here.
     */
    fun commitDue(now: Long): List<String> {
        val due = entries.values.filter { it.undoable && now - it.requestedAt >= undoMillis }
        due.forEach { it.committedAt = now }
        return due.map { it.agentId }
    }

    /**
     * Brings the queue up to date with the agents the source lists now: drops clears whose agent
     * changed or left, and final ones Orca did not confirm in time. Returns how many of the dropped
     * clears could still have been undone: those are cancelled and never become final.
     */
    data class Reconciliation(val cancelled: Int = 0, val timedOut: Int = 0)

    fun reconcile(agents: List<AgentSummary>, now: Long): Int = reconcileResult(agents, now).cancelled

    /** Resolve changes before testing the deadline: a confirmation at the boundary is not a failure. */
    fun reconcileResult(agents: List<AgentSummary>, now: Long): Reconciliation {
        if (entries.isEmpty()) return Reconciliation()
        val byId = agents.associateBy { it.id }
        var cancelled = 0
        var timedOut = 0
        val iterator = entries.values.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val agent = byId[entry.agentId]
            val changed = agent == null || agent.status != entry.status ||
                (newTurnCancels && agent.stateSince != entry.since) ||
                (requireClearable && (entry.worktree != agent.worktreeId || (entry.undoable && !agent.clearable)))
            val unconfirmed = !entry.undoable && confirmMillis != null && now - entry.committedAt >= confirmMillis
            if (changed || unconfirmed) {
                if (entry.undoable) cancelled++
                else if (!changed && unconfirmed) timedOut++
                iterator.remove()
            }
        }
        return Reconciliation(cancelled, timedOut)
    }

    /** Only remove the exact committed operation, never an outstanding undo. */
    fun reject(id: String): Boolean {
        if (entries[id]?.undoable != false) return false
        entries.remove(id)
        return true
    }

    data class Takeover(val cancelled: Int, val resolved: Int, val committed: Int)

    /** Untrusted data cannot confirm removal or authorize a write; sent operations keep their deadline. */
    fun retainForTakeover(agents: List<AgentSummary>, trusted: Boolean = true): Takeover {
        val byId = agents.associateBy { it.id }
        var cancelled = 0
        var resolved = 0
        var committed = 0
        entries.values.removeAll { entry ->
            if (!trusted) {
                if (entry.undoable) cancelled++ else committed++
                return@removeAll entry.undoable
            }
            val agent = byId[entry.agentId]
            val changed = agent == null || entry.worktree != agent.worktreeId ||
                agent.status != entry.status || agent.stateSince != entry.since
            when {
                agent == null || (!entry.undoable && changed) -> { resolved++; true }
                entry.undoable && (changed || entry.since <= 0 || !agent.clearable) -> { cancelled++; true }
                else -> { if (!entry.undoable) committed++; false }
            }
        }
        return Takeover(cancelled, resolved, committed)
    }

    /** The most recent clear that can still be undone, if any. */
    fun latestUndoable(): UndoableClear? =
        entries.values.lastOrNull { it.undoable }?.let { UndoableClear(it.agentId, it.title) }

    /** When the next undo window or confirmation wait ends; null when nothing is waiting on time. */
    fun nextDeadline(): Long? = entries.values.mapNotNull { entry ->
        when {
            entry.undoable -> entry.requestedAt + undoMillis
            confirmMillis != null -> entry.committedAt + confirmMillis
            else -> null
        }
    }.minOrNull()

    /**
     * Orca refused a clear (it does not say which): forget every final clear so those agents show
     * again. Clears still in their undo window stay. Returns whether anything was forgotten.
     */
    fun forgetCommitted(): Boolean {
        val before = entries.size
        entries.values.removeAll { !it.undoable }
        return entries.size != before
    }

    /** Forgets everything (the source changed, or a new sample preview starts). */
    fun clear() {
        entries.clear()
    }

    companion object {
        /** How long a clear can be taken back before it becomes final. */
        const val UNDO_MILLIS = 5_000L
        /** How long a cleared agent stays hidden after the command went out, waiting for Orca to confirm. */
        const val CONFIRM_MILLIS = 15_000L
    }
}
