package com.gtrack.track.circuit

import com.gtrack.track.GeoFenceDetector
import com.gtrack.track.GeoPoint
import com.gtrack.track.TrackGeometry
import com.gtrack.track.VirtualLine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/** Position + cap d'une ligne de départ telle que cartographiée dans OSM. */
data class CircuitStartLine(
    val latitude: Double,
    val longitude: Double,
    val headingDeg: Float?,
    val verified: Boolean
)

data class CircuitLayout(
    val id: String,
    val name: String,
    val lengthM: Float?,
    val outline: List<GeoPoint>,
    val startLine: CircuitStartLine?,
    val approximate: Boolean
)

data class CircuitInfo(
    val id: String,
    val name: String,
    val venue: String,
    val region: String,
    val layouts: List<CircuitLayout>
)

/**
 * Catalogue de circuits préchargé (assets/circuits.json).
 *
 * Sources : OpenStreetMap via tachwire.app ( France, lignes SF cartographiées ) et
 * bacinger/f1-circuits ( F1 ). Certains tracés français sont géoréférencés depuis
 * Your Data Driven et marqués [CircuitLayout.approximate].
 */
object CircuitCatalog {

    fun load(json: String): List<CircuitInfo> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("circuits") ?: return emptyList()
        val out = ArrayList<CircuitInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val layout = CircuitLayout(
                id = o.optString("id", "main"),
                name = o.optString("name", "Circuit"),
                lengthM = o.optDouble("lengthM", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
                outline = o.optJSONArray("outline")?.toGeoPoints().orEmpty(),
                startLine = o.optJSONObject("line")?.toStartLine(),
                approximate = o.optBoolean("approx", false)
            )
            if (layout.outline.size < 8) continue
            val id = o.optString("id")
            val venue = o.optString("venue", o.optString("name", "Circuit"))
            // Regroupement par site : même venue = plusieurs layouts (Bugatti, Dijon court…)
            val groupId = o.optString("venue").ifBlank { id }
            val existing = out.find { it.id == groupId }
            if (existing != null) {
                out[out.indexOf(existing)] = existing.copy(layouts = existing.layouts + layout)
            } else {
                out.add(
                    CircuitInfo(
                        id = groupId,
                        name = venue,
                        venue = venue,
                        region = o.optString("region", "International"),
                        layouts = listOf(layout)
                    )
                )
            }
        }
        return out
    }

    /** Construit la géométrie utilisée par [com.gtrack.track.TrackManager]. */
    fun toTrackGeometry(circuit: CircuitInfo, layout: CircuitLayout): TrackGeometry {
        val outline = layout.outline
        val sf = layout.startLine?.let { lineFromStart(it) }
            ?: lineAtFraction(outline, 0f, widthMeters = 14.0)
        val lap = layout.startLine?.let { outlineFrom(outline, it) } ?: outline
        return TrackGeometry(
            name = if (circuit.layouts.size > 1) "${circuit.name} · ${layout.name}" else circuit.name,
            startFinishLine = sf,
            sector1Line = lineAtFraction(lap, 0.33f),
            sector2Line = lineAtFraction(lap, 0.66f),
            sector3Line = lineAtFraction(lap, 0.92f),
            circuitOutline = outline,
            circuitId = circuit.id,
            layoutId = layout.id,
            lengthM = layout.lengthM
        )
    }

    /**
     * Tracé réordonné à partir de la ligne de départ. Le dessin peut commencer ailleurs :
     * sans cela, S2 pourrait être franchie avant S1 et le secteur ne serait jamais clos.
     */
    private fun outlineFrom(outline: List<GeoPoint>, line: CircuitStartLine): List<GeoPoint> {
        val ring = if (outline.first() == outline.last()) outline.dropLast(1) else outline
        val start = GeoPoint(line.latitude, line.longitude)
        // Segment et non sommet le plus proche : en ligne droite, les sommets sont très espacés.
        val segment = ring.indices.minByOrNull { i ->
            GeoFenceDetector.distanceToLineMeters(
                start, VirtualLine(ring[i], ring[(i + 1) % ring.size])
            )
        } ?: return outline
        return listOf(start) + ring.drop(segment + 1) + ring.take(segment + 1) + start
    }

    private fun lineFromStart(line: CircuitStartLine): VirtualLine {
        val heading = (line.headingDeg ?: 0f) * Math.PI.toFloat() / 180f
        // Perpendiculaire au sens de marche (east, north)
        val east = cos(heading) * 7.0
        val north = -sin(heading) * 7.0
        val latPerM = 1.0 / 111_320.0
        val lonPerM = latPerM / cos(Math.toRadians(line.latitude))
        return VirtualLine(
            pointA = GeoPoint(
                line.latitude + north * latPerM,
                line.longitude + east * lonPerM
            ),
            pointB = GeoPoint(
                line.latitude - north * latPerM,
                line.longitude - east * lonPerM
            ),
            detectionRadiusMeters = 12.0
        )
    }

    /** Ligne perpendiculaire à la piste à une fraction du tour. */
    private fun lineAtFraction(
        outline: List<GeoPoint>,
        fraction: Float,
        widthMeters: Double = 11.0
    ): VirtualLine {
        val idx = ((outline.size - 1) * fraction.coerceIn(0f, 1f)).toInt()
        val a = outline[idx]
        val b = outline[(idx + 1).coerceAtMost(outline.lastIndex)]
        val midLat = (a.latitude + b.latitude) / 2.0
        val midLon = (a.longitude + b.longitude) / 2.0
        // Direction en mètres approximée
        val latPerM = 1.0 / 111_320.0
        val lonPerM = latPerM / cos(Math.toRadians(midLat))
        val dx = (b.longitude - a.longitude) / lonPerM
        val dy = (b.latitude - a.latitude) / latPerM
        val len = kotlin.math.hypot(dx, dy)
        if (len < 1e-6) return VirtualLine(a, b)
        val nx = -dy / len * widthMeters
        val ny = dx / len * widthMeters
        return VirtualLine(
            pointA = GeoPoint(midLat + ny * latPerM, midLon + nx * lonPerM),
            pointB = GeoPoint(midLat - ny * latPerM, midLon - nx * lonPerM)
        )
    }

    private fun JSONArray.toGeoPoints(): List<GeoPoint> {
        val pts = ArrayList<GeoPoint>(length())
        for (i in 0 until length()) {
            val p = getJSONArray(i)
            if (p.length() >= 2) {
                pts.add(GeoPoint(p.getDouble(0), p.getDouble(1))) // [lat, lon]
            }
        }
        return pts
    }

    private fun JSONObject.toStartLine() = CircuitStartLine(
        latitude = optDouble("lat"),
        longitude = optDouble("lon"),
        headingDeg = optDouble("headingDeg", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
        verified = optBoolean("verified", false)
    )

    /** Détection simple d'un circuit par proximité de son point de départ. */
    fun nearest(circuits: List<CircuitInfo>, latitude: Double, longitude: Double): CircuitInfo? =
        circuits.minByOrNull { c ->
            val p = c.layouts.firstOrNull()?.outline?.firstOrNull() ?: return@minByOrNull Double.MAX_VALUE
            val dLat = (p.latitude - latitude) * 111_320.0
            val dLon = (p.longitude - longitude) * 111_320.0 * cos(Math.toRadians(latitude))
            dLat * dLat + dLon * dLon
        }
}
