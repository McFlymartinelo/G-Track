package com.gtrack.ui.gtrack

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------
// Conteneurs / chrome
// ---------------------------------------------------------------------------

@Composable
fun GtTile(
    modifier: Modifier = Modifier,
    alert: Boolean = false,
    warn: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val border = when {
        alert -> GtColors.AlertBorder
        warn -> GtColors.WarnBorder
        else -> GtColors.Line
    }
    val tint = when {
        alert -> GtColors.Red.copy(alpha = 0.03f)
        warn -> GtColors.Amber.copy(alpha = 0.03f)
        else -> Color.Transparent
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(GtDimens.tileRadius))
            .background(GtColors.Panel)
            .then(if (tint != Color.Transparent) Modifier.background(tint) else Modifier)
            .border(1.dp, border, RoundedCornerShape(GtDimens.tileRadius))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content
    )
}

@Composable
fun GtLabel(
    text: String,
    color: Color = GtColors.Muted,
    modifier: Modifier = Modifier,
    fontSize: Int = 10,
    maxLines: Int = 1
) {
    Text(
        text = text.uppercase(),
        color = color,
        fontSize = fontSize.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (fontSize * 0.16f).sp,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
fun GtBrand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "G", color = GtColors.Text, fontSize = 12.sp,
            fontWeight = GtType.brandWeight, letterSpacing = 2.2.sp
        )
        Text(
            "-", color = GtColors.Red, fontSize = 12.sp,
            fontWeight = GtType.brandWeight, letterSpacing = 2.2.sp
        )
        Text(
            "TRACK", color = GtColors.Text, fontSize = 12.sp,
            fontWeight = GtType.brandWeight, letterSpacing = 2.2.sp
        )
    }
}

/** Barre supérieure des pages Android Auto : marque, page, flèches. */
@Composable
fun GtTopBar(
    pageTitle: String,
    pageIndex: Int,
    pageCount: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSettings: (() -> Unit)? = null,
    onSummary: (() -> Unit)? = null,
    content: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GtBrand()
            Spacer(Modifier.width(14.dp))
            Text(
                text = "${pageTitle.uppercase()} ($pageIndex/$pageCount)",
                color = GtColors.Muted,
                fontSize = 11.sp,
                letterSpacing = 1.4.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.weight(1f))
            content?.invoke(this)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onSummary?.let { GtBarIcon("▤", it) }
                onSettings?.let { GtBarIcon("⚙", it) }
                GtBarIcon("‹", onPrev)
                GtBarIcon("›", onNext)
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(GtColors.Line)
        )
    }
}

@Composable
fun GtBarIcon(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, GtColors.Line, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (enabled) GtColors.Muted else GtColors.Muted.copy(alpha = 0.28f),
            fontSize = 11.sp
        )
    }
}

@Composable
fun GtHeaderPhone(
    title: String,
    subtitle: String,
    onSettings: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = 16.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (onBack != null) {
            GtBarIcon("‹", onBack, Modifier.padding(end = 10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                color = GtColors.Text,
                fontSize = 13.sp,
                fontWeight = GtType.extraBold,
                letterSpacing = 1.3.sp
            )
            Text(
                text = subtitle,
                color = GtColors.Muted,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
        trailing?.invoke(this)
        if (onSettings != null) {
            GtBarIcon("⚙", onSettings)
        }
    }
}

// ---------------------------------------------------------------------------
// Jauges
// ---------------------------------------------------------------------------

enum class GtDialMode { NORMAL, RED, AMBER }

/**
 * Anneau conique + aiguille + pastille centrale, identique au mockup.
 * La valeur n'est pas écrite ici : elle est affichée en bas, plus grosse.
 */
@Composable
fun GtDial(
    fraction: Float,
    modifier: Modifier = Modifier,
    mode: GtDialMode = GtDialMode.NORMAL,
    needleFraction: Float = fraction
) {
    Canvas(modifier) {
        val d = minOf(size.width, size.height)
        val outer = d / 2f
        val stroke = d * 0.09f
        val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
        val arcSize = Size(d, d)

        if (mode == GtDialMode.NORMAL) {
            rotate(135f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to GtColors.Cyan,
                        150f / 360f to GtColors.Green,
                        215f / 360f to GtColors.Amber,
                        260f / 360f to GtColors.Red,
                        270f / 360f to GtColors.Red,
                        1f to GtColors.Red.copy(alpha = 0f)
                    ),
                    startAngle = 0f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Butt)
                )
            }
        } else {
            drawArc(
                color = if (mode == GtDialMode.RED) GtColors.Red else GtColors.Amber,
                startAngle = 135f,
                sweepAngle = if (mode == GtDialMode.RED) 250f else 190f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Butt)
            )
        }

        // Fond intérieur : ne laisse que 9 % de l'anneau visible.
        drawCircle(
            color = GtColors.Panel,
            radius = (outer - stroke).coerceAtLeast(0f),
            center = center
        )
        drawCircle(
            color = GtColors.Line.copy(alpha = 0.35f),
            radius = (outer - stroke).coerceAtLeast(0f),
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )

        val angle = Math.toRadians((135f + 270f * needleFraction.coerceIn(0f, 1f)).toDouble())
        val dirX = cos(angle).toFloat()
        val dirY = sin(angle).toFloat()
        val r = outer * 0.72f
        drawLine(
            color = GtColors.White,
            start = Offset(center.x + dirX * outer * 0.12f, center.y + dirY * outer * 0.12f),
            end = Offset(center.x + dirX * r, center.y + dirY * r),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = GtColors.White.copy(alpha = 0.35f),
            start = Offset(center.x + dirX * outer * 0.12f, center.y + dirY * outer * 0.12f),
            end = Offset(center.x + dirX * r, center.y + dirY * r),
            strokeWidth = 7.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawCircle(color = GtColors.DialDot, radius = d * 0.04f, center = center)
    }
}

@Composable
fun GtDialValue(
    value: String,
    unit: String,
    color: Color = GtColors.White,
    modifier: Modifier = Modifier,
    valueSize: Int = 36,
    unitSize: Int = 11,
    alignEnd: Boolean = false
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Center,
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = value,
            color = color,
            fontSize = valueSize.sp,
            fontWeight = GtType.extraBold,
            letterSpacing = (-0.05f * valueSize).sp,
            maxLines = 1,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
        if (unit.isNotBlank()) {
            Text(
                text = unit,
                color = GtColors.Muted,
                fontSize = unitSize.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 3.dp)
            )
        }
    }
}

@Composable
fun GtLedBar(
    rpm: Int,
    maxRpm: Int = 8000,
    modifier: Modifier = Modifier,
    ledHeight: Dp = 14.dp
) {
    val lit = if (maxRpm <= 0) 0 else (rpm.toFloat() / maxRpm * 20f).roundToInt().coerceIn(0, 20)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        repeat(20) { index ->
            val color = when {
                index >= lit -> GtColors.TrackBg
                index < 11 -> GtColors.Green.copy(alpha = 0.85f)
                index < 16 -> GtColors.Amber.copy(alpha = 0.85f)
                index < 17 -> GtColors.Red.copy(alpha = 0.9f)
                else -> GtColors.TrackBg
            }
            Box(
                Modifier
                    .weight(1f)
                    .height(ledHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color)
            )
        }
    }
}

@Composable
fun GtDualBars(
    rows: List<Triple<String, Float, String>>,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { (label, percent, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = GtColors.Muted, fontSize = 10.sp, modifier = Modifier.width(46.dp))
                Box(
                    Modifier
                        .weight(1f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(GtColors.TrackBg)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(percent.coerceIn(0f, 100f) / 100f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                Brush.horizontalGradient(listOf(GtColors.Cyan, GtColors.Green))
                            )
                    )
                }
                Text(
                    value,
                    color = GtColors.Muted,
                    fontSize = 10.sp,
                    modifier = Modifier.width(40.dp),
                    textAlign = TextAlign.End
                )
            }
        }
    }
}

@Composable
fun GtLinearGauge(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(10.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.height / 2f
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    listOf(
                        Color(0xFF1D5A8A),
                        GtColors.Cyan,
                        GtColors.Amber,
                        GtColors.Red
                    ),
                    startX = 0f,
                    endX = size.width
                ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius)
            )
            val x = size.width * fraction.coerceIn(0f, 1f)
            drawLine(
                color = Color.White,
                start = Offset(x, -5.dp.toPx()),
                end = Offset(x, size.height + 5.dp.toPx()),
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun GtDeltaValue(
    ms: Long,
    modifier: Modifier = Modifier,
    large: Boolean = true
) {
    val color = when {
        ms < -200 -> GtColors.Green
        ms > 200 -> GtColors.Red
        else -> GtColors.White
    }
    val text = if (ms == 0L) "0.00" else {
        val sign = if (ms >= 0) "+" else "−"
        sign + formatSeconds(abs(ms))
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = text,
            color = color,
            fontSize = if (large) 54.sp else 28.sp,
            fontWeight = GtType.black,
            letterSpacing = (-0.04f * (if (large) 54 else 28)).sp,
            maxLines = 1,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
        Text(
            "vs meilleur tour",
            color = GtColors.Muted,
            fontSize = 11.sp
        )
    }
}

// ---------------------------------------------------------------------------
// Pneus
// ---------------------------------------------------------------------------

data class GtTire(
    val position: String,
    val pressureBar: Float,
    val tempC: Float
)

enum class GtTireState { NORMAL, WARN, ALERT }

fun tireState(
    tire: GtTire,
    minBar: Float = 1.8f,
    maxBar: Float = 2.6f,
    maxTempC: Float = 85f
): GtTireState = when {
    tire.pressureBar > 0f && (tire.pressureBar < minBar || tire.pressureBar > maxBar) -> GtTireState.ALERT
    tire.tempC > maxTempC -> GtTireState.WARN
    else -> GtTireState.NORMAL
}

@Composable
fun GtTireGrid(
    tires: List<GtTire>,
    modifier: Modifier = Modifier,
    minBar: Float = 1.8f,
    maxBar: Float = 2.6f,
    maxTempC: Float = 85f
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        tires.forEach { tire ->
            val state = tireState(tire, minBar, maxBar, maxTempC)
            val border = when (state) {
                GtTireState.ALERT -> GtColors.AlertBorder
                GtTireState.WARN -> GtColors.WarnBorder
                GtTireState.NORMAL -> Color(0xFF24303C)
            }
            val bg = when (state) {
                GtTireState.ALERT -> GtColors.Red.copy(alpha = 0.05f)
                GtTireState.WARN -> GtColors.Amber.copy(alpha = 0.05f)
                GtTireState.NORMAL -> GtColors.PanelAlt
            }
            val valueColor = when (state) {
                GtTireState.ALERT -> GtColors.Red
                GtTireState.WARN -> GtColors.Amber
                GtTireState.NORMAL -> GtColors.Text
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(9.dp))
                    .padding(vertical = 6.dp, horizontal = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    tire.position, color = GtColors.Muted, fontSize = 9.sp,
                    letterSpacing = 1.1.sp
                )
                GtTireIcon(
                    color = if (state == GtTireState.NORMAL) GtColors.TireIcon else valueColor,
                    modifier = Modifier
                        .padding(vertical = 3.dp)
                        .size(16.dp)
                )
                Text(
                    if (tire.pressureBar <= 0f) "--" else "%.2f".format(tire.pressureBar),
                    color = valueColor, fontSize = 15.sp, fontWeight = FontWeight(780),
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    if (tire.tempC <= 0f) "--" else "%.0f °C".format(tire.tempC),
                    color = GtColors.Muted, fontSize = 8.sp
                )
            }
        }
    }
}

@Composable
fun GtTireMiniGrid(
    tires: List<GtTire>,
    modifier: Modifier = Modifier,
    minBar: Float = 1.8f,
    maxBar: Float = 2.6f,
    maxTempC: Float = 85f
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        tires.forEach { tire ->
            val state = tireState(tire, minBar, maxBar, maxTempC)
            val border = when (state) {
                GtTireState.ALERT -> GtColors.AlertBorder
                GtTireState.WARN -> GtColors.WarnBorder
                else -> GtColors.CellBorder
            }
            val color = when (state) {
                GtTireState.ALERT -> GtColors.Red
                GtTireState.WARN -> GtColors.Amber
                else -> GtColors.Text
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .border(1.dp, border, RoundedCornerShape(7.dp))
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    if (tire.pressureBar <= 0f) "--" else "%.2f".format(tire.pressureBar),
                    color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    "${tire.position} · ${if (tire.tempC <= 0f) "--" else "%.0f°".format(tire.tempC)}",
                    color = GtColors.Muted, fontSize = 8.sp
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Cartes / chips / chrono
// ---------------------------------------------------------------------------

@Composable
fun GtCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    titleColor: Color = GtColors.Muted,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GtDimens.cardRadius))
            .background(GtColors.Panel)
            .border(1.dp, GtColors.Line, RoundedCornerShape(GtDimens.cardRadius))
            .padding(12.dp)
    ) {
        if (title != null) {
            Text(
                title.uppercase(), color = titleColor, fontSize = 11.sp,
                letterSpacing = 1.3.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }
        content()
    }
}

@Composable
fun GtChip(
    label: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    accent: Color = GtColors.Cyan
) {
    val border = if (selected) GtColors.CyanBorder else GtColors.Line
    val bg = if (selected) GtColors.Cyan.copy(alpha = 0.05f) else Color(0xFF111820)
    val color = if (selected) accent else GtColors.Muted
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(GtDimens.chipRadius))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(GtDimens.chipRadius))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(label, color = color, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
fun GtSectionBar(
    label: String,
    fraction: Float,
    value: String,
    violet: Boolean = false,
    modifier: Modifier = Modifier,
    valueColor: Color = GtColors.Text,
    compact: Boolean = false
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = if (compact) 3.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = GtColors.Muted, fontSize = 11.sp, modifier = Modifier.width(28.dp))
        Box(
            Modifier
                .weight(1f)
                .height(if (compact) 8.dp else 10.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(GtColors.TrackBg)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (violet) GtColors.Violet else GtColors.Green)
            )
        }
        Text(
            value, color = valueColor, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.End, modifier = Modifier.width(56.dp),
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
fun GtOptimalCard(
    optimal: String,
    delta: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(GtColors.Violet.copy(alpha = 0.06f))
            .border(1.dp, GtColors.VioletBorder, RoundedCornerShape(10.dp))
            .padding(if (compact) 6.dp else 14.dp)
    ) {
        GtLabel("Tour optimal théorique", fontSize = if (compact) 8 else 10)
        if (compact) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    optimal, color = GtColors.Violet, fontSize = 18.sp,
                    fontWeight = GtType.extraBold, letterSpacing = (-0.04f * 18).sp
                )
                Text(
                    "Δ $delta", color = GtColors.Green, fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            Text(
                optimal, color = GtColors.Violet, fontSize = 26.sp,
                fontWeight = GtType.extraBold, letterSpacing = (-0.04f * 26).sp
            )
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GtLabel("Δ vs meilleur", modifier = Modifier.padding(end = 6.dp), fontSize = 10)
                Text(
                    delta, color = GtColors.Green, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun GtPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                12.dp, shape,
                ambientColor = GtColors.Red.copy(alpha = 0.25f),
                spotColor = GtColors.Red.copy(alpha = 0.25f)
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        if (enabled) Color(0xFFFF5A50) else Color(0xFF5A3230),
                        if (enabled) GtColors.RedDeep else Color(0xFF3D2422)
                    )
                )
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = Color.White, fontSize = 12.sp,
            fontWeight = GtType.black, letterSpacing = 1.7.sp
        )
    }
}

@Composable
fun GtOutlineButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    main: Boolean = false
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (main) GtColors.Red.copy(alpha = 0.05f) else Color.Transparent)
            .border(
                1.dp,
                if (main) GtColors.AlertBorder else GtColors.Line,
                RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (main) Color(0xFFFF7A72) else GtColors.Muted,
            fontSize = 10.sp,
            letterSpacing = 0.8.sp,
            maxLines = 1
        )
    }
}

@Composable
fun GtKpiRow(
    label: String,
    modifier: Modifier = Modifier,
    value: (@Composable () -> Unit)
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawLine(
                    GtColors.Line, Offset(0f, size.height),
                    Offset(size.width, size.height), 1.dp.toPx()
                )
            }
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        GtLabel(label)
        value()
    }
}

@Composable
fun GtSparkline(
    points: List<Float>,
    modifier: Modifier = Modifier,
    lineColor: Color = GtColors.Cyan,
    dotColor: Color = GtColors.Violet
) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(70.dp)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.03f)),
                    startY = 0f,
                    endY = 240f
                )
            )
            .drawBehind {
                drawLine(
                    GtColors.Line, Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx()
                )
                drawLine(
                    GtColors.Line, Offset(0f, size.height),
                    Offset(size.width, size.height), 1.dp.toPx()
                )
            }
    ) {
        if (points.size < 2) return@Canvas
        val min = points.minOrNull() ?: return@Canvas
        val max = points.maxOrNull() ?: return@Canvas
        val span = (max - min).takeIf { it > 0.0001f } ?: 1f
        val pad = 8.dp.toPx()
        val usableH = size.height - pad * 2
        val path = Path()
        points.forEachIndexed { index, value ->
            val x = size.width * index / (points.size - 1).toFloat()
            val y = pad + (1f - (value - min) / span) * usableH
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        val lastX = size.width
        val lastY = pad + (1f - (points.last() - min) / span) * usableH
        drawCircle(dotColor, 4.dp.toPx(), Offset(lastX, lastY))
    }
}

@Composable
fun GtDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(GtColors.Line))
}

@Composable
fun GtDot(color: Color, size: Dp = 6.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

@Composable
fun GtTireIcon(color: Color = GtColors.TireIcon, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.12f
        drawCircle(color, radius = size.minDimension / 2f - stroke, style = Stroke(stroke))
        drawCircle(color, radius = size.minDimension * 0.14f)
    }
}

// ---------------------------------------------------------------------------
// Formatage
// ---------------------------------------------------------------------------

fun formatSeconds(ms: Long): String {
    if (ms <= 0L) return "0.00"
    val minutes = ms / 60_000
    val seconds = (ms % 60_000) / 1_000
    val hundredths = (ms % 1_000) / 10
    return if (minutes > 0) "%d:%02d.%02d".format(minutes, seconds, hundredths)
    else "%d.%02d".format(seconds, hundredths)
}

fun formatLap(ms: Long?): String =
    if (ms == null || ms <= 0L) "0:00.00" else formatSeconds(ms)

@Composable
fun GtMetricValue(
    value: String,
    unit: String,
    color: Color = GtColors.White,
    fontSize: Int = 26,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            value, color = color, fontSize = fontSize.sp,
            fontWeight = GtType.extraBold, letterSpacing = (-0.04f * fontSize).sp,
            maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum")
        )
        if (unit.isNotBlank()) {
            Text(
                unit, color = GtColors.Muted, fontSize = 10.sp,
                modifier = Modifier.padding(start = 2.dp, bottom = 2.dp)
            )
        }
    }
}

private fun DrawScope.glowLine(start: Offset, end: Offset, color: Color, width: Float) {
    drawLine(color.copy(alpha = 0.18f), start, end, width * 3f, StrokeCap.Round)
    drawLine(color, start, end, width, StrokeCap.Round)
}
