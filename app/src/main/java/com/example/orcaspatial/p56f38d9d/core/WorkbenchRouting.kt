package com.example.orcaspatial.p56f38d9d.core

/** What the hub knows about one Workbench window when it picks where something should show. */
data class WorkbenchWindowInfo(
    val id: String,
    val primary: Boolean,
    /** Shows Orca Web rather than the connect page. */
    val connected: Boolean,
    /** Origin (`scheme://host:port`) of the Orca Web it shows, when known. */
    val origin: String?,
    /** Inside the user's field of view. */
    val sighted: Boolean,
    val focused: Boolean,
    /** Order of last focus: higher was focused more recently, -1 never. */
    val focusRank: Int,
)

/**
 * Which Workbench window a reminder or an "open" request goes to. Several windows can be open at
 * once, possibly on different Orca servers, and only a window showing the server an agent lives
 * on can select its worktree.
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
     * [sourceOrigin]: [fromWindow] (where the user asked) when it shows that server, else the
     * [preferred] window among those that do. Null when no window shows it: a window on another
     * server would only fail to find the worktree. An unknown [sourceOrigin] accepts any window
     * showing Orca Web.
     */
    fun forSource(sourceOrigin: String?, fromWindow: String?, windows: List<WorkbenchWindowInfo>): String? {
        val candidates = windows.filter { it.connected && (sourceOrigin == null || it.origin == sourceOrigin) }
        return candidates.firstOrNull { it.id == fromWindow }?.id ?: preferred(candidates)
    }
}
