package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.*
import org.junit.Test

class WorkbenchFixesTest {
    private val legacy = PairingLinks.homeTarget("https://old.test/")!! to "Old"

    @Test fun explicitDisconnectSurvivesRestart() {
        assertTrue(HostTabs.restore(emptyList(), null, legacy).isEmpty)
    }

    @Test fun oldInstallStillMigratesLastServer() {
        assertEquals(legacy.first, HostTabs.restore(null, null, legacy).active?.target)
    }

    @Test fun savedSessionWinsOverRecentServer() {
        val saved = PairingLinks.homeTarget("https://saved.test/")!! to "Saved"
        assertEquals(saved.first, HostTabs.restore(listOf(saved), null, legacy).active?.target)
    }

    @Test fun protocolMarkerInBusinessFieldsDoesNotChangeMessageType() {
        val marker = "orca-spatial/add-host"
        val raw = """{"v":1,"type":"orca-spatial/snapshot","worktrees":[{"displayName":"$marker","agents":[{"paneKey":"test-pane","taskTitle":"$marker","state":"waiting"}]}]}"""
        val message = BridgeProtocol.parse(raw, 100) as BridgeMessage.Snapshot
        assertEquals(marker, message.snapshot.agents.single().title)
        assertEquals(marker, message.snapshot.agents.single().workspace)
        assertEquals(BridgeMessage.Heartbeat, BridgeProtocol.parse("""{"v":1,"type":"orca-spatial/heartbeat","note":"orca-spatial/add-host"}""", 100))
        assertNull(BridgeProtocol.parse("""{"v":1,"type":"unrecognized","note":"orca-spatial/add-host"}""", 100))
    }

    private fun waiting(id: String, since: Long = 100) = AttentionItem(
        agentId = id, title = "Test", status = AgentStatus.WAITING, workspace = null,
        worktreeId = null, since = since, level = AttentionLevel.NUDGE,
        seen = false, acknowledged = false, snoozedUntil = 0,
    )

    private val mergedReminder = AttentionAction.Nudge("a", "Test", 100, count = 2,
        requests = mapOf("a" to 100L, "b" to 200L))

    @Test fun mergedReminderFallsBackAfterFirstRequestEnds() {
        val b = waiting("b", 200)
        assertEquals(b, NudgeTargets.resolve(mergedReminder, listOf(waiting("unrelated"), b)))
        assertNull(NudgeTargets.resolve(mergedReminder, listOf(waiting("unrelated"))))
        val a = waiting("a")
        assertEquals(a, NudgeTargets.resolve(mergedReminder, listOf(b, a)))
    }

    @Test fun reminderRejectsNewRoundsAndHandledRequestsIncludingItsFirstItem() {
        val a = waiting("a")
        val b = waiting("b", 200)
        val ineligible = listOf(a.copy(since = 101), a.copy(acknowledged = true),
            a.copy(muted = true), a.copy(snoozedUntil = 500), a.copy(status = AgentStatus.DONE))
        for (item in ineligible) {
            assertEquals(b, NudgeTargets.resolve(mergedReminder, listOf(item, b)))
            assertNull(NudgeTargets.resolve(mergedReminder, listOf(item)))
            val invalidB = item.copy(agentId = "b", since = if (item.since == 101L) 201 else 200)
            assertNull(NudgeTargets.resolve(mergedReminder, listOf(invalidB, waiting("unrelated"))))
        }
        assertEquals(b.copy(status = AgentStatus.PERMISSION), NudgeTargets.resolve(mergedReminder,
            listOf(b.copy(status = AgentStatus.PERMISSION))))
    }

    @Test fun reminderDiagnosticsContainOnlyCount() {
        assertEquals("Nudge(count=2)", mergedReminder.toString())
    }

    @Test fun commandMethodCannotCarryPageTextIntoLogs() {
        val parsed = BridgeProtocol.parse("""{"v":1,"type":"orca-spatial/command","method":"unexpected method text","ok":false}""", 100) as BridgeMessage.Command
        assertEquals("unknown", parsed.method)
        for (method in listOf("agentActivity.clear", "agentActivity.setRead")) {
            assertEquals(method, BridgeProtocol.commandMethod(method))
        }
    }

    @Test fun fullTabListStillAcceptsExistingHost() {
        val targets = (1..HostTabs.MAX_TABS).map { PairingLinks.homeTarget("https://host$it.test/")!! to null }
        val state = HostTabs.initial(targets)
        assertTrue(HostTabs.openOrActivate(state, targets.first().first) { "unused" } is OpenHostOutcome.Opened)
        assertEquals(OpenHostOutcome.LimitReached, HostTabs.openOrActivate(state, legacy.first) { "unused" })
    }
}
