package com.example.orcaspatial.p56f38d9d.data

import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * What [AgentHub] takes from the platform: two clocks, a log and the dispatcher its timers run on.
 * The app always runs on [device], which is exactly what the hub used to call directly. JVM unit
 * tests have no Android clock, log or main looper; they pass their own to [AgentHub.resetForTest].
 */
internal class HubEnvironment @VisibleForTesting constructor(
    /** Monotonic milliseconds: link health, undo windows and the position in the sample script. */
    val monotonicMillis: () -> Long,
    /** Epoch milliseconds: the attention ladder, snoozes and the times of bridge snapshots. */
    val wallMillis: () -> Long,
    val log: HubLog,
    /** Runs the hub's timers. The hub is confined to one thread, so this must run on that thread. */
    val dispatcher: CoroutineDispatcher,
) {
    companion object {
        /** The headset: SystemClock, System.currentTimeMillis, android.util.Log and the main thread. */
        fun device(): HubEnvironment = HubEnvironment(
            monotonicMillis = SystemClock::elapsedRealtime,
            wallMillis = System::currentTimeMillis,
            log = AndroidLog,
            dispatcher = Dispatchers.Main.immediate,
        )
    }
}

/** Where the hub's log lines go. They carry kinds, counts and results, never titles or ids. */
internal interface HubLog {
    fun i(tag: String, message: String)
    fun w(tag: String, message: String)
}

private object AndroidLog : HubLog {
    override fun i(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun w(tag: String, message: String) {
        Log.w(tag, message)
    }
}
