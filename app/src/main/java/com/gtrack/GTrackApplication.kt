package com.gtrack

import android.app.Application
import com.gtrack.diagnostic.DiagnosticLog

class GTrackApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticLog.init(this)
    }
}
