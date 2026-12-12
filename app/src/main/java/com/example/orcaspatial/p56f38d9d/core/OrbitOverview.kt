package com.example.orcaspatial.p56f38d9d.core

/** The same counts drive window chrome, the core, its spoken value and the request directory. */
data class OrbitOverview(
    val asking: Int,
    val snoozed: Int,
    val working: Int,
) {
    companion object {
        fun of(agents: List<AgentSummary>, snoozedIds: Set<String>): OrbitOverview {
            var asking = 0
            var later = 0
            var working = 0
            for (agent in agents) {
                when {
                    agent.status.needsYou -> if (agent.id in snoozedIds) later++ else asking++
                    agent.status == AgentStatus.WORKING || agent.status == AgentStatus.MONITORING -> working++
                }
            }
            return OrbitOverview(asking, later, working)
        }

        /** Oldest waiting first like the rail, followed by snoozed items and then other agents. */
        fun directory(snapshot: AgentSnapshot, attention: List<AttentionItem>): List<AgentSummary> {
            val remaining = snapshot.agents.associateByTo(LinkedHashMap()) { it.id }
            val rows = attention.mapNotNull { remaining.remove(it.agentId) }
            return rows + snapshot.copy(agents = remaining.values.toList()).ordered()
        }
    }
}
