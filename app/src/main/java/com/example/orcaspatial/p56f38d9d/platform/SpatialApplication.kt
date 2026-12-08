package com.example.orcaspatial.p56f38d9d.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.example.orcaspatial.p56f38d9d.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
