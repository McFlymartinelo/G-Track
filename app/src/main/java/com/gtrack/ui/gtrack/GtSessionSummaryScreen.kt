package com.gtrack.ui.gtrack

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gtrack.track.TrackState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GtSessionSummaryScreen(
    track: TrackState,
    circuitName: String,
    lastMarkerMs: Long?,
    onBack: (() -> Unit)? = null,
    onTopSynchro: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bestLap = track.bestLapMs
    val bestRecord = track.lapHistory.firstOrNull { it.isSessionBest }
    val optimal = optimalMs(track)
    val optimalText = optimal?.let { formatSeconds(it) } ?: "—"
    val deltaText = if (optimal != null && bestLap != null) {
        val delta = optimal - bestLap
        (if (delta <= 0) "−" else "+") + formatSeconds(kotlin.math.abs(delta))
    } else "—"
    val sectors = track.bestSectorTimesMs.map { if (it > 0L) formatSeconds(it) else "—" }
    val date = SimpleDateFormat("d MMM yyyy", Locale.FRENCH).format(Date())

    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
    ) {
        GtHeaderPhone(
            title = "G-Track / Résumé de session",
            subtitle = "$circuitName · $date",
            onBack = onBack
        )

        GtCard {
            GtLabel("Meilleur tour")
            Row(
                Modifier.fillMaxWidth().padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = formatLap(bestLap),
                    color = if (bestLap != null) GtColors.White else GtColors.Muted,
                    fontSize = 30.sp,
                    fontWeight = GtType.extraBold,
                    letterSpacing = (-1.2f).sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                if (bestRecord != null) {
                    GtChip("tour ${bestRecord.lapNumber}", selected = true)
                }
            }

            GtLabel("Tour optimal théorique")
            Row(
                Modifier.fillMaxWidth().padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    optimalText,
                    color = GtColors.Violet,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    "S1 ${sectors[0]} · S2 ${sectors[1]} · S3 ${sectors[2]}",
                    color = GtColors.Muted,
                    fontSize = 9.sp,
                    letterSpacing = 0.4.sp
                )
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(GtColors.Line))
            Row(
                Modifier.fillMaxWidth().padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                GtLabel("Tours session / journée")
                Text(
                    "${track.lapCount} / ${track.dayLapCount}",
                    color = GtColors.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        GtCard(title = "Évolution des tours") {
            val times = track.lapHistory
                .sortedBy { it.lapNumber }
                .map { it.lapTimeMs.toFloat() }
            GtSparkline(
                points = if (times.size >= 2) times else times + times,
                modifier = Modifier.padding(vertical = 2.dp)
            )
            Spacer(Modifier.height(8.dp))
            if (track.lapHistory.isEmpty()) {
                Text(
                    "Aucun tour enregistré pour l'instant.",
                    color = GtColors.Muted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                track.lapHistory.sortedByDescending { it.lapNumber }.forEach { lap ->
                    LapRow(
                        label = "Tour %02d%s".format(
                            lap.lapNumber,
                            if (lap.isSessionBest) " · meilleur" else ""
                        ),
                        value = formatSeconds(lap.lapTimeMs),
                        best = lap.isSessionBest
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        GtCard(title = "Synchronisation vidéo") {
            GtLabel("Dernier marqueur")
            Row(
                Modifier.fillMaxWidth().padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    "TOP_SYNCHRO",
                    color = GtColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (lastMarkerMs != null) "elapsed ${lastMarkerMs} ms" else "aucun marqueur",
                    color = GtColors.Muted,
                    fontSize = 10.sp
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        GtPrimaryButton("● TOP SYNCHRO", onTopSynchro)
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun LapRow(label: String, value: String, best: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color.Transparent)
            .padding(vertical = 5.dp)
            .then(
                Modifier.background(
                    if (best) GtColors.Violet.copy(alpha = 0.03f) else Color.Transparent
                )
            ),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            label,
            color = if (best) GtColors.Violet else GtColors.Muted,
            fontSize = 10.sp
        )
        Text(
            value,
            color = if (best) GtColors.Violet else GtColors.Muted,
            fontSize = 10.sp,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(GtColors.LineSoft))
}
