package com.example.orcaspatial.p56f38d9d.platform

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.example.orcaspatial.p56f38d9d.data.LaunchLinks

/**
 * Receives `orcaspatial://open?url=...` links (PICO Browser, another app, `adb shell am start`).
 *
 * It has no UI: it hands the link to [LaunchLinks] and brings the existing Workbench forward the
 * way the launcher does, so a link never opens a second Workbench window. The primary Workbench
 * then asks the user before switching servers. Spatial activities must not set a launchMode, so
 * this trampoline is how links reach the window that is already open.
 */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) LaunchLinks.offer(intent?.data)
        packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let(::startActivity)
        finish()
    }
}
