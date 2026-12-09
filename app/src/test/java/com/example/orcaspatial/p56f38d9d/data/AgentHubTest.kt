package com.example.orcaspatial.p56f38d9d.data

import com.example.orcaspatial.p56f38d9d.core.AgentSnapshot
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.DONE
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.FAILED
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.INTERRUPTED
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.PERMISSION
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.UNCONFIRMED
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.WAITING
import com.example.orcaspatial.p56f38d9d.core.AgentStatus.WORKING
import com.example.orcaspatial.p56f38d9d.core.AttentionAction
import com.example.orcaspatial.p56f38d9d.core.AttentionCue
import com.example.orcaspatial.p56f38d9d.core.AttentionItem
import com.example.orcaspatial.p56f38d9d.core.AttentionLevel
import com.example.orcaspatial.p56f38d9d.core.ClearQueue
import com.example.orcaspatial.p56f38d9d.core.DemoAgents
import com.example.orcaspatial.p56f38d9d.core.LinkHealth
import com.example.orcaspatial.p56f38d9d.core.SnapshotSource
import com.example.orcaspatial.p56f38d9d.core.UndoableClear
import com.example.orcaspatial.p56f38d9d.data.AgentHubRule.Companion.EPOCH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * How [AgentHub] wires the core rules together: which source feeds the shared state, baselines,
 * sample mode, link health, clears and undo, mark-read, "open in Workbench", and where reminders
 * go. The rules themselves (AttentionPolicy, ClearQueue, LinkHealth, WorkbenchRouting, ...) have
 * their own tests in core/; these assert only what the hub publishes and emits.
 */
class AgentHubTest {
    @get:Rule
    val hub = AgentHubRule()

    // --- 1. Source ownership --------------------------------------------------------------------

    @Test
    fun theFirstSourceWithASnapshotFeedsTheSharedState() {
        snapshot(A, Row("a1", WORKING))
        assertEquals(listOf("a1"), shown())
        assertEquals(SnapshotSource.LIVE, AgentHub.snapshot.value.source)
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)

        snapshot(B, Row("b1", WAITING), Row("b2", DONE))
        send(B, Bridge.HELLO)
        assertEquals("another Workbench's snapshot changes nothing", listOf("a1"), shown())
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)
        assertTrue(AgentHub.attention.value.isEmpty())

        snapshot(A, Row("a1", DONE), Row("a2", WORKING))
        assertEquals(listOf("a1", "a2"), shown())
        assertEquals(LiveLinkState.Live(2), AgentHub.link.value)
    }

    @Test
    fun whenTheOwnerGoesTheNextSourceWithASnapshotTakesOver() {
        snapshot(A, Row("a1", WORKING))
        send(B, Bridge.HELLO) // loaded, but has read nothing yet
        snapshot(C, Row("c1", WORKING), Row("c2", DONE))

        AgentHub.releaseSource(A)
        assertEquals(listOf("c1", "c2"), shown())
        assertEquals(LiveLinkState.Live(2), AgentHub.link.value)

        snapshot(A, Row("a1", WAITING))
        assertEquals("the old owner is just another source now", listOf("c1", "c2"), shown())
        AgentHub.releaseSource(A)
        assertEquals("releasing a source that does not own the state changes nothing", listOf("c1", "c2"), shown())
        assertEquals(LiveLinkState.Live(2), AgentHub.link.value)
    }

    @Test
    fun withNoSourceLeftTheStateGoesOffline() {
        snapshot(A, Row("a1", WAITING))
        assertEquals(listOf("a1"), AgentHub.attention.value.map { it.agentId })

        AgentHub.releaseSource(A)
        assertEquals(AgentSnapshot.EMPTY, AgentHub.snapshot.value)
        assertEquals(LiveLinkState.Offline, AgentHub.link.value)
        assertTrue(AgentHub.attention.value.isEmpty())

        snapshot(B, Row("b1", WORKING))
        assertEquals("the next source to read is adopted", listOf("b1"), shown())
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)
    }

    // --- 2. Baselines ---------------------------------------------------------------------------

    @Test
    fun theOwnersFirstSnapshotIsABaseline() {
        val actions = hub.record(AgentHub.actions)
        val nudges = hub.record(AgentHub.nudges)
        snapshot(A, Row("a1", WAITING), Row("a2", FAILED), Row("a3", DONE))
        assertEquals(emptyList<AttentionAction>(), actions)
        assertEquals(AttentionLevel.QUIET, attentionOf("a1").level)

        hub.advance(5 * 60_000L)
        assertEquals("waiting at connect: it never escalates", emptyList<AttentionAction>(), actions)
        assertEquals(emptyList<NudgeRequest>(), nudges)
    }

    @Test
    fun newsAfterTheBaselineFlashesAndChimes() {
        val actions = hub.record(AgentHub.actions)
        snapshot(A, Row("a1", WORKING), Row("a2", WORKING))
        snapshot(A, Row("a1", WAITING), Row("a2", WORKING))
        assertEquals(
            listOf(
                AttentionAction.Flash(mapOf("a1" to AttentionCue.NEEDS_YOU)),
                AttentionAction.Chime(AttentionCue.NEEDS_YOU, "a1", count = 1, volume = 1f, reminder = false),
            ),
            actions,
        )
        assertEquals(AttentionLevel.NOTICE, attentionOf("a1").level)
    }

    @Test
    fun anAgentThatAsksAgainBetweenTwoReadsAsksAfresh() {
        // As measured on the emulator: the agent asks for permission, the user opens it here and
        // approves, and 4 s after its first request it asks for the next one. The bridge read the
        // first request at once but the second only on its next poll, 8 s later, so the work in
        // between fell between two reads: both find it waiting, only Orca's state clock moved.
        val actions = hub.record(AgentHub.actions)
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.registerSource(A, ORIGIN_A)
        workbench("front", origin = ORIGIN_A, sighted = true, focused = true)
        snapshot(A, Row("a1", WORKING, stateSince = EPOCH - 30_000))
        snapshot(A, Row("a1", PERMISSION, stateSince = EPOCH - 400))
        assertEquals(OpenResult.FOCUSED_IN_WORKBENCH, AgentHub.open("a1"))
        assertTrue(attentionOf("a1").acknowledged)
        actions.clear()

        hub.advance(8_000)
        snapshot(A, Row("a1", PERMISSION, stateSince = EPOCH + 3_600))
        assertEquals(
            "a new request flashes (without a chime: 8 s after the first one's)",
            listOf(AttentionAction.Flash(mapOf("a1" to AttentionCue.NEEDS_YOU))),
            actions,
        )
        val asked = attentionOf("a1")
        assertFalse(asked.acknowledged)
        assertEquals(AttentionLevel.NOTICE, asked.level)
        assertEquals(EPOCH + 3_600, asked.since)

        hub.advance(45_000)
        assertEquals(
            "and escalates like any new request",
            listOf(NudgeRequest("front", AttentionAction.Nudge("a1", "Agent a1", EPOCH + 3_600))),
            nudges,
        )
        assertEquals(AttentionLevel.NUDGE, attentionOf("a1").level)
        hub.advance(135_000) // 3 min after the second request
        assertEquals(
            AttentionAction.Chime(AttentionCue.NEEDS_YOU, "a1", count = 1, volume = 0.6f, reminder = true),
            actions.last(),
        )
        assertEquals(AttentionLevel.INSIST, attentionOf("a1").level)
    }

    @Test
    fun aNewOwnerStartsFromABaselineToo() {
        val actions = hub.record(AgentHub.actions)
        val nudges = hub.record(AgentHub.nudges)
        snapshot(A, Row("a1", WORKING))
        snapshot(A, Row("a1", WAITING)) // news: its reminder would be due in 45 s
        snapshot(B, Row("b1", WAITING), Row("b2", FAILED))
        actions.clear()

        AgentHub.releaseSource(A)
        assertEquals(listOf("b1", "b2"), shown())
        assertEquals("what B already had is not replayed", emptyList<AttentionAction>(), actions)
        assertEquals(listOf("b1"), AgentHub.attention.value.map { it.agentId })
        assertEquals(AttentionLevel.QUIET, attentionOf("b1").level)
        hub.advance(60_000)
        assertEquals("nor does A's ladder carry over", emptyList<NudgeRequest>(), nudges)

        snapshot(B, Row("b1", WAITING), Row("b2", FAILED), Row("b3", PERMISSION))
        assertEquals("B's own news still counts", AttentionAction.Flash(mapOf("b3" to AttentionCue.NEEDS_YOU)), actions.first())
    }

    // --- 3. Sample mode -------------------------------------------------------------------------

    @Test
    fun turningSamplesOnShowsTheScript() {
        AgentHub.setDemo(true)
        assertTrue(AgentHub.demo.value)
        assertEquals(SnapshotSource.DEMO, AgentHub.snapshot.value.source)
        assertEquals(DemoAgents.snapshotAt(0, EPOCH).agents, AgentHub.snapshot.value.agents)
        assertEquals("samples never pose as a live link", LiveLinkState.Offline, AgentHub.link.value)

        hub.advance(15_000)
        assertEquals("the script plays on", WAITING, AgentHub.snapshot.value.agents.single { it.id == CHECKOUT }.status)
    }

    @Test
    fun aLiveSourceTakingOverEndsThePreview() {
        AgentHub.setDemo(true)
        snapshot(A, Row("a1", WORKING))
        assertFalse(AgentHub.demo.value)
        assertEquals(SnapshotSource.LIVE, AgentHub.snapshot.value.source)
        assertEquals(listOf("a1"), shown())

        hub.advance(3_000)
        assertEquals("the sample feed stopped", listOf("a1"), shown())
    }

    @Test
    fun samplesTurnedOnOverLiveDataStayUntilTurnedOff() {
        val actions = hub.record(AgentHub.actions)
        snapshot(A, Row("a1", WORKING))
        AgentHub.setDemo(true)
        assertEquals(SnapshotSource.DEMO, AgentHub.snapshot.value.source)

        snapshot(A, Row("a1", WAITING), Row("a2", WORKING))
        assertTrue("the owner's snapshots do not end it", AgentHub.demo.value)
        assertEquals("nor are they shown", SnapshotSource.DEMO, AgentHub.snapshot.value.source)
        assertEquals("the link still follows them", LiveLinkState.Live(2), AgentHub.link.value)
        assertEquals("live news is not announced over samples", emptyList<AttentionAction>(), actions)
        hub.advance(2_000)
        assertEquals(SnapshotSource.DEMO, AgentHub.snapshot.value.source)

        AgentHub.setDemo(false)
        assertEquals(SnapshotSource.LIVE, AgentHub.snapshot.value.source)
        assertEquals("the latest live snapshot shows", listOf("a1", "a2"), shown())
        assertEquals("switching back is a baseline, not news", emptyList<AttentionAction>(), actions)
    }

    @Test
    fun sampleRemindersAreLabelled() {
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.setDemo(true)
        hub.advance(60_000) // "Fix checkout rounding bug" waits from second 15; its pop-up comes 45 s later
        val request = nudges.single()
        assertEquals(CHECKOUT, request.nudge.agentId)
        assertTrue(request.sample)
    }

    @Test
    fun eachScriptedSampleChangeCuesOnceOnADriftingClock() {
        // On the headset the sample feed ticks a little more than a second apart and reads the
        // wall clock apart from the monotonic one, so the two drift. Each scripted change must
        // still cue once, and a sample that starts waiting climbs the ladder like any request:
        // a chime at once, its pop-up 45 s later, nothing in between.
        val actions = hub.record(AgentHub.actions)
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.setDemo(true)
        val cues = mutableListOf<Pair<Int, AttentionAction>>()
        for (second in 1..2 * DemoAgents.LOOP_SECONDS) {
            hub.shiftWallClock(7) // the wall clock gains 7 ms a second on the monotonic one
            hub.advance(1_000)
            actions.forEach { cues += second to it }
            nudges.forEach { cues += second to it.nudge }
            actions.clear()
            nudges.clear()
        }
        fun loop(start: Int) = listOf(
            start + 15 to flash(CHECKOUT, AttentionCue.NEEDS_YOU),
            start + 15 to chime(CHECKOUT, AttentionCue.NEEDS_YOU),
            start + 35 to flash(FLAKY, AttentionCue.FAILED),
            start + 35 to chime(FLAKY, AttentionCue.FAILED),
            start + 60 to flash(AUTH, AttentionCue.NEEDS_YOU),
            start + 60 to chime(AUTH, AttentionCue.NEEDS_YOU),
            // Waiting since second 15 of this loop, as the script says.
            start + 60 to AttentionAction.Nudge(CHECKOUT, "Fix checkout rounding bug", EPOCH + (start + 15) * 1_000L),
            start + 82 to flash(CHECKOUT, AttentionCue.FINISHED),
            start + 82 to chime(CHECKOUT, AttentionCue.FINISHED),
        )
        assertEquals(loop(0) + loop(DemoAgents.LOOP_SECONDS), cues)
    }

    @Test
    fun losingTheLiveSourceLeavesTheSampleLadderAlone() {
        val nudges = hub.record(AgentHub.nudges)
        snapshot(A, Row("a1", WORKING))
        AgentHub.setDemo(true)
        hub.advance(20_000) // "Fix checkout rounding bug" has waited since second 15
        assertEquals(AttentionLevel.NOTICE, attentionOf(CHECKOUT).level)

        AgentHub.releaseSource(A) // its Workbench closed; the preview goes on
        assertTrue(AgentHub.demo.value)
        assertEquals(LiveLinkState.Offline, AgentHub.link.value)
        hub.advance(1_000)
        assertEquals("it keeps its place on the ladder", AttentionLevel.NOTICE, attentionOf(CHECKOUT).level)
        hub.advance(39_000) // its pop-up is due at second 60
        assertEquals(listOf(CHECKOUT), nudges.map { it.nudge.agentId })
    }

    // --- 4. Link health -------------------------------------------------------------------------

    @Test
    fun aBridgeErrorDegradesTheLinkUntilTheNextGoodRead() {
        snapshot(A, Row("a1", WORKING))
        send(A, Bridge.error("stalled"))
        assertEquals(LiveLinkState.Degraded("stalled"), AgentHub.link.value)
        send(A, Bridge.HEARTBEAT)
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)

        send(A, Bridge.error("request_failed"))
        hub.advance(5_000)
        assertEquals("the clock keeps it degraded", LiveLinkState.Degraded("request_failed"), AgentHub.link.value)
        snapshot(A, Row("a1", WORKING), Row("a2", WORKING))
        assertEquals(LiveLinkState.Live(2), AgentHub.link.value)
    }

    @Test
    fun anOwnerSilentForMoreThan90sGoesStaleOnTheClock() {
        snapshot(A, Row("a1", WORKING))
        hub.advance(60_000)
        send(A, Bridge.HEARTBEAT) // alive at 60 s
        hub.advance(LinkHealth.STALE_AFTER_MILLIS) // 150 s: 90 s of silence is still fine
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)
        hub.advance(1_000)
        assertEquals(LiveLinkState.Degraded(LinkHealth.STALE), AgentHub.link.value)

        send(A, Bridge.HEARTBEAT)
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)
    }

    @Test
    fun otherSourcesNeitherDegradeNorKeepUpTheOwnersLink() {
        snapshot(A, Row("a1", WORKING))
        snapshot(B, Row("b1", WORKING))
        send(B, Bridge.error("stalled"))
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)

        repeat(10) {
            hub.advance(10_000)
            send(B, Bridge.HEARTBEAT)
        }
        assertEquals("100 s without a word from the owner", LiveLinkState.Degraded(LinkHealth.STALE), AgentHub.link.value)
    }

    @Test
    fun aNewOwnerBringsItsOwnLinkHealth() {
        snapshot(A, Row("a1", WORKING))
        snapshot(B, Row("b1", WORKING))
        snapshot(C, Row("c1", WORKING), Row("c2", WORKING))
        send(B, Bridge.error("stalled"))

        AgentHub.releaseSource(A)
        assertEquals(listOf("b1"), shown())
        assertEquals("B's last read failed", LiveLinkState.Degraded("stalled"), AgentHub.link.value)
        repeat(10) {
            send(B, Bridge.HEARTBEAT)
            hub.advance(10_000)
        }
        assertEquals(LiveLinkState.Live(1), AgentHub.link.value)

        AgentHub.releaseSource(B)
        assertEquals(listOf("c1", "c2"), shown())
        assertEquals("C has been silent for 100 s", LiveLinkState.Degraded(LinkHealth.STALE), AgentHub.link.value)
    }

    // --- 5. Clear and undo ----------------------------------------------------------------------

    @Test
    fun onlyFinishedAgentsOrcaLetsGoCanBeCleared() {
        snapshot(A, Row("done", DONE, clearable = true), Row("kept", DONE), Row("busy", WORKING))
        val agents = AgentHub.snapshot.value.agents.associateBy { it.id }
        assertTrue(AgentHub.canClear(agents.getValue("done")))
        assertFalse(AgentHub.canClear(agents.getValue("kept")))
        assertFalse(AgentHub.clear("kept"))
        assertFalse(AgentHub.clear("busy"))
        assertFalse(AgentHub.clear("unknown"))
        assertEquals(listOf("done", "kept", "busy"), shown())
    }

    @Test
    fun aClearHidesTheAgentAtOnceAndIsSentWhenTheUndoWindowEnds() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, title = "Ship the fix", clearable = true), Row("a2", WORKING))
        snapshot(B, Row("b1", DONE, clearable = true))

        assertTrue(AgentHub.clear("a1"))
        assertEquals(listOf("a2"), shown())
        assertEquals(UndoableClear("a1", "Ship the fix"), AgentHub.undoableClear.value)
        hub.advance(ClearQueue.UNDO_MILLIS - 1)
        assertEquals(emptyList<WorkbenchCommand>(), commands)

        hub.advance(1)
        assertEquals(listOf(WorkbenchCommand(A, WorkbenchCommand.Action.CLEAR, listOf("a1"))), commands)
        assertNull("too late to undo", AgentHub.undoableClear.value)
        assertFalse(AgentHub.undoClear("a1"))
        assertEquals("hidden while Orca confirms", listOf("a2"), shown())

        snapshot(A, Row("a2", WORKING)) // Orca confirms: the agent left its list
        hub.advance(60_000)
        assertEquals("sent once", 1, commands.size)
        assertEquals(listOf("a2"), shown())
    }

    @Test
    fun undoBringsTheAgentBackAndNothingIsSent() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, clearable = true), Row("a2", WORKING))
        AgentHub.clear("a1")
        hub.advance(3_000)

        assertTrue(AgentHub.undoClear("a1"))
        assertEquals(listOf("a1", "a2"), shown())
        assertNull(AgentHub.undoableClear.value)
        hub.advance(60_000)
        assertEquals(emptyList<WorkbenchCommand>(), commands)
        assertEquals(listOf("a1", "a2"), shown())
    }

    @Test
    fun theUndoPromptFollowsTheLatestClearStillOpen() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, title = "First", clearable = true), Row("a2", DONE, title = "Second", clearable = true))
        AgentHub.clear("a1")
        hub.advance(2_000)
        AgentHub.clear("a2")
        assertEquals(UndoableClear("a2", "Second"), AgentHub.undoableClear.value)

        AgentHub.undoClear("a2")
        assertEquals(UndoableClear("a1", "First"), AgentHub.undoableClear.value)
        hub.advance(3_000) // a1's undo window ends
        assertNull(AgentHub.undoableClear.value)
        assertEquals(listOf(WorkbenchCommand(A, WorkbenchCommand.Action.CLEAR, listOf("a1"))), commands)
        assertEquals(listOf("a2"), shown())
    }

    @Test
    fun aClearOrcaRefusesShowsTheAgentAgain() {
        val commands = hub.record(AgentHub.commands)
        val actions = hub.record(AgentHub.actions)
        snapshot(A, Row("a1", DONE, clearable = true), Row("a2", WORKING))
        snapshot(B, Row("b1", WORKING))
        AgentHub.clear("a1")
        hub.advance(ClearQueue.UNDO_MILLIS)
        assertEquals(1, commands.size)

        send(B, Bridge.commandResult("agentActivity.clear", ok = false, code = "agent_activity_not_clearable"))
        assertEquals("another Workbench's answer is not about this clear", listOf("a2"), shown())
        send(A, Bridge.commandResult("agentActivity.clear", ok = false, code = "agent_activity_not_clearable"))
        assertEquals(listOf("a1", "a2"), shown())
        assertEquals("showing it again is not news", emptyList<AttentionAction>(), actions)
    }

    @Test
    fun aClearOrcaNeverConfirmsShowsTheAgentAgainAfter15s() {
        snapshot(A, Row("a1", DONE, clearable = true))
        AgentHub.clear("a1")
        hub.advance(ClearQueue.UNDO_MILLIS) // sent now
        hub.advance(ClearQueue.CONFIRM_MILLIS - 1)
        assertEquals(emptyList<String>(), shown())
        hub.advance(1)
        assertEquals(listOf("a1"), shown())
    }

    @Test
    fun anAgentThatMovesOnInsideTheUndoWindowIsNotCleared() {
        val commands = hub.record(AgentHub.commands)
        val since = EPOCH - 60_000L
        snapshot(
            A,
            Row("busy", DONE, clearable = true, stateSince = since),
            Row("again", DONE, clearable = true, stateSince = since),
            Row("gone", DONE, clearable = true, stateSince = since),
        )
        AgentHub.clear("busy")
        AgentHub.clear("again")
        AgentHub.clear("gone")
        hub.advance(1_000)

        snapshot(
            A,
            Row("busy", WORKING, stateSince = since), // another status
            Row("again", DONE, clearable = true, stateSince = EPOCH), // a new turn, finished too
        )
        assertEquals(listOf("busy", "again"), shown())
        assertNull(AgentHub.undoableClear.value)
        hub.advance(60_000)
        assertEquals(emptyList<WorkbenchCommand>(), commands)
    }

    @Test
    fun aClearDoesNotOutliveTheOwner() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, clearable = true))
        snapshot(B, Row("a1", DONE, clearable = true)) // the same pane key, on another server
        AgentHub.clear("a1")

        AgentHub.releaseSource(A) // B takes over inside the undo window
        assertEquals("B's agent is not the one cleared", listOf("a1"), shown())
        assertNull(AgentHub.undoableClear.value)
        hub.advance(60_000)
        assertEquals("sent to neither server", emptyList<WorkbenchCommand>(), commands)
    }

    @Test
    fun sampleClearsOnlyHideLocally() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, clearable = true)) // a live owner the clear must not reach
        AgentHub.setDemo(true)
        val docs = AgentHub.snapshot.value.agents.single { it.id == DOCS }
        assertTrue(AgentHub.canClear(docs))

        assertTrue(AgentHub.clear(DOCS))
        assertFalse(DOCS in shown())
        assertEquals(UndoableClear(DOCS, docs.title), AgentHub.undoableClear.value)
        hub.advance(ClearQueue.UNDO_MILLIS)
        assertNull(AgentHub.undoableClear.value)
        hub.advance(60_000)
        assertFalse("hidden until its scripted status changes, which it never does", DOCS in shown())
        assertEquals(emptyList<WorkbenchCommand>(), commands)

        AgentHub.setDemo(false)
        AgentHub.setDemo(true)
        assertTrue("a new preview starts with every sample agent", DOCS in shown())
    }

    // --- 6. Mark read ---------------------------------------------------------------------------

    @Test
    fun onlyLiveFinishedUnreadAgentsAreMarkedRead() {
        val commands = hub.record(AgentHub.commands)
        snapshot(
            A,
            Row("done", DONE, unread = true, stateSince = EPOCH - 4_000),
            Row("failed", FAILED, unread = true, stateSince = EPOCH - 3_000),
            Row("stopped", INTERRUPTED, unread = true, stateSince = EPOCH - 2_000),
            Row("unsure", UNCONFIRMED, unread = true, stateSince = EPOCH - 1_000),
            Row("read", DONE),
            Row("waiting", WAITING, unread = true),
            Row("busy", WORKING, unread = true),
        )
        snapshot(B, Row("b1", DONE, unread = true))

        listOf("done", "failed", "stopped", "unsure", "read", "waiting", "busy", "b1", "unknown").forEach(AgentHub::markRead)
        assertEquals(
            listOf(
                WorkbenchCommand(A, WorkbenchCommand.Action.MARK_READ, listOf("done"), EPOCH - 4_000),
                WorkbenchCommand(A, WorkbenchCommand.Action.MARK_READ, listOf("failed"), EPOCH - 3_000),
                WorkbenchCommand(A, WorkbenchCommand.Action.MARK_READ, listOf("stopped"), EPOCH - 2_000),
                WorkbenchCommand(A, WorkbenchCommand.Action.MARK_READ, listOf("unsure"), EPOCH - 1_000),
            ),
            commands,
        )
    }

    @Test
    fun samplesAndHiddenAgentsAreNotMarkedRead() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, unread = true, clearable = true))
        AgentHub.clear("a1")
        AgentHub.markRead("a1") // being cleared, so not on show
        AgentHub.undoClear("a1")

        AgentHub.setDemo(true)
        AgentHub.markRead(DOCS) // finished and unread, but a sample
        assertEquals(emptyList<WorkbenchCommand>(), commands)
    }

    // --- 7. Open in Workbench -------------------------------------------------------------------

    @Test
    fun openFocusesTheWorktreeInAWorkbenchOnTheOwnersServer() {
        val focus = hub.record(AgentHub.focus)
        AgentHub.registerSource(A, ORIGIN_A)
        workbench("left", origin = ORIGIN_A)
        workbench("right", origin = ORIGIN_A, sighted = true, focused = true)
        snapshot(A, Row("a1", WAITING, worktreeId = "wt-1"))

        assertEquals(OpenResult.FOCUSED_IN_WORKBENCH, AgentHub.open("a1", fromWindow = "left"))
        assertEquals(OpenResult.FOCUSED_IN_WORKBENCH, AgentHub.open("a1"))
        assertEquals(
            "the window it came from, else the one most likely in use",
            listOf(FocusRequest("wt-1", "left"), FocusRequest("wt-1", "right")),
            focus,
        )
    }

    @Test
    fun openFromAWorkbenchOnAnotherServerGoesToOneOnTheOwnersServer() {
        val focus = hub.record(AgentHub.focus)
        AgentHub.registerSource(A, ORIGIN_A)
        AgentHub.registerSource(B, ORIGIN_B)
        workbench("desk", origin = ORIGIN_A)
        workbench("lab", origin = ORIGIN_B, sighted = true, focused = true)
        snapshot(A, Row("a1", WAITING, worktreeId = "wt-1"))
        snapshot(B, Row("b1", WAITING, worktreeId = "wt-9"))

        assertEquals(OpenResult.FOCUSED_IN_WORKBENCH, AgentHub.open("a1", fromWindow = "lab"))
        assertEquals(listOf(FocusRequest("wt-1", "desk")), focus)
    }

    @Test
    fun withoutAWorkbenchOnTheOwnersServerTheOrbitSelectsTheAgent() {
        val focus = hub.record(AgentHub.focus)
        val select = hub.record(AgentHub.select)
        AgentHub.registerSource(A, ORIGIN_A)
        workbench("lab", origin = ORIGIN_B, sighted = true, focused = true)
        workbench("connect", connected = false)
        snapshot(A, Row("a1", WAITING, worktreeId = "wt-1"), Row("a2", WAITING, worktreeId = null))

        assertEquals(OpenResult.SHOWN_IN_ORBIT, AgentHub.open("a1", fromWindow = "lab"))
        workbench("desk", origin = ORIGIN_A)
        assertEquals("no worktree to select", OpenResult.SHOWN_IN_ORBIT, AgentHub.open("a2", fromWindow = "desk"))
        assertEquals(emptyList<FocusRequest>(), focus)
        assertEquals(listOf("a1", "a2"), select)
    }

    @Test
    fun samplesOpenInTheOrbit() {
        val focus = hub.record(AgentHub.focus)
        val select = hub.record(AgentHub.select)
        workbench("desk", origin = ORIGIN_A, sighted = true, focused = true)
        AgentHub.setDemo(true)

        assertEquals(OpenResult.SHOWN_IN_ORBIT, AgentHub.open(CHECKOUT, fromWindow = "desk"))
        assertEquals(OpenResult.UNKNOWN, AgentHub.open("unknown"))
        assertEquals(emptyList<FocusRequest>(), focus)
        assertEquals(listOf(CHECKOUT), select)
    }

    @Test
    fun openingAnAgentCountsAsHandlingIt() {
        val actions = hub.record(AgentHub.actions)
        val nudges = hub.record(AgentHub.nudges)
        val commands = hub.record(AgentHub.commands)
        val finishedAt = EPOCH - 5_000
        snapshot(A, Row("a1", WORKING), Row("a2", DONE, unread = true, stateSince = finishedAt))
        snapshot(A, Row("a1", WAITING), Row("a2", DONE, unread = true, stateSince = finishedAt))
        actions.clear()

        AgentHub.open("a1")
        val item = attentionOf("a1")
        assertTrue(item.acknowledged)
        assertEquals(AttentionLevel.QUIET, item.level)
        hub.advance(10 * 60_000L)
        assertEquals("no pop-up", emptyList<NudgeRequest>(), nudges)
        assertEquals("no reminder chime", emptyList<AttentionAction>(), actions)

        AgentHub.open("a2")
        assertEquals(
            "opening a finished, unread agent marks it read too",
            listOf(WorkbenchCommand(A, WorkbenchCommand.Action.MARK_READ, listOf("a2"), finishedAt)),
            commands,
        )
    }

    // --- 8. Where reminders go, and quiet mode --------------------------------------------------

    @Test
    fun remindersGoToTheWorkbenchTheUserMostLikelyLooksAt() {
        val nudges = hub.record(AgentHub.nudges)
        workbench("primary", primary = true)
        workbench("side", sighted = true)
        workbench("front", sighted = true, focused = true)
        startWaiting("a1")

        hub.advance(45_000)
        val request = nudges.single()
        assertEquals("front", request.windowId)
        assertEquals("a1", request.nudge.agentId)
        assertEquals(1, request.nudge.count)
        assertFalse(request.sample)
    }

    @Test
    fun theHubTracksWhichWorkbenchWasFocusedLast() {
        workbench("primary", primary = true)
        workbench("a", focused = true)
        workbench("a")
        workbench("b", focused = true)
        workbench("b") // the user looks away from every Workbench
        workbench("connect", connected = false, sighted = true, focused = true)
        assertEquals("connect", AgentHub.preferredWorkbench(connectedOnly = false))
        assertEquals("b", AgentHub.preferredWorkbench(connectedOnly = true))

        AgentHub.removeWorkbench("connect")
        AgentHub.removeWorkbench("b")
        assertEquals("a", AgentHub.preferredWorkbench(connectedOnly = false))
        AgentHub.removeWorkbench("a")
        assertEquals("primary", AgentHub.preferredWorkbench(connectedOnly = false))
    }

    @Test
    fun quietModeKeepsTheVisualsAndDropsSoundsAndPopUps() {
        val actions = hub.record(AgentHub.actions)
        val nudges = hub.record(AgentHub.nudges)
        workbench("front", sighted = true, focused = true)
        AgentHub.setQuiet(true)
        assertTrue(AgentHub.quiet.value)

        startWaiting("a1")
        assertEquals(listOf(AttentionAction.Flash(mapOf("a1" to AttentionCue.NEEDS_YOU))), actions)
        hub.advance(10 * 60_000L)
        assertEquals("no pop-up", emptyList<NudgeRequest>(), nudges)
        assertTrue("no reminder chime", actions.none { it is AttentionAction.Chime })
        assertEquals("the visuals still escalate", AttentionLevel.INSIST, attentionOf("a1").level)
    }

    @Test
    fun anAgentSeenInTheOrbitGetsNoPopUp() {
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        startWaiting("a1")

        hub.advance(3_000) // in view for 1.5 s, counted on the 1 s clock
        assertTrue(attentionOf("a1").seen)
        hub.advance(60_000)
        assertEquals(emptyList<NudgeRequest>(), nudges)
    }

    @Test
    fun theOrbitIsInViewOnlyWhileAWindowOfItIsOpen() {
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.setOrbitInView(true) // no orbit window is open, so nothing can be seen in it
        startWaiting("a1")
        hub.advance(45_000)
        assertFalse(attentionOf("a1").seen)
        assertEquals(listOf("a1"), nudges.map { it.nudge.agentId })

        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        AgentHub.orbitWindowClosed() // closing the last one takes it out of view
        AgentHub.orbitWindowOpened() // open again, not reported in view yet
        assertEquals(1, AgentHub.orbitOpen.value)
        snapshot(A, Row("a1", WAITING), Row("a2", WORKING))
        snapshot(A, Row("a1", WAITING), Row("a2", WAITING))
        hub.advance(45_000)
        assertFalse(attentionOf("a2").seen)
        assertEquals(listOf("a1", "a2"), nudges.map { it.nudge.agentId })
    }

    @Test
    fun aSnoozedAgentAsksAgainAfterTenMinutes() {
        val actions = hub.record(AgentHub.actions)
        startWaiting("a1")
        actions.clear()

        assertTrue(AgentHub.snooze("a1"))
        assertTrue(attentionOf("a1").snoozed)
        hub.advance(10 * 60_000L - 1_000)
        assertEquals(emptyList<AttentionAction>(), actions)
        hub.advance(1_000)
        assertEquals(AttentionAction.Flash(mapOf("a1" to AttentionCue.NEEDS_YOU)), actions.first())
        assertFalse("only a waiting agent can be snoozed", AgentHub.snooze("unknown"))
    }

    // --- The seam itself ------------------------------------------------------------------------

    @Test
    fun aWallClockChangeStretchesNoUndoWindowAndFakesNoSilence() {
        val commands = hub.record(AgentHub.commands)
        snapshot(A, Row("a1", DONE, clearable = true), Row("a2", WORKING))
        AgentHub.clear("a1")
        hub.shiftWallClock(-60 * 60_000L) // the clock is set back an hour
        hub.advance(ClearQueue.UNDO_MILLIS)
        assertEquals(
            "the undo window is 5 s of real time",
            listOf(WorkbenchCommand(A, WorkbenchCommand.Action.CLEAR, listOf("a1"))),
            commands,
        )

        send(A, Bridge.HEARTBEAT)
        hub.shiftWallClock(2 * 60 * 60_000L) // and then an hour ahead
        hub.advance(1_000)
        assertEquals("an hour on the wall clock is not 90 s of silence", LiveLinkState.Live(2), AgentHub.link.value)
    }

    @Test
    fun logLinesNameNoAgentWorktreeOrPaneKey() {
        val title = "Rotate the staging certificates"
        val paneKey = "pane-7f3a91"
        val worktree = "wt-c0ffee"
        AgentHub.registerSource(A, ORIGIN_A)
        workbench("front", origin = ORIGIN_B, sighted = true, focused = true)
        AgentHub.setDemo(true)
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)
        AgentHub.setOrbitInView(false)
        val finished = Row("pane-done", DONE, title = "Finished $title", worktreeId = worktree, unread = true, clearable = true)
        snapshot(A, Row(paneKey, WORKING, title = title, worktreeId = worktree), finished)
        snapshot(A, Row(paneKey, WAITING, title = title, worktreeId = worktree), finished)
        hub.advance(45_000)
        send(A, Bridge.error("Timed out reading $paneKey in $worktree"))
        send(A, Bridge.HEARTBEAT)
        AgentHub.open(paneKey)
        AgentHub.markRead(finished.paneKey)
        AgentHub.clear(finished.paneKey)
        AgentHub.undoClear(finished.paneKey)
        AgentHub.clear(finished.paneKey)
        hub.advance(ClearQueue.UNDO_MILLIS)
        send(A, Bridge.commandResult("agentActivity.clear", ok = false, code = "agent_activity_not_clearable"))
        hub.advance(LinkHealth.STALE_AFTER_MILLIS + 1_000)
        send(A, Bridge.snapshot(*Array(501) { Row("$paneKey-$it", WORKING, title = title, worktreeId = worktree) }))

        assertTrue(hub.log.size > 10)
        hub.log.forEach { line ->
            listOf(title, paneKey, worktree, "pane-done").forEach { secret ->
                assertFalse("log line names an agent: $line", line.contains(secret))
            }
        }
    }

    @Test
    fun resetForTestForgetsEveryLiveSourceWindowAndClear() {
        val commands = hub.record(AgentHub.commands)
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.registerSource(A, ORIGIN_A)
        workbench("desk", origin = ORIGIN_A, sighted = true, focused = true)
        snapshot(A, Row("a1", WORKING), Row("a2", DONE, clearable = true))
        snapshot(A, Row("a1", WAITING), Row("a2", DONE, clearable = true)) // its pop-up is due at 45 s
        AgentHub.clear("a2")
        AgentHub.setQuiet(true)
        AgentHub.orbitWindowOpened()
        AgentHub.setOrbitInView(true)

        hub.reset()
        assertEquals(AgentSnapshot.EMPTY, AgentHub.snapshot.value)
        assertEquals(LiveLinkState.Offline, AgentHub.link.value)
        assertFalse(AgentHub.quiet.value)
        assertEquals(0, AgentHub.orbitOpen.value)
        assertTrue(AgentHub.attention.value.isEmpty())
        assertNull(AgentHub.undoableClear.value)
        assertFalse("nothing left to undo", AgentHub.undoClear("a2"))
        assertNull(AgentHub.preferredWorkbench(connectedOnly = false))
        hub.advance(60_000)
        assertEquals("the old clear timer is gone", emptyList<WorkbenchCommand>(), commands)
        assertEquals("and the old ladder", emptyList<NudgeRequest>(), nudges)
        assertTrue(AgentHub.attention.value.isEmpty())

        snapshot(B, Row("a1", WORKING), Row("a2", DONE, clearable = true))
        assertEquals("a new owner, and the old clear forgotten", listOf("a1", "a2"), shown())
        AgentHub.orbitWindowOpened()
        snapshot(B, Row("a1", WAITING), Row("a2", DONE, clearable = true))
        hub.advance(3_000)
        assertFalse("the orbit is not in view until it says so", attentionOf("a1").seen)
        hub.advance(LinkHealth.STALE_AFTER_MILLIS)
        assertEquals("the new clock runs", LiveLinkState.Degraded(LinkHealth.STALE), AgentHub.link.value)
        AgentHub.releaseSource(B)
        assertEquals("the old owner's snapshot is gone too", LiveLinkState.Offline, AgentHub.link.value)
    }

    @Test
    fun resetForTestEndsThePreview() {
        val nudges = hub.record(AgentHub.nudges)
        AgentHub.setDemo(true)
        hub.advance(20_000) // "Fix checkout rounding bug" waits; its pop-up is due at second 60
        AgentHub.clear(DOCS)

        hub.reset()
        assertFalse(AgentHub.demo.value)
        assertEquals(AgentSnapshot.EMPTY, AgentHub.snapshot.value)
        assertNull(AgentHub.undoableClear.value)
        hub.advance(60_000)
        assertEquals("the sample feed is gone", AgentSnapshot.EMPTY, AgentHub.snapshot.value)
        assertEquals("and so is its ladder", emptyList<NudgeRequest>(), nudges)
        assertTrue(AgentHub.attention.value.isEmpty())

        AgentHub.setDemo(true)
        assertTrue("a new preview starts with every sample agent", DOCS in shown())
    }

    // --- Helpers --------------------------------------------------------------------------------

    private fun send(source: String, message: String) = AgentHub.onBridgeMessage(source, message)

    private fun snapshot(source: String, vararg rows: Row) = send(source, Bridge.snapshot(*rows))

    /** The owner had [agentId] working, and now it waits on the user: news, at the current time. */
    private fun startWaiting(agentId: String) {
        snapshot(A, Row(agentId, WORKING))
        snapshot(A, Row(agentId, WAITING))
    }

    private fun shown(): List<String> = AgentHub.snapshot.value.agents.map { it.id }

    private fun attentionOf(agentId: String): AttentionItem = AgentHub.attention.value.single { it.agentId == agentId }

    private fun flash(agentId: String, cue: AttentionCue) = AttentionAction.Flash(mapOf(agentId to cue))

    /** The chime of a single new cue (not a reminder), from that agent's orb. */
    private fun chime(agentId: String, cue: AttentionCue) =
        AttentionAction.Chime(cue, agentId, count = 1, volume = 1f, reminder = false)

    private fun workbench(
        id: String,
        connected: Boolean = true,
        origin: String = ORIGIN_A,
        sighted: Boolean = false,
        focused: Boolean = false,
        primary: Boolean = false,
    ) = AgentHub.updateWorkbench(id, WorkbenchPresence(primary, connected, sighted, focused, origin.takeIf { connected }))

    private companion object {
        /** Bridge source ids: one per Workbench WebView. */
        const val A = "webview-a"
        const val B = "webview-b"
        const val C = "webview-c"
        const val ORIGIN_A = "http://desk.test:6768"
        const val ORIGIN_B = "http://lab.test:6768"
        /** Sample agents: one waits from second 15 to 70 of the script, one is always done. */
        const val CHECKOUT = "demo:checkout-fix"
        const val DOCS = "demo:docs-sweep"
        /** Sample agents: one asks for permission from second 60 to 80, one fails from 35 to 55. */
        const val AUTH = "demo:auth-refactor"
        const val FLAKY = "demo:flaky-tests"
    }
}
