package com.example.orcaspatial.p56f38d9d.core

import java.net.URI

/** What the Workbench WebView should do with a top-level navigation. */
enum class NavigationDecision {
    /** Stay inside the Workbench (the paired Orca origin, or the shell's own origin). */
    IN_APP,
    /** Hand off to the system (PICO Browser for web links, mail/tel handlers). */
    EXTERNAL,
    /** Never load: schemes that could escape the sandbox or run script in our origin. */
    BLOCK,
}

/** What the Workbench does with a download the page started. */
enum class DownloadDecision {
    /** A web download (http/https): the system browser fetches and saves it. */
    SYSTEM,
    /** Made inside the page (`blob:` or `data:`, such as an export): this version cannot save it, so it says so. */
    UNSUPPORTED,
    /** Anything else (`javascript:`, `file:`, `intent:`, malformed): never handed to another app. */
    BLOCK,
}

/**
 * Navigation rules for Orca Web inside the headset.
 *
 * Orca Web is a single-page app; real top-level navigations are either the app reloading
 * itself (same origin) or a user following a link (GitHub PR, docs, a dev server preview).
 * Links leave the Workbench so a page can never take over the paired session's origin.
 */
object NavigationPolicy {
    private val externalSchemes = setOf("mailto", "tel", "sms")
    private val blockedSchemes = setOf("javascript", "file", "content", "intent", "data", "blob", "chrome", "about")
    private val schemePrefix = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")

    fun decide(url: String, inAppOrigins: Set<String>): NavigationDecision {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return NavigationDecision.BLOCK
        val scheme = uri.scheme?.lowercase() ?: return NavigationDecision.BLOCK
        if (scheme in blockedSchemes) {
            // about:blank is what WebView uses for empty frames; it carries no content.
            return if (url.trim().equals("about:blank", ignoreCase = true)) NavigationDecision.IN_APP else NavigationDecision.BLOCK
        }
        if (scheme in externalSchemes) return NavigationDecision.EXTERNAL
        if (scheme != "http" && scheme != "https") return NavigationDecision.BLOCK
        val origin = originOf(url) ?: return NavigationDecision.BLOCK
        return if (origin in inAppOrigins) NavigationDecision.IN_APP else NavigationDecision.EXTERNAL
    }

    /**
     * Downloads follow the same rules as navigations: only well-formed http(s) URLs leave the app.
     * Page-made `blob:` / `data:` downloads are reported instead of being dropped silently.
     */
    fun decideDownload(url: String, inAppOrigins: Set<String>): DownloadDecision =
        when (schemeOf(url)) {
            "blob", "data" -> DownloadDecision.UNSUPPORTED
            "http", "https" ->
                if (decide(url, inAppOrigins) == NavigationDecision.BLOCK) DownloadDecision.BLOCK else DownloadDecision.SYSTEM
            else -> DownloadDecision.BLOCK
        }

    /** The scheme even of URLs `java.net.URI` rejects (a `data:` URL with spaces). */
    private fun schemeOf(url: String): String? = schemePrefix.find(url.trim())?.groupValues?.get(1)?.lowercase()

    /** Normalized `scheme://host:port` with default ports made explicit, or null for non-web URLs. */
    fun originOf(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]") ?: return null
        val port = when {
            uri.port != -1 -> uri.port
            scheme == "http" || scheme == "ws" -> 80
            scheme == "https" || scheme == "wss" -> 443
            else -> return null
        }
        val hostPart = if (host.contains(':')) "[$host]" else host
        return "$scheme://$hostPart:$port"
    }
}
