package com.example.orcaspatial.p56f38d9d.core

import com.example.orcaspatial.p56f38d9d.core.LinkStatus.Link
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkStatusTest {
    /** Agents the live source sent: what "N agents live" counts. */
    private val agents = 5

    private fun of(source: SnapshotSource, link: Link, needsYou: Int) = LinkStatus.of(source, link, needsYou, liveAgents = agents)

    @Test
    fun liveDataIsLiveOnlyWhileTheLinkVouchesForIt() {
        assertEquals(LinkStatus.Live(needsYou = 0, agents = agents), of(SnapshotSource.LIVE, Link.LIVE, 0))
        assertEquals(LinkStatus.Live(needsYou = 2, agents = agents), of(SnapshotSource.LIVE, Link.LIVE, 2))
        // A bridge error or silence (LinkHealth), a page that started over and has not read yet, or
        // no link at all: the last snapshot may be out of date. Its count is kept, whoever is asking.
        for (link in listOf(Link.DEGRADED, Link.AWAITING_PAIRING, Link.OFFLINE)) {
            assertEquals("$link, nobody asking", LinkStatus.Unavailable(0), of(SnapshotSource.LIVE, link, 0))
            assertEquals("$link, two asking", LinkStatus.Unavailable(2), of(SnapshotSource.LIVE, link, 2))
        }
    }

    @Test
    fun sampleAgentsAreLabelledAsSamplesWhateverTheLinkDoes() {
        for (link in Link.entries) {
            assertEquals("$link, nobody asking", LinkStatus.Sample(0), of(SnapshotSource.DEMO, link, 0))
            assertEquals("$link, two asking", LinkStatus.Sample(2), of(SnapshotSource.DEMO, link, 2))
        }
    }

    @Test
    fun withNothingOnShowTheLinkIsNamedAndNeverCalledLive() {
        // Nothing on show has nobody asking; a count given anyway is not shown.
        for (needsYou in listOf(0, 2)) {
            assertEquals(LinkStatus.Offline, of(SnapshotSource.NONE, Link.OFFLINE, needsYou))
            assertEquals(LinkStatus.AwaitingPairing, of(SnapshotSource.NONE, Link.AWAITING_PAIRING, needsYou))
            assertEquals("the bridge failed before its first snapshot", LinkStatus.Unavailable(0), of(SnapshotSource.NONE, Link.DEGRADED, needsYou))
            assertEquals("a live link with nothing on show yet", LinkStatus.AwaitingPairing, of(SnapshotSource.NONE, Link.LIVE, needsYou))
        }
    }

    @Test
    fun onlyLiveDataOnALiveLinkIsEverShownAsLive() {
        for (source in SnapshotSource.entries) {
            for (link in Link.entries) {
                for (needsYou in listOf(0, 3)) {
                    val status = of(source, link, needsYou)
                    val live = source == SnapshotSource.LIVE && link == Link.LIVE
                    assertEquals("$source x $link x $needsYou asking", live, status is LinkStatus.Live)
                    val shownCount = if (source == SnapshotSource.NONE) 0 else needsYou
                    assertEquals("$source x $link x $needsYou asking: count on show", shownCount, status.needsYou)
                }
            }
        }
    }

    @Test
    fun aStalledLinkStopsLookingLiveKeepsItsCountAndRecovers() {
        // The acceptance run: one agent waits for permission, then the runtime freezes and the
        // bridge reports `stalled`; on its next good read the link is live again.
        val live = LinkStatus.of(SnapshotSource.LIVE, Link.LIVE, needsYou = 1, liveAgents = 1)
        assertEquals(LinkStatus.Live(needsYou = 1, agents = 1), live)
        val stalled = LinkStatus.of(SnapshotSource.LIVE, Link.DEGRADED, needsYou = 1, liveAgents = 0)
        assertEquals(LinkStatus.Unavailable(needsYou = 1), stalled)
        assertEquals("live again", live, LinkStatus.of(SnapshotSource.LIVE, Link.LIVE, needsYou = 1, liveAgents = 1))
    }
}
