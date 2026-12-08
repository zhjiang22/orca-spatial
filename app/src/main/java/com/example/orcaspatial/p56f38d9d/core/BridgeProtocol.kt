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
}

/**
 * Parses messages from `orca-bridge.js`.
 *
 * The script forwards a compact projection of Orca's `worktree.ps` result. Each agent row may carry
 * `activity`, the desktop Agents-list verdict (`AgentListVerdict`); when present it is authoritative
 * because it is exactly what the desktop list shows. Older hosts without it fall back to the raw
 * agent `state`.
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
                BridgeMessage.Snapshot(AgentSnapshot(parseWorktrees(obj.optJSONArray("worktrees")), SnapshotSource.LIVE, publishedAt))
            }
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
            val rows = wt.optJSONArray("agents") ?: continue
            for (j in 0 until rows.length()) {
                if (agents.size >= MAX_AGENTS) return agents.values.toList()
                val row = rows.optJSONObject(j) ?: continue
                val agent = parseAgent(row, worktreeId, workspace) ?: continue
                // Pane keys are unique per host; keep the first occurrence if a host repeats one.
                agents.putIfAbsent(agent.id, agent)
            }
        }
        return agents.values.toList()
    }

    private fun parseAgent(row: JSONObject, worktreeId: String?, workspace: String?): AgentSummary? {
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
            )
        }
        return AgentSummary(
            id = paneKey,
            title = fallbackTitle,
            status = statusFromState(row),
            workspace = workspace,
            unread = false,
            sortAt = row.optLong("updatedAt", 0L),
            childOf = row.optStringOrNull("parentPaneKey"),
            worktreeId = worktreeId,
            stateSince = stateSince(row),
        )
    }

    /** `stateStartedAt` when it is a plausible epoch timestamp, else 0 (unknown). */
    private fun stateSince(row: JSONObject): Long = row.optLong("stateStartedAt", 0L).takeIf { it > 0L } ?: 0L

    /** Legacy mapping from `AgentStatusState` (working/blocked/waiting/done) plus modifiers. */
    fun statusFromState(row: JSONObject): AgentStatus = when (row.optString("state")) {
        "working" -> if (row.optString("workingMode") == "monitoring") AgentStatus.MONITORING else AgentStatus.WORKING
        "blocked" -> AgentStatus.BLOCKED
        "waiting" -> AgentStatus.WAITING
        "done" -> if (row.optBoolean("interrupted", false)) AgentStatus.INTERRUPTED else AgentStatus.DONE
        else -> AgentStatus.UNVERIFIABLE
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }
}
