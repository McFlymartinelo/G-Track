package com.gtrack.ui.gtrack

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.obd.ObdConnectionState
import com.gtrack.telemetry.TelemetryService
import com.gtrack.ui.automotive.TelemetrySessionFlags
import com.gtrack.ui.automotive.rememberTelemetryData
import com.gtrack.ui.automotive.rememberTelemetrySessionFlags
import com.gtrack.ui.automotive.rememberTrackState

/** Zone (en pixels) qu'Android Auto laisse toujours visible. */
data class CarSafeArea(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

private const val DESIGN_WIDTH_DP = 600f
private const val DESIGN_HEIGHT_DP = 330f

/**
 * Les 3 pages de jauges sur l'écran de la voiture. Android Auto fournit les boutons :
 * cette vue ne fait que dessiner.
 */
@Composable
fun CarGaugeContent(pageIndex: Int, area: CarSafeArea) {
    // Échelle calée sur la place disponible, pour rester lisible de 800×480 à 1920×720.
    val scale = minOf(area.width / DESIGN_WIDTH_DP, area.height / DESIGN_HEIGHT_DP).coerceAtLeast(0.5f)
    MaterialTheme(colorScheme = darkColorScheme(background = GtColors.Bg, surface = GtColors.Panel)) {
        CompositionLocalProvider(
            LocalDensity provides Density(scale, 1f),
            LocalCarScreen provides true,
            LocalMetricAvailability provides rememberMetricAvailability()
        ) {
            Box(Modifier.fillMaxSize().background(GtColors.Bg)) {
                with(LocalDensity.current) {
                    Box(
                        Modifier
                            .padding(start = area.left.toDp(), top = area.top.toDp())
                            .size(area.width.toDp(), area.height.toDp())
                    ) { CarPages(pageIndex) }
                }
            }
        }
    }
}

@Composable
private fun CarPages(pageIndex: Int) {
    val settings = rememberLiveGtSettings()
    val telemetry = rememberTelemetryData()
    val track = rememberTrackState()
    val flags = rememberTelemetrySessionFlags()
    val connection = rememberObdConnectionState()
    val groups = rememberCircuitCatalog()
    val circuit = remember(settings, groups) {
        findSavedCircuit(groups, settings) ?: defaultCircuit(groups)
    }

    // La session peut être lancée depuis la voiture, téléphone verrouillé.
    LaunchedEffect(circuit, flags.demoActive, flags.liveObdActive) {
        circuit?.let { TelemetryService.getInstance()?.selectCircuit(it.info.id, it.layout.id) }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
        CarStatusBar(pageIndex, flags, connection)
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
            when {
                !flags.serviceRunning -> CarNoSession()
                pageIndex == 0 -> AaPilotagePage(telemetry, settings)
                pageIndex == 1 -> AaTemperaturePage(telemetry, settings)
                else -> CarChronoPage(telemetry, track, circuit)
            }
        }
    }
}

@Composable
private fun CarStatusBar(pageIndex: Int, flags: TelemetrySessionFlags, connection: ObdConnectionState?) {
    val (label, color) = when {
        !flags.serviceRunning -> "AUCUNE SESSION" to GtColors.Muted
        flags.demoActive -> "DÉMO · VALEURS FICTIVES" to GtColors.Amber
        connection == ObdConnectionState.CONNECTED -> "OBD CONNECTÉ" to GtColors.Green
        connection == ObdConnectionState.CONNECTING -> "OBD CONNEXION…" to GtColors.Amber
        else -> "OBD DÉCONNECTÉ" to GtColors.Red
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GtBrand()
        Text(
            "${AA_PAGES[pageIndex].uppercase()} (${pageIndex + 1}/${AA_PAGES.size})",
            color = GtColors.Muted,
            fontSize = 12.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        if (flags.recording) {
            Text("● REC", color = GtColors.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun CarNoSession() {
    Column(
        Modifier.fillMaxSize().background(GtColors.Panel, RoundedCornerShape(10.dp)).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Aucune session en cours", color = GtColors.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(
            "Appuie sur ▶ pour démarrer",
            color = GtColors.Muted,
            fontSize = 17.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/** Réglages relus dès que le téléphone les modifie (seuils, widgets, circuit). */
@Composable
private fun rememberLiveGtSettings(): GtSettingsState {
    val context = LocalContext.current.applicationContext
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences(GtPreferences.FILE, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> version++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return remember(version) { GtSettingsState(GtPreferences(context)) }
}

/** Tuile affichée quand la voiture n'a pas (encore) fourni la mesure. */
@Composable
internal fun GtMissingTile(label: String, unsupported: Boolean, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel(label)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("—", color = Color(0xFF546374), fontSize = 44.sp, fontWeight = GtType.black)
        }
        Text(
            if (unsupported) "non fourni par la voiture" else "en attente",
            color = GtColors.Muted,
            fontSize = 11.sp,
            maxLines = 1
        )
    }
}
