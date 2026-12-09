package com.example.orcaspatial.p56f38d9d.core

/**
 * A cue the headset should give once, at the agent's orb.
 *
 * [inCooldown]: the same agent already cued less than the tracker's cooldown ago (a flapping
 * status, or the next request right after the user answered one). The change is still news - it
 * flashes, and a new "needs you" still starts the attention ladder - but it makes no sound.
 */
data class AttentionEvent(
    val agentId: String,
    val title: String,
    val cue: AttentionCue,
    val inCooldown: Boolean = false,
)

/**
 * Turns successive snapshots into one-shot attention events.
 *
 * The first snapshot of a source only establishes a baseline: reconnecting, reopening the window
 * or switching between live and demo data must never replay old news as new alerts.
 *
 * An agent that needs the user in two snapshots in a row has asked again when Orca's state clock
 * ([AgentSummary.stateSince]) moved in between: Orca keeps that clock while the state holds and
 * restarts it on every change, so the agent left and came back (say it was answered, worked and
 * asked for more) with no read in between. That is news, as if the reads had seen it leave. Only
 * both clocks known (non-zero) count; Orca's own notifications tell a new wait the same way.
 */
class AttentionTracker(
    /**
     * Minimum gap between two audible cues for the same agent, so a flapping status cannot spam
     * sounds. Changes inside the gap are still reported, marked [AttentionEvent.inCooldown].
     */
    private val perAgentCooldownMillis: Long = 10_000L,
) {
    /** What a snapshot showed of one agent: its mood, and Orca's state clock (0: unknown). */
    private data class Seen(val mood: OrbMood, val since: Long)

    private var baselineSource: SnapshotSource? = null
    private var previous: Map<String, Seen> = emptyMap()
    /** When each agent last cued outside its cooldown; cues inside the cooldown do not extend it. */
    private val lastCueAt = mutableMapOf<String, Long>()

    fun reset() {
        baselineSource = null
        previous = emptyMap()
        lastCueAt.clear()
    }

    fun observe(snapshot: AgentSnapshot, nowMillis: Long): List<AttentionEvent> {
        val seen = snapshot.agents.associate { it.id to Seen(OrbVisuals.moodOf(it.status), it.stateSince) }
        if (snapshot.source != baselineSource) {
            baselineSource = snapshot.source
            previous = seen
            lastCueAt.clear()
            return emptyList()
        }
        val events = mutableListOf<AttentionEvent>()
        for (agent in snapshot.ordered()) {
            val cue = cueFor(previous[agent.id], seen.getValue(agent.id)) ?: continue
            val last = lastCueAt[agent.id]
            val inCooldown = last != null && nowMillis - last < perAgentCooldownMillis
            if (!inCooldown) lastCueAt[agent.id] = nowMillis
            events += AttentionEvent(agent.id, agent.title, cue, inCooldown)
        }
        previous = seen
        lastCueAt.keys.retainAll(seen.keys)
        return events
    }

    private fun cueFor(before: Seen?, after: Seen): AttentionCue? {
        if (before != null && before.mood == after.mood) {
            // Still waiting, but on a new request. Other moods stay quiet: a finish or failure
            // missed this way costs little, and when Orca moves those clocks is not established.
            val askedAgain = after.mood == OrbMood.NEEDS_YOU &&
                before.since > 0L && after.since > 0L && before.since != after.since
            return if (askedAgain) AttentionCue.NEEDS_YOU else null
        }
        val was = before?.mood
        return when (after.mood) {
            // A newly seen agent that already needs the user (or failed) is still news.
            OrbMood.NEEDS_YOU -> AttentionCue.NEEDS_YOU
            OrbMood.FAILED -> AttentionCue.FAILED
            // Completion is news only when we saw the agent working; an agent that first appears
            // as done is old state, not a fresh result.
            OrbMood.DONE ->
                if (was == OrbMood.WORKING || was == OrbMood.MONITORING || was == OrbMood.NEEDS_YOU) {
                    AttentionCue.FINISHED
                } else null
            else -> null
        }
    }
}
