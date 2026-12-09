package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkHealthTest {
    /** Monotonic clock with an arbitrary origin. */
    private val t0 = 7_000_000L
    private val threshold = LinkHealth.STALE_AFTER_MILLIS
    private val live = LinkHealth.Verdict.Live
    private val stale = LinkHealth.Verdict.Stale

    @Test
    fun aBridgeThatKeepsReadingStaysLiveAndSilenceMakesItStale() {
        val health = LinkHealth()
        health.onAlive("a", t0)
        assertEquals(live, health.verdict("a", t0))
        assertEquals(live, health.verdict("a", t0 + threshold))
        assertEquals(stale, health.verdict("a", t0 + threshold + 1))
        health.onAlive("a", t0 + 5 * threshold) // a heartbeat after the silence
        assertEquals(live, health.verdict("a", t0 + 5 * threshold))
    }

    @Test
    fun anErrorDegradesTheLinkUntilTheNextGoodRead() {
        val health = LinkHealth()
        health.onAlive("a", t0)
        health.onFailure("a", "stalled")
        assertEquals(LinkHealth.Verdict.Failed("stalled"), health.verdict("a", t0 + 1))
        assertEquals("time alone does not end it", LinkHealth.Verdict.Failed("stalled"), health.verdict("a", t0 + 10 * threshold))
        health.onAlive("a", t0 + 10 * threshold) // the next good read (a heartbeat when nothing changed)
        assertEquals(live, health.verdict("a", t0 + 10 * threshold))
    }

    @Test
    fun aSourceNeverHeardFromHasNothingToVouchFor() {
        val health = LinkHealth()
        health.onFailure("new", "timeout")
        assertEquals(stale, health.verdict("new", t0))
        health.onAlive("new", t0)
        assertEquals("an error before its first read is not remembered", live, health.verdict("new", t0))
    }

    @Test
    fun sourcesAreJudgedSeparatelyAndForgottenWhenGone() {
        val health = LinkHealth()
        health.onAlive("a", t0)
        health.onAlive("b", t0 + 60_000)
        health.onAlive("c", t0 + 60_000)
        health.onFailure("c", "unauthorized")
        val later = t0 + threshold + 30_000
        assertEquals(stale, health.verdict("a", later))
        assertEquals(live, health.verdict("b", later))
        assertEquals(LinkHealth.Verdict.Failed("unauthorized"), health.verdict("c", later))
        health.retain(setOf("b"))
        assertEquals("a released source starts over", stale, health.verdict("a", t0))
        assertEquals(stale, health.verdict("c", t0))
        assertEquals(live, health.verdict("b", later))
    }

    @Test
    fun aThrottledHiddenPageIsNotMistakenForAStoppedOne() {
        // Chromium may wake a hidden page's timers once a minute, and a read may take up to the
        // bridge's 20 s timeout: an hour of that never looks stale, checked every second.
        val health = LinkHealth()
        val readMillis = longArrayOf(150, 20_000, 400, 19_500, 80, 20_000)
        var lastAlive = t0
        health.onAlive("a", lastAlive)
        for (minute in 1..60) {
            val answered = t0 + minute * 60_000L + readMillis[minute % readMillis.size]
            var now = lastAlive
            while (now < answered) {
                assertEquals("minute $minute, ${now - lastAlive} ms after the last read", live, health.verdict("a", now))
                now += 1_000
            }
            health.onAlive("a", answered)
            lastAlive = answered
        }
        // A bridge that stops altogether is stale once the threshold passes.
        assertEquals(live, health.verdict("a", lastAlive + threshold))
        assertEquals(stale, health.verdict("a", lastAlive + threshold + 1_000))
        assertTrue("room for a minute of throttling plus a 20 s read", threshold >= 90_000L)
    }
}
