package com.gtrack.ui.gtrack

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.diagnostic.DiagnosticReport
import com.gtrack.obd.ObdConnectionState
import kotlinx.coroutines.launch
import com.gtrack.widgets.WidgetType

@Composable
fun GtConfigScreen(
    settings: GtSettingsState,
    connectionState: ObdConnectionState?,
    demoActive: Boolean,
    recording: Boolean,
    onBack: (() -> Unit)? = null,
    onOpenObd: () -> Unit,
    onToggleDemo: () -> Unit,
    onToggleRecording: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    Box(modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
        ) {
            GtHeaderPhone(
                title = "G-Track / Configuration",
                subtitle = "pages Android Auto · widgets · seuils · appareils",
                onBack = onBack,
                trailing = {
                    GtChip(
                        label = if (demoActive) "● DÉMO" else "○ DÉMO",
                        selected = demoActive,
                        onClick = onToggleDemo
                    )
                }
            )

            GtCard(title = "Page 1 · Pilotage") {
                GtPageEditor(
                    widgets = settings.page1,
                    wideSlot = -1,
                    onMove = { slot, delta -> settings.moveWidget(1, slot, delta) },
                    onPick = { slot -> picker = 1 to slot },
                    onReset = { settings.resetPage(1) }
                )
            }
            Spacer(Modifier.height(10.dp))
            GtCard(title = "Page 2 · Pneus & températures") {
                GtPageEditor(
                    widgets = settings.page2,
                    wideSlot = GtWidgets.PAGE2_WIDE_SLOT,
                    onMove = { slot, delta -> settings.moveWidget(2, slot, delta) },
                    onPick = { slot -> picker = 2 to slot },
                    onReset = { settings.resetPage(2) }
                )
            }
            Spacer(Modifier.height(10.dp))
            GtCard(title = "Seuils d'alerte") {
                GtThresholdSlider(
                    label = "Huile moteur",
                    valueText = "${settings.oilTempAlertC} °C",
                    fraction = ((settings.oilTempAlertC - 80f) / 50f).coerceIn(0f, 1f),
                    color = GtColors.Red
                ) { fraction ->
                    settings.setOilTempAlert((80 + fraction * 50).toInt())
                }
                Spacer(Modifier.height(12.dp))
                GtThresholdSlider(
                    label = "Liquide de refroidissement",
                    valueText = "${settings.waterTempAlertC} °C",
                    fraction = ((settings.waterTempAlertC - 60f) / 55f).coerceIn(0f, 1f),
                    color = GtColors.Red
                ) { fraction ->
                    settings.setWaterTempAlert((60 + fraction * 55).toInt())
                }
                Spacer(Modifier.height(12.dp))
                GtThresholdSlider(
                    label = "Pression pneu",
                    valueText = "%.1f – %.1f bar".format(settings.tireMinBar, settings.tireMaxBar),
                    fraction = 0.60f,
                    color = GtColors.Amber,
                    onFraction = null
                )
            }
            Spacer(Modifier.height(10.dp))
            GtCard(title = "Appareils") {
                DeviceRow(
                    name = "RaceBox Mini S",
                    status = "○ pas encore prise en charge",
                    color = GtColors.Muted
                )
                DeviceRow(
                    name = "ELM327 · BLE",
                    status = when (connectionState) {
                        ObdConnectionState.CONNECTED -> "● connecté"
                        ObdConnectionState.CONNECTING, ObdConnectionState.SCANNING -> "● connexion…"
                        ObdConnectionState.ERROR -> "● erreur"
                        else -> "○ non connecté"
                    },
                    color = when (connectionState) {
                        ObdConnectionState.CONNECTED -> GtColors.Green
                        ObdConnectionState.CONNECTING, ObdConnectionState.SCANNING -> GtColors.Amber
                        ObdConnectionState.ERROR -> GtColors.Red
                        else -> GtColors.Muted
                    },
                    onClick = onOpenObd
                )
                DeviceRow(
                    name = "Profil véhicule",
                    status = settings.vehicleName,
                    color = GtColors.Text
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GtOutlineButton(
                    label = if (demoActive) "■ ARRÊTER LA DÉMO" else "▶ DÉMARRER LA DÉMO",
                    onClick = onToggleDemo,
                    modifier = Modifier.weight(1f)
                )
                GtOutlineButton(
                    label = if (recording) "■ STOP REC" else "● REC",
                    onClick = onToggleRecording,
                    main = recording,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            GtOutlineButton(
                label = "CONFIGURER L'ADAPTATEUR OBD",
                onClick = onOpenObd,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            GtOutlineButton(
                label = "ENVOYER LE DIAGNOSTIC",
                onClick = { scope.launch { DiagnosticReport.share(context) } },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(18.dp))
        }

        picker?.let { (page, slot) ->
            val widgets = if (page == 1) settings.page1 else settings.page2
            GtWidgetPickerDialog(
                current = widgets.getOrNull(slot),
                onSelect = { type ->
                    settings.setWidget(page, slot, type)
                    picker = null
                },
                onDismiss = { picker = null }
            )
        }
    }
}

@Composable
private fun GtPageEditor(
    widgets: List<WidgetType>,
    wideSlot: Int,
    onMove: (Int, Int) -> Unit,
    onPick: (Int) -> Unit,
    onReset: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Réordonnez avec ↑ ↓ · touchez ✎ pour changer",
            color = GtColors.Muted,
            fontSize = 9.sp,
            modifier = Modifier.weight(1f)
        )
        GtChip("RÉINITIALISER", selected = false, onClick = onReset)
    }
    widgets.forEachIndexed { index, type ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                (index + 1).toString().padStart(2, '0'),
                color = GtColors.MutedDark,
                fontSize = 9.sp,
                modifier = Modifier.width(20.dp)
            )
            Column(Modifier.weight(1f)) {
                Text(
                    gtWidgetLabel(type),
                    color = GtColors.Text,
                    fontSize = 11.sp,
                    maxLines = 1
                )
                if (index == wideSlot) {
                    Text(
                        "LARGE · 2 COLONNES",
                        color = GtColors.Cyan,
                        fontSize = 8.sp,
                        letterSpacing = 0.8.sp
                    )
                }
            }
            GtBarIcon("↑", { onMove(index, -1) }, enabled = index > 0)
            Spacer(Modifier.width(4.dp))
            GtBarIcon("↓", { onMove(index, 1) }, enabled = index < widgets.lastIndex)
            Spacer(Modifier.width(4.dp))
            GtBarIcon("✎", { onPick(index) })
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(GtColors.Line))
    }
}

@Composable
private fun GtThresholdSlider(
    label: String,
    valueText: String,
    fraction: Float,
    color: Color,
    onFraction: ((Float) -> Unit)?
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = GtColors.Muted, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            Text(
                valueText, color = GtColors.Text, fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(18.dp)
                .then(
                    if (onFraction != null) {
                        Modifier
                            .pointerInput(onFraction) {
                                detectTapGestures { offset ->
                                    onFraction(
                                        (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    )
                                }
                            }
                            .pointerInput(onFraction) {
                                detectHorizontalDragGestures { change, _ ->
                                    change.consume()
                                    onFraction(
                                        (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    )
                                }
                            }
                    } else Modifier
                ),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color(0xFF1C2530))
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(5.dp))
                        .background(color)
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    name: String,
    status: String,
    color: Color,
    onClick: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.pointerInput(onClick) {
                        detectTapGestures { onClick() }
                    }
                } else Modifier
            )
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, color = GtColors.Text, fontSize = 11.sp)
        Text(status, color = color, fontSize = 11.sp)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(GtColors.Line))
}
