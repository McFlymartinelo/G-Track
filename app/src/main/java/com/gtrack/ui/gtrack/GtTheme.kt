package com.gtrack.ui.gtrack

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design tokens repris trait pour trait de `docs/mockups/index.html`.
 * Toutes les couleurs / rayons / espacements de l'UI G-Track v2 sont centralisés ici.
 */
object GtColors {
    val Bg = Color(0xFF070A0E)
    val Panel = Color(0xFF0E1319)
    val PanelAlt = Color(0xFF111923)
    val PanelCell = Color(0xFF111820)
    val Line = Color(0xFF202A35)
    val LineSoft = Color(0xFF151D26)
    val TrackBg = Color(0xFF1A222C)
    val Text = Color(0xFFE8EEF5)
    val Muted = Color(0xFF7D8DA0)
    val MutedDark = Color(0xFF546374)
    val Red = Color(0xFFFF4136)
    val RedDeep = Color(0xFFD62820)
    val Amber = Color(0xFFFFB020)
    val Green = Color(0xFF31D0AA)
    val Cyan = Color(0xFF3DD6F5)
    val Violet = Color(0xFFA98BFF)
    val White = Color(0xFFF4F8FF)

    val AlertBorder = Color(0xFF5C1F1F)
    val WarnBorder = Color(0xFF5A4415)
    val TrackBase = Color(0xFF26333F)
    val TireIcon = Color(0xFF5C7285)
    val DialDot = Color(0xFF5D7183)
    val VioletBorder = Color(0xFF2C2A55)
    val CyanBorder = Color(0xFF1C5B70)
    val CellBorder = Color(0xFF26313D)
}

object GtDimens {
    val screenPadding = 12.dp
    val gridGap = 8.dp
    val tileRadius = 10.dp
    val panelRadius = 14.dp
    val cardRadius = 12.dp
    val chipRadius = 20.dp
}

object GtType {
    val family = FontFamily.SansSerif
    val brandWeight = FontWeight(800)
    val black = FontWeight(900)
    val extraBold = FontWeight(800)
    val bold = FontWeight(700)

    val label = 10.sp
    val labelSmall = 9.sp
    val body = 12.sp
    val muted = 11.sp
    val valueBig = 36.sp
    val valueHuge = 46.sp
    val valuePhone = 52.sp
    val valueDelta = 54.sp
}

/** Couleur de l'anneau de jauge à une fraction donnée (0..1), fidèle au conic-gradient CSS. */
fun gaugeRingColor(fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return when {
        t < 150f / 270f -> lerpColor(GtColors.Cyan, GtColors.Green, t / (150f / 270f))
        t < 215f / 270f -> lerpColor(
            GtColors.Green,
            GtColors.Amber,
            (t - 150f / 270f) / (65f / 270f)
        )
        t < 260f / 270f -> lerpColor(
            GtColors.Amber,
            GtColors.Red,
            (t - 215f / 270f) / (45f / 270f)
        )
        else -> lerpColor(GtColors.Red, GtColors.Red.copy(alpha = 0f), (t - 260f / 270f) / (10f / 270f))
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val f = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * f,
        green = a.green + (b.green - a.green) * f,
        blue = a.blue + (b.blue - a.blue) * f,
        alpha = a.alpha + (b.alpha - a.alpha) * f
    )
}
