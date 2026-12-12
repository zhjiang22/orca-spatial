package com.example.orcaspatial.p56f38d9d.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Messages the in-page bridge script posts to the native shell. Every successful read ends in a
 * [Snapshot] (something changed) or a [Heartbeat] (nothing did); see [LinkHealth].
 */
sealed interface BridgeMessage {
    /** The script found Orca Web's runtime API (the page is paired and running). */
    data object Hello : BridgeMessage
    /**
     * A read found something new. [cappedWorktrees]: workspaces left out because the snapshot
     * reached [BridgeProtocol.MAX_AGENTS] agents; already counted in its unloaded workspaces.
     */
    data class Snapshot(val snapshot: AgentSnapshot, val cappedWorktrees: Int = 0) : BridgeMessage
    /** A read found nothing new: the bridge's last snapshot is still current. */
    data object Heartbeat : BridgeMessage
    /**
     * A read failed or stalled. [code] is the host's error code or the bridge's own (`stalled`,
     * `request_failed`, ...), reduced to a short token so it is safe to log. The page's error
     * text does not cross the bridge; [message] carries the code as well.
     */
    data class Failure(val message: String, val code: String = BridgeProtocol.UNKNOWN_ERROR) : BridgeMessage
    /** Outcome of a command the headset sent (clear, mark read); carries no pane keys. */
    data class Command(val method: String, val ok: Boolean, val code: String?, val receipt: Long? = null) : BridgeMessage
    /**
     * The user asked to add another remote host inside Orca Web's UI. Orca Web's own web client
     * holds only a single server and would overwrite the current one; the bridge hands off the
     * pairing offer so Orca Spatial can open it alongside the existing host after user approval.
     */
    data class AddHost(val target: WorkbenchTarget, val name: String? = null) : BridgeMessage {
        /** Never prints the pairing link or token; [WorkbenchTarget.toString] omits loadUrl. */
        override fun toString(): String = "AddHost(origin=${target.origin}, hasName=${name != null})"
    }
}

/**
 * Parses messages from `orca-bridge.js`.
 *
 * The script forwards a compact projection of Orca's `worktree.ps` result: only the worktrees with
 * agents the headset can show, plus how many rows the host holds (`totalCount`) and returned
 * (`returnedCount`). Each agent row may carry `activity`, the desktop Agents-list verdict
 * (`AgentListVerdict`); when present it is authoritative because it is exactly what the desktop
 * list shows. Hosts send it only while a phone is paired, so without it the headset rebuilds the
 * same answers itself: the status from `state` and the main turn's `outcome`, unread from the
 * pane's read mark, and "cleared" from its clear cutoff.
 */
object BridgeProtocol {
    const val VERSION = 1
    /** Upper bound on a message we are willing to parse (a page bug must not exhaust memory). */
    const val MAX_MESSAGE_CHARS = 2_000_000
    /**
     * Most agents one snapshot shows. Workspaces whose agents fall past it count as not loaded
     * ([BridgeMessage.Snapshot.cappedWorktrees]), so nothing disappears silently.
     */
    const val MAX_AGENTS = 500
    /** [BridgeMessage.Failure.code] when the bridge sent no usable code. */
    const val UNKNOWN_ERROR = "unknown"
    /** [BridgeMessage.Failure.code] for a message over [MAX_MESSAGE_CHARS]. */
    const val MESSAGE_TOO_LARGE = "message_too_large"
    /** What an error code may look like: a short token, never free text. */
    private val CODE = Regex("[A-Za-z0-9_.:-]{1,64}")

    fun parse(raw: String, nowMillis: Long): BridgeMessage? {
        if (raw.length > MAX_MESSAGE_CHARS) return BridgeMessage.Failure(MESSAGE_TOO_LARGE, MESSAGE_TOO_LARGE)
        val obj = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return null
        }
        if (obj.optInt("v", -1) != VERSION) return null
        return when (obj.optString("type")) {
            "orca-spatial/hello" -> BridgeMessage.Hello
            "orca-spatial/heartbeat" -> BridgeMessage.Heartbeat
            "orca-spatial/error" -> errorCode(obj.optStringOrNull("code")).let { BridgeMessage.Failure(it, it) }
            "orca-spatial/snapshot" -> {
                val publishedAt = obj.optLong("publishedAt", nowMillis).takeIf { it > 0 } ?: nowMillis
                val worktrees = obj.optJSONArray("worktrees")
                val parsed = parseWorktrees(worktrees)
                // The bridge sends only worktrees with agents, so "not loaded" counts from the rows
                // the host returned (returnedCount), not from the rows received.
                val returned = obj.optInt("returnedCount", worktrees?.length() ?: 0).coerceAtLeast(0)
                val notReturned = if (obj.optBoolean("truncated", false)) (obj.optInt("totalCount", 0) - returned).coerceAtLeast(0) else 0
                BridgeMessage.Snapshot(
                    AgentSnapshot(parsed.agents, SnapshotSource.LIVE, publishedAt, notReturned + parsed.cappedWorktrees),
                    parsed.cappedWorktrees,
                )
            }
            "orca-spatial/command" -> BridgeMessage.Command(
                method = commandMethod(obj.optString("method")),
                ok = obj.optBoolean("ok", false),
                code = obj.optStringOrNull("code")?.takeIf { CODE.matches(it) },
                receipt = obj.optLong("receipt", 0L).takeIf { it > 0L },
            )
            "orca-spatial/add-host" -> parseAddHost(obj)
            else -> null
        }
    }

    /** Only known command names may reach diagnostics or command-result handling. */
    fun commandMethod(value: String): String = when (value) {
        "agentActivity.clear", "agentActivity.setRead" -> value
        else -> "unknown"
    }

    /** Parses an add-host handoff from Orca Web; accepts only valid pairing targets. */
    private fun parseAddHost(obj: JSONObject): BridgeMessage.AddHost? {
        val rawLink = obj.optStringOrNull("pairingCode") ?: return null
        val target = (PairingLinks.interpret(rawLink) as? PairingInterpretation.Target)?.target ?: return null
        val name = obj.optStringOrNull("name")?.take(MAX_HOST_NAME_CHARS)
        return BridgeMessage.AddHost(target = target, name = name)
    }

    private const val MAX_HOST_NAME_CHARS = 80

    /** A short error code from the bridge, or [UNKNOWN_ERROR] for anything that looks like text. */
    private fun errorCode(value: String?): String = value?.takeIf { CODE.matches(it) } ?: UNKNOWN_ERROR

    private class ParsedWorktrees(val agents: List<AgentSummary>, val cappedWorktrees: Int)

    private fun parseWorktrees(worktrees: JSONArray?): ParsedWorktrees {
        if (worktrees == null) return ParsedWorktrees(emptyList(), 0)
        val agents = LinkedHashMap<String, AgentSummary>()
        // Workspaces with agent rows past MAX_AGENTS: reported as not loaded instead of vanishing.
        var capped = 0
        for (i in 0 until worktrees.length()) {
            val wt = worktrees.optJSONObject(i) ?: continue
            if (wt.optBoolean("isArchived", false)) continue
            val worktreeId = wt.optStringOrNull("worktreeId")
            val workspace = wt.optStringOrNull("displayName") ?: wt.optStringOrNull("branch")
            val muted = wt.optBoolean("muted", false)
            val rows = wt.optJSONArray("agents") ?: continue
            for (j in 0 until rows.length()) {
                val row = rows.optJSONObject(j) ?: continue
                if (agents.size >= MAX_AGENTS) {
                    capped++
                    break
                }
                val agent = parseAgent(row, worktreeId, workspace, muted) ?: continue
                // Pane keys are unique per host; keep the first occurrence if a host repeats one.
                agents.putIfAbsent(agent.id, agent)
            }
        }
        return ParsedWorktrees(agents.values.toList(), capped)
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
