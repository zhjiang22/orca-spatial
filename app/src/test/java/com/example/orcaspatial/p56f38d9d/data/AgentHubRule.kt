package com.example.orcaspatial.p56f38d9d.data

import com.example.orcaspatial.p56f38d9d.core.AgentStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * Runs [AgentHub] on the JVM: a fresh hub for every test, on virtual time, with its log captured.
 * Every test that touches AgentHub uses it: `@get:Rule val hub = AgentHubRule()`.
 *
 * - Time stands still until the test calls [advance]. Both of the hub's clocks and all of its
 *   timers (the 1 s clock, the sample feed, the clear timer) follow the virtual time.
 * - The dispatcher runs coroutines eagerly, as `Dispatchers.Main.immediate` does on the app's main
 *   thread: a hub call returns once everything it started has run up to its first delay, and what
 *   a flow emits reaches [record]ed lists at once.
 * - AgentHub is an object. Its initializer runs once per JVM, on [HubEnvironment.device], and starts
 *   the 1 s clock on `Dispatchers.Main`, which the JVM lacks. So Main points at the test dispatcher
 *   before the hub is touched; [AgentHub.resetForTest] then cancels that clock and starts afresh.
 * - A hub coroutine that throws fails the test (on the device it would crash the app).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentHubRule : TestRule {
    val scheduler = TestCoroutineScheduler()
    private val dispatcher = UnconfinedTestDispatcher(scheduler)
    /** Collectors started by [record]; cancelled when the test ends. */
    private val collectors = CoroutineScope(SupervisorJob() + dispatcher)

    /** Every line the hub logged, as `I/tag: message` or `W/tag: message`. */
    val log = mutableListOf<String>()

    /** How far the user (or the network) has set the wall clock off; see [shiftWallClock]. */
    private var wallShift = 0L

    /** The hub's wall clock now. Its monotonic clock reads milliseconds since the test started. */
    val wallNow: Long get() = EPOCH + scheduler.currentTime + wallShift

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val thread = Thread.currentThread()
            val previousHandler = thread.uncaughtExceptionHandler
            val uncaught = mutableListOf<Throwable>()
            thread.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error -> uncaught += error }
            Dispatchers.setMain(dispatcher)
            try {
                reset()
                base.evaluate()
            } finally {
                collectors.cancel()
                Dispatchers.resetMain()
                thread.uncaughtExceptionHandler = previousHandler
            }
            uncaught.firstOrNull()?.let { throw AssertionError("A hub coroutine failed", it) }
        }
    }

    /** The hub as a new process has it (every test starts with this). */
    fun reset() {
        AgentHub.resetForTest(
            HubEnvironment(
                monotonicMillis = { scheduler.currentTime },
                wallMillis = { wallNow },
                log = object : HubLog {
                    override fun i(tag: String, message: String) {
                        log += "I/$tag: $message"
                    }

                    override fun w(tag: String, message: String) {
                        log += "W/$tag: $message"
                    }
                },
                dispatcher = dispatcher,
            ),
        )
    }

    /** Moves virtual time forward by [millis], running every timer due up to and including the new time. */
    fun advance(millis: Long) {
        scheduler.advanceTimeBy(millis)
        scheduler.runCurrent()
    }

    /** Sets the wall clock [millis] forward (or back), as a clock change would; the monotonic clock goes on. */
    fun shiftWallClock(millis: Long) {
        wallShift += millis
    }

    /** What [flow] emits from now until the test ends, in order. The test may clear it. */
    fun <T> record(flow: Flow<T>): MutableList<T> {
        val seen = mutableListOf<T>()
        collectors.launch { flow.collect { seen += it } }
        return seen
    }

    companion object {
        /**
         * Wall-clock time when each test starts: 2025-12-01T12:34:56.789Z. Neither a whole second
         * nor a whole number of the sample script's 90 s loops, so a clock mixed up shows.
         */
        const val EPOCH = 1_764_592_496_789L
    }
}

/** One agent row as the bridge forwards it, with the desktop Agents-list verdict (`activity`). */
data class Row(
    val paneKey: String,
    val status: AgentStatus,
    val title: String = "Agent $paneKey",
    val worktreeId: String? = "wt-$paneKey",
    val unread: Boolean = false,
    val clearable: Boolean = false,
    /** Orca's `stateStartedAt`: when the agent entered its status, on the host's clock. */
    val stateSince: Long = AgentHubRule.EPOCH - 60_000L,
    /** Its worktree's notifications are muted in Orca (a worktree setting: its rows must agree). */
    val muted: Boolean = false,
    /** Optional coordinator pane key on this host. */
    val childOf: String? = null,
)

/** Messages `orca-bridge.js` posts, in the wire format `BridgeProtocol` parses. */
object Bridge {
    const val HELLO = """{"type":"orca-spatial/hello","v":1}"""
    const val HEARTBEAT = """{"type":"orca-spatial/heartbeat","v":1}"""

    fun error(code: String): String = message("error").put("code", code).toString()

    fun commandResult(method: String, ok: Boolean, code: String? = null, receipt: Long? = null): String =
        message("command").put("method", method).put("ok", ok).apply {
            if (code != null) put("code", code)
            if (receipt != null) put("receipt", receipt)
        }.toString()

    /** A snapshot listing [rows], grouped into their worktrees in order of first appearance. */
    fun snapshot(vararg rows: Row): String {
        val worktrees = JSONArray()
        rows.groupBy { it.worktreeId }.forEach { (worktreeId, inWorktree) ->
            val agents = JSONArray()
            inWorktree.forEach { row ->
                agents.put(
                    JSONObject()
                        .put("paneKey", row.paneKey)
                        .put("state", legacyState(row.status))
                        .put("stateStartedAt", row.stateSince)
                        .put(
                            "activity",
                            JSONObject()
                                .put("listed", true)
                                .put("status", row.status.wire)
                                .put("title", row.title)
                                .put("unread", row.unread)
                                .put("clearable", row.clearable)
                                .apply { if (row.childOf != null) put("childOf", row.childOf) },
                        ),
                )
            }
            val worktree = JSONObject().put("displayName", "workspace").put("agents", agents)
            if (worktreeId != null) worktree.put("worktreeId", worktreeId)
            if (inWorktree.any { it.muted }) worktree.put("muted", true)
            worktrees.put(worktree)
        }
        return message("snapshot").put("worktrees", worktrees).toString()
    }

    private fun message(type: String): JSONObject = JSONObject().put("type", "orca-spatial/$type").put("v", 1)

    /** Orca's raw row state; the verdict above decides, this only keeps the row plausible. */
    private fun legacyState(status: AgentStatus): String = when {
        status.needsYou -> "waiting"
        status == AgentStatus.WORKING || status == AgentStatus.MONITORING -> "working"
        else -> "done"
    }
}
