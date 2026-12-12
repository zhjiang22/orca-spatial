package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class AgentModelsTest {
    @Test
    fun wireValuesRoundTripAndUnknownIsMissingEvidence() {
        AgentStatus.entries.forEach { assertEquals(it, AgentStatus.fromWire(it.wire)) }
        assertEquals(AgentStatus.WAITING, AgentStatus.fromWire(" Waiting "))
        assertEquals(AgentStatus.UNVERIFIABLE, AgentStatus.fromWire("brand-new-state"))
        assertEquals(AgentStatus.UNVERIFIABLE, AgentStatus.fromWire(null))
    }

    @Test
    fun needsYouMatchesDesktopBadge() {
        val needsYou = AgentStatus.entries.filter { it.needsYou }.map { it.wire }.toSet()
        assertEquals(setOf("waiting", "blocked", "permission"), needsYou)
    }

    @Test
    fun ranksAreUniqueAndMatchDesktopOrder() {
        assertEquals(AgentStatus.entries.size, AgentStatus.entries.map { it.rank }.toSet().size)
        val desktopOrder = listOf(
            "waiting", "blocked", "permission", "failed", "unconfirmed", "working",
            "monitoring", "interrupted", "unverifiable", "done", "idle",
        )
        assertEquals(desktopOrder, AgentStatus.entries.sortedBy { it.rank }.map { it.wire })
    }

    @Test
    fun orderingUsesRankThenRecency() {
        val snapshot = AgentSnapshot(
            listOf(
                AgentSummary("a", "old work", AgentStatus.WORKING, sortAt = 1),
                AgentSummary("b", "new work", AgentStatus.WORKING, sortAt = 5),
                AgentSummary("c", "done", AgentStatus.DONE, sortAt = 9),
                AgentSummary("d", "asks", AgentStatus.PERMISSION, sortAt = 0),
            ),
            SnapshotSource.LIVE, 0L,
        )
        assertEquals(listOf("d", "b", "a", "c"), snapshot.ordered().map { it.id })
        assertEquals(1, snapshot.needsYouCount)
    }
}

class OrbVisualsTest {
    @Test
    fun everyStatusHasAStyleAndOnlyAttentionMoodsCue() {
        AgentStatus.entries.forEach { status ->
            val style = OrbVisuals.styleOf(status)
            assertTrue(style.radiusMeters > 0f)
            if (status.needsYou) {
                assertEquals(OrbMood.NEEDS_YOU, style.mood)
                assertEquals(AttentionCue.NEEDS_YOU, style.enterCue)
                assertEquals("needs-you orbs park facing the user", 0f, style.orbitSpeedFactor)
            }
        }
        assertEquals(OrbMood.UNKNOWN, OrbVisuals.moodOf(AgentStatus.UNVERIFIABLE))
        assertEquals(OrbMood.UNKNOWN, OrbVisuals.moodOf(AgentStatus.UNCONFIRMED))
        assertEquals(null, OrbVisuals.styleOf(AgentStatus.WORKING).enterCue)
    }

    @Test
    fun moodsAreVisuallyDistinct() {
        val colors = OrbMood.entries.map { OrbVisuals.styleOf(it).color }
        assertEquals(colors.size, colors.toSet().size)
    }

    @Test
    fun pulseStaysWithinAmplitude() {
        val style = OrbVisuals.styleOf(AgentStatus.WAITING)
        var t = 0.0
        while (t < 3.0) {
            val s = OrbVisuals.pulseScale(style, t, phase = 0.3)
            assertTrue(s >= 1f - style.pulseAmplitude - 1e-4f && s <= 1f + style.pulseAmplitude + 1e-4f)
            t += 0.01
        }
        assertEquals(1f, OrbVisuals.pulseScale(OrbVisuals.styleOf(AgentStatus.DONE), 1.234, 0.0))
    }
}

class OrbitLayoutTest {
    private fun agent(id: String, status: AgentStatus, sortAt: Long = 0) =
        AgentSummary(id, "Agent $id", status, sortAt = sortAt)

    @Test
    fun emptyInputHasNoSlots() {
        assertTrue(OrbitLayout.plan(emptyList()).isEmpty())
    }

    @Test
    fun everyAgentGetsExactlyOneSlotInItsBand() {
        val agents = AgentStatus.entries.mapIndexed { i, s -> agent("a$i", s) }
        val slots = OrbitLayout.plan(agents)
        assertEquals(agents.map { it.id }.toSet(), slots.map { it.agentId }.toSet())
        assertEquals(agents.size, slots.size)
        agents.forEach { a ->
            val slot = slots.single { it.agentId == a.id }
            assertEquals(OrbitLayout.bandOf(a.status), slot.band)
        }
    }

    @Test
    fun attentionOrbsParkInFrontAndAboveTheRings() {
        val agents = (0 until 3).map { agent("w$it", AgentStatus.WAITING, sortAt = it.toLong()) } +
            (0 until 4).map { agent("k$it", AgentStatus.WORKING) }
        val slots = OrbitLayout.plan(agents)
        val parked = slots.filter { it.band == OrbitLayout.Band.ATTENTION }
        assertEquals(3, parked.size)
        parked.forEach { slot ->
            assertTrue(slot.parked)
            val p0 = slot.positionAt(0.0)
            val p9 = slot.positionAt(9.0)
            assertEquals("parked orbs do not move", p0, p9)
            assertTrue("in front of the core", p0.z > 0.1f)
            assertTrue("above the orbit planes", p0.y > 0.03f)
        }
        // The most recent waiting agent (highest sortAt) is straight ahead.
        val first = parked.single { it.agentId == "w2" }.positionAt(0.0)
        assertTrue(abs(first.x) < 1e-6f)
        // Symmetric spread for the other two.
        val xs = parked.map { it.positionAt(0.0).x }.sorted()
        assertEquals(-xs[0], xs[2], 1e-5f)
    }

    @Test
    fun orbitingOrbsMoveAndStayInsideTheVolume() {
        val agents = (0 until 40).map { i -> agent("x$i", AgentStatus.entries[i % AgentStatus.entries.size]) }
        val maxRadius = 0.27f
        val maxHalfHeight = 0.2f
        val plan = OrbitLayout.layout(agents, maxRadius, maxHalfHeight, maxOrbs = Int.MAX_VALUE)
        val slots = plan.slots
        assertEquals(40, slots.size + plan.hidden.size)
        assertEquals(agents.map { it.id }.toSet(), (slots.map { it.agentId } + plan.hidden).toSet())
        assertEquals(3, slots.count { it.parked })
        assertTrue(plan.hidden.all { id -> agents.single { it.id == id }.status.needsYou })
        var t = 0.0
        while (t < 60.0) {
            slots.forEach { slot ->
                val p = slot.positionAt(t)
                val orb = OrbVisuals.BASE_RADIUS_METERS * 1.25f * slot.scale
                assertTrue("horizontal bound ${slot.agentId}", hypot(p.x, p.z) + orb <= maxRadius + 1e-4f)
                assertTrue("vertical bound ${slot.agentId}", abs(p.y) + orb <= maxHalfHeight + 1e-4f)
            }
            t += 2.5
        }
        val working = slots.first { it.band == OrbitLayout.Band.ACTIVE }
        assertFalse(working.parked)
        assertTrue(working.positionAt(0.0) != working.positionAt(5.0))
    }

    @Test
    fun orbsOnTheSameRingKeepTheirSpacing() {
        val agents = (0 until 6).map { agent("r$it", AgentStatus.WORKING) }
        val slots = OrbitLayout.plan(agents)
        val ring = slots.filter { it.band == OrbitLayout.Band.ACTIVE && it.ring == 0 }
        for (t in listOf(0.0, 7.0, 33.0)) {
            val points = ring.map { it.positionAt(t) }
            for (i in points.indices) for (j in i + 1 until points.size) {
                val d = hypot(hypot(points[i].x - points[j].x, points[i].y - points[j].y), points[i].z - points[j].z)
                assertTrue("orbs $i and $j collide at t=$t (d=$d)", d > OrbVisuals.BASE_RADIUS_METERS * 2)
            }
        }
    }

    @Test
    fun layoutIsDeterministic() {
        val agents = (0 until 9).map { agent("d$it", AgentStatus.entries[it]) }
        assertEquals(OrbitLayout.plan(agents), OrbitLayout.plan(agents.reversed()))
    }
}

class AttentionTrackerTest {
    private fun snap(source: SnapshotSource, vararg agents: Pair<String, AgentStatus>) =
        AgentSnapshot(agents.map { (id, s) -> AgentSummary(id, "T-$id", s) }, source, 0L)

    @Test
    fun firstSnapshotIsABaselineNotNews() {
        val tracker = AttentionTracker()
        val events = tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WAITING, "b" to AgentStatus.FAILED), 0)
        assertTrue(events.isEmpty())
    }

    @Test
    fun transitionsProduceOneCueEach() {
        val tracker = AttentionTracker()
        tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WORKING, "b" to AgentStatus.WORKING), 0)
        val events = tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.PERMISSION, "b" to AgentStatus.DONE), 1_000)
        assertEquals(
            setOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU), AttentionEvent("b", "T-b", AttentionCue.FINISHED)),
            events.toSet(),
        )
        // Same state again: nothing new.
        assertTrue(tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.PERMISSION, "b" to AgentStatus.DONE), 2_000).isEmpty())
    }

    @Test
    fun newAgentNeedingYouIsNewsButOldDoneIsNot() {
        val tracker = AttentionTracker()
        tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WORKING), 0)
        val events = tracker.observe(
            snap(SnapshotSource.LIVE, "a" to AgentStatus.WORKING, "n" to AgentStatus.WAITING, "o" to AgentStatus.DONE), 500,
        )
        assertEquals(listOf(AttentionEvent("n", "T-n", AttentionCue.NEEDS_YOU)), events)
    }

    @Test
    fun cooldownMarksFlappingInsteadOfDroppingIt() {
        val tracker = AttentionTracker(perAgentCooldownMillis = 10_000)
        tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WORKING), 0)
        assertEquals(
            listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU)),
            tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WAITING), 1_000),
        )
        tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WORKING), 2_000)
        // Waiting again 2 s later is still news (the ladder needs it), but inside the cooldown.
        assertEquals(
            listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU, inCooldown = true)),
            tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WAITING), 3_000),
        )
        tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WORKING), 11_000)
        // The cooldown runs from the last cue outside it (1 s), not from the one it marked (3 s).
        assertEquals(
            listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU)),
            tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.BLOCKED), 11_500),
        )
    }

    @Test
    fun switchingSourceResetsTheBaseline() {
        val tracker = AttentionTracker()
        tracker.observe(snap(SnapshotSource.DEMO, "a" to AgentStatus.WORKING), 0)
        assertTrue(tracker.observe(snap(SnapshotSource.LIVE, "a" to AgentStatus.WAITING), 100).isEmpty())
    }

    /** Agents as (id, status, Orca's state clock: 0 when the host gave none). */
    private fun clocked(source: SnapshotSource, vararg agents: Triple<String, AgentStatus, Long>) =
        AgentSnapshot(agents.map { (id, s, since) -> AgentSummary(id, "T-$id", s, stateSince = since) }, source, 0L)

    private fun asking(status: AgentStatus, since: Long) = clocked(SnapshotSource.LIVE, Triple("a", status, since))

    @Test
    fun askingAgainBetweenTwoReadsIsNews() {
        // The agent asked, was answered, worked and asked again, and the read in between missed
        // the work: both reads find it waiting, only Orca's state clock moved.
        val tracker = AttentionTracker()
        tracker.observe(asking(AgentStatus.WORKING, since = 1_000), 0)
        val news = listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU))
        assertEquals(news, tracker.observe(asking(AgentStatus.PERMISSION, since = 2_000), 2_000))
        assertEquals("asked again", news, tracker.observe(asking(AgentStatus.PERMISSION, since = 19_000), 20_000))
        assertTrue("the same request read again", tracker.observe(asking(AgentStatus.PERMISSION, since = 19_000), 21_000).isEmpty())
        assertTrue(
            "the same request in another \"needs you\" status",
            tracker.observe(asking(AgentStatus.WAITING, since = 19_000), 22_000).isEmpty(),
        )
        assertEquals(
            "asked again in another \"needs you\" status",
            news,
            tracker.observe(asking(AgentStatus.BLOCKED, since = 39_000), 40_000),
        )
    }

    @Test
    fun askingAgainInsideTheCooldownIsMarked() {
        val tracker = AttentionTracker(perAgentCooldownMillis = 10_000)
        tracker.observe(asking(AgentStatus.WORKING, since = 500), 0)
        assertEquals(
            listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU)),
            tracker.observe(asking(AgentStatus.PERMISSION, since = 1_000), 1_000),
        )
        val marked = listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU, inCooldown = true))
        assertEquals(marked, tracker.observe(asking(AgentStatus.PERMISSION, since = 3_000), 4_000))
        assertEquals(marked, tracker.observe(asking(AgentStatus.PERMISSION, since = 6_000), 7_000))
        // As for any cue: the cooldown runs from the last one outside it (1 s).
        assertEquals(
            listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU)),
            tracker.observe(asking(AgentStatus.PERMISSION, since = 11_000), 11_500),
        )
    }

    @Test
    fun aSteadyOrMissingStateClockIsNoNews() {
        val tracker = AttentionTracker()
        tracker.observe(asking(AgentStatus.WORKING, since = 0), 0)
        assertEquals(1, tracker.observe(asking(AgentStatus.PERMISSION, since = 5_000), 5_000).size)
        assertTrue("unchanged", tracker.observe(asking(AgentStatus.PERMISSION, since = 5_000), 6_000).isEmpty())
        assertTrue("the host stopped sending it", tracker.observe(asking(AgentStatus.PERMISSION, since = 0), 20_000).isEmpty())
        assertTrue("the read before had none", tracker.observe(asking(AgentStatus.PERMISSION, since = 30_000), 40_000).isEmpty())
        assertTrue(tracker.observe(asking(AgentStatus.PERMISSION, since = 30_000), 41_000).isEmpty())
    }

    @Test
    fun onlyAgentsThatNeedYouAskAgain() {
        // Finished, failed or working again without the read seeing the turn in between: not news
        // (a missed "finished" costs little, and whether Orca moves those clocks without a new
        // turn is unverified).
        val tracker = AttentionTracker()
        val moods = listOf(AgentStatus.DONE, AgentStatus.FAILED, AgentStatus.INTERRUPTED, AgentStatus.WORKING, AgentStatus.IDLE)
        fun all(since: Long) = clocked(SnapshotSource.LIVE, *moods.map { Triple(it.wire, it, since) }.toTypedArray())
        tracker.observe(all(since = 1_000), 0)
        assertTrue(tracker.observe(all(since = 30_000), 60_000).isEmpty())
    }

    @Test
    fun aBaselineComparesNoStateClocks() {
        val tracker = AttentionTracker()
        assertTrue(tracker.observe(asking(AgentStatus.PERMISSION, since = 5_000), 0).isEmpty())
        // Another source, then a reset: each first snapshot is a baseline, whatever clocks it has.
        assertTrue(
            tracker.observe(clocked(SnapshotSource.DEMO, Triple("a", AgentStatus.PERMISSION, 7_000L)), 1_000).isEmpty(),
        )
        tracker.reset()
        assertTrue(tracker.observe(asking(AgentStatus.PERMISSION, since = 9_000), 2_000).isEmpty())
        assertEquals(
            "news after the baseline",
            listOf(AttentionEvent("a", "T-a", AttentionCue.NEEDS_YOU)),
            tracker.observe(asking(AgentStatus.PERMISSION, since = 11_000), 12_000),
        )
    }
}

class DemoAgentsTest {
    @Test
    fun demoIsLabelledAndCoversAttentionMoods() {
        val moods = mutableSetOf<OrbMood>()
        for (second in 0 until DemoAgents.LOOP_SECONDS) {
            val snapshot = DemoAgents.snapshotAt(second.toLong(), 1_000_000L)
            assertEquals(SnapshotSource.DEMO, snapshot.source)
            snapshot.agents.forEach { moods += OrbVisuals.moodOf(it.status) }
        }
        assertTrue(moods.containsAll(listOf(OrbMood.NEEDS_YOU, OrbMood.WORKING, OrbMood.DONE, OrbMood.FAILED, OrbMood.IDLE)))
    }

    @Test
    fun demoTimelineCuesEachScriptedChangeOnceEveryLoop() {
        // Three loops, so the ends of loops are crossed too; the tracker asks again on a moved
        // state clock, so a sample's clock that moved while it waits would show here.
        val tracker = AttentionTracker()
        val cues = mutableListOf<Pair<Long, Pair<String, AttentionCue>>>()
        for (second in 0..3L * DemoAgents.LOOP_SECONDS) {
            tracker.observe(DemoAgents.snapshotAt(second, START), START + second * 1_007).forEach {
                cues += second to (it.agentId to it.cue)
            }
        }
        val loop = listOf(
            15L to ("demo:checkout-fix" to AttentionCue.NEEDS_YOU),
            35L to ("demo:flaky-tests" to AttentionCue.FAILED),
            60L to ("demo:auth-refactor" to AttentionCue.NEEDS_YOU),
            82L to ("demo:checkout-fix" to AttentionCue.FINISHED),
        )
        assertEquals((0 until 3).flatMap { n -> loop.map { (at, cue) -> at + n * DemoAgents.LOOP_SECONDS to cue } }, cues)
    }

    @Test
    fun aSampleStateClockHoldsWhileItsStatusDoes() {
        var previous = DemoAgents.snapshotAt(0, START).agents.associateBy { it.id }
        previous.values.forEach { assertEquals("everything starts with the preview", START, it.stateSince) }
        for (second in 1..3L * DemoAgents.LOOP_SECONDS) {
            val snapshot = DemoAgents.snapshotAt(second, START)
            assertEquals(START + second * 1_000, snapshot.publishedAt)
            snapshot.agents.forEach { agent ->
                val before = previous.getValue(agent.id)
                // Also across the end of a loop: "Refactor session auth" works from second 80 to 60.
                val expected = if (agent.status == before.status) before.stateSince else START + second * 1_000
                assertEquals("${agent.id} at second $second", expected, agent.stateSince)
            }
            previous = snapshot.agents.associateBy { it.id }
        }
    }

    private companion object {
        /** When the preview started: neither a whole second nor a whole number of loops. */
        const val START = 1_764_592_496_789L
    }
}
