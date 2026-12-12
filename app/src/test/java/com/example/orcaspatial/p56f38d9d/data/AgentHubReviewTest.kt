package com.example.orcaspatial.p56f38d9d.data

import com.example.orcaspatial.p56f38d9d.core.*
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AgentHubReviewTest {
    @get:Rule val hub = AgentHubRule()
    private val origin = "https://example.test"
    private fun attach(source: String, vararg rows: Row) {
        AgentHub.registerSource(source, origin)
        AgentHub.onBridgeMessage(source, Bridge.snapshot(*rows))
    }
    private fun id(key: String) = HostIds.scope(origin, key)

    @Test fun exposureIsPerAgentAndContinuousAcrossBriefOcclusion() {
        attach("a", Row("one", WORKING), Row("two", WORKING))
        attach("a", Row("one", WAITING), Row("two", WAITING))
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        AgentHub.setOrbitVisibleAgents(setOf(id("one")))
        hub.advance(1_000)
        AgentHub.setOrbitVisibleAgents(emptySet())
        hub.advance(100)
        AgentHub.setOrbitVisibleAgents(setOf(id("one")))
        hub.advance(900)
        assertTrue(AgentHub.attention.value.none { it.seen })
        hub.advance(1_000)
        assertTrue(AgentHub.attention.value.single { it.agentId == id("one") }.seen)
        assertFalse(AgentHub.attention.value.single { it.agentId == id("two") }.seen)
    }

    @Test fun closingWindowResetsExposureEvenBetweenTicks() {
        attach("a", Row("one", WAITING))
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        AgentHub.setOrbitVisibleAgents(setOf(id("one")))
        hub.advance(1_000)
        AgentHub.orbitWindowClosed()
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        hub.advance(3_000)
        assertFalse(AgentHub.attention.value.single().seen)
    }

    @Test fun revokedClearabilityCancelsBeforeCommit() {
        val commands = hub.record(AgentHub.commands)
        attach("a", Row("one", DONE, clearable = true))
        assertTrue(AgentHub.clear(id("one")))
        hub.advance(2_000)
        attach("a", Row("one", DONE, clearable = false))
        hub.advance(3_000)
        assertTrue(commands.isEmpty())
        assertNull(AgentHub.undoableClear.value)
        assertEquals(1, AgentHub.snapshot.value.agents.size)
    }

    @Test fun pendingSelectionSurvivesLateCollectionAndIsConsumedOnce() {
        AgentHub.setDemo(true)
        val target = AgentHub.snapshot.value.agents.first().id
        AgentHub.open(target)
        AgentHub.orbitWindowOpened()
        assertEquals(target, hub.record(AgentHub.pendingSelection).last())
        AgentHub.consumeSelection("wrong")
        assertEquals(target, AgentHub.pendingSelection.value)
        AgentHub.consumeSelection(target)
        assertNull(AgentHub.pendingSelection.value)
        AgentHub.orbitWindowClosed()
        AgentHub.orbitWindowOpened()
        assertNull(AgentHub.pendingSelection.value)
    }

    @Test fun selectionExpiresWhenTurnChanges() {
        attach("a", Row("one", WAITING))
        AgentHub.open(id("one"))
        attach("a", Row("one", WAITING, stateSince = hub.wallNow))
        assertNull(AgentHub.pendingSelection.value)
    }

    @Test fun sameOriginHealthyTakeoverPreservesSnoozeAndQueuedClear() {
        val commands = hub.record(AgentHub.commands)
        val rows = arrayOf(Row("wait", WAITING), Row("done", DONE, clearable = true))
        attach("a", *rows)
        attach("bad", *rows)
        attach("good", *rows)
        AgentHub.onBridgeMessage("bad", Bridge.error("stalled"))
        AgentHub.snooze(id("wait"))
        assertEquals(0, AgentHub.hostStatuses.value.getValue(origin).needsYouCount)
        AgentHub.clear(id("done"))
        hub.advance(2_500)
        AgentHub.releaseSource("a")
        assertTrue(AgentHub.link.value is LiveLinkState.Live)
        assertTrue(AgentHub.attention.value.single().snoozed)
        hub.advance(2_500)
        assertEquals(listOf("good"), commands.map { it.sourceId })
    }

    @Test fun takeoverOfUnknownOrChangedTurnCancelsClearAndSnooze() {
        val commands = hub.record(AgentHub.commands)
        val failures = hub.record(AgentHub.clearFailures)
        attach("a", Row("wait", WAITING), Row("done", DONE, clearable = true, stateSince = 0))
        attach("b", Row("wait", WAITING, stateSince = hub.wallNow), Row("done", DONE, clearable = true, stateSince = 0))
        AgentHub.snooze(id("wait"))
        AgentHub.clear(id("done"))
        AgentHub.releaseSource("a")
        hub.advance(5_000)
        assertTrue(commands.isEmpty())
        assertFalse(AgentHub.attention.value.single().snoozed)
        assertEquals(1, failures.size)
    }

    @Test fun clearFailureIsIsolatedFromTheNextQueuedRequest() {
        val commands = hub.record(AgentHub.commands)
        val failures = hub.record(AgentHub.clearFailures)
        attach("a", Row("one", DONE, clearable = true), Row("two", DONE, clearable = true))
        AgentHub.clear(id("one"))
        hub.advance(1_000)
        AgentHub.clear(id("two"))
        hub.advance(5_000)
        assertEquals(2, commands.size)
        val (first, second) = commands
        assertNotEquals(first.receipt, second.receipt)
        AgentHub.onBridgeMessage("a", Bridge.commandResult("agentActivity.clear", false, receipt = first.receipt))
        assertEquals(listOf(id("one")), AgentHub.snapshot.value.agents.map { it.id })
        assertEquals(1, failures.size)
        AgentHub.onBridgeMessage("a", Bridge.commandResult("agentActivity.clear", true, receipt = second.receipt))
        assertEquals(listOf(id("one")), AgentHub.snapshot.value.agents.map { it.id })
    }

    @Test fun confirmationTimeoutReportsFailureAndDoesNotAcceptLateReplyForAnotherClear() {
        val failures = hub.record(AgentHub.clearFailures)
        attach("a", Row("one", DONE, clearable = true))
        AgentHub.clear(id("one"))
        hub.advance(20_000)
        assertEquals(1, failures.size)
        assertEquals(1, AgentHub.snapshot.value.agents.size)
        AgentHub.onBridgeMessage("a", Bridge.commandResult("agentActivity.clear", true, receipt = 1))
        assertEquals(1, failures.size)
    }
    @Test fun hiddenRequestsStillEscalateWhileVisibleRequestIsSeen() {
        val nudges = hub.record(AgentHub.nudges)
        attach("a", Row("shown", WORKING), Row("hidden", WORKING))
        attach("a", Row("shown", WAITING), Row("hidden", WAITING))
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        AgentHub.setOrbitVisibleAgents(setOf(id("shown")))
        hub.advance(46_000)
        assertEquals(listOf(id("hidden")), nudges.map { it.nudge.agentId })
        assertEquals(listOf(1), nudges.map { it.nudge.count })
    }

    @Test fun staleBackupCannotCarryPendingClear() {
        val commands = hub.record(AgentHub.commands)
        attach("a", Row("one", DONE, clearable = true))
        attach("b", Row("one", DONE, clearable = true))
        hub.advance(91_000)
        attach("a", Row("one", DONE, clearable = true))
        AgentHub.clear(id("one"))
        AgentHub.releaseSource("a")
        hub.advance(5_000)
        assertTrue(commands.isEmpty())
        assertEquals(1, AgentHub.snapshot.value.agents.size)
    }

    @Test fun fresherHealthyBackupWinsAndRevokedClearabilityDoesNotTransfer() {
        val commands = hub.record(AgentHub.commands)
        attach("a", Row("one", DONE, clearable = true))
        attach("old", Row("one", DONE, clearable = true))
        hub.advance(1_000)
        attach("new", Row("one", DONE, clearable = false))
        AgentHub.clear(id("one"))
        AgentHub.releaseSource("a")
        hub.advance(5_000)
        assertTrue(commands.isEmpty())
        assertFalse(AgentHub.snapshot.value.agents.single().clearable)
    }

    @Test fun timedOutClearCannotCancelRetryOfSamePane() {
        val commands = hub.record(AgentHub.commands)
        val failures = hub.record(AgentHub.clearFailures)
        attach("a", Row("one", DONE, clearable = true))
        assertTrue(AgentHub.clear(id("one")))
        hub.advance(20_000)
        assertEquals(1, failures.size)
        assertTrue(AgentHub.clear(id("one")))
        hub.advance(5_000)
        val (first, retry) = commands
        assertNotEquals(first.receipt, retry.receipt)
        AgentHub.onBridgeMessage("a", Bridge.commandResult("agentActivity.clear", false, receipt = first.receipt))
        assertTrue(AgentHub.snapshot.value.agents.isEmpty())
        assertEquals(1, failures.size)
        AgentHub.onBridgeMessage("a", Bridge.commandResult("agentActivity.clear", false, receipt = retry.receipt))
        assertEquals(1, AgentHub.snapshot.value.agents.size)
        assertEquals(2, failures.size)
    }

    @Test fun briefDegradationOnlyCancelsTheClearThatIsDue() {
        val commands = hub.record(AgentHub.commands)
        val rows = arrayOf(Row("one", DONE, clearable = true), Row("two", DONE, clearable = true))
        attach("a", *rows)
        AgentHub.clear(id("one"))
        hub.advance(2_000)
        AgentHub.clear(id("two"))
        AgentHub.onBridgeMessage("a", Bridge.error("offline"))
        hub.advance(3_000)
        assertTrue(commands.isEmpty())
        assertEquals(id("two"), AgentHub.undoableClear.value?.agentId)
        assertEquals(listOf(id("one")), AgentHub.snapshot.value.agents.map { it.id })
        AgentHub.onBridgeMessage("a", Bridge.HEARTBEAT)
        hub.advance(2_000)
        assertEquals(listOf("two"), commands.single().paneKeys)
    }

    @Test fun confirmationOnBackupDoesNotReportFailureAndNewRequestStillInterruptsPreview() {
        val actions = hub.record(AgentHub.actions)
        val failures = hub.record(AgentHub.clearFailures)
        attach("a", Row("one", DONE, clearable = true), Row("two", WORKING))
        AgentHub.clear(id("one"))
        hub.advance(5_000)
        AgentHub.onBridgeMessage("a", Bridge.commandResult("agentActivity.clear", true, receipt = 1))
        AgentHub.setDemo(true)
        attach("b", Row("two", PERMISSION, stateSince = hub.wallNow))
        AgentHub.releaseSource("a")
        assertTrue(failures.isEmpty())
        assertFalse(AgentHub.demo.value)
        assertTrue(actions.filterIsInstance<AttentionAction.Flash>().any { id("two") in it.cues })
    }

    @Test fun aChangedWorktreeNeverInheritsAnUnsentClear() {
        val commands = hub.record(AgentHub.commands)
        val agent = Row("one", DONE, clearable = true)
        attach("a", agent)
        AgentHub.clear(id("one"))
        attach("a", agent.copy(worktreeId = "another"))
        hub.advance(5_001)
        assertTrue(commands.isEmpty())
        assertNull(AgentHub.undoableClear.value)
    }

    @Test fun oldSceneCannotClearAnotherFinishedTurnThroughAnOutdatedButton() {
        val commands = hub.record(AgentHub.commands)
        val first = Row("one", DONE, clearable = true)
        attach("a", first)
        val previous = AgentHub.snapshot.value.agents.single()
        attach("a", first.copy(stateSince = hub.wallNow))
        assertFalse(AgentHub.clear(previous.id, expected = previous))
        hub.advance(5_000)
        assertNull(AgentHub.undoableClear.value)
        assertTrue(commands.isEmpty())
    }

    @Test fun aNewReadIsRequiredToVouchForAnOlderBackup() {
        val actions = hub.record(AgentHub.actions)
        val old = Row("one", WAITING)
        attach("a", old)
        attach("b", old)
        attach("a", old.copy(status = WORKING, stateSince = hub.wallNow))
        actions.clear()
        AgentHub.releaseSource("a")
        assertTrue(AgentHub.link.value is LiveLinkState.Degraded)
        assertEquals(WORKING, AgentHub.snapshot.value.agents.single().status)
        AgentHub.onBridgeMessage("b", Bridge.HEARTBEAT)
        assertTrue(AgentHub.link.value is LiveLinkState.Live)
        assertTrue(actions.isEmpty())
    }

    @Test fun healthyCachedOlderRequestCannotReplayOrInterruptPreview() {
        val actions = hub.record(AgentHub.actions)
        val commands = hub.record(AgentHub.commands)
        val before = Row("one", WAITING, stateSince = hub.wallNow - 2_000)
        val current = before.copy(status = DONE, stateSince = hub.wallNow, clearable = true)
        attach("a", before)
        attach("b", before)
        attach("a", current)
        AgentHub.clear(id("one"))
        AgentHub.setDemo(true)
        actions.clear()
        AgentHub.onBridgeMessage("b", Bridge.HEARTBEAT)
        AgentHub.releaseSource("a")
        assertTrue(AgentHub.demo.value)
        assertTrue(actions.isEmpty())
        // A delayed echo of an already observed turn is still not new evidence.
        attach("b", before)
        hub.advance(5_000)
        assertTrue(AgentHub.demo.value)
        assertTrue(commands.isEmpty())
        assertTrue(actions.filterIsInstance<AttentionAction.Flash>().none { id("one") in it.cues })
        attach("b", current)
        AgentHub.setDemo(false)
        assertEquals(DONE, AgentHub.snapshot.value.agents.single().status)
    }

    @Test fun olderUnknownBackupNeedsANewReadAndCannotAuthorizeClear() {
        val commands = hub.record(AgentHub.commands)
        attach("a", Row("one", WORKING))
        attach("b", Row("one", DONE, clearable = true))
        attach("a", Row("one", WAITING, stateSince = hub.wallNow))
        AgentHub.snooze(id("one"))
        AgentHub.releaseSource("a")
        assertEquals(WAITING, AgentHub.snapshot.value.agents.single().status)
        assertFalse(AgentHub.clear(id("one")))
        assertTrue(AgentHub.attention.value.single().snoozed)
        hub.advance(5_000)
        assertTrue(commands.isEmpty())
    }

    @Test fun clockCorrectionWithUnseenRequestStillInterruptsPreviewAndOtherHostKeepsSnooze() {
        val actions = hub.record(AgentHub.actions)
        attach("a", Row("one", WAITING, stateSince = hub.wallNow))
        AgentHub.snooze(id("one"))
        val other = "https://other.test"
        AgentHub.registerSource("other", other)
        AgentHub.onBridgeMessage("other", Bridge.snapshot(Row("two", WAITING)))
        val otherId = HostIds.scope(other, "two")
        AgentHub.snooze(otherId)
        AgentHub.setDemo(true)
        // The new read is later locally, but the host clock was corrected backwards.
        attach("b", Row("one", PERMISSION, stateSince = hub.wallNow - 120_000))
        AgentHub.releaseSource("a")
        assertFalse(AgentHub.demo.value)
        assertFalse(AgentHub.attention.value.single { it.agentId == id("one") }.snoozed)
        assertTrue(AgentHub.attention.value.single { it.agentId == otherId }.snoozed)
        assertTrue(actions.filterIsInstance<AttentionAction.Flash>().any { id("one") in it.cues })
    }

    @Test fun confirmationSnapshotAtDeadlineWinsOverTimeoutForMissingOrChangedTarget() {
        for (changed in listOf(false, true)) {
            hub.reset()
            val failures = hub.record(AgentHub.clearFailures)
            attach("a", Row("one", DONE, clearable = true))
            AgentHub.clear(id("one"))
            hub.advance(5_000)
            // At 20 s, deliver the page's snapshot before running scheduled deadline work.
            hub.scheduler.advanceTimeBy(15_000)
            if (changed) attach("a", Row("one", WAITING, stateSince = hub.wallNow)) else attach("a")
            hub.scheduler.runCurrent()
            assertTrue(failures.isEmpty())
        }
    }

    @Test fun committedClearIsNotResentOnTakeoverAndResolvedSnapshotAtDeadlineIsQuiet() {
        val commands = hub.record(AgentHub.commands)
        val failures = hub.record(AgentHub.clearFailures)
        val row = Row("one", DONE, clearable = true)
        attach("a", row)
        AgentHub.clear(id("one"))
        hub.advance(5_000)
        attach("b", row)
        AgentHub.releaseSource("a")
        assertEquals(1, commands.size)
        hub.scheduler.advanceTimeBy(15_000)
        attach("b")
        hub.scheduler.runCurrent()
        assertEquals(1, commands.size)
        assertTrue(failures.isEmpty())
    }

    @Test fun immediateOverdueTimerKeepsTheNextUndoAndConfirmationDeadlines() {
        val commands = hub.record(AgentHub.commands)
        val failures = hub.record(AgentHub.clearFailures)
        attach("a", Row("one", DONE, clearable = true), Row("two", DONE, clearable = true))
        AgentHub.clear(id("one"))
        hub.scheduler.advanceTimeBy(5_000)
        // Rescheduling at the exact deadline executes delay(0) on Main.immediate.
        AgentHub.clear(id("two"))
        assertEquals(listOf("one"), commands.single().paneKeys)
        assertTrue(AgentHub.undoClear(id("two")))
        hub.advance(14_999)
        assertTrue(failures.isEmpty())
        hub.advance(1)
        assertEquals(1, failures.size)
        assertEquals(1, commands.size)
        assertTrue(AgentHub.clear(id("two")))
        hub.advance(5_000)
        assertEquals(listOf("two"), commands.last().paneKeys)
    }

    @Test fun freshMixedBackupDoesNotReplayOldRowButStillReportsNewRequest() {
        val actions = hub.record(AgentHub.actions)
        val old = Row("old", WAITING, stateSince = hub.wallNow - 1_000)
        val done = old.copy(status = DONE, clearable = true, stateSince = hub.wallNow)
        attach("a", old, Row("new", WORKING))
        attach("a", done, Row("new", WORKING))
        AgentHub.setDemo(true)
        actions.clear()
        attach("b", old, Row("new", PERMISSION, stateSince = hub.wallNow))
        AgentHub.releaseSource("a")
        assertFalse(AgentHub.demo.value)
        val flashed = actions.filterIsInstance<AttentionAction.Flash>().flatMap { it.cues.keys }
        assertTrue(id("new") in flashed)
        assertFalse(id("old") in flashed)
        assertEquals(DONE, AgentHub.snapshot.value.agents.single { it.id == id("old") }.status)
        assertFalse(AgentHub.clear(id("old")))
    }

    @Test fun anOlderBackupCannotUnmuteAWorkspaceDuringHandover() {
        val request = Row("one", WAITING)
        attach("a", request)
        attach("b", request)
        attach("a", request.copy(muted = true))
        AgentHub.releaseSource("a")
        assertTrue(AgentHub.attention.value.single().muted)
        assertTrue(AgentHub.link.value is LiveLinkState.Degraded)
        attach("b", request.copy(muted = true))
        assertTrue(AgentHub.attention.value.single().muted)
        assertTrue(AgentHub.link.value is LiveLinkState.Live)
    }

    @Test fun olderSameTurnCannotRestoreRevokedClearability() {
        val row = Row("one", DONE, clearable = true)
        attach("a", row)
        attach("b", row)
        attach("a", row.copy(clearable = false))
        AgentHub.releaseSource("a")
        assertFalse(AgentHub.snapshot.value.agents.single().clearable)
        assertFalse(AgentHub.clear(id("one")))
    }

    @Test fun mixedUnverifiedBackupCannotConfirmAnAbsentCommittedTarget() {
        val failures = hub.record(AgentHub.clearFailures)
        val old = Row("wait", WAITING, stateSince = hub.wallNow - 1_000)
        val current = old.copy(status = WORKING, stateSince = hub.wallNow)
        val done = Row("done", DONE, clearable = true)
        attach("a", old, done)
        attach("a", current, done)
        AgentHub.clear(id("done"))
        hub.advance(5_000)
        attach("b", old)
        AgentHub.releaseSource("a")
        assertTrue(failures.isEmpty())
        hub.advance(15_000)
        assertEquals(1, failures.size)
        assertTrue(AgentHub.snapshot.value.agents.any { it.id == id("done") })
    }

}
