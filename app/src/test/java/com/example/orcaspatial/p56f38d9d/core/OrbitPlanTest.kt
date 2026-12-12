package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

class OrbitPlanTest {
    private fun agent(id: String, status: AgentStatus, childOf: String? = null, sortAt: Long = 0) =
        AgentSummary(id, "Agent $id", status, sortAt = sortAt, childOf = childOf)

    private fun radii(plan: OrbitPlan, band: OrbitLayout.Band) =
        plan.slots.filter { it.band == band }.map { it.radiusMeters }

    @Test
    fun aCrowdedBandPushesTheBandsOutsideItFurtherOut() {
        val agents = (0 until 12).map { agent("k$it", AgentStatus.WORKING) } +
            (0 until 3).map { agent("d$it", AgentStatus.DONE) } +
            (0 until 3).map { agent("i$it", AgentStatus.IDLE) }
        val plan = OrbitLayout.layout(agents)
        val active = radii(plan, OrbitLayout.Band.ACTIVE)
        val results = radii(plan, OrbitLayout.Band.RESULTS)
        val quiet = radii(plan, OrbitLayout.Band.QUIET)
        assertTrue("the active band overflows onto a second ring", active.distinct().size == 2)
        assertTrue("results ring outside every active ring", results.min() > active.max() + 1e-4f)
        assertTrue("quiet ring outside every results ring", quiet.min() > results.max() + 1e-4f)
        val guides = plan.guides.map { it.radiusMeters }
        assertEquals("one guide per ring, no two at the same radius", guides.size, guides.distinct().size)
        assertEquals(guides.sorted(), guides)
    }

    @Test
    fun crowdedLayoutsStillFitTheVolume() {
        val agents = (0 until 14).map { agent("k$it", AgentStatus.WORKING) } +
            (0 until 14).map { agent("d$it", AgentStatus.DONE) } +
            (0 until 14).map { agent("i$it", AgentStatus.IDLE) }
        val plan = OrbitLayout.layout(agents, maxOrbs = Int.MAX_VALUE)
        plan.slots.forEach { slot ->
            val p = slot.positionAt(3.0)
            val orb = OrbVisuals.BASE_RADIUS_METERS * 1.25f * slot.scale
            assertTrue("horizontal bound ${slot.agentId}", hypot(p.x, p.z) + orb <= 0.27f + 1e-4f)
        }
        assertTrue(plan.guides.all { it.radiusMeters <= 0.27f })
    }

    @Test
    fun atMostMaxOrbsAreDrawnAndTheMostUrgentStay() {
        val agents = (0 until 5).map { agent("w$it", AgentStatus.WAITING) } +
            (0 until 25).map { agent("i$it", AgentStatus.IDLE, sortAt = it.toLong()) }
        val plan = OrbitLayout.layout(agents, maxOrbs = 24)
        assertEquals(24, plan.slots.size)
        assertEquals(6, plan.hidden.size)
        assertEquals(listOf("w0", "w1", "w2"), plan.slots.filter { it.parked }.map { it.agentId })
        assertEquals(listOf("w3", "w4"), plan.hidden.filter { it.startsWith("w") })
        assertEquals(4, plan.hidden.count { it.startsWith("i") })
        assertTrue(plan.slots.none { it.agentId in plan.hidden })
    }

    @Test
    fun theSelectedAgentIsAlwaysDrawn() {
        val agents = (0 until 5).map { agent("w$it", AgentStatus.WAITING) } +
            (0 until 25).map { agent("i$it", AgentStatus.IDLE, sortAt = it.toLong()) }
        val dropped = OrbitLayout.layout(agents, maxOrbs = 24).hidden.last()
        val plan = OrbitLayout.layout(agents, maxOrbs = 24, keep = dropped)
        assertTrue(plan.slots.any { it.agentId == dropped })
        assertEquals(24, plan.slots.size)
        assertEquals(6, plan.hidden.size)
    }

    @Test
    fun requestsNeverCompeteWithSnoozedOrbsForBudget() {
        val later = (0 until 24).map { agent("w$it", AgentStatus.WAITING) }
        val request = agent("p", AgentStatus.PERMISSION)
        val plan = OrbitLayout.layout(later + request, snoozed = later.mapTo(hashSetOf()) { it.id })
        assertEquals("p", plan.slots.single { it.parked }.agentId)
        assertEquals(1, plan.hidden.size)
        assertTrue(plan.hidden.single().startsWith("w"))
    }

    @Test
    fun oneRowKeepsTheSelectedRequestReachableAndLeavesRoomForLabelsAndHitTargets() {
        val style = OrbVisuals.styleOf(AgentStatus.WAITING)
        for (count in listOf(1, 2, 3, 5, 6, 10, 11, 16, 21, 24, 25, 500)) {
            val agents = (1..count).map { agent("w$it", AgentStatus.WAITING, sortAt = it.toLong()) }
            for (scale in listOf(.5f, .65f, .99f, 2f)) {
                val limit = OrbitLayout.frontLimit(scale)
                val plan = OrbitLayout.layout(agents, keep = "w1", frontLimit = limit, compact = limit == 1)
                val front = plan.slots
                assertEquals(minOf(limit, count), front.size)
                assertTrue(front.any { it.agentId == "w1" })
                assertEquals(count - front.size, plan.hidden.size)
                assertTrue(front.all { it.parked && it.ring == 0 && it.scale == 1f })
                for ((i, slot) in front.withIndex()) {
                    val p = slot.positionAt(0.0)
                    val labelY = p.y + style.liftMeters + OrbVisuals.LABEL_RISE_METERS +
                        slot.labelTier * OrbitLayout.LABEL_TIER_STEP
                    // Reserve half of a 74 dp label (0.8 mm per dp in the normalized frame).
                    assertTrue(labelY + OrbitLayout.LABEL_HALF_HEIGHT <= OrbitLayout.HALF_HEIGHT)
                    val outline = style.radiusMeters * OrbVisuals.OUTLINE_RADIUS_FACTOR * OrbVisuals.OUTLINE_SCALE
                    assertTrue(labelY - OrbitLayout.LABEL_HALF_HEIGHT > p.y + style.liftMeters + outline)
                    for (other in front.take(i)) {
                        val q = other.positionAt(0.0)
                        val diameter = 2 * maxOf(style.radiusMeters * OrbitLayout.HIT_GAIN, OrbitLayout.MIN_HIT_RADIUS)
                        assertTrue(hypot(p.x - q.x, p.z - q.z) > diameter)
                        val width = OrbitLayout.LABEL_WIDTH_DP * .0008f
                        for (yaw in listOf(-20.0, 0.0, 20.0)) {
                            val projected = OrbitRotation.horizontal(p.x - q.x, p.z - q.z, yaw.toFloat())
                            assertTrue("front labels must be separated at yaw $yaw", kotlin.math.abs(projected) > width)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun farRingsDoNotPullRequestsCloserTogetherAndCompactModeKeepsSelection() {
        val requests = (1..4).map { agent("w$it", AgentStatus.WAITING) }
        val working = (1..16).map { agent("k$it", AgentStatus.WORKING) }
        val idle = agent("selected", AgentStatus.IDLE)
        val sample = requests + working + idle
        val front = OrbitLayout.layout(requests).slots
        assertEquals(front, OrbitLayout.layout(sample).slots.filter { it.parked })
        val compact = OrbitLayout.layout(sample, keep = idle.id, compact = true, frontLimit = 1)
        assertEquals(listOf("w1", "selected"), compact.slots.map { it.agentId })
        assertTrue(compact.guides.isEmpty())
        assertEquals(sample.size - 2, compact.hidden.size)
    }

    @Test
    fun selectedResultIsDockedWithoutRearrangingTheWaitingArc() {
        val sample = (1..3).map { agent("request$it", AgentStatus.WAITING) } +
            listOf(agent("selected", AgentStatus.DONE), agent("other", AgentStatus.DONE))
        val before = OrbitLayout.layout(sample)
        val after = OrbitLayout.layout(sample, keep = "selected")
        val dock = after.slots.single { it.docked }
        assertEquals("selected", dock.agentId)
        assertEquals(dock.positionAt(0.0), dock.positionAt(25.0))
        val p = dock.positionAt(0.0)
        assertTrue(p.x > .18f && p.z > .1f && kotlin.math.abs(p.y) < .02f)
        val clearance = -OrbitLayout.DOCK_LABEL_OFFSET - OrbitLayout.LABEL_HALF_HEIGHT
        assertTrue(clearance > OrbVisuals.BASE_RADIUS_METERS * OrbVisuals.OUTLINE_RADIUS_FACTOR * OrbVisuals.OUTLINE_SCALE)
        assertEquals(before.slots.filterNot { it.agentId == "selected" }, after.slots.filterNot { it.docked })
        assertEquals(before, OrbitLayout.layout(sample, keep = null))
    }

    @Test
    fun passiveVisibilityDoesNotCountAsInspectingEveryAgent() {
        val waits = (1..25).map { agent("w$it", AgentStatus.WAITING) }
        val plan = OrbitLayout.layout(waits)
        val target = plan.slots.first().agentId
        assertTrue(plan.inspected(true, null).isEmpty())
        assertTrue(plan.inspected(false, target).isEmpty())
        assertTrue(plan.inspected(true, plan.hidden.first()).isEmpty())
        assertEquals(setOf(target), plan.inspected(true, target))
    }

    @Test
    fun summaryAndDirectoryIncludeEveryAgentExactlyOnceEvenAcrossHosts() {
        val a = agent("host-a", AgentStatus.PERMISSION)
        val b = agent("host-b", AgentStatus.BLOCKED)
        val c = agent("agent-c", AgentStatus.WORKING)
        val snapshot = AgentSnapshot(listOf(a, c, b), SnapshotSource.LIVE, 0)
        val policy = AttentionPolicy()
        policy.onSnapshot(snapshot, emptyList(), 500L, false)
        policy.snooze(a.id, 1_000)
        assertEquals(OrbitOverview(1, 1, 1), OrbitOverview.of(snapshot.agents, setOf(a.id)))
        assertEquals(listOf(b, a, c), OrbitOverview.directory(snapshot, policy.items))
        val current = snapshot.copy(agents = listOf(a, c))
        assertEquals(listOf(a, c), OrbitOverview.directory(current, policy.items))
    }

    @Test
    fun workersCircleTheirCoordinator() {
        val agents = listOf(
            agent("c", AgentStatus.WORKING),
            agent("w1", AgentStatus.WORKING, childOf = "c"),
            agent("w2", AgentStatus.DONE, childOf = "c"),
        )
        val slots = OrbitLayout.layout(agents).slots.associateBy { it.agentId }
        assertEquals(OrbitLayout.Band.ACTIVE, slots.getValue("c").band)
        listOf("w1", "w2").forEach { id ->
            val slot = slots.getValue(id)
            assertEquals(OrbitLayout.Band.SATELLITE, slot.band)
            assertEquals("c", slot.parentId)
            assertTrue(slot.satellite)
            val p = slot.positionAt(2.0)
            assertTrue("close to its coordinator", hypot(p.x, p.z) < 0.1f)
            assertTrue("smaller than an ordinary orb", slot.scale < 1f)
        }
        val a = slots.getValue("w1").positionAt(0.0)
        val b = slots.getValue("w2").positionAt(0.0)
        assertTrue("satellites are spread around the coordinator", hypot(a.x - b.x, a.z - b.z) > 0.05f)
        assertTrue("satellites do not occupy the active ring", OrbitLayout.layout(agents).slots.count { it.band == OrbitLayout.Band.ACTIVE } == 1)
    }

    @Test
    fun aWaitingWorkerParksOnTheArcTetheredToItsCoordinator() {
        val agents = listOf(
            agent("c", AgentStatus.WORKING),
            agent("w", AgentStatus.PERMISSION, childOf = "c"),
        )
        val slot = OrbitLayout.layout(agents).slots.single { it.agentId == "w" }
        assertEquals(OrbitLayout.Band.ATTENTION, slot.band)
        assertEquals("c", slot.tetherTo)
        assertNull(slot.parentId)
        assertTrue(slot.parked)
    }

    @Test
    fun workersWithoutAShownCoordinatorOrbitNormally() {
        val agents = listOf(
            agent("orphan", AgentStatus.WORKING, childOf = "missing"),
            agent("c", AgentStatus.WORKING),
            agent("c2", AgentStatus.WORKING, childOf = "c"),
            agent("w", AgentStatus.WORKING, childOf = "c2"),
            agent("self", AgentStatus.WORKING, childOf = "self"),
        )
        val slots = OrbitLayout.layout(agents).slots.associateBy { it.agentId }
        assertEquals(OrbitLayout.Band.ACTIVE, slots.getValue("orphan").band)
        assertEquals("c", slots.getValue("c2").parentId)
        assertNull("one level of satellites only", slots.getValue("w").parentId)
        assertEquals(OrbitLayout.Band.ACTIVE, slots.getValue("w").band)
        assertNull(slots.getValue("self").parentId)
        assertFalse(slots.getValue("orphan").satellite)
    }

    @Test
    fun layoutWithWorkersIsDeterministic() {
        val agents = listOf(
            agent("c", AgentStatus.WORKING),
            agent("w1", AgentStatus.WORKING, childOf = "c"),
            agent("w2", AgentStatus.WAITING, childOf = "c"),
            agent("x", AgentStatus.FAILED),
            agent("y", AgentStatus.IDLE),
        )
        assertEquals(OrbitLayout.layout(agents), OrbitLayout.layout(agents.reversed()))
    }

    @Test
    fun aBusyAgentDoesNotSwapPlacesWithItsNeighbour() {
        // Orca bumps an agent's recency on every tool call. Ordering the ring by recency swapped
        // these two orbs (half a turn each) every time the other one worked.
        val before = listOf(agent("a", AgentStatus.WORKING, sortAt = 2), agent("b", AgentStatus.WORKING, sortAt = 1))
        val after = listOf(agent("a", AgentStatus.WORKING, sortAt = 2), agent("b", AgentStatus.WORKING, sortAt = 3))
        assertEquals(OrbitLayout.layout(before).slots, OrbitLayout.layout(after).slots)
    }

    @Test
    fun ringAndSatelliteSlotsIgnoreRecency() {
        fun agents(seed: Int): List<AgentSummary> {
            val random = Random(seed)
            fun at() = random.nextLong(0, 1_000_000)
            return listOf(
                agent("c", AgentStatus.WORKING, sortAt = at()),
                agent("w1", AgentStatus.WORKING, childOf = "c", sortAt = at()),
                agent("w2", AgentStatus.DONE, childOf = "c", sortAt = at()),
                agent("w3", AgentStatus.MONITORING, childOf = "c", sortAt = at()),
            ) + (0 until 12).map { agent("k$it", AgentStatus.WORKING, sortAt = at()) } +
                (0 until 4).map { agent("d$it", if (it % 2 == 0) AgentStatus.DONE else AgentStatus.FAILED, sortAt = at()) } +
                (0 until 3).map { agent("i$it", AgentStatus.IDLE, sortAt = at()) }
        }
        val first = OrbitLayout.layout(agents(1))
        assertTrue("the active band overflows onto a second ring", first.slots.any { it.band == OrbitLayout.Band.ACTIVE && it.ring == 1 })
        (2..6).forEach { seed -> assertEquals("seed $seed", first.slots.toSet(), OrbitLayout.layout(agents(seed)).slots.toSet()) }
    }

    @Test
    fun theAttentionArcStillPutsTheMostRecentRequestInFront() {
        fun frontOf(agents: List<AgentSummary>) =
            OrbitLayout.layout(agents).slots.single { it.band == OrbitLayout.Band.ATTENTION && it.baseAngle == 0.0 }.agentId
        val waiting = listOf(
            agent("p", AgentStatus.WAITING, sortAt = 1),
            agent("q", AgentStatus.WAITING, sortAt = 2),
            agent("r", AgentStatus.WAITING, sortAt = 0),
        )
        assertEquals("q", frontOf(waiting))
        assertEquals("p", frontOf(listOf(waiting[0].copy(sortAt = 3)) + waiting.drop(1)))
    }
}
