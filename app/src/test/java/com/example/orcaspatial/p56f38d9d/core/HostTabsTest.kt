package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class HostTabsTest {
    private var seq = 0
    private fun nextId() = "tab-${++seq}"

    private fun host(port: Int, pairing: Boolean = false): WorkbenchTarget {
        if (!pairing) return (PairingLinks.interpret("http://192.168.1.20:$port") as PairingInterpretation.Target).target
        val offer = """{"v":2,"endpoint":"ws://192.168.1.20:$port","deviceToken":"tok$port","publicKeyB64":"pk","scope":"runtime"}"""
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(offer.toByteArray(Charsets.UTF_8))
        return (PairingLinks.interpret("orca://pair?code=$code") as PairingInterpretation.Target).target
    }

    @Test
    fun addingSecondRemoteHostKeepsFirstAlive() {
        val h1 = host(6768)
        val h2 = host(6769, pairing = true)
        val s1 = (HostTabs.openOrActivate(HostTabState(), h1, "Mac Studio", ::nextId) as OpenHostOutcome.Opened).state
        val outcome2 = HostTabs.openOrActivate(s1, h2, "Linux Dev", ::nextId) as OpenHostOutcome.Opened

        assertTrue(outcome2.created)
        assertEquals(2, outcome2.state.tabs.size)
        assertEquals(setOf(h1.origin, h2.origin), outcome2.state.openOrigins)
        assertEquals(h2.origin, outcome2.state.active?.origin)
        assertEquals("Mac Studio", outcome2.state.tabs[0].label)
        assertEquals("Linux Dev", outcome2.state.tabs[1].label)
    }

    @Test
    fun openingExistingOriginWithoutPairingActivatesWithoutReload() {
        val h1 = host(6768)
        val h2 = host(6769)
        var state = (HostTabs.openOrActivate(HostTabState(), h1, "Desk", ::nextId) as OpenHostOutcome.Opened).state
        state = (HostTabs.openOrActivate(state, h2, "Lab", ::nextId) as OpenHostOutcome.Opened).state

        val outcome = HostTabs.openOrActivate(state, h1, null, ::nextId) as OpenHostOutcome.Opened
        assertFalse(outcome.created)
        assertEquals(2, outcome.state.tabs.size)
        assertEquals(h1.origin, outcome.state.active?.origin)
        assertEquals("connection count does not bump without pairing", 1, outcome.tab.connection)
        assertEquals("existing custom name is preserved", "Desk", outcome.tab.label)
    }

    @Test
    fun rePairingExistingOriginBumpsConnectionAndUpdatesTarget() {
        val h1Plain = host(6768, pairing = false)
        val h1Paired = host(6768, pairing = true)
        val state = (HostTabs.openOrActivate(HostTabState(), h1Plain, "Desk", ::nextId) as OpenHostOutcome.Opened).state

        val outcome = HostTabs.openOrActivate(state, h1Paired, "Desk Renamed", ::nextId) as OpenHostOutcome.Opened
        assertFalse(outcome.created)
        assertEquals(1, outcome.state.tabs.size)
        assertEquals(2, outcome.tab.connection)
        assertTrue(outcome.tab.target.carriesPairing)
        assertEquals("Desk Renamed", outcome.tab.label)
    }

    @Test
    fun onPairedDropsCredentialWithoutBumpingConnection() {
        val h1 = host(6768, pairing = true)
        val opened = HostTabs.openOrActivate(HostTabState(), h1, null, ::nextId) as OpenHostOutcome.Opened
        val paired = HostTabs.onPaired(opened.state, opened.tab.id, pairedConnection = opened.tab.connection)

        val tab = paired.tabs.single()
        assertFalse(tab.target.carriesPairing)
        assertEquals(h1.homeUrl, tab.target.loadUrl)
        assertEquals(opened.tab.connection, tab.connection)

        // A stale hello from an older connection must not strip a newer pairing link.
        val rePaired = (HostTabs.openOrActivate(paired, host(6768, pairing = true), null, ::nextId) as OpenHostOutcome.Opened).state
        val afterStaleHello = HostTabs.onPaired(rePaired, tab.id, pairedConnection = 1)
        assertTrue(afterStaleHello.tabs.single().target.carriesPairing)
    }

    @Test
    fun neverSilentlyEvictsWhenMaxTabsReached() {
        var state = HostTabState()
        for (i in 0 until HostTabs.MAX_TABS) {
            val outcome = HostTabs.openOrActivate(state, host(6700 + i), null, ::nextId)
            assertTrue(outcome is OpenHostOutcome.Opened)
            state = (outcome as OpenHostOutcome.Opened).state
        }
        val extra = HostTabs.openOrActivate(state, host(6900), null, ::nextId)
        assertEquals(OpenHostOutcome.LimitReached, extra)
        assertEquals(HostTabs.MAX_TABS, state.tabs.size)
        // Re-activating an already-open host still succeeds at the cap.
        val existing = HostTabs.openOrActivate(state, host(6700), null, ::nextId)
        assertTrue(existing is OpenHostOutcome.Opened)
    }

    @Test
    fun closeSwitchesToNeighbourAndReloadAffectsOnlyActiveTab() {
        val h1 = host(6768)
        val h2 = host(6769)
        val h3 = host(6770)
        var state = HostTabs.initial(listOf(h1 to "One", h2 to "Two", h3 to "Three"), activeHomeUrl = h2.homeUrl)
        assertEquals(h2.origin, state.active?.origin)

        state = HostTabs.reloadActive(state)
        assertEquals(0, state.tabs[0].reloadCount)
        assertEquals(1, state.tabs[1].reloadCount)
        assertEquals(0, state.tabs[2].reloadCount)

        state = HostTabs.close(state, state.tabs[1].id)
        assertEquals(2, state.tabs.size)
        assertEquals(h3.origin, state.active?.origin)

        state = HostTabs.activateOrigin(state, h1.origin)
        assertEquals(h1.origin, state.active?.origin)

        state = HostTabs.renameOrigin(state, h1.origin, "Renamed")
        assertEquals("Renamed", state.active?.label)

        state = HostTabs.close(state, state.tabs[0].id)
        state = HostTabs.close(state, state.tabs[0].id)
        assertTrue(state.isEmpty)
        assertNull(state.active)
        assertNotEquals(h1.origin, state.active?.origin)
    }
}
