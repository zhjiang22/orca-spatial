package com.example.orcaspatial.p56f38d9d.core

/**
 * Mirror of Orca's `AgentListStatus` union (src/shared/agent-status/presentation/agent-list-status.ts).
 *
 * [rank] reproduces `AGENT_LIST_STATUS_RANK` so the headset orders agents exactly like the desktop
 * Agents list, and [needsYou] reproduces `agentListStatusNeedsYou` so the spatial attention cues
 * agree with the desktop "Needs you" badge.
 */
enum class AgentStatus(val wire: String, val rank: Int) {
    WAITING("waiting", 0),
    BLOCKED("blocked", 1),
    PERMISSION("permission", 2),
    FAILED("failed", 3),
    UNCONFIRMED("unconfirmed", 4),
    WORKING("working", 5),
    MONITORING("monitoring", 6),
    INTERRUPTED("interrupted", 7),
    UNVERIFIABLE("unverifiable", 8),
    DONE("done", 9),
    IDLE("idle", 10);

    val needsYou: Boolean
        get() = this == WAITING || this == BLOCKED || this == PERMISSION

    companion object {
        /** Unknown or missing values are "missing evidence", never a claim of work or completion. */
        fun fromWire(value: String?): AgentStatus =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: UNVERIFIABLE
    }
}

/** Scopes per-host pane keys so agents from multiple remote hosts never collide. */
object HostIds {
    private const val SEPARATOR = "|"

    /** Stable agent id across snapshots: raw [paneKey] when [hostOrigin] is absent, else scoped by origin. */
    fun scope(hostOrigin: String?, paneKey: String): String =
        if (hostOrigin.isNullOrEmpty()) paneKey else "$hostOrigin$SEPARATOR$paneKey"

    /** Human-readable fallback host label derived from an origin or home URL. */
    fun labelFor(urlOrOrigin: String): String = urlOrOrigin
        .removePrefix("http://")
        .removePrefix("https://")
        .removeSuffix("/web-index.html")
        .removeSuffix("/")
}

/** One agent row as the headset shows it. All fields come from the paired Orca runtime. */
data class AgentSummary(
    /** Stable key for the agent (scoped by [hostOrigin] when live); used for identity across snapshots. */
    val id: String,
    val title: String,
    val status: AgentStatus,
    /** Workspace / worktree label the agent works in, when known. */
    val workspace: String? = null,
    /** Unread finished turn, mirrors the desktop list's `unread`. */
    val unread: Boolean = false,
    /** Recency used to order rows inside one status, newest first. */
    val sortAt: Long = 0L,
    /** Coordinator agent id when this agent is a worker (scoped like [id]). */
    val childOf: String? = null,
    /** Orca worktree id the agent runs in; used to focus it in the Workbench. */
    val worktreeId: String? = null,
    /**
     * When the agent entered its current state (Orca's `stateStartedAt`, epoch millis on the
     * host's clock); 0 when unknown. Drives the "waiting for 3 min" clocks.
     */
    val stateSince: Long = 0L,
    /**
     * The user muted notifications for this agent's worktree in Orca. The headset keeps every
     * visual cue for it but plays no sound and shows no pop-up reminder.
     */
    val muted: Boolean = false,
    /**
     * Finished with no live turn, so Orca's "Clear" can take it off the Agents list (Orca's own
     * verdict when the host sends one, else derived from the status).
     */
    val clearable: Boolean = false,
    /** Origin (`scheme://host:port`) of the Orca server this agent comes from; null for demo/unscoped. */
    val hostOrigin: String? = null,
    /** Display label of the host (shown in spatial UI when multiple hosts are active). */
    val hostLabel: String? = null,
    /** Raw pane key on the agent's host, sent back for clear / mark-read commands. */
    val paneKey: String = id,
)

/** Where the snapshot came from; the UI must never present demo data as live data. */
enum class SnapshotSource { NONE, LIVE, DEMO }

data class AgentSnapshot(
    val agents: List<AgentSummary>,
    val source: SnapshotSource,
    /** Milliseconds since epoch when the source published this snapshot. */
    val publishedAt: Long,
    /** Worktrees the host has but did not send (it holds more than the headset asks for). */
    val unloadedWorktrees: Int = 0,
    /** Number of live remote hosts represented in this snapshot (0 for demo / offline). */
    val hostCount: Int = 0,
) {
    val needsYouCount: Int get() = agents.count { it.status.needsYou }

    /** Desktop Agents-list order: attention rank, then newest first, then title for stability. */
    fun ordered(): List<AgentSummary> =
        agents.sortedWith(
            compareBy<AgentSummary> { it.status.rank }
                .thenByDescending { it.sortAt }
                .thenBy { it.title }
                .thenBy { it.id },
        )

    companion object {
        val EMPTY = AgentSnapshot(emptyList(), SnapshotSource.NONE, 0L)
    }
}
