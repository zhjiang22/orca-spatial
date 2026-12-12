package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.max
import kotlin.math.min

/**
 * How insistently the headset is asking about one agent that needs the user.
 * Levels only rise until the user acts or the agent moves on; a new request starts at NOTICE again.
 */
enum class AttentionLevel {
    /** Present but not asking: already waiting when we connected, acknowledged, or snoozed. */
    QUIET,
    /** Just started needing the user: one flash, and one chime unless the agent cued just before. */
    NOTICE,
    /** Unhandled for a while: ripples around the orb and one reminder in the Workbench in use. */
    NUDGE,
    /** Unhandled for long: an occasional soft chime, capped. */
    INSIST,
}

/** Tunables of the attention ladder. The defaults suit a working session; tests shorten them. */
data class AttentionConfig(
    val nudgeAfterMillis: Long = 45_000L,
    val insistAfterMillis: Long = 180_000L,
    val insistRepeatMillis: Long = 180_000L,
    val maxReminderChimes: Int = 2,
    val reminderVolume: Float = 0.6f,
    /** The Agent Orbit must stay in view this long before a waiting agent counts as seen. */
    val seenAfterMillis: Long = 1_500L,
    val snoozeMillis: Long = 10 * 60_000L,
    /** At most one chime starts in this window; later cues still flash. */
    val minChimeGapMillis: Long = 2_000L,
    /** Orca's state clocks this far ahead of ours, or older than [maxHostAgeMillis], are ignored. */
    val hostClockSlackMillis: Long = 60_000L,
    val maxHostAgeMillis: Long = 7L * 24 * 60 * 60_000L,
    /**
     * A pop-up or reminder chime also stands for the agents whose own would come due within this
     * long, so agents that started waiting close together share one pop-up and one chime a round.
     * Zero merges only what is due in the same tick (or was held back by [minChimeGapMillis]).
     * Keep it well below [nudgeAfterMillis], or an agent that only just asked would be folded in.
     */
    val mergeWindowMillis: Long = 30_000L,
)

/** One agent that needs the user, as the spatial chrome presents it. */
data class AttentionItem(
    val agentId: String,
    val title: String,
    val status: AgentStatus,
    val workspace: String?,
    val worktreeId: String?,
    /** When it started needing the user: Orca's state clock when plausible, else first seen here. */
    val since: Long,
    val level: AttentionLevel,
    /** The Agent Orbit stayed in view long enough while this agent was waiting. */
    val seen: Boolean,
    /** The user acted on it here (selected or opened it). */
    val acknowledged: Boolean,
    /** End of a "remind me later" in epoch millis, or 0. */
    val snoozedUntil: Long,
    /** Its worktree's notifications are muted in Orca: visuals only, no sound, no pop-up. */
    val muted: Boolean = false,
    /** Origin of the Orca server this agent runs on, when live. */
    val hostOrigin: String? = null,
    /** Display label of the host, shown in spatial UI when multiple hosts are connected. */
    val hostLabel: String? = null,
) {
    val snoozed: Boolean get() = snoozedUntil > 0L

    /** Still asking for attention after the first chime: ripples and the waiting clock show. */
    val escalated: Boolean get() = !acknowledged && !snoozed && level >= AttentionLevel.NUDGE
}

/** What the spatial chrome should do now. Visuals are never suppressed; sounds and pop-ups can be. */
sealed interface AttentionAction {
    /** One-shot flash (and ripple) on these agents' orbs. */
    data class Flash(val cues: Map<String, AttentionCue>) : AttentionAction

    /**
     * One sound. [agentId] places it at that agent's orb; null means several agents at once,
     * played from the Orca core. [count] is how many agents the sound stands for.
     */
    data class Chime(
        val cue: AttentionCue,
        val agentId: String?,
        val count: Int,
        val volume: Float,
        val reminder: Boolean,
        /** Exact agents approved for this sound; a merged cue must never recruit historical waits. */
        val members: Set<String> = setOfNotNull(agentId),
    ) : AttentionAction

    /**
     * A one-off reminder in the Workbench the user is looking at. It stands for [count] agents and
     * names the one that has waited longest: [agentId], [title] and [since] are that agent's.
     */
    data class Nudge(
        val agentId: String,
        val title: String,
        val since: Long,
        val count: Int = 1,
        /** Exact requests included in this pop-up: agent id to the waiting round's since. */
        val requests: Map<String, Long> = mapOf(agentId to since),
    ) : AttentionAction {
        // Request identities and titles must never leak through diagnostic interpolation.
        override fun toString(): String = "Nudge(count=$count)"
    }
}

/**
 * The attention ladder. It turns snapshots, time and what the user does into flashes, chimes and
 * reminders that escalate gently, merge when several agents ask at once, and stop once the user
 * has seen or handled the agent:
 *
 * - NOTICE (at once): flash and chime. Inside the agent's cue cooldown ([AttentionTracker]) it
 *   only flashes, but the ladder still starts. An agent that asked again between two reads (still
 *   waiting, but its state clock moved) is a new request and starts here too.
 * - NUDGE (after [AttentionConfig.nudgeAfterMillis]): ripples, plus a pop-up in the Workbench
 *   unless the user has already looked at the orbit.
 * - INSIST (after [AttentionConfig.insistAfterMillis]): a softer chime, at most
 *   [AttentionConfig.maxReminderChimes] times per agent, again only if the orbit has not been
 *   looked at.
 *
 * Nothing piles up: a snapshot makes at most one chime, chimes start at least
 * [AttentionConfig.minChimeGapMillis] apart, and pop-ups and reminder chimes that come due together
 * (within [AttentionConfig.mergeWindowMillis]) become one that stands for all of those agents, so a
 * tick gives at most one pop-up and one reminder chime. Quiet mode keeps every visual and drops
 * sounds and pop-ups; so does a worktree muted in Orca, for its own agents only. Pure Kotlin with
 * an injected clock, so every rule is unit tested.
 */
class AttentionPolicy(private val config: AttentionConfig = AttentionConfig()) {
    private class Entry(var item: AttentionItem, var askedAt: Long) {
        var reminders = 0
        var lastReminderAt = 0L
        var nudged = false
        var visibleSince: Long? = null

        /** Still asking, not looked at and not muted: pop-ups and reminder chimes apply to it. */
        val pesters: Boolean
            get() = !item.acknowledged && !item.snoozed && item.level != AttentionLevel.QUIET && !item.seen && !item.muted
    }

    private val entries = LinkedHashMap<String, Entry>()
    private var lastChimeAt: Long? = null

    /** Waiting agents: still-asking ones first, longest waiting first; snoozed ones last. */
    val items: List<AttentionItem>
        get() = entries.values.map { it.item }.sortedWith(
            compareBy<AttentionItem> { it.snoozed }.thenBy { it.since }.thenBy { it.agentId },
        )

    fun item(agentId: String): AttentionItem? = entries[agentId]?.item

    /** Forgets everything, e.g. when the Workbench switches to another Orca. */
    fun reset() {
        entries.clear()
        lastChimeAt = null
    }

    /**
     * Applies a snapshot. [events] are the transitions [AttentionTracker] found in it. A waiting
     * agent with a NEEDS_YOU event starts the ladder at NOTICE, even inside its cue cooldown (it
     * then flashes without a chime); one without an event (already waiting at connect) joins
     * quietly. An agent that was waiting already and has a NEEDS_YOU event asked again (its state
     * clock moved, see [AttentionTracker]): it starts over just like a new one, so whatever its
     * last request had reached (handled, seen, snoozed, the ladder, reminders) is gone.
     */
    fun onSnapshot(snapshot: AgentSnapshot, events: List<AttentionEvent>, now: Long, quiet: Boolean): List<AttentionAction> {
        val waiting = snapshot.agents.filter { it.status.needsYou }.associateBy { it.id }
        val news = events.filter { it.cue == AttentionCue.NEEDS_YOU }.mapTo(HashSet()) { it.agentId }
        entries.keys.retainAll { it in waiting && it !in news }
        waiting.values.forEach { agent ->
            val entry = entries[agent.id]
            if (entry == null) {
                entries[agent.id] = Entry(
                    AttentionItem(
                        agentId = agent.id,
                        title = agent.title,
                        status = agent.status,
                        workspace = agent.workspace,
                        worktreeId = agent.worktreeId,
                        since = sinceOf(agent, now, fallback = now),
                        level = if (agent.id in news) AttentionLevel.NOTICE else AttentionLevel.QUIET,
                        seen = false,
                        acknowledged = false,
                        snoozedUntil = 0L,
                        muted = agent.muted,
                        hostOrigin = agent.hostOrigin,
                        hostLabel = agent.hostLabel,
                    ),
                    askedAt = now,
                )
            } else {
                entry.item = entry.item.copy(
                    title = agent.title,
                    status = agent.status,
                    workspace = agent.workspace,
                    worktreeId = agent.worktreeId,
                    // A fast host clock may be clamped to local time at arrival. Keep that
                    // initial value for this entire request; it is also its pop-up identity.
                    since = entry.item.since,
                    muted = agent.muted,
                    hostOrigin = agent.hostOrigin,
                    hostLabel = agent.hostLabel,
                )
            }
        }
        // Flash-only: worktrees muted in Orca, and agents that cued moments ago.
        val silent = snapshot.agents.filter { it.muted }.mapTo(HashSet()) { it.id }
        events.filter { it.inCooldown }.mapTo(silent) { it.agentId }
        return batch(events.associate { it.agentId to it.cue }, now, quiet, silent)
    }

    /** Reset interrupted dwell immediately, even if an occlusion ends between two ticks. */
    fun setVisibleAgents(ids: Set<String>, now: Long) {
        entries.forEach { (id, entry) ->
            entry.visibleSince = if (id in ids) entry.visibleSince ?: now else null
        }
    }

    fun forget(ids: Set<String>) { entries.keys.removeAll(ids) }

    fun tick(now: Long, quiet: Boolean, orbitInView: Boolean): List<AttentionAction> =
        tick(now, quiet, if (orbitInView) entries.keys else emptySet())

    fun tick(now: Long, quiet: Boolean, visibleAgents: Set<String>): List<AttentionAction> {
        setVisibleAgents(visibleAgents, now)
        val askedAgain = LinkedHashMap<String, AttentionCue>()
        entries.values.forEach { entry ->
            var item = entry.item
            if (item.snoozed && now >= item.snoozedUntil) {
                // The snooze is over and the agent still waits: ask again from the start.
                item = item.copy(snoozedUntil = 0L, acknowledged = false, seen = false, level = AttentionLevel.NOTICE)
                entry.askedAt = now
                entry.reminders = 0
                entry.nudged = false
                askedAgain[item.agentId] = AttentionCue.NEEDS_YOU
            }
            val inViewSince = entry.visibleSince
            if (!item.seen && !item.snoozed && inViewSince != null &&
                now - max(inViewSince, entry.askedAt) >= config.seenAfterMillis
            ) {
                item = item.copy(seen = true)
            }
            if (!item.acknowledged && !item.snoozed && item.level != AttentionLevel.QUIET) {
                val age = now - entry.askedAt
                if (item.level == AttentionLevel.NOTICE && age >= config.nudgeAfterMillis) {
                    item = item.copy(level = AttentionLevel.NUDGE)
                }
                if (item.level == AttentionLevel.NUDGE && age >= config.insistAfterMillis) {
                    item = item.copy(level = AttentionLevel.INSIST)
                }
            }
            entry.item = item
        }
        val actions = mutableListOf<AttentionAction>()
        if (!quiet) {
            val pestering = entries.values.filter { it.pesters }
            nudge(pestering, now)?.let { actions += it }
            remind(pestering, now)?.let { actions += it }
        }
        actions += batch(askedAgain, now, quiet, askedAgain.keys.filterTo(HashSet()) { entries[it]?.item?.muted == true })
        return actions
    }

    /** The user acted on this agent here, so it stops asking. False if it is not waiting. */
    fun acknowledge(agentId: String): Boolean {
        val entry = entries[agentId] ?: return false
        entry.item = entry.item.copy(acknowledged = true, snoozedUntil = 0L, level = AttentionLevel.QUIET)
        return true
    }

    /** "Remind me later": quiet now, asks again after the snooze if the agent still waits. */
    fun snooze(agentId: String, now: Long): Boolean {
        val entry = entries[agentId] ?: return false
        entry.item = entry.item.copy(snoozedUntil = now + config.snoozeMillis, acknowledged = false, level = AttentionLevel.QUIET)
        return true
    }

    /**
     * One pop-up as soon as any agent's is due. It stands for every agent due now or within the
     * merge window (each counts it as its one pop-up) and names the one that has waited longest.
     */
    private fun nudge(pestering: List<Entry>, now: Long): AttentionAction.Nudge? {
        val merged = dueTogether(pestering, now, ::nudgeDueAt)
        if (merged.isEmpty()) return null
        merged.forEach { it.nudged = true }
        val first = merged.map { it.item }.minWith(compareBy<AttentionItem> { it.since }.thenBy { it.agentId })
        return AttentionAction.Nudge(first.agentId, first.title, first.since, merged.size,
            requests = merged.associate { it.item.agentId to it.item.since })
    }

    /**
     * One soft chime as soon as any agent's reminder is due and a chime may start; reminders held
     * back by the chime gap stay due and join the next one. It stands for every agent due now or
     * within the merge window, and each counts it as one of its reminders.
     */
    private fun remind(pestering: List<Entry>, now: Long): AttentionAction.Chime? {
        if (!chimeAllowed(now)) return null
        val merged = dueTogether(pestering, now, ::reminderDueAt)
        if (merged.isEmpty()) return null
        merged.forEach {
            it.reminders++
            it.lastReminderAt = now
        }
        lastChimeAt = now
        val single = merged.singleOrNull()?.item?.agentId
        return AttentionAction.Chime(AttentionCue.NEEDS_YOU, single, merged.size, config.reminderVolume, reminder = true, members = merged.mapTo(linkedSetOf()) { it.item.agentId })
    }

    /** Nothing unless one of [pestering] is due now; then every one due by the end of the merge window. */
    private fun dueTogether(pestering: List<Entry>, now: Long, dueAt: (Entry) -> Long?): List<Entry> {
        if (pestering.none { entry -> dueAt(entry)?.let { it <= now } == true }) return emptyList()
        val until = now + config.mergeWindowMillis
        return pestering.filter { entry -> dueAt(entry)?.let { it <= until } == true }
    }

    /** When this agent's pop-up is due; null once it had it. */
    private fun nudgeDueAt(entry: Entry): Long? = if (entry.nudged) null else entry.askedAt + config.nudgeAfterMillis

    /** When this agent's next reminder chime is due; null once it had them all. */
    private fun reminderDueAt(entry: Entry): Long? = when {
        entry.reminders >= config.maxReminderChimes -> null
        entry.reminders == 0 -> entry.askedAt + config.insistAfterMillis
        else -> entry.lastReminderAt + config.insistRepeatMillis
    }

    /**
     * Every change in one batch flashes; the batch makes at most one sound, and only agents not
     * [silent] (worktree muted in Orca, or a cue inside the agent's cooldown) can make it.
     */
    private fun batch(cues: Map<String, AttentionCue>, now: Long, quiet: Boolean, silent: Set<String>): List<AttentionAction> {
        if (cues.isEmpty()) return emptyList()
        val actions = mutableListOf<AttentionAction>(AttentionAction.Flash(cues))
        val audible = cues.filterKeys { it !in silent }
        if (quiet || audible.isEmpty() || !chimeAllowed(now)) return actions
        val top = audible.values.minBy(::priority)
        val sharing = audible.filterValues { it == top }.keys
        lastChimeAt = now
        actions += AttentionAction.Chime(top, sharing.singleOrNull(), sharing.size, volume = 1f, reminder = false, members = sharing.toSet())
        return actions
    }

    private fun chimeAllowed(now: Long): Boolean = lastChimeAt?.let { now - it >= config.minChimeGapMillis } ?: true

    private fun priority(cue: AttentionCue): Int = when (cue) {
        AttentionCue.NEEDS_YOU -> 0
        AttentionCue.FAILED -> 1
        AttentionCue.FINISHED -> 2
    }

    private fun sinceOf(agent: AgentSummary, now: Long, fallback: Long): Long {
        val host = agent.stateSince
        val plausible = host > 0L && host <= now + config.hostClockSlackMillis && now - host <= config.maxHostAgeMillis
        return if (plausible) min(host, now) else fallback
    }
}

/** Whole minutes an agent has been waiting; never negative, whatever the clocks say. */
fun waitingMinutes(since: Long, now: Long): Long = ((now - since).coerceAtLeast(0L)) / 60_000L
