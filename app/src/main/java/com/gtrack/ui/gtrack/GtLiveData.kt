package com.gtrack.ui.gtrack

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.gtrack.obd.ObdConnectionState
import com.gtrack.telemetry.TelemetryService
import kotlinx.coroutines.delay

/** État de connexion OBD, rafraîchi à 400 ms (même cadence que l'ancien dashboard). */
@Composable
fun rememberObdConnectionState(): ObdConnectionState? {
    var state by remember { mutableStateOf<ObdConnectionState?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            state = TelemetryService.getInstance()
                ?.getObdConnector()
                ?.connectionState
                ?.value
            delay(400)
        }
    }
    return state
}

/** Dernier marqueur TOP_SYNCHRO (elapsed_ms), ou null. */
@Composable
fun rememberLastTopSynchroMs(): Long? {
    val service = TelemetryService.getInstance()
    val flow = service?.lastTopSynchroElapsedMs
    return if (flow != null) {
        val value by flow.collectAsState()
        value
    } else {
        var value by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(Unit) {
            while (true) {
                value = TelemetryService.getInstance()?.lastTopSynchroElapsedMs?.value
                delay(500)
            }
        }
        value
    }
}
