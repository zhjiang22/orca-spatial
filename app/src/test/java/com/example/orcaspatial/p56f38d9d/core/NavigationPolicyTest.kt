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
    fun webDownloadsGoToTheSystem() {
        assertEquals(DownloadDecision.SYSTEM, NavigationPolicy.decideDownload("https://github.com/stablyai/orca/archive/main.zip", origins))
        assertEquals(DownloadDecision.SYSTEM, NavigationPolicy.decideDownload("http://192.168.1.20:6768/export/log.txt", origins))
        assertEquals(DownloadDecision.SYSTEM, NavigationPolicy.decideDownload("  HTTPS://example.com/a.pdf ", origins))
    }

    @Test
    fun pageMadeDownloadsAreReportedNotDropped() {
        listOf(
            "blob:http://192.168.1.20:6768/6f1c0e2a-3b9d-4c55-9a1e-2f8d7c6b5a40",
            "data:text/plain;base64,SGVsbG8=",
            "DATA:text/csv,a,b",
            // java.net.URI rejects this one; it is still a page-made download.
            "data:text/plain,hello world",
        ).forEach { assertEquals(it, DownloadDecision.UNSUPPORTED, NavigationPolicy.decideDownload(it, origins)) }
    }

    @Test
    fun otherDownloadsAreBlocked() {
        listOf(
            "javascript:alert(1)", "file:///sdcard/x.html", "content://x/y", "intent://scan#Intent;end",
            "mailto:dev@example.com", "ftp://example.com/a.zip", "http://", "not a url", "",
        ).forEach { assertEquals(it, DownloadDecision.BLOCK, NavigationPolicy.decideDownload(it, origins)) }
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
