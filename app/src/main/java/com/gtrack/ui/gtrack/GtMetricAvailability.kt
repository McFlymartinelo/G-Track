package com.gtrack.ui.gtrack

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.gtrack.obd.MetricStatus
import com.gtrack.obd.ObdPollSnapshot
import com.gtrack.telemetry.TelemetryService
import com.gtrack.widgets.WidgetType
import kotlinx.coroutines.delay

/**
 * Fraîcheur des mesures. Une valeur jamais reçue ne doit pas s'afficher « 0 » :
 * sur une pression d'huile ou une température, ce serait trompeur.
 *
 * [poll] est null en démo (valeurs simulées, toujours fraîches).
 */
class GtMetricAvailability(
    private val poll: ObdPollSnapshot? = null,
    private val nowMs: Long = 0L
) {
    /** Statut le plus favorable parmi les mesures qui alimentent la tuile. */
    fun statusOf(type: WidgetType): MetricStatus = statusOf(metricKeys(type))

    fun statusOf(keys: List<String>): MetricStatus {
        val snapshot = poll ?: return MetricStatus.FRESH
        if (keys.isEmpty()) return MetricStatus.FRESH
        val best = keys.map { snapshot.statusOf(it) }.minBy { ORDER.indexOf(it) }
        // Liaison coupée : le poller ne publie plus, la dernière valeur reste figée à l'écran.
        val maxSilence = maxOf(SILENCE_MS, 3 * snapshot.lastCycleDurationMs)
        val silent = snapshot.lastCycleAtEpochMs > 0L && nowMs - snapshot.lastCycleAtEpochMs > maxSilence
        return if (best == MetricStatus.FRESH && silent) MetricStatus.STALE else best
    }

    fun isMissing(type: WidgetType): Boolean = statusOf(type).let {
        it == MetricStatus.NEVER || it == MetricStatus.UNSUPPORTED
    }

    companion object {
        private const val SILENCE_MS = 8_000L
        private val ORDER = listOf(
            MetricStatus.FRESH, MetricStatus.STALE, MetricStatus.NEVER, MetricStatus.UNSUPPORTED
        )
        private val WHEELS = listOf("fl", "fr", "rl", "rr")

        /** Clés OBD d'une tuile ; vide pour le chrono, qui vient du GPS. */
        fun metricKeys(type: WidgetType): List<String> = when (type) {
            WidgetType.LAP_TIME, WidgetType.DELTA_CHRONO -> emptyList()
            WidgetType.TURBO_PRESSURE -> listOf("intake_pressure")
            WidgetType.THROTTLE, WidgetType.PEDAL -> listOf("throttle", "pedal")
            WidgetType.TIRE_QUICK, WidgetType.TIRE_MONITOR -> WHEELS.map { "tire_press_$it" }
            // La tuile « Temp. pneu max » porte le type de la roue avant gauche.
            WidgetType.TIRE_TEMP_FL -> WHEELS.map { "tire_temp_$it" }
            else -> listOf(type.id)
        }
    }
}

val LocalMetricAvailability = compositionLocalOf { GtMetricAvailability() }

@Composable
fun rememberMetricAvailability(): GtMetricAvailability {
    var value by remember { mutableStateOf(GtMetricAvailability()) }
    LaunchedEffect(Unit) {
        while (true) {
            val service = TelemetryService.getInstance()
            value = GtMetricAvailability(service?.obdPollSnapshot(), System.currentTimeMillis())
            delay(500)
        }
    }
    return value
}
