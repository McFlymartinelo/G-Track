package com.gtrack.auto

import android.content.Intent
import androidx.car.app.Session
import com.gtrack.diagnostic.DiagnosticLog

/** Point d'entrée Car App : les 3 pages de jauges du mockup. */
class TrackCarSession : Session() {

    override fun onCreateScreen(intent: Intent): GtrackCarDashScreen {
        DiagnosticLog.fact("Hôte", carContext.hostInfo?.packageName ?: "inconnu")
        DiagnosticLog.fact("Niveau Car API", carContext.carAppApiLevel.toString())
        return GtrackCarDashScreen(carContext)
    }
}
