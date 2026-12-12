package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearQueueTest {
    private fun agent(id: String, status: AgentStatus = AgentStatus.DONE, since: Long = 100L) =
        AgentSummary(id, "T-$id", status, stateSince = since)

    private fun live() = ClearQueue(undoMillis = 5_000, confirmMillis = 15_000)

    @Test
    fun aClearHidesAtOnceButBecomesFinalOnlyAfterTheUndoWindow() {
        val queue = live()
        assertTrue(queue.request(agent("a"), now = 1_000))
        assertEquals(setOf("a"), queue.hidden)
        assertEquals(UndoableClear("a", "T-a"), queue.latestUndoable())
        assertEquals(6_000L, queue.nextDeadline())
        assertTrue(queue.commitDue(5_999).isEmpty())
        assertEquals(listOf("a"), queue.commitDue(6_000))
        assertNull("no longer undoable", queue.latestUndoable())
        assertEquals("still hidden while Orca confirms", setOf("a"), queue.hidden)
        assertTrue("sent once", queue.commitDue(7_000).isEmpty())
    }

    @Test
    fun undoBringsTheAgentBackAndNothingIsSent() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        assertTrue(queue.undo("a"))
        assertTrue(queue.hidden.isEmpty())
        assertNull(queue.latestUndoable())
        assertNull(queue.nextDeadline())
        assertTrue(queue.commitDue(60_000).isEmpty())
        assertFalse("nothing left to undo", queue.undo("a"))
    }

    @Test
    fun aFinalClearCannotBeUndone() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        queue.commitDue(5_000)
        assertFalse(queue.undo("a"))
        assertEquals(setOf("a"), queue.hidden)
    }

    @Test
    fun anAgentThatChangesDuringTheWindowCancelsItsClear() {
        val queue = live()
        queue.request(agent("status"), now = 0)
        queue.request(agent("turn"), now = 0)
        queue.request(agent("gone"), now = 0)
        queue.request(agent("same"), now = 0)
        val now = listOf(
            agent("status", status = AgentStatus.WORKING),
            agent("turn", since = 200L),
            agent("same"),
        )
        assertEquals(3, queue.reconcile(now, now = 2_000))
        assertEquals(setOf("same"), queue.hidden)
        assertEquals("only the unchanged agent is cleared", listOf("same"), queue.commitDue(5_000))
    }

    @Test
    fun theConfirmationWaitStartsWhenTheCommandIsSent() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        // The timer ran late: the command went out at 7 s, so Orca has until 22 s to confirm.
        assertEquals(listOf("a"), queue.commitDue(7_000))
        assertEquals(22_000L, queue.nextDeadline())
        assertEquals(0, queue.reconcile(listOf(agent("a")), now = 21_999))
        assertEquals(setOf("a"), queue.hidden)
        assertEquals("not a cancellation: it was sent", 0, queue.reconcile(listOf(agent("a")), now = 22_000))
        assertTrue("Orca never confirmed: show it again", queue.hidden.isEmpty())
    }

    @Test
    fun orcaConfirmingTheClearEndsTheWait() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        queue.commitDue(5_000)
        assertEquals(0, queue.reconcile(emptyList(), now = 6_000))
        assertTrue(queue.hidden.isEmpty())
        assertNull(queue.nextDeadline())
    }

    @Test
    fun sampleClearsStayHiddenUntilTheScriptChangesTheirStatus() {
        val queue = ClearQueue(undoMillis = 5_000, confirmMillis = null, newTurnCancels = false)
        queue.request(agent("s", since = 1L), now = 0)
        assertTrue(queue.undo("s"))
        queue.request(agent("s", since = 1L), now = 10_000)
        assertEquals(listOf("s"), queue.commitDue(15_000))
        assertNull("no confirmation to wait for", queue.nextDeadline())
        // Sample times shift with every snapshot; only a new status brings the agent back.
        assertEquals(0, queue.reconcile(listOf(agent("s", since = 999L)), now = 1_000_000))
        assertEquals(setOf("s"), queue.hidden)
        queue.reconcile(listOf(agent("s", status = AgentStatus.WORKING)), now = 1_000_001)
        assertTrue(queue.hidden.isEmpty())
    }

    @Test
    fun eachClearKeepsItsOwnWindowAndUndoGoesNewestFirst() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        queue.request(agent("b"), now = 4_000)
        assertEquals(UndoableClear("b", "T-b"), queue.latestUndoable())
        assertEquals(5_000L, queue.nextDeadline())
        assertEquals("a later clear does not extend an earlier one", listOf("a"), queue.commitDue(5_000))
        assertEquals(UndoableClear("b", "T-b"), queue.latestUndoable())
        assertTrue(queue.undo("b"))
        assertNull(queue.latestUndoable())
        assertEquals(setOf("a"), queue.hidden)
    }

    @Test
    fun aRefusedClearShowsTheSentAgentsAgainButKeepsPendingOnes() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        queue.commitDue(5_000)
        queue.request(agent("b"), now = 6_000)
        assertTrue(queue.forgetCommitted())
        assertEquals(setOf("b"), queue.hidden)
        assertEquals(UndoableClear("b", "T-b"), queue.latestUndoable())
        assertFalse(queue.forgetCommitted())
    }

    @Test
    fun clearingTheSameAgentTwiceKeepsTheFirstRequest() {
        val queue = live()
        assertTrue(queue.request(agent("a"), now = 0))
        assertFalse(queue.request(agent("a"), now = 3_000))
        assertEquals(listOf("a"), queue.commitDue(5_000))
    }

    @Test
    fun clearForgetsEverything() {
        val queue = live()
        queue.request(agent("a"), now = 0)
        queue.request(agent("b"), now = 0)
        queue.commitDue(5_000)
        queue.request(agent("c"), now = 6_000)
        queue.clear()
        assertFalse(queue.isNotEmpty())
        assertNull(queue.latestUndoable())
        assertNull(queue.nextDeadline())
    }
    @Test fun reconciliationOnlyTimesOutAnUnchangedCommittedTarget() {
        val queue = live()
        for (id in listOf("gone", "changed", "same")) queue.request(agent(id), 0)
        queue.commitDue(5_000)
        val result = queue.reconcileResult(listOf(agent("changed", since = 200), agent("same")), 20_000)
        assertEquals(ClearQueue.Reconciliation(cancelled = 0, timedOut = 1), result)
        assertTrue(queue.hidden.isEmpty())
        assertEquals(ClearQueue.Reconciliation(), queue.reconcileResult(emptyList(), 20_000))
    }

    @Test fun takeoverSeparatesResolvedCommittedAndUnverifiableOperations() {
        val queue = live()
        queue.request(agent("sent"), 0)
        queue.request(agent("resolved"), 0)
        queue.commitDue(5_000)
        queue.request(agent("keep").copy(clearable = true), 6_000)
        queue.request(agent("uncertain", since = 0).copy(clearable = true), 6_000)
        val result = queue.retainForTakeover(listOf(agent("sent"), agent("keep").copy(clearable = true),
            agent("uncertain", since = 0).copy(clearable = true)))
        assertEquals(ClearQueue.Takeover(cancelled = 1, resolved = 1, committed = 1), result)
        assertEquals(listOf("keep"), queue.commitDue(11_000))
    }

    @Test fun untrustedBackupCannotConfirmSentClearOrRetainUnsentClear() {
        val queue = live()
        queue.request(agent("sent"), 0)
        queue.commitDue(5_000)
        queue.request(agent("pending"), 6_000)
        assertEquals(ClearQueue.Takeover(1, 0, 1), queue.retainForTakeover(emptyList(), trusted = false))
        assertEquals(setOf("sent"), queue.hidden)
        assertEquals(20_000L, queue.nextDeadline())
        assertTrue(queue.commitDue(30_000).isEmpty())
    }

}
