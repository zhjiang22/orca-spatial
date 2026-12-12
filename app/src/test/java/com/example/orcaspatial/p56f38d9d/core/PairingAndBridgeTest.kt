package com.example.orcaspatial.p56f38d9d.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    fun standardBase64OpensTheSameTabAsBase64Url() {
        val offer = """{"fixture":"???>>>","v":2,"endpoint":"ws://test-b:6791","scope":"runtime"}"""
        val standard = Base64.getEncoder().encodeToString(offer.toByteArray())
        assertTrue('+' in standard && '/' in standard && standard.endsWith('='))
        val expected = target(code(offer))
        assertEquals("http://test-b:6791", expected.origin)
        for (input in listOf(standard, "orca://pair?code=$standard", "orca://pair?code=${PairingLinks.encodeUriComponent(standard)}")) {
            assertEquals(expected, target(input))
            val raw = JSONObject().put("v", 1).put("type", "orca-spatial/add-host").put("pairingCode", input)
            assertEquals(BridgeMessage.AddHost(expected), BridgeProtocol.parse(raw.toString(), 0L))
        }
    }

    @Test
    fun wssEndpointWithPrefixMapsToHttpsPrefixPath() {
        val c = code("""{"v":2,"endpoint":"wss://box.example.com/orca/","deviceToken":"t","publicKeyB64":"k","scope":"runtime"}""")
        val t = target("orca://pair?code=$c")
        assertEquals("https://box.example.com/orca/web-index.html", t.homeUrl)
        assertEquals("https://box.example.com:443", t.origin)

        val httpOffer = code("""{"v":2,"endpoint":"http://192.168.1.8:6768","deviceToken":"t","publicKeyB64":"k","scope":"runtime"}""")
        val t2 = target("orca://pair?code=$httpOffer")
        assertEquals("http://192.168.1.8:6768/web-index.html", t2.homeUrl)
        assertEquals("http://192.168.1.8:6768", t2.origin)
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

    @Test
    fun afterPairingOnlyTheHomeUrlRemains() {
        val c = code(runtimeOffer)
        val linked = target("orca://pair?code=$c")
        val paired = linked.withoutPairing()
        assertEquals("http://192.168.1.5:6768/web-index.html", paired.loadUrl)
        assertEquals(linked.homeUrl, paired.homeUrl)
        assertEquals(linked.origin, paired.origin)
        assertFalse(paired.carriesPairing)
        assertFalse(paired.loadUrl.contains(c))
        // Pairing in the query (some copied links) is dropped too.
        val queried = target("http://10.0.2.2:6790/web-index.html?code=$c#pairing=x").withoutPairing()
        assertEquals("http://10.0.2.2:6790/web-index.html", queried.loadUrl)
        assertFalse(queried.carriesPairing)
    }

    @Test
    fun targetsWithoutPairingStayAsTheyAre() {
        val plain = target("192.168.1.5:6768")
        assertSame(plain, plain.withoutPairing())
        // A fragment that is not a pairing link (an Orca Web route) is not a credential.
        val routed = target("http://devbox:6768/web-index.html#/worktree/1")
        assertFalse(routed.carriesPairing)
        assertSame(routed, routed.withoutPairing())
        val paired = target("orca://pair?code=${code(runtimeOffer)}").withoutPairing()
        assertSame(paired, paired.withoutPairing())
    }

    @Test
    fun targetNeverPrintsTheLink() {
        val c = code(runtimeOffer)
        val text = target("orca://pair?code=$c").toString()
        assertFalse(text.contains(c))
        assertFalse(text.contains("#pairing"))
        assertTrue(text.contains("http://192.168.1.5:6768"))
    }

    @Test
    fun homeTargetAcceptsOnlyPlainHomeUrls() {
        val home = PairingLinks.homeTarget("http://10.0.2.2:6790/web-index.html")
        assertEquals("http://10.0.2.2:6790/web-index.html", home?.loadUrl)
        assertEquals("http://10.0.2.2:6790", home?.origin)
        assertEquals(false, home?.carriesPairing)
        assertEquals("https://box.example.com/orca/web-index.html", PairingLinks.homeTarget("https://box.example.com/orca/web-index.html")?.homeUrl)
        val c = code(runtimeOffer)
        listOf(
            "http://10.0.2.2:6790/web-index.html#pairing=orca%3A%2F%2Fpair%3Fcode%3D$c",
            "http://10.0.2.2:6790/web-index.html#/route",
            "http://10.0.2.2:6790/web-index.html?code=$c",
            "orca://pair?code=$c",
            c,
            "ws://10.0.2.2:6790",
            "192.168.1.5:6768",
            "javascript:alert(1)",
            "http://",
            "",
        ).forEach { assertNull(it, PairingLinks.homeTarget(it)) }
    }

    @Test
    fun carriesPairingSpotsEveryCredentialForm() {
        val c = code(runtimeOffer)
        assertTrue(PairingLinks.carriesPairing("http://10.0.2.2:6790/web-index.html#pairing=orca%3A%2F%2Fpair%3Fcode%3D$c"))
        assertTrue(PairingLinks.carriesPairing("http://10.0.2.2:6790/web-index.html?pairing=$c"))
        assertTrue(PairingLinks.carriesPairing("orca://pair?code=$c"))
        assertTrue(PairingLinks.carriesPairing(c))
        assertFalse(PairingLinks.carriesPairing("http://10.0.2.2:6790/web-index.html"))
        assertFalse(PairingLinks.carriesPairing("http://10.0.2.2:6790/web-index.html#/route"))
        assertFalse(PairingLinks.carriesPairing(""))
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
    fun outcomesTellFailedFromDoneWithoutAVerdict() {
        fun state(json: String) = BridgeProtocol.statusFromState(JSONObject(json))
        assertEquals(AgentStatus.FAILED, state("""{"state":"done","outcome":"failure"}"""))
        assertEquals(AgentStatus.FAILED, state("""{"state":"done","outcome":"interruption"}"""))
        assertEquals(AgentStatus.INTERRUPTED, state("""{"state":"done","outcome":"cancellation"}"""))
        assertEquals(AgentStatus.INTERRUPTED, state("""{"state":"done","outcome":"superseded"}"""))
        assertEquals(AgentStatus.UNCONFIRMED, state("""{"state":"done","outcome":"unconfirmed"}"""))
        assertEquals(AgentStatus.DONE, state("""{"state":"done","outcome":"success"}"""))
        assertEquals("a failed lead outranks workers keeping the row live", AgentStatus.FAILED, state("""{"state":"working","outcome":"failure"}"""))
        assertEquals(AgentStatus.FAILED, state("""{"state":"waiting","outcome":"interruption"}"""))
        assertEquals("a stop only shows once the row is done", AgentStatus.WORKING, state("""{"state":"working","outcome":"cancellation"}"""))
        assertEquals(AgentStatus.BLOCKED, state("""{"state":"blocked","outcome":"unconfirmed"}"""))
    }

    @Test
    fun withoutAVerdictMarksDecideUnreadAndCleared() {
        val s = snapshot(
            """{"type":"orca-spatial/snapshot","v":1,"worktrees":[{"worktreeId":"w","muted":true,"agents":[
               {"paneKey":"new","state":"done","stateStartedAt":2000,"readAt":1000},
               {"paneKey":"read","state":"done","stateStartedAt":2000,"readAt":2000},
               {"paneKey":"cleared","state":"done","stateStartedAt":2000,"clearedAt":2500},
               {"paneKey":"again","state":"waiting","stateStartedAt":3000,"clearedAt":2500},
               {"paneKey":"busy","state":"working","stateStartedAt":2000}]}]}""",
        )
        val byId = s.agents.associateBy { it.id }
        assertTrue("cleared and nothing new since: off the list", "cleared" !in byId)
        assertTrue("a newer state after a clear shows again", "again" in byId)
        assertTrue(byId.getValue("new").unread)
        assertFalse(byId.getValue("read").unread)
        assertTrue("a waiting state counts as unread too", byId.getValue("again").unread)
        assertFalse("a live turn is not unread", byId.getValue("busy").unread)
        assertTrue("finished turns can be cleared", byId.getValue("new").clearable)
        assertFalse(byId.getValue("busy").clearable)
        assertFalse(byId.getValue("again").clearable)
        assertTrue("the worktree mute applies to its agents", s.agents.all { it.muted })
    }

    @Test
    fun theVerdictsClearableFlagAndTruncationAreForwarded() {
        val s = snapshot(
            """{"type":"orca-spatial/snapshot","v":1,"totalCount":260,"truncated":true,"worktrees":[
               {"worktreeId":"w1","agents":[{"paneKey":"a","state":"done",
                 "activity":{"listed":true,"status":"done","unread":true,"clearable":true}}]},
               {"worktreeId":"w2","agents":[{"paneKey":"b","state":"done",
                 "activity":{"listed":true,"status":"done","unread":false}}]}]}""",
        )
        assertEquals("without returnedCount, the rows received", 258, s.unloadedWorktrees)
        val byId = s.agents.associateBy { it.id }
        assertTrue(byId.getValue("a").clearable)
        assertFalse("without the host's word, a verdict row is not clearable", byId.getValue("b").clearable)
        assertFalse(byId.getValue("a").muted)
        val complete = snapshot("""{"type":"orca-spatial/snapshot","v":1,"totalCount":2,"truncated":false,"worktrees":[]}""")
        assertEquals(0, complete.unloadedWorktrees)
    }

    @Test
    fun commandResultsCarryNoKeys() {
        assertEquals(
            BridgeMessage.Command("agentActivity.clear", ok = false, code = "agent_activity_not_clearable"),
            BridgeProtocol.parse("""{"type":"orca-spatial/command","v":1,"method":"agentActivity.clear","ok":false,"code":"agent_activity_not_clearable"}""", now),
        )
        assertEquals(
            BridgeMessage.Command("agentActivity.setRead", ok = true, code = null),
            BridgeProtocol.parse("""{"type":"orca-spatial/command","v":1,"method":"agentActivity.setRead","ok":true,"code":null}""", now),
        )
    }

    @Test
    fun otherMessagesAndGarbage() {
        assertEquals(BridgeMessage.Hello, BridgeProtocol.parse("""{"type":"orca-spatial/hello","v":1}""", now))
        assertEquals(BridgeMessage.Heartbeat, BridgeProtocol.parse("""{"type":"orca-spatial/heartbeat","v":1}""", now))
        assertEquals(null, BridgeProtocol.parse("""{"type":"orca-spatial/hello","v":2}""", now))
        assertEquals(null, BridgeProtocol.parse("""{"type":"other","v":1}""", now))
        assertEquals(null, BridgeProtocol.parse("not json", now))
        val tooLarge = BridgeProtocol.parse("x".repeat(BridgeProtocol.MAX_MESSAGE_CHARS + 1), now)
        assertEquals(BridgeMessage.Failure(BridgeProtocol.MESSAGE_TOO_LARGE, BridgeProtocol.MESSAGE_TOO_LARGE), tooLarge)
    }

    @Test
    fun errorsKeepOnlyAShortCode() {
        assertEquals(
            BridgeMessage.Failure("stalled", "stalled"),
            BridgeProtocol.parse("""{"type":"orca-spatial/error","v":1,"code":"stalled"}""", now),
        )
        val text = BridgeProtocol.parse(
            """{"type":"orca-spatial/error","v":1,"code":"Timed out at ~/work/repo","message":"tab-1:pane-1 failed"}""",
            now,
        )
        assertEquals("text is never kept, even where a code belongs", BridgeMessage.Failure("unknown", "unknown"), text)
        assertEquals(BridgeMessage.Failure("unknown", "unknown"), BridgeProtocol.parse("""{"type":"orca-spatial/error","v":1}""", now))
        assertEquals(
            "a command result keeps a code only when it is one",
            BridgeMessage.Command("agentActivity.clear", ok = false, code = null),
            BridgeProtocol.parse("""{"type":"orca-spatial/command","v":1,"method":"agentActivity.clear","ok":false,"code":"no: tab-1:pane-1"}""", now),
        )
    }

    @Test
    fun notLoadedWorkspacesCountFromTheRowsTheHostReturned() {
        // The bridge sends only worktrees with agents: 2 rows here, of the 500 the host returned.
        val truncated = snapshot(
            """{"type":"orca-spatial/snapshot","v":1,"totalCount":1000,"returnedCount":500,"truncated":true,"worktrees":[
               {"worktreeId":"w1","agents":[{"paneKey":"a","state":"working"}]},
               {"worktreeId":"w2","agents":[{"paneKey":"b","state":"waiting"}]}]}""",
        )
        assertEquals(500, truncated.unloadedWorktrees)
        assertEquals(listOf("a", "b"), truncated.agents.map { it.id })
        val complete = snapshot(
            """{"type":"orca-spatial/snapshot","v":1,"totalCount":1000,"returnedCount":1000,"truncated":false,"worktrees":[
               {"worktreeId":"w1","agents":[{"paneKey":"a","state":"working"}]}]}""",
        )
        assertEquals(0, complete.unloadedWorktrees)
    }

    @Test
    fun workspacesPastTheAgentCapCountAsNotLoaded() {
        fun rows(prefix: String, count: Int) = (1..count).joinToString(",") { """{"paneKey":"$prefix$it","state":"working"}""" }
        val json = """{"type":"orca-spatial/snapshot","v":1,"totalCount":5,"returnedCount":5,"truncated":false,"worktrees":[
            {"worktreeId":"w1","agents":[${rows("a", BridgeProtocol.MAX_AGENTS - 1)}]},
            {"worktreeId":"w2","agents":[${rows("b", 3)}]},
            {"worktreeId":"w3","agents":[${rows("c", 2)}]},
            {"worktreeId":"w4","isArchived":true,"agents":[${rows("d", 2)}]},
            {"worktreeId":"w5","agents":[]}]}"""
        val message = BridgeProtocol.parse(json, now) as BridgeMessage.Snapshot
        assertEquals(BridgeProtocol.MAX_AGENTS, message.snapshot.agents.size)
        assertEquals("the cap falls inside w2", "b1", message.snapshot.agents.last().id)
        assertEquals("w2 cut short and w3 left out; archived and empty ones do not count", 2, message.cappedWorktrees)
        assertEquals(2, message.snapshot.unloadedWorktrees)
        val alsoTruncated = json.replace(
            """"totalCount":5,"returnedCount":5,"truncated":false""",
            """"totalCount":300,"returnedCount":200,"truncated":true""",
        )
        assertEquals(102, (BridgeProtocol.parse(alsoTruncated, now) as BridgeMessage.Snapshot).snapshot.unloadedWorktrees)
        val small = BridgeProtocol.parse("""{"type":"orca-spatial/snapshot","v":1,"worktrees":[{"worktreeId":"w","agents":[{"paneKey":"a","state":"done"}]}]}""", now)
        assertEquals(0, (small as BridgeMessage.Snapshot).cappedWorktrees)
    }

    @Test
    fun addHostMessageParsesValidPairingAndNeverPrintsSecret() {
        val offer = """{"v":2,"endpoint":"ws://192.168.1.35:6768","deviceToken":"super-secret-token","publicKeyB64":"cGs=","scope":"runtime"}"""
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(offer.toByteArray(Charsets.UTF_8))
        val parsed = BridgeProtocol.parse(
            """{"type":"orca-spatial/add-host","v":1,"name":"  Linux Dev  ","pairingCode":"orca://pair?code=$code"}""",
            now,
        )
        assertTrue(parsed is BridgeMessage.AddHost)
        val addHost = parsed as BridgeMessage.AddHost
        assertEquals("http://192.168.1.35:6768", addHost.target.origin)
        assertEquals("http://192.168.1.35:6768/web-index.html", addHost.target.homeUrl)
        assertTrue(addHost.target.carriesPairing)
        assertEquals("Linux Dev", addHost.name)
        assertFalse("toString never prints token", addHost.toString().contains("super-secret-token"))
        assertFalse("toString never prints code", addHost.toString().contains(code))

        val mobileOffer = """{"v":2,"endpoint":"ws://192.168.1.35:6768","deviceToken":"tok","publicKeyB64":"cGs=","scope":"mobile"}"""
        val mobileCode = Base64.getUrlEncoder().withoutPadding().encodeToString(mobileOffer.toByteArray(Charsets.UTF_8))
        assertNull(BridgeProtocol.parse("""{"type":"orca-spatial/add-host","v":1,"pairingCode":"orca://pair?code=$mobileCode"}""", now))
        assertNull(BridgeProtocol.parse("""{"type":"orca-spatial/add-host","v":1,"pairingCode":"javascript:alert(1)"}""", now))
    }
}
