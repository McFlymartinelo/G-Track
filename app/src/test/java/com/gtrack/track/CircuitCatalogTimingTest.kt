package com.gtrack.track

import com.gtrack.track.circuit.CircuitCatalog
import com.gtrack.track.circuit.CircuitInfo
import com.gtrack.track.circuit.CircuitLayout
import com.gtrack.track.circuit.CircuitStartLine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Roule 5 tours de 100 s (25 Hz) sur chaque tracé livré dans assets/circuits.json. */
class CircuitCatalogTimingTest {

    private val number = "(-?[0-9.]+(?:[eE]-?[0-9]+)?)"

    /** Lecture minimale : org.json n'est qu'une coquille vide dans les tests JVM. */
    private fun layouts(): List<CircuitLayout> {
        val json = File("src/main/assets/circuits.json").readText()
        val outlines = Regex("\"outline\":\\[((?:\\[[^\\]]*\\],?)+)\\]").findAll(json).toList()
        return outlines.mapIndexed { i, match ->
            val start = json.lastIndexOf("{\"id\":", match.range.first)
            val next = outlines.getOrNull(i + 1)
                ?.let { json.lastIndexOf("{\"id\":", it.range.first) } ?: json.length
            val entry = json.substring(start, next)
            fun field(name: String) =
                Regex("\"$name\":$number").find(entry)?.groupValues?.get(1)?.toDouble()
            val lat = field("lat")
            val lon = field("lon")
            CircuitLayout(
                id = "l$i",
                name = Regex("\"name\":\"([^\"]*)\"").find(entry)!!.groupValues[1],
                lengthM = null,
                outline = Regex("\\[$number,$number\\]").findAll(match.groupValues[1])
                    .map { GeoPoint(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }
                    .toList(),
                startLine = if (lat != null && lon != null) {
                    CircuitStartLine(lat, lon, field("headingDeg")?.toFloat(), false)
                } else {
                    null
                },
                approximate = false
            )
        }
    }

    @Test
    fun `cinq tours roules donnent cinq tours chronometres sur tous les traces`() {
        val layouts = layouts()
        assertEquals(57, layouts.size)
        val errors = layouts.mapNotNull { layout ->
            val info = CircuitInfo("c", layout.name, layout.name, "", listOf(layout))
            val manager = TrackManager(CircuitCatalog.toTrackGeometry(info, layout))
            val trace = layout.outline.let { if (it.first() == it.last()) it.dropLast(1) else it }
            val cumulative = TrackMath.cumulativeDistances(trace)
            val total = TrackMath.totalLength(cumulative)
            for (k in 0..12_500) {
                val p = TrackMath.pointAtDistance(trace, cumulative, total * (0.9 + k / 2_500.0)).first
                manager.onGpsUpdate(p.latitude, p.longitude, k * 40L)
            }
            val s = manager.state.value
            val optimal = s.bestSectorTimesMs.sum()
            val ok = s.lapCount == 5 && s.bestLapMs!! in 99_900L..100_100L &&
                s.bestSectorTimesMs.all { it > 0L } && optimal in 99_700L..100_100L
            if (ok) null else "${layout.name}: tours=${s.lapCount} best=${s.bestLapMs} secteurs=${s.bestSectorTimesMs}"
        }
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun `l'historique garde les trois derniers tours`() {
        val geometry = TrackGeometry.demoCircuit()
        val manager = TrackManager(geometry)
        val driver = DemoCircuitDriver(geometry.circuitOutline)
        var now = 0L
        while (manager.state.value.lapCount < 6) {
            now += 100
            val p = driver.step(100)
            manager.onGpsUpdate(p.latitude, p.longitude, now)
        }
        assertEquals(listOf(5, 4, 3), manager.state.value.lapHistory.map { it.lapNumber })
    }
}
