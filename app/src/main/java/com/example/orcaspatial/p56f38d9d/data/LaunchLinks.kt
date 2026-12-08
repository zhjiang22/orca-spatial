package com.example.orcaspatial.p56f38d9d.data

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Links handed to the app from outside (PICO Browser, `adb shell am start -d ...`, another app).
 *
 * Supported form: `orcaspatial://open?url=<url-encoded Orca Web link>`. The Workbench consumes a
 * link once; consumption is explicit so a configuration change cannot replay it.
 */
object LaunchLinks {
    const val SCHEME = "orcaspatial"
    private val pendingState = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = pendingState.asStateFlow()

    fun offer(data: Uri?) {
        val target = parse(data) ?: return
        pendingState.value = target
    }

    fun consume(expected: String) {
        pendingState.compareAndSet(expected, null)
    }

    /** Extracts the Orca Web URL from an `orcaspatial://open?url=` link, or null if malformed. */
    fun parse(data: Uri?): String? {
        if (data == null || data.scheme != SCHEME || data.host != "open") return null
        val url = data.getQueryParameter("url")?.trim().orEmpty()
        return url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }
}
