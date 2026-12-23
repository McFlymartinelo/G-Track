package com.gtrack.auto

import android.content.Context
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.OnClickListener
import androidx.core.graphics.drawable.IconCompat
import com.gtrack.R
import com.gtrack.obd.MetricStatus
import com.gtrack.obd.ObdPollSnapshot
import com.gtrack.telemetry.TelemetryData
import com.gtrack.track.TrackState
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.sample

/** Les deux pages de 6 widgets (conforme Android Auto : 2 × 6 max). */
enum class DashPage(val title: String) {
    PILOTAGE("Pilotage"),
    TEMPERATURES("Températures & pneus"),
    CHRONO("Circuit & chrono");

    companion object {
        val PAGES = entries.toList()
    }
}

/**
 * Exemple de template Android Auto — sobre, contrasté, lisible d'un coup d'œil.
 *
 * Page 1 « Pilotage » : vitesse, régime, rapport, papillon, pression freins, delta chrono.
 * Page 2 « Températures & pneus » : huile moteur, huile boîte, LdR, pneus AV G/D, temp. pneu max.
 *
 * Le rafraîchissement UI est découplé de l'enregistrement : [uiThrottled] échantillonne
 * le flux télémétrie à 1 Hz, alors que le logger consomme le flux brut du poller.
 */
class GtrackDashboardTemplate(private val context: Context) {

    data class Thresholds(
        val oilTempWarn: Float = 105f, val oilTempAlert: Float = 115f,
        val coolantWarn: Float = 98f, val coolantAlert: Float = 105f,
        val gearboxWarn: Float = 110f, val gearboxAlert: Float = 125f,
        val tirePressureMin: Float = 1.8f, val tirePressureMax: Float = 2.6f,
        val tireTempAlert: Float = 85f
    )

    private val thresholds = Thresholds()

    fun build(
        page: DashPage,
        data: TelemetryData,
        poll: ObdPollSnapshot?,
        onNext: OnClickListener,
        onGauges: OnClickListener,
        track: TrackState = TrackState()
    ): Template {
        val rows = when (page) {
            DashPage.PILOTAGE -> listOf(
                widget("Vitesse", "speed", data.speedKmh, "km/h", 0, poll),
                widget("Régime", "rpm", data.rpm.toFloat(), "tr/min", 0, poll),
                widget("Pression huile", "oil_pressure", data.oilPressureBar, "bar", 1, poll),
                widget("Papillon", "throttle", data.throttlePercent, "%", 0, poll),
                widget("Freins", "brake_pressure", data.brakePressureBar, "bar", 1, poll),
                simpleRow("Delta", formatDelta(data.deltaChronoMs), deltaColor(data.deltaChronoMs))
            )
            DashPage.TEMPERATURES -> {
                val maxTire = maxOf(data.tireTempFLC, data.tireTempFRC, data.tireTempRLC, data.tireTempRRC)
                listOf(
                    widget("Huile moteur", "oil_temp", data.oilTempC, "°C", 0, poll,
                        color = tempColor(data.oilTempC, thresholds.oilTempWarn, thresholds.oilTempAlert)),
                    widget("Huile boîte", "gearbox_oil_temp", data.gearboxOilTempC, "°C", 0, poll,
                        color = tempColor(data.gearboxOilTempC, thresholds.gearboxWarn, thresholds.gearboxAlert)),
                    widget("LdR", "water_temp", data.waterTempC, "°C", 0, poll,
                        color = tempColor(data.waterTempC, thresholds.coolantWarn, thresholds.coolantAlert)),
                    tireQuick(data, poll),
                    widget("Temp. pneu max", "tire_temp_fl", maxTire, "°C", 0, poll,
                        color = if (maxTire > thresholds.tireTempAlert) CarColor.RED else null)
                )
            }
            DashPage.CHRONO -> {
                val sectors = track.bestSectorTimesMs
                    .map { if (it > 0L) formatLapTime(it) else "—" }
                    .joinToString(" · ")
                val optimal = track.bestSectorTimesMs
                    .filter { it > 0L }
                    .takeIf { it.size == 3 }
                    ?.sum()
                listOf(
                    simpleRow("Tour en cours", formatLapTime(data.lapTimeMs), CarColor.DEFAULT),
                    simpleRow("Tour", "%02d / %d".format(track.lapCount, track.targetLapCount)),
                    simpleRow("Meilleur tour", track.bestLapMs?.let { formatLapTime(it) } ?: "—"),
                    simpleRow("Optimal théorique", optimal?.let { formatLapTime(it) } ?: "—", CarColor.GREEN),
                    simpleRow("Secteurs", sectors),
                    simpleRow("Δ / meilleur", optimalDeltaText(track),
                        deltaColor(track.deltaChronoMs))
                )
            }
        }

        val pane = Pane.Builder().apply { rows.forEach { addRow(it) } }.build()
        val index = page.ordinal + 1
        return PaneTemplate.Builder(pane)
            .setHeader(
                Header.Builder()
                    .setTitle("G-TRACK · ${page.title} ($index/${DashPage.PAGES.size})")
                    .setStartHeaderAction(Action.APP_ICON)
                    // Avec un Header, Android Auto ignore l'ActionStrip : les boutons vont ici.
                    .addEndHeaderAction(iconAction(R.drawable.ic_car_speed, onGauges))
                    .addEndHeaderAction(iconAction(R.drawable.ic_car_next, onNext))
                    .build()
            )
            .build()
    }

    private fun simpleRow(
        label: String,
        value: String,
        color: CarColor = CarColor.DEFAULT
    ): Row = Row.Builder()
        .setTitle(colored(label, color))
        .addText(colored(value, color))
        .build()

    private fun optimalDeltaText(track: TrackState): String {
        val best = track.bestLapMs ?: return "—"
        val optimal = track.bestSectorTimesMs.filter { it > 0L }
        if (optimal.size != 3) return "—"
        val delta = optimal.sum() - best
        return (if (delta <= 0) "−" else "+") + formatLapTime(kotlin.math.abs(delta))
    }

    private fun widget(
        label: String,
        key: String,
        raw: Float,
        unit: String,
        decimals: Int,
        poll: ObdPollSnapshot?,
        color: CarColor? = null
    ): Row {
        // Pas de poller en démo : les valeurs simulées sont toujours fraîches.
        val status = poll?.statusOf(key) ?: MetricStatus.FRESH
        val unavailable = status == MetricStatus.NEVER || status == MetricStatus.UNSUPPORTED
        val stale = status == MetricStatus.STALE
        val valueText = "%.${decimals}f".format(raw)
        val suffix = if (unit.isBlank()) "" else " $unit"
        val text = when {
            unavailable -> "— indisponible"
            stale -> "$valueText$suffix · ancien"
            else -> "$valueText$suffix"
        }
        val finalColor = when {
            unavailable || stale -> CarColor.YELLOW
            color != null -> color
            else -> CarColor.DEFAULT
        }
        return Row.Builder()
            .setTitle(colored(label, finalColor))
            .addText(colored(text, finalColor))
            .build()
    }

    /** Widget compact : les 4 pneus en une seule ligne. */
    private fun tireQuick(data: TelemetryData, poll: ObdPollSnapshot?): Row {
        fun fmt(v: Float) = if (v <= 0f) "--" else "%.2f".format(v)
        val values = listOf(
            data.tirePressureFLBar, data.tirePressureFRBar,
            data.tirePressureRLBar, data.tirePressureRRBar
        )
        val text = "AV ${fmt(values[0])}/${fmt(values[1])}  AR ${fmt(values[2])}/${fmt(values[3])} bar"
        val color = if (values.any {
                it > 0f && (it < thresholds.tirePressureMin || it > thresholds.tirePressureMax)
            }) CarColor.RED else CarColor.DEFAULT
        val stale = poll?.statusOf("tire_press_fl") == MetricStatus.STALE
        return Row.Builder()
            .setTitle(colored("Pneus · 4 roues", if (stale) CarColor.YELLOW else color))
            .addText(colored(if (stale) "$text · ancien" else text, if (stale) CarColor.YELLOW else color))
            .build()
    }

    private fun iconAction(id: Int, listener: OnClickListener): Action = Action.Builder()
        .setIcon(CarIcon.Builder(IconCompat.createWithResource(context, id)).build())
        .setOnClickListener(listener)
        .build()

    /**
     * Car App 1.7 n'expose plus `CarText.Builder.addSpan` : on encode l'alerte
     * dans le texte (● rouge / ▲ ambre), ce qui reste lisible et conforme.
     */
    private fun colored(text: String, color: CarColor): CarText {
        val prefix = when (color) {
            CarColor.RED -> "● "
            CarColor.YELLOW -> "▲ "
            CarColor.GREEN -> "↓ "
            else -> ""
        }
        return CarText.Builder(if (prefix.isEmpty()) text else "$prefix$text").build()
    }

    private fun tempColor(value: Float, warn: Float, alert: Float): CarColor = when {
        value >= alert -> CarColor.RED
        value >= warn -> CarColor.YELLOW
        else -> CarColor.DEFAULT
    }

    private fun tireColor(bar: Float): CarColor = when {
        bar < thresholds.tirePressureMin || bar > thresholds.tirePressureMax -> CarColor.RED
        else -> CarColor.DEFAULT
    }

    private fun deltaColor(ms: Long): CarColor = when {
        ms < -200L -> CarColor.GREEN
        ms > 200L -> CarColor.RED
        else -> CarColor.DEFAULT
    }

    private fun gearLabel(g: Int): String = if (g <= 0) "N" else g.toString()

    private fun formatDelta(ms: Long): String {
        if (ms == 0L) return "0.00"
        val sign = if (ms >= 0) "+" else "-"
        return sign + formatLapTime(kotlin.math.abs(ms))
    }

    private fun formatLapTime(ms: Long): String {
        if (ms <= 0L) return "—"
        val totalSec = ms / 1000
        val minutes = totalSec / 60
        val seconds = totalSec % 60
        val hundredths = (ms % 1000) / 10
        return if (minutes > 0) "%d:%02d.%02d".format(minutes, seconds, hundredths)
        else "%d.%02d".format(seconds, hundredths)
    }

    companion object {
        /** UI 1 Hz — le logging, lui, consomme le flux brut sans échantillonnage. */
        @OptIn(FlowPreview::class)
        fun <T> uiThrottled(flow: Flow<T>, periodMs: Long = 1_000L): Flow<T> = flow.sample(periodMs)
    }
}
