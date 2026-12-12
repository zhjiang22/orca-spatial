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

    /** Drives tracker + policy together, the way AgentHub does, with the production cue cooldown. */
    private class Rig(config: AttentionConfig = AttentionConfig()) {
        val tracker = AttentionTracker()
        val policy = AttentionPolicy(config)

        fun snapshot(now: Long, vararg agents: AgentSummary, quiet: Boolean = false): List<AttentionAction> {
            val snapshot = AgentSnapshot(agents.toList(), SnapshotSource.LIVE, now)
            return policy.onSnapshot(snapshot, tracker.observe(snapshot, now), now, quiet)
        }

        fun tick(now: Long, quiet: Boolean = false, orbitInView: Boolean = false) = policy.tick(now, quiet, orbitInView)

        /** Ticks every second over (from, to], collecting everything the policy asked for. */
        fun run(from: Long, to: Long, quiet: Boolean = false, orbitInView: Boolean = false): List<AttentionAction> =
            runTimed(from, to, quiet, orbitInView).map { it.second }

        /** Like [run], with the tick each action came from. */
        fun runTimed(from: Long, to: Long, quiet: Boolean = false, orbitInView: Boolean = false): List<Pair<Long, AttentionAction>> {
            val out = mutableListOf<Pair<Long, AttentionAction>>()
            var t = from + 1_000
            while (t <= to) {
                tick(t, quiet, orbitInView).forEach { out += t to it }
                t += 1_000
            }
            return out
        }
    }

    private fun agent(id: String, status: AgentStatus, stateSince: Long = 0L) =
        AgentSummary(id, "Agent $id", status, workspace = "ws-$id", worktreeId = "wt-$id", stateSince = stateSince)

    private fun agents(ids: List<String>, status: AgentStatus) = ids.map { agent(it, status) }.toTypedArray()

    private fun reminder(agentId: String?, count: Int = 1, members: Set<String> = setOfNotNull(agentId)) =
        Chime(AttentionCue.NEEDS_YOU, agentId, count, config.reminderVolume, reminder = true, members = members)

    @Test
    fun mergedChimeMembersExcludeHistoricalWaitsAndResults() {
        for (status in listOf(AgentStatus.WAITING, AgentStatus.DONE)) {
            val rig = Rig()
            val historical = agent("historical", status)
            rig.snapshot(0, historical, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
            val chime = rig.snapshot(1_000, historical, agent("a", status), agent("b", status))
                .filterIsInstance<Chime>().single()
            assertEquals(setOf("a", "b"), chime.members)
            assertNull(chime.agentId)
            assertEquals(2, chime.count)
        }
    }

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
    fun askingAgainInsideTheCooldownFlashesWithoutAChimeAndClimbsTheLadder() {
        // The agent asks for permission, the user approves, and 8 s after the first request it asks
        // for the next one - inside the 10 s cooldown. That used to stay silent and never escalate.
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU)), Chime(AttentionCue.NEEDS_YOU, "a", 1, 1f, reminder = false)),
            rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION)),
        )
        assertTrue(rig.snapshot(4_000, agent("a", AgentStatus.WORKING)).isEmpty())
        assertEquals(listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU))), rig.snapshot(9_000, agent("a", AgentStatus.PERMISSION)))
        val item = rig.policy.item("a")!!
        assertEquals(AttentionLevel.NOTICE, item.level)
        assertEquals(9_000L, item.since)
        // The ladder runs from the second request: pop-up after 45 s, reminders after 3 and 6 min.
        assertEquals(
            listOf(54_000L to Nudge("a", "Agent a", 9_000), 189_000L to reminder("a"), 369_000L to reminder("a")),
            rig.runTimed(9_000, 9_000 + 20 * 60_000),
        )
    }

    /** How far the first request (since 600, news at 1 s) got before the agent asked again. */
    private class History(val name: String, val reached: (AttentionItem) -> Boolean, val play: (Rig) -> Long)

    @Test
    fun askingAgainUnseenStartsOverWhereverTheFirstRequestGot() {
        // Each history returns when the next read comes: it finds the agent waiting again, its
        // state clock one second earlier. The work in between fell between two reads.
        val histories = listOf(
            History("handled here", { it.acknowledged && it.level == AttentionLevel.QUIET }) { rig ->
                rig.policy.acknowledge("a")
                15_000L
            },
            History("snoozed", { it.snoozed }) { rig ->
                rig.policy.snooze("a", 5_000)
                15_000L
            },
            History("seen in the orbit", { it.seen }) { rig ->
                rig.run(1_000, 4_000, orbitInView = true)
                15_000L
            },
            History("nudged", { it.level == AttentionLevel.NUDGE }) { rig ->
                rig.run(1_000, 50_000)
                50_000L
            },
            History("insisting", { it.level == AttentionLevel.INSIST }) { rig ->
                rig.run(1_000, 200_000)
                200_000L
            },
        )
        for (history in histories) {
            val rig = Rig()
            rig.snapshot(0, agent("a", AgentStatus.WORKING, stateSince = 1))
            rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION, stateSince = 600))
            val at = history.play(rig)
            assertTrue(history.name, history.reached(rig.policy.item("a")!!))
            val since = at - 1_000

            assertEquals(
                history.name,
                listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU)), Chime(AttentionCue.NEEDS_YOU, "a", 1, 1f, reminder = false)),
                rig.snapshot(at, agent("a", AgentStatus.PERMISSION, stateSince = since)),
            )
            assertEquals(
                history.name,
                AttentionItem(
                    "a", "Agent a", AgentStatus.PERMISSION, "ws-a", "wt-a", since,
                    AttentionLevel.NOTICE, seen = false, acknowledged = false, snoozedUntil = 0L,
                ),
                rig.policy.item("a"),
            )
            // A whole new ladder: its pop-up and both reminders, and no old snooze ending.
            assertEquals(
                history.name,
                listOf(at + 45_000 to Nudge("a", "Agent a", since), at + 180_000 to reminder("a"), at + 360_000 to reminder("a")),
                rig.runTimed(at, at + 20 * 60_000),
            )
        }
    }

    @Test
    fun askingAgainUnseenInsideTheCooldownFlashesWithoutAChimeAndStartsOver() {
        // As measured: the user approved at once, and the next request came 4 s after the first
        // but was read only on the next poll, 8 s after it.
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING, stateSince = 1))
        rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION, stateSince = 600))
        rig.policy.acknowledge("a")
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU))),
            rig.snapshot(9_000, agent("a", AgentStatus.PERMISSION, stateSince = 4_600)),
        )
        val item = rig.policy.item("a")!!
        assertEquals(AttentionLevel.NOTICE, item.level)
        assertFalse(item.acknowledged)
        assertEquals(4_600L, item.since)
        assertEquals(
            listOf(54_000L to Nudge("a", "Agent a", 4_600), 189_000L to reminder("a"), 369_000L to reminder("a")),
            rig.runTimed(9_000, 9_000 + 20 * 60_000),
        )
    }

    @Test
    fun aFastHostClockDoesNotMoveTheIdentityOfAnOpenReminder() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        val request = agent("a", AgentStatus.PERMISSION, stateSince = 58_000)
        rig.snapshot(1_000, request)
        val nudge = rig.tick(46_000).filterIsInstance<Nudge>().single()
        rig.snapshot(48_000, request)
        assertEquals(1_000L, rig.policy.item("a")!!.since)
        assertEquals("a", NudgeTargets.resolve(nudge, rig.policy.items)?.agentId)
    }

    @Test
    fun aSteadyOrMissingStateClockLeavesTheRequestAsItWas() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING, stateSince = 1), agent("b", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION, stateSince = 600), agent("b", AgentStatus.PERMISSION))
        rig.policy.acknowledge("a")
        rig.policy.acknowledge("b")
        // Read again and again: a's clock unchanged, then gone, then back; b's host starts sending one.
        listOf(600L to 9_000L, 0L to 9_000L, 40_000L to 0L).forEachIndexed { n, (a, b) ->
            val now = 15_000L * (n + 1)
            assertTrue(rig.snapshot(now, agent("a", AgentStatus.PERMISSION, a), agent("b", AgentStatus.PERMISSION, b)).isEmpty())
        }
        listOf("a", "b").forEach { id ->
            val item = rig.policy.item(id)!!
            assertTrue(item.acknowledged)
            assertEquals(AttentionLevel.QUIET, item.level)
        }
        assertTrue(rig.run(45_000, 20 * 60_000).isEmpty())
    }

    @Test
    fun anAgentWaitingAtConnectThatAsksAgainLaterIsNews() {
        val rig = Rig()
        assertTrue("a baseline, state clock or not", rig.snapshot(0, agent("a", AgentStatus.PERMISSION, stateSince = 1)).isEmpty())
        assertEquals(AttentionLevel.QUIET, rig.policy.item("a")?.level)
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.NEEDS_YOU)), Chime(AttentionCue.NEEDS_YOU, "a", 1, 1f, reminder = false)),
            rig.snapshot(30_000, agent("a", AgentStatus.PERMISSION, stateSince = 29_000)),
        )
        assertEquals(AttentionLevel.NOTICE, rig.policy.item("a")?.level)
        assertEquals(listOf(75_000L to Nudge("a", "Agent a", 29_000)), rig.runTimed(30_000, 80_000))
    }

    @Test
    fun failuresAndFinishesInsideTheCooldownFlashWithoutAChime() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING))
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.FINISHED)), Chime(AttentionCue.FINISHED, "a", 1, 1f, reminder = false)),
            rig.snapshot(1_000, agent("a", AgentStatus.DONE)),
        )
        // Quick follow-up turns finish, then fail, within 10 s of that chime: ripples, no sound.
        rig.snapshot(3_000, agent("a", AgentStatus.WORKING))
        assertEquals(listOf(Flash(mapOf("a" to AttentionCue.FINISHED))), rig.snapshot(6_000, agent("a", AgentStatus.DONE)))
        rig.snapshot(7_000, agent("a", AgentStatus.WORKING))
        assertEquals(listOf(Flash(mapOf("a" to AttentionCue.FAILED))), rig.snapshot(9_000, agent("a", AgentStatus.FAILED)))
        // The cooldown runs from that first chime, so once it is over the agent chimes again.
        rig.snapshot(15_000, agent("a", AgentStatus.WORKING))
        assertEquals(
            listOf(Flash(mapOf("a" to AttentionCue.FAILED)), Chime(AttentionCue.FAILED, "a", 1, 1f, reminder = false)),
            rig.snapshot(20_000, agent("a", AgentStatus.FAILED)),
        )
    }

    @Test
    fun anAgentInItsCooldownLeavesTheChimeToTheRestOfTheBatch() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.PERMISSION), agent("b", AgentStatus.WORKING))
        rig.snapshot(3_000, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        assertEquals(
            listOf(
                Flash(mapOf("a" to AttentionCue.NEEDS_YOU, "b" to AttentionCue.NEEDS_YOU)),
                Chime(AttentionCue.NEEDS_YOU, "b", 1, 1f, reminder = false),
            ),
            rig.snapshot(6_000, agent("a", AgentStatus.PERMISSION), agent("b", AgentStatus.WAITING)),
        )
        assertEquals(AttentionLevel.NOTICE, rig.policy.item("a")?.level)
        assertEquals(AttentionLevel.NOTICE, rig.policy.item("b")?.level)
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
    fun fiveAgentsAskingAtOnceGetOnePopUpAndTwoReminderChimes() {
        // Same tick, so the result must not depend on the merge window. Before: five pop-ups at
        // 46 s, then chimes at 181, 183, 185, 187, 189 s and again at 361-369 s.
        for (window in listOf(0L, config.mergeWindowMillis)) {
            val rig = Rig(config.copy(mergeWindowMillis = window))
            val ids = listOf("a", "b", "c", "d", "e")
            rig.snapshot(0, *agents(ids, AgentStatus.WORKING))
            val first = rig.snapshot(1_000, *agents(ids, AgentStatus.PERMISSION))
            assertEquals(Chime(AttentionCue.NEEDS_YOU, null, 5, 1f, reminder = false, members = ids.toSet()), first.filterIsInstance<Chime>().single())
            assertEquals(
                "merge window $window",
                listOf(
                    46_000L to Nudge("a", "Agent a", 1_000, count = 5, requests = ids.associateWith { 1_000L }),
                    181_000L to reminder(null, count = 5, members = ids.toSet()),
                    361_000L to reminder(null, count = 5, members = ids.toSet()),
                ),
                rig.runTimed(1_000, 1_000 + 20 * 60_000),
            )
        }
    }

    @Test
    fun afterALongSleepOneTickGivesAtMostOnePopUpAndOneReminder() {
        val rig = Rig()
        val ids = listOf("a", "b", "c")
        rig.snapshot(0, *agents(ids, AgentStatus.WORKING))
        rig.snapshot(1_000, *agents(ids, AgentStatus.WAITING))
        // The headset slept for two hours, so every step came due at once. This tick used to
        // return [Nudge, Chime, Nudge, Nudge], followed by a chime every 2 s.
        val wake = 1_000 + 2 * 60 * 60_000L
        assertEquals(listOf(Nudge("a", "Agent a", 1_000, count = 3, requests = ids.associateWith { 1_000L }), reminder(null, count = 3, members = ids.toSet())), rig.tick(wake))
        assertEquals(
            listOf(wake + config.insistRepeatMillis to reminder(null, count = 3, members = ids.toSet())),
            rig.runTimed(wake, wake + 20 * 60_000),
        )
    }

    @Test
    fun agentsThatStartWaitingSecondsApartShareThePopUpAndTheReminders() {
        val rig = Rig()
        // One second apart, e first: per agent that would be a pop-up a second for five seconds.
        val order = listOf("e", "d", "c", "b", "a")
        rig.snapshot(0, *agents(order, AgentStatus.WORKING))
        order.indices.forEach { n ->
            val statuses = order.mapIndexed { i, id -> agent(id, if (i <= n) AgentStatus.PERMISSION else AgentStatus.WORKING) }
            rig.snapshot((n + 1) * 1_000L, *statuses.toTypedArray())
        }
        // The pop-up names the agent that has waited longest and opens it.
        assertEquals(
            listOf(
                46_000L to Nudge("e", "Agent e", 1_000, count = 5,
                    requests = order.mapIndexed { i, id -> id to (i + 1) * 1_000L }.toMap()),
                181_000L to reminder(null, count = 5, members = order.toSet()),
                361_000L to reminder(null, count = 5, members = order.toSet()),
            ),
            rig.runTimed(5_000, 20 * 60_000),
        )
    }

    @Test
    fun agentsThatStartWaitingAMinuteApartKeepTheirOwnPopUpsAndReminders() {
        val rig = Rig()
        rig.snapshot(0, agent("a", AgentStatus.WORKING), agent("b", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WORKING))
        assertEquals(listOf(46_000L to Nudge("a", "Agent a", 1_000)), rig.runTimed(1_000, 60_000))
        rig.snapshot(61_000, agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WAITING))
        assertEquals(
            listOf(
                106_000L to Nudge("b", "Agent b", 61_000),
                181_000L to reminder("a"),
                241_000L to reminder("b"),
                361_000L to reminder("a"),
                421_000L to reminder("b"),
            ),
            rig.runTimed(60_000, 20 * 60_000),
        )
    }

    @Test
    fun remindersHeldBackByTheChimeGapJoinTheNextChime() {
        val rig = Rig()
        rig.snapshot(0, *agents(listOf("a", "b", "c"), AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WAITING), agent("c", AgentStatus.WORKING))
        rig.run(1_000, 180_000)
        // Another agent chimes half a second before the reminders of a and b are due.
        rig.snapshot(180_500, agent("a", AgentStatus.WAITING), agent("b", AgentStatus.WAITING), agent("c", AgentStatus.PERMISSION))
        val chimes = rig.runTimed(180_000, 200_000).filter { it.second is Chime }
        assertEquals(listOf(183_000L to reminder(null, count = 2, members = setOf("a", "b"))), chimes)
    }

    @Test
    fun nudgeCarriesOnlyTheExactMergedRounds() {
        val rig = Rig()
        val ids = listOf("a", "b", "later", "handled", "muted", "snoozed")
        rig.snapshot(0, *agents(ids, AgentStatus.WORKING))
        fun rows(bWaiting: Boolean, laterWaiting: Boolean) = ids.map { id ->
            val waits = when (id) {
                "b" -> bWaiting
                "later" -> laterWaiting
                else -> true
            }
            agent(id, if (waits) AgentStatus.WAITING else AgentStatus.WORKING).copy(muted = id == "muted")
        }.toTypedArray()
        rig.snapshot(1_000, *rows(false, false))
        rig.policy.acknowledge("handled")
        rig.policy.snooze("snoozed", 1_000)
        rig.snapshot(11_000, *rows(true, false))
        rig.snapshot(40_000, *rows(true, true))
        val nudge = rig.tick(46_000).filterIsInstance<Nudge>().single()
        assertEquals(mapOf("a" to 1_000L, "b" to 11_000L), nudge.requests)
        assertEquals(nudge.requests.size, nudge.count)
        // The captured batch stays unchanged after a later snapshot and user action.
        rig.policy.acknowledge("a")
        rig.snapshot(47_000, *rows(true, true))
        assertEquals(mapOf("a" to 1_000L, "b" to 11_000L), nudge.requests)
    }

    @Test
    fun aMergedPopUpCountsOnlyAgentsStillAsking() {
        val rig = Rig()
        val muted = agent("b", AgentStatus.WORKING).copy(muted = true)
        rig.snapshot(0, agent("a", AgentStatus.WORKING), muted, agent("c", AgentStatus.WORKING))
        rig.snapshot(1_000, agent("a", AgentStatus.WAITING), muted.copy(status = AgentStatus.WAITING), agent("c", AgentStatus.WAITING))
        rig.policy.acknowledge("c")
        assertEquals(
            listOf(46_000L to Nudge("a", "Agent a", 1_000), 181_000L to reminder("a"), 361_000L to reminder("a")),
            rig.runTimed(1_000, 20 * 60_000),
        )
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
