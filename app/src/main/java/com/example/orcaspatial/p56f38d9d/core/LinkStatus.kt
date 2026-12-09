package com.example.orcaspatial.p56f38d9d.core

/**
 * What the headset chrome says about the agent status on show. The Workbench toolbar's status
 * text and the Agent Orbit toolbar's badge both follow this one rule, so neither can present a
 * snapshot the link no longer vouches for as live.
 *
 * Live status counts as live only while the link vouches for it ([Link.LIVE]). Otherwise it is
 * the last status the bridge sent and may be out of date: the chrome says the status is
 * unavailable and keeps the last known "needs you" count. Sample agents are labelled as samples
 * whatever the link does, because they were never live news. With nothing on show, the chrome
 * names the link's state and never says live.
 *
 * The UI maps the result to text and colour, and adds no rules of its own.
 */
sealed interface LinkStatus {
    /** Agents asking for the user in what is on show: the last known count if it may be out of date. */
    val needsYou: Int get() = 0

    /** Sample agents are on show (preview mode). */
    data class Sample(override val needsYou: Int) : LinkStatus

    /** Live status the link vouches for. [agents]: how many agents the live source sent. */
    data class Live(override val needsYou: Int, val agents: Int) : LinkStatus

    /**
     * Status unavailable for now: the link does not vouch for what is on show (its bridge reported
     * an error, went silent, or its page started over), so it may be out of date. [needsYou] is
     * the last known count, 0 when nothing is on show.
     */
    data class Unavailable(override val needsYou: Int) : LinkStatus

    /** Nothing on show yet: Orca Web is open, but its link has not delivered status. */
    data object AwaitingPairing : LinkStatus

    /** Nothing on show: no Workbench shows Orca Web. */
    data object Offline : LinkStatus

    /** The live link's state without its details; the UI converts AgentHub's link state to it. */
    enum class Link {
        /** No Workbench shows Orca Web. */
        OFFLINE,

        /** Orca Web is open, and its bridge has not delivered status yet. */
        AWAITING_PAIRING,

        /** The owning bridge reads successfully, recently enough ([LinkHealth]). */
        LIVE,

        /** The owning bridge reported an error or has been silent too long ([LinkHealth]). */
        DEGRADED,
    }

    companion object {
        /**
         * What to show for a snapshot from [source] with [needsYou] agents asking for the user,
         * while the link is [link]. [liveAgents]: how many agents the live source sent, shown
         * while nobody is asking.
         */
        fun of(source: SnapshotSource, link: Link, needsYou: Int, liveAgents: Int): LinkStatus = when (source) {
            SnapshotSource.DEMO -> Sample(needsYou)
            SnapshotSource.LIVE -> if (link == Link.LIVE) Live(needsYou, liveAgents) else Unavailable(needsYou)
            SnapshotSource.NONE -> when (link) {
                Link.OFFLINE -> Offline
                Link.DEGRADED -> Unavailable(0)
                // Never "live" with nothing on show: Orca Web is open, and status has yet to arrive.
                Link.AWAITING_PAIRING, Link.LIVE -> AwaitingPairing
            }
        }
    }
}
