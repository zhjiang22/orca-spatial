package com.example.orcaspatial.p56f38d9d.core

/** A cue the headset should play once, positioned at the agent's orb. */
data class AttentionEvent(val agentId: String, val title: String, val cue: AttentionCue)

/**
 * Turns successive snapshots into one-shot attention events.
 *
 * The first snapshot of a source only establishes a baseline: reconnecting, reopening the window
 * or switching between live and demo data must never replay old news as new alerts.
 */
class AttentionTracker(
    /** Minimum gap between two cues for the same agent, so a flapping status cannot spam. */
    private val perAgentCooldownMillis: Long = 10_000L,
) {
    private var baselineSource: SnapshotSource? = null
    private var previousMoods: Map<String, OrbMood> = emptyMap()
    private val lastCueAt = mutableMapOf<String, Long>()

    fun reset() {
        baselineSource = null
        previousMoods = emptyMap()
        lastCueAt.clear()
    }

    fun observe(snapshot: AgentSnapshot, nowMillis: Long): List<AttentionEvent> {
        val moods = snapshot.agents.associate { it.id to OrbVisuals.moodOf(it.status) }
        if (snapshot.source != baselineSource) {
            baselineSource = snapshot.source
            previousMoods = moods
            lastCueAt.clear()
            return emptyList()
        }
        val events = mutableListOf<AttentionEvent>()
        for (agent in snapshot.ordered()) {
            val mood = moods.getValue(agent.id)
            val before = previousMoods[agent.id]
            if (before == mood) continue
            val cue = cueFor(before, mood) ?: continue
            val last = lastCueAt[agent.id]
            if (last != null && nowMillis - last < perAgentCooldownMillis) continue
            lastCueAt[agent.id] = nowMillis
            events += AttentionEvent(agent.id, agent.title, cue)
        }
        previousMoods = moods
        lastCueAt.keys.retainAll(moods.keys)
        return events
    }

    private fun cueFor(before: OrbMood?, after: OrbMood): AttentionCue? = when (after) {
        // A newly seen agent that already needs the user (or failed) is still news.
        OrbMood.NEEDS_YOU -> AttentionCue.NEEDS_YOU
        OrbMood.FAILED -> AttentionCue.FAILED
        // Completion is news only when we saw the agent working; an agent that first appears
        // as done is old state, not a fresh result.
        OrbMood.DONE ->
            if (before == OrbMood.WORKING || before == OrbMood.MONITORING || before == OrbMood.NEEDS_YOU) {
                AttentionCue.FINISHED
            } else null
        else -> null
    }
}
