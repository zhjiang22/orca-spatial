package com.example.orcaspatial.p56f38d9d.core

import com.example.orcaspatial.p56f38d9d.core.AttentionAction.Chime
import com.example.orcaspatial.p56f38d9d.core.AttentionAction.Flash
import com.example.orcaspatial.p56f38d9d.core.AttentionAction.Nudge
import com.example.orcaspatial.p56f38d9d.core.AttentionCue.FAILED
import com.example.orcaspatial.p56f38d9d.core.AttentionCue.FINISHED
import com.example.orcaspatial.p56f38d9d.core.AttentionCue.NEEDS_YOU
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which live attention ends a sample preview: first the rule on its own, then on what the real
 * ladder (AttentionTracker and AttentionPolicy, as AgentHub runs them behind a preview) asks for.
 */
class PreviewInterruptionTest {
    private val config = AttentionConfig()

    private fun of(vararg actions: AttentionAction) = PreviewInterruption.of(actions.toList())

    private fun cue(cue: AttentionCue, agentId: String?, count: Int = 1) =
        Chime(cue, agentId, count, volume = 1f, reminder = false)

    private fun reminder(agentId: String?, count: Int = 1) =
        Chime(NEEDS_YOU, agentId, count, config.reminderVolume, reminder = true)

    @Test
    fun finishesAndFailuresLeaveThePreviewOn() {
        assertNull(of())
        assertNull(of(Flash(mapOf("a" to FINISHED)), cue(FINISHED, "a")))
        assertNull(of(Flash(mapOf("a" to FINISHED, "b" to FAILED)), cue(FAILED, "b")))
        assertNull("inside the chime gap: a flash alone", of(Flash(mapOf("b" to FAILED))))
    }

    @Test
    fun aRequestEndsItWithOrWithoutItsChime() {
        assertEquals(PreviewInterruption(1, 0), of(Flash(mapOf("a" to NEEDS_YOU)), cue(NEEDS_YOU, "a")))
        assertEquals("quiet mode, a muted worktree or a cooldown: the flash alone", PreviewInterruption(1, 0), of(Flash(mapOf("a" to NEEDS_YOU))))
        assertEquals(
            "a mixed batch counts the agents that need the user, and its chime adds none",
            PreviewInterruption(2, 0),
            of(Flash(mapOf("a" to NEEDS_YOU, "b" to NEEDS_YOU, "c" to FINISHED)), cue(NEEDS_YOU, null, count = 2)),
        )
        assertEquals("a request's chime counts even without its flash", PreviewInterruption(3, 0), of(cue(NEEDS_YOU, null, count = 3)))
    }

    @Test
    fun aPopUpOrAReminderChimeEndsIt() {
        assertEquals("one pop-up, whatever it stands for", PreviewInterruption(0, 1), of(Nudge("a", "Agent a", 0L, count = 3)))
        assertEquals(PreviewInterruption(0, 1), of(reminder(null, count = 2)))
        assertEquals(
            "one tick: a pop-up, a reminder chime and a snooze that ran out",
            PreviewInterruption(1, 2),
            of(Nudge("a", "Agent a", 0L), reminder("b"), Flash(mapOf("c" to NEEDS_YOU))),
        )
    }

    // --- On the real ladder ------------------------------------------------------------------

    /** The live ladder behind a preview: the orbit shows samples, so it never counts as in view. */
    private class Ladder(private val quiet: Boolean = false) {
        private val tracker = AttentionTracker()
        val policy = AttentionPolicy()
        var now = 0L

        fun snapshot(vararg agents: AgentSummary): PreviewInterruption? {
            val snapshot = AgentSnapshot(agents.toList(), SnapshotSource.LIVE, now)
            return PreviewInterruption.of(policy.onSnapshot(snapshot, tracker.observe(snapshot, now), now, quiet))
        }

        /** Ticks every second for up to [millis]: the first interruption and when it came, or null. */
        fun runFor(millis: Long): Pair<Long, PreviewInterruption>? {
            val until = now + millis
            while (now < until) {
                now += 1_000
                PreviewInterruption.of(policy.tick(now, quiet, orbitInView = false))?.let { return now to it }
            }
            return null
        }
    }

    private fun agent(id: String, status: AgentStatus, stateSince: Long = 0L, muted: Boolean = false) =
        AgentSummary(id, "Agent $id", status, worktreeId = "wt-$id", stateSince = stateSince, muted = muted)

    @Test
    fun aNewRequestOneAskedAgainAndOneShowingUpWaitingEachEndIt() {
        val ladder = Ladder()
        assertNull("the baseline", ladder.snapshot(agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WAITING, stateSince = 1_000)))
        ladder.now = 20_000
        assertEquals(PreviewInterruption(1, 0), ladder.snapshot(agent("a", AgentStatus.PERMISSION), agent("b", AgentStatus.WAITING, 1_000)))
        ladder.now = 40_000
        assertEquals(
            "asked again between two reads",
            PreviewInterruption(1, 0),
            ladder.snapshot(agent("a", AgentStatus.PERMISSION), agent("b", AgentStatus.WAITING, stateSince = 39_000)),
        )
        ladder.now = 60_000
        assertEquals(
            "listed for the first time, already waiting",
            PreviewInterruption(1, 0),
            ladder.snapshot(agent("a", AgentStatus.PERMISSION), agent("b", AgentStatus.WAITING, 39_000), agent("c", AgentStatus.BLOCKED)),
        )
    }

    @Test
    fun finishesAndFailuresOfTheRealLadderNeverEndIt() {
        val ladder = Ladder()
        ladder.snapshot(agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        ladder.now = 5_000
        assertNull(ladder.snapshot(agent("a", AgentStatus.DONE), agent("b", AgentStatus.FAILED)))
        assertNull(ladder.runFor(20 * 60_000L))
    }

    @Test
    fun anAgentStillAskingEndsItWhenEachOfItsRemindersComesDue() {
        val ladder = Ladder()
        ladder.snapshot(agent("a", AgentStatus.WORKING))
        assertEquals(PreviewInterruption(1, 0), ladder.snapshot(agent("a", AgentStatus.WAITING)))
        assertEquals("its pop-up", 45_000L to PreviewInterruption(0, 1), ladder.runFor(10 * 60_000L))
        assertEquals("its first reminder chime", 180_000L to PreviewInterruption(0, 1), ladder.runFor(10 * 60_000L))
        assertEquals("its last one", 360_000L to PreviewInterruption(0, 1), ladder.runFor(10 * 60_000L))
        assertNull("then visuals only", ladder.runFor(20 * 60_000L))
    }

    @Test
    fun agentsWithNothingDueLeaveItOnUntilASnoozeRunsOut() {
        val ladder = Ladder()
        ladder.snapshot(
            agent("old", AgentStatus.WAITING),
            agent("handled", AgentStatus.WORKING),
            agent("later", AgentStatus.WORKING),
            agent("muted", AgentStatus.WORKING, muted = true),
        )
        ladder.snapshot(
            agent("old", AgentStatus.WAITING),
            agent("handled", AgentStatus.WAITING),
            agent("later", AgentStatus.WAITING),
            agent("muted", AgentStatus.WAITING, muted = true),
        )
        ladder.policy.acknowledge("handled")
        ladder.policy.snooze("later", ladder.now)
        // Waiting since the connection, handled here, snoozed, or in a muted worktree: no reminder
        // comes due. A snooze that runs out asks again, though, and that is a request.
        assertEquals(600_000L to PreviewInterruption(1, 0), ladder.runFor(20 * 60_000L))
        assertEquals("and it climbs again", 645_000L to PreviewInterruption(0, 1), ladder.runFor(20 * 60_000L))
    }

    @Test
    fun inQuietModeOnlyRequestsEndIt() {
        val ladder = Ladder(quiet = true)
        ladder.snapshot(agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        assertEquals("quiet mode keeps the flash", PreviewInterruption(1, 0), ladder.snapshot(agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WORKING)))
        assertNull("but holds back its pop-up and reminder chimes", ladder.runFor(20 * 60_000L))

        ladder.snapshot(agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WAITING))
        ladder.policy.snooze("b", ladder.now)
        assertEquals("a snooze running out still flashes", ladder.now + 600_000L to PreviewInterruption(1, 0), ladder.runFor(20 * 60_000L))
    }
}
