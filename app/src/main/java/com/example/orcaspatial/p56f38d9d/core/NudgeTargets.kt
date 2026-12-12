package com.example.orcaspatial.p56f38d9d.core

/** Resolve only an unhandled request from the exact batch and waiting round in the reminder. */
object NudgeTargets {
    fun resolve(nudge: AttentionAction.Nudge, current: List<AttentionItem>): AttentionItem? {
        fun eligible(item: AttentionItem): Boolean =
            nudge.requests[item.agentId] == item.since && item.status.needsYou &&
                !item.acknowledged && !item.muted && !item.snoozed
        return current.firstOrNull { it.agentId == nudge.agentId && eligible(it) }
            ?: current.firstOrNull(::eligible)
    }
}
