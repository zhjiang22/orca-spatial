package com.example.orcaspatial.p56f38d9d.core

/** Identity of a turn; cosmetic snapshot updates must not invalidate a held gesture. */
data class OrbitTurn(val id: String, val host: String?, val pane: String, val worktree: String?, val status: AgentStatus, val since: Long) {
    companion object {
        fun of(agent: AgentSummary) = OrbitTurn(agent.id, agent.hostOrigin, agent.paneKey, agent.worktreeId, agent.status, agent.stateSince)
    }
}

/** Frozen at pickup, including capabilities used by velocity-based flings. */
class OrbitDragIntent(agent: AgentSummary, private val snooze: Boolean, private val clear: Boolean, private val open: Boolean) {
    private val turn = OrbitTurn.of(agent)
    fun valid(agent: AgentSummary?, canSnooze: Boolean, canClear: Boolean, canOpen: Boolean): Boolean =
        agent != null && turn == OrbitTurn.of(agent) && snooze == canSnooze && clear == canClear && open == canOpen

    fun decide(distance: Float, speed: Float, moved: Float): DropAction =
        DropRules.decide(distance, speed, moved, snooze, clear)
}

/** View-relative horizontal movement, with yaw in degrees. */
object OrbitRotation {
    fun horizontal(x: Float, z: Float, yaw: Float): Float {
        val angle = Math.toRadians(yaw.toDouble())
        return (x * kotlin.math.cos(angle) - z * kotlin.math.sin(angle)).toFloat()
    }
    fun releaseVelocity(velocity: Float, idleMillis: Long, cancelled: Boolean = false): Float =
        if (cancelled) 0f else velocity * DropRules.releaseWeight(idleMillis)
}

/** Process-local opaque names. Only the built-in sample IDs have a stable public spelling. */
object OrbitPublicIds {
    private val key = javax.crypto.spec.SecretKeySpec(
        ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }, "HmacSHA256",
    )
    // Mac.doFinal resets the keyed state. Never retain an agent ID or share a Mac between threads.
    private val mac = ThreadLocal.withInitial { javax.crypto.Mac.getInstance("HmacSHA256").apply { init(key) } }
    private val demos = setOf("checkout-fix", "auth-refactor", "docs-sweep", "flaky-tests", "perf-audit", "coordinator", "i18n", "lint")
    fun forAgent(id: String): String {
        if (id.startsWith("demo:") && id.removePrefix("demo:") in demos) return "demo_" + id.removePrefix("demo:")
        // Full keyed SHA-256: stable for this process, without retaining any source IDs.
        val digest = mac.get()!!.doFinal(id.toByteArray(Charsets.UTF_8))
        // Avoid constructing a Formatter for every byte on the composition thread.
        val hex = "0123456789abcdef"
        return buildString(5 + digest.size * 2) {
            append("live_")
            for (byte in digest) {
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 15])
            }
        }
    }
}

/** Delivery buffer for already approved sounds, not a reminder scheduler. */
class OrbitChimeBuffer {
    data class Cue(
        val cue: AttentionCue,
        val agentId: String?,
        val volume: Float,
        val at: Double,
        val turns: Map<String, OrbitTurn>,
    )
    private val pending = mutableListOf<Cue>()
    val hasPending: Boolean get() = pending.isNotEmpty()
    fun clear() = pending.clear()

    /** [agents] is the authoritative snapshot at receipt, never the scene's previous snapshot. */
    fun offer(cue: AttentionCue, agentId: String?, volume: Float, now: Double, agents: Collection<AgentSummary>, members: Set<String>) {
        val targets = agents.filter { it.id in members && (agentId == null || it.id == agentId) && matches(cue, it) && !it.muted }
        pending.removeAll { it.agentId == agentId && it.cue == cue }
        if (targets.isEmpty()) return
        pending += Cue(cue, agentId, volume, now, targets.associate { it.id to OrbitTurn.of(it) })
    }

    /** Both [agents] and [suppressed] must be read from the current authority, independent of rendering. */
    fun drain(now: Double, quiet: Boolean, agents: Collection<AgentSummary>, suppressed: Set<String>, ready: (Cue) -> Boolean): List<Cue> {
        if (quiet) { clear(); return emptyList() }
        val result = mutableListOf<Cue>()
        val byId = agents.associateBy { it.id }
        val iterator = pending.listIterator()
        while (iterator.hasNext()) {
            val cue = iterator.next()
            if (now - cue.at > 3.0) { iterator.remove(); continue }
            val matched = cue.turns.filter { (id, turn) -> byId[id]?.let { OrbitTurn.of(it) == turn } == true }
            val valid = matched.filter { (id, _) -> byId.getValue(id).let { matches(cue.cue, it) && !it.muted && id !in suppressed } }
            // Never adopt newly waiting agents into a merged cue. Once the authority confirms removal,
            // mute or acknowledgement, that target cannot come back into this delivery.
            if (valid.isEmpty()) { iterator.remove(); continue }
            val deliverable = cue.copy(turns = valid)
            if (ready(deliverable)) {
                result += deliverable
                iterator.remove()
            } else {
                iterator.set(deliverable)
            }
        }
        return result
    }

    /** Hidden agents use the core, so a hidden ID alone is not a ready emitter. */
    fun hasEmitter(agentId: String?, orbExists: Boolean, hidden: Boolean, coreExists: Boolean): Boolean =
        if (agentId == null) coreExists else orbExists || (hidden && coreExists)

    private fun matches(cue: AttentionCue, agent: AgentSummary) = when (cue) {
        AttentionCue.NEEDS_YOU -> agent.status.needsYou
        AttentionCue.FAILED -> agent.status == AgentStatus.FAILED
        AttentionCue.FINISHED -> agent.status in setOf(AgentStatus.DONE, AgentStatus.INTERRUPTED, AgentStatus.UNCONFIRMED)
    }
}
