package com.example.orcaspatial.p56f38d9d.core

/** What the hub knows about one Workbench window when it picks where something should show. */
data class WorkbenchWindowInfo(
    val id: String,
    val primary: Boolean,
    /** Shows Orca Web rather than the connect page. */
    val connected: Boolean,
    /** Origin (`scheme://host:port`) of the active Orca Web tab it shows, when known. */
    val origin: String?,
    /** Inside the user's field of view. */
    val sighted: Boolean,
    val focused: Boolean,
    /** Order of last focus: higher was focused more recently, -1 never. */
    val focusRank: Int,
    /** Every Orca origin currently open as a live tab in this window (including background tabs). */
    val openOrigins: Set<String> = origin?.let(::setOf) ?: emptySet(),
)

/**
 * Which Workbench window a reminder or an "open" request goes to. Several windows can be open at
 * once, possibly on different Orca servers, and a single window can hold multiple live host tabs.
 * Only a window holding the server an agent lives on can select its worktree.
 */
object WorkbenchRouting {
    /**
     * The window the user most likely looks at: focused and in view, then in view, then the most
     * recently focused, then the primary. On a tie the earlier window in [windows] wins.
     */
    fun preferred(windows: List<WorkbenchWindowInfo>): String? =
        windows.maxWithOrNull(
            compareBy<WorkbenchWindowInfo>({ it.focused && it.sighted }, { it.sighted }, { it.focusRank }, { it.primary }),
        )?.id

    /**
     * Where to select the worktree of an agent whose live status comes from the Orca Web at
     * [sourceOrigin]:
     * 1. Prefer a window currently showing [sourceOrigin] as its active tab: [fromWindow] when it
     *    does, else the [preferred] window among those that do.
     * 2. Otherwise fall back to a window that keeps [sourceOrigin] alive in a background tab
     *    ([WorkbenchWindowInfo.openOrigins]): [fromWindow] when it has that tab, else the
     *    [preferred] window among those that do (the window switches to that tab and focuses it).
     * 3. Null when no window has [sourceOrigin]. An unknown [sourceOrigin] accepts any connected
     *    window.
     */
    fun forSource(sourceOrigin: String?, fromWindow: String?, windows: List<WorkbenchWindowInfo>): String? {
        if (sourceOrigin == null) {
            val connected = windows.filter { it.connected }
            return connected.firstOrNull { it.id == fromWindow }?.id ?: preferred(connected)
        }
        val active = windows.filter { it.connected && it.origin == sourceOrigin }
        if (active.isNotEmpty()) {
            return active.firstOrNull { it.id == fromWindow }?.id ?: preferred(active)
        }
        val background = windows.filter { sourceOrigin in it.openOrigins }
        if (background.isNotEmpty()) {
            return background.firstOrNull { it.id == fromWindow }?.id ?: preferred(background)
        }
        return null
    }
}
