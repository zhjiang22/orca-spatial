package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationPolicyTest {
    private val origins = setOf("http://192.168.1.20:6768", "http://localhost:47100")

    @Test
    fun pairedOriginStaysInApp() {
        assertEquals(NavigationDecision.IN_APP, NavigationPolicy.decide("http://192.168.1.20:6768/orca/web-index.html#x", origins))
        assertEquals(NavigationDecision.IN_APP, NavigationPolicy.decide("http://LOCALHOST:47100/", origins))
        assertEquals(NavigationDecision.IN_APP, NavigationPolicy.decide("about:blank", origins))
    }

    @Test
    fun otherWebLinksOpenExternally() {
        assertEquals(NavigationDecision.EXTERNAL, NavigationPolicy.decide("https://github.com/stablyai/orca/pull/1", origins))
        // Same host, different port is a different origin (e.g. a dev server preview).
        assertEquals(NavigationDecision.EXTERNAL, NavigationPolicy.decide("http://192.168.1.20:3000/", origins))
        assertEquals(NavigationDecision.EXTERNAL, NavigationPolicy.decide("https://192.168.1.20:6768/", origins))
        assertEquals(NavigationDecision.EXTERNAL, NavigationPolicy.decide("mailto:dev@example.com", origins))
    }

    @Test
    fun dangerousSchemesAreBlocked() {
        listOf(
            "javascript:alert(1)", "file:///sdcard/x.html", "content://x/y", "intent://scan#Intent;end",
            "data:text/html,<b>x</b>", "blob:http://192.168.1.20:6768/abc", "chrome://settings", "not a url",
            "ftp://example.com/",
        ).forEach { assertEquals(it, NavigationDecision.BLOCK, NavigationPolicy.decide(it, origins)) }
    }

    @Test
    fun originNormalization() {
        assertEquals("https://example.com:443", NavigationPolicy.originOf("https://Example.com/a?b"))
        assertEquals("http://example.com:80", NavigationPolicy.originOf("http://example.com"))
        assertEquals("ws://10.0.2.2:6768", NavigationPolicy.originOf("ws://10.0.2.2:6768/rpc"))
        assertEquals("http://[fd7a:115c::1]:6768", NavigationPolicy.originOf("http://[fd7a:115c::1]:6768/"))
        assertNull(NavigationPolicy.originOf("mailto:x@y.z"))
    }
}
