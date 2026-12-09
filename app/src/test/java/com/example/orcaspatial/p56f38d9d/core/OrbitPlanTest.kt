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
        assertTrue("every waiting agent is drawn", (0 until 5).all { i -> plan.slots.any { it.agentId == "w$i" } })
        assertTrue("only quiet agents are left out", plan.hidden.all { it.startsWith("i") })
        assertTrue(plan.slots.none { it.agentId in plan.hidden })
    }

    @Test
    fun theSelectedAgentIsAlwaysDrawn() {
        val agents = (0 until 5).map { agent("w$it", AgentStatus.WAITING) } +
            (0 until 25).map { agent("i$it", AgentStatus.IDLE, sortAt = it.toLong()) }
        val dropped = OrbitLayout.layout(agents, maxOrbs = 24).hidden.first()
        val plan = OrbitLayout.layout(agents, maxOrbs = 24, keep = dropped)
        assertTrue(plan.slots.any { it.agentId == dropped })
        assertEquals(24, plan.slots.size)
        assertEquals(6, plan.hidden.size)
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
