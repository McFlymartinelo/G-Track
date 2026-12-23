package com.gtrack.auto

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.OnClickListener
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.gtrack.R
import com.gtrack.diagnostic.DiagnosticLog
import com.gtrack.obd.ObdSettingsStore
import com.gtrack.telemetry.TelemetryService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Écran Android Auto : jauges dessinées dans la surface, boutons fournis par la voiture.
 *
 * Si la voiture refuse la surface, ou sur demande, on bascule sur les pages en texte.
 * Usage privé uniquement : cette surface est normalement réservée aux cartes.
 */
class GtrackCarDashScreen(carContext: CarContext) : Screen(carContext) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val textPages = GtrackDashboardTemplate(carContext)
    private var textMode = false
    private var shownState: List<Boolean>? = null

    private val gauges = CarGaugeSurface(
        carContext = carContext,
        onEdgeTap = { changePage(it) },
        onFailure = { useTextMode(true) }
    )

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                try {
                    carContext.getCarService(AppManager::class.java).setSurfaceCallback(gauges)
                } catch (error: Exception) {
                    DiagnosticLog.error("AUTO", "Surface refusée par la voiture", error)
                    useTextMode(true)
                }
                scope.launch { refreshLoop() }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
                gauges.release()
            }
        })
    }

    /** Les jauges se redessinent seules ; seul un changement de bouton renvoie un écran. */
    private suspend fun refreshLoop() {
        while (true) {
            val state = listOf(sessionActive(), recording())
            if (textMode || state != shownState) invalidate()
            delay(1_000)
        }
    }

    override fun onGetTemplate(): Template {
        shownState = listOf(sessionActive(), recording())
        return if (textMode) textTemplate() else gaugeTemplate()
    }

    private fun gaugeTemplate(): Template = NavigationTemplate.Builder()
        .setActionStrip(
            ActionStrip.Builder()
                .addAction(icon(R.drawable.ic_car_prev) { changePage(-1) })
                .addAction(icon(R.drawable.ic_car_next) { changePage(1) })
                .addAction(
                    when {
                        !sessionActive() -> icon(R.drawable.ic_car_play) { startSession() }
                        recording() -> icon(R.drawable.ic_car_stop) { toggleRecording() }
                        else -> icon(R.drawable.ic_car_record) { toggleRecording() }
                    }
                )
                .addAction(icon(R.drawable.ic_car_text) { useTextMode(true) })
                .build()
        )
        .build()

    private fun textTemplate(): Template {
        val service = TelemetryService.getInstance()
        return textPages.build(
            page = DashPage.entries[gauges.pageIndex],
            data = service?.telemetryFlow?.value ?: TelemetryService.createIdleSample(),
            poll = service?.obdPollSnapshot(),
            onNext = { changePage(1) },
            onGauges = { useTextMode(false) },
            track = service?.trackState?.value ?: com.gtrack.track.TrackState()
        )
    }

    private fun icon(@DrawableRes id: Int, onClick: OnClickListener): Action = Action.Builder()
        .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, id)).build())
        .setOnClickListener(onClick)
        .build()

    private fun changePage(delta: Int) {
        val count = DashPage.entries.size
        gauges.pageIndex = (gauges.pageIndex + delta + count) % count
        if (textMode) invalidate()
    }

    private fun useTextMode(enabled: Boolean) {
        DiagnosticLog.log("AUTO", if (enabled) "Passage en mode texte" else "Retour aux jauges")
        textMode = enabled
        invalidate()
    }

    private fun sessionActive(): Boolean = TelemetryService.getInstance() != null

    private fun recording(): Boolean = TelemetryService.getInstance()?.isRecording() == true

    private fun toggleRecording() {
        TelemetryService.getInstance()?.toggleRecording()
        invalidate()
    }

    /** Session réelle si un boîtier est configuré ; jamais la démo, qui tromperait le conducteur. */
    private fun startSession() {
        scope.launch {
            if (ObdSettingsStore(carContext.applicationContext).getDeviceAddress() == null) {
                toast("Choisis d'abord le boîtier OBD sur le téléphone")
                return@launch
            }
            try {
                carContext.startForegroundService(
                    Intent(carContext, TelemetryService::class.java)
                        .setAction(TelemetryService.ACTION_START)
                )
            } catch (error: Exception) {
                DiagnosticLog.error("AUTO", "Démarrage de session refusé", error)
                toast("Démarre la session depuis le téléphone")
            }
        }
    }

    private fun toast(message: String) =
        CarToast.makeText(carContext, message, CarToast.LENGTH_LONG).show()
}
