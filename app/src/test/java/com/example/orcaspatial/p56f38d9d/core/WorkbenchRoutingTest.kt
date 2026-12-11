package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkbenchRoutingTest {
    private val serverA = "http://192.168.1.20:6768"
    private val serverB = "http://10.0.2.2:6790"

    private fun window(
        id: String,
        origin: String? = serverA,
        primary: Boolean = false,
        sighted: Boolean = false,
        focused: Boolean = false,
        focusRank: Int = -1,
    ) = WorkbenchWindowInfo(id, primary, connected = origin != null, origin = origin, sighted = sighted, focused = focused, focusRank = focusRank)

    @Test
    fun preferredFollowsFocusThenSightThenRecencyThenPrimary() {
        val primary = window("primary", primary = true)
        val recent = window("recent", focusRank = 1)
        val sighted = window("sighted", sighted = true)
        val focusedInView = window("focused", sighted = true, focused = true, focusRank = 0)
        assertEquals("focused", WorkbenchRouting.preferred(listOf(primary, recent, sighted, focusedInView)))
        assertEquals("sighted", WorkbenchRouting.preferred(listOf(primary, recent, sighted)))
        assertEquals("recent", WorkbenchRouting.preferred(listOf(primary, recent)))
        assertEquals("primary", WorkbenchRouting.preferred(listOf(window("other"), primary)))
        // Focused but out of view counts for nothing more than its recency.
        assertEquals("sighted", WorkbenchRouting.preferred(listOf(window("away", focused = true, focusRank = 5), sighted)))
    }

    @Test
    fun preferredTiesKeepWindowOrderAndNoWindowsMeansNone() {
        assertEquals("first", WorkbenchRouting.preferred(listOf(window("first"), window("second"))))
        assertNull(WorkbenchRouting.preferred(emptyList()))
    }

    @Test
    fun openUsesTheAskingWindowWhenItShowsTheAgentsServer() {
        val windows = listOf(
            window("asking", origin = serverA),
            window("in use", origin = serverA, sighted = true, focused = true, focusRank = 3),
        )
        assertEquals("asking", WorkbenchRouting.forSource(serverA, "asking", windows))
    }

    @Test
    fun openSkipsAnAskingWindowOnAnotherServer() {
        val windows = listOf(
            window("on B", origin = serverB, sighted = true, focused = true, focusRank = 2),
            window("on A, older", origin = serverA, focusRank = 0),
            window("on A, recent", origin = serverA, focusRank = 1),
        )
        assertEquals("on A, recent", WorkbenchRouting.forSource(serverA, "on B", windows))
        // From the orbit (no asking window): the preferred window on that server, even when another
        // server's window is the one in view.
        assertEquals("on A, recent", WorkbenchRouting.forSource(serverA, null, windows))
    }

    @Test
    fun openNeverPicksTheConnectPageOrAnotherServer() {
        val windows = listOf(
            window("connect page", origin = null, sighted = true, focused = true, focusRank = 4),
            window("on B", origin = serverB, sighted = true),
        )
        assertNull(WorkbenchRouting.forSource(serverA, "connect page", windows))
        assertNull(WorkbenchRouting.forSource(serverA, null, emptyList()))
    }

    @Test
    fun unknownSourceAcceptsAnyWindowShowingOrcaWeb() {
        val windows = listOf(
            window("connect page", origin = null, sighted = true, focused = true),
            window("on B", origin = serverB),
            window("on A", origin = serverA, sighted = true),
        )
        assertEquals("on A", WorkbenchRouting.forSource(null, null, windows))
        assertEquals("on B", WorkbenchRouting.forSource(null, "on B", windows))
        // A connected window whose server is not known yet is still Orca Web.
        val unknownOrigin = WorkbenchWindowInfo("unknown", primary = true, connected = true, origin = null, sighted = false, focused = false, focusRank = -1)
        assertEquals("unknown", WorkbenchRouting.forSource(null, null, listOf(unknownOrigin)))
        assertNull(WorkbenchRouting.forSource(serverA, null, listOf(unknownOrigin)))
    }

    @Test
    fun openFallsBackToWindowKeepingServerInBackgroundTab() {
        val multiTabWindow = WorkbenchWindowInfo(
            id = "wb-tabs",
            primary = true,
            connected = true,
            origin = serverA,
            sighted = true,
            focused = true,
            focusRank = 3,
            openOrigins = setOf(serverA, serverB),
        )
        assertEquals("wb-tabs", WorkbenchRouting.forSource(serverB, "wb-tabs", listOf(multiTabWindow)))
        assertEquals("wb-tabs", WorkbenchRouting.forSource(serverB, null, listOf(multiTabWindow)))
    }

    @Test
    fun openPrefersWindowActivelyShowingServerOverBackgroundTab() {
        val multiTab = WorkbenchWindowInfo(
            id = "wb-tabs",
            primary = true,
            connected = true,
            origin = serverA,
            sighted = true,
            focused = true,
            focusRank = 5,
            openOrigins = setOf(serverA, serverB),
        )
        val dedicatedB = window("wb-b", origin = serverB, sighted = false, focused = false, focusRank = 1)
        assertEquals("wb-b", WorkbenchRouting.forSource(serverB, "wb-tabs", listOf(multiTab, dedicatedB)))
        assertEquals("wb-b", WorkbenchRouting.forSource(serverB, null, listOf(multiTab, dedicatedB)))
    }
}
