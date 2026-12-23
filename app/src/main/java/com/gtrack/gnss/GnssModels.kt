package com.gtrack.gnss

/** Origine du fix GNSS — RaceBox prioritaire, téléphone en repli. */
enum class GnssSourceKind { RACEBOX_BLE, PHONE_GPS, SIMULATED }

/**
 * Point GNSS haute fréquence (25 Hz avec la RaceBox).
 *
 * `epochMs`  = horodatage UTC absolu fourni par le récepteur (recommandé pour la synchro vidéo).
 * `elapsedMs`= horloge monotone du téléphone au moment de la réception (recommandé pour le chrono).
 * Les deux sont conservés : ils permettent de recaler les deux horloges lors de l'export.
 */
data class GnssFix(
    val epochMs: Long,
    val elapsedMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMslM: Float,
    val speedKmh: Float,
    val headingDeg: Float,
    val accuracyM: Float,
    val satellites: Int,
    val fixOk: Boolean,
    val source: GnssSourceKind,
    val gForceX: Float = 0f,
    val gForceY: Float = 0f,
    val gForceZ: Float = 0f,
    val gyroZ: Float = 0f,
    val batteryPct: Int? = null
)
