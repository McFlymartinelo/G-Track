package com.gtrack.ui.gtrack

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.obd.ObdConnectionState
import com.gtrack.telemetry.TelemetryData
import com.gtrack.telemetry.TelemetryService
import com.gtrack.track.TrackState
import com.gtrack.ui.ObdConnectionOverlay
import com.gtrack.widgets.WidgetType
import com.gtrack.ui.automotive.missingTelemetryPermissions
import com.gtrack.ui.automotive.rememberTelemetryData
import com.gtrack.ui.automotive.rememberTelemetrySessionFlags
import com.gtrack.ui.automotive.rememberTrackState
import com.gtrack.ui.automotive.startDemoSession
import com.gtrack.ui.automotive.stopTelemetrySession
import com.gtrack.ui.automotive.toggleTelemetryRecording

private enum class PhonePage { DASHBOARD, CHRONO, CONFIG, SUMMARY }

/**
 * Affichage téléphone sans Android Auto : tableau de bord conducteur,
 * circuit & chrono, configuration et résumé de session, d'après la section 05 du mockup.
 */
@Composable
fun PhoneDriverScreen(
    onRequestPermissions: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings = rememberGtSettings()
    val telemetry = rememberTelemetryData()
    val availability = rememberMetricAvailability()
    val track = rememberTrackState()
    val groups = rememberCircuitCatalog()
    val connectionState = rememberObdConnectionState()
    val flags = rememberTelemetrySessionFlags()
    val lastMarker = rememberLastTopSynchroMs()

    var page by remember { mutableStateOf(PhonePage.DASHBOARD) }
    var showObd by remember { mutableStateOf(false) }
    var circuit by remember {
        mutableStateOf(findCircuit(groups, settings) ?: defaultCircuit(groups))
    }

    BackHandler(enabled = page != PhonePage.DASHBOARD || showObd) {
        if (showObd) showObd = false else page = PhonePage.DASHBOARD
    }

    LaunchedEffect(circuit) {
        val selected = circuit ?: return@LaunchedEffect
        settings.setCircuit(selected.info.id, selected.layout.id)
        TelemetryService.getInstance()?.selectCircuit(selected.info.id, selected.layout.id)
    }

    LaunchedEffect(flags.demoActive, flags.liveObdActive, circuit) {
        val selected = circuit ?: return@LaunchedEffect
        if (flags.demoActive || flags.liveObdActive) {
            TelemetryService.getInstance()?.selectCircuit(selected.info.id, selected.layout.id)
        }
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

    Box(
        modifier
            .fillMaxSize()
            .background(GtColors.Bg)
    ) {
        when (page) {
            PhonePage.DASHBOARD -> PhoneDashboardPage(
                telemetry = telemetry,
                availability = availability,
                settings = settings,
                onChrono = { page = PhonePage.CHRONO },
                onSettings = { page = PhonePage.CONFIG },
                onSummary = { page = PhonePage.SUMMARY },
                onTopSynchro = onTopSynchro
            )
            PhonePage.CHRONO -> PhoneChronoPage(
                telemetry = telemetry,
                track = track,
                groups = groups,
                circuit = circuit,
                onSelectCircuit = { circuit = it },
                onBack = { page = PhonePage.DASHBOARD },
                onSettings = { page = PhonePage.CONFIG },
                onSummary = { page = PhonePage.SUMMARY },
                onTopSynchro = onTopSynchro
            )
            PhonePage.CONFIG -> PhoneConfigPage(
                settings = settings,
                connectionState = connectionState,
                demoActive = flags.demoActive,
                recording = flags.recording,
                onBack = { page = PhonePage.DASHBOARD },
                onSummary = { page = PhonePage.SUMMARY },
                onOpenObd = { showObd = true },
                onToggleDemo = onToggleDemo,
                onToggleRecording = { toggleTelemetryRecording() }
            )
            PhonePage.SUMMARY -> PhoneSummaryPage(
                track = track,
                circuitName = circuit?.info?.venue ?: "Circuit",
                lastMarker = lastMarker,
                onBack = { page = PhonePage.DASHBOARD },
                onSettings = { page = PhonePage.CONFIG },
                onTopSynchro = onTopSynchro
            )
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

/** « — » tant que la voiture n'a pas fourni la mesure. */
private fun String.orDash(availability: GtMetricAvailability, type: WidgetType): String =
    if (availability.isMissing(type)) "—" else this

private fun findCircuit(groups: List<GtCircuitGroup>, settings: GtSettingsState): GtCircuit? {
    val id = settings.circuitId ?: return null
    val layoutId = settings.layoutId
    return groups.flatMap { it.circuits }.firstOrNull {
        it.info.id == id && (layoutId == null || it.layout.id == layoutId)
    }
}

// ---------------------------------------------------------------------------
// Tableau de bord téléphone (section 05, écran de gauche)
// ---------------------------------------------------------------------------

@Composable
private fun PhoneDashboardPage(
    telemetry: TelemetryData,
    availability: GtMetricAvailability,
    settings: GtSettingsState,
    onChrono: () -> Unit,
    onSettings: () -> Unit,
    onSummary: () -> Unit,
    onTopSynchro: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
            GtHeaderPhone(
                title = "G-Track / Tableau de bord",
                subtitle = "vue conducteur · 1 Hz · plein écran",
                onSettings = onSettings,
                trailing = {
                    GtBarIcon("▤", onSummary)
                }
            )

            SpeedHeroCard(telemetry, availability)

            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneMetricTile(
                    label = "Huile moteur",
                    value = "%.0f".format(telemetry.oilTempC).orDash(availability, WidgetType.OIL_TEMP),
                    unit = " °C",
                    color = tempColor(telemetry.oilTempC, settings.oilTempAlertC - 5f, settings.oilTempAlertC.toFloat()),
                    modifier = Modifier.weight(1f)
                )
                PhoneMetricTile(
                    label = "Huile boîte",
                    value = "%.0f".format(telemetry.gearboxOilTempC).orDash(availability, WidgetType.GEARBOX_OIL_TEMP),
                    unit = " °C",
                    color = tempColor(telemetry.gearboxOilTempC, settings.gearsTempAlertC - 15f, settings.gearsTempAlertC.toFloat()),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneMetricTile(
                    label = "Delta",
                    value = deltaText(telemetry.deltaChronoMs),
                    unit = "",
                    color = deltaColor(telemetry.deltaChronoMs),
                    modifier = Modifier.weight(1f)
                )
                PhoneMetricTile(
                    label = "Freins",
                    value = "%.0f".format(telemetry.brakePressureBar).orDash(availability, WidgetType.BRAKE_PRESSURE),
                    unit = " bar",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))
            GtCard(title = "Pneus (4 roues)") {
                GtTireMiniGrid(
                    tires = tiresOf(telemetry),
                    minBar = settings.tireMinBar,
                    maxBar = settings.tireMaxBar,
                    maxTempC = settings.tireTempWarnC.toFloat()
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GtOutlineButton("◎ CHRONO", onChrono, Modifier.weight(1f))
                GtOutlineButton("● TOP SYNCHRO", onTopSynchro, Modifier.weight(1f), main = true)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun SpeedHeroCard(data: TelemetryData, availability: GtMetricAvailability) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(Color(0xFF111C24), Color(0xFF0C1218))),
                androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
            )
            .border(
                1.dp,
                Color(0xFF273543),
                androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
            )
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GtLabel("Vitesse")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = "%.0f".format(data.speedKmh).orDash(availability, WidgetType.SPEED),
                color = GtColors.White,
                fontSize = 52.sp,
                fontWeight = FontWeight(850),
                letterSpacing = (-2.5f).sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Text(
                text = "km/h",
                color = GtColors.Muted,
                fontSize = 16.sp,
                modifier = Modifier.padding(start = 5.dp, bottom = 6.dp)
            )
        }
        GtLabel(
            "Régime ${"%,d".format(data.rpm).replace(',', ' ').orDash(availability, WidgetType.RPM)} tr/min",
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

@Composable
private fun PhoneMetricTile(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    color: Color = GtColors.Text
) {
    Column(
        modifier
            .background(GtColors.PanelCell, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .border(
                1.dp,
                GtColors.CellBorder,
                androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
            )
            .padding(9.dp)
    ) {
        GtLabel(label, fontSize = 9)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                color = color,
                fontSize = 26.sp,
                fontWeight = GtType.extraBold,
                letterSpacing = (-1).sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            if (unit.isNotBlank()) {
                Text(
                    unit, color = GtColors.Muted, fontSize = 10.sp,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Circuit & chrono téléphone (section 05, écran de droite)
// ---------------------------------------------------------------------------

@Composable
private fun PhoneChronoPage(
    telemetry: TelemetryData,
    track: TrackState,
    groups: List<GtCircuitGroup>,
    circuit: GtCircuit?,
    onSelectCircuit: (GtCircuit) -> Unit,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onSummary: () -> Unit,
    onTopSynchro: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
            GtHeaderPhone(
                title = "G-Track / Circuit & chrono",
                subtitle = "tracé réel · secteurs · tour optimal",
                onBack = onBack,
                onSettings = onSettings,
                trailing = {
                    GtBarIcon("▤", onSummary)
                }
            )

            GtCircuitMapCard(
                groups = groups,
                circuit = circuit,
                telemetry = telemetry,
                track = track,
                onSelect = onSelectCircuit,
                mapHeight = 190
            )

            Spacer(Modifier.height(10.dp))

            GtCard {
                GtLabel("Tour en cours")
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = formatSeconds(track.currentLapMs.takeIf { it > 0L } ?: telemetry.lapTimeMs),
                        color = GtColors.White,
                        fontSize = 34.sp,
                        fontWeight = GtType.extraBold,
                        letterSpacing = (-1.5f).sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    GtChip("%02d / %d".format(track.lapCount, track.targetLapCount), selected = true)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(GtColors.Line))
                GtKpiRow("Secteurs") {
                    Text(
                        sectorDisplay(track).joinToString(" · ") { it.value },
                        color = GtColors.Muted,
                        fontSize = 10.sp
                    )
                }
                GtKpiRow("Optimal théorique") {
                    Text(
                        optimalLap(track),
                        color = GtColors.Violet,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                GtKpiRow("Δ / meilleur") {
                    Text(
                        optimalDelta(track),
                        color = GtColors.Green,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GtOutlineButton("◉ RACEBOX 25 Hz", {}, Modifier.weight(1f))
                GtOutlineButton("● TOP SYNCHRO", onTopSynchro, Modifier.weight(1f), main = true)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Configuration (section 04, écran de gauche)
// ---------------------------------------------------------------------------

@Composable
private fun PhoneConfigPage(
    settings: GtSettingsState,
    connectionState: ObdConnectionState?,
    demoActive: Boolean,
    recording: Boolean,
    onBack: () -> Unit,
    onSummary: () -> Unit,
    onOpenObd: () -> Unit,
    onToggleDemo: () -> Unit,
    onToggleRecording: () -> Unit
) {
    GtConfigScreen(
        settings = settings,
        connectionState = connectionState,
        demoActive = demoActive,
        recording = recording,
        onBack = onBack,
        onOpenObd = onOpenObd,
        onToggleDemo = onToggleDemo,
        onToggleRecording = onToggleRecording,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 18.dp)
    )
}

// ---------------------------------------------------------------------------
// Résumé (section 04, écran de droite)
// ---------------------------------------------------------------------------

@Composable
private fun PhoneSummaryPage(
    track: TrackState,
    circuitName: String,
    lastMarker: Long?,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onTopSynchro: () -> Unit
) {
    GtSessionSummaryScreen(
        track = track,
        circuitName = circuitName,
        lastMarkerMs = lastMarker,
        onBack = onBack,
        onTopSynchro = onTopSynchro,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 18.dp)
    )
}

// ---------------------------------------------------------------------------

private fun tempColor(value: Float, warn: Float, alert: Float): Color = when {
    value >= alert -> GtColors.Red
    value >= warn -> GtColors.Amber
    else -> GtColors.Text
}

private fun deltaText(ms: Long): String {
    if (ms == 0L) return "0.00"
    return (if (ms >= 0) "+" else "−") + formatSeconds(kotlin.math.abs(ms))
}

private fun deltaColor(ms: Long): Color = when {
    ms < -200 -> GtColors.Green
    ms > 200 -> GtColors.Red
    else -> GtColors.Text
}
