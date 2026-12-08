package com.example.orcaspatial.p56f38d9d.core

/**
 * Scripted sample constellation for the "Preview with sample agents" mode.
 *
 * It lets someone without a paired Orca (or a reviewer) see every orb mood and the attention
 * transitions. Snapshots are always tagged [SnapshotSource.DEMO] and the UI labels them as
 * samples; they are never mixed with live data.
 */
object DemoAgents {
    private data class Script(
        val id: String,
        val title: String,
        val workspace: String,
        /** Status timeline as (start second within the loop, status). */
        val timeline: List<Pair<Int, AgentStatus>>,
    )

    const val LOOP_SECONDS = 90

    private val scripts = listOf(
        // Waits long enough (55 s) for the attention ladder to escalate past the first chime.
        Script(
            "demo:checkout-fix", "Fix checkout rounding bug", "checkout-rounding",
            listOf(0 to AgentStatus.WORKING, 15 to AgentStatus.WAITING, 70 to AgentStatus.WORKING, 82 to AgentStatus.DONE),
        ),
        Script(
            "demo:auth-refactor", "Refactor session auth", "auth-session",
            listOf(0 to AgentStatus.WORKING, 60 to AgentStatus.PERMISSION, 80 to AgentStatus.WORKING),
        ),
        Script(
            "demo:docs-sweep", "Update API docs", "docs-sweep",
            listOf(0 to AgentStatus.DONE),
        ),
        Script(
            "demo:flaky-tests", "Stabilize flaky e2e tests", "e2e-flakes",
            listOf(0 to AgentStatus.MONITORING, 35 to AgentStatus.FAILED, 55 to AgentStatus.WORKING),
        ),
        Script(
            "demo:perf-audit", "Profile cold start", "perf-cold-start",
            listOf(0 to AgentStatus.IDLE),
        ),
        Script(
            "demo:coordinator", "Coordinator: release prep", "release-1.5",
            listOf(0 to AgentStatus.WORKING),
        ),
        Script(
            "demo:i18n", "Translate settings strings", "i18n-settings",
            listOf(0 to AgentStatus.INTERRUPTED),
        ),
        Script(
            "demo:lint", "Lint ratchet cleanup", "lint-ratchet",
            listOf(0 to AgentStatus.UNCONFIRMED, 30 to AgentStatus.DONE),
        ),
    )

    fun snapshotAt(elapsedSeconds: Long, nowMillis: Long): AgentSnapshot {
        val second = ((elapsedSeconds % LOOP_SECONDS) + LOOP_SECONDS) % LOOP_SECONDS
        val agents = scripts.mapIndexed { index, script ->
            val (startedAt, status) = script.timeline.last { it.first <= second }
            AgentSummary(
                id = script.id,
                title = script.title,
                status = status,
                workspace = script.workspace,
                unread = status == AgentStatus.DONE,
                // Newer transitions sort first inside a status, like the desktop list.
                sortAt = nowMillis - (second - startedAt) * 1000L - index,
                childOf = if (script.id == "demo:coordinator") null else "demo:coordinator".takeIf { index % 3 == 0 },
                stateSince = nowMillis - (second - startedAt) * 1000L,
            )
        }
        return AgentSnapshot(agents, SnapshotSource.DEMO, nowMillis)
    }
}
