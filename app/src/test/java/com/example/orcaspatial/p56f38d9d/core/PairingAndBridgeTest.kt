package com.example.orcaspatial.p56f38d9d.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.util.Base64

class PairingLinksTest {
    private fun code(json: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8))

    private val runtimeOffer = """{"v":2,"endpoint":"ws://192.168.1.5:6768","deviceToken":"ab12","publicKeyB64":"cGs=","pairedDeviceId":"d1","scope":"runtime"}"""

    private fun target(input: String): WorkbenchTarget {
        val result = PairingLinks.interpret(input)
        assertTrue("expected a target for $input but got $result", result is PairingInterpretation.Target)
        return (result as PairingInterpretation.Target).target
    }

    private fun rejected(input: String): PairingInterpretation.Reason {
        val result = PairingLinks.interpret(input)
        assertTrue("expected rejection for $input but got $result", result is PairingInterpretation.Rejected)
        return (result as PairingInterpretation.Rejected).reason
    }

    @Test
    fun accessLinkBecomesTheSameUrlOrcaPrints() {
        val c = code(runtimeOffer)
        val t = target("  orca://pair?code=$c \n")
        val expected = "http://192.168.1.5:6768/web-index.html#pairing=" +
            "orca%3A%2F%2Fpair%3Fcode%3D" + c
        assertEquals(expected, t.loadUrl)
        assertEquals("http://192.168.1.5:6768/web-index.html", t.homeUrl)
        assertEquals("http://192.168.1.5:6768", t.origin)
        assertTrue(t.carriesPairing)
        // The fragment decodes back to the exact access link Orca Web expects.
        val fragment = t.loadUrl.substringAfter("#pairing=")
        assertEquals("orca://pair?code=$c", URLDecoder.decode(fragment, "UTF-8"))
    }

    @Test
    fun bareCodeIsAcceptedLikeOrcaPasteFields() {
        val c = code(runtimeOffer)
        assertEquals(target("orca://pair?code=$c").loadUrl, target(c).loadUrl)
    }

    @Test
    fun wssEndpointWithPrefixMapsToHttpsPrefixPath() {
        val c = code("""{"v":2,"endpoint":"wss://box.example.com/orca/","deviceToken":"t","publicKeyB64":"k","scope":"runtime"}""")
        val t = target("orca://pair?code=$c")
        assertEquals("https://box.example.com/orca/web-index.html", t.homeUrl)
        assertEquals("https://box.example.com:443", t.origin)
    }

    @Test
    fun browserLinkIsKeptVerbatimButHomeDropsTheCredential() {
        val link = "http://10.0.2.2:6790/web-index.html#pairing=orca%3A%2F%2Fpair%3Fcode%3DAAAA"
        val t = target(link)
        assertEquals(link, t.loadUrl)
        assertEquals("http://10.0.2.2:6790/web-index.html", t.homeUrl)
        assertTrue(t.carriesPairing)
        assertFalse(t.homeUrl.contains("pairing"))
    }

    @Test
    fun plainAddressesOpenTheConnectPage() {
        assertEquals("http://192.168.1.5:6768/web-index.html", target("192.168.1.5:6768").loadUrl)
        assertEquals("http://192.168.1.5:6768/web-index.html", target("192.168.1.5").loadUrl)
        assertEquals("http://devbox:6768/web-index.html", target("http://devbox").loadUrl)
        assertEquals("http://devbox:7000/web-index.html", target("ws://devbox:7000").loadUrl)
        assertEquals("http://[fd7a:115c::5]:6768/web-index.html", target("[fd7a:115c::5]:6768").loadUrl)
        assertFalse(target("192.168.1.5:6768").carriesPairing)
    }

    @Test
    fun mobileQrLinksAreRejectedWithAReason() {
        val c = code("""{"v":2,"endpoint":"ws://192.168.1.5:6768","deviceToken":"t","publicKeyB64":"k","scope":"mobile"}""")
        assertEquals(PairingInterpretation.Reason.MOBILE_SCOPE, rejected("orca://pair?code=$c"))
    }

    @Test
    fun malformedInputs() {
        assertEquals(PairingInterpretation.Reason.EMPTY, rejected("   "))
        assertEquals(PairingInterpretation.Reason.MALFORMED, rejected("orca://pairing?code=abc"))
        assertEquals(PairingInterpretation.Reason.MALFORMED, rejected("orca://pair?code=%%%"))
        assertEquals(PairingInterpretation.Reason.MALFORMED, rejected("ftp://x"))
        assertEquals(PairingInterpretation.Reason.MALFORMED, rejected("hello world"))
        assertEquals(PairingInterpretation.Reason.TOO_LONG, rejected("x".repeat(PairingLinks.MAX_INPUT_CHARS + 1)))
        val relayOnly = code("""{"v":2,"relay":{"url":"wss://relay"},"deviceToken":"t","scope":"runtime"}""")
        assertEquals(PairingInterpretation.Reason.NO_ENDPOINT, rejected("orca://pair?code=$relayOnly"))
    }

    @Test
    fun encodeUriComponentMatchesJavaScript() {
        // encodeURIComponent("orca://pair?code=a-b_c.d~e") === "orca%3A%2F%2Fpair%3Fcode%3Da-b_c.d~e"
        assertEquals("orca%3A%2F%2Fpair%3Fcode%3Da-b_c.d~e", PairingLinks.encodeUriComponent("orca://pair?code=a-b_c.d~e"))
        assertEquals("%E4%BD%A0%20!'()*", PairingLinks.encodeUriComponent("你 !'()*"))
    }
}

class BridgeProtocolTest {
    private val now = 1_700_000_000_000L

    private fun snapshot(json: String): AgentSnapshot {
        val parsed = BridgeProtocol.parse(json, now)
        assertTrue("expected snapshot, got $parsed", parsed is BridgeMessage.Snapshot)
        return (parsed as BridgeMessage.Snapshot).snapshot
    }

    @Test
    fun activityVerdictIsAuthoritative() {
        val s = snapshot(
            """
            {"type":"orca-spatial/snapshot","v":1,"publishedAt":123,"worktrees":[
              {"worktreeId":"wt-1","repoId":"r1","displayName":"checkout-fix","branch":"fix/checkout","isArchived":false,
               "agents":[
                 {"paneKey":"p1","state":"working","displayName":"Claude","updatedAt":5,"stateStartedAt":1699999990000,
                  "activity":{"listed":true,"status":"permission","unread":false,"sortAt":99,"title":"Fix rounding","childOf":"p0"}},
                 {"paneKey":"p2","state":"done","activity":{"listed":false}},
                 {"paneKey":"p3","state":"done","interrupted":true,"taskTitle":"Old task","updatedAt":7}
               ]},
              {"worktreeId":"wt-2","displayName":"archived","isArchived":true,
               "agents":[{"paneKey":"p9","state":"working"}]}
            ]}
            """.trimIndent(),
        )
        assertEquals(SnapshotSource.LIVE, s.source)
        assertEquals(123L, s.publishedAt)
        assertEquals(listOf("p1", "p3"), s.agents.map { it.id })
        val p1 = s.agents[0]
        assertEquals(AgentStatus.PERMISSION, p1.status)
        assertEquals("Fix rounding", p1.title)
        assertEquals("checkout-fix", p1.workspace)
        assertEquals("wt-1", p1.worktreeId)
        assertEquals(99L, p1.sortAt)
        assertEquals("p0", p1.childOf)
        assertEquals("Orca's state clock is forwarded", 1_699_999_990_000L, p1.stateSince)
        val p3 = s.agents[1]
        assertEquals("missing state clock is unknown, not zero time", 0L, p3.stateSince)
        assertEquals(AgentStatus.INTERRUPTED, p3.status)
        assertEquals("Old task", p3.title)
        assertEquals(1, s.needsYouCount)
    }

    @Test
    fun legacyStatesMapLikeTheDesktop() {
        fun state(json: String) = BridgeProtocol.statusFromState(JSONObject(json))
        assertEquals(AgentStatus.WORKING, state("""{"state":"working"}"""))
        assertEquals(AgentStatus.MONITORING, state("""{"state":"working","workingMode":"monitoring"}"""))
        assertEquals(AgentStatus.BLOCKED, state("""{"state":"blocked"}"""))
        assertEquals(AgentStatus.WAITING, state("""{"state":"waiting"}"""))
        assertEquals(AgentStatus.DONE, state("""{"state":"done"}"""))
        assertEquals(AgentStatus.INTERRUPTED, state("""{"state":"done","interrupted":true}"""))
        assertEquals(AgentStatus.UNVERIFIABLE, state("""{"state":"sleeping"}"""))
    }

    @Test
    fun titleFallsBackThroughAvailableNames() {
        val s = snapshot(
            """{"type":"orca-spatial/snapshot","v":1,"worktrees":[{"worktreeId":"w","agents":[
               {"paneKey":"a","state":"working","agentType":"codex"},
               {"paneKey":"b","state":"working","conversationName":"  "},
               {"paneKey":"a","state":"done"}]}]}""",
        )
        assertEquals(listOf("Codex", "Agent"), s.agents.map { it.title })
        assertEquals("duplicate pane keys keep the first row", AgentStatus.WORKING, s.agents[0].status)
        assertEquals("missing publishedAt uses receive time", now, s.publishedAt)
    }

    @Test
    fun otherMessagesAndGarbage() {
        assertEquals(BridgeMessage.Hello, BridgeProtocol.parse("""{"type":"orca-spatial/hello","v":1}""", now))
        assertEquals(BridgeMessage.Failure("not paired"), BridgeProtocol.parse("""{"type":"orca-spatial/error","v":1,"message":"not paired"}""", now))
        assertEquals(null, BridgeProtocol.parse("""{"type":"orca-spatial/hello","v":2}""", now))
        assertEquals(null, BridgeProtocol.parse("""{"type":"other","v":1}""", now))
        assertEquals(null, BridgeProtocol.parse("not json", now))
        assertTrue(BridgeProtocol.parse("x".repeat(BridgeProtocol.MAX_MESSAGE_CHARS + 1), now) is BridgeMessage.Failure)
    }
}
