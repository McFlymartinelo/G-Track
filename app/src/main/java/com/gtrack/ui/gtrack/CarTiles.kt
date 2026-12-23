package com.gtrack.ui.gtrack

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.telemetry.TelemetryData
import com.gtrack.track.TrackState

/** true sur l'écran de la voiture : moins de hauteur, chiffres plus gros. */
val LocalCarScreen = staticCompositionLocalOf { false }

/** Cadran à gauche, valeur en grand à droite. */
@Composable
internal fun CarDialTile(
    label: String,
    value: String,
    unit: String,
    fraction: Float,
    modifier: Modifier,
    mode: GtDialMode = GtDialMode.NORMAL
) {
    val alert = mode == GtDialMode.RED
    val warn = mode == GtDialMode.AMBER
    val color = when (mode) {
        GtDialMode.RED -> GtColors.Red
        GtDialMode.AMBER -> GtColors.Amber
        else -> GtColors.White
    }
    GtTile(modifier, alert = alert, warn = warn) {
        GtLabel(label, color = if (alert || warn) color else GtColors.Muted, fontSize = 11)
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            GtDial(fraction = fraction, mode = mode, modifier = Modifier.size(58.dp))
            Column(horizontalAlignment = Alignment.End) {
                BigNumber(value, color, if (value.length > 4) 34 else 46)
                Text(unit, color = GtColors.Muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun CarTiresTile(data: TelemetryData, settings: GtSettingsState, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Pneus · bar", fontSize = 11)
        Row(
            Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tiresOf(data).forEach { tire ->
                val state = tireState(
                    tire, settings.tireMinBar, settings.tireMaxBar, settings.tireTempWarnC.toFloat()
                )
                val color = when (state) {
                    GtTireState.ALERT -> GtColors.Red
                    GtTireState.WARN -> GtColors.Amber
                    GtTireState.NORMAL -> GtColors.White
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .background(GtColors.PanelAlt, RoundedCornerShape(9.dp)),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(tire.position, color = GtColors.Muted, fontSize = 11.sp, lineHeight = 13.sp)
                    BigNumber(if (tire.pressureBar <= 0f) "—" else "%.2f".format(tire.pressureBar), color, 25)
                    Text(
                        if (tire.tempC <= 0f) "— °C" else "%.0f °C".format(tire.tempC),
                        color = GtColors.Muted, fontSize = 12.sp, lineHeight = 14.sp
                    )
                }
            }
        }
    }
}

@Composable
internal fun CarChronoPage(telemetry: TelemetryData, track: TrackState, circuit: GtCircuit?) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.weight(0.8f).fillMaxHeight()
                .background(GtColors.Panel, RoundedCornerShape(10.dp)).padding(8.dp)
        ) {
            GtCircuitMap(circuit, telemetry, track, Modifier.weight(1f).fillMaxWidth())
            Text(
                circuit?.info?.venue ?: "Aucun circuit",
                color = GtColors.Muted, fontSize = 12.sp, maxLines = 1,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GtTile(Modifier.weight(1.3f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    GtLabel("Tour en cours", fontSize = 11)
                    GtLabel(
                        if (track.lapCount > 0) "Tour ${track.lapCount}" else "Attend la ligne",
                        color = if (track.lapCount > 0) GtColors.Green else GtColors.Amber,
                        fontSize = 11
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    BigNumber(formatSeconds(track.currentLapMs), GtColors.White, 56)
                }
            }
            Row(Modifier.weight(0.85f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sectorDisplay(track).forEachIndexed { index, sector ->
                    CarStat("S${index + 1}", sector.value,
                        if (sector.isBest) GtColors.Violet else GtColors.White, Modifier.weight(1f))
                }
            }
            Row(Modifier.weight(0.85f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CarStat("Meilleur", track.bestLapMs?.let { formatSeconds(it) } ?: "—",
                    GtColors.Green, Modifier.weight(1f))
                CarStat("Optimal", optimalLap(track), GtColors.Violet, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CarStat(label: String, value: String, color: Color, modifier: Modifier) {
    Column(
        modifier.fillMaxHeight().background(GtColors.Panel, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        GtLabel(label, fontSize = 11)
        BigNumber(value, color, 22)
    }
}

@Composable
private fun BigNumber(text: String, color: Color, size: Int) = Text(
    text, color = color, fontSize = size.sp, lineHeight = (size * 1.05f).sp,
    fontWeight = GtType.extraBold, letterSpacing = (-0.03f * size).sp, maxLines = 1,
    style = TextStyle(fontFeatureSettings = "tnum")
)
