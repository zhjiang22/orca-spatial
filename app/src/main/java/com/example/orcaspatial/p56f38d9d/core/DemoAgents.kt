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

    /**
     * The sample agents [elapsedSeconds] into a preview that started at [startedAtMillis] (epoch
     * millis). Every time in the snapshot counts from that start, never from a clock read at each
     * tick, so a sample's state clock holds still while its scripted status does, as Orca's
     * `stateStartedAt` does. One that moved would make a waiting sample ask again every second
     * ([AttentionTracker]): the feed ticks on one clock and a wall clock read per tick drifts.
     */
    fun snapshotAt(elapsedSeconds: Long, startedAtMillis: Long): AgentSnapshot {
        val elapsed = elapsedSeconds.coerceAtLeast(0L)
        val loop = elapsed / LOOP_SECONDS
        val second = (elapsed % LOOP_SECONDS).toInt()
        val agents = scripts.mapIndexed { index, script ->
            val entry = script.timeline.indexOfLast { it.first <= second }
            val status = script.timeline[entry].second
            val since = startedAtMillis + statusStartedAt(script.timeline, loop, entry) * 1000L
            AgentSummary(
                id = script.id,
                title = script.title,
                status = status,
                workspace = script.workspace,
                unread = status == AgentStatus.DONE,
                // Newer transitions sort first inside a status, like the desktop list.
                sortAt = since - index,
                childOf = if (script.id == "demo:coordinator") null else "demo:coordinator".takeIf { index % 3 == 0 },
                stateSince = since,
            )
        }
        return AgentSnapshot(agents, SnapshotSource.DEMO, startedAtMillis + elapsed * 1000L)
    }

    /**
     * The second of the preview at which the status of [timeline]'s [entry] in [loop] began. A
     * status the script keeps across the end of the loop (or never changes) holds on from where
     * it began; at the very start of the preview every status begins.
     */
    private fun statusStartedAt(timeline: List<Pair<Int, AgentStatus>>, loop: Long, entry: Int): Long {
        val status = timeline[entry].second
        if (timeline.all { it.second == status }) return 0L
        var l = loop
        var i = entry
        while (true) {
            val previousLoop = if (i > 0) l else l - 1
            val previous = if (i > 0) i - 1 else timeline.lastIndex
            if (previousLoop < 0 || timeline[previous].second != status) return l * LOOP_SECONDS + timeline[i].first
            l = previousLoop
            i = previous
        }
    }
}
