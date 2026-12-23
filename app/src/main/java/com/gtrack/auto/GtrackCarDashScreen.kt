package com.gtrack.auto

import android.content.Intent
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.OnClickListener
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.gtrack.obd.ObdPollSnapshot
import com.gtrack.telemetry.TelemetryService
import com.gtrack.track.TrackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Écran Android Auto correspondant aux mockups `docs/mockups/index.html` :
 * 2 pages de 6 widgets, alertes visuelles, bouton Top Synchro.
 *
 * Le rafraîchissement est limité à 1 Hz ([sample]) et découplé de l'enregistrement.
 */
class GtrackCarDashScreen(carContext: CarContext) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val factory = GtrackDashboardTemplate(carContext)

    private var telemetry = TelemetryService.createDemoSample()
    private var poll: ObdPollSnapshot? = ObdPollSnapshot()
    private var track = TrackState()
    private var pageIndex = 0

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                scope.launch {
                    while (true) {
                        val service = TelemetryService.getInstance()
                        if (service == null) {
                            kotlinx.coroutines.delay(400)
                            continue
                        }
                        service.telemetryFlow.sample(1_000L).collect { sample ->
                            telemetry = sample
                            poll = service.obdPollSnapshot()
                            track = service.trackState.value
                            invalidate()
                        }
                    }
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val service = TelemetryService.getInstance()
        val page = DashPage.entries[pageIndex.coerceIn(0, DashPage.entries.lastIndex)]
        return factory.build(
            page = page,
            data = telemetry,
            poll = poll,
            onPrev = OnClickListener {
                pageIndex = (pageIndex - 1 + DashPage.entries.size) % DashPage.entries.size
                invalidate()
            },
            onNext = OnClickListener {
                pageIndex = (pageIndex + 1) % DashPage.entries.size
                invalidate()
            },
            syncAction = OnClickListener { service?.markTopSynchro() },
            track = track
        )
    }

    companion object {
        /** Intent utilisable depuis le téléphone pour ouvrir directement le tableau de bord AA. */
        fun launchIntent(): Intent = Intent(CarContext.ACTION_NAVIGATE)
    }
}
