package com.example.orcaspatial.p56f38d9d.core

/**
 * Whether each Workbench bridge still vouches for the status it last sent.
 *
 * A bridge proves it is alive after every successful read: a snapshot when something changed, a
 * heartbeat when nothing did. An error leaves its link failed until its next successful read.
 * Silence longer than [staleAfterMillis] makes it stale, because its last snapshot may no longer
 * be true: the page froze, its timers stopped, or a request vanished without an answer.
 *
 * Sources are Workbench WebViews (AgentHub's source ids). The caller supplies a monotonic clock in
 * milliseconds; these rules keep no clock of their own.
 */
class LinkHealth(private val staleAfterMillis: Long = STALE_AFTER_MILLIS) {

    /** How the link through one bridge is doing. */
    sealed interface Verdict {
        /** It read successfully, recently enough. */
        data object Live : Verdict

        /** Its last read failed; [code] is the bridge's error code. */
        data class Failed(val code: String) : Verdict

        /** Nothing from it for longer than the threshold (or nothing yet). */
        data object Stale : Verdict
    }

    private class Source(var aliveAt: Long, var failure: String? = null)

    private val sources = HashMap<String, Source>()

    /** [source] read status successfully at [now]: a snapshot, or a heartbeat. */
    fun onAlive(source: String, now: Long) {
        val state = sources.getOrPut(source) { Source(now) }
        state.aliveAt = now
        state.failure = null
    }

    /** [source] could not read status. A source never heard from has nothing to vouch for. */
    fun onFailure(source: String, code: String) {
        sources[source]?.failure = code
    }

    fun verdict(source: String, now: Long): Verdict {
        val state = sources[source] ?: return Verdict.Stale
        state.failure?.let { return Verdict.Failed(it) }
        return if (now - state.aliveAt > staleAfterMillis) Verdict.Stale else Verdict.Live
    }

    fun lastAlive(source: String): Long = sources[source]?.aliveAt ?: Long.MIN_VALUE

    /** Forgets every source not in [current] (Workbenches closed or released). */
    fun retain(current: Set<String>) {
        sources.keys.retainAll(current)
    }

    companion object {
        /**
         * Silence after which a live link counts as stale: 90 s.
         *
         * A healthy bridge reads every 8 s, or sooner on Orca's change events. Chromium may
         * throttle the timers of a hidden page to one wake-up a minute (intensive wake-up
         * throttling: chained timers of a page hidden for 5 minutes), so the bridge's next poll
         * can start up to 60 s after the last one and take up to its 20 s read timeout to answer:
         * up to 80 s between proofs of life with nothing wrong. 90 s stays clear of that, and
         * still bounds how long a silent page can pass old status off as live.
         */
        const val STALE_AFTER_MILLIS = 90_000L

        /** Degraded-link message for a stale link (failed links carry the bridge's error code). */
        const val STALE = "stale"
        /** A backup has not yet confirmed the snapshot retained from its predecessor. */
        const val VERIFYING = "awaiting_snapshot"
    }
}
