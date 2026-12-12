package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class BundledWebTest {
    private val origin = "https://workbox.example:443"

    @Test
    fun headlessSocketKeepsItsPrefixOnlyInsideTheOffer() {
        val offer = """{"v":2,"endpoint":"wss://workbox.example/private-route","scope":"runtime"}"""
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(offer.toByteArray())
        val target = (PairingLinks.interpret("orca://pair?code=$code") as PairingInterpretation.Target).target
        val local = BundledWeb.localTarget(target)
        assertEquals(origin, local.origin)
        assertEquals("https://workbox.example/web-index.html", local.homeUrl)
        assertEquals(target.loadUrl.substringAfter('#'), local.loadUrl.substringAfter('#'))
        assertFalse(target.toString().contains("private-route"))
        assertEquals(local.withoutPairing(), PairingLinks.homeTarget(local.homeUrl))
        assertEquals(local.homeUrl, local.withoutPairing().loadUrl)
    }

    @Test
    fun localWebClientIsScopedToTheExactOriginAndItsOwnFiles() {
        assertEquals("web-index.html", BundledWeb.fileFor("https://workbox.example/web-index.html", origin, true))
        assertEquals("assets/web.js", BundledWeb.fileFor("$origin/assets/web.js?v=1", origin, false))
        assertNull(BundledWeb.fileFor("$origin/web-index.html", origin, false))
        assertNull(BundledWeb.fileFor("$origin/assets/web.js", origin, true))
        for (url in listOf(
            "http://workbox.example/assets/web.js", "https://workbox.example:444/assets/web.js",
            "https://workbox.example.invalid/assets/web.js", "$origin/orca-bridge.js",
            "$origin/assets/../orca-bridge.js", "$origin/assets/%2e%2e%2forca-bridge.js",
            "$origin/assets/another/file", "file:///assets/web.js",
        )) assertNull(BundledWeb.fileFor(url, origin, false))
    }

    @Test
    fun moduleScriptsAndWasmHaveBrowserMimeTypes() {
        assertEquals("application/javascript", BundledWeb.mimeType("assets/web.js"))
        assertEquals("application/javascript", BundledWeb.mimeType("assets/worker.mjs"))
        assertEquals("application/wasm", BundledWeb.mimeType("wasm/module.wasm"))
        assertEquals("text/css", BundledWeb.mimeType("assets/theme.css"))
    }
}
