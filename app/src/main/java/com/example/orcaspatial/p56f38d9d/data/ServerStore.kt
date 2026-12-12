package com.example.orcaspatial.p56f38d9d.data

import android.content.Context
import androidx.core.content.edit
import com.example.orcaspatial.p56f38d9d.BuildConfig
import com.example.orcaspatial.p56f38d9d.core.BundledWeb
import com.example.orcaspatial.p56f38d9d.core.HostIds
import com.example.orcaspatial.p56f38d9d.core.NavigationPolicy
import com.example.orcaspatial.p56f38d9d.core.PairingLinks
import com.example.orcaspatial.p56f38d9d.core.WorkbenchTarget
import org.json.JSONArray
import org.json.JSONObject

/** Apply the same URL policy when pairing, restoring older saved homes and opening new windows. */
fun WorkbenchTarget.forClient() = if (BuildConfig.BUNDLED_ORCA_WEB) BundledWeb.localTarget(this) else this

/** A server the headset has opened before. Holds no credentials: Orca Web keeps its own pairing. */
data class SavedServer(val homeUrl: String, val lastUsedAt: Long, val name: String? = null) {
    val origin: String? get() = NavigationPolicy.originOf(homeUrl)
    val addressLabel: String get() = HostIds.labelFor(homeUrl)
    val label: String get() = name?.trim()?.takeIf { it.isNotEmpty() } ?: addressLabel
}

/** Which paired servers the primary Workbench had open last time (home URLs only, never credentials). */
data class OpenHomes(val homeUrls: List<String>, val activeHomeUrl: String?)

/**
 * Remembers Orca Web home URLs (scheme, host, port, path only) and optional display names.
 * Pairing links are never stored: Orca Web consumes the one-time fragment and keeps its own
 * credential in its origin's storage.
 */
class ServerStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("orca_spatial_servers", Context.MODE_PRIVATE)

    fun recent(): List<SavedServer> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val url = clientHome(o.optString("homeUrl")) ?: return@mapNotNull null
                val name = o.optString("name").trim().take(MAX_NAME_CHARS).takeIf { it.isNotEmpty() }
                SavedServer(url, o.optLong("lastUsedAt"), name)
            }.sortedByDescending { it.lastUsedAt }.distinctBy { it.homeUrl }
        }.getOrDefault(emptyList())
    }

    fun lastUsed(): SavedServer? = recent().firstOrNull()

    fun nameFor(homeUrl: String): String? = recent().firstOrNull { it.homeUrl == homeUrl }?.name

    fun remember(homeUrl: String, now: Long = System.currentTimeMillis(), name: String? = null) {
        if (!isSafeHomeUrl(homeUrl)) return
        val existing = recent()
        val preservedName = cleanName(name) ?: existing.firstOrNull { it.homeUrl == homeUrl }?.name
        val updated = (listOf(SavedServer(homeUrl, now, preservedName)) + existing.filter { it.homeUrl != homeUrl }).take(MAX_RECENT)
        writeRecent(updated)
    }

    fun updateName(homeUrl: String, name: String?) {
        if (!isSafeHomeUrl(homeUrl)) return
        val cleaned = cleanName(name)
        val updated = recent().map { if (it.homeUrl == homeUrl) it.copy(name = cleaned) else it }
        writeRecent(updated)
    }

    fun forget(homeUrl: String) {
        writeRecent(recent().filter { it.homeUrl != homeUrl })
        val open = openHomes()
        if (homeUrl in open.homeUrls) {
            val remaining = open.homeUrls.filter { it != homeUrl }
            val nextActive = open.activeHomeUrl?.takeIf { it in remaining } ?: remaining.firstOrNull()
            saveOpenHomes(remaining, nextActive)
        }
    }

    /**
     * Remembers which paired hosts were open in the primary Workbench so multiple remote hosts
     * come back together on the next launch. Stores plain home URLs only.
     */
    fun saveOpenHomes(homeUrls: List<String>, activeHomeUrl: String?) {
        val safe = homeUrls.mapNotNull(::clientHome).distinct().take(MAX_RECENT)
        val active = activeHomeUrl?.let(::clientHome)?.takeIf { it in safe } ?: safe.firstOrNull()
        val payload = JSONObject()
            .put("homes", JSONArray(safe))
            .put("active", active ?: JSONObject.NULL)
        prefs.edit { putString(KEY_OPEN_HOMES, payload.toString()) }
    }

    /** An explicitly closed session must not be treated as a pre-tabs installation. */
    fun hasSavedOpenHomes(): Boolean = prefs.contains(KEY_OPEN_HOMES)

    fun openHomes(): OpenHomes {
        val raw = prefs.getString(KEY_OPEN_HOMES, null) ?: return OpenHomes(emptyList(), null)
        return runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("homes") ?: JSONArray()
            val homes = (0 until arr.length()).mapNotNull { i ->
                clientHome(arr.optString(i))
            }.distinct().take(MAX_RECENT)
            val active = clientHome(obj.optString("active"))?.takeIf { it in homes } ?: homes.firstOrNull()
            OpenHomes(homes, active)
        }.getOrDefault(OpenHomes(emptyList(), null))
    }

    private fun writeRecent(list: List<SavedServer>) {
        val array = JSONArray()
        list.forEach { server ->
            val obj = JSONObject()
                .put("homeUrl", server.homeUrl)
                .put("lastUsedAt", server.lastUsedAt)
            if (server.name != null) obj.put("name", server.name)
            array.put(obj)
        }
        prefs.edit { putString(KEY_RECENT, array.toString()) }
    }

    private fun cleanName(name: String?): String? = name?.trim()?.take(MAX_NAME_CHARS)?.takeIf { it.isNotEmpty() }

    companion object {
        private const val KEY_RECENT = "recent"
        private const val KEY_OPEN_HOMES = "open_homes"
        private const val MAX_RECENT = 12
        private const val MAX_NAME_CHARS = 80

        /**
         * Only plain http(s) URLs without query or fragment are ever persisted. The same rule
         * applies to the server a "New window" hands over ([PairingLinks.homeTarget]).
         */
        fun isSafeHomeUrl(url: String): Boolean = clientHome(url) == url

        private fun clientHome(url: String): String? = PairingLinks.homeTarget(url)?.forClient()?.homeUrl
    }
}
