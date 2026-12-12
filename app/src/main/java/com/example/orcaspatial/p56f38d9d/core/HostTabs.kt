package com.example.orcaspatial.p56f38d9d.core

/**
 * One open remote host session inside a Workbench window.
 *
 * Each tab keeps its own WebView and bridge alive while open, so switching hosts is instant and
 * every open host feeds [com.example.orcaspatial.p56f38d9d.data.AgentHub] simultaneously.
 * [connection] bumps only when the tab must load afresh (e.g. a new pairing link for the same
 * host); dropping the pairing link once paired leaves [connection] unchanged so the page stays.
 */
data class HostTab(
    val id: String,
    val target: WorkbenchTarget,
    val connection: Int = 1,
    val customName: String? = null,
    val reloadCount: Int = 0,
) {
    val origin: String get() = target.origin
    val homeUrl: String get() = target.homeUrl
    val label: String get() = customName?.trim()?.takeIf { it.isNotEmpty() } ?: HostIds.labelFor(homeUrl)
}

/** Immutable state of a Workbench window's open host tabs. */
data class HostTabState(
    val tabs: List<HostTab> = emptyList(),
    val activeId: String? = null,
) {
    val active: HostTab? get() = tabs.firstOrNull { it.id == activeId } ?: tabs.firstOrNull()
    val openOrigins: Set<String> get() = tabs.mapTo(LinkedHashSet()) { it.origin }
    val isEmpty: Boolean get() = tabs.isEmpty()
}

/** Result of trying to open or activate a remote host in a Workbench window. */
sealed interface OpenHostOutcome {
    data class Opened(val state: HostTabState, val tab: HostTab, val created: Boolean) : OpenHostOutcome
    /** Already at [HostTabs.MAX_TABS] distinct hosts; never silently evicts an existing host. */
    data object LimitReached : OpenHostOutcome
}

/**
 * Pure tab-list rules for managing multiple remote hosts in a single Workbench window.
 *
 * Adding a second remote host appends a new tab and keeps the first host alive instead of
 * replacing it. Re-opening an origin that is already open activates it in place (and bumps its
 * connection only when the new target carries a fresh pairing link or a different home path).
 */
object HostTabs {
    /** Cap on simultaneous live WebViews per Workbench window to bound headset memory. */
    const val MAX_TABS = 8

    /** null means pre-tabs storage; an explicit empty session must stay disconnected. */
    fun restore(
        saved: List<Pair<WorkbenchTarget, String?>>?,
        activeHomeUrl: String?,
        legacyLast: Pair<WorkbenchTarget, String?>?,
    ): HostTabState = initial(saved ?: listOfNotNull(legacyLast), activeHomeUrl)

    fun initial(targets: List<Pair<WorkbenchTarget, String?>>, activeHomeUrl: String? = null): HostTabState {
        val unique = LinkedHashMap<String, HostTab>()
        targets.forEachIndexed { index, (target, name) ->
            if (unique.size >= MAX_TABS) return@forEachIndexed
            if (target.origin !in unique) {
                unique[target.origin] = HostTab(
                    id = "host-${index + 1}",
                    target = target,
                    connection = 1,
                    customName = cleanName(name),
                )
            }
        }
        val list = unique.values.toList()
        val active = activeHomeUrl?.let { url -> list.firstOrNull { it.homeUrl == url }?.id } ?: list.firstOrNull()?.id
        return HostTabState(tabs = list, activeId = active)
    }

    /**
     * Opens [target] alongside existing hosts, or activates its existing tab if [target.origin]
     * is already open. Never silently replaces a different host.
     */
    fun openOrActivate(
        state: HostTabState,
        target: WorkbenchTarget,
        customName: String? = null,
        nextId: () -> String,
    ): OpenHostOutcome {
        val cleaned = cleanName(customName)
        val existing = state.tabs.firstOrNull { it.origin == target.origin }
        if (existing != null) {
            val needsReload = target.carriesPairing || target.homeUrl != existing.homeUrl
            val updated = existing.copy(
                target = if (needsReload) target else existing.target,
                connection = if (needsReload) existing.connection + 1 else existing.connection,
                customName = cleaned ?: existing.customName,
            )
            val tabs = state.tabs.map { if (it.id == existing.id) updated else it }
            return OpenHostOutcome.Opened(HostTabState(tabs, activeId = updated.id), updated, created = false)
        }
        if (state.tabs.size >= MAX_TABS) return OpenHostOutcome.LimitReached
        val added = HostTab(id = nextId(), target = target, connection = 1, customName = cleaned)
        return OpenHostOutcome.Opened(HostTabState(state.tabs + added, activeId = added.id), added, created = true)
    }

    /** Drops the one-time pairing credential once Orca Web has paired, without bumping [HostTab.connection]. */
    fun onPaired(state: HostTabState, tabId: String, pairedConnection: Int): HostTabState {
        val tabs = state.tabs.map { tab ->
            if (tab.id == tabId && tab.connection == pairedConnection) {
                tab.copy(target = tab.target.withoutPairing())
            } else {
                tab
            }
        }
        return state.copy(tabs = tabs)
    }

    /** Activates [tabId] if present. */
    fun activate(state: HostTabState, tabId: String): HostTabState =
        if (state.tabs.any { it.id == tabId }) state.copy(activeId = tabId) else state

    /** Activates the tab for [origin], if one is open in this window. */
    fun activateOrigin(state: HostTabState, origin: String): HostTabState {
        val match = state.tabs.firstOrNull { it.origin == origin } ?: return state
        return state.copy(activeId = match.id)
    }

    /** Requests a reload on the active tab only, leaving background hosts untouched. */
    fun reloadActive(state: HostTabState): HostTabState {
        val active = state.active ?: return state
        val tabs = state.tabs.map { if (it.id == active.id) it.copy(reloadCount = it.reloadCount + 1) else it }
        return state.copy(tabs = tabs)
    }

    /** Closes [tabId] and falls back to a neighbouring open tab, or null when no tabs remain. */
    fun close(state: HostTabState, tabId: String): HostTabState {
        val index = state.tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return state
        val remaining = state.tabs.filterNot { it.id == tabId }
        val nextActive = when {
            remaining.isEmpty() -> null
            state.activeId != tabId -> state.activeId
            else -> remaining[index.coerceAtMost(remaining.lastIndex)].id
        }
        return HostTabState(tabs = remaining, activeId = nextActive)
    }

    /** Updates the display name of any open tab matching [origin]. */
    fun renameOrigin(state: HostTabState, origin: String, name: String?): HostTabState {
        val cleaned = cleanName(name)
        val tabs = state.tabs.map { tab ->
            if (tab.origin == origin) tab.copy(customName = cleaned) else tab
        }
        return state.copy(tabs = tabs)
    }

    private fun cleanName(name: String?): String? = name?.trim()?.take(80)?.takeIf { it.isNotEmpty() }
}
