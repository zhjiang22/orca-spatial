package com.example.orcaspatial.p56f38d9d.data

import android.content.Context
import com.example.orcaspatial.p56f38d9d.core.NavigationPolicy
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import org.json.JSONArray
import org.json.JSONObject

/** A server the headset has opened before. Holds no credentials: Orca Web keeps its own pairing. */
data class SavedServer(val homeUrl: String, val lastUsedAt: Long) {
    val origin: String? get() = NavigationPolicy.originOf(homeUrl)
    val label: String get() = homeUrl.removePrefix("http://").removePrefix("https://").removeSuffix("/web-index.html")
}

/**
 * Remembers Orca Web home URLs (scheme, host, port, path only). Pairing links are never stored:
 * Orca Web consumes the one-time fragment and keeps its own credential in its origin's storage.
 */
class ServerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("orca_spatial_servers", Context.MODE_PRIVATE)

    fun recent(): List<SavedServer> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("homeUrl").takeIf { isSafeHomeUrl(it) } ?: return@mapNotNull null
                SavedServer(url, o.optLong("lastUsedAt"))
            }.sortedByDescending { it.lastUsedAt }
        }.getOrDefault(emptyList())
    }

    fun lastUsed(): SavedServer? = recent().firstOrNull()

    fun remember(homeUrl: String, now: Long = System.currentTimeMillis()) {
        if (!isSafeHomeUrl(homeUrl)) return
        val updated = (listOf(SavedServer(homeUrl, now)) + recent().filter { it.homeUrl != homeUrl }).take(MAX_RECENT)
        val array = JSONArray()
        updated.forEach { array.put(JSONObject().put("homeUrl", it.homeUrl).put("lastUsedAt", it.lastUsedAt)) }
        prefs.edit().putString(KEY_RECENT, array.toString()).apply()
    }

    fun forget(homeUrl: String) {
        val remaining = recent().filter { it.homeUrl != homeUrl }
        val array = JSONArray()
        remaining.forEach { array.put(JSONObject().put("homeUrl", it.homeUrl).put("lastUsedAt", it.lastUsedAt)) }
        prefs.edit().putString(KEY_RECENT, array.toString()).apply()
    }

    companion object {
        private const val KEY_RECENT = "recent"
        private const val MAX_RECENT = 6

        /**
         * Only plain http(s) URLs without query or fragment are ever persisted. The same rule
         * applies to the server a "New window" hands over ([PairingLinks.homeTarget]).
         */
        fun isSafeHomeUrl(url: String): Boolean = PairingLinks.homeTarget(url) != null
    }
}
