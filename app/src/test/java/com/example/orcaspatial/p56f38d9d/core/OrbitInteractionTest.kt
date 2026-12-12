package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.*
import org.junit.Test

class OrbitInteractionTest {
    private val waiting = AgentSummary("host|pane", "Title", AgentStatus.WAITING, stateSince = 12L)
    @Test fun waitingGestureCannotBecomeClearIncludingVelocityFling() {
        val intent = OrbitDragIntent(waiting, true, false, false)
        assertEquals(DropAction.SNOOZE, intent.decide(.26f, 0f, .12f))
        assertEquals(DropAction.SNOOZE, intent.decide(.18f, .5f, .12f))
        assertFalse(intent.valid(waiting.copy(status = AgentStatus.DONE, clearable = true), false, true, false))
    }
    @Test fun changedRoundOrCapabilityInvalidatesEvenWithoutMovement() {
        val done = waiting.copy(status = AgentStatus.DONE, clearable = true)
        val intent = OrbitDragIntent(done, false, true, true)
        assertFalse(intent.valid(done.copy(stateSince = 13L), false, true, true))
        assertFalse(intent.valid(done, false, false, true))
        assertFalse(intent.valid(done, false, true, false))
        assertFalse(intent.valid(null, false, true, true))
        assertFalse(intent.valid(done.copy(status = AgentStatus.WORKING), false, true, true))
        assertTrue(intent.valid(done.copy(title = "Renamed"), false, true, true))
    }
    @Test fun sideAndBackRotationsFollowViewHorizontal() {
        assertEquals(1f, OrbitRotation.horizontal(1f, 0f, 0f), .0001f)
        assertEquals(-1f, OrbitRotation.horizontal(0f, 1f, 90f), .0001f)
        assertEquals(1f, OrbitRotation.horizontal(0f, 1f, -90f), .0001f)
        assertEquals(-1f, OrbitRotation.horizontal(1f, 0f, 180f), .0001f)
        assertEquals(0f, OrbitRotation.releaseVelocity(100f, 120L), 0f)
        assertEquals(0f, OrbitRotation.releaseVelocity(100f, 0L, cancelled = true), 0f)
    }
    @Test fun publicNamesAreOpaqueUniqueAndDemoContractIsStable() {
        assertEquals("demo_docs-sweep", OrbitPublicIds.forAgent("demo:docs-sweep"))
        val a = OrbitPublicIds.forAgent("https://private.host|pane:a")
        val b = OrbitPublicIds.forAgent("https://private.host|pane/a")
        assertNotEquals(a, b)
        assertFalse(a.contains("private"))
        assertFalse(a.contains("pane"))
        assertEquals(a, OrbitPublicIds.forAgent("https://private.host|pane:a"))
    }
    @Test fun unrelatedRenderSyncsCannotInvalidateAuthoritativeNewTurn() {
        for (oldScene in listOf(waiting.copy(status = AgentStatus.WORKING), waiting.copy(stateSince = 1L))) {
            val queue = OrbitChimeBuffer()
            val authority = listOf(waiting)
            queue.offer(AttentionCue.NEEDS_YOU, waiting.id, .5f, 0.0, authority, setOf(waiting.id))
            // Arbitrarily many renders still show oldScene. Only emitter readiness comes from
            // the scene; replay always reads authority, including during sound adoption.
            assertNotEquals(OrbitTurn.of(oldScene), OrbitTurn.of(waiting))
            repeat(5) { tick ->
                assertTrue(queue.drain(.1 * tick, false, authority, emptySet()) { false }.isEmpty())
            }
            assertEquals(1, queue.drain(.6, false, authority, emptySet()) { true }.size)
            assertTrue(queue.drain(.7, false, authority, emptySet()) { true }.isEmpty())
        }
    }
    @Test fun authorityCanCancelSoundBeforeSceneCatchesUp() {
        val queue = OrbitChimeBuffer()
        queue.offer(AttentionCue.NEEDS_YOU, waiting.id, .5f, 0.0, listOf(waiting), setOf(waiting.id))
        assertTrue(queue.drain(.1, false, listOf(waiting.copy(status = AgentStatus.DONE)), emptySet()) { true }.isEmpty())
        assertTrue(queue.drain(.2, false, listOf(waiting), emptySet()) { true }.isEmpty())
    }
    @Test fun completedExpiredMutedAcknowledgedAndNewRoundCuesAreDropped() {
        for (variant in 0..5) {
            val queue = OrbitChimeBuffer()
            queue.offer(AttentionCue.NEEDS_YOU, waiting.id, .5f, 0.0, listOf(waiting), setOf(waiting.id))
            val agent = when (variant) {
                0 -> waiting.copy(status = AgentStatus.DONE)
                1 -> waiting.copy(muted = true)
                2 -> waiting.copy(stateSince = 13L)
                else -> waiting
            }
            assertTrue(queue.drain(if (variant == 3) 3.1 else 1.0, variant == 4, listOf(agent), if (variant == 5) setOf(waiting.id) else emptySet()) { true }.isEmpty())
            assertTrue(queue.drain(2.0, false, listOf(waiting), emptySet()) { true }.isEmpty())
        }
    }
    @Test fun mergedSoundsNeverRecruitHistoricalWaitingOrFinishedAgents() {
        for ((cue, status) in listOf(AttentionCue.NEEDS_YOU to AgentStatus.WAITING, AttentionCue.FINISHED to AgentStatus.DONE)) {
            val a = waiting.copy(id = "a", status = status)
            val b = a.copy(id = "b")
            val historical = a.copy(id = "historical")
            val queue = OrbitChimeBuffer()
            queue.offer(cue, null, .5f, 0.0, listOf(a, b, historical), setOf(a.id, b.id))
            assertTrue(queue.drain(.1, false, listOf(a, b, historical), emptySet()) { false }.isEmpty())
            assertTrue(queue.drain(.2, false, listOf(historical), emptySet()) { true }.isEmpty())
        }
    }
    @Test fun mergedDeliveryContainsOnlySurvivingFrozenParticipants() {
        val second = waiting.copy(id = "second")
        val historical = waiting.copy(id = "historical")
        val queue = OrbitChimeBuffer()
        queue.offer(AttentionCue.NEEDS_YOU, null, .5f, 0.0, listOf(waiting, second, historical), setOf(waiting.id, second.id))
        val delivered = queue.drain(.1, false, listOf(waiting.copy(status = AgentStatus.DONE), second, historical), emptySet()) { true }
        assertNull(delivered.single().agentId)
        assertEquals(setOf(second.id), delivered.single().turns.keys)
    }
    @Test fun missingAuthoritativeTargetNeverBindsLater() {
        val queue = OrbitChimeBuffer()
        queue.offer(AttentionCue.NEEDS_YOU, waiting.id, .5f, 0.0, emptyList(), setOf(waiting.id))
        assertTrue(queue.drain(.1, false, listOf(waiting), emptySet()) { true }.isEmpty())
        queue.offer(AttentionCue.NEEDS_YOU, null, .5f, .2, listOf(waiting), emptySet())
        assertTrue(queue.drain(.3, false, listOf(waiting), emptySet()) { true }.isEmpty())
    }
    @Test fun hiddenAgentWaitsForCoreAndResourcesThenPlaysOnce() {
        val queue = OrbitChimeBuffer()
        queue.offer(AttentionCue.NEEDS_YOU, waiting.id, .5f, 0.0, listOf(waiting), setOf(waiting.id))
        assertFalse(queue.hasEmitter(null, false, false, false))
        assertTrue(queue.drain(.1, false, listOf(waiting), emptySet()) {
            queue.hasEmitter(it.agentId, false, true, false)
        }.isEmpty())
        assertEquals(1, queue.drain(.2, false, listOf(waiting), emptySet()) {
            queue.hasEmitter(it.agentId, false, true, true)
        }.size)
        assertTrue(queue.drain(.3, false, listOf(waiting), emptySet()) { true }.isEmpty())
    }
    @Test fun mergedCueDoesNotReintroduceMutedTargetsWhileResourcesLoad() {
        val second = waiting.copy(id = "second")
        val queue = OrbitChimeBuffer()
        queue.offer(AttentionCue.NEEDS_YOU, null, .5f, 0.0, listOf(waiting, second), setOf(waiting.id, second.id))
        assertTrue(queue.drain(.1, false, listOf(waiting.copy(muted = true), second), emptySet()) { false }.isEmpty())
        assertTrue(queue.drain(.2, false, listOf(waiting, second.copy(status = AgentStatus.DONE)), emptySet()) { true }.isEmpty())
    }
    @Test fun cancelledPendingSoundCannotReplay() {
        val queue = OrbitChimeBuffer()
        queue.offer(AttentionCue.NEEDS_YOU, waiting.id, .5f, 0.0, listOf(waiting), setOf(waiting.id))
        queue.clear()
        assertTrue(queue.drain(.1, false, listOf(waiting), emptySet()) { true }.isEmpty())
    }
    @Test fun opaqueNamesRemainDistinctWithoutRetainingBusinessIds() {
        val ids = (1..1000).map { "host|pane:$it" }
        val names = ids.map(OrbitPublicIds::forAgent)
        assertEquals(ids.size, names.toSet().size)
        assertEquals(names, ids.map(OrbitPublicIds::forAgent))
        assertTrue(names.all { it.matches(Regex("live_[0-9a-f]{64}")) })
    }
}
