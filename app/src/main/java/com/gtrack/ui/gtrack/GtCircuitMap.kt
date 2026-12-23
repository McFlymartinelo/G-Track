package com.gtrack.ui.gtrack

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.telemetry.TelemetryData
import com.gtrack.track.TrackState
import com.gtrack.track.circuit.CircuitCatalogRepository
import com.gtrack.track.circuit.CircuitInfo
import com.gtrack.track.circuit.CircuitLayout
import kotlin.math.cos
import kotlin.math.min

data class GtCircuit(
    val info: CircuitInfo,
    val layout: CircuitLayout
) {
    val id: String get() = info.id
    val layoutId: String get() = layout.id
    val displayName: String get() = shortCircuitName(info.venue)
    val lengthKm: Float? get() = layout.lengthM?.div(1000f)
}

data class GtCircuitGroup(
    val label: String,
    val circuits: List<GtCircuit>
)

@Composable
fun rememberCircuitCatalog(): List<GtCircuitGroup> {
    val context = LocalContext.current
    return remember {
        val repo = CircuitCatalogRepository(context)
        fun group(label: String, list: List<CircuitInfo>): GtCircuitGroup =
            GtCircuitGroup(
                label = label,
                circuits = list.mapNotNull { info ->
                    info.layouts.firstOrNull()?.let { GtCircuit(info, it) }
                }
            )
        listOf(
            group("International", repo.internationalCircuits()),
            group("France · circuits club", repo.frenchCircuits())
        )
    }
}

fun defaultCircuit(groups: List<GtCircuitGroup>): GtCircuit? =
    groups.getOrNull(1)?.circuits?.firstOrNull()
        ?: groups.firstOrNull()?.circuits?.firstOrNull()

fun shortCircuitName(name: String): String = name
    .replace("Circuit de ", "")
    .replace("International ", "")
    .replace("Circuit du ", "")
    .replace("Circuit d'", "")
    .replace("Racetrack", "")
    .replace(" Circuit", "")
    .trim()

/**
 * Sélecteur de tracés : même langage visuel que les `.ctabs` du mockup.
 * Défilement horizontal pour conserver la carte visible avec 57 tracés.
 */
@Composable
fun GtCircuitTabs(
    groups: List<GtCircuitGroup>,
    selected: GtCircuit?,
    onSelect: (GtCircuit) -> Unit,
    modifier: Modifier = Modifier
) {
    data class TabItem(val group: String, val circuit: GtCircuit?)
    val items = remember(groups) {
        groups.flatMap { group ->
            buildList {
                add(TabItem(group.label, null))
                group.circuits.forEach { add(TabItem(group.label, it)) }
            }
        }
    }
    val state = rememberLazyListState()
    LaunchedEffect(selected?.info?.id, selected?.layout?.id, groups) {
        val index = items.indexOfFirst {
            it.circuit != null &&
                it.circuit.info.id == selected?.info?.id &&
                it.circuit.layout.id == selected?.layout?.id
        }
        if (index >= 0) state.animateScrollToItem(index)
    }

    LazyRow(
        state = state,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(
            items = items,
            key = { item ->
                if (item.circuit == null) "g:${item.group}"
                else "c:${item.circuit.info.id}/${item.circuit.layout.id}"
            }
        ) { item ->
            val circuit = item.circuit
            if (circuit == null) {
                Text(
                    text = item.group.uppercase(),
                    color = Color(0xFF5C6D7E),
                    fontSize = 9.sp,
                    letterSpacing = 1.5.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 4.dp, end = 3.dp)
                )
            } else {
                GtChip(
                    label = circuit.displayName,
                    selected = selected?.info?.id == circuit.info.id &&
                        selected.layout.id == circuit.layout.id,
                    onClick = { onSelect(circuit) },
                    modifier = Modifier.height(24.dp)
                )
            }
        }
    }
}

/**
 * Tracé réel issu du GeoJSON du catalogue : trait épais, ligne pointillée,
 * lignes de secteurs perpendiculaires, ligne SF et voiture.
 */
@Composable
fun GtCircuitMap(
    circuit: GtCircuit?,
    telemetry: TelemetryData,
    track: TrackState,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0B1015))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val outline = circuit?.layout?.outline.orEmpty()
            if (outline.size < 2) return@Canvas

            val minLat = outline.minOf { it.latitude }
            val maxLat = outline.maxOf { it.latitude }
            val minLon = outline.minOf { it.longitude }
            val maxLon = outline.maxOf { it.longitude }
            val midLat = (minLat + maxLat) / 2.0
            val lonScale = 111_320.0 * cos(Math.toRadians(midLat))
            val latScale = 111_320.0

            val spanX = ((maxLon - minLon) * lonScale).coerceAtLeast(1.0)
            val spanY = ((maxLat - minLat) * latScale).coerceAtLeast(1.0)
            val pad = 24.dp.toPx()
            val usableW = (size.width - pad * 2).coerceAtLeast(1f)
            val usableH = (size.height - pad * 2).coerceAtLeast(1f)
            val scale = min(usableW / spanX, usableH / spanY).toFloat()
            val cx = size.width / 2f
            val cy = size.height / 2f

            fun project(lat: Double, lon: Double): Offset {
                val x = ((lon - minLon) * lonScale).toFloat() * scale
                val y = ((maxLat - lat) * latScale).toFloat() * scale
                return Offset(
                    cx - (spanX.toFloat() * scale) / 2f + x,
                    cy - (spanY.toFloat() * scale) / 2f + y
                )
            }

            val path = Path()
            outline.forEachIndexed { index, p ->
                val o = project(p.latitude, p.longitude)
                if (index == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            path.close()

            val scaleFactor = (min(size.width / 380f, size.height / 240f)).coerceIn(0.55f, 1.6f)
            val baseWidth = 13.dp.toPx() * scaleFactor
            val dashWidth = 2.5.dp.toPx() * scaleFactor

            drawPath(
                path = path,
                color = GtColors.TrackBase,
                style = Stroke(
                    width = baseWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
            drawPath(
                path = path,
                color = GtColors.Cyan.copy(alpha = 0.8f),
                style = Stroke(
                    width = dashWidth,
                    cap = StrokeCap.Butt,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(7f * scaleFactor, 9f * scaleFactor)
                    )
                )
            )

            val measure = PathMeasure()
            measure.setPath(path, false)
            val length = measure.length
            if (length <= 0f) return@Canvas

            fun pointAt(fraction: Float): Pair<Offset, Offset> {
                val at = length * fraction.coerceIn(0f, 1f)
                val before = measure.getPosition((at - 2f).coerceAtLeast(0f))
                val after = measure.getPosition((at + 2f).coerceAtMost(length))
                val dx = after.x - before.x
                val dy = after.y - before.y
                val mag = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(0.001f)
                val nx = -dy / mag * 13f * scaleFactor
                val ny = dx / mag * 13f * scaleFactor
                return measure.getPosition(at) to Offset(nx, ny)
            }

            fun crossLine(point: Offset, normal: Offset, color: Color, width: Float) {
                drawLine(
                    color = color,
                    start = Offset(point.x - normal.x, point.y - normal.y),
                    end = Offset(point.x + normal.x, point.y + normal.y),
                    strokeWidth = width,
                    cap = StrokeCap.Round
                )
            }

            val (s1, n1) = pointAt(0.34f)
            val (s2, n2) = pointAt(0.68f)
            crossLine(s1, n1, GtColors.Green, 2.5.dp.toPx() * scaleFactor)
            crossLine(s2, n2, GtColors.Violet, 2.5.dp.toPx() * scaleFactor)

            val (sf, nsf) = pointAt(0f)
            crossLine(sf, nsf, GtColors.White, 4.dp.toPx() * scaleFactor)

            // Libellé SF, comme sur le mockup.
            run {
                val paint = Paint().apply {
                    color = android.graphics.Color.rgb(142, 160, 180)
                    textSize = 10.sp.toPx() * scaleFactor
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    isAntiAlias = true
                }
                val x = sf.x + nsf.x * 1.55f
                val y = sf.y + nsf.y * 1.55f + paint.textSize * 0.35f
                drawContext.canvas.nativeCanvas.drawText("SF", x, y, paint)
            }

            // Voiture : coordonnée GPS si elle est dans la zone du circuit,
            // sinon progression du tour (ou 56 % par défaut comme le mockup).
            val carPoint = run {
                val lat = telemetry.latitude
                val lon = telemetry.longitude
                val inside = lat in minLat..maxLat && lon in minLon..maxLon
                if (inside && lat != 0.0 && lon != 0.0) {
                    project(lat, lon)
                } else {
                    val best = track.ghost?.lapTimeMs ?: 0L
                    val fraction = if (best > 0L && track.currentLapMs > 0L) {
                        (track.currentLapMs.toFloat() / best).coerceIn(0f, 1f)
                    } else {
                        0.56f
                    }
                    pointAt(fraction).first
                }
            }
            drawCircle(
                color = GtColors.Cyan,
                radius = 7.dp.toPx() * scaleFactor,
                center = carPoint
            )
            drawCircle(
                color = Color(0xFFEAFFFF),
                radius = 7.dp.toPx() * scaleFactor,
                center = carPoint,
                style = Stroke(width = 2.5.dp.toPx() * scaleFactor)
            )
        }
    }
}

@Composable
fun GtCircuitInfo(
    circuit: GtCircuit?,
    modifier: Modifier = Modifier
) {
    val name = circuit?.info?.venue ?: "Circuit"
    val km = circuit?.lengthKm
    val length = if (km != null) " · %.3f km".format(km) else ""
    Text(
        text = "$name$length · tracé réel · OSM / GeoJSON",
        color = GtColors.Muted,
        fontSize = 9.sp,
        letterSpacing = 0.8.sp,
        maxLines = 1,
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun GtCircuitMapCard(
    groups: List<GtCircuitGroup>,
    circuit: GtCircuit?,
    telemetry: TelemetryData,
    track: TrackState,
    onSelect: (GtCircuit) -> Unit,
    modifier: Modifier = Modifier,
    mapHeight: Int = 250,
    showTabs: Boolean = true
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(GtColors.Panel)
            .border(1.dp, GtColors.Line, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        if (showTabs) {
            GtCircuitTabs(
                groups = groups,
                selected = circuit,
                onSelect = onSelect,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
        GtCircuitMap(
            circuit = circuit,
            telemetry = telemetry,
            track = track,
            modifier = Modifier
                .fillMaxWidth()
                .height(mapHeight.dp)
        )
        GtCircuitInfo(
            circuit = circuit,
            modifier = Modifier.padding(top = 10.dp)
        )
    }
}

@Composable
fun GtSourceChips(
    raceBox: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GtChip(if (raceBox) "● RACEBOX 25 Hz" else "● GPS téléphone", selected = true)
        GtChip(if (raceBox) "GPS téléphone" else "RACEBOX 25 Hz")
    }
}
