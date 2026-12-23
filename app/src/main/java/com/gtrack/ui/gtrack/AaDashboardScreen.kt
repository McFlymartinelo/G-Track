package com.gtrack.ui.gtrack

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.obd.MetricStatus
import com.gtrack.telemetry.TelemetryData
import com.gtrack.telemetry.TelemetryService
import com.gtrack.track.TrackState
import com.gtrack.ui.automotive.rememberTelemetryData
import com.gtrack.ui.automotive.rememberTelemetrySessionFlags
import com.gtrack.ui.automotive.rememberTrackState
import com.gtrack.widgets.WidgetType
import kotlinx.coroutines.launch

/** Mesures à cadran, présentées autrement sur l'écran de la voiture. */
private val CAR_DIALS = setOf(
    WidgetType.OIL_PRESSURE, WidgetType.TURBO_PRESSURE, WidgetType.INTAKE_PRESSURE,
    WidgetType.ATMO_PRESSURE, WidgetType.ENGINE_LOAD, WidgetType.TORQUE, WidgetType.FUEL_LEVEL,
    WidgetType.BATT_VOLT, WidgetType.BATT_CURRENT, WidgetType.BATT_SOC, WidgetType.STEERING
)

internal val AA_PAGES = listOf(
    "Pilotage",
    "Températures & pneus",
    "Circuit & chrono"
)

/**
 * Les 3 pages Android Auto / AAOS du mockup v2 (grille 3×2, 3 colonnes).
 * La page 3 reprend le panneau « Circuit & chrono » du mockup.
 */
@Composable
fun AaDashboardScreen(
    modifier: Modifier = Modifier,
    settings: GtSettingsState = rememberGtSettings(),
    onOpenSettings: () -> Unit = {},
    onOpenSummary: () -> Unit = {}
) {
    val telemetry = rememberTelemetryData()
    val track = rememberTrackState()
    val flags = rememberTelemetrySessionFlags()
    val groups = rememberCircuitCatalog()
    var circuit by remember {
        mutableStateOf(findSavedCircuit(groups, settings) ?: defaultCircuit(groups))
    }
    val availability = rememberMetricAvailability()
    val pager = rememberPagerState(pageCount = { AA_PAGES.size })
    val scope = rememberCoroutineScope()
    val page = pager.currentPage

    // Relancé au démarrage d'une session : le service n'existe pas forcément avant.
    LaunchedEffect(circuit, flags.demoActive, flags.liveObdActive) {
        val selected = circuit ?: return@LaunchedEffect
        settings.setCircuit(selected.info.id, selected.layout.id)
        TelemetryService.getInstance()?.selectCircuit(selected.info.id, selected.layout.id)
    }

    fun go(delta: Int) {
        val target = (page + delta + AA_PAGES.size) % AA_PAGES.size
        scope.launch { pager.animateScrollToPage(target) }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Color(0xFF0D1117), GtColors.Bg)))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        GtTopBar(
            pageTitle = AA_PAGES[page],
            pageIndex = page + 1,
            pageCount = AA_PAGES.size,
            onPrev = { go(-1) },
            onNext = { go(1) },
            onSettings = onOpenSettings,
            onSummary = onOpenSummary
        )

        HorizontalPager(
            state = pager,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 14.dp),
            beyondViewportPageCount = 1
        ) { index ->
            when (index) {
                0 -> CompositionLocalProvider(LocalMetricAvailability provides availability) {
                    AaPilotagePage(telemetry, settings)
                }
                1 -> CompositionLocalProvider(LocalMetricAvailability provides availability) {
                    AaTemperaturePage(telemetry, settings)
                }
                else -> AaChronoPage(
                    telemetry = telemetry,
                    track = track,
                    groups = groups,
                    circuit = circuit,
                    onSelectCircuit = { selected ->
                        circuit = selected
                    }
                )
            }
        }
    }
}

internal fun findSavedCircuit(groups: List<GtCircuitGroup>, settings: GtSettingsState): GtCircuit? {
    val id = settings.circuitId ?: return null
    val layoutId = settings.layoutId
    return groups.flatMap { it.circuits }.firstOrNull {
        it.info.id == id && (layoutId == null || it.layout.id == layoutId)
    }
}

@Composable
internal fun AaPilotagePage(data: TelemetryData, settings: GtSettingsState) {
    AaConfiguredPage(
        widgets = settings.page1,
        data = data,
        settings = settings,
        wideSlot = -1
    )
}

@Composable
internal fun AaTemperaturePage(data: TelemetryData, settings: GtSettingsState) {
    AaConfiguredPage(
        widgets = settings.page2,
        data = data,
        settings = settings,
        wideSlot = GtWidgets.PAGE2_WIDE_SLOT
    )
}

@Composable
private fun AaConfiguredPage(
    widgets: List<WidgetType>,
    data: TelemetryData,
    settings: GtSettingsState,
    wideSlot: Int
) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) { index ->
                AaConfiguredTile(
                    type = widgets.getOrElse(index) { WidgetType.SPEED },
                    data = data,
                    settings = settings,
                    wide = false,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (wideSlot == GtWidgets.PAGE2_WIDE_SLOT) {
                AaConfiguredTile(
                    type = widgets.getOrElse(3) { WidgetType.TIRE_QUICK },
                    data = data,
                    settings = settings,
                    wide = true,
                    modifier = Modifier.weight(2f)
                )
                AaConfiguredTile(
                    type = widgets.getOrElse(4) { WidgetType.TIRE_TEMP_FL },
                    data = data,
                    settings = settings,
                    wide = false,
                    modifier = Modifier.weight(1f)
                )
            } else {
                repeat(3) { offset ->
                    val index = 3 + offset
                    AaConfiguredTile(
                        type = widgets.getOrElse(index) { WidgetType.DELTA_CHRONO },
                        data = data,
                        settings = settings,
                        wide = false,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AaConfiguredTile(
    type: WidgetType,
    data: TelemetryData,
    settings: GtSettingsState,
    wide: Boolean,
    modifier: Modifier
) {
    val status = LocalMetricAvailability.current.statusOf(type)
    if (status == MetricStatus.NEVER || status == MetricStatus.UNSUPPORTED) {
        GtMissingTile(typeLabel(type), status == MetricStatus.UNSUPPORTED, modifier)
        return
    }
    AaMeasuredTile(
        type, data, settings, wide,
        // Valeur ancienne : grisée, pour ne pas la prendre pour une mesure actuelle.
        if (status == MetricStatus.STALE) modifier.alpha(0.4f) else modifier
    )
}

@Composable
private fun AaMeasuredTile(
    type: WidgetType,
    data: TelemetryData,
    settings: GtSettingsState,
    wide: Boolean,
    modifier: Modifier
) {
    if (LocalCarScreen.current) {
        val dial = type == WidgetType.SPEED || GtWidgets.isTemperature(type) || type in CAR_DIALS
        if (dial) {
            CarDialTile(
                label = typeLabel(type),
                value = GtWidgets.valueText(type, data),
                unit = GtWidgets.unitText(type),
                fraction = type.fraction(data),
                modifier = modifier,
                mode = temperatureMode(type, type.value(data), settings)
            )
            return
        }
        if (wide && GtWidgets.isTireWidget(type)) {
            CarTiresTile(data, settings, modifier)
            return
        }
    }
    when (type) {
        WidgetType.SPEED -> SpeedTile(data, modifier)
        WidgetType.RPM -> RpmTile(data, modifier)
        WidgetType.OIL_PRESSURE -> OilPressureTile(data, modifier)
        WidgetType.THROTTLE, WidgetType.PEDAL -> PedalTile(data, modifier)
        WidgetType.BRAKE_PRESSURE -> BrakeTile(data, modifier)
        WidgetType.DELTA_CHRONO -> DeltaTile(data, modifier)
        WidgetType.LAP_TIME -> LapTimeTile(data, modifier)
        WidgetType.GEAR, WidgetType.GEAR_PRE -> GearTile(type, data, modifier)
        WidgetType.TIRE_TEMP_FL -> TireTempMaxTile(data, settings, modifier)
        else -> when {
            GtWidgets.isTireWidget(type) -> {
                if (wide) WideTiresTile(data, settings, modifier)
                else CompactTiresTile(data, settings, modifier)
            }
            GtWidgets.isTemperature(type) -> TemperatureWidgetTile(type, data, settings, modifier)
            else -> GenericGaugeTile(type, data, modifier)
        }
    }
}

@Composable
private fun LapTimeTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Tour en cours")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDialValue(
                value = formatSeconds(data.lapTimeMs),
                unit = "",
                valueSize = 34
            )
        }
    }
}

@Composable
private fun GearTile(type: WidgetType, data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel(typeLabel(type))
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                GtWidgets.valueText(type, data),
                color = GtColors.White,
                fontSize = 64.sp,
                fontWeight = GtType.black,
                letterSpacing = (-2).sp
            )
        }
    }
}

@Composable
private fun GenericGaugeTile(type: WidgetType, data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel(typeLabel(type))
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDial(
                fraction = type.fraction(data),
                modifier = Modifier.fillMaxHeight().aspectRatio(1f).padding(vertical = 2.dp)
            )
        }
        GtDialValue(
            value = GtWidgets.valueText(type, data),
            unit = GtWidgets.unitText(type),
            valueSize = if (GtWidgets.valueText(type, data).length > 5) 28 else 36
        )
    }
}

@Composable
private fun TemperatureWidgetTile(
    type: WidgetType,
    data: TelemetryData,
    settings: GtSettingsState,
    modifier: Modifier
) {
    val value = type.value(data)
    val mode = temperatureMode(type, value, settings)
    val alert = mode == GtDialMode.RED
    val warn = mode == GtDialMode.AMBER
    val labelColor = when {
        alert -> GtColors.Red
        warn -> GtColors.Amber
        else -> GtColors.Muted
    }
    val status = when {
        type == WidgetType.WATER_TEMP -> ""
        alert -> " ● CRITIQUE"
        warn -> " ● ATTENTION"
        else -> ""
    }
    GtTile(modifier = modifier, alert = alert, warn = warn) {
        GtLabel(typeLabel(type) + status, color = labelColor)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDial(
                fraction = type.fraction(data),
                mode = mode,
                modifier = Modifier.fillMaxHeight().aspectRatio(1f).padding(vertical = 2.dp)
            )
        }
        GtDialValue(
            value = GtWidgets.valueText(type, data),
            unit = GtWidgets.unitText(type),
            color = when {
                alert -> GtColors.Red
                warn -> GtColors.Amber
                else -> GtColors.White
            }
        )
    }
}

private fun temperatureMode(
    type: WidgetType,
    value: Float,
    settings: GtSettingsState
): GtDialMode = when (type) {
    WidgetType.OIL_TEMP -> when {
        value >= settings.oilTempAlertC -> GtDialMode.RED
        value >= settings.oilTempAlertC - 5 -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    WidgetType.GEARBOX_OIL_TEMP -> when {
        value >= settings.gearsTempAlertC -> GtDialMode.RED
        value >= settings.gearsTempAlertC - 15 -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    WidgetType.WATER_TEMP -> when {
        value >= settings.waterTempAlertC -> GtDialMode.RED
        value >= settings.waterTempAlertC - 3 -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    WidgetType.CAT_TEMP -> when {
        value >= 700f -> GtDialMode.RED
        value >= 600f -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    WidgetType.EGT -> when {
        value >= 750f -> GtDialMode.RED
        value >= 650f -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    WidgetType.BATT_TEMP -> when {
        value >= 60f -> GtDialMode.RED
        value >= 50f -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    WidgetType.INTAKE_TEMP -> when {
        value >= 60f -> GtDialMode.RED
        value >= 50f -> GtDialMode.AMBER
        else -> GtDialMode.NORMAL
    }
    else -> GtDialMode.NORMAL
}

@Composable
private fun WideTiresTile(
    data: TelemetryData,
    settings: GtSettingsState,
    modifier: Modifier
) {
    val tires = tiresOf(data)
    GtTile(modifier) {
        GtLabel("Pneus — pression & température (4 roues)")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtTireGrid(
                tires = tires,
                minBar = settings.tireMinBar,
                maxBar = settings.tireMaxBar,
                maxTempC = settings.tireTempWarnC.toFloat()
            )
        }
        Text(
            "Rouge = pression hors plage · Ambre = température élevée",
            color = GtColors.Muted,
            fontSize = 9.sp,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CompactTiresTile(
    data: TelemetryData,
    settings: GtSettingsState,
    modifier: Modifier
) {
    GtTile(modifier) {
        GtLabel("Pneus")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtTireMiniGrid(
                tires = tiresOf(data),
                minBar = settings.tireMinBar,
                maxBar = settings.tireMaxBar,
                maxTempC = settings.tireTempWarnC.toFloat()
            )
        }
    }
}

@Composable
private fun TireTempMaxTile(
    data: TelemetryData,
    settings: GtSettingsState,
    modifier: Modifier
) {
    val tires = tiresOf(data)
    val maxTireTemp = tires.maxOfOrNull { it.tempC } ?: 0f
    val maxPos = tires.maxByOrNull { it.tempC }?.position ?: "—"
    val tireWarn = maxTireTemp >= settings.tireTempWarnC
    GtTile(modifier = modifier, warn = tireWarn, alert = false) {
        GtLabel(
            if (tireWarn) "Temp. pneu max ● ATTENTION" else "Temp. pneu max",
            color = if (tireWarn) GtColors.Amber else GtColors.Muted
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (maxTireTemp <= 0f) "--" else "%.0f".format(maxTireTemp),
                    color = if (tireWarn) GtColors.Amber else GtColors.White,
                    fontSize = 46.sp,
                    fontWeight = GtType.extraBold,
                    letterSpacing = (-2).sp
                )
                Text(
                    "°C — ${tirePositionName(maxPos)}",
                    color = GtColors.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 5.dp, bottom = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun typeLabel(type: WidgetType): String = gtWidgetLabel(type)

@Composable
private fun SpeedTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Vitesse")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDial(
                fraction = data.speedKmh / 255f,
                modifier = Modifier.fillMaxHeight().aspectRatio(1f).padding(vertical = 2.dp)
            )
        }
        GtDialValue("%.0f".format(data.speedKmh), "km/h")
    }
}

@Composable
private fun RpmTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Régime")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtLedBar(rpm = data.rpm, modifier = Modifier.padding(top = 8.dp))
        }
        GtDialValue("%,d".format(data.rpm).replace(',', ' '), "tr/min")
    }
}

@Composable
private fun OilPressureTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Pression huile")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDial(
                fraction = data.oilPressureBar / 8f,
                modifier = Modifier.fillMaxHeight().aspectRatio(1f).padding(vertical = 2.dp)
            )
        }
        GtDialValue("%.1f".format(data.oilPressureBar), "bar")
    }
}

@Composable
private fun PedalTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Papillon / pédale")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDualBars(
                rows = listOf(
                    Triple("Papillon", data.throttlePercent, "${data.throttlePercent.toInt()} %"),
                    Triple("Pédale", data.pedalPercent, "${data.pedalPercent.toInt()} %")
                ),
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
}

@Composable
private fun BrakeTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Pression freins")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtLinearGauge(
                fraction = data.brakePressureBar / 50f,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
        GtDialValue("%.0f".format(data.brakePressureBar), "bar")
    }
}

@Composable
private fun DeltaTile(data: TelemetryData, modifier: Modifier) {
    GtTile(modifier) {
        GtLabel("Delta chrono")
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDeltaValue(ms = data.deltaChronoMs)
        }
    }
}

@Composable
private fun TemperatureDialTile(
    label: String,
    value: Float,
    suffix: String,
    fraction: Float,
    mode: GtDialMode,
    alert: Boolean,
    warn: Boolean,
    modifier: Modifier,
    showStatus: Boolean = true
) {
    val labelColor = when {
        alert -> GtColors.Red
        warn -> GtColors.Amber
        else -> GtColors.Muted
    }
    val suffixText = when {
        !showStatus -> ""
        alert -> " ● CRITIQUE"
        warn -> " ● ATTENTION"
        else -> ""
    }
    GtTile(modifier = modifier, alert = alert, warn = warn) {
        GtLabel(label + suffixText, color = labelColor)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            GtDial(
                fraction = fraction,
                mode = mode,
                modifier = Modifier.fillMaxHeight().aspectRatio(1f).padding(vertical = 2.dp)
            )
        }
        GtDialValue(
            value = "%.0f".format(value),
            unit = suffix,
            color = when {
                alert -> GtColors.Red
                warn -> GtColors.Amber
                else -> GtColors.White
            }
        )
    }
}

@Composable
private fun AaChronoPage(
    telemetry: TelemetryData,
    track: TrackState,
    groups: List<GtCircuitGroup>,
    circuit: GtCircuit?,
    onSelectCircuit: (GtCircuit) -> Unit
) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(
            Modifier.weight(1f).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(GtColors.Panel, RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                GtCircuitTabs(
                    groups = groups,
                    selected = circuit,
                    onSelect = onSelectCircuit,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                GtCircuitMap(
                    circuit = circuit,
                    telemetry = telemetry,
                    track = track,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
                GtCircuitInfo(circuit, Modifier.padding(top = 8.dp))
            }
            GtSourceChips(raceBox = false)
        }

        Column(
            Modifier.weight(1f).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            GtLabel("Tour en cours")
            Text(
                text = if (telemetry.lapTimeMs > 0L) formatSeconds(telemetry.lapTimeMs)
                else formatSeconds(track.currentLapMs),
                color = GtColors.White,
                fontSize = 54.sp,
                fontWeight = GtType.black,
                letterSpacing = (-2.5f).sp,
                lineHeight = 54.sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GtLabel("Tour %02d / %d".format(track.lapCount, track.targetLapCount))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val running = track.lapCount > 0
                    val lapColor = if (running) GtColors.Green else GtColors.Muted
                    GtDot(lapColor)
                    Text(
                        if (running) " tour lancé" else " attend la ligne",
                        color = lapColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            GtLabel("Secteurs")
            val sectors = sectorDisplay(track)
            sectors.forEachIndexed { index, sector ->
                GtSectionBar(
                    label = "S${index + 1}",
                    fraction = sector.fraction,
                    value = sector.value,
                    violet = sector.isBest,
                    valueColor = if (sector.isBest) GtColors.Violet else GtColors.Text,
                    compact = true
                )
            }
            Spacer(Modifier.weight(1f))
            GtOptimalCard(
                optimal = optimalLap(track),
                delta = optimalDelta(track),
                compact = true
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Calculs partagés entre la page AA et l'écran téléphone
// ---------------------------------------------------------------------------

data class SectorDisplay(
    val fraction: Float,
    val value: String,
    val isBest: Boolean
)

fun sectorDisplay(track: TrackState): List<SectorDisplay> {
    val current = track.currentSectorTimesMs
    val best = track.bestSectorTimesMs
    val max = (current + best).maxOrNull()?.coerceAtLeast(1L) ?: 1L
    return (0..2).map { index ->
        val time = current.getOrElse(index) { 0L }
            .takeIf { it > 0L }
            ?: best.getOrElse(index) { 0L }
        val bestValue = best.getOrElse(index) { 0L }
        val hasCurrent = current.getOrElse(index) { 0L } > 0L
        SectorDisplay(
            fraction = if (time > 0L) time.toFloat() / max else 0f,
            value = if (time > 0L) formatSeconds(time) else "—",
            isBest = hasCurrent && bestValue > 0L && time == bestValue
        )
    }
}

fun optimalLap(track: TrackState): String {
    val best = track.bestSectorTimesMs.filter { it > 0L }
    if (best.size == 3) return formatSeconds(best.sum())
    return track.ghost?.let { formatSeconds(it.lapTimeMs) } ?: "—"
}

fun optimalMs(track: TrackState): Long? {
    val best = track.bestSectorTimesMs.filter { it > 0L }
    if (best.size == 3) return best.sum()
    return track.ghost?.lapTimeMs
}

fun optimalDelta(track: TrackState): String {
    val optimal = optimalMs(track) ?: return "—"
    val best = track.bestLapMs ?: return "—"
    val delta = optimal - best
    return (if (delta <= 0) "−" else "+") + formatSeconds(kotlin.math.abs(delta))
}

fun tiresOf(data: TelemetryData): List<GtTire> = listOf(
    GtTire("AV G", data.tirePressureFLBar, data.tireTempFLC),
    GtTire("AV D", data.tirePressureFRBar, data.tireTempFRC),
    GtTire("AR G", data.tirePressureRLBar, data.tireTempRLC),
    GtTire("AR D", data.tirePressureRRBar, data.tireTempRRC)
)

fun tirePositionName(position: String): String = when (position) {
    "AV G" -> "avant gauche"
    "AV D" -> "avant droit"
    "AR G" -> "arrière gauche"
    "AR D" -> "arrière droit"
    else -> "—"
}

@Composable
fun GtMiniStat(
    label: String,
    value: String,
    color: Color = GtColors.White,
    unit: String = ""
) {
    Column {
        GtLabel(label)
        GtMetricValue(value, unit, color = color, fontSize = 20)
    }
}

