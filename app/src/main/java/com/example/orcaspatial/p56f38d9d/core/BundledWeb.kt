package com.example.orcaspatial.p56f38d9d.core

import java.net.URI

/** Serve the browser client from the APK at the paired origin, without an HTTP server. */
object BundledWeb {
    private val asset = Regex("(assets|cmaps|standard_fonts|wasm)/[a-zA-Z0-9_][a-zA-Z0-9_.-]*")

    /**
     * The proxy path belongs to the WebSocket endpoint inside the offer. It can be secret.
     * Neither the local HTML entry point nor a saved home or tab label needs that path.
     */
    fun localTarget(target: WorkbenchTarget): WorkbenchTarget {
        val uri = URI(target.homeUrl)
        val home = "${uri.scheme}://${uri.rawAuthority}/web-index.html"
        if (home == target.homeUrl) return target
        return target.copy(homeUrl = home, loadUrl = home + target.loadUrl.removePrefix(target.homeUrl))
    }

    /** Only serve the entry point in the main frame and manifest assets under this origin. */
    fun fileFor(url: String, origin: String, mainFrame: Boolean): String? {
        if (NavigationPolicy.originOf(url) != origin) return null
        val uri = URI(url)
        if (uri.rawUserInfo != null) return null
        val file = uri.rawPath.removePrefix("/")
        return file.takeIf { if (mainFrame) it == "web-index.html" else asset.matches(it) }
    }

    fun mimeType(file: String): String = when (file.substringAfterLast('.')) {
        "html" -> "text/html"
        "js", "mjs" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "wasm" -> "application/wasm"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }
}
