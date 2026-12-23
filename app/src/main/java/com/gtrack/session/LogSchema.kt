package com.gtrack.session

import com.gtrack.gnss.GnssFix
import com.gtrack.obd.ObdPollSample
import com.gtrack.track.LapResult
import org.json.JSONObject

/**
 * Schéma du log G-Track : JSONL (une ligne = un événement) + un en-tête de métadonnées.
 *
 * Convention d'horodatage (critique pour l'incrustation vidéo) :
 *  - `epoch_ms`  : UTC absolu (System.currentTimeMillis() ou horloge GNSS RaceBox),
 *  - `elapsed_ms`: horloge monotone depuis le début de session (SystemClock.elapsedRealtime()),
 *                  insensible aux changements d'heure/NTP pendant la session.
 *
 * Le monteur recale la caméra sur `elapsed_ms` en alignant le marqueur TOP_SYNCHRO
 * avec l'image du clap / du geste. `epoch_ms` sert de clé absolue entre fichiers.
 */
object LogSchema {

    const val SCHEMA_VERSION = 1

    enum class EventType {
        SESSION_HEADER, SESSION_END, OBD, GNSS, LAP, SECTOR, TRACK, MARKER, STATUS
    }

    data class VehicleMeta(
        val brand: String,
        val model: String,
        val presetId: String,
        val vin: String? = null,
        val fuelTypeCode: Int? = null
    )

    data class TrackMeta(
        val name: String,
        val id: String? = null,
        val latitudeStart: Double? = null,
        val longitudeStart: Double? = null,
        val sectorLines: Int = 3
    )

    data class SessionMeta(
        val sessionId: String,
        val startEpochMs: Long,
        val startElapsedOriginMs: Long,
        val vehicle: VehicleMeta,
        val track: TrackMeta,
        val widgetPages: List<List<String>>,
        val thresholds: Map<String, Pair<Float, Float>>,
        val appVersion: String
    )

    fun header(meta: SessionMeta): String = JSONObject().apply {
        put("type", EventType.SESSION_HEADER.name.lowercase())
        put("schema_version", SCHEMA_VERSION)
        put("session_id", meta.sessionId)
        put("epoch_ms", meta.startEpochMs)
        put("elapsed_origin_ms", meta.startElapsedOriginMs)
        put("clock", JSONObject().put("note", "epoch_ms=UTC absolu ; elapsed_ms=monotone depuis elapsed_origin_ms"))
        put("vehicle", JSONObject().apply {
            put("brand", meta.vehicle.brand)
            put("model", meta.vehicle.model)
            put("preset_id", meta.vehicle.presetId)
            putValue("vin", meta.vehicle.vin)
            putValue("fuel_type_code", meta.vehicle.fuelTypeCode)
        })
        put("track", JSONObject().apply {
            put("name", meta.track.name)
            putValue("id", meta.track.id)
            putValue("lat_start", meta.track.latitudeStart)
            putValue("lon_start", meta.track.longitudeStart)
            put("sector_lines", meta.track.sectorLines)
        })
        put("config", JSONObject().apply {
            put("widget_pages", org.json.JSONArray().apply {
                meta.widgetPages.forEach { page ->
                    put(org.json.JSONArray().apply { page.forEach { put(it) } })
                }
            })
            put("thresholds", JSONObject().apply {
                meta.thresholds.forEach { (key, range) ->
                    put(key, JSONObject().put("min", range.first).put("max", range.second))
                }
            })
        })
    }.toString()

    fun obd(sample: ObdPollSample): String = JSONObject().apply {
        put("type", EventType.OBD.name.lowercase())
        put("epoch_ms", sample.epochMs)
        put("elapsed_ms", sample.elapsedMs)
        put("cycle", sample.cycleIndex)
        put("tier", sample.tier.name)
        put("header_can", sample.header)
        put("command", sample.command)
        putValue("metric", sample.metricKey)
        put("ok", sample.ok)
        putValue("response", sample.rawResponse)
        put("values", snapshotJson(sample.values))
    }.toString()

    fun gnss(fix: GnssFix): String = JSONObject().apply {
        put("type", EventType.GNSS.name.lowercase())
        put("epoch_ms", fix.epochMs)
        put("elapsed_ms", fix.elapsedMs)
        put("source", fix.source.name)
        put("lat", fix.latitude)
        put("lon", fix.longitude)
        putValue("alt_msl_m", fix.altitudeMslM)
        put("speed_kmh", fix.speedKmh)
        putValue("heading_deg", fix.headingDeg)
        putValue("accuracy_m", fix.accuracyM)
        put("sats", fix.satellites)
        put("fix_ok", fix.fixOk)
        put("g_x", fix.gForceX)
        put("g_y", fix.gForceY)
        put("g_z", fix.gForceZ)
        putValue("gyro_z_dps", fix.gyroZ)
        putValue("battery_pct", fix.batteryPct)
    }.toString()

    fun lap(lap: LapResult, elapsedMs: Long): String = JSONObject().apply {
        put("type", EventType.LAP.name.lowercase())
        put("epoch_ms", lap.endEpochMs)
        put("elapsed_ms", elapsedMs)
        put("lap_number", lap.number)
        put("duration_ms", lap.durationMs)
        put("sectors_ms", org.json.JSONArray().apply { lap.sectorMs.forEach { put(it) } })
        put("kind", lap.kind.name)
        put("valid_for_best", lap.validForBest)
        put("session_best", lap.isSessionBest)
        putValue("theoretical_best_ms", lap.theoreticalBestMs)
    }.toString()

    /** Variante pour les tours émis par [com.gtrack.track.TrackManager]. */
    fun lap(
        record: com.gtrack.track.LapRecord,
        epochMs: Long,
        elapsedMs: Long
    ): String = JSONObject().apply {
        put("type", EventType.LAP.name.lowercase())
        put("epoch_ms", epochMs)
        put("elapsed_ms", elapsedMs)
        put("lap_number", record.lapNumber)
        put("duration_ms", record.lapTimeMs)
        put("session_best", record.isSessionBest)
    }.toString()

    fun sector(
        epochMs: Long,
        elapsedMs: Long,
        lapNumber: Int,
        sectorIndex: Int,
        durationMs: Long
    ): String = JSONObject().apply {
        put("type", EventType.SECTOR.name.lowercase())
        put("epoch_ms", epochMs)
        put("elapsed_ms", elapsedMs)
        put("lap_number", lapNumber)
        put("sector_index", sectorIndex)
        put("duration_ms", durationMs)
    }.toString()

    /** Marqueur explicite : « TOP_SYNCHRO » ou tout marqueur personnalisé. */
    fun marker(
        label: String,
        epochMs: Long,
        elapsedMs: Long,
        source: String = "button"
    ): String = JSONObject().apply {
        put("type", EventType.MARKER.name.lowercase())
        put("epoch_ms", epochMs)
        put("elapsed_ms", elapsedMs)
        put("label", label)
        put("source", source)
    }.toString()

    fun track(name: String, epochMs: Long, elapsedMs: Long): String = JSONObject().apply {
        put("type", EventType.TRACK.name.lowercase())
        put("epoch_ms", epochMs)
        put("elapsed_ms", elapsedMs)
        put("name", name)
    }.toString()

    fun status(message: String, epochMs: Long, elapsedMs: Long): String = JSONObject().apply {
        put("type", EventType.STATUS.name.lowercase())
        put("epoch_ms", epochMs)
        put("elapsed_ms", elapsedMs)
        put("message", message)
    }.toString()

    fun end(epochMs: Long, elapsedMs: Long): String = JSONObject().apply {
        put("type", EventType.SESSION_END.name.lowercase())
        put("epoch_ms", epochMs)
        put("elapsed_ms", elapsedMs)
    }.toString()

    /** Résumé écrit dans le fichier `_summary.json` à la fin de session. */
    fun summary(
        meta: SessionMeta,
        laps: List<LapResult>,
        bestLapMs: Long?,
        theoreticalBestMs: Long?,
        markers: List<Pair<String, Long>>,
        endEpochMs: Long
    ): String = JSONObject().apply {
        put("session_id", meta.sessionId)
        put("schema_version", SCHEMA_VERSION)
        put("start_epoch_ms", meta.startEpochMs)
        put("end_epoch_ms", endEpochMs)
        put("vehicle", meta.vehicle.brand + " " + meta.vehicle.model)
        put("track", meta.track.name)
        put("lap_count", laps.size)
        putValue("best_lap_ms", bestLapMs)
        putValue("theoretical_best_lap_ms", theoreticalBestMs)
        put("laps", org.json.JSONArray().apply {
            laps.forEach { lap ->
                put(JSONObject()
                    .put("number", lap.number)
                    .put("duration_ms", lap.durationMs)
                    .put("kind", lap.kind.name)
                    .put("sectors_ms", org.json.JSONArray().apply { lap.sectorMs.forEach { put(it) } })
                    .put("session_best", lap.isSessionBest)
                )
            }
        })
        put("markers", org.json.JSONArray().apply {
            markers.forEach { (label, epoch) ->
                put(JSONObject().put("label", label).put("epoch_ms", epoch))
            }
        })
    }.toString()

    private fun JSONObject.putValue(key: String, value: Any?): JSONObject {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
        return this
    }

    private fun snapshotJson(s: com.gtrack.obd.ObdSnapshot): JSONObject = JSONObject().apply {
        putValue("speed_kmh", s.speedKmh)
        putValue("rpm", s.rpm)
        putValue("throttle_pct", s.throttlePercent)
        putValue("engine_load_pct", s.engineLoadPercent)
        putValue("water_temp_c", s.waterTempC)
        putValue("oil_temp_c", s.oilTempC)
        putValue("gear", s.gear)
        putValue("gear_pre", s.gearPre)
        putValue("pedal_pct", s.pedalPercent)
        putValue("steering_deg", s.steeringAngleDeg)
        putValue("brake_bar", s.brakePressureBar)
        putValue("oil_pressure_bar", s.oilPressureBar)
        putValue("turbo_bar", s.turboPressureBar)
        putValue("intake_pressure_mbar", s.intakePressureMbar)
        putValue("atmo_pressure_mbar", s.atmoPressureMbar)
        putValue("torque_nm", s.engineTorqueNm)
        putValue("fuel_l", s.fuelLiters)
        putValue("batt_v", s.battVoltV)
        putValue("batt_a", s.battCurrentA)
        putValue("gearbox_oil_temp_c", s.gearboxOilTempC)
        putValue("tire_p_fl_bar", s.tirePressureFLBar)
        putValue("tire_p_fr_bar", s.tirePressureFRBar)
        putValue("tire_p_rl_bar", s.tirePressureRLBar)
        putValue("tire_p_rr_bar", s.tirePressureRRBar)
        putValue("tire_t_fl_c", s.tireTempFLC)
        putValue("tire_t_fr_c", s.tireTempFRC)
        putValue("tire_t_rl_c", s.tireTempRLC)
        putValue("tire_t_rr_c", s.tireTempRRC)
    }
}
