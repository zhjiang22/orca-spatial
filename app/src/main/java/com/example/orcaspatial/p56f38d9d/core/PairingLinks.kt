package com.example.orcaspatial.p56f38d9d.core

import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/** The Workbench destination derived from whatever the user pasted or a deep link carried. */
data class WorkbenchTarget(
    /**
     * URL to load, possibly carrying Orca's pairing offer in its fragment. The offer holds a
     * long-lived device token: never persist or log it, and drop it once paired ([withoutPairing]).
     */
    val loadUrl: String,
    /** Same page without query/fragment: safe to persist and reload once paired. */
    val homeUrl: String,
    /** HTTP(S) origin corresponding to the runtime's WS(S) endpoint. */
    val origin: String,
    /** True when [loadUrl] carries pairing credentials for Orca Web to consume. */
    val carriesPairing: Boolean,
) {
    /**
     * The same server without the pairing credential. Once Orca Web has paired it keeps the
     * credential itself, so a retry, crash recovery or reload only needs [homeUrl].
     */
    fun withoutPairing(): WorkbenchTarget = if (carriesPairing) copy(loadUrl = homeUrl, carriesPairing = false) else this

    /** Leaves out [loadUrl], which may carry the pairing credential. */
    override fun toString(): String = "WorkbenchTarget(origin=$origin, carriesPairing=$carriesPairing)"
}

sealed interface PairingInterpretation {
    data class Target(val target: WorkbenchTarget) : PairingInterpretation
    data class Rejected(val reason: Reason) : PairingInterpretation

    enum class Reason {
        EMPTY,
        TOO_LONG,
        /** An Orca Mobile QR/link: Orca Web refuses mobile-scope offers. */
        MOBILE_SCOPE,
        /** A relay-only offer has no direct endpoint the headset can open. */
        NO_ENDPOINT,
        MALFORMED,
    }
}

/**
 * Accepts every form a user can copy from Orca and turns it into an Orca Web URL:
 *
 * - Browser link: `http://host:6768/web-index.html#pairing=orca%3A%2F%2Fpair%3Fcode%3D...`
 * - Access link:  `orca://pair?code=<base64url offer>` (Settings → Remote Orca Servers, `orca pair`)
 * - Bare pairing code (base64url or standard Base64)
 * - A server address: `192.168.1.5:6768`, `http://host:port`, `ws://host:port/prefix`
 *
 * The conversion mirrors Orca's `createWebClientUrl` / `webClientPathForEndpoint`
 * (src/main/runtime/rpc/server/runtime-rpc-pairing-types.ts).
 */
object PairingLinks {
    const val DEFAULT_PORT = 6768
    /** Orca's PAIRING_INPUT_MAX_CHARACTERS (128 KiB code + 1 KiB). */
    const val MAX_INPUT_CHARS = 128 * 1024 + 1024
    private val base64Code = Regex("^[A-Za-z0-9+/_-]{16,}={0,2}$")
    private val bareHost = Regex("^[A-Za-z0-9.\\-]+(:\\d{1,5})?(/.*)?$")
    private val bareIpv6 = Regex("^\\[[0-9A-Fa-f:.]+](:\\d{1,5})?(/.*)?$")

    fun interpret(rawInput: String): PairingInterpretation {
        val input = rawInput.trim()
        if (input.isEmpty()) return reject(PairingInterpretation.Reason.EMPTY)
        if (input.length > MAX_INPUT_CHARS) return reject(PairingInterpretation.Reason.TOO_LONG)
        val lower = input.lowercase()
        return when {
            lower.startsWith("orca://") -> fromAccessLink(input)
            lower.startsWith("http://") || lower.startsWith("https://") -> fromHttp(input)
            lower.startsWith("ws://") || lower.startsWith("wss://") -> fromEndpoint(input, pairingUrl = null)
            base64Code.matches(input) && decodeOffer(input) != null -> fromCode(input)
            bareHost.matches(input) || bareIpv6.matches(input) -> fromHttp("http://$input")
            else -> reject(PairingInterpretation.Reason.MALFORMED)
        }
    }

    private fun fromAccessLink(link: String): PairingInterpretation {
        val uri = runCatching { URI(link) }.getOrNull() ?: return reject(PairingInterpretation.Reason.MALFORMED)
        // Exact host: `orca://pairing` must not be mistaken for a pairing link.
        if (!uri.scheme.equals("orca", ignoreCase = true) || uri.host != "pair") {
            return reject(PairingInterpretation.Reason.MALFORMED)
        }
        if (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/") return reject(PairingInterpretation.Reason.MALFORMED)
        val raw = queryParam(uri.rawQuery, "code") ?: uri.rawFragment?.takeIf { it.isNotEmpty() }
            ?: return reject(PairingInterpretation.Reason.MALFORMED)
        // A literal '+' in standard Base64 is data, not a form-encoded space.
        return fromCode(URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8"))
    }

    private fun fromCode(code: String): PairingInterpretation {
        val offer = decodeOffer(code) ?: return reject(PairingInterpretation.Reason.MALFORMED)
        if (offer.optString("scope") == "mobile") return reject(PairingInterpretation.Reason.MOBILE_SCOPE)
        val endpoint = offer.optString("endpoint").trim()
        if (endpoint.isEmpty()) return reject(PairingInterpretation.Reason.NO_ENDPOINT)
        val canonical = code.replace('+', '-').replace('/', '_').trimEnd('=')
        return fromEndpoint(endpoint, pairingUrl = "orca://pair?code=$canonical")
    }

    private fun fromEndpoint(endpoint: String, pairingUrl: String?): PairingInterpretation {
        val uri = runCatching { URI(endpoint) }.getOrNull() ?: return reject(PairingInterpretation.Reason.MALFORMED)
        val scheme = when (uri.scheme?.lowercase()) {
            "ws", "http" -> "http"
            "wss", "https" -> "https"
            else -> return reject(PairingInterpretation.Reason.MALFORMED)
        }
        val host = uri.host ?: return reject(PairingInterpretation.Reason.MALFORMED)
        val path = webClientPathForEndpoint(uri.rawPath)
        val authority = authority(host, uri.port)
        val home = "$scheme://$authority$path"
        val load = if (pairingUrl != null) "$home#pairing=${encodeUriComponent(pairingUrl)}" else home
        return target(load, home, pairingUrl != null)
    }

    private fun fromHttp(url: String): PairingInterpretation {
        val uri = runCatching { URI(url) }.getOrNull() ?: return reject(PairingInterpretation.Reason.MALFORMED)
        val scheme = uri.scheme?.lowercase() ?: return reject(PairingInterpretation.Reason.MALFORMED)
        val host = uri.host ?: return reject(PairingInterpretation.Reason.MALFORMED)
        // A bare `http://host` means the default Orca port, not port 80.
        val port = if (uri.port == -1 && uri.rawPath.isNullOrEmpty() && scheme == "http") DEFAULT_PORT else uri.port
        val rawPath = uri.rawPath.orEmpty()
        val path = if (rawPath.endsWith("web-index.html")) rawPath else webClientPathForEndpoint(rawPath)
        val home = "$scheme://${authority(host, port)}$path"
        val pairingInFragment = uri.rawFragment?.let { fragment ->
            fragment.startsWith("pairing=") || fragment.startsWith("orca://") || fragment.startsWith("orca%3A")
        } == true
        val pairingInQuery = listOf("pairing", "pair", "code", "token").any { queryParam(uri.rawQuery, it) != null }
        val carries = pairingInFragment || pairingInQuery
        val suffix = buildString {
            if (!uri.rawQuery.isNullOrEmpty() && pairingInQuery) append('?').append(uri.rawQuery)
            if (!uri.rawFragment.isNullOrEmpty()) append('#').append(uri.rawFragment)
        }
        return target(home + suffix, home, carries)
    }

    /**
     * The target for a server address the app keeps or hands between windows: a plain http(s)
     * home URL without query or fragment, never a pairing link. Null for anything else.
     */
    fun homeTarget(homeUrl: String): WorkbenchTarget? {
        if (!homeUrl.startsWith("http://") && !homeUrl.startsWith("https://")) return null
        if (homeUrl.contains('#') || homeUrl.contains('?')) return null
        val target = (interpret(homeUrl) as? PairingInterpretation.Target)?.target ?: return null
        return target.takeIf { !it.carriesPairing }
    }

    /** Whether [url] carries pairing credentials: a pairing fragment or query, an access link or a bare code. */
    fun carriesPairing(url: String): Boolean = (interpret(url) as? PairingInterpretation.Target)?.target?.carriesPairing == true

    /** Mirrors Orca's `webClientPathForEndpoint`. */
    fun webClientPathForEndpoint(pathname: String?): String =
        if (pathname.isNullOrEmpty() || pathname == "/") "/web-index.html" else pathname.trimEnd('/') + "/web-index.html"

    /** Decodes a Base64 or base64url pairing code into its JSON offer, or null when it is not one. */
    fun decodeOffer(code: String): JSONObject? {
        val stripped = code.trim().replace('-', '+').replace('_', '/').trimEnd('=')
        val padded = stripped + "=".repeat((4 - stripped.length % 4) % 4)
        val bytes = runCatching { Base64.getDecoder().decode(padded) }.getOrNull() ?: return null
        val json = try {
            JSONObject(String(bytes, StandardCharsets.UTF_8))
        } catch (_: JSONException) {
            return null
        }
        return json.takeIf { it.has("endpoint") || it.has("relay") || it.has("deviceToken") }
    }

    /** JavaScript `encodeURIComponent` semantics (RFC 3986 unreserved plus `!'()*`). */
    fun encodeUriComponent(value: String): String {
        val keep = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"
        val out = StringBuilder()
        for (b in value.toByteArray(StandardCharsets.UTF_8)) {
            val c = (b.toInt() and 0xFF).toChar()
            if (b >= 0 && keep.indexOf(c) >= 0) out.append(c) else out.append('%').append("%02X".format(b.toInt() and 0xFF))
        }
        return out.toString()
    }

    private fun target(load: String, home: String, carries: Boolean): PairingInterpretation {
        val origin = NavigationPolicy.originOf(home) ?: return reject(PairingInterpretation.Reason.MALFORMED)
        return PairingInterpretation.Target(WorkbenchTarget(load, home, origin, carries))
    }

    private fun authority(host: String, port: Int): String {
        val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return if (port == -1) h else "$h:$port"
    }

    private fun queryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrEmpty()) return null
        return rawQuery.split('&').firstNotNullOfOrNull { part ->
            val eq = part.indexOf('=')
            val key = if (eq < 0) part else part.substring(0, eq)
            if (key == name && eq >= 0) part.substring(eq + 1).takeIf { it.isNotEmpty() } else null
        }
    }

    private fun reject(reason: PairingInterpretation.Reason) = PairingInterpretation.Rejected(reason)
}
