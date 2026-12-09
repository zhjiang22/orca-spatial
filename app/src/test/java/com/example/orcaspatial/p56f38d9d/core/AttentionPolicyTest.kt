package com.example.orcaspatial.p56f38d9d.core

import com.example.orcaspatial.p56f38d9d.core.AttentionAction.Chime
import com.example.orcaspatial.p56f38d9d.core.AttentionAction.Flash
import com.example.orcaspatial.p56f38d9d.core.AttentionAction.Nudge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionPolicyTest {
    private val config = AttentionConfig()

    /** Drives tracker + policy together, the way AgentHub does. */
    private class Rig(config: AttentionConfig = AttentionConfig()) {
        val tracker = AttentionTracker(perAgentCooldownMillis = 0)
        val policy = AttentionPolicy(config)

        fun snapshot(now: Long, vararg agents: AgentSummary, quiet: Boolean = false): List<AttentionAction> {
            val snapshot = AgentSnapshot(agents.toList(), SnapshotSource.LIVE, now)
            return policy.onSnapshot(snapshot, tracker.observe(snapshot, now), now, quiet)
        }

        fun tick(now: Long, quiet: Boolean = false, orbitInView: Boolean = false) = policy.tick(now, quiet, orbitInView)

        /** Ticks every second over (from, to], collecting everything the policy asked for. */
        fun run(from: Long, to: Long, quiet: Boolean = false, orbitInView: Boolean = false): List<AttentionAction> {
            val out = mutableListOf<AttentionAction>()
            var t = from + 1_000
            while (t <= to) {
                out += tick(t, quiet, orbitInView)
                t += 1_000
            }
            return out
        }
    }

    private fun agent(id: String, status: AgentStatus, stateSince: Long = 0L) =
        AgentSummary(id, "Agent $id", status, workspace = "ws-$id", worktreeId = "wt-$id", stateSince = stateSince)

    @Test
    fun aNewWaitingAgentFlashesAndChimesOnceFromItsOrb() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        val actions = rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION))
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU)), Chime(AttentionCue.NEEDS_YOU, "a", 1, 1f, reminder = false)),
            actions,
        )
        assertEquals(AttentionLevel.NOTICE, rig.policy.item("a")?.level)
    }

    @Test
    fun aMutedWorktreeKeepsItsVisualsButNeverSoundsOrPopsUp() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING).copy(muted = true))
        val actions = rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION).copy(muted = true))
        assertEquals(listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU))), actions)
        val later = rig.run(1_000, 1_000 + 20 * 60_000)
        assertTrue("no pop-up and no reminder for a muted worktree", later.isEmpty())
        val item = rig.policy.item("a")!!
        assertTrue(item.muted)
        assertTrue("ripples and the waiting clock still escalate", item.escalated)
    }

    @Test
    fun inAMixedBatchOnlyUnmutedAgentsChime() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING).copy(muted = true), agent("b", AgentStatus.WORKING))
        val actions = rig.snapshot(1_000, agent("a", AgentStatus.WAITING).copy(muted = true), agent("b", AgentStatus.WAITING))
        assertEquals(
            listOf(
                Flash(mapOf("a" to AttentionCue.NEEDS_YOU, "b" to AttentionCue.NEEDS_YOU)),
                Chime(AttentionCue.NEEDS_YOU, "b", 1, 1f, reminder = false),
            ),
            actions,
        )
        // A muted agent that finishes flashes green but stays silent.
        rig.snapshot(2_000, agent("a", AgentStatus.WORKING).copy(muted = true), agent("b", AgentStatus.WAITING))
        val done = rig.snapshot(10_000, agent("a", AgentStatus.DONE).copy(muted = true), agent("b", AgentStatus.WAITING))
        assertEquals(listOf(Flash(mapOf("a" to AttentionCue.FINISHED))), done)
    }

    @Test
    fun agentsAlreadyWaitingAtConnectJoinQuietlyAndNeverEscalate() {
        val rig = Rig()
        assertTrue(rig.snapshot(0, agent("a", AgentStatus.WAITING)).isEmpty())
        assertEquals(AttentionLevel.QUIET, rig.policy.item("a")?.level)
        assertTrue(rig.run(0, 15 * 60_000).isEmpty())
        assertFalse(rig.policy.item("a")!!.escalated)
    }

    @Test
    fun theLadderNudgesOnceThenRemindsAtMostTwice() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING))
        val beforeNudge = rig.run(1_000, 1_000 + config.nudgeAfterMillis - 1_000)
        assertTrue(beforeNudge.isEmpty())
        val atNudge = rig.tick(1_000 + config.nudgeAfterMillis)
        assertEquals(listOf(Nudge("a", "Agent a", 1_000)), atNudge)
        assertTrue(rig.policy.item("a")!!.escalated)

        val later = rig.run(1_000 + config.nudgeAfterMillis, 1_000 + 20 * 60_000)
        assertTrue("one pop-up only", later.none { it is Nudge })
        val reminders = later.filterIsInstance<Chime>()
        assertEquals(config.maxReminderChimes, reminders.size)
        reminders.forEach {
            assertTrue(it.reminder)
            assertEquals(config.reminderVolume, it.volume)
            assertEquals("a", it.agentId)
        }
        assertEquals(AttentionLevel.INSIST, rig.policy.item("a")?.level)
    }

    @Test
    fun lookingAtTheOrbitStopsPopUpsAndRemindersButKeepsTheRipples() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.BLOCKED))
        // In view from the first tick (2 s) for longer than seenAfterMillis.
        val glance = rig.run(1_000, 4_000, orbitInView = true)
        assertTrue(glance.isEmpty())
        assertTrue(rig.policy.item("a")!!.seen)
        val rest = rig.run(4_000, 20 * 60_000)
        assertTrue("seen agents are not nagged", rest.isEmpty())
        assertTrue("the orb still shows it has been waiting", rig.policy.item("a")!!.escalated)
    }

    @Test
    fun aBriefGlanceIsNotSeen() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING))
        rig.tick(2_000, orbitInView = true)
        rig.tick(3_000, orbitInView = false)
        assertFalse(rig.policy.item("a")!!.seen)
    }

    @Test
    fun acknowledgingStopsTheLadder() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING))
        assertTrue(rig.policy.acknowledge("a"))
        assertTrue(rig.run(1_000, 20 * 60_000).isEmpty())
        val item = rig.policy.item("a")!!
        assertEquals(AttentionLevel.QUIET, item.level)
        assertFalse(item.escalated)
        assertFalse("not waiting, nothing to acknowledge", rig.policy.acknowledge("nobody"))
    }

    @Test
    fun snoozeQuietsNowAndAsksAgainWhenItEnds() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION))
        assertTrue(rig.policy.snooze("a", 5_000))
        assertTrue(rig.policy.item("a")!!.snoozed)
        val during = rig.run(5_000, 5_000 + config.snoozeMillis - 1_000)
        assertTrue(during.isEmpty())
        val end = rig.tick(5_000 + config.snoozeMillis)
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU)), Chime(AttentionCue.NEEDS_YOU, "a", 1, 1f, reminder = false)),
            end,
        )
        val item = rig.policy.item("a")!!
        assertFalse(item.snoozed)
        assertEquals(AttentionLevel.NOTICE, item.level)
        // The ladder starts over from the end of the snooze.
        val nudgeAt = 5_000 + config.snoozeMillis + config.nudgeAfterMillis
        assertTrue(rig.run(nudgeAt - 30_000, nudgeAt).any { it is Nudge })
    }

    @Test
    fun severalAgentsAtOnceMakeOneSoundFromTheCore() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING), agent("c", AgentStatus.WORKING))
        val actions = rig.snapshot(
            1_000, agent("a", AgentStatus.WAITING), agent("b", AgentStatus.PERMISSION), agent("c", AgentStatus.BLOCKED),
        )
        val flash = actions.filterIsInstance<Flash>().single()
        assertEquals(setOf("a", "b", "c"), flash.cues.keys)
        val chime = actions.filterIsInstance<Chime>().single()
        assertNull("several at once chime from the core", chime.agentId)
        assertEquals(3, chime.count)
    }

    @Test
    fun aMixedBatchChimesTheMostImportantCueOnly() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        val actions = rig.snapshot(1_000, agent("a", AgentStatus.DONE), agent("b", AgentStatus.WAITING))
        assertEquals(Flash(mapOf("a" to AttentionCue.FINISHED, "b" to AttentionCue.NEEDS_YOU)), actions[0])
        assertEquals(Chime(AttentionCue.NEEDS_YOU, "b", 1, 1f, reminder = false), actions.filterIsInstance<Chime>().single())
    }

    @Test
    fun cuesCloserThanTheChimeGapFlashWithoutSound() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.FAILED), agent("b", AgentStatus.WORKING))
        val second = rig.snapshot(2_000, agent("a", AgentStatus.FAILED), agent("b", AgentStatus.DONE))
        assertEquals(listOf(Flash(mapOf("b" to AttentionCue.FINISHED))), second)
        val third = rig.snapshot(3_500, agent("a", AgentStatus.FAILED), agent("b", AgentStatus.DONE), agent("c", AgentStatus.WAITING))
        assertTrue(third.any { it is Chime })
    }

    @Test
    fun quietModeKeepsEveryVisualAndDropsSoundsAndPopUps() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING), quiet = true)
        val actions = rig.snapshot(1_000, agent("a", AgentStatus.WAITING), quiet = true)
        assertEquals(listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU))), actions)
        assertTrue(rig.run(1_000, 20 * 60_000, quiet = true).isEmpty())
        assertTrue("ripples still show the wait", rig.policy.item("a")!!.escalated)
    }

    @Test
    fun anAgentThatMovesOnLeavesTheList() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING))
        rig.snapshot(2_000, agent("a", AgentStatus.WORKING))
        assertTrue(rig.policy.items.isEmpty())
        assertTrue(rig.run(2_000, 10 * 60_000).isEmpty())
    }

    @Test
    fun orcaStateClockIsUsedWhenPlausible() {
        val rig = Rig()
        val now = 100 * 60_000L
        rig.snapshot(now, agent("a", AgentStatus.WAITING, stateSince = now - 5 * 60_000))
        assertEquals(now - 5 * 60_000, rig.policy.item("a")!!.since)
        assertEquals(5, waitingMinutes(rig.policy.item("a")!!.since, now))
        // A host clock far in the future is not believed; first-seen time is used instead.
        rig.snapshot(now + 1_000, agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WAITING, stateSince = now + 3_600_000))
        assertEquals(now + 1_000, rig.policy.item("b")!!.since)
        assertEquals(0, waitingMinutes(now + 10_000, now))
    }

    @Test
    fun itemsListStillAskingFirstThenSnoozed() {
        val rig = Rig()
        val now = 10 * 60_000L
        rig.snapshot(
            now,
            agent("new", AgentStatus.WAITING, stateSince = now - 60_000),
            agent("old", AgentStatus.WAITING, stateSince = now - 300_000),
            agent("zzz", AgentStatus.WAITING, stateSince = now - 900_000),
        )
        rig.policy.snooze("zzz", now)
        assertEquals(listOf("old", "new", "zzz"), rig.policy.items.map { it.agentId })
    }

    @Test
    fun resetForgetsEverything() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WAITING))
        rig.policy.reset()
        assertTrue(rig.policy.items.isEmpty())
    }
}

class AttentionVisualsTest {
    @Test
    fun coreAmbienceTellsWaitingFromFailedFromCalm() {
        val calm = CoreAmbience.of(waiting = 0, failed = 0)
        val failed = CoreAmbience.of(waiting = 0, failed = 2)
        val waiting = CoreAmbience.of(waiting = 2, failed = 2)
        assertTrue(calm.glow != failed.glow && failed.glow != waiting.glow)
        assertTrue("waiting breathes faster than calm", waiting.breathHz > calm.breathHz)
        assertTrue("the glow grows with the queue", CoreAmbience.of(3, 0).glowScale > CoreAmbience.of(1, 0).glowScale)
        assertEquals("growth is capped", CoreAmbience.of(4, 0).glowScale, CoreAmbience.of(40, 0).glowScale, 1e-6f)
    }

    @Test
    fun snoozedWaitingAgentsLeaveTheAttentionArc() {
        val agents = listOf(
            AgentSummary("w", "waits", AgentStatus.WAITING),
            AgentSummary("z", "snoozed", AgentStatus.PERMISSION),
            AgentSummary("k", "works", AgentStatus.WORKING),
        )
        val slots = OrbitLayout.plan(agents, snoozed = setOf("z", "k")).associateBy { it.agentId }
        assertEquals(OrbitLayout.Band.ATTENTION, slots.getValue("w").band)
        assertEquals(OrbitLayout.Band.QUIET, slots.getValue("z").band)
        assertEquals("only waiting agents can be snoozed", OrbitLayout.Band.ACTIVE, slots.getValue("k").band)
        assertFalse(slots.getValue("z").parked)
    }

    @Test
    fun cuesRippleInTheirMoodColour() {
        assertEquals(OrbVisuals.styleOf(OrbMood.DONE).color, OrbVisuals.rippleColorOf(AttentionCue.FINISHED))
        assertEquals(OrbVisuals.styleOf(OrbMood.FAILED).color, OrbVisuals.rippleColorOf(AttentionCue.FAILED))
        assertTrue(OrbVisuals.snoozedStyle().pulseAmplitude < OrbVisuals.styleOf(OrbMood.NEEDS_YOU).pulseAmplitude)
    }
}

class AttentionArcLabelTest {
    @Test
    fun neighboursOnTheAttentionArcStaggerTheirLabels() {
        for (count in 2..5) {
            val agents = (0 until count).map { AgentSummary("w$it", "waits $it", AgentStatus.WAITING, sortAt = it.toLong()) }
            val parked = OrbitLayout.plan(agents).filter { it.band == OrbitLayout.Band.ATTENTION && it.ring == 0 }
                .sortedBy { it.positionAt(0.0).x }
            parked.zipWithNext().forEach { (left, right) ->
                assertTrue("labels of neighbours $count must use different tiers", left.labelTier != right.labelTier)
            }
        }
    }
}
