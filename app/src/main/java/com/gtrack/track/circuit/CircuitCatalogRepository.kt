package com.gtrack.track.circuit

import android.content.Context
import com.gtrack.track.TrackGeometry

/** Fournit le catalogue préchargé depuis `assets/circuits.json`, avec cache mémoire. */
class CircuitCatalogRepository(private val context: Context) {

    @Volatile private var cached: List<CircuitInfo>? = null

    fun circuits(): List<CircuitInfo> = cached ?: synchronized(this) {
        cached ?: load().also { cached = it }
    }

    fun frenchCircuits(): List<CircuitInfo> =
        circuits().filter { it.region.equals("France", ignoreCase = true) }

    fun internationalCircuits(): List<CircuitInfo> =
        circuits().filter { !it.region.equals("France", ignoreCase = true) }

    fun byId(id: String): CircuitInfo? = circuits().find { it.id == id }

    fun geometry(circuitId: String, layoutId: String): TrackGeometry? {
        val circuit = byId(circuitId) ?: return null
        val layout = circuit.layouts.find { it.id == layoutId } ?: circuit.layouts.firstOrNull()
        return layout?.let { CircuitCatalog.toTrackGeometry(circuit, it) }
    }

    /** Circuit le plus proche d'une position, avec son layout par défaut (le plus court). */
    fun detect(latitude: Double, longitude: Double): Pair<CircuitInfo, CircuitLayout>? {
        val circuit = CircuitCatalog.nearest(circuits(), latitude, longitude) ?: return null
        val layout = circuit.layouts.minByOrNull { it.lengthM ?: Float.MAX_VALUE } ?: return null
        return circuit to layout
    }

    private fun load(): List<CircuitInfo> = try {
        val json = context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        CircuitCatalog.load(json)
    } catch (e: Exception) {
        emptyList()
    }

    private companion object {
        const val ASSET = "circuits.json"
    }
}
