package com.example.orcaspatial.p56f38d9d.platform

import android.content.Intent
import android.os.Bundle
import com.example.orcaspatial.p56f38d9d.data.LaunchLinks
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

/**
 * Hosts the default Workbench WindowContainer. `orcaspatial://` links arrive through
 * [LinkActivity]; a link still delivered here (older shortcuts) is handed over the same way.
 */
class LaunchActivity : SpatialLaunchActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Only a fresh launch carries a new link; a recreated Activity must not replay it.
        if (savedInstanceState == null) LaunchLinks.offer(intent?.data)
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        LaunchLinks.offer(intent.data)
    }
}
