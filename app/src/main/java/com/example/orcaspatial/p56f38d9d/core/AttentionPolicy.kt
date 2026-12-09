package com.example.orcaspatial.p56f38d9d.core

import kotlin.math.max
import kotlin.math.min

/**
 * How insistently the headset is asking about one agent that needs the user.
 * Levels only rise until the user acts or the agent moves on.
 */
enum class AttentionLevel {
    /** Present but not asking: already waiting when we connected, acknowledged, or snoozed. */
    QUIET,
    /** Just started needing the user: one flash and one chime. */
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
    ) : AttentionAction

    /** A one-off reminder in the Workbench the user is looking at. */
    data class Nudge(val agentId: String, val title: String, val since: Long) : AttentionAction
}

/**
 * The attention ladder. It turns snapshots, time and what the user does into flashes, chimes and
 * reminders that escalate gently, merge into one sound when several agents change at once, and
 * stop once the user has seen or handled the agent:
 *
 * - NOTICE (at once): flash and chime.
 * - NUDGE (after [AttentionConfig.nudgeAfterMillis]): ripples, plus one pop-up in the Workbench
 *   unless the user has already looked at the orbit.
 * - INSIST (after [AttentionConfig.insistAfterMillis]): a softer chime, at most
 *   [AttentionConfig.maxReminderChimes] times, again only if the orbit has not been looked at.
 *
 * Quiet mode keeps every visual and drops sounds and pop-ups; so does a worktree muted in Orca, for
 * its own agents only. Pure Kotlin with an injected clock, so every rule is unit tested.
 */
class AttentionPolicy(private val config: AttentionConfig = AttentionConfig()) {
    private class Entry(var item: AttentionItem, var askedAt: Long) {
        var reminders = 0
        var lastReminderAt = 0L
        var nudged = false
    }

    private val entries = LinkedHashMap<String, Entry>()
    private var lastChimeAt: Long? = null
    private var orbitInViewSince: Long? = null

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
        orbitInViewSince = null
    }

    /**
     * Applies a snapshot. [events] are the transitions [AttentionTracker] found in it. A waiting
     * agent without a NEEDS_YOU event (already waiting at connect, or a suppressed flap) joins
     * quietly.
     */
    fun onSnapshot(snapshot: AgentSnapshot, events: List<AttentionEvent>, now: Long, quiet: Boolean): List<AttentionAction> {
        val waiting = snapshot.agents.filter { it.status.needsYou }.associateBy { it.id }
        entries.keys.retainAll(waiting.keys)
        val news = events.filter { it.cue == AttentionCue.NEEDS_YOU }.mapTo(HashSet()) { it.agentId }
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
                    ),
                    askedAt = now,
                )
            } else {
                entry.item = entry.item.copy(
                    title = agent.title,
                    status = agent.status,
                    workspace = agent.workspace,
                    worktreeId = agent.worktreeId,
                    since = sinceOf(agent, now, fallback = entry.item.since),
                    muted = agent.muted,
                )
            }
        }
        val muted = snapshot.agents.filter { it.muted }.mapTo(HashSet()) { it.id }
        return batch(events.associate { it.agentId to it.cue }, now, quiet, muted)
    }

    /** Advances the clocks: seen detection, escalation and snooze expiry. Call about once a second. */
    fun tick(now: Long, quiet: Boolean, orbitInView: Boolean): List<AttentionAction> {
        orbitInViewSince = if (orbitInView) orbitInViewSince ?: now else null
        val actions = mutableListOf<AttentionAction>()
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
            val inViewSince = orbitInViewSince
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
                if (item.level >= AttentionLevel.NUDGE && !entry.nudged && !item.seen && !quiet && !item.muted) {
                    entry.nudged = true
                    actions += AttentionAction.Nudge(item.agentId, item.title, item.since)
                }
                if (item.level == AttentionLevel.NUDGE && age >= config.insistAfterMillis) {
                    item = item.copy(level = AttentionLevel.INSIST)
                }
                val reminderDue = entry.reminders < config.maxReminderChimes &&
                    (entry.reminders == 0 || now - entry.lastReminderAt >= config.insistRepeatMillis)
                if (item.level == AttentionLevel.INSIST && reminderDue && !item.seen && !quiet && !item.muted && chimeAllowed(now)) {
                    entry.reminders++
                    entry.lastReminderAt = now
                    lastChimeAt = now
                    actions += AttentionAction.Chime(AttentionCue.NEEDS_YOU, item.agentId, 1, config.reminderVolume, reminder = true)
                }
            }
            entry.item = item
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
     * Every change in one batch flashes; the batch makes at most one sound, and only agents whose
     * worktree is not [muted] can make it.
     */
    private fun batch(cues: Map<String, AttentionCue>, now: Long, quiet: Boolean, muted: Set<String>): List<AttentionAction> {
        if (cues.isEmpty()) return emptyList()
        val actions = mutableListOf<AttentionAction>(AttentionAction.Flash(cues))
        val audible = cues.filterKeys { it !in muted }
        if (quiet || audible.isEmpty() || !chimeAllowed(now)) return actions
        val top = audible.values.minBy(::priority)
        val sharing = audible.filterValues { it == top }.keys
        lastChimeAt = now
        actions += AttentionAction.Chime(top, sharing.singleOrNull(), sharing.size, volume = 1f, reminder = false)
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
