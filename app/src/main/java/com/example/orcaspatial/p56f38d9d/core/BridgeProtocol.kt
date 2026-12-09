package com.example.orcaspatial.p56f38d9d.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Messages the in-page bridge script posts to the native shell. */
sealed interface BridgeMessage {
    /** The script found Orca Web's runtime API (the page is paired and running). */
    data object Hello : BridgeMessage
    data class Snapshot(val snapshot: AgentSnapshot) : BridgeMessage
    data class Failure(val message: String) : BridgeMessage
    /** Outcome of a command the headset sent (clear, mark read); carries no pane keys. */
    data class Command(val method: String, val ok: Boolean, val code: String?) : BridgeMessage
}

/**
 * Parses messages from `orca-bridge.js`.
 *
 * The script forwards a compact projection of Orca's `worktree.ps` result. Each agent row may carry
 * `activity`, the desktop Agents-list verdict (`AgentListVerdict`); when present it is authoritative
 * because it is exactly what the desktop list shows. Hosts send it only while a phone is paired,
 * so without it the headset rebuilds the same answers itself: the status from `state` and the main
 * turn's `outcome`, unread from the pane's read mark, and "cleared" from its clear cutoff.
 */
object BridgeProtocol {
    const val VERSION = 1
    /** Upper bound on a message we are willing to parse (a page bug must not exhaust memory). */
    const val MAX_MESSAGE_CHARS = 2_000_000
    private const val MAX_AGENTS = 500

    fun parse(raw: String, nowMillis: Long): BridgeMessage? {
        if (raw.length > MAX_MESSAGE_CHARS) return BridgeMessage.Failure("bridge message too large")
        val obj = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return null
        }
        if (obj.optInt("v", -1) != VERSION) return null
        return when (obj.optString("type")) {
            "orca-spatial/hello" -> BridgeMessage.Hello
            "orca-spatial/error" -> BridgeMessage.Failure(obj.optString("message").take(300).ifBlank { "unknown error" })
            "orca-spatial/snapshot" -> {
                val publishedAt = obj.optLong("publishedAt", nowMillis).takeIf { it > 0 } ?: nowMillis
                val worktrees = obj.optJSONArray("worktrees")
                val sent = worktrees?.length() ?: 0
                val unloaded = if (obj.optBoolean("truncated", false)) (obj.optInt("totalCount", 0) - sent).coerceAtLeast(0) else 0
                BridgeMessage.Snapshot(AgentSnapshot(parseWorktrees(worktrees), SnapshotSource.LIVE, publishedAt, unloaded))
            }
            "orca-spatial/command" -> BridgeMessage.Command(
                method = obj.optString("method").take(80),
                ok = obj.optBoolean("ok", false),
                code = obj.optStringOrNull("code")?.take(80),
            )
            else -> null
        }
    }

    private fun parseWorktrees(worktrees: JSONArray?): List<AgentSummary> {
        if (worktrees == null) return emptyList()
        val agents = LinkedHashMap<String, AgentSummary>()
        for (i in 0 until worktrees.length()) {
            val wt = worktrees.optJSONObject(i) ?: continue
            if (wt.optBoolean("isArchived", false)) continue
            val worktreeId = wt.optStringOrNull("worktreeId")
            val workspace = wt.optStringOrNull("displayName") ?: wt.optStringOrNull("branch")
            val muted = wt.optBoolean("muted", false)
            val rows = wt.optJSONArray("agents") ?: continue
            for (j in 0 until rows.length()) {
                if (agents.size >= MAX_AGENTS) return agents.values.toList()
                val row = rows.optJSONObject(j) ?: continue
                val agent = parseAgent(row, worktreeId, workspace, muted) ?: continue
                // Pane keys are unique per host; keep the first occurrence if a host repeats one.
                agents.putIfAbsent(agent.id, agent)
            }
        }
        return agents.values.toList()
    }

    private fun parseAgent(row: JSONObject, worktreeId: String?, workspace: String?, muted: Boolean): AgentSummary? {
        val paneKey = row.optStringOrNull("paneKey") ?: return null
        val activity = row.optJSONObject("activity")
        val fallbackTitle = row.optStringOrNull("displayName")
            ?: row.optStringOrNull("taskTitle")
            ?: row.optStringOrNull("conversationName")
            ?: row.optStringOrNull("agentType")?.replaceFirstChar { it.uppercase() }
            ?: "Agent"
        if (activity != null) {
            // The desktop list hides unlisted panes; so does the headset.
            if (!activity.optBoolean("listed", false)) return null
            return AgentSummary(
                id = paneKey,
                title = activity.optStringOrNull("title") ?: fallbackTitle,
                status = AgentStatus.fromWire(activity.optStringOrNull("status")),
                workspace = workspace,
                unread = activity.optBoolean("unread", false),
                sortAt = activity.optLong("sortAt", row.optLong("updatedAt", 0L)),
                childOf = activity.optStringOrNull("childOf") ?: row.optStringOrNull("parentPaneKey"),
                worktreeId = worktreeId,
                stateSince = stateSince(row),
                muted = muted,
                clearable = activity.optBoolean("clearable", false),
            )
        }
        // No verdict from the host: rebuild the desktop list's answer from the raw row and marks.
        val since = stateSince(row)
        val clearedAt = row.optLong("clearedAt", 0L).coerceAtLeast(0L)
        // Cleared on some device and nothing new since: the desktop list no longer shows it.
        if (clearedAt > 0L && since in 1..clearedAt) return null
        val status = statusFromState(row)
        val readAt = row.optLong("readAt", 0L).coerceAtLeast(0L)
        val state = row.optString("state")
        return AgentSummary(
            id = paneKey,
            title = fallbackTitle,
            status = status,
            workspace = workspace,
            unread = since > 0L && since > readAt && (state == "done" || state == "waiting" || state == "blocked"),
            sortAt = row.optLong("updatedAt", 0L),
            childOf = row.optStringOrNull("parentPaneKey"),
            worktreeId = worktreeId,
            stateSince = since,
            muted = muted,
            clearable = state == "done" && status in FINISHED,
        )
    }

    /** Statuses Orca's "Clear" accepts: the turn is over (done, failed, stopped or unconfirmed). */
    private val FINISHED = setOf(AgentStatus.DONE, AgentStatus.FAILED, AgentStatus.INTERRUPTED, AgentStatus.UNCONFIRMED)

    /** `stateStartedAt` when it is a plausible epoch timestamp, else 0 (unknown). */
    private fun stateSince(row: JSONObject): Long = row.optLong("stateStartedAt", 0L).takeIf { it > 0L } ?: 0L

    /**
     * Mapping from `AgentStatusState` (working/blocked/waiting/done) plus the main turn's outcome,
     * as Orca's own list does (agentVerdictDisplayMark in agent-main-agent-verdict.ts): a failed
     * or interrupted main turn is "failed" even while its workers keep the row live; a cancelled
     * or superseded one is "interrupted" (the user stopped it) and an unconfirmed one
     * "unconfirmed", both only once the row is done.
     */
    fun statusFromState(row: JSONObject): AgentStatus {
        val outcome = row.optStringOrNull("outcome")
        if (outcome == "failure" || outcome == "interruption") return AgentStatus.FAILED
        return when (row.optString("state")) {
            "working" -> if (row.optString("workingMode") == "monitoring") AgentStatus.MONITORING else AgentStatus.WORKING
            "blocked" -> AgentStatus.BLOCKED
            "waiting" -> AgentStatus.WAITING
            "done" -> when (outcome) {
                "cancellation", "superseded" -> AgentStatus.INTERRUPTED
                "unconfirmed" -> AgentStatus.UNCONFIRMED
                else -> if (row.optBoolean("interrupted", false)) AgentStatus.INTERRUPTED else AgentStatus.DONE
            }
            else -> AgentStatus.UNVERIFIABLE
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }
}
