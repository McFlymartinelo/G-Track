package com.gtrack.auto

import android.content.Intent
import androidx.car.app.Session

/**
 * Point d'entrée Car App : on utilise directement le tableau de bord des mockups
 * (2 pages × 6 widgets) au lieu de l'ancienne grille skeuomorphique.
 */
class TrackCarSession : Session() {

    override fun onCreateScreen(intent: Intent): GtrackCarDashScreen =
        GtrackCarDashScreen(carContext)
}
