package com.gtrack.ui.gtrack

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gtrack.telemetry.TelemetryService
import com.gtrack.ui.ObdConnectionOverlay
import com.gtrack.ui.automotive.missingTelemetryPermissions
import com.gtrack.ui.automotive.rememberTelemetrySessionFlags
import com.gtrack.ui.automotive.rememberTrackState
import com.gtrack.ui.automotive.startDemoSession
import com.gtrack.ui.automotive.stopTelemetrySession
import com.gtrack.ui.automotive.toggleTelemetryRecording

private enum class WideOverlay { NONE, SETTINGS, SUMMARY }

/**
 * Racine UI de l'application téléphone / tablette.
 * Portrait → affichage conducteur (mockup section 05).
 * Paysage / grand écran → 3 pages Android Auto (mockup sections 01 à 03).
 */
@Composable
fun GtRoot(
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val wide = configuration.screenWidthDp >= 600

    Box(
        modifier
            .fillMaxSize()
            .background(GtColors.Bg)
    ) {
        if (wide) {
            WideApp(onRequestPermissions)
        } else {
            PhoneDriverScreen(onRequestPermissions = onRequestPermissions)
        }
    }
}

@Composable
private fun WideApp(onRequestPermissions: () -> Unit) {
    val context = LocalContext.current
    val settings = rememberGtSettings()
    val track = rememberTrackState()
    val groups = rememberCircuitCatalog()
    val connectionState = rememberObdConnectionState()
    val flags = rememberTelemetrySessionFlags()
    val lastMarker = rememberLastTopSynchroMs()
    var overlay by remember { mutableStateOf(WideOverlay.NONE) }
    var showObd by remember { mutableStateOf(false) }

    BackHandler(enabled = overlay != WideOverlay.NONE || showObd) {
        if (showObd) showObd = false else overlay = WideOverlay.NONE
    }

    val summaryCircuit = remember(settings.circuitId, settings.layoutId, groups) {
        val id = settings.circuitId
        if (id == null) defaultCircuit(groups)
        else groups.flatMap { it.circuits }.firstOrNull {
            it.info.id == id && (settings.layoutId == null || it.layout.id == settings.layoutId)
        } ?: defaultCircuit(groups)
    }

    val onToggleDemo: () -> Unit = {
        if (flags.demoActive) {
            stopTelemetrySession(context)
        } else if (missingTelemetryPermissions(context).isNotEmpty()) {
            onRequestPermissions()
        } else {
            startDemoSession(context)
        }
    }

    val onTopSynchro: () -> Unit = {
        TelemetryService.getInstance()?.markTopSynchro()
    }

    Box(Modifier.fillMaxSize()) {
        when (overlay) {
            WideOverlay.NONE -> AaDashboardScreen(
                settings = settings,
                onOpenSettings = { overlay = WideOverlay.SETTINGS },
                onOpenSummary = { overlay = WideOverlay.SUMMARY }
            )
            WideOverlay.SETTINGS -> Row(
                Modifier
                    .fillMaxSize()
                    .background(GtColors.Bg)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp)
            ) {
                Column(Modifier.weight(1f).fillMaxSize()) {
                    GtConfigScreen(
                        settings = settings,
                        connectionState = connectionState,
                        demoActive = flags.demoActive,
                        recording = flags.recording,
                        onBack = { overlay = WideOverlay.NONE },
                        onOpenObd = { showObd = true },
                        onToggleDemo = onToggleDemo,
                        onToggleRecording = { toggleTelemetryRecording() },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Column(Modifier.weight(1f).fillMaxSize()) {
                    GtSessionSummaryScreen(
                        track = track,
                        circuitName = summaryCircuit?.info?.venue ?: "Circuit",
                        lastMarkerMs = lastMarker,
                        onBack = { overlay = WideOverlay.NONE },
                        onTopSynchro = onTopSynchro,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            WideOverlay.SUMMARY -> Column(
                Modifier
                    .fillMaxSize()
                    .background(GtColors.Bg)
                    .padding(16.dp)
            ) {
                GtSessionSummaryScreen(
                    track = track,
                    circuitName = summaryCircuit?.info?.venue ?: "Circuit",
                    lastMarkerMs = lastMarker,
                    onBack = { overlay = WideOverlay.NONE },
                    onTopSynchro = onTopSynchro,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxSize()
                )
            }
        }

        if (showObd) {
            ObdConnectionOverlay(
                connectionState = connectionState,
                onRequestPermissions = onRequestPermissions,
                onDismiss = { showObd = false }
            )
        }
    }
}
